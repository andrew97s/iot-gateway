package com.zhian.gateway.third.hk.platform;

import cn.hutool.core.date.DateTime;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.http.HttpUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.hikvision.artemis.sdk.ArtemisHttpUtil;
import com.hikvision.artemis.sdk.config.ArtemisConfig;
import com.zhian.gateway.common.constant.Constants;
import com.zhian.gateway.common.core.domain.R;
import com.zhian.gateway.core.presence.bo.DeviceSyncInfo;
import com.zhian.gateway.core.presence.bo.SyncDevice;
import com.zhian.gateway.core.presence.util.DeviceUtil;
import com.zhian.gateway.sys.domain.ZaPlugin;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysError;
import com.zhian.gateway.third.common.BasePlatformHandler;
import com.zhian.gateway.third.common.constants.AlarmType;
import com.zhian.gateway.third.common.constants.ControlConstants;
import com.zhian.gateway.third.common.constants.DeviceType;
import com.zhian.gateway.third.hk.platform.consts.PlatformConstants;
import com.zhian.gateway.third.hk.platform.vo.*;
import com.zhian.gateway.third.video.jinzhi.JinZhiHandler;
import com.zhian.gateway.third.vo.ControlVo;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

import static com.zhian.gateway.third.hk.platform.consts.PlatformConstants.FACE_EVENTS;
import static com.zhian.gateway.third.hk.platform.consts.PlatformConstants.OFFLINE_EVENT;
import static java.lang.Thread.sleep;

/**
 * 海康威视消防平台对接
 * 1、摄像机信息
 * 2、摄像机拉流
 * 3、视频回放
 * 配置 {"ak":"29232895","sk":"HeFxlMBQZ0JTAx1QbH6v","ids":"1332380666215796740,1332380666215796739","protocol":"4","quality":"2","supportH265":"1","needSub":"0","subEvents":""}
 */
@Slf4j
@Component("hikFireCloudHandler")
public class HikFireCloudHandler extends BasePlatformHandler<String> {

    /**
     * The constant PLATFORM_NAME.
     */
    public static final String PLATFORM_NAME = "hikFireCloud";
    /**
     * The constant GATE_WAY_NET_CODE.
     */
    public static final String GATE_WAY_NET_CODE = "hikFireCloud";
    /**
     * The constant PAGE_SIZE.
     */
    public static final Integer PAGE_SIZE = 100;
    /**
     * The Artemis config.
     */
    private static ArtemisConfig artemisConfig = null;
    //延迟任务，主要是云台控制使用
    ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();

    private static String URL_getCamera = "/api/videoDevice/v2/getCamera";
    private static String URL_liveAddress = "/api/videoDevice/v2/liveAddress";

    @Override
    public boolean start(ZaPlugin platform) {
        super.start(platform);
        artemisConfig = new ArtemisConfig();
        artemisConfig.setHost(platform.getIp()); //host open.hikfirecloud.com
        artemisConfig.setAppKey(platform.getConfigStr("ak")); // 29232895
        artemisConfig.setAppSecret(platform.getConfigStr("sk"));//HeFxlMBQZ0JTAx1QbH6v

        log.info("开始对接海康消防平台 {}: {}", platform.getIp(), platform.getConfig());
        //注册网关
        addGateway();
        //注册平台
        syncCamera();
        // 尝试订阅海康平台事件
        //trySubscribe(platform);
        running = true;
        return true;
    }

    @Override
    public boolean stop() {
        super.stop();
        artemisConfig = null;
        return true;
    }

    @Override
    public DeviceSyncInfo syncDevice() {
        return DeviceSyncInfo.success(syncCamera());
    }

