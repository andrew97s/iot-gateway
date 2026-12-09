package com.zhian.gateway.sys.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.github.pagehelper.PageHelper;
import com.zhian.gateway.common.core.cache.Cache;
import com.zhian.gateway.common.exception.ServiceException;
import com.zhian.gateway.common.utils.DateUtils;
import com.zhian.gateway.common.utils.StringUtils;
import com.zhian.gateway.common.utils.bean.BeanValidators;
import com.zhian.gateway.common.utils.spring.SpringUtils;
import com.zhian.gateway.common.utils.uuid.SnowflakeIdWorker;
import com.zhian.gateway.consts.MessageConstants;
import com.zhian.gateway.core.message.sync.MessageDeliveryService;
import com.zhian.gateway.core.message.builder.MessageBuilder;
import com.zhian.gateway.core.presence.DevicePresenceService;
import com.zhian.gateway.sys.domain.ZaSysDevice;
import com.zhian.gateway.sys.domain.ZaSysType;
import com.zhian.gateway.sys.mapper.ZaSysDeviceMapper;
import com.zhian.gateway.sys.mapper.ZaSysTypeMapper;
import com.zhian.gateway.sys.service.IZaSysDeviceService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import javax.validation.Validator;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 接入设备Service业务层处理
 *
 * @author yepanpan
 * @date 2024-05-13
 */
@Service
public class ZaSysDeviceServiceImpl extends ServiceImpl<ZaSysDeviceMapper, ZaSysDevice> implements IZaSysDeviceService {
    private static final Logger log = LoggerFactory.getLogger(ZaSysDeviceServiceImpl.class);
    private static final String CACHE_NAME = "za_sys_device";
    @Autowired
    private Cache cache;
    @Autowired
    protected Validator validator;
    @Autowired
    private ZaSysDeviceMapper zaSysDeviceMapper;
    @Autowired
    private ZaSysTypeMapper zaSysTypeMapper;

    /** 按插件编码 + 设备编码串行建档，避免两条心跳同时查空后各插一条。 */
    private final ConcurrentHashMap<String, Object> insertLocks = new ConcurrentHashMap<>();

    @PostConstruct
    public void reCache() {
        cache.deleteObject(CACHE_NAME);
    }

    /**
     * 查询接入设备
     *
     * @param code 接入设备代码
     * @param net  网关
     * @return 接入设备
     */
    @Override
    public ZaSysDevice selectZaSysDeviceByCode(String code, String net) {
        // 设备编码不能为空
        if (StringUtils.isEmpty(code)) {
            return null;
        }

        // 缓存key  = 网关 + 设备编码
        String key = (net == null ? "" : net + "_") + code;
        // 缓存查询对应设备ID
        Long id = cache.getCacheMapValue(CACHE_NAME, key);
        if (id != null) {
            return selectZaSysDeviceById(id);
        }
        // 缓存未命中 ， 查询DB & 刷新缓存
        ZaSysDevice dc = zaSysDeviceMapper.selectZaSysDeviceByCode(code, net);
        if (dc != null) {
            cache.setCacheMapValue(CACHE_NAME, key, dc.getId());
        }
        return dc;
    }

    @Override
    public ZaSysDevice selectByCode(String code, String pfCode) {
        return zaSysDeviceMapper.selectByCode(code, pfCode);
    }

    /**
     * 查询接入设备
     *
     * @param id 接入设备主键
     * @return 接入设备
     */
    @Override
    public ZaSysDevice selectZaSysDeviceById(Long id) {
        // 从缓存查询设备信息
        String key = "id_" + id;
        ZaSysDevice zaSysDevice = cache.getCacheMapValue(CACHE_NAME, key);
        if (zaSysDevice != null) {
            return zaSysDevice;
        }
        // 缓存未命中 ， 查询DB & 刷新缓存
        zaSysDevice = zaSysDeviceMapper.selectZaSysDeviceById(id);
        if (zaSysDevice != null) {
            cache.setCacheMapValue(CACHE_NAME, key, zaSysDevice);
        }
        return zaSysDevice;
    }

    /**
     * 查询接入设备列表
     *
     * @param zaSysDevice 接入设备
     * @return 接入设备
     */
    @Override
    public List<ZaSysDevice> selectZaSysDeviceList(ZaSysDevice zaSysDevice) {
        return zaSysDeviceMapper.selectZaSysDeviceList(zaSysDevice);
    }

