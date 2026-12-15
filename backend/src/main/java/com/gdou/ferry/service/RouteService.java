package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.common.PageQuery;
import com.gdou.ferry.dto.AdminForms;
import com.gdou.ferry.dto.AdminViews;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.repository.RouteFareRepository;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 模块二·功能1：航线管理。
 *
 * <p>删除与编辑的前置校验（需求 2.3-4、2.2 功能1）：
 * <ul>
 *   <li>该航线有「未完成班次」（待发布 / 售票中）→ 不允许删除；</li>
 *   <li>该航线只有历史班次 → 物理删除会被外键拦，改成提示「改为停运」；</li>
 *   <li>该航线已有班次 → 不允许改航程时长（改了历史班次的到达时间就对不上了）。</li>
 * </ul>
 *
 * <p>并发（PR #8 审阅 P2-3）：编辑与删除都在 {@link ConfigLock#lockRoute} 的行锁内做校验与写入，
 * 与「按该航程建班次」串行；否则两个事务可能都先看到「尚无班次」，
 * 随后分别提交「改航程」与「按旧航程算出的班次」。
 */
@Service
public class RouteService {

    /** 「未完成班次」= 还在卖票或还没发布的班次（docs/archive/PLAN.md §1.1）。 */
    static final List<String> UNFINISHED_STATUSES = List.of("待发布", "售票中");

    private final RouteRepository routeRepository;
    private final RouteFareRepository routeFareRepository;
    private final ScheduleRepository scheduleRepository;
    private final ConfigLock configLock;
    private final ScheduleViewAssembler viewAssembler;

    public RouteService(RouteRepository routeRepository,
                        RouteFareRepository routeFareRepository,
                        ScheduleRepository scheduleRepository,
                        ConfigLock configLock,
                        ScheduleViewAssembler viewAssembler) {
        this.routeRepository = routeRepository;
        this.routeFareRepository = routeFareRepository;
        this.scheduleRepository = scheduleRepository;
        this.configLock = configLock;
        this.viewAssembler = viewAssembler;
    }

    /**
     * 航线分页列表：支持按名称、出发港、到达港模糊搜索。
     */
    @Transactional(readOnly = true)
    public PageView<AdminViews.RouteView> search(String name, String startPort, String endPort,
                                                 Integer page, Integer size) {
        Page<Route> result = routeRepository.search(blankToNull(name), blankToNull(startPort), blankToNull(endPort),
                PageQuery.toPageable(page, size));
        return new PageView<>(result.getTotalElements(), result.getNumber() + 1, result.getSize(),
                result.getContent().stream().map(AdminViews.RouteView::from).toList());
    }

    /**
     * 航线详情：含该航线下的全部班次。
     *
     * <p>班次行必须走 {@link ScheduleViewAssembler}，否则船名 / 已售 / 余票会是
     * 硬编码的空值（PR #8 审阅 P2-5）。
     */
    @Transactional(readOnly = true)
    public AdminViews.RouteDetailView detail(Long id) {
        Route route = load(id);
        return AdminViews.RouteDetailView.from(route,
                viewAssembler.toRows(scheduleRepository.findByRouteIdOrderByDepartTimeAsc(id)));
    }

    /**
     * 新增航线。
     */
    @Transactional
    public Route create(AdminForms.RouteForm form) {
        if (routeRepository.existsByRouteName(form.routeName().trim())) {
            throw new BizException("航线名称已存在", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        Route route = new Route();
        apply(route, form);
        return routeRepository.save(route);
    }

    /**
     * 编辑航线。已有班次时不允许改航程时长。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Route update(Long id, AdminForms.RouteForm form) {
        Route route = configLock.lockRoute(id);
        String newName = form.routeName().trim();
        if (!newName.equals(route.getRouteName())
                && routeRepository.existsByRouteNameAndIdNot(newName, id)) {
            throw new BizException("航线名称已存在", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        if (form.durationMin() != null
                && !form.durationMin().equals(route.getDurationMin())
                && scheduleRepository.existsByRouteId(id)) {
            throw new BizException("该航线已有班次，不能修改航程时长", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        apply(route, form);
        return routeRepository.save(route);
    }

    /**
     * 删除航线：先校验前置条件，再做**逻辑删除**。
     *
     * <p>需求 2.2 功能1 要求「不允许直接物理删除」，所以这里不调用 {@code delete()}，
     * 而是把 {@code deleted} 写成该行 id：记录仍然留在库里（历史班次、审计可追溯），
     * 但 {@code @SQLRestriction("deleted = 0")} 会让列表、详情、以及按航线的班次查询
     * 全部看不到它（PR #11 审阅 P1-1）。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Long id) {
        Route route = configLock.lockRoute(id);
        if (scheduleRepository.countByRouteIdAndStatusIn(id, UNFINISHED_STATUSES) > 0) {
            throw new BizException("该航线还有未完成班次，不能删除", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        if (scheduleRepository.existsByRouteId(id)) {
            throw new BizException("该航线已有历史班次，请改为停运", HttpStatus.CONFLICT, ErrorCodes.CONFLICT);
        }
        route.setDeleted(route.getId());
        routeRepository.save(route);
        routeFareRepository.findByRouteId(id).ifPresent(fare -> {
            fare.setDeleted(fare.getId());
            routeFareRepository.save(fare);
        });
    }

    private Route load(Long id) {
        return routeRepository.findById(id)
                .orElseThrow(() -> new BizException("航线不存在", HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND));
    }

    private void apply(Route route, AdminForms.RouteForm form) {
        route.setRouteName(form.routeName().trim());
        route.setStartPort(form.startPort().trim());
        route.setEndPort(form.endPort().trim());
        if (form.durationMin() != null) {
            route.setDurationMin(form.durationMin());
        }
        route.setDescription(blankToNull(form.description()));
        if (form.status() != null && !form.status().isBlank()) {
            route.setStatus(form.status());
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
