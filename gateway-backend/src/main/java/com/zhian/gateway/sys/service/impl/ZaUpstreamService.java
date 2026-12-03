package com.zhian.gateway.sys.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.zhian.gateway.common.utils.spring.SpringUtils;
import com.zhian.gateway.core.message.bo.Message;
import com.zhian.gateway.core.message.bo.MessageEnvelopes;
import com.zhian.gateway.core.message.sync.MessageDeliveryService;
import com.zhian.gateway.sys.domain.ZaSysUpstream;
import com.zhian.gateway.sys.mapper.ZaSysUpstreamMapper;
import com.zhian.gateway.core.message.sync.sender.MessageSender;
import com.zhian.gateway.core.message.sync.sender.MqMessageSender;
import com.zhian.gateway.core.message.sync.sender.RedisMessageSender;
import com.zhian.gateway.core.message.sync.sender.UrlMessageSender;
import com.zhian.gateway.sys.service.IZaSysUpstreamService;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 消息同步服务
 *
 * 1. 支持多上级平台（za_sys_upstream），每个平台独立配置推送方式：URL / REDIS / MQ
 * 2. 推送内容只有一种格式：统一消息信封（{@link Message}），一次推送一个信封对象
 * 3. 每个上级平台的推送结果独立返回（见 UpstreamPushResult），供消息日志/重推使用
 * 4. 通道连续失败会短暂熔断，避免一个不可用的上级拖慢整条推送队列；连接断开会自动重连
 * 5. 兼容旧配置：za_sys_upstream 无数据时回退到 za_sys_platform(code=gateway) 的单通道配置
 *
 * 落库、异步投递、自动重试由 {@link MessageDeliveryService} 负责，这里只做“发”。
 */
@Component("gatewayHandler")
@Slf4j
public class ZaUpstreamService extends ServiceImpl<ZaSysUpstreamMapper ,ZaSysUpstream> implements IZaSysUpstreamService {

    /** 连续失败达到该次数后熔断 */
    static final int BREAKER_THRESHOLD = 5;
    /** 熔断时长 */
    static final long BREAKER_OPEN_MILLIS = 30_000L;
    /** 断开的通道两次重连之间的最小间隔 */
    static final long RECONNECT_INTERVAL_MILLIS = 15_000L;

    /** upstreamCode -> 通道；整体替换，推送线程读到的始终是完整的一份 */
    private volatile Map<String, UpstreamChannel> channels = Collections.emptyMap();

    /**
     * 重新加载上级平台配置（上级平台增删改/启停后调用，热生效）
     */
    @PostConstruct
    public synchronized void reloadUpstreams() {
        ZaSysUpstreamMapper mapper = SpringUtils.getBean(ZaSysUpstreamMapper.class);
        List<ZaSysUpstream> list = mapper.selectList(Wrappers.lambdaQuery(ZaSysUpstream.class)
                .eq(ZaSysUpstream::getStatus, ZaSysUpstream.STATUS_ENABLED));

        Map<String, UpstreamChannel> next = new LinkedHashMap<>();
        for (ZaSysUpstream upstream : list) {
            UpstreamChannel channel = new UpstreamChannel(upstream);
            // 初始化失败也登记，推送时记录失败结果并自动重连，避免消息被静默丢弃
            channel.connect();
            next.put(upstream.getCode(), channel);
        }
        Map<String, UpstreamChannel> old = channels;
        channels = next;

        for (UpstreamChannel channel : old.values()) {
            channel.close();
        }
    }

    static MessageSender createSender(ZaSysUpstream upstream) {
        switch (upstream.getPushType() == null ? "" : upstream.getPushType()) {
            case ZaSysUpstream.PUSH_TYPE_URL:
                return new UrlMessageSender(upstream.toPlatformConfig());
            case ZaSysUpstream.PUSH_TYPE_MQ:
                return new MqMessageSender();
            case ZaSysUpstream.PUSH_TYPE_REDIS:
            default:
                return new RedisMessageSender();
        }
    }

    /** 当前是否配置了启用的上级平台 */
    public boolean hasUpstreams() {
        return !channels.isEmpty();
    }

