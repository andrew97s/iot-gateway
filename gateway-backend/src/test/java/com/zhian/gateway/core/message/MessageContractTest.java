package com.zhian.gateway.core.message;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.consts.MessageConstants;
import com.zhian.gateway.core.message.bo.DeviceStatePayload;
import com.zhian.gateway.core.message.bo.GatewayIdentity;
import com.zhian.gateway.core.message.bo.Message;
import com.zhian.gateway.core.message.bo.MessageEnvelopes;
import com.zhian.gateway.core.message.builder.LegacyMessageAdapter;
import com.zhian.gateway.core.message.builder.MessageBuilder;
import com.zhian.gateway.sys.domain.ZaAlarmType;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.third.vo.ControlVo;
import com.zhian.gateway.third.vo.MqMessage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 北向统一消息契约：不同来源（新插件、旧事件模型、反控、设备状态）产出的都是同一种信封。
 */
class MessageContractTest {

    @BeforeAll
    static void fixGatewayCode() {
        GatewayIdentity.fix("GW-TEST-01");
    }

    @AfterAll
    static void releaseGatewayCode() {
        GatewayIdentity.fix(null);
    }

    private static ZaSysDevice device() {
        ZaSysDevice device = new ZaSysDevice();
        device.setId(1001L);
        device.setCode("SMOKE-01");
        device.setName("一层烟感");
        device.setNet("NET-A");
        device.setType("smoke-detector");
        device.setOnline("1");
        device.setPfCode("jb");
        return device;
    }

    private static void assertEnvelope(JSONObject json, String type) {
        assertNotNull(json.getString("id"), "信封必须有 id");
        assertEquals(type, json.getString("type"));
        assertEquals("GW-TEST-01", json.getString("gatewayCode"));
        assertEquals("1.0", json.getString("version"));
        assertTrue(json.getLongValue("timestamp") > 0);
        assertNotNull(json.getJSONObject("device"));
        assertNotNull(json.getJSONObject("payload"));
    }

    @Test
    void alarmEnvelopeCarriesGatewayCodeAndStandardAlarm() {
        ZaAlarmType fire = new ZaAlarmType();
        fire.setCode("fire");
        fire.setName("火警");
        fire.setType(4);

        JSONObject json = JSON.parseObject(MessageEnvelopes.toJson(
                MessageBuilder.buildAlarm(device(), fire, "一层烟感报警", "http://img/1.jpg")));

        assertEnvelope(json, MessageConstants.MSG_TYPE_ALARM);
        assertEquals("SMOKE-01", json.getJSONObject("device").getString("code"));
        JSONObject payload = json.getJSONObject("payload");
        assertEquals("fire", payload.getString("code"));
        assertEquals("火警", payload.getString("name"));
        assertEquals("active", payload.getString("state"));
        assertEquals("http://img/1.jpg", payload.getString("picUrl"));
    }

    @Test
    void deviceStateIsItsOwnMessageTypeNotAnAlarm() {
        JSONObject offline = JSON.parseObject(MessageEnvelopes.toJson(
                MessageBuilder.buildDeviceState(device(), "0", "心跳超时")));

        assertEnvelope(offline, MessageConstants.MSG_TYPE_DEVICE_OFFLINE);
        assertEquals("0", offline.getJSONObject("payload").getString("online"));
        assertEquals("心跳超时", offline.getJSONObject("payload").getString("reason"));
        // 信封里的设备在线状态与本次变化一致
        assertEquals("0", offline.getJSONObject("device").getString("online"));

        JSONObject online = JSON.parseObject(MessageEnvelopes.toJson(
                MessageBuilder.buildDeviceState(device(), "1", null)));
        assertEnvelope(online, MessageConstants.MSG_TYPE_DEVICE_ONLINE);
    }

    @Test
    void controlRecordsRealResultAndCommandId() {
        ControlVo vo = new ControlVo();
        vo.setEventId("CMD-42");
        vo.setCommand(ControlVo.CMD_RESET);
        vo.setValue("1");

        JSONObject failed = JSON.parseObject(MessageEnvelopes.toJson(
                MessageBuilder.buildControl(device(), vo, R.error("设备无响应"))));
        assertEnvelope(failed, MessageConstants.MSG_TYPE_CONTROL);
        JSONObject payload = failed.getJSONObject("payload");
        assertEquals("CMD-42", payload.getString("commandId"));
        assertEquals("reset", payload.getString("cmd"));
        assertEquals("failed", payload.getString("result"));
        assertEquals("设备无响应", payload.getString("msg"));

        JSONObject ok = JSON.parseObject(MessageEnvelopes.toJson(
                MessageBuilder.buildControl(device(), vo, R.success("操作成功", "rtsp://x"))));
        assertEquals("success", ok.getJSONObject("payload").getString("result"));
        assertEquals("rtsp://x", ok.getJSONObject("payload").getString("data"));

        // 没有返回结果也算失败，而不是写一个占位字符串
        JSONObject none = JSON.parseObject(MessageEnvelopes.toJson(MessageBuilder.buildControl(null, vo, null)));
        assertEquals("failed", none.getJSONObject("payload").getString("result"));
        assertNotNull(none.getJSONObject("device"));
    }

