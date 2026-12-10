package com.example.api.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import com.example.api.dto.AnnouncementRequests.Recipient;
import com.example.api.dto.SentAnnouncementView;

@Mapper
public interface AnnouncementMapper {
    @Select("""
        SELECT id, username, name, role FROM user WHERE status = 1
        AND (#{keyword} = '' OR LOCATE(#{keyword}, username) > 0 OR LOCATE(#{keyword}, name) > 0
            OR CAST(id AS CHAR) = #{keyword})
        ORDER BY id LIMIT 30
        """)
    List<Recipient> recipients(@Param("keyword") String keyword);

    @Insert("""
        <script>
        INSERT INTO announcement_notification
            (batch_id, user_id, recipient_username, recipient_name, sender_id, sender_username,
             sender_name, title, content, audience, created_at)
        SELECT #{batchId}, recipient.id, recipient.username, recipient.name,
               sender.id, sender.username, sender.name, #{title}, #{content}, #{audience}, CURRENT_TIMESTAMP(6)
        FROM user recipient JOIN user sender ON sender.id = #{senderId}
        WHERE recipient.status = 1 AND sender.status = 1 AND sender.role IN ('admin', 'super_admin')
          <if test="audience == 'INDIVIDUAL'">
          AND recipient.id IN
            <foreach collection="recipientIds" item="recipientId" open="(" separator="," close=")">
                #{recipientId}
            </foreach>
          </if>
        ORDER BY recipient.id
        </script>
        """)
    int publish(@Param("batchId") String batchId, @Param("senderId") Integer senderId,
        @Param("title") String title, @Param("content") String content,
        @Param("audience") String audience, @Param("recipientIds") List<Integer> recipientIds);

    @Insert("""
        INSERT INTO announcement_publication
            (batch_id, sender_id, sender_username, sender_name, title, content, audience,
             recipient_count, recipients_json, created_at)
        SELECT batch_id, MAX(sender_id), MAX(sender_username), MAX(sender_name), MAX(title), MAX(content),
               MAX(audience), COUNT(*),
               CASE WHEN MAX(audience) = 'GROUP' THEN JSON_ARRAY()
                    ELSE JSON_ARRAYAGG(JSON_OBJECT('id', user_id, 'username', recipient_username, 'name', recipient_name)) END,
               MIN(created_at)
        FROM announcement_notification WHERE batch_id = #{batchId}
        GROUP BY batch_id
        """)
    int recordPublication(@Param("batchId") String batchId);

    @Select("""
        SELECT COUNT(*) FROM announcement_publication
        WHERE sender_id = #{senderId} AND (#{audience} = '' OR audience = #{audience})
        """)
    int sentCount(@Param("senderId") Integer senderId, @Param("audience") String audience);

    @Select("""
        SELECT batch_id, title, content, audience, sender_username, sender_name,
               recipient_count, recipients_json, created_at
        FROM announcement_publication
        WHERE sender_id = #{senderId} AND (#{audience} = '' OR audience = #{audience})
        ORDER BY created_at DESC, batch_id DESC LIMIT #{limit} OFFSET #{offset}
        """)
    List<SentAnnouncementView> sent(@Param("senderId") Integer senderId, @Param("audience") String audience,
        @Param("limit") Integer limit, @Param("offset") Integer offset);

    @Select("SELECT user_id FROM announcement_notification WHERE batch_id = #{batchId} ORDER BY user_id")
    List<Integer> deliveredUserIds(@Param("batchId") String batchId);

    @Update("""
        UPDATE announcement_notification SET read_at = COALESCE(read_at, CURRENT_TIMESTAMP(6))
        WHERE id = #{id} AND user_id = #{userId}
        """)
    int markRead(@Param("userId") Integer userId, @Param("id") Long id);

    @Update("UPDATE announcement_notification SET read_at = CURRENT_TIMESTAMP(6) WHERE user_id = #{userId} AND read_at IS NULL")
    int markAllRead(@Param("userId") Integer userId);

    @Delete("DELETE FROM announcement_notification WHERE id = #{id} AND user_id = #{userId}")
    int deleteOwned(@Param("userId") Integer userId, @Param("id") Long id);
}
