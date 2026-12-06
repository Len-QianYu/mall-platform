package com.example.api.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.example.api.dto.UserNotificationView;

@Mapper
public interface AdminNotificationInboxMapper {
    @Select("""
        <script>
        SELECT (SELECT COUNT(*) FROM order_notification WHERE user_id = #{userId}
            <if test="unreadOnly">AND read_at IS NULL</if>
            <if test="readOnly">AND read_at IS NOT NULL</if>)
            + (SELECT COUNT(*) FROM announcement_notification WHERE user_id = #{userId}
            <if test="unreadOnly">AND read_at IS NULL</if>
            <if test="readOnly">AND read_at IS NOT NULL</if>)
            + (SELECT COUNT(*) FROM mall_ai.support_notification WHERE user_id = #{userId}
            <if test="unreadOnly">AND read_at IS NULL</if>
            <if test="readOnly">AND read_at IS NOT NULL</if>)
        </script>
        """)
    int count(@Param("userId") Integer userId, @Param("unreadOnly") boolean unreadOnly, @Param("readOnly") boolean readOnly);

    @Select("""
        <script>
        SELECT id, 'NEW_ORDER' AS type, order_id, order_no, buyer_id, buyer_username, buyer_name,
               total_amount, read_at, created_at, NULL AS title, NULL AS content, NULL AS sender_id,
               NULL AS sender_username, NULL AS sender_name, NULL AS audience,
               NULL AS recipient_username, NULL AS recipient_name, NULL AS ticket_id
        FROM order_notification WHERE user_id = #{userId}
            <if test="unreadOnly">AND read_at IS NULL</if>
            <if test="readOnly">AND read_at IS NOT NULL</if>
        UNION ALL
        SELECT id, 'ANNOUNCEMENT', NULL, NULL, NULL, NULL, NULL, NULL, read_at, created_at,
               title, content, sender_id, sender_username, sender_name, audience,
               recipient_username, recipient_name, NULL
        FROM announcement_notification WHERE user_id = #{userId}
            <if test="unreadOnly">AND read_at IS NULL</if>
            <if test="readOnly">AND read_at IS NOT NULL</if>
        UNION ALL
        SELECT id, type COLLATE utf8mb4_general_ci, NULL, NULL, NULL, NULL, NULL, NULL, read_at, created_at,
               title COLLATE utf8mb4_general_ci, content COLLATE utf8mb4_general_ci,
               NULL, NULL, NULL, NULL, NULL, NULL, ticket_id
        FROM mall_ai.support_notification WHERE user_id = #{userId}
            <if test="unreadOnly">AND read_at IS NULL</if>
            <if test="readOnly">AND read_at IS NOT NULL</if>
        ORDER BY created_at DESC, type ASC, id DESC
        LIMIT #{limit} OFFSET #{offset}
        </script>
        """)
    List<UserNotificationView> fetch(@Param("userId") Integer userId, @Param("unreadOnly") boolean unreadOnly, @Param("readOnly") boolean readOnly,
        @Param("limit") Integer limit, @Param("offset") Integer offset);
}
