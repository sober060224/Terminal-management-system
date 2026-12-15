package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.dto.PortViews;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.ShipRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 模块二·港口空闲船只（docs/api.md §8.7）。
 *
 * <p>为「安排班次」提供只读的调度参考：按航线起止港与班次时间推导每艘船当前在哪、
 * 什么时候有空，不新增表结构、不写任何业务数据，也不改变现有排班校验。
 *
 * <p>位置推导口径（都只看未取消、未删除的班次）：
 * <ol>
 *   <li>若当前时间落在某班次 {@code [depart, arrive)} 内 → 在途，港口为 null；</li>
 *   <li>否则看最近一次已到达（{@code arrive <= now}）的班次 → 在该航线到达港；</li>
 *   <li>否则看最早一次尚未发船（{@code depart > now}）的班次 → 在该航线出发港；</li>
 *   <li>没有任何有效班次 → 回退到船舶的定位港 {@code ship.homePort}；定位港也为空才未定位。</li>
 * </ol>
 *
 * <p>是否空闲：船舶状态必须为「正常」；若传了排班时段，
 * 该船在该时段内不能有任何未删除班次（与新增/批量排班的 {@code existsOverlapping} 同口径）。
 */
@Service
public class ShipAvailabilityService {

    static final String LOCATION_AT_PORT = "AT_PORT";
    static final String LOCATION_IN_TRANSIT = "IN_TRANSIT";
    static final String LOCATION_UNLOCATED = "UNLOCATED";

    private final ShipRepository shipRepository;
    private final RouteRepository routeRepository;
    private final ScheduleRepository scheduleRepository;
    private final Clock clock;

