package com.zhian.gateway.third.common;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.zhian.gateway.common.constant.Constants;
import com.zhian.gateway.common.core.cache.Cache;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.utils.spring.SpringUtils;
import com.zhian.gateway.common.utils.uuid.SnowflakeIdWorker;
import com.zhian.gateway.core.delivery.MessageDeliveryService;
import com.zhian.gateway.core.message.AlarmPayload;
import com.zhian.gateway.core.message.DeviceStatePayload;
import com.zhian.gateway.core.message.Message;
import com.zhian.gateway.core.message.MessageDevice;
import com.zhian.gateway.core.message.MsgProcessContext;
import com.zhian.gateway.core.message.builder.MessageBuilder;
import com.zhian.gateway.sys.domain.ZaAlarmType;
import com.zhian.gateway.sys.domain.ZaMonitorType;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import com.zhian.gateway.sys.service.IZaSysErrorService;
import com.zhian.gateway.sys.service.IZaSysMessageService;
import com.zhian.gateway.presence.DevicePresenceService;
import com.zhian.gateway.sys.service.TypeMappingService;
import com.zhian.gateway.sys.utils.MessageUtil;
import com.zhian.gateway.third.PluginHealthResult;
import com.zhian.gateway.third.ThirdHandler;
import com.zhian.gateway.third.cascade.CascadeHandler;
import com.zhian.gateway.third.common.bo.DeviceSyncInfo;
import com.zhian.gateway.third.common.bo.DeviceUpdReq;
import com.zhian.gateway.third.common.bo.ProcessInfo;
import com.zhian.gateway.third.common.bo.SyncDevice;
import com.zhian.gateway.third.common.util.DeviceUtil;
import com.zhian.gateway.third.gw.MessageSyncHandler;
import com.zhian.gateway.third.jadebird.vo.Facility;
import com.zhian.gateway.third.vo.ControlVo;
import com.zhian.gateway.third.vo.MqMessage;
import lombok.extern.slf4j.Slf4j;
import org.checkerframework.checker.units.qual.N;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 默认的对接处理器基类
 * 1. 提供基础日志记录能力
 * 2. 提供设备状态同步方法
 * 日志的记录包括消息处置参数、状态、结果、推送状态、推送结果
 *
 * @param <T> the type parameter
 */
@Slf4j
@Component
public abstract class BasePlatformHandler<T> implements ThirdHandler {
    @Autowired
    protected Cache cache;
    @Autowired
    protected MessageSyncHandler messageSyncHandler;
    @Autowired
    protected MessageDeliveryService deliveryService;
    @Autowired
    protected CascadeHandler cascadeHandler;
    @Autowired
    protected IZaSysDeviceService deviceService;
    @Autowired
    protected IZaSysErrorService zaSysErrorService;
    @Autowired
    protected TypeMappingService typeMappingService;
    @Autowired
    protected DevicePresenceService devicePresenceService;
    /**
     * 设备在线状态Map，key=设备ID , value=设备最近一次通讯时间
     */
    public ConcurrentHashMap<Long, Long> statusMap = new ConcurrentHashMap<>();

    public volatile boolean running = false;

    protected volatile ZaSysPlatform platform;
    /**
     * 最近一次收到厂商消息的时间，仅用于健康状态说明。
     */
    protected volatile long lastActivityTime;

    @Override
    public boolean isAlive() {
        return running && platform != null;
    }

    @Override
    public PluginHealthResult checkHealth() {
        if (!isAlive()) {
            return PluginHealthResult.unhealthy("插件运行资源未就绪");
        }
        return PluginHealthResult.healthy(getConnectionInfo());
    }

    @Override
    public String getConnectionInfo() {
        if (!isAlive()) {
            return "插件已停止";
        }
        return lastActivityTime > 0
                ? "接收端正常，最近通信时间 " + DateUtil.formatTime(new Date(lastActivityTime))
                : "接收端已就绪，等待厂商消息";
    }

