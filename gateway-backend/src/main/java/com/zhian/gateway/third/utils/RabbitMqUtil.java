package com.zhian.gateway.third.utils;

import com.rabbitmq.client.AlreadyClosedException;
import com.rabbitmq.client.BuiltinExchangeType;
import com.rabbitmq.client.CancelCallback;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.DeliverCallback;
import com.rabbitmq.client.Recoverable;
import com.rabbitmq.client.RecoveryListener;
import com.rabbitmq.client.ShutdownListener;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * RabbitMQ连接工具
 */
@Slf4j
public class RabbitMqUtil {

    public static final int DEFAULT_PORT = 5672;
    public static final int DEFAULT_PREFETCH = 50;

    /**
     * 连接池，key = ip|port|vhost|username。
     * 同一地址的连接在推送通道、连接测试和插件订阅之间共用，按引用计数关闭：
     * 谁借走谁归还，最后一个归还的才真正断开，避免测试或停用一个通道时把别人的连接关掉。
     */
    private static final Map<String, Connection> CONN_MAP = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> CONN_REFS = new ConcurrentHashMap<>();
    /** 同一地址的借出与归还串行执行，避免并发建出两条连接 */
    private static final Map<String, Object> CONN_LOCKS = new ConcurrentHashMap<>();
    private static volatile Exception exception;

    private static Object lock(String key) {
        return CONN_LOCKS.computeIfAbsent(key, k -> new Object());
    }

    public static Exception getException() {
        return exception;
    }

    /**
     * 测试环境强制使用 test vhost，避免和 dev/prod 抢同一队列。
     */
    public static String resolveVhost(String configuredVhost, String[] activeProfiles) {
        if (activeProfiles != null) {
            for (String profile : activeProfiles) {
                if ("test".equals(profile)) {
                    return "test";
                }
            }
        }
        return (configuredVhost == null || configuredVhost.isEmpty()) ? "/" : configuredVhost;
    }

    public static String connectionKey(String ip, Integer port, String vhost, String username) {
        int actualPort = port == null ? DEFAULT_PORT : port;
        String actualVhost = (vhost == null || vhost.isEmpty()) ? "/" : vhost;
        String actualUser = username == null ? "" : username;
        return ip + "|" + actualPort + "|" + actualVhost + "|" + actualUser;
    }

    public static Connection getConnection(String ip, Integer port, String vhost, String username, String password) {
        String key = connectionKey(ip, port, vhost, username);
        synchronized (lock(key)) {
            Connection cached = CONN_MAP.get(key);
            if (cached != null && cached.isOpen()) {
                // 复用已有连接，同时记一次占用
                CONN_REFS.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
                return cached;
            }
            if (cached != null) {
                CONN_MAP.remove(key, cached);
                closeQuietly(cached);
            }

            int actualPort = port == null ? DEFAULT_PORT : port;
            String actualVhost = (vhost == null || vhost.isEmpty()) ? "/" : vhost;
            log.info("创建rabbitmq连接: {}:{}@{}", ip, actualPort, actualVhost);
            Connection connection;
            try {
                ConnectionFactory factory = new ConnectionFactory();
                factory.setHost(ip);
                factory.setPort(actualPort);
                factory.setVirtualHost(actualVhost);
                factory.setUsername(username);
                factory.setPassword(password);
                factory.setAutomaticRecoveryEnabled(true);
                factory.setTopologyRecoveryEnabled(true);
                factory.setNetworkRecoveryInterval(5000);
                factory.setRequestedHeartbeat(30);
                factory.setConnectionTimeout(10_000);
                factory.setHandshakeTimeout(10_000);

                connection = factory.newConnection();
                if (connection instanceof Recoverable) {
                    ((Recoverable) connection).addRecoveryListener(new RecoveryListener() {
                        @Override
                        public void handleRecovery(Recoverable recoverable) {
                            log.info("RabbitMQ 连接已恢复: {}", key);
                        }

                        @Override
                        public void handleRecoveryStarted(Recoverable recoverable) {
                            log.warn("RabbitMQ 开始恢复连接: {}", key);
                        }
                    });
                }
            } catch (Exception e) {
                exception = e;
                log.error("创建MQ连接失败：{}", e.getMessage(), e);
                return null;
            }
            Connection previous = CONN_MAP.put(key, connection);
            if (previous != null && previous != connection) {
                closeQuietly(previous);
            }
            // 新连接只属于本次借用者，旧连接上残留的计数作废
            CONN_REFS.put(key, new AtomicInteger(1));
            return connection;
        }
    }

    /**
     * 创建独立 channel 并订阅队列。绑定失败时关闭该 channel 并返回 null。
     */
    public static Channel consume(Connection connection, String exchange, String queue, String key,
                                  DeliverCallback deliverCallback, CancelCallback cancelCallback,
                                  ShutdownListener shutdownListener) {
        return consume(connection, exchange, queue, key, deliverCallback, cancelCallback, shutdownListener, DEFAULT_PREFETCH);
    }

    public static Channel consume(Connection connection, String exchange, String queue, String key,
                                  DeliverCallback deliverCallback, CancelCallback cancelCallback,
                                  ShutdownListener shutdownListener, int prefetch) {
        log.info("创建rabbitmq消费者 @{}, exchange : {}, queue : {}, key：{}", connection.getAddress(), exchange, queue, key);
        Channel channel = null;
        try {
            channel = connection.createChannel();
            if (shutdownListener != null) {
                channel.addShutdownListener(shutdownListener);
            }
            if (!consume(channel, exchange, queue, key, deliverCallback, cancelCallback, prefetch)) {
                closeQuietly(channel);
                return null;
            }
            return channel;
        } catch (Exception e) {
            exception = e;
            log.error("消费MQ - {}连接失败：{}", queue, e.getMessage(), e);
            closeQuietly(channel);
            return null;
        }
    }

