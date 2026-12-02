package com.zhian.gateway.core.presence.bo;

import lombok.Builder;
import lombok.Data;

/**
 * 设备同步B0
 *
 * @author tongwenjin
 * @since 2024 /8/1
 */
@Data
@Builder
public class SyncDevice {

    Long id;

    /**
     * 设备编码.
     */
    String code;

    /**
     * 设备名称.
     */
    String name;

    /**
     * 设备网关.
     */
    String net;

    /**
     * 型号.
     */
    String model;

    /**
     * 类型编码.
     */
    String typeCode;

    /**
     * 所属插件编码.
     */
    String pfCode;

    /**
     * 是否无线.
     */
    String wireless;

    /**
     * IP.
     */
    String ip;

    /**
     * 是否在线（1在线，0离线）。0 表示设备主动上报离线，不会上报离线的设备不要传 0。
     */
    String online;

    /**
     * 设备通道
     */
    String channel;

    /**
     * 设备本身是否存在心跳。
     */
    String heartbeat;

    /**
     * 设备会不会主动上报离线。false 时忽略 online=0。
     */
    String reportOffline;

    /**
     * 心跳超时秒数。配合 heartbeat=true 使用，空则默认 1 小时。
     */
    Integer heartbeatTimeoutSec;

    /**
     * The Remark.
     */
    String remark;
}
