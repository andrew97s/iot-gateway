package com.zhian.gateway.core.message.sync.sender;

import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;

import static com.zhian.gateway.core.message.sync.consts.GatewayConstants.CACHE_QUEUE_NAME;

/**
 * redis实现缓存队列的消息发送器
 *
 * 配置：ip、port、db、password（可空，未设置密码的 Redis 不带认证）、queue（队列名，默认 GATEWAY_QUEUE）。
 *
 * @author tongwenjin
 * @since 2024-12-9
 */
@Slf4j
public class RedisMessageSender implements MessageSender {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private StatefulRedisConnection<String, String> connection;
    private RedisClient redisClient;
    private String queueName = CACHE_QUEUE_NAME;

    @Override
    public boolean start(ZaSysPlatform platform) {
        String host = platform.getConfigStr("ip", "127.0.0.1");
        String port = platform.getConfigStr("port", "6379");
        String password = platform.getConfigStr("password");
        String db = platform.getConfigStr("db", "6");
        queueName = platform.getConfigStr("queue", CACHE_QUEUE_NAME);

        RedisURI.Builder uri = RedisURI.builder()
                .withHost(host)
                .withPort(Integer.parseInt(port.trim()))
                .withDatabase(Integer.parseInt(db.trim()))
                .withTimeout(TIMEOUT);
        // 没配密码就不带认证；以前会默认带一个固定密码，连不上未设密码的 Redis
        if (StringUtils.isNotEmpty(password)) {
            uri.withPassword(password.toCharArray());
        }

        RedisClient client = RedisClient.create();
        try {
            connection = client.connect(uri.build());
            redisClient = client;
        } catch (RuntimeException e) {
            client.shutdown();
            throw e;
        }
        return true;
    }

    @Override
    public boolean stop() {
        if (connection != null) {
            try {
                connection.close();
            } catch (Exception e) {
                log.warn("关闭 Redis 连接失败: {}", e.getMessage());
            }
            connection = null;
        }
        if (redisClient != null) {
            redisClient.shutdown();
            redisClient = null;
        }
        return true;
    }

    @Override
    public boolean isAlive() {
        return connection != null && connection.isOpen();
    }

    @Override
    public void send(String message) {
        StatefulRedisConnection<String, String> conn = connection;
        if (conn == null) {
            throw new IllegalStateException("Redis 连接未建立");
        }
        Long queueLength = conn.sync().lpush(queueName, message);
        log.debug("message successfully send via redis queue {}(length:{})!", queueName, queueLength);
    }

    @Override
    public void probe() {
        StatefulRedisConnection<String, String> conn = connection;
        if (conn == null || !conn.isOpen()) {
            throw new IllegalStateException("Redis 连接未建立");
        }
        conn.sync().ping();
    }
}
