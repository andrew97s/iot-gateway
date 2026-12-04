package com.zhian.gateway.sys.utils;

import com.zhian.gateway.core.message.constants.MessageConstants;
import com.zhian.gateway.core.message.sync.RetryPolicy;
import com.zhian.gateway.sys.domain.vo.ZaSysMessageVo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 消息列表摘要 / 反控徽标按统一信封解析；历史格式仍能显示。
 */
class MessageViewHelperTest {

    private static ZaSysMessageVo row(String type, String unified, String content) {
        ZaSysMessageVo msg = new ZaSysMessageVo();
        msg.setId(55L);
        msg.setType(type);
        msg.setUnifiedContent(unified);
        msg.setContent(content);
        return msg;
    }

    @Test
    void alarmSummaryUsesNameAndDescription() {
        ZaSysMessageVo msg = row(MessageConstants.ALARM,
                "{\"id\":\"M1\",\"type\":\"alarm\",\"payload\":{\"code\":\"fire\",\"name\":\"火警\",\"desc\":\"一层烟感报警\",\"state\":\"active\"}}",
                "raw");
        MessageViewHelper.enrich(msg);

        assertEquals("M1", msg.getMessageId());
        assertEquals("火警：一层烟感报警", msg.getSummary());
    }

    @Test
    void telemetrySummaryListsValuesFromTelemetries() {
        ZaSysMessageVo msg = row(MessageConstants.TELEMETRY,
                "{\"id\":\"M2\",\"type\":\"telemetry\",\"payload\":{\"telemetries\":["
                        + "{\"code\":\"pressure\",\"name\":\"压力\",\"value\":\"0.42\",\"unit\":\"MPa\"},"
                        + "{\"code\":\"battery\",\"name\":\"电量\",\"value\":\"87\",\"unit\":\"%\"}]}}",
                "raw");
        MessageViewHelper.enrich(msg);

        assertEquals("压力 0.42MPa / 电量 87%", msg.getSummary());
    }

    @Test
    void deviceStateAndDeviceInfoSummaries() {
        ZaSysMessageVo offline = row(MessageConstants.DEVICE_OFFLINE,
                "{\"id\":\"M3\",\"type\":\"device_offline\",\"payload\":{\"online\":\"0\",\"reason\":\"心跳超时\"}}", "raw");
        MessageViewHelper.enrich(offline);
        assertEquals("设备离线 · 心跳超时", offline.getSummary());

        ZaSysMessageVo add = row(MessageConstants.DEVICE_ADD,
                "{\"id\":\"M4\",\"type\":\"device_add\",\"payload\":{\"action\":\"device_add\",\"code\":\"D1\"}}", "raw");
        MessageViewHelper.enrich(add);
        assertEquals("设备新增", add.getSummary());
    }

    @Test
    void multipleEnvelopesAreCounted() {
        ZaSysMessageVo msg = row(MessageConstants.ALARM,
                "[{\"id\":\"M5\",\"type\":\"alarm\",\"payload\":{\"name\":\"故障\"}},"
                        + "{\"id\":\"M6\",\"type\":\"device_offline\",\"payload\":{\"online\":\"0\"}}]", "raw");
        MessageViewHelper.enrich(msg);

        assertEquals("M5", msg.getMessageId());
        assertEquals("故障 等 2 条", msg.getSummary());
    }

    @Test
    void controlBadgeReflectsRealResult() {
        ZaSysMessageVo ok = row(MessageConstants.CONTROL,
                "{\"id\":\"C1\",\"type\":\"control\",\"payload\":{\"commandId\":\"CMD-1\",\"cmd\":\"reset\",\"result\":\"success\"}}",
                "{\"commandId\":\"CMD-1\",\"command\":\"reset\"}");
        MessageViewHelper.enrich(ok);
        assertEquals("指令 reset", ok.getSummary());
        assertEquals("C1", ok.getMessageId());

        ZaSysMessageVo failed = row(MessageConstants.CONTROL,
                "{\"id\":\"C2\",\"type\":\"control\",\"payload\":{\"cmd\":\"mute\",\"params\":\"1\",\"result\":\"failed\",\"msg\":\"设备无响应\"}}",
                "{\"command\":\"mute\"}");
        MessageViewHelper.enrich(failed);
        assertEquals("指令 mute(1) · 设备无响应", failed.getSummary());
    }

    @Test
    void historicControlRowsStillRender() {
        // 旧记录：unified_content 是接口返回体，指令在 content 里
        ZaSysMessageVo legacyOk = row(MessageConstants.CONTROL, "{\"code\":200,\"msg\":\"操作成功\"}",
                "{\"eventId\":\"E-9\",\"command\":\"stream\",\"value\":\"rtsp_main\"}");
        MessageViewHelper.enrich(legacyOk);
        assertEquals("指令 stream(rtsp_main)", legacyOk.getSummary());
        assertEquals("E-9", legacyOk.getMessageId());

        assertFalse(MessageViewHelper.controlSucceeded("{\"code\":500,\"msg\":\"失败\"}"));
        assertFalse(MessageViewHelper.controlSucceeded("not json"));
        assertFalse(MessageViewHelper.controlSucceeded(null));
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
