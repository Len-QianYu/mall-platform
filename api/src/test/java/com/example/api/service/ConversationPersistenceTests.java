package com.example.api.service;

import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.example.api.dto.ConversationRequests;
import com.example.api.entity.*;
import com.example.api.mapper.*;
import com.example.api.exception.TradeFailedException;
import com.example.api.task.*;

@SpringBootTest(properties={"seckill.expiry-enabled=false","product-notification.delivery-enabled=false"})
@EnabledIfEnvironmentVariable(named="MEMORY_INTEGRATION_TESTS",matches="true")
@Transactional
class ConversationPersistenceTests {
    @Autowired ConversationService service;
    @Autowired ConversationMapper conversations;
    @Autowired ConversationTurnMapper turns;
    @Autowired UserMapper users;
    @MockitoBean Producer rocketMQProducer;
    @MockitoBean PushConsumer orderPayTimeoutConsumer;
    @MockitoBean OrderPayTimeoutScanTask orderPayTimeoutScanTask;
    @MockitoBean PaymentReconciliationTask paymentReconciliationTask;
    private int owner;
    @BeforeEach void setup() { owner=createUser(); }
    private int createUser() {
        var u=new UserEntity(); u.setUsername("mem"+UUID.randomUUID().toString().replace("-","").substring(0,10));
        u.setPassword("test-only"); u.setRegisteredAt(LocalDateTime.now()); users.insert(u); return u.getId();
    }
    private String key() { return UUID.randomUUID().toString(); }
    private Map<String,Object> begin(String id,String request,String message) {
        return service.start(owner,new ConversationRequests.Start(id,request,message)).getPayload();
    }
    private void finish(Map<String,Object> start,String status,String content) {
        service.update(owner,(String)start.get("conversationId"),(String)start.get("requestId"),
            new ConversationRequests.Update((String)start.get("leaseToken"),content,List.of(),status),true);
    }
    @Test void historyIsOwnerScopedAndTerminalRetryDoesNotDuplicateMessages() {
        String request=key(); var first=begin(null,request,"我叫小明，预算200元"); String id=(String)first.get("conversationId");
        finish(first,"COMPLETED","记住你的预算和名字");
        var replay=begin(id,request,"我叫小明，预算200元"); assertEquals(true,replay.get("replay"));
        assertEquals(1L,turns.selectCount(new QueryWrapper<ConversationTurnEntity>().eq("conversation_id",id)));
        int other=createUser();
        assertThrows(ResponseStatusException.class,()->service.detail(other,id,null));
        assertThrows(ResponseStatusException.class,()->service.delete(other,id));
        var next=begin(id,key(),"我刚才说的名字是什么");
        var history=(List<?>)next.get("history"); assertEquals(1,history.size());
        assertEquals("我叫小明，预算200元",((ConversationService.TurnView)history.getFirst()).userContent());
        assertThrows(TradeFailedException.class,()->begin(id,key(),"同时发送"));
        assertThrows(TradeFailedException.class,()->begin(id,request,"替换同号内容"));
    }
    @Test void stoppedAndFailedTurnsKeepPartialTextButAreExcludedFromContext() {
        var stopped=begin(null,key(),"第一轮"); String id=(String)stopped.get("conversationId"); finish(stopped,"STOPPED","部分回复");
        var restarted=begin(id,(String)stopped.get("requestId"),"第一轮"); assertEquals(false,restarted.get("replay"));
        assertNotEquals(stopped.get("leaseToken"),restarted.get("leaseToken"));
        assertThrows(TradeFailedException.class,()->finish(stopped,"COMPLETED","迟到回复"));
        finish(restarted,"FAILED","失败保留文字");
        var next=begin(id,key(),"第二轮"); assertTrue(((List<?>)next.get("history")).isEmpty());
        var rows=(List<?>)service.detail(owner,id,null).getPayload().get("turns");
        assertEquals("失败保留文字",((ConversationService.TurnView)rows.getFirst()).assistantContent());
    }
    @Test void abandonedLeaseCanBeRecoveredAndDeletedConversationCannotBeResurrected() {
        var first=begin(null,key(),"未完成问题"); String id=(String)first.get("conversationId");
        var c=conversations.selectById(id); c.setLeaseExpiresAt(LocalDateTime.now().minusMinutes(1)); conversations.updateById(c);
        var next=begin(id,key(),"新问题"); assertEquals(false,next.get("replay"));
        assertThrows(TradeFailedException.class,()->finish(first,"COMPLETED","迟到的旧答案"));
        service.delete(owner,id); assertThrows(ResponseStatusException.class,()->service.detail(owner,id,null));
        assertThrows(ResponseStatusException.class,()->finish(next,"COMPLETED","删除后答案"));
    }
    @Test void summaryAdvancesOnlyOverOlderCompletedTurnsAndRetainsTenRecentTurns() {
        String id=null;
        for (int i=1;i<=11;i++) { var start=begin(id,key(),"问题"+i); id=(String)start.get("conversationId"); finish(start,"COMPLETED","回答"+i); }
        var next=begin(id,key(),"长期记忆问题"); assertEquals(10,((List<?>)next.get("history")).size());
        var older=(List<?>)next.get("summaryCandidates"); assertEquals(1,older.size());
        service.summary(owner,id,(String)next.get("requestId"),new ConversationRequests.Summary((String)next.get("leaseToken"),0,1,"用户叫小明，预算200元"));
        finish(next,"COMPLETED","小明，预算200元");
        var restored=begin(id,key(),"继续"); assertEquals("用户叫小明，预算200元",restored.get("summary"));
        assertEquals(1,restored.get("summaryThroughTurn"));
    }
    @Test void credentialsAndExplicitContactDataAreRedactedBeforePersistence() {
        var start=begin(null,key(),"手机号13812345678，密钥sk-testsecretabcdefgh，收货地址：某街道1号");
        String id=(String)start.get("conversationId");
        var row=(ConversationService.TurnView)((List<?>)service.detail(owner,id,null).getPayload().get("turns")).getFirst();
        assertFalse(row.userContent().contains("13812345678")); assertFalse(row.userContent().contains("sk-testsecret"));
        assertFalse(row.userContent().contains("某街道"));
    }
    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void concurrentStartsAcceptOnlyOneGeneration() throws Exception {
        String id=service.create(owner,key()).getId(); var executor=Executors.newFixedThreadPool(2); var latch=new CountDownLatch(1);
        try {
            Callable<Boolean> task=()-> { latch.await(); try { begin(id,key(),"并发提问"); return true; } catch (TradeFailedException expected) { return false; } };
            var a=executor.submit(task); var b=executor.submit(task); latch.countDown();
            assertNotEquals(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS));
            assertEquals(1L,turns.selectCount(new QueryWrapper<ConversationTurnEntity>().eq("conversation_id",id)));
        } finally {
            executor.shutdownNow(); executor.awaitTermination(2,TimeUnit.SECONDS);
            turns.delete(new QueryWrapper<ConversationTurnEntity>().eq("conversation_id",id)); conversations.deleteById(id); users.deleteById(owner);
        }
    }
}
