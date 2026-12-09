package com.zhian.gateway.task;

import cn.hutool.core.date.DateUtil;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.sys.domain.ZaPluginLog;
import com.zhian.gateway.sys.domain.ZaSysMessage;
import com.zhian.gateway.sys.mapper.ZaPluginLogMapper;
import com.zhian.gateway.sys.mapper.ZaSysMessageLogMapper;
import com.zhian.gateway.sys.mapper.ZaSysMessageMapper;
import com.zhian.gateway.system.domain.SysConfig;
import com.zhian.gateway.system.mapper.SysConfigMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Date;

/**
 * 按保留天数清理接入消息、推送记录和插件运行日志。
 *
 * @author tongwenjin
 * @since 2024-8-15
 */
@Component
@Slf4j
public class DataTruncateTask {

    private static final int DEFAULT_DAY_COUNT = 30;
    private static final int BATCH_SIZE = 2000;

    @Autowired
    private ZaSysMessageMapper messageMapper;

    @Autowired
    private ZaSysMessageLogMapper messageLogMapper;

    @Autowired
    private ZaPluginLogMapper pluginLogMapper;

    @Autowired
    private SysConfigMapper configMapper;

    @Value("${spring.datasource.druid.master.url}")
    private String jdbcUrl;

    /**
     * 每日凌晨一点执行一次
     */
    @Scheduled(cron = "0 0 1 * * *")
    public void truncateData() {
        int dayCount = resolveDayCount();
        if (dayCount < 1) {
            log.error("数据保留天数 {} 无效，本次不清理", dayCount);
            return;
        }
        Date deadline = DateUtil.offsetDay(new Date(), -dayCount);
        Path archive;
        try {
            archive = PurgeArchive.write(deadline, messageMapper, messageLogMapper, pluginLogMapper);
        } catch (Exception e) {
            log.error("超期数据备份失败，本次不删除", e);
            return;
        }
        if (archive != null) {
            log.info("超期数据已备份到 {}", archive);
        }
        int pushLogCount = messageLogMapper.deleteByMessageCreateTimeBefore(deadline);
        int messageCount = deleteOlderThan(messageMapper, ZaSysMessage::getCreateTime, deadline);
        int orphanCount = messageLogMapper.deleteOrphans();
        int pluginLogCount = deleteOlderThan(pluginLogMapper, ZaPluginLog::getCreateTime, deadline);
        log.info("保留 {} 天，清除 za_sys_message {} 条、za_sys_message_log {} 条、孤立推送记录 {} 条、za_plugin_log {} 条",
                dayCount, messageCount, pushLogCount, orphanCount, pluginLogCount);
        vacuumIfSqlite();
    }

    private int resolveDayCount() {
        SysConfig conf = configMapper.selectOne(
                Wrappers.lambdaQuery(SysConfig.class)
                        .eq(SysConfig::getConfigKey, "data_preserved_day_count")
                        .last("limit 1")
        );
        if (conf == null || StringUtils.isEmpty(conf.getConfigValue())) {
            return DEFAULT_DAY_COUNT;
        }
        try {
            return Integer.parseInt(conf.getConfigValue().trim());
        } catch (NumberFormatException e) {
            log.error("数据保留天数配置不是整数: {}，按 {} 天处理", conf.getConfigValue(), DEFAULT_DAY_COUNT);
            return DEFAULT_DAY_COUNT;
        }
    }

    /**
     * MySQL 分批删除，避免一次锁住整表。SQLite 不支持 DELETE LIMIT，一次删完。
     */
    private <T> int deleteOlderThan(BaseMapper<T> mapper, SFunction<T, ?> timeColumn, Date deadline) {
        if (sqlite()) {
            return mapper.delete(Wrappers.<T>lambdaQuery().lt(timeColumn, deadline));
        }
        int total = 0;
        int removed;
        do {
            removed = mapper.delete(Wrappers.<T>lambdaQuery().lt(timeColumn, deadline).last("limit " + BATCH_SIZE));
            total += removed;
        } while (removed >= BATCH_SIZE);
        return total;
    }

    private boolean sqlite() {
        return jdbcUrl != null && jdbcUrl.startsWith("jdbc:sqlite");
    }

    /**
     * 只有 SQLite 删除后文件不缩小，需要 VACUUM。MySQL 没有这条语句。
     */
    private void vacuumIfSqlite() {
        if (!sqlite()) {
            return;
        }
        try (Connection conn = DriverManager.getConnection(jdbcUrl);
             Statement stmt = conn.createStatement()) {
            stmt.execute("VACUUM");
            log.info("sqlite vacuum 成功");
        } catch (Exception e) {
            log.error("sqlite vacuum 失败: {}", e.getMessage());
        }
    }
}
