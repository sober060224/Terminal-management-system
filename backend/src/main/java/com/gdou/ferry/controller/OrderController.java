package com.gdou.ferry.controller;

import com.gdou.ferry.common.LoginUser;
import com.gdou.ferry.common.Result;
import com.gdou.ferry.dto.OrderDetailView;
import com.gdou.ferry.dto.OrderForms;
import com.gdou.ferry.dto.OrderRowView;
import com.gdou.ferry.dto.OrderView;
import com.gdou.ferry.dto.PageQuery;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.service.OrderQueryService;
import com.gdou.ferry.service.OrderService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 乘客侧订单：我的订单、自购下单、支付、取消。
 */
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;
    private final OrderQueryService orderQueryService;

    public OrderController(OrderService orderService, OrderQueryService orderQueryService) {
        this.orderService = orderService;
        this.orderQueryService = orderQueryService;
    }

    /** 我的订单：一单一个嵌套表格，必须分页，否则 300 单前端要渲染几十秒。 */
    @GetMapping("/mine")
    public Result<PageView<OrderRowView>> mine(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @AuthenticationPrincipal LoginUser loginUser) {
        return Result.ok(orderQueryService.myOrders(loginUser.getId(), status, new PageQuery(page, size)));
    }

    /** 订单详情，三端共用；乘客只能看自己的，售票员/管理员可看任意订单。 */
    @GetMapping("/{id}")
    public Result<OrderDetailView> detail(@PathVariable Long id,
                                          @AuthenticationPrincipal LoginUser loginUser) {
        return Result.ok(orderQueryService.detail(id, loginUser));
    }

    /** 乘客自购：passengerId 取登录人，sellerId 留空。 */
    @PostMapping
    public Result<OrderView> create(@Valid @RequestBody OrderForms.CreateOrderRequest form,
                                    @AuthenticationPrincipal LoginUser loginUser) {
        var order = orderService.createOrder(form.scheduleId(), loginUser.getId(), null, form.seats());
        return Result.ok("下单成功", orderView(order));
    }

    @PostMapping("/{id}/pay")
    public Result<OrderView> pay(@PathVariable Long id,
                                 @AuthenticationPrincipal LoginUser loginUser) {
        return Result.ok("支付成功", orderView(orderService.payOrder(id, loginUser)));
    }

    @PostMapping("/{id}/cancel")
    public Result<OrderView> cancel(@PathVariable Long id,
                                    @AuthenticationPrincipal LoginUser loginUser) {
        return Result.ok("订单已取消", orderView(orderService.cancelOrder(id, loginUser)));
    }

    private OrderView orderView(com.gdou.ferry.entity.Orders order) {
        return OrderView.of(order);
    }
}
