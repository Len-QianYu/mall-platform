package com.example.api.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.api.dto.UserNotificationView;
import com.example.api.mapper.OrderShipmentNotificationMapper;
import com.example.api.mapper.UserNotificationMapper;
import com.example.api.utils.Pagination;
import com.example.api.websocket.ProductNotificationWebSocketHandler;

@Service
public class UserNotificationService {
    private final UserNotificationMapper notifications;
    private final ProductNotificationService products;
    private final OrderShipmentNotificationMapper shipments;
    private final ProductNotificationWebSocketHandler sockets;
    private final AnnouncementService announcements;
    private final SupportNotificationService support;

    public UserNotificationService(UserNotificationMapper notifications, ProductNotificationService products,
        OrderShipmentNotificationMapper shipments, ProductNotificationWebSocketHandler sockets,
        AnnouncementService announcements, SupportNotificationService support) {
        this.notifications = notifications;
        this.products = products;
        this.shipments = shipments;
        this.sockets = sockets;
        this.announcements = announcements;
        this.support = support;
    }

    public int count(Integer userId, boolean unreadOnly) {
        return this.count(userId, unreadOnly, false);
    }

    public int count(Integer userId, boolean unreadOnly, boolean readOnly) {
        return this.notifications.count(userId, unreadOnly, readOnly);
    }

    public List<UserNotificationView> fetch(Integer userId, boolean unreadOnly, Pagination pagination) {
        return this.fetch(userId, unreadOnly, false, pagination);
    }

    public List<UserNotificationView> fetch(Integer userId, boolean unreadOnly, boolean readOnly, Pagination pagination) {
        return this.notifications.fetch(userId, unreadOnly, readOnly, pagination.getLimit(), pagination.getOffset());
    }

    @Transactional
    public boolean markRead(Integer userId, Long id, String type) {
        if ("SUPPORT_TICKET".equals(type) || "SUPPORT_REPLY".equals(type)) return this.support.markRead(userId, id);
        if ("ANNOUNCEMENT".equals(type)) return this.announcements.markRead(userId, id);
        // 老客户端未传类型时仍按商品通知处理；发货通知必须指定类型，避免两张表 ID 相同误标已读。
        if (!"ORDER_SHIPPED".equals(type)) return this.products.markRead(userId, id);
        boolean found = this.shipments.markRead(userId, id) > 0;
        if (found) this.refreshAfterCommit(userId);
        return found;
    }

    @Transactional
    public void markAllRead(Integer userId) {
        this.products.markAllRead(userId);
        this.shipments.markAllRead(userId);
        this.announcements.markAllRead(userId);
        this.support.markAllRead(userId);
    }

    @Transactional
    public boolean delete(Integer userId, Long id, String type) {
        if ("SUPPORT_TICKET".equals(type) || "SUPPORT_REPLY".equals(type)) return this.support.delete(userId, id);
        if ("ANNOUNCEMENT".equals(type)) return this.announcements.delete(userId, id);
        if (!"ORDER_SHIPPED".equals(type)) return this.products.delete(userId, id);
        boolean deleted = this.shipments.deleteOwned(userId, id) > 0;
        if (deleted) this.refreshAfterCommit(userId);
        return deleted;
    }

    private void refreshAfterCommit(Integer userId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() { sockets.sendRefresh(userId); }
        });
    }
}
