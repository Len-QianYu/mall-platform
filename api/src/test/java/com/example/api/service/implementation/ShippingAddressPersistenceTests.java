package com.example.api.service.implementation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.example.api.dto.ShippingAddressRequests;
import com.example.api.entity.UserEntity;
import com.example.api.exception.TradeFailedException;
import com.example.api.service.ShippingAddressService;
import com.example.api.service.UserService;
import com.example.api.task.OrderPayTimeoutScanTask;
import com.example.api.task.PaymentReconciliationTask;

@SpringBootTest(properties = { "rustfs.endpoint=http://127.0.0.1:1", "seckill.expiry-enabled=false" })
@Transactional
class ShippingAddressPersistenceTests {
    @Autowired private ShippingAddressService addresses;
    @Autowired private UserService users;
    @MockitoBean private Producer rocketMQProducer;
    @MockitoBean private PushConsumer orderPayTimeoutConsumer;
    @MockitoBean private OrderPayTimeoutScanTask orderPayTimeoutScanTask;
    @MockitoBean private PaymentReconciliationTask paymentReconciliationTask;

    @Test
    void maintainsOneDefaultThroughCreateEditSwitchAndDelete() {
        Integer userId = newUser();
        var home = this.addresses.create(userId, fields("家", false));
        var office = this.addresses.create(userId, fields("公司", false));
        assertTrue(home.getIsDefault());
        assertFalse(office.getIsDefault());
        assertEquals(2, this.addresses.fetch(userId).size());
        this.addresses.update(userId, office.getId(), fields(" 公司新址 ", true));
        var list = this.addresses.fetch(userId);
        assertEquals(office.getId(), list.getFirst().getId());
        assertEquals("公司新址", list.getFirst().getLabel());
        assertEquals(1, list.stream().filter(address -> address.getIsDefault()).count());
        this.addresses.setDefault(userId, home.getId());
        assertEquals(home.getId(), this.addresses.fetch(userId).getFirst().getId());
        this.addresses.delete(userId, home.getId());
        assertEquals(1, this.addresses.fetch(userId).size());
        assertTrue(this.addresses.fetch(userId).getFirst().getIsDefault());
        this.addresses.delete(userId, office.getId());
        assertTrue(this.addresses.fetch(userId).isEmpty());
        assertTrue(this.addresses.create(userId, fields("新地址", false)).getIsDefault());
    }

    @Test
    void preventsReadingOrChangingAnotherAccountsOrDeletedAddress() {
        Integer owner = newUser();
        Integer stranger = newUser();
        var address = this.addresses.create(owner, fields("家", true));
        assertTrue(this.addresses.fetch(stranger).isEmpty());
        assertThrows(TradeFailedException.class, () -> this.addresses.update(stranger, address.getId(), fields("篡改", true)));
        assertThrows(TradeFailedException.class, () -> this.addresses.setDefault(stranger, address.getId()));
        assertThrows(TradeFailedException.class, () -> this.addresses.delete(stranger, address.getId()));
        assertEquals("家", this.addresses.fetch(owner).getFirst().getLabel());
        this.addresses.delete(owner, address.getId());
        assertThrows(TradeFailedException.class, () -> this.addresses.setDefault(owner, address.getId()));
    }

    @Test
    void capsActiveAddressesAndLetsDeletionFreeAPlace() {
        Integer userId = newUser();
        for (int i = 0; i < 20; i++) this.addresses.create(userId, fields("地址" + i, false));
        assertThrows(TradeFailedException.class, () -> this.addresses.create(userId, fields("超限", false)));
        this.addresses.delete(userId, this.addresses.fetch(userId).getFirst().getId());
        this.addresses.create(userId, fields("替换", false));
        assertEquals(20, this.addresses.fetch(userId).size());
    }

    private Integer newUser() {
        UserEntity user = new UserEntity();
        user.setUsername("addr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 11));
        user.setPassword("address-test-password");
        this.users.create(user);
        return user.getId();
    }

    private static ShippingAddressRequests.Save fields(String label, boolean isDefault) {
        return new ShippingAddressRequests.Save(label, "13800138000", "北京市海淀区中关村大街1号", isDefault);
    }
}
