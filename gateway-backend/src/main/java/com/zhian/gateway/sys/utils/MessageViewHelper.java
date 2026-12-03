package com.zhian.gateway.sys.utils;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.consts.MessageConstants;
import com.zhian.gateway.core.message.MessageCodes;
import com.zhian.gateway.core.message.bo.ControlPayload;
import com.zhian.gateway.sys.domain.ZaSysMessage;
import com.zhian.gateway.sys.domain.ZaSysMessageLog;

import java.util.ArrayList;
import java.util.List;

/**
 * 消息列表/详情展示字段填充（messageId / 摘要 / 同步徽标）。
 * 摘要按统一消息信封（id / type / payload）解析；历史数据里的旧格式字段作为兜底。
 */
public final class MessageViewHelper {

    private static final int SUMMARY_TELEMETRY_LIMIT = 3;

    private MessageViewHelper() {
    }

    public static void enrich(ZaSysMessage msg, int upstreamTotal, List<ZaSysMessageLog> latestLogs) {
        if (msg == null) {
            return;
        }
        fillMessageIdAndSummary(msg);
        fillSyncBadge(msg, upstreamTotal, latestLogs);
    }

    public static void fillMessageIdAndSummary(ZaSysMessage msg) {
        List<JSONObject> envelopes = objects(msg.getUnifiedContent());
        JSONObject first = envelopes.isEmpty() ? null : envelopes.get(0);
        // 历史反控记录的 unified_content 存的是执行结果（没有信封），指令在 content 里
        JSONObject raw = firstObject(msg.getContent());

        String messageId = first == null ? null : firstNonEmpty(first.getString("id"), first.getString("messageId"), first.getString("uuid"));
        if (StringUtils.isEmpty(messageId) && raw != null) {
            messageId = firstNonEmpty(raw.getString("id"), raw.getString("messageId"), raw.getString("uuid"),
                    raw.getString("commandId"), raw.getString("eventId"));
        }
        msg.setMessageId(StringUtils.isEmpty(messageId) && msg.getId() != null ? String.valueOf(msg.getId()) : messageId);
        if (StringUtils.isEmpty(msg.getDeviceCode()) && first != null) {
            JSONObject device = first.getJSONObject("device");
            if (device != null) {
                msg.setDeviceCode(firstNonEmpty(device.getString("code"), device.getString("deviceCode")));
            }
        }

        String typeName = MessageCodes.nameOf(msg.getType());
        String summary = null;
        try {
            if (MessageCodes.isControl(msg.getType())) {
                summary = controlSummary(first, raw);
            } else if (first != null) {
                summary = buildSummary(firstNonEmpty(first.getString("type"), first.getString("msgType"), typeName), first);
                if (StringUtils.isNotEmpty(summary) && envelopes.size() > 1) {
                    summary = summary + " 等 " + envelopes.size() + " 条";
                }
            } else if (raw != null) {
                summary = buildSummary(typeName, raw);
            }
        } catch (Exception ignored) {
            // 报文结构异常时退回默认摘要，不影响列表展示
        }
        msg.setSummary(StringUtils.isEmpty(summary) ? defaultSummary(typeName) : summary);
    }

    private static void fillSyncBadge(ZaSysMessage msg, int upstreamTotal, List<ZaSysMessageLog> latestLogs) {
        if (MessageCodes.isControl(msg.getType())) {
            // 反控不向上级同步，徽标展示的是指令执行结果
            boolean success = controlSucceeded(msg.getUnifiedContent());
            msg.setSyncTotal(0);
            msg.setSyncSuccess(success ? 1 : 0);
            msg.setSyncLabel(success ? "反控成功" : "反控失败");
            return;
        }
        int total = Math.max(upstreamTotal, 0);
        if (latestLogs != null && !latestLogs.isEmpty()) {
            long ok = latestLogs.stream().filter(l -> ZaSysMessageLog.STATUS_SUCCESS.equals(l.getStatus())).count();
            int t = latestLogs.size();
            msg.setSyncSuccess((int) ok);
            msg.setSyncTotal(t);
            if (ok == t) {
                msg.setSyncLabel(ok + "/" + t + " 成功");
            } else if (ok == 0) {
                msg.setSyncLabel("0/" + t + " 失败" );
            } else {
                msg.setSyncLabel(ok + "/" + t + " · 部分失败" );
            }
            return;
        }
        msg.setSyncTotal(total);
        if (msg.getSendStatus()  == 1) {
            msg.setSyncSuccess(total);
            msg.setSyncLabel(total > 0 ? total + "/" + total + " 成功" : "已推送");
        } else if (msg.getSendStatus() == 2) {
            msg.setSyncSuccess(0);
            msg.setSyncLabel((total > 0 ? "0/" + total + " 失败" : "推送失败"));
        } else {
            msg.setSyncSuccess(0);
            msg.setSyncLabel(total > 0 ? "待同步" : "未推送");
        }
    }

