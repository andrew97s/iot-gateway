package com.zhian.gateway.third.dahua;

import com.alibaba.fastjson2.JSONObject;
import com.dahuatech.icc.oauth.model.v202010.OauthConfigUserPwdInfo;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.common.utils.ip.IpUtils;
import com.zhian.gateway.consts.MessageConstants;
import com.zhian.gateway.core.message.builder.MessageBuilder;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaPlugin;
import com.zhian.gateway.third.common.BasePlatformHandler;
import com.zhian.gateway.third.common.constants.ControlConstants;
import com.zhian.gateway.third.common.vo.CarIoMsg;
import com.zhian.gateway.third.common.vo.DoorIoMsg;
import com.zhian.gateway.third.common.vo.ViCallRecord;
import com.zhian.gateway.third.dahua.service.DahuaIccService;
import com.zhian.gateway.core.presence.bo.DeviceSyncInfo;
import com.zhian.gateway.third.dahua.vo.IccAlarmMsg;
import com.zhian.gateway.third.vo.ControlVo;

import java.util.LinkedHashMap;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Date;

/**
 * 对接大华ICC平台
 * ip  是大华平台的地址
 * port 是大华平台API的端口
 * {
 *     "username":"openapi账号"，
 *     "password":"openapi密码"，
 *     "client_id":"凭证key"，
 *     "client_secret":"凭证密钥"
 * }
 */
@Component("dhIccHandler")
@Slf4j
public class DhIccHandler extends BasePlatformHandler {
    public static final String PLATFORM_NAME = "dhIcc";
    OauthConfigUserPwdInfo oauthConfig = null;

    @Autowired
    private DahuaIccService iccService;

    @Override
    public boolean start(ZaPlugin platform) {
        log.info("启动大华ICC对接插件：{}", platform.getCode());
        this.platform = platform;
        if(StringUtils.isEmpty(platform.getIp()) || StringUtils.isEmpty(platform.getConfigStr("clientId"))){
            log.error("大华ICC平台配置参数不全，无法启动: {}", platform);
            return false;
        }
        oauthConfig = new OauthConfigUserPwdInfo(platform.getIp(), platform.getConfigStr("clientId"), platform.getConfigStr("clientSecret"), platform.getConfigStr("username"), platform.getConfigStr("password"), false, platform.getPort().toString());
        oauthConfig.getHttpConfigInfo().setReadTimeout(-1l);//设置读取超时时间，单位毫秒，默认-1
        oauthConfig.getHttpConfigInfo().setConnectionTimeout(-1l);//设置连接超时，单位毫秒，默认-1

        String token = iccService.getToken(oauthConfig);
        if(token != null){
            log.info("获取大华ICC对接令牌：{}", token);

            //订阅告警事件
            subscribe();
            running = true;
        }
        return running;
    }

    /**
     * 订阅ICC告警事件
     */
    private void subscribe(){
        String url = platform.getConfigStr("callback");
        if(StringUtils.isEmpty(url)){
            url = "http://"+ IpUtils.getHostIp()+":9200/dahua/icc";
        }

        if(!platform.getConfigStr("subscribe", "0").equalsIgnoreCase("1")){
            log.info("不需要订阅大华ICC告警事件");
            iccService.unSubscribe(url);
            return;
        }

        if(iccService.subscribe(url)){
            log.info("订阅大华ICC告警事件成功: {}", url);
        }else{
            log.error("订阅大华ICC告警事件失败: {}", url);
        }
    }

    @Override
    public boolean stop() {
        if(platform != null){
            log.info("停止大华{}的相关操作", platform.getCode());
            String url = platform.getConfigStr("callback");
            if(StringUtils.isEmpty(url)){
                url = "http://"+IpUtils.getHostIp()+":9200/dahua/icc";
            }
            iccService.unSubscribe(url);
            iccService.stop();
            running = false;
        }
        return true;
    }

    /**
     * 确认第三方对接服务是否正常
     * @return
     */
    @Override
    public boolean isAlive(){
        if(platform == null){
            return false;
        }
        return running;
    }

    @Override
    public String getCode() {
        return PLATFORM_NAME;
    }


    /**
     * 反向控制
     * @param controlVo 控制对象
     * @return AjaxResult
     */
    @Override
    public DeviceSyncInfo syncDevice() {
        if (!isAlive()) {
            return DeviceSyncInfo.fail("插件未运行");
        }
        iccService.refreshToken();
        return openSync("ICC设备同步", () -> DeviceSyncInfo.success(iccService.syncDevices(this)));
    }

