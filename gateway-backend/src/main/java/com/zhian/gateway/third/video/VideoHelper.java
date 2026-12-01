package com.zhian.gateway.third.video;

import com.alibaba.fastjson2.JSONObject;
import com.zhian.gateway.common.constant.Constants;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import com.zhian.gateway.third.common.bo.SyncDevice;
import com.zhian.gateway.third.common.constants.AlarmType;
import com.zhian.gateway.third.common.constants.DeviceType;
import com.zhian.gateway.third.common.util.DeviceUtil;
import com.zhian.gateway.third.jadebird.JadebirdInnerHandler;
import com.zhian.gateway.third.video.jinzhi.JinZhiHandler;
import com.zhian.gateway.third.video.vo.ZaFacility;
import com.zhian.gateway.third.video.vo.ZaGwatewayResult;
import com.zhian.gateway.third.vo.MqMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.List;

/**
 * 视频网关信息获取接口
 */
@Component
public class VideoHelper {

    @Autowired
    private RestTemplate restTemplate;

    /**
     * 获取已经配置的视频网关
     * @return
     */
    public ZaGwatewayResult listGateway(ZaSysPlatform zaSysPlatform, String modelName){
        String api = "http://"+zaSysPlatform.getIp()+":"+zaSysPlatform.getPort()+"/open/gateway/video?modelName="+modelName;
        return restTemplate.getForObject(api, ZaGwatewayResult.class);
    }
}