    /**
     * 将统一消息推送至全部启用的上级平台，逐一返回结果。
     *
     * @param unifiedJson 统一消息 JSON；可以是单个信封，也可以是日志里存放的信封数组（会拆开逐条推送）
     * @return 每个上级平台的推送结果
     */
    public List<UpstreamPushResult> pushToUpstreams(String unifiedJson) {
        return pushToUpstreams(unifiedJson, null);
    }

    /**
     * 只向指定上级通道推送。codes 为空时与 {@link #pushToUpstreams(String)} 相同，推送全部通道。
     */
    public List<UpstreamPushResult> pushToUpstreams(String unifiedJson, Collection<String> upstreamCodes) {
        return pushToUpstreams(unifiedJson, upstreamCodes, false);
    }

    /**
     * @param force true 时忽略熔断状态直接尝试（人工重推使用）
     */
    public List<UpstreamPushResult> pushToUpstreams(String unifiedJson, Collection<String> upstreamCodes, boolean force) {
        List<UpstreamPushResult> results = new ArrayList<>();
        Map<String, UpstreamChannel> current = channels;
        if (current.isEmpty()) {
            return results;
        }
        List<String> envelopes = MessageEnvelopes.split(unifiedJson);
        for (Map.Entry<String, UpstreamChannel> e : current.entrySet()) {
            if (upstreamCodes != null && !upstreamCodes.isEmpty() && !upstreamCodes.contains(e.getKey())) {
                continue;
            }
            results.add(e.getValue().push(envelopes, force));
        }
        return results;
    }

    /**
     * 测试指定上级平台连通性：临时创建通道并探测，不发送业务数据。
     * 探测结束后只归还这一次占用；MQ 连接是按地址共用的，不能把正在推送的连接一起关掉。
     */
    public UpstreamPushResult testUpstream(ZaSysUpstream upstream) {
        UpstreamPushResult result = newResult(upstream);
        MessageSender sender = null;
        try {
            sender = createSender(upstream);
            sender.start(upstream.toPlatformConfig());
            sender.probe();
            result.setSuccess(true);
        } catch (Exception e) {
            result.setSuccess(false);
            result.setError(rootMessage(e));
        } finally {
            if (sender != null) {
                try {
                    sender.stop();
                } catch (Exception ignore) {
                    // 临时通道，关闭失败不影响测试结论
                }
            }
        }
        return result;
    }

    /** 各上级平台运行时状态（供管理页展示） */
    public List<Map<String, Object>> upstreamRuntimeStatus() {
        List<Map<String, Object>> list = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (UpstreamChannel channel : channels.values()) {
            Map<String, Object> item = new LinkedHashMap<>();
            ZaSysUpstream upstream = channel.upstream;
            boolean paused = channel.pausedAt(now);
            item.put("code", upstream.getCode());
            item.put("name", upstream.getName());
            item.put("pushType", upstream.getPushType());
            item.put("target", upstream.targetSummary());
            // 连接在、且最近没有连续失败，才算可用
            item.put("alive", channel.senderAlive() && !paused && channel.consecutiveFailures == 0);
            item.put("paused", paused);
            item.put("consecutiveFailures", channel.consecutiveFailures);
            item.put("lastError", channel.lastError);
            item.put("lastSuccessTime", channel.lastSuccessTime > 0 ? channel.lastSuccessTime : null);
            item.put("lastFailureTime", channel.lastFailureTime > 0 ? channel.lastFailureTime : null);
            list.add(item);
        }
        return list;
    }

    private static UpstreamPushResult newResult(ZaSysUpstream upstream) {
        UpstreamPushResult result = new UpstreamPushResult();
        result.setUpstreamCode(upstream.getCode());
        result.setUpstreamName(upstream.getName());
        result.setPushType(upstream.getPushType());
        result.setTarget(upstream.targetSummary());
        return result;
    }

