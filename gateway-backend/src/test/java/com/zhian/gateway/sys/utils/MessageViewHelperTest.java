package com.zhian.gateway.sys.utils;

import com.zhian.gateway.core.message.MessageCodes;
import com.zhian.gateway.core.message.sync.RetryPolicy;
import com.zhian.gateway.sys.domain.ZaSysMessage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 消息列表摘要 / 反控徽标按统一信封解析；历史格式仍能显示。
 */
class MessageViewHelperTest {

    private static ZaSysMessage row(int type, String unified, String content) {
        ZaSysMessage msg = new ZaSysMessage();
        msg.setId(55L);
        msg.setType(type);
        msg.setUnifiedContent(unified);
        msg.setContent(content);
        return msg;
    }

    @Test
    void alarmSummaryUsesNameAndDescription() {
        ZaSysMessage msg = row(MessageCodes.ALARM,
                "{\"id\":\"M1\",\"type\":\"alarm\",\"payload\":{\"code\":\"fire\",\"name\":\"火警\",\"desc\":\"一层烟感报警\",\"state\":\"active\"}}",
                "raw");
        MessageViewHelper.enrich(msg, 1, null);

        assertEquals("M1", msg.getMessageId());
        assertEquals("火警：一层烟感报警", msg.getSummary());
        assertEquals("待同步", msg.getSyncLabel());
    }

    @Test
    void telemetrySummaryListsValuesFromTelemetries() {
        ZaSysMessage msg = row(MessageCodes.TELEMETRY,
                "{\"id\":\"M2\",\"type\":\"telemetry\",\"payload\":{\"telemetries\":["
                        + "{\"code\":\"pressure\",\"name\":\"压力\",\"value\":\"0.42\",\"unit\":\"MPa\"},"
                        + "{\"code\":\"battery\",\"name\":\"电量\",\"value\":\"87\",\"unit\":\"%\"}]}}",
                "raw");
        MessageViewHelper.enrich(msg, 1, null);

        assertEquals("压力 0.42MPa / 电量 87%", msg.getSummary());
    }

    @Test
    void deviceStateAndDeviceInfoSummaries() {
        ZaSysMessage offline = row(MessageCodes.DEVICE_OFFLINE,
                "{\"id\":\"M3\",\"type\":\"device_offline\",\"payload\":{\"online\":\"0\",\"reason\":\"心跳超时\"}}", "raw");
        MessageViewHelper.enrich(offline, 1, null);
        assertEquals("设备离线 · 心跳超时", offline.getSummary());

        ZaSysMessage add = row(MessageCodes.DEVICE_ADD,
                "{\"id\":\"M4\",\"type\":\"device_add\",\"payload\":{\"action\":\"device_add\",\"code\":\"D1\"}}", "raw");
        MessageViewHelper.enrich(add, 1, null);
        assertEquals("设备新增", add.getSummary());
    }

    @Test
    void multipleEnvelopesAreCounted() {
        ZaSysMessage msg = row(MessageCodes.ALARM,
                "[{\"id\":\"M5\",\"type\":\"alarm\",\"payload\":{\"name\":\"故障\"}},"
                        + "{\"id\":\"M6\",\"type\":\"device_offline\",\"payload\":{\"online\":\"0\"}}]", "raw");
        MessageViewHelper.enrich(msg, 1, null);

        assertEquals("M5", msg.getMessageId());
        assertEquals("故障 等 2 条", msg.getSummary());
    }

    @Test
    void controlBadgeReflectsRealResult() {
        ZaSysMessage ok = row(MessageCodes.CONTROL,
                "{\"id\":\"C1\",\"type\":\"control\",\"payload\":{\"commandId\":\"CMD-1\",\"cmd\":\"reset\",\"result\":\"success\"}}",
                "{\"commandId\":\"CMD-1\",\"command\":\"reset\"}");
        MessageViewHelper.enrich(ok, 1, null);
        assertEquals("反控成功", ok.getSyncLabel());
        assertEquals("指令 reset", ok.getSummary());
        assertEquals("C1", ok.getMessageId());

        ZaSysMessage failed = row(MessageCodes.CONTROL,
                "{\"id\":\"C2\",\"type\":\"control\",\"payload\":{\"cmd\":\"mute\",\"params\":\"1\",\"result\":\"failed\",\"msg\":\"设备无响应\"}}",
                "{\"command\":\"mute\"}");
        MessageViewHelper.enrich(failed, 1, null);
        assertEquals("反控失败", failed.getSyncLabel());
        assertEquals("指令 mute(1) · 设备无响应", failed.getSummary());
    }

    @Test
    void historicControlRowsStillRender() {
        // 旧记录：unified_content 是接口返回体，指令在 content 里
        ZaSysMessage legacyOk = row(MessageCodes.CONTROL, "{\"code\":200,\"msg\":\"操作成功\"}",
                "{\"eventId\":\"E-9\",\"command\":\"stream\",\"value\":\"rtsp_main\"}");
        MessageViewHelper.enrich(legacyOk, 1, null);
        assertEquals("反控成功", legacyOk.getSyncLabel());
        assertEquals("指令 stream(rtsp_main)", legacyOk.getSummary());
        assertEquals("E-9", legacyOk.getMessageId());

        assertFalse(MessageViewHelper.controlSucceeded("{\"code\":500,\"msg\":\"失败\"}"));
        assertFalse(MessageViewHelper.controlSucceeded("not json"));
        assertFalse(MessageViewHelper.controlSucceeded(null));
    }

    @Test
    void failedRowShowsRetryCount() {
        ZaSysMessage msg = row(MessageCodes.ALARM, "{\"id\":\"M7\",\"type\":\"alarm\",\"payload\":{\"name\":\"火警\"}}", "raw");
        msg.setSendStatus(ZaSysMessage.SEND_STATUS_FAILED);
        msg.setRetryCount(3);
        MessageViewHelper.enrich(msg, 2, null);

        assertEquals("0/2 失败 · 已重试 3 次", msg.getSyncLabel());
    }

    @Test
    void retryBackoffDoublesAndIsCapped() {
        assertEquals(30_000L, RetryPolicy.backoffMillis(0));
        assertEquals(60_000L, RetryPolicy.backoffMillis(1));
        assertEquals(120_000L, RetryPolicy.backoffMillis(2));
        assertEquals(480_000L, RetryPolicy.backoffMillis(4));
        assertEquals(30 * 60_000L, RetryPolicy.backoffMillis(6));
        assertEquals(30 * 60_000L, RetryPolicy.backoffMillis(60));
        assertEquals(30_000L, RetryPolicy.backoffMillis(-1));
        assertTrue(RetryPolicy.backoffMillis(5) <= 30 * 60_000L);
    }
}
