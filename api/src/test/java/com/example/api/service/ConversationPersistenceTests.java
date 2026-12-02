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
import com.example.api.exception.ValidateFailedException;
import com.example.api.enums.OrderStatus;
import com.example.api.enums.RefundReason;
import com.example.api.utils.ResultTemplate;
import java.math.BigDecimal;
import com.example.api.task.*;

@SpringBootTest(properties={"seckill.expiry-enabled=false","product-notification.delivery-enabled=false"})
@EnabledIfEnvironmentVariable(named="MEMORY_INTEGRATION_TESTS",matches="true")
@Transactional
class ConversationPersistenceTests {
    @Autowired ConversationService service;
    @Autowired ConversationMapper conversations;
    @Autowired ConversationTurnMapper turns;
    @Autowired UserMapper users;
    @Autowired OrderMapper orders;
    @Autowired ConversationRefundMapper refunds;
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
    private OrderEntity paidOrder(int userId) {
        var order=new OrderEntity(); order.setUserId(userId); order.setOrderNo("CR"+key().replace("-","").substring(0,28));
        order.setTotalAmount(new BigDecimal("129.00")); order.setStatus(OrderStatus.PAID);
        order.setReceiverName("test buyer"); order.setReceiverPhone("13800000000"); order.setReceiverAddress("test address");
        order.setPaidAt(LocalDateTime.now()); orders.insert(order); return order;
    }
    private ConversationService.RefundConfirmationView prepare(Map<String,Object> start,Long orderId,RefundReason reason) {
        return (ConversationService.RefundConfirmationView)service.prepareRefund(owner,(String)start.get("conversationId"),
            (String)start.get("requestId"),new ConversationRequests.RefundPrepare((String)start.get("leaseToken"),orderId,reason))
            .getPayload().get("confirmation");
    }
    private Map<String,Object> actionTurn(String id,String confirmation,String decision) {
        return service.start(owner,new ConversationRequests.Start(id,key(),"confirm".equals(decision)?"确认退款申请":"取消退款申请",
            new ConversationRequests.RefundAction(confirmation,decision))).getPayload();
    }
    private ResultTemplate respond(Map<String,Object> start,String confirmation,String decision) {
        return service.respondRefund(owner,(String)start.get("conversationId"),(String)start.get("requestId"),
            new ConversationRequests.RefundRespond((String)start.get("leaseToken"),confirmation,decision));
    }
    @Test void refundConfirmationDoesNotWriteUntilConfirmedAndDuplicateConfirmationKeepsFirstTimestamp() {
        var order=paidOrder(owner); var first=begin(null,key(),"不想要了，帮我退款");
        var card=prepare(first,order.getId(),RefundReason.NO_LONGER_NEEDED);
        assertEquals("PENDING",card.status()); assertNull(orders.selectById(order.getId()).getRefundRequestedAt());
        finish(first,"COMPLETED","请核对并确认");
        var confirm=actionTurn(card.conversation_id(),card.confirmation_id(),"confirm");
        respond(confirm,card.confirmation_id(),"confirm");
        var submitted=orders.selectById(order.getId()); var timestamp=submitted.getRefundRequestedAt();
        assertNotNull(timestamp); assertEquals(OrderStatus.PAID,submitted.getStatus());
        assertEquals(RefundReason.NO_LONGER_NEEDED,submitted.getRefundReason());
        respond(confirm,card.confirmation_id(),"confirm");
        assertEquals(timestamp,orders.selectById(order.getId()).getRefundRequestedAt());
        finish(confirm,"COMPLETED","退款申请已提交");
        var duplicate=actionTurn(card.conversation_id(),card.confirmation_id(),"confirm");
        respond(duplicate,card.confirmation_id(),"confirm");
        assertEquals(timestamp,orders.selectById(order.getId()).getRefundRequestedAt());
        assertEquals("SUBMITTED",refunds.selectById(card.confirmation_id()).getStatus());
    }
    @Test void cancellationAndExpiredConfirmationNeverSubmitAnApplication() {
        var order=paidOrder(owner); var first=begin(null,key(),"帮我申请退款，不想要了");
        var card=prepare(first,order.getId(),RefundReason.NO_LONGER_NEEDED); finish(first,"COMPLETED","请确认");
        var cancel=actionTurn(card.conversation_id(),card.confirmation_id(),"cancel"); respond(cancel,card.confirmation_id(),"cancel");
        assertEquals("CANCELLED",refunds.selectById(card.confirmation_id()).getStatus());
        assertNull(orders.selectById(order.getId()).getRefundRequestedAt()); finish(cancel,"COMPLETED","取消确认");
        var again=begin(card.conversation_id(),key(),"重新申请退款");
        var expired=prepare(again,order.getId(),RefundReason.OTHER); finish(again,"COMPLETED","请确认");
        var row=refunds.selectById(expired.confirmation_id()); row.setExpiresAt(LocalDateTime.now().minusMinutes(1)); refunds.updateById(row);
        var confirm=actionTurn(card.conversation_id(),expired.confirmation_id(),"confirm");
        assertTrue(respond(confirm,expired.confirmation_id(),"confirm").getPayload().get("reply").toString().contains("失效"));
        assertNull(orders.selectById(order.getId()).getRefundRequestedAt());
    }
    @Test void changingReasonInvalidatesOldConfirmationAndActionsAreBoundToTheirRequest() {
        var order=paidOrder(owner); var first=begin(null,key(),"不想要了，申请退款");
        var old=prepare(first,order.getId(),RefundReason.NO_LONGER_NEEDED); finish(first,"COMPLETED","请确认");
        var changed=begin(old.conversation_id(),key(),"改成拍错了");
        var updated=prepare(changed,order.getId(),RefundReason.ORDERED_BY_MISTAKE); finish(changed,"COMPLETED","请重新确认");
        assertEquals("CANCELLED",refunds.selectById(old.confirmation_id()).getStatus());
        var stale=actionTurn(old.conversation_id(),old.confirmation_id(),"confirm");
        assertTrue(respond(stale,old.confirmation_id(),"confirm").getPayload().get("reply").toString().contains("失效"));
        assertNull(orders.selectById(order.getId()).getRefundRequestedAt()); finish(stale,"COMPLETED","旧确认失效");
        var confirm=actionTurn(old.conversation_id(),updated.confirmation_id(),"confirm");
        assertThrows(ValidateFailedException.class,()->respond(confirm,updated.confirmation_id(),"cancel"));
        respond(confirm,updated.confirmation_id(),"confirm");
        assertEquals(RefundReason.ORDERED_BY_MISTAKE,orders.selectById(order.getId()).getRefundReason());
    }
    @Test void refundChecksOwnershipAndRechecksOrderStateAtSubmission() {
        var other=paidOrder(createUser()); var first=begin(null,key(),"申请退款");
        assertThrows(ValidateFailedException.class,()->prepare(first,other.getId(),RefundReason.OTHER));
        var own=paidOrder(owner); var card=prepare(first,own.getId(),RefundReason.OTHER); finish(first,"COMPLETED","请确认");
        own.setStatus(OrderStatus.SHIPPED); orders.updateById(own);
        var confirm=actionTurn(card.conversation_id(),card.confirmation_id(),"confirm");
        assertThrows(TradeFailedException.class,()->respond(confirm,card.confirmation_id(),"confirm"));
        assertNull(orders.selectById(own.getId()).getRefundRequestedAt());
    }
    @Test void failedConfirmationRestoresItsOriginalActionAndRetriesWithoutCreatingAnotherApplication() {
        var order=paidOrder(owner); var first=begin(null,key(),"申请退款，不想要了");
        var card=prepare(first,order.getId(),RefundReason.NO_LONGER_NEEDED); finish(first,"COMPLETED","请确认");
        var confirm=actionTurn(card.conversation_id(),card.confirmation_id(),"confirm");
        respond(confirm,card.confirmation_id(),"confirm");
        var timestamp=orders.selectById(order.getId()).getRefundRequestedAt();
        finish(confirm,"FAILED","提交结果暂时无法确认");
        var restored=(List<?>)service.detail(owner,card.conversation_id(),null).getPayload().get("turns");
        var action=((ConversationService.TurnView)restored.getLast()).actionResponse();
        assertEquals(card.confirmation_id(),action.confirmation_id()); assertEquals("confirm",action.decision());
        var retry=service.start(owner,new ConversationRequests.Start(card.conversation_id(),(String)confirm.get("requestId"),
            "确认退款申请",new ConversationRequests.RefundAction(action.confirmation_id(),action.decision()))).getPayload();
        respond(retry,action.confirmation_id(),action.decision());
        assertEquals(timestamp,orders.selectById(order.getId()).getRefundRequestedAt());
        assertEquals(2L,turns.selectCount(new QueryWrapper<ConversationTurnEntity>().eq("conversation_id",card.conversation_id())));
    }
    @Test void confirmationFromAnotherConversationCannotSubmitEvenForTheSameOwner() {
        var order=paidOrder(owner); var first=begin(null,key(),"申请退款，不想要了");
        var card=prepare(first,order.getId(),RefundReason.NO_LONGER_NEEDED); finish(first,"COMPLETED","请确认");
        var other=begin(null,key(),"新对话"); finish(other,"COMPLETED","你好");
        var confirm=actionTurn((String)other.get("conversationId"),card.confirmation_id(),"confirm");
        assertThrows(ValidateFailedException.class,()->respond(confirm,card.confirmation_id(),"confirm"));
        assertNull(orders.selectById(order.getId()).getRefundRequestedAt());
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
    @Test void refundSelectionModeIsRestoredWithItsOrderSources() {
        var start=begin(null,key(),"我要申请退款"); String id=(String)start.get("conversationId");
        var sources=List.<Map<String,Object>>of(Map.of("kind","orders","refundableOnly",true,
            "orders",List.of(Map.of("id",20,"orderNo","ORDER-20","totalAmount",129,"status","PAID"))));
        service.update(owner,id,(String)start.get("requestId"),new ConversationRequests.Update(
            (String)start.get("leaseToken"),"请选择可申请退款的订单",sources,"COMPLETED"),true);
        var rows=(List<?>)service.detail(owner,id,null).getPayload().get("turns");
        assertEquals(true,((ConversationService.TurnView)rows.getFirst()).sources().getFirst().get("refundableOnly"));
    }
    private Map<String,Object> shoppingState(int budget,List<Integer> ids) {
        var filters=new LinkedHashMap<String,Object>(); filters.put("keyword",null); filters.put("category","DeepSeek");
        filters.put("minPrice",null); filters.put("maxPrice",budget); filters.put("sort","price_asc"); filters.put("page",1); filters.put("pageSize",5);
        var state=new LinkedHashMap<String,Object>(); state.put("filters",filters); state.put("candidateIds",ids); state.put("selectedProductId",null);
        return state;
    }
    private void finishShopping(Map<String,Object> start,Map<String,Object> state,String status) {
        var sources=List.<Map<String,Object>>of(Map.of("kind","products","products",List.of(
            Map.of("id",7,"name","DeepSeek 玩偶","price",129,"stock",5)),"shopping",state));
        service.update(owner,(String)start.get("conversationId"),(String)start.get("requestId"),new ConversationRequests.Update(
            (String)start.get("leaseToken"),"请按已展示序号选择商品",sources,status),true);
    }
    @Test void shoppingStateSurvivesLongHistoryAndStaysScopedToItsConversationAndOwner() {
        var first=begin(null,key(),"找200元以内的DeepSeek玩偶"); String id=(String)first.get("conversationId");
        var shopping=shoppingState(200,List.of(7,8)); finishShopping(first,shopping,"COMPLETED");
        for (int i=0;i<11;i++) { var turn=begin(id,key(),"其他问题"+i); finish(turn,"COMPLETED","回答"); }
        var next=begin(id,key(),"第二个还有货吗");
        assertEquals(10,((List<?>)next.get("history")).size());
        var restored=(Map<?,?>)next.get("shoppingContext");
        assertEquals(List.of(7,8),restored.get("candidateIds"));
        assertEquals(200,((Map<?,?>)restored.get("filters")).get("maxPrice"));
        finish(next,"COMPLETED","需要查询当前库存");
        assertNull(begin(null,key(),"全新选购").get("shoppingContext"));
        var another=service.start(createUser(),new ConversationRequests.Start(null,key(),"选商品")).getPayload();
        assertNull(another.get("shoppingContext"));
    }
    @Test void shoppingRetryUsesTheStateBeforeItsFailedAttemptAndReplayRetainsItsSources() {
        var first=begin(null,key(),"200元预算"); String id=(String)first.get("conversationId");
        finishShopping(first,shoppingState(200,List.of(7,8)),"COMPLETED");
        var failed=begin(id,key(),"预算改成80元"); finishShopping(failed,shoppingState(80,List.of()),"FAILED");
        var retry=begin(id,(String)failed.get("requestId"),"预算改成80元");
        var restored=(Map<?,?>)retry.get("shoppingContext");
        assertEquals(200,((Map<?,?>)restored.get("filters")).get("maxPrice"));
        finishShopping(retry,shoppingState(80,List.of()),"COMPLETED");
        var replay=begin(id,(String)failed.get("requestId"),"预算改成80元");
        assertEquals(true,replay.get("replay"));
        var sources=((ConversationService.TurnView)replay.get("turn")).sources();
        assertEquals(List.of(),((Map<?,?>)sources.getFirst().get("shopping")).get("candidateIds"));
    }
    @Test void shoppingStateRejectsUnknownFieldsInvalidReferencesAndSensitiveFilters() {
        var start=begin(null,key(),"查询商品");
        var forged=shoppingState(200,List.of(7,7));
        assertThrows(ValidateFailedException.class,()->finishShopping(start,forged,"COMPLETED"));
        var privateFilter=shoppingState(200,List.of(7));
        ((Map<String,Object>)privateFilter.get("filters")).put("keyword","Bearer secretcredential");
        assertThrows(ValidateFailedException.class,()->finishShopping(start,privateFilter,"COMPLETED"));
        var extra=shoppingState(200,List.of(7)); extra.put("userId",999);
        assertThrows(ValidateFailedException.class,()->finishShopping(start,extra,"COMPLETED"));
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
