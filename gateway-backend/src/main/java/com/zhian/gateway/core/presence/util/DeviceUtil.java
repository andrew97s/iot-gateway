package com.zhian.gateway.core.presence.util;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.zhian.gateway.common.constant.Constants;
import com.zhian.gateway.common.core.cache.Cache;
import com.zhian.gateway.common.utils.spring.SpringUtils;
import com.zhian.gateway.consts.MessageConstants;
import com.zhian.gateway.core.message.bo.Message;
import com.zhian.gateway.core.message.bo.MsgProcessContext;
import com.zhian.gateway.core.message.builder.MessageBuilder;
import com.zhian.gateway.core.message.sync.MessageDeliveryService;
import com.zhian.gateway.core.presence.DevicePresenceService;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import com.zhian.gateway.core.presence.bo.SyncDevice;
import lombok.extern.slf4j.Slf4j;

/**
 *
 * 设备相关工具类 ， 所有涉及到设备同步的操作全部集成到此类中实现，包含:
 * 1. 设备新增
 * 2. 设备更新
 * 3. 设备删除
 * 4. 设备在线
 * 5. 设备离线
 *
 * @author tongwenjin
 * @since 2024 /8/6
 */
@Slf4j
public class DeviceUtil {

    private static final String DEVICE_COMM_TIME = "device_comm_time";

    public static ZaSysDevice syncDevice(SyncDevice syncDevice) {
        boolean isUpdate = false, updated = false;
        // 保存当前设备数据通讯时间
        IZaSysDeviceService deviceService = SpringUtils.getBean(IZaSysDeviceService.class);
        ZaSysDevice device = deviceService.selectZaSysDeviceByCode(syncDevice.getCode(), syncDevice.getNet());

        // 设备不为空 - 尝试更新部分字段
        if (device != null) {
            isUpdate = true;
            // 设备名称
            if (
                    syncDevice.getName() != null && (device.getName() == null ||
                            !device.getName().equalsIgnoreCase(syncDevice.getName()))
            ) {
                log.debug("设备名称发生变更");
                device.setName(syncDevice.getName());
                updated = true;
            }
            // 设备IP
            if (
                    syncDevice.getIp() != null && (device.getIp() == null ||
                            !device.getIp().equalsIgnoreCase(syncDevice.getIp()))
            ) {
                device.setIp(syncDevice.getIp());
                updated = true;
            }
            // 设备业务ID
            if (
                    syncDevice.getId() != null && (device.getBizId() == null ||
                            !device.getBizId().equalsIgnoreCase(syncDevice.getId() + ""))
            ) {
                device.setBizId(syncDevice.getId() + "");
                updated = true;
            }
            // 设备型号
            if (
                    StrUtil.isNotBlank(syncDevice.getModel()) &&
                            (device.getModel() == null || !device.getModel().equalsIgnoreCase(syncDevice.getModel()))
            ) {
                device.setModel(syncDevice.getModel());
                updated = true;
            }
        }
        else {
            // 设备为空 - 执行新增设备
            device = new ZaSysDevice();
            device.setOnline(Constants.YES);
            device.setName(syncDevice.getName());
            device.setModel(syncDevice.getModel());
            device.setType(syncDevice.getTypeCode());
            device.setPfCode(syncDevice.getPfCode());
            device.setWireless(syncDevice.getWireless());
            device.setNet(syncDevice.getNet());
            device.setCode(syncDevice.getCode());
            device.setIp(syncDevice.getIp());
            device.setRemark(syncDevice.getRemark());
            device.setBizId(syncDevice.getId() != null ?  syncDevice.getId() + "" : null);
        }

        Message deviceMessage = null;
        if (isUpdate && updated) {
            deviceService.updateZaSysDevice(device);
            deviceMessage = MessageBuilder.buildDevice(
                    device,
                    MessageConstants.MSG_TYPE_DEVICE_UPD,
                    "设备同步发现设备更新"
            );
            log.info("发现设备({})发生变化,推送设备更新消息!" , device.getCode() );
        } else if (!isUpdate) {
            ZaSysDevice saved = deviceService.insertIfAbsent(device);
            if (saved == device) {
                log.info("发现新设备({}),推送设备新增消息!" , device.getCode() );
                deviceMessage = MessageBuilder.buildDevice(
                        device ,
                        MessageConstants.MSG_TYPE_DEVICE_ADD ,
                        "设备同步发现新设备"
                );
            } else {
                device = saved;
            }
        }

        if (MsgProcessContext.isActive()) {
            MsgProcessContext.addMsg(deviceMessage);
        }
        else {
            SpringUtils.getBean(MessageDeliveryService.class)
                    .submitStandalone(deviceMessage, JSON.toJSONString(syncDevice));
        }

        // 标记设备状态同步配置
        applyPresence(device, syncDevice);

        // 保存通讯时间，供仍在读缓存的插件使用
        setCommTime(device.getId());

        return device;
    }

    /**
     * 在线状态只走在线事件。普通报文不当成心跳，上报离线也不再直接改库。
     */
    private static void applyPresence(ZaSysDevice device, SyncDevice syncDevice) {
        if (device.getId() == null) {
            return;
        }
        // 记录设备
        DevicePresenceService presence = SpringUtils.getBean(DevicePresenceService.class);
        if (syncDevice.getHeartbeat() != null || syncDevice.getReportOffline() != null
                || syncDevice.getHeartbeatTimeoutSec() != null) {
            presence.configure(
                    device.getId(),
                    syncDevice.getHeartbeat(),
                    syncDevice.getReportOffline(),
                    syncDevice.getHeartbeatTimeoutSec()
            );
        }
        if (StrUtil.equals(syncDevice.getOnline(), Constants.NO)) {
            presence.explicitOffline(device, "设备上报离线");
        }
        else if (StrUtil.equals(syncDevice.getHeartbeat() , Constants.YES)) {
            presence.heartbeat(device, "收到心跳");
        }
        else {
            presence.communication(device, "设备通讯");
        }
    }

    public static void setCommTime(Long deviceId) {
        IZaSysDeviceService deviceService = SpringUtils.getBean(IZaSysDeviceService.class);
        deviceService.updCommTime(deviceId);
        Cache cache = SpringUtils.getBean(Cache.class);
        cache.setCacheMapValue(DEVICE_COMM_TIME, deviceId + "", System.currentTimeMillis());
    }

    public static Long getCommTime(Long deviceId) {
        Cache cache = SpringUtils.getBean(Cache.class);
        return cache.getCacheMapValue(DEVICE_COMM_TIME, deviceId + "");
    }
}
