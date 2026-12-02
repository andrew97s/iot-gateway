package com.zhian.gateway.core.message.builder;

import cn.hutool.core.util.StrUtil;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.utils.uuid.SnowflakeIdWorker;
import com.zhian.gateway.consts.MessageConstants;
import com.zhian.gateway.core.message.bo.*;
import com.zhian.gateway.sys.domain.ZaAlarmType;
import com.zhian.gateway.sys.domain.ZaMonitorType;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.third.vo.ControlVo;

import java.util.Collections;
import java.util.List;

/**
 * 全息网关消息builder
 *
 * @author tongwenjin
 * @since 2026/7/20
 */
public class MessageBuilder {

    public static Message buildDevice(ZaSysDevice device, String action, String reason) {
        Message message = buildBasic(device, action);
        DevicePayload payload = new DevicePayload();

        // 设备的增删改查payload
        payload.setAction(action);
        if (device.getId() != null) {
            payload.setDeviceId(device.getId());
        }
        payload.setCode(device.getCode());
        payload.setNet(device.getNet());
        payload.setTypeCode(device.getType());
        payload.setName(device.getName());
        payload.setOnline(device.getOnline());
        payload.setIp(device.getIp());
        payload.setReason(reason);
        message.setPayload(payload);

        return message;
    }

    /**
     * 设备上下线：独立的 device_online / device_offline 消息，不再借用告警（54/55）表达。
     * 信封里的 device.online 同步为变化后的状态。
     */
    public static Message buildDeviceState(ZaSysDevice device, String online, String reason) {
        boolean isOnline = StrUtil.equals(online, DeviceStatePayload.ONLINE);
        Message message = buildBasic(
                device, isOnline ? MessageConstants.MSG_TYPE_DEVICE_ONLINE : MessageConstants.MSG_TYPE_DEVICE_OFFLINE
        );
        message.getDevice().setOnline(isOnline ? DeviceStatePayload.ONLINE : DeviceStatePayload.OFFLINE);

        DeviceStatePayload payload = new DeviceStatePayload();
        payload.setOnline(isOnline ? DeviceStatePayload.ONLINE : DeviceStatePayload.OFFLINE);
        payload.setReason(reason);
        payload.setTimestamp(message.getTimestamp());
        message.setPayload(payload);

        return message;
    }

    public static Message buildAlarm(
            ZaSysDevice device, ZaAlarmType alarm, String desc, String picUrl
    ) {
        return buildAlarm(device, alarm, desc, picUrl, AlarmPayload.STATE_ACTIVE);
    }

    public static Message buildAlarm(
            ZaSysDevice device, ZaAlarmType alarm, String desc, String picUrl, String state
    ) {
        Message message = buildBasic(device, MessageConstants.MSG_TYPE_ALARM);
        AlarmPayload payload = new AlarmPayload();

        payload.setTimestamp(System.currentTimeMillis());
        if (alarm == null) {
            alarm = new ZaAlarmType();
            alarm.setCode("unknown");
            alarm.setName(StrUtil.blankToDefault(desc, "未知告警"));
        }
        payload.setType(alarm.getType());
        payload.setCode(alarm.getCode());
        payload.setName(alarm.getName());
        payload.setDesc(desc);
        payload.setPicUrl(picUrl);
        payload.setState(StrUtil.isBlank(state) ? AlarmPayload.STATE_ACTIVE : state);
        message.setPayload(payload);

        return message;
    }

    /**
     * 反控记录：指令 + 实际执行结果。
     *
     * @param result 插件执行结果；为 null 视为失败
     */
    public static Message buildControl(
            ZaSysDevice device, ControlVo controlVo, R result
    ) {
        Message message = buildBasic(device, MessageConstants.MSG_TYPE_CONTROL);
        ControlPayload payload = new ControlPayload();

        payload.setCommandId(controlVo.getEventId());
        payload.setCmd(controlVo.getCommand());
        payload.setParams(controlVo.getValue());
        boolean success = result != null && result.isSuccess();
        payload.setResult(success ? ControlPayload.RESULT_SUCCESS : ControlPayload.RESULT_FAILED);
        if (result != null) {
            Object code = result.get(R.CODE_TAG);
            payload.setCode(code instanceof Number ? ((Number) code).intValue() : null);
            Object msg = result.get(R.MSG_TAG);
            payload.setMsg(msg == null ? null : String.valueOf(msg));
            payload.setData(result.get(R.DATA_TAG));
        } else {
            payload.setMsg("反控未返回结果");
        }
        payload.setTimestamp(message.getTimestamp());
        message.setPayload(payload);

        return message;
    }

