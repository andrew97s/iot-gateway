package com.zhian.gateway.core.message.bo;

import com.zhian.gateway.common.utils.spring.SpringUtils;
import com.zhian.gateway.system.service.ISysConfigService;

/**
 * 网关身份：统一消息信封里的 gatewayCode。
 * 取自系统参数 gateway.code（设置页“网关编码”），短时缓存，避免每条消息都查配置。
 */
public final class GatewayIdentity {

    public static final String CONFIG_KEY = "gateway.code";
    public static final String DEFAULT_CODE = "GW-0001";

    private static final long CACHE_MILLIS = 30_000L;

    private static volatile String cached;
    private static volatile long expireAt;
    private static volatile String fixed;

    private GatewayIdentity() {
    }

    public static String code() {
        String pinned = fixed;
        if (pinned != null) {
            return pinned;
        }
        long now = System.currentTimeMillis();
        String value = cached;
        // 第二个条件：系统时间被往回调时缓存也照常过期
        if (value != null && now < expireAt && expireAt - now <= CACHE_MILLIS) {
            return value;
        }
        value = load();
        cached = value;
        expireAt = now + CACHE_MILLIS;
        return value;
    }

    /** 设置页保存网关编码后调用，下一条消息立即使用新编码 */
    public static void refresh() {
        expireAt = 0L;
    }

    /** 固定网关编码（单元测试或无 Spring 环境使用）；传 null 恢复读取配置 */
    public static void fix(String code) {
        fixed = code;
    }

    private static String load() {
        try {
            String value = SpringUtils.getBean(ISysConfigService.class).selectConfigByKey(CONFIG_KEY);
            return value == null || value.trim().isEmpty() ? DEFAULT_CODE : value.trim();
        } catch (Exception e) {
            // 配置服务不可用时沿用上一次的值，保证同一网关的编码不会中途变化
            return cached != null ? cached : DEFAULT_CODE;
        }
    }
}
