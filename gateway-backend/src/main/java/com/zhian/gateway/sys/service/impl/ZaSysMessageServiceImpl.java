package com.zhian.gateway.sys.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.zhian.gateway.common.utils.DateUtils;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.common.utils.uuid.SnowflakeIdWorker;
import com.zhian.gateway.core.message.constants.MessageConstants;
import com.zhian.gateway.core.message.builder.MessageRecords;
import com.zhian.gateway.sys.domain.ZaSysMessage;
import com.zhian.gateway.sys.domain.ZaSysMessageLog;
import com.zhian.gateway.sys.domain.vo.ZaSysMessageReq;
import com.zhian.gateway.sys.domain.vo.ZaSysMessageVo;
import com.zhian.gateway.sys.mapper.ZaSysMessageLogMapper;
import com.zhian.gateway.sys.mapper.ZaSysMessageMapper;
import com.zhian.gateway.sys.service.IZaSysMessageService;
import com.zhian.gateway.sys.utils.MessageViewHelper;
import com.zhian.gateway.core.message.bo.ProcessInfo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 接入消息Service业务层处理
 *
 * @author yepanpan
 * @date 2024-07-10
 */
@Slf4j
@Service
public class ZaSysMessageServiceImpl extends ServiceImpl<ZaSysMessageMapper, ZaSysMessage> implements IZaSysMessageService {
    @Autowired
    private ZaSysMessageMapper zaSysMessageMapper;
    @Autowired
    private ZaSysMessageLogMapper pushLogMapper;
    @Autowired
    private ZaUpstreamService upstreamService;
    /** 统一消息ID（UUID 等）只存在于 unified_content 里，关键字足够长时才去匹配它，避免短关键字触发大字段全表扫描 */
    private static final int KEYWORD_CONTENT_MIN_LENGTH = 16;

    @Override
    public List<ZaSysMessage> log(ProcessInfo info) {
        List<ZaSysMessage> rows = MessageRecords.split(info);
        if (rows.isEmpty()) {
            return rows;
        }
        for (ZaSysMessage row : rows) {
            row.setId(SnowflakeIdWorker.getInstance().nextId());
            zaSysMessageMapper.insertZaSysMessage(row);
        }
        // 记录推送日志
        List<ZaUpstreamService.UpstreamPushResult> results = info == null ? null : info.getPushResults();
        if (rows.size() == 1 && results != null) {
            for (ZaUpstreamService.UpstreamPushResult r : results) {
                insertPushLog(rows.get(0).getId(), r);
            }
        }
        return rows;
    }

    @Override
    public Integer recordPushResults(Long messageId, List<ZaUpstreamService.UpstreamPushResult> results, boolean retry) {
        if (messageId == null || results == null || results.isEmpty()) {
            return null;
        }
        for (ZaUpstreamService.UpstreamPushResult r : results) {
            insertPushLog(messageId, r);
        }
        ZaSysMessage update = new ZaSysMessage();
        update.setId(messageId);
        update.setSendStatus(fillSendStatus(messageId));
        if (retry) {
            log.debug("消息 {} 重推结果写入推送日志", messageId);
        }
        zaSysMessageMapper.updateZaSysMessage(update);
        return update.getSendStatus();
    }

    @Override
    public List<ZaSysMessage> selectRecoverCandidates(boolean pending, int limit) {
        return zaSysMessageMapper.selectRecoverCandidates(pending, limit);
    }

    private void insertPushLog(Long messageId, ZaUpstreamService.UpstreamPushResult r) {
        try {
            ZaSysMessageLog pushLog = new ZaSysMessageLog();
            pushLog.setId(SnowflakeIdWorker.getInstance().nextId());
            pushLog.setMessageId(messageId);
            pushLog.setType(r.getPushType());
            pushLog.setTarget(truncate((r.getUpstreamName() == null ? "" : r.getUpstreamName() + " | ") + r.getTarget(), 1900));
            pushLog.setTime(new Date());
            pushLog.setStatus(r.isSuccess() ? ZaSysMessageLog.STATUS_SUCCESS : ZaSysMessageLog.STATUS_FAILURE);
            pushLog.setFailReason(r.isSuccess() ? null : truncate(r.getError() == null ? "未知错误" : r.getError(), 950));
            pushLogMapper.insert(pushLog);
        } catch (Exception ex) {
            log.warn("写入推送记录失败 messageId={}", messageId, ex);
        }
    }

    /**
     * 查询接入消息
     *
     * @param id 接入消息主键
     * @return 接入消息
     */
    @Override
    public ZaSysMessageVo selectZaSysMessageById(Long id) {
        return zaSysMessageMapper.selectZaSysMessageById(id);
    }

