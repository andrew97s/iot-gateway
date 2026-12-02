package com.zhian.gateway.core.message.sync.sender;

import com.zhian.gateway.sys.domain.ZaSysPlatform;

/**
 * 消息推送服务
 *
 * @author tongwenjin
 * @since 2024 /8/13
 */
public interface MessageSender {

    /**
     * start
     *
     * @param platform the za sys platform
     * @return the boolean
     */
    boolean start(ZaSysPlatform platform);

    /**
     * stop
     *
     * @return the boolean
     */
    boolean stop();

    /**
     * 探活
     *
     * @return boolean
     */
    boolean isAlive();

    /**
     * 发送一条统一消息。发送失败必须抛出异常，调用方据此记录失败并安排重试；
     * 正常返回即表示上级通道已接收。
     *
     * @param message the message
     */
    void send(String message);

    /**
     * 连接测试：确认通道当前可用，不可用时抛出带原因的异常。不应发送业务数据。
     */
    default void probe() throws Exception {
        if (!isAlive()) {
            throw new IllegalStateException("通道未连接");
        }
    }
}
