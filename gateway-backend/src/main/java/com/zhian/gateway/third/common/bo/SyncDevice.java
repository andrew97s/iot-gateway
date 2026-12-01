package com.zhian.gateway.third.common.bo;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import lombok.Builder;
import lombok.Data;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 设备同步B0
 *
 * @author tongwenjin
 * @since 2024 /8/1
 */
@Data
@Builder
public class SyncDevice {

    Long id;

    /**
     * The Code.
     */
    String code;

    /**
     * The Name.
     */
    String name;

    /**
     * The Net.
     */
    String net;

    /**
     * The Model.
     */
    String model;

    /**
     * The Type code.
     */
    String typeCode;

    /**
     * The Pf code.
     */
    String pfCode;

    /**
     * The Wireless.
     */
    String wireless;

    /**
     * The Ip.
     */
    String ip;

    /**
     * 是否在线（1在线，0离线）。0 表示设备主动上报离线，不会上报离线的设备不要传 0。
     */
    String online;

    String channel;

    /**
     * 本条报文是心跳。只有心跳设备才会按超时判离线。
     */
    Boolean heartbeat;

    /**
     * 设备会不会主动上报离线。false 时忽略 online=0。
     */
    Boolean reportOffline;

    /**
     * 心跳超时秒数。配合 heartbeat=true 使用，空则默认 1 小时。
     */
    Integer heartbeatTimeoutSec;

    /**
     * The Remark.
     */
    String remark;
}
