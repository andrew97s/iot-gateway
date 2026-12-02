package com.zhian.gateway.core.presence;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import com.zhian.gateway.core.message.bo.Message;
import com.zhian.gateway.core.message.bo.MsgProcessContext;
import com.zhian.gateway.core.message.builder.MessageBuilder;
import com.zhian.gateway.core.message.sync.MessageDeliveryService;
import com.zhian.gateway.core.presence.domain.DevicePresenceLog;
import com.zhian.gateway.core.presence.domain.DevicePresenceProfile;
import com.zhian.gateway.core.presence.event.DevicePresenceEvent;
import com.zhian.gateway.core.presence.mapper.DevicePresenceLogMapper;
import com.zhian.gateway.core.presence.mapper.DevicePresenceProfileMapper;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 设备状态同步服务（设备状态记录全局统一入口，统计管理设备心跳、设备状态）
 *
 * @author tongwenjin
 * @since 2026/12/01
 */
@Slf4j
@Service
public class DevicePresenceService {

    private final MessageDeliveryService deliveryService;
    private final IZaSysDeviceService deviceService;
    private final DevicePresenceProfileMapper profileMapper;
    private final DevicePresenceLogMapper logMapper;
    private final ApplicationEventPublisher publisher;
    private final ConcurrentHashMap<Long, Object> locks = new ConcurrentHashMap<>();

    /**
     * 实例化
     *
     * @param deviceService   the device service
     * @param deliveryService the delivery service
     * @param profileMapper   the profile mapper
     * @param logMapper       the log mapper
     * @param publisher       the publisher
     */
    public DevicePresenceService(
            IZaSysDeviceService deviceService,
            MessageDeliveryService deliveryService,
            DevicePresenceProfileMapper profileMapper,
            DevicePresenceLogMapper logMapper,
            ApplicationEventPublisher publisher
    ) {
        this.deviceService = deviceService;
        this.deliveryService = deliveryService;
        this.profileMapper = profileMapper;
        this.logMapper = logMapper;
        this.publisher = publisher;
    }

    /**
     * 设备心跳
     *
     * @param device the device
     * @param reason the reason
     */
    public void heartbeat(ZaSysDevice device, String reason) {
        signal(device, PresenceSignal.HEARTBEAT, reason, new Date());
    }

    /**
     * 设备心跳丢失
     *
     * @param device the device
     * @param reason the reason
     */
    public void heartbeatLost(ZaSysDevice device, String reason) {
        signal(device, PresenceSignal.HEARTBEAT_LOST, reason, new Date());
    }

    /**
     * 设备心跳超时
     *
     * @param device the device
     * @param reason the reason
     * @param time   the time
     */
    public void timeout(ZaSysDevice device, String reason, Date time) {
        signal(device, PresenceSignal.TIMEOUT, reason, time);
    }

    /**
     * 设备通讯（告警、业务等事件）
     *
     * @param device the device
     * @param reason the reason
     */
    public void communication(ZaSysDevice device, String reason) {
        signal(device, PresenceSignal.COMMUNICATION, reason, new Date());
    }

    /**
     * 设备主动上报在线
     *
     * @param device the device
     * @param reason the reason
     */
    public void explicitOnline(ZaSysDevice device, String reason) {
        signal(device, PresenceSignal.EXPLICIT_ONLINE, reason, new Date());
    }

    /**
     * 主动上报离线
     *
     * @param device the device
     * @param reason the reason
     */
    public void explicitOffline(ZaSysDevice device, String reason) {
        signal(device, PresenceSignal.EXPLICIT_OFFLINE, reason, new Date());
    }

    /**
     * 通讯断开（一般指通讯网关断开）
     *
     * @param device the device
     * @param reason the reason
     */
    public void linkDown(ZaSysDevice device, String reason) {
        signal(device, PresenceSignal.LINK_DOWN, reason, new Date());
    }

    /**
     * 手动在线
     *
     * @param device the device
     * @param reason the reason
     */
    public void manualOnline(ZaSysDevice device, String reason) {
        signal(device, PresenceSignal.MANUAL_ONLINE, reason, new Date());
    }

