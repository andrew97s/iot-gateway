package com.zhian.gateway.third.others.cr;

import cn.hutool.core.util.StrUtil;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.consts.DeviceTypeEnum;
import com.zhian.gateway.sys.domain.ZaPlugin;
import com.zhian.gateway.core.plugin.PluginHealthResult;
import com.zhian.gateway.third.common.BasePlatformHandler;
import com.zhian.gateway.core.presence.bo.SyncDevice;
import com.zhian.gateway.core.presence.util.DeviceUtil;
import com.zhian.gateway.third.common.constants.ControlConstants;
import com.zhian.gateway.third.utils.SerialPortUtil;
import com.zhian.gateway.third.video.roc_v2.FmConnector;
import com.zhian.gateway.third.vo.ControlVo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 读卡器（Card Reader）处理器
 *
 * @author tongwenjin
 * @since 2025-3-17
 */
@Slf4j
@Component
public class CrHandler extends BasePlatformHandler<Object> {

    private CrConnector connector = new CrConnector();

    @Override
    public boolean start(ZaPlugin platform) {
        syncModuleDevice();
        return connector.connectPort(SerialPortUtil.searchCrDevice());
    }

    @Override
    public boolean stop() {
        // 停止CR进程
        connector.closePort();
        return true;
    }

    @Override
    public boolean isAlive() {
        // 校验串口供电是否正常,长时间供电需要主动切断供电
        return connector != null  && connector.isOpen();
    }

    @Override
    public PluginHealthResult checkHealth() {
        return isAlive()
                ? PluginHealthResult.healthy("读卡器串口已打开")
                : PluginHealthResult.unhealthy("读卡器串口未连接");
    }

    @Override
    public String getCode() {
        return "cr_v1";
    }

    @Override
    public R doControl(ControlVo controlVo) {
        // 读取卡片ID
        if (ControlConstants.CMD_QRY.equals(controlVo.getCommand())) {
            SerialPortUtil.powerOnNoDelay();
            String code = connector.readCardCode();
            return StrUtil.isNotBlank(code) ?
                    R.success("OK",code) : R.error("识别为空");
        }
        // 电源相关操作
        else if (ControlConstants.CMD_POWER.equals(controlVo.getCommand())) {
            if ("off".equals(controlVo.getValue())) {
                SerialPortUtil.powerOff();
                FmConnector.closeStream();
                log.info("电源关闭指令执行成功!");
            }
            return R.success();
        } else {
            throw new UnsupportedOperationException("操作失败,反控指令: " + controlVo.getCommand() + " 不支持!");
        }
    }

    private void syncModuleDevice() {
        String sn = "cr_v1_001";
        SyncDevice syncDevice = SyncDevice.builder()
                .code(sn)
                .name("读卡器模块(" + sn + ")")
                .model("cr_v1")
                .typeCode(DeviceTypeEnum.WCB.getCode())
                .pfCode(getCode())
                .wireless("0")
                .remark("自动注册").build();
        DeviceUtil.syncDevice(syncDevice);
    }
}
