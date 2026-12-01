package com.zhian.gateway.sys.controller;

import com.zhian.gateway.common.annotation.Log;
import com.zhian.gateway.common.core.controller.BaseController;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.enums.BusinessType;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.sys.service.SystemClockService;
import com.zhian.gateway.system.domain.SysConfig;
import com.zhian.gateway.system.service.ISysConfigService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 网关系统时间：查看当前时间、手动校时、NTP 自动校时。
 * 供「系统配置 - 网络 / IP 配置」里的时间区域使用。
 */
@Api("系统时间")
@RestController
@RequestMapping("/sys/time")
public class ZaSystemTimeController extends BaseController {

    static final String KEY_ENABLED = "gateway.ntp.enabled";
    static final String KEY_SERVER = "gateway.ntp.server";
    static final String DEFAULT_SERVER = "ntp.aliyun.com";

    @Autowired
    private SystemClockService clockService;

    @Autowired
    private ISysConfigService configService;

    @ApiOperation("查询系统时间")
    @GetMapping
    public R current() {
        Map<String, Object> data = new LinkedHashMap<>(clockService.now());
        data.put("ntpEnabled", "true".equalsIgnoreCase(configOr(KEY_ENABLED, "false")));
        data.put("ntpServer", configOr(KEY_SERVER, DEFAULT_SERVER));
        data.put("ntpSynchronized", clockService.ntpSynchronized());
        return success(data);
    }

    /**
     * 开启或关闭 NTP。请求体：enabled、server（开启时必填，主机名或 IPv4，最多 3 个）。
     * 先改操作系统，成功后再记入配置。
     */
    @ApiOperation("设置 NTP 自动校时")
    @PreAuthorize("@ss.hasPermi('system:config:edit')")
    @Log(title = "NTP校时", businessType = BusinessType.UPDATE)
    @PutMapping("/ntp")
    public R ntp(@RequestBody Map<String, Object> body) {
        boolean enabled = Boolean.TRUE.equals(body.get("enabled")) || "true".equalsIgnoreCase(String.valueOf(body.get("enabled")));
        String serverText = body.get("server") == null ? "" : String.valueOf(body.get("server")).trim();
        try {
            List<String> servers = enabled ? SystemClockService.parseServers(serverText) : null;
            String note = clockService.applyNtp(enabled, servers);
            String stored = enabled ? String.join(" ", servers) : serverText;
            upsert(KEY_ENABLED, String.valueOf(enabled), "NTP 自动校时");
            upsert(KEY_SERVER, stored, "NTP 服务器");
            R result = success(current().get("data"));
            if (note != null) {
                result.put("note", note);
            }
            return result;
        } catch (IllegalArgumentException | IllegalStateException e) {
            return error(e.getMessage());
        }
    }

    /**
     * 请求体二选一：timestamp（毫秒时间戳）或 datetime（yyyy-MM-dd HH:mm:ss，按网关时区）。
     */
    @ApiOperation("设置系统时间")
    @PreAuthorize("@ss.hasPermi('system:config:edit')")
    @Log(title = "系统时间", businessType = BusinessType.UPDATE)
    @PutMapping
    public R set(@RequestBody Map<String, Object> body) {
        try {
            long target = SystemClockService.resolveTarget(body.get("timestamp"), body.get("datetime"), ZoneId.systemDefault());
            String note = clockService.apply(target);
            R result = success(clockService.now());
            if (note != null) {
                result.put("note", note);
            }
            return result;
        } catch (IllegalArgumentException | IllegalStateException e) {
            return error(e.getMessage());
        }
    }

    private String configOr(String key, String fallback) {
        try {
            String value = configService.selectConfigByKey(key);
            return StringUtils.isEmpty(value) ? fallback : value;
        } catch (Exception e) {
            return fallback;
        }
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
