package com.zhian.gateway.sys.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.zhian.gateway.core.plugin.vo.PluginLogStats;
import com.zhian.gateway.sys.domain.ZaPluginLog;

import java.util.List;
import java.util.Map;

/**
 * 插件日志服务
 *
 * @author tongwenjin
 * @since 2026/5/12
 */
public interface IZaPluginLogService extends IService<ZaPluginLog> {

    /**
     * 按平台主键分页查询（需在调用前 {@code startPage()}）
     *
     * @param pluginId the plugin id
     * @return the list
     */
    List<ZaPluginLog> selectByPluginId(Long pluginId, String type, String keyword);

    /**
     * Record by code.
     *
     * @param pluginCode the plugin code
     * @param type       the type
     * @param title      the title
     * @param content    the content
     */
    void recordByCode(String pluginCode, int type, String title, String content);

    /**
     * Record by plugin id.
     *
     * @param pluginId the plugin id
     * @param type     the type
     * @param title    the title
     * @param content  the content
     */
    void recordByPluginId(Long pluginId, int type, String title, String content);

    /**
     * 运行异常。插件编码对不上实例时不落库。
     *
     * @param pluginCode the plugin code
     * @param title      the title
     * @param content    the content
     */
    void recordError(String pluginCode, String title, String content);

    /**
     * 清空某插件下全部运行日志
     *
     * @param pluginId the plugin id
     * @return the boolean
     */
    boolean clearByPluginId(Long pluginId);

    /**
     * Count today error map.
     *
     * @return the map
     */
    List<PluginLogStats> countTodayError();

    /**
     * 指定插件今日运行异常条数
     */
    int countTodayErrorByPlugin(Long pluginId);
}
