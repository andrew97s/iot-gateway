package com.zhian.gateway.consts;

import lombok.Getter;

/**
 * 告警大类。
 *
 * 标准告警编码为六位 ABCCCC：
 * A 大类（1 火警 / 2 预警 / 3 故障 / 4 事件），
 * B 状态（1 产生 / 0 恢复），
 * CCCC 是该大类内单独从 0001 开始的编号，因此 110001 与 210001 可以同时存在。
 * 同一编号的产生、恢复只差状态位。未登记告警使用该大类的 0001。
 */
@Getter
public enum AlarmBigType {
    FIRE(1, "火警", "设备火警", "火警恢复", 1),
    WARNING(2, "预警", "设备预警", "设备预警恢复", 1),
    FAULT(3, "故障", "设备故障", "设备故障恢复", 1),
    EVENT(4, "事件", "设备事件", "设备事件恢复", 1);

    private final int category;
    private final String label;
    private final String occurName;
    private final String recoverName;
    private final int defaultSeq;

    AlarmBigType(int category, String label, String occurName, String recoverName, int defaultSeq) {
        this.category = category;
        this.label = label;
        this.occurName = occurName;
        this.recoverName = recoverName;
        this.defaultSeq = defaultSeq;
    }

    /** 未登记告警的默认类型名称 */
    public String defaultName(boolean recovered) {
        return recovered ? recoverName : occurName;
    }

    /** 未登记告警的默认编码 */
    public String defaultCode(boolean recovered) {
        return encode(category, recovered, defaultSeq);
    }

    /** ABCCCC。B：1 产生，0 恢复 */
    public static String encode(int category, boolean recovered, int seq) {
        int cat = of(category).category;
        int status = recovered ? 0 : 1;
        int code = Math.max(seq, 0);
        return String.format("%d%d%04d", cat, status, code);
    }

    /**
     * 六位编码的状态位为 0，或名称是恢复/撤销/解除时，视为恢复。
     */
    public static boolean isRecovered(String code, String name) {
        if (code != null && code.length() == 6
                && code.charAt(0) >= '1' && code.charAt(0) <= '4'
                && code.charAt(1) == '0') {
            return true;
        }
        if (name == null) {
            return false;
        }
        return name.endsWith("恢复") || name.endsWith("撤销") || name.endsWith("解除");
    }

    /**
     * 从告警名称里识别大类。识别不到时按事件。
     */
    public static AlarmBigType fromText(String text) {
        if (text == null || text.isEmpty()) {
            return EVENT;
        }
        if (contains(text, "火警", "火灾", "烟火", "烟感", "烟雾")) {
            return FIRE;
        }
        if (text.contains("预警")) {
            return WARNING;
        }
        if (contains(text, "故障", "丢失", "断开", "磁盘", "欠压", "防拆", "遮挡")) {
            return FAULT;
        }
        return EVENT;
    }

    /** 无法识别的大类按事件处理 */
    public static AlarmBigType of(Integer category) {
        if (category != null) {
            for (AlarmBigType item : values()) {
                if (item.category == category) {
                    return item;
                }
            }
        }
        return EVENT;
    }

    private static boolean contains(String text, String... words) {
        for (String word : words) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }
}
