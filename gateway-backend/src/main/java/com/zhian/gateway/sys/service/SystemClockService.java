package com.zhian.gateway.sys.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 网关宿主机系统时间的读取与设置。
 *
 * 边缘网关常部署在不通外网、没有校时服务的现场，需要能在管理页上直接校时。
 * 设置时间通过操作系统命令完成（Linux: date / hwclock，Windows: Set-Date），
 * 命令参数全部由本类根据时间戳生成，不拼接任何外部输入。
 */
@Slf4j
@Component
public class SystemClockService {

    /** 允许设置的时间范围，挡掉明显填错的值 */
    static final long MIN_MILLIS = LocalDateTime.of(2020, 1, 1, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli();
    static final long MAX_MILLIS = LocalDateTime.of(2100, 1, 1, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli();

    /** 设置后允许的误差；超出说明时间没有真正生效 */
    private static final long VERIFY_TOLERANCE_MILLIS = 3000L;
    private static final long COMMAND_TIMEOUT_SECONDS = 10L;
    private static final int NTP_SERVER_LIMIT = 3;
    /** systemd-timesyncd 的网关专用配置，不改发行版自带的主配置 */
    static final String TIMESYNCD_DIR = "/etc/systemd/timesyncd.conf.d";
    static final String TIMESYNCD_FILE = TIMESYNCD_DIR + "/gateway.conf";
    private static final Pattern NTP_HOST = Pattern.compile(
            "(?i)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)*[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final Pattern NTP_IPV4 = Pattern.compile(
            "(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?:\\.(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}");

    private static final DateTimeFormatter FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);

    /** 当前系统时间与时区 */
    public Map<String, Object> now() {
        ZonedDateTime now = ZonedDateTime.now();
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("timestamp", now.toInstant().toEpochMilli());
        info.put("datetime", now.format(FORMAT));
        info.put("timezone", now.getZone().getId());
        info.put("utcOffset", formatOffset(now.getOffset()));
        info.put("utcOffsetMinutes", now.getOffset().getTotalSeconds() / 60);
        info.put("os", System.getProperty("os.name", ""));
        info.put("supported", !commands(System.getProperty("os.name", ""), now.toInstant().toEpochMilli(), now.getZone()).isEmpty());
        return info;
    }

    /**
     * 解析要设置的目标时间。
     *
     * @param timestamp 毫秒时间戳（优先；与时区无关，用于“与本机时间同步”）
     * @param datetime  yyyy-MM-dd HH:mm:ss，按网关所在时区理解（用于手动指定）
     * @throws IllegalArgumentException 参数缺失、格式不对或超出允许范围
     */
    public static long resolveTarget(Object timestamp, Object datetime, ZoneId zone) {
        long target;
        if (timestamp != null && !String.valueOf(timestamp).trim().isEmpty()) {
            try {
                target = timestamp instanceof Number
                        ? ((Number) timestamp).longValue()
                        : Long.parseLong(String.valueOf(timestamp).trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("时间戳格式不正确");
            }
        } else if (datetime != null && !String.valueOf(datetime).trim().isEmpty()) {
            try {
                target = LocalDateTime.parse(String.valueOf(datetime).trim(), FORMAT).atZone(zone).toInstant().toEpochMilli();
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("时间格式不正确，应为 yyyy-MM-dd HH:mm:ss");
            }
        } else {
            throw new IllegalArgumentException("请指定要设置的时间");
        }
        if (target < MIN_MILLIS || target >= MAX_MILLIS) {
            throw new IllegalArgumentException("时间超出允许范围（2020 年 ~ 2099 年）");
        }
        return target;
    }

    /**
     * 设置系统时间所需的命令。第一条必须成功；其余（写硬件时钟）尽力执行。
     * 不支持的操作系统返回空列表。
     */
    static List<List<String>> commands(String osName, long targetMillis, ZoneId zone) {
        String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        List<List<String>> commands = new ArrayList<>();
        if (os.contains("linux")) {
            String local = Instant.ofEpochMilli(targetMillis).atZone(zone).format(FORMAT);
            commands.add(Arrays.asList("date", "-s", local));
            // 写入硬件时钟，否则断电重启后时间会回到原值
            commands.add(Arrays.asList("hwclock", "-w"));
        } else if (os.contains("windows")) {
            commands.add(Arrays.asList("powershell", "-NoProfile", "-NonInteractive", "-Command",
                    "Set-Date -Date ([DateTimeOffset]::FromUnixTimeMilliseconds(" + targetMillis + ").LocalDateTime) | Out-Null"));
        }
        return commands;
    }

    /**
     * 把系统时间设置为目标时间。
     *
     * @return 需要提示给用户的注意事项；一切正常返回 null
     * @throws IllegalStateException 设置失败（不支持、权限不足、被校时服务改回等）
     */
    public synchronized String apply(long targetMillis) {
        String osName = System.getProperty("os.name", "");
        boolean linux = osName.toLowerCase(Locale.ROOT).contains("linux");
        List<List<String>> commands = commands(osName, targetMillis, ZoneId.systemDefault());
        if (commands.isEmpty()) {
            throw new IllegalStateException("当前操作系统（" + osName + "）不支持在页面上设置系统时间");
        }
        String before = ZonedDateTime.now().format(FORMAT);
        long startNanos = System.nanoTime();

        ExecResult result = run(commands.get(0), linux);
        if (!result.ok()) {
            throw new IllegalStateException("设置系统时间失败：" + result.reason() + "。" + (linux
                    ? "请确认网关以 root 运行，或已为运行账号配置 date、hwclock 的免密 sudo"
                    : "请确认网关服务以管理员身份运行"));
        }
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
        long drift = Math.abs(System.currentTimeMillis() - (targetMillis + elapsed));
        if (drift > VERIFY_TOLERANCE_MILLIS) {
            throw new IllegalStateException("命令已执行，但系统时间没有变成设定值（相差约 " + drift / 1000
                    + " 秒），可能被自动校时服务改回，请先关闭自动校时");
        }
        log.warn("系统时间已由 {} 调整为 {}", before, ZonedDateTime.now().format(FORMAT));

        String note = null;
        for (List<String> extra : commands.subList(1, commands.size())) {
            ExecResult extraResult = run(extra, linux);
            if (!extraResult.ok()) {
                note = "系统时间已生效，但写入硬件时钟失败（" + extraResult.reason() + "），设备断电重启后时间可能恢复原值";
                log.warn("{}: {}", String.join(" ", extra), extraResult.reason());
            }
        }
        return note;
    }

    /**
     * 校验 NTP 服务器。只接受主机名或 IPv4，最多 3 个，逗号或空格分隔。
     *
     * @throws IllegalArgumentException 为空、过多或含有不能出现在命令和配置文件里的字符
     */
    public static List<String> parseServers(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("请填写 NTP 服务器");
        }
        String[] parts = text.split("[,;\\s]+");
        List<String> servers = new ArrayList<>();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (part.length() > 253 || (!NTP_HOST.matcher(part).matches() && !NTP_IPV4.matcher(part).matches())) {
                throw new IllegalArgumentException("NTP 服务器「" + part + "」格式不正确，请填写主机名或 IPv4 地址");
            }
            servers.add(part);
        }
        if (servers.isEmpty()) {
            throw new IllegalArgumentException("请填写 NTP 服务器");
        }
        if (servers.size() > NTP_SERVER_LIMIT) {
            throw new IllegalArgumentException("最多填写 " + NTP_SERVER_LIMIT + " 个 NTP 服务器");
        }
        return servers;
    }

