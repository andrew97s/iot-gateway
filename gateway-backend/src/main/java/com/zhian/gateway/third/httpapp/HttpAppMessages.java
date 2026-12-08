package com.zhian.gateway.third.httpapp;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * HTTP 智能应用协议（V0.6）报文解析。设备是客户端，网关是管理端。
 */
public final class HttpAppMessages {

    private HttpAppMessages() {
    }

    public static String deviceCode(String serial, String channel) {
        if (serial == null) {
            return null;
        }
        String code = serial.trim();
        if (code.isEmpty()) {
            return null;
        }
        if (channel == null) {
            return code;
        }
        String ch = channel.trim();
        if (ch.isEmpty() || "1".equals(ch)) {
            return code;
        }
        return code + "#" + ch;
    }

    public static Inbound parse(String contentType, byte[] body) {
        Inbound inbound = new Inbound();
        if (body == null || body.length == 0) {
            return inbound;
        }
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (type.contains("multipart/")) {
            String boundary = boundary(contentType);
            if (boundary != null) {
                splitMultipart(body, boundary, inbound);
            }
        }
        if (inbound.json == null) {
            inbound.json = parseJson(body);
        }
        return inbound;
    }

    public static String alarmAlias(String group, int major, int minor) {
        return group + "." + major + "." + minor;
    }

    public static String alarmText(String group, int major, int minor) {
        String majorName = nameOf(majors(group), major);
        String minorName = minorText(group, major, minor);
        if (minorName == null || minorName.isEmpty()) {
            return majorName;
        }
        return majorName + "/" + minorName;
    }

    private static String minorText(String group, int major, int minor) {
        if (!"ch".equals(group)) {
            return null;
        }
        if (major == 2) {
            return nameOf(VIDEO_DIAG, minor);
        }
        if (major == 7) {
            return nameOf(SOUND, minor);
        }
        if (major == 10 || major == 11) {
            return nameOf(LIST_HIT, minor);
        }
        if (major == 26) {
            return nameOf(ELEVATOR, minor);
        }
        return null;
    }

    private static String[] majors(String group) {
        if ("disk".equals(group)) {
            return DISK;
        }
        if ("net".equals(group)) {
            return NET;
        }
        if ("io".equals(group)) {
            return IO;
        }
        if ("other".equals(group)) {
            return OTHER;
        }
        return CHANNEL;
    }

    private static String nameOf(String[] names, int index) {
        if (index >= 0 && index < names.length) {
            return names[index];
        }
        return "类型" + index;
    }

    private static String boundary(String contentType) {
        String lower = contentType.toLowerCase(Locale.ROOT);
        int at = lower.indexOf("boundary=");
        if (at < 0) {
            return null;
        }
        String value = contentType.substring(at + "boundary=".length()).trim();
        int semi = value.indexOf(';');
        if (semi >= 0) {
            value = value.substring(0, semi).trim();
        }
        if (value.startsWith("\"") && value.endsWith("\"") && value.length() >= 2) {
            value = value.substring(1, value.length() - 1);
        }
        return value.isEmpty() ? null : value;
    }