    @Test
    void storedArrayIsSplitIntoOneEnvelopePerPush() {
        Message a = MessageBuilder.buildDeviceState(device(), "1", null);
        Message b = MessageBuilder.buildDeviceState(device(), "0", null);

        String single = MessageEnvelopes.toStoredJson(Collections.singletonList(a));
        assertTrue(single.startsWith("{"));
        assertEquals(1, MessageEnvelopes.split(single).size());

        String multi = MessageEnvelopes.toStoredJson(Arrays.asList(a, null, b));
        assertTrue(multi.startsWith("["));
        List<String> envelopes = MessageEnvelopes.split(multi);
        assertEquals(2, envelopes.size());
        for (String envelope : envelopes) {
            assertTrue(envelope.startsWith("{"), "推给上级的永远是单个对象");
            assertNotNull(JSON.parseObject(envelope).getString("id"));
        }

        assertTrue(MessageEnvelopes.split(null).isEmpty());
        assertTrue(MessageEnvelopes.split("  ").isEmpty());
        assertNull(MessageEnvelopes.toStoredJson(Collections.emptyList()));
    }

    // ---------- 旧事件模型（MqMessage）适配 ----------

    private static MqMessage.Facility facility() {
        MqMessage.Facility facility = new MqMessage.Facility();
        facility.setCode("CAM-9");
        facility.setName("大门摄像机");
        facility.setType("IPC");
        facility.setNet("NVR-1");
        facility.setPfCode("hikvision");
        facility.setOnLine(true);
        return facility;
    }

    @Test
    void legacyAlarmBecomesTheSameEnvelopeAndKeepsItsId() {
        MqMessage mq = MqMessage.createAlarm(9L, "hk", facility(), "fielddetection", "{\"raw\":1}", "http://img/a.jpg");
        mq.setUuid("UUID-1");

        JSONObject json = JSON.parseObject(MessageEnvelopes.toJson(LegacyMessageAdapter.convert(mq, null)));

        assertEnvelope(json, MessageConstants.MSG_TYPE_ALARM);
        assertEquals("UUID-1", json.getString("id"), "幂等键沿用旧消息的 uuid");
        assertEquals(mq.getTime().getTime(), json.getLongValue("timestamp"));
        assertEquals(9L, json.getJSONObject("device").getLongValue("deviceId"));
        assertEquals("CAM-9", json.getJSONObject("device").getString("code"));
        assertEquals("1", json.getJSONObject("device").getString("online"));
        assertEquals("fielddetection", json.getJSONObject("payload").getString("code"));
        assertEquals("active", json.getJSONObject("payload").getString("state"));
        assertEquals("http://img/a.jpg", json.getJSONObject("payload").getString("picUrl"));
    }

    @Test
    void legacyAlarmCancelBecomesRecoveredState() {
        MqMessage mq = MqMessage.createAlarm(9L, "hk", facility(), "cancel:误报|fire", null);

        JSONObject payload = JSON.parseObject(MessageEnvelopes.toJson(LegacyMessageAdapter.convert(mq, null)))
                .getJSONObject("payload");

        assertEquals("fire", payload.getString("code"));
        assertEquals("recovered", payload.getString("state"));
        assertEquals("误报", payload.getString("desc"));
    }

    @Test
    void legacyBusinessBecomesTelemetryOrRawEvent() {
        MqMessage.Facility f = facility();
        f.setRssi(-71);
        MqMessage withMetrics = MqMessage.createBusiness(9L, "hk", f, "{\"metrics\":{\"pressure\":0.42}}");
        JSONObject telemetry = JSON.parseObject(MessageEnvelopes.toJson(LegacyMessageAdapter.convert(withMetrics, null)));
        assertEnvelope(telemetry, MessageConstants.MSG_TYPE_TELEMETRY);
        assertEquals(2, telemetry.getJSONObject("payload").getJSONArray("telemetries").size());
        JSONObject rssi = telemetry.getJSONObject("payload").getJSONArray("telemetries").getJSONObject(0);
        assertEquals("rssi", rssi.getString("code"));
        assertEquals("-71", rssi.getString("value"));

        // 解析不出监测项时不丢数据：原文透传
        MqMessage opaque = MqMessage.createBusiness(9L, "hk", facility(), "vendor-binary-frame");
        JSONObject raw = JSON.parseObject(MessageEnvelopes.toJson(LegacyMessageAdapter.convert(opaque, null)));
        assertEnvelope(raw, MessageConstants.MSG_TYPE_EVENT);
        assertEquals("vendor-binary-frame", raw.getJSONObject("payload").getString("raw"));
    }

    @Test
    void legacyDeviceEventsMapToDeviceMessageTypes() {
        MqMessage add = MqMessage.createDevice(9L, "hk", facility(), null);
        add.setEventType(MqMessage.DEVICE_ADD);
        assertEquals(MessageConstants.MSG_TYPE_DEVICE_ADD, LegacyMessageAdapter.convert(add, null).getType());

        MqMessage remove = MqMessage.createDevice(9L, "hk", facility(), null);
        remove.setEventType(MqMessage.DEVICE_REMOVE);
        assertEquals(MessageConstants.MSG_TYPE_DEVICE_DEL, LegacyMessageAdapter.convert(remove, null).getType());

        MqMessage update = MqMessage.createDevice(9L, "hk", facility(), null);
        update.setEventType(MqMessage.DEVICE_UPDATE);
        assertEquals(MessageConstants.MSG_TYPE_DEVICE_UPD, LegacyMessageAdapter.convert(update, null).getType());

        MqMessage offline = MqMessage.createDevice(9L, "hk", facility(), null);
        offline.setEventType("offline");
        Message state = LegacyMessageAdapter.convert(offline, null);
        assertEquals(MessageConstants.MSG_TYPE_DEVICE_OFFLINE, state.getType());
        assertFalse("1".equals(((DeviceStatePayload) state.getPayload()).getOnline()));
    }
}
