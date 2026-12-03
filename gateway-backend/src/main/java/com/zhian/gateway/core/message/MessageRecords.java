package com.zhian.gateway.core.message;

import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.core.message.bo.Message;
import com.zhian.gateway.core.message.bo.MessageDevice;
import com.zhian.gateway.core.message.bo.MessageEnvelopes;
import com.zhian.gateway.core.message.bo.ProcessInfo;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysMessage;
import com.zhian.gateway.sys.service.impl.ZaUpstreamService;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

/**
 * 把一次南向处置拆成消息表的行。一行只对应一条统一消息，因此只对应一个设备、一个类型。
 */
public final class MessageRecords {

    private MessageRecords() {
    }

    public static List<ZaSysMessage> split(ProcessInfo info) {
        if (info == null) {
            return Collections.emptyList();
        }
        List<Message> items = new ArrayList<>();
        if (info.getMsgList() != null) {
            for (Message message : info.getMsgList()) {
                if (message != null) {
                    items.add(message);
                }
            }
        }
        if (items.isEmpty()) {
            return Collections.singletonList(build(info, null, true));
        }
        boolean single = items.size() == 1;
        List<ZaSysMessage> rows = new ArrayList<>(items.size());
        for (Message message : items) {
            rows.add(build(info, message, single));
        }
        return rows;
    }

    private static ZaSysMessage build(ProcessInfo info, Message message, boolean single) {
        ZaSysMessage row = new ZaSysMessage();
        row.setCreateTime(new Date());
        row.setContent(info.getContent());
        if (info.getStartTime() != null && info.getEndTime() != null) {
            row.setCostTime(info.getEndTime().getTime() - info.getStartTime().getTime());
        }

        String typeName = message != null && StringUtils.isNotEmpty(message.getType())
                ? message.getType() : info.getType();
        row.setType(MessageCodes.codeOf(typeName));

        // 只有一条时沿用调用方已经准备好的信封；多条时各自存自己的信封，不再打成数组
        if (single && StringUtils.isNotEmpty(info.getUnifiedContent())) {
            row.setUnifiedContent(info.getUnifiedContent());
        } else if (message != null) {
            row.setUnifiedContent(MessageEnvelopes.toJson(message));
        }

        applyDevice(row, info, message, single);
        applyPushStatus(row, info, single);
        return row;
    }

    /**
     * 设备只记主键。多设备时不能把处置上下文里的那一台套到每一行上。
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

        if (info.getPlatform() != null && StringUtils.isNotEmpty(info.getPlatform().getCode())) {
            row.setPfCode(info.getPlatform().getCode());
            return;
        }
        ZaSysDevice device = info.getDevice();
        if (device != null && deviceId != null && deviceId.equals(device.getId())) {
            row.setPfCode(device.getPfCode());
        }
    }

    /** 推送结果只属于这一次已经推完的单条消息；拆开后的多条由投递服务各自回写 */
    private static void applyPushStatus(ZaSysMessage row, ProcessInfo info, boolean single) {
        List<ZaUpstreamService.UpstreamPushResult> results = info.getPushResults();
        if (!single || results == null || results.isEmpty()) {
            return;
        }
        boolean allOk = results.stream().allMatch(ZaUpstreamService.UpstreamPushResult::isSuccess);
        row.setSendStatus(allOk ? 1 : 2);
    }
}
