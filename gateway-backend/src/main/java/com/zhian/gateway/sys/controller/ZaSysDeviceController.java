package com.zhian.gateway.sys.controller;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.zhian.gateway.common.annotation.Log;
import com.zhian.gateway.common.constant.Constants;
import com.zhian.gateway.common.core.controller.BaseController;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.common.constant.HttpStatus;
import com.zhian.gateway.common.core.page.PageDomain;
import com.zhian.gateway.common.core.page.TableDataInfo;
import com.zhian.gateway.common.core.page.TableSupport;
import com.zhian.gateway.common.enums.BusinessType;
import com.zhian.gateway.common.utils.ServletUtils;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.common.utils.poi.ExcelUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.github.pagehelper.PageHelper;
import com.zhian.gateway.core.presence.DevicePresenceService;
import com.zhian.gateway.sys.domain.ZaAlarmType;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysMessage;
import com.zhian.gateway.sys.domain.ZaSysMessageLog;
import com.zhian.gateway.sys.domain.ZaSysUpstream;
import com.zhian.gateway.sys.mapper.ZaAlarmTypeMapper;
import com.zhian.gateway.sys.mapper.ZaSysMessageLogMapper;
import com.zhian.gateway.sys.mapper.ZaSysMessageMapper;
import com.zhian.gateway.sys.mapper.ZaSysUpstreamMapper;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import com.zhian.gateway.sys.utils.MessageViewHelper;
import io.swagger.annotations.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.servlet.http.HttpServletResponse;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 接入设备Controller
 * 
 * @author yepanpan
 * @date 2024-05-13
 */
@Api("接入设备")
@RestController
@RequestMapping("/sys/device")
public class ZaSysDeviceController extends BaseController
{
    @Autowired
    private IZaSysDeviceService deviceService;
    @Autowired
    private ZaSysUpstreamMapper upstreamMapper;
    @Autowired
    private ZaSysMessageMapper messageMapper;
    @Autowired
    private ZaSysMessageLogMapper messageLogMapper;
    @Autowired
    private ZaAlarmTypeMapper alarmTypeMapper;
    @Autowired
    private DevicePresenceService presenceService;

    /**
     * 不分页查询接入设备列表
     */
    @ApiOperation("不分页查询接入设备列表")
    @GetMapping("/select")
    public R select(ZaSysDevice zaSysDevice)
    {
        List<ZaSysDevice> list = deviceService.selectZaSysDeviceList(zaSysDevice);
        enrichSync(list);
        return success(list);
    }

    /**
     * 分页查询接入设备列表
     */
    @ApiOperation("分页查询接入设备列表")
    @PreAuthorize("@ss.hasPermi('sys:device:list')")
    @GetMapping("/list")
    public TableDataInfo list(ZaSysDevice zaSysDevice)
    {
        String syncStatus = syncStatusOf(zaSysDevice);
        if (SYNC_STATUS_SYNCED.equals(syncStatus) || SYNC_STATUS_UNSYNCED.equals(syncStatus)) {
            return listBySyncStatus(zaSysDevice, SYNC_STATUS_SYNCED.equals(syncStatus));
        }
        startPage();
        List<ZaSysDevice> list = deviceService.selectZaSysDeviceList(zaSysDevice);
        enrichSync(list);
        return getDataTable(list);
    }

    private static final String SYNC_STATUS_SYNCED = "synced";
    private static final String SYNC_STATUS_UNSYNCED = "unsynced";

    /**
     * 同步筛选同时接受查询参数 syncStatus 和 params[syncStatus]。
     * 只放在 params 里时，个别请求绑定不到 Map，两种筛选都会落到未过滤的全量列表，数量看起来一样。
     */
    private static String syncStatusOf(ZaSysDevice query) {
        String direct = ServletUtils.getParameter("syncStatus");
        if (StringUtils.isNotEmpty(direct)) {
            return direct.trim();
        }
        if (query == null || query.getParams() == null) {
            return "";
        }
        Object nested = query.getParams().get("syncStatus");
        return nested == null ? "" : String.valueOf(nested).trim();
    }

