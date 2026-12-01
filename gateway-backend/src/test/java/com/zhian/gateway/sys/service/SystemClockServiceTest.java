package com.zhian.gateway.sys.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 系统时间设置：目标时间的解析与下发给操作系统的命令。
 * 不真正改动本机时间。
 */
class SystemClockServiceTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    /** 2026-11-26 17:21:00 +08:00 */
    private static final long SAMPLE = Instant.parse("2026-11-26T09:21:00Z").toEpochMilli();

    @Test
    void timestampTakesPriorityOverDatetime() {
        long target = SystemClockService.resolveTarget(SAMPLE, "2020-01-01 00:00:00", SHANGHAI);
        assertEquals(SAMPLE, target);
    }

    @Test
    void datetimeIsInterpretedInGatewayTimezone() {
        long target = SystemClockService.resolveTarget(null, "2026-11-26 17:21:00", SHANGHAI);
        assertEquals(SAMPLE, target);
        // 数字型时间戳同样可用
        assertEquals(SAMPLE, SystemClockService.resolveTarget(SAMPLE * 1.0, null, SHANGHAI));
    }

    @Test
    void invalidOrOutOfRangeInputIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> SystemClockService.resolveTarget(null, null, SHANGHAI));
        assertThrows(IllegalArgumentException.class,
                () -> SystemClockService.resolveTarget(null, "2026/11/26 17:21:00", SHANGHAI));
        assertThrows(IllegalArgumentException.class,
                () -> SystemClockService.resolveTarget(null, "2026-02-31 00:00:00", SHANGHAI));
        assertThrows(IllegalArgumentException.class,
                () -> SystemClockService.resolveTarget("abc", null, SHANGHAI));
        assertThrows(IllegalArgumentException.class,
                () -> SystemClockService.resolveTarget(0L, null, SHANGHAI));
        assertThrows(IllegalArgumentException.class,
                () -> SystemClockService.resolveTarget(SystemClockService.MAX_MILLIS, null, SHANGHAI));
    }

    @Test
    void linuxCommandSetsLocalTimeAndWritesHardwareClock() {
        List<List<String>> commands = SystemClockService.commands("Linux", SAMPLE, SHANGHAI);

        assertEquals(2, commands.size());
        assertEquals("date", commands.get(0).get(0));
        assertEquals("2026-11-26 17:21:00", commands.get(0).get(2));
        assertEquals("hwclock", commands.get(1).get(0));
        assertTrue(commands.get(1).contains("-w"));
        // 时间作为独立参数传递，不进入 shell，特殊字符不会被执行
        assertFalse(String.join(" ", commands.get(0)).contains("&&"));
    }

    @Test
    void linuxCommandFollowsTheMachineTimezone() {
        ZoneId utc = ZoneOffset.UTC;
        List<String> command = SystemClockService.primaryCommand("Linux", SAMPLE, utc);

        String local = Instant.ofEpochMilli(SAMPLE).atZone(utc).format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss"));
        assertEquals(local, command.get(command.size() - 1));
        assertEquals("2026-11-26 09:21:00", command.get(command.size() - 1));
    }

    @Test
    void windowsCommandUsesTheTimestampOnly() {
        List<String> command = SystemClockService.primaryCommand("Windows 10", SAMPLE, SHANGHAI);

        assertEquals("powershell", command.get(0));
        String script = command.get(command.size() - 1);
        assertTrue(script.contains("Set-Date"));
        assertTrue(script.contains(String.valueOf(SAMPLE)));
        // 不包含任何可被用户输入影响的片段
        assertFalse(script.contains("2026-11-26"));
    }

    @Test
    void unsupportedOperatingSystemHasNoCommand() {
        assertTrue(SystemClockService.commands("Mac OS X", SAMPLE, SHANGHAI).isEmpty());
        assertTrue(SystemClockService.primaryCommand(null, SAMPLE, SHANGHAI).isEmpty());
    }

    @Test
    void ntpServerMustBeHostnameOrIpv4() {
        assertEquals(java.util.Collections.singletonList("ntp.aliyun.com"), SystemClockService.parseServers(" ntp.aliyun.com "));
        assertEquals(java.util.Arrays.asList("192.168.1.1", "ntp.aliyun.com"),
                SystemClockService.parseServers("192.168.1.1, ntp.aliyun.com"));
        assertThrows(IllegalArgumentException.class, () -> SystemClockService.parseServers(""));
        assertThrows(IllegalArgumentException.class, () -> SystemClockService.parseServers("ntp.aliyun.com|reboot"));
        assertThrows(IllegalArgumentException.class, () -> SystemClockService.parseServers("$(reboot)"));
        assertThrows(IllegalArgumentException.class, () -> SystemClockService.parseServers("-oPool.ntp.org"));
        assertThrows(IllegalArgumentException.class, () -> SystemClockService.parseServers("a b c d"));
    }

    @Test
    void linuxNtpEnableWritesTimesyncdAndTurnsNtpOn() {
        SystemClockService.NtpPlan plan = SystemClockService.planNtp("Linux", true,
                java.util.Collections.singletonList("ntp.aliyun.com"));

        assertEquals(SystemClockService.TIMESYNCD_FILE, plan.configPath);
        assertEquals("[Time]\nNTP=ntp.aliyun.com\n", plan.configBody);
        assertEquals("true", plan.required.get(0).get(2));
        assertTrue(plan.before.get(0).contains(SystemClockService.TIMESYNCD_DIR));
        // 服务器只出现在配置正文里，不进入 shell
        assertFalse(String.join(" ", plan.required.get(0)).contains("ntp.aliyun.com"));
    }

    @Test
    void linuxNtpDisableOnlyTurnsTheSwitchOff() {
        SystemClockService.NtpPlan plan = SystemClockService.planNtp("Linux", false, java.util.Collections.emptyList());

        assertEquals(null, plan.configPath);
        assertEquals(java.util.Collections.singletonList("timedatectl"), java.util.Collections.singletonList(plan.required.get(0).get(0)));
        assertEquals("false", plan.required.get(0).get(2));
        assertTrue(plan.optional.isEmpty());
    }

    @Test
    void windowsNtpUsesTheServerAsOneArgument() {
        SystemClockService.NtpPlan plan = SystemClockService.planNtp("Windows 10", true,
                java.util.Arrays.asList("ntp.aliyun.com", "192.168.1.1"));

        String peer = plan.required.get(0).get(2);
        assertTrue(peer.startsWith("/manualpeerlist:"));
        assertTrue(peer.contains("ntp.aliyun.com"));
        assertTrue(peer.contains("192.168.1.1"));
        assertFalse(peer.contains("&"));

        SystemClockService.NtpPlan off = SystemClockService.planNtp("Windows 10", false, java.util.Collections.emptyList());
        assertEquals("/syncfromflags:no", off.required.get(0).get(2));
        assertTrue(SystemClockService.planNtp("Mac OS X", true, java.util.Collections.singletonList("pool.ntp.org")) == null);
    }

    @Test
    void allowedRangeCoversTwentyYearsEitherSide() {
        LocalDateTime min = LocalDateTime.ofInstant(Instant.ofEpochMilli(SystemClockService.MIN_MILLIS), ZoneOffset.UTC);
        LocalDateTime max = LocalDateTime.ofInstant(Instant.ofEpochMilli(SystemClockService.MAX_MILLIS), ZoneOffset.UTC);
        assertEquals(2020, min.getYear());
        assertEquals(2100, max.getYear());
    }
}
