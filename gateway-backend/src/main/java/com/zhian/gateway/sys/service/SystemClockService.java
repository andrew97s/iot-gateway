package com.zhian.gateway.sys.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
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
        Process process = null;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            process.getOutputStream().close();
            if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new ExecResult(-1, "命令执行超时");
            }
            return new ExecResult(process.exitValue(), readOutput(process.getInputStream()));
        } catch (IOException e) {
            return new ExecResult(-1, "无法执行 " + command.get(0) + "：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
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
