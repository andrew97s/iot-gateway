package com.zhian.gateway.third.httpapp;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.zhian.gateway.common.config.ZhianConfig;
import com.zhian.gateway.common.constant.Constants;
import com.zhian.gateway.common.utils.DateUtils;
import com.zhian.gateway.common.utils.sign.Base64;
import com.zhian.gateway.common.utils.uuid.IdUtils;
import com.zhian.gateway.consts.AlarmBigType;
import com.zhian.gateway.core.message.bo.AlarmPayload;
import com.zhian.gateway.core.message.bo.MsgProcessContext;
import com.zhian.gateway.core.message.bo.TelemetryPayload;
import com.zhian.gateway.core.message.builder.MessageBuilder;
import com.zhian.gateway.core.plugin.PluginHealthResult;
import com.zhian.gateway.core.presence.bo.SyncDevice;
import com.zhian.gateway.core.presence.util.DeviceUtil;
import com.zhian.gateway.sys.domain.ZaPlugin;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.third.common.BasePlatformHandler;
import com.zhian.gateway.third.common.constants.DeviceType;
import com.zhian.gateway.third.common.context.ProcessContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

/**
 * HTTP 智能应用协议 V0.6。设备向本网关推心跳、事件、视频和授权申请。
 */
@Slf4j
@Component
public class HttpAppHandler extends BasePlatformHandler<HttpAppHandler.Packet> {

    public static final String PLATFORM_NAME = "1123ac";

    @Override
    public String getCode() {
        return PLATFORM_NAME;
    }

    @Override
    public PluginHealthResult checkHealth() {
        if (!isAlive()) {
            return PluginHealthResult.unhealthy("插件未运行");
        }
        return PluginHealthResult.healthy(getConnectionInfo());
    }

    public Map<String, Object> heartbeatResponse() {
        Map<String, Object> body = ok();
        ZaPlugin plugin = currentPlatform();
        body.put("PushEventInfo", true);
        body.put("PushEventPic", flag(plugin, "pushEventPic", true));
        body.put("Alarm", text(plugin, "alarm", "all"));
        body.put("EBike", text(plugin, "ebike", "event"));
        body.put("Person", text(plugin, "person", "event"));
        int elevator = number(plugin, "pushElevatorInfo", 0);
        if (elevator > 0) {
            body.put("PushElevatorInfo", elevator);
            body.put("PushElevatorMode", text(plugin, "pushElevatorMode", "Auto"));
        }
        body.put("StartCommand", false);
        return body;
    }

    public void acceptHeartbeat(JSONObject body, String remoteIp) {
        handle(Packet.heartbeat(body, remoteIp));
    }

    public void acceptEvent(JSONObject body, Map<String, byte[]> files, String remoteIp) {
        handle(Packet.event(body, files, remoteIp));
    }

    public void acceptVideo(String serial, String videoId, byte[] mp4, String remoteIp) {
        handle(Packet.video(serial, videoId, mp4, remoteIp));
    }

    public void acceptAuth(JSONObject body, Map<String, byte[]> files, String remoteIp) {
        handle(Packet.auth(body, files, remoteIp));
    }

    @Override
    protected void doHandle(Packet packet) {

        if (packet == null || packet.kind == null) {
            return;
        }
        MsgProcessContext.getProcessInfo().setContent(packet.json.toString());
        if (packet.kind == Kind.HEARTBEAT) {
            onHeartbeat(packet);
            return;
        }
        if (packet.kind == Kind.EVENT) {
            onEvent(packet);
            return;
        }
        if (packet.kind == Kind.VIDEO) {
            onVideo(packet);
            return;
        }
        if (packet.kind == Kind.AUTH) {
            onAuth(packet);
        }
    }

    private void onHeartbeat(Packet packet) {
        JSONObject body = packet.json == null ? new JSONObject() : packet.json;
        String serial = body.getString("SerialNum");

        assert packet.json != null;
        DeviceUtil.syncDevice(
                SyncDevice.builder()
                        .code(serial)
                        .name("AI摄像机" + serial)
                        .ip(packet.remoteIp)
                        .pfCode(getCode())
                        .wireless(Constants.YES)
                        .typeCode(DeviceType.CAMERA)
                        .online(Constants.YES)
                        .heartbeat(Constants.YES)
                        .heartbeatTimeoutSec(100)
                        .remark(packet.json.toString())
                        .build()
        );
    }

