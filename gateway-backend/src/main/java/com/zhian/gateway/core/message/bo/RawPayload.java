package com.zhian.gateway.core.message.bo;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 原文负载：无法归入告警/监测/设备/反控的厂商事件，原样透传。
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class RawPayload extends MessagePayload {

    /**
     * 厂商事件类型
     */
    private String event;

    /**
     * 厂商原始报文
     */
    private String raw;
}
