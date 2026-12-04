package com.zhian.gateway.third.common.constants;

/**
 * 设备类型
 */
public class DeviceType {
    /**
     * 火灾报警主机
     */
    public static final String FAC = "FAC";
    /**
     * 用传
     */
    public static final String UITD = "UITD";

    /**
     * HRP网关
     */
    public static final String HRPWLG = "HRPWLG";

    /**
     * 视频网关
     */
    public static final String VAG = "VAG";

    /**
     * 摄像机
     */
    public static final String CAMERA = "camera";

    /**
     * 铭控VS33C设备
     */
    public static final String PUMP_VS33C = "WPCB";
    /**
     * 未识别控制器
     */
    public static final String UNDEFINED_CONTROLLER = "currencyController";

    /**
     * 未识别部件
     */
    public static final String UNDEFINED_COMPONENT = "currencyComponent";

    /**
     * 未识别物联网设备
     */
    public static final String UNDEFINED_NET_COMPONENT = "currencyNetComponent";

    /**
     * 判断是否用传代码
     *
     * @param code the code
     * @return the boolean
     */
    public static boolean isUITD(String code){
        return code.length() == 32 && code.startsWith("000000");
    }
}
