package com.zhian.gateway.third.jadebird;

import cn.hutool.core.thread.ThreadUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.core.message.bo.Message;
import com.zhian.gateway.core.message.bo.MsgProcessContext;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import com.zhian.gateway.sys.utils.MessageUtil;
import com.zhian.gateway.third.common.BasePlatformHandler;
import com.zhian.gateway.core.presence.bo.DeviceSyncInfo;
import com.zhian.gateway.third.jadebird.util.JBApiUtil;
import com.zhian.gateway.third.jadebird.util.JbProtocolParser;
import com.zhian.gateway.third.jadebird.vo.Facility;
import com.zhian.gateway.third.jadebird.vo.MonitorMsg;
import com.zhian.gateway.third.vo.ControlVo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 青鸟云平台对接处理器，通过HTTP接口接收消息 TODO
 */
@Component
@Slf4j
public class JadebirdCloudHandler extends BasePlatformHandler {
    public static final String PLATFORM_NAME = "jb";
    public static final String PROTOCOL_NAME = "jb";
    private static JBApiUtil JB_API;
    @Autowired
    private IZaSysDeviceService deviceService;

    @Override
    public boolean start(ZaSysPlatform zaSysPlatform) {
        super.start(zaSysPlatform);
        JB_API = new JBApiUtil(zaSysPlatform);
        log.info("等待青鸟云平台推送过来的数据");
        return true;
    }

    @Override
    public DeviceSyncInfo syncDevice() {
        if (!isAlive()) {
            return DeviceSyncInfo.fail("插件未运行");
        }
        return openSync("青鸟云设备同步", () -> DeviceSyncInfo.success(syncAllIfNeeded(platform, 1)));
    }


    @Override
    public String getCode() {
        return PLATFORM_NAME;
    }

    /**
     * 反向控制 TODO
     *
     * @param controlVo
     * @return
     */
    @Override
    public R doControl(ControlVo controlVo) {
        // 校验
        if (!isAlive()) {
            log.error("青鸟云插件暂时停止");
            return R.error("插件暂时停止");
        }
        ZaSysDevice device = controlVo.getDevice();
        device = deviceService.selectZaSysDeviceByCode(device.getCode(), device.getNet());
        if (device == null) {
            return R.error("反控操作失败,device 不能为空!");
        }

        String[] cmds = controlVo.getCommand().split(",");
        for (String cmd : cmds) {
            // 消音
            if ("mute".equals(cmd)) {
                JB_API.mute(device.getBizId(), device.getCode());
            }
            // 复位 - 待实现
            if ("reset".equals(cmd)) {
                log.warn("反控操作暂未实现复位操作!");
            }
        }
        return R.success();
    }

    /**
     * 处理接收到的消息 TODO
     *
     * @param msgObj
     * @return
     */
    @Override
    public void doHandle(Object msgObj) {
        MonitorMsg monitorMsg = JSONObject.parseObject(msgObj.toString(), MonitorMsg.class);
        ZaSysDevice sysDevice = JbProtocolParser.requireDevice(monitorMsg.getFacility(), getCode());

        if (sysDevice == null) {
            log.error("处理青鸟云设备失败,注册设备失败!");
            return;
        }

        MessageUtil.setDevice(sysDevice);

        // 解析告警 & 业务监测数据
        MsgProcessContext.getProcessInfo().setDevice(sysDevice);
        List<Message> msgList = JbProtocolParser.extractMessage(sysDevice, monitorMsg);

        MsgProcessContext.addMsg(msgList);
    }

    private int syncAllIfNeeded(ZaSysPlatform platform, int currentPage) {
        HashMap<String, Object> params = new HashMap<>();
        params.put("pageNum", currentPage);
        params.put("pageSize", 400);
        JSONObject result = JB_API.get(JBApiUtil.AuthType.TOKEN, "/api/facilities/list", params);

        if (result != null && Integer.valueOf(1).equals(result.getInteger("code"))) {
            Integer pageNum = result.getInteger("pageNum");
            Integer pageSize = result.getInteger("pageSize");
            Integer total = result.getInteger("total");

            JSONArray data = result.getJSONArray("data");
            int count = data == null ? 0 : data.size();
            if (data != null) {
            for (int i = 0; i < data.size(); i++) {
                JSONObject item = data.getJSONObject(i);
                // 提取设备信息
                Facility facility = new Facility();
                facility.setId(item.getLong("id"));
                facility.setNet(item.getString("net"));
                facility.setAddrStr(item.getString("addrStr"));
                facility.setFacilitiesCode(item.getInteger("facilitiesCode"));
                facility.setFacilitiesTypeCode(item.getInteger("facilitiesTypeCode"));
                facility.setDescr(item.getString("descr"));
                facility.setIsWireless(item.getString("isWireless"));
                facility.setVoltage(item.getString("voltage"));
                facility.setRssi(item.getString("rssi"));
                facility.setTemperature(item.getString("temperature"));
                facility.setLongitude(item.getBigDecimal("longitude"));
                facility.setLatitude(item.getBigDecimal("latitude"));
                facility.setThresholdHigh(item.getBigDecimal("thresholdHigh"));
                facility.setThresholdLow(item.getBigDecimal("thresholdLow"));
                facility.setAnalogValue(item.getBigDecimal("analogValue"));
                facility.setAnalogType(item.getString("analogType"));
                // 同步设备
                this.manualSyncDevice(
                        ()-> JbProtocolParser.requireDevice(facility, getCode()) ,
                        JSON.toJSONString(facility)
                );
            }
            }

            if (pageNum != null && pageSize != null && total != null && (long) pageNum * pageSize < total) {
                log.info("尝试同步下一页数据(当前页:{},总共:{}条数据)", pageNum, total);
                ThreadUtil.sleep(1000);
                count += syncAllIfNeeded(platform, ++currentPage);
            }
            return count;
        }
        log.error("请求青鸟云设备列表失败:{}", result != null ? result.getString("message") : "响应结果为空");
        return 0;
    }
}
