package com.zhian.gateway.sys.domain;

import com.baomidou.mybatisplus.annotation.TableField;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.zhian.gateway.common.annotation.Excel;
import com.zhian.gateway.common.core.domain.BaseEntity;
import com.zhian.gateway.core.message.MessageCodes;
import com.zhian.gateway.core.message.MessageTypeHandler;
import com.zhian.gateway.core.message.SendStatusTypeHandler;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.util.Date;

/**
 * 接入消息对象 za_sys_message
 * 
 * @author yepanpan
 * @date 2024-07-10
 */
@ApiModel(value = "ZaSysMessage", description = "接入消息")
@Data
public class ZaSysMessage extends BaseEntity
{
    private static final long serialVersionUID = 1L;

    /** 自增长主键ID */
    @ApiModelProperty("${comment}")
    private Long id;

    /** 平台 */
    @Excel(name = "平台")
    @ApiModelProperty("平台")
    private String pfCode;

    /** 设备主键。设备编码不落库，查询时按主键关联设备表 */
    @Excel(name = "设备")
    @ApiModelProperty("设备")
    private Long deviceId;

    /** 设备编码（非表字段，列表按 device_id 关联带出） */
    @TableField(exist = false)
    @Excel(name = "编号")
    @ApiModelProperty("编号")
    private String deviceCode;

    /**
     * 类别编码，见 {@link MessageCodes}：
     * 1 设备新增 2 设备更新 3 设备删除 4 上线 5 离线 6 告警 7 监测 8 反控 9 业务 10 事件
     */
    @Excel(name = "类别")
    @ApiModelProperty("类别编码")
    @TableField(typeHandler = MessageTypeHandler.class)
    private Integer type;

    /** 消息内容（接入插件的原始报文） */
    @Excel(name = "消息内容")
    @ApiModelProperty("消息内容(原始报文)")
    private String content;

    /** 转换后的统一消息（JSON，多条时为JSON数组） */
    @ApiModelProperty("统一消息内容")
    private String unifiedContent;

    /** 推送状态：1 成功，2 失败，0或空 为待同步 */
    @Excel(name = "推送状态")
    @ApiModelProperty("推送状态：1成功 2失败")
    @TableField(typeHandler = SendStatusTypeHandler.class)
    private Integer sendStatus;

    /** 统一消息 messageId（非表字段，列表/详情展示用） */
    @ApiModelProperty(hidden = true)
    private String messageId;

    /** 消息摘要（非表字段） */
    @ApiModelProperty(hidden = true)
    private String summary;

    /** 上级同步成功数 / 总数（非表字段） */
    @ApiModelProperty(hidden = true)
    private Integer syncSuccess;
    @ApiModelProperty(hidden = true)
    private Integer syncTotal;
    @ApiModelProperty(hidden = true)
    private String syncLabel;

    private Long costTime;
}