    /**
     * 业务记录。{@code data} 放种类相关字段，信封类型固定为 business。
     */
    public static Message buildBusiness(
            ZaSysDevice device, String code, String name, String picUrl, java.util.Map<String, Object> data
    ) {
        Message message = buildBasic(device, MessageConstants.MSG_TYPE_BUSINESS);
        BusinessPayload payload = new BusinessPayload();
        payload.setCode(code);
        payload.setName(name);
        payload.setPicUrl(picUrl);
        payload.setData(data);
        payload.setTimestamp(message.getTimestamp());
        message.setPayload(payload);
        return message;
    }

    /**
     * 无法归类的厂商事件，原文透传
     */
    public static Message buildRaw(ZaSysDevice device, String event, String raw) {
        Message message = buildBasic(device, MessageConstants.MSG_TYPE_EVENT);
        RawPayload payload = new RawPayload();
        payload.setEvent(event);
        payload.setRaw(raw);
        message.setPayload(payload);

        return message;
    }

    public static Message buildTelemetry(ZaSysDevice device, List<TelemetryPayload.Telemetry> telemetries) {
        Message message = buildBasic(device, MessageConstants.MSG_TYPE_TELEMETRY);

        // 监测值
        TelemetryPayload payload = new TelemetryPayload();
        payload.setTelemetries(telemetries);
        message.setPayload(payload);

        return message;
    }

    public static Message buildTelemetry(
            ZaSysDevice device, ZaMonitorType monitorType, String value, String desc
    ) {
        Message message = buildBasic(device, MessageConstants.MSG_TYPE_TELEMETRY);

        // 监测值
        TelemetryPayload payload = new TelemetryPayload();

        payload.setTelemetries(Collections.singletonList(builderTelemetry(monitorType, value, desc)));
        message.setPayload(payload);

        return message;
    }

    public static TelemetryPayload.Telemetry builderTelemetry(ZaMonitorType monitorType, String value, String desc) {
        return builderTelemetry(monitorType, value, desc, 1, null, null, null);
    }

    public static TelemetryPayload.Telemetry builderTelemetry(
            ZaMonitorType monitorType, String value, String desc,
            int channel, String thresholdLow, String thresholdHigh, String unit
    ) {
        if (monitorType == null) {
            return null;
        }

        TelemetryPayload.Telemetry.TelemetryBuilder builder = TelemetryPayload.Telemetry.builder();
        builder.code(monitorType.getCode());
        builder.name(monitorType.getName());
        builder.value(value);
        builder.unit(StrUtil.isNotBlank(unit) ? unit : monitorType.getUnit());
        builder.channel(channel);
        builder.thresholdLow(thresholdLow);
        builder.thresholdHigh(thresholdHigh);
        builder.timestamp(System.currentTimeMillis());
        builder.desc(StrUtil.isNotBlank(desc) ? desc : monitorType.getName());

        return builder.build();
    }


    private static Message buildBasic(ZaSysDevice device, String msgType) {
        Message message = new Message();

        // 基础信息
        message.setId(SnowflakeIdWorker.getInstance().nextStringId());
        message.setType(msgType);

        // 网关编码取自系统参数 gateway.code，上级平台据此区分来源网关
        message.setGatewayCode(GatewayIdentity.code());
        message.setTimestamp(System.currentTimeMillis());

        // 设备信息；设备尚未建档（如反控目标不存在）时保留空设备，保证信封结构不变
        MessageDevice msgDevice = new MessageDevice();
        if (device != null) {
            if (device.getId() != null) {
                msgDevice.setDeviceId(device.getId());
            }
            msgDevice.setCode(device.getCode());
            msgDevice.setName(device.getName());
            msgDevice.setNet(device.getNet());
            msgDevice.setTypeCode(device.getType());
            msgDevice.setOnline(device.getOnline());
        }
        message.setDevice(msgDevice);

        return message;
    }
}
