package com.zhian.gateway.core.presence;

/**
 * 设备在线状态的输入信号。判断能不能据此改状态，由设备能力决定，不由信号本身决定。
 */
public enum PresenceSignal {

    /** 周期心跳。证明设备有心跳，并刷新计时。 */
    HEARTBEAT,

    /** 普通报文。证明当前可达，但不是周期心跳，不能据此做超时离线。 */
    COMMUNICATION,

    /** 设备主动上报在线。 */
    EXPLICIT_ONLINE,

    /** 设备主动上报离线。设备被标明“不会上报离线”时忽略。 */
    EXPLICIT_OFFLINE,

    /** 网关或连接断开。有线、无线都生效。 */
    LINK_DOWN,

    /** 巡检发现心跳超时。只有标明有心跳的设备才会离线。 */
    TIMEOUT,

    /** 插件已经按自己的时钟判定心跳丢失。不会把“无心跳”设备改成有心跳。 */
    HEARTBEAT_LOST,

    /** 人工置为在线。 */
    MANUAL_ONLINE,

    /** 人工置为离线。 */
    MANUAL_OFFLINE
}