    /** 全部上级都推送成功才算已同步，其余（未同步、待同步、失败、部分失败）都算未同步 */
    static boolean fullySynced(ZaSysDevice device) {
        if (device == null) {
            return false;
        }
        String label = device.getSyncLabel() == null ? "" : device.getSyncLabel();
        if (label.contains("失败") || label.contains("未") || label.contains("待")) {
            return false;
        }
        int total = device.getSyncTotal() == null ? 0 : device.getSyncTotal();
        int success = device.getSyncSuccess() == null ? 0 : device.getSyncSuccess();
        return total > 0 && success >= total;
    }
    /** 查询设备最近同步消息时，单次 in 列表的最大长度 */
    private static final int SYNC_QUERY_BATCH = 500;

    /**
     * 按「同步状态」筛选的分页查询。
     * 同步状态不是设备表的列，而是由每台设备最近一条档案同步消息推算出来的，
     * 所以这里先取出符合其它条件的全部设备、算出同步状态后在内存中过滤并分页，保证总数和页码准确。
     */
    private TableDataInfo listBySyncStatus(ZaSysDevice query, boolean wantSynced)
    {
        // 先清掉请求里的分页，否则这里只会拿到当前页，过滤后再分页，两种条件的总数会被压成同一页的条数
        PageHelper.clearPage();
        List<ZaSysDevice> all = deviceService.selectZaSysDeviceList(query);
        PageHelper.clearPage();
        enrichSync(all);
        List<ZaSysDevice> matched = new ArrayList<>();
        for (ZaSysDevice d : all) {
            if (fullySynced(d) == wantSynced) {
                matched.add(d);
            }
        }

        PageDomain page = TableSupport.buildPageRequest();
        int pageSize = page.getPageSize() == null || page.getPageSize() <= 0 ? 10 : page.getPageSize();
        int pageNum = page.getPageNum() == null || page.getPageNum() <= 0 ? 1 : page.getPageNum();
        // 与 PageHelper 的 reasonable 行为一致：页码超出范围时落到最后一页
        int lastPage = Math.max(1, (matched.size() + pageSize - 1) / pageSize);
        pageNum = Math.min(pageNum, lastPage);
        int from = Math.min((pageNum - 1) * pageSize, matched.size());
        int to = Math.min(from + pageSize, matched.size());

        TableDataInfo rspData = new TableDataInfo();
        rspData.setCode(HttpStatus.SUCCESS);
        rspData.setMsg("查询成功");
        rspData.setRows(new ArrayList<>(matched.subList(from, to)));
        rspData.setTotal(matched.size());
        return rspData;
    }

    private void enrichSync(List<ZaSysDevice> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        // 启用的上级
        int total = 0;
        try {
            Long cnt = upstreamMapper.selectCount(Wrappers.lambdaQuery(ZaSysUpstream.class)
                    .eq(ZaSysUpstream::getStatus, ZaSysUpstream.STATUS_ENABLED));
            total = cnt == null ? 0 : cnt.intValue();
        } catch (Exception ignored) {
        }
        // 设备IDS
        List<Long> ids = new ArrayList<>();
        for (ZaSysDevice d : list) {
            if (d.getId() != null) {
                ids.add(d.getId());
            }
        }
        Map<Long, ZaSysMessage> latestByDevice = new HashMap<>();
        Map<Long, List<ZaSysMessageLog>> logsByMessage = new HashMap<>();
        // 没有启用的上级平台时全部显示「未配置上级」，无需再查同步消息
        if (total > 0 && !ids.isEmpty()) {
            PageHelper.clearPage();
            for (int start = 0; start < ids.size(); start += SYNC_QUERY_BATCH) {
                List<Long> batch = ids.subList(start, Math.min(start + SYNC_QUERY_BATCH, ids.size()));
                try {
                    List<ZaSysMessage> latest = messageMapper.selectLatestDeviceSync(batch);
                    List<Long> messageIds = new ArrayList<>();
                    if (latest != null) {
                        for (ZaSysMessage msg : latest) {
                            if (msg.getDeviceId() != null && msg.getId() != null) {
                                latestByDevice.put(msg.getDeviceId(), msg);
                                messageIds.add(msg.getId());
                            }
                        }
                    }
                    if (!messageIds.isEmpty()) {
                        List<ZaSysMessageLog> logs = messageLogMapper.selectByMessageIds(messageIds);
                        if (logs != null) {
                            for (ZaSysMessageLog logRow : logs) {
                                if (logRow.getMessageId() == null) {
                                    continue;
                                }
                                List<ZaSysMessageLog> bucket = logsByMessage.get(logRow.getMessageId());
                                if (bucket == null) {
                                    bucket = new ArrayList<>();
                                    logsByMessage.put(logRow.getMessageId(), bucket);
                                }
                                bucket.add(logRow);
                            }
                        }
                    }
                } catch (Exception e) {
                    logger.warn("查询设备同步状态失败: {}", e.getMessage());
                }
            }
        }
        for (ZaSysDevice d : list) {
            if (total <= 0) {
                d.setSyncSuccess(0);
                d.setSyncTotal(0);
                d.setSyncLabel("未配置上级");
                continue;
            }
            ZaSysMessage msg = latestByDevice.get(d.getId());
            if (msg == null) {
                d.setSyncSuccess(0);
                d.setSyncTotal(total);
                d.setSyncLabel("未同步");
                continue;
            }
            List<ZaSysMessageLog> logs = logsByMessage.get(msg.getId());
            MessageViewHelper.enrich(msg, total, logs);
            d.setSyncMessageId(msg.getId());
            d.setSyncSuccess(msg.getSyncSuccess());
            d.setSyncTotal(msg.getSyncTotal());
            d.setSyncLabel(msg.getSyncLabel());
        }
    }