    public static boolean consume(Channel channel, String exchange, String queue, String key,
                                  DeliverCallback deliverCallback, CancelCallback cancelCallback) {
        return consume(channel, exchange, queue, key, deliverCallback, cancelCallback, DEFAULT_PREFETCH);
    }

    /**
     * 在已有 channel 上声明并订阅。成功返回 true。
     */
    public static boolean consume(Channel channel, String exchange, String queue, String key,
                                  DeliverCallback deliverCallback, CancelCallback cancelCallback, int prefetch) {
        log.info("rabbitmq订阅消费者 @{}, exchange: {}, queue : {}, key：{}", channel.getConnection().getAddress(), exchange, queue, key);
        try {
            channel.basicQos(prefetch);
            channel.exchangeDeclare(exchange, BuiltinExchangeType.FANOUT, true, false, null);
            channel.queueDeclare(queue, true, false, false, null);
            channel.queueBind(queue, exchange, key == null ? "" : key);
            channel.basicConsume(queue, false, deliverCallback, cancelCallback);
            return true;
        } catch (Exception e) {
            exception = e;
            log.error("消费MQ - {}连接失败：{}", queue, e.getMessage(), e);
            return false;
        }
    }

    public static Channel produce(Connection connection, String exchange, String queue, String key,
                                  Map<String, Object> args, ShutdownListener shutdownListener) {
        log.info("创建rabbitmq生产者 @{}: {} : {} ：{}", connection.getAddress(), exchange, queue, key);
        try {
            Channel channel = connection.createChannel();
            channel.exchangeDeclare(exchange, "fanout", true, false, args);
            channel.queueDeclare(queue, true, false, false, null);
            channel.queueBind(queue, exchange, key == null ? "" : key);
            if (shutdownListener != null) {
                channel.addShutdownListener(shutdownListener);
            }
            return channel;
        } catch (Exception e) {
            exception = e;
            log.error("生产MQ - {}连接失败：{}", queue, e.getMessage(), e);
            return null;
        }
    }

    public static void ack(Channel channel, long deliveryTag) {
        if (channel == null || !channel.isOpen()) {
            log.warn("ack skipped, channel closed, tag={}", deliveryTag);
            return;
        }
        try {
            channel.basicAck(deliveryTag, false);
        } catch (AlreadyClosedException | IOException e) {
            log.warn("ack failed tag={}: {}", deliveryTag, e.getMessage());
        }
    }

    public static void nack(Channel channel, long deliveryTag, boolean requeue) {
        if (channel == null || !channel.isOpen()) {
            log.warn("nack skipped, channel closed, tag={}, requeue={}", deliveryTag, requeue);
            return;
        }
        try {
            channel.basicNack(deliveryTag, false, requeue);
        } catch (AlreadyClosedException | IOException e) {
            log.warn("nack failed tag={}: {}", deliveryTag, e.getMessage());
        }
    }

    public static boolean close(String ip, Integer port, String vhost, String username) {
        return closeByKey(connectionKey(ip, port, vhost, username));
    }

    /**
     * 按 IP 关闭该地址下全部连接（兼容旧调用）。
     */
    public static boolean close(String ip) {
        boolean closed = false;
        for (String key : CONN_MAP.keySet()) {
            if (key.equals(ip) || key.startsWith(ip + "|")) {
                // 按地址关闭是强制清理，不管还有谁在用
                closeByKey(key, true);
                closed = true;
            }
        }
        return closed;
    }

    /**
     * 归还一次连接占用；仍有其他使用者时保持连接，最后一个归还者才真正断开。
     */
    public static boolean closeByKey(String key) {
        return closeByKey(key, false);
    }

    private static boolean closeByKey(String key, boolean force) {
        if (key == null) {
            return true;
        }
        synchronized (lock(key)) {
            if (!force) {
                AtomicInteger refs = CONN_REFS.get(key);
                if (refs != null && refs.decrementAndGet() > 0) {
                    return true;
                }
            }
            CONN_REFS.remove(key);
            Connection connection = CONN_MAP.remove(key);
            if (connection != null) {
                log.info("关闭RabbitMQ连接 {}", key);
                closeQuietly(connection);
            }
            return true;
        }
    }

    /** 测试用：把一条现成的连接登记为已被占用一次 */
    static void retain(String key, Connection connection) {
        synchronized (lock(key)) {
            CONN_MAP.put(key, connection);
            CONN_REFS.put(key, new AtomicInteger(1));
        }
    }

    /** 测试用：当前占用次数，未登记返回 0 */
    static int usages(String key) {
        AtomicInteger refs = CONN_REFS.get(key);
        return refs == null ? 0 : refs.get();
    }

    public static void closeQuietly(Channel channel) {
        if (channel == null) {
            return;
        }
        try {
            if (channel.isOpen()) {
                channel.close();
            }
        } catch (AlreadyClosedException ignored) {
            // already gone
        } catch (IOException | TimeoutException e) {
            log.warn("关闭RabbitMQ channel失败: {}", e.getMessage());
        }
    }

    private static void closeQuietly(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            if (connection.isOpen()) {
                connection.close();
            }
        } catch (AlreadyClosedException ignored) {
            // already gone
        } catch (IOException e) {
            log.warn("关闭RabbitMQ连接失败: {}", e.getMessage());
        }
    }
}