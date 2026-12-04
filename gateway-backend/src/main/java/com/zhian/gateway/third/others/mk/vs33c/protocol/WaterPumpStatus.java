package com.zhian.gateway.third.others.mk.vs33c.protocol;

import com.zhian.gateway.third.others.mk.vs33c.WaterPumpConsts;
import lombok.Getter;

/**
 * 水泵上报状态：8 路输入报警、4 路输出反馈。
 */
@Getter
public class WaterPumpStatus {

    private final int deviceType;

    private final int analogType;

    private final int inputRaw;

    private final int outputRaw;

    private final boolean[] inputAlarm = new boolean[WaterPumpConsts.INPUT_COUNT];

    private final boolean[] outputFeedback = new boolean[WaterPumpConsts.OUTPUT_COUNT];

    private final String time;

    private WaterPumpStatus(int deviceType, int analogType, int inputRaw, int outputRaw, String time) {
        this.deviceType = deviceType;
        this.analogType = analogType;
        this.inputRaw = inputRaw;
        this.outputRaw = outputRaw;
        this.time = time;
        for (int i = 0; i < inputAlarm.length; i++) {
            inputAlarm[i] = (inputRaw & (1 << i)) != 0;
        }
        for (int i = 0; i < outputFeedback.length; i++) {
            outputFeedback[i] = (outputRaw & (1 << i)) != 0;
        }
    }

    /**
     * 从上传应用数据单元中提取水泵状态。非水泵返回 null。
     */
    public static WaterPumpStatus tryParse(byte[] unit) {
        if (unit == null || unit.length < 10) {
            return null;
        }
        if ((unit[0] & 0xFF) != WaterPumpConsts.TYPE_UPLOAD) {
            return null;
        }
        int deviceType = (unit[2] & 0xFF) | ((unit[3] & 0xFF) << 8);
        int statusLen = (unit[4] & 0xFF) | ((unit[5] & 0xFF) << 8);
        if (deviceType != WaterPumpConsts.PUMP_DEVICE_TYPE || statusLen < 4 || 6 + statusLen > unit.length) {
            return null;
        }
        int analogType = unit[7] & 0xFF;
        int inputRaw = unit[8] & 0xFF;
        int outputRaw = unit[9] & 0xFF;
        String time = null;
        int timeAt = 6 + statusLen;
        if (unit.length >= timeAt + 6) {
            byte[] clock = new byte[6];
            System.arraycopy(unit, timeAt, clock, 0, 6);
            time = parseTime(clock);
        }
        return new WaterPumpStatus(deviceType, analogType, inputRaw, outputRaw, time);
    }

    /**
     * 秒分时日月年。高半字节合法时按 BCD 解析，否则按二进制。
     */
    static String parseTime(byte[] clock) {
        if (clock == null || clock.length < 6) {
            return null;
        }
        boolean bcd = true;
        boolean hasHighNibble = false;
        for (byte value : clock) {
            int current = value & 0xFF;
            int high = current >> 4;
            int low = current & 0x0F;
            if (high > 9 || low > 9) {
                bcd = false;
                break;
            }
            if (high > 0) {
                hasHighNibble = true;
            }
        }
        int second;
        int minute;
        int hour;
        int day;
        int month;
        int year;
        if (bcd && hasHighNibble) {
            second = bcd(clock[0]);
            minute = bcd(clock[1]);
            hour = bcd(clock[2]);
            day = bcd(clock[3]);
            month = bcd(clock[4]);
            year = bcd(clock[5]);
        } else {
            second = clock[0] & 0xFF;
            minute = clock[1] & 0xFF;
            hour = clock[2] & 0xFF;
            day = clock[3] & 0xFF;
            month = clock[4] & 0xFF;
            year = clock[5] & 0xFF;
        }
        if (second > 59 || minute > 59 || hour > 23 || day < 1 || day > 31 || month < 1 || month > 12 || year > 99) {
            return null;
        }
        return String.format("%04d-%02d-%02d %02d:%02d:%02d", 2000 + year, month, day, hour, minute, second);
    }

    private static int bcd(byte value) {
        int current = value & 0xFF;
        return (current >> 4) * 10 + (current & 0x0F);
    }
}
