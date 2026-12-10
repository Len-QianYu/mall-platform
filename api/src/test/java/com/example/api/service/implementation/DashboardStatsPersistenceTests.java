package com.example.api.service.implementation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import com.example.api.dto.DashboardTrendPoint;
import com.example.api.entity.OrderEntity;
import com.example.api.entity.ProductEntity;
import com.example.api.enums.OrderStatus;
import com.example.api.mapper.OrderMapper;
import com.example.api.mapper.ProductMapper;
import com.example.api.service.OrderService;
import com.example.api.service.ProductService;
import com.example.api.task.OrderPayTimeoutScanTask;
import com.example.api.task.PaymentReconciliationTask;

@SpringBootTest(properties = { "rustfs.endpoint=http://127.0.0.1:1", "alipay.enabled=false",
    "seckill.expiry-enabled=false" })
@Transactional
class DashboardStatsPersistenceTests {
    @Autowired private OrderService orders;
    @Autowired private ProductService products;
    @Autowired private OrderMapper orderMapper;
    @Autowired private ProductMapper productMapper;
    @MockitoBean private Producer rocketMQProducer;
    @MockitoBean private PushConsumer orderPayTimeoutConsumer;
    @MockitoBean private OrderPayTimeoutScanTask timeoutScan;
    @MockitoBean private PaymentReconciliationTask reconciliation;
    @MockitoBean private RedissonClient redisson;

