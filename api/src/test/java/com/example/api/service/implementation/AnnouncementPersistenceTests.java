package com.example.api.service.implementation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.UUID;
import java.util.List;
import java.time.LocalDateTime;

import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.api.dto.AnnouncementRequests;
import com.example.api.entity.UserEntity;
import com.example.api.exception.TradeFailedException;
import com.example.api.exception.ValidateFailedException;
import com.example.api.mapper.UserMapper;
import com.example.api.service.AdminNotificationInboxService;
import com.example.api.service.AnnouncementService;
import com.example.api.service.UserNotificationService;
import com.example.api.task.OrderPayTimeoutScanTask;
import com.example.api.task.PaymentReconciliationTask;
import com.example.api.utils.Pagination;
import com.example.api.websocket.ProductNotificationWebSocketHandler;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = { "alipay.enabled=false", "seckill.expiry-enabled=false" })
@Transactional
class AnnouncementPersistenceTests {
    @Autowired private UserMapper users;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AnnouncementService announcements;
    @Autowired private UserNotificationService inbox;
    @Autowired private AdminNotificationInboxService adminInbox;
    @MockitoBean private Producer producer;
    @MockitoBean private PushConsumer consumer;
    @MockitoBean private OrderPayTimeoutScanTask timeoutScan;
    @MockitoBean private PaymentReconciliationTask reconciliation;
    @MockitoBean private ProductNotificationWebSocketHandler sockets;

    @ParameterizedTest
    @ValueSource(strings = { "admin", "super_admin" })
    void individualDeliveryIsPrivateAndReadDeleteCannotCrossOwnersOrNotificationTypes(String role) {
        var sender = user(role, 1);
        var recipient = user("user", 1);
        var stranger = user("user", 1);
        assertEquals(1, this.announcements.publish(sender.getId(),
            new AnnouncementRequests.Publish(" 标题 ", " 内容\n第二行 ", "INDIVIDUAL", recipient.getId())));
        assertEquals(0, this.inbox.count(stranger.getId(), false));
        assertEquals(0, this.inbox.count(sender.getId(), false));
        var item = this.inbox.fetch(recipient.getId(), true, Pagination.paginate(1, 20, 1)).getFirst();
        assertEquals("ANNOUNCEMENT", item.getType());
        assertEquals("标题", item.getTitle());
        assertEquals("内容\n第二行", item.getContent());
        var json = JsonMapper.builder().build().writeValueAsString(item);
        assertFalse(json.contains("senderId"));
        assertFalse(json.contains("senderUsername"));
        assertFalse(json.contains("recipientUsername"));
        assertFalse(json.contains("audience"));
        assertFalse(this.inbox.markRead(stranger.getId(), item.getId(), "ANNOUNCEMENT"));
        assertFalse(this.inbox.delete(stranger.getId(), item.getId(), "ANNOUNCEMENT"));
        assertTrue(this.inbox.markRead(recipient.getId(), item.getId(), "ANNOUNCEMENT"));
        assertEquals(0, this.inbox.count(recipient.getId(), true));
        assertEquals(1, this.inbox.count(recipient.getId(), false, true));
        assertEquals(item.getId(), this.inbox.fetch(recipient.getId(), false, true, Pagination.paginate(1, 1, 1)).getFirst().getId());
        assertTrue(this.inbox.delete(recipient.getId(), item.getId(), "ANNOUNCEMENT"));
        assertEquals(0, this.inbox.count(recipient.getId(), false));
        verifyNoInteractions(this.sockets);
    }

