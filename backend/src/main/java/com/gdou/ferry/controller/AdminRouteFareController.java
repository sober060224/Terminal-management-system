package com.gdou.ferry.controller;

import com.gdou.ferry.common.Result;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.dto.RouteFareForm;
import com.gdou.ferry.dto.RouteFareView;
import com.gdou.ferry.service.RouteFareService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 模块二：航线票价标准（管理员专属，docs/api.md §8.8）。
 *
 * <p>权限由 {@code SecurityConfig} 的 {@code /api/admin/** -> hasRole("ADMIN")} 兜住。
 */
@RestController
@RequestMapping("/api/admin/route-fares")
public class AdminRouteFareController {

    private final RouteFareService routeFareService;

    public AdminRouteFareController(RouteFareService routeFareService) {
        this.routeFareService = routeFareService;
    }

    @GetMapping
    public Result<PageView<RouteFareView>> list(
            @RequestParam(required = false) String port,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return Result.ok(routeFareService.search(port, page, size));
    }

    /** 未定价的航线返回 200 + data:null（不是 404，404 只表示航线不存在）。 */
    @GetMapping("/{routeId}")
    public Result<RouteFareView> lookup(@PathVariable Long routeId) {
        return Result.ok(routeFareService.lookup(routeId));
    }

    @PutMapping("/{routeId}")
    public Result<RouteFareView> upsert(@PathVariable Long routeId,
                                        @Valid @RequestBody RouteFareForm form) {
        return Result.ok("保存票价标准成功", routeFareService.upsert(routeId, form));
    }

    @DeleteMapping("/{routeId}")
    public Result<Void> delete(@PathVariable Long routeId) {
        routeFareService.delete(routeId);
        return Result.ok("清除票价标准成功", null);
    }
}
