package com.zhian.gateway.core.message.sync;

import cn.hutool.core.collection.CollUtil;
import com.zhian.gateway.common.utils.spring.SpringUtils;
import com.zhian.gateway.consts.MessageConstants;
import com.zhian.gateway.core.message.bo.Message;
import com.zhian.gateway.core.message.bo.MessageEnvelopes;
import com.zhian.gateway.sys.domain.ZaSysMessage;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import com.zhian.gateway.sys.service.IZaSysMessageService;
import com.zhian.gateway.sys.service.impl.ZaUpstreamService;
import com.zhian.gateway.system.service.ISysConfigService;
import com.zhian.gateway.core.message.bo.ProcessInfo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.annotation.PreDestroy;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.DelayQueue;
import java.util.concurrent.Delayed;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.IntToLongFunction;

/**
 * 北向投递：统一消息从“产出”到“送达上级平台”的全过程。
 *
 * 1. 先落库（消息日志即发件箱），接入线程到此返回，设备侧不会被慢的或不可用的上级平台拖住；
 * 2. 单线程按产出顺序异步推送到各上级通道，结果回写消息日志（sent / failed）；
 * 3. 推送失败按 {@link RetryPolicy} 自动退避重试，只补推失败的通道，直到成功或达到最大次数；
 * 4. 重启后恢复最近未送达的消息，继续重试。
 *
 * 上级平台按信封 id 去重即可实现幂等：重试不会改变消息 id。
 */
@Slf4j
@Lazy(false)
@Component
public class MessageDeliveryService {

    public static final String KEY_RETRY_ENABLED = "gateway.sync.retry.enabled";
    public static final String KEY_RETRY_MAX = "gateway.sync.retry.max";
    public static final int DEFAULT_RETRY_MAX = 5;

    /** 等待推送的消息上限；超出后新消息直接记为失败，交给自动重试 */
    static final int QUEUE_CAPACITY = 10_000;
    /** 等待重试的消息上限 */
    static final int RETRY_CAPACITY = 20_000;
    /** 只恢复这段时间内的失败消息 */
    static final long RECOVER_FAILED_WINDOW_MILLIS = 24 * 3600_000L;
    /** 只恢复重启前这段时间内尚未推送的消息 */
    static final long RECOVER_PENDING_WINDOW_MILLIS = 10 * 60_000L;
    private static final long RECOVER_DELAY_MILLIS = 60_000L;
    private static final long CONFIG_CACHE_MILLIS = 30_000L;

