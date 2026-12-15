package com.gdou.ferry.dto;

import com.gdou.ferry.entity.Orders;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 订单列表一行：订单字段 + 票 + 航线/船舶展示字段（routeId 供前端改签筛同航线班次）。 */
public record OrderRowView(
        Long id,
        Long scheduleId,
        Long passengerId,
        Long sellerId,
        BigDecimal totalAmount,
        String status,
        LocalDateTime payTime,
        LocalDateTime expireAt,
        LocalDateTime createTime,
        List<TicketView> tickets,
        Long routeId,
        String routeName,
        String startPort,
        String endPort,
        String shipName) {

    public static OrderRowView of(Orders order, List<TicketView> tickets, Long routeId) {
        return of(order, tickets, routeId, null, null, null, null);
    }

    public static OrderRowView of(Orders order, List<TicketView> tickets, Long routeId,
                                  String routeName, String startPort, String endPort, String shipName) {
        return new OrderRowView(order.getId(), order.getScheduleId(), order.getPassengerId(),
                order.getSellerId(), order.getTotalAmount(), order.getStatus(), order.getPayTime(),
                order.getExpireAt(), order.getCreateTime(), tickets, routeId,
                routeName, startPort, endPort, shipName);
    }
}
