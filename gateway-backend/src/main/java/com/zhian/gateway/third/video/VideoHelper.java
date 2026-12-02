package com.zhian.gateway.third.video;

import com.zhian.gateway.sys.domain.ZaSysPlatform;
import com.zhian.gateway.third.video.vo.ZaGwatewayResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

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
