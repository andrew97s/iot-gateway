package com.zhian.gateway.sys.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.zhian.gateway.common.core.cache.Cache;
import com.zhian.gateway.common.utils.DateUtils;
import com.zhian.gateway.common.utils.uuid.SnowflakeIdWorker;
import com.zhian.gateway.sys.domain.ZaPlugin;
import com.zhian.gateway.sys.mapper.ZaPluginMapper;
import com.zhian.gateway.sys.service.IZaPluginService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import java.util.List;

/**
 * 平台信息Service业务层处理
 * 
 * @author yepanpan
 * @date 2024-04-11
 */
@Service
public class ZaPluginServiceImpl extends ServiceImpl<ZaPluginMapper , ZaPlugin> implements IZaPluginService
{
    private static  final  String CACHE_MAP = "za_sys_platform";
    @Autowired
    private Cache cache;

    @Autowired
    private ZaPluginMapper zaPluginMapper;

    /**
     * 缓存
     * @return
     */
    @PostConstruct
    public int reCache(){
        cache.deleteObject(CACHE_MAP);
        List<ZaPlugin> list = zaPluginMapper.selectZaPluginList(new ZaPlugin());
        list.forEach(t->{
            cache.setCacheMapValue(CACHE_MAP, "id_"+t.getId(), t);
            cache.setCacheMapValue(CACHE_MAP, "code_"+t.getCode(), t.getId());
        });
        return list.size();
    }

    /**
     * 查询平台信息
     *
     * @param code 平台代码
     * @return 平台信息
     */
    @Override
    public ZaPlugin selectZaPluginByCode(String code){
        Long id = cache.getCacheMapValue(CACHE_MAP, "code_"+code);
        if(id !=null){
            return selectZaPluginById(id);
        }else{
            return zaPluginMapper.selectZaPluginByCode(code);
        }
    }

    /**
     * 查询平台信息
     * 
     * @param id 平台信息主键
     * @return 平台信息
     */
    @Override
    public ZaPlugin selectZaPluginById(Long id)
    {
        ZaPlugin zaPlugin = cache.getCacheMapValue(CACHE_MAP, "id_"+id);
        if(zaPlugin != null){
            return zaPlugin;
        }

        return zaPluginMapper.selectZaPluginById(id);
    }

    /**
     * 查询平台信息列表
     * 
     * @param zaPlugin 平台信息
     * @return 平台信息
     */
    @Override
    public List<ZaPlugin> selectZaPluginList(ZaPlugin zaPlugin)
    {
        return zaPluginMapper.selectZaPluginList(zaPlugin);
    }

    /**
     * 新增平台信息
     * 
     * @param zaPlugin 平台信息
     * @return 结果
     */
    @Override
    public int insertZaPlugin(ZaPlugin zaPlugin)
    {
        zaPlugin.setId(SnowflakeIdWorker.getInstance().nextId());
        zaPlugin.setCreateTime(DateUtils.getNowDate());
        return zaPluginMapper.insertZaPlugin(zaPlugin) + reCache();
    }

    /**
     * 修改平台信息
     * 
     * @param zaPlugin 平台信息
     * @return 结果
     */
    @Override
    public int updateZaPlugin(ZaPlugin zaPlugin)
    {
        zaPlugin.setUpdateTime(DateUtils.getNowDate());
        return zaPluginMapper.updateZaPlugin(zaPlugin) + reCache();
    }

    /**
     * 批量删除平台信息
     * 
     * @param ids 需要删除的平台信息主键
     * @return 结果
     */
    @Override
    public int deleteZaPluginByIds(Long[] ids)
    {
        return zaPluginMapper.deleteZaPluginByIds(ids) + reCache();
    }

    /**
     * 删除平台信息信息
     * 
     * @param id 平台信息主键
     * @return 结果
     */
    @Override
    public int deleteZaPluginById(Long id)
    {
        return zaPluginMapper.deleteZaPluginById(id) + reCache();
    }
}