    @Override
    public R doControl(ControlVo controlVo){
        ZaSysDevice camera = controlVo.getDevice();
        if(camera == null){
            return R.error("设备信息不存在");
        }

        //流地址自动拼接，默认ws协议,支持参数请求http协议
        if(ControlConstants.CMD_STREAM.equalsIgnoreCase(controlVo.getCommand())){
            return iccService.realPlay(camera);
        }else if(ControlConstants.CMD_PLAY_BACK.equalsIgnoreCase(controlVo.getCommand())){
            return iccService.queryRecordStream(camera, controlVo.getValue());
        }else if(ControlConstants.CMD_RECORDS.equalsIgnoreCase(controlVo.getCommand())){
            return iccService.queryRecords(camera, controlVo.getValue());
        }else if (ControlConstants.CMD_SNAP.equalsIgnoreCase(controlVo.getCommand())) {
            String url = iccService.snapPicture(camera, 0);
            if(url != null){
                return iccService.responseImage(url);
            }else{
                return R.error("读取图片失败");
            }
        }else if (ControlConstants.CMD_PTZ.equalsIgnoreCase(controlVo.getCommand())) {
            //云台控制
            iccService.ptz(camera, controlVo.getValue(), platform);
            return R.success();
        }
        return R.error("暂不支持的控制");
    }

    /**
     * 处理接收到的消息,主要是发现新设备/设备注册/智能告警事件
     * @param msgObj
     */
    @Override
    public void doHandle(Object msgObj){
        IccAlarmMsg alarmMsg = (msgObj instanceof IccAlarmMsg) ?
                (IccAlarmMsg) msgObj : JSONObject.parseObject(msgObj.toString(), IccAlarmMsg.class);
        if(alarmMsg.getCategory() == null) {
            log.error("暂不支持的消息: {}", msgObj);
        }else if(alarmMsg.getCategory().equalsIgnoreCase("business")){
            processBusiness(alarmMsg);
        }
        else if(alarmMsg.getCategory().equalsIgnoreCase("alarm")){
            processAlarm(alarmMsg);
        }
        else if(alarmMsg.getCategory().equalsIgnoreCase("state")){
            log.warn("忽略未建模的状态报文: {}", msgObj);
        }else{
            log.error("暂不支持的消息大类: {}", alarmMsg.getCategory());
        }
    }

