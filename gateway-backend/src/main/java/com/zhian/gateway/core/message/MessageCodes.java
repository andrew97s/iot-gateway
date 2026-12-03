package com.zhian.gateway.core.message;

import com.zhian.gateway.consts.MessageConstants;

/**
 * 消息表里的紧凑编码。统一消息信封对外仍使用字符串类型，落库时换成数字。
 * <p>
 * 类型：1 设备新增，2 设备更新，3 设备删除，4 上线，5 离线，6 告警，7 监测，8 反控，9 业务，10 事件。
 * 推送状态：1 成功，2 失败，空表示尚未推送。
 */
public final class MessageCodes {

    public static final int DEVICE_ADD = 1;
    public static final int DEVICE_UPD = 2;
    public static final int DEVICE_DEL = 3;
    public static final int DEVICE_ONLINE = 4;
    public static final int DEVICE_OFFLINE = 5;
    public static final int ALARM = 6;
    public static final int TELEMETRY = 7;
    public static final int CONTROL = 8;
    public static final int BUSINESS = 9;
    public static final int EVENT = 10;

    /** 已推送 */
    public static final Integer SEND_SENT = 1;
    /** 推送失败 */
    public static final Integer SEND_FAILED = 2;

    private MessageCodes() {
    }

    /** 空值保持为空；无法识别的名称归入事件 */
    public static Integer codeOfNullable(String name) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        return codeOf(name);
    }

    public static int codeOf(String name) {
        if (name == null) {
            return EVENT;
        }
        String key = name.trim().toLowerCase();
        int comma = key.indexOf(',');
        if (comma > 0) {
            return codeOf(key.substring(0, comma));
        }
        switch (key) {
            case "1":
            case "device_add":
            case "register":
            case "register-camera":
                return DEVICE_ADD;
            case "2":
            case "device_upd":
            case "device":
                return DEVICE_UPD;
            case "3":
            case "device_del":
                return DEVICE_DEL;
            case "4":
            case "device_online":
                return DEVICE_ONLINE;
            case "5":
            case "device_offline":
                return DEVICE_OFFLINE;
            case "6":
            case "alarm":
                return ALARM;
            case "7":
            case "telemetry":
            case "monitor":
                return TELEMETRY;
            case "8":
            case "control":
                return CONTROL;
            case "9":
            case "business":
                return BUSINESS;
            case "10":
            case "event":
                return EVENT;
            default:
                return EVENT;
        }
    }

    public static String nameOf(Integer code) {
        if (code == null) {
            return null;
        }
        switch (code) {
            case DEVICE_ADD:
                return MessageConstants.MSG_TYPE_DEVICE_ADD;
            case DEVICE_UPD:
                return MessageConstants.MSG_TYPE_DEVICE_UPD;
            case DEVICE_DEL:
                return MessageConstants.MSG_TYPE_DEVICE_DEL;
            case DEVICE_ONLINE:
                return MessageConstants.MSG_TYPE_DEVICE_ONLINE;
            case DEVICE_OFFLINE:
                return MessageConstants.MSG_TYPE_DEVICE_OFFLINE;
            case ALARM:
                return MessageConstants.MSG_TYPE_ALARM;
            case TELEMETRY:
                return MessageConstants.MSG_TYPE_TELEMETRY;
            case CONTROL:
                return MessageConstants.MSG_TYPE_CONTROL;
            case BUSINESS:
                return MessageConstants.MSG_TYPE_BUSINESS;
            default:
                return MessageConstants.MSG_TYPE_EVENT;
        }
    }

    public static boolean isControl(Integer code) {
        return code != null && code == CONTROL;
    }

    /** 兼容历史字符串 sent/failed 与数字编码 */
    public static Integer sendStatusOf(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        if ("1".equals(value) || "sent".equalsIgnoreCase(value)) {
            return SEND_SENT;
        }
        if ("2".equals(value) || "failed".equalsIgnoreCase(value)) {
            return SEND_FAILED;
        }
        return null;
    }
}
