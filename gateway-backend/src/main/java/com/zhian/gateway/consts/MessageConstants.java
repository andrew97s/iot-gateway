package com.zhian.gateway.consts;

/**
 * 统一消息类型
 * <p>
 * 设备告警 = alarm；监测数据 = telemetry；业务记录 = business；
 * 设备信息 = device_add / device_upd / device_del；
 * 设备状态 = device_online / device_offline；设备反控 = control。
 */
public interface MessageConstants {
    /**
     * 设备新增
     */
    String MSG_TYPE_DEVICE_ADD = "device_add";

    /**
     * 设备更新
     */
    String MSG_TYPE_DEVICE_UPD = "device_upd";

    /**
     * 设备删除.
     */
    String MSG_TYPE_DEVICE_DEL = "device_del";

    /**
     * 设备在线
     */
    String MSG_TYPE_DEVICE_ONLINE = "device_online";

    /**
     * 设备离线
     */
    String MSG_TYPE_DEVICE_OFFLINE = "device_offline";

    /**
     * 告警
     */
    String MSG_TYPE_ALARM = "alarm";

    /**
     * 设备监测
     */
    String MSG_TYPE_TELEMETRY = "telemetry";

    /**
     * 设备反控
     */
    String MSG_TYPE_CONTROL = "control";

    /**
     * 设备业务数据
     */
    String MSG_TYPE_BUSINESS = "business";

    /**
     * 未定义事件
     */
    String MSG_TYPE_EVENT = "event";
}
