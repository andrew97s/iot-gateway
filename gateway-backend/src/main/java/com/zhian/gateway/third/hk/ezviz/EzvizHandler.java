package com.zhian.gateway.third.hk.ezviz;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.lang.Assert;
import cn.hutool.core.util.StrUtil;
import cn.hutool.http.HttpUtil;
import com.alibaba.fastjson2.JSON;
import com.zhian.gateway.common.constant.Constants;
import com.zhian.gateway.consts.AlarmBigType;
import com.zhian.gateway.core.message.bo.AlarmPayload;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.consts.DeviceTypeEnum;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaPlugin;
import com.zhian.gateway.third.common.BasePlatformHandler;
import com.zhian.gateway.core.presence.bo.DeviceSyncInfo;
import com.zhian.gateway.core.presence.bo.SyncDevice;
import com.zhian.gateway.core.presence.util.DeviceUtil;
import com.zhian.gateway.third.common.constants.ControlConstants;
import com.zhian.gateway.third.hk.ezviz.vo.*;
import com.zhian.gateway.third.vo.ControlVo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

import static com.zhian.gateway.third.hk.ezviz.consts.EzvizConstants.*;

/**
 * 萤石云业务处理
 *
 * <br>
 * 对接文档见 <a href="https://open.ys7.com/help/1414">萤石云API</a>
 *
 * @author tongwenjin
 * @since 2024-11-26
 */
@Component
@Slf4j
public class EzvizHandler extends BasePlatformHandler<WebhookReq> {

    private Long tokenExpireTime;

    private String token;

    private ZaPlugin platform;

    @Override
    public boolean start(ZaPlugin platform) {
        this.platform = platform;

        // 校验配置是否合法
        try {
            Assert.notBlank(
                    platform.getConfigStr("appKey"),
                    "萤石云初始化失败,配置项:{appKey} 不能为空!"
            );
            Assert.notBlank(
                    platform.getConfigStr("appSecret"),
                    "萤石云初始化失败,配置项:{appSecret} 不能为空!"
            );
        } catch (Exception e) {
            logRuntime("萤石云启动失败", e.getMessage());
            return false;
        }

        super.start(platform);
        return true;
    }

    @Override
    public DeviceSyncInfo syncDevice() {
        if (!isAlive()) {
            return DeviceSyncInfo.fail("插件未运行");
        }
        return openSync("萤石设备同步", () -> DeviceSyncInfo.success(fetchAllDevice(0)));
    }

    @Override
    public DeviceSyncInfo syncDeviceStatus() {
        DeviceSyncInfo info = DeviceSyncInfo.success(0);
        info.setMsg("上下线由萤石回调上报");
        return info;
    }

    @Override
    public boolean stop() {
        running = false;
        return true;
    }

    @Override
    public String getCode() {
        return "ezviz";
    }

    @Override
    public R doControl(ControlVo controlVo) {
        // 获取流播放地址
        if (ControlConstants.CMD_STREAM.equals(controlVo.getCommand())) {
            // 创建&执行拉流请求
            FetchDeviceStreamReq req = new FetchDeviceStreamReq();
            req.setAccessToken(fetchToken());
            req.setDeviceSerial(controlVo.getCode());
            String streamUrl = platform.getConfigStr(
                    "streamReqUrl", "https://open.ys7.com/api/lapp/v2/live/address/get"
            );
            String streamResp = HttpUtil.post(streamUrl, req.getRequestAsMap());

            // 处理响应
            FetchDeviceStreamResp resp = JSON.parseObject(streamResp, FetchDeviceStreamResp.class);
            if (resp.isSuccess() && StrUtil.isNotBlank(resp.getData().getUrl())) {
                // 此处从萤石云返回的流地址有效期默认为24h,过期需重新拉取
                return R.success(resp.getData().getUrl());
            }
            else {
                log.error("萤石云获取流失败,msg:{}" , resp.getMsg());
                R.error("获取流失败!");
            }
        } else {
            return R.error("萤石云暂未实现反控(code: " + controlVo.getCommand() + " )功能!");
        }

        return R.error("萤石云暂未实现反控功能!");
    }

