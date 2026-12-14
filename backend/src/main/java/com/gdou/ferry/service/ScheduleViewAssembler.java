package com.gdou.ferry.service;

import com.gdou.ferry.dto.AdminViews;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Seat;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.SeatRepository;
import com.gdou.ferry.repository.ShipRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 班次视图组装：把 {@link Schedule} 变成管理端要的行视图。
 *
 * <p>管理端班次列表、航线详情里的班次列表共用这一处口径，
 * 免得两处各写一遍余票算法（余票 = 总座位 − 已售 − 未过期锁定，与 api.md §8.4.1 同口径）。
 */
@Component
public class ScheduleViewAssembler {

    private final RouteRepository routeRepository;
    private final ShipRepository shipRepository;
    private final SeatRepository seatRepository;
    private final Clock clock;

    public ScheduleViewAssembler(RouteRepository routeRepository,
                                 ShipRepository shipRepository,
                                 SeatRepository seatRepository,
                                 Clock clock) {
        this.routeRepository = routeRepository;
        this.shipRepository = shipRepository;
        this.seatRepository = seatRepository;
        this.clock = clock;
    }

    /**
     * 组装单个班次的行视图。
     */
    @Transactional(readOnly = true)
    public AdminViews.AdminScheduleRowView toRow(Schedule schedule) {
        return toRows(List.of(schedule)).get(0);
    }

    /**
     * 组装一批班次的行视图。
     */
    @Transactional(readOnly = true)
    public List<AdminViews.AdminScheduleRowView> toRows(List<Schedule> schedules) {
        if (schedules.isEmpty()) {
            return List.of();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Set<Long> routeIds = new LinkedHashSet<>();
        Set<Long> shipIds = new LinkedHashSet<>();
        Set<Long> scheduleIds = new LinkedHashSet<>();
        for (Schedule schedule : schedules) {
            routeIds.add(schedule.getRouteId());
            shipIds.add(schedule.getShipId());
            scheduleIds.add(schedule.getId());
        }
        Map<Long, Route> routesById = routeRepository.findAllById(routeIds).stream()
                .collect(Collectors.toMap(Route::getId, Function.identity()));
        Map<Long, Ship> shipsById = shipRepository.findAllById(shipIds).stream()
                .collect(Collectors.toMap(Ship::getId, Function.identity()));
        Map<Long, SeatRepository.SeatCountSummary> countsByScheduleId = seatRepository
                .summarizeByScheduleIds(scheduleIds, now).stream()
                .collect(Collectors.toMap(SeatRepository.SeatCountSummary::getScheduleId, Function.identity()));

        return schedules.stream().map(schedule -> {
            Route route = routesById.get(schedule.getRouteId());
            Ship ship = shipsById.get(schedule.getShipId());
            SeatRepository.SeatCountSummary summary = countsByScheduleId.get(schedule.getId());
            long sold = summary == null ? 0L : summary.getSoldCount();
            long taken = summary == null ? 0L : summary.getUnavailableCount();
            return AdminViews.AdminScheduleRowView.of(
                    schedule,
                    route == null ? null : route.getRouteName(),
                    route == null ? null : route.getStartPort(),
                    route == null ? null : route.getEndPort(),
                    ship == null ? null : ship.getShipName(),
                    sold,
                    taken
            );
        }).toList();
    }

    /**
     * 班次详情用的座位列表（结构与 api.md §7.2 的座位图一致）。
     */
    @Transactional(readOnly = true)
    public List<AdminViews.AdminScheduleDetailView.SeatState> seatStates(Long scheduleId) {
        LocalDateTime now = LocalDateTime.now(clock);
        return seatRepository.findByScheduleIdOrderByIdAsc(scheduleId).stream()
                .map((Seat seat) -> new AdminViews.AdminScheduleDetailView.SeatState(
                        seat.getId(), seat.getSeatNo(), seat.stateAt(now)))
                .toList();
    }
}
