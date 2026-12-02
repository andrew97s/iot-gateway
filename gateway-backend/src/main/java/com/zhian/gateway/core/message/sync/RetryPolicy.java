package com.zhian.gateway.core.message.sync;

/**
 * 推送失败后的自动重试节奏：指数退避，30 秒起步，每次翻倍，最长 30 分钟。
 * 默认最多 5 次时，重试发生在失败后约 0.5 / 1.5 / 3.5 / 7.5 / 15.5 分钟。
 */
public final class RetryPolicy {

    static final long BASE_MILLIS = 30_000L;
    static final long MAX_MILLIS = 30 * 60_000L;

    private RetryPolicy() {
    }

    /**
     * @param attemptsMade 已经重试过的次数（首次推送失败后为 0）
     * @return 距离下一次重试的等待时间
     */
    public static long backoffMillis(int attemptsMade) {
        int n = Math.max(0, attemptsMade);
        if (n >= 6) {
            // 30s * 2^6 已超过上限，直接封顶，避免移位溢出
            return MAX_MILLIS;
        }
        return Math.min(MAX_MILLIS, BASE_MILLIS << n);
    }
}
