package com.zhian.gateway.core.message.constants;

/**
 * 消息类型与统一消息信封相同，使用 alarm、device_add 这种字符串。
 * 推送状态仍是数字：0 未推送，1 成功，2 失败，3 部分失败。列表直接看这个字段，推送明细只在详情里查。
 */
public final class MessageConstants {

    /** 告警 */
    public static final String ALARM = com.zhian.gateway.consts.MessageConstants.MSG_TYPE_ALARM;
    /** 监测 */
    public static final String TELEMETRY = com.zhian.gateway.consts.MessageConstants.MSG_TYPE_TELEMETRY;
    /** 业务 */
    public static final String BUSINESS = com.zhian.gateway.consts.MessageConstants.MSG_TYPE_BUSINESS;
    /** 反控 */
    public static final String CONTROL = com.zhian.gateway.consts.MessageConstants.MSG_TYPE_CONTROL;
    /** 设备新增 */
    public static final String DEVICE_ADD = com.zhian.gateway.consts.MessageConstants.MSG_TYPE_DEVICE_ADD;
    /** 设备更新 */
    public static final String DEVICE_UPD = com.zhian.gateway.consts.MessageConstants.MSG_TYPE_DEVICE_UPD;
    /** 设备删除 */
    public static final String DEVICE_DEL = com.zhian.gateway.consts.MessageConstants.MSG_TYPE_DEVICE_DEL;
    /** 上线 */
    public static final String DEVICE_ONLINE = com.zhian.gateway.consts.MessageConstants.MSG_TYPE_DEVICE_ONLINE;
    /** 离线 */
    public static final String DEVICE_OFFLINE = com.zhian.gateway.consts.MessageConstants.MSG_TYPE_DEVICE_OFFLINE;
    /** 事件 */
    public static final String EVENT = com.zhian.gateway.consts.MessageConstants.MSG_TYPE_EVENT;

    /**
     * 未推送
     */
    public static final Integer SEND_UNSENT = 0;
    /**
     * 已推送
     */
    public static final Integer SEND_SUCCESS = 1;
    /**
     * 推送失败
     */
    public static final Integer SEND_FAILED = 2;
    /**
     * 部分失败
     */
    public static final Integer SEND_PART_FAILED = 3;

    private MessageConstants() {
    }

    /**
     * 空值保持为空。别名和当前这套数字编码折成信封类型名，无法识别的归入 event。
     * 数字按现在的含义：1 告警，2 监测，3 业务，4 反控，5 新增，6 更新，7 删除，8 上线，9 离线，10 事件。
     */
    public static String codeOfNullable(String name) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        return codeOf(name);
    }

    /** 规范化类型名。空串归入 event。 */
    public static String codeOf(String name) {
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
            case "alarm":
                return ALARM;
            case "2":
            case "telemetry":
            case "monitor":
                return TELEMETRY;
            case "3":
            case "business":
                return BUSINESS;
            case "4":
            case "control":
                return CONTROL;
            case "5":
            case "device_add":
            case "register":
            case "register-camera":
                return DEVICE_ADD;
            case "6":
            case "device_upd":
            case "device":
                return DEVICE_UPD;
            case "7":
            case "device_del":
                return DEVICE_DEL;
            case "8":
            case "device_online":
                return DEVICE_ONLINE;
            case "9":
            case "device_offline":
                return DEVICE_OFFLINE;
            case "10":
            case "event":
                return EVENT;
            default:
                return EVENT;
        }
    }

    /** 展示和统计使用的类型名。空值保持为空。 */
    public static String nameOf(String type) {
        return type == null || type.trim().isEmpty() ? null : codeOf(type);
    }

    public static boolean isControl(String type) {
        return CONTROL.equals(nameOf(type));
    }

    /** 失败和部分失败都还要补推 */
    public static boolean needsRetry(Integer sendStatus) {
        return SEND_FAILED.equals(sendStatus) || SEND_PART_FAILED.equals(sendStatus);
    }

    /**
     * 兼容历史字符串 sent/failed 与数字编码  @param raw the raw
     *
     * @return the integer
     */
    public static Integer sendStatusOf(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        if ("0".equals(value) || "unsent".equalsIgnoreCase(value)) {
            return SEND_UNSENT;
        }
        if ("1".equals(value) || "sent".equalsIgnoreCase(value)) {
            return SEND_SUCCESS;
        }
        if ("2".equals(value) || "failed".equalsIgnoreCase(value)) {
            return SEND_FAILED;
        }
        if ("3".equals(value) || "part".equalsIgnoreCase(value)) {
            return SEND_PART_FAILED;
        }
        return null;
    }
}
