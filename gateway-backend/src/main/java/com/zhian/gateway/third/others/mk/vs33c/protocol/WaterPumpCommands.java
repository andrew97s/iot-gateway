package com.zhian.gateway.third.others.mk.vs33c.protocol;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

/**
 * 把反控参数解析成 4 路输出的状态字和有效字。
 * <p>
 * 状态位 1 启动、0 停止；有效位 1 才执行该通道，0 忽略。通道号从 1 开始，对应 bit0。
 */
public final class WaterPumpCommands {

    private WaterPumpCommands() {
    }

    /**
     * @return [outputState, outputValid]，低 4 位有效
     */
    public static int[] resolve(String command, String value) {
        String cmd = command == null ? "" : command.trim().toLowerCase();
        String raw = value == null ? "" : value.trim();
        if ("start".equals(cmd) || "stop".equals(cmd)) {
            boolean start = "start".equals(cmd);
            if (raw.isEmpty() || "all".equalsIgnoreCase(raw)) {
                return new int[]{start ? 0x0F : 0x00, 0x0F};
            }
            if (raw.startsWith("{") || raw.startsWith("[") || raw.contains(":") || raw.contains("=")) {
                return parsePairs(raw);
            }
            return applyChannels(raw, start);
        }
        throw new IllegalArgumentException("不支持的控制指令: " + command);
    }

    private static int[] parsePairs(String raw) {
        int state = 0;
        int valid = 0;
        if (raw.startsWith("[")) {
            return readArray(JSON.parseArray(raw), state, valid);
        }
        if (raw.startsWith("{")) {
            JSONObject object = JSON.parseObject(raw);
            if (object.containsKey("channels")) {
                return readArray(object.getJSONArray("channels"), state, valid);
            }
            if (object.containsKey("channel") || object.containsKey("ch")) {
                return readOne(object, state, valid);
            }
            for (String key : object.keySet()) {
                Boolean start = actionOf(object.get(key));
                if (start == null) {
                    throw new IllegalArgumentException("无法识别通道动作: " + key);
                }
                int channel = channelOf(key);
                valid |= 1 << (channel - 1);
                if (start) {
                    state |= 1 << (channel - 1);
                }
            }
            return require(state, valid);
        }
        String[] tokens = raw.split("[,，;；]");
        for (String token : tokens) {
            String item = token.trim();
            if (item.isEmpty()) {
                continue;
            }
            String[] pair = item.split("[:=]", 2);
            if (pair.length != 2) {
                throw new IllegalArgumentException("通道格式应为 1:start 或 1:1，实际为 " + item);
            }
            int channel = channelOf(pair[0]);
            Boolean start = actionOf(pair[1]);
            if (start == null) {
                throw new IllegalArgumentException("无法识别通道动作: " + pair[1]);
            }
            valid |= 1 << (channel - 1);
            if (start) {
                state |= 1 << (channel - 1);
            }
        }
        return require(state, valid);
    }

    private static int[] readArray(JSONArray array, int state, int valid) {
        if (array == null) {
            throw new IllegalArgumentException("未指定输出通道");
        }
        for (int i = 0; i < array.size(); i++) {
            int[] one = readOne(array.getJSONObject(i), state, valid);
            state = one[0];
            valid = one[1];
        }
        return require(state, valid);
    }

    private static int[] readOne(JSONObject object, int state, int valid) {
        if (object == null) {
            throw new IllegalArgumentException("未指定输出通道");
        }
        Object channelValue = object.containsKey("channel") ? object.get("channel") : object.get("ch");
        int channel = channelOf(String.valueOf(channelValue));
        Object action = object.containsKey("start") ? object.get("start") : object.get("action");
        if (action == null) {
            action = object.get("value");
        }
        Boolean start = actionOf(action);
        if (start == null) {
            throw new IllegalArgumentException("无法识别通道动作");
        }
        valid |= 1 << (channel - 1);
        if (start) {
            state |= 1 << (channel - 1);
        }
        return new int[]{state, valid};
    }

    private static int[] applyChannels(String raw, boolean start) {
        int state = 0;
        int valid = 0;
        String[] tokens = raw.split("[,，;；\\s]+");
        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            int channel = channelOf(token);
            valid |= 1 << (channel - 1);
            if (start) {
                state |= 1 << (channel - 1);
            }
        }
        return require(state, valid);
    }

    private static int[] require(int state, int valid) {
        if ((valid & 0x0F) == 0) {
            throw new IllegalArgumentException("未指定输出通道");
        }
        return new int[]{state & 0x0F, valid & 0x0F};
    }

    static int channelOf(String text) {
        if (text == null) {
            throw new IllegalArgumentException("通道号不能为空");
        }
        String value = text.trim().toLowerCase().replace("通道", "").replace("channel", "").replace("ch", "");
        int channel;
        try {
            channel = Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("通道号无效: " + text);
        }
        if (channel < 1 || channel > 4) {
            throw new IllegalArgumentException("输出通道只支持 1-4: " + text);
        }
        return channel;
    }

    static boolean isStart(String text) {
        String value = text == null ? "" : text.trim().toLowerCase();
        return "1".equals(value) || "start".equals(value) || "on".equals(value) || "open".equals(value)
                || "true".equals(value) || "启动".equals(value) || "开".equals(value);
    }

    static boolean isStop(String text) {
        String value = text == null ? "" : text.trim().toLowerCase();
        return "0".equals(value) || "stop".equals(value) || "off".equals(value) || "close".equals(value)
                || "false".equals(value) || "停止".equals(value) || "关".equals(value);
    }

    private static Boolean actionOf(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue() != 0;
        }
        String text = String.valueOf(value).trim();
        if (isStart(text)) {
            return true;
        }
        if (isStop(text)) {
            return false;
        }
        return null;
    }
}
