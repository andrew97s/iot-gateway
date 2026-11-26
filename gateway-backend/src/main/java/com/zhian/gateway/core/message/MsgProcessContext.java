package com.zhian.gateway.core.message;

import com.alibaba.fastjson2.JSON;
import com.zhian.gateway.common.utils.spring.SpringUtils;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import com.zhian.gateway.third.common.bo.ProcessInfo;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Objects;

/**
 * 消息处置上下文：一次南向报文的处理过程。
 * 插件在处理开始时 start，处理中用 addMsg 追加产出的统一消息，结束时由基类 finishAndGet 取走并 clear。
 * 上下文绑定在线程上，接入线程都是复用的（Netty / Tomcat / MQ 消费线程），用完必须 clear。
 *
 * @author tongwenjin
 * @since 2026/7/30
 */
@Slf4j
public class MsgProcessContext {

    private static final ThreadLocal<ProcessInfo> threadLocal = new ThreadLocal<>();

    public static ProcessInfo getProcessInfo() {
        return threadLocal.get();
    }

    public static void setProcessInfo(ProcessInfo processInfo) {
        threadLocal.set(processInfo);
    }

    /** 当前线程是否处于一次消息处置过程中 */
    public static boolean isActive() {
        return threadLocal.get() != null;
    }

    public static void addMsg(Message message) {
        addMsg(Collections.singletonList(message));
    }

    public static void addMsg(List<Message> msgList) {
        ProcessInfo processInfo = threadLocal.get();
        if (processInfo == null) {
            log.error("添加消息失败,context未初始化!");
            return;
        }
        if (msgList == null) {
            return;
        }

        List<Message> msg = processInfo.getMsgList() == null ? new ArrayList<>() : new ArrayList<>(processInfo.getMsgList());
        Message first = null;
        for (Message item : msgList) {
            if (Objects.nonNull(item)) {
                msg.add(item);
                if (first == null) {
                    first = item;
                }
            }
        }

        // 填充设备信息
        if (processInfo.getDevice() == null && first != null
                && first.getDevice() != null && first.getDevice().getDeviceId() > 0) {
            try {
                IZaSysDeviceService deviceService = SpringUtils.getBean(IZaSysDeviceService.class);
                processInfo.setDevice(deviceService.selectZaSysDeviceById(first.getDevice().getDeviceId()));
            } catch (Exception e) {
                log.warn("补全消息设备信息失败: {}", e.getMessage());
            }
        }

        processInfo.setMsgList(msg);
    }

    public static List<Message> getMsg() {
        ProcessInfo processInfo = threadLocal.get();
        return processInfo == null ? null : processInfo.getMsgList();
    }

    public static ProcessInfo start(Object source, ZaSysPlatform platform) {
        ProcessInfo process = new ProcessInfo();

        process.setStartTime(new Date());
        process.setPlatform(platform);
        process.setContent(source instanceof String ? (String) source : JSON.toJSONString(source));

        threadLocal.set(process);
        return process;
    }

    public static ProcessInfo failed(String reason) {
        ProcessInfo processInfo = threadLocal.get();
        if (processInfo == null) {
            return null;
        }
        processInfo.setEndTime(new Date());
        processInfo.setHandleStatus("0");
        processInfo.setHandleResult(reason);

        return processInfo;
    }

    public static ProcessInfo finishAndGet() {
        ProcessInfo processInfo = threadLocal.get();
        if (processInfo == null) {
            return null;
        }
        processInfo.setEndTime(new Date());

        return processInfo;
    }

    /** 结束本次处置，解除与线程的绑定 */
    public static void clear() {
        threadLocal.remove();
    }
}
