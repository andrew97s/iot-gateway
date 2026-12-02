package com.zhian.gateway.core.plugin;

import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.sys.domain.ZaSysPlatform;
import com.zhian.gateway.third.vo.ControlVo;

/**
 * 第三方接口启停控制器
 */
public interface ThirdHandler {
    /**
     * 启动对接
     *
     * @param platform the za sys platform
     * @return the boolean
     */
    boolean start(ZaSysPlatform platform);

    /**
     * 停止对接
     *
     * @return the boolean
     */
    boolean stop();

    /**
     * 确认第三方对接服务是否正常
     *
     * @return boolean
     */
    boolean isAlive();

    /**
     * 插件对接的平台代码
     *
     * @return platform code
     */
    String getCode();

    /**
     * 反向控制
     *
     * @param controlVo the control vo
     * @return ajax result
     */
    R control(ControlVo controlVo);

    /**
     * 处理接收到的消息
     *
     * @param msgObj the msg obj
     */
    void handle(Object msgObj);
}
