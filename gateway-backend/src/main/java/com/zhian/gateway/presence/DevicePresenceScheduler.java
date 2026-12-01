package com.zhian.gateway.presence;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 只巡检标明有心跳的设备。没有心跳、只靠离线上报或链路判断的设备不在这里离线。
 */
@Slf4j
@Component
public class DevicePresenceScheduler {

    private final DevicePresenceService presenceService;

    public DevicePresenceScheduler(DevicePresenceService presenceService) {
        this.presenceService = presenceService;
    }

    @Scheduled(fixedDelay = 30000L, initialDelay = 60000L)
    public void scanHeartbeatTimeout() {
        try {
            presenceService.scanTimeouts();
        } catch (Exception e) {
            log.error("心跳超时巡检失败", e);
        }
    }
}
