package com.zhian.gateway.third.ovi.handler;

import cn.hutool.core.util.StrUtil;
import com.zhian.gateway.common.constant.Constants;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.consts.DeviceTypeEnum;
import com.zhian.gateway.core.message.bo.TelemetryPayload;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.third.common.BasePlatformHandler;
import com.zhian.gateway.core.presence.bo.SyncDevice;
import com.zhian.gateway.core.presence.util.DeviceUtil;
import com.zhian.gateway.third.ovi.vo.BandDataV2;
import com.zhian.gateway.third.vo.ControlVo;
import com.zhian.gateway.third.vo.MqMessage;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 智能手环消息处理器(安全守护)
 *
 * @author tongwenjin
 * @since 2024/8/12
 */

@Component
public class BandHandlerV2 extends BasePlatformHandler<BandDataV2> {
    public static final String CACHE_MAP = "aqsh";

    public static final Integer OFFLINE_HOURS = 6;

    private static boolean RUNNING = false;

    @Override
    public String getCode() {
        return "aqsh";
    }

    @Override
    public R doControl(ControlVo controlVo) {
        return R.error("暂未实现反控功能!");
    }

    @Override
    public void doHandle(BandDataV2 data) {
        // 获取消息类型
        String dataType = data.getDataType();
        String imei = data.getData() != null ?
                data.getData().getImei() : data.getAlarmData().getSerialNumber();
        // 同步&查询对应设备数据
        SyncDevice syncDevice = SyncDevice.builder()
                .code(imei)
                .name(imei)
                .typeCode(DeviceTypeEnum.BRACELET.getCode())
                // 此处设备型号固定写死
                .model(data.getData() != null ? data.getData().getModel() : "aqsh01")
                .pfCode(getCode())
                .wireless(Constants.YES).build();
        ZaSysDevice device = DeviceUtil.syncDevice(syncDevice);
        markOnline(device, "收到手环数据");

        if (!"alarm".equals(dataType)) {
            BandDataV2.Data body = data.getData();
            List<TelemetryPayload.Telemetry> items = new ArrayList<>();
            if (body != null) {
                items.add(telemetryItem("battery", "电量", body.getBattery(), "%"));
                items.add(telemetryItem("heartRate", "心率", body.getHeartRate(), "bpm"));
                items.add(telemetryItem("bloodOxygen", "血氧", body.getBloodOxygen(), "%"));
                items.add(telemetryItem("bloodPressureMax", "收缩压", body.getBloodPressureMax(), "mmHg"));
                items.add(telemetryItem("bloodPressureMin", "舒张压", body.getBloodPressureMin(), "mmHg"));
                items.add(telemetryItem("steps", "步数", body.getSteps(), null));
            }
            reportTelemetry(device, items);
        } else if (data.getAlarmData() != null) {
            reportAlarm(device, data.getAlarmData().getNotificationType(), "手环告警", null);
        }
    }

    private MqMessage.Facility extractFacility(BandDataV2 bandData, ZaSysDevice device) {
        BandDataV2.Data data = bandData.getData();
        BandDataV2.AlarmData alarmData = bandData.getAlarmData();
        MqMessage.Facility facility = new MqMessage.Facility();
        // 设备名称和编码固定为IMEI编码
        String imei = bandData.getData() != null ?
                bandData.getData().getImei() : bandData.getAlarmData().getSerialNumber();
        facility.setCode(imei);
        facility.setName(imei);
        // 固定为无线设备
        facility.setWireless(true);
        // 此处收到消息及代表手环设备为正常在线状态
        facility.setOnLine(true);
        facility.setPfCode(getCode());
        facility.setModel("aqsh01");
        facility.setType(device.getType());
        // 设备基础监测数据
        String battery = data != null ? data.getBattery() : alarmData.getPower();
        String rssi = alarmData != null ? alarmData.getGSM() : null;
        if (StrUtil.isNotBlank(battery)) {
            facility.setVoltage(Integer.parseInt(battery));
        }
        if (StrUtil.isNotBlank(rssi)) {
            facility.setRssi(Integer.parseInt(rssi));
        }

        return facility;
    }
}
