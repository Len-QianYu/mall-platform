package com.example.api.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.api.dto.UserNotificationView;
import com.example.api.mapper.AdminNotificationInboxMapper;
import com.example.api.utils.Pagination;

@Service
public class AdminNotificationInboxService {
    private final AdminNotificationInboxMapper inbox;
    private final OrderNotificationService orders;
    private final AnnouncementService announcements;
    private final SupportNotificationService support;

    public AdminNotificationInboxService(AdminNotificationInboxMapper inbox, OrderNotificationService orders,
        AnnouncementService announcements, SupportNotificationService support) {
        this.inbox = inbox;
        this.orders = orders;
        this.announcements = announcements;
        this.support = support;
    }

    public int count(Integer userId, boolean unreadOnly) { return this.count(userId, unreadOnly, false); }

    public int count(Integer userId, boolean unreadOnly, boolean readOnly) { return this.inbox.count(userId, unreadOnly, readOnly); }

    public List<UserNotificationView> fetch(Integer userId, boolean unreadOnly, Pagination pagination) {
        return this.fetch(userId, unreadOnly, false, pagination);
    }

    public List<UserNotificationView> fetch(Integer userId, boolean unreadOnly, boolean readOnly, Pagination pagination) {
        return this.inbox.fetch(userId, unreadOnly, readOnly, pagination.getLimit(), pagination.getOffset());
    }

    public boolean markRead(Integer userId, Long id, String type) {
        if ("SUPPORT_TICKET".equals(type) || "SUPPORT_REPLY".equals(type)) return this.support.markRead(userId, id);
        return "ANNOUNCEMENT".equals(type) ? this.announcements.markRead(userId, id) : this.orders.markRead(userId, id);
    }

    @Transactional
    public void markAllRead(Integer userId) {
        this.orders.markAllRead(userId);
        this.announcements.markAllRead(userId);
        this.support.markAllRead(userId);
    }

    public boolean delete(Integer userId, Long id, String type) {
        if ("SUPPORT_TICKET".equals(type) || "SUPPORT_REPLY".equals(type)) return this.support.delete(userId, id);
        return "ANNOUNCEMENT".equals(type) ? this.announcements.delete(userId, id) : this.orders.delete(userId, id);
    }
}
