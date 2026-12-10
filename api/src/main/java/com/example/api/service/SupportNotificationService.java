package com.example.api.service;

import java.time.LocalDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.example.api.entity.SupportNotificationEntity;
import com.example.api.mapper.SupportNotificationMapper;
import com.example.api.websocket.ProductNotificationWebSocketHandler;

@Service
public class SupportNotificationService {
    private static final Logger log = LoggerFactory.getLogger(SupportNotificationService.class);
    private final SupportNotificationMapper notifications;
    private final ProductNotificationWebSocketHandler sockets;
    public SupportNotificationService(SupportNotificationMapper notifications, ProductNotificationWebSocketHandler sockets) {
        this.notifications=notifications; this.sockets=sockets;
    }
    public void admins(String ticketId, String title, String content) {
        notifications.notifyAdmins(ticketId,title,content);
        notifications.selectList(new QueryWrapper<SupportNotificationEntity>().select("DISTINCT user_id")
            .eq("ticket_id",ticketId).isNull("read_at")).stream().map(SupportNotificationEntity::getUserId)
            .forEach(this::refreshAfterCommit);
    }
    public void send(int userId, String ticketId, String type, String title, String content) {
        var n=new SupportNotificationEntity(); n.setUserId(userId); n.setTicketId(ticketId); n.setType(type);
        n.setTitle(title); n.setContent(content); notifications.insert(n); refreshAfterCommit(userId);
    }
    public void changed(String ticketId, int owner) {
        var recipients = new java.util.LinkedHashSet<>(notifications.activeAdminIds());
        recipients.add(owner);
        // 只推送标识；客户端仍经本人/管理员接口鉴权读取已提交的消息。
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                for (int userId : recipients) {
                    try { sockets.sendSupportRefresh(userId, ticketId); }
                    catch (RuntimeException error) { log.warn("人工对话已保存，实时刷新失败，用户 {}",userId,error); }
                }
            }
        });
    }
    @Transactional
    public boolean markRead(int owner, long id) {
        // 重复标记已读仍返回成功；始终按接收人检查归属。
        if (notifications.selectCount(new QueryWrapper<SupportNotificationEntity>().eq("id",id).eq("user_id",owner))==0) return false;
        notifications.update(new UpdateWrapper<SupportNotificationEntity>().eq("id",id).eq("user_id",owner)
            .isNull("read_at").set("read_at",LocalDateTime.now()));
        refreshAfterCommit(owner); return true;
    }
    @Transactional
    public void markAllRead(int owner) {
        if (notifications.update(new UpdateWrapper<SupportNotificationEntity>().eq("user_id",owner).isNull("read_at")
            .set("read_at",LocalDateTime.now()))>0) refreshAfterCommit(owner);
    }
    @Transactional
    public boolean delete(int owner, long id) {
        boolean deleted=notifications.delete(new QueryWrapper<SupportNotificationEntity>().eq("id",id).eq("user_id",owner))>0;
        if (deleted) refreshAfterCommit(owner); return deleted;
    }
    @Transactional
    public void deleteForTicket(String ticketId) {
        var recipients=notifications.selectList(new QueryWrapper<SupportNotificationEntity>().select("DISTINCT user_id")
            .eq("ticket_id",ticketId)).stream().map(SupportNotificationEntity::getUserId).toList();
        if (notifications.delete(new QueryWrapper<SupportNotificationEntity>().eq("ticket_id",ticketId))>0)
            recipients.forEach(this::refreshAfterCommit);
    }
    private void refreshAfterCommit(int userId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try { sockets.sendRefresh(userId); sockets.sendOrderRefresh(userId); }
                catch (RuntimeException error) { log.warn("人工客服通知已保存，实时刷新失败，用户 {}",userId,error); }
            }
        });
    }
}