    /**
     * 导出接入设备列表
     */
    @ApiOperation("导出接入设备列表")
    @PreAuthorize("@ss.hasPermi('sys:device:export')")
    @Log(title = "接入设备", businessType = BusinessType.EXPORT)
    @PostMapping("/export")
    public void export(HttpServletResponse response, ZaSysDevice zaSysDevice)
    {
        List<ZaSysDevice> list = deviceService.selectZaSysDeviceList(zaSysDevice);
        ExcelUtil<ZaSysDevice> util = new ExcelUtil<ZaSysDevice>(ZaSysDevice.class);
        util.exportExcel(response, list, "接入设备数据");
    }

    @Log(title = "建筑物管理", businessType = BusinessType.IMPORT)
    @PreAuthorize("@ss.hasPermi('sys:device:import')")
    @PostMapping("/importData")
    public R importData(MultipartFile file, boolean updateSupport) throws Exception
    {
        ExcelUtil<ZaSysDevice> util = new ExcelUtil<ZaSysDevice>(ZaSysDevice.class);
        List<ZaSysDevice> dataList = util.importExcel(file.getInputStream());
        String operName = getUsername();
        String message = deviceService.importData(dataList, updateSupport, operName);
        return success(message);
    }

    @PostMapping("/importTemplate")
    public void importTemplate(HttpServletResponse response) throws Exception
    {
        ExcelUtil<ZaSysDevice> util = new ExcelUtil<ZaSysDevice>(ZaSysDevice.class);
        util.importTemplateExcel(response, "设备导入模板");
    }

    /**
     * 获取接入设备详细信息
     */
    @ApiOperation("获取接入设备详细信息")
    @ApiImplicitParam(name = "id", value = "接入设备主键", required = true, dataType = "long", paramType = "path", dataTypeClass = Long.class)
    @PreAuthorize("@ss.hasPermi('sys:device:query')")
    @GetMapping(value = "/{id}")
    public R getInfo(@PathVariable("id") Long id)
    {
        return success(deviceService.selectZaSysDeviceById(id));
    }

