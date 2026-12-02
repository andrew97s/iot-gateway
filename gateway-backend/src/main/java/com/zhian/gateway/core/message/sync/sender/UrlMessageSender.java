package com.zhian.gateway.core.message.sync.sender;

import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import com.alibaba.fastjson2.JSON;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import lombok.extern.slf4j.Slf4j;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * URL消息发送器：支持多推送地址
 * <p>
 * 配置方式（任选其一）：
 * 1. pushUrls = JSON 数组，如 ["http://a","http://b"]
 * 2. pushUrls = 换行/逗号分隔字符串
 * 3. pushUrl  = 单个 URL（兼容旧配置）
 * 可选 timeout = 单次请求超时秒数（连接、读取各自生效），默认 10 秒。
 * </p>
 * 上级返回 2xx 才算推送成功；超时、连接失败、非 2xx 一律按失败处理，交给重试。
 */
@Slf4j
public class UrlMessageSender implements MessageSender {

    static final int DEFAULT_TIMEOUT_SECONDS = 10;
    private static final int MAX_TIMEOUT_SECONDS = 120;
    private static final int ERROR_BODY_LIMIT = 200;

    private volatile ZaSysPlatform platform;

    public UrlMessageSender(ZaSysPlatform platform) {
        this.platform = platform;
    }

    @Override
    public boolean start(ZaSysPlatform platform) {
        if (platform != null) {
            this.platform = platform;
        }
        return true;
    }

    @Override
    public boolean stop() {
        return true;
    }

    /** HTTP 是无连接通道，没有可探测的长连接；通道是否可用以实际推送结果为准 */
    @Override
    public boolean isAlive() {
        return true;
    }

    @Override
    public void send(String message) {
        List<String> urls = resolveUrls();
        if (urls.isEmpty()) {
            throw new IllegalStateException("URL推送：未配置任何推送地址");
        }
        int timeoutMillis = timeoutMillis();
        List<String> failed = new ArrayList<>();
        for (String url : urls) {
            try {
                post(url, message, timeoutMillis);
            } catch (Exception e) {
                log.warn("URL({})推送失败:{}", url, e.getMessage());
                failed.add(url + " -> " + e.getMessage());
            }
        }
        // 任一地址失败即视为本次推送失败（由调用方记录并重推；上级按消息 id 去重）
        if (!failed.isEmpty()) {
            throw new IllegalStateException("URL推送失败: " + String.join(" ; ", failed));
        }
    }

    private void post(String url, String message, int timeoutMillis) {
        try (HttpResponse response = HttpRequest.post(url)
                .body(message, "application/json;charset=UTF-8")
                .setConnectionTimeout(timeoutMillis)
                .setReadTimeout(timeoutMillis)
                .execute()) {
            int status = response.getStatus();
            if (status < 200 || status >= 300) {
                String body = response.body();
                throw new IllegalStateException("HTTP " + status
                        + (StringUtils.isEmpty(body) ? "" : " " + abbreviate(body)));
            }
            log.debug("URL({})推送完成, HTTP {}", url, status);
        }
    }

    /**
     * 连接测试：只对每个推送地址做 TCP 连接，不发送任何业务数据。
     * 能确认地址格式正确、主机可达、端口在监听；接口路径是否正确要以真实推送结果为准。
     */
    @Override
    public void probe() throws Exception {
        List<String> urls = resolveUrls();
        if (urls.isEmpty()) {
            throw new IllegalStateException("未配置任何推送地址");
        }
        int timeoutMillis = Math.min(timeoutMillis(), 5000);
        List<String> failed = new ArrayList<>();
        for (String text : urls) {
            try {
                URL url = new URL(text);
                String protocol = url.getProtocol() == null ? "" : url.getProtocol().toLowerCase();
                if (!"http".equals(protocol) && !"https".equals(protocol)) {
                    throw new IllegalArgumentException("只支持 http/https 地址");
                }
                if (StringUtils.isEmpty(url.getHost())) {
                    throw new IllegalArgumentException("地址缺少主机名");
                }
                int port = url.getPort() > 0 ? url.getPort() : url.getDefaultPort();
                try (Socket socket = new Socket()) {
                    socket.connect(new InetSocketAddress(url.getHost(), port), timeoutMillis);
                }
            } catch (Exception e) {
                String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                failed.add(text + " -> " + reason);
            }
        }
        if (!failed.isEmpty()) {
            throw new IllegalStateException("无法连接: " + String.join(" ; ", failed));
        }
    }

    private int timeoutMillis() {
        int seconds = DEFAULT_TIMEOUT_SECONDS;
        try {
            Integer configured = platform.getConfigInt("timeout");
            if (configured != null && configured > 0) {
                seconds = Math.min(configured, MAX_TIMEOUT_SECONDS);
            }
        } catch (Exception ignore) {
            // 配置不是数字时使用默认值
        }
        return seconds * 1000;
    }

    private static String abbreviate(String body) {
        String text = body.replaceAll("\\s+", " ").trim();
        return text.length() <= ERROR_BODY_LIMIT ? text : text.substring(0, ERROR_BODY_LIMIT) + "...";
    }

    /**
     * 解析推送地址列表（兼容 JSON 数组、逗号/换行分隔、单 URL 三种格式）
     */
    List<String> resolveUrls() {
        // 优先读 pushUrls 字段（多地址）
        String pushUrls = platform.getConfigStr("pushUrls");
        if (StringUtils.isNotEmpty(pushUrls)) {
            pushUrls = pushUrls.trim();
            // JSON 数组格式
            if (pushUrls.startsWith("[")) {
                try {
                    List<String> parsed = JSON.parseArray(pushUrls, String.class);
                    List<String> list = new ArrayList<>();
                    for (String p : parsed) {
                        if (p != null && !p.trim().isEmpty()) {
                            list.add(p.trim());
                        }
                    }
                    return list;
                } catch (Exception ignore) {
                    // 不是合法 JSON 数组，按分隔字符串处理
                }
            }
            // 换行、逗号或分号分隔
            String[] parts = pushUrls.split("[,;\\r\\n]+");
            List<String> list = new ArrayList<>();
            for (String p : parts) {
                String t = p.trim();
                if (!t.isEmpty()) {
                    list.add(t);
                }
            }
            return list;
        }
        // 兼容旧配置 pushUrl（单地址）
        String pushUrl = platform.getConfigStr("pushUrl");
        return StringUtils.isNotEmpty(pushUrl) ? Collections.singletonList(pushUrl.trim()) : Collections.emptyList();
    }
}