    private void onEvent(Packet packet) {
        JSONObject body = packet.json;
        if (body == null) {
            return;
        }
        String eventType = body.getString("EventType");
        String serial = body.getString("SerialNum");
        // 兼容另一种型号
        if (StrUtil.isBlank(eventType) && StrUtil.isNotBlank(body.getString("AlarmType"))) {
            // 告警类型、告警状态
            String alarmType = body.getString("AlarmType");
            String status = StrUtil.equals(body.getString("Status"), Constants.YES) ?
                    AlarmPayload.STATE_ACTIVE : AlarmPayload.STATE_RECOVERED;
            serial = body.getString("Sn");
            ZaSysDevice device = DeviceUtil.syncDevice(
                    SyncDevice.builder()
                            .code(serial)
                            .name("AI摄像机" + serial)
                            .ip(packet.remoteIp)
                            .pfCode(getCode())
                            .wireless(Constants.YES)
                            .typeCode(DeviceType.CAMERA)
                            .online(Constants.YES)
                            .heartbeat(Constants.YES)
                            .heartbeatTimeoutSec(100)
                            .remark(packet.json.toString())
                            .build()
            );
            // 告警图片
            String imageBase64 = body.getString("ImageBase64");
            if (StrUtil.isBlank(imageBase64) && StrUtil.equals(status, Constants.YES)) {
                log.error("处理1123ac告警失败: 告警图片为空!");
                return;
            }
            // 删除消息体base64
            body.remove("ImageBase64");
            MsgProcessContext.getProcessInfo().setContent(body.toString());
            // 保存本地uri
            String uri = StrUtil.isNotBlank(imageBase64) ?
                    saveBytes(Base64.decode(imageBase64), ".jpg") : "";

            HashMap<String, String> descMap = new HashMap<>();
            descMap.put( "1","移动侦测");
            descMap.put( "2","遮挡报警");
            descMap.put( "3","区域入侵");
            descMap.put( "4","越界检测");
            descMap.put( "5","人员逗留");
            descMap.put( "6","人员离岗");
            descMap.put( "7","车辆违停");

            reportAlarm(device, alarmType, descMap.get(alarmType) , uri, status , AlarmBigType.WARNING.getCategory());
            return;
        }

        // TODO 事件上报
        ZaSysDevice device = DeviceUtil.syncDevice(
                SyncDevice.builder()
                        .code(serial)
                        .name("AI摄像机" + serial)
                        .ip(packet.remoteIp)
                        .pfCode(getCode())
                        .wireless(Constants.YES)
                        .typeCode(DeviceType.CAMERA)
                        .online(Constants.YES)
                        .heartbeat(Constants.YES)
                        .heartbeatTimeoutSec(100)
                        .remark(packet.json.toString())
                        .build()
        );


        Map<String, String> pics = saveFiles(packet.files);
        String pic = firstPic(body, pics);
        if ("Alarm".equalsIgnoreCase(eventType)) {
            reportAlarmBlock(device, body.getJSONObject("AlarmInfo"), pic);
            return;
        }
        if ("ElevatorInfo".equalsIgnoreCase(eventType)) {
            reportElevator(device, body.getJSONObject("ElevatorInfo"));
            return;
        }
        if ("EBike".equalsIgnoreCase(eventType) && StrUtil.isNotBlank(pic)) {
            reportAlarm(
                    device, "EBike", ebikeText(body.getJSONObject("EBikeInfo")), pic , "" , AlarmBigType.WARNING.getCategory());
            return;
        }
        if ("Person".equalsIgnoreCase(eventType) && StrUtil.isNotBlank(pic)) {
            reportAlarm(device, "Person", "人形检测", pic, "" , AlarmBigType.WARNING.getCategory());
            return;
        }
        if ("FaceCapture".equalsIgnoreCase(eventType) && StrUtil.isNotBlank(pic)) {
            reportAlarm(device, "FaceCapture", "人脸抓拍", pic,  "" , AlarmBigType.WARNING.getCategory());
            return;
        }
        if ("FaceCompare".equalsIgnoreCase(eventType)) {
            reportAlarm(device, "FaceCompare", faceText(body.getJSONObject("FaceCompareInfo")), pic,  "" , AlarmBigType.WARNING.getCategory());
            return;
        }
        report(MessageBuilder.buildRaw(device, StrUtil.blankToDefault(eventType, "event"), body.toJSONString()));
    }

    private void onVideo(Packet packet) {
        // 忽略
    }

    private void onAuth(Packet packet) {
        // 忽略
    }

