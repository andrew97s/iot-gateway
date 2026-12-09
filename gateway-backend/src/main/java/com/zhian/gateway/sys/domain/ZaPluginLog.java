package com.zhian.gateway.sys.domain;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.zhian.gateway.common.core.domain.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 插件运行日志 za_plugin_log。
 * type：1 启动，2 停止，3 配置更新，4 运行异常。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("za_plugin_log")
public class ZaPluginLog extends BaseEntity {

    /** 插件启动 */
    public static final int TYPE_START = 1;
    /** 插件停止 */
    public static final int TYPE_STOP = 2;
    /** 配置更新 */
    public static final int TYPE_CONFIG = 3;
    /** 运行异常 */
    public static final int TYPE_ERROR = 4;

    private Long pluginId;

    /** 表字段为 char */
    private String type;

    private String title;

    private String content;

    /** 查询用：插件编码（非表字段） */
    @TableField(exist = false)
    private String pluginCode;
}