    @Override
    public boolean start(ZaSysPlatform platform) {
        this.platform = platform;
        running = true;
        return running;
    }

    @Override
    public boolean stop() {
        log.info("停止插件:{}", getPlatform());
        this.platform = null;
        running = false;
        return true;
    }

    @Override
    public void syncDevice() {

    }

    /**
     * 同步所有设备状态
     *
     * @return the device sync info
     */
    public DeviceSyncInfo syncDeviceStatus() {
        return DeviceSyncInfo.success(0);
    }

    /**
     * Do control ajax result.
     *
     * @param controlVo the control vo
     * @return the ajax result
     */
    protected R doControl(ControlVo controlVo) {
        return R.error("当前暂不支持反控操作!");
    }

    /**
     * 反控：下发指令并记录一条 control 统一消息（指令 + 实际执行结果）。
     * 每次反控都有指令ID（eventId），调用方未传时由网关生成，随结果一并返回，便于对账。
     */
    @Override
    public R control(ControlVo controlVo) {
        if (StrUtil.isBlank(controlVo.getEventId())) {
            controlVo.setEventId(SnowflakeIdWorker.getInstance().nextStringId());
        }
        // 反控可能发生在消息处置线程里（如级联下发），保留外层上下文，结束后恢复
        ProcessInfo outer = MsgProcessContext.getProcessInfo();
        R result = null;
        ProcessInfo info = MsgProcessContext.start(controlRecord(controlVo), platform);
        try {
            result = doControl(controlVo);
            if (result == null) {
                result = R.error("反控未返回结果");
            }
        } catch (Exception e) {
            log.error("反控失败: device={}, cmd={}", controlVo.getCode(), controlVo.getCommand(), e);
            result = R.error(StrUtil.isBlank(e.getMessage()) ? "反控执行异常" : e.getMessage());
        } finally {
            try {
                info.setDevice(controlVo.getDevice());
                info.setEndTime(new Date());
                info.setHandleStatus(result != null && result.isSuccess() ? Constants.YES : "0");
                info.setHandleResult(result == null ? null : String.valueOf(result.get(R.MSG_TAG)));
                info.setMsgList(Collections.singletonList(
                        MessageBuilder.buildControl(controlVo.getDevice(), controlVo, result)));
                // 反控结果通过接口同步返回给调用方，不再向上级平台重复推送，只记录
                deliveryService.record(info);
            } catch (Exception e) {
                log.warn("记录反控日志失败: {}", e.getMessage());
            } finally {
                if (outer != null) {
                    MsgProcessContext.setProcessInfo(outer);
                } else {
                    MsgProcessContext.clear();
                }
            }
        }
        if (result != null && !result.containsKey("commandId")) {
            result.put("commandId", controlVo.getEventId());
        }
        return result;
    }

