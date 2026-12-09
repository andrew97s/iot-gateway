package com.zhian.gateway.third.video.roc_v2;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSONObject;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.exception.base.BaseException;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaPlugin;
import com.zhian.gateway.core.plugin.PluginHealthResult;
import com.zhian.gateway.third.common.BasePlatformHandler;
import com.zhian.gateway.core.presence.bo.SyncDevice;
import com.zhian.gateway.core.presence.util.DeviceUtil;
import com.zhian.gateway.third.common.constants.ControlConstants;
import com.zhian.gateway.third.utils.SerialPortUtil;
import com.zhian.gateway.third.video.roc.RocHandler;
import com.zhian.gateway.third.video.roc.event.RocFaceEvent;
import com.zhian.gateway.third.vo.ControlVo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

@SuppressWarnings("CallToPrintStackTrace")
@Component
@Slf4j
public class RocV2Handler extends BasePlatformHandler<Object> {

    public static final String PLATFORM_NAME = "roc_v2";

    public static final String PROTOCOL_NAME = "roc_v2";
    // 目标 WebSocket 服务器地址
    public static ZaPlugin platform;
    private static Boolean running = false;

    public static FmConnector connector;
    private final RocHandler rocHandler;

    private ZaSysDevice moduleDevice;

    public RocV2Handler(RocHandler rocHandler) {
        super();
        this.rocHandler = rocHandler;
    }

    @Override
    public boolean start(ZaPlugin platform) {
        log.info("启动人脸识别服务(V2)");
        RocV2Handler.platform = platform;

        // 初始化对接服务
        String deviceName = SerialPortUtil.searchFmDevice();
        FmConnector.connectPort(deviceName);
        // 检查服务状态
        SerialPortUtil.powerOn();
        running = StrUtil.isNotBlank(FmConnector.getSn());
        // 同步人脸摄像头
        if (running) {
            syncModuleDevice();
        }
        SerialPortUtil.powerOff();

        return running;
    }

    @Override
    public boolean stop() {
        log.info("停止人脸识别服务");
        running = false;
        FmConnector.closePort();
        return true;
    }

    @Override
    public boolean isAlive() {
        return running && FmConnector.isOpen();
    }

    @Override
    public PluginHealthResult checkHealth() {
        return isAlive()
                ? PluginHealthResult.healthy("串口连接正常，设备序列号 " + FmConnector.getSn())
                : PluginHealthResult.unhealthy("串口连接已断开");
    }

    /**
     * 推送人脸识别设备到业务平台
     */
    public synchronized void syncModuleDevice() {
        String sn = FmConnector.getSn();

        SyncDevice syncDevice = SyncDevice.builder()
                .code(sn)
                .name("人脸识别模块V2(" + sn + ")")
                .net(null)
                .model("roc_v2")
                .pfCode(getCode())
                .ip(platform.getIp())
                .wireless("0")
                .build();
        moduleDevice = DeviceUtil.syncDevice(syncDevice);
    }

    @Override
    public String getCode() {
        return PLATFORM_NAME;
    }


    /**
     * 提供子类实现msgObj自动类型转换
     *
     * @param msgObj the msg obj
     */
    public void doHandle(Object msgObj) {
        throw new UnsupportedOperationException("人脸识别模块V2暂不支持事件回调!");
    }


    @Override
    public R doControl(ControlVo controlVo) {
        // 拉流
        if (ControlConstants.CMD_STREAM.equalsIgnoreCase(controlVo.getCommand())) {
            SerialPortUtil.powerOn();
            return R.success(FmConnector.fetchStream());
        }
        // 处理人脸相关业务
        else if (ControlConstants.CMD_SET.equalsIgnoreCase(controlVo.getCommand())) {
            SerialPortUtil.powerOn();
            RocFaceEvent event = JSONObject.parseObject(controlVo.getValue(), RocFaceEvent.class);
            R result = handleFaceEvent(event);
            if (!result.get("msg").toString().contains("模块执行中") && !event.getAction().equals("delete")) {
                // 延迟一秒断电
                SerialPortUtil.powerOff(1000L);
            }
            return result;
        }
        // 电源相关操作
        else if (ControlConstants.CMD_POWER.equals(controlVo.getCommand())) {
            if ("off".equals(controlVo.getValue())) {
                SerialPortUtil.powerOff();
                FmConnector.closeStream();
                log.info("电源关闭指令执行成功!");
            }
            return R.success();
        } else {
            return R.error("不支持的操作");
        }
    }

    private R handleFaceEvent(RocFaceEvent faceEvent) {
        // 处理人脸事件
        switch (faceEvent.getAction()) {
            // 执行人脸识别
            case RocFaceEvent.SCAN: {
                String faceId = "";
                String msg = "";
                try {
                    faceId = FmConnector.runWithLock(FmConnector::verify);
                    msg = "OK";
                } catch (Exception e) {
                    if (e instanceof ExecutionException || e instanceof InterruptedException || e instanceof TimeoutException) {
                        msg = "执行失败,操作超时!";
                    }
                    else if (e instanceof BaseException) {
                        log.warn("执行失败,{}", e.getMessage());
                        msg = e.getMessage();
                    }
                    else {
                        msg = e.getMessage();
                        log.error("执行失败,{}", e.getMessage());
                        logRuntime("人脸识别失败", e.getMessage());
                    }
                }

                return StrUtil.isBlank(faceId) ? R.error(msg) : R.success("OK", faceId);
            }
            // 清空人脸数据
            case RocFaceEvent.CLEAR: {
                FmConnector.delAllUser();
                SerialPortUtil.powerOff();
                R.success("OK");
                break;
            }
            // 删除指定人脸数据
            case RocFaceEvent.DELETE: {
                boolean deleted = false;
                String msg = "";

                try {
                    deleted = FmConnector.runWithLock(() -> FmConnector.delById(faceEvent.getResult()));
                    msg = "OK";
                } catch (Exception e) {
                    if (e instanceof ExecutionException || e instanceof InterruptedException || e instanceof TimeoutException) {
                        msg = "操作失败,执行超时!";
                    } else if (e instanceof BaseException) {
                        msg = e.getMessage();
                    } else {
                        log.error("执行异常,{}", e.getMessage());
                        logRuntime("删除人脸失败", e.getMessage());
                        e.printStackTrace();
                    }
                }
                return StrUtil.equals(msg, "OK") ? R.success(msg) : R.error(msg);
            }
            // 录入人脸数据
            case RocFaceEvent.ADD: {
                String userName = faceEvent.getName();
                String faceImg = faceEvent.getFaceImg();

                Integer faceId = null;

                // 无照片-通过识别录入
                String msg = "";
                if (StrUtil.isBlank(faceImg)) {
                    try {
                        faceId = FmConnector.runWithLock(() -> FmConnector.enrollSingle(userName));
                    } catch (Exception e) {
                        if (e instanceof ExecutionException || e instanceof TimeoutException || e instanceof InterruptedException) {
                            msg = "录入超时!";
                            SerialPortUtil.powerOff();
                        } else if (e instanceof BaseException) {
                            msg = e.getMessage();
                        } else {
                            log.error("执行发生异常,{}", e.getMessage());
                            logRuntime("录入人脸失败", e.getMessage());
                            e.printStackTrace();
                        }
                    }
                }
                // 通过照片录入
                else {
                    faceId = FmConnector.enrollPic(faceImg, userName);
                }

                return faceId != null ? R.success("OK", faceId) : R.error("操作失败:" + msg);
            }
        }

        return R.success("OK");
    }
}
