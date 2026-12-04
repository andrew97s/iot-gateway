package com.zhian.gateway.sys.domain.vo;

import com.baomidou.mybatisplus.annotation.TableField;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 设备列表展示。同步徽标取最近一条档案消息的 send_status，不是设备表的列。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class ZaSysDeviceVo extends ZaSysDevice
{
    private static final long serialVersionUID = 1L;

    @TableField(exist = false)
    @ApiModelProperty(hidden = true)
    private String syncLabel;

    /** 最近一次设备档案同步消息，供页面打开同步记录 */
    @TableField(exist = false)
    @ApiModelProperty(hidden = true)
    private Long syncMessageId;
}
