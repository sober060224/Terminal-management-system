package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.common.PageQuery;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.dto.RouteFareForm;
import com.gdou.ferry.dto.RouteFareView;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.RouteFare;
import com.gdou.ferry.repository.RouteFareRepository;
import com.gdou.ferry.repository.RouteRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 模块二·航线票价标准：基础价 + 航程附加费。
 *
 * <p>标准价只作为新增 / 批量排班时的默认票价建议；最终票价仍由管理员确认并保存在
 * {@code schedule.price}，订单、退票、改签、统计都不读这张表。
 */
@Service
public class RouteFareService {

    /** 与 schedule.price DECIMAL(10,2)（最多 8 位整数、2 位小数）对齐，防止标准价带入排班必败。 */
    static final BigDecimal MAX_STANDARD_PRICE = new BigDecimal("99999999.99");

    private final RouteRepository routeRepository;
    private final RouteFareRepository routeFareRepository;
    private final ConfigLock configLock;

    public RouteFareService(RouteRepository routeRepository,
                            RouteFareRepository routeFareRepository,
                            ConfigLock configLock) {
        this.routeRepository = routeRepository;
        this.routeFareRepository = routeFareRepository;
        this.configLock = configLock;
    }

    /**
     * 未删除航线的分页列表，附带票价标准；未定价的航线价格字段为 null。
     */
    @Transactional(readOnly = true)
    public PageView<RouteFareView> search(String port, Integer page, Integer size) {
        Page<Route> routes = routeRepository.searchByPort(
                blankToNull(port),
                PageQuery.toPageable(page, size, Sort.by(Sort.Direction.ASC, "id")));
        List<Long> routeIds = routes.getContent().stream().map(Route::getId).toList();
        Map<Long, RouteFare> fareByRoute = new HashMap<>();
        if (!routeIds.isEmpty()) {
            for (RouteFare fare : routeFareRepository.findByRouteIdIn(routeIds)) {
                fareByRoute.put(fare.getRouteId(), fare);
            }
        }
        List<RouteFareView> items = routes.getContent().stream()
                .map(route -> fareByRoute.containsKey(route.getId())
                        ? RouteFareView.of(route, fareByRoute.get(route.getId()))
                        : RouteFareView.unpriced(route))
                .toList();
        return new PageView<>(routes.getTotalElements(), routes.getNumber() + 1, routes.getSize(), items);
    }

    /**
     * 查某条航线的票价标准；航线未定价返回 null，航线不存在 404。
     */
    @Transactional(readOnly = true)
    public RouteFareView lookup(Long routeId) {
        Route route = routeRepository.findById(routeId)
                .orElseThrow(() -> new BizException("航线不存在", HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND));
        return routeFareRepository.findByRouteId(routeId)
                .map(fare -> RouteFareView.of(route, fare))
                .orElse(null);
    }

    /**
     * 新增或修改某条航线的票价标准（按航线 upsert）。
     * 锁航线行既保证航线存在，也与删除航线/改航程时长串行。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RouteFareView upsert(Long routeId, RouteFareForm form) {
        validate(form);
        Route route = configLock.lockRoute(routeId);
        RouteFare fare = routeFareRepository.findByRouteId(routeId).orElseGet(() -> {
            RouteFare created = new RouteFare();
            created.setRouteId(routeId);
            return created;
        });
        fare.setBasePrice(form.basePrice().setScale(2, RoundingMode.HALF_UP));
        fare.setExtraFee(form.extraFee().setScale(2, RoundingMode.HALF_UP));
        RouteFare saved = routeFareRepository.save(fare);
        return RouteFareView.of(route, saved);
    }

    /**
     * 清除某条航线的票价标准（逻辑删除）。只影响后续排班的默认价，已有班次不受影响。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Long routeId) {
        configLock.lockRoute(routeId);
        RouteFare fare = routeFareRepository.findByRouteId(routeId)
                .orElseThrow(() -> new BizException("该航线尚未设置票价标准",
                        HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND));
        fare.setDeleted(fare.getId());
        routeFareRepository.save(fare);
    }

    private static void validate(RouteFareForm form) {
        if (form == null || form.basePrice() == null || form.basePrice().signum() <= 0) {
            throw new BizException("基础票价必须大于 0", HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
        }
        if (form.extraFee() == null || form.extraFee().signum() < 0) {
            throw new BizException("航程附加费不能为负数", HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
        }
        if (form.basePrice().add(form.extraFee()).compareTo(MAX_STANDARD_PRICE) > 0) {
            throw new BizException("标准票价（基础票价 + 航程附加费）不能超过 99999999.99",
                    HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
        }
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