    /**
     * 处理业务事件
     * @param alarmMsg
     */
    public void processBusiness(IccAlarmMsg alarmMsg){
        if(alarmMsg.getMethod().toLowerCase().startsWith("device.")){
            IccAlarmMsg.Info info = JSONObject.parseObject(alarmMsg.getInfo(), IccAlarmMsg.Info.class);
            if(alarmMsg.getMethod().equalsIgnoreCase("device.delete")){
                ZaSysDevice zaSysDevice =deviceService.selectZaSysDeviceByCode(info.getDeviceCode(), "icc");
                if(zaSysDevice == null){
                    log.error("大华摄像机{}未注册，不需要同步删除", info.getDeviceCode());
                }
                else{
                    deviceService.deleteZaSysDeviceById(zaSysDevice.getId());
                    report(MessageBuilder.buildDevice(
                            zaSysDevice, MessageConstants.MSG_TYPE_DEVICE_DEL, "ICC平台同步删除设备"));
                }
            }else{
                log.info("摄像机设备变更{}，将进行一次设备同步", alarmMsg.getMethod());
                //iccService.syncDevice(this);
            }
        }else if(alarmMsg.getMethod().equalsIgnoreCase("callRecord.msg")){
            //对讲
            ViCallRecord callRecord = JSONObject.parseObject(alarmMsg.getInfo(), ViCallRecord.class);
            JSONObject info = JSONObject.parseObject(alarmMsg.getInfo());

            ZaSysDevice zaSysDevice =deviceService.selectZaSysDeviceByCode(callRecord.getCalleeCode(), "icc");
            if(zaSysDevice == null){
                log.error("大华设备{}未在ICC平台注册", callRecord.getCalleeCode());
                return;
            }

            if(info.containsKey("time")){
                callRecord.setBeginTime(new Date(info.getLong("time")));
            }
            if(info.containsKey("endTime")){
                callRecord.setEndTime(new Date(info.getLong("endTime")));
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("callerCode", callRecord.getCallerCode());
            data.put("callerName", callRecord.getCallingDeviceName());
            data.put("calleeCode", callRecord.getCalleeCode());
            data.put("calleeName", callRecord.getCalledDeviceName());
            data.put("connectStatus", callRecord.getConnectStatus());
            data.put("beginTime", callRecord.getBeginTime() == null ? null : callRecord.getBeginTime().getTime());
            data.put("endTime", callRecord.getEndTime() == null ? null : callRecord.getEndTime().getTime());
            data.put("duration", callRecord.getCallDuration());
            reportBusiness(zaSysDevice, "call", "可视对讲", null, data);
        }
        else if(alarmMsg.getMethod().equalsIgnoreCase("car.access")) {
            CarIoMsg carIoMsg = new CarIoMsg();
            String deviceCode = null;
            JSONObject info = JSONObject.parseObject(alarmMsg.getInfo());
            carIoMsg.setMsgId(alarmMsg.getId());
            if(info.containsKey("exitTime") && info.get("exitTime") != null){
                deviceCode = info.getString("exitSluiceDevChnid");
                carIoMsg.setType("2");
                carIoMsg.setGateName(info.getString("exitSluiceDevChnname"));
                carIoMsg.setPlate(info.getString("exitCarNum"));
                carIoMsg.setIoTime(info.getDate("exitTime"));
                carIoMsg.setImgFile(iccService.downloadImg(info.getString("realCapturePicPathExit"), deviceCode));
            }else{
                deviceCode = info.getString("enterSluiceDevChnid");
                carIoMsg.setType("1");
                carIoMsg.setGateName(info.getString("enterSluiceDevChnname"));
                carIoMsg.setPlate(info.getString("carNum"));
                carIoMsg.setIoTime(info.getDate("enterTime"));
                carIoMsg.setImgFile(iccService.downloadImg(info.getString("realCapturePicPathEnter"), info.getString(deviceCode)));
            }

            ZaSysDevice zaSysDevice =deviceService.selectZaSysDeviceByCode(deviceCode, "icc");
            if(zaSysDevice == null){
                log.error("大华设备{}未在ICC平台注册", deviceCode);
                return;
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("action", carIoMsg.getType());
            data.put("plate", carIoMsg.getPlate());
            data.put("gateName", carIoMsg.getGateName());
            data.put("time", carIoMsg.getIoTime() == null ? null : carIoMsg.getIoTime().getTime());
            reportBusiness(zaSysDevice, "gate", "车辆通行", carIoMsg.getImgFile(), data);

        }else {
            //cardRecord.offline	离线补采刷卡记录	门禁管理
            //delivery-state.change	门禁授权结果推送事件	门禁管理
            //visitor.record	访客行踪推送	访客管理	访客通行记录：门禁、可视对讲、人员识别、停车场
            //visitor.status	访客状态变更	访客管理	访客预约（新增）、登记、签离、取消预约
            //car.capture	过车事件	停车场管理	抓拍记录和进出场区记录，道闸设备触发
            log.error("暂不支持大华业务事件：{}", alarmMsg.getMethod());
        }
    }


    /**
     * 处理告警消息
     * @param alarmMsg
     */
    private void processAlarm(IccAlarmMsg alarmMsg){
        IccAlarmMsg.Info alarmInfo = JSONObject.parseObject(alarmMsg.getInfo(), IccAlarmMsg.Info.class);
        ZaSysDevice zaSysDevice =deviceService.selectZaSysDeviceByCode(alarmInfo.getDeviceCode(), "icc");
        if(zaSysDevice == null){
            log.error("大华设备{}未在ICC平台注册", alarmInfo.getDeviceCode());
            return;
        }

        // 门禁模块，如果是通行事件，按业务数据单独处理
        if(alarmInfo.getUnitType() == 7 && StringUtils.isNotEmpty(alarmInfo.getExtend())){
            JSONObject ext = JSONObject.parseObject(alarmInfo.getExtend());
            if(ext != null && ext.containsKey("openResult") && Integer.valueOf(1).equals(ext.getInteger("openResult"))){
                DoorIoMsg doorIoMsg = new DoorIoMsg();
                doorIoMsg.setDoorName(ext.getString("acsChannelName"));
                doorIoMsg.setMsgId(ext.getString("id"));
                doorIoMsg.setIdnum(ext.getString("paperNumber"));
                doorIoMsg.setIoTime(ext.getDate("swingTime"));
                doorIoMsg.setPersonNo(ext.getString("personCode"));
                doorIoMsg.setName(ext.getString("personName"));
                Integer visitor = ext.getInteger("vRecordFlag");
                doorIoMsg.setUserType(visitor != null && visitor == 0 ? "0" : "1");
                doorIoMsg.setImgFile(iccService.downloadImg(ext.getString("recordImage1"), alarmInfo.getDeviceCode()));
                String openType = ext.getString("openTypeStr");
                doorIoMsg.setType(openType != null && openType.contains("开门") ? "1" : "2");

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("action", doorIoMsg.getType());
                data.put("personName", doorIoMsg.getName());
                data.put("personNo", doorIoMsg.getPersonNo());
                data.put("idNum", doorIoMsg.getIdnum());
                data.put("userType", doorIoMsg.getUserType());
                data.put("doorName", doorIoMsg.getDoorName());
                data.put("time", doorIoMsg.getIoTime() == null ? null : doorIoMsg.getIoTime().getTime());
                reportBusiness(zaSysDevice, "door", "门禁通行", doorIoMsg.getImgFile(), data);
                return;
            }
        }

        if(alarmInfo.getStatus() == null) {
            String pic = null;
            if(StringUtils.isNotEmpty(alarmInfo.getAlarmPicture())){
                pic = iccService.downloadImg(alarmInfo.getAlarmPicture(), zaSysDevice.getCode(), alarmInfo.getAlarmType());
            }
            reportAlarm(zaSysDevice, String.valueOf(alarmInfo.getAlarmType()), zaSysDevice.getName(), pic);
            return;
        }
        if (alarmInfo.getStatus() == 1) {
            devicePresenceService.explicitOnline(zaSysDevice, "设备上线");
        } else if (alarmInfo.getStatus() == 0) {
            devicePresenceService.explicitOffline(zaSysDevice, "设备离线");
        } else {
            log.error("不支持的设备状态: {}", alarmMsg);
        }
    }

}
