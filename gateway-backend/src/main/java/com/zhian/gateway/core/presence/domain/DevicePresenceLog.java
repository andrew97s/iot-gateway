package com.zhian.gateway.core.presence.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.util.Date;

/**
 * 在线/离线变化历史。只在状态发生变化时写一条。
 */
@Data
@TableName("za_device_presence_log")
public class DevicePresenceLog {

    public static final String ONLINE = "1";
    public static final String OFFLINE = "0";

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    private Long deviceId;

    private String deviceCode;

    private String net;

    /** 1 在线，0 离线 */
    private String status;

    private String reason;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date occurTime;

    public String getStatusLabel() {
        return ONLINE.equals(status) ? "在线" : "离线";
    }
}