    /**
     * 开启或关闭操作系统的 NTP 自动校时。
     * Linux 写入 timesyncd 配置并打开 systemd 网络校时；Windows 交给 w32tm。
     *
     * @param servers 仅在 enabled 时使用，须先经过 {@link #parseServers}
     * @return 需要提示给用户的注意事项；一切正常返回 null
     */
    public synchronized String applyNtp(boolean enabled, List<String> servers) {
        String osName = System.getProperty("os.name", "");
        boolean linux = osName.toLowerCase(Locale.ROOT).contains("linux");
        NtpPlan plan = planNtp(osName, enabled, servers == null ? Collections.emptyList() : servers);
        if (plan == null) {
            throw new IllegalStateException("当前操作系统（" + osName + "）不支持在页面上设置 NTP 校时");
        }
        for (List<String> command : plan.before) {
            ExecResult result = run(command, linux);
            if (!result.ok()) {
                throw new IllegalStateException("NTP 校时设置失败：" + result.reason());
            }
        }
        if (plan.configPath != null) {
            writeSystemFile(plan.configPath, plan.configBody, linux);
        }
        for (List<String> command : plan.required) {
            ExecResult result = run(command, linux);
            if (!result.ok()) {
                throw new IllegalStateException("NTP 校时设置失败：" + result.reason() + "。" + (linux
                        ? "请确认网关以 root 运行，或已为 timedatectl、systemctl 配置免密 sudo"
                        : "请确认网关服务以管理员身份运行"));
            }
        }
        String note = null;
        for (List<String> command : plan.optional) {
            ExecResult result = run(command, linux);
            if (!result.ok() && !harmless(result.reason())) {
                note = "NTP 已" + (enabled ? "开启" : "关闭") + "，但同步服务未能立即重启（" + result.reason() + "）";
                log.warn("{}: {}", String.join(" ", command), result.reason());
            }
        }
        log.info("NTP 自动校时已{}", enabled ? "开启：" + String.join(" ", servers == null ? Collections.emptyList() : servers) : "关闭");
        return note;
    }

