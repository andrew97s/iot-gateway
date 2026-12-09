package com.zhian.gateway.third.common;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.zhian.gateway.common.constant.Constants;
import com.zhian.gateway.consts.AlarmBigType;
import com.zhian.gateway.common.core.cache.Cache;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.utils.uuid.SnowflakeIdWorker;
import com.zhian.gateway.core.message.sync.MessageDeliveryService;
import com.zhian.gateway.core.message.bo.*;
import com.zhian.gateway.core.message.builder.MessageBuilder;
import com.zhian.gateway.sys.domain.*;
import com.zhian.gateway.sys.service.IZaPluginLogService;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import com.zhian.gateway.core.presence.DevicePresenceService;
import com.zhian.gateway.sys.service.TypeMappingService;
import com.zhian.gateway.sys.utils.MessageUtil;
import com.zhian.gateway.core.plugin.PluginHealthResult;
import com.zhian.gateway.core.plugin.ThirdHandler;
import com.zhian.gateway.core.presence.bo.DeviceSyncInfo;
import com.zhian.gateway.third.vo.ControlVo;
import lombok.extern.slf4j.Slf4j;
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
    protected MessageDeliveryService deliveryService;
    @Autowired
    protected IZaSysDeviceService deviceService;
    @Autowired
    protected IZaPluginLogService pluginLogService;
    @Autowired
    protected TypeMappingService typeMappingService;
    @Autowired
    protected DevicePresenceService devicePresenceService;
    /**
     * 设备在线状态Map，key=设备ID , value=设备最近一次通讯时间
     */
    public ConcurrentHashMap<Long, Long> statusMap = new ConcurrentHashMap<>();

    public volatile boolean running = false;

    protected volatile ZaPlugin platform;
    /**
     * 最近一次收到厂商消息的时间，仅用于健康状态说明。
     */
    protected volatile long lastActivityTime;

    @Override
    public boolean isAlive() {
        return running && platform != null;
    }

    /**
     * 写入本插件的运行异常日志。
     */
    protected void logRuntime(String title, String... parts) {
        if (pluginLogService == null) {
            return;
        }
        String code = getCode();
        StringBuilder detail = new StringBuilder();
        if (parts != null) {
            for (String part : parts) {
                if (StrUtil.isBlank(part)) {
                    continue;
                }
                if (detail.length() > 0) {
                    detail.append('\n');
                }
                detail.append(part);
            }
        }
        pluginLogService.recordByCode(
                code, ZaPluginLog.TYPE_ERROR, title,
                detail.length() == 0 ? null : detail.toString()
        );
    }

    private static String brief(Object raw) {
        if (raw == null) {
            return null;
        }
        String text = String.valueOf(raw);
        return text.length() <= 2000 ? text : text.substring(0, 2000);
    }

    public PluginHealthResult checkHealth() {
        if (!isAlive()) {
            return PluginHealthResult.unhealthy("插件运行资源未就绪");
        }
        return PluginHealthResult.healthy(getConnectionInfo());
    }

    public String getConnectionInfo() {
        if (!isAlive()) {
            return "插件已停止";
        }
        return lastActivityTime > 0
                ? "接收端正常，最近通信时间 " + DateUtil.formatTime(new Date(lastActivityTime))
                : "接收端已就绪，等待厂商消息";
    }

    @Override
    public boolean start(ZaPlugin platform) {
        this.platform = platform;
        running = true;
        return running;
    }

    /**
     * 当前插件实例绑定的平台配置，供同进程里的对接服务读取。  @return  the za sys platform
     */
    public ZaPlugin currentPlatform() {
        return platform;
    }

    @Override
    public boolean stop() {
        log.info("停止插件:{}", getCode());
        this.platform = null;
        running = false;
        return true;
    }

    public DeviceSyncInfo syncDevice() {
        return DeviceSyncInfo.fail("当前插件没有可主动拉取的设备");
    }

    /**
     * 在一次处置上下文里执行全量同步，产出的统一消息随本次同步一起落库并推送。
     * 已经处在报文处理线程里时并入外层上下文，不提前清掉。
     *
     * @param label the label
     * @param task  the task
     * @return the device sync info
     */
    protected DeviceSyncInfo openSync(String label, Callable<DeviceSyncInfo> task) {
        if (platform == null) {
            return DeviceSyncInfo.fail("插件未初始化");
        }
        ProcessInfo outer = MsgProcessContext.getProcessInfo();
        try {
            if (outer == null) {
                MsgProcessContext.start(label, platform);
            }
            DeviceSyncInfo info = task.call();
            return info == null ? DeviceSyncInfo.success(0) : info;
        } catch (Exception e) {
            log.error("{}同步设备失败", getCode(), e);
            MsgProcessContext.failed(e.getMessage());
            return DeviceSyncInfo.fail(StrUtil.blankToDefault(e.getMessage(), "同步设备失败"));
        } finally {
            if (outer == null) {
                try {
                    reportMessage(MsgProcessContext.finishAndGet());
                } catch (Exception e) {
                    log.error("记录设备同步消息失败", e);
                } finally {
                    MsgProcessContext.clear();
                }
            }
        }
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
     * 子类实现反控逻辑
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
            logRuntime("反控执行异常", controlVo.getCommand(), e.getMessage());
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
        if (!result.containsKey("commandId")) {
            result.put("commandId", controlVo.getEventId());
        }
        return result;
    }

    /**
     * 反控日志里的原始内容：指令本身，不含整份设备档案
     */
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
     * 子类实现解析逻辑
     *
     * @param msgObj the msg obj
     */
    protected void doHandle(T msgObj) {
    }

    /**
     * 默认调用{@link #doHandle(Object)}实现msgObject自动类型转换
     *
     * @param msgObject msgObject
     */
    @Override
    @SuppressWarnings("unchecked")
    public void handle(Object msgObject) {
        if (Objects.isNull(msgObject)) {
            return;
        }
        lastActivityTime = System.currentTimeMillis();
        // 插件之间会转交消息（如总线消息分发给具体插件），嵌套处置结束后要恢复外层上下文
        ProcessInfo outer = MsgProcessContext.getProcessInfo();
        try {
            MsgProcessContext.start(msgObject, platform);
            if (!isAlive()) {
                String msg = String.format("处理:%s消息失败,插件已停止!", getCode());
                MsgProcessContext.failed(msg);
                return;
            }
            doHandle((T) msgObject);
            MsgProcessContext.getProcessInfo();
        } catch (Exception e) {
            log.error("处理{}消息发生异常", getCode(), e);
            logRuntime("消息处理失败", e.getMessage(), brief(msgObject));
            MsgProcessContext.failed(e.getMessage());
        } finally {
            // 清除设备信息
            MessageUtil.clear();
            try {
                // 记录日志（原始报文 + 统一消息）并异步推送上级平台
                reportMessage(MsgProcessContext.finishAndGet());
            } catch (Exception e) {
                log.error("记录并推送{}消息失败", getCode(), e);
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
    protected void reportMessage(ProcessInfo info) {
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
        ProcessInfo outer = MsgProcessContext.getProcessInfo();
        try {
            if (outer == null) {
                MsgProcessContext.start(rawDevice, platform);
            }
            ZaSysDevice device = fetchDevice.call();
            if (MsgProcessContext.getProcessInfo() != null) {
                MsgProcessContext.getProcessInfo().setDevice(device);
            }
        } catch (Exception e) {
            log.error("手动同步设备失败", e);
            logRuntime("同步设备失败", e.getMessage(), brief(rawDevice));
            MsgProcessContext.failed(e.getMessage());
        }
        finally {
            if (outer == null) {
                try {
                    reportMessage(MsgProcessContext.finishAndGet());
                } catch (Exception e) {
                    log.error("记录并推送设备同步消息失败", e);
                } finally {
                    MsgProcessContext.clear();
                }
            }
        }
    }

    /**
     * 标记设备在线
     *
     * @param device the device
     * @param reason the reason
     */
    public void markOnline(ZaSysDevice device, String reason) {
        devicePresenceService.explicitOnline(device, reason);
    }

    /**
     * 标记设备离线
     *
     * @param device the device
     * @param reason the reason
     */
    public void markOffline(ZaSysDevice device, String reason) {
        devicePresenceService.explicitOffline(device, reason);
    }

    /**
     * 处在报文处理中时并入本次处置，否则单独投递（同步线程、回调线程）。
     *
     * @param message the message
     */
    public void report(Message message) {
        if (message == null) {
            return;
        }
        if (MsgProcessContext.isActive()) {
            MsgProcessContext.addMsg(message);
        } else {
            deliveryService.submitStandalone(message, null);
        }
    }

    /**
     * 上报告警。别名未登记时按事件类默认类型上报。
     *
     * @param device the device
     * @param alias  告警原始代码
     * @param desc   告警描述
     * @param picUrl 告警图片
     */
    public void reportAlarm(ZaSysDevice device, String alias, String desc, String picUrl) {
        reportAlarm(device, alias, desc, picUrl, AlarmPayload.STATE_ACTIVE, null);
    }

    /**
     * 上报告警。先匹配库中的告警类型，没有命中时按大类落到默认火警、预警、故障或事件。
     *
     * @param state 产生 {@link AlarmPayload#STATE_ACTIVE} 或恢复 {@link AlarmPayload#STATE_RECOVERED}
     */
    public void reportAlarm(ZaSysDevice device, String alias, String desc, String picUrl, String state) {
        reportAlarm(device, alias, desc, picUrl, state, null);
    }

    /**
     * 上报告警。
     *
     * @param category 告警大类 1火警 2预警 3故障 4事件；为空时按描述识别，识别不到按事件
     */
    public void reportAlarm(ZaSysDevice device, String alias, String desc, String picUrl, String state, Integer category) {
        boolean recovered = AlarmPayload.STATE_RECOVERED.equals(state);
        // 告警大类
        Integer cat = category;
        if (cat == null) {
            cat = AlarmBigType.fromText(StrUtil.blankToDefault(desc, alias)).getCategory();
        }
        // 告警类型
        TypeMappingService.AlarmHit hit = typeMappingService.matchAlarm(getCode(), alias, cat, recovered);
        ZaAlarmType alarm = hit.getType();
        if (StrUtil.isBlank(desc)) {
            desc = alarm.getName();
        }
        else if (!hit.isMatched() && StrUtil.isNotBlank(alias) && !desc.contains(alias)) {
            desc = desc + "（" + alias + "）";
        }
        if (recovered || AlarmBigType.isRecovered(alarm.getCode(), alarm.getName())) {
            state = AlarmPayload.STATE_RECOVERED;
        }
        report(MessageBuilder.buildAlarm(device, alarm, desc, picUrl, state));
    }

    /**
     * 上报业务数据
     *
     * @param device the device
     * @param code   the code
     * @param name   the name
     * @param picUrl the pic url
     * @param data   the data
     */
    protected void reportBusiness(ZaSysDevice device, String code, String name, String picUrl, Map<String, Object> data) {
        report(MessageBuilder.buildBusiness(device, code, name, picUrl, data));
    }

    /**
     * 上报监测数据
     *
     * @param device      the device
     * @param telemetries the telemetries
     */
    protected void reportTelemetry(ZaSysDevice device, List<TelemetryPayload.Telemetry> telemetries) {
        if (device == null || CollUtil.isEmpty(telemetries)) {
            return;
        }
        List<TelemetryPayload.Telemetry> items = telemetries.stream().filter(Objects::nonNull).collect(Collectors.toList());
        if (!items.isEmpty()) {
            report(MessageBuilder.buildTelemetry(device, items));
        }
    }

    /**
     * 优先用监测类型表，没有映射时按传入的编码和名称透传。
     *
     * @param code  监测原始代码
     * @param name  监测名称
     * @param value 监测值
     * @param unit  监测值单位
     * @return the telemetry payload . telemetry
     */
    protected TelemetryPayload.Telemetry telemetryItem(String code, String name, String value, String unit) {
      return telemetryItem(code,name,1 ,value,unit);
    }
    protected TelemetryPayload.Telemetry telemetryItem(String code, String name , int channel, String value, String unit) {
        if (StrUtil.isBlank(value)) {
            return null;
        }
        ZaMonitorType type = typeMappingService.resolveMonitorType(getCode(), code).orElse(null);
        if (type == null) {
            type = new ZaMonitorType();
            type.setCode(code);
            type.setName(name);
            type.setUnit(unit);
        }
        return MessageBuilder.builderTelemetry(type, value, name , channel , null, null , null);
    }
}