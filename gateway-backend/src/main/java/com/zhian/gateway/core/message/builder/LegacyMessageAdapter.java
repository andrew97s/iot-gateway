package com.zhian.gateway.core.message.builder;

import com.alibaba.fastjson2.JSONObject;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.consts.MessageConstants;
import com.zhian.gateway.core.message.bo.AlarmPayload;
import com.zhian.gateway.core.message.bo.Message;
import com.zhian.gateway.core.message.bo.TelemetryPayload;
import com.zhian.gateway.sys.domain.ZaAlarmType;
import com.zhian.gateway.sys.domain.ZaDeviceType;
import com.zhian.gateway.sys.domain.ZaMonitorType;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.service.TypeMappingService;
import com.zhian.gateway.third.vo.MqMessage;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 旧事件模型（{@link MqMessage}）到统一消息（{@link Message}）的适配。
 *
 * 还没迁到 MessageBuilder 的插件（大华、海康、ROC、读卡器等）仍然产出 MqMessage，
 * 在推送边界统一转成同一种信封，上级平台只会看到一种消息格式。
 */
public final class LegacyMessageAdapter {

    private static final String ALARM_CANCEL_PREFIX = "cancel:";

    private LegacyMessageAdapter() {
    }

    /**
     * @param mapping 类型映射服务；为 null 时不做厂商类型到标准类型的映射，按原始编码透传
     */
    public static Message convert(MqMessage mq, TypeMappingService mapping) {
        String pfCode = pfCodeOf(mq);
        ZaSysDevice device = toDevice(mq, pfCode, mapping);
        String event = mq.getEvent() == null ? "" : mq.getEvent();

        Message message;
        switch (event) {
            case MqMessage.EVENT_ALARM:
                message = alarm(mq, device, pfCode, mapping);
                break;
            case MqMessage.EVENT_BUSINESS:
                message = telemetry(mq, device, pfCode, mapping);
                break;
            case MqMessage.EVENT_DEVICE:
                message = device(mq, device);
                break;
            default:
                message = MessageBuilder.buildRaw(device, event, mq.getMsgData());
        }

        // 幂等键沿用插件生成的 uuid，重推时保持不变
        if (StringUtils.isNotEmpty(mq.getUuid())) {
            message.setId(mq.getUuid());
        }
        if (mq.getTime() != null) {
            message.setTimestamp(mq.getTime().getTime());
        }
        return message;
    }

    private static String pfCodeOf(MqMessage mq) {
        if (mq.getFacility() != null && StringUtils.isNotEmpty(mq.getFacility().getPfCode())) {
            return mq.getFacility().getPfCode();
        }
        return mq.getProtocol();
    }

    private static ZaSysDevice toDevice(MqMessage mq, String pfCode, TypeMappingService mapping) {
        ZaSysDevice device = new ZaSysDevice();
        device.setId(mq.getDeviceId());
        device.setPfCode(pfCode);
        MqMessage.Facility f = mq.getFacility();
        if (f == null) {
            return device;
        }
        device.setCode(f.getCode());
        device.setName(f.getName());
        device.setModel(f.getModel());
        device.setNet(f.getNet());
        device.setOnline(f.isOnline() ? "1" : "0");
        device.setType(f.getType());
        // 厂商设备类型 → 标准设备类型
        if (mapping != null && StringUtils.isNotEmpty(f.getType())) {
            Optional<ZaDeviceType> std = mapping.resolveDeviceType(pfCode, f.getType());
            if (std.isPresent()) {
                device.setType(std.get().getCode());
            }
        }
        return device;
    }

