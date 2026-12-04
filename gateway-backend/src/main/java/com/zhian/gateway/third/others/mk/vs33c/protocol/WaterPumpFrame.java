package com.zhian.gateway.third.others.mk.vs33c.protocol;

import com.zhian.gateway.third.others.mk.vs33c.WaterPumpConsts;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 水系统协议帧。
 * <pre>
 * 0-1   帧头 0x3D 0x3D
 * 2-3   业务流水号，小端
 * 4     主版本
 * 5     子版本
 * 6     是否加密，1 加密
 * 7     加密字，作为源地址下标
 * 8-23  源地址 PSN，16 字节
 * 24-25 应用数据单元长度，小端
 * 26    命令字（不计入长度，不参与加密）
 * 27    应用数据单元，加密时按字节异或
 * 27+L  校验和，对 buf[2] 到校验和前一字节求和取低 8 位
 * 末两字节 0x25 0x25
 * </pre>
 */
@Slf4j
@Getter
public class WaterPumpFrame {

    private byte[] raw;

    private int serial;

    private int major;

    private int minor;

    private boolean encrypted;

    private int random;

    private byte[] source;

    private String deviceCode;

    private int command;

    private int unitLength;

    private boolean checksumOk;

    private byte[] plainUnit;

    private Integer reportedDeviceType;

    private Integer reportedAnalogType;

    @Setter
    private String remoteIp;

    private WaterPumpStatus status;

    public static WaterPumpFrame parse(byte[] raw) {
        if (raw == null || raw.length < 30 || raw[0] != 0x3D || raw[1] != 0x3D) {
            return null;
        }
        int unitLength = (raw[24] & 0xFF) | ((raw[25] & 0xFF) << 8);
        if (unitLength > WaterPumpConsts.MAX_UNIT_LENGTH || raw.length != 30 + unitLength) {
            return null;
        }
        if (raw[raw.length - 2] != 0x25 || raw[raw.length - 1] != 0x25) {
            return null;
        }
        WaterPumpFrame frame = new WaterPumpFrame();
        frame.raw = raw;
        frame.unitLength = unitLength;
        frame.serial = (raw[2] & 0xFF) | ((raw[3] & 0xFF) << 8);
        frame.major = raw[4] & 0xFF;
        frame.minor = raw[5] & 0xFF;
        frame.encrypted = (raw[6] & 0xFF) != 0;
        frame.random = raw[7] & 0xFF;
        frame.source = Arrays.copyOfRange(raw, 8, 24);
        frame.deviceCode = toCode(frame.source);
        frame.command = raw[26] & 0xFF;
        int index = 27 + unitLength;
        frame.checksumOk = (raw[index] & 0xFF) == checksum(raw, 2, index - 2);
        if (!frame.checksumOk || unitLength == 0) {
            return frame;
        }
        byte[] cipher = Arrays.copyOfRange(raw, 27, 27 + unitLength);
        frame.plainUnit = frame.encrypted ? decrypt(cipher, frame.source, frame.random) : cipher;
        readReportedType(frame);
        if (frame.command == WaterPumpConsts.CMD_UPLOAD) {
            frame.status = WaterPumpStatus.tryParse(frame.plainUnit);
        }
        return frame;
    }

    /**
     * 组一帧。加密字取 random 的低 4 位，密钥为源地址对应字节。
     */
    public static byte[] build(int serial, int major, int minor, boolean encrypt, int random,
                               byte[] source, int command, byte[] plainUnit) {
        byte[] unit = plainUnit == null ? new byte[0] : plainUnit;
        if (unit.length > WaterPumpConsts.MAX_UNIT_LENGTH) {
            throw new IllegalArgumentException("应用数据单元超长");
        }
        byte[] address = new byte[16];
        if (source != null) {
            System.arraycopy(source, 0, address, 0, Math.min(16, source.length));
        }
        int length = unit.length;
        byte[] buf = new byte[30 + length];
        buf[0] = 0x3D;
        buf[1] = 0x3D;
        buf[2] = (byte) (serial & 0xFF);
        buf[3] = (byte) ((serial >>> 8) & 0xFF);
        buf[4] = (byte) major;
        buf[5] = (byte) minor;
        buf[6] = (byte) (encrypt ? 1 : 0);
        buf[7] = (byte) (encrypt ? (random & 0x0F) : 0);
        System.arraycopy(address, 0, buf, 8, 16);
        buf[24] = (byte) (length & 0xFF);
        buf[25] = (byte) ((length >>> 8) & 0xFF);
        buf[26] = (byte) command;
        if (length > 0) {
            System.arraycopy(unit, 0, buf, 27, length);
            if (encrypt) {
                int key = address[buf[7] & 0x0F] & 0xFF;
                for (int i = 0; i < length; i++) {
                    buf[27 + i] = (byte) ((buf[27 + i] & 0xFF) ^ key);
                }
            }
        }
        int index = 27 + length;
        buf[index] = (byte) checksum(buf, 2, index - 2);
        buf[index + 1] = 0x25;
        buf[index + 2] = 0x25;
        return buf;
    }

