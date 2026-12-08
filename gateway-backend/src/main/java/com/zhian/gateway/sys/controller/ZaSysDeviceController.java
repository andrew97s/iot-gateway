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
import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import org.springframework.beans.BeanUtils;
import com.zhian.gateway.core.presence.DevicePresenceService;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.core.message.constants.MessageConstants;
import com.zhian.gateway.sys.domain.ZaSysMessage;
import com.zhian.gateway.sys.domain.vo.ZaSysDeviceVo;
import com.zhian.gateway.sys.domain.ZaSysUpstream;
import com.zhian.gateway.sys.mapper.ZaSysMessageMapper;
import com.zhian.gateway.sys.mapper.ZaSysUpstreamMapper;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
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
    private DevicePresenceService presenceService;
    private static final String SYNC_STATUS_SYNCED = "synced";
    private static final String SYNC_STATUS_UNSYNCED = "unsynced";

    /**
     * 不分页查询接入设备列表
     */
    @ApiOperation("不分页查询接入设备列表")
    @GetMapping("/select")
    public R select(ZaSysDevice zaSysDevice)
    {
        List<ZaSysDeviceVo> list = toDeviceViews(deviceService.selectZaSysDeviceList(zaSysDevice));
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
        List<ZaSysDeviceVo> list = toDeviceViews(deviceService.selectZaSysDeviceList(zaSysDevice));
        enrichSync(list);
        return getDataTable(list);
    }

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

    /** 最近一条档案消息已推送成功才算已同步 */
    static boolean fullySynced(ZaSysDeviceVo device) {
        return device != null && "已推送".equals(device.getSyncLabel());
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
        List<ZaSysDeviceVo> all = toDeviceViews(deviceService.selectZaSysDeviceList(query));
        PageHelper.clearPage();
        enrichSync(all);
        List<ZaSysDeviceVo> matched = new ArrayList<>();
        for (ZaSysDeviceVo d : all) {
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

    private void enrichSync(List<ZaSysDeviceVo> list) {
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
        for (ZaSysDeviceVo d : list) {
            if (d.getId() != null) {
                ids.add(d.getId());
            }
        }
        Map<Long, ZaSysMessage> latestByDevice = new HashMap<>();
        // 没有启用的上级平台时全部显示「未配置上级」，无需再查同步消息
        if (total > 0 && !ids.isEmpty()) {
            PageHelper.clearPage();
            for (int start = 0; start < ids.size(); start += SYNC_QUERY_BATCH) {
                List<Long> batch = ids.subList(start, Math.min(start + SYNC_QUERY_BATCH, ids.size()));
                try {
                    List<ZaSysMessage> latest = messageMapper.selectLatestDeviceSync(batch);
                    if (latest != null) {
                        for (ZaSysMessage msg : latest) {
                            if (msg.getDeviceId() != null && msg.getId() != null) {
                                latestByDevice.put(msg.getDeviceId(), msg);
                            }
                        }
                    }
                } catch (Exception e) {
                    logger.warn("查询设备同步状态失败: {}", e.getMessage());
                }
            }
        }
        for (ZaSysDeviceVo d : list) {
            if (total <= 0) {
                d.setSyncLabel("未配置上级");
                continue;
            }
            ZaSysMessage msg = latestByDevice.get(d.getId());
            if (msg == null) {
                d.setSyncLabel("未同步");
                continue;
            }
            d.setSyncMessageId(msg.getId());
            d.setSyncLabel(syncLabelOf(msg.getSendStatus()));
        }
    }

    private static String syncLabelOf(Integer sendStatus) {
        if (MessageConstants.SEND_SUCCESS.equals(sendStatus)) {
            return "已推送";
        }
        if (MessageConstants.SEND_PART_FAILED.equals(sendStatus)) {
            return "部分失败";
        }
        if (MessageConstants.SEND_FAILED.equals(sendStatus)) {
            return "推送失败";
        }
        return "未推送";
    }

    /** 分页查询要保住 PageHelper 的总数，不能换成普通列表后再交给 getDataTable */
    private static List<ZaSysDeviceVo> toDeviceViews(List<ZaSysDevice> list) {
        boolean paged = list instanceof Page;
        List<ZaSysDeviceVo> views = paged ? new Page<>() : new ArrayList<>();
        if (paged) {
            Page<?> src = (Page<?>) list;
            Page<ZaSysDeviceVo> page = (Page<ZaSysDeviceVo>) views;
            page.setTotal(src.getTotal());
            page.setPageNum(src.getPageNum());
            page.setPageSize(src.getPageSize());
        }
        if (list != null) {
            for (ZaSysDevice device : list) {
                ZaSysDeviceVo vo = new ZaSysDeviceVo();
                BeanUtils.copyProperties(device, vo);
                views.add(vo);
            }
        }
        return views;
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
     * 分页查询设备告警记录，按消息时间倒序。
     */
    @ApiOperation("分页查询设备告警记录")
    @PreAuthorize("@ss.hasPermi('sys:device:list')")
    @GetMapping("/{id}/alarms")
    public R alarms(@PathVariable("id") Long id,
                    @RequestParam(defaultValue = "1") int pageNum,
                    @RequestParam(defaultValue = "10") int pageSize)
    {
        ZaSysDevice device = deviceService.selectZaSysDeviceById(id);
        if (device == null) {
            return error("设备不存在");
        }

        int page = Math.max(pageNum, 1);
        int size = Math.min(Math.max(pageSize, 1), 100);
        PageHelper.startPage(page, size);
        List<ZaSysMessage> messages;
        try {
            messages = messageMapper.selectLatestAlarms(id);
        } finally {
            PageHelper.clearPage();
        }
        PageInfo<ZaSysMessage> pageInfo = new PageInfo<>(messages);

        List<Map<String, Object>> records = new ArrayList<>();
        for (ZaSysMessage message : messages) {
            List<JSONObject> unifiedMessages = parseUnifiedMessages(message.getUnifiedContent());
            for (int i = unifiedMessages.size() - 1; i >= 0; i--) {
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
                record.put("code", payload.getString("code"));
                record.put("name", payload.getString("name"));
                record.put("category", payload.getString("type"));
                record.put("state", payload.getString("state"));
                record.put("desc", payload.getString("desc"));
                record.put("picUrl", payload.getString("picUrl"));
                record.put("timestamp", timestamp);
                record.put("rawContent", message.getContent());
                records.add(record);
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("rows", records);
        body.put("total", pageInfo.getTotal());
        return success(body);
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
