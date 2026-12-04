package com.zhian.gateway.core.message.bo;

import com.zhian.gateway.sys.service.impl.ZaUpstreamService;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import lombok.Data;

import java.util.Date;
import java.util.List;

/**
 * 处理信息
 *
 * @author tongwenjin
 * @since 2026/7/30
 */

@Data
public class ProcessInfo {

    // 处理开始时间
    private Date startTime;

    // 处理结束时间
    private Date endTime;

    // 插件配置
    private ZaSysPlatform platform;

    // 设备
    private ZaSysDevice device;

    // 消息类型
    private String type;

    // 处理状态
    private String handleStatus;

    // 处理结果
    private String handleResult;

    // 消息内容
    private String content;

    // 处理结果对象(推送上级平台)
    private List<Message> msgList;

    // 转换后的统一消息（JSON，多条时为JSON数组）
    private String unifiedContent;

    // 各上级平台推送结果（记录消息日志用）
    private List<ZaUpstreamService.UpstreamPushResult> pushResults;

}