    /**
     * 查询接入消息列表
     *
     * @param zaSysMessage 接入消息
     * @return 接入消息
     */
    @Override
    public List<ZaSysMessageVo> selectZaSysMessageList(ZaSysMessageReq zaSysMessage) {
        prepareKeyword(zaSysMessage);
        return zaSysMessageMapper.selectZaSysMessageList(zaSysMessage);
    }


    /**
     * 列表关键字（params.keyword）预处理：
     * 设备编码始终模糊匹配；纯数字额外按消息主键精确匹配；长度足够的非纯数字关键字额外匹配统一消息内容。
     * keywordId / keywordInContent 一律由这里决定，不采信前端传值。
     */
    private static void prepareKeyword(ZaSysMessageReq query) {
        if (query == null) {
            return;
        }
        Map<String, Object> params = query.getParams();
        params.remove("keywordId");
        params.remove("keywordInContent");
        Object raw = params.get("keyword");
        String keyword = raw == null ? "" : String.valueOf(raw).trim();
        if (keyword.isEmpty()) {
            params.remove("keyword");
            return;
        }
        params.put("keyword", keyword);
        if (keyword.matches("\\d{1,19}")) {
            try {
                params.put("keywordId", Long.parseLong(keyword));
            } catch (NumberFormatException ignored) {
                // 超出 bigint 范围，不可能是消息主键
            }
        } else if (keyword.length() >= KEYWORD_CONTENT_MIN_LENGTH) {
            params.put("keywordInContent", Boolean.TRUE);
        }
    }

    /**
     * 新增接入消息
     *
     * @param zaSysMessage 接入消息
     * @return 结果
     */
    @Override
    public int insertZaSysMessage(ZaSysMessage zaSysMessage) {
        if (zaSysMessage == null || zaSysMessage.getDeviceId() == null) {
            return 0;
        }
        if (zaSysMessage.getContent() == null) {
            zaSysMessage.setContent("");
        }
        zaSysMessage.setId(SnowflakeIdWorker.getInstance().nextId());
        zaSysMessage.setCreateTime(DateUtils.getNowDate());
        return zaSysMessageMapper.insertZaSysMessage(zaSysMessage);
    }

    /**
     * 修改接入消息
     *
     * @param zaSysMessage 接入消息
     * @return 结果
     */
    @Override
    public int updateZaSysMessage(ZaSysMessage zaSysMessage) {
        return zaSysMessageMapper.updateZaSysMessage(zaSysMessage);
    }

    /**
     * 批量删除接入消息
     *
     * @param ids 需要删除的接入消息主键
     * @return 结果
     */
    @Override
    public int deleteZaSysMessageByIds(Long[] ids) {
        if (ids != null && ids.length > 0) {
            pushLogMapper.deleteByMessageIds(ids);
        }
        return zaSysMessageMapper.deleteZaSysMessageByIds(ids);
    }

    /**
     * 删除接入消息信息
     *
     * @param id 接入消息主键
     * @return 结果
     */
    @Override
    public int deleteZaSysMessageById(Long id) {
        pushLogMapper.deleteByMessageId(id);
        return zaSysMessageMapper.deleteZaSysMessageById(id);
    }

    @Override
    public void purge() {
        pushLogMapper.deleteAll();
        zaSysMessageMapper.purge();
    }

    @Override
    public List<ZaSysMessageLog> selectPushLogsByMessageId(Long messageId) {
        return pushLogMapper.selectByMessageId(messageId);
    }

    @Override
    public boolean retryMessage(Long id) {
        Object success = retryMessageDetail(id, null).get("success");
        return Boolean.TRUE.equals(success);
    }

    @Override
    public Map<String, Object> retryMessageDetail(Long id, List<String> upstreamCodes) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("id", id);
        detail.put("success", false);
        ZaSysMessageVo msg = zaSysMessageMapper.selectZaSysMessageById(id);
        if (msg == null) {
            detail.put("error", "消息不存在");
            return detail;
        }
        MessageViewHelper.fillSummary(msg);
//        detail.put("messageId", msg.getMessageId());
        detail.put("deviceCode", msg.getDeviceCode());
        detail.put("summary", msg.getSummary());
        if (MessageConstants.isControl(msg.getType())) {
            detail.put("error", "反控消息不支持重推");
            return detail;
        }
        String payload = StringUtils.isNotEmpty(msg.getUnifiedContent()) ? msg.getUnifiedContent() : msg.getContent();
        if (StringUtils.isEmpty(payload)) {
            detail.put("error", "消息内容为空");
            return detail;
        }
        List<String> codes = upstreamCodes == null ? new ArrayList<>() : new ArrayList<>(upstreamCodes);
        if (codes.isEmpty()) {
            codes.addAll(failedUpstreamCodes(id));
        }
        // 人工重推：忽略通道熔断状态，立即尝试一次
        List<ZaUpstreamService.UpstreamPushResult> results = new ArrayList<>(
                upstreamService.pushToUpstreams(payload, codes, true));

