package com.zhian.gateway.core.message.bo;

import com.alibaba.fastjson2.annotation.JSONField;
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
    @JSONField(ordinal=1)
    private String id;

    /**
     * 消息类型，取值见 {@link com.zhian.gateway.consts.MessageConstants}：
     * alarm 告警、telemetry 监测数据、business 业务记录、device_add / device_upd / device_del 设备档案、
     * device_online / device_offline 设备状态、control 反控记录、event 未归类的原始事件
     */
    @JSONField(ordinal=2)
    private String type;

    /**
     * 网关编码 - 默认为系统自动生成不可修改
     */
    @JSONField(ordinal=3)
    private String gatewayCode;

    /**
     * 消息产生时间戳
     */
    @JSONField(ordinal=4)
    private long timestamp;

    /**
     * 版本号
     */
    @JSONField(ordinal=5)
    private String version = "1.0";

    /**
     * 设备信息
     */
    @JSONField(ordinal=6)
    private MessageDevice device;

    /**
     * 消息负载： 根据消息类型的不同, 消息的负载格式也不同
     */
    @JSONField(ordinal=7)
    private MessagePayload payload;
}
