package com.zhian.gateway.presence;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.zhian.gateway.presence.event.DevicePresenceChangedEvent;
import com.zhian.gateway.presence.event.DevicePresenceEvent;
import com.zhian.gateway.presence.mapper.DevicePresenceLogMapper;
import com.zhian.gateway.presence.mapper.DevicePresenceProfileMapper;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 接收在线信号，按设备能力改状态，并只在状态变化时写历史。
 */
@Slf4j
@Service
public class DevicePresenceService {

    private final IZaSysDeviceService deviceService;
    private final DevicePresenceProfileMapper profileMapper;
    private final DevicePresenceLogMapper logMapper;
    private final ApplicationEventPublisher publisher;
    private final ConcurrentHashMap<Long, Object> locks = new ConcurrentHashMap<>();

    public DevicePresenceService(IZaSysDeviceService deviceService,
                                 DevicePresenceProfileMapper profileMapper,
                                 DevicePresenceLogMapper logMapper,
                                 ApplicationEventPublisher publisher) {
        this.deviceService = deviceService;
        this.profileMapper = profileMapper;
        this.logMapper = logMapper;
        this.publisher = publisher;
    }

    public boolean heartbeat(ZaSysDevice device, String reason) {
        return signal(device, PresenceSignal.HEARTBEAT, "上报心跳", new Date(), true);
    }

    public boolean heartbeatLost(ZaSysDevice device, String reason) {
        return signal(device, PresenceSignal.HEARTBEAT_LOST, "心跳超时", new Date(), true);
    }

    public boolean communication(ZaSysDevice device, String reason) {
        return signal(device, PresenceSignal.COMMUNICATION, reason, new Date(), true);
    }

    public boolean explicitOnline(ZaSysDevice device, String reason, boolean notify) {
        return signal(device, PresenceSignal.EXPLICIT_ONLINE, reason, new Date(), notify);
    }

    public boolean explicitOffline(ZaSysDevice device, String reason, boolean notify) {
        return signal(device, PresenceSignal.EXPLICIT_OFFLINE, reason, new Date(), notify);
    }

    public boolean linkDown(ZaSysDevice device, String reason) {
        return signal(device, PresenceSignal.LINK_DOWN, reason, new Date(), true);
    }

    /**
     * 插件自己的时钟已经判定心跳丢失。无心跳设备会被忽略。
     */


    public boolean manualOnline(ZaSysDevice device, String reason) {
        return signal(device, PresenceSignal.MANUAL_ONLINE, reason, new Date(), true);
    }

    public boolean manualOffline(ZaSysDevice device, String reason) {
        return signal(device, PresenceSignal.MANUAL_OFFLINE, reason, new Date(), true);
    }

    /**
     * 人工指定能力。传 null 的项保持原值。
     */
    public void configure(Long deviceId, Boolean heartbeat, Boolean reportOffline, Integer timeoutSec) {
        if (deviceId == null) {
            return;
        }
        synchronized (lock(deviceId)) {
            DevicePresenceProfile profile = loadProfile(deviceId);
            if (heartbeat != null) {
                profile.setHeartbeat(heartbeat ? "1" : "0");
            }
            if (reportOffline != null) {
                profile.setReportOffline(reportOffline ? "1" : "0");
            }
            if (timeoutSec != null && timeoutSec > 0) {
                profile.setTimeoutSec(timeoutSec);
            }
            profile.setUpdateTime(new Date());
            saveProfile(profile);
        }
    }

    public Map<String, Object> detail(Long deviceId) {
        DevicePresenceProfile profile = profileMapper.selectById(deviceId);
        List<DevicePresenceLog> logs = logMapper.selectList(
                Wrappers.lambdaQuery(DevicePresenceLog.class)
                        .eq(DevicePresenceLog::getDeviceId, deviceId)
                        .orderByDesc(DevicePresenceLog::getOccurTime)
                        .last("limit 100")
        );
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("deviceId", deviceId);
        body.put("heartbeat", profile == null ? null : profile.getHeartbeat());
        body.put("reportOffline", profile == null ? null : profile.getReportOffline());
        body.put("timeoutSec", profile == null ? null : profile.getTimeoutSec());
        body.put("lastSignalTime", profile == null ? null : profile.getLastSignalTime());
        body.put("history", logs);
        return body;
    }

    /**
     * 分页查询在线/离线历史，并给出当前状态的起始时间。
     * 保持时长按当前在线状态对应的最近一条记录计算。
     */
    public Map<String, Object> pageHistory(Long deviceId, String online, int pageNum, int pageSize) {
        int page = Math.max(pageNum, 1);
        int size = Math.min(Math.max(pageSize, 1), 100);
        DevicePresenceLog current = findCurrent(deviceId, online);
        PageHelper.startPage(page, size);
        List<DevicePresenceLog> rows;
        try {
            rows = logMapper.selectList(
                    Wrappers.lambdaQuery(DevicePresenceLog.class)
                            .eq(DevicePresenceLog::getDeviceId, deviceId)
                            .orderByDesc(DevicePresenceLog::getOccurTime)
                            .orderByDesc(DevicePresenceLog::getId)
            );
        } finally {
            PageHelper.clearPage();
        }
        PageInfo<DevicePresenceLog> result = new PageInfo<>(rows);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("rows", result.getList());
        body.put("total", result.getTotal());
        if (current == null || current.getOccurTime() == null) {
            body.put("since", null);
            body.put("reason", null);
            body.put("heldMillis", null);
        } else {
            body.put("since", current.getOccurTime());
            body.put("reason", current.getReason());
            body.put("heldMillis", Math.max(0, System.currentTimeMillis() - current.getOccurTime().getTime()));
        }
        return body;
    }

