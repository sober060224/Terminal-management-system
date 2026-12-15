package com.gdou.ferry.dto;

import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.RouteFare;

import java.math.BigDecimal;

/**
 * 航线票价标准视图：未定价的航线也会出现在列表里（价格字段为 null，priced=false）。
 */
public record RouteFareView(
        Long routeId,
        String routeName,
        String startPort,
        String endPort,
        Integer durationMin,
        BigDecimal basePrice,
        BigDecimal extraFee,
        BigDecimal standardPrice,
        boolean priced
) {

    public static RouteFareView unpriced(Route route) {
        return new RouteFareView(route.getId(), route.getRouteName(), route.getStartPort(),
                route.getEndPort(), route.getDurationMin(), null, null, null, false);
    }

    public static RouteFareView of(Route route, RouteFare fare) {
        return new RouteFareView(route.getId(), route.getRouteName(), route.getStartPort(),
                route.getEndPort(), route.getDurationMin(),
                fare.getBasePrice(), fare.getExtraFee(), fare.standardPrice(), true);
    }
}