    @Override
    public void doHandle(String hkEvent) {
        // TODO 海康事件对象过于复杂-此处直接解析成JSON(需后期封装对应VO处理)
        JSONObject event = JSON.parseObject(hkEvent);

        String imageUrl = findValue(event, "imageUrl");
        String deviceCode = findValue(event, "srcIndex");
        String eventType = findValue(event, "eventType");
        String status = findValue(event, "status");
        DateTime alarmTime = DateUtil.parse(findValue(event, "happenTime"));
        ZaSysDevice device = null;

        if (StrUtil.isNotBlank(deviceCode) && (Constants.YES.equals(status) || Constants.NO.equals(status))) {
            device = deviceService.selectZaSysDeviceByCode(deviceCode, "hikvision");
            if (device == null) {
                log.warn("海康事件处理失败,设备(code:{})不存在!", deviceCode);
                return;
            }
        } else {
            log.warn("海康事件处理失败,消息为提取到有效设备编码字段!");
        }

        if (StrUtil.isNotBlank(eventType) && device != null) {
            // 人脸业务事件
            if (FACE_EVENTS.contains(eventType)) {
                imageUrl = findValue(event, "bkgUrl");
                // 推送业务事件
                reportBusiness(device, eventType, "人脸业务事件", imageUrl, JSON.parseObject(hkEvent));
            }
            // 告警事件
            else {
                // 尝试手动抓图
                if (StrUtil.isBlank(imageUrl)) {
                    Map<String, Object> params = new HashMap<>();//post 请求的查询参数
                    params.put("cameraIndexCode", device.getCode());
                    try {
                        imageUrl = request(
                                "/api/video/v1/manualCapture", params, HikUrlResult.class
                        ).getData().getPicUrl();
                    } catch (Exception e) {
                        log.error("海康手动抓图失败,msg:{}", e.getMessage());
                    }
                }
                // 处理离线告警
                if (OFFLINE_EVENT.equals(eventType)) {
                    markOffline(device, "设备离线告警");
                }

                reportAlarm(device, eventType, "", imageUrl, status);
            }
        }
    }

    public static String findValue(Object json, String key) {
        Stack<Object> stack = new Stack<>();
        stack.push(json);

        while (!stack.isEmpty()) {
            Object current = stack.pop();

            if (current instanceof JSONObject) {
                JSONObject obj = (JSONObject) current;
                for (String k : obj.keySet()) {
                    if (k.equals(key)) {
                        return obj.get(k).toString(); // 找到目标键
                    }
                    stack.push(obj.get(k)); // 加入子节点
                }
            } else if (current instanceof JSONArray) {
                JSONArray array = (JSONArray) current;
                for (int i = 0; i < array.size(); i++) {
                    stack.push(array.get(i)); // 将数组元素加入栈
                }
            }
        }

        return ""; // 未找到目标键
    }

