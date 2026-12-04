package com.example.api.mapper;

import org.apache.ibatis.annotations.*;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.api.entity.ConversationEntity;

@Mapper
public interface ConversationMapper extends BaseMapper<ConversationEntity> {
    @Select("SELECT * FROM mall_ai.conversation WHERE id=#{id} AND user_id=#{owner} AND deleted_at IS NULL FOR UPDATE")
    ConversationEntity lock(@Param("id") String id, @Param("owner") int owner);
    @Select("SELECT id FROM user WHERE id=#{owner} FOR UPDATE")
    Integer lockOwner(@Param("owner") int owner);
}