        if (results.isEmpty()) {
            ZaUpstreamService.UpstreamPushResult none = new ZaUpstreamService.UpstreamPushResult();
            none.setUpstreamName("-");
            none.setPushType("unknown");
            none.setTarget("未配置上级平台");
            none.setSuccess(false);
            none.setError(codes.isEmpty() ? "未配置任何启用的上级平台" : "所选通道不存在或未启用");
            results.add(none);
        }
        Integer sendStatus = recordPushResults(id, results, true);

        boolean attemptOk = results.stream().allMatch(ZaUpstreamService.UpstreamPushResult::isSuccess);
        String error = results.stream()
                .filter(r -> !r.isSuccess())
                .map(r -> (r.getUpstreamName() == null ? "通道" : r.getUpstreamName()) + "：" + (r.getError() == null ? "失败" : r.getError()))
                .collect(Collectors.joining("；"));
        detail.put("success", attemptOk);
        detail.put("sendStatus", sendStatus);
        detail.put("error", attemptOk ? "" : error);
        return detail;
    }

    /**
     * 最近一次推送失败的上级通道编码。日志里只存了平台名称，按名称回查编码。
     */
    @Override
    public List<String> failedUpstreamCodes(Long messageId) {
        List<ZaSysMessageLog> logs = pushLogMapper.selectByMessageId(messageId);
        Map<String, ZaSysMessageLog> latest = new LinkedHashMap<>();
        for (ZaSysMessageLog logItem : logs) {
            String name = channelName(logItem.getTarget());
            latest.putIfAbsent(name, logItem);
        }
        Map<String, String> nameToCode = new HashMap<>();
        for (Map<String, Object> item : upstreamService.upstreamRuntimeStatus()) {
            Object name = item.get("name");
            Object code = item.get("code");
            if (name != null && code != null) {
                nameToCode.put(String.valueOf(name), String.valueOf(code));
            }
        }
        List<String> codes = new ArrayList<>();
        for (Map.Entry<String, ZaSysMessageLog> e : latest.entrySet()) {
            if (!ZaSysMessageLog.STATUS_FAILURE.equals(e.getValue().getStatus())) {
                continue;
            }
            String code = nameToCode.get(e.getKey());
            if (StringUtils.isNotEmpty(code)) {
                codes.add(code);
            }
        }
        return codes;
    }

    @Override
    public int failedPushRounds(Long messageId) {
        if (messageId == null) {
            return 0;
        }
        List<ZaSysMessageLog> logs = pushLogMapper.selectByMessageId(messageId);
        if (logs == null || logs.isEmpty()) {
            return 0;
        }
        Set<Long> seconds = new HashSet<>();
        for (ZaSysMessageLog item : logs) {
            if (item.getTime() == null || !ZaSysMessageLog.STATUS_FAILURE.equals(item.getStatus())) {
                continue;
            }
            seconds.add(item.getTime().getTime() / 1000L);
        }
        return seconds.size();
    }

    /**
     * 按每个上级通道最近一次推送结果写 send_status。
     * 停用或改名的通道不再参与判断，避免历史失败把状态钉死。
     */
    private int fillSendStatus(Long messageId) {
        List<ZaSysMessageLog> logs = pushLogMapper.selectByMessageId(messageId);
        if (logs == null || logs.isEmpty()) {
            return MessageConstants.SEND_UNSENT;
        }
        Map<String, ZaSysMessageLog> latest = new LinkedHashMap<>();
        for (ZaSysMessageLog item : logs) {
            latest.putIfAbsent(channelName(item.getTarget()), item);
        }
        Set<String> activeNames = new HashSet<>();
        try {
            for (Map<String, Object> item : upstreamService.upstreamRuntimeStatus()) {
                if (item.get("name") != null) {
                    activeNames.add(String.valueOf(item.get("name")));
                }
            }
        } catch (Exception e) {
            log.debug("读取上级通道状态失败，按全部推送记录判断: {}", e.getMessage());
        }
        boolean anyActive = latest.keySet().stream().anyMatch(activeNames::contains);
        int success = 0;
        int failed = 0;
        for (Map.Entry<String, ZaSysMessageLog> entry : latest.entrySet()) {
            if (anyActive && !activeNames.contains(entry.getKey())) {
                continue;
            }
            if (ZaSysMessageLog.STATUS_SUCCESS.equals(entry.getValue().getStatus())) {
                success++;
            } else {
                failed++;
            }
        }
        if (success + failed == 0) {
            return MessageConstants.SEND_UNSENT;
        }
        if (failed == 0) {
            return MessageConstants.SEND_SUCCESS;
        }
        if (success == 0) {
            return MessageConstants.SEND_FAILED;
        }
        return MessageConstants.SEND_PART_FAILED;
    }

    private static String channelName(String target) {
        if (target == null) {
            return "";
        }
        int idx = target.indexOf('|');
        return (idx > 0 ? target.substring(0, idx) : target).trim();
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    /**
     * 按平台统计消息数量
     *
     * @return list of {pfCode, total, sentCount, failedCount}
     */
    @Override
    public List<Map<String, Object>> countByPlatform() {
        return zaSysMessageMapper.countByPlatform();
    }

    @Override
    public Map<String, Object> countByPlatformCode(String pfCode) {
        if (StringUtils.isEmpty(pfCode)) {
            return Collections.emptyMap();
        }
        Map<String, Object> row = zaSysMessageMapper.countByPlatformCode(pfCode);
        return row == null ? Collections.emptyMap() : row;
    }

    @Override
    public List<Map<String, Object>> countTodayByPlatform() {
        return zaSysMessageMapper.countTodayByPlatform();
    }

    @Override
    public Map<String, Object> countTodayByPlatformCode(String pfCode) {
        if (StringUtils.isEmpty(pfCode)) {
            return Collections.emptyMap();
        }
        Map<String, Object> row = zaSysMessageMapper.countTodayByPlatformCode(pfCode);
        return row == null ? Collections.emptyMap() : row;
    }

    @Override
    public List<Map<String, Object>> countTodayByType() {
        return mergeTypeCounts(zaSysMessageMapper.countTodayByType());
    }

    @Override
    public List<Map<String, Object>> countTodayByTypeAndPlatform(String pfCode) {
        return mergeTypeCounts(zaSysMessageMapper.countTodayByTypeAndPlatform(pfCode));
    }

    /**
     * 统计结果统一成信封类型名。历史数字编码和别名折进同一项。
     * count(*) 在 MySQL 返回 Long、SQLite 返回 Integer，统一按 Number 取值。
     */
    private static List<Map<String, Object>> mergeTypeCounts(List<Map<String, Object>> rows) {
        Map<String, Long> merged = new LinkedHashMap<>();
        if (rows != null) {
            for (Map<String, Object> row : rows) {
                if (row == null) {
                    continue;
                }
                Object totalObj = row.get("total");
                long total = totalObj instanceof Number ? ((Number) totalObj).longValue() : 0L;
                Object typeObj = row.get("type");
                String name = MessageConstants.codeOfNullable(typeObj == null ? null : String.valueOf(typeObj));
                if (name == null) {
                    name = MessageConstants.EVENT;
                }
                merged.merge(name, total, Long::sum);
            }
        }
        List<Map<String, Object>> results = new ArrayList<>();
        for (Map.Entry<String, Long> entry : merged.entrySet()) {
            Map<String, Object> map = new HashMap<>();
            map.put("type", entry.getKey());
            map.put("total", entry.getValue());
            results.add(map);
        }
        return results;
    }

    @Override
    public List<Map<String, Object>> selectHourlyTrend() {
        return zaSysMessageMapper.selectHourlyTrend();
    }

    @Override
    public List<Map<String, Object>> selectHourlyTrendByPlatform(String pfCode) {
        return zaSysMessageMapper.selectHourlyTrendByPlatform(pfCode);
    }

    @Override
    public Map<String, Object> selectTodaySendStats() {
        return zaSysMessageMapper.selectTodaySendStats();
    }

    @Override
    public List<ZaSysMessageVo> selectLatestAlarms(int limit) {
        com.github.pagehelper.PageHelper.startPage(1, limit, "id desc");
        ZaSysMessageReq query = new ZaSysMessageReq();
        query.setType(MessageConstants.ALARM);
        List<ZaSysMessageVo> list = zaSysMessageMapper.selectZaSysMessageList(query);
        for (ZaSysMessageVo msg : list) {
            try {
                MessageViewHelper.fillSummary(msg);
            } catch (Exception ignored) {
                // 摘要解析失败不影响列表展示
            }
            // 首页只展示摘要，报文正文不下发
            msg.setContent(null);
            msg.setUnifiedContent(null);
        }
        return list;
    }
}
