package com.example.api.service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.example.api.dto.ConversationRequests;
import com.example.api.entity.*;
import com.example.api.mapper.*;
import com.example.api.exception.*;
import com.example.api.utils.*;
import tools.jackson.databind.json.JsonMapper;

@Service
public class ConversationService {
    private final ConversationMapper conversations;
    private final ConversationTurnMapper turns;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final int leaseSeconds;
    public ConversationService(ConversationMapper conversations, ConversationTurnMapper turns,
        PlatformTransactionManager manager, JsonMapper json, @Value("${ai.memory.turn-lease-seconds:120}") int leaseSeconds) {
        this.conversations=conversations; this.turns=turns; this.tx=new TransactionTemplate(manager);
        this.json=json; this.leaseSeconds=leaseSeconds;
        if (leaseSeconds < 30 || leaseSeconds > 600) throw new IllegalArgumentException("Memory lease must be 30..600 seconds");
    }
    public record TurnView(Long id, String requestId, Integer turnNumber, String userContent,
        String assistantContent, List<Map<String,Object>> sources, String status, String errorMessage,
        LocalDateTime createdAt, LocalDateTime completedAt) {}

    public ResultTemplate list(int owner, int page, int pageSize) {
        var query=new QueryWrapper<ConversationEntity>().eq("user_id",owner).isNull("deleted_at");
        int count=conversations.selectCount(query).intValue();
        Pagination p=Pagination.paginate(count,Math.min(Math.max(pageSize,1),50),page);
        var rows=conversations.selectList(query.orderByDesc("updated_at","id").last("LIMIT "+p.getLimit()+" OFFSET "+p.getOffset()));
        return new ResultTemplate().putPayload("conversations",rows).putPayload("pagination",p);
    }
    public ConversationEntity create(int owner,String creationId) {
        return tx.execute(ignored -> createLocked(owner,creationId));
    }
    private ConversationEntity createLocked(int owner,String key) {
        conversations.lockOwner(owner);
        var existing=conversations.selectOne(new QueryWrapper<ConversationEntity>().eq("user_id",owner).eq("creation_key",key));
        if (existing!=null) { if (existing.getDeletedAt()!=null) throw missing(); return existing; }
        var c=new ConversationEntity(); c.setId(UUID.randomUUID().toString()); c.setUserId(owner); c.setCreationKey(key);
        c.setTitle("新对话"); c.setSummaryThroughTurn(0); c.setNextTurn(1); c.setUpdatedAt(now()); conversations.insert(c);
        return conversations.selectById(c.getId());
    }
    public ResultTemplate detail(int owner,String id,Integer before) {
        return tx.execute(ignored -> {
            var c=lock(owner,id); expire(c);
            var query=new QueryWrapper<ConversationTurnEntity>().eq("conversation_id",id);
            if (before!=null) query.lt("turn_number",before);
            var rows=turns.selectList(query.orderByDesc("turn_number").last("LIMIT 21"));
            boolean more=rows.size()>20;
            if (more) rows=new ArrayList<>(rows.subList(0,20));
            Collections.reverse(rows);
            return new ResultTemplate().putPayload("conversation",c).putPayload("turns",rows.stream().map(this::view).toList())
                .putPayload("hasMore",more).putPayload("busy",c.getActiveRequestId()!=null);
        });
    }
    public ResultTemplate start(int owner,ConversationRequests.Start fields) {
        return tx.execute(ignored -> {
            String id=fields.conversationId();
            if (id==null) id=createLocked(owner,fields.requestId()).getId();
            var c=lock(owner,id); expire(c);
            String message=MemoryText.redact(fields.message()).strip();
            if (message.isBlank()) throw new ValidateFailedException("消息不能为空");
            String hash=KnowledgeFiles.hash(message.getBytes(StandardCharsets.UTF_8));
            var turn=find(id,fields.requestId());
            if (turn!=null && !hash.equals(turn.getRequestHash())) throw new TradeFailedException("同一请求号不能用于不同消息");
            if (turn!=null && "COMPLETED".equals(turn.getStatus())) return started(c,turn,true);
            if (c.getActiveRequestId()!=null) throw new TradeFailedException("该会话正在回复，请稍后重试或新建对话");
            if (turn!=null && turn.getTurnNumber()!=c.getNextTurn()-1) throw new TradeFailedException("只能重试当前会话的最后一轮消息");
            String token=UUID.randomUUID().toString();
            if (turn==null) {
                turn=new ConversationTurnEntity(); turn.setConversationId(id); turn.setRequestId(fields.requestId());
                turn.setRequestHash(hash); turn.setTurnNumber(c.getNextTurn()); turn.setUserContent(message);
                c.setNextTurn(c.getNextTurn()+1);
                if (turn.getTurnNumber()==1) c.setTitle(message.substring(0,Math.min(message.length(),72)));
            }
            turn.setAssistantContent(""); turn.setSources("[]"); turn.setStatus("RUNNING"); turn.setLeaseToken(token);
            turn.setErrorMessage(null); turn.setCompletedAt(null);
            if (turn.getId()==null) turns.insert(turn); else turns.updateById(turn);
            c.setActiveRequestId(fields.requestId()); c.setLeaseToken(token); c.setLeaseExpiresAt(now().plusSeconds(leaseSeconds));
            c.setUpdatedAt(now()); conversations.updateById(c);
            return started(c,turn,false);
        });
    }
    private ResultTemplate started(ConversationEntity c,ConversationTurnEntity turn,boolean replay) {
        var recent=turns.selectList(new QueryWrapper<ConversationTurnEntity>().eq("conversation_id",c.getId())
            .eq("status","COMPLETED").orderByDesc("turn_number").last("LIMIT 10"));
        Collections.reverse(recent);
        int boundary=recent.isEmpty()?turn.getTurnNumber():recent.getFirst().getTurnNumber();
        var older=turns.selectList(new QueryWrapper<ConversationTurnEntity>().eq("conversation_id",c.getId())
            .eq("status","COMPLETED").gt("turn_number",c.getSummaryThroughTurn()).lt("turn_number",boundary)
            .orderByAsc("turn_number").last("LIMIT 20"));
        return new ResultTemplate().putPayload("conversationId",c.getId()).putPayload("requestId",turn.getRequestId())
            .putPayload("turn",view(turn)).putPayload("replay",replay).putPayload("leaseToken",replay?null:turn.getLeaseToken())
            .putPayload("summary",c.getSummary()).putPayload("summaryThroughTurn",c.getSummaryThroughTurn())
            .putPayload("history",recent.stream().map(this::view).toList()).putPayload("summaryCandidates",older.stream().map(this::view).toList());
    }
    public void update(int owner,String id,String requestId,ConversationRequests.Update fields,boolean finish) {
        tx.executeWithoutResult(ignored -> {
            var c=lock(owner,id); var turn=find(id,requestId);
            requireLease(c,turn,fields.leaseToken());
            String content=MemoryText.redact(fields.content());
            String sources=sourceJson(fields.sources());
            if (finish && (fields.status()==null || ("COMPLETED".equals(fields.status()) && content.isBlank())))
                throw new ValidateFailedException("回复状态或内容无效");
            turn.setAssistantContent(content); turn.setSources(sources);
            if (finish) {
                turn.setStatus(fields.status()); turn.setCompletedAt(now());
                turn.setErrorMessage("FAILED".equals(fields.status())?"回复未完成，请重试":null); release(c);
            } else c.setLeaseExpiresAt(now().plusSeconds(leaseSeconds));
            turns.updateById(turn); c.setUpdatedAt(now()); conversations.updateById(c);
        });
    }
    public void summary(int owner,String id,String requestId,ConversationRequests.Summary fields) {
        tx.executeWithoutResult(ignored -> {
            var c=lock(owner,id); requireLease(c,find(id,requestId),fields.leaseToken());
            if (!c.getSummaryThroughTurn().equals(fields.expectedThroughTurn()) || fields.throughTurn()<=c.getSummaryThroughTurn())
                throw new TradeFailedException("会话摘要已更新，请重新读取上下文");
            var recent=turns.selectList(new QueryWrapper<ConversationTurnEntity>().eq("conversation_id",id)
                .eq("status","COMPLETED").orderByDesc("turn_number").last("LIMIT 10"));
            if (recent.size()<10 || fields.throughTurn()>=recent.getLast().getTurnNumber()
                || turns.selectCount(new QueryWrapper<ConversationTurnEntity>().eq("conversation_id",id)
                    .eq("turn_number",fields.throughTurn()).eq("status","COMPLETED"))!=1)
                throw new ValidateFailedException("摘要只能覆盖较早的成功对话");
            c.setSummary(MemoryText.redact(fields.summary())); c.setSummaryThroughTurn(fields.throughTurn()); conversations.updateById(c);
        });
    }
    public void delete(int owner,String id) {
        tx.executeWithoutResult(ignored -> {
            var c=lock(owner,id);
            if (c.getActiveRequestId()!=null) {
                var turn=find(id,c.getActiveRequestId());
                if (turn!=null && "RUNNING".equals(turn.getStatus())) {
                    turn.setStatus("STOPPED"); turn.setCompletedAt(now()); turns.updateById(turn);
                }
            }
            release(c); c.setDeletedAt(now()); c.setUpdatedAt(now()); conversations.updateById(c);
        });
    }
    private ConversationEntity lock(int owner,String id) {
        try { if (!UUID.fromString(id).toString().equalsIgnoreCase(id)) throw missing(); }
        catch (IllegalArgumentException error) { throw missing(); }
        var c=conversations.lock(id,owner); if (c==null) throw missing(); return c;
    }
    private ConversationTurnEntity find(String id,String request) {
        return turns.selectOne(new QueryWrapper<ConversationTurnEntity>().eq("conversation_id",id).eq("request_id",request));
    }
    private void requireLease(ConversationEntity c,ConversationTurnEntity turn,String token) {
        if (turn==null || !"RUNNING".equals(turn.getStatus()) || !Objects.equals(token,c.getLeaseToken())
            || !Objects.equals(token,turn.getLeaseToken()) || !Objects.equals(c.getActiveRequestId(),turn.getRequestId())
            || c.getLeaseExpiresAt()==null || !c.getLeaseExpiresAt().isAfter(now()))
            throw new TradeFailedException("这轮回复已结束或被新请求替代，请刷新会话");
    }
    private void expire(ConversationEntity c) {
        if (c.getActiveRequestId()==null || (c.getLeaseExpiresAt()!=null && c.getLeaseExpiresAt().isAfter(now()))) return;
        var turn=find(c.getId(),c.getActiveRequestId());
        if (turn!=null && "RUNNING".equals(turn.getStatus())) {
            turn.setStatus("FAILED"); turn.setErrorMessage("回复已中断，请重试"); turn.setCompletedAt(now()); turns.updateById(turn);
        }
        release(c); conversations.updateById(c);
    }
    private void release(ConversationEntity c) { c.setActiveRequestId(null); c.setLeaseToken(null); c.setLeaseExpiresAt(null); }
    @SuppressWarnings("unchecked")
    private TurnView view(ConversationTurnEntity t) {
        return new TurnView(t.getId(),t.getRequestId(),t.getTurnNumber(),t.getUserContent(),t.getAssistantContent(),
            (List<Map<String,Object>>)(List<?>)json.readValue(t.getSources(),List.class),t.getStatus(),t.getErrorMessage(),t.getCreatedAt(),t.getCompletedAt());
    }
    private String sourceJson(List<Map<String,Object>> sources) {
        Set<String> kinds=new HashSet<>();
        for (var group:sources) {
            Object kind=group.get("kind");
            if (!(kind instanceof String label) || !Set.of("products","orders","knowledge").contains(label) || !kinds.add(label)
                || !group.keySet().equals(Set.of("kind",label)) || !(group.get(label) instanceof List<?> items) || items.size()>8)
                throw new ValidateFailedException("历史来源格式无效");
            Set<String> allowed=label.equals("products")?Set.of("id","name","price","stock"):
                label.equals("orders")?Set.of("id","orderNo","totalAmount","status","refundRequestedAt"):
                Set.of("documentId","version","title","source","fileName","chunkId","chunkIndex","pageStart","pageEnd","excerpt","reference");
            for (Object value:items) {
                if (!(value instanceof Map<?,?> item) || !allowed.containsAll(item.keySet())) throw new ValidateFailedException("历史来源包含不允许的字段");
                for (var field:item.entrySet()) {
                    Object v=field.getValue();
                    if (v!=null && !(v instanceof String) && !(v instanceof Number)) throw new ValidateFailedException("历史来源字段格式无效");
                    if (v instanceof String s && (s.length()>2000 || !MemoryText.redact(s).equals(s)))
                        throw new ValidateFailedException("历史来源不能包含敏感凭据或过长内容");
                }
            }
        }
        String value=json.writeValueAsString(sources);
        if (value.length()>64000) throw new ValidateFailedException("历史来源内容过长"); return value;
    }
    private static LocalDateTime now() { return LocalDateTime.now(ZoneId.of("Asia/Shanghai")); }
    private static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND,"会话不存在或无法访问"); }
}