    /**
     * 新增接入设备
     *
     * @param zaSysDevice 接入设备
     * @return 结果
     */
    @Override
    public int insertZaSysDevice(ZaSysDevice zaSysDevice) {
        if (zaSysDevice.getRemark() != null) {
            if (zaSysDevice.getRemark().length() > 500) {
                zaSysDevice.setRemark(zaSysDevice.getRemark().substring(0, 498));
            }
        }
        zaSysDevice.setId(SnowflakeIdWorker.getInstance().nextId());
        zaSysDevice.setCreateTime(DateUtils.getNowDate());
        return zaSysDeviceMapper.insertZaSysDevice(zaSysDevice);
    }

    @Override
    public ZaSysDevice insertIfAbsent(ZaSysDevice draft) {
        if (draft == null) {
            return null;
        }
        if (StringUtils.isEmpty(draft.getCode()) || StringUtils.isEmpty(draft.getPfCode())) {
            insertZaSysDevice(draft);
            return draft;
        }
        String key = draft.getPfCode() + "\0" + draft.getCode();
        Object lock = insertLocks.computeIfAbsent(key, k -> new Object());
        synchronized (lock) {
            ZaSysDevice existing = selectByCode(draft.getCode(), draft.getPfCode());
            if (existing != null) {
                return existing;
            }
            insertZaSysDevice(draft);
            return draft;
        }
    }

    /**
     * 修改接入设备
     *
     * @param zaSysDevice 接入设备
     * @return 结果
     */
    @Override
    public int updateZaSysDevice(ZaSysDevice zaSysDevice) {
        cache.deleteCacheMapValue(CACHE_NAME, "id_" + zaSysDevice.getId());
        if (StringUtils.isEmpty(zaSysDevice.getNet())) {
            cache.deleteCacheMapValue(CACHE_NAME, zaSysDevice.getCode());
        } else {
            cache.deleteCacheMapValue(CACHE_NAME, zaSysDevice.getNet() + "_" + zaSysDevice.getCode());
        }
        zaSysDevice.setUpdateTime(DateUtils.getNowDate());
        if (zaSysDevice.getRemark() != null) {
            if (zaSysDevice.getRemark().length() > 500) {
                zaSysDevice.setRemark(zaSysDevice.getRemark().substring(498));
            }
        }
        return zaSysDeviceMapper.updateZaSysDevice(zaSysDevice);
    }

    @Override
    public int updCommTime(Long deviceId) {
        return getBaseMapper()
                .update(
                        Wrappers.lambdaUpdate(ZaSysDevice.class)
                                .set(ZaSysDevice::getLastCommTime, new Date())
                                .eq(ZaSysDevice::getId, deviceId)
                );
    }

    /**
     * 批量删除接入设备
     *
     * @param ids 需要删除的接入设备主键
     * @return 结果
     */
    @Override
    public int deleteZaSysDeviceByIds(Long[] ids) {
        cache.deleteObject(CACHE_NAME);
        return zaSysDeviceMapper.deleteZaSysDeviceByIds(ids);
    }

    /**
     * 删除接入设备信息
     *
     * @param id 接入设备主键
     * @return 结果
     */
    @Override
    public int deleteZaSysDeviceById(Long id) {
        cache.deleteCacheMapValue(CACHE_NAME, "id_" + id);
        return zaSysDeviceMapper.deleteZaSysDeviceById(id);
    }

