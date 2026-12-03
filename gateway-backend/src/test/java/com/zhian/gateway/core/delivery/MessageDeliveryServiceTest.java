package com.zhian.gateway.core.delivery;

import com.zhian.gateway.core.message.bo.GatewayIdentity;
import com.zhian.gateway.core.message.bo.Message;
import com.zhian.gateway.core.message.bo.MessageEnvelopes;
import com.zhian.gateway.core.message.builder.MessageBuilder;
import com.zhian.gateway.core.message.sync.MessageDeliveryService;
import com.zhian.gateway.sys.service.impl.ZaUpstreamService;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysMessage;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import com.zhian.gateway.sys.service.IZaSysMessageService;
import com.zhian.gateway.system.service.ISysConfigService;
import com.zhian.gateway.core.message.bo.ProcessInfo;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 北向投递流程：先落库、异步推送、失败只补推失败通道、达到上限后停止。
 * 上级通道和消息日志用内存替身，退避时间置 0。
 */
class MessageDeliveryServiceTest {

    /** 上级通道替身：前 failTimes 次推送失败 */
    private static class FakeUpstreams extends ZaUpstreamService {
        volatile boolean configured = true;
        volatile int failTimes;
        final List<String> pushed = new CopyOnWriteArrayList<>();
        final List<List<String>> requestedCodes = new CopyOnWriteArrayList<>();

        @Override
        public boolean hasUpstreams() {
            return configured;
        }

        @Override
        public List<UpstreamPushResult> pushToUpstreams(String unifiedJson, Collection<String> upstreamCodes, boolean force) {
            pushed.add(unifiedJson);
            requestedCodes.add(upstreamCodes == null ? Collections.emptyList() : new ArrayList<>(upstreamCodes));
            UpstreamPushResult result = new UpstreamPushResult();
            result.setUpstreamCode("up-a");
            result.setUpstreamName("上级A");
            result.setPushType("url");
            result.setTarget("http://upstream/a");
            boolean ok = pushed.size() > failTimes;
            result.setSuccess(ok);
            result.setError(ok ? null : "connection refused");
            return Collections.singletonList(result);
        }
    }

    /** 消息日志替身 */
    private static class FakeLog {
        final Map<Long, ZaSysMessage> rows = new ConcurrentHashMap<>();
        final List<Boolean> retryFlags = new CopyOnWriteArrayList<>();
        final AtomicLong ids = new AtomicLong(100);
        volatile boolean failInsert;

        Object handle(String method, Object[] args) {
            switch (method) {
                case "log":
                case "logEach": {
                    if (failInsert) {
                        throw new IllegalStateException("database is locked");
                    }
                    ProcessInfo info = (ProcessInfo) args[0];
                    List<ZaSysMessage> created = new ArrayList<>();
                    List<Message> messages = info.getMsgList();
                    int count = 0;
                    if (messages != null) {
                        for (Message message : messages) {
                            if (message != null) {
                                count++;
                            }
                        }
                    }
                    if (count == 0) {
                        created.add(store(info.getUnifiedContent(), info.getContent(), null));
                    } else {
                        boolean single = count == 1;
                        for (Message message : messages) {
                            if (message == null) {
                                continue;
                            }
                            String unified = single && info.getUnifiedContent() != null
                                    ? info.getUnifiedContent()
                                    : MessageEnvelopes.toJson(message);
                            Long deviceId = message.getDevice() != null && message.getDevice().getDeviceId() > 0
                                    ? message.getDevice().getDeviceId() : null;
                            created.add(store(unified, info.getContent(), deviceId));
                        }
                    }
                    return "log".equals(method) ? (created.isEmpty() ? null : created.get(0)) : created;
                }
                case "recordPushResults": {
                    ZaSysMessage row = rows.get((Long) args[0]);
                    @SuppressWarnings("unchecked")
                    List<ZaUpstreamService.UpstreamPushResult> results = (List<ZaUpstreamService.UpstreamPushResult>) args[1];
                    boolean retry = (Boolean) args[2];
                    retryFlags.add(retry);
                    boolean ok = results.stream().allMatch(ZaUpstreamService.UpstreamPushResult::isSuccess);
                    row.setSendStatus(ok ? ZaSysMessage.SEND_STATUS_SENT : ZaSysMessage.SEND_STATUS_FAILED);
                    if (retry) {
                        row.setRetryCount((row.getRetryCount() == null ? 0 : row.getRetryCount()) + 1);
                    }
                    return row.getSendStatus();
                }
                case "selectZaSysMessageById":
                    return rows.get((Long) args[0]);
                case "failedUpstreamCodes":
                    return Collections.singletonList("up-a");
                case "selectRecoverCandidates":
                    return Collections.emptyList();
                default:
                    return null;
            }
        }

