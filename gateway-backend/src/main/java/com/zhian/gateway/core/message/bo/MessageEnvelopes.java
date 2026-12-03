package com.zhian.gateway.core.message.bo;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 统一消息信封的序列化约定。
 *
 * 对上级平台：一次推送永远是一个信封对象（{id,type,gatewayCode,timestamp,version,device,payload}），
 * 上级不需要区分“对象还是数组”。
 * 对消息日志：一条统一消息存一行（一个对象）。一次处置产出多条时由调用方拆成多行，不再把多设备打进同一条记录。
 */
public final class MessageEnvelopes {

    private MessageEnvelopes() {
    }

    public static String toJson(Message message) {
        return JSON.toJSONString(message);
    }

    /** 日志行存放格式：一条消息存对象，多条存数组 */
    public static String toStoredJson(List<Message> messages) {
        if (messages == null || messages.isEmpty()) {
            return null;
        }
        List<Message> list = new ArrayList<>(messages.size());
        for (Message message : messages) {
            if (Objects.nonNull(message)) {
                list.add(message);
            }
        }
        if (list.isEmpty()) {
            return null;
        }
        return list.size() == 1 ? toJson(list.get(0)) : JSON.toJSONString(list);
    }

    /**
     * 把日志行里的统一消息拆成逐条推送的信封。
     * 数组拆成每个元素一条；对象或无法解析的文本原样作为一条。
     */
    public static List<String> split(String stored) {
        if (stored == null) {
            return Collections.emptyList();
        }
        String text = stored.trim();
        if (text.isEmpty()) {
            return Collections.emptyList();
        }
        if (text.charAt(0) != '[') {
            return Collections.singletonList(text);
        }
        try {
            JSONArray array = JSON.parseArray(text);
            List<String> envelopes = new ArrayList<>(array.size());
            for (Object item : array) {
                if (item == null) {
                    continue;
                }
                envelopes.add(item instanceof JSONObject ? ((JSONObject) item).toJSONString() : JSON.toJSONString(item));
            }
            return envelopes;
        } catch (Exception e) {
            return Collections.singletonList(text);
        }
    }
}
