package com.zhian.gateway.sys.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhian.gateway.sys.domain.ZaPlugin;

import java.util.List;

/**
 * 平台信息Mapper接口
 * 
 * @author yepanpan
 * @date 2024-04-11
 */
public interface ZaPluginMapper extends BaseMapper<ZaPlugin>
{
    /**
     * 查询平台信息
     * 
     * @param code 平台代码
     * @return 平台信息
     */
    public ZaPlugin selectZaPluginByCode(String code);

    /**
     * 查询平台信息
     *
     * @param id 平台信息主键
     * @return 平台信息
     */
    public ZaPlugin selectZaPluginById(Long id);

    /**
     * 查询平台信息列表
     * 
     * @param zaPlugin 平台信息
     * @return 平台信息集合
     */
    public List<ZaPlugin> selectZaPluginList(ZaPlugin zaPlugin);

    /**
     * 新增平台信息
     * 
     * @param zaPlugin 平台信息
     * @return 结果
     */
    public int insertZaPlugin(ZaPlugin zaPlugin);

    /**
     * 修改平台信息
     * 
     * @param zaPlugin 平台信息
     * @return 结果
     */
    public int updateZaPlugin(ZaPlugin zaPlugin);

    /**
     * 删除平台信息
     * 
     * @param id 平台信息主键
     * @return 结果
     */
    public int deleteZaPluginById(Long id);

    /**
     * 批量删除平台信息
     * 
     * @param ids 需要删除的数据主键集合
     * @return 结果
     */
    public int deleteZaPluginByIds(Long[] ids);
}
