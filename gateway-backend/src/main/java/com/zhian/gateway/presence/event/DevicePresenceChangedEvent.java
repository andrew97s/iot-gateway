package com.zhian.gateway.presence.event;

import lombok.Getter;
import org.springframework.context.ApplicationEvent;

import java.util.Date;

/**
 * 在线状态已经落库之后发出。下游推送只监听这个事件，避免每个插件各推一次。
 */
@Getter
public class DevicePresenceChangedEvent extends ApplicationEvent {

    // 设备ID
    private final Long deviceId;
    // 状态
    private final String status;
    // 原因
    private final String reason;
    // 时间
    private final Date occurTime;
    // 是否上报
    private final boolean notify;

    public DevicePresenceChangedEvent(Object source, Long deviceId, String status, String reason,
                                      Date occurTime, boolean notify) {
        super(source);
        this.deviceId = deviceId;
        this.status = status;
        this.reason = reason;
        this.occurTime = occurTime;
        this.notify = notify;
    }

}
