package com.zhian.gateway.presence.event;

import com.zhian.gateway.presence.PresenceSignal;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import lombok.Getter;
import org.springframework.context.ApplicationEvent;

import java.util.Date;

/**
 * 一次心跳、报文、离线上报或链路变化。监听器里统一判定，调用方不要直接改在线状态。
 */
@Getter
public class DevicePresenceEvent extends ApplicationEvent {

    // 设备
    private final ZaSysDevice device;
    // 状态变更信号
    private final PresenceSignal signal;
    // 变更原因
    private final String reason;
    // 变更时间
    private final Date occurTime;
    // 是否
    private final boolean notify;

    public DevicePresenceEvent(Object source, ZaSysDevice device, PresenceSignal signal,
                               String reason, Date occurTime, boolean notify) {
        super(source);
        this.device = device;
        this.signal = signal;
        this.reason = reason;
        this.occurTime = occurTime == null ? new Date() : occurTime;
        this.notify = notify;
    }
}
