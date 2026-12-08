package com.example.api.service;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.example.api.mapper.SupportNotificationMapper;
import com.example.api.entity.SupportNotificationEntity;
import com.example.api.websocket.ProductNotificationWebSocketHandler;

class SupportNotificationServiceTests {
    SupportNotificationMapper notifications=mock(SupportNotificationMapper.class);
    ProductNotificationWebSocketHandler sockets=mock(ProductNotificationWebSocketHandler.class);
    SupportNotificationService service=new SupportNotificationService(notifications,sockets);
    @AfterEach void cleanup() { if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization(); }
    @Test void ticketDeletionClearsOnlyItsNotificationsAndRefreshesRecipientInboxesAfterCommit() {
        var owner=new SupportNotificationEntity(); owner.setUserId(7);
        var staff=new SupportNotificationEntity(); staff.setUserId(10);
        when(notifications.selectList(any())).thenReturn(List.of(owner,staff));
        when(notifications.delete(any())).thenReturn(2);
        TransactionSynchronizationManager.initSynchronization();
        service.deleteForTicket("ticket");
        verify(notifications).delete(argThat(q -> {
            var query=(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<?>)q;
            return query.getSqlSegment().contains("ticket_id") && query.getParamNameValuePairs().containsValue("ticket");
        }));
        verifyNoInteractions(sockets);
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
        for (int recipient:List.of(7,10)) {
            verify(sockets).sendRefresh(recipient); verify(sockets).sendOrderRefresh(recipient);
        }
    }
    @Test void rolledBackTicketDeletionDoesNotRefreshInboxes() {
        var owner=new SupportNotificationEntity(); owner.setUserId(7);
        when(notifications.selectList(any())).thenReturn(List.of(owner));
        when(notifications.delete(any())).thenReturn(1);
        TransactionSynchronizationManager.initSynchronization(); service.deleteForTicket("ticket");
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCompletion(1));
        verifyNoInteractions(sockets);
    }
    @Test void conversationRefreshWaitsForCommitAndOnlyTargetsOwnerAndActiveAdmins() {
        when(notifications.activeAdminIds()).thenReturn(List.of(10,11));
        TransactionSynchronizationManager.initSynchronization();
        service.changed("ticket",7); verifyNoInteractions(sockets);
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
        verify(sockets).sendSupportRefresh(7,"ticket"); verify(sockets).sendSupportRefresh(10,"ticket"); verify(sockets).sendSupportRefresh(11,"ticket");
        verifyNoMoreInteractions(sockets);
    }
    @Test void rollbackDoesNotPublishAConversationUpdate() {
        when(notifications.activeAdminIds()).thenReturn(List.of(10));
        TransactionSynchronizationManager.initSynchronization(); service.changed("ticket",7);
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCompletion(1));
        verifyNoInteractions(sockets);
    }
    @Test void oneDisconnectedRecipientDoesNotPreventOtherConversationUpdates() {
        when(notifications.activeAdminIds()).thenReturn(List.of(10,11));
        doThrow(new IllegalStateException("disconnected")).when(sockets).sendSupportRefresh(10,"ticket");
        TransactionSynchronizationManager.initSynchronization(); service.changed("ticket",7);
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
        verify(sockets).sendSupportRefresh(11,"ticket"); verify(sockets).sendSupportRefresh(7,"ticket");
    }
}
