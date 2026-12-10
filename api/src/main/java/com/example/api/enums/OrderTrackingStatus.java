package com.example.api.enums;

// 物流状态机：只有已发货订单进入定时迁移；订单终态优先于模拟物流。
public enum OrderTrackingStatus {
    WAITING_PAYMENT("等待付款", "订单尚未付款，付款后等待商家发货", null, -1),
    WAITING_SHIPMENT("待发货", "订单已付款，等待商家发货", null, -1),
    REFUND_PENDING("退款审核中", "退款申请待审核，订单暂不发货", null, -1),
    SHIPPED("已出库", "包裹已出库，等待揽收", "发货仓", 0),
    COLLECTED("已揽收", "包裹已由模拟配送揽收", "始发分拨中心", 1),
    IN_TRANSIT("运输中", "包裹正在模拟运输途中", "运输途中", 6),
    ARRIVED("已到达配送站", "包裹已到达模拟配送站", "收货地配送站", 24),
    OUT_FOR_DELIVERY("派送中", "包裹正在模拟派送中", "配送途中", 36),
    DELIVERED("模拟已签收", "模拟物流已签收，请以实际收货情况为准", "收货地", 48),
    COMPLETED("已确认收货", "买家已确认收货，订单已完成", null, -1),
    CANCELLED("已取消", "订单已取消，不再发货", null, -1),
    REFUNDED("已退款", "订单已退款，不再发货", null, -1),
    UNAVAILABLE("物流暂不可用", "发货时间缺失或异常，暂时无法生成模拟轨迹", null, -1);

    private final String label;
    private final String description;
    private final String location;
    private final long hoursAfterShipment;

    OrderTrackingStatus(String label, String description, String location, long hoursAfterShipment) {
        this.label = label;
        this.description = description;
        this.location = location;
        this.hoursAfterShipment = hoursAfterShipment;
    }

    public String label() { return label; }
    public String description() { return description; }
    public String location() { return location; }
    public long hoursAfterShipment() { return hoursAfterShipment; }

    public OrderTrackingStatus next() {
        return switch (this) {
            case SHIPPED -> COLLECTED;
            case COLLECTED -> IN_TRANSIT;
            case IN_TRANSIT -> ARRIVED;
            case ARRIVED -> OUT_FOR_DELIVERY;
            case OUT_FOR_DELIVERY -> DELIVERED;
            default -> null;
        };
    }
}
