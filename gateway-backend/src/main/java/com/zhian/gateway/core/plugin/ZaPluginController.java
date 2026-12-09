package com.zhian.gateway.core.plugin;

import com.zhian.gateway.common.annotation.Log;
import com.zhian.gateway.common.exception.ServiceException;
import com.zhian.gateway.common.core.controller.BaseController;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.core.page.TableDataInfo;
import com.zhian.gateway.common.enums.BusinessType;
import com.zhian.gateway.sys.domain.ZaPluginLog;
import com.zhian.gateway.sys.domain.ZaPlugin;
import com.zhian.gateway.sys.domain.ZaPluginLog;
import com.zhian.gateway.sys.service.IZaPluginLogService;
import com.zhian.gateway.sys.service.IZaSysMessageService;
import com.zhian.gateway.sys.service.IZaPluginService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * 接入插件管理 API（对齐设计原型 /api/plugins）
 */
@Api("接入插件管理")
@RestController
@RequestMapping("/sys/plugin")
public class ZaPluginController extends BaseController {

    @Autowired
    private PluginManager pluginManager;
    @Autowired
    private IZaPluginService pluginService;
    @Autowired
    private IZaPluginLogService pluginLogService;
    @Autowired
    private IZaSysMessageService messageService;

    @ApiOperation("插件运行摘要")
    @PreAuthorize("@ss.hasPermi('sys:platform:list')")
    @GetMapping("/summary")
    public R summary() {
        return success(pluginManager.summary());
    }

    @ApiOperation("插件类型目录")
    @PreAuthorize("@ss.hasPermi('sys:platform:list')")
    @GetMapping("/types")
    public R types() {
        return success(pluginManager.listTypes());
    }

    @ApiOperation("插件下拉列表")
    @GetMapping("/select")
    public R select(ZaPlugin query) {
        return success(pluginService.selectZaPluginList(query));
    }

    @ApiOperation("插件实例列表")
    @PreAuthorize("@ss.hasPermi('sys:platform:list')")
    @GetMapping("/instances")
    public R instances(String keyword, String state, String protocol) {
        return success(pluginManager.listInstances(keyword, state, protocol));
    }

    @ApiOperation("插件实例详情")
    @PreAuthorize("@ss.hasPermi('sys:platform:query')")
    @GetMapping("/instances/{instanceId}")
    public R instanceDetail(@PathVariable String instanceId) {
        return success(pluginManager.getInstance(instanceId));
    }

    @ApiOperation("从类型创建插件实例")
    @PreAuthorize("@ss.hasPermi('sys:platform:add')")
    @Log(title = "安装插件实例", businessType = BusinessType.INSERT)
    @PostMapping("/instances")
    public R createInstance(@RequestBody Map<String, Object> body) {
        ZaPlugin plugin = new ZaPlugin();
        plugin.setCode(str(body.get("code")));
        plugin.setName(str(body.get("name")));
        plugin.setVersion(str(body.get("version")));
        plugin.setVendor(str(body.get("vendor")));
        plugin.setProtocol(str(body.get("protocol")));
        plugin.setCapabilities(str(body.get("capabilities")));
        plugin.setConfigSchema(text(body.get("configSchema")));
        plugin.setConfig(text(body.get("config")));
        plugin.setStatus(str(body.get("status")));
        plugin.setRemark(str(body.get("remark")));
        return success(pluginManager.install(str(body.get("pluginId")), plugin));
    }

    @ApiOperation("更新实例配置（热生效）")
    @PreAuthorize("@ss.hasPermi('sys:platform:edit')")
    @Log(title = "插件配置", businessType = BusinessType.UPDATE)
    @PutMapping("/instances/{instanceId}/config")
    public R updateConfig(@PathVariable String instanceId, @RequestBody Map<String, Object> body) {
        return success(pluginManager.updateConfig(instanceId, body));
    }

    @ApiOperation("启动插件实例")
    @PreAuthorize("@ss.hasPermi('sys:platform:edit')")
    @Log(title = "启动插件", businessType = BusinessType.UPDATE)
    @PostMapping("/instances/{instanceId}/start")
    public R start(@PathVariable String instanceId) {
        return success(pluginManager.start(instanceId));
    }

    @ApiOperation("停止插件实例")
    @PreAuthorize("@ss.hasPermi('sys:platform:edit')")
    @Log(title = "停止插件", businessType = BusinessType.UPDATE)
    @PostMapping("/instances/{instanceId}/stop")
    public R stop(@PathVariable String instanceId) {
        return success(pluginManager.stop(instanceId));
    }