    @Test
    void defaultBroadcastIncludesEnabledRolesAndOnlyAdminsSeeDeliverySnapshots() {
        var sender = user("admin", 1);
        var buyer = user("user", 1);
        var superAdmin = user("super_admin", 1);
        var disabled = user("user", 0);
        assertTrue(this.announcements.publish(sender.getId(),
            new AnnouncementRequests.Publish("群发", "正文", null, null)) >= 3);
        assertEquals(1, this.inbox.count(buyer.getId(), true));
        assertEquals(1, this.announcements.sentCount(sender.getId(), "GROUP"));
        var sent = this.announcements.sent(sender.getId(), "GROUP", Pagination.paginate(1, 20, 1)).getFirst();
        assertEquals("GROUP", sent.getAudience());
        assertTrue(sent.getRecipientCount() >= 3);
        assertTrue(sent.getRecipients().isEmpty());
        assertEquals(0, this.inbox.count(disabled.getId(), false));
        var adminItem = this.adminInbox.fetch(superAdmin.getId(), true, Pagination.paginate(1, 20, 1)).getFirst();
        assertEquals(sender.getUsername(), adminItem.getSenderUsername());
        assertEquals("GROUP", adminItem.getAudience());
        var shopAdminItem = this.inbox.fetch(sender.getId(), true, Pagination.paginate(1, 20, 1)).getFirst();
        assertEquals(sender.getId(), shopAdminItem.getSenderId());
        sender.setName("后来改名");
        this.users.updateById(sender);
        assertEquals("测试姓名", this.adminInbox.fetch(superAdmin.getId(), false,
            Pagination.paginate(1, 20, 1)).getFirst().getSenderName());
        this.adminInbox.markAllRead(superAdmin.getId());
        assertEquals(0, this.adminInbox.count(superAdmin.getId(), true));
        assertEquals(1, this.adminInbox.count(superAdmin.getId(), false, true));
        assertEquals("ANNOUNCEMENT", this.adminInbox.fetch(superAdmin.getId(), false, true, Pagination.paginate(1, 1, 1)).getFirst().getType());
        assertEquals(0, this.inbox.count(superAdmin.getId(), true));
        assertEquals(1, this.inbox.count(buyer.getId(), true));
    }

    @ParameterizedTest
    @ValueSource(strings = { "admin", "super_admin" })
    void multipleRecipientsShareOnePermanentSentRecordAndOtherAdminsCannotSeeIt(String role) {
        var sender = user(role, 1);
        var first = user("user", 1);
        var second = user("user", 1);
        var otherAdmin = user("admin", 1);
        assertEquals(2, this.announcements.publish(sender.getId(),
            new AnnouncementRequests.Publish("定向通知", "正文", "INDIVIDUAL", null,
                List.of(first.getId(), second.getId(), first.getId()))));
        assertEquals(1, this.inbox.count(first.getId(), true));
        assertEquals(1, this.inbox.count(second.getId(), true));
        assertEquals(0, this.inbox.count(otherAdmin.getId(), false));
        assertEquals(1, this.announcements.sentCount(sender.getId(), ""));
        assertEquals(0, this.announcements.sentCount(otherAdmin.getId(), ""));
        var sent = this.announcements.sent(sender.getId(), "INDIVIDUAL", Pagination.paginate(1, 20, 1)).getFirst();
        assertEquals(2, sent.getRecipientCount());
        assertEquals(List.of(first.getId(), second.getId()), sent.getRecipients().stream().map(AnnouncementRequests.SentRecipient::id).toList());
        assertEquals(List.of(first.getUsername(), second.getUsername()), sent.getRecipients().stream().map(AnnouncementRequests.SentRecipient::username).toList());
        for (var recipient : List.of(first, second)) {
            var received = this.inbox.fetch(recipient.getId(), false, Pagination.paginate(1, 20, 1)).getFirst();
            assertTrue(this.inbox.delete(recipient.getId(), received.getId(), "ANNOUNCEMENT"));
            recipient.setName("后来的姓名");
            this.users.updateById(recipient);
        }
        assertEquals(1, this.announcements.sentCount(sender.getId(), "INDIVIDUAL"));
        var retained = this.announcements.sent(sender.getId(), "", Pagination.paginate(1, 20, 1)).getFirst();
        assertEquals("测试姓名", retained.getRecipients().getFirst().name());
        assertEquals(sent.getBatchId(), retained.getBatchId());
    }

