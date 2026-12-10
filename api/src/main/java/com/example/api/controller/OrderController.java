package com.example.api.controller;

import java.util.List;
import java.util.Optional;
import java.time.LocalDateTime;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.BindingResult;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.api.dto.OrderWithItemsView;
import com.example.api.dto.TradeRequests;
import com.example.api.entity.OrderEntity;
import com.example.api.enums.OrderStatus;
import com.example.api.exception.TradeFailedException;
import com.example.api.exception.ValidateFailedException;
import com.example.api.service.OrderService;
import com.example.api.service.OrderTrackingStateMachine;
import com.example.api.service.SeckillOrderDispatcher;
import com.example.api.utils.CurrentUser;
import com.example.api.utils.Pagination;
import com.example.api.utils.ResultTemplate;
import com.example.api.validator.OrderValidateGroup;

// 商城前台订单（需登录）：用户 ID 取自 JWT，只能查看和操作自己的订单
@RestController
@RequestMapping("/order")
public class OrderController {

    private final OrderService orderService;

    private final SeckillOrderDispatcher seckillDispatcher;

    public OrderController(OrderService orderService, SeckillOrderDispatcher seckillDispatcher) {
        this.orderService = orderService;
        this.seckillDispatcher = seckillDispatcher;
    }

    // 我的订单：可按状态筛选，每个订单带上商品明细
    @GetMapping
    public ResultTemplate index(
        @RequestParam(defaultValue = "1") Integer page,
        @RequestParam(defaultValue = "10") Integer pageSize,
        @RequestParam(required = false) OrderStatus status,
        @RequestParam(defaultValue = "false") boolean refundableOnly,
        @AuthenticationPrincipal Jwt jwt
    ) {
        ResultTemplate result = new ResultTemplate();
        Integer userId = CurrentUser.id(jwt);

        // 先计数再分页：页码超出总页数时 Pagination 会收回到最后一页
        Integer total = refundableOnly ? this.orderService.countForUser(userId, status, true)
            : this.orderService.countForUser(userId, status);
        Pagination pagination = Pagination.paginate(total, pageSize, page);
        List<OrderWithItemsView> orders = refundableOnly ? this.orderService.fetchForUser(userId, status, true, pagination)
            : this.orderService.fetchForUser(userId, status, pagination);

        result.putPayload("orders", orders);
        result.putPayload("pagination", pagination);
        return result;
    }

    // 订单详情：订单主表 + 商品明细
    @GetMapping("/{id}")
    public ResultTemplate show(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        ResultTemplate result = new ResultTemplate();

        Optional<OrderEntity> order = this.orderService.fetchByIdForUser(id, CurrentUser.id(jwt));
        if (order.isEmpty()) {
            result.setStatus(false);
            result.putPayload("message", "订单不存在");
            return result;
        }

        result.putPayload("order", order.get());
        result.putPayload("items", this.orderService.fetchItems(id));
        result.putPayload("tracking", OrderTrackingStateMachine.project(order.get(), LocalDateTime.now()));
        return result;
    }

    @GetMapping("/{id}/tracking")
    public ResultTemplate tracking(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        Optional<OrderEntity> order = this.orderService.fetchByIdForUser(id, CurrentUser.id(jwt));
        if (order.isEmpty()) {
            ResultTemplate result = new ResultTemplate();
            result.setStatus(false);
            return result.putPayload("message", "订单不存在");
        }
        return new ResultTemplate().putPayload("tracking", OrderTrackingStateMachine.project(order.get(), LocalDateTime.now()));
    }

    // 下单：请求体只有商品 ID 和数量，价格以服务端查库为准
    @PostMapping("/create")
    public Object create(
        @RequestBody @Validated TradeRequests.OrderCreate fields,
        BindingResult bindingResult,
        @AuthenticationPrincipal Jwt jwt
    ) {
        if (bindingResult.hasErrors()) {
            throw new ValidateFailedException("订单信息不符合要求");
        }

        Integer userId = CurrentUser.id(jwt);
        if (fields.seckillActivityId() != null && this.seckillDispatcher.isEnabled()) {
            return this.seckillDispatcher.dispatch(userId, fields);
        }
        return this.createForUser(userId, fields);
    }

