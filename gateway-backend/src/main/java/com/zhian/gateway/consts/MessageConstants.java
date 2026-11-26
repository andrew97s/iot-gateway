package com.zhian.gateway.consts;

/**
 * 统一消息类型（北向信封的 type 字段）。
 *
 * 五类业务对应关系：
 * 设备告警 = alarm；监测数据 = telemetry；设备信息 = device_add / device_upd / device_del；
 * 设备状态 = device_online / device_offline；设备反控 = control。
 */
public interface MessageConstants {

    String MSG_TYPE_ALARM = "alarm";

    String MSG_TYPE_DEVICE_ADD = "device_add";

    String MSG_TYPE_DEVICE_UPD = "device_upd";

    String MSG_TYPE_DEVICE_DEL = "device_del";

    String MSG_TYPE_DEVICE_ONLINE = "device_online";

    String MSG_TYPE_DEVICE_OFFLINE = "device_offline";

    String MSG_TYPE_TELEMETRY = "telemetry";

    String MSG_TYPE_CONTROL = "control";

    /** 无法归类的厂商事件，原文放在 payload.raw */
    String MSG_TYPE_EVENT = "event";
}
