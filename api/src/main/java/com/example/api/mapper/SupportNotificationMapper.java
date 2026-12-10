package com.example.api.mapper;

import org.apache.ibatis.annotations.*;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.api.entity.SupportNotificationEntity;

@Mapper
public interface SupportNotificationMapper extends BaseMapper<SupportNotificationEntity> {
    @Select("SELECT id FROM user WHERE status=1 AND role IN ('admin','super_admin')")
    java.util.List<Integer> activeAdminIds();
    @Insert("""
        INSERT INTO mall_ai.support_notification (user_id,ticket_id,type,title,content)
        SELECT id,#{ticketId},'SUPPORT_TICKET',#{title},#{content} FROM user
        WHERE status=1 AND role IN ('admin','super_admin')
        """)
    int notifyAdmins(@Param("ticketId") String ticketId, @Param("title") String title, @Param("content") String content);
}
