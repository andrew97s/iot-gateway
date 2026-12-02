package com.zhian.gateway.core.message.bo;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 设备状态负载（device_online / device_offline）
 *
 * @author tongwenjin
 * @since 2026/7/30
 */

@Data
@EqualsAndHashCode(callSuper = false)
public class DeviceStatePayload extends MessagePayload {

    public static final String ONLINE = "1";
    public static final String OFFLINE = "0";

    /**
     * 是否在线: 1 在线, 0 离线
     */
    private String online;

    /**
     * 状态变化原因
     */
    private String reason;

    /**
     * 状态变化时间
     */
    private long timestamp;
}
