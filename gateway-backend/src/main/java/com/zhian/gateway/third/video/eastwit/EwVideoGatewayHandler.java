package com.zhian.gateway.third.video.eastwit;

import com.alibaba.fastjson2.JSONObject;
import com.zhian.gateway.common.config.ZhianConfig;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.common.utils.file.FileUtils;
import com.zhian.gateway.consts.MessageConstants;
import com.zhian.gateway.core.message.builder.MessageBuilder;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysError;
import com.zhian.gateway.third.common.BasePlatformHandler;
import com.zhian.gateway.core.presence.bo.DeviceSyncInfo;
import com.zhian.gateway.third.common.constants.ControlConstants;
import com.zhian.gateway.third.common.constants.DeviceType;
import com.zhian.gateway.third.utils.VideoUtil;
import com.zhian.gateway.third.video.eastwit.vo.GatewayVideoInfo;
import com.zhian.gateway.third.vo.ControlVo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.File;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 东智视频网关相关服务实现类
 *
 * @author tongwenjin
 * @since 2022 /11/9
 */
@Component
@Slf4j
public class EwVideoGatewayHandler extends BasePlatformHandler {
    public static final String PLATFORM_NAME = "eastwit";
    public static final String PROTOCOL_NAME = "ew";
    private static Map<String, ZaSysDevice> gatewayMap = new ConcurrentHashMap<>();

    @Override
    public DeviceSyncInfo syncDeviceStatus() {
        for (String id : gatewayMap.keySet()) {
            Long ts = cache.getCacheMapValue(PLATFORM_NAME, id);
            if (ts == null || ts + 3600 * 1000 < System.currentTimeMillis()) {
                ZaSysDevice gateway = gatewayMap.get(id);
                // 标记设备心跳超时
                devicePresenceService.heartbeatLost(gateway,"心跳超时");
            }
        }
        return DeviceSyncInfo.success(gatewayMap.size());
    }

    /**
     *
     * @param msgObject msgObject
     */
    @Override
    @SuppressWarnings("unchecked")
    public void doHandle(Object msgObject) {
        if (Objects.isNull(msgObject)) {
            return;
        }
        GatewayVideoInfo videoInfo = JSONObject.parseObject(msgObject.toString(), GatewayVideoInfo.class);
        GatewayVideoInfo.GatewayInfo gatewayInfo = videoInfo.getGatewayInfo();
        ZaSysDevice gateway = gatewayMap.get(gatewayInfo.getGatewayId());
        if (gateway == null) {
            gateway = new ZaSysDevice();
            gateway.setModel(PLATFORM_NAME);
            gateway.setType(DeviceType.VAG);
            gateway.setName(gatewayInfo.getGatewayName());
            gateway.setCode(gatewayInfo.getGatewayId());
            gateway.setBizId(gatewayInfo.getGatewayId());
            gateway.setIp(gatewayInfo.getGatewayIp());
            gateway.setOnline("1");
            gateway.setWireless("0");
            gateway.setPfCode(PLATFORM_NAME);
            deviceService.insertZaSysDevice(gateway);
            gatewayMap.put(gatewayInfo.getGatewayId(), gateway);
            report(MessageBuilder.buildDevice(gateway, MessageConstants.MSG_TYPE_DEVICE_ADD, "视频网关接入"));
            markOnline(gateway, "视频网关接入");
        } else {
            markOnline(gateway, "视频网关在线");
        }

        ZaSysDevice dc = new ZaSysDevice();
        dc.setNet(gateway.getCode());
        dc.setType(DeviceType.CAMERA);
        List<ZaSysDevice> list = deviceService.selectZaSysDeviceList(dc);
        Map<String, ZaSysDevice> oldMap = list.stream().collect(Collectors.toMap(ZaSysDevice::getCode, ZaSysDevice -> ZaSysDevice));
        for (GatewayVideoInfo.DeviceInfo dev : videoInfo.getDevlist()) {
            ZaSysDevice camera = dev.toCamera();
            oldMap.remove(camera.getCode());
            ZaSysDevice old = deviceService.selectZaSysDeviceByCode(camera.getCode(), gateway.getCode());
            // 设备新增
            if (old == null) {
                camera.setNet(gateway.getCode());
                camera.setPfCode(PLATFORM_NAME);
                deviceService.insertZaSysDevice(camera);
                report(MessageBuilder.buildDevice(camera, MessageConstants.MSG_TYPE_DEVICE_ADD, "视频网关接入"));
                if ("0".equals(camera.getOnline())) {
                    markOffline(camera, "视频网关接入");
                } else if ("1".equals(camera.getOnline())) {
                    markOnline(camera, "视频网关接入");
                }
            }
            else if (camera.getOnline() != null && !camera.getOnline().equalsIgnoreCase(old.getOnline())) {
                if ("0".equals(camera.getOnline())) {
                    markOffline(old, "视频网关上报离线");
                } else {
                    markOnline(old, "视频网关上报在线");
                }
            } else if (camera.getRemark() != null && !camera.getRemark().equalsIgnoreCase(old.getRemark())) {
                old.setRemark(camera.getRemark());
                deviceService.updateZaSysDevice(old);
            }
        }
        if (!oldMap.isEmpty()) {
            for (ZaSysDevice camera : oldMap.values()) {
                deviceService.deleteZaSysDeviceById(camera.getId());
                report(MessageBuilder.buildDevice(camera, MessageConstants.MSG_TYPE_DEVICE_DEL, "视频网关同步删除"));
            }
        }
        cache.setCacheMapValue(PLATFORM_NAME, gatewayInfo.getGatewayId(), System.currentTimeMillis());
    }