    @Test
    void sentHistoryFiltersAndPaginatesPublicationsRatherThanDeliveryCopies() {
        var sender = user("admin", 1);
        var recipient = user("user", 1);
        this.announcements.publish(sender.getId(), new AnnouncementRequests.Publish("群发", "正文", null, null));
        this.announcements.publish(sender.getId(), new AnnouncementRequests.Publish("单发", "正文", "INDIVIDUAL", recipient.getId()));
        assertEquals(2, this.announcements.sentCount(sender.getId(), ""));
        assertEquals(1, this.announcements.sentCount(sender.getId(), "GROUP"));
        assertEquals(1, this.announcements.sentCount(sender.getId(), "INDIVIDUAL"));
        var first = this.announcements.sent(sender.getId(), "", Pagination.paginate(2, 1, 1));
        var second = this.announcements.sent(sender.getId(), "", Pagination.paginate(2, 1, 2));
        assertEquals(1, first.size());
        assertEquals(1, second.size());
        assertNotEquals(first.getFirst().getBatchId(), second.getFirst().getBatchId());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void anInvalidRecipientRollsBackEveryDeliveryAndDoesNotCreateASentRecord() {
        var sender = user("admin", 1);
        var enabled = user("user", 1);
        var disabled = user("user", 0);
        try {
            assertThrows(TradeFailedException.class, () -> this.announcements.publish(sender.getId(),
                new AnnouncementRequests.Publish("通知", "正文", "INDIVIDUAL", null, List.of(enabled.getId(), disabled.getId()))));
            assertEquals(0, this.inbox.count(enabled.getId(), false));
            assertEquals(0, this.inbox.count(disabled.getId(), false));
            assertEquals(0, this.announcements.sentCount(sender.getId(), ""));
            verifyNoInteractions(this.sockets);
        } finally {
            this.jdbc.update("DELETE FROM announcement_notification WHERE sender_id = ?", sender.getId());
            this.jdbc.update("DELETE FROM announcement_publication WHERE sender_id = ?", sender.getId());
            for (var row : List.of(sender, enabled, disabled)) this.users.deleteById(row.getId());
        }
    }

    @Test
    void invalidDisabledRecipientsAndNonAdminSendersDoNotReceivePublications() {
        var sender = user("admin", 1);
        var disabled = user("user", 0);
        var buyer = user("user", 1);
        assertThrows(ValidateFailedException.class, () -> this.announcements.publish(sender.getId(),
            new AnnouncementRequests.Publish("标题", "正文", "UNKNOWN", null)));
        assertThrows(TradeFailedException.class, () -> this.announcements.publish(sender.getId(),
            new AnnouncementRequests.Publish("标题", "正文", "INDIVIDUAL", disabled.getId())));
        assertThrows(TradeFailedException.class, () -> this.announcements.publish(buyer.getId(),
            new AnnouncementRequests.Publish("标题", "正文", "INDIVIDUAL", sender.getId())));
        assertThrows(ValidateFailedException.class, () -> this.announcements.publish(sender.getId(),
            new AnnouncementRequests.Publish("标题", "正文", "INDIVIDUAL", null)));
        assertThrows(ValidateFailedException.class, () -> this.announcements.publish(sender.getId(),
            new AnnouncementRequests.Publish("标题", "正文", "GROUP", buyer.getId())));
        assertEquals(0, this.inbox.count(disabled.getId(), false));
    }

    @Test
    void recipientSearchReturnsActiveAccountsAndSupportsNameUsernameAndExactId() {
        var recipient = user("user", 1);
        var disabled = user("user", 0);
        var admin = user("admin", 1);
        var superAdmin = user("super_admin", 1);
        assertEquals("user", this.announcements.recipients(recipient.getUsername()).getFirst().role());
        assertEquals("admin", this.announcements.recipients(admin.getUsername()).getFirst().role());
        assertEquals("super_admin", this.announcements.recipients(superAdmin.getUsername()).getFirst().role());
        assertEquals(recipient.getId(), this.announcements.recipients(recipient.getUsername()).getFirst().id());
        assertEquals(recipient.getId(), this.announcements.recipients(recipient.getId().toString()).getFirst().id());
        assertTrue(this.announcements.recipients(disabled.getUsername()).isEmpty());
        assertTrue(this.announcements.recipients("%").stream().noneMatch(row -> row.id().equals(recipient.getId())));
    }

    private UserEntity user(String role, int status) {
        var user = new UserEntity();
        user.setUsername("an" + UUID.randomUUID().toString().replace("-", "").substring(0, 14));
        user.setName("测试姓名");
        user.setPassword("unused-test-password");
        user.setRole(role);
        user.setStatus(status);
        user.setRegisteredAt(LocalDateTime.now());
        this.users.insert(user);
        return user;
    }
}
