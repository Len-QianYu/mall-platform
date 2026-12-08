package com.example.api.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import com.example.api.dto.SupportRequests;
import com.example.api.entity.*;
import com.example.api.exception.*;
import com.example.api.mapper.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class SupportTicketServiceTests {
    SupportTicketMapper tickets=mock(SupportTicketMapper.class);
    SupportMessageMapper messages=mock(SupportMessageMapper.class);
    UserMapper users=mock(UserMapper.class);
    OrderMapper orders=mock(OrderMapper.class);
    ConversationMapper conversations=mock(ConversationMapper.class);
    ConversationTurnMapper turns=mock(ConversationTurnMapper.class);
    SupportNotificationService notifications=mock(SupportNotificationService.class);
    SupportTicketService service=new SupportTicketService(tickets,messages,users,orders,conversations,turns,notifications,JsonMapper.builder().build());
    @BeforeEach void setup() {
        when(conversations.lockOwner(7)).thenReturn(7);
        when(users.selectById(7)).thenReturn(user(7,"buyer","user"));
        when(users.selectById(10)).thenReturn(user(10,"agent","admin"));
        when(users.selectById(11)).thenReturn(user(11,"other","super_admin"));
        when(tickets.selectCount(any())).thenReturn(0L);
    }
    UserEntity user(int id,String name,String role) {
        var u=new UserEntity(); u.setId(id); u.setUsername(name); u.setRole(role); return u;
    }
    SupportTicketEntity ticket() {
        var t=new SupportTicketEntity(); t.setId("ticket"); t.setUserId(7); t.setSubject("售后问题"); t.setStatus("WAITING"); t.setContextSnapshot("[]"); return t;
    }
    SupportRequests.Create create() { return new SupportRequests.Create("request-0000000001","售后问题","请帮我处理",null,null); }
    @Test void repeatedCreationReturnsSameTicketAndNotifiesOnlyOnce() {
        var saved=new AtomicReference<SupportTicketEntity>();
        when(tickets.insert(any(SupportTicketEntity.class))).thenAnswer(call -> { saved.set(call.getArgument(0)); return 1; });
        when(tickets.selectById(anyString())).thenAnswer(call -> saved.get());
        var first=service.create(7,create());
        when(tickets.selectOne(any())).thenReturn(first);
        assertEquals(first.getId(),service.create(7,create()).getId());
        verify(tickets,times(1)).insert(any(SupportTicketEntity.class)); verify(messages,times(1)).insert(any(SupportMessageEntity.class));
        verify(notifications,times(1)).admins(anyString(),eq("售后问题"),anyString());
        assertThrows(TradeFailedException.class,()->service.create(7,new SupportRequests.Create(create().requestId(),"其他问题","不同内容",null,null)));
    }
    @Test void anotherUsersOrderAndConversationCannotBeAttached() {
        var order=new OrderEntity(); order.setUserId(8); when(orders.selectById(99L)).thenReturn(order);
        assertThrows(ValidateFailedException.class,()->service.create(7,new SupportRequests.Create(create().requestId(),"问题","内容",99L,null)));
        var c=new ConversationEntity(); c.setUserId(8); when(conversations.selectById("conversation")).thenReturn(c);
        assertThrows(ValidateFailedException.class,()->service.create(7,new SupportRequests.Create(create().requestId(),"问题","内容",null,"conversation")));
        verify(tickets,never()).insert(any(SupportTicketEntity.class)); verifyNoInteractions(notifications);
    }
    @Test void fiveOpenTicketsPreventAnotherNewTicket() {
        when(tickets.selectCount(any())).thenReturn(5L);
        assertThrows(TradeFailedException.class,()->service.create(7,create())); verifyNoInteractions(notifications);
    }
    @Test void claimedTicketCannotBeTakenByAnotherActiveStaffMember() {
        var t=ticket(); when(tickets.lock("ticket")).thenReturn(t);
        service.claim(10,"ticket"); assertEquals("IN_PROGRESS",t.getStatus()); assertEquals(10,t.getAssigneeId());
        service.claim(10,"ticket"); assertThrows(TradeFailedException.class,()->service.claim(11,"ticket"));
        verify(tickets,times(1)).updateById(t); verify(notifications,times(1)).send(eq(7),eq("ticket"),eq("SUPPORT_REPLY"),anyString(),anyString());
    }
    @Test void inactiveStaffAssignmentCanBeClaimedByAnotherStaffMember() {
        var t=ticket(); t.setAssigneeId(10); var inactive=user(10,"agent","admin"); inactive.setStatus(0);
        when(users.selectById(10)).thenReturn(inactive); when(tickets.lock("ticket")).thenReturn(t);
        service.claim(11,"ticket"); assertEquals(11,t.getAssigneeId());
    }
    @Test void onlyOwnerOrAssignedStaffCanReplyAndNormalUserCannotPretendToBeStaff() {
        var t=ticket(); t.setAssigneeId(10); when(tickets.lock("ticket")).thenReturn(t);
        var reply=new SupportRequests.Reply("request-0000000002","内容");
        assertThrows(ResponseStatusException.class,()->service.reply(8,false,"ticket",reply));
        assertThrows(TradeFailedException.class,()->service.reply(11,true,"ticket",reply));
        assertThrows(ResponseStatusException.class,()->service.reply(7,true,"ticket",reply)); verifyNoInteractions(notifications);
    }
    @Test void replyRetriesDoNotDuplicateMessagesOrNotificationsEvenAfterResolution() {
        var t=ticket(); t.setAssigneeId(10); when(tickets.lock("ticket")).thenReturn(t);
        var saved=new AtomicReference<SupportMessageEntity>();
        when(messages.insert(any(SupportMessageEntity.class))).thenAnswer(call -> { var m=call.<SupportMessageEntity>getArgument(0); m.setId(1L); saved.set(m); return 1; });
        when(messages.selectById(1L)).thenAnswer(call -> saved.get());
        var fields=new SupportRequests.Reply("request-0000000002","已处理");
        var first=service.reply(10,true,"ticket",fields); when(messages.selectOne(any())).thenReturn(first); t.setStatus("RESOLVED");
        assertSame(first,service.reply(10,true,"ticket",fields)); verify(messages,times(1)).insert(any(SupportMessageEntity.class));
        verify(notifications,times(1)).send(eq(7),eq("ticket"),eq("SUPPORT_REPLY"),anyString(),anyString());
        assertThrows(TradeFailedException.class,()->service.reply(10,true,"ticket",new SupportRequests.Reply(fields.requestId(),"不同回复")));
    }
    @Test void resolvedTicketsRejectNewMessagesAndRepeatedResolutionIsHarmless() {
        var t=ticket(); t.setStatus("RESOLVED"); when(tickets.lock("ticket")).thenReturn(t);
        assertThrows(TradeFailedException.class,()->service.reply(7,false,"ticket",new SupportRequests.Reply("request-0000000002","再问一下")));
        assertSame(t,service.resolve(7,false,"ticket")); verifyNoInteractions(notifications);
    }
    @Test void activeAdminsCanDeleteResolvedTicketsWithTheirMessagesAndNotifications() {
        var t=ticket(); t.setStatus("RESOLVED"); t.setAssigneeId(10);
        when(tickets.lock("ticket")).thenReturn(t);
        service.deleteResolved(11,"ticket");
        var ordered=inOrder(tickets,messages,notifications);
        ordered.verify(tickets).lock("ticket");
        ordered.verify(messages).delete(argThat(q -> {
            var query=(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<?>)q;
            return query.getSqlSegment().contains("ticket_id") && query.getParamNameValuePairs().containsValue("ticket");
        }));
        ordered.verify(notifications).deleteForTicket("ticket");
        ordered.verify(tickets).deleteById("ticket");
        ordered.verify(notifications).changed("ticket",7);
    }
    @Test void unfinishedTicketsCannotBeDeleted() {
        var t=ticket(); when(tickets.lock("ticket")).thenReturn(t);
        for (String status:List.of("WAITING","IN_PROGRESS")) {
            t.setStatus(status);
            assertThrows(TradeFailedException.class,()->service.deleteResolved(10,"ticket"));
        }
        verify(tickets,never()).deleteById(anyString()); verifyNoInteractions(messages,notifications);
    }
    @Test void buyersAndDisabledAdminsCannotDeleteTickets() {
        assertEquals(403,assertThrows(ResponseStatusException.class,()->service.deleteResolved(7,"ticket")).getStatusCode().value());
        var staff=users.selectById(10); staff.setStatus(0);
        assertEquals(403,assertThrows(ResponseStatusException.class,()->service.deleteResolved(10,"ticket")).getStatusCode().value());
        verifyNoInteractions(tickets,messages,notifications);
    }
    @Test void missingTicketDeletionDoesNotTouchAnyOtherRecords() {
        assertEquals(404,assertThrows(ResponseStatusException.class,()->service.deleteResolved(10,"missing")).getStatusCode().value());
        verifyNoInteractions(messages,notifications); verify(tickets,never()).deleteById(anyString());
    }
    @Test void contextIsCopiedFromOwnedHistoryAndSecretsAreRedacted() {
        var c=new ConversationEntity(); c.setUserId(7); when(conversations.selectById("conversation")).thenReturn(c);
        var turn=new ConversationTurnEntity(); turn.setUserContent("Bearer secret-token 手机13800138000"); turn.setAssistantContent("部分回答"); turn.setStatus("FAILED");
        when(turns.selectList(any())).thenReturn(new ArrayList<>(List.of(turn)));
        service.create(7,new SupportRequests.Create(create().requestId(),"问题","密码：secret",null,"conversation"));
        var ticket=ArgumentCaptor.forClass(SupportTicketEntity.class); verify(tickets).insert(ticket.capture());
        assertFalse(ticket.getValue().getContextSnapshot().contains("secret-token")); assertFalse(ticket.getValue().getContextSnapshot().contains("13800138000"));
        assertTrue(ticket.getValue().getContextSnapshot().contains("FAILED"));
        var message=ArgumentCaptor.forClass(SupportMessageEntity.class); verify(messages).insert(message.capture()); assertFalse(message.getValue().getContent().contains("secret"));
    }
    @Test void anotherUserCannotReadTicketDetails() {
        when(tickets.selectById("ticket")).thenReturn(ticket());
        assertThrows(ResponseStatusException.class,()->service.detail(8,false,"ticket",null)); verifyNoInteractions(messages);
        verify(users,never()).selectList(any());
    }
    @Test void detailsUseCurrentParticipantAvatarsAndEachHistoricalSendersOwnAvatar() {
        var t=ticket(); t.setAssigneeId(10); when(tickets.selectById("ticket")).thenReturn(t);
        var buyer=users.selectById(7); buyer.setAvatarUrl("/avatars/buyer.png");
        var agent=users.selectById(10); agent.setAvatarUrl("/avatars/agent.png");
        var former=users.selectById(11); former.setAvatarUrl("/avatars/former.png");
        when(users.selectList(any())).thenReturn(List.of(buyer,agent,former));
        var rows=new ArrayList<SupportMessageEntity>();
        for (int sender:List.of(11,10,7,7,99)) {
            var message=new SupportMessageEntity(); message.setId(5L-rows.size());
            message.setTicketId("ticket"); message.setSenderId(sender);
            message.setSenderType(sender==7?"USER":"STAFF"); rows.add(message);
        }
        when(messages.selectList(any())).thenReturn(rows);
        var result=service.detail(10,true,"ticket",null);
        assertEquals("/avatars/buyer.png",t.getRequesterAvatarUrl());
        assertEquals("/avatars/agent.png",t.getAssigneeAvatarUrl());
        var returned=(List<?>)result.getPayload().get("messages");
        assertNull(((SupportMessageEntity)returned.get(0)).getSenderAvatarUrl());
        assertEquals("/avatars/buyer.png",((SupportMessageEntity)returned.get(1)).getSenderAvatarUrl());
        assertEquals("/avatars/buyer.png",((SupportMessageEntity)returned.get(2)).getSenderAvatarUrl());
        assertEquals("/avatars/agent.png",((SupportMessageEntity)returned.get(3)).getSenderAvatarUrl());
        assertEquals("/avatars/former.png",((SupportMessageEntity)returned.get(4)).getSenderAvatarUrl());
        verify(users,times(1)).selectList(any());
        var serialized=JsonMapper.builder().build().writeValueAsString(result);
        assertTrue(serialized.contains("\"requesterAvatarUrl\":\"/avatars/buyer.png\""));
        assertTrue(serialized.contains("\"senderAvatarUrl\":\"/avatars/former.png\""));
        assertFalse(serialized.contains("\"senderId\""));
    }
}
