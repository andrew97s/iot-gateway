package com.zhian.gateway.third.gw;

import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.common.utils.spring.SpringUtils;
import com.zhian.gateway.core.delivery.MessageDeliveryService;
import com.zhian.gateway.core.message.Message;
import com.zhian.gateway.core.message.MessageEnvelopes;
import com.zhian.gateway.core.message.builder.LegacyMessageAdapter;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import com.zhian.gateway.sys.domain.ZaSysUpstream;
import com.zhian.gateway.sys.mapper.ZaSysUpstreamMapper;
import com.zhian.gateway.sys.service.TypeMappingService;
import com.zhian.gateway.third.ThirdHandler;
import com.zhian.gateway.third.gw.sender.MessageSender;
import com.zhian.gateway.third.gw.sender.MqMessageSender;
import com.zhian.gateway.third.gw.sender.RedisMessageSender;
import com.zhian.gateway.third.gw.sender.UrlMessageSender;
import com.zhian.gateway.third.vo.ControlVo;
import com.zhian.gateway.third.vo.MqMessage;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 网关核心插件-上级平台通道管理：负责与上级平台的连接和逐条推送。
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
public class MessageSyncHandler implements ThirdHandler {

    public static final String PLATFORM_NAME = "gateway";

    /** 兼容回退通道的虚拟上级代码 */
    public static final String LEGACY_UPSTREAM_CODE = "legacy-gateway";

    /** 连续失败达到该次数后熔断 */
    static final int BREAKER_THRESHOLD = 5;
    /** 熔断时长 */
    static final long BREAKER_OPEN_MILLIS = 30_000L;
    /** 断开的通道两次重连之间的最小间隔 */
    static final long RECONNECT_INTERVAL_MILLIS = 15_000L;

    private static ZaSysPlatform platform;

    /** upstreamCode -> 通道；整体替换，推送线程读到的始终是完整的一份 */
    private volatile Map<String, UpstreamChannel> channels = Collections.emptyMap();

    private volatile boolean started = false;

    @Override
    public boolean start(ZaSysPlatform platform) {
        MessageSyncHandler.platform = platform;
        reloadUpstreams();
        started = true;
        return true;
    }

    @Override
    public boolean stop() {
        Map<String, UpstreamChannel> old = channels;
        channels = Collections.emptyMap();
        stopChannels(old);
        started = false;
        log.info("消息同步插件已关闭!");
        return true;
    }

    @Override
    public boolean isAlive() {
        if (!started) {
            return false;
        }
        Map<String, UpstreamChannel> current = channels;
        // 无上级配置时视为待机运行；有上级时任一通道存活即为存活
        return current.isEmpty() || current.values().stream().anyMatch(UpstreamChannel::senderAlive);
    }

    @Override
    public String getPlatform() {
        return PLATFORM_NAME;
    }

    @Override
    public String getProtocol() {
        return "gw";
    }

    @Override
    public R control(ControlVo controlVo) {
        return R.error(400, "不支持反控");
    }

    /**
     * 重新加载上级平台配置（上级平台增删改/启停后调用，热生效）
     */
    public synchronized void reloadUpstreams() {
        Map<String, UpstreamChannel> next = new LinkedHashMap<>();
        for (ZaSysUpstream upstream : loadEnabledUpstreams()) {
            UpstreamChannel channel = new UpstreamChannel(upstream);
            // 初始化失败也登记，推送时记录失败结果并自动重连，避免消息被静默丢弃
            channel.connect();
            next.put(upstream.getCode(), channel);
        }
        Map<String, UpstreamChannel> old = channels;
        channels = next;
        stopChannels(old);
    }

    private void stopChannels(Map<String, UpstreamChannel> old) {
        for (UpstreamChannel channel : old.values()) {
            channel.close();
        }
    }