    @Override
    public void doHandle(WebhookReq req) {
        // 消息类型
        String type = req.getHeader().getType();
        ZaSysDevice device = null;
        switch (type) {
            // 心跳 - 直接忽略
            case MSG_TYPE_API:
                return;
            // 设备状态 - TODO 待实现
            case MSG_TYPE_STATUS:
                DeviceStatusBody statusBody = req.getReqBody(DeviceStatusBody.class);
                return;
            // 告警
            case MSG_TYPE_ALARM:
                AlarmBody alarmBody = req.getReqBody(AlarmBody.class);
                device = DeviceUtil.syncDevice(
                        SyncDevice.builder()
                                .code(alarmBody.getDevSerial())
                                .name(alarmBody.getChannelName())
                                .typeCode(DeviceTypeEnum.ICFD.getCode())
                                .pfCode(getCode())
                                .build()
                );
                // 解析告警图片
                List<AlarmBody.Picture> picList = alarmBody.getPictureList();
                String imageUrl = null;
                if (CollUtil.isNotEmpty(picList)) {
                    imageUrl = picList.stream()
                            .map(AlarmBody.Picture::getUrl)
                            .collect(Collectors.joining(","));
                }
                reportEzvizAlarm(device, alarmBody.getAlarmType(), imageUrl);
                break;
            // 设备在离线
            case MSG_TYPE_ONLINE:
                DeviceOnlineBody onlineBody = req.getReqBody(DeviceOnlineBody.class);
                // 同步设备信息
                DeviceUtil.syncDevice(
                        SyncDevice.builder()
                                .code(onlineBody.getSubSerial())
                                .online(DEVICE_ONLINE.equals(onlineBody.getMsgType()) ? Constants.YES : Constants.NO)
                                .name(onlineBody.getDeviceName())
                                .model(onlineBody.getDevType())
                                .ip(onlineBody.getNatIp())
                                .pfCode(getCode())
                                .typeCode(DeviceTypeEnum.ICFD.getCode())
                                .wireless(Constants.YES)
                                .build()
                );
                break;
        }

    }

    private int fetchAllDevice(Integer currentPage) {
        // 分页查询设备信息&同步
        FetchDeviceReq req = new FetchDeviceReq();
        req.setPageStart(currentPage);
        req.setAccessToken(fetchToken());

        // 发送设备查询请求
        String deviceUrl = platform.getConfigStr("deviceReqUrl", "https://open.ys7.com/api/lapp/device/list");
        String deviceResp = HttpUtil.post(deviceUrl, req.getRequestAsMap());
        FetchDeviceResp resp = JSON.parseObject(deviceResp, FetchDeviceResp.class);

        if (resp.isSuccess() && CollUtil.isNotEmpty(resp.getData())) {
            FetchDeviceResp.PageData pageData = resp.getPage();
            List<FetchDeviceResp.DeviceData> deviceData = resp.getData();
            log.info(" 查询萤石云设备第 {} 页,返回 {} 条设备数据!", currentPage, deviceData.size());
            int count = deviceData.size();
            for (FetchDeviceResp.DeviceData device : deviceData) {
                DeviceUtil.syncDevice(
                        SyncDevice.builder()
                                .code(device.getDeviceSerial())
                                .name(device.getDeviceName())
                                .ip(device.getNetAddress())
                                .pfCode(getCode())
                                .wireless(Constants.YES)
                                .typeCode(DeviceTypeEnum.ICFD.getCode())
                                .model(device.getDeviceType())
                                .online(device.getStatus() + "")
                                .remark(JSON.toJSONString(device))
                                .build()
                );
            }
            // 当前页不是尾页 - 递归执行
            if (pageData != null && pageData.getPage() * pageData.getSize() < pageData.getTotal() && currentPage <= 100) {
                count += fetchAllDevice(req.getPageStart() + 1);
            }
            return count;
        }
        if (resp == null || !resp.isSuccess()) {
            log.error("查询萤石云设备列表(第 {} 页)失败,msg:{}", currentPage, resp == null ? "空响应" : resp.getMsg());
        }
        return 0;
    }