    /** 反控是否执行成功：新记录看信封 payload.result，历史记录的内容是接口返回体（code=200 为成功） */
    static boolean controlSucceeded(String unifiedContent) {
        JSONObject obj = firstObject(unifiedContent);
        if (obj == null) {
            return false;
        }
        JSONObject payload = obj.getJSONObject("payload");
        if (payload != null && payload.containsKey("result")) {
            return ControlPayload.RESULT_SUCCESS.equals(payload.getString("result"));
        }
        Integer code = obj.getInteger("code");
        return code != null && code == 200;
    }

    private static String controlSummary(JSONObject envelope, JSONObject raw) {
        JSONObject payload = envelope == null ? null : envelope.getJSONObject("payload");
        String cmd = null;
        String params = null;
        if (payload != null) {
            cmd = payload.getString("cmd");
            params = payload.getString("params");
        }
        if (StringUtils.isEmpty(cmd) && raw != null) {
            cmd = firstNonEmpty(raw.getString("command"), raw.getString("cmd"));
            params = raw.getString("value");
        }
        if (StringUtils.isEmpty(cmd)) {
            return "反控指令";
        }
        StringBuilder sb = new StringBuilder("指令 ").append(cmd);
        if (StringUtils.isNotEmpty(params)) {
            sb.append('(').append(StrUtil.maxLength(params, 40)).append(')');
        }
        if (payload != null && ControlPayload.RESULT_FAILED.equals(payload.getString("result"))
                && StringUtils.isNotEmpty(payload.getString("msg"))) {
            sb.append(" · ").append(StrUtil.maxLength(payload.getString("msg"), 60));
        }
        return sb.toString();
    }

    private static String buildSummary(String type, JSONObject obj) {
        JSONObject payload = obj.getJSONObject("payload");
        if (payload == null) {
            payload = obj;
        }
        if (type == null) {
            type = "";
        }
        if (type.contains(MessageConstants.MSG_TYPE_ALARM)) {
            String text = firstNonEmpty(payload.getString("desc"), payload.getString("name"),
                    payload.getString("alarmTypeName"), payload.getString("alarmType"));
            if (StringUtils.isEmpty(text)) {
                return "告警事件";
            }
            String name = payload.getString("name");
            if (StringUtils.isNotEmpty(name) && !text.contains(name)) {
                text = name + "：" + text;
            }
            if ("recovered".equals(payload.getString("state")) || "cancel".equals(payload.getString("status"))) {
                text += " · 已恢复";
            }
            return text;
        }
        if (MessageConstants.MSG_TYPE_BUSINESS.equals(type)) {
            String name = firstNonEmpty(payload.getString("name"), payload.getString("code"), "业务记录");
            JSONObject data = payload.getJSONObject("data");
            if (data != null) {
                String who = firstNonEmpty(data.getString("personName"), data.getString("plate"),
                        data.getString("callerName"), data.getString("callingDeviceName"));
                if (StringUtils.isNotEmpty(who)) {
                    name = name + " · " + who;
                }
            }
            return name;
        }
        if (type.contains(MessageConstants.MSG_TYPE_TELEMETRY) || "monitor".equals(type)) {
            String telemetry = telemetrySummary(payload);
            return StringUtils.isNotEmpty(telemetry) ? telemetry : "监测数据";
        }
        if (MessageConstants.MSG_TYPE_DEVICE_ONLINE.equals(type) || MessageConstants.MSG_TYPE_DEVICE_OFFLINE.equals(type)) {
            String label = MessageConstants.MSG_TYPE_DEVICE_ONLINE.equals(type) ? "设备上线" : "设备离线";
            return withReason(label, payload.getString("reason"));
        }
        if (type.startsWith("device")) {
            String action = firstNonEmpty(payload.getString("action"), type);
            String label;
            if (action.contains("add")) {
                label = "设备新增";
            } else if (action.contains("del")) {
                label = "设备删除";
            } else if (action.contains("upd")) {
                label = "设备信息更新";
            } else {
                label = "设备事件";
            }
            return withReason(label, payload.getString("reason"));
        }
        if (MessageConstants.MSG_TYPE_EVENT.equals(type)) {
            String event = payload.getString("event");
            return StringUtils.isNotEmpty(event) ? "厂商事件 " + event : "厂商事件";
        }
        return firstNonEmpty(
                payload.getString("desc"),
                payload.getString("description"),
                payload.getString("eventDescription"),
                defaultSummary(type)
        );
    }

