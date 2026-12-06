package com.example.api.service;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import com.example.api.dto.OrderTrackingView;
import com.example.api.entity.OrderEntity;
import com.example.api.enums.OrderStatus;
import com.example.api.enums.OrderTrackingStatus;
import com.example.api.enums.RefundStatus;

class OrderTrackingStateMachineTests {
    private static final LocalDateTime SHIPPED_AT = LocalDateTime.of(2026, 12, 6, 9, 0);

    @ParameterizedTest
    @CsvSource({"0,SHIPPED,1", "1,COLLECTED,2", "6,IN_TRANSIT,3", "24,ARRIVED,4",
        "36,OUT_FOR_DELIVERY,5", "48,DELIVERED,6", "240,DELIVERED,6"})
    void advancesAtEachBoundaryWithoutFutureEvents(long hours, OrderTrackingStatus expected, int count) {
        OrderEntity order = order(OrderStatus.SHIPPED);
        LocalDateTime now = SHIPPED_AT.plusHours(hours);
        OrderTrackingView result = OrderTrackingStateMachine.project(order, now);
        assertEquals(expected, result.status());
        assertEquals(count, result.events().size());
        assertTrue(result.simulated());
        assertEquals("DEMO-42", result.trackingNo());
        assertTrue(result.events().stream().noneMatch(event -> event.occurredAt().isAfter(now)));
        assertFalse(result.events().getFirst().simulated());
        assertEquals(OrderStatus.SHIPPED, order.getStatus());
        assertNull(order.getCompletedAt());
        if (expected == OrderTrackingStatus.DELIVERED) {
            assertNull(result.nextUpdateAt());
            assertNull(result.estimatedDeliveryAt());
        } else {
            assertEquals(SHIPPED_AT.plusHours(48), result.estimatedDeliveryAt());
            assertTrue(result.nextUpdateAt().isAfter(now));
            var before = OrderTrackingStateMachine.project(order, result.nextUpdateAt().minusNanos(1));
            assertEquals(expected, before.status());
        }
    }

    @Test
    void replayIsStableAndDoesNotMutateTheSnapshot() {
        OrderEntity order = order(OrderStatus.SHIPPED);
        var first = OrderTrackingStateMachine.project(order, SHIPPED_AT.plusHours(26));
        assertEquals(first, OrderTrackingStateMachine.project(order, SHIPPED_AT.plusHours(26)));
        assertEquals(first.events(), OrderTrackingStateMachine.project(order, SHIPPED_AT.plusHours(27)).events());
        assertEquals(SHIPPED_AT, order.getShippedAt());
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"PENDING_PAYMENT", "PAID", "CANCELLED", "REFUNDED"})
    void unshippedAndClosedOrdersNeverGenerateFakePackages(OrderStatus status) {
        var result = OrderTrackingStateMachine.project(order(status), SHIPPED_AT.plusDays(10));
        assertTrue(result.events().isEmpty());
        assertNull(result.trackingNo());
        assertNull(result.carrier());
        assertNull(result.currentLocation());
        assertNull(result.estimatedDeliveryAt());
        assertNull(result.nextUpdateAt());
    }

    @Test
    void pendingRefundPausesShipmentButRejectedAndWithdrawnRefundsDoNot() {
        OrderEntity order = order(OrderStatus.PAID);
        order.setRefundRequestedAt(SHIPPED_AT);
        for (RefundStatus refund : new RefundStatus[] {null, RefundStatus.PENDING}) {
            order.setRefundStatus(refund);
            assertEquals(OrderTrackingStatus.REFUND_PENDING, OrderTrackingStateMachine.project(order, SHIPPED_AT).status());
        }
        for (RefundStatus refund : List.of(RefundStatus.REJECTED, RefundStatus.WITHDRAWN)) {
            order.setRefundStatus(refund);
            assertEquals(OrderTrackingStatus.WAITING_SHIPMENT, OrderTrackingStateMachine.project(order, SHIPPED_AT).status());
        }
    }

    @Test
    void earlyReceiptFreezesHistoryWithoutInventingLaterDeliveryEvents() {
        OrderEntity order = order(OrderStatus.COMPLETED);
        order.setCompletedAt(SHIPPED_AT.plusHours(2));
        var result = OrderTrackingStateMachine.project(order, SHIPPED_AT.plusDays(10));
        assertEquals(OrderTrackingStatus.COMPLETED, result.status());
        assertEquals(List.of(OrderTrackingStatus.SHIPPED, OrderTrackingStatus.COLLECTED, OrderTrackingStatus.COMPLETED),
            result.events().stream().map(OrderTrackingView.Event::status).toList());
        assertEquals(order.getCompletedAt(), result.events().getLast().occurredAt());
        assertFalse(result.events().getLast().simulated());
        assertNull(result.nextUpdateAt());
        assertNull(result.estimatedDeliveryAt());
        assertEquals(result.events(), OrderTrackingStateMachine.project(order, SHIPPED_AT.plusDays(20)).events());
    }

    @Test
    void missingOrFutureShipmentTimesDoNotProduceFabricatedEvents() {
        OrderEntity order = order(OrderStatus.SHIPPED);
        for (LocalDateTime time : new LocalDateTime[] {null, SHIPPED_AT.plusDays(1)}) {
            order.setShippedAt(time);
            var result = OrderTrackingStateMachine.project(order, SHIPPED_AT);
            assertEquals(OrderTrackingStatus.UNAVAILABLE, result.status());
            assertTrue(result.events().isEmpty());
            assertNull(result.trackingNo());
        }
    }

    private OrderEntity order(OrderStatus status) {
        OrderEntity order = new OrderEntity();
        order.setId(42L);
        order.setOrderNo("TEST-ORDER-42");
        order.setStatus(status);
        order.setShippedAt(SHIPPED_AT);
        return order;
    }
}