    /**
     * 获取设备最近一次上报的各项监测值。
     */
    @ApiOperation("设备实时监测数据")
    @PreAuthorize("@ss.hasPermi('sys:device:list')")
    @GetMapping("/{id}/telemetry")
    public R telemetry(@PathVariable("id") Long id)
    {
        ZaSysDevice device = deviceService.selectZaSysDeviceById(id);
        if (device == null) {
            return error("设备不存在");
        }

        List<ZaSysMessage> messages = messageMapper.selectLatestTelemetry(id, 50);
        Map<String, JSONObject> latest = new LinkedHashMap<>();
        long updatedAt = 0L;
        for (ZaSysMessage message : messages) {
            List<JSONObject> unifiedMessages = parseUnifiedMessages(message.getUnifiedContent());
            for (int messageIndex = unifiedMessages.size() - 1; messageIndex >= 0; messageIndex--) {
                JSONObject unified = unifiedMessages.get(messageIndex);
                if (!"telemetry".equalsIgnoreCase(unified.getString("type"))) {
                    continue;
                }
                JSONObject payload = unified.getJSONObject("payload");
                JSONArray telemetries = payload == null ? null : payload.getJSONArray("telemetries");
                if (telemetries == null) {
                    continue;
                }
                for (int i = 0; i < telemetries.size(); i++) {
                    JSONObject item = telemetries.getJSONObject(i);
                    String code = item == null ? null : item.getString("code");
                    if (code == null || code.trim().isEmpty()) {
                        continue;
                    }
                    int channel = item.getIntValue("channel", 1);
                    item.put("channel", channel);
                    long timestamp = item.getLongValue("timestamp");
                    if (timestamp <= 0L) {
                        timestamp = unified.getLongValue("timestamp");
                    }
                    if (timestamp <= 0L) {
                        Date createTime = message.getCreateTime();
                        timestamp = createTime == null ? 0L : createTime.getTime();
                    }
                    if (timestamp > 0L) {
                        item.put("timestamp", timestamp);
                    }
                    String key = code + ":" + channel;
                    if (!latest.containsKey(key)) {
                        latest.put(key, item);
                        updatedAt = Math.max(updatedAt, timestamp);
                    }
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deviceId", device.getId());
        result.put("deviceCode", device.getCode());
        result.put("updatedAt", updatedAt);
        result.put("items", new ArrayList<>(latest.values()));
        return success(result);
    }

    /**
     * 获取设备最近的告警记录。
     */
    @ApiOperation("设备告警记录")
    @PreAuthorize("@ss.hasPermi('sys:device:list')")
    @GetMapping("/{id}/alarms")
    public R alarms(@PathVariable("id") Long id)
    {
        ZaSysDevice device = deviceService.selectZaSysDeviceById(id);
        if (device == null) {
            return error("设备不存在");
        }

        List<Map<String, Object>> records = new ArrayList<>();
        List<ZaSysMessage> messages = messageMapper.selectLatestAlarms(id, 30);
        Map<String, Integer> alarmCategories = new HashMap<>();
        for (ZaAlarmType alarmType : alarmTypeMapper.selectList(null)) {
            if (alarmType.getCode() != null) {
                alarmCategories.put(alarmType.getCode(), alarmType.getType());
            }
        }
        for (ZaSysMessage message : messages) {
            List<JSONObject> unifiedMessages = parseUnifiedMessages(message.getUnifiedContent());
            for (int i = unifiedMessages.size() - 1; i >= 0 && records.size() < 20; i--) {
                JSONObject unified = unifiedMessages.get(i);
                if (!"alarm".equalsIgnoreCase(unified.getString("type"))) {
                    continue;
                }
                JSONObject payload = unified.getJSONObject("payload");
                if (payload == null) {
                    continue;
                }
                long timestamp = payload.getLongValue("timestamp");
                if (timestamp <= 0L) {
                    timestamp = unified.getLongValue("timestamp");
                }
                if (timestamp <= 0L && message.getCreateTime() != null) {
                    timestamp = message.getCreateTime().getTime();
                }

                Map<String, Object> record = new LinkedHashMap<>();
                record.put("messageId", unified.getString("id"));
                String alarmCode = payload.getString("code");
                record.put("code", alarmCode);
                record.put("name", payload.getString("name"));
                record.put("category", payload.getString("type"));
                record.put("state", payload.getString("state"));
                record.put("desc", payload.getString("desc"));
                record.put("picUrl", payload.getString("picUrl"));
                record.put("timestamp", timestamp);
                record.put("rawContent", message.getContent());
                records.add(record);
            }
            if (records.size() >= 20) {
                break;
            }
        }
        return success(records);
    }

    private List<JSONObject> parseUnifiedMessages(String content)
    {
        List<JSONObject> messages = new ArrayList<>();
        if (content == null || content.trim().isEmpty()) {
            return messages;
        }
        try {
            Object parsed = JSON.parse(content);
            if (parsed instanceof JSONObject) {
                messages.add((JSONObject) parsed);
            } else if (parsed instanceof JSONArray) {
                JSONArray array = (JSONArray) parsed;
                for (int i = 0; i < array.size(); i++) {
                    JSONObject item = array.getJSONObject(i);
                    if (item != null) {
                        messages.add(item);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return messages;
    }

    /**
     * 新增接入设备
     */
    @ApiOperation("新增接入设备")
    @PreAuthorize("@ss.hasPermi('sys:device:add')")
    @Log(title = "接入设备", businessType = BusinessType.INSERT)
    @PostMapping
    public R add(@RequestBody ZaSysDevice zaSysDevice)
    {
        zaSysDevice.setCreateBy(getUsername());
        return toAjax(deviceService.insertZaSysDevice(zaSysDevice));
    }

    /**
     * 修改接入设备
     */
    @ApiOperation("修改接入设备")
    @PreAuthorize("@ss.hasPermi('sys:device:edit')")
    @Log(title = "接入设备", businessType = BusinessType.UPDATE)
    @PutMapping
    public R edit(@RequestBody ZaSysDevice zaSysDevice)
    {
        zaSysDevice.setUpdateBy(getUsername());
        return toAjax(deviceService.updateZaSysDevice(zaSysDevice));
    }

    /**
     * 删除接入设备
     */
    @ApiOperation("删除接入设备")
    @ApiImplicitParam(name = "ids", value = "接入设备主键", required = true, dataType = "long", paramType = "path", dataTypeClass = Long.class)
    @PreAuthorize("@ss.hasPermi('sys:device:remove')")
    @Log(title = "接入设备", businessType = BusinessType.DELETE)
	@DeleteMapping("/{ids}")
    public R remove(@PathVariable Long[] ids)
    {
        return toAjax(deviceService.deleteZaSysDeviceByIds(ids));
    }


    /**
     * 同步设备信息，向外部应用推送
     */
    @ApiOperation("同步设备信息，向外部应用推送")
    @GetMapping(value = "/sync")
    public R sync()
    {
        deviceService.pushDevice();
        return success();
    }

    @ApiOperation("清除数据")
    @PreAuthorize("@ss.hasPermi('sys:message:remove')")
    @Log(title = "清除数据", businessType = BusinessType.DELETE)
    @DeleteMapping("/purge")
    public R purge()
    {
        deviceService.purge();
        return toAjax(true);
    }

    /**
     * 按平台统计设备在线/总数
     */
    @ApiOperation("按平台统计设备在线情况")
    @GetMapping("/online-stats")
    public R onlineStats()
    {
        return success(deviceService.selectOnlineStats());
    }

    /**
     * 更新设备在线状态，并推送事件给下游
     */
    @ApiOperation("更新设备在线状态")
    @PreAuthorize("@ss.hasPermi('sys:device:edit')")
    @PutMapping("/online")
    public R updateOnline(@RequestBody java.util.Map<String, Object> params)
    {
        String code   = (String)  params.get("code");
        String pfCode = (String)  params.get("pfCode");
        Boolean online = Boolean.TRUE.equals(params.get("online"));
        deviceService.updateDeviceOnline(code, pfCode, online);
        return success();
    }

    @ApiOperation("设备在线能力与在线离线历史")
    @PreAuthorize("@ss.hasPermi('sys:device:list')")
    @GetMapping("/presence/{deviceId}")
    public R presence(@PathVariable Long deviceId) {
        return success(presenceService.detail(deviceId));
    }

    @ApiOperation("分页查询设备在线离线历史")
    @PreAuthorize("@ss.hasPermi('sys:device:query')")
    @GetMapping("/{id}/presence")
    public R presenceHistory(@PathVariable("id") Long id,
                             @RequestParam(defaultValue = "1") int pageNum,
                             @RequestParam(defaultValue = "10") int pageSize) {
        ZaSysDevice device = deviceService.selectZaSysDeviceById(id);
        String online = device == null ? null : device.getOnline();
        return success(presenceService.pageHistory(id, online, pageNum, pageSize));
    }

    @ApiOperation("配置设备心跳与离线上报能力")
    @PreAuthorize("@ss.hasPermi('sys:device:edit')")
    @PutMapping("/presence/{deviceId}")
    public R configurePresence(@PathVariable Long deviceId, @RequestBody Map<String, Object> body) {
        presenceService.configure(
                deviceId,
                flag(body.get("heartbeat")),
                flag(body.get("reportOffline")),
                body.get("timeoutSec") == null ? null : Integer.valueOf(body.get("timeoutSec").toString())
        );
        return success();
    }

    private static String flag(Object value) {
        if (value == null || "".equals(value)) {
            return null;
        }
        if (value instanceof Boolean) {
            return (Boolean) value ? Constants.YES : Constants.NO;
        }
        String text = value.toString();
        if ("true".equalsIgnoreCase(text)) {
            return Constants.YES;
        }
        if ("false".equalsIgnoreCase(text)) {
            return Constants.NO;
        }
        return null;
    }
}
