package com.example.api.mapper;

import java.util.List;
import org.apache.ibatis.annotations.*;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.api.entity.SupportTicketEntity;

@Mapper
public interface SupportTicketMapper extends BaseMapper<SupportTicketEntity> {
    @Select("SELECT * FROM mall_ai.support_ticket WHERE id=#{id} FOR UPDATE")
    SupportTicketEntity lock(String id);

    @Select("""
        <script>
        SELECT t.*, u.username AS requester_username, a.username AS assignee_name
        FROM mall_ai.support_ticket t JOIN user u ON u.id=t.user_id
        LEFT JOIN user a ON a.id=t.assignee_id
        WHERE 1=1
        <if test="owner != null">AND t.user_id=#{owner}</if>
        <if test="status != ''">AND t.status=#{status}</if>
        <if test="assignee != null">AND t.assignee_id=#{assignee}</if>
        ORDER BY t.updated_at DESC, t.id DESC LIMIT #{limit} OFFSET #{offset}
        </script>
        """)
    List<SupportTicketEntity> list(@Param("owner") Integer owner, @Param("status") String status,
        @Param("assignee") Integer assignee, @Param("limit") int limit, @Param("offset") int offset);
}
