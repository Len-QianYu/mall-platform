package com.example.api.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

// 每日成交订单数与销售额按支付时间统计，仅计已支付、已发货和已完成，退款后不再计入。
public record DashboardTrendPoint(LocalDate date, long orderCount, BigDecimal salesAmount) {
}
