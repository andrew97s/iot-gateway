package com.zhian.gateway.sys.controller;

import com.zhian.gateway.common.core.controller.BaseController;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.core.message.sync.MessageDeliveryService;
import com.zhian.gateway.core.message.bo.GatewayIdentity;
import com.zhian.gateway.system.domain.SysConfig;
import com.zhian.gateway.system.service.ISysConfigService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 网关核心参数配置
 *
 * 统一管理网关级参数（存储于 sys_config），供「系统配置-核心参数」页读写。
 * 仅允许操作 {@link #DEFAULTS} 中声明的键，避免任意配置写入。
 */
@Api("网关核心参数")
@RestController
@RequestMapping("/sys/setting")
public class ZaSettingController extends BaseController {

    /** 允许管理的参数键及默认值 */
    private static final Map<String, String[]> DEFAULTS = new LinkedHashMap<>();

    static {
        // key -> {默认值, 配置名称}
        DEFAULTS.put("gateway.name",              new String[]{"物联网关", "网关名称"});
        DEFAULTS.put("gateway.code",              new String[]{"GW-0001", "网关编码（同步上级平台时的网关标识）"});
        DEFAULTS.put("data_preserved_day_count",  new String[]{"30", "接入消息、推送记录和插件日志的保留天数"});
        DEFAULTS.put("gateway.offline.threshold", new String[]{"300", "设备离线判定阈值（秒）"});
        DEFAULTS.put("gateway.temp.dir",          new String[]{"", "临时文件目录（留空则使用上传目录/temp）"});
        DEFAULTS.put("gateway.temp.retain.hours", new String[]{"24", "临时文件保留时长（小时）"});
        DEFAULTS.put("gateway.plugin.autorestart", new String[]{"true", "插件异常自动重启"});
        DEFAULTS.put("gateway.plugin.health.interval.seconds", new String[]{"10", "插件健康巡检间隔（秒）"});
        DEFAULTS.put("gateway.plugin.health.timeout.seconds", new String[]{"3", "插件单次健康检查超时（秒）"});
        DEFAULTS.put("gateway.plugin.health.failure.threshold", new String[]{"3", "插件异常连续失败阈值"});
        DEFAULTS.put("gateway.plugin.health.recovery.threshold", new String[]{"2", "插件恢复连续成功阈值"});
        DEFAULTS.put("gateway.plugin.restart.maxAttempts", new String[]{"3", "插件单次异常最大自动重启次数"});
        DEFAULTS.put("gateway.device.autosync",   new String[]{"false", "新设备自动同步上级平台"});
        DEFAULTS.put(MessageDeliveryService.KEY_RETRY_ENABLED, new String[]{"true", "推送失败自动重试"});
        DEFAULTS.put(MessageDeliveryService.KEY_RETRY_MAX, new String[]{
                String.valueOf(MessageDeliveryService.DEFAULT_RETRY_MAX), "推送失败最大自动重试次数"});
    }

    @Autowired
    private ISysConfigService configService;

    @ApiOperation("查询核心参数")
    @GetMapping("/params")
    public R getParams() {
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, String[]> e : DEFAULTS.entrySet()) {
            String value = configService.selectConfigByKey(e.getKey());
            result.put(e.getKey(), StringUtils.isEmpty(value) ? e.getValue()[0] : value);
        }
        return success(result);
    }

    @ApiOperation("保存核心参数")
    @PreAuthorize("@ss.hasPermi('system:config:edit')")
    @PutMapping("/params")
    public R saveParams(@RequestBody Map<String, String> params) {
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (!DEFAULTS.containsKey(e.getKey()) || e.getValue() == null) {
                continue;
            }
            upsert(e.getKey(), e.getValue(), DEFAULTS.get(e.getKey())[1]);
        }
        // 网关编码写在每条统一消息里，保存后立即生效
        GatewayIdentity.refresh();
        return success();
    }

    private void upsert(String key, String value, String name) {
        SysConfig query = new SysConfig();
        query.setConfigKey(key);
        List<SysConfig> exists = configService.selectConfigList(query);
        if (exists != null && !exists.isEmpty()) {
            SysConfig config = exists.get(0);
            config.setConfigValue(value);
            config.setUpdateBy(getUsername());
            configService.updateConfig(config);
        } else {
            SysConfig config = new SysConfig();
            config.setConfigName(name);
            config.setConfigKey(key);
            config.setConfigValue(value);
            config.setConfigType("N");
            config.setCreateBy(getUsername());
            configService.insertConfig(config);
        }
    }
}
