package com.example.api.service.implementation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.api.entity.OrderEntity;
import com.example.api.entity.OrderItemEntity;
import com.example.api.entity.PaymentEntity;
import com.example.api.entity.ProductEntity;
import com.example.api.entity.UserEntity;
import com.example.api.enums.OrderStatus;
import com.example.api.enums.PaymentMethod;
import com.example.api.enums.PaymentStatus;
import com.example.api.enums.RefundReason;
import com.example.api.enums.RefundStatus;
import com.example.api.exception.TradeFailedException;
import com.example.api.mapper.OrderItemMapper;
import com.example.api.mapper.OrderMapper;
import com.example.api.mapper.PaymentMapper;
import com.example.api.mapper.ProductMapper;
import com.example.api.mapper.UserMapper;
import com.example.api.service.AlipayGateway;
import com.example.api.service.OrderService;
import com.example.api.service.ConversationService;
import com.example.api.dto.ConversationRequests;
import java.util.List;
import com.example.api.service.PaymentService;
import com.example.api.task.OrderPayTimeoutScanTask;
import com.example.api.task.PaymentReconciliationTask;
import com.example.api.utils.Pagination;

// 真实 MySQL 验证申请、审批与库存；全部测试数据随事务回滚，不调用支付宝或真实消息。
@SpringBootTest(properties = { "alipay.enabled=false", "payment.mock-enabled=true",
    "rustfs.endpoint=http://127.0.0.1:1", "seckill.expiry-enabled=false" })
@Transactional
class OrderRefundPersistenceTests {

    @Autowired private OrderService orders;
    @Autowired private ConversationService conversations;
    @Autowired private PaymentService payments;
    @Autowired private OrderMapper orderMapper;
    @Autowired private OrderItemMapper itemMapper;
    @Autowired private PaymentMapper paymentMapper;
    @Autowired private ProductMapper productMapper;
    @Autowired private UserMapper userMapper;

    @MockitoBean private AlipayGateway alipay;
    @MockitoBean private Producer rocketMQProducer;
    @MockitoBean private PushConsumer orderPayTimeoutConsumer;
    @MockitoBean private OrderPayTimeoutScanTask orderPayTimeoutScanTask;
    @MockitoBean private PaymentReconciliationTask paymentReconciliationTask;
    @MockitoBean private RedissonClient redisson;

    private OrderEntity order;
    private ProductEntity product;
    private Long paymentId;
    private Integer userId;

