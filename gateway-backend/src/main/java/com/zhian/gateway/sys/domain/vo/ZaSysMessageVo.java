package com.zhian.gateway.sys.domain.vo;

import com.baomidou.mybatisplus.annotation.TableField;
import com.zhian.gateway.common.annotation.Excel;
import com.zhian.gateway.sys.domain.ZaSysMessage;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 接入消息的展示对象。设备编码、平台和摘要从设备表或信封解析，不落在消息表上。
 */
@ApiModel(value = "ZaSysMessageVo", description = "接入消息展示")
@Data
@EqualsAndHashCode(callSuper = true)
public class ZaSysMessageVo extends ZaSysMessage
{
    private static final long serialVersionUID = 1L;

    @TableField(exist = false)
    @Excel(name = "平台")
    @ApiModelProperty("平台")
    private String pfCode;

    @TableField(exist = false)
    @Excel(name = "编号")
    @ApiModelProperty("设备编码")
    private String deviceCode;

    @TableField(exist = false)
    @Excel(name = "设备名称")
    @ApiModelProperty("设备名称")
    private String deviceName;

    @TableField(exist = false)
    @Excel(name = "设备类型")
    @ApiModelProperty("设备类别")
    private String deviceType;

    @TableField(exist = false)
    @ApiModelProperty(hidden = true)
    private String messageId;

    @TableField(exist = false)
    @Excel(name = "摘要")
    @ApiModelProperty(hidden = true)
    private String summary;
}
