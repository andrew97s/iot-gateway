package com.zhian.gateway.api.service.impl;

import com.github.pagehelper.PageHelper;
import com.zhian.gateway.api.domain.VideoRequest;
import com.zhian.gateway.api.service.IDeviceService;
import com.zhian.gateway.common.core.cache.Cache;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.exception.ServiceException;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.common.utils.spring.SpringUtils;
import com.zhian.gateway.common.utils.uuid.SnowflakeIdWorker;
import com.zhian.gateway.consts.CascadeConst;
import com.zhian.gateway.consts.MessageConstants;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import com.zhian.gateway.sys.service.IZaSysMessageService;
import com.zhian.gateway.sys.service.IZaSysPlatformService;
import com.zhian.gateway.third.ThirdApplicationRunner;
import com.zhian.gateway.third.ThirdHandler;
import com.zhian.gateway.third.common.bo.ProcessInfo;
import com.zhian.gateway.third.gw.MessageSyncHandler;
import com.zhian.gateway.core.message.Message;
import com.zhian.gateway.core.message.MessageEnvelopes;
import com.zhian.gateway.core.message.builder.MessageBuilder;
import com.zhian.gateway.third.vo.ControlVo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 设备接口
 */
@Service
@Slf4j
public class DeviceServiceImpl implements IDeviceService {
    public static final String CACHE_KEY = "device_push";
    public static final Long PUSH_PERIOD = 60 * 60 * 1000L;
    @Autowired
    private IZaSysDeviceService deviceService;
    @Autowired
    private IZaSysPlatformService zaSysPlatformService;
    @Autowired
    private IZaSysMessageService messageService;
    @Autowired
    private Cache cache;

    @Override
    public R playUrl(VideoRequest videoRequest) {
        ControlVo controlVo = new ControlVo();
        controlVo.setEventId(SnowflakeIdWorker.getInstance().nextStringId());
        controlVo.setDeviceId(videoRequest.getDeviceId());
        controlVo.setCommand(ControlVo.CMD_STREAM);
        controlVo.setValue(videoRequest.getProtocol()+"_"+videoRequest.getVideoType());

        return control(controlVo);
    }


    /**
     * 反向控制
     * @param controlVo
     * @return
     */
    public R control(ControlVo controlVo){
        ZaSysDevice zaSysDevice = null;
        if(controlVo.getDeviceId() != null){
            zaSysDevice = deviceService.selectZaSysDeviceById(controlVo.getDeviceId());
        }
        if(zaSysDevice == null && controlVo.getCode() != null){
            zaSysDevice = deviceService.selectZaSysDeviceByCode(controlVo.getCode(), controlVo.getNet());
        }
        if(zaSysDevice == null){
            throw new ServiceException("操作失败,反控设备("+controlVo.getCode()+")不存在!");
        }
        if(StringUtils.isEmpty(controlVo.getCommand())){
            throw new ServiceException("操作失败,未指定反控指令!");
        }
        controlVo.setDevice(zaSysDevice);
        // 每次反控都有指令ID：调用方未传时由网关生成，用于日志对账和级联结果回查
        if(StringUtils.isEmpty(controlVo.getEventId())){
            controlVo.setEventId(SnowflakeIdWorker.getInstance().nextStringId());
        }

        log.info("device control: commandId={}, device={}, command={}, value={}",
                controlVo.getEventId(), zaSysDevice.getCode(), controlVo.getCommand(), controlVo.getValue());
        //先判断是否是级联设备
        if(zaSysDevice.getCascadeId() == null || zaSysDevice.getCascadeId().intValue() == 0){
            //非级联设备
            ZaSysPlatform zaSysPlatform = zaSysPlatformService.selectZaSysPlatformByCode(zaSysDevice.getPfCode());
            if(zaSysPlatform == null){
                return R.error("未找到设备所属的接入插件");
            }
            ThirdHandler handler = ThirdApplicationRunner.getHandler(zaSysPlatform.getCode());
            if (handler == null) {
                return R.error("插件未运行，无法下发控制");
            }
            return handler.control(controlVo);
        }else{
            //级联设备
            ThirdHandler cascade = ThirdApplicationRunner.getHandler(CascadeConst.PLATFORM_CODE);
            if (cascade == null) {
                return R.error("级联插件未运行，无法下发控制");
            }
            cascade.control(controlVo);
            try {
                for (int i = 0; i < 10; i++) {
                    Thread.sleep(300);
                    R result = cache.getCacheMapValue(CascadeConst.CACHE_MAP_KEY, controlVo.getEventId());
                    if(result != null){
                        return result;
                    }
                }
            }catch (InterruptedException e){
                Thread.currentThread().interrupt();
                return R.error("接口无响应");
            }catch (Exception e){
                log.error("等待级联反控结果失败: commandId={}", controlVo.getEventId(), e);
                return R.error("接口无响应");
            }
            return R.error("接口超时");
        }
    }


    /**
     * 强制推送设备信息进行同步
     * @param zaSysDevice
     * @return
     */
    @Override
    public R push(ZaSysDevice zaSysDevice, List<String> upstreamCodes){
        List<String> codes = upstreamCodes == null ? Collections.emptyList() : upstreamCodes;
        Runnable job = () -> {
            int page = 1;
            int limit = 3;
            MessageSyncHandler gatewayHandler = SpringUtils.getBean("gatewayHandler", MessageSyncHandler.class);
            Map<String, ZaSysPlatform> platformMap = zaSysPlatformService.selectZaSysPlatformList(new ZaSysPlatform())
                    .stream().collect(Collectors.toMap(ZaSysPlatform::getCode, ZaSysPlatform->ZaSysPlatform));
            try{
                while(true){
                    PageHelper.startPage(page, limit);
                    List<ZaSysDevice> list = deviceService.selectZaSysDeviceList(zaSysDevice);
                    if(StringUtils.isEmpty(list)){
                        break;
                    }
                    for(ZaSysDevice sysDevice:list){
                        ZaSysPlatform zaSysPlatform = platformMap.get(sysDevice.getPfCode());
                        if(zaSysPlatform == null){
                            log.error("未找到平台 {} 信息", sysDevice.getPfCode());
                        }else {
                            // 设备档案同步与插件上报的设备消息使用同一种统一信封
                            Message message = MessageBuilder.buildDevice(
                                    sysDevice, MessageConstants.MSG_TYPE_DEVICE_ADD, "人工同步设备档案");
                            String json = MessageEnvelopes.toJson(message);
                            // 人工操作：忽略通道熔断，立即推送并记录结果
                            List<MessageSyncHandler.UpstreamPushResult> results =
                                    gatewayHandler.pushToUpstreams(json, codes, true);
                            ProcessInfo info = new ProcessInfo();
                            Date now = new Date();
                            info.setDevice(sysDevice);
                            info.setPlatform(zaSysPlatform);
                            info.setStartTime(now);
                            info.setEndTime(now);
                            info.setType(MessageConstants.MSG_TYPE_DEVICE_ADD);
                            info.setContent(json);
                            info.setUnifiedContent(json);
                            info.setMsgList(Collections.singletonList(message));
                            info.setPushResults(results);
                            messageService.log(info);
                        }
                    }
                    if(list.size() < limit){
                        break;
                    }
                    page++;
                    Thread.sleep(1000);
                }
            }catch (Exception e){
                log.error("设备同步失败", e);
            }
        };
        if (zaSysDevice != null && StringUtils.isNotEmpty(zaSysDevice.getCode())) {
            job.run();
            return R.success("设备信息已推送");
        }
        new Thread(job).start();
        return R.success("设备信息开始推送中");
    }

}
