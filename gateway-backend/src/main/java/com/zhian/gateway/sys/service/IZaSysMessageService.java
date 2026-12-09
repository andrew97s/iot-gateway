package com.zhian.gateway.sys.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.zhian.gateway.sys.service.impl.ZaUpstreamService;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysMessage;
import com.zhian.gateway.sys.domain.ZaSysMessageLog;
import com.zhian.gateway.sys.domain.vo.ZaSysMessageReq;
import com.zhian.gateway.sys.domain.vo.ZaSysMessageVo;
import com.zhian.gateway.core.message.bo.ProcessInfo;

import java.util.List;
import java.util.Map;

/**
 * 接入消息Service接口
 *
 * @author yepanpan
 * @date 2024 -07-10
 */
public interface IZaSysMessageService  extends IService<ZaSysMessage>
{

    /**
     * 一次处置里的每条统一消息各落一行。一行一个设备、一个类型。
     *
     * @return 写入的消息行；没有可记录的内容时为空列表
     */
    List<ZaSysMessage> log(ProcessInfo info);

    /**
     * 回写一次推送的结果：逐上级写推送记录，并按各上级最近一次结果更新消息的推送状态。
     *
     * @param retry 是否为重推（人工或自动）。重试次数不落在消息表上，从推送日志里数失败轮次
     * @return 更新后的推送状态 1 成功 / 2 失败；消息已不存在或没有结果时返回 null
     */
    Integer recordPushResults(Long messageId,
                              List<ZaUpstreamService.UpstreamPushResult> results,
                              boolean retry);

    /**
     * 最近一次推送失败的上级通道编码
     */
    List<String> failedUpstreamCodes(Long messageId);

    /**
     * 这条消息已经失败过几轮。同一轮里每个失败通道各写一条日志，按失败时间（秒）去重。
     */
    int failedPushRounds(Long messageId);

    /**
     * 启动恢复用：最近的推送失败消息（pending=false）或尚未推送的消息（pending=true），按主键倒序
     */
    List<ZaSysMessage> selectRecoverCandidates(boolean pending, int limit);

    /**
     * 查询接入消息
     *
     * @param id 接入消息主键
     * @return 接入消息 za sys message
     */
    public ZaSysMessage selectZaSysMessageById(Long id);

    /**
     * 查询接入消息列表
     *
     * @param zaSysMessage 接入消息
     * @return 接入消息集合 list
     */
    public List<ZaSysMessageVo> selectZaSysMessageList(ZaSysMessageReq zaSysMessage);

    /**
     * 新增接入消息
     *
     * @param zaSysMessage 接入消息
     * @return 结果 int
     */
    public int insertZaSysMessage(ZaSysMessage zaSysMessage);

    /**
     * 修改接入消息
     *
     * @param zaSysMessage 接入消息
     * @return 结果 int
     */
    public int updateZaSysMessage(ZaSysMessage zaSysMessage);

    /**
     * 批量删除接入消息
     *
     * @param ids 需要删除的接入消息主键集合
     * @return 结果 int
     */
    public int deleteZaSysMessageByIds(Long[] ids);

    /**
     * 删除接入消息信息
     *
     * @param id 接入消息主键
     * @return 结果 int
     */
    public int deleteZaSysMessageById(Long id);

    /**
     * Purge.
     */
    void purge();

    /**
     * 查询某条消息的推送记录（按推送时间倒序）
     *
     * @param messageId the message id
     * @return the list
     */
    List<ZaSysMessageLog> selectPushLogsByMessageId(Long messageId);

    /**
     * 重试发送指定消息（重新调用 ZaUpstreamService 推送 content）
     *
     * @param id 消息主键
     * @return true=成功, false=失败
     */
    boolean retryMessage(Long id);

    /**
     * 向指定上级通道重推。通道为空时只重推最近一次失败的通道。
     *
     * @return success、error、messageId、deviceCode、summary
     */
    Map<String, Object> retryMessageDetail(Long id, java.util.List<String> upstreamCodes);

    /**
     * 按平台统计消息数量
     *
     * @return list of {pfCode, total, sentCount, failedCount}
     */
    List<java.util.Map<String, Object>> countByPlatform();

    /**
     * 指定平台的历史消息数量
     */
    Map<String, Object> countByPlatformCode(String pfCode);

    /**
     * 今日按平台统计消息数量
     */
    List<java.util.Map<String, Object>> countTodayByPlatform();

    /**
     * 今日指定平台的消息数量
     */
    Map<String, Object> countTodayByPlatformCode(String pfCode);

    /**
     * 今日消息按类型统计
     *
     * @return list of {type, total}
     */
    List<java.util.Map<String, Object>> countTodayByType();

    /**
     * 指定平台今日消息按类型统计
     */
    List<java.util.Map<String, Object>> countTodayByTypeAndPlatform(String pfCode);

    /**
     * 近24小时逐小时消息趋势
     *
     * @return list of {timePoint, total, alarmCount, sentCount, failedCount}
     */
    List<java.util.Map<String, Object>> selectHourlyTrend();

    /**
     * 指定平台近24小时逐小时消息趋势
     */
    List<java.util.Map<String, Object>> selectHourlyTrendByPlatform(String pfCode);

    /**
     * 今日推送/告警汇总
     *
     * @return {total, sentCount, failedCount, alarmCount}
     */
    Map<String, Object> selectTodaySendStats();

    /**
     * 最新告警消息
     *
     * @param limit 条数
     * @return 告警消息列表
     */
    List<ZaSysMessageVo> selectLatestAlarms(int limit);
}
