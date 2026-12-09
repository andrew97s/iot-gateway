package com.zhian.gateway.core.plugin;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.zhian.gateway.common.exception.ServiceException;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.core.plugin.runtime.PluginRuntimeRegistry;
import com.zhian.gateway.core.plugin.runtime.PluginRuntimeSnapshot;
import com.zhian.gateway.core.plugin.runtime.PluginState;
import com.zhian.gateway.core.plugin.runtime.PluginHealthMonitor;
import com.zhian.gateway.core.plugin.vo.PluginLogStats;
import com.zhian.gateway.sys.domain.ZaPlugin;
import com.zhian.gateway.sys.domain.ZaPluginLog;
import com.zhian.gateway.sys.service.IZaPluginLogService;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import com.zhian.gateway.sys.service.IZaSysMessageService;
import com.zhian.gateway.sys.service.IZaPluginService;
import com.zhian.gateway.core.presence.bo.DeviceSyncInfo;
import com.zhian.gateway.third.common.BasePlatformHandler;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

/**
 * 接入插件：已注册 Handler 即类型，库里的 ZaPlugin 即实例。
 */
@Slf4j
@Service
public class PluginManager {
    @Autowired
    private IZaPluginService pluginService;
    @Autowired
    private IZaPluginLogService pluginLogService;
    @Autowired
    private IZaSysDeviceService deviceService;
    @Autowired
    private IZaSysMessageService messageService;
    @Autowired
    private PluginRuntimeRegistry runtimeRegistry;
    @Autowired
    private PluginHealthMonitor healthMonitor;

    /** 已注册、可创建实例的插件类型。已有实例时带上库里的名称和协议。 */
    public List<ZaPlugin> listTypes() {
        Map<String, ZaPlugin> saved = new HashMap<>();
        for (ZaPlugin row : pluginService.selectZaPluginList(new ZaPlugin())) {
            if (StringUtils.isNotEmpty(row.getCode())) {
                saved.put(row.getCode(), row);
            }
        }
        List<ZaPlugin> list = new ArrayList<>();
        for (String code : registeredCodes()) {
            ZaPlugin row = saved.get(code);
            ZaPlugin type = new ZaPlugin();
            type.setCode(code);
            type.setName(row != null && StringUtils.isNotEmpty(row.getName()) ? row.getName() : code + " 接入插件");
            if (row != null) {
                type.setVendor(row.getVendor());
                type.setProtocol(row.getProtocol());
                type.setVersion(row.getVersion());
            }
            list.add(type);
        }
        list.sort(Comparator.comparing(ZaPlugin::getName, Comparator.nullsLast(String::compareTo)));
        return list;
    }