    private DevicePresenceLog findCurrent(Long deviceId, String online) {
        String status = "1".equals(online) || "0".equals(online) ? online : null;
        return logMapper.selectOne(
                Wrappers.lambdaQuery(DevicePresenceLog.class)
                        .eq(DevicePresenceLog::getDeviceId, deviceId)
                        .eq(status != null, DevicePresenceLog::getStatus, status)
                        .orderByDesc(DevicePresenceLog::getOccurTime)
                        .orderByDesc(DevicePresenceLog::getId)
                        .last("limit 1")
        );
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
            signal(device, PresenceSignal.TIMEOUT, "心跳超时", new Date(deadline), true);
        }
    }

    @EventListener
    @Transactional(rollbackFor = Exception.class)
    public void onSignal(DevicePresenceEvent event) {
        ZaSysDevice device = event.getDevice();
        if (device == null || device.getId() == null || event.getSignal() == null) {
            return;
        }
        synchronized (lock(device.getId())) {
            apply(device, event.getSignal(), event.getReason(), event.getOccurTime(), event.isNotify());
        }
    }

    private boolean signal(ZaSysDevice device, PresenceSignal signal, String reason, Date occurTime, boolean notify) {
        if (device == null || device.getId() == null) {
            return false;
        }
        String before = device.getOnline();
        publisher.publishEvent(
                new DevicePresenceEvent(this, device, signal, reason, occurTime, notify));
        return device.getOnline() != null && !device.getOnline().equals(before);
    }

    private void apply(ZaSysDevice device, PresenceSignal signal, String reason, Date occurTime, boolean notify) {
        // 设备状态配置
        DevicePresenceProfile profile = loadProfile(device.getId());
        DevicePresencePolicy.Snapshot snapshot = new DevicePresencePolicy.Snapshot(
                device.getOnline(),
                flag(profile.getHeartbeat()),
                flag(profile.getReportOffline()),
                profile.getTimeoutSec() == null ? 0 : profile.getTimeoutSec(),
                profile.getLastSignalTime() == null ? null : profile.getLastSignalTime().getTime()
        );
        long now = occurTime == null ? System.currentTimeMillis() : occurTime.getTime();
        // 根据配置加载对应的状态修改策略
        DevicePresencePolicy.Decision decision = DevicePresencePolicy.decide(snapshot, signal, reason, now);
        boolean profileChanged = false;
        if (decision.learnHeartbeat != null && profile.getHeartbeat() == null) {
            profile.setHeartbeat(decision.learnHeartbeat ? "1" : "0");
            profileChanged = true;
        }
        if (decision.learnReportOffline != null && profile.getReportOffline() == null) {
            profile.setReportOffline(decision.learnReportOffline ? "1" : "0");
            profileChanged = true;
        }
        if (decision.refreshSignal) {
            profile.setLastSignalTime(occurTime == null ? new Date() : occurTime);
            profileChanged = true;
            device.setLastCommTime(profile.getLastSignalTime());
            deviceService.updCommTime(device.getId());
        }
        if (profileChanged) {
            profile.setUpdateTime(new Date());
            saveProfile(profile);
        }
        if (!decision.recordHistory || decision.online == null) {
            return;
        }
        device.setOnline(decision.online);
        deviceService.updateZaSysDevice(device);

        // 记录状态变更日志
        DevicePresenceLog row = new DevicePresenceLog();
        row.setDeviceId(device.getId());
        row.setDeviceCode(device.getCode());
        row.setNet(device.getNet());
        row.setStatus(decision.online);
        row.setReason(trim(decision.reason));
        row.setOccurTime(occurTime == null ? new Date() : occurTime);
        logMapper.insert(row);
        log.info("设备({}){}，原因:{}", device.getCode(),
                DevicePresencePolicy.ONLINE.equals(decision.online) ? "在线" : "离线", row.getReason());
        publisher.publishEvent(new DevicePresenceChangedEvent(
                this, device.getId(), decision.online, row.getReason(), row.getOccurTime(), notify
        ));
    }

    private DevicePresenceProfile loadProfile(Long deviceId) {
        DevicePresenceProfile profile = profileMapper.selectById(deviceId);
        if (profile != null) {
            return profile;
        }
        profile = new DevicePresenceProfile();
        profile.setDeviceId(deviceId);
        return profile;
    }

    private void saveProfile(DevicePresenceProfile profile) {
        if (profileMapper.selectById(profile.getDeviceId()) == null) {
            profileMapper.insert(profile);
        } else {
            profileMapper.updateById(profile);
        }
    }

    private Object lock(Long deviceId) {
        return locks.computeIfAbsent(deviceId, id -> new Object());
    }

    private static Boolean flag(String value) {
        if ("1".equals(value)) {
            return Boolean.TRUE;
        }
        if ("0".equals(value)) {
            return Boolean.FALSE;
        }
        return null;
    }

    private static String trim(String reason) {
        if (reason == null) {
            return "";
        }
        return reason.length() > 200 ? reason.substring(0, 200) : reason;
    }
}