    @BeforeEach
    void createPaidOrder() {
        UserEntity buyer = new UserEntity();
        buyer.setUsername("rf" + UUID.randomUUID().toString().replace("-", "").substring(0, 14));
        buyer.setPassword("refund-test-password");
        buyer.setRegisteredAt(LocalDateTime.now());
        this.userMapper.insert(buyer);
        this.userId = buyer.getId();
        this.product = new ProductEntity();
        this.product.setName("refund-test-" + UUID.randomUUID());
        this.product.setCategory("退款测试");
        this.product.setPrice(new BigDecimal("16.80"));
        this.product.setStatus(1);
        this.product.setStock(5); // 7 件库存已为此订单预留 2 件。
        this.product.setSales(0);
        this.productMapper.insert(this.product);

        this.order = new OrderEntity();
        this.order.setOrderNo("refund-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        this.order.setUserId(this.userId);
        this.order.setStatus(OrderStatus.PENDING_PAYMENT);
        this.order.setTotalAmount(new BigDecimal("33.60"));
        this.order.setReceiverName("退款测试收货人");
        this.order.setReceiverPhone("13900139000");
        this.order.setReceiverAddress("退款测试地址");
        this.orderMapper.insert(this.order);

        OrderItemEntity item = new OrderItemEntity();
        item.setOrderId(this.order.getId());
        item.setProductId(this.product.getId());
        item.setProductName(this.product.getName());
        item.setUnitPrice(this.product.getPrice());
        item.setQuantity(2);
        this.itemMapper.insert(item);
        this.paymentId = this.payments.pay(this.order, PaymentMethod.MOCK).payment().getId();
        clearInvocations(this.alipay);
    }

    @Test
    void applicationPersistsReasonAndTimeWithoutRefundingAndBlocksShipment() {
        OrderEntity application = this.orders.requestRefund(this.order.getId(), this.userId, RefundReason.SHIPPING_TOO_SLOW);
        assertNotNull(application.getRefundRequestedAt());
        OrderEntity stored = this.orderMapper.selectById(this.order.getId());
        assertEquals(OrderStatus.PAID, stored.getStatus());
        assertEquals(RefundReason.SHIPPING_TOO_SLOW, stored.getRefundReason());
        assertEquals(application.getRefundRequestedAt(), stored.getRefundRequestedAt());
        assertEquals(PaymentStatus.SUCCESS, this.paymentMapper.selectById(this.paymentId).getStatus());
        assertEquals(5, this.productMapper.selectById(this.product.getId()).getStock());
        assertEquals(2, this.productMapper.selectById(this.product.getId()).getSales());
        assertFalse(this.orders.ship(this.order.getId()));
        assertNull(this.orderMapper.selectById(this.order.getId()).getShippedAt());
        verifyNoInteractions(this.alipay);
    }

    @Test
    void chatConfirmationEntersExistingReviewQueueAndRefundsOnlyAfterApproval() {
        String request=UUID.randomUUID().toString();
        var start=conversations.start(userId,new ConversationRequests.Start(null,request,"申请退款，发货太慢")).getPayload();
        String id=(String)start.get("conversationId");
        var card=(ConversationService.RefundConfirmationView)conversations.prepareRefund(userId,id,request,
            new ConversationRequests.RefundPrepare((String)start.get("leaseToken"),order.getId(),RefundReason.SHIPPING_TOO_SLOW))
            .getPayload().get("confirmation");
        assertEquals(product.getName()+" × 2",card.product_summary());
        assertNull(orderMapper.selectById(order.getId()).getRefundRequestedAt());
        conversations.update(userId,id,request,new ConversationRequests.Update((String)start.get("leaseToken"),"请确认",List.of(),"COMPLETED"),true);
        String confirmRequest=UUID.randomUUID().toString();
        var confirm=conversations.start(userId,new ConversationRequests.Start(id,confirmRequest,"确认退款申请",
            new ConversationRequests.RefundAction(card.confirmation_id(),"confirm"))).getPayload();
        var result=conversations.respondRefund(userId,id,confirmRequest,new ConversationRequests.RefundRespond(
            (String)confirm.get("leaseToken"),card.confirmation_id(),"confirm")).getPayload();
        assertTrue(result.get("reply").toString().contains("管理员审核"));
        assertEquals(OrderStatus.PAID,orderMapper.selectById(order.getId()).getStatus());
        assertEquals(PaymentStatus.SUCCESS,paymentMapper.selectById(paymentId).getStatus());
        assertEquals(5,productMapper.selectById(product.getId()).getStock());
        assertEquals(2,productMapper.selectById(product.getId()).getSales());
        var pending=orders.fetch(order.getOrderNo(),null,true,Pagination.paginate(1,10,1));
        assertEquals(1,pending.size()); assertEquals(order.getId(),pending.getFirst().getId());
        assertFalse(orders.ship(order.getId()));
        assertTrue(payments.refund(order.getId()));
        assertEquals(OrderStatus.REFUNDED,orders.fetchByIdForUser(order.getId(),userId).orElseThrow().getStatus());
        assertEquals(PaymentStatus.REFUNDED,paymentMapper.selectById(paymentId).getStatus());
        assertEquals(7,productMapper.selectById(product.getId()).getStock());
        assertEquals(0,productMapper.selectById(product.getId()).getSales());
        verifyNoInteractions(alipay);
    }

    @Test
    void duplicateApplicationAndApprovalKeepTheOriginalTimeAndRestoreStockOnce() {
        OrderEntity first = this.orders.requestRefund(this.order.getId(), this.userId, RefundReason.NO_LONGER_NEEDED);
        OrderEntity retry = this.orders.requestRefund(this.order.getId(), this.userId, RefundReason.NO_LONGER_NEEDED);
        assertEquals(first.getRefundRequestedAt(), retry.getRefundRequestedAt());
        assertThrows(TradeFailedException.class,
            () -> this.orders.requestRefund(this.order.getId(), this.userId, RefundReason.OTHER));

        assertTrue(this.payments.refund(this.order.getId()));
        assertTrue(this.payments.refund(this.order.getId()));
        OrderEntity refunded = this.orderMapper.selectById(this.order.getId());
        assertEquals(OrderStatus.REFUNDED, refunded.getStatus());
        assertEquals(first.getRefundRequestedAt(), refunded.getRefundRequestedAt());
        assertEquals(RefundReason.NO_LONGER_NEEDED, refunded.getRefundReason());
        assertEquals(PaymentStatus.REFUNDED, this.paymentMapper.selectById(this.paymentId).getStatus());
        assertEquals(7, this.productMapper.selectById(this.product.getId()).getStock());
        assertEquals(0, this.productMapper.selectById(this.product.getId()).getSales());
    }

    @Test
    void ownershipAndAbsentApplicationAreCheckedBeforeRefunding() {
        assertThrows(TradeFailedException.class,
            () -> this.orders.requestRefund(this.order.getId(), this.userId + 1, RefundReason.OTHER));
        assertThrows(TradeFailedException.class, () -> this.orders.requestRefund(Long.MAX_VALUE, this.userId, RefundReason.OTHER));
        assertFalse(this.payments.refund(this.order.getId()));
        assertNull(this.orderMapper.selectById(this.order.getId()).getRefundRequestedAt());
        assertEquals(PaymentStatus.SUCCESS, this.paymentMapper.selectById(this.paymentId).getStatus());
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = { "PENDING_PAYMENT", "SHIPPED", "COMPLETED", "CANCELLED", "REFUNDED" })
    void onlyPaidUnshippedOrdersCanApply(OrderStatus status) {
        this.orderMapper.update(Wrappers.<OrderEntity>lambdaUpdate()
            .set(OrderEntity::getStatus, status).eq(OrderEntity::getId, this.order.getId()));
        assertThrows(TradeFailedException.class,
            () -> this.orders.requestRefund(this.order.getId(), this.userId, RefundReason.OTHER));
        assertNull(this.orderMapper.selectById(this.order.getId()).getRefundRequestedAt());
    }

    @Test
    void pendingFilterIncludesTheApplicationAndExcludesItAfterApproval() {
        String keyword = this.order.getOrderNo();
        assertEquals(0, this.orders.count(keyword, null, true));
        this.orders.requestRefund(this.order.getId(), this.userId, RefundReason.ORDERED_BY_MISTAKE);
        assertEquals(1, this.orders.count(keyword, null, true));
        var results = this.orders.fetch(keyword, null, true, Pagination.paginate(1, 10, 1));
        assertEquals(1, results.size());
        assertEquals(RefundReason.ORDERED_BY_MISTAKE, results.getFirst().getRefundReason());
        assertNotNull(results.getFirst().getRefundRequestedAt());
        assertTrue(this.payments.refund(this.order.getId()));
        assertEquals(0, this.orders.count(keyword, null, true));
    }

    @Test
    void refundableOrderSelectionExcludesIneligibleOrdersBeforeCountingAndPaging() {
        for (OrderStatus status : List.of(OrderStatus.PENDING_PAYMENT, OrderStatus.SHIPPED,
            OrderStatus.COMPLETED, OrderStatus.CANCELLED, OrderStatus.REFUNDED, OrderStatus.PAID)) {
            OrderEntity other = new OrderEntity();
            other.setUserId(userId); other.setOrderNo("filter-"+UUID.randomUUID().toString().substring(0,20));
            other.setTotalAmount(new BigDecimal("33.60")); other.setStatus(status);
            other.setReceiverName("测试买家"); other.setReceiverPhone("13900139000"); other.setReceiverAddress("测试地址");
            if (status == OrderStatus.PAID) {
                other.setRefundReason(RefundReason.OTHER); other.setRefundRequestedAt(LocalDateTime.now());
            }
            orderMapper.insert(other);
        }
        assertEquals(7,orders.countForUser(userId,null));
        assertEquals(1,orders.countForUser(userId,null,true));
        var available=orders.fetchForUser(userId,null,true,Pagination.paginate(1,1,1));
        assertEquals(1,available.size()); assertEquals(order.getId(),available.getFirst().getId());
        assertEquals(0,orders.countForUser(userId,OrderStatus.SHIPPED,true));
        assertEquals(0,orders.countForUser(userId+1,null,true));
        orders.requestRefund(order.getId(),userId,RefundReason.NO_LONGER_NEEDED);
        assertEquals(0,orders.countForUser(userId,null,true));
        assertTrue(orders.fetchForUser(userId,null,true,Pagination.paginate(0,1,1)).isEmpty());
    }

    @Test
    void failedGatewayRefundLeavesTheApplicationPendingAndInventoryUnchanged() {
        this.orders.requestRefund(this.order.getId(), this.userId, RefundReason.FOUND_BETTER_PRICE);
        PaymentEntity payment = this.paymentMapper.selectById(this.paymentId);
        payment.setMethod(PaymentMethod.ALIPAY);
        payment.setTradeNo("refund-test-trade");
        this.paymentMapper.updateById(payment);
        doThrow(new TradeFailedException("支付宝退款失败")).when(this.alipay).refund(any());
        assertThrows(TradeFailedException.class, () -> this.payments.refund(this.order.getId()));
        assertEquals(OrderStatus.PAID, this.orderMapper.selectById(this.order.getId()).getStatus());
        assertNotNull(this.orderMapper.selectById(this.order.getId()).getRefundRequestedAt());
        assertEquals(PaymentStatus.SUCCESS, this.paymentMapper.selectById(this.paymentId).getStatus());
        assertEquals(5, this.productMapper.selectById(this.product.getId()).getStock());
        assertEquals(2, this.productMapper.selectById(this.product.getId()).getSales());
    }

    @Test
    void rejectionPersistsReasonWithoutRefundingAndAllowsANewApplication() {
        OrderEntity first = orders.requestRefund(order.getId(), userId, RefundReason.NO_LONGER_NEEDED);
        OrderEntity rejected = orders.rejectRefund(order.getId(), first.getRefundRequestId(), "  请核对申请信息  ");
        assertEquals(RefundStatus.REJECTED, rejected.getRefundStatus());
        assertEquals("请核对申请信息", rejected.getRefundRejectionReason());
        assertNotNull(rejected.getRefundHandledAt());
        assertEquals(first.getRefundRequestedAt(), rejected.getRefundRequestedAt());
        assertEquals(0, orders.count(order.getOrderNo(), null, true));
        assertFalse(payments.refund(order.getId(), first.getRefundRequestId()));
        assertEquals(PaymentStatus.SUCCESS, paymentMapper.selectById(paymentId).getStatus());
        assertEquals(5, productMapper.selectById(product.getId()).getStock());
        assertEquals(2, productMapper.selectById(product.getId()).getSales());
        assertEquals(rejected.getRefundHandledAt(), orders.rejectRefund(order.getId(),
            first.getRefundRequestId(), "请核对申请信息").getRefundHandledAt());

        OrderEntity next = orders.requestRefund(order.getId(), userId, RefundReason.OTHER);
        assertEquals(RefundStatus.PENDING, next.getRefundStatus());
        assertFalse(first.getRefundRequestId().equals(next.getRefundRequestId()));
        assertNull(next.getRefundRejectionReason());
        assertNull(next.getRefundHandledAt());
        assertThrows(TradeFailedException.class, () -> payments.refund(order.getId(), first.getRefundRequestId()));
        assertThrows(TradeFailedException.class, () -> orders.rejectRefund(order.getId(), first.getRefundRequestId(), "旧申请"));
        assertThrows(TradeFailedException.class, () -> orders.withdrawRefund(order.getId(), userId, first.getRefundRequestId()));
        assertTrue(payments.refund(order.getId(), next.getRefundRequestId()));
        assertEquals(RefundStatus.APPROVED, orderMapper.selectById(order.getId()).getRefundStatus());
        verifyNoInteractions(alipay);
    }

    @Test
    void onlyTheOwnerCanWithdrawAndShipmentResumesWithoutChangingMoneyOrStock() {
        OrderEntity application = orders.requestRefund(order.getId(), userId, RefundReason.OTHER);
        assertThrows(TradeFailedException.class,
            () -> orders.withdrawRefund(order.getId(), userId + 1, application.getRefundRequestId()));
        OrderEntity withdrawn = orders.withdrawRefund(order.getId(), userId, application.getRefundRequestId());
        assertEquals(RefundStatus.WITHDRAWN, withdrawn.getRefundStatus());
        assertEquals(withdrawn.getRefundHandledAt(), orders.withdrawRefund(order.getId(), userId,
            application.getRefundRequestId()).getRefundHandledAt());
        assertEquals(0, orders.count(order.getOrderNo(), null, true));
        assertEquals(1, orders.countForUser(userId, null, true));
        assertFalse(payments.refund(order.getId(), application.getRefundRequestId()));
        assertEquals(PaymentStatus.SUCCESS, paymentMapper.selectById(paymentId).getStatus());
        assertEquals(5, productMapper.selectById(product.getId()).getStock());
        assertEquals(2, productMapper.selectById(product.getId()).getSales());
        assertTrue(orders.ship(order.getId()));
        assertThrows(TradeFailedException.class, () -> orders.requestRefund(order.getId(), userId, RefundReason.OTHER));
        verifyNoInteractions(alipay);
    }

    @Test
    void completedRefundCannotBeWithdrawnOrRejected() {
        OrderEntity application = orders.requestRefund(order.getId(), userId, RefundReason.OTHER);
        assertTrue(payments.refund(order.getId(), application.getRefundRequestId()));
        assertThrows(TradeFailedException.class,
            () -> orders.withdrawRefund(order.getId(), userId, application.getRefundRequestId()));
        assertThrows(TradeFailedException.class,
            () -> orders.rejectRefund(order.getId(), application.getRefundRequestId(), "不能再次审核"));
        assertEquals(7, productMapper.selectById(product.getId()).getStock());
        assertEquals(0, productMapper.selectById(product.getId()).getSales());
    }

    @Test
    void rejectionRequiresANonblankBoundedReason() {
        OrderEntity application = orders.requestRefund(order.getId(), userId, RefundReason.OTHER);
        for (String reason : List.of("", "  ", "字".repeat(201))) {
            assertThrows(TradeFailedException.class,
                () -> orders.rejectRefund(order.getId(), application.getRefundRequestId(), reason));
        }
        assertEquals(RefundStatus.PENDING, orderMapper.selectById(order.getId()).getRefundStatus());
    }
}
