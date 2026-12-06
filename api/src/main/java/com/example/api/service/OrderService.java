package com.example.api.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.example.api.dto.CategorySalesView;
import com.example.api.dto.DashboardTrendPoint;
import com.example.api.dto.OrderStatusCount;
import com.example.api.dto.OrderWithItemsView;
import com.example.api.dto.TradeRequests;
import com.example.api.entity.OrderEntity;
import com.example.api.entity.OrderItemEntity;
import com.example.api.enums.OrderStatus;
import com.example.api.enums.RefundReason;
import com.example.api.utils.Pagination;

public interface OrderService {

    // 按条件统计订单数（条件为 null 时不筛选）
    Integer count(String keyword, OrderStatus status);

    Integer count(String keyword, OrderStatus status, boolean refundPending);

    // 按条件查询一页订单，新下的在前
    List<OrderEntity> fetch(String keyword, OrderStatus status, Pagination pagination);

    List<OrderEntity> fetch(String keyword, OrderStatus status, boolean refundPending, Pagination pagination);

    // 某用户的订单数（status 为 null 时不筛选）
    Integer countForUser(Integer userId, OrderStatus status);
    Integer countForUser(Integer userId, OrderStatus status, boolean refundableOnly);

    // 某用户的一页订单，每个订单带上商品明细，新下的在前
    List<OrderWithItemsView> fetchForUser(Integer userId, OrderStatus status, Pagination pagination);
    List<OrderWithItemsView> fetchForUser(Integer userId, OrderStatus status, boolean refundableOnly, Pagination pagination);

    // 最近下的若干笔订单（仪表盘用）
    List<OrderEntity> fetchRecent(Integer limit);

    Optional<OrderEntity> fetchById(Long id);

    // 只查该用户自己的订单：别人的订单和不存在一样返回空，不暴露订单是否存在
    Optional<OrderEntity> fetchByIdForUser(Long id, Integer userId);

    // 秒杀排队结果丢失或服务重启时，仍能按请求号找回已经提交的本人订单。
    Optional<OrderEntity> fetchByRequestForUser(String requestId, Integer userId);

    // 订单的商品明细
    List<OrderItemEntity> fetchItems(Long orderId);

    // 已支付、已发货、已完成订单的金额合计
    BigDecimal sumSalesAmount();

    // 累计销售额按已支付、已发货、已完成拆分，没有金额的状态返回零。
    Map<OrderStatus, BigDecimal> fetchSalesAmountsByStatus();

    // 日期区间左闭右开；没有订单或销售额的日期补零，保证图表时间轴连续。
    List<DashboardTrendPoint> fetchTrend(LocalDate startDate, LocalDate endDate);

    // 按当前商品分类汇总已支付且未退款的售出件数；区间左闭右开，零销量分类和日期也返回。
    List<CategorySalesView> fetchCategorySales(LocalDate startDate, LocalDate endDate);

    // 所有订单的当前状态分布，包括数量为零的状态。
    List<OrderStatusCount> fetchStatusCounts();

    // 下单：同一用户、同一 requestId 和请求内容返回已有订单；新请求扣库存并生成订单和明细。
    // 首次幂等检查 → Redisson 锁 → 锁内再次检查 → 独立事务下单 → 提交后解锁。
    // fromCart 时把这些商品移出购物车；请求号与订单一起落库，唯一索引防止重复下单。
    // 商品下架或库存不足时抛 TradeFailedException，已扣的库存随事务回滚。
    // 事务提交后发一条支付超时延时消息，到期仍未支付就自动取消（时长见 order.pay-timeout）
    OrderEntity create(Integer userId, TradeRequests.OrderCreate request);

    // 下单超过 expireAfter 仍是待支付的订单 ID，最早的在前，最多 limit 个（支付超时兜底扫描用）
    List<Long> fetchExpiredIds(Duration expireAfter, Integer limit);

    // 用户提交退款申请：锁定本人订单，保存理由和数据库时间，不执行退款或调整库存。
    // 相同理由的重试返回原申请，不覆盖首次申请时间。
    OrderEntity requestRefund(Long id, Integer userId, RefundReason reason);

    OrderEntity rejectRefund(Long id, String refundRequestId, String reason);

    OrderEntity withdrawRefund(Long id, Integer userId, String refundRequestId);

    // 发货：只有已支付且未申请退款的订单能发货，返回是否成功。
    boolean ship(Long id);

    // 取消：只有待支付的订单能取消，取消后回补库存；返回是否成功（订单不存在或状态不对时为 false）
    boolean cancel(Long id);

    // 确认收货：只有已发货的订单能确认，返回是否成功（订单不存在或状态不对时为 false）
    boolean confirm(Long id);

}