    /**
     * 手动离线
     *
     * @param device the device
     * @param reason the reason
     */
    public void manualOffline(ZaSysDevice device, String reason) {
        signal(device, PresenceSignal.MANUAL_OFFLINE, reason, new Date());
    }

    /**
     * 配置设备状态同步配置
     *
     * @param deviceId      设备ID
     * @param heartbeat     设备是否存在心跳
     * @param reportOffline 设备是否主动上报离线事件
     * @param timeoutSec    设备心跳超时时间
     */
    public void configure(Long deviceId, String heartbeat, String reportOffline, Integer timeoutSec) {
        if (deviceId == null) {
            return;
        }
        synchronized (lock(deviceId)) {
            DevicePresenceProfile profile = loadProfile(deviceId);
            boolean updated = false;
            if (heartbeat != null && !StrUtil.equals(heartbeat, profile.getHeartbeat())) {
                profile.setHeartbeat(heartbeat);
                updated = true;
            }
            if (reportOffline != null && !StrUtil.equals(reportOffline, profile.getReportOffline())) {
                profile.setReportOffline(reportOffline);
                updated = true;
            }
            if (timeoutSec != null && timeoutSec > 0 && !timeoutSec.equals(profile.getTimeoutSec())) {
                profile.setTimeoutSec(timeoutSec);
                updated = true;
            }
            if (updated) {
                profile.setUpdateTime(new Date());
                saveProfile(profile);
            }
        }
    }

    /**
     * Detail map.
     *
     * @param deviceId the device id
     * @return the map
     */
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
     *
     * @param deviceId the device id
     * @param online   the online
     * @param pageNum  the page num
     * @param pageSize the page size
     * @return the map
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

    /**
     * On signal.
     *
     * @param event the event
     */
    @EventListener
    @Transactional(rollbackFor = Exception.class)
    public void onSignal(DevicePresenceEvent event) {
        ZaSysDevice device = event.getDevice();
        if (device == null || device.getId() == null || event.getSignal() == null) {
            return;
        }
        synchronized (lock(device.getId())) {
            apply(device, event.getSignal(), event.getReason(), event.getOccurTime());
        }
    }

    private boolean signal(ZaSysDevice device, PresenceSignal signal, String reason, Date occurTime) {
        if (device == null || device.getId() == null) {
            return false;
        }
        String before = device.getOnline();
        publisher.publishEvent(
                new DevicePresenceEvent(this, device, signal, reason, occurTime));
        return device.getOnline() != null && !device.getOnline().equals(before);
    }

    private void apply(ZaSysDevice device, PresenceSignal signal, String reason, Date occurTime) {
        // 设备状态配置
        DevicePresenceProfile profile = loadProfile(device.getId());
        DevicePresencePolicy.Snapshot snapshot = new DevicePresencePolicy.Snapshot(
                device.getOnline(),
                StrUtil.equals(profile.getHeartbeat(), "1"),
                StrUtil.equals(profile.getReportOffline(), "1"),
                profile.getTimeoutSec() == null ? 0 : profile.getTimeoutSec(),
                profile.getLastSignalTime() == null ? null : profile.getLastSignalTime().getTime()
        );
        long now = occurTime == null ? System.currentTimeMillis() : occurTime.getTime();
        // 根据配置加载对应的状态修改策略
        DevicePresencePolicy.Decision decision = DevicePresencePolicy.decide(snapshot, signal, reason, now);
        boolean profileChanged = false;
        // 更新设备心跳标识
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
        row.setReason(StrUtil.maxLength(decision.reason, 200));
        row.setOccurTime(occurTime == null ? new Date() : occurTime);
        logMapper.insert(row);
        String desc = DevicePresencePolicy.ONLINE.equals(decision.online) ? "在线" : "离线";
        log.info("设备({}){}，原因:{}", device.getCode(), desc, row.getReason());

        // 上报设备状态变化事件
        Message message = MessageBuilder.buildDeviceState(device, decision.online, row.getReason());
        if (MsgProcessContext.isActive()) {
            MsgProcessContext.addMsg(message);
        } else {
            try {
                deliveryService.submitStandalone(message, null);
            } catch (Exception e) {
                log.error("推送设备在线状态失败: deviceId={}, status={}", device.getId(), decision.online, e);
            }
        }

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
}