    private void reportAlarmBlock(ZaSysDevice device, JSONObject alarm, String pic) {
        if (alarm == null) {
            reportAlarm(device, "Alarm", "报警", pic);
            return;
        }
        int count = 0;
        count += reportAlarmList(device, alarm.getJSONArray("ChannelEventList"), "ch", pic);
        count += reportAlarmList(device, alarm.getJSONArray("DiskEventList"), "disk", pic);
        count += reportAlarmList(device, alarm.getJSONArray("NetworkEventList"), "net", pic);
        count += reportAlarmList(device, alarm.getJSONArray("AlarmInOutEventList"), "io", pic);
        count += reportAlarmList(device, alarm.getJSONArray("OtherEventList"), "other", pic);
        if (count == 0) {
            reportAlarm(device, "Alarm", "报警", pic , "" , AlarmBigType.WARNING.getCategory());
        }
    }

    private int reportAlarmList(ZaSysDevice device, JSONArray list, String group, String pic) {
        if (list == null || list.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < list.size(); i++) {
            JSONObject item = list.getJSONObject(i);
            if (item == null) {
                continue;
            }
            int major = item.getIntValue("MajorType");
            int minor = item.getIntValue("MinorType");
            String state = item.getIntValue("State") == 0 ? AlarmPayload.STATE_RECOVERED : AlarmPayload.STATE_ACTIVE;
            reportAlarm(device, HttpAppMessages.alarmAlias(group, major, minor),
                    HttpAppMessages.alarmText(group, major, minor), pic, state);
            count++;
        }
        return count;
    }

    private void reportElevator(ZaSysDevice device, JSONObject info) {
        if (info == null) {
            return;
        }
        List<TelemetryPayload.Telemetry> items = new ArrayList<>();
        add(items, "personNum", "轿厢人数", textOf(info, "PersonNum"), "人");
        add(items, "runStatus", "运行状态", info.getString("RunStatus"), null);
        add(items, "doorStatus", "门状态", info.getString("DoorStatus"), null);
        add(items, "floor", "楼层", firstText(info.getString("FloorName"), textOf(info, "Floor")), null);
        add(items, "speed", "速度", scale(info.get("Speed"), 10), "m/s");
        add(items, "temp", "温度", scale(info.get("Temp"), 100), "℃");
        add(items, "humidity", "湿度", textOf(info, "Humidity"), "%");
        add(items, "co2", "二氧化碳", textOf(info, "CO2"), "ppm");
        add(items, "pm25", "PM2.5", textOf(info, "PM25"), null);
        add(items, "airStatus", "新风状态", textOf(info, "AirStatus"), null);
        reportTelemetry(device, items);
    }

    private void add(List<TelemetryPayload.Telemetry> items, String code, String name, String value, String unit) {
        TelemetryPayload.Telemetry item = telemetryItem(code, name, value, unit);
        if (item != null) {
            items.add(item);
        }
    }