    @ApiOperation("重启插件实例")
    @PreAuthorize("@ss.hasPermi('sys:platform:edit')")
    @Log(title = "重启插件", businessType = BusinessType.UPDATE)
    @PostMapping("/instances/{instanceId}/restart")
    public R restart(@PathVariable String instanceId) {
        return success(pluginManager.restart(instanceId));
    }

    @ApiOperation("卸载插件实例")
    @PreAuthorize("@ss.hasPermi('sys:platform:remove')")
    @Log(title = "卸载插件", businessType = BusinessType.DELETE)
    @DeleteMapping("/instances/{instanceId}")
    public R uninstall(@PathVariable String instanceId) {
        pluginManager.uninstall(instanceId);
        return success();
    }

    @ApiOperation("测试连接")
    @PreAuthorize("@ss.hasPermi('sys:platform:list')")
    @PostMapping("/instances/{instanceId}/test")
    public R test(@PathVariable String instanceId) {
        return success(pluginManager.testConnection(instanceId));
    }

    @ApiOperation("同步设备档案")
    @PreAuthorize("@ss.hasPermi('sys:platform:edit')")
    @Log(title = "同步设备", businessType = BusinessType.UPDATE)
    @PostMapping("/instances/{instanceId}/sync-device")
    public R syncDevice(@PathVariable String instanceId) {
        return success(pluginManager.syncDevices(instanceId));
    }

    @ApiOperation("实例消息统计")
    @PreAuthorize("@ss.hasPermi('sys:platform:list')")
    @GetMapping("/instances/{instanceId}/stats")
    public R stats(@PathVariable String instanceId) {
        ZaPlugin plugin = pluginService.selectZaPluginByCode(instanceId);
        if (plugin == null) {
            throw new ServiceException("插件实例不存在: " + instanceId);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        Map<String, Object> history = messageService.countByPlatformCode(instanceId);
        Map<String, Object> today = messageService.countTodayByPlatformCode(instanceId);
        data.put("total", toLong(history.get("total")));
        data.put("failedCount", toLong(history.get("failedCount")));
        data.put("todayTotal", toLong(today.get("total")));
        data.put("todayFailed", toLong(today.get("failedCount")));
        data.put("typeDist", messageService.countTodayByTypeAndPlatform(instanceId));
        data.put("hourlyTrend", messageService.selectHourlyTrendByPlatform(instanceId));
        data.put("runtime", ThirdApplicationRunner.getPlatformStats(PluginManager.resolvePluginId(plugin)));
        data.put("restartCount", pluginManager.getRestartCount(instanceId));
        return success(data);
    }

    @ApiOperation("实例运行日志")
    @PreAuthorize("@ss.hasPermi('sys:platform:list')")
    @GetMapping("/instances/{instanceId}/logs")
    public TableDataInfo logs(@PathVariable String instanceId,
                              @RequestParam(value = "type", required = false) String type,
                              @RequestParam(value = "keyword", required = false) String keyword) {
        ZaPlugin p = pluginService.selectZaPluginByCode(instanceId);
        if (p == null) {
            return getDataTable(Collections.emptyList());
        }
        startPage();
        List<ZaPluginLog> list = pluginLogService.selectByPluginId(p.getId(), type, keyword);
        return getDataTable(list);
    }

    @ApiOperation("清空实例运行日志")
    @PreAuthorize("@ss.hasPermi('sys:platform:edit')")
    @Log(title = "清空插件日志", businessType = BusinessType.DELETE)
    @DeleteMapping("/instances/{instanceId}/logs")
    public R clearLogs(@PathVariable String instanceId) {
        ZaPlugin p = pluginService.selectZaPluginByCode(instanceId);
        if (p == null) {
            return error("实例不存在");
        }
        return toAjax(pluginLogService.clearByPluginId(p.getId()));
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v).trim();
    }

    /** 配置和 schema 按原文保存，对象则先转成 JSON */
    private static String text(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof String) {
            String text = ((String) v).trim();
            return text.isEmpty() ? null : text;
        }
        return com.alibaba.fastjson2.JSON.toJSONString(v);
    }

    private static long toLong(Object v) {
        if (v == null) {
            return 0L;
        }
        if (v instanceof Number) {
            return ((Number) v).longValue();
        }
        try {
            return Long.parseLong(String.valueOf(v));
        } catch (Exception e) {
            return 0L;
        }
    }
}
