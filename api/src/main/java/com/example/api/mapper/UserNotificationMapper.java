package com.example.api.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.example.api.dto.UserNotificationView;

@Mapper
public interface UserNotificationMapper {
    @Select("""
        <script>
        SELECT
            (SELECT COUNT(*) FROM product_notification WHERE user_id = #{userId}
                <if test="unreadOnly">AND read_at IS NULL</if>
            <if test="readOnly">AND read_at IS NOT NULL</if>)
            + (SELECT COUNT(*) FROM order_shipment_notification WHERE user_id = #{userId}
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

    // 合并后再排序、分页，避免多种通知各自分页导致遗漏或重复。
    @Select("""
        <script>
        SELECT id, type, product_id, product_name, product_image, old_price, new_price,
               NULL AS order_id, NULL AS order_no, NULL AS total_amount, NULL AS shipped_at,
               read_at, created_at, NULL AS title, NULL AS content, NULL AS sender_id,
               NULL AS sender_username, NULL AS sender_name, NULL AS audience,
               NULL AS recipient_username, NULL AS recipient_name, NULL AS ticket_id
        FROM product_notification WHERE user_id = #{userId}
            <if test="unreadOnly">AND read_at IS NULL</if>
            <if test="readOnly">AND read_at IS NOT NULL</if>
        UNION ALL
        SELECT id, 'ORDER_SHIPPED' AS type, NULL, NULL, NULL, NULL, NULL,
               order_id, order_no, total_amount, shipped_at, read_at, created_at,
               NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL
        FROM order_shipment_notification WHERE user_id = #{userId}
            <if test="unreadOnly">AND read_at IS NULL</if>
            <if test="readOnly">AND read_at IS NOT NULL</if>
        UNION ALL
        SELECT a.id, 'ANNOUNCEMENT', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL,
               a.read_at, a.created_at, a.title, a.content,
               CASE WHEN viewer.role IN ('admin', 'super_admin') THEN a.sender_id END,
               CASE WHEN viewer.role IN ('admin', 'super_admin') THEN a.sender_username END,
               CASE WHEN viewer.role IN ('admin', 'super_admin') THEN a.sender_name END,
               CASE WHEN viewer.role IN ('admin', 'super_admin') THEN a.audience END,
               CASE WHEN viewer.role IN ('admin', 'super_admin') THEN a.recipient_username END,
               CASE WHEN viewer.role IN ('admin', 'super_admin') THEN a.recipient_name END, NULL
        FROM announcement_notification a JOIN user viewer ON viewer.id = a.user_id
        WHERE a.user_id = #{userId}
            <if test="unreadOnly">AND a.read_at IS NULL</if>
            <if test="readOnly">AND a.read_at IS NOT NULL</if>
        UNION ALL
        SELECT id, type COLLATE utf8mb4_general_ci, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL,
               read_at, created_at, title COLLATE utf8mb4_general_ci, content COLLATE utf8mb4_general_ci,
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
