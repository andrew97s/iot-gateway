package com.zhian.gateway.third.others.mk.vs33c;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zhian.gateway.common.constant.Constants;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.consts.DictValue;
import com.zhian.gateway.core.message.bo.TelemetryPayload;
import com.zhian.gateway.core.presence.PresenceSignal;
import com.zhian.gateway.core.presence.bo.SyncDevice;
import com.zhian.gateway.core.presence.util.DeviceUtil;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import com.zhian.gateway.third.common.BasePlatformHandler;
import com.zhian.gateway.third.common.constants.AlarmType;
import com.zhian.gateway.third.common.constants.DeviceType;
import com.zhian.gateway.third.others.mk.vs33c.protocol.WaterPumpCommands;
import com.zhian.gateway.third.others.mk.vs33c.protocol.WaterPumpFrame;
import com.zhian.gateway.third.others.mk.vs33c.protocol.WaterPumpServer;
import com.zhian.gateway.third.others.mk.vs33c.protocol.WaterPumpStatus;
import com.zhian.gateway.third.vo.ControlVo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static com.zhian.gateway.third.others.mk.vs33c.WaterPumpConsts.DEFAULT_OFFLINE_TIMEOUT_SECONDS;

/**
 * 水系统水泵接入。平台代码 {@code waterPump}。
 * <p>
 * 设备作为 TCP Client 连接平台端口（未配置时 9220）。只处理设备类型 358、模拟量 0xD2：
 * 8 路输入报警和 4 路输出反馈会上报为业务数据，输入变化同时产生告警；4 路输出通过反控启停。
 * 收到上传、命令、请求后回复对应应答帧，流水号与原帧一致。
 * <p>
 * 水泵约每 3 分钟上报一次状态。断电、断网时 TCP 经常保持半开，系统 TCP keepalive 要数小时才发现，
 * 所以在线状态以最近一次上报为准：超过 {@code offlineTimeoutSeconds}（默认 3 个上报周期）没有数据则关连接并同步离线；
 * 再次上报时同步为在线。平台配置可覆盖 {@code reportIntervalSeconds}、{@code offlineTimeoutSeconds}。
 */
@Slf4j
@Component
public class WaterPumpHandler extends BasePlatformHandler<WaterPumpFrame> implements WaterPumpServer.Listener {

    private volatile WaterPumpServer server;

    @Override
    public synchronized boolean start(ZaSysPlatform platform) {
        this.platform = platform;
        int port = platform.getPort() == null || platform.getPort() <= 0
                ? WaterPumpConsts.DEFAULT_PORT : platform.getPort();
        if (server != null) {
            server.stop();
            server = null;
        }
        int idleSeconds = offlineTimeoutSeconds();
        WaterPumpServer created = new WaterPumpServer();
        try {
            created.start(port, this, idleSeconds);
            this.server = created;
            log.info("水泵在线判定：上报周期约{}秒，超过{}秒无数据则离线",
                    cfgInt("reportIntervalSeconds", WaterPumpConsts.REPORT_INTERVAL_SECONDS), idleSeconds);
            return true;
        } catch (Exception ex) {
            log.error("水泵协议服务启动失败, port={}", port, ex);
            created.stop();
            this.server = null;
            return false;
        }
    }

    @Override
    public synchronized boolean stop() {
        if (server != null) {
            server.stop();
            server = null;
        }
        return true;
    }

    @Override
    public boolean isAlive() {
        return server != null && server.isActive();
    }

    @Override
    public String getCode() {
        return WaterPumpConsts.PLATFORM;
    }

    @Override
    public R control(ControlVo controlVo) {
        WaterPumpServer current = this.server;
        if (current == null || !current.isActive()) {
            return R.error("设备协议服务未启动");
        }
        if (controlVo == null || controlVo.getDevice() == null || StringUtils.isEmpty(controlVo.getDevice().getCode())) {
            return R.error("设备未指定");
        }
        int[] output;
        try {
            output = WaterPumpCommands.resolve(controlVo.getCommand(), controlVo.getValue());
        } catch (IllegalArgumentException ex) {
            return R.error(ex.getMessage());
        }
        String code = controlVo.getDevice().getCode();
        WaterPumpServer.Session session = current.getSession(code);
        if (session == null) {
            return R.error("设备不在线或尚未上报");
        }
        boolean encrypt = resolveEncrypt(session);
        byte[] source = resolveSource(session);
        int serial = current.nextSerial();
        byte[] frame = WaterPumpFrame.build(serial, session.getMajor(), session.getMinor(), encrypt,
                encrypt ? (int) (System.nanoTime() & 0x0F) : 0, source, WaterPumpConsts.CMD_COMMAND,
                WaterPumpFrame.pumpDownlinkUnit(output[0], output[1]));
        log.info("下发水泵控制 code={} serial={} encrypt={} frame={}", code, serial, encrypt, WaterPumpFrame.hex(frame));
        int result = current.writeAndWait(code, frame, serial, cfgInt("ackTimeoutMs", 3000));
        String action = describe(output[0], output[1]);
        if (result == WaterPumpConsts.CMD_ACK || result == WaterPumpConsts.CMD_RESPONSE) {
            return R.success(action);
        }
        if (result == WaterPumpConsts.CMD_NAK) {
            return R.error("设备返回否定应答");
        }
        if (result == -1) {
            return R.error("设备不在线或尚未上报");
        }
        if (result == -3) {
            return R.error("指令已发送，设备未应答");
        }
        return R.error("控制指令下发失败");
    }

