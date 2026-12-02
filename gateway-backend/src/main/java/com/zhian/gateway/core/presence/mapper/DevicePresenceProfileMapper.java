package com.zhian.gateway.core.presence.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.zhian.gateway.core.presence.domain.DevicePresenceProfile;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DevicePresenceProfileMapper extends BaseMapper<DevicePresenceProfile> {
}
