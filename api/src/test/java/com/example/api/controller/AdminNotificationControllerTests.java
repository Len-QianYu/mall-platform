package com.example.api.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.api.controller.admin.AdminNotificationController;
import com.example.api.dto.UserNotificationView;
import com.example.api.dto.AnnouncementRequests;
import com.example.api.dto.SentAnnouncementView;
import com.example.api.exception.TradeExceptionHandler;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.AdminNotificationInboxService;
import com.example.api.service.AnnouncementService;

@WebMvcTest(AdminNotificationController.class)
@Import({ SecurityConfiguration.class, TradeExceptionHandler.class })
class AdminNotificationControllerTests {
    @Autowired private MockMvc mvc;
    @MockitoBean private AdminNotificationInboxService notifications;
    @MockitoBean private AnnouncementService announcements;
    @MockitoBean private JwtDecoder jwtDecoder;

    @Test
    void anonymousAndOrdinaryBuyersCannotAccessAnyAdminNotificationEndpoint() throws Exception {
        this.mvc.perform(post("/admin/notification/publish").contentType(MediaType.APPLICATION_JSON)
            .content("{\"title\":\"公告\",\"content\":\"内容\"}")).andExpect(status().isUnauthorized());
        this.mvc.perform(get("/admin/notification/recipients")).andExpect(status().isUnauthorized());
        this.mvc.perform(get("/admin/notification/sent")).andExpect(status().isUnauthorized());
        this.mvc.perform(get("/admin/notification")).andExpect(status().isUnauthorized());
        this.mvc.perform(get("/admin/notification/unread-count")).andExpect(status().isUnauthorized());
        this.mvc.perform(post("/admin/notification/read-all")).andExpect(status().isUnauthorized());
        this.mvc.perform(post("/admin/notification/delete").contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":42}")).andExpect(status().isUnauthorized());
        this.authenticate("user");
        this.mvc.perform(get("/admin/notification/sent").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token"))
            .andExpect(status().isForbidden());
        this.mvc.perform(post("/admin/notification/publish").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"公告\",\"content\":\"内容\"}"))
            .andExpect(status().isForbidden());
        this.mvc.perform(get("/admin/notification/recipients").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token"))
            .andExpect(status().isForbidden());
        this.mvc.perform(get("/admin/notification").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token"))
            .andExpect(status().isForbidden());
        this.mvc.perform(get("/admin/notification/unread-count").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token"))
            .andExpect(status().isForbidden());
        this.mvc.perform(post("/admin/notification/read-all").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token"))
            .andExpect(status().isForbidden());
        this.mvc.perform(post("/admin/notification/read").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":42}"))
            .andExpect(status().isForbidden());
        this.mvc.perform(post("/admin/notification/delete").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":42}"))
            .andExpect(status().isForbidden());
        verifyNoInteractions(this.notifications, this.announcements);
    }

    @ParameterizedTest
    @ValueSource(strings = { "admin", "super_admin" })
    void sentHistoryUsesTheJwtSenderAndReturnsTheActualRecipientSnapshots(String role) throws Exception {
        this.authenticate(role);
        SentAnnouncementView item = new SentAnnouncementView();
        item.setBatchId("batch-1");
        item.setTitle("定向通知");
        item.setContent("正文");
        item.setAudience("INDIVIDUAL");
        item.setRecipientCount(2);
        item.setRecipientsJson("internal-json");
        item.setRecipients(List.of(new AnnouncementRequests.SentRecipient(8, "buyer", "买家"),
            new AnnouncementRequests.SentRecipient(9, "buyer2", "第二位买家")));
        when(this.announcements.sentCount(7, "INDIVIDUAL")).thenReturn(1);
        when(this.announcements.sent(eq(7), eq("INDIVIDUAL"), any())).thenReturn(List.of(item));
        this.mvc.perform(get("/admin/notification/sent").param("audience", "INDIVIDUAL").param("senderId", "999")
            .header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.pagination.total").value(1))
            .andExpect(jsonPath("$.payload.notifications[0].audience").value("INDIVIDUAL"))
            .andExpect(jsonPath("$.payload.notifications[0].recipientCount").value(2))
            .andExpect(jsonPath("$.payload.notifications[0].recipients[1].username").value("buyer2"))
            .andExpect(jsonPath("$.payload.notifications[0].recipientsJson").doesNotExist());
        verify(this.announcements).sent(eq(7), eq("INDIVIDUAL"), any());
    }

    @Test
    void publishesToMultipleRecipientsAndRejectsInvalidRecipientLists() throws Exception {
        this.authenticate("admin");
        when(this.announcements.publish(eq(7), any())).thenReturn(2);
        this.mvc.perform(post("/admin/notification/publish").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"title\":\"通知\",\"content\":\"正文\",\"audience\":\"INDIVIDUAL\",\"recipientIds\":[8,9]}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.recipientCount").value(2));
        verify(this.announcements).publish(7, new AnnouncementRequests.Publish("通知", "正文", "INDIVIDUAL", null, List.of(8, 9)));
        this.mvc.perform(post("/admin/notification/publish").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"title\":\"通知\",\"content\":\"正文\",\"audience\":\"INDIVIDUAL\",\"recipientIds\":[0,null]}"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void sentHistoryRejectsUnknownAudienceFiltersBeforeQuerying() throws Exception {
        this.authenticate("admin");
        this.mvc.perform(get("/admin/notification/sent").param("audience", "UNKNOWN")
            .header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(this.announcements);
    }

    @ParameterizedTest
    @ValueSource(strings = { "admin", "super_admin" })
    void bothAdminRolesPublishAsTheJwtSenderAndCanSearchRecipients(String role) throws Exception {
        this.authenticate(role);
        when(this.announcements.publish(eq(7), any())).thenReturn(3);
        this.mvc.perform(post("/admin/notification/publish").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"title\":\"公告\",\"content\":\"内容\",\"senderId\":999}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.recipientCount").value(3));
        verify(this.announcements).publish(7, new AnnouncementRequests.Publish("公告", "内容", null, null));
        when(this.announcements.recipients("buyer")).thenReturn(List.of(new AnnouncementRequests.Recipient(8, "buyer", "买家", "user")));
        this.mvc.perform(get("/admin/notification/recipients").param("keyword", "buyer")
            .header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.recipients[0].username").value("buyer"))
            .andExpect(jsonPath("$.payload.recipients[0].role").value("user"))
            .andExpect(jsonPath("$.payload.recipients[0].email").doesNotExist());
    }

    @ParameterizedTest
    @ValueSource(strings = { "{}", "{\"title\":\" \",\"content\":\"text\"}",
        "{\"title\":\"公告\",\"content\":\"text\",\"audience\":\"UNKNOWN\"}",
        "{\"title\":\"公告\",\"content\":\"text\",\"recipientId\":0}" })
    void invalidPublicationFieldsDoNotSendNotifications(String body) throws Exception {
        this.authenticate("admin");
        this.mvc.perform(post("/admin/notification/publish").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(this.announcements);
    }

    @Test
    void announcementReadAndDeleteKeepTheTypeAndJwtOwner() throws Exception {
        this.authenticate("admin");
        when(this.notifications.markRead(7, 42L, "ANNOUNCEMENT")).thenReturn(true);
        when(this.notifications.delete(7, 42L, "ANNOUNCEMENT")).thenReturn(true);
        this.mvc.perform(post("/admin/notification/read").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":42,\"type\":\"ANNOUNCEMENT\",\"userId\":999}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true));
        this.mvc.perform(post("/admin/notification/delete").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":42,\"type\":\"ANNOUNCEMENT\",\"userId\":999}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true));
        verify(this.notifications).markRead(7, 42L, "ANNOUNCEMENT");
        verify(this.notifications).delete(7, 42L, "ANNOUNCEMENT");
    }

    @ParameterizedTest
    @ValueSource(strings = { "admin", "super_admin" })
    void bothAdminRolesSeeTheirOrderSnapshotsAndUnreadCounts(String role) throws Exception {
        this.authenticate(role);
        UserNotificationView notification = new UserNotificationView();
        notification.setType("NEW_ORDER");
        notification.setId(42L);
        notification.setOrderId(99L);
        notification.setOrderNo("ORDER-99");
        notification.setBuyerId(8);
        notification.setBuyerUsername("buyer");
        notification.setBuyerName("买家名字");
        notification.setTotalAmount(new BigDecimal("168.80"));
        when(this.notifications.count(7, true)).thenReturn(1);
        when(this.notifications.fetch(eq(7), eq(true), any())).thenReturn(List.of(notification));
        this.mvc.perform(get("/admin/notification").param("unreadOnly", "true").param("userId", "999")
            .header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.payload.notifications[0].type").value("NEW_ORDER"))
            .andExpect(jsonPath("$.payload.notifications[0].orderId").value(99))
            .andExpect(jsonPath("$.payload.notifications[0].orderNo").value("ORDER-99"))
            .andExpect(jsonPath("$.payload.notifications[0].buyerUsername").value("buyer"))
            .andExpect(jsonPath("$.payload.notifications[0].buyerName").value("买家名字"))
            .andExpect(jsonPath("$.payload.notifications[0].totalAmount").value(168.80))
            .andExpect(jsonPath("$.payload.notifications[0].userId").doesNotExist())
            .andExpect(jsonPath("$.payload.unreadCount").value(1));
    }

    @Test
    void readAndReadAllUseTheJwtOwnerAndDoNotAcceptForgedRecipientIds() throws Exception {
        this.authenticate("admin");
        when(this.notifications.markRead(7, 42L, null)).thenReturn(true);
        this.mvc.perform(post("/admin/notification/read").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":42,\"userId\":999}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true));
        verify(this.notifications).markRead(7, 42L, null);
        this.mvc.perform(post("/admin/notification/read-all").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":999}"))
            .andExpect(status().isOk());
        verify(this.notifications).markAllRead(7);
    }

    @Test
    void readingSomeoneElsesNotificationReturnsAVisibleBusinessError() throws Exception {
        this.authenticate("super_admin");
        this.mvc.perform(post("/admin/notification/read").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":999}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("通知不存在"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "{}", "{\"id\":0}", "{\"id\":-1}", "{\"id\":null}" })
    void invalidReadRequestsAreRejectedBeforeWriting(String body) throws Exception {
        this.authenticate("admin");
        this.mvc.perform(post("/admin/notification/read").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(this.notifications);
    }

    @ParameterizedTest
    @ValueSource(strings = { "admin", "super_admin" })
    void deletionUsesTheJwtRecipientForBothAdminRoles(String role) throws Exception {
        this.authenticate(role);
        when(this.notifications.delete(7, 42L, null)).thenReturn(true);
        this.mvc.perform(post("/admin/notification/delete").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":42,\"userId\":999}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true));
        verify(this.notifications).delete(7, 42L, null);
    }

    @Test
    void deletingSomeoneElsesNotificationReturnsNotFound() throws Exception {
        this.authenticate("admin");
        this.mvc.perform(post("/admin/notification/delete").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":999}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("通知不存在"));
        verify(this.notifications).delete(7, 999L, null);
    }

    @ParameterizedTest
    @ValueSource(strings = { "{}", "{\"id\":0}", "{\"id\":-1}", "{\"id\":null}" })
    void invalidDeletionFieldsAreRejectedBeforeWrites(String body) throws Exception {
        this.authenticate("admin");
        this.mvc.perform(post("/admin/notification/delete").header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token")
            .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(this.notifications);
    }

    private void authenticate(String role) {
        Jwt jwt = Jwt.withTokenValue("admin-notification-token").header("alg", "RS256").subject("admin-notification-user")
            .claim("role", role).claim("userId", 7L).expiresAt(Instant.now().plusSeconds(3600)).build();
        when(this.jwtDecoder.decode("admin-notification-token")).thenReturn(jwt);
    }

    @ParameterizedTest
    @ValueSource(strings = { "admin", "super_admin" })
    void readOnlyAdminListsUseTheJwtOwnerAndDoNotCountUnreadRecords(String role) throws Exception {
        this.authenticate(role);
        UserNotificationView item = new UserNotificationView();
        item.setId(42L);
        item.setType("NEW_ORDER");
        item.setReadAt(java.time.LocalDateTime.of(2026, 12, 6, 12, 0));
        when(this.notifications.count(7, false, true)).thenReturn(1);
        when(this.notifications.count(7, true)).thenReturn(2);
        when(this.notifications.fetch(eq(7), eq(false), eq(true), any())).thenReturn(List.of(item));
        this.mvc.perform(get("/admin/notification").param("readOnly", "true").param("userId", "999")
            .header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.pagination.total").value(1))
            .andExpect(jsonPath("$.payload.unreadCount").value(2))
            .andExpect(jsonPath("$.payload.notifications[0].readAt").isNotEmpty());
        verify(this.notifications).fetch(eq(7), eq(false), eq(true), any());
    }

    @Test
    void conflictingAdminReadFiltersAreRejected() throws Exception {
        this.authenticate("admin");
        this.mvc.perform(get("/admin/notification").param("readOnly", "true").param("unreadOnly", "true")
            .header(HttpHeaders.AUTHORIZATION, "Bearer admin-notification-token"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(this.notifications);
    }
}
