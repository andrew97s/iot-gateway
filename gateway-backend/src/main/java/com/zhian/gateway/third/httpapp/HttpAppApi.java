package com.zhian.gateway.third.httpapp;

import com.alibaba.fastjson2.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StreamUtils;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.Part;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 设备端调用的管理端地址。路径和字段按 HTTP 智能应用协议 V0.6。
 */
@Slf4j
@RestController
@RequestMapping("/api/1123ac")
public class HttpAppApi {

    @Autowired
    private HttpAppHandler handler;

    @RequestMapping(value = "/DeviceEndianHeartbeat")
    public Map<String, Object> heartbeat(@RequestBody(required = false) String body, HttpServletRequest request) {
        if (!handler.isAlive()) {
            return HttpAppHandler.stopped();
        }
        JSONObject json = parse(body);
        if (json.getString("SerialNum") == null) {
            return error("缺少 SerialNum");
        }
        handler.acceptHeartbeat(json, request.getRemoteAddr());
        return handler.heartbeatResponse();
    }

    @RequestMapping(value = "/DeviceEndianEvent", method = {RequestMethod.POST, RequestMethod.PUT})
    public Map<String, Object> event(HttpServletRequest request) {
        if (!handler.isAlive()) {
            return HttpAppHandler.stopped();
        }
        try {
            HttpAppMessages.Inbound inbound = readInbound(request);
            if (inbound.json == null) {
                return error("事件正文不是 JSON");
            }
            handler.acceptEvent(inbound.json, inbound.files, request.getRemoteAddr());
            return HttpAppHandler.ok();
        } catch (Exception e) {
            log.warn("接收事件失败: {}", e.getMessage());
            return error("事件接收失败");
        }
    }

    @RequestMapping(value = "/DeviceEndianVideo", method = {RequestMethod.PUT, RequestMethod.POST})
    public Map<String, Object> video(@RequestParam(value = "SerialNum", required = false) String serial,
                                     @RequestParam(value = "VideoId", required = false) String videoId,
                                     HttpServletRequest request) {
        if (!handler.isAlive()) {
            return HttpAppHandler.stopped();
        }
        if (serial == null || serial.trim().isEmpty() || videoId == null || videoId.trim().isEmpty()) {
            return error("缺少 SerialNum 或 VideoId");
        }
        try {
            byte[] raw = StreamUtils.copyToByteArray(request.getInputStream());
            handler.acceptVideo(serial, videoId, raw, request.getRemoteAddr());
            return HttpAppHandler.ok();
        } catch (Exception e) {
            log.warn("接收视频失败: {}", e.getMessage());
            return error("视频接收失败");
        }
    }

    @RequestMapping(value = "/DeviceEndianCommand", method = {RequestMethod.PUT, RequestMethod.POST})
    public Map<String, Object> command(@RequestBody(required = false) String body) {
        if (!handler.isAlive()) {
            return HttpAppHandler.stopped();
        }
        JSONObject json = parse(body);
        if (json.getString("Command") != null) {
            log.info("设备配置结果 serial={} command={} seq={} result={}",
                    json.getString("SerialNum"), json.getString("Command"), json.get("CommandSeq"), json.get("Result"));
        }
        return HttpAppHandler.ok();
    }

    @RequestMapping(value = "/DeviceAuthEvent", method = {RequestMethod.POST, RequestMethod.PUT})
    public Map<String, Object> auth(HttpServletRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("AuthResult", 0);
        body.put("ReturnStr", "OK");
        if (!handler.isAlive()) {
            return body;
        }
        try {
            HttpAppMessages.Inbound inbound = readInbound(request);
            if (inbound.json != null) {
                handler.acceptAuth(inbound.json, inbound.files, request.getRemoteAddr());
            }
        } catch (Exception e) {
            log.warn("接收授权申请失败: {}", e.getMessage());
        }
        return body;
    }

    private static HttpAppMessages.Inbound readInbound(HttpServletRequest request) throws Exception {
        String contentType = request.getContentType();
        if (contentType != null && contentType.toLowerCase().contains("multipart")) {
            try {
                HttpAppMessages.Inbound inbound = new HttpAppMessages.Inbound();
                for (Part part : request.getParts()) {
                    byte[] data;
                    try (InputStream in = part.getInputStream()) {
                        data = StreamUtils.copyToByteArray(in);
                    }
                    String filename = part.getSubmittedFileName() == null ? "" : part.getSubmittedFileName().trim();
                    String name = part.getName();
                    if ("EventInfo".equalsIgnoreCase(name) || filename.toLowerCase().contains("eventinfo")) {
                        JSONObject json = JSONObject.parseObject(new String(data, StandardCharsets.UTF_8));
                        if (json != null) {
                            inbound.json = json;
                        }
                    } else if (!filename.isEmpty()) {
                        inbound.files.put(filename, data);
                    }
                }
                if (inbound.json != null || !inbound.files.isEmpty()) {
                    return inbound;
                }
            } catch (Exception ignored) {
                // 设备报文边界不标准时，按原始正文再拆一次
            }
        }
        byte[] raw = StreamUtils.copyToByteArray(request.getInputStream());
        return HttpAppMessages.parse(contentType, raw);
    }

    private static JSONObject parse(String body) {
        if (body == null || body.trim().isEmpty()) {
            return new JSONObject();
        }
        try {
            JSONObject json = JSONObject.parseObject(body);
            return json == null ? new JSONObject() : json;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static Map<String, Object> error(String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ReturnCode", -1);
        body.put("ReturnStr", message);
        return body;
    }
}
