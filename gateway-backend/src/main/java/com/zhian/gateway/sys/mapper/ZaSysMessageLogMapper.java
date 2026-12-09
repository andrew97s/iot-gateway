package com.zhian.gateway.sys.mapper;

import com.zhian.gateway.sys.domain.ZaSysMessageLog;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Date;
import java.util.List;

@Mapper
public interface ZaSysMessageLogMapper {

    int insert(ZaSysMessageLog row);

    List<ZaSysMessageLog> selectByMessageId(@Param("messageId") Long messageId);

    int deleteByMessageId(@Param("messageId") Long messageId);

    int deleteByMessageIds(@Param("ids") Long[] ids);

    int deleteAll();

    /**
     * 按主键向后分页，取出所属消息已超过保留期限的推送记录
     */
    List<ZaSysMessageLog> selectByMessageCreateTimeBefore(@Param("deadline") Date deadline,
                                                          @Param("lastId") Long lastId,
                                                          @Param("limit") int limit);

    /**
     * 按主键向后分页，取出消息已经不存在的推送记录
     */
    List<ZaSysMessageLog> selectOrphansAfter(@Param("lastId") Long lastId, @Param("limit") int limit);

    /**
     * 删除所属消息已超过保留期限的推送记录
     */
    int deleteByMessageCreateTimeBefore(@Param("deadline") Date deadline);

    /**
     * 删除消息已经不存在的推送记录
     */
    int deleteOrphans();
}