    public ShipAvailabilityService(ShipRepository shipRepository,
                                   RouteRepository routeRepository,
                                   ScheduleRepository scheduleRepository,
                                   Clock clock) {
        this.shipRepository = shipRepository;
        this.routeRepository = routeRepository;
        this.scheduleRepository = scheduleRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PortViews.PortIdleShipsView idleShips(String port, LocalDateTime departTime, LocalDateTime arriveTime) {
        boolean hasFrom = departTime != null;
        boolean hasTo = arriveTime != null;
        if (hasFrom != hasTo) {
            throw new BizException("发船时间与到达时间必须同时提供", HttpStatus.BAD_REQUEST,
                    ErrorCodes.VALIDATION_ERROR);
        }
        if (hasFrom && !arriveTime.isAfter(departTime)) {
            throw new BizException("到达时间必须晚于发船时间", HttpStatus.BAD_REQUEST,
                    ErrorCodes.VALIDATION_ERROR);
        }

        LocalDateTime now = LocalDateTime.now(clock);
        List<Route> routes = routeRepository.findAll();
        Map<Long, Route> routeById = new LinkedHashMap<>();
        Set<String> portNames = new LinkedHashSet<>();
        for (Route route : routes) {
            routeById.put(route.getId(), route);
            addPort(portNames, route.getStartPort());
            addPort(portNames, route.getEndPort());
        }

        List<Ship> ships = shipRepository.findAll();
        List<Long> shipIds = ships.stream().map(Ship::getId).toList();
        Map<Long, List<Schedule>> schedulesByShip = new HashMap<>();
        if (!shipIds.isEmpty()) {
            for (Schedule schedule : scheduleRepository.findByShipIdInOrderByDepartTimeAsc(shipIds)) {
                schedulesByShip.computeIfAbsent(schedule.getShipId(), key -> new ArrayList<>()).add(schedule);
            }
        }

        Map<String, List<PortViews.ShipLocation>> idleByPort = new LinkedHashMap<>();
        Map<String, List<PortViews.ShipLocation>> busyByPort = new LinkedHashMap<>();
        List<PortViews.ShipLocation> inTransit = new ArrayList<>();
        List<PortViews.ShipLocation> unlocated = new ArrayList<>();
        String portFilter = port == null || port.isBlank() ? null : port.trim();

        for (Ship ship : ships) {
            List<Schedule> all = schedulesByShip.getOrDefault(ship.getId(), List.of());
            List<Schedule> effective = all.stream()
                    .filter(schedule -> !"已取消".equals(schedule.getStatus()))
                    .toList();

            Schedule active = effective.stream()
                    .filter(s -> !s.getDepartTime().isAfter(now) && s.getArriveTime().isAfter(now))
                    .max(Comparator.comparing(Schedule::getDepartTime))
                    .orElse(null);
            if (active != null) {
                Route route = routeById.get(active.getRouteId());
                inTransit.add(toLocation(ship, LOCATION_IN_TRANSIT, null, false, "在途",
                        active, route, progressPercent(active, now)));
                continue;
            }

            Schedule lastArrived = effective.stream()
                    .filter(s -> !s.getArriveTime().isAfter(now))
                    .max(Comparator.comparing(Schedule::getArriveTime))
                    .orElse(null);
            Schedule nextDeparture = effective.stream()
                    .filter(s -> s.getDepartTime().isAfter(now))
                    .min(Comparator.comparing(Schedule::getDepartTime))
                    .orElse(null);

            String currentPort;
            Route locationRoute;
            Schedule ref;
            if (lastArrived != null) {
                locationRoute = routeById.get(lastArrived.getRouteId());
                currentPort = locationRoute == null ? null : locationRoute.getEndPort();
                ref = lastArrived;
            } else if (nextDeparture != null) {
                locationRoute = routeById.get(nextDeparture.getRouteId());
                currentPort = locationRoute == null ? null : locationRoute.getStartPort();
                ref = nextDeparture;
            } else {
                locationRoute = null;
                currentPort = null;
                ref = null;
            }
            if (currentPort == null && ship.getHomePort() != null && !ship.getHomePort().isBlank()) {
                // 新建船舶时填写的定位港：没有班次可推导时作为初始位置
                currentPort = ship.getHomePort().trim();
            }

            boolean statusOk = "正常".equals(ship.getStatus());
            boolean windowConflict = hasFrom && hasOverlap(all, departTime, arriveTime);
            boolean idle = statusOk && !windowConflict;

            if (currentPort == null) {
                String reason = busyReason(statusOk, windowConflict);
                unlocated.add(toLocation(ship, LOCATION_UNLOCATED, null, idle, reason,
                        ref, locationRoute, null));
                continue;
            }

            addPort(portNames, currentPort);
            String reason = busyReason(statusOk, windowConflict);
            PortViews.ShipLocation location = toLocation(ship, LOCATION_AT_PORT, currentPort, idle, reason,
                    ref, locationRoute, null);
            if (idle) {
                idleByPort.computeIfAbsent(currentPort, key -> new ArrayList<>()).add(location);
            } else {
                busyByPort.computeIfAbsent(currentPort, key -> new ArrayList<>()).add(location);
            }
        }

        List<PortViews.PortGroup> groups = new ArrayList<>();
        for (String name : portNames) {
            if (portFilter != null && !portFilter.equals(name)) {
                continue;
            }
            List<PortViews.ShipLocation> idle = idleByPort.getOrDefault(name, List.of());
            List<PortViews.ShipLocation> busy = busyByPort.getOrDefault(name, List.of());
            groups.add(new PortViews.PortGroup(name, idle.size(), idle, busy));
        }

        List<PortViews.RouteInfo> routeInfos = routes.stream()
                .map(r -> new PortViews.RouteInfo(r.getId(), r.getRouteName(), r.getStartPort(),
                        r.getEndPort(), r.getDurationMin(), r.getStatus()))
                .toList();

        return new PortViews.PortIdleShipsView(now, departTime, arriveTime, groups,
                inTransit, unlocated, routeInfos);
    }

    private static void addPort(Set<String> ports, String port) {
        if (port != null && !port.isBlank()) {
            ports.add(port);
        }
    }

    private static boolean hasOverlap(List<Schedule> schedules,
                                      LocalDateTime from, LocalDateTime to) {
        return schedules.stream().anyMatch(s ->
                s.getDepartTime().isBefore(to) && s.getArriveTime().isAfter(from));
    }

    private static String busyReason(boolean statusOk, boolean windowConflict) {
        if (!statusOk) {
            return "船舶状态不是正常";
        }
        if (windowConflict) {
            return "该时段已有班次";
        }
        return null;
    }

    private static int progressPercent(Schedule schedule, LocalDateTime now) {
        long total = Duration.between(schedule.getDepartTime(), schedule.getArriveTime()).toSeconds();
        if (total <= 0) {
            return 0;
        }
        long elapsed = Duration.between(schedule.getDepartTime(), now).toSeconds();
        long pct = Math.round(elapsed * 100.0 / total);
        return (int) Math.max(0, Math.min(100, pct));
    }

    private static PortViews.ShipLocation toLocation(Ship ship, String type, String port,
                                                     boolean idle, String busyReason,
                                                     Schedule schedule, Route route,
                                                     Integer progress) {
        Long routeId = route != null ? route.getId() : (schedule != null ? schedule.getRouteId() : null);
        return new PortViews.ShipLocation(
                ship.getId(),
                ship.getShipName(),
                ship.getShipType(),
                ship.getTotalSeats(),
                ship.getStatus(),
                type,
                port,
                idle,
                busyReason,
                routeId,
                route == null ? null : route.getRouteName(),
                route == null ? null : route.getStartPort(),
                route == null ? null : route.getEndPort(),
                schedule == null ? null : schedule.getDepartTime(),
                schedule == null ? null : schedule.getArriveTime(),
                progress
        );
    }
}
