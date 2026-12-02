package com.zhian.gateway.core.message.bo;

import lombok.Data;

/**
 * 全息网关核心消息
 *
 * @author tongwenjin
 * @since 2026/7/20
 */

@Data
public class Message {

    /**
     * 消息全局唯一ID - 默认为雪花ID
     */
    private String id;

    /**
     * 消息类型，取值见 {@link com.zhian.gateway.consts.MessageConstants}：
     * alarm 告警、telemetry 监测数据、business 业务记录、device_add / device_upd / device_del 设备档案、
     * device_online / device_offline 设备状态、control 反控记录、event 未归类的原始事件
     */
    private String type;

    /**
     * 网关编码 - 默认为系统自动生成不可修改
     */
    private String gatewayCode;

    /**
     * 消息产生时间戳
     */
    private long timestamp;

    /**
     * 版本号
     */
    private String version = "1.0";

    /**
     * 设备信息
     */
    private MessageDevice device;

    /**
     * 消息负载： 根据消息类型的不同, 消息的负载格式也不同
     */
    private MessagePayload payload;
}
