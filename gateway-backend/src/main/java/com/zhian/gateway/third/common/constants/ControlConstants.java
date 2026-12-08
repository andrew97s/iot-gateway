package com.zhian.gateway.third.common.constants;

/**
 * 反控相关常量
 *
 * @author tongwenjin
 * @since 2026/12/8
 */
public interface ControlConstants {
    /**  复位 */
    String CMD_RESET = "reset";
    /**  消音 */
    String CMD_MUTE = "mute";
    /**  启停 */
    String CMD_POWER = "power";
    /**  屏蔽 */
    String CMD_SHIELD = "shield";
    /**  手自动切换 */
    String CMD_MANUAL = "manual";
    /** 拉流  */
    String CMD_STREAM = "stream";
    /** 回放  */
    String CMD_PLAY_BACK = "playback";
    /** 录像查询  */
    String CMD_RECORDS = "records";
    /** 拍照  */
    String CMD_SNAP = "snap";
    /** 云台控制  */
    String CMD_PTZ = "ptz";
    /** 配置下发  */
    String CMD_SET = "set";
    /** 查询  */
    String CMD_QRY = "qry";
}
