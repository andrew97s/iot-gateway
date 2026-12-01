package com.zhian.gateway.presence.event;

import com.zhian.gateway.core.delivery.MessageDeliveryService;
import com.zhian.gateway.core.message.Message;
import com.zhian.gateway.core.message.MsgProcessContext;
import com.zhian.gateway.core.message.builder.MessageBuilder;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 状态变化之后再通知上级平台。报文处理线程里并入当前消息，定时巡检则单独投递。
 */
@Slf4j
@Component
public class DevicePresenceNotifier {

    private final IZaSysDeviceService deviceService;
    private final MessageDeliveryService deliveryService;

    public DevicePresenceNotifier(IZaSysDeviceService deviceService,
                                  @Lazy MessageDeliveryService deliveryService) {
        this.deviceService = deviceService;
        this.deliveryService = deliveryService;
    }

    @EventListener
    public void onChanged(DevicePresenceChangedEvent event) {
        if (!event.isNotify() || event.getDeviceId() == null) {
            return;
        }
        ZaSysDevice device = deviceService.selectZaSysDeviceById(event.getDeviceId());
        if (device == null) {
            return;
        }
        Message message = MessageBuilder.buildDeviceState(device, event.getStatus(), event.getReason());
        if (MsgProcessContext.isActive()) {
            MsgProcessContext.addMsg(message);
            return;
        }
        try {
            deliveryService.submitStandalone(message, null);
        } catch (Exception e) {
            log.error("推送设备在线状态失败: deviceId={}, status={}", event.getDeviceId(), event.getStatus(), e);
        }
    }
}
