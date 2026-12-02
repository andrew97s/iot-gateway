package com.zhian.gateway.core.presence.task;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zhian.gateway.core.presence.DevicePresencePolicy;
import com.zhian.gateway.core.presence.DevicePresenceService;
import com.zhian.gateway.core.presence.PresenceSignal;
import com.zhian.gateway.core.presence.domain.DevicePresenceProfile;
import com.zhian.gateway.core.presence.mapper.DevicePresenceProfileMapper;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;

/**
 * 只巡检标明有心跳的设备。没有心跳、只靠离线上报或链路判断的设备不在这里离线。
 */
@Slf4j
@Component
public class DevicePresenceTask {

    @Autowired
    private DevicePresenceProfileMapper profileMapper;
    @Autowired
    private IZaSysDeviceService deviceService;
    @Autowired
    private DevicePresenceService presenceService;

    @Scheduled(fixedDelay = 30000L, initialDelay = 60000L)
    public void scanHeartbeatTimeout() {
        try {
            scanTimeouts();
        } catch (Exception e) {
            log.error("心跳超时巡检失败", e);
        }
    }

    public void scanTimeouts() {
        // 配置心跳扫描的设备
        List<DevicePresenceProfile> profiles = profileMapper.selectList(
                Wrappers.lambdaQuery(DevicePresenceProfile.class)
                        .eq(DevicePresenceProfile::getHeartbeat, "1")
        );
        if (profiles == null || profiles.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        for (DevicePresenceProfile profile : profiles) {
            int sec = profile.getTimeoutSec() != null && profile.getTimeoutSec() > 0
                    ? profile.getTimeoutSec() : DevicePresencePolicy.DEFAULT_TIMEOUT_SEC;
            if (profile.getLastSignalTime() == null) {
                continue;
            }
            long deadline = profile.getLastSignalTime().getTime() + sec * 1000L;
            if (now < deadline) {
                continue;
            }
            ZaSysDevice device = deviceService.selectZaSysDeviceById(profile.getDeviceId());
            if (device == null || DevicePresencePolicy.OFFLINE.equals(device.getOnline())) {
                continue;
            }
            presenceService.timeout(device,"心跳超时" ,new Date(deadline) );
        }
    }
}