    /**
     * 重新推送所有的设备数据，使对接应用可能与本模块数据保持一致
     * 1.后台进行执行
     * 2.每次10条数据，减少应用端压力
     * 3.间隔三秒钟
     */
    @Override
    public void pushDevice() {
        Thread worker = new Thread(() -> {
            final int pageSize = 10;
            int page = 1;
            MessageDeliveryService delivery = SpringUtils.getBean(MessageDeliveryService.class);
            try {
                while (true) {
                    PageHelper.startPage(page, pageSize);
                    List<ZaSysDevice> list = zaSysDeviceMapper.selectZaSysDeviceList(new ZaSysDevice());
                    if (list == null || list.isEmpty()) {
                        break;
                    }
                    for (ZaSysDevice device : list) {
                        // 走统一投递：落库、异步推送、失败自动重试
                        delivery.submitStandalone(
                                MessageBuilder.buildDevice(device, MessageConstants.MSG_TYPE_DEVICE_ADD, "全量同步设备档案"),
                                null);
                    }
                    if (list.size() < pageSize) {
                        break;
                    }
                    page++;
                    Thread.sleep(1000L * 3);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.error("全量同步设备档案失败", e);
            }
        }, "device-full-sync");
        worker.setDaemon(true);
        worker.start();
    }

    @Override
    public void purge() {
        zaSysDeviceMapper.purge();
        cache.deleteObject(CACHE_NAME);
    }

    @Override
    public void updateDeviceOnline(String code, String pfCode, boolean online) {
        ZaSysDevice device = zaSysDeviceMapper.selectByCode(code, pfCode);
        if (device == null) return;

        DevicePresenceService presence = SpringUtils.getBean(DevicePresenceService.class);
        if (online) {
            presence.manualOnline(device, "手动修改");
        } else {
            presence.manualOffline(device, "手动修改");
        }
    }

    @Override
    public List<Map<String, Object>> selectOnlineStats() {
        return zaSysDeviceMapper.selectOnlineStats();
    }

    @Override
    public Map<String, Object> selectOnlineStatsByPlatform(String pfCode) {
        if (StringUtils.isEmpty(pfCode)) {
            return Collections.emptyMap();
        }
        Map<String, Object> row = zaSysDeviceMapper.selectOnlineStatsByPlatform(pfCode);
        return row == null ? Collections.emptyMap() : row;
    }


    /**
     * 导入数据
     *
     * @param dataList        数据列表
     * @param isUpdateSupport 是否更新支持，如果已存在，则进行更新数据
     * @param operName        操作用户
     * @return 结果
     */
    @Override
    public String importData(List<ZaSysDevice> dataList, Boolean isUpdateSupport, String operName) {
        if (StringUtils.isNull(dataList) || dataList.size() == 0) {
            throw new ServiceException("导入数据不能为空！");
        }
        int successNum = 0;
        int failureNum = 0;
        //分类
        List<ZaSysType> typeList = zaSysTypeMapper.selectZaSysTypeList(new ZaSysType());
        Map<String, String> typeMap = new HashMap<>();
        typeList.forEach(t -> {
            if (!typeMap.containsKey(t.getName())) {
                typeMap.put(t.getName(), t.getCode());
            }
        });
        StringBuilder successMsg = new StringBuilder();
        StringBuilder failureMsg = new StringBuilder();
        for (ZaSysDevice zaSysDevice : dataList) {
            try {
                //验证分类
                if (StringUtils.isEmpty(zaSysDevice.getType())) {
                    throw new ServiceException("设备分类不能为空!");
                }
                if (typeMap.containsKey(zaSysDevice.getType())) {
                    zaSysDevice.setType(typeMap.get(zaSysDevice.getType()));
                }

                // 验证是否旧设备
                ZaSysDevice old = selectZaSysDeviceByCode(zaSysDevice.getCode(), zaSysDevice.getNet());
                if (StringUtils.isNull(old)) {
                    BeanValidators.validateWithException(validator, zaSysDevice);
                    zaSysDevice.setCreateBy(operName);
                    insertZaSysDevice(zaSysDevice);
                    successNum++;
                    successMsg.append("<br/>" + successNum + "、设备 " + zaSysDevice.getCode() + " 导入成功");
                } else if (isUpdateSupport) {
                    BeanValidators.validateWithException(validator, zaSysDevice);
                    zaSysDevice.setUpdateBy(operName);
                    zaSysDevice.setId(old.getId());
                    updateZaSysDevice(zaSysDevice);
                    successNum++;
                    successMsg.append("<br/>" + successNum + "、设备 " + zaSysDevice.getCode() + " 更新成功");
                } else {
                    failureNum++;
                    failureMsg.append("<br/>" + failureNum + "、设备 " + zaSysDevice.getName() + "(" + zaSysDevice.getCode() + ")" + " 已存在");
                }
            } catch (Exception e) {
                failureNum++;
                String msg = "<br/>" + failureNum + "、设备 " + zaSysDevice.getName() + " 导入失败：";
                failureMsg.append(msg + e.getMessage());
                log.error(msg, e);
            }
        }
        if (failureNum > 0) {
            failureMsg.insert(0, "很抱歉，导入失败！共 " + failureNum + " 条数据格式不正确，错误如下：");
            throw new ServiceException(failureMsg.toString());
        } else {
            successMsg.insert(0, "恭喜您，数据已全部导入成功！共 " + successNum + " 条，数据如下：");
        }
        return successMsg.toString();
    }
}
