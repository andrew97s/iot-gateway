package com.zhian.gateway.third.gw;

import com.zhian.gateway.core.message.sync.MessageSyncService;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import com.zhian.gateway.sys.domain.ZaSysUpstream;
import com.zhian.gateway.core.message.sync.sender.MessageSender;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 上级通道：逐条发送、失败计数与熔断。
 */
class UpstreamChannelTest {

    /** 可控的发送器：按需失败，记录收到的每一条消息 */
    private static class FakeSender implements MessageSender {
        final List<String> sent = new ArrayList<>();
        int attempts;
        boolean fail;

        @Override
        public boolean start(ZaSysPlatform platform) {
            return true;
        }

        @Override
        public boolean stop() {
            return true;
        }

        @Override
        public boolean isAlive() {
            return true;
        }

        @Override
        public void send(String message) {
            attempts++;
            if (fail) {
                throw new IllegalStateException("connection refused");
            }
            sent.add(message);
        }
    }

    private static ZaSysUpstream upstream() {
        ZaSysUpstream upstream = new ZaSysUpstream();
        upstream.setCode("up-a");
        upstream.setName("上级A");
        upstream.setPushType(ZaSysUpstream.PUSH_TYPE_URL);
        upstream.setConfig("{\"pushUrl\":\"http://127.0.0.1:1/x\"}");
        return upstream;
    }

    @Test
    void eachEnvelopeIsSentSeparately() {
        FakeSender sender = new FakeSender();
        MessageSyncService.UpstreamChannel channel = new MessageSyncService.UpstreamChannel(upstream(), sender);

        MessageSyncService.UpstreamPushResult result = channel.push(Arrays.asList("{\"id\":\"1\"}", "{\"id\":\"2\"}"), false);

        assertTrue(result.isSuccess());
        assertEquals("up-a", result.getUpstreamCode());
        assertEquals(Arrays.asList("{\"id\":\"1\"}", "{\"id\":\"2\"}"), sender.sent);
    }

    @Test
    void failureIsReportedWithReason() {
        FakeSender sender = new FakeSender();
        sender.fail = true;
        MessageSyncService.UpstreamChannel channel = new MessageSyncService.UpstreamChannel(upstream(), sender);

        MessageSyncService.UpstreamPushResult result = channel.push(Collections.singletonList("{}"), false);

        assertFalse(result.isSuccess());
        assertEquals("connection refused", result.getError());
        assertEquals(1, channel.consecutiveFailures);
    }

    @Test
    void breakerOpensAfterRepeatedFailuresAndStopsHittingTheUpstream() {
        FakeSender sender = new FakeSender();
        sender.fail = true;
        MessageSyncService.UpstreamChannel channel = new MessageSyncService.UpstreamChannel(upstream(), sender);

        for (int i = 0; i < MessageSyncService.BREAKER_THRESHOLD; i++) {
            assertFalse(channel.push(Collections.singletonList("{}"), false).isSuccess());
        }
        assertEquals(MessageSyncService.BREAKER_THRESHOLD, sender.attempts);
        assertTrue(channel.pausedUntil > System.currentTimeMillis());

        // 熔断期间：直接失败，不再真正请求上级
        MessageSyncService.UpstreamPushResult paused = channel.push(Collections.singletonList("{}"), false);
        assertFalse(paused.isSuccess());
        assertTrue(paused.getError().contains("暂停推送"), paused.getError());
        assertEquals(MessageSyncService.BREAKER_THRESHOLD, sender.attempts);

        // 人工重推忽略熔断；一旦成功，通道恢复正常
        sender.fail = false;
        assertTrue(channel.push(Collections.singletonList("{\"id\":\"3\"}"), true).isSuccess());
        assertEquals(0, channel.consecutiveFailures);
        assertEquals(0L, channel.pausedUntil);
        assertTrue(channel.push(Collections.singletonList("{\"id\":\"4\"}"), false).isSuccess());
    }

    @Test
    void closedChannelRejectsPushes() {
        FakeSender sender = new FakeSender();
        MessageSyncService.UpstreamChannel channel = new MessageSyncService.UpstreamChannel(upstream(), sender);
        channel.close();

        MessageSyncService.UpstreamPushResult result = channel.push(Collections.singletonList("{}"), false);

        assertFalse(result.isSuccess());
        assertEquals(0, sender.attempts);
    }
}