    public List<PluginInstanceView> listInstances(String keyword, String state, String protocol) {
        List<ZaPlugin> all = pluginService.selectZaPluginList(new ZaPlugin());
        Map<String, Map<String, Object>> todayMap = indexByPf(messageService.countTodayByPlatform());
        List<PluginLogStats> logStats = pluginLogService.countTodayError();
        Map<String, Integer> logStatsMap = logStats.stream()
                .collect(Collectors.toMap(PluginLogStats::getCode, PluginLogStats::getErrorCount));
        Map<String, Map<String, Object>> deviceMap = indexDeviceStats();
        List<PluginInstanceView> views = all.stream()
                .map(p -> toView(p, todayMap, deviceMap,logStatsMap))
                .collect(Collectors.toList());
        Set<String> instantiatedTypes = all.stream()
                .map(PluginManager::resolvePluginId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        for (String code : registeredCodes()) {
            if (!instantiatedTypes.contains(code)) {
                views.add(toInstalledView(code));
            }
        }
        return views.stream()
                .filter(v -> matchKeyword(v, keyword))
                .filter(v -> StringUtils.isEmpty(state) || state.equals(v.getState()))
                .filter(v -> StringUtils.isEmpty(protocol) || protocol.equalsIgnoreCase(v.getProtocol()))
                .sorted(Comparator.comparing(PluginInstanceView::getName, Comparator.nullsLast(String::compareTo)))
                .collect(Collectors.toList());
    }

    public PluginInstanceView getInstance(String instanceId) {
        ZaPlugin plugin = requireInstance(instanceId);
        String code = plugin.getCode();
        Map<String, Map<String, Object>> todayMap = new HashMap<>();
        Map<String, Object> today = messageService.countTodayByPlatformCode(code);
        if (!today.isEmpty()) {
            todayMap.put(code, today);
        }
        Map<String, Map<String, Object>> deviceMap = new HashMap<>();
        Map<String, Object> device = deviceService.selectOnlineStatsByPlatform(code);
        if (!device.isEmpty()) {
            deviceMap.put(code, device);
        }
        Map<String, Integer> logStatsMap = new HashMap<>();
        logStatsMap.put(code, pluginLogService.countTodayErrorByPlugin(plugin.getId()));
        return toView(plugin, todayMap, deviceMap, logStatsMap);
    }

    /**
     * 从已注册类型创建实例。当前架构实例编码必须等于插件类型，一对一。
     * 写入字段与 za_plugin 一致：名称、编码、版本、厂商、协议、能力、配置 schema、配置、状态、备注。
     */
    public PluginInstanceView install(String pluginId, ZaPlugin incoming) {
        if (StringUtils.isEmpty(pluginId) || !registeredCodes().contains(pluginId)) {
            throw new ServiceException("未知插件类型: " + pluginId);
        }
        if (incoming == null) {
            incoming = new ZaPlugin();
        }
        String code = StringUtils.isNotEmpty(incoming.getCode()) ? incoming.getCode().trim() : pluginId;
        if (!pluginId.equals(code)) {
            throw new ServiceException("当前运行时要求实例编码与插件类型一致（" + pluginId + "），暂不支持多实例");
        }
        if (pluginService.selectZaPluginByCode(code) != null) {
            throw new ServiceException("插件实例已存在: " + code);
        }

        ZaPlugin plugin = new ZaPlugin();
        plugin.setCode(code);
        plugin.setName(StringUtils.isNotEmpty(incoming.getName()) ? incoming.getName().trim() : code + " 接入插件");
        plugin.setVersion(blankToNull(incoming.getVersion()));
        plugin.setVendor(blankToNull(incoming.getVendor()));
        plugin.setProtocol(blankToNull(incoming.getProtocol()));
        plugin.setCapabilities(blankToNull(incoming.getCapabilities()));
        plugin.setConfigSchema(normalizeJson(incoming.getConfigSchema(), false, "配置参数 schema"));
        plugin.setConfig(normalizeJson(incoming.getConfig(), true, "配置"));
        plugin.setRemark(incoming.getRemark());
        plugin.setStatus("0");
        pluginService.insertZaPlugin(plugin);

        pluginLogService.recordByCode(code, ZaPluginLog.TYPE_CONFIG,
                plugin.getName() + " 已安装",
                "pluginId=" + pluginId);
        runtimeRegistry.markStopped(code, "实例已创建，尚未启用");
        if ("1".equals(incoming.getStatus())) {
            return start(code);
        }
        return getInstance(code);
    }

    /** 配置必须是 JSON 对象；schema 必须是 JSON 数组。空白配置存 {}。 */
    private static String normalizeJson(String raw, boolean object, String label) {
        if (StringUtils.isEmpty(raw)) {
            return object ? "{}" : null;
        }
        String text = raw.trim();
        Object parsed;
        try {
            parsed = JSON.parse(text);
        } catch (Exception e) {
            throw new ServiceException(label + "不是合法 JSON");
        }
        if (object) {
            if (!(parsed instanceof JSONObject)) {
                throw new ServiceException(label + "必须是 JSON 对象");
            }
            return ((JSONObject) parsed).toJSONString();
        }
        if (!(parsed instanceof List)) {
            throw new ServiceException(label + "必须是 JSON 数组");
        }
        return JSON.toJSONString(parsed);
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        return text.isEmpty() ? null : text;
    }

    public PluginInstanceView updateConfig(String instanceId, Map<String, Object> body) {
        ZaPlugin plugin = requireInstance(instanceId);

        JSONObject config = plugin.getConfigObject() != null
                ? new JSONObject(plugin.getConfigObject())
                : new JSONObject();
        if (body != null) {
            putConfigValue(config, "ip", body.get("ip"));
            putConfigValue(config, "port", body.get("port"));
            putConfigValue(config, "apis", body.get("apis"));
            if (body.get("remark") != null) {
                plugin.setRemark(String.valueOf(body.get("remark")));
            }
            if (body.get("name") != null && StringUtils.isNotEmpty(String.valueOf(body.get("name")))) {
                plugin.setName(String.valueOf(body.get("name")));
            }
            Object cfg = body.get("config");
            if (cfg instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> map = (Map<String, Object>) cfg;
                for (Map.Entry<String, Object> e : map.entrySet()) {
                    if (e.getKey() != null && !e.getKey().startsWith("_")) {
                        config.put(e.getKey(), e.getValue());
                    }
                }
            }
        }
        validateRequired(ZaPlugin.parseSchema(plugin.getConfigSchema()), config);
        plugin.setConfig(config.toJSONString());

        boolean wasEnabled = "1".equals(plugin.getStatus());
        pluginService.updateZaPlugin(plugin);
        pluginLogService.recordByPluginId(
                plugin.getId(),
                ZaPluginLog.TYPE_CONFIG,
                " 配置已更新", JSON.toJSONString(config)
        );

        if (wasEnabled) {
            restartRuntime(plugin);
        }
        return getInstance(instanceId);
    }

    public PluginInstanceView start(String instanceId) {
        ZaPlugin plugin = requireInstance(instanceId);
        ensureRunnable(plugin);
        plugin.setStatus("1");
        pluginService.updateZaPlugin(plugin);
        boolean ok = ThirdApplicationRunner.start(plugin, ThirdApplicationRunner.START_REASON_MANUAL);
        if (!ok) {
            throw new ServiceException("插件启动失败，请查看运行日志");
        }
        return getInstance(instanceId);
    }

    public PluginInstanceView stop(String instanceId) {
        ZaPlugin plugin = requireInstance(instanceId);
        plugin.setStatus("0");
        pluginService.updateZaPlugin(plugin);
        if (!ThirdApplicationRunner.stop(plugin)) {
            throw new ServiceException("插件停止失败，请查看运行日志");
        }
        return getInstance(instanceId);
    }

    public PluginInstanceView restart(String instanceId) {
        ZaPlugin plugin = requireInstance(instanceId);
        ensureRunnable(plugin);
        plugin.setStatus("1");
        pluginService.updateZaPlugin(plugin);
        restartRuntime(plugin);
        return getInstance(instanceId);
    }

    public void uninstall(String instanceId) {
        ZaPlugin plugin = requireInstance(instanceId);
        if ("1".equals(plugin.getStatus())) {
            try {
                ThirdApplicationRunner.stop(plugin);
            } catch (Exception ignored) {
            }
        }
        pluginLogService.recordByPluginId(
                plugin.getId(), ZaPluginLog.TYPE_STOP, " 已卸载", "instanceId=" + instanceId);
        pluginService.deleteZaPluginById(plugin.getId());
        runtimeRegistry.remove(instanceId);
    }

    public Map<String, Object> testConnection(String instanceId) {
        ZaPlugin plugin = requireInstance(instanceId);
        Map<String, Object> result = new LinkedHashMap<>();
        String pluginId = resolvePluginId(plugin);
        BasePlatformHandler handler = ThirdApplicationRunner.getHandler(pluginId);
        result.put("instanceId", instanceId);
        result.put("registered", handler != null);
        if (handler == null) {
            result.put("success", false);
            result.put("message", "未注册对应处理器");
            return result;
        }
        PluginHealthResult health;
        if (!"1".equals(plugin.getStatus())) {
            ReentrantLock lock = runtimeRegistry.lifecycleLock(instanceId);
            lock.lock();
            try {
                boolean started = handler.start(plugin);
                health = started
                        ? healthMonitor.probeNow(pluginId)
                        : PluginHealthResult.unhealthy("临时启动失败");
                handler.stop();
                result.put("probed", true);
            } catch (Exception e) {
                result.put("success", false);
                result.put("message", "连接探测失败: " + e.getMessage());
                result.put("probed", true);
                return result;
            } finally {
                lock.unlock();
            }
        } else {
            health = healthMonitor.probeNow(pluginId);
        }
        result.put("success", health.isHealthy());
        result.put("alive", health.isHealthy());
        result.put("connectionInfo", handler.getConnectionInfo());
        result.put("message", health.getMessage());
        return result;
    }

    /** 页面主动拉取厂商设备档案，不在插件启动时执行。 */
    public DeviceSyncInfo syncDevices(String instanceId) {
        ZaPlugin plugin = requireInstance(instanceId);
        if (!"1".equals(plugin.getStatus())) {
            return DeviceSyncInfo.fail("插件未启动");
        }
        BasePlatformHandler handler = ThirdApplicationRunner.getHandler(resolvePluginId(plugin));
        if (handler == null) {
            return DeviceSyncInfo.fail("未注册对应处理器");
        }
        if (!handler.isAlive()) {
            return DeviceSyncInfo.fail("插件未运行");
        }
        DeviceSyncInfo info = handler.syncDevice();
        return info == null ? DeviceSyncInfo.fail("同步未返回结果") : info;
    }

    public Map<String, Object> summary() {
        List<PluginInstanceView> list = listInstances(null, null, null);
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("total", list.size());
        map.put("running", list.stream().filter(v -> "running".equals(v.getState())).count());
        map.put("stopped", list.stream().filter(v -> "stopped".equals(v.getState())).count());
        map.put("installed", list.stream().filter(v -> "installed".equals(v.getState())).count());
        map.put("abnormal", list.stream().filter(v -> "abnormal".equals(v.getState())).count());
        map.put("enabled", list.stream().filter(v -> "running".equals(v.getState()) || "abnormal".equals(v.getState())).count());
        return map;
    }

    public int getRestartCount(String instanceId) {
        PluginRuntimeSnapshot snapshot = runtimeRegistry.get(instanceId);
        return snapshot == null ? 0 : snapshot.getRestartCount();
    }

    public static String resolvePluginId(ZaPlugin plugin) {
        if (plugin == null) {
            return null;
        }
        if (plugin.getConfigObject() != null) {
            String type = plugin.getConfigObject().getString("_pluginType");
            if (StringUtils.isNotEmpty(type)) {
                return type;
            }
        }
        return plugin.getCode();
    }

    private List<String> registeredCodes() {
        List<String> codes = new ArrayList<>();
        for (String code : ThirdApplicationRunner.getRegisteredPlatforms()) {
            if (ThirdApplicationRunner.getHandler(code) != null) {
                codes.add(code);
            }
        }
        return codes;
    }

    private ZaPlugin requireInstance(String instanceId) {
        ZaPlugin plugin = pluginService.selectZaPluginByCode(instanceId);
        if (plugin == null) {
            throw new ServiceException("插件实例不存在: " + instanceId);
        }
        return plugin;
    }

    private void ensureRunnable(ZaPlugin plugin) {
        String type = resolvePluginId(plugin);
        if (ThirdApplicationRunner.getHandler(type) == null) {
            throw new ServiceException("插件类型未注册可运行模块: " + type);
        }
    }

    private PluginInstanceView toView(ZaPlugin plugin,
                                      Map<String, Map<String, Object>> todayMap,
                                      Map<String, Map<String, Object>> deviceMap,
                                      Map<String, Integer> logStatsMap
    ) {
        String pluginId = resolvePluginId(plugin);
        Map<String, Object> runtime = ThirdApplicationRunner.getPlatformStats(pluginId);
        Map<String, Object> today = todayMap.getOrDefault(plugin.getCode(), Collections.emptyMap());
        Map<String, Object> device = deviceMap.getOrDefault(plugin.getCode(), Collections.emptyMap());

        PluginInstanceView view = new PluginInstanceView();
        view.setId(plugin.getId());
        view.setInstanceId(plugin.getCode());
        view.setPluginId(pluginId);
        view.setName(plugin.getName());
        view.setIp(plugin.getIp());
        view.setPort(plugin.getPort());
        view.setApis(plugin.getApis());
        view.setRemark(plugin.getRemark());
        view.setStatus(plugin.getStatus());
        view.setConfig(plugin.getConfigObject() != null ? new LinkedHashMap<>(plugin.getConfigObject()) : new LinkedHashMap<>());
        view.setVendor(plugin.getVendor());
        view.setProtocol(plugin.getProtocol());
        view.setVersion(plugin.getVersion());
        view.setCapabilities(ZaPlugin.parseCapabilities(plugin.getCapabilities()));
        view.setConfigSchema(ZaPlugin.parseSchema(plugin.getConfigSchema()));

        PluginRuntimeSnapshot snapshot = runtimeRegistry.get(plugin.getCode());
        PluginState state;
        if (snapshot != null) {
            state = snapshot.getState();
        } else {
            state = "1".equals(plugin.getStatus()) ? PluginState.ABNORMAL : PluginState.STOPPED;
        }
        view.setAlive(state == PluginState.RUNNING);
        view.setConnectionInfo(runtime.get("connectionInfo") != null ? String.valueOf(runtime.get("connectionInfo")) : null);
        view.setMsgCount(toLong(runtime.get("msgCount")));
        view.setErrCount(toLong(runtime.get("errCount")));
        view.setLastStartTime((Date) runtime.get("lastStartTime"));
        view.setLastStopTime((Date) runtime.get("lastStopTime"));
        view.setDeviceCount(toLong(device.get("total")));
        view.setTodayMsgCount(toLong(today.get("total")));
        view.setTodayFailCount(toLong(today.get("failedCount")));
        Integer todayError = logStatsMap.get(plugin.getCode());
        view.setTodayErrorCount(todayError == null ? 0L : todayError.longValue());
        applyRuntime(view, snapshot, state);
        return view;
    }

    private PluginInstanceView toInstalledView(String code) {
        PluginInstanceView view = new PluginInstanceView();
        view.setPluginId(code);
        view.setName(code + " 接入插件");
        view.setState(PluginState.INSTALLED.getCode());
        view.setStatus("0");
        view.setAlive(false);
        view.setHealthReason("插件已注册，尚未创建实例");
        view.setConfig(new LinkedHashMap<>());
        return view;
    }

    private void applyRuntime(PluginInstanceView view, PluginRuntimeSnapshot snapshot, PluginState fallback) {
        view.setState((snapshot == null ? fallback : snapshot.getState()).getCode());
        if (snapshot == null) {
            view.setHealthReason(fallback == PluginState.STOPPED ? "实例未启用" : "等待运行时初始化");
            view.setRestartCount(0);
            view.setConsecutiveFailures(0);
            view.setConsecutiveSuccesses(0);
            return;
        }
        view.setHealthReason(snapshot.getHealthReason());
        view.setLastHealthCheckTime(snapshot.getLastHealthCheckTime());
        view.setLastStateChangeTime(snapshot.getLastStateChangeTime());
        view.setNextRestartTime(snapshot.getNextRestartTime());
        view.setRestartCount(snapshot.getRestartCount());
        view.setConsecutiveFailures(snapshot.getConsecutiveFailures());
        view.setConsecutiveSuccesses(snapshot.getConsecutiveSuccesses());
        view.setLastStartTime(snapshot.getLastStartTime());
        view.setLastStopTime(snapshot.getLastStopTime());
    }

    private void restartRuntime(ZaPlugin plugin) {
        try {
            ThirdApplicationRunner.stop(plugin);
            plugin.setStatus("1");
            boolean ok = ThirdApplicationRunner.start(plugin, ThirdApplicationRunner.START_REASON_MANUAL);
            if (!ok) {
                throw new ServiceException("插件重启失败，请查看运行日志");
            }
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceException("插件重启异常，请查看运行日志").setDetailMessage(e.getMessage());
        }
    }

    private boolean matchKeyword(PluginInstanceView view, String keyword) {
        if (StringUtils.isEmpty(keyword)) {
            return true;
        }
        String kw = keyword.toLowerCase();
        String blob = (view.getName() + " " + view.getVendor() + " " + view.getPluginId() + " " + view.getInstanceId() + " " + view.getProtocol()).toLowerCase();
        return blob.contains(kw);
    }

    /** 把地址、端口、接口地址写入 config；空值不覆盖已有配置 */
    private static void putConfigValue(JSONObject config, String key, Object value) {
        if (config == null || value == null) {
            return;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty() || "null".equalsIgnoreCase(text)) {
            return;
        }
        if ("port".equals(key)) {
            config.put(key, Integer.valueOf(text));
            return;
        }
        config.put(key, text);
    }

    private void validateRequired(List<Map<String, Object>> schema, JSONObject config) {
        if (schema == null) {
            return;
        }
        for (Map<String, Object> field : schema) {
            if (!Boolean.TRUE.equals(field.get("required"))) {
                continue;
            }
            Object code = field.get("code") != null ? field.get("code") : field.get("key");
            if (code == null) {
                continue;
            }
            String key = String.valueOf(code);
            Object val = config.get(key);
            if (val == null || String.valueOf(val).trim().isEmpty()) {
                throw new ServiceException("请填写: " + field.getOrDefault("name", key));
            }
        }
    }

    private Map<String, Map<String, Object>> indexByPf(List<Map<String, Object>> rows) {
        Map<String, Map<String, Object>> map = new HashMap<>();
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                Object pf = row.get("pfCode");
                if (pf != null) {
                    map.put(String.valueOf(pf), row);
                }
            }
        }
        return map;
    }

    private Map<String, Map<String, Object>> indexDeviceStats() {
        Map<String, Map<String, Object>> map = new HashMap<>();
        try {
            List<Map<String, Object>> rows = deviceService.selectOnlineStats();
            if (rows != null) {
                for (Map<String, Object> row : rows) {
                    Object pf = row.get("pfCode");
                    if (pf != null) {
                        map.put(String.valueOf(pf), row);
                    }
                }
            }
        } catch (Exception e) {
            log.debug("加载设备统计失败: {}", e.getMessage());
        }
        return map;
    }

    private long toLong(Object value) {
        if (value == null) {
            return 0L;
        }
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (Exception e) {
            return 0L;
        }
    }
}
