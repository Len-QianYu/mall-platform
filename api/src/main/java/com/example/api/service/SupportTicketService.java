package com.example.api.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.example.api.dto.SupportRequests;
import com.example.api.entity.*;
import com.example.api.exception.*;
import com.example.api.mapper.*;
import com.example.api.utils.*;
import tools.jackson.databind.json.JsonMapper;

@Service
public class SupportTicketService {
    private final SupportTicketMapper tickets;
    private final SupportMessageMapper messages;
    private final UserMapper users;
    private final OrderMapper orders;
    private final ConversationMapper conversations;
    private final ConversationTurnMapper turns;
    private final SupportNotificationService notifications;
    private final JsonMapper json;
    public SupportTicketService(SupportTicketMapper tickets,SupportMessageMapper messages,UserMapper users,
        OrderMapper orders,ConversationMapper conversations,ConversationTurnMapper turns,
        SupportNotificationService notifications,JsonMapper json) {
        this.tickets=tickets; this.messages=messages; this.users=users; this.orders=orders;
        this.conversations=conversations; this.turns=turns; this.notifications=notifications; this.json=json;
    }
    @Transactional(readOnly=true)
    public ResultTemplate list(int actor,boolean admin,String status,boolean mine,int page,int pageSize) {
        if (admin) requireStaff(actor);
        validateStatus(status);
        var q=new QueryWrapper<SupportTicketEntity>();
        if (!admin) q.eq("user_id",actor);
        if (!status.isEmpty()) q.eq("status",status);
        if (admin && mine) q.eq("assignee_id",actor);
        var p=Pagination.paginate(tickets.selectCount(q).intValue(),Math.min(Math.max(pageSize,1),50),page);
        var rows=tickets.list(admin?null:actor,status,admin && mine?actor:null,p.getLimit(),p.getOffset());
        return new ResultTemplate().putPayload("tickets",rows).putPayload("pagination",p);
    }
    @Transactional(readOnly=true)
    public ResultTemplate detail(int actor,boolean admin,String id,Long before) {
        var ticket=tickets.selectById(id); access(ticket,actor,admin);
        enrich(ticket);
        var q=new QueryWrapper<SupportMessageEntity>().eq("ticket_id",id);
        if (before!=null) q.lt("id",before);
        var rows=messages.selectList(q.orderByDesc("id").last("LIMIT 51"));
        boolean more=rows.size()>50;
        if (more) rows=new ArrayList<>(rows.subList(0,50));
        Collections.reverse(rows);
        enrichMessageAvatars(rows);
        return new ResultTemplate().putPayload("ticket",ticket).putPayload("messages",rows).putPayload("hasMore",more)
            .putPayload("context",json.readValue(ticket.getContextSnapshot(),ContextTurn[].class));
    }
    @Transactional
    public SupportTicketEntity create(int owner,SupportRequests.Create fields) {
        // 锁用户以串行化同号创建和未解决工单数量检查，不依赖单进程内存锁。
        if (conversations.lockOwner(owner)==null) throw missing();
        String subject=text(fields.subject(),120), content=text(fields.content(),4000);
        String hash=hash(json.writeValueAsString(List.of(subject,content,
            fields.orderId()==null?"":fields.orderId().toString(),fields.conversationId()==null?"":fields.conversationId())));
        var old=tickets.selectOne(new QueryWrapper<SupportTicketEntity>().eq("user_id",owner).eq("creation_key",fields.requestId()));
        if (old!=null) {
            if (!hash.equals(old.getRequestHash())) throw new TradeFailedException("同一请求号不能用于不同工单内容");
            return old;
        }
        if (tickets.selectCount(new QueryWrapper<SupportTicketEntity>().eq("user_id",owner).ne("status","RESOLVED"))>=5)
            throw new TradeFailedException("最多同时保留5个未解决工单，请先处理已有工单");
        var ticket=new SupportTicketEntity(); ticket.setId(UUID.randomUUID().toString()); ticket.setUserId(owner);
        ticket.setCreationKey(fields.requestId()); ticket.setRequestHash(hash); ticket.setSubject(subject);
        ticket.setOrderId(fields.orderId());
        if (fields.orderId()!=null) {
            var order=orders.selectById(fields.orderId());
            if (order==null || !Objects.equals(order.getUserId(),owner)) throw new ValidateFailedException("请选择本人的订单");
            ticket.setOrderNo(order.getOrderNo());
        }
        ticket.setConversationId(fields.conversationId());
        ticket.setContextSnapshot(json.writeValueAsString(snapshot(owner,fields.conversationId())));
        ticket.setStatus("WAITING"); ticket.setUpdatedAt(LocalDateTime.now()); tickets.insert(ticket);
        insertMessage(ticket,owner,"USER",fields.requestId(),content);
        notifications.admins(ticket.getId(),subject,"收到新的客服工单，请查看并处理");
        notifications.changed(ticket.getId(), owner);
        return tickets.selectById(ticket.getId());
    }
    @Transactional
    public SupportTicketEntity claim(int staff,String id) {
        var ticket=tickets.lock(id); access(ticket,staff,true);
        if ("RESOLVED".equals(ticket.getStatus())) throw new TradeFailedException("该工单已解决");
        if (ticket.getAssigneeId()!=null && !Objects.equals(ticket.getAssigneeId(),staff)) {
            var assignee=users.selectById(ticket.getAssigneeId());
            if (assignee!=null && Objects.equals(assignee.getStatus(),1) && isStaff(assignee))
                throw new TradeFailedException("该工单已由其他管理员接单");
        }
        if (Objects.equals(ticket.getAssigneeId(),staff)) return ticket;
        ticket.setAssigneeId(staff); ticket.setStatus("IN_PROGRESS"); ticket.setUpdatedAt(LocalDateTime.now()); tickets.updateById(ticket);
        notifications.send(ticket.getUserId(),id,"SUPPORT_REPLY",ticket.getSubject(),"人工客服已接单，正在处理你的问题");
        notifications.changed(id, ticket.getUserId());
        return ticket;
    }
    @Transactional
    public SupportMessageEntity reply(int actor,boolean admin,String id,SupportRequests.Reply fields) {
        var ticket=tickets.lock(id); access(ticket,actor,admin);
        if (admin) requireAssignee(ticket,actor);
        String content=text(fields.content(),4000), hash=hash(content);
        var old=messages.selectOne(new QueryWrapper<SupportMessageEntity>().eq("ticket_id",id)
            .eq("sender_id",actor).eq("sender_type",admin?"STAFF":"USER").eq("request_id",fields.requestId()));
        if (old!=null) {
            if (!hash.equals(old.getRequestHash())) throw new TradeFailedException("同一请求号不能用于不同回复内容");
            return old;
        }
        if ("RESOLVED".equals(ticket.getStatus())) throw new TradeFailedException("该工单已解决，请新建工单");
        var message=insertMessage(ticket,actor,admin?"STAFF":"USER",fields.requestId(),content);
        ticket.setUpdatedAt(LocalDateTime.now()); tickets.updateById(ticket);
        if (admin) notifications.send(ticket.getUserId(),id,"SUPPORT_REPLY",ticket.getSubject(),"人工客服已回复，请查看工单");
        else notifyStaff(ticket,"用户补充了工单信息，请查看");
        notifications.changed(id, ticket.getUserId());
        return messages.selectById(message.getId());
    }
    @Transactional
    public SupportTicketEntity resolve(int actor,boolean admin,String id) {
        var ticket=tickets.lock(id); access(ticket,actor,admin);
        if (admin) requireAssignee(ticket,actor);
        if ("RESOLVED".equals(ticket.getStatus())) return ticket;
        ticket.setStatus("RESOLVED"); ticket.setResolvedAt(LocalDateTime.now()); ticket.setUpdatedAt(LocalDateTime.now()); tickets.updateById(ticket);
        if (admin) notifications.send(ticket.getUserId(),id,"SUPPORT_REPLY",ticket.getSubject(),"人工客服已将工单标记为已解决");
        else notifyStaff(ticket,"用户已将工单标记为已解决");
        notifications.changed(id, ticket.getUserId());
        return ticket;
    }
    @Transactional
    public void deleteResolved(int staff,String id) {
        requireStaff(staff);
        var ticket=tickets.lock(id);
        if (ticket==null) throw missing();
        if (!"RESOLVED".equals(ticket.getStatus()))
            throw new TradeFailedException("只有已解决的工单可以删除");
        messages.delete(new QueryWrapper<SupportMessageEntity>().eq("ticket_id",id));
        notifications.deleteForTicket(id);
        tickets.deleteById(id);
        notifications.changed(id,ticket.getUserId());
    }
    private void notifyStaff(SupportTicketEntity ticket,String content) {
        var assignee=ticket.getAssigneeId()==null?null:users.selectById(ticket.getAssigneeId());
        if (assignee!=null && Objects.equals(assignee.getStatus(),1) && isStaff(assignee))
            notifications.send(assignee.getId(),ticket.getId(),"SUPPORT_TICKET",ticket.getSubject(),content);
        else notifications.admins(ticket.getId(),ticket.getSubject(),content);
    }
    private SupportMessageEntity insertMessage(SupportTicketEntity ticket,int actor,String type,String key,String content) {
        var user=users.selectById(actor);
        var message=new SupportMessageEntity(); message.setTicketId(ticket.getId()); message.setSenderId(actor);
        message.setSenderType(type); message.setSenderName(user.getUsername()); message.setRequestId(key);
        message.setRequestHash(hash(content)); message.setContent(content); messages.insert(message); return message;
    }
    public record ContextTurn(String userContent,String assistantContent,String status) {}
    private List<ContextTurn> snapshot(int owner,String id) {
        if (id==null) return List.of();
        var c=conversations.selectById(id);
        if (c==null || c.getDeletedAt()!=null || !Objects.equals(c.getUserId(),owner)) throw new ValidateFailedException("请选择本人的有效会话");
        var recent=turns.selectList(new QueryWrapper<ConversationTurnEntity>().eq("conversation_id",id).orderByDesc("turn_number").last("LIMIT 10"));
        Collections.reverse(recent);
        return recent.stream().map(t -> new ContextTurn(excerpt(t.getUserContent()),excerpt(t.getAssistantContent()),t.getStatus())).toList();
    }
    private String excerpt(String value) {
        String safe=MemoryText.redact(value); return safe.substring(0,Math.min(safe.length(),2000));
    }
    private void enrich(SupportTicketEntity ticket) {
        var owner=users.selectById(ticket.getUserId());
        if (owner!=null) {
            ticket.setRequesterUsername(owner.getUsername()); ticket.setRequesterAvatarUrl(owner.getAvatarUrl());
        }
        if (ticket.getAssigneeId()!=null) {
            var staff=users.selectById(ticket.getAssigneeId());
            if (staff!=null) {
                ticket.setAssigneeName(staff.getUsername()); ticket.setAssigneeAvatarUrl(staff.getAvatarUrl());
            }
        }
    }
    private void enrichMessageAvatars(List<SupportMessageEntity> rows) {
        var senderIds=rows.stream().map(SupportMessageEntity::getSenderId).filter(Objects::nonNull).distinct().toList();
        if (senderIds.isEmpty()) return;
        var avatars=new HashMap<Integer,String>();
        users.selectList(new QueryWrapper<UserEntity>().select("id","avatar_url").in("id",senderIds))
            .forEach(user -> avatars.put(user.getId(),user.getAvatarUrl()));
        rows.forEach(message -> message.setSenderAvatarUrl(avatars.get(message.getSenderId())));
    }
    private void access(SupportTicketEntity ticket,int actor,boolean admin) {
        if (ticket==null || (!admin && !Objects.equals(ticket.getUserId(),actor))) throw missing();
        if (admin) {
            requireStaff(actor);
        }
    }
    private void requireStaff(int actor) {
        var user=users.selectById(actor);
        if (user==null || !Objects.equals(user.getStatus(),1) || !isStaff(user))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"需要管理员权限");
    }
    private boolean isStaff(UserEntity user) { return "admin".equals(user.getRole()) || "super_admin".equals(user.getRole()); }
    private void requireAssignee(SupportTicketEntity ticket,int actor) {
        if (!Objects.equals(ticket.getAssigneeId(),actor)) throw new TradeFailedException("请先接单，只有接单管理员可以回复或解决工单");
    }
    private void validateStatus(String status) {
        if (!Set.of("","WAITING","IN_PROGRESS","RESOLVED").contains(status)) throw new ValidateFailedException("工单状态筛选无效");
    }
    private String text(String value,int max) {
        if (value==null || value.isBlank() || value.length()>max) throw new ValidateFailedException("请填写有效的工单内容");
        String safe=MemoryText.redact(value).strip();
        if (safe.length()>max) throw new ValidateFailedException("工单内容过长，请缩短后提交");
        return safe;
    }
    private String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }
    private ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND,"工单不存在或无权访问"); }
}
