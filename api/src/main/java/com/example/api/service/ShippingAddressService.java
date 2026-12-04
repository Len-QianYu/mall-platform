package com.example.api.service;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.api.dto.ShippingAddressRequests;
import com.example.api.entity.ShippingAddressEntity;
import com.example.api.exception.TradeFailedException;
import com.example.api.mapper.ShippingAddressMapper;

@Service
public class ShippingAddressService {
    private final ShippingAddressMapper addresses;

    public ShippingAddressService(ShippingAddressMapper addresses) { this.addresses = addresses; }

    public List<ShippingAddressEntity> fetch(Integer userId) {
        return this.addresses.selectList(active(userId)
            .orderByDesc(ShippingAddressEntity::getIsDefault).orderByAsc(ShippingAddressEntity::getId));
    }

    @Transactional
    public ShippingAddressEntity create(Integer userId, ShippingAddressRequests.Save fields) {
        lock(userId);
        long count = this.addresses.selectCount(active(userId));
        if (count >= 20) throw new TradeFailedException("最多保存20个收货地址");
        boolean makeDefault = count == 0 || Boolean.TRUE.equals(fields.isDefault());
        if (makeDefault) clearDefault(userId);
        ShippingAddressEntity address = new ShippingAddressEntity();
        address.setUserId(userId);
        apply(address, fields);
        address.setIsDefault(makeDefault);
        this.addresses.insert(address);
        return address;
    }

    @Transactional
    public ShippingAddressEntity update(Integer userId, Long id, ShippingAddressRequests.Save fields) {
        lock(userId);
        ShippingAddressEntity address = own(userId, id);
        boolean makeDefault = Boolean.TRUE.equals(address.getIsDefault()) || Boolean.TRUE.equals(fields.isDefault());
        if (makeDefault) clearDefault(userId);
        apply(address, fields);
        address.setIsDefault(makeDefault);
        this.addresses.updateById(address);
        return address;
    }

    @Transactional
    public void setDefault(Integer userId, Long id) {
        lock(userId);
        own(userId, id);
        clearDefault(userId);
        this.addresses.update(Wrappers.<ShippingAddressEntity>lambdaUpdate()
            .set(ShippingAddressEntity::getIsDefault, true)
            .eq(ShippingAddressEntity::getUserId, userId).eq(ShippingAddressEntity::getId, id)
            .isNull(ShippingAddressEntity::getDeletedAt));
    }

    @Transactional
    public void delete(Integer userId, Long id) {
        lock(userId);
        ShippingAddressEntity address = own(userId, id);
        this.addresses.update(Wrappers.<ShippingAddressEntity>lambdaUpdate()
            .set(ShippingAddressEntity::getIsDefault, false)
            .set(ShippingAddressEntity::getDeletedAt, LocalDateTime.now())
            .eq(ShippingAddressEntity::getUserId, userId).eq(ShippingAddressEntity::getId, id)
            .isNull(ShippingAddressEntity::getDeletedAt));
        if (Boolean.TRUE.equals(address.getIsDefault())) {
            List<ShippingAddressEntity> remaining = fetch(userId);
            if (!remaining.isEmpty()) {
                this.addresses.update(Wrappers.<ShippingAddressEntity>lambdaUpdate()
                    .set(ShippingAddressEntity::getIsDefault, true)
                    .eq(ShippingAddressEntity::getUserId, userId)
                    .eq(ShippingAddressEntity::getId, remaining.getFirst().getId())
                    .isNull(ShippingAddressEntity::getDeletedAt));
            }
        }
    }

    private void lock(Integer userId) {
        if (this.addresses.lockUser(userId) == null) throw new TradeFailedException("账号不存在，请重新登录");
    }

    private ShippingAddressEntity own(Integer userId, Long id) {
        ShippingAddressEntity address = this.addresses.selectOne(active(userId).eq(ShippingAddressEntity::getId, id));
        if (address == null) throw new TradeFailedException("收货地址不存在，请刷新后重试");
        return address;
    }

    private void clearDefault(Integer userId) {
        this.addresses.update(Wrappers.<ShippingAddressEntity>lambdaUpdate()
            .set(ShippingAddressEntity::getIsDefault, false)
            .eq(ShippingAddressEntity::getUserId, userId)
            .eq(ShippingAddressEntity::getIsDefault, true)
            .isNull(ShippingAddressEntity::getDeletedAt));
    }

    private static LambdaQueryWrapper<ShippingAddressEntity> active(Integer userId) {
        return Wrappers.<ShippingAddressEntity>lambdaQuery()
            .eq(ShippingAddressEntity::getUserId, userId).isNull(ShippingAddressEntity::getDeletedAt);
    }

    private static void apply(ShippingAddressEntity address, ShippingAddressRequests.Save fields) {
        address.setLabel(fields.label() == null ? "" : fields.label().trim());
        address.setReceiverPhone(fields.receiverPhone().trim());
        address.setReceiverAddress(fields.receiverAddress().trim());
    }
}
