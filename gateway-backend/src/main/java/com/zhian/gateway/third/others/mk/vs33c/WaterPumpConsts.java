package com.zhian.gateway.third.others.mk.vs33c;

/**
 * 水系统水泵协议常量，对应《水系统协议20260521》中的水泵部分。
 */
public final class WaterPumpConsts {

    public static final String PLATFORM = "mk-vs33c-jb";

    public static final String DEVICE_MODEL = "JBF-VS33C-B";

    public static final int DEFAULT_PORT = 9220;

    /** 设备状态上报周期，秒。现场水泵约每 3 分钟上报一次。 */
    public static final int REPORT_INTERVAL_SECONDS = 180;

    /**
     * 允许连续错过的上报次数。超过该次数仍没有数据则判离线。
     * 默认 3 个周期（9 分钟）：偶发迟到不会误判，断电、断网后的半开连接也会被关掉。
     */
    public static final int OFFLINE_MISS_COUNT = 3;

    public static final int DEFAULT_OFFLINE_TIMEOUT_SECONDS = REPORT_INTERVAL_SECONDS * OFFLINE_MISS_COUNT;

    /** 协议设备类型：358，小端字节为 0x66 0x01 */
    public static final int PUMP_DEVICE_TYPE = 358;

    /** 水泵模拟量类型 */
    public static final int ANALOG_PUMP = 0xD3;

    /** 上传设备状态 */
    public static final int TYPE_UPLOAD = 0x72;

    /** 下发设备状态 */
    public static final int TYPE_DOWNLOAD = 0x71;

    public static final int CMD_COMMAND = 1;

    public static final int CMD_UPLOAD = 2;

    public static final int CMD_ACK = 3;

    public static final int CMD_REQUEST = 4;

    public static final int CMD_RESPONSE = 5;

    public static final int CMD_NAK = 6;

    public static final int MAX_UNIT_LENGTH = 1024;

    public static final int INPUT_COUNT = 8;

    public static final int OUTPUT_COUNT = 4;

    private WaterPumpConsts() {
    }
}