    private Map<String, String> saveFiles(Map<String, byte[]> files) {
        Map<String, String> urls = new LinkedHashMap<>();
        if (files == null) {
            return urls;
        }
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            String url = saveBytes(entry.getValue(), extension(entry.getKey()));
            if (url != null) {
                urls.put(entry.getKey(), url);
            }
        }
        return urls;
    }

    private String saveBytes(byte[] data, String extension) {
        if (data == null || data.length == 0) {
            return null;
        }
        String ext = StrUtil.blankToDefault(extension, "bin").toLowerCase(Locale.ROOT);
        if (!ext.matches("[a-z0-9]{1,5}")) {
            ext = "bin";
        }
        try {
            String relative = "httpapp/" + DateUtils.datePath() + "/" + IdUtils.fastSimpleUUID() + "." + ext;
            Path target = Paths.get(ZhianConfig.getUploadPath(), relative);
            Files.createDirectories(target.getParent());
            Files.write(target, data);
            return Constants.RESOURCE_PREFIX + "/upload/" + relative.replace('\\', '/');
        } catch (Exception e) {
            log.warn("保存协议附件失败: {}", e.getMessage());
            return null;
        }
    }

    private static String firstPic(JSONObject body, Map<String, String> pics) {
        if (pics.isEmpty()) {
            return null;
        }
        JSONObject overall = body.getJSONObject("OverallImgInfo");
        if (overall != null) {
            String named = pics.get(firstText(overall.getString("ImgName"), overall.getString("BgImgName")));
            if (named != null) {
                return named;
            }
        }
        JSONObject face = body.getJSONObject("FaceCompareInfo");
        if (face != null) {
            JSONArray snaps = face.getJSONArray("Snap");
            if (snaps != null && !snaps.isEmpty()) {
                JSONObject snap = snaps.getJSONObject(0);
                String named = picName(snap);
                if (named != null && pics.get(named) != null) {
                    return pics.get(named);
                }
            }
        }
        for (String url : pics.values()) {
            String lower = url.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")) {
                return url;
            }
        }
        return null;
    }

    private static String picName(JSONObject snap) {
        if (snap == null) {
            return null;
        }
        JSONObject face = snap.getJSONObject("FaceInImg");
        if (face != null && StrUtil.isNotBlank(face.getString("ImgName"))) {
            return face.getString("ImgName");
        }
        JSONObject match = snap.getJSONObject("Match");
        if (match != null) {
            return match.getString("RegPic");
        }
        return null;
    }

    private static String faceText(JSONObject face) {
        if (face == null) {
            return "人脸比对";
        }
        JSONArray snaps = face.getJSONArray("Snap");
        if (snaps == null || snaps.isEmpty()) {
            return "人脸比对";
        }
        JSONObject match = snaps.getJSONObject(0).getJSONObject("Match");
        if (match == null) {
            return "人脸比对";
        }
        String name = match.getString("Name");
        Object similarity = match.get("Similarity");
        if (StrUtil.isBlank(name)) {
            return "人脸比对未命中";
        }
        return similarity == null ? "人脸比对 " + name : "人脸比对 " + name + " 相似度 " + similarity;
    }

    private static String ebikeText(JSONObject info) {
        if (info == null) {
            return "电动车检测";
        }
        JSONArray list = info.getJSONArray("List");
        if (list == null || list.isEmpty()) {
            return "电动车检测";
        }
        String sub = list.getJSONObject(0).getString("SubObjType");
        return StrUtil.isBlank(sub) ? "电动车检测" : "电动车检测 " + sub;
    }

    private static String extension(String filename) {
        if (filename == null) {
            return "bin";
        }
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return "bin";
        }
        return filename.substring(dot + 1);
    }

    private static String scale(Object raw, int divisor) {
        if (raw == null) {
            return null;
        }
        try {
            return String.valueOf(Double.parseDouble(String.valueOf(raw)) / divisor);
        } catch (NumberFormatException e) {
            return String.valueOf(raw);
        }
    }

    private static String textOf(JSONObject json, String key) {
        Object value = json.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static String firstText(String primary, String fallback) {
        return StrUtil.isNotBlank(primary) ? primary : fallback;
    }

    private static boolean flag(ZaPlugin plugin, String key, boolean defaultValue) {
        if (plugin == null || plugin.getConfigObject() == null || !plugin.getConfigObject().containsKey(key)) {
            return defaultValue;
        }
        Boolean value = plugin.getConfigBoolean(key);
        return value == null ? defaultValue : value;
    }

    private static String text(ZaPlugin plugin, String key, String defaultValue) {
        if (plugin == null) {
            return defaultValue;
        }
        String value = plugin.getConfigStr(key);
        return StrUtil.isBlank(value) ? defaultValue : value;
    }

    private static int number(ZaPlugin plugin, String key, int defaultValue) {
        if (plugin == null || plugin.getConfigObject() == null || plugin.getConfigObject().get(key) == null) {
            return defaultValue;
        }
        Integer value = plugin.getConfigInt(key);
        return value == null ? defaultValue : value;
    }

    static Map<String, Object> ok() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ReturnCode", 0);
        body.put("ReturnStr", "OK");
        return body;
    }

    static Map<String, Object> stopped() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ReturnCode", 1);
        body.put("ReturnStr", "插件未启用");
        return body;
    }

    public enum Kind {
        HEARTBEAT, EVENT, VIDEO, AUTH
    }

    public static final class Packet {
        final Kind kind;
        final JSONObject json;
        final Map<String, byte[]> files;
        final String remoteIp;
        final String serial;
        final String videoId;
        final byte[] bytes;

        private Packet(Kind kind, JSONObject json, Map<String, byte[]> files, String remoteIp,
                       String serial, String videoId, byte[] bytes) {
            this.kind = kind;
            this.json = json;
            this.files = files;
            this.remoteIp = remoteIp;
            this.serial = serial;
            this.videoId = videoId;
            this.bytes = bytes;
        }

        static Packet heartbeat(JSONObject json, String remoteIp) {
            return new Packet(Kind.HEARTBEAT, json, null, remoteIp, null, null, null);
        }

        static Packet event(JSONObject json, Map<String, byte[]> files, String remoteIp) {
            return new Packet(Kind.EVENT, json, files, remoteIp, null, null, null);
        }

        static Packet video(String serial, String videoId, byte[] bytes, String remoteIp) {
            return new Packet(Kind.VIDEO, null, null, remoteIp, serial, videoId, bytes);
        }

        static Packet auth(JSONObject json, Map<String, byte[]> files, String remoteIp) {
            return new Packet(Kind.AUTH, json, files, remoteIp, null, null, null);
        }
    }
}
