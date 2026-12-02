package com.zhian.gateway.core.presence;

/**
 * 在线/离线判定策略类。
 * <p>
 * 1.有心跳的设备：心跳或报文维持在线，超过阈值记为离线，原因是心跳超时。
 * 2. 没有心跳的设备：静默不离线。收到报文记为在线，原因是收到通讯。
 * 3. 会主动上报离线的设备：上报立即离线，原因是设备上报离线。
 * 4. 不会上报离线的设备：忽略离线上报。
 * 5. 链路断开与有没有心跳无关，直接离线。
 */
public final class DevicePresencePolicy {

    public static final int DEFAULT_TIMEOUT_SEC = 3600;

    public static final String ONLINE = "1";
    public static final String OFFLINE = "0";

    private DevicePresencePolicy() {
    }

    public static Decision decide(Snapshot snapshot, PresenceSignal signal, String reason, long nowMillis) {
        Snapshot snap = snapshot == null ? Snapshot.unknown() : snapshot;
        switch (signal) {
            case HEARTBEAT:
                return reachOnline(snap, text(reason, "收到心跳"), true, Boolean.TRUE, null);
            case COMMUNICATION:
                return reachOnline(snap, text(reason, "收到通讯"), Boolean.TRUE.equals(snap.heartbeat), null, null);
            case EXPLICIT_ONLINE:
                return reachOnline(snap, text(reason, "设备上报在线"), true, null, null);
            case MANUAL_ONLINE:
                return reachOnline(snap, text(reason, "手动修改"), true, null, null);
            case EXPLICIT_OFFLINE:
                if (Boolean.FALSE.equals(snap.reportOffline)) {
                    return Decision.none();
                }
                return goOffline(snap, text(reason, "设备上报离线"), null, Boolean.TRUE);
            case MANUAL_OFFLINE:
                return goOffline(snap, text(reason, "手动修改"), null, null);
            case LINK_DOWN:
                return goOffline(snap, text(reason, "链路断开"), null, null);
            case HEARTBEAT_LOST:
                if (Boolean.FALSE.equals(snap.heartbeat)) {
                    return Decision.none();
                }
                return goOffline(snap, text(reason, "心跳超时"), null, null);
            case TIMEOUT:
                if (!Boolean.TRUE.equals(snap.heartbeat)) {
                    return Decision.none();
                }
                int sec = snap.timeoutSec > 0 ? snap.timeoutSec : DEFAULT_TIMEOUT_SEC;
                if (snap.lastSignalMillis == null || nowMillis - snap.lastSignalMillis < sec * 1000L) {
                    return Decision.none();
                }
                return goOffline(snap, text(reason, "心跳超时"), null, null);
            default:
                return Decision.none();
        }
    }

    private static Decision reachOnline(Snapshot snap, String reason, boolean refresh,
                                        Boolean learnHeartbeat, Boolean learnReportOffline) {
        boolean changed = !ONLINE.equals(snap.online);
        return new Decision(changed ? ONLINE : null, refresh, changed, reason, learnHeartbeat, learnReportOffline);
    }

    private static Decision goOffline(Snapshot snap, String reason,
                                      Boolean learnHeartbeat, Boolean learnReportOffline) {
        boolean changed = !OFFLINE.equals(snap.online);
        return new Decision(changed ? OFFLINE : null, false, changed, reason, learnHeartbeat, learnReportOffline);
    }

    private static String text(String reason, String fallback) {
        if (reason == null) {
            return fallback;
        }
        String trimmed = reason.trim();
        return trimmed.isEmpty() ? fallback : trimmed;
    }

    public static final class Snapshot {
        public final String online;
        public final Boolean heartbeat;
        public final Boolean reportOffline;
        public final int timeoutSec;
        public final Long lastSignalMillis;

        public Snapshot(String online, Boolean heartbeat, Boolean reportOffline, int timeoutSec, Long lastSignalMillis) {
            this.online = online;
            this.heartbeat = heartbeat;
            this.reportOffline = reportOffline;
            this.timeoutSec = timeoutSec;
            this.lastSignalMillis = lastSignalMillis;
        }

        public static Snapshot unknown() {
            return new Snapshot(null, null, null, 0, null);
        }
    }

    public static final class Decision {
        /** 变化后的状态。null 表示状态不变。 */
        public final String online;
        /** 是否把本次信号时间当作最近一次存活时间。 */
        public final boolean refreshSignal;
        public final boolean recordHistory;
        public final String reason;
        /** null 表示不改能力。只在原来未配置时写入。 */
        public final Boolean learnHeartbeat;
        public final Boolean learnReportOffline;

        public Decision(String online, boolean refreshSignal, boolean recordHistory, String reason,
                        Boolean learnHeartbeat, Boolean learnReportOffline) {
            this.online = online;
            this.refreshSignal = refreshSignal;
            this.recordHistory = recordHistory;
            this.reason = reason;
            this.learnHeartbeat = learnHeartbeat;
            this.learnReportOffline = learnReportOffline;
        }

        public static Decision none() {
            return new Decision(null, false, false, null, null, null);
        }
    }
}
