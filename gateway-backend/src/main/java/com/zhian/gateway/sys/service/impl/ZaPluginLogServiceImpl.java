package com.zhian.gateway.sys.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.zhian.gateway.common.utils.DateUtils;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.core.plugin.vo.PluginLogStats;
import com.zhian.gateway.sys.domain.ZaPluginLog;
import com.zhian.gateway.sys.domain.ZaPlugin;
import com.zhian.gateway.sys.mapper.ZaPluginLogMapper;
import com.zhian.gateway.sys.service.IZaPluginLogService;
import com.zhian.gateway.sys.service.IZaPluginService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 插件日志默认实现类
 *
 * @author tongwenjin
 * @since 2026/5/12
 */
@Service
@Slf4j
public class ZaPluginLogServiceImpl
        extends ServiceImpl<ZaPluginLogMapper, ZaPluginLog>
        implements IZaPluginLogService {

    private static final int TITLE_MAX = 50;
    /** 与 MySQL TEXT 上限对齐，便于记录完整配置 JSON */
    private static final int CONTENT_MAX = 60000;

    @Autowired
    private IZaPluginService zaPluginService;

    @Override
    public List<ZaPluginLog> selectByPluginId(Long pluginId, String type, String keyword) {
        if (pluginId == null) {
            return Collections.emptyList();
        }
        LambdaQueryWrapper<ZaPluginLog> query = Wrappers.<ZaPluginLog>lambdaQuery()
                .eq(ZaPluginLog::getPluginId, pluginId);
        if (StringUtils.isNotEmpty(type)) {
            query.eq(ZaPluginLog::getType, type);
        }
        if (StringUtils.isNotEmpty(keyword)) {
            query.and(w -> w.like(ZaPluginLog::getTitle, keyword).or().like(ZaPluginLog::getContent, keyword));
        }
        query.orderByDesc(ZaPluginLog::getCreateTime).orderByDesc(ZaPluginLog::getId);
        return list(query);
    }

    @Override
    public void recordByCode(String pluginCode, int type, String title, String content) {
        if (StringUtils.isEmpty(pluginCode)) {
            return;
        }
        ZaPlugin plugin = zaPluginService.selectZaPluginByCode(pluginCode);
        if (plugin == null || plugin.getId() == null) {
            log.warn("插件日志未写入，实例不存在: {}", pluginCode);
            return;
        }
        recordByPluginId(plugin.getId(), type, title, content);
    }

    @Override
    public void recordError(String pluginCode, String title, String content) {
        recordByCode(pluginCode, ZaPluginLog.TYPE_ERROR, title, content);
    }

    @Override
    public void recordByPluginId(Long pluginId, int type, String title, String content) {
        if (pluginId == null) {
            return;
        }
        try {
            ZaPluginLog row = new ZaPluginLog();
            row.setPluginId(pluginId);
            row.setType(String.valueOf(type));
            row.setTitle(truncate(title, TITLE_MAX));
            row.setContent(truncate(content, CONTENT_MAX));
            row.setCreateTime(DateUtils.getNowDate());
            save(row);
        } catch (Exception e) {
            log.error("写入插件日志失败 pluginId={}", pluginId, e);
        }
    }

    @Override
    public boolean clearByPluginId(Long pluginId) {
        if (pluginId == null) {
            return false;
        }
        return remove(Wrappers.<ZaPluginLog>lambdaQuery().eq(ZaPluginLog::getPluginId, pluginId));
    }

    @Override
    public List<PluginLogStats> countTodayError() {
        return baseMapper.countTodayError();
    }

    @Override
    public int countTodayErrorByPlugin(Long pluginId) {
        if (pluginId == null) {
            return 0;
        }
        Integer count = baseMapper.countTodayErrorByPlugin(pluginId);
        return count == null ? 0 : count;
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        if (s.length() <= max) {
            return s;
        }
        if (max <= 3) {
            return s.substring(0, max);
        }
        return s.substring(0, max - 3) + "...";
    }
}
