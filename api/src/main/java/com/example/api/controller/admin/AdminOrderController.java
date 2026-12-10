package com.example.api.controller.admin;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.validation.BindingResult;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.api.entity.OrderEntity;
import com.example.api.dto.TradeRequests;
import com.example.api.enums.OrderStatus;
import com.example.api.exception.ValidateFailedException;
import com.example.api.service.OrderService;
import com.example.api.service.OrderTrackingStateMachine;
import com.example.api.service.PaymentService;
import com.example.api.utils.Pagination;
import com.example.api.utils.ResultTemplate;
import com.example.api.validator.OrderValidateGroup;

// 管理端订单管理（/admin/** 只允许管理员访问，见 SecurityConfiguration）
@RestController
@RequestMapping("/admin/order")
public class AdminOrderController {

    private final OrderService orderService;

    private final PaymentService paymentService;

    public AdminOrderController(OrderService orderService, PaymentService paymentService) {
        this.orderService = orderService;
        this.paymentService = paymentService;
    }

    // 订单列表：关键字匹配订单号 / 收货人 / 收货电话，可按状态筛选
    @GetMapping
    public ResultTemplate index(
        @RequestParam(defaultValue = "1") Integer page,
        @RequestParam(defaultValue = "10") Integer pageSize,
        @RequestParam(required = false) String keyword,
        @RequestParam(required = false) OrderStatus status,
        @RequestParam(defaultValue = "false") boolean refundPending
    ) {
        ResultTemplate result = new ResultTemplate();

        // 先计数再分页：页码超出总页数时 Pagination 会收回到最后一页
        Integer total = this.orderService.count(keyword, status, refundPending);
        Pagination pagination = Pagination.paginate(total, pageSize, page);
        List<OrderEntity> orders = this.orderService.fetch(keyword, status, refundPending, pagination);

        result.putPayload("orders", orders);
        result.putPayload("pagination", pagination);
        return result;
    }

    // 订单详情：订单主表 + 商品明细
    @GetMapping("/{id}")
    public ResultTemplate show(@PathVariable Long id) {
        ResultTemplate result = new ResultTemplate();

        Optional<OrderEntity> order = this.orderService.fetchById(id);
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
    public ResultTemplate tracking(@PathVariable Long id) {
        Optional<OrderEntity> order = this.orderService.fetchById(id);
        if (order.isEmpty()) {
            ResultTemplate result = new ResultTemplate();
            result.setStatus(false);
            return result.putPayload("message", "订单不存在");
        }
        return new ResultTemplate().putPayload("tracking", OrderTrackingStateMachine.project(order.get(), LocalDateTime.now()));
    }

    // 发货：已支付 → 已发货
    @PostMapping("/ship")
    public ResultTemplate ship(
        @RequestBody @Validated({ OrderValidateGroup.UpdateStatus.class }) OrderEntity fields,
        BindingResult bindingResult
    ) {
        ResultTemplate result = new ResultTemplate();

        if (bindingResult.hasErrors()) {
            throw new ValidateFailedException("缺少订单 ID");
        }

        if (!this.orderService.ship(fields.getId())) {
            result.setStatus(false);
            result.putPayload("message", "只有已支付且未申请退款的订单才能发货，请刷新后重试");
            return result;
        }

        result.putPayload("message", "已发货");
        return result;
    }

    // 取消：待支付 → 已取消（已支付的订单走下面的退款）
    @PostMapping("/cancel")
    public ResultTemplate cancel(
        @RequestBody @Validated({ OrderValidateGroup.UpdateStatus.class }) OrderEntity fields,
        BindingResult bindingResult
    ) {
        ResultTemplate result = new ResultTemplate();

        if (bindingResult.hasErrors()) {
            throw new ValidateFailedException("缺少订单 ID");
        }

        if (!this.orderService.cancel(fields.getId())) {
            result.setStatus(false);
            result.putPayload("message", "只有待支付的订单才能取消，请刷新后重试");
            return result;
        }

        result.putPayload("message", "订单已取消");
        return result;
    }

    // 同意用户退款申请：第三方确认退款成功后回补库存、扣回销量，保留原申请时间。
    @PostMapping("/refund")
    public ResultTemplate refund(
        @RequestBody @Validated TradeRequests.RefundAction fields,
        BindingResult bindingResult
    ) {
        ResultTemplate result = new ResultTemplate();

        if (bindingResult.hasErrors()) {
            throw new ValidateFailedException("缺少订单 ID");
        }

        if (!this.paymentService.refund(fields.id(), fields.refundRequestId())) {
            result.setStatus(false);
            result.putPayload("message", "只有待审核的退款申请才能同意，请刷新后重试");
            return result;
        }

        result.putPayload("message", "已同意退款，款项已原路退回");
        return result;
    }

    @PostMapping("/refund/reject")
    public ResultTemplate rejectRefund(
        @RequestBody @Validated TradeRequests.RefundReject fields,
        BindingResult bindingResult
    ) {
        if (bindingResult.hasErrors()) throw new ValidateFailedException("请提供有效的退款申请并填写 1～200 字的驳回理由");
        return new ResultTemplate()
            .putPayload("order", this.orderService.rejectRefund(fields.id(), fields.refundRequestId(), fields.reason()))
            .putPayload("message", "退款申请已驳回");
    }

}
