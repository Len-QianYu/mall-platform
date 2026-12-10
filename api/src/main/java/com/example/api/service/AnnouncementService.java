package com.example.api.service;

import java.util.List;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.api.dto.AnnouncementRequests;
import com.example.api.dto.SentAnnouncementView;
import com.example.api.exception.TradeFailedException;
import com.example.api.exception.ValidateFailedException;
import com.example.api.mapper.AnnouncementMapper;
import com.example.api.websocket.ProductNotificationWebSocketHandler;
import com.example.api.utils.Pagination;
import tools.jackson.databind.json.JsonMapper;

@Service
public class AnnouncementService {
    private static final Logger log = LoggerFactory.getLogger(AnnouncementService.class);
    private final AnnouncementMapper notifications;
    private final ProductNotificationWebSocketHandler sockets;
    private final JsonMapper json;

    public AnnouncementService(AnnouncementMapper notifications, ProductNotificationWebSocketHandler sockets, JsonMapper json) {
        this.notifications = notifications;
        this.sockets = sockets;
        this.json = json;
    }

    public List<AnnouncementRequests.Recipient> recipients(String keyword) {
        return this.notifications.recipients(keyword.strip());
    }

    @Transactional
    public int publish(Integer senderId, AnnouncementRequests.Publish fields) {
        String audience = fields.audience() == null ? "GROUP" : fields.audience();
        if (!"GROUP".equals(audience) && !"INDIVIDUAL".equals(audience))
            throw new ValidateFailedException("发送对象不正确");
        if (fields.recipientId() != null && fields.recipientIds() != null)
            throw new ValidateFailedException("请使用接收人列表或单个接收人，不能同时指定");
        List<Integer> targets = fields.recipientIds() == null
            ? (fields.recipientId() == null ? List.of() : List.of(fields.recipientId()))
            : List.copyOf(new LinkedHashSet<>(fields.recipientIds()));
        if ("INDIVIDUAL".equals(audience) && targets.isEmpty())
            throw new ValidateFailedException("请选择具体接收人");
        if ("GROUP".equals(audience) && !targets.isEmpty())
            throw new ValidateFailedException("群发时无需指定接收人");
        String batchId = UUID.randomUUID().toString();
        int count = this.notifications.publish(batchId, senderId, fields.title().strip(), fields.content().strip(),
            audience, targets);
        if (count == 0) throw new TradeFailedException("发布失败，接收人不存在、已禁用或无发布权限");
        if ("INDIVIDUAL".equals(audience) && count != targets.size())
            throw new TradeFailedException("发布失败，部分接收人不存在或已禁用，请重新选择");
        this.notifications.recordPublication(batchId);
        List<Integer> recipients = this.notifications.deliveredUserIds(batchId);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                for (Integer userId : recipients) refresh(userId);
            }
        });
        return count;
    }

    public int sentCount(Integer senderId, String audience) {
        return this.notifications.sentCount(senderId, audience);
    }

    public List<SentAnnouncementView> sent(Integer senderId, String audience, Pagination pagination) {
        List<SentAnnouncementView> items = this.notifications.sent(senderId, audience, pagination.getLimit(), pagination.getOffset());
        for (SentAnnouncementView item : items) {
            item.setRecipients(Arrays.stream(this.json.readValue(item.getRecipientsJson(), AnnouncementRequests.SentRecipient[].class))
                .sorted(Comparator.comparing(AnnouncementRequests.SentRecipient::id)).toList());
        }
        return items;
    }

    @Transactional
    public boolean markRead(Integer userId, Long id) {
        boolean found = this.notifications.markRead(userId, id) > 0;
        if (found) this.refreshAfterCommit(userId);
        return found;
    }

    @Transactional
    public void markAllRead(Integer userId) {
        if (this.notifications.markAllRead(userId) > 0) this.refreshAfterCommit(userId);
    }

    @Transactional
    public boolean delete(Integer userId, Long id) {
        boolean deleted = this.notifications.deleteOwned(userId, id) > 0;
        if (deleted) this.refreshAfterCommit(userId);
        return deleted;
    }

    private void refreshAfterCommit(Integer userId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() { refresh(userId); }
        });
    }

    private void refresh(Integer userId) {
        try {
            this.sockets.sendRefresh(userId);
            this.sockets.sendOrderRefresh(userId);
        } catch (RuntimeException error) {
            log.warn("用户 {} 的通知已保存，但实时刷新失败", userId, error);
        }
    }
}
