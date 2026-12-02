package com.zhian.gateway.core.message.sync.sender;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HTTP 推送通道：用本机临时 HTTP 服务验证“上级真的收下了才算成功”。
 */
class UrlMessageSenderTest {

    private static HttpServer server;
    private static String base;
    private static final List<String> received = new CopyOnWriteArrayList<>();
    private static final List<String> contentTypes = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/ok", exchange -> {
            received.add(readBody(exchange));
            contentTypes.add(exchange.getRequestHeaders().getFirst("Content-Type"));
            respond(exchange, 200, "{\"code\":0}");
        });
        server.createContext("/fail", exchange -> {
            readBody(exchange);
            respond(exchange, 500, "upstream exploded");
        });
        server.createContext("/slow", exchange -> {
            readBody(exchange);
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200, "late");
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static UrlMessageSender sender(String configJson) {
        ZaSysPlatform platform = new ZaSysPlatform();
        platform.setConfig(configJson);
        return new UrlMessageSender(platform);
    }

    @Test
    void successRequires2xxAndSendsJsonBody() {
        received.clear();
        contentTypes.clear();
        UrlMessageSender sender = sender("{\"pushUrl\":\"" + base + "/ok\"}");

        assertDoesNotThrow(() -> sender.send("{\"id\":\"1\",\"type\":\"alarm\",\"name\":\"火警\"}"));

        assertEquals(1, received.size());
        assertEquals("{\"id\":\"1\",\"type\":\"alarm\",\"name\":\"火警\"}", received.get(0));
        assertTrue(contentTypes.get(0).startsWith("application/json"));
    }

    @Test
    void http500IsAFailureNotASuccess() {
        UrlMessageSender sender = sender("{\"pushUrl\":\"" + base + "/fail\"}");

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> sender.send("{}"));

        assertTrue(error.getMessage().contains("HTTP 500"), error.getMessage());
        assertTrue(error.getMessage().contains("upstream exploded"), error.getMessage());
    }

    @Test
    void slowUpstreamTimesOutInsteadOfBlockingForever() {
        UrlMessageSender sender = sender("{\"pushUrl\":\"" + base + "/slow\",\"timeout\":1}");

        long start = System.currentTimeMillis();
        assertThrows(IllegalStateException.class, () -> sender.send("{}"));
        long cost = System.currentTimeMillis() - start;

        assertTrue(cost < 2800, "应在超时时间附近返回，实际耗时 " + cost + "ms");
    }

    @Test
    void anyFailedAddressFailsThePushAndNamesIt() {
        received.clear();
        UrlMessageSender sender = sender("{\"pushUrls\":\"" + base + "/ok\\n" + base + "/fail\"}");

        IllegalStateException error = assertThrows(IllegalStateException.class, () -> sender.send("{\"id\":\"2\"}"));

        assertEquals(1, received.size(), "可用地址照常收到");
        assertTrue(error.getMessage().contains("/fail"));
        assertFalse(error.getMessage().contains("/ok ->"));
    }

    @Test
    void urlListAcceptsJsonArrayNewlineCommaAndSemicolon() {
        assertEquals(2, sender("{\"pushUrls\":\"[\\\"http://a\\\",\\\"http://b\\\"]\"}").resolveUrls().size());
        assertEquals(3, sender("{\"pushUrls\":\"http://a\\r\\nhttp://b;http://c\"}").resolveUrls().size());
        assertEquals(2, sender("{\"pushUrls\":\"http://a, http://b\"}").resolveUrls().size());
        assertTrue(sender("{}").resolveUrls().isEmpty());
        assertThrows(IllegalStateException.class, () -> sender("{}").send("{}"));
    }

    @Test
    void probeChecksReachabilityWithoutSendingData() throws Exception {
        received.clear();
        assertDoesNotThrow(() -> sender("{\"pushUrl\":\"" + base + "/ok\"}").probe());
        assertTrue(received.isEmpty(), "连接测试不应向上级发送业务数据");

        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        UrlMessageSender unreachable = sender("{\"pushUrl\":\"http://127.0.0.1:" + closedPort + "/x\"}");
        assertThrows(IllegalStateException.class, unreachable::probe);

        assertThrows(IllegalStateException.class, () -> sender("{\"pushUrl\":\"ftp://127.0.0.1/x\"}").probe());
        assertThrows(IllegalStateException.class, () -> sender("{}").probe());
    }
}
