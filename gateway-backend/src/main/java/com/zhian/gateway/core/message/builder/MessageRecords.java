package com.zhian.gateway.core.message.builder;

import cn.hutool.core.collection.CollUtil;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.core.message.bo.Message;
import com.zhian.gateway.core.message.bo.MessageDevice;
import com.zhian.gateway.core.message.bo.MessageEnvelopes;
import com.zhian.gateway.core.message.bo.ProcessInfo;
import com.zhian.gateway.core.message.constants.MessageConstants;
import com.zhian.gateway.sys.domain.ZaSysMessage;
import com.zhian.gateway.sys.service.impl.ZaUpstreamService;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 把一次南向处置拆成消息表的行。一行只对应一条统一消息，因此只对应一个设备、一个类型。
 */
public final class MessageRecords {

    /**
     * 一条统一消息一行。没有设备主键的信封不落库。
     *
     * @param info the info
     * @return the list
     */
    public static List<ZaSysMessage> split(ProcessInfo info) {
        if (info == null || CollUtil.isEmpty(info.getMsgList())) {
            return Collections.emptyList();
        }
        List<Message> items = info.getMsgList().stream().filter(Objects::nonNull).collect(Collectors.toList());
        if (CollUtil.isEmpty(items)) {
            return Collections.emptyList();
        }
        boolean single = items.size() == 1;
        List<ZaSysMessage> rows = new ArrayList<>(items.size());
        for (Message message : items) {
            ZaSysMessage row = build(info, message, single);
            if (row.getDeviceId() != null) {
                rows.add(row);
            }
        }
        return rows;
    }

    private static ZaSysMessage build(ProcessInfo info, Message message, boolean single) {
        ZaSysMessage row = new ZaSysMessage();
        row.setCreateTime(new Date());
        row.setContent(info.getContent() == null ? "" : info.getContent());
        if (info.getStartTime() != null && info.getEndTime() != null) {
            row.setCostTime(info.getEndTime().getTime() - info.getStartTime().getTime());
        }
        row.setType(MessageConstants.codeOfNullable(message.getType()));
        // 只有一条时沿用调用方已经准备好的信封；多条时各自存自己的信封
        if (single && StringUtils.isNotEmpty(info.getUnifiedContent())) {
            row.setUnifiedContent(info.getUnifiedContent());
        } else {
            row.setUnifiedContent(MessageEnvelopes.toJson(message));
        }
        applyDevice(row, info, message, single);
        row.setSendStatus(MessageConstants.SEND_UNSENT);
        if (single) {
            applyPushStatus(row, info);
        }
        return row;
    }

    /**
     * 设备只记主键。多条消息时不能把处置上下文里的那一台套到每一行上。
     */
    private static void applyDevice(ZaSysMessage row, ProcessInfo info, Message message, boolean single) {
        MessageDevice messageDevice = message == null ? null : message.getDevice();
        Long deviceId = null;
        if (messageDevice != null && messageDevice.getDeviceId() > 0) {
            deviceId = messageDevice.getDeviceId();
        } else if (single && info.getDevice() != null) {
            deviceId = info.getDevice().getId();
        }
        row.setDeviceId(deviceId);
    }

    /** 推送结果只属于这一次已经推完的单条消息；拆开后的多条由投递服务各自回写 */
    private static void applyPushStatus(ZaSysMessage row, ProcessInfo info) {
        List<ZaUpstreamService.UpstreamPushResult> results = info.getPushResults();
        if (results == null || results.isEmpty()) {
            return;
        }
        long ok = results.stream().filter(ZaUpstreamService.UpstreamPushResult::isSuccess).count();
        if (ok == results.size()) {
            row.setSendStatus(MessageConstants.SEND_SUCCESS);
        } else if (ok == 0) {
            row.setSendStatus(MessageConstants.SEND_FAILED);
        } else {
            row.setSendStatus(MessageConstants.SEND_PART_FAILED);
        }
    }
}