    @GetMapping("/seckill-result")
    public ResultTemplate seckillResult(@RequestParam String requestId, @AuthenticationPrincipal Jwt jwt) {
        if (!requestId.matches("[A-Za-z0-9_-]{16,64}")) {
            throw new ValidateFailedException("下单请求号不正确");
        }
        return this.seckillDispatcher.result(CurrentUser.id(jwt), requestId);
    }

    private ResultTemplate createForUser(Integer userId, TradeRequests.OrderCreate fields) {
        ResultTemplate result = new ResultTemplate();
        try {
            result.putPayload("order", this.orderService.create(userId, fields));
        } catch (TradeFailedException exception) {
            // 商品下架、库存不足：已扣的库存已随事务回滚，把原因返回给前端
            result.setStatus(false);
            result.putPayload("message", exception.getMessage());
            return result;
        }

        result.putPayload("message", "下单成功");
        return result;
    }

    // 取消：待支付 → 已取消，回补库存
    @PostMapping("/cancel")
    public ResultTemplate cancel(
        @RequestBody @Validated({ OrderValidateGroup.UpdateStatus.class }) OrderEntity fields,
        BindingResult bindingResult,
        @AuthenticationPrincipal Jwt jwt
    ) {
        ResultTemplate result = new ResultTemplate();

        if (bindingResult.hasErrors()) {
            throw new ValidateFailedException("缺少订单 ID");
        }

        if (!this.isOwnOrder(fields.getId(), jwt)) {
            result.setStatus(false);
            result.putPayload("message", "订单不存在");
            return result;
        }

        if (!this.orderService.cancel(fields.getId())) {
            result.setStatus(false);
            result.putPayload("message", "只有待支付的订单才能取消，请刷新后重试");
            return result;
        }

        result.putPayload("message", "订单已取消");
        return result;
    }

    // 确认收货：已发货 → 已完成
    @PostMapping("/confirm")
    public ResultTemplate confirm(
        @RequestBody @Validated({ OrderValidateGroup.UpdateStatus.class }) OrderEntity fields,
        BindingResult bindingResult,
        @AuthenticationPrincipal Jwt jwt
    ) {
        ResultTemplate result = new ResultTemplate();

        if (bindingResult.hasErrors()) {
            throw new ValidateFailedException("缺少订单 ID");
        }

        if (!this.isOwnOrder(fields.getId(), jwt)) {
            result.setStatus(false);
            result.putPayload("message", "订单不存在");
            return result;
        }

        if (!this.orderService.confirm(fields.getId())) {
            result.setStatus(false);
            result.putPayload("message", "只有已发货的订单才能确认收货，请刷新后重试");
            return result;
        }

        result.putPayload("message", "已确认收货");
        return result;
    }

    // 提交退款申请：保存用户选择的理由和申请时间，由管理员审核后执行退款。
    @PostMapping("/refund")
    public ResultTemplate refund(
        @RequestBody @Validated TradeRequests.RefundApply fields,
        BindingResult bindingResult,
        @AuthenticationPrincipal Jwt jwt
    ) {
        ResultTemplate result = new ResultTemplate();

        if (bindingResult.hasErrors()) {
            throw new ValidateFailedException("请选择退款理由并提供有效的订单 ID");
        }

        result.putPayload("order", this.orderService.requestRefund(fields.id(), CurrentUser.id(jwt), fields.reason()));
        result.putPayload("message", "退款申请已提交，请等待管理员审核");
        return result;
    }

    @PostMapping("/refund/withdraw")
    public ResultTemplate withdrawRefund(
        @RequestBody @Validated TradeRequests.RefundAction fields,
        BindingResult bindingResult,
        @AuthenticationPrincipal Jwt jwt
    ) {
        if (bindingResult.hasErrors()) throw new ValidateFailedException("缺少订单 ID 或退款申请标识");
        return new ResultTemplate()
            .putPayload("order", this.orderService.withdrawRefund(fields.id(), CurrentUser.id(jwt), fields.refundRequestId()))
            .putPayload("message", "退款申请已撤回");
    }

    // 改状态前先确认是自己的订单：订单的下单人不会变，确认之后再按 ID 条件更新，两步之间没有竞态
    private boolean isOwnOrder(Long id, Jwt jwt) {
        return this.orderService.fetchByIdForUser(id, CurrentUser.id(jwt)).isPresent();
    }

}