    @Override
    public void doHandle(WaterPumpFrame frame) {
        WaterPumpStatus status = frame.getStatus();
        if (status == null || StringUtils.isEmpty(frame.getDeviceCode())) {
            return;
        }
        ZaSysDevice device = DeviceUtil.syncDevice(SyncDevice.builder()
                .code(frame.getDeviceCode())
                .name("水泵-" + frame.getDeviceCode())
                .pfCode(getCode())
                .ip(frame.getRemoteIp())
                .typeCode(DeviceType.PUMP_VS33C)
                .model(WaterPumpConsts.DEVICE_MODEL)
                .wireless(Constants.YES)
                .heartbeat(Constants.YES)
                .heartbeatTimeoutSec(platform.getConfigInt("timeout_seconds", DEFAULT_OFFLINE_TIMEOUT_SECONDS))
                .remark("")
                .build());

        // 上报监测数据
        report(device, status);

        log.info("水泵上报{}", JSON.toJSON(frame));
    }

    @Override
    public void onPumpUpload(WaterPumpFrame frame, String remoteIp) {
        frame.setRemoteIp(remoteIp);
        handle(frame);
    }

    @Override
    public void onDisconnect(String deviceCode) {
        String reason = "设备TCP连接断开";

        if (StringUtils.isEmpty(deviceCode)) {
            return;
        }
        WaterPumpServer current = this.server;
        if (current != null && current.getSession(deviceCode) != null) {
            return;
        }
        ZaSysDevice device = deviceService.selectZaSysDeviceByCode(deviceCode, null);
        if (device == null || DictValue.DEVICE_OFFLINE.equals(device.getOnline())) {
            return;
        }
        device.setOnline(DictValue.DEVICE_OFFLINE);
        deviceService.updateZaSysDevice(device);
        log.info("水泵离线 code={} reason={}", deviceCode, reason);

        devicePresenceService.linkDown(device, reason);
    }

    private int offlineTimeoutSeconds() {
        int report = cfgInt("reportIntervalSeconds", WaterPumpConsts.REPORT_INTERVAL_SECONDS);
        if (report <= 0) {
            report = WaterPumpConsts.REPORT_INTERVAL_SECONDS;
        }
        int configured = cfgInt("offlineTimeoutSeconds", report * WaterPumpConsts.OFFLINE_MISS_COUNT);
        if (configured <= report) {
            return report * WaterPumpConsts.OFFLINE_MISS_COUNT;
        }
        return configured;
    }

    private void report(ZaSysDevice device, WaterPumpStatus status) {
        List<TelemetryPayload.Telemetry> telemetries = new ArrayList<>();

        for (int i = 0; i < WaterPumpConsts.INPUT_COUNT; i++) {
            int channel = i + 1;
            int value = status.getInputAlarm()[i] ? 1 : 0;

            telemetries.add(
                    telemetryItem("switch", "输入通道" + channel, channel, value + "", "")
            );
        }
        for (int i = 0; i < WaterPumpConsts.OUTPUT_COUNT; i++) {
            int channel = i + 1;
            int value = status.getOutputFeedback()[i] ? 1 : 0;
            telemetries.add(
                    telemetryItem("switch", "输出通道" + channel, channel, value + "", "")
            );
        }

        // 上报监测数据
        reportTelemetry(device, new ArrayList<>());
    }

    private boolean resolveEncrypt(WaterPumpServer.Session session) {
        String mode = cfg("encrypt", "auto");
        if ("auto".equalsIgnoreCase(mode)) {
            return session.isEncrypted();
        }
        return "1".equals(mode) || "true".equalsIgnoreCase(mode) || "yes".equalsIgnoreCase(mode);
    }

    private byte[] resolveSource(WaterPumpServer.Session session) {
        String mode = cfg("sourceMode", "device");
        if ("gateway".equalsIgnoreCase(mode)) {
            return WaterPumpFrame.parsePsn(cfg("gatewayPsn", "ZHIANWATERGW0001"));
        }
        return session.getPsn();
    }

    private String cfg(String key, String defaultValue) {
        if (platform == null || StringUtils.isEmpty(platform.getConfig())) {
            return defaultValue;
        }
        String value = platform.getConfigStr(key);
        return StringUtils.isEmpty(value) ? defaultValue : value;
    }

    private int cfgInt(String key, int defaultValue) {
        if (platform == null || StringUtils.isEmpty(platform.getConfig())) {
            return defaultValue;
        }
        Integer value = platform.getConfigInt(key);
        return value == null ? defaultValue : value;
    }

    private String describe(int state, int valid) {
        StringBuilder builder = new StringBuilder("已下发");
        for (int i = 0; i < WaterPumpConsts.OUTPUT_COUNT; i++) {
            if ((valid & (1 << i)) == 0) {
                continue;
            }
            builder.append("，通道").append(i + 1).append((state & (1 << i)) != 0 ? "启动" : "停止");
        }
        return builder.toString();
    }
}