    /**
     * 从海康平台同步摄像机状态信息
     */
    private void syncCameraOnline() {
        log.info("开始同步海康平台的摄像机状态");
        Set<String> cameraIds = new HashSet<>();
        Map<String, Object> params = new HashMap<>();//post 请求的查询参数
        params.put("pageSize", PAGE_SIZE);
        new Thread(() -> {
            try {
                int page = 1;
                while (true) {
                    params.put("pageNo", page);
                    HikOnlineResult result = request("/api/nms/v1/online/camera/get", params, HikOnlineResult.class);
                    if (!result.isSuccess()) {
                        log.error("获取摄像机信息失败: {} - {}", result.getCode(), result.getMsg());
                        break;
                    }

                    if (result.getData().getList() == null || result.getData().getList().length == 0) {
                        break;
                    }

                    for (HikOnline status : result.getData().getList()) {
                        ZaSysDevice camera = deviceService.selectZaSysDeviceByCode(status.getDeviceIndexCode(), GATE_WAY_NET_CODE);
                        if (StrUtil.equals(status.getOnline() , Constants.YES)) {
                            markOnline(camera,"设备状态同步");
                        }
                        if (StrUtil.equals(status.getOnline() , Constants.NO)) {
                            markOffline(camera,"设备状态同步");
                        }

                        cameraIds.add(status.getDeviceIndexCode());
                    }
                    if (cameraIds.size() < result.getData().getTotal()) {
                        page++;
                        sleep(1000);
                    } else {
                        break;
                    }
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }).start();
    }

    @Override
    public String getCode() {
        return PLATFORM_NAME;
    }

    @Override
    public R control(ControlVo controlVo) {
        ZaSysDevice camera = controlVo.getDevice();
        if (camera == null) {
            return R.error("设备信息不存在");
        }
        switch (controlVo.getCommand()) {
            // 拉流
            case ControlConstants.CMD_STREAM: {
                return fetchStream(camera);
            }
            // 回放
            case ControlConstants.CMD_PLAY_BACK: {
                return fetchPlayback(camera, controlVo);
            }
            // 查询回放记录
            case ControlConstants.CMD_RECORDS: {
                return R.error("不支持查询录像");
                //return fetchPlayRecords(controlVo);
            }
            // 截图
            case ControlConstants.CMD_SNAP: {
                return R.error("不支持截图");
                //return fetchSnapshot(camera);
            }
            // 云台控制
            case ControlConstants.CMD_PTZ: {
                return R.error("不支持云台控制");
                //return ptz(camera, controlVo.getValue());
            }
            // 查询
            case ControlConstants.CMD_QRY: {
                return R.error("不支持查询");
                //return qryFaceRecords(controlVo.getValue());
            }
            default:
                return R.error("不支持操作");
        }
    }

    /**
     * 尝试订阅海康告警事件
     * <p>
     * 告警事件见
     * <a
     * href="https://open.hikvision.com/docs/docId?productId=5c67f1e2f05948198c909700&version=%2F29c78ef52ca
     * 842c7933bd2b8e051e9d0&tagPath=%E9%99%84%E5%BD%95-%E9%99%84%E5%BD%95D%20%E4%BA%8B%E4%BB%B6%E5%88%97%E8%A1%A8">
     * 链接</a>
     *
     * @param platform platform
     */
    private void trySubscribe(ZaPlugin platform) {
        if (Constants.NO.equals(platform.getConfigStr("needSub", Constants.NO))) {
            return;
        }
        // 事件订阅
        HikSubReq req = new HikSubReq();
        String subEvents = platform.getConfigStr("subEvents", PlatformConstants.DEFAULT_SUB_EVENTS);
        req.setEventTypes(
                StrUtil.split(subEvents, ",", true, true)
                        .stream().map(Integer::parseInt).collect(Collectors.toList())
        );
        req.setEventDest(
                platform.getConfigStr("event_webhook_url", "http://localhost:9200/api/hk_platform/event_webhook")
        );
        try {
            HikResult result = request(
                    "/api/eventService/v1/eventSubscriptionByEventTypes", req.getRequestAsMap(), HikResult.class
            );
            log.info("海康平台订阅事件请求响应:{}", JSON.toJSONString(result));
        } catch (Exception e) {
            log.error("海康平台订阅事件请求失败,msg:{}", e.getMessage());
        }
    }

    private R qryFaceRecords(String params) {
        HashMap queryMap = JSONObject.parseObject(params, HashMap.class);
        try {

            return R.success(
                    request("/api/frs/v1/application/captureSearch", queryMap, HikFaceResp.class).getData()
            );
        } catch (Exception e) {
            log.error("查询海康人脸数据失败，msg:{}", e.getMessage());
            return R.error("操作失败,调用海康人脸查询接口失败!");
        }
    }

    /**
     * 拉流
     *
     * @param device the device
     * @return the ajax result
     */
    private R fetchStream(ZaSysDevice device) {
        Map<String, Object> params = new HashMap<>();
        params.put("cameraID", device.getCode());
        // 1-预览，2-本地录像回放，3-云存储录像回放
        params.put("playType", platform.getConfigStr("playType", "1"));
        // 流播放协议，1-ezopen、2-hls、3-rtmp、4-flv，默认为2-hls
        params.put("protocol", platform.getConfigStr("protocol", "4"));
        params.put("quality", platform.getConfigStr("quality", "2"));
        params.put("supportH265", platform.getConfigStr("supportH265", "1"));
        try {
            HikUrlResult result = request(URL_liveAddress, params, HikUrlResult.class);
            if (result.isSuccess()) {
                String stream = result.getData().getUrl();
                return R.success(stream);
            } else {
                return R.error(result.getMsg());
//                zaSysErrorService.log(ZaSysError.TYPE_API_ERROR, "海康消防平台拉流失败", result.getCode(), result.getMsg());
            }
        } catch (Exception e) {
            e.printStackTrace();
            zaSysErrorService.log(ZaSysError.TYPE_API_ERROR, "海康消防平台拉流异常", e.getMessage(), null);
        }
        return R.error("获取视频流失败");
    }

    /**
     * 查询回放
     *
     * @param device    the device
     * @param controlVo the control vo
     * @return the ajax result
     */
    private R fetchPlayback(ZaSysDevice device, ControlVo controlVo) {
        Map<String, Object> params = new HashMap<>();//post 请求的查询参数
        params.put("cameraID", device.getCode());
        // 1-预览，2-本地录像回放，3-云存储录像回放
        params.put("playType", platform.getConfigStr("playType", "3"));
        // 流播放协议，1-ezopen、2-hls、3-rtmp、4-flv，默认为2-hls
        params.put("protocol", platform.getConfigStr("protocol", "4"));
        params.put("quality", platform.getConfigStr("quality", "2"));
        params.put("supportH265", platform.getConfigStr("supportH265", "1"));
        String[] vs = controlVo.getValue().split("_");
        params.put("startTime", vs[0]); //2019-12-01 00:00:00
        params.put("stopTime", vs[1]); //2019-12-01 01:00:00
        try {
            HikUrlResult result = request(URL_liveAddress, params, HikUrlResult.class);
            if (result.isSuccess()) {
                R ajaxResult = R.success(result.getData().getUrl());
                HashMap<String, Object> data = new HashMap<>();
                data.put("playUrl", result.getData().getUrl());
                //data.put("playType", "hk");
                ajaxResult.put("data", data);

                return ajaxResult;
            } else {
                zaSysErrorService.log(ZaSysError.TYPE_API_ERROR, "海康消防平台拉回放流失败", result.getCode(), result.getMsg());
            }
        } catch (Exception e) {
            e.printStackTrace();
            zaSysErrorService.log(ZaSysError.TYPE_API_ERROR, "海康消防平台拉回放流异常", e.getMessage(), null);
        }
        return R.error("获取视频回放流失败");
    }

    /**
     * 截图
     *
     * @param device the device
     * @return the ajax result
     */
    private R fetchSnapshot(ZaSysDevice device) {
        //截图
        Map<String, Object> params = new HashMap<>();//post 请求的查询参数
        params.put("cameraIndexCode", device.getCode());
        try {
            HikUrlResult result = request("/api/video/v1/manualCapture", params, HikUrlResult.class);
            if (result.isSuccess()) {
                ByteArrayOutputStream os = new ByteArrayOutputStream();
                HttpUtil.download(result.getData().getPicUrl(), os, true);
                return R.success("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(os.toByteArray()));
            } else {
                zaSysErrorService.log(ZaSysError.TYPE_API_ERROR, "海康平台摄像机 " + device.getName() + " 截图失败", result.getCode(), result.getMsg());
            }
        } catch (Exception e) {
            e.printStackTrace();
            zaSysErrorService.log(ZaSysError.TYPE_API_ERROR, "海康平台摄像机 " + device.getName() + "截图失败异常", e.getMessage(), null);
        }
        return R.error();
    }

    /**
     * 云台控制LEFT 左转
     * //            RIGHT右转
     * //            UP 上转
     * //            DOWN 下转
     * //            ZOOM_IN 焦距变大
     * //            ZOOM_OUT 焦距变小
     * //            LEFT_UP 左上
     * //            LEFT_DOWN 左下
     * //            RIGHT_UP 右上
     * //            RIGHT_DOWN 右下
     *
     * @param device   the device
     * @param cmdValue 指令
     * @return the ajax result
     */
    private R ptz(ZaSysDevice device, String cmdValue) {
        String[] vs = cmdValue.split(":");
        int speed = (vs.length > 1) ? Integer.parseInt(vs[1]) * 10 : 50;

        Map<String, Object> params = new HashMap<>();//post 请求的查询参数
        params.put("cameraIndexCode", device.getCode());
        params.put("action", 0);
        params.put("command", vs[0]);
        params.put("speed", speed);
        try {
            HikUrlResult result = request("/api/video/v1/ptzs/controlling", params, HikUrlResult.class);
            if (result.isSuccess()) {
                //设置延迟停止
                String ptzDelay = platform.getConfigStr("ptzDelay", "3");
                executor.schedule(() -> {
                    try {
                        params.put("action", 1);
                        request("/api/video/v1/ptzs/controlling", params, HikUrlResult.class);
                    } catch (Exception e) {
                        e.printStackTrace();
                    }
                }, Integer.parseInt(ptzDelay), TimeUnit.SECONDS);
                return R.success();
            } else {
                zaSysErrorService.log(ZaSysError.TYPE_API_ERROR, "海康平台摄像机 " + device.getName() + " 云台控制失败", result.getCode(), result.getMsg());
            }
        } catch (Exception e) {
            e.printStackTrace();
            zaSysErrorService.log(ZaSysError.TYPE_API_ERROR, "海康平台摄像机 " + device.getName() + " 云台控制失败", e.getMessage(), null);
        }
        return R.error();
    }

    /**
     * 注册平台为网关
     */
    private void addGateway() {
        String code = platform.getIp().replaceAll("\\.", "");
        DeviceUtil.syncDevice(
                SyncDevice.builder()
                        .code(code)
                        .name("海康安防平台" + code)
                        .net(code)
                        .model("")
                        .typeCode(DeviceType.VAG)
                        .pfCode(getCode())
                        .wireless(Constants.YES)
                        .ip(platform.getIp())
                        .remark(JSON.toJSONString(platform))
                        .build()
        );
    }

    /**
     * 从海康平台同步摄像机信息
     */
    private int syncCamera() {
        log.info("开始同步海康消防平台的摄像机信息");
        Set<String> cameraIds = new HashSet<>();
        Map<String, Object> params = new HashMap<>();//post 请求的查询参数
        params.put("pageSize", PAGE_SIZE);
        params.put("offset", "1");
        params.put("flagId", "");
        String ids = platform.getConfigStr("enableCameraIds", "");
        CompletableFuture<Set<String>> future = CompletableFuture.supplyAsync(() -> {
            try {
                int page = 1;
                while (true) {
                    params.put("pageNo", page + "");
                    HikCameraResult result = request(URL_getCamera, params, HikCameraResult.class);
                    if (!result.isSuccess()) {
                        log.error("获取摄像机信息失败: {} - {}", result.getCode(), result.getMsg());
                        break;
                    }

                    if (result.getData().getList() == null || result.getData().getList().length == 0) {
                        break;
                    }

                    for (HikCamera camera : result.getData().getList()) {
                        if (StringUtils.isEmpty(ids)) {
                            ZaSysDevice dc = addCamera(camera);
                            cameraIds.add(dc.getCode());
                        } else if (ids.contains(camera.getCameraID())) {
                            ZaSysDevice dc = addCamera(camera);
                            cameraIds.add(dc.getCode());
                        }
                    }
                    if (cameraIds.size() < result.getData().getTotal()) {
                        page++;
                        sleep(1000);
                    } else {
                        break;
                    }
                }
            } catch (Exception e) {
                log.error("查询摄像机设备失败： {}", ExceptionUtils.getStackTrace(e));
            }

            return cameraIds;
        }).exceptionally(e -> {
            log.error("设备同步失败：{}", e.getMessage());
            return null;
        });

        /*删除不存在的摄像机
        ZaSysDevice dc = new ZaSysDevice();
        dc.setNet(GATE_WAY_NET_CODE);
        List<ZaSysDevice> list = zaSysDeviceService.selectZaSysDeviceList(dc);
        for (ZaSysDevice camera : list) {
            if (!cameraIds.contains(camera.getCode())) {
                pushDevice(camera, MqMessage.DEVICE_REMOVE, null);
            }
        }
        */
        //同步状态
        //syncCameraOnline();

        try {
            return future.get(30,TimeUnit.SECONDS).size();
        } catch (Exception e) {
            log.error("获取同步设备数据出错:{}", e.getMessage());
        }
        return 0;
    }

    /**
     * 注册摄像机设备
     *
     * @param camera the camera
     * @return za sys device
     */
    private ZaSysDevice addCamera(HikCamera camera) {
        String net = platform.getIp().replaceAll("\\.", "");
        return DeviceUtil.syncDevice(
                SyncDevice.builder()
                        .code(camera.getCameraID())
                        .name(camera.getCameraName())
                        .net(net)
                        .model("")
                        .online(camera.getCameraStatus())
                        .typeCode(DeviceType.CAMERA)
                        .pfCode(getCode())
                        .wireless(Constants.YES)
                        .remark(JSON.toJSONString(camera))
                        .build()
        );
    }

    /**
     * 发起请求，并解析结果
     *
     * @param <T>       the type parameter
     * @param api       the api
     * @param params    the params
     * @param typeClass the type class
     * @return t
     * @throws Exception the exception
     */
    private static <T> T request(String api, Map<String, Object> params, Class<T> typeClass) throws Exception {
        Map<String, String> path = new HashMap<String, String>();
        path.put("https://", "/artemis" + api);

        String result = ArtemisHttpUtil.doPostStringArtemis(artemisConfig, path, JSONObject.toJSONString(params),
                null, null, "application/json", null);// post请求application/json类型参数
        log.info("hikvision post {}, response: \r\n {}", api, result);
        return JSONObject.parseObject(result, typeClass);
    }


    /**
     * camera-id
     * 1329480597619527681
     * 1328297275686047748
     * 1328297275686047747
     *
     * @param args
     */
    public static void main(String[] args) {
        artemisConfig = new ArtemisConfig();
        artemisConfig.setHost("open.hikfirecloud.com");        // artemis网关服务器ip端口
        artemisConfig.setAppKey("29232895");                    // 秘钥appkey
        artemisConfig.setAppSecret("HeFxlMBQZ0JTAx1QbH6v");    // 秘钥appSecret

        Map<String, Object> params = new HashMap<>();//post 请求的查询参数
        params.put("pageSize", 100);
        params.put("pageNo", "1");
        params.put("offset", "1");
        params.put("flagId", "");
        try {

            HikCameraResult result = request(URL_getCamera, params, HikCameraResult.class);
            log.info(result.toString());

            params.clear();
            params.put("cameraID", "1332380666215796739");
            params.put("playType", "1");
            params.put("protocol", "4");
            params.put("quality", "2");
            params.put("supportH265", "1");
            HikUrlResult result1 = request(URL_liveAddress, params, HikUrlResult.class);
            log.info(result1.toString());
        } catch (Exception e) {
            e.printStackTrace();
        }

    }

}
