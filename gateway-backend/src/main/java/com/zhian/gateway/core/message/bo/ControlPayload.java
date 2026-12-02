package com.zhian.gateway.core.message.bo;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 反控负载：一次反控指令及其执行结果。
 *
 * @author tongwenjin
 * @since 2026/7/30
 */

@Data
@EqualsAndHashCode(callSuper = false)
public class ControlPayload extends MessagePayload {

    public static final String RESULT_SUCCESS = "success";
    public static final String RESULT_FAILED = "failed";

    /**
     * 指令ID：调用方传入的 eventId，未传时由网关生成；用于把指令与执行结果对应起来
     */
    private String commandId;

    /**
     * 反控指令
     */
    private String cmd;

    /**
     * 指令参数
     */
    private String params;

    /**
     * 执行结果：success / failed
     */
    private String result;

    /**
     * 执行结果码（插件返回的 code）
     */
    private Integer code;

    /**
     * 执行结果说明，失败时为失败原因
     */
    private String msg;

    /**
     * 执行返回的数据（如取流地址、查询结果）
     */
    private Object data;

    /**
     * 执行完成时间
     */
    private long timestamp;
}
