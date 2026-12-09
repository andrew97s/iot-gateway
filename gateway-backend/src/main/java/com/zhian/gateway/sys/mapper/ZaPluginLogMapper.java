package com.zhian.gateway.sys.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhian.gateway.core.plugin.vo.PluginLogStats;
import com.zhian.gateway.sys.domain.ZaPluginLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * 插件日志mapper
 *
 * @author tongwenjin
 * @since 2026/5/12
 */
@Mapper
public interface ZaPluginLogMapper extends BaseMapper<ZaPluginLog> {

    /**
     * Count today error map.
     *
     * @return the map
     */
    List<PluginLogStats> countTodayError();

    /**
     * 指定插件今日运行异常条数
     */
    Integer countTodayErrorByPlugin(@Param("pluginId") Long pluginId);
}