    /**
     * 操作系统是否已经和 NTP 服务器对齐。读不到（没有 timedatectl、权限不足）时返回 null，不影响页面。
     */
    public Boolean ntpSynchronized() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.contains("linux")) {
            return null;
        }
        ExecResult result = exec(Arrays.asList("timedatectl", "show", "-p", "NTPSynchronized", "--value"), 3);
        if (!result.ok()) {
            return null;
        }
        String value = result.output.trim().toLowerCase(Locale.ROOT);
        if ("yes".equals(value)) {
            return Boolean.TRUE;
        }
        if ("no".equals(value)) {
            return Boolean.FALSE;
        }
        return null;
    }

    /** 某个操作系统上开启或关闭 NTP 要执行的步骤。不支持的系统返回 null。 */
    static NtpPlan planNtp(String osName, boolean enabled, List<String> servers) {
        String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
        if (os.contains("linux")) {
            if (!enabled) {
                return new NtpPlan(
                        Collections.emptyList(),
                        null,
                        null,
                        Collections.singletonList(Arrays.asList("timedatectl", "set-ntp", "false")),
                        Collections.emptyList());
            }
            return new NtpPlan(
                    Collections.singletonList(Arrays.asList("mkdir", "-p", TIMESYNCD_DIR)),
                    TIMESYNCD_FILE,
                    "[Time]\nNTP=" + String.join(" ", servers) + "\n",
                    Collections.singletonList(Arrays.asList("timedatectl", "set-ntp", "true")),
                    Collections.singletonList(Arrays.asList("systemctl", "restart", "systemd-timesyncd")));
        }
        if (os.contains("windows")) {
            if (!enabled) {
                return new NtpPlan(
                        Collections.emptyList(),
                        null,
                        null,
                        Collections.singletonList(Arrays.asList("w32tm", "/config", "/syncfromflags:no", "/update")),
                        Collections.emptyList());
            }
            return new NtpPlan(
                    Collections.emptyList(),
                    null,
                    null,
                    Collections.singletonList(Arrays.asList(
                            "w32tm", "/config", "/manualpeerlist:" + String.join(" ", servers), "/syncfromflags:manual", "/update")),
                    Arrays.asList(
                            Arrays.asList("net", "start", "w32time"),
                            Arrays.asList("w32tm", "/resync")));
        }
        return null;
    }

    /** 服务已在运行之类的结果，不算失败 */
    private static boolean harmless(String output) {
        String text = output == null ? "" : output.toLowerCase(Locale.ROOT);
        return text.contains("already") || text.contains("已经") || text.contains("1056") || text.contains("2182");
    }

    private static void writeSystemFile(String path, String body, boolean linux) {
        Path file = Paths.get(path);
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.write(file, body.getBytes(StandardCharsets.UTF_8));
            return;
        } catch (IOException direct) {
            if (!linux) {
                throw new IllegalStateException("写入 NTP 配置失败：" + direct.getMessage());
            }
        }
        ExecResult tee = execWithInput(Arrays.asList("sudo", "-n", "tee", path), body, COMMAND_TIMEOUT_SECONDS);
        if (!tee.ok()) {
            throw new IllegalStateException("写入 NTP 配置失败：" + tee.reason() + "。请确认网关以 root 运行，或已配置免密 sudo");
        }
    }

    /** 执行命令；Linux 下直接执行失败时再用免密 sudo 试一次 */
    private static ExecResult run(List<String> command, boolean linux) {
        ExecResult result = exec(command);
        if (!result.ok() && linux) {
            List<String> sudo = new ArrayList<>(command.size() + 2);
            sudo.add("sudo");
            sudo.add("-n");
            sudo.addAll(command);
            ExecResult viaSudo = exec(sudo);
            if (viaSudo.ok()) {
                return viaSudo;
            }
        }
        return result;
    }

    private static ExecResult exec(List<String> command) {
        return exec(command, COMMAND_TIMEOUT_SECONDS);
    }

    private static ExecResult exec(List<String> command, long timeoutSeconds) {
        return execWithInput(command, null, timeoutSeconds);
    }

    private static ExecResult execWithInput(List<String> command, String input, long timeoutSeconds) {
        Process process = null;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            if (input == null) {
                process.getOutputStream().close();
            } else {
                process.getOutputStream().write(input.getBytes(StandardCharsets.UTF_8));
                process.getOutputStream().close();
            }
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new ExecResult(-1, "命令执行超时");
            }
            return new ExecResult(process.exitValue(), readOutput(process.getInputStream()));
        } catch (IOException e) {
            return new ExecResult(-1, "无法执行 " + command.get(0) + "：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            return new ExecResult(-1, "命令执行被中断");
        }
    }

    private static String readOutput(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[512];
        int n;
        while (buffer.size() < 2048 && (n = in.read(chunk)) > 0) {
            buffer.write(chunk, 0, n);
        }
        return new String(buffer.toByteArray(), Charset.defaultCharset()).trim();
    }

    private static String formatOffset(ZoneOffset offset) {
        return "Z".equals(offset.getId()) ? "+00:00" : offset.getId();
    }

    /** 一次 NTP 设置要做的事：写配置文件，以及必须成功和尽力而为的命令 */
    static final class NtpPlan {
        final List<List<String>> before;
        final String configPath;
        final String configBody;
        final List<List<String>> required;
        final List<List<String>> optional;

        NtpPlan(List<List<String>> before, String configPath, String configBody,
                List<List<String>> required, List<List<String>> optional) {
            this.before = before;
            this.configPath = configPath;
            this.configBody = configBody;
            this.required = required;
            this.optional = optional;
        }
    }

    /** 测试用：只读视图 */
    static List<String> primaryCommand(String osName, long targetMillis, ZoneId zone) {
        List<List<String>> commands = commands(osName, targetMillis, zone);
        return commands.isEmpty() ? Collections.emptyList() : commands.get(0);
    }

    private static final class ExecResult {
        private final int exitCode;
        private final String output;

        ExecResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output == null ? "" : output;
        }

        boolean ok() {
            return exitCode == 0;
        }

        String reason() {
            return output.isEmpty() ? "命令退出码 " + exitCode : output;
        }
    }
}
