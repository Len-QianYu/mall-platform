package com.example.api.service;

import static org.junit.jupiter.api.Assertions.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.*;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.example.api.dto.SupportRequests;
import com.example.api.entity.*;
import com.example.api.exception.TradeFailedException;
import com.example.api.mapper.*;
import com.example.api.task.*;
import com.example.api.websocket.ProductNotificationWebSocketHandler;

@SpringBootTest(properties={"seckill.expiry-enabled=false","product-notification.delivery-enabled=false"})
@EnabledIfEnvironmentVariable(named="SUPPORT_INTEGRATION_TESTS",matches="true")
@Transactional
class SupportTicketPersistenceTests {
    @Autowired SupportTicketService service;
    @Autowired SupportTicketMapper tickets;
    @Autowired SupportMessageMapper messages;
    @Autowired SupportNotificationMapper notices;
    @Autowired UserMapper users;
    @Autowired UserNotificationService userInbox;
    @Autowired AdminNotificationInboxService staffInbox;
    @MockitoBean Producer rocketMQProducer;
    @MockitoBean PushConsumer orderPayTimeoutConsumer;
    @MockitoBean OrderPayTimeoutScanTask orderPayTimeoutScanTask;
    @MockitoBean PaymentReconciliationTask paymentReconciliationTask;
    @MockitoBean ProductNotificationWebSocketHandler sockets;
    int owner,staff,otherStaff;
    final List<Integer> createdUsers=new ArrayList<>();
    @BeforeEach void setup() { owner=createUser("user"); staff=createUser("admin"); otherStaff=createUser("super_admin"); }
    int createUser(String role) {
        var user=new UserEntity(); user.setUsername("sup"+UUID.randomUUID().toString().replace("-","").substring(0,10));
        user.setPassword("test-only"); user.setRole(role); user.setRegisteredAt(LocalDateTime.now()); users.insert(user);
        createdUsers.add(user.getId()); return user.getId();
    }
    SupportTicketEntity create() {
        return service.create(owner,new SupportRequests.Create(UUID.randomUUID().toString(),"测试人工工单","测试问题",null,null));
    }
    @AfterEach void cleanup() {
        for (var ticket : tickets.selectList(new QueryWrapper<SupportTicketEntity>().eq("user_id",owner))) {
            notices.delete(new QueryWrapper<SupportNotificationEntity>().eq("ticket_id",ticket.getId()));
            messages.delete(new QueryWrapper<SupportMessageEntity>().eq("ticket_id",ticket.getId())); tickets.deleteById(ticket.getId());
        }
        createdUsers.forEach(users::deleteById);
    }
    @Test void ticketAndRepliesPersistWithIdempotencyAndMergedNotifications() {
        var fields=new SupportRequests.Create(UUID.randomUUID().toString(),"测试人工工单","测试问题",null,null);
        var t=service.create(owner,fields); assertEquals(t.getId(),service.create(owner,fields).getId());
        assertEquals(1,userInbox.count(staff,true)); assertEquals(1,staffInbox.count(staff,true));
        var staffNotice=staffInbox.fetch(staff,true,com.example.api.utils.Pagination.paginate(1,20,1)).getFirst();
        assertEquals("SUPPORT_TICKET",staffNotice.getType()); assertEquals(t.getId(),staffNotice.getTicketId());
        assertFalse(userInbox.markRead(owner,staffNotice.getId(),"SUPPORT_TICKET"));
        service.claim(staff,t.getId());
        var reply=new SupportRequests.Reply(UUID.randomUUID().toString(),"人工已处理");
        var first=service.reply(staff,true,t.getId(),reply); assertEquals(first.getId(),service.reply(staff,true,t.getId(),reply).getId());
        assertEquals(2,userInbox.count(owner,true));
        var detail=service.detail(owner,false,t.getId(),null).getPayload();
        assertEquals(2,((List<?>)detail.get("messages")).size());
        assertEquals("IN_PROGRESS",((SupportTicketEntity)detail.get("ticket")).getStatus());
        userInbox.markAllRead(owner); assertEquals(0,userInbox.count(owner,true));
        var ownerNotice=userInbox.fetch(owner,false,com.example.api.utils.Pagination.paginate(2,20,1)).getFirst();
        assertEquals(t.getId(),ownerNotice.getTicketId()); assertNotNull(ownerNotice.getReadAt());
        assertTrue(userInbox.delete(owner,ownerNotice.getId(),ownerNotice.getType())); assertNotNull(tickets.selectById(t.getId()));
    }
    @Test void deletingResolvedTicketRemovesItsRecordsAndPreservesAnotherTicket() {
        var deleted=create(); var retained=create();
        service.resolve(owner,false,deleted.getId());
        assertTrue(notices.selectCount(new QueryWrapper<SupportNotificationEntity>().eq("ticket_id",deleted.getId()))>0);
        service.deleteResolved(staff,deleted.getId());
        assertNull(tickets.selectById(deleted.getId()));
        assertEquals(0L,messages.selectCount(new QueryWrapper<SupportMessageEntity>().eq("ticket_id",deleted.getId())));
        assertEquals(0L,notices.selectCount(new QueryWrapper<SupportNotificationEntity>().eq("ticket_id",deleted.getId())));
        assertNotNull(tickets.selectById(retained.getId()));
        assertEquals(1L,messages.selectCount(new QueryWrapper<SupportMessageEntity>().eq("ticket_id",retained.getId())));
        assertTrue(notices.selectCount(new QueryWrapper<SupportNotificationEntity>().eq("ticket_id",retained.getId()))>0);
    }
    @Test void messagePaginationDoesNotSkipOrRepeatOlderMessages() {
        var t=create();
        for (int i=0;i<52;i++) service.reply(owner,false,t.getId(),new SupportRequests.Reply(UUID.randomUUID().toString(),"补充信息"+i));
        var latest=service.detail(owner,false,t.getId(),null).getPayload();
        @SuppressWarnings("unchecked") var recent=(List<SupportMessageEntity>)latest.get("messages");
        assertEquals(50,recent.size()); assertEquals(true,latest.get("hasMore"));
        var older=service.detail(owner,false,t.getId(),recent.getFirst().getId()).getPayload();
        assertEquals(3,((List<?>)older.get("messages")).size()); assertEquals(false,older.get("hasMore"));
    }
    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void concurrentClaimsHaveExactlyOneWinner() throws Exception {
        var t=create(); var pool=Executors.newFixedThreadPool(2); var start=new CountDownLatch(1);
        try {
            List<Future<Integer>> results=new ArrayList<>();
            for (int actor : List.of(staff,otherStaff)) results.add(pool.submit(() -> {
                start.await();
                try { service.claim(actor,t.getId()); return 1; }
                catch (TradeFailedException expected) { return 0; }
            }));
            start.countDown(); assertEquals(1,results.get(0).get(15,TimeUnit.SECONDS)+results.get(1).get(15,TimeUnit.SECONDS));
            var saved=tickets.selectById(t.getId()); assertEquals("IN_PROGRESS",saved.getStatus());
            assertTrue(Set.of(staff,otherStaff).contains(saved.getAssigneeId()));
            assertEquals(1L,notices.selectCount(new QueryWrapper<SupportNotificationEntity>().eq("ticket_id",t.getId()).eq("user_id",owner)));
        } finally { pool.shutdownNow(); pool.awaitTermination(15,TimeUnit.SECONDS); }
    }
}