    private static void splitMultipart(byte[] body, String boundary, Inbound inbound) {
        byte[] marker = ("--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        int from = indexOf(body, marker, 0);
        while (from >= 0) {
            int partStart = from + marker.length;
            if (partStart + 1 < body.length && body[partStart] == '-' && body[partStart + 1] == '-') {
                break;
            }
            if (partStart < body.length && body[partStart] == '\r') {
                partStart++;
            }
            if (partStart < body.length && body[partStart] == '\n') {
                partStart++;
            }
            int next = indexOf(body, marker, partStart);
            int partEnd = next >= 0 ? next : body.length;
            if (partEnd >= 2 && body[partEnd - 2] == '\r' && body[partEnd - 1] == '\n') {
                partEnd -= 2;
            } else if (partEnd >= 1 && body[partEnd - 1] == '\n') {
                partEnd--;
            }
            readPart(body, partStart, partEnd, inbound);
            from = next;
        }
    }

    private static void readPart(byte[] body, int start, int end, Inbound inbound) {
        if (end <= start) {
            return;
        }
        int headerEnd = indexOf(body, new byte[]{'\r', '\n', '\r', '\n'}, start);
        int dataStart;
        int headerStop;
        if (headerEnd >= 0 && headerEnd < end) {
            headerStop = headerEnd;
            dataStart = headerEnd + 4;
        } else {
            headerEnd = indexOf(body, new byte[]{'\n', '\n'}, start);
            if (headerEnd < 0 || headerEnd >= end) {
                return;
            }
            headerStop = headerEnd;
            dataStart = headerEnd + 2;
        }
        String headers = new String(body, start, headerStop - start, StandardCharsets.ISO_8859_1);
        byte[] data = new byte[Math.max(0, end - dataStart)];
        if (data.length > 0) {
            System.arraycopy(body, dataStart, data, 0, data.length);
        }
        String name = headerValue(headers, "name");
        String filename = headerValue(headers, "filename");
        if (filename != null) {
            filename = filename.trim();
        }
        boolean event = "EventInfo".equalsIgnoreCase(name)
                || (filename != null && filename.toLowerCase(Locale.ROOT).contains("eventinfo"));
        if (event || (inbound.json == null && looksLikeJson(data) && (filename == null || filename.isEmpty()))) {
            JSONObject json = parseJson(data);
            if (json != null) {
                inbound.json = json;
                return;
            }
        }
        if (filename != null && !filename.isEmpty()) {
            inbound.files.put(filename, data);
        }
    }

    private static String headerValue(String headers, String key) {
        String needle = key + "=\"";
        int at = headers.toLowerCase(Locale.ROOT).indexOf(needle.toLowerCase(Locale.ROOT));
        if (at < 0) {
            return null;
        }
        int valueStart = at + needle.length();
        int valueEnd = headers.indexOf('"', valueStart);
        if (valueEnd < 0) {
            return null;
        }
        return headers.substring(valueStart, valueEnd);
    }

    private static boolean looksLikeJson(byte[] data) {
        int i = 0;
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF) {
            i = 3;
        }
        while (i < data.length && (data[i] == ' ' || data[i] == '\n' || data[i] == '\r' || data[i] == '\t')) {
            i++;
        }
        return i < data.length && data[i] == '{';
    }

    private static JSONObject parseJson(byte[] data) {
        if (!looksLikeJson(data)) {
            return null;
        }
        try {
            return JSON.parseObject(new String(data, StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int indexOf(byte[] source, byte[] target, int from) {
        if (target.length == 0 || from < 0) {
            return -1;
        }
        for (int i = from; i <= source.length - target.length; i++) {
            boolean match = true;
            for (int j = 0; j < target.length; j++) {
                if (source[i + j] != target[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return i;
            }
        }
        return -1;
    }

    public static final class Inbound {
        public JSONObject json;
        public final Map<String, byte[]> files = new LinkedHashMap<>();

        public Map<String, byte[]> files() {
            return Collections.unmodifiableMap(files);
        }
    }

    private static final String[] CHANNEL = {
            "移动侦测", "遮挡报警", "视频诊断", "目标计数", "过线检测", "区域检测", "物品检测", "声音检测",
            "火灾检测", "人脸检测", "车牌检测", "人脸识别", "温度报警", "人形检测", "快跑检测", "剧烈运动检测",
            "限高检测", "高密度检测", "逆行检测", "场景变换", "离岗检测", "电子围栏", "安全帽检测", "体温检测",
            "口罩检测", "电动车检测", "电梯状态检测", "视频丢失", "危险品报警", "遗留物检测", "骑电动车未佩戴头盔", "报警输入"
    };
    private static final String[] DISK = {
            "磁盘满", "磁盘丢失", "网络磁盘掉线", "磁盘只读", "磁盘降级", "磁盘下线", "磁盘Smart信息错误"
    };
    private static final String[] NET = {"网络断开", "网络恢复连接", "IP地址冲突", "网线断开"};
    private static final String[] IO = {"报警输入", "报警输出"};
    private static final String[] OTHER = {"非法访问", "客户端断开连接", "客户端恢复连接", "录像出错", "视频输入异常"};
    private static final String[] VIDEO_DIAG = {
            "其他", "图像偏色", "视频偏亮", "视频偏暗", "图像模糊", "视频丢失", "视频条纹", "视频雪花", "视频抖动", "视频遮挡"
    };
    private static final String[] SOUND = {"其他", "婴儿哭声", "尖叫声", "枪声", "爆炸声"};
    private static final String[] LIST_HIT = {"其他", "白名单", "黑名单"};
    private static final String[] ELEVATOR = {
            "其他", "困人检测报警", "非平层停靠报警", "运行速度异常", "轿厢冲顶预警", "轿厢蹲底预警", "开门走梯",
            "停梯不开门", "停梯不关门", "井道环境温度异常", "轿厢晃动告警", "下位机离线告警", "开门故障",
            "开门时间过长", "开门未能准确平层", "安全回路断路", "检修模式", "超载"
    };
}
