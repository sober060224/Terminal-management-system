package com.gdou.ferry.controller;

import com.gdou.ferry.common.Result;
import com.gdou.ferry.dto.PortViews;
import com.gdou.ferry.service.ShipAvailabilityService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 乘客与售票员实时航线态势图接口（docs/api.md §8.7.2 / §8.7.3）。
 *
 * <p>权限由 {@code SecurityConfig} 统一兜底：
 * <ul>
 *   <li>{@code /api/ports/map}：任何已登录用户（PASSENGER / SELLER / ADMIN）；</li>
 *   <li>{@code /api/seller/ports/map}：仅 SELLER / ADMIN，乘客访问返回 403。</li>
 * </ul>
 */
@RestController
public class PortMapController {

    private final ShipAvailabilityService shipAvailabilityService;

    public PortMapController(ShipAvailabilityService shipAvailabilityService) {
        this.shipAvailabilityService = shipAvailabilityService;
    }

    @GetMapping("/api/ports/map")
    public Result<PortViews.LiveMapView> passengerMap(@RequestParam(required = false) String port) {
        return Result.ok(shipAvailabilityService.liveMapForPassenger(port));
    }

    @GetMapping("/api/seller/ports/map")
    public Result<PortViews.LiveMapView> sellerMap(@RequestParam(required = false) String port) {
        return Result.ok(shipAvailabilityService.liveMapForSeller(port));
    }
}
