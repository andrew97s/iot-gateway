package com.zhian.gateway.third.vo;

import com.zhian.gateway.sys.domain.ZaSysDevice;
import lombok.Data;

/**
 * 反向控制参数
 */
@Data
public class ControlVo {
    /** 事件 */
    private String eventId;

    private Long deviceId;

    private String code;

    private String net;

    /** 指令 */
    private String command;

    /** 值 */
    private String value;

    private ZaSysDevice device;
}
