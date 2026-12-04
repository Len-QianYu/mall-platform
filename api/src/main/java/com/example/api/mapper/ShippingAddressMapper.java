package com.example.api.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.api.entity.ShippingAddressEntity;

@Mapper
public interface ShippingAddressMapper extends BaseMapper<ShippingAddressEntity> {
    // 同账号的地址写入串行化，空地址簿也能安全设默认与检查数量上限。
    @Select("SELECT id FROM `user` WHERE id = #{userId} FOR UPDATE")
    Integer lockUser(@Param("userId") Integer userId);
}