    private static String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage() == null ? throwable.getMessage() : current.getMessage();
        return message == null ? current.getClass().getSimpleName() : message;
    }

    /**
     * 一个上级平台的推送通道：发送器 + 熔断/重连状态。
     * 推送由投递线程和人工重推线程调用，同一通道的发送串行执行。
     */
    static class UpstreamChannel {
        final ZaSysUpstream upstream;
        /** volatile：状态页读取连接状态时不必等待正在进行的推送 */
        private volatile MessageSender sender;
        private boolean closed;
        private long lastConnectAttempt;

        volatile int consecutiveFailures;
        volatile long pausedUntil;
        volatile String lastError;
        volatile long lastSuccessTime;
        volatile long lastFailureTime;

        UpstreamChannel(ZaSysUpstream upstream) {
            this.upstream = upstream;
        }

        /** 单元测试注入一个可控的发送器，跳过真实连接 */
        UpstreamChannel(ZaSysUpstream upstream, MessageSender sender) {
            this.upstream = upstream;
            this.sender = sender;
        }

        /**
         * 当前是否处于熔断暂停。暂停时长不会超过 {@link #BREAKER_OPEN_MILLIS}，
         * 超出说明系统时间被往回调过，此时按已恢复处理，避免通道长时间停推。
         */
        boolean pausedAt(long now) {
            long until = pausedUntil;
            return until > now && until - now <= BREAKER_OPEN_MILLIS;
        }

        boolean senderAlive() {
            MessageSender current = sender;
            return current != null && current.isAlive();
        }

        /** 建立（或重建）发送通道；失败时保留错误原因，由下一次推送再试 */
        synchronized boolean connect() {
            if (closed) {
                return false;
            }
            lastConnectAttempt = System.currentTimeMillis();
            closeSender();
            MessageSender created = null;
            try {
                created = createSender(upstream);
                created.start(upstream.toPlatformConfig());
                sender = created;
                log.info("上级平台[{}]推送通道已就绪: {}", upstream.getName(), upstream.targetSummary());
                return true;
            } catch (Exception e) {
                lastError = "推送通道初始化失败: " + rootMessage(e);
                log.error("上级平台[{}]{}", upstream.getName(), lastError);
                if (created != null) {
                    try {
                        created.stop();
                    } catch (Exception ignore) {
                        // 半初始化的通道，尽力释放
                    }
                }
                return false;
            }
        }

        synchronized void close() {
            closed = true;
            closeSender();
        }

        private void closeSender() {
            if (sender == null) {
                return;
            }
            try {
                sender.stop();
            } catch (Exception ex) {
                log.warn("停止上级[{}]推送通道失败: {}", upstream.getCode(), ex.getMessage());
            }
            sender = null;
        }

        synchronized UpstreamPushResult push(List<String> envelopes, boolean force) {
            UpstreamPushResult result = newResult(upstream);
            long now = System.currentTimeMillis();
            if (!force && pausedAt(now)) {
                // 熔断期间不再尝试，直接记失败，由自动重试稍后补推
                result.setSuccess(false);
                result.setError("通道连续失败 " + consecutiveFailures + " 次，暂停推送 "
                        + Math.max(1, (pausedUntil - now) / 1000) + " 秒后再试；最近错误：" + lastError);
                return result;
            }
            try {
                if (closed) {
                    throw new IllegalStateException("上级平台已停用或配置已变更");
                }
                if (sender == null || !sender.isAlive()) {
                    // 连接断了（MQ/Redis 重启、初始化失败等）：限频重连
                    // now < lastConnectAttempt：系统时间被往回调，不能因此一直不重连
                    if (force || now < lastConnectAttempt || now - lastConnectAttempt >= RECONNECT_INTERVAL_MILLIS) {
                        connect();
                    }
                    if (sender == null || !sender.isAlive()) {
                        throw new IllegalStateException(lastError != null && sender == null
                                ? lastError : "推送通道未连接");
                    }
                }
                for (String envelope : envelopes) {
                    sender.send(envelope);
                }
                result.setSuccess(true);
                consecutiveFailures = 0;
                pausedUntil = 0L;
                lastSuccessTime = System.currentTimeMillis();
            } catch (Exception ex) {
                String error = rootMessage(ex);
                result.setSuccess(false);
                result.setError(error);
                lastError = error;
                lastFailureTime = System.currentTimeMillis();
                consecutiveFailures++;
                if (consecutiveFailures >= BREAKER_THRESHOLD) {
                    pausedUntil = lastFailureTime + BREAKER_OPEN_MILLIS;
                }
                log.error("上级平台[{}]推送失败: {}", upstream.getName(), error);
            }
            return result;
        }
    }

    /**
     * 单个上级平台的推送结果
     */
    @Data
    public static class UpstreamPushResult {
        private String upstreamCode;
        private String upstreamName;
        /** url / redis / mq */
        private String pushType;
        private String target;
        private boolean success;
        private String error;
    }
}
