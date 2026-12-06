package com.example.api.websocket;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import com.example.api.entity.ProductNotificationEntity;
import com.example.api.entity.OrderNotificationEntity;
import com.example.api.entity.OrderShipmentNotificationEntity;
import com.example.api.mapper.UserMapper;

import tools.jackson.databind.json.JsonMapper;

@Component
public class ProductNotificationWebSocketHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(ProductNotificationWebSocketHandler.class);
    private record Connection(Integer userId, Instant expiresAt, long authVersion, WebSocketSession session) { }
    private record NotificationMessage(String type, Object notification) { }
    private record SupportRefresh(String type, String ticketId) { }

    private final ConcurrentHashMap<Integer, ConcurrentHashMap<String, Connection>> connections = new ConcurrentHashMap<>();
    private final JsonMapper json;
    private final UserMapper users;

    public ProductNotificationWebSocketHandler(JsonMapper json) { this(json, null); }

    @Autowired
    public ProductNotificationWebSocketHandler(JsonMapper json, UserMapper users) {
        this.json = json;
        this.users = users;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws IOException {
        Object userId = session.getAttributes().get(NotificationHandshakeInterceptor.USER_ID);
        Object expiry = session.getAttributes().get(NotificationHandshakeInterceptor.TOKEN_EXPIRES_AT);
        if (!(userId instanceof Integer owner) || !(expiry instanceof Instant expiresAt) || !expiresAt.isAfter(Instant.now())) {
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        session.setTextMessageSizeLimit(512);
        Object version = session.getAttributes().get(NotificationHandshakeInterceptor.AUTH_VERSION);
        Connection connection = new Connection(owner, expiresAt, version instanceof Number value ? value.longValue() : 0L,
            new ConcurrentWebSocketSessionDecorator(session, 10000, 65536));
        this.connections.compute(owner, (id, existing) -> {
            ConcurrentHashMap<String, Connection> group = existing == null ? new ConcurrentHashMap<>() : existing;
            group.put(session.getId(), connection);
            return group;
        });
        this.send(connection, new TextMessage("{\"type\":\"ready\"}"));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        Connection connection = this.find(session);
        if (connection == null || !this.current(connection)) {
            session.close(CloseStatus.POLICY_VIOLATION);
            this.remove(session);
        } else if ("ping".equals(message.getPayload())) {
            this.send(connection, new TextMessage("{\"type\":\"pong\"}"));
        } else {
            session.close(CloseStatus.BAD_DATA);
            this.remove(session);
        }
    }

    public void sendNotification(ProductNotificationEntity notification) {
        this.sendNotification(notification.getUserId(), notification.getId(), "notification", notification);
    }

    public void sendOrderNotification(OrderNotificationEntity notification) {
        this.sendNotification(notification.getUserId(), notification.getId(), "order_notification", notification);
    }

    public void sendShipmentNotification(OrderShipmentNotificationEntity notification) {
        this.sendNotification(notification.getUserId(), notification.getId(), "notification", notification);
    }

    private void sendNotification(Integer userId, Long id, String type, Object notification) {
        Map<String, Connection> recipients = this.connections.get(userId);
        if (recipients == null) return;
        try {
            TextMessage message = new TextMessage(this.json.writeValueAsString(new NotificationMessage(type, notification)));
            recipients.values().forEach(connection -> this.send(connection, message));
        } catch (RuntimeException error) {
            log.warn("通知 {} 已保存，但实时推送失败", id, error);
        }
    }

    public void sendRefresh(Integer userId) {
        this.sendRefresh(userId, "refresh");
    }

    public void sendOrderRefresh(Integer userId) {
        this.sendRefresh(userId, "order_refresh");
    }

    public void sendSupportRefresh(Integer userId, String ticketId) {
        Map<String, Connection> recipients = this.connections.get(userId);
        if (recipients == null) return;
        TextMessage message = new TextMessage(this.json.writeValueAsString(new SupportRefresh("support_refresh", ticketId)));
        recipients.values().forEach(connection -> this.send(connection, message));
    }

    private void sendRefresh(Integer userId, String type) {
        Map<String, Connection> recipients = this.connections.get(userId);
        if (recipients != null) recipients.values().forEach(connection -> this.send(connection, new TextMessage("{\"type\":\"" + type + "\"}")));
    }

    @Scheduled(fixedDelay = 30000)
    public void closeExpiredConnections() {
        this.connections.values().forEach(group -> group.values().forEach(connection -> {
            if (!this.current(connection)) this.close(connection);
        }));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) { this.remove(session); }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable error) throws IOException {
        this.remove(session);
        session.close(CloseStatus.SERVER_ERROR);
    }

    private Connection find(WebSocketSession session) {
        Map<String, Connection> group = this.connections.get(session.getAttributes().get(NotificationHandshakeInterceptor.USER_ID));
        return group == null ? null : group.get(session.getId());
    }

    private void send(Connection connection, TextMessage message) {
        if (!this.current(connection)) {
            this.close(connection);
            return;
        }
        try {
            connection.session().sendMessage(message);
        } catch (IOException | RuntimeException error) {
            log.debug("用户 {} 的通知连接已断开", connection.userId(), error);
            this.close(connection);
        }
    }

    private void close(Connection connection) {
        this.remove(connection.session());
        try { connection.session().close(CloseStatus.POLICY_VIOLATION); }
        catch (IOException | RuntimeException error) { log.debug("关闭通知连接失败", error); }
    }

    private boolean current(Connection connection) {
        if (!connection.expiresAt().isAfter(Instant.now()) || !connection.session().isOpen()) return false;
        if (this.users == null) return true;
        try {
            var user = this.users.selectById(connection.userId());
            return user != null && Integer.valueOf(1).equals(user.getStatus())
                && connection.authVersion() == (user.getAuthVersion() == null ? 0L : user.getAuthVersion());
        } catch (DataAccessException error) { return false; }
    }

    private void remove(WebSocketSession session) {
        Object owner = session.getAttributes().get(NotificationHandshakeInterceptor.USER_ID);
        if (!(owner instanceof Integer userId)) return;
        this.connections.computeIfPresent(userId, (id, group) -> {
            group.remove(session.getId());
            return group.isEmpty() ? null : group;
        });
    }
}
