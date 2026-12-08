package com.example.api.service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.example.api.enums.OrderStatus;
import com.example.api.enums.RefundReason;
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
    private final ConversationRefundMapper refunds;
    private final OrderService orders;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final int leaseSeconds;
    public ConversationService(ConversationMapper conversations, ConversationTurnMapper turns,
        ConversationRefundMapper refunds, OrderService orders,
        PlatformTransactionManager manager, JsonMapper json, @Value("${ai.memory.turn-lease-seconds:120}") int leaseSeconds) {
        this.conversations=conversations; this.turns=turns; this.tx=new TransactionTemplate(manager);
        this.refunds=refunds; this.orders=orders;
        this.json=json; this.leaseSeconds=leaseSeconds;
        if (leaseSeconds < 30 || leaseSeconds > 600) throw new IllegalArgumentException("Memory lease must be 30..600 seconds");
    }
    public record TurnView(Long id, String requestId, Integer turnNumber, String userContent,
        String assistantContent, List<Map<String,Object>> sources, String status, String errorMessage,
        LocalDateTime createdAt, LocalDateTime completedAt, RefundActionView actionResponse) {}
    public record RefundActionView(String confirmation_id, String decision) {}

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
                .putPayload("hasMore",more).putPayload("busy",c.getActiveRequestId()!=null)
                .putPayload("confirmation",confirmationView(latestRefund(id)));
        });
    }
    public ResultTemplate start(int owner,ConversationRequests.Start fields) {
        return tx.execute(ignored -> {
            String id=fields.conversationId();
            if (id==null) id=createLocked(owner,fields.requestId()).getId();
            var c=lock(owner,id); expire(c);
            String message=MemoryText.redact(fields.message()).strip();
            if (message.isBlank()) throw new ValidateFailedException("消息不能为空");
            String hash=requestHash(message,fields.actionResponse());
            var turn=find(id,fields.requestId());
            if (turn!=null && !hash.equals(turn.getRequestHash())) throw new TradeFailedException("同一请求号不能用于不同消息");
            if (turn!=null && "COMPLETED".equals(turn.getStatus())) return started(c,turn,true);
            if (c.getActiveRequestId()!=null) throw new TradeFailedException("该会话正在回复，请稍后重试或新建对话");
            if (turn!=null && turn.getTurnNumber()!=c.getNextTurn()-1) throw new TradeFailedException("只能重试当前会话的最后一轮消息");
            if (fields.actionResponse()==null && refundDecision(message)==null) invalidateRefunds(id);
            String token=UUID.randomUUID().toString();
            if (turn==null) {
                turn=new ConversationTurnEntity(); turn.setConversationId(id); turn.setRequestId(fields.requestId());
                turn.setRequestHash(hash); turn.setTurnNumber(c.getNextTurn()); turn.setUserContent(message);
                turn.setActionResponse(fields.actionResponse()==null?null:json.writeValueAsString(fields.actionResponse()));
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
            .putPayload("history",recent.stream().map(this::view).toList()).putPayload("summaryCandidates",older.stream().map(this::view).toList())
            .putPayload("confirmation",confirmationView(latestRefund(c.getId())))
            .putPayload("shoppingContext",shoppingContext(c.getId(),turn.getTurnNumber()));
    }
    @SuppressWarnings("unchecked")
    private Map<String,Object> shoppingContext(String id,int beforeTurn) {
        var row=turns.selectOne(new QueryWrapper<ConversationTurnEntity>().eq("conversation_id",id)
            .eq("status","COMPLETED").lt("turn_number",beforeTurn).like("sources","\"shopping\":")
            .orderByDesc("turn_number").last("LIMIT 1"));
        if (row==null) return null;
        for (var source:(List<Map<String,Object>>)(List<?>)json.readValue(row.getSources(),List.class))
            if ("products".equals(source.get("kind")) && source.get("shopping") instanceof Map<?,?> value)
                return (Map<String,Object>)value;
        return null;
    }
    private String requestHash(String message, ConversationRequests.RefundAction action) {
        String content=action==null?message:message+"\n"+json.writeValueAsString(action);
        return KnowledgeFiles.hash(content.getBytes(StandardCharsets.UTF_8));
    }
    private static String refundDecision(String message) {
        String text=message.strip().toLowerCase(Locale.ROOT).replaceAll("[。！!．.]+$", "");
        if (Set.of("确认","确认退款","确认退款申请","确定退款","confirm","confirm refund","confirm refund request").contains(text)) return "confirm";
        if (Set.of("取消","取消退款","取消退款申请","不退了","cancel","cancel refund","cancel refund confirmation").contains(text)) return "cancel";
        return null;
    }
    public record RefundConfirmationView(String confirmation_id, String conversation_id, Long order_id,
        String order_no, BigDecimal total_amount, String product_summary, RefundReason reason,
        String expires_at, String status) {}
    private ConversationRefundEntity latestRefund(String id) {
        return refunds.selectOne(new QueryWrapper<ConversationRefundEntity>().eq("conversation_id",id)
            .orderByDesc("created_at","id").last("LIMIT 1"));
    }
    private RefundConfirmationView confirmationView(ConversationRefundEntity r) {
        if (r==null) return null;
        String status="PENDING".equals(r.getStatus()) && !r.getExpiresAt().isAfter(now())?"EXPIRED":r.getStatus();
        return new RefundConfirmationView(r.getId(),r.getConversationId(),r.getOrderId(),r.getOrderNo(),r.getTotalAmount(),
            r.getProductSummary(),r.getReason(),r.getExpiresAt().atOffset(java.time.ZoneOffset.ofHours(8)).toString(),status);
    }
    private void invalidateRefunds(String id) {
        refunds.update(null,new UpdateWrapper<ConversationRefundEntity>().eq("conversation_id",id).eq("status","PENDING").set("status","CANCELLED"));
    }
    public ResultTemplate prepareRefund(int owner,String id,String requestId,ConversationRequests.RefundPrepare fields) {
        return tx.execute(ignored -> {
            var c=lock(owner,id); requireLease(c,find(id,requestId),fields.leaseToken());
            var order=orders.fetchByIdForUser(fields.orderId(),owner).orElseThrow(()->new ValidateFailedException("订单不存在或无法访问"));
            if (order.getStatus()!=OrderStatus.PAID || order.isRefundPending())
                throw new TradeFailedException("此订单已有退款申请或当前状态不支持申请，请查询订单详情");
            invalidateRefunds(id);
            String products=orders.fetchItems(order.getId()).stream().limit(10)
                .map(item->MemoryText.redact(item.getProductName())+" × "+item.getQuantity()).reduce((a,b)->a+"、"+b).orElse("订单商品");
            var r=new ConversationRefundEntity(); r.setId(UUID.randomUUID().toString()); r.setConversationId(id); r.setUserId(owner);
            r.setOrderId(order.getId()); r.setOrderNo(order.getOrderNo()); r.setTotalAmount(order.getTotalAmount());
            r.setProductSummary(products.substring(0,Math.min(products.length(),1000))); r.setReason(fields.reason());
            var created=now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            var previous=latestRefund(id);
            if (previous!=null && !created.isAfter(previous.getCreatedAt())) created=previous.getCreatedAt().plusNanos(1000000);
            r.setStatus("PENDING"); r.setCreatedAt(created); r.setExpiresAt(now().plusMinutes(5)); refunds.insert(r);
            return new ResultTemplate().putPayload("confirmation",confirmationView(r));
        });
    }
    public ResultTemplate respondRefund(int owner,String id,String requestId,ConversationRequests.RefundRespond fields) {
        return tx.execute(ignored -> {
            var c=lock(owner,id); var turn=find(id,requestId); requireLease(c,turn,fields.leaseToken());
            var action=new ConversationRequests.RefundAction(fields.confirmationId(),fields.decision());
            if (!turn.getRequestHash().equals(requestHash(turn.getUserContent(),action))
                && !(fields.decision().equals(refundDecision(turn.getUserContent()))
                    && turn.getRequestHash().equals(requestHash(turn.getUserContent(),null))))
                throw new ValidateFailedException("退款确认与本轮用户操作不一致");
            var r=refunds.selectById(fields.confirmationId());
            if (r==null || !id.equals(r.getConversationId()) || r.getUserId()!=owner)
                throw new ValidateFailedException("退款确认不存在或无法访问");
            if ("SUBMITTED".equals(r.getStatus())) {
                if ("cancel".equals(fields.decision())) return new ResultTemplate().putPayload("confirmation",confirmationView(r))
                    .putPayload("reply","退款申请已经提交，取消确认不能撤销申请，请查看订单进度。");
                return refundResult(r,orders.fetchByIdForUser(r.getOrderId(),owner).orElseThrow(()->new ValidateFailedException("订单不存在或无法访问")));
            }
            if (!"PENDING".equals(r.getStatus()) || !r.getExpiresAt().isAfter(now())) {
                if ("PENDING".equals(r.getStatus())) { r.setStatus("EXPIRED"); refunds.updateById(r); }
                return new ResultTemplate().putPayload("confirmation",confirmationView(latestRefund(id)))
                    .putPayload("reply","退款确认已失效，请重新发起申请并确认订单和理由。");
            }
            if ("cancel".equals(fields.decision())) {
                r.setStatus("CANCELLED"); refunds.updateById(r);
                return new ResultTemplate().putPayload("confirmation",confirmationView(r)).putPayload("reply","已取消本次退款确认，未提交退款申请。");
            }
            // 与确认标识消费共享事务；复用现有本人归属、订单锁和退款状态校验。
            var order=orders.requestRefund(r.getOrderId(),owner,r.getReason());
            r.setStatus("SUBMITTED"); refunds.updateById(r);
            return refundResult(r,order);
        });
    }
    private ResultTemplate refundResult(ConversationRefundEntity r,OrderEntity order) {
        String reply=order.getStatus()==OrderStatus.REFUNDED?"此订单已完成退款，请查看订单详情。":"退款申请已提交，请等待管理员审核。";
        if (order.getRefundStatus()==com.example.api.enums.RefundStatus.REJECTED)
            reply="退款申请已驳回，理由："+order.getRefundRejectionReason()+"。请查看订单详情。";
        if (order.getRefundStatus()==com.example.api.enums.RefundStatus.WITHDRAWN)
            reply="退款申请已撤回，请查看订单详情。";
        var view=new LinkedHashMap<String,Object>(); view.put("id",order.getId()); view.put("orderNo",order.getOrderNo());
        view.put("totalAmount",order.getTotalAmount()); view.put("status",order.getStatus().name());
        view.put("refundRequestedAt",order.getRefundRequestedAt()==null?null:order.getRefundRequestedAt().toString());
        view.put("refundStatus",order.getRefundStatus());
        view.put("refundRequestId",order.getRefundRequestId());
        view.put("refundRejectionReason",order.getRefundRejectionReason());
        return new ResultTemplate().putPayload("confirmation",confirmationView(r)).putPayload("order",view).putPayload("reply",reply);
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
            invalidateRefunds(id); release(c); c.setDeletedAt(now()); c.setUpdatedAt(now()); conversations.updateById(c);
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
        var action=t.getActionResponse()==null?null:json.readValue(t.getActionResponse(),ConversationRequests.RefundAction.class);
        return new TurnView(t.getId(),t.getRequestId(),t.getTurnNumber(),t.getUserContent(),t.getAssistantContent(),
            (List<Map<String,Object>>)(List<?>)json.readValue(t.getSources(),List.class),t.getStatus(),t.getErrorMessage(),t.getCreatedAt(),t.getCompletedAt(),
            action==null?null:new RefundActionView(action.confirmationId(),action.decision()));
    }
    private String sourceJson(List<Map<String,Object>> sources) {
        Set<String> kinds=new HashSet<>();
        for (var group:sources) {
            Object kind=group.get("kind");
            if (!(kind instanceof String label) || !Set.of("products","orders","knowledge").contains(label) || !kinds.add(label)
                || !(group.get(label) instanceof List<?> items) || items.size()>8)
                throw new ValidateFailedException("历史来源格式无效");
            var groupFields=group.containsKey("shopping")?Set.of("kind",label,"shopping"):
                group.containsKey("refundableOnly")?Set.of("kind",label,"refundableOnly"):Set.of("kind",label);
            if (!group.keySet().equals(groupFields) || (group.containsKey("refundableOnly")
                && (!label.equals("orders") || !(group.get("refundableOnly") instanceof Boolean))))
                throw new ValidateFailedException("历史来源格式无效");
            if (group.containsKey("shopping")) {
                if (!label.equals("products")) throw new ValidateFailedException("导购状态只能用于商品来源");
                validateShopping(group.get("shopping"));
            }
            Set<String> allowed=label.equals("products")?Set.of("id","name","price","stock"):
                label.equals("orders")?Set.of("id","orderNo","totalAmount","status","refundRequestedAt","refundStatus"):
                Set.of("documentId","version","title","source","fileName","chunkId","chunkIndex","pageStart","pageEnd","excerpt","reference");
            for (Object value:items) {
                if (!(value instanceof Map<?,?> item) || !allowed.containsAll(item.keySet())) throw new ValidateFailedException("历史来源包含不允许的字段");
                if (label.equals("orders") && item.get("refundStatus") != null
                    && (!(item.get("refundStatus") instanceof String status) || !Set.of("PENDING","APPROVED","REJECTED","WITHDRAWN").contains(status)))
                    throw new ValidateFailedException("历史订单退款状态无效");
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
    private static void validateShopping(Object value) {
        if (!(value instanceof Map<?,?> state) || !state.keySet().equals(Set.of("filters","candidateIds","selectedProductId"))
            || !(state.get("filters") instanceof Map<?,?> filters)
            || !filters.keySet().equals(Set.of("keyword","category","minPrice","maxPrice","sort","page","pageSize"))
            || !(state.get("candidateIds") instanceof List<?> ids) || ids.size()>8 || new HashSet<>(ids).size()!=ids.size()
            || ids.stream().anyMatch(id->!integerInRange(id,1,Long.MAX_VALUE))
            || (state.get("selectedProductId")!=null && !integerInRange(state.get("selectedProductId"),1,Long.MAX_VALUE)))
            throw new ValidateFailedException("导购状态格式无效");
        for (String key:List.of("keyword","category")) {
            Object text=filters.get(key);
            if (text!=null && (!(text instanceof String s) || s.isBlank() || s.length()>(key.equals("keyword")?128:32)
                || !MemoryText.redact(s).equals(s))) throw new ValidateFailedException("导购筛选文字格式无效");
        }
        if (!(filters.get("sort") instanceof String sort) || !Set.of("default","sales","newest","price_asc","price_desc").contains(sort)
            || !integerInRange(filters.get("page"),1,100) || !integerInRange(filters.get("pageSize"),1,8))
            throw new ValidateFailedException("导购分页或排序格式无效");
        for (String key:List.of("minPrice","maxPrice")) {
            Object amount=filters.get(key);
            if (amount!=null && (!(amount instanceof Number) || !validPrice(amount)))
                throw new ValidateFailedException("导购预算格式无效");
        }
        if (filters.get("minPrice")!=null && filters.get("maxPrice")!=null
            && new BigDecimal(filters.get("minPrice").toString()).compareTo(new BigDecimal(filters.get("maxPrice").toString()))>0)
            throw new ValidateFailedException("导购预算范围无效");
    }
    private static boolean integerInRange(Object value,long min,long max) {
        if (!(value instanceof Number)) return false;
        try { long number=new BigDecimal(value.toString()).longValueExact(); return number>=min && number<=max; }
        catch (ArithmeticException | NumberFormatException error) { return false; }
    }
    private static boolean validPrice(Object value) {
        try { var amount=new BigDecimal(value.toString()); return amount.signum()>=0 && amount.scale()<=2
            && amount.compareTo(new BigDecimal("99999999.99"))<=0; }
        catch (NumberFormatException error) { return false; }
    }
    private static LocalDateTime now() { return LocalDateTime.now(ZoneId.of("Asia/Shanghai")); }
    private static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND,"会话不存在或无法访问"); }
}