    /**
     * 读取启用的上级平台；za_sys_upstream 不可用/为空时回退到旧的 gateway 插件单通道配置
     */
    private List<ZaSysUpstream> loadEnabledUpstreams() {
        try {
            ZaSysUpstreamMapper mapper = SpringUtils.getBean(ZaSysUpstreamMapper.class);
            List<ZaSysUpstream> list = mapper.selectList(Wrappers.lambdaQuery(ZaSysUpstream.class)
                    .eq(ZaSysUpstream::getStatus, ZaSysUpstream.STATUS_ENABLED));
            if (list != null && !list.isEmpty()) {
                return list;
            }
        } catch (Exception e) {
            log.warn("读取上级平台配置失败（za_sys_upstream 可能未初始化），回退旧配置: {}", e.getMessage());
        }
        // 兼容旧配置
        List<ZaSysUpstream> fallback = new ArrayList<>();
        if (platform != null && StringUtils.isNotEmpty(platform.getConfig())) {
            ZaSysUpstream legacy = new ZaSysUpstream();
            legacy.setCode(LEGACY_UPSTREAM_CODE);
            legacy.setName("默认推送通道");
            legacy.setStatus(ZaSysUpstream.STATUS_ENABLED);
            String pushType = platform.getConfigStr("pushType", ZaSysUpstream.PUSH_TYPE_MQ);
            legacy.setPushType(pushType);
            legacy.setConfig(platform.getConfig());
            fallback.add(legacy);
        }
        return fallback;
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

    // ==================== 推送 ====================

    /**
     * 兼容入口：还在使用旧事件模型（MqMessage）的调用方从这里进入。
     * 先转成统一消息信封，再走与新插件相同的“落库 → 异步推送 → 失败重试”流程。
     */
    @Override
    public void processMsg(Object msgObj) {
        if (!started) {
            log.error("{}消息同步插件暂时停止,不处理消息：{}", getPlatform(), msgObj);
            return;
        }
        if (msgObj == null) {
            return;
        }
        MessageDeliveryService delivery = SpringUtils.getBean(MessageDeliveryService.class);
        if (msgObj instanceof MqMessage) {
            MqMessage mq = (MqMessage) msgObj;
            Message message = toMessage(mq);
            delivery.submitStandalone(message, StringUtils.isNotEmpty(mq.getMsgData()) ? mq.getMsgData() : JSONObject.toJSONString(mq));
        } else if (msgObj instanceof Message) {
            delivery.submitStandalone((Message) msgObj, null);
        } else {
            log.warn("忽略无法识别的上行消息类型: {}", msgObj.getClass().getName());
        }
    }

    /** 旧事件模型 → 统一消息 */
    public Message toMessage(MqMessage mq) {
        TypeMappingService mapping = null;
        try {
            mapping = SpringUtils.getBean(TypeMappingService.class);
        } catch (Exception e) {
            log.warn("类型映射服务不可用，按原始类型透传: {}", e.getMessage());
        }
        return LegacyMessageAdapter.convert(mq, mapping);
    }

    /** 当前是否配置了启用的上级平台 */
    public boolean hasUpstreams() {
        return !channels.isEmpty();
    }

    /** 当前启用的上级平台代码 */
    public List<String> upstreamCodes() {
        return new ArrayList<>(channels.keySet());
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

    @Override
    public String getDescription() {
        return "消息同步模块 - 统一消息格式化后推送至上级平台（HTTP / MQ / Redis，支持多平台）";
    }

    @Override
    public String getConnectionInfo() {
        if (!started) {
            return "已停止";
        }
        Map<String, UpstreamChannel> current = channels;
        if (current.isEmpty()) {
            return "未配置上级平台";
        }
        long alive = current.values().stream().filter(UpstreamChannel::senderAlive).count();
        return String.format("上级平台 %d/%d 在线", alive, current.size());
    }

    @Override
    public java.util.List<Map<String, Object>> getConfigSchema() {
        // 上级平台连接改由「系统配置-上级平台」维护（za_sys_upstream），此处无插件级参数
        return new ArrayList<>();
    }

    /**
     * 当前推送目标摘要（兼容旧调用）
     */
    public Optional<PushTargetSnapshot> currentPushTarget() {
        Map<String, UpstreamChannel> current = channels;
        if (current.isEmpty()) {
            return Optional.of(new PushTargetSnapshot("unknown", "未配置上级平台"));
        }
        StringBuilder sb = new StringBuilder();
        String mode = "multi";
        for (UpstreamChannel channel : current.values()) {
            ZaSysUpstream u = channel.upstream;
            if (sb.length() > 0) {
                sb.append(" ; ");
            }
            sb.append(u.getName()).append('(').append(u.targetSummary()).append(')');
            mode = u.getPushType();
        }
        if (current.size() > 1) {
            mode = "multi";
        }
        return Optional.of(new PushTargetSnapshot(mode, sb.toString()));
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

        /** 测试用：直接注入发送器 */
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

    /**
     * 推送目标快照（兼容旧调用）
     */
    public static class PushTargetSnapshot {
        public final String pushMode;
        public final String targetAddress;

        public PushTargetSnapshot(String pushMode, String targetAddress) {
            this.pushMode = pushMode;
            this.targetAddress = targetAddress;
        }
    }
}
