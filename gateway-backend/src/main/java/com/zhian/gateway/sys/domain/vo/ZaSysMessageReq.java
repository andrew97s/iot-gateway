package com.zhian.gateway.sys.domain.vo;

import com.zhian.gateway.common.core.domain.BaseEntity;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 接入消息列表的查询条件。平台、设备编码不是消息表的列，只用来关联过滤。
 */
@ApiModel(value = "ZaSysMessageReq", description = "接入消息查询")
@Data
@EqualsAndHashCode(callSuper = true)
public class ZaSysMessageReq extends BaseEntity
{
    private static final long serialVersionUID = 1L;

    @ApiModelProperty("平台编码")
    private String pfCode;

    @ApiModelProperty("设备主键")
    private Long deviceId;

    @ApiModelProperty("设备编码")
    private String deviceCode;

    @ApiModelProperty("消息类型，如 alarm、device_add")
    private String type;

    @ApiModelProperty("推送状态：1成功 2失败")
    private Integer sendStatus;
}