    private static Message alarm(MqMessage mq, ZaSysDevice device, String pfCode, TypeMappingService mapping) {
        String rawType = mq.getEventType();
        String state = AlarmPayload.STATE_ACTIVE;
        String desc = null;
        // 旧约定：插件用 "cancel:<原因>|<告警码>" 表达告警撤销
        if (rawType != null && rawType.startsWith(ALARM_CANCEL_PREFIX)) {
            state = AlarmPayload.STATE_RECOVERED;
            String rest = rawType.substring(ALARM_CANCEL_PREFIX.length());
            int idx = rest.indexOf('|');
            if (idx >= 0) {
                desc = rest.substring(0, idx);
                rawType = rest.substring(idx + 1);
            } else {
                rawType = rest;
            }
        }

        ZaAlarmType alarmType = null;
        if (mapping != null && StringUtils.isNotEmpty(rawType)) {
            alarmType = mapping.resolveAlarmType(pfCode, rawType).orElse(null);
        }
        if (alarmType == null) {
            // 未配置映射时保留原始告警码，方便上级平台与运维排查
            alarmType = new ZaAlarmType();
            alarmType.setCode(rawType);
            alarmType.setName(rawType);
        }
        if (desc == null) {
            desc = alarmType.getName();
        }
        return MessageBuilder.buildAlarm(device, alarmType, desc, mq.getImageUrl(), state);
    }

    private static Message telemetry(MqMessage mq, ZaSysDevice device, String pfCode, TypeMappingService mapping) {
        List<TelemetryPayload.Telemetry> telemetries = new ArrayList<>();
        MqMessage.Facility f = mq.getFacility();
        if (f != null) {
            addTelemetry(telemetries, pfCode, "rssi", f.getRssi(), mapping);
            addTelemetry(telemetries, pfCode, "voltage", f.getVoltage(), mapping);
            addTelemetry(telemetries, pfCode, "temperature", f.getTemperature(), mapping);
        }
        // 旧约定：msgData 为 {"metrics":{"别名":值,...}} 时逐项映射
        if (StringUtils.isNotEmpty(mq.getMsgData())) {
            try {
                JSONObject metrics = JSONObject.parseObject(mq.getMsgData()).getJSONObject("metrics");
                if (metrics != null) {
                    for (String alias : metrics.keySet()) {
                        addTelemetry(telemetries, pfCode, alias, metrics.get(alias), mapping);
                    }
                }
            } catch (Exception ignore) {
                // msgData 不是 JSON，下面按原文透传
            }
        }
        if (telemetries.isEmpty()) {
            // 解析不出任何监测项时不丢数据，原文交给上级
            return MessageBuilder.buildRaw(device, MqMessage.EVENT_BUSINESS, mq.getMsgData());
        }
        return MessageBuilder.buildTelemetry(device, telemetries);
    }

    private static void addTelemetry(List<TelemetryPayload.Telemetry> list, String pfCode, String alias,
                                     Object value, TypeMappingService mapping) {
        if (value == null) {
            return;
        }
        ZaMonitorType type = mapping == null ? null : mapping.resolveMonitorType(pfCode, alias).orElse(null);
        if (type != null) {
            list.add(MessageBuilder.builderTelemetry(type, String.valueOf(value), null));
            return;
        }
        // 未配置映射时按别名透传
        list.add(TelemetryPayload.Telemetry.builder()
                .channel(1)
                .code(alias)
                .name(alias)
                .value(String.valueOf(value))
                .timestamp(System.currentTimeMillis())
                .build());
    }

    private static Message device(MqMessage mq, ZaSysDevice device) {
        String eventType = mq.getEventType() == null ? "" : mq.getEventType();
        switch (eventType) {
            case MqMessage.DEVICE_ADD:
            case "add":
                return MessageBuilder.buildDevice(device, MessageConstants.MSG_TYPE_DEVICE_ADD, null);
            case MqMessage.DEVICE_REMOVE:
            case "del":
                return MessageBuilder.buildDevice(device, MessageConstants.MSG_TYPE_DEVICE_DEL, null);
            case "online":
                return MessageBuilder.buildDeviceState(device, "1", null);
            case "offline":
                return MessageBuilder.buildDeviceState(device, "0", null);
            default:
                return MessageBuilder.buildDevice(device, MessageConstants.MSG_TYPE_DEVICE_UPD, null);
        }
    }
}
