package com.example.api.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.example.api.dto.OrderTrackingView;
import com.example.api.entity.OrderEntity;
import com.example.api.enums.OrderStatus;
import com.example.api.enums.OrderTrackingStatus;

/** 从订单快照和查询时间重放状态机，查询、刷新及重启得到一致的轨迹，不写订单。 */
public final class OrderTrackingStateMachine {
    public static final String NOTICE = "物流轨迹为模拟数据，仅用于功能演示，不代表真实快递位置或送达承诺";

    private OrderTrackingStateMachine() { }

    public static OrderTrackingView project(OrderEntity order, LocalDateTime now) {
        OrderTrackingStatus state = switch (order.getStatus()) {
            case PENDING_PAYMENT -> OrderTrackingStatus.WAITING_PAYMENT;
            case PAID -> order.isRefundPending() ? OrderTrackingStatus.REFUND_PENDING : OrderTrackingStatus.WAITING_SHIPMENT;
            case CANCELLED -> OrderTrackingStatus.CANCELLED;
            case REFUNDED -> OrderTrackingStatus.REFUNDED;
            case COMPLETED -> OrderTrackingStatus.COMPLETED;
            case SHIPPED -> OrderTrackingStatus.SHIPPED;
        };
        List<OrderTrackingView.Event> events = new ArrayList<>();
        LocalDateTime shippedAt = order.getShippedAt();
        LocalDateTime nextUpdateAt = null;
        LocalDateTime estimatedDeliveryAt = null;
        String trackingNo = null;
        String carrier = null;
        String location = null;
        boolean shipping = order.getStatus() == OrderStatus.SHIPPED || order.getStatus() == OrderStatus.COMPLETED;
        if (shipping && shippedAt != null && !shippedAt.isAfter(now)) {
            trackingNo = "DEMO-" + order.getId();
            carrier = "模拟配送";
            LocalDateTime cutoff = now;
            if (order.getStatus() == OrderStatus.COMPLETED) {
                // 已完成订单冻结在真实确认时间；缺少/异常时间时只保留真实出库记录。
                LocalDateTime completedAt = order.getCompletedAt();
                cutoff = completedAt != null && !completedAt.isBefore(shippedAt) && !completedAt.isAfter(now)
                    ? completedAt : shippedAt;
            }
            OrderTrackingStatus transport = OrderTrackingStatus.SHIPPED;
            events.add(event(transport, shippedAt, false));
            while (transport.next() != null) {
                OrderTrackingStatus next = transport.next();
                LocalDateTime transitionAt = shippedAt.plusHours(next.hoursAfterShipment());
                if (transitionAt.isAfter(cutoff)) break;
                transport = next;
                events.add(event(transport, transitionAt, true));
            }
            if (order.getStatus() == OrderStatus.SHIPPED) {
                state = transport;
                location = transport.location();
                if (transport.next() != null) {
                    nextUpdateAt = shippedAt.plusHours(transport.next().hoursAfterShipment());
                    estimatedDeliveryAt = shippedAt.plusHours(OrderTrackingStatus.DELIVERED.hoursAfterShipment());
                }
            }
        } else if (order.getStatus() == OrderStatus.SHIPPED) {
            state = OrderTrackingStatus.UNAVAILABLE;
        }
        if (order.getStatus() == OrderStatus.COMPLETED && order.getCompletedAt() != null
            && !order.getCompletedAt().isAfter(now)
            && (shippedAt == null || !order.getCompletedAt().isBefore(shippedAt))) {
            events.add(event(OrderTrackingStatus.COMPLETED, order.getCompletedAt(), false));
        }
        return new OrderTrackingView(order.getId(), order.getOrderNo(), order.getStatus(), true, NOTICE,
            state, state.label(), state.description(), location, carrier, trackingNo,
            estimatedDeliveryAt, nextUpdateAt, now, List.copyOf(events));
    }

    private static OrderTrackingView.Event event(OrderTrackingStatus state, LocalDateTime time, boolean simulated) {
        return new OrderTrackingView.Event(state, state.label(), state.description(), state.location(), time, simulated);
    }
}
