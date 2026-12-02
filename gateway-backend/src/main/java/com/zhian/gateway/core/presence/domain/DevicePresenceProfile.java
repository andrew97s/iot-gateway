package com.zhian.gateway.core.presence.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.util.Date;

/**
 * 设备在线能力。心跳和离线上报彼此独立：有线设备可以没有心跳，无线设备也可以不上报离线。
 */
@Data
@TableName("za_device_presence")
public class DevicePresenceProfile {

    @TableId(value = "device_id", type = IdType.INPUT)
    private Long deviceId;

    /** 1 有心跳，0 无心跳，空表示还没观测到 */
    private String heartbeat;

    /** 1 会主动上报离线，0 不会，空表示还没观测到 */
    private String reportOffline;

    /** 心跳超时秒数，空则用默认 1 小时 */
    private Integer timeoutSec;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date lastSignalTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date updateTime;
}