    /** 反控日志里的原始内容：指令本身，不含整份设备档案 */
    private static String controlRecord(ControlVo controlVo) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("commandId", controlVo.getEventId());
        record.put("deviceId", controlVo.getDeviceId());
        record.put("code", controlVo.getCode());
        record.put("net", controlVo.getNet());
        record.put("command", controlVo.getCommand());
        record.put("value", controlVo.getValue());
        return JSON.toJSONString(record);
    }

    /**
     * 提供子类实现msgObj自动类型转换
     *
     * @param msgObj the msg obj
     * @return the process info
     */
    protected void doProcessMsg(T msgObj) {
    }

    /**
     * 默认调用{@link #doProcessMsg(Object)}实现msgObject自动类型转换
     *
     * @param msgObject msgObject
     */
    @Override
    @SuppressWarnings("unchecked")
    public void processMsg(Object msgObject) {
        if (Objects.isNull(msgObject)) {
            return;
        }
        lastActivityTime = System.currentTimeMillis();
        // 插件之间会转交消息（如总线消息分发给具体插件），嵌套处置结束后要恢复外层上下文
        ProcessInfo outer = MsgProcessContext.getProcessInfo();
        try {
            MsgProcessContext.start(msgObject, platform);
            if (!isAlive()) {
                String msg = String.format("处理:%s消息失败,插件已停止!", getPlatform());
                MsgProcessContext.failed(msg);
                return;
            }
            doProcessMsg((T) msgObject);
            ProcessInfo info = MsgProcessContext.getProcessInfo();
            if (info != null && CollUtil.isNotEmpty(info.getMsgList())) {
                // 处理后置业务（设备在线状态同步）
                postProcess(info);
            }
        } catch (Exception e) {
            log.error("处理{}消息发生异常", getPlatform(), e);
            MsgProcessContext.failed(e.getMessage());
        } finally {
            // 清除设备信息
            MessageUtil.clear();
            try {
                // 记录日志（原始报文 + 统一消息）并异步推送上级平台
                logMessage(MsgProcessContext.finishAndGet());
            } catch (Exception e) {
                log.error("记录并推送{}消息失败", getPlatform(), e);
            } finally {
                if (outer != null) {
                    MsgProcessContext.setProcessInfo(outer);
                } else {
                    MsgProcessContext.clear();
                }
            }
        }
    }

    /**
     * 提交一次处置的结果：写消息日志，并把产出的统一消息交给投递服务推送上级平台。
     * 没有产出统一消息（心跳、被忽略的报文）时不记录。
     *
     * @param info the info
     */
    protected void logMessage(ProcessInfo info) {
        if (info == null || CollUtil.isEmpty(info.getMsgList())) {
            return;
        }
        deliveryService.submit(info);
    }

    /**
     * 手动同步设备
     *
     * @param fetchDevice 提取设备逻辑
     * @param rawDevice   设备原始消息
     */
    protected void manualSyncDevice(Callable<ZaSysDevice> fetchDevice, String rawDevice) {
        try {
            MsgProcessContext.start(rawDevice, platform);

            ZaSysDevice device = fetchDevice.call();

            MsgProcessContext.getProcessInfo().setDevice(device);
        } catch (Exception e) {
            log.error("手动同步设备失败", e);
            MsgProcessContext.failed(e.getMessage());
        } finally {
            try {
                logMessage(MsgProcessContext.finishAndGet());
            } catch (Exception e) {
                log.error("记录并推送设备同步消息失败", e);
            } finally {
                MsgProcessContext.clear();
            }
        }
    }

    /**
     * 根据产出的消息同步设备在线状态：
     * 设备状态消息（device_online / device_offline），以及厂商以告警形式上报的上下线（54 在线 / 55 离线）。
     */
    private void postProcess(ProcessInfo info) {
        List<Message> msgList = info.getMsgList().stream().filter(Objects::nonNull).collect(Collectors.toList());
        if (msgList.isEmpty()) {
            return;
        }
        if (info.getDevice() == null && msgList.get(0).getDevice() != null
                && msgList.get(0).getDevice().getDeviceId() > 0) {
            info.setDevice(deviceService.selectZaSysDeviceById(msgList.get(0).getDevice().getDeviceId()));
        }

        for (Message msg : msgList) {
            String online = null;
            if (msg.getPayload() instanceof DeviceStatePayload) {
                online = ((DeviceStatePayload) msg.getPayload()).getOnline();
            }
            else if (msg.getPayload() instanceof AlarmPayload) {
                String code = ((AlarmPayload) msg.getPayload()).getCode();
                if (StrUtil.equals(code, "55")) {
                    online = DeviceStatePayload.OFFLINE;
                } else if (StrUtil.equals(code, "54")) {
                    online = DeviceStatePayload.ONLINE;
                }
            }
            if (online == null) {
                continue;
            }
            // 一次处置可能涉及多台设备（网关 + 子设备），状态要落到消息自己的设备上
            ZaSysDevice device = info.getDevice();
            if (msg.getDevice() != null && msg.getDevice().getDeviceId() > 0
                    && (device == null || !Objects.equals(device.getId(), msg.getDevice().getDeviceId()))) {
                device = deviceService.selectZaSysDeviceById(msg.getDevice().getDeviceId());
            }
            if (device == null) {
                continue;
            }
            String reason = null;
            if (msg.getPayload() instanceof DeviceStatePayload) {
                reason = ((DeviceStatePayload) msg.getPayload()).getReason();
            }
            DevicePresenceService presence = SpringUtils.getBean(DevicePresenceService.class);
            // 这条消息本身就是状态通知，落库时不再重复推送
            if (DeviceStatePayload.OFFLINE.equals(online)) {
                presence.explicitOffline(device, StrUtil.blankToDefault(reason, "设备上报离线"), false);
            } else {
                presence.explicitOnline(device, StrUtil.blankToDefault(reason, "设备上报在线"), false);
            }
        }
    }

    public ZaMonitorType fetchMonitorType(String code) {
        TypeMappingService typeMapping = SpringUtils.getBean(TypeMappingService.class);
        Optional<ZaMonitorType> type = typeMapping.resolveMonitorType(getPlatform(), code);
        if (!type.isPresent()) {
            throw new IllegalArgumentException("获取(" + getPlatform() + ")监测值类型失败:" + code + "未注册!");
        }

        return type.get();
    }

    /**
     * 推送告警消息
     *
     * @param device    平台设备信息
     * @param eventType 告警事件类型(源告警类型)
     * @param msg       源告警消息体
     * @return the mq message
     */
    public MqMessage genAlarm(ZaSysDevice device, String eventType, String msg) {
        return genAlarm(device, eventType, null, msg);
    }

    /**
     * Push alarm mq message.
     *
     * @param device    the device
     * @param eventType the event type
     * @param imageUrl  the image url
     * @param msg       the msg
     * @return the mq message
     */
    public MqMessage genAlarm(ZaSysDevice device, String eventType, String imageUrl, String msg) {
        // 提取基础设备信息
        MqMessage.Facility facility = new MqMessage.Facility();
        facility.setType(device.getType());
        facility.setCode(device.getCode());
        facility.setName(device.getName());
        facility.setModel(device.getModel());
        facility.setNet(device.getNet());
        facility.setWireless(Constants.YES.equals(device.getWireless()));
        facility.setOnLine(Constants.YES.equals(device.getOnline()));

        // 推送告警
        return MqMessage.createAlarm(
                device.getId(),
                getProtocol(),
                facility,
                eventType,
                msg,
                imageUrl
        );
    }


    /**
     * 推送消息（兼容还在使用旧事件模型 MqMessage 的插件）。
     * 在这里转成统一消息信封：处于一次消息处置过程中时并入本次处置，由基类统一记录和推送；
     * 否则（定时同步、接口回调等）单独提交。上级平台看到的格式与新插件完全一致。
     *
     * @param message the message
     */
    public void consumeMsg(MqMessage message) {
        if (message == null) {
            return;
        }
        Message unified = messageSyncHandler.toMessage(message);
        if (MsgProcessContext.isActive()) {
            MsgProcessContext.addMsg(unified);
        } else {
            deliveryService.submitStandalone(unified, message.getMsgData());
        }
        //推送到级联上级（级联通道沿用原始事件格式）
        try {
            cascadeHandler.pushMsg(message);
        } catch (Exception e) {
            log.warn("级联推送失败: {}", e.getMessage());
        }
    }

    public void collectAlarm(ZaSysDevice device , String alarmImg, String alias ) {
        collectAlarm(device, alarmImg, alias, "");
    }

    public void collectAlarm(ZaSysDevice device , String alarmImg, String alias , String desc) {
        TypeMappingService mappingService = SpringUtils.getBean(TypeMappingService.class);
        Optional<ZaAlarmType> type = mappingService.resolveAlarmType(getPlatform(), alias);
        if (!type.isPresent()) {
            String errMsg = String.format("告警类型%s未注册!", alias);
            MsgProcessContext.failed(errMsg);
        }
        else {
            MsgProcessContext.addMsg(
                    MessageBuilder.buildAlarm(device, type.get(), desc, alarmImg)
            );
        }
    }

}