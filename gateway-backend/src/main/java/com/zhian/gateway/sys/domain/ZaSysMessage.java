package com.zhian.gateway.sys.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.zhian.gateway.common.annotation.Excel;
import com.zhian.gateway.core.message.constants.MessageConstants;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * 接入消息 za_sys_message。只放表字段：设备只记主键，平台和设备编码查询时再关联。
 *
 * @author yepanpan
 * @date 2024-07-10
 */
@ApiModel(value = "ZaSysMessage", description = "接入消息")
@Data
@TableName("za_sys_message")
public class ZaSysMessage implements Serializable
{
    private static final long serialVersionUID = 1L;

    public static final Integer SEND_STATUS_SENT = MessageConstants.SEND_SUCCESS;
    public static final Integer SEND_STATUS_FAILED = MessageConstants.SEND_FAILED;

    /** 自增长主键ID。写入时使用雪花 ID，兼容 SQLite，推送日志也能立刻引用 */
    @TableId(type = IdType.INPUT)
    @ApiModelProperty("主键")
    private Long id;

    /** 设备主键 */
    @Excel(name = "设备")
    @ApiModelProperty("设备")
    private Long deviceId;

    /** alarm、telemetry、business、control、device_add、device_upd、device_del、device_online、device_offline、event */
    @Excel(name = "类别")
    @ApiModelProperty("消息类型")
    private String type;

    /** 消息内容（接入插件的原始报文） */
    @Excel(name = "消息内容")
    @ApiModelProperty("消息内容(原始报文)")
    private String content;

    /** 转换后的统一消息 JSON */
    @ApiModelProperty("统一消息内容")
    private String unifiedContent;

    /** 推送状态：0 未推送，1 成功，2 失败，3 部分失败 */
    @Excel(name = "推送状态")
    @ApiModelProperty("推送状态：0未推送 1成功 2失败 3部分失败")
    private Integer sendStatus;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @Excel(name = "创建时间", width = 30, dateFormat = "yyyy-MM-dd HH:mm:ss")
    private Date createTime;

    /** 消息处理花费时间(ms) */
    private Long costTime;
}
