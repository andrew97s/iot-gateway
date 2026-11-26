package com.zhian.gateway.sys.controller;

import com.zhian.gateway.common.annotation.Log;
import com.zhian.gateway.common.core.controller.BaseController;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.enums.BusinessType;
import com.zhian.gateway.sys.service.SystemClockService;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.ZoneId;
import java.util.Map;

/**
 * 网关系统时间：查看当前时间、手动校时。
 * 供「系统配置 - 系统核心参数 - 系统时间」使用。
 */
@Api("系统时间")
@RestController
@RequestMapping("/sys/time")
public class ZaSystemTimeController extends BaseController {

    @Autowired
    private SystemClockService clockService;

    @ApiOperation("查询系统时间")
    @GetMapping
    public R current() {
        return success(clockService.now());
    }

    /**
     * 请求体二选一：timestamp（毫秒时间戳）或 datetime（yyyy-MM-dd HH:mm:ss，按网关时区）。
     */
    @ApiOperation("设置系统时间")
    @PreAuthorize("@ss.hasPermi('system:config:edit')")
    @Log(title = "系统时间", businessType = BusinessType.UPDATE)
    @PutMapping
    public R set(@RequestBody Map<String, Object> body) {
        try {
            long target = SystemClockService.resolveTarget(body.get("timestamp"), body.get("datetime"), ZoneId.systemDefault());
            String note = clockService.apply(target);
            R result = success(clockService.now());
            if (note != null) {
                result.put("note", note);
            }
            return result;
        } catch (IllegalArgumentException | IllegalStateException e) {
            return error(e.getMessage());
        }
    }
}