    private String fetchToken() {
        // token未过期 - 直接返回
        if (StrUtil.isNotBlank(token) && (tokenExpireTime - System.currentTimeMillis() > 10 * 60 * 1000L)) {
            return token;
        }
        // 获取配置
        String tokenReqUrl = platform.getConfigStr(
                "tokenReqUrl", "https://open.ys7.com/api/lapp/token/get"
        );
        String appKey = platform.getConfigStr("appKey");
        String appSecret = platform.getConfigStr("appSecret");
        // 发送token请求
        String tokenResp = HttpUtil.post(tokenReqUrl, new FetchTokenReq(appKey, appSecret).getRequestAsMap());
        FetchTokenResp resp = JSON.parseObject(tokenResp, FetchTokenResp.class);
        // 处理token响应
        if (resp.isSuccess() && StrUtil.isNotBlank(resp.getData().getAccessToken())) {
            this.token = resp.getData().getAccessToken();
            this.tokenExpireTime = resp.getData().getExpireTime();
        } else {
            log.error("获取萤石云token失败,response:{}", tokenResp);
            throw new RuntimeException("操作失败,获取萤石云token为空!");
        }

        return token;
    }

    /**
     * 萤石告警码是英文。火警、故障按字面归类，其余按事件；名称里带恢复的走恢复状态。
     */
    private void reportEzvizAlarm(ZaSysDevice device, String alarmType, String imageUrl) {
        int category = AlarmBigType.EVENT.getCategory();
        boolean recovered = false;
        if (ALARM_TYPE_FIRE.equals(alarmType) || ALARM_TYPE_FIRE_TRIG.equals(alarmType)
                || ALARM_TYPE_SMOKE_ALARM.equals(alarmType) || ALARM_TYPE_FIREREST.equals(alarmType)) {
            category = AlarmBigType.FIRE.getCategory();
            recovered = ALARM_TYPE_FIREREST.equals(alarmType);
        } else if (ALARM_TYPE_SHELTER.equals(alarmType) || ALARM_TYPE_VIDEO_LOSS.equals(alarmType)
                || ALARM_TYPE_UNDER_VOLTAGE.equals(alarmType) || ALARM_TYPE_DEV_FAILURE.equals(alarmType)
                || ALARM_TYPE_DEV_TAMPERING.equals(alarmType) || ALARM_TYPE_DEV_TAMPER_RECOVER.equals(alarmType)
                || ALARM_TYPE_DEV_SIM_EXCEP.equals(alarmType) || ALARM_TYPE_DEV_SIM_RECOV.equals(alarmType)
                || ALARM_TYPE_HDD_FULL.equals(alarmType) || ALARM_TYPE_HDD_FREE.equals(alarmType)
                || ALARM_TYPE_HDD_EXCEPTION.equals(alarmType) || ALARM_TYPE_HDD_RECOV.equals(alarmType)) {
            category = AlarmBigType.FAULT.getCategory();
            recovered = ALARM_TYPE_DEV_TAMPER_RECOVER.equals(alarmType)
                    || ALARM_TYPE_DEV_SIM_RECOV.equals(alarmType)
                    || ALARM_TYPE_HDD_FREE.equals(alarmType)
                    || ALARM_TYPE_HDD_RECOV.equals(alarmType);
        } else if (ALARM_TYPE_CLEAR.equals(alarmType)) {
            recovered = true;
        }
        String state = recovered ? AlarmPayload.STATE_RECOVERED : AlarmPayload.STATE_ACTIVE;
        reportAlarm(device, alarmType, alarmType, imageUrl, state, category);
    }
}