    /**
     * 下发水泵 4 路输出。状态信息为模拟量类型、输出状态、输出有效。
     */
    public static byte[] pumpDownlinkUnit(int outputState, int outputValid) {
        byte[] unit = new byte[9];
        unit[0] = (byte) WaterPumpConsts.TYPE_DOWNLOAD;
        unit[1] = 0x01;
        unit[2] = 0x66;
        unit[3] = 0x01;
        unit[4] = 0x03;
        unit[5] = 0x00;
        unit[6] = (byte) WaterPumpConsts.ANALOG_PUMP;
        unit[7] = (byte) (outputState & 0x0F);
        // 有效位为 1 的通道才执行；为 0 的通道保持原状态
        unit[8] = (byte) (outputValid & 0x0F);
        return unit;
    }

    /**
     * 保留原帧的流水号、加密数据和源地址，只改命令字并重算校验。
     */
    public byte[] toReply(int replyCommand) {
        byte[] out = new byte[30];
        System.arraycopy(raw, 0, out, 0, 24);
        out[26] = (byte) replyCommand;
        out[27] = (byte) checksum(out, 2, 25);
        out[28] = 0X25;
        out[29] = 0X25;

        return out;
    }

    /**
     * 上传、命令回肯定应答，请求回应答。应答帧本身不再回复。
     */
    public int replyCommand() {
        if (command == WaterPumpConsts.CMD_UPLOAD || command == WaterPumpConsts.CMD_COMMAND) {
            return WaterPumpConsts.CMD_ACK;
        }
        if (command == WaterPumpConsts.CMD_REQUEST) {
            return WaterPumpConsts.CMD_RESPONSE;
        }
        return -1;
    }

    public static int checksum(byte[] data, int offset, int length) {
        int sum = 0;
        for (int i = 0; i < length; i++) {
            sum += data[offset + i] & 0xFF;
        }
        return sum & 0xFF;
    }

    public static String toCode(byte[] source) {
        if (source == null || source.length == 0) {
            return "";
        }
        int end = source.length;
        while (end > 0 && (source[end - 1] == 0 || source[end - 1] == ' ')) {
            end--;
        }
        boolean ascii = end > 0;
        for (int i = 0; i < end; i++) {
            int value = source[i] & 0xFF;
            if (value < 0x20 || value > 0x7E) {
                ascii = false;
                break;
            }
        }
        if (ascii) {
            return new String(source, 0, end, StandardCharsets.US_ASCII);
        }
        StringBuilder builder = new StringBuilder(source.length * 2);
        for (int i = source.length-1; i >= 0; i--) {
            builder.append(String.format("%02X", source[i] & 0xFF));
        }
        return builder.toString();
    }

    public static byte[] parsePsn(String text) {
        byte[] out = new byte[16];
        if (text == null || text.trim().isEmpty()) {
            return out;
        }
        String value = text.trim();
        if (value.matches("(?i)[0-9a-f]{32}")) {
            for (int i = 0; i < 16; i++) {
                out[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
            }
            return out;
        }
        byte[] raw = value.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(raw, 0, out, 0, Math.min(16, raw.length));
        return out;
    }

    public static String hex(byte[] data) {
        if (data == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder(data.length * 3);
        for (int i = 0; i < data.length; i++) {
            if (i > 0) {
                builder.append(' ');
            }
            builder.append(String.format("%02X", data[i] & 0xFF));
        }
        return builder.toString();
    }

    private static void readReportedType(WaterPumpFrame frame) {
        byte[] unit = frame.plainUnit;
        if (unit.length < 8 || (unit[0] & 0xFF) != WaterPumpConsts.TYPE_UPLOAD) {
            return;
        }
        frame.reportedDeviceType = (unit[2] & 0xFF) | ((unit[3] & 0xFF) << 8);
        int statusLen = (unit[4] & 0xFF) | ((unit[5] & 0xFF) << 8);
        if (statusLen >= 2 && 6 + statusLen <= unit.length) {
            frame.reportedAnalogType = unit[7] & 0xFF;
        }
    }

    /**
     * 加密字小于 16 时按协议取源地址对应字节。超出范围时，若按下标解密不像状态帧，再尝试把加密字本身当密钥。
     */
    static byte[] decrypt(byte[] cipher, byte[] source, int random) {
        int index = random & 0xFF;
        byte[] byIndex = xor(cipher, source[index % source.length] & 0xFF);
        if (index < source.length || looksLikeStatus(byIndex)) {
            if (index < source.length) {
                return byIndex;
            }
        }
        byte[] byRandom = xor(cipher, index);
        if (looksLikeStatus(byRandom) && !looksLikeStatus(byIndex)) {
            return byRandom;
        }
        return byIndex;
    }

    private static boolean looksLikeStatus(byte[] unit) {
        if (unit == null || unit.length == 0) {
            return false;
        }
        int type = unit[0] & 0xFF;
        return type == WaterPumpConsts.TYPE_UPLOAD || type == WaterPumpConsts.TYPE_DOWNLOAD;
    }

    private static byte[] xor(byte[] data, int key) {
        byte[] out = Arrays.copyOf(data, data.length);
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) ((out[i] & 0xFF) ^ key);
        }
        return out;
    }
}