        private ZaSysMessage store(String unified, String content, Long deviceId) {
            ZaSysMessage row = new ZaSysMessage();
            row.setId(ids.incrementAndGet());
            row.setUnifiedContent(unified);
            row.setContent(content);
            row.setDeviceId(deviceId);
            row.setCreateTime(new Date());
            rows.put(row.getId(), row);
            return row;
        }
    }

    private MessageDeliveryService service;
    private FakeUpstreams upstreams;
    private FakeLog log;
    private final Map<String, String> config = new HashMap<>();

    @BeforeAll
    static void fixGatewayCode() {
        GatewayIdentity.fix("GW-TEST-01");
    }

    @AfterAll
    static void releaseGatewayCode() {
        GatewayIdentity.fix(null);
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new MessageDeliveryService();
        upstreams = new FakeUpstreams();
        log = new FakeLog();
        config.clear();
        service.backoff = attempts -> 0L;

        inject("upstreamService", upstreams);
        inject("messageService", proxy(IZaSysMessageService.class, (p, m, a) -> log.handle(m.getName(), a)));
        inject("deviceService", proxy(IZaSysDeviceService.class, (p, m, a) -> null));
        inject("configService", proxy(ISysConfigService.class,
                (p, m, a) -> "selectConfigByKey".equals(m.getName()) ? config.get((String) a[0]) : null));
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    private void inject(String field, Object value) throws Exception {
        Field f = MessageDeliveryService.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(service, value);
    }

    private static ProcessInfo info() {
        ZaSysDevice device = new ZaSysDevice();
        device.setId(7L);
        device.setCode("DEV-7");
        device.setOnline("1");
        Message message = MessageBuilder.buildDeviceState(device, "0", "心跳超时");
        ProcessInfo info = new ProcessInfo();
        info.setStartTime(new Date());
        info.setContent("raw-frame");
        info.setDevice(device);
        info.setMsgList(Collections.singletonList(message));
        return info;
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("等待异步投递超时");
            }
            Thread.sleep(10);
        }
    }

    private int retryPending() {
        return (Integer) service.status().get("retryPending");
    }

    @Test
    void messageIsLoggedFirstThenPushedAndMarkedSent() throws Exception {
        ZaSysMessage row = service.submit(info());

        assertNotNull(row, "提交即落库");
        await(() -> ZaSysMessage.SEND_STATUS_SENT.equals(log.rows.get(row.getId()).getSendStatus()));
        assertEquals(1, upstreams.pushed.size());
        assertTrue(upstreams.pushed.get(0).contains("\"type\":\"device_offline\""));
        assertEquals(Collections.singletonList(false), log.retryFlags);
        assertEquals(0, retryPending());
    }

    @Test
    void failedPushIsRetriedOnlyOnFailedChannelsUntilItSucceeds() throws Exception {
        upstreams.failTimes = 2;

        ZaSysMessage row = service.submit(info());
        await(() -> upstreams.pushed.size() == 1 && retryPending() == 1);
        assertEquals(ZaSysMessage.SEND_STATUS_FAILED, log.rows.get(row.getId()).getSendStatus());

        service.drainRetries();
        await(() -> upstreams.pushed.size() == 2 && retryPending() == 1);

        service.drainRetries();
        await(() -> ZaSysMessage.SEND_STATUS_SENT.equals(log.rows.get(row.getId()).getSendStatus()));

        assertEquals(3, upstreams.pushed.size());
        // 重试推的是同一条消息（id 不变，上级可去重）
        assertEquals(upstreams.pushed.get(0), upstreams.pushed.get(2));
        // 首次推全部通道，重试只推失败的通道
        assertTrue(upstreams.requestedCodes.get(0).isEmpty());
        assertEquals(Collections.singletonList("up-a"), upstreams.requestedCodes.get(1));
        assertEquals(java.util.Arrays.asList(false, true, true), log.retryFlags);
        assertEquals(2, log.rows.get(row.getId()).getRetryCount());
        assertEquals(0, retryPending());
    }

    @Test
    void retriesStopAtConfiguredMaximum() throws Exception {
        config.put(MessageDeliveryService.KEY_RETRY_MAX, "2");
        upstreams.failTimes = Integer.MAX_VALUE;

        ZaSysMessage row = service.submit(info());
        await(() -> upstreams.pushed.size() == 1 && retryPending() == 1);
        service.drainRetries();
        await(() -> upstreams.pushed.size() == 2 && retryPending() == 1);
        service.drainRetries();
        await(() -> upstreams.pushed.size() == 3);

        // 1 次首推 + 2 次重试后不再排队
        Thread.sleep(200);
        service.drainRetries();
        Thread.sleep(200);
        assertEquals(3, upstreams.pushed.size());
        assertEquals(0, retryPending());
        assertEquals(ZaSysMessage.SEND_STATUS_FAILED, log.rows.get(row.getId()).getSendStatus());
    }

    @Test
    void retryCanBeSwitchedOff() throws Exception {
        config.put(MessageDeliveryService.KEY_RETRY_ENABLED, "false");
        upstreams.failTimes = Integer.MAX_VALUE;

        ZaSysMessage row = service.submit(info());
        await(() -> ZaSysMessage.SEND_STATUS_FAILED.equals(log.rows.get(row.getId()).getSendStatus()));

        Thread.sleep(100);
        assertEquals(0, retryPending());
    }

    @Test
    void withoutUpstreamMessageStaysPending() throws Exception {
        upstreams.configured = false;

        ZaSysMessage row = service.submit(info());

        Thread.sleep(100);
        assertNotNull(row);
        assertTrue(upstreams.pushed.isEmpty());
        assertNull(log.rows.get(row.getId()).getSendStatus(), "没有上级时保持待同步");
    }

    @Test
    void oneHandleWithTwoDevicesBecomesTwoMessages() throws Exception {
        ZaSysDevice firstDevice = new ZaSysDevice();
        firstDevice.setId(1L);
        firstDevice.setCode("DEV-A");
        firstDevice.setOnline("1");
        ZaSysDevice secondDevice = new ZaSysDevice();
        secondDevice.setId(2L);
        secondDevice.setCode("DEV-B");
        secondDevice.setOnline("1");
        ProcessInfo info = new ProcessInfo();
        info.setContent("batch-frame");
        info.setMsgList(Arrays.asList(
                MessageBuilder.buildDeviceState(firstDevice, "0", "a"),
                MessageBuilder.buildDeviceState(secondDevice, "1", "b")));

        ZaSysMessage first = service.submit(info);

        assertNotNull(first);
        assertEquals(1L, first.getDeviceId());
        assertEquals(2, log.rows.size());
        assertTrue(log.rows.values().stream().anyMatch(row -> Long.valueOf(2L).equals(row.getDeviceId())));
        await(() -> upstreams.pushed.size() == 2);
        assertTrue(upstreams.pushed.get(0).startsWith("{"));
        assertFalse(upstreams.pushed.get(0).startsWith("["));
        assertTrue(upstreams.pushed.stream().anyMatch(body -> body.contains("\"deviceId\":1")));
        assertTrue(upstreams.pushed.stream().anyMatch(body -> body.contains("\"deviceId\":2")));
    }

    @Test
    void recordOnlyNeverPushes() throws Exception {
        ZaSysMessage row = service.record(info());

        Thread.sleep(100);
        assertNotNull(row);
        assertTrue(upstreams.pushed.isEmpty());
    }

    @Test
    void messageIsStillPushedWhenLogCannotBeWritten() throws Exception {
        log.failInsert = true;

        ZaSysMessage row = service.submit(info());

        assertNull(row);
        await(() -> upstreams.pushed.size() == 1);
        assertTrue(log.retryFlags.isEmpty());
    }

    @Test
    void nothingIsLoggedWhenNoUnifiedMessageWasProduced() {
        ProcessInfo empty = new ProcessInfo();
        empty.setContent("heartbeat");

        assertNull(service.submit(empty));
        assertTrue(log.rows.isEmpty());
        assertFalse(upstreams.pushed.size() > 0);
    }
}