    @Lazy
    @Autowired
    private ZaUpstreamService upstreamService;
    @Lazy
    @Autowired
    private IZaSysMessageService messageService;
    @Lazy
    @Autowired
    private IZaSysDeviceService deviceService;
    @Lazy
    @Autowired
    private ISysConfigService configService;

    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(QUEUE_CAPACITY),
            r -> {
                Thread thread = new Thread(r, "upstream-delivery");
                thread.setDaemon(true);
                return thread;
            },
            new ThreadPoolExecutor.AbortPolicy()
    );

    private final DelayQueue<RetryEntry> retryQueue = new DelayQueue<>();
    /** 已在重试队列里的消息，避免同一条消息被重复排队 */
    private final Set<Long> scheduledRetries = ConcurrentHashMap.newKeySet();

    private final long startedAt = System.currentTimeMillis();
    /** 计时一律用单调时钟：页面上修改系统时间后，重试与恢复的等待不受影响 */
    private final long startedNanos = System.nanoTime();
    private volatile boolean recovered;

    private volatile boolean configLoaded;
    private volatile long configLoadedNanos;
    private volatile boolean retryEnabled = true;
    private volatile int retryMax = DEFAULT_RETRY_MAX;

    /** 重试等待时间的计算方式；单元测试里替换成 0 以免等待真实的退避时间 */
    public volatile IntToLongFunction backoff = RetryPolicy::backoffMillis;

    // ==================== 提交 ====================

    /**
     * 提交一次消息处置的结果：记录日志并异步推送上级平台。
     *
     * @return 消息日志行；没有产出统一消息时返回 null
     */
    public ZaSysMessage submit(ProcessInfo info) {
        if (!prepare(info)) {
            return null;
        }
        List<ZaSysMessage> rows = Collections.emptyList();
        try {
            rows = messageService.logEach(info);
        } catch (Exception e) {
            // 日志库写不进去（磁盘满、库被锁）时消息照常推送，只是没有记录、也无法重试
            log.error("消息日志写入失败，本条消息仍会推送上级平台: {}", e.getMessage());
        }
        if (rows == null || rows.isEmpty()) {
            for (Message message : info.getMsgList()) {
                if (message != null) {
                    dispatch(null, MessageEnvelopes.toJson(message));
                }
            }
            return null;
        }
        ZaSysMessage first = null;
        for (ZaSysMessage row : rows) {
            if (first == null) {
                first = row;
            }
            // 每条统一消息单独推送、单独记推送状态
            dispatch(row.getId(), row.getUnifiedContent());
        }
        return first;
    }

    /**
     * 只记录、不推送（反控记录等不需要同步上级的消息）。
     */
    public ZaSysMessage record(ProcessInfo info) {
        if (!prepare(info)) {
            return null;
        }
        try {
            List<ZaSysMessage> rows = messageService.logEach(info);
            return rows == null || rows.isEmpty() ? null : rows.get(0);
        } catch (Exception e) {
            log.error("消息日志写入失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 提交一条不在插件处置流程里产生的消息（定时同步、接口回调、旧事件模型等）。
     *
     * @param rawContent 原始报文；为空时用统一消息本身作为记录内容
     */
    public ZaSysMessage submitStandalone(Message message, String rawContent) {
        if (message == null) {
            return null;
        }
        ProcessInfo info = new ProcessInfo();
        Date now = new Date();
        info.setStartTime(now);
        info.setEndTime(now);
        info.setMsgList(Collections.singletonList(message));
        info.setUnifiedContent(MessageEnvelopes.toJson(message));
        info.setContent(rawContent == null || rawContent.isEmpty() ? info.getUnifiedContent() : rawContent);
        if (message.getDevice() != null && message.getDevice().getDeviceId() > 0) {
            try {
                info.setDevice(deviceService.selectZaSysDeviceById(message.getDevice().getDeviceId()));
            } catch (Exception e) {
                log.debug("查询消息所属设备失败: {}", e.getMessage());
            }
        }
        return submit(info);
    }

    /**
     * 级联上来的统一信封已经是 JSON，按原文投递给本机上级，不再改写，也不再向级联回推。
     */
    public ZaSysMessage forwardRaw(String envelopeJson) {
        if (envelopeJson == null || envelopeJson.isEmpty()) {
            return null;
        }
        ProcessInfo info = new ProcessInfo();
        Date now = new Date();
        info.setStartTime(now);
        info.setEndTime(now);
        info.setContent(envelopeJson);
        info.setUnifiedContent(envelopeJson);
        Message shell = new Message();
        try {
            com.alibaba.fastjson2.JSONObject obj = com.alibaba.fastjson2.JSON.parseObject(envelopeJson);
            shell.setType(obj == null ? MessageConstants.MSG_TYPE_EVENT : obj.getString("type"));
        } catch (Exception ignore) {
            shell.setType(MessageConstants.MSG_TYPE_EVENT);
        }
        info.setMsgList(Collections.singletonList(shell));
        ZaSysMessage row = null;
        try {
            row = messageService.log(info);
        } catch (Exception e) {
            log.error("级联消息日志写入失败，仍会推送上级平台: {}", e.getMessage());
        }
        dispatch(row == null ? null : row.getId(), envelopeJson);
        return row;
    }

    private boolean prepare(ProcessInfo info) {
        if (info == null || CollUtil.isEmpty(info.getMsgList())) {
            return false;
        }
        String stored = MessageEnvelopes.toStoredJson(info.getMsgList());
        if (stored == null) {
            return false;
        }
        info.setUnifiedContent(stored);
        if (info.getEndTime() == null) {
            info.setEndTime(new Date());
        }
        return true;
    }

    // ==================== 推送 ====================

    private void dispatch(Long rowId, String unifiedJson) {
        if (!upstreamService.hasUpstreams()) {
            // 没有启用的上级平台：消息保持“待同步”
            return;
        }
        try {
            executor.execute(() -> deliver(rowId, unifiedJson, null, 0, false));
        } catch (RejectedExecutionException e) {
            log.warn("推送队列已满（{}），消息 {} 转入自动重试", QUEUE_CAPACITY, rowId);
            if (rowId != null) {
                recordFailure(rowId, "推送队列已满，等待自动重试");
                scheduleRetry(rowId, 0, backoff.applyAsLong(0));
            }
        }
    }

    /**
     * @param attemptsMade 这条消息已经重试过的次数
     * @param retry        本次是否为重试
     */
    private void deliver(Long rowId, String unifiedJson, Collection<String> upstreamCodes, int attemptsMade, boolean retry) {
        try {
            List<ZaUpstreamService.UpstreamPushResult> results = upstreamService.pushToUpstreams(unifiedJson, upstreamCodes);
            if (results.isEmpty() || rowId == null) {
                return;
            }
            Integer status = messageService.recordPushResults(rowId, results, retry);
            if (status == 0) {
                scheduleRetry(rowId, attemptsMade, backoff.applyAsLong(attemptsMade));
            }
        } catch (Exception e) {
            log.error("消息 {} 推送处理异常: {}", rowId, e.getMessage(), e);
        }
    }

    private void recordFailure(Long rowId, String reason) {
        try {
            ZaUpstreamService.UpstreamPushResult result = new ZaUpstreamService.UpstreamPushResult();
            result.setUpstreamName("-");
            result.setPushType("queue");
            result.setTarget("本机推送队列");
            result.setSuccess(false);
            result.setError(reason);
            messageService.recordPushResults(rowId, Collections.singletonList(result), false);
        } catch (Exception e) {
            log.warn("记录消息 {} 推送失败状态出错: {}", rowId, e.getMessage());
        }
    }

    // ==================== 自动重试 ====================

    private void scheduleRetry(Long rowId, int attemptsMade, long delayMillis) {
        refreshConfig();
        if (rowId == null || !retryEnabled || attemptsMade >= retryMax) {
            return;
        }
        if (retryQueue.size() >= RETRY_CAPACITY) {
            log.warn("重试队列已满（{}），消息 {} 不再自动重试，可在消息页人工重推", RETRY_CAPACITY, rowId);
            return;
        }
        if (scheduledRetries.add(rowId)) {
            retryQueue.add(new RetryEntry(rowId, attemptsMade, delayMillis));
        }
    }

    /**
     * 取出到期的重试任务交给推送线程；启动一段时间后做一次重启恢复。
     */
    @Scheduled(fixedDelay = 5000L, initialDelay = 15000L)
    public void drainRetries() {
        if (!recovered && TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos) >= RECOVER_DELAY_MILLIS
                && upstreamService.hasUpstreams()) {
            recovered = true;
            try {
                recoverAfterRestart();
            } catch (Exception e) {
                log.warn("恢复未送达消息失败: {}", e.getMessage());
            }
        }
        RetryEntry entry;
        while ((entry = retryQueue.poll()) != null) {
            scheduledRetries.remove(entry.messageId);
            final RetryEntry due = entry;
            try {
                executor.execute(() -> retry(due));
            } catch (RejectedExecutionException e) {
                // 推送队列还堵着，稍后再排
                scheduleRetry(due.messageId, due.attemptsMade, RetryPolicy.BASE_MILLIS);
                return;
            }
        }
    }

    private void retry(RetryEntry entry) {
        try {
            if (!upstreamService.hasUpstreams()) {
                return;
            }
            ZaSysMessage row = messageService.selectZaSysMessageById(entry.messageId);
            // 消息已删除，或已被人工重推成功
            if (row == null || row.getSendStatus() == 1) {
                return;
            }
            String unified = row.getUnifiedContent();
            if (unified == null || unified.isEmpty()) {
                return;
            }
            // 只补推上次失败的通道；查不到失败通道（如队列溢出、从未推送）时推全部
            List<String> codes = messageService.failedUpstreamCodes(entry.messageId);
            deliver(entry.messageId, unified, codes, entry.attemptsMade + 1, true);
        } catch (Exception e) {
            log.error("消息 {} 自动重试异常: {}", entry.messageId, e.getMessage(), e);
        }
    }

    /**
     * 重启恢复：内存里的重试计划随进程丢失，从消息日志里把最近没送达的消息重新排上。
     */
    private void recoverAfterRestart() {
        refreshConfig();
        if (!retryEnabled) {
            return;
        }
        long now = System.currentTimeMillis();
        int restored = 0;
        long stagger = 5000L;
        for (ZaSysMessage row : messageService.selectRecoverCandidates(false, 500)) {
            int made = row.getRetryCount() == null ? 0 : row.getRetryCount();
            if (row.getCreateTime() == null || now - row.getCreateTime().getTime() > RECOVER_FAILED_WINDOW_MILLIS
                    || made >= retryMax) {
                continue;
            }
            scheduleRetry(row.getId(), made, stagger);
            stagger += 100L;
            restored++;
        }
        // 重启前已落库但还没来得及推送的消息
        for (ZaSysMessage row : messageService.selectRecoverCandidates(true, 200)) {
            if (row.getCreateTime() == null) {
                continue;
            }
            long created = row.getCreateTime().getTime();
            if (created >= startedAt || startedAt - created > RECOVER_PENDING_WINDOW_MILLIS) {
                continue;
            }
            scheduleRetry(row.getId(), 0, stagger);
            stagger += 100L;
            restored++;
        }
        if (restored > 0) {
            log.info("重启恢复：{} 条未送达消息已重新进入自动重试", restored);
        }
    }

    private void refreshConfig() {
        long now = System.nanoTime();
        if (configLoaded && now - configLoadedNanos < TimeUnit.MILLISECONDS.toNanos(CONFIG_CACHE_MILLIS)) {
            return;
        }
        configLoadedNanos = now;
        configLoaded = true;
        try {
            String enabled = configService.selectConfigByKey(KEY_RETRY_ENABLED);
            retryEnabled = enabled == null || enabled.trim().isEmpty() || !"false".equalsIgnoreCase(enabled.trim());
        } catch (Exception e) {
            // 读不到配置时沿用当前值
        }
        try {
            String max = configService.selectConfigByKey(KEY_RETRY_MAX);
            if (max != null && !max.trim().isEmpty()) {
                retryMax = Math.max(0, Math.min(20, Integer.parseInt(max.trim())));
            }
        } catch (Exception e) {
            // 配置不是数字或读不到时沿用当前值
        }
    }

    /** 投递运行状态（供管理页展示） */
    public Map<String, Object> status() {
        refreshConfig();
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("queued", executor.getQueue().size());
        status.put("retryPending", retryQueue.size());
        status.put("retryEnabled", retryEnabled);
        status.put("retryMax", retryMax);
        return status;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
        try {
            // 给已排队的消息一点时间发完；没发完的重启后由恢复逻辑补推
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /** 一次待执行的重试 */
    static final class RetryEntry implements Delayed {
        final Long messageId;
        /** 已经重试过的次数 */
        final int attemptsMade;
        /** 到期时刻（System.nanoTime 刻度，不随系统时间调整而变化） */
        final long dueNanos;

        RetryEntry(Long messageId, int attemptsMade, long delayMillis) {
            this.messageId = messageId;
            this.attemptsMade = attemptsMade;
            this.dueNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0L, delayMillis));
        }

        @Override
        public long getDelay(TimeUnit unit) {
            return unit.convert(dueNanos - System.nanoTime(), TimeUnit.NANOSECONDS);
        }

        @Override
        public int compareTo(Delayed other) {
            if (other instanceof RetryEntry) {
                // nanoTime 可能溢出，按差值比较
                return Long.signum(dueNanos - ((RetryEntry) other).dueNanos);
            }
            return Long.compare(getDelay(TimeUnit.MILLISECONDS), other.getDelay(TimeUnit.MILLISECONDS));
        }
    }
}