    @Test
    void countsOnlyPaidShippedAndCompletedTransactionsOnTheirPaymentDay() {
        LocalDate start = LocalDate.of(2026, 11, 11);
        LocalDate end = start.plusDays(7);
        LocalDateTime createdAt = start.atTime(10, 0);
        LocalDateTime paidAt = start.plusDays(2).atTime(13, 0);
        List<DashboardTrendPoint> before = this.orders.fetchTrend(start, end);

        this.order(OrderStatus.PAID, "10.11", createdAt, paidAt);
        this.order(OrderStatus.SHIPPED, "20.22", createdAt, paidAt);
        this.order(OrderStatus.COMPLETED, "30.33", createdAt, paidAt);
        for (OrderStatus status : List.of(OrderStatus.PENDING_PAYMENT, OrderStatus.CANCELLED, OrderStatus.REFUNDED)) {
            this.order(status, "9999.99", createdAt, paidAt);
        }
        this.order(OrderStatus.PAID, "9999.99", createdAt, null);

        List<DashboardTrendPoint> after = this.orders.fetchTrend(start, end);
        for (int day = 0; day < after.size(); day++) {
            assertEquals(day == 2 ? 3L : 0L, after.get(day).orderCount() - before.get(day).orderCount());
            assertEquals(0, after.get(day).salesAmount().subtract(before.get(day).salesAmount())
                .compareTo(day == 2 ? new BigDecimal("60.66") : BigDecimal.ZERO));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { 7, 30 })
    void usesPaymentTimeWithAnInclusiveStartAndExclusiveEndForTransactions(int days) {
        LocalDate start = LocalDate.of(2026, 11, 11);
        LocalDate end = start.plusDays(days);
        LocalDateTime createdAt = start.atTime(10, 0);
        List<DashboardTrendPoint> before = this.orders.fetchTrend(start, end);
        this.order(OrderStatus.PAID, "9999.99", createdAt, start.atStartOfDay().minusSeconds(1));
        this.order(OrderStatus.PAID, "10.11", createdAt, start.atStartOfDay());
        this.order(OrderStatus.COMPLETED, "20.22", createdAt, end.atStartOfDay().minusSeconds(1));
        this.order(OrderStatus.PAID, "9999.99", createdAt, end.atStartOfDay());

        List<DashboardTrendPoint> after = this.orders.fetchTrend(start, end);
        assertEquals(days, after.size());
        assertEquals(1L, after.getFirst().orderCount() - before.getFirst().orderCount());
        assertEquals(1L, after.getLast().orderCount() - before.getLast().orderCount());
        assertEquals(2L, after.stream().mapToLong(DashboardTrendPoint::orderCount).sum()
            - before.stream().mapToLong(DashboardTrendPoint::orderCount).sum());
        assertEquals(0, after.stream().map(DashboardTrendPoint::salesAmount).reduce(BigDecimal.ZERO, BigDecimal::add)
            .subtract(before.stream().map(DashboardTrendPoint::salesAmount).reduce(BigDecimal.ZERO, BigDecimal::add))
            .compareTo(new BigDecimal("30.33")));
    }

    @Test
    void shippingKeepsATransactionAndRefundingRemovesItFromTheOriginalPaymentDay() {
        LocalDate start = LocalDate.of(2026, 11, 11);
        LocalDate end = start.plusDays(7);
        DashboardTrendPoint before = this.orders.fetchTrend(start, end).get(2);
        OrderEntity order = this.order(OrderStatus.PAID, "123.45", start.atTime(10, 0), start.plusDays(2).atTime(13, 0));
        assertEquals(before.orderCount() + 1L, this.orders.fetchTrend(start, end).get(2).orderCount());

        order.setStatus(OrderStatus.SHIPPED);
        assertEquals(1, this.orderMapper.updateById(order));
        DashboardTrendPoint shipped = this.orders.fetchTrend(start, end).get(2);
        assertEquals(before.orderCount() + 1L, shipped.orderCount());
        assertEquals(0, shipped.salesAmount().subtract(before.salesAmount()).compareTo(new BigDecimal("123.45")));

        order.setStatus(OrderStatus.REFUNDED);
        assertEquals(1, this.orderMapper.updateById(order));
        DashboardTrendPoint refunded = this.orders.fetchTrend(start, end).get(2);
        assertEquals(before.orderCount(), refunded.orderCount());
        assertEquals(0, refunded.salesAmount().compareTo(before.salesAmount()));
    }

    @Test
    void splitsSalesAmountsUsingTheSameStatusScopeAsTheTotal() {
        Map<OrderStatus, BigDecimal> before = this.orders.fetchSalesAmountsByStatus();
        BigDecimal totalBefore = this.orders.sumSalesAmount();
        this.order(OrderStatus.PAID, "10.11");
        this.order(OrderStatus.SHIPPED, "20.22");
        this.order(OrderStatus.COMPLETED, "30.33");
        this.order(OrderStatus.PENDING_PAYMENT, "9999.99");
        this.order(OrderStatus.CANCELLED, "9999.99");
        this.order(OrderStatus.REFUNDED, "9999.99");

        Map<OrderStatus, BigDecimal> after = this.orders.fetchSalesAmountsByStatus();
        assertEquals(3, after.size());
        assertEquals(0, after.get(OrderStatus.PAID).subtract(before.get(OrderStatus.PAID)).compareTo(new BigDecimal("10.11")));
        assertEquals(0, after.get(OrderStatus.SHIPPED).subtract(before.get(OrderStatus.SHIPPED)).compareTo(new BigDecimal("20.22")));
        assertEquals(0, after.get(OrderStatus.COMPLETED).subtract(before.get(OrderStatus.COMPLETED)).compareTo(new BigDecimal("30.33")));
        assertEquals(0, this.orders.sumSalesAmount().subtract(totalBefore).compareTo(new BigDecimal("60.66")));
        assertEquals(0, after.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(this.orders.sumSalesAmount()));
    }

    @Test
    void shippingMovesRevenueBetweenStatusesAndRefundingRemovesIt() {
        Map<OrderStatus, BigDecimal> before = this.orders.fetchSalesAmountsByStatus();
        BigDecimal totalBefore = this.orders.sumSalesAmount();
        OrderEntity order = this.order(OrderStatus.PAID, "123.45");
        order.setStatus(OrderStatus.SHIPPED);
        assertEquals(1, this.orderMapper.updateById(order));

        Map<OrderStatus, BigDecimal> shipped = this.orders.fetchSalesAmountsByStatus();
        assertEquals(0, shipped.get(OrderStatus.PAID).compareTo(before.get(OrderStatus.PAID)));
        assertEquals(0, shipped.get(OrderStatus.SHIPPED).subtract(before.get(OrderStatus.SHIPPED)).compareTo(new BigDecimal("123.45")));
        assertEquals(0, this.orders.sumSalesAmount().subtract(totalBefore).compareTo(new BigDecimal("123.45")));

        order.setStatus(OrderStatus.REFUNDED);
        assertEquals(1, this.orderMapper.updateById(order));
        assertEquals(before, this.orders.fetchSalesAmountsByStatus());
        assertEquals(0, this.orders.sumSalesAmount().compareTo(totalBefore));
    }

    @Test
    void productStatusCountsIncludeBothListedAndUnlistedProducts() {
        int totalBefore = this.products.count(null, null, null);
        int onSaleBefore = this.products.count(null, null, 1);
        int offSaleBefore = this.products.count(null, null, 0);
        this.product(1);
        this.product(0);

        assertEquals(totalBefore + 2, this.products.count(null, null, null));
        assertEquals(onSaleBefore + 1, this.products.count(null, null, 1));
        assertEquals(offSaleBefore + 1, this.products.count(null, null, 0));
    }

    @ParameterizedTest
    @ValueSource(ints = { 7, 30 })
    void categoryInventorySumsCurrentListedAndUnlistedStockWithoutRestrictingItToTheSalesPeriod(int days) {
        String category = "stock-" + UUID.randomUUID().toString().substring(0, 12);
        ProductEntity listed = this.stockProduct(category, Integer.MAX_VALUE, 1);
        this.stockProduct(" " + category + " ", 10, 0);
        this.stockProduct(category, 0, 1);
        this.stockProduct(category + "-other", 999, 1);
        LocalDate start = LocalDate.of(2026, 11, 11);
        var row = this.orders.fetchCategorySales(start, start.plusDays(days)).stream()
            .filter(item -> category.equals(item.category())).findFirst().orElseThrow();
        assertEquals((long) Integer.MAX_VALUE + 10L, row.stockQuantity());
        assertEquals(0L, row.soldQuantity());
        assertEquals(days, row.trend().size());

        assertEquals(1, this.productMapper.adjustStock(listed.getId(), -5));
        var updated = this.orders.fetchCategorySales(start, start.plusDays(days)).stream()
            .filter(item -> category.equals(item.category())).findFirst().orElseThrow();
        assertEquals((long) Integer.MAX_VALUE + 5L, updated.stockQuantity());
    }

    private ProductEntity stockProduct(String category, int stock, int status) {
        ProductEntity product = new ProductEntity();
        product.setName("dashboard-stock-" + UUID.randomUUID());
        product.setCategory(category);
        product.setPrice(new BigDecimal("10.00"));
        product.setStock(stock);
        product.setSales(0);
        product.setStatus(status);
        assertEquals(1, this.productMapper.insert(product));
        return product;
    }

    private OrderEntity order(OrderStatus status, String amount) {
        return this.order(status, amount, LocalDateTime.now(), LocalDateTime.now());
    }

    private OrderEntity order(OrderStatus status, String amount, LocalDateTime createdAt, LocalDateTime paidAt) {
        OrderEntity order = new OrderEntity();
        order.setOrderNo(UUID.randomUUID().toString().replace("-", ""));
        order.setUserId(7);
        order.setTotalAmount(new BigDecimal(amount));
        order.setStatus(status);
        order.setReceiverName("统计测试");
        order.setReceiverPhone("13900139000");
        order.setReceiverAddress("测试收货地址");
        order.setPaidAt(paidAt);
        order.setCreatedAt(createdAt);
        assertEquals(1, this.orderMapper.insert(order));
        return order;
    }

    private void product(int status) {
        ProductEntity product = new ProductEntity();
        product.setName("dashboard-stats-" + UUID.randomUUID());
        product.setCategory("统计测试");
        product.setPrice(new BigDecimal("10.00"));
        product.setStock(1);
        product.setSales(0);
        product.setStatus(status);
        assertEquals(1, this.productMapper.insert(product));
    }
}