    private static String withReason(String label, String reason) {
        return StringUtils.isEmpty(reason) ? label : label + " · " + reason;
    }

    /** 监测摘要：前几项“名称 值单位”；兼容历史格式的 metrics（对象或数组） */
    private static String telemetrySummary(JSONObject payload) {
        List<String> parts = new ArrayList<>();
        int total = 0;
        Object telemetries = payload.get("telemetries");
        Object metrics = payload.get("metrics");
        if (telemetries instanceof JSONArray) {
            JSONArray array = (JSONArray) telemetries;
            total = array.size();
            for (int i = 0; i < array.size() && parts.size() < SUMMARY_TELEMETRY_LIMIT; i++) {
                JSONObject item = array.getJSONObject(i);
                if (item == null) {
                    continue;
                }
                parts.add(metricText(firstNonEmpty(item.getString("name"), item.getString("code")),
                        item.getString("value"), item.getString("unit")));
            }
        } else if (metrics instanceof JSONArray) {
            JSONArray array = (JSONArray) metrics;
            total = array.size();
            for (int i = 0; i < array.size() && parts.size() < SUMMARY_TELEMETRY_LIMIT; i++) {
                JSONObject item = array.getJSONObject(i);
                if (item == null) {
                    continue;
                }
                parts.add(metricText(firstNonEmpty(item.getString("name"), item.getString("code")),
                        item.getString("value"), item.getString("unit")));
            }
        } else if (metrics instanceof JSONObject) {
            JSONObject map = (JSONObject) metrics;
            total = map.size();
            for (String key : map.keySet()) {
                if (parts.size() >= SUMMARY_TELEMETRY_LIMIT) {
                    break;
                }
                parts.add(metricText(key, String.valueOf(map.get(key)), null));
            }
        }
        if (parts.isEmpty()) {
            return null;
        }
        String text = String.join(" / ", parts);
        return total > parts.size() ? text + " 等 " + total + " 项" : text;
    }

    private static String metricText(String name, String value, String unit) {
        StringBuilder sb = new StringBuilder();
        if (StringUtils.isNotEmpty(name)) {
            sb.append(name).append(' ');
        }
        sb.append(value == null ? "-" : value);
        if (StringUtils.isNotEmpty(unit)) {
            sb.append(unit);
        }
        return sb.toString();
    }

    private static String defaultSummary(String type) {
        if (type == null) {
            return "消息";
        }
        if (type.contains(MessageConstants.MSG_TYPE_ALARM)) {
            return "告警事件";
        }
        if (MessageConstants.MSG_TYPE_BUSINESS.equalsIgnoreCase(type)) {
            return "业务记录";
        }
        if (type.contains(MessageConstants.MSG_TYPE_TELEMETRY) || "monitor".equalsIgnoreCase(type)) {
            return "监测数据";
        }
        if (type.startsWith("device")) {
            return "设备事件";
        }
        if (MessageConstants.MSG_TYPE_CONTROL.equalsIgnoreCase(type)) {
            return "反控指令";
        }
        return type;
    }

    /** 统一消息里的全部信封：对象算一条，数组逐个取 */
    private static List<JSONObject> objects(String text) {
        List<JSONObject> list = new ArrayList<>();
        if (StringUtils.isEmpty(text)) {
            return list;
        }
        try {
            Object parsed = JSON.parse(text.trim());
            if (parsed instanceof JSONObject) {
                list.add((JSONObject) parsed);
            } else if (parsed instanceof JSONArray) {
                for (Object item : (JSONArray) parsed) {
                    if (item instanceof JSONObject) {
                        list.add((JSONObject) item);
                    }
                }
            }
        } catch (Exception ignored) {
            // 非 JSON 文本没有可解析的信封
        }
        return list;
    }

    private static JSONObject firstObject(String text) {
        List<JSONObject> list = objects(text);
        return list.isEmpty() ? null : list.get(0);
    }

    private static String firstNonEmpty(String... vals) {
        if (vals == null) {
            return null;
        }
        for (String v : vals) {
            if (StringUtils.isNotEmpty(v)) {
                return v;
            }
        }
        return null;
    }
}