    @Override
    public String getCode() {
        return PLATFORM_NAME;
    }

    @Override
    public R doControl(ControlVo controlVo) {
        ZaSysDevice camera = controlVo.getDevice();
        if (camera == null) {
            return R.error("设备信息不存在");
        }

        ZaSysDevice netDevice = deviceService.selectZaSysDeviceByCode(camera.getNet(), null);
        if (netDevice == null) {
            return R.error("未找到视频网关");
        }
        GatewayVideoInfo.DeviceInfo.PlayUrl playUrl = JSONObject.parseObject(camera.getRemark(), GatewayVideoInfo.DeviceInfo.PlayUrl.class);
        //流地址
        if (ControlConstants.CMD_STREAM.equalsIgnoreCase(controlVo.getCommand())) {
            return R.success(playUrl.getFlv());
        } else if (ControlConstants.CMD_PLAY_BACK.equalsIgnoreCase(controlVo.getCommand())) {
            return R.error("暂不支持回放");
        } else if (ControlConstants.CMD_RECORDS.equalsIgnoreCase(controlVo.getCommand())) {
            return R.error("暂不支持回放");
        } else if (ControlConstants.CMD_PTZ.equalsIgnoreCase(controlVo.getCommand())) {
            return R.error("不支持云台控制");
        } else if (ControlConstants.CMD_SNAP.equalsIgnoreCase(controlVo.getCommand())) {
            //截图自己实现
            try {
                String rtsp = playUrl.getRtsp();
                if (StringUtils.isEmpty(rtsp)) {
                    log.error("截图 {} - {} 时未找到视频流", camera.getNet(), camera.getCode());
                    return R.error("未找到视频流");
                }

                String path = VideoUtil.ffmpeg(rtsp);
                if (StringUtils.isEmpty(path)) {
                    log.error("FFMPEG截图 {} - {} 失败", camera.getNet(), camera.getCode());
                    return R.error("截图失败");
                }

                File imgFile = new File(ZhianConfig.getUploadPath() + path);
                if (!imgFile.exists()) {
                    log.error("未找到FFMPEG截图文件 {} - {} : {}", camera.getNet(), camera.getCode(), path);
                    return R.error("截图文件不存在");
                }
                byte[] result = FileUtils.readFileToByteArray(imgFile);
                imgFile.delete();
                return R.success("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(result));


            } catch (Exception e) {
                e.printStackTrace();
                zaSysErrorService.log(ZaSysError.TYPE_API_ERROR, "视频网关反控失败", e.getMessage(), JSONObject.toJSONString(controlVo));
                return R.error("视频网关调用失败");
            }
        }
        return R.error("不支持操作");
    }
}
