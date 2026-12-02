package com.zhian.gateway.core.message.bo;

import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Map;

/**
 * 业务记录：门禁通行、对讲通话、车辆通行等一次已完成的业务事实。
 * {@code code} 区分种类，具体字段放在 {@code data}。
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class BusinessPayload extends MessagePayload {

    /** 业务种类：door 门禁通行、call 对讲、gate 车辆通行、face 人脸识别 */
    private String code;

    /** 业务名称 */
    private String name;

    /** 抓拍图片，多个以逗号分隔 */
    private String picUrl;

    /** 业务发生时间 */
    private long timestamp;

    /** 种类相关字段 */
    private Map<String, Object> data;
}
