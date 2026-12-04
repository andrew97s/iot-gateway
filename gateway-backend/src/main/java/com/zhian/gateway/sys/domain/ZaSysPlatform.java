package com.zhian.gateway.sys.domain;

import cn.hutool.core.util.NumberUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSONObject;
import com.zhian.gateway.common.annotation.Excel;
import com.zhian.gateway.common.core.domain.BaseEntity;
import com.zhian.gateway.common.utils.StringUtils;
import io.swagger.annotations.ApiModel;
import io.swagger.annotations.ApiModelProperty;
import lombok.Data;

/**
 * 平台信息对象 za_sys_platform
 *
 * @author yepanpan
 * @date 2024 -04-11
 */
@ApiModel(value = "ZaSysPlatform", description = "平台信息")
@Data
public class ZaSysPlatform extends BaseEntity {
    /**
     * 自增长主键
     */
    @ApiModelProperty("${comment}")
    private Long id;

    /**
     * 名称
     */
    @Excel(name = "名称")
    @ApiModelProperty("名称")
    private String name;

    /**
     * 代码
     */
    @Excel(name = "代码")
    @ApiModelProperty("代码")
    private String code;

    /**
     * 协议版本
     */
    @ApiModelProperty("协议版本")
    private String version;

    /**
     * 对接厂商
     */
    @ApiModelProperty("对接厂商")
    private String vendor;

    /**
     * 对接协议
     */
    @ApiModelProperty("对接协议")
    private String protocol;

    /**
     * 插件能力，逗号分隔
     */
    @ApiModelProperty("插件能力")
    private String capabilities;

    /**
     * 配置参数 schema（JSON）
     */
    @ApiModelProperty("配置参数schema")
    private String configSchema;

    /**
     * 配置。连接地址、端口、接口地址都写在这里：ip、port、apis
     */
    @ApiModelProperty("配置")
    private String config;

    /**
     * 状态
     */
    @Excel(name = "状态", dictType = "sys_status")
    @ApiModelProperty("状态")
    private String status;

    /**
     * The Config object.
     */
    private JSONObject configObject;

    /**
     * Sets config.
     *
     * @param config the config
     */
    public void setConfig(String config) {
        this.config = config;
        if (StringUtils.isNotEmpty(config)) {
            configObject = JSONObject.parseObject(config);
        }
    }

    /**
     * Gets config str.
     *
     * @param key the key
     * @return the config str
     */
    public String getConfigStr(String key) {
        if (configObject == null) {
            return null;
        }

        return configObject.getString(key);
    }

    /**
     * Gets config str.
     *
     * @param key          the key
     * @param defaultValue the default value
     * @return the config str
     */
    public String getConfigStr(String key, String defaultValue) {
        if (configObject == null) {
            return defaultValue;
        }

        String value = configObject.getString(key);
        return StringUtils.isEmpty(value) ? defaultValue : value;
    }

    /**
     * Gets config int.
     *
     * @param key the key
     * @return the config int
     */
    public Integer getConfigInt(String key) {
        if (configObject == null) {
            return null;
        }

        return configObject.getInteger(key);
    }

    public Integer getConfigInt(String key , int defaultValue) {
        if (configObject == null) {
            return defaultValue;
        }

        return configObject.getInteger(key);
    }

    /**
     * Gets config boolean.
     *
     * @param key the key
     * @return the config boolean
     */
    public Boolean getConfigBoolean(String key) {
        if (configObject == null) {
            return null;
        }

        return configObject.getBoolean(key);
    }

    /** 连接地址，取自 config.ip */
    public String getIp() {
        return getConfigStr("ip");
    }

    /** 连接端口，取自 config.port */
    public Integer getPort() {
        return getConfigInt("port");
    }

    /** 接口地址，取自 config.apis */
    public String getApis() {
        return getConfigStr("apis");
    }
}
