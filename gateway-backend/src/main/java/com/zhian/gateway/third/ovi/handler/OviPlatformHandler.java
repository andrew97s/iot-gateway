package com.zhian.gateway.third.ovi.handler;

import cn.hutool.core.util.StrUtil;
import com.zhian.gateway.common.constant.Constants;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.consts.DeviceTypeEnum;
import com.zhian.gateway.core.message.bo.TelemetryPayload;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import com.zhian.gateway.third.common.BasePlatformHandler;
import com.zhian.gateway.core.presence.bo.SyncDevice;
import com.zhian.gateway.core.presence.util.DeviceUtil;
import com.zhian.gateway.third.ovi.vo.OviData;
import com.zhian.gateway.third.vo.ControlVo;
import com.zhian.gateway.third.vo.MqMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 欧孚平台对接消息处理器
 *
 * @author tongwenjin
 * @since 2024/8/6
 */

@Component
@Slf4j
public class OviPlatformHandler extends BasePlatformHandler<Map<String,String>> {

    public static final String CACHE_MAP = "ovi";
    public static final Integer OFFLINE_HOURS = 6;
    private static boolean RUNNING = false;

    @Override
    public boolean start(ZaSysPlatform zaSysPlatform) {
        return RUNNING = true;
    }

    @Override
    public boolean stop() {
        return RUNNING = false;
    }

    @Override
    public boolean isAlive() {
//        ZaSysDevice dc = new ZaSysDevice();
//        dc.setType(DeviceTypeEnum.BRACELET.getCode());
//        List<ZaSysDevice> list = deviceService.selectZaSysDeviceList(dc);
//
//        for(ZaSysDevice zaSysDevice:list) {
//            Long last = cache.getCacheMapValue(CACHE_MAP, "heart_"+zaSysDevice.getId());
//            //判断是否离线
//            if (zaSysDevice.getOnline().equalsIgnoreCase(DictValue.DEVICE_ONLINE)
//                    && (last == null || last + OFFLINE_HOURS * 3600 * 1000 < System.currentTimeMillis())) {
//
//                zaSysDevice.setOnline(DictValue.DEVICE_OFFLINE);
//                deviceService.updateZaSysDevice(zaSysDevice);
//
//                // TODO 离线消息
//                // pushState(zaSysDevice, AlarmType.OFFLINE.getCode());
//            }
//        }
        return RUNNING;
    }

    @Override
    public String getCode() {
        return "ovi";
    }

    @Override
    public R doControl(ControlVo controlVo) {
        return R.error("欧孚暂不支持设备反控");
    }

    @Override
    public void doHandle(Map<String,String> request) {
        // 解析request
        OviData oviData = OviData.newInstance(request);
        // 同步&查询对应设备数据
        assert oviData != null;
        SyncDevice syncDevice = SyncDevice.builder()
                .code(oviData.getCode())
                .name(oviData.getCode())
                .typeCode(DeviceTypeEnum.BRACELET.getCode())
                // 此出设备型号固定写死
                .model("B2315G_QingNiaoZhiAn")
                .pfCode(getCode())
                .wireless(Constants.YES).build();
        ZaSysDevice device = DeviceUtil.syncDevice(syncDevice );
        markOnline(device, "收到手环数据");

        // 4计步 6心率 11翻转 12温度 14双温度 10血糖 8血压 31血氧 58睡眠 30电量 16定位 5计步
        String type = request.get("type");
        Set<String> measureTypes = Stream.of("4", "6", "11", "12", "14", "10", "8", "31", "58", "30", "16", "5").collect(Collectors.toSet());
        if (measureTypes.contains(type)) {
            List<TelemetryPayload.Telemetry> items = new ArrayList<>();
            items.add(telemetryItem("battery", "电量", request.get("battery"), "%"));
            items.add(telemetryItem("rssi", "信号", request.get("signal"), null));
            items.add(telemetryItem(type, "监测" + type, request.get("value"), null));
            reportTelemetry(device, items);
        } else if (StrUtil.isNotBlank(type)) {
            reportAlarm(device, type, "手环告警 " + type, null);
        }
    }

    private MqMessage.Facility extractFacility(ZaSysDevice device , Map<String,String> request) {
        MqMessage.Facility facility = new MqMessage.Facility();
        // 设备名称和编码固定为IMEI编码
        facility.setCode(device.getCode());
        facility.setName(device.getName());
        // 固定为无线设备
        facility.setWireless(true);
        // 此处收到消息及代表手环设备为正常在线状态
        facility.setOnLine(true);
        facility.setPfCode(getCode());
        facility.setModel(device.getModel());
        facility.setType(device.getType());
        // 设备基础监测数据
        String signal = request.get("signal");
        String battery = request.get("battery");
        if (StrUtil.isNotBlank(signal)) {
            facility.setRssi(Integer.parseInt(signal));
        }
        if (StrUtil.isNotBlank(battery)) {
            facility.setRssi(Integer.parseInt(battery));
        }

        return facility;
    }
}
