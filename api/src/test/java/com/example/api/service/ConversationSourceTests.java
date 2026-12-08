package com.example.api.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.example.api.dto.ConversationRequests;
import com.example.api.entity.ConversationEntity;
import com.example.api.entity.ConversationTurnEntity;
import com.example.api.exception.ValidateFailedException;
import com.example.api.mapper.ConversationMapper;
import com.example.api.mapper.ConversationRefundMapper;
import com.example.api.mapper.ConversationTurnMapper;
import tools.jackson.databind.json.JsonMapper;

class ConversationSourceTests {
    private final ConversationMapper conversations = mock(ConversationMapper.class);
    private final ConversationTurnMapper turns = mock(ConversationTurnMapper.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private ConversationService service;
    private ConversationEntity conversation;
    private ConversationTurnEntity turn;
    private String id, requestId, lease;

    @BeforeEach void setup() {
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new ConversationService(conversations, turns, mock(ConversationRefundMapper.class),
            mock(OrderService.class), manager, json, 120);
        id = UUID.randomUUID().toString(); requestId = UUID.randomUUID().toString(); lease = UUID.randomUUID().toString();
        conversation = new ConversationEntity(); conversation.setId(id); conversation.setUserId(7);
        conversation.setActiveRequestId(requestId); conversation.setLeaseToken(lease);
        conversation.setLeaseExpiresAt(LocalDateTime.now().plusMinutes(2));
        turn = new ConversationTurnEntity(); turn.setId(1L); turn.setConversationId(id); turn.setRequestId(requestId);
        turn.setTurnNumber(1); turn.setUserContent("查最近买的商品"); turn.setStatus("RUNNING"); turn.setLeaseToken(lease);
        turn.setAssistantContent(""); turn.setSources("[]");
        when(conversations.lock(id,7)).thenReturn(conversation);
        when(turns.selectOne(any())).thenReturn(turn);
        when(turns.selectList(any())).thenReturn(List.of(turn));
    }

    private Map<String,Object> order(String refundStatus) {
        var item = new LinkedHashMap<String,Object>();
        item.put("id",20L); item.put("orderNo","ORDER-20"); item.put("totalAmount",new BigDecimal("129.00"));
        item.put("status","PAID"); item.put("refundRequestedAt",null); item.put("refundStatus",refundStatus);
        return item;
    }

    private ConversationRequests.Update update(Map<String,Object> item, String status) {
        return new ConversationRequests.Update(lease,"最近购买的商品已查到。",
            List.of(Map.of("kind","orders","orders",List.of(item))),status);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings={"PENDING","APPROVED","REJECTED","WITHDRAWN"})
    void orderSourcesSaveProgressCompleteAndRestoreAfterLogin(String refundStatus) {
        service.update(7,id,requestId,update(order(refundStatus),null),false);
        assertEquals("RUNNING",turn.getStatus());
        service.update(7,id,requestId,update(order(refundStatus),"COMPLETED"),true);
        assertEquals("COMPLETED",turn.getStatus());
        assertNull(conversation.getActiveRequestId());
        var rows = (List<?>) service.detail(7,id,null).getPayload().get("turns");
        var restored = (ConversationService.TurnView) rows.getFirst();
        assertEquals("COMPLETED",restored.status());
        assertEquals("最近购买的商品已查到。",restored.assistantContent());
        var saved = (Map<?,?>) ((List<?>) restored.sources().getFirst().get("orders")).getFirst();
        assertTrue(saved.containsKey("refundStatus"));
        assertEquals(refundStatus,saved.get("refundStatus"));
        verify(turns,times(2)).updateById(turn);
    }

    @Test void legacyOrderSourcesWithoutRefundStatusStillComplete() {
        var legacy = order(null); legacy.remove("refundStatus");
        service.update(7,id,requestId,update(legacy,"COMPLETED"),true);
        assertEquals("COMPLETED",turn.getStatus());
    }

    @Test void privateFieldsAndUnknownRefundStatusesStillRejectBeforeSaving() {
        var privateOrder = order(null); privateOrder.put("receiverPhone","13812345678");
        assertThrows(ValidateFailedException.class,()->service.update(7,id,requestId,update(privateOrder,"COMPLETED"),true));
        assertThrows(ValidateFailedException.class,()->service.update(7,id,requestId,update(order("INVALID"),"COMPLETED"),true));
        assertEquals("RUNNING",turn.getStatus());
        verify(turns,never()).updateById(any(ConversationTurnEntity.class));
    }
}
