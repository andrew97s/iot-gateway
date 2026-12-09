package com.zhian.gateway.task;

import cn.hutool.core.date.DateUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.zhian.gateway.common.config.ZhianConfig;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.sys.domain.ZaPluginLog;
import com.zhian.gateway.sys.domain.ZaSysMessage;
import com.zhian.gateway.sys.domain.ZaSysMessageLog;
import com.zhian.gateway.sys.mapper.ZaPluginLogMapper;
import com.zhian.gateway.sys.mapper.ZaSysMessageLogMapper;
import com.zhian.gateway.sys.mapper.ZaSysMessageMapper;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Date;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 把即将清理的接入消息、推送记录和插件日志导出成一个 zip。
 */
final class PurgeArchive {

    private static final int PAGE_SIZE = 500;

    private PurgeArchive() {
    }

    /**
     * @return 备份文件；没有超期数据时返回 null
     */
    static Path write(Date deadline,
                      ZaSysMessageMapper messageMapper,
                      ZaSysMessageLogMapper messageLogMapper,
                      ZaPluginLogMapper pluginLogMapper) throws IOException {
        Path dir = backupDir();
        Files.createDirectories(dir);
        String stamp = DateUtil.format(new Date(), "yyyyMMdd-HHmmss");
        Path part = dir.resolve("purge-" + stamp + ".zip.part");
        Path zip = dir.resolve("purge-" + stamp + ".zip");
        int messages = 0;
        int pushLogs = 0;
        int orphans = 0;
        int pluginLogs = 0;
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(part))) {
            messages = writeMessages(out, deadline, messageMapper);
            pushLogs = writePushLogs(out, deadline, messageLogMapper);
            orphans = writeOrphans(out, messageLogMapper);
            pluginLogs = writePluginLogs(out, deadline, pluginLogMapper);
            writeManifest(out, deadline, messages, pushLogs, orphans, pluginLogs);
        } catch (IOException e) {
            Files.deleteIfExists(part);
            throw e;
        }
        if (messages + pushLogs + orphans + pluginLogs == 0) {
            Files.deleteIfExists(part);
            return null;
        }
        Files.move(part, zip, StandardCopyOption.REPLACE_EXISTING);
        return zip;
    }

    private static Path backupDir() {
        String profile = ZhianConfig.getProfile();
        if (StringUtils.isEmpty(profile)) {
            return Paths.get("backup", "purge");
        }
        return Paths.get(profile, "backup", "purge");
    }

    private static int writeMessages(ZipOutputStream out, Date deadline, ZaSysMessageMapper mapper) throws IOException {
        BufferedWriter writer = entry(out, "za_sys_message.csv");
        writeRow(writer, "id", "device_id", "type", "content", "unified_content", "send_status", "create_time", "cost_time");
        int count = 0;
        long lastId = 0L;
        while (true) {
            List<ZaSysMessage> rows = mapper.selectList(Wrappers.<ZaSysMessage>lambdaQuery()
                    .lt(ZaSysMessage::getCreateTime, deadline)
                    .gt(ZaSysMessage::getId, lastId)
                    .orderByAsc(ZaSysMessage::getId)
                    .last("limit " + PAGE_SIZE));
            if (rows == null || rows.isEmpty()) {
                break;
            }
            for (ZaSysMessage row : rows) {
                writeRow(writer, row.getId(), row.getDeviceId(), row.getType(), row.getContent(),
                        row.getUnifiedContent(), row.getSendStatus(), row.getCreateTime(), row.getCostTime());
                lastId = row.getId();
                count++;
            }
            if (rows.size() < PAGE_SIZE) {
                break;
            }
        }
        writer.flush();
        out.closeEntry();
        return count;
    }

    private static int writePushLogs(ZipOutputStream out, Date deadline, ZaSysMessageLogMapper mapper) throws IOException {
        return writeLogs(out, "za_sys_message_log.csv", lastId ->
                mapper.selectByMessageCreateTimeBefore(deadline, lastId, PAGE_SIZE));
    }

    private static int writeOrphans(ZipOutputStream out, ZaSysMessageLogMapper mapper) throws IOException {
        return writeLogs(out, "za_sys_message_log_orphan.csv", lastId ->
                mapper.selectOrphansAfter(lastId, PAGE_SIZE));
    }

    private static int writeLogs(ZipOutputStream out, String name, LogPage page) throws IOException {
        BufferedWriter writer = entry(out, name);
        writeRow(writer, "id", "message_id", "type", "target", "time", "status", "fail_reason");
        int count = 0;
        long lastId = 0L;
        while (true) {
            List<ZaSysMessageLog> rows = page.load(lastId);
            if (rows == null || rows.isEmpty()) {
                break;
            }
            for (ZaSysMessageLog row : rows) {
                writeRow(writer, row.getId(), row.getMessageId(), row.getType(), row.getTarget(),
                        row.getTime(), row.getStatus(), row.getFailReason());
                lastId = row.getId();
                count++;
            }
            if (rows.size() < PAGE_SIZE) {
                break;
            }
        }
        writer.flush();
        out.closeEntry();
        return count;
    }

    private static int writePluginLogs(ZipOutputStream out, Date deadline, ZaPluginLogMapper mapper) throws IOException {
        BufferedWriter writer = entry(out, "za_plugin_log.csv");
        writeRow(writer, "id", "plugin_id", "type", "title", "content", "create_by", "create_time");
        int count = 0;
        long lastId = 0L;
        while (true) {
            List<ZaPluginLog> rows = mapper.selectList(Wrappers.<ZaPluginLog>lambdaQuery()
                    .lt(ZaPluginLog::getCreateTime, deadline)
                    .gt(ZaPluginLog::getId, lastId)
                    .orderByAsc(ZaPluginLog::getId)
                    .last("limit " + PAGE_SIZE));
            if (rows == null || rows.isEmpty()) {
                break;
            }
            for (ZaPluginLog row : rows) {
                writeRow(writer, row.getId(), row.getPluginId(), row.getType(), row.getTitle(),
                        row.getContent(), row.getCreateBy(), row.getCreateTime());
                lastId = row.getId();
                count++;
            }
            if (rows.size() < PAGE_SIZE) {
                break;
            }
        }
        writer.flush();
        out.closeEntry();
        return count;
    }

    private static void writeManifest(ZipOutputStream out, Date deadline, int messages, int pushLogs,
                                      int orphans, int pluginLogs) throws IOException {
        BufferedWriter writer = entry(out, "manifest.txt");
        writer.write("截止时间: " + DateUtil.formatDateTime(deadline));
        writer.newLine();
        writer.write("接入消息: " + messages);
        writer.newLine();
        writer.write("推送记录: " + pushLogs);
        writer.newLine();
        writer.write("孤立推送记录: " + orphans);
        writer.newLine();
        writer.write("插件运行日志: " + pluginLogs);
        writer.newLine();
        writer.flush();
        out.closeEntry();
    }

    private static BufferedWriter entry(ZipOutputStream out, String name) throws IOException {
        out.putNextEntry(new ZipEntry(name));
        BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
        writer.write('\uFEFF');
        return writer;
    }

    private static void writeRow(BufferedWriter writer, Object... columns) throws IOException {
        for (int i = 0; i < columns.length; i++) {
            if (i > 0) {
                writer.write(',');
            }
            writer.write(csv(columns[i]));
        }
        writer.newLine();
    }

    private static String csv(Object value) {
        if (value == null) {
            return "";
        }
        String text = value instanceof Date ? DateUtil.formatDateTime((Date) value) : String.valueOf(value);
        boolean quote = text.indexOf(',') >= 0 || text.indexOf('"') >= 0
                || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0;
        if (!quote) {
            return text;
        }
        return '"' + text.replace("\"", "\"\"") + '"';
    }

    @FunctionalInterface
    private interface LogPage {
        List<ZaSysMessageLog> load(long lastId);
    }
}
