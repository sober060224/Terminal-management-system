package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.dto.PortViews;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.SeatRepository;
import com.gdou.ferry.repository.ShipRepository;
import com.gdou.ferry.repository.TicketRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 模块二·港口空闲船只与三端实时航线态势图（docs/api.md §8.7）。
 *
 * <p>位置推导口径（均只看未取消、未删除的班次）：
 * <ol>
 *   <li>若当前时间落在某班次 {@code [depart, arrive)} 内 → 在途，港口为 null；</li>
 *   <li>否则看最近一次已到达（{@code arrive <= now}）的班次 → 在该航线到达港；</li>
 *   <li>否则看最早一次尚未发船（{@code depart > now}）的班次 → 在该航线出发港；</li>
 *   <li>没有任何有效班次 → 回退到船舶的定位港 {@code ship.homePort}；定位港也为空才未定位。</li>
 * </ol>
 *
 * <p>管理端 {@link #idleShips} 保留全量调度与排班时段冲突预测；
 * 售票员端 {@link #liveMapForSeller} 与乘客端 {@link #liveMapForPassenger} 按角色做严格数据隔离。
 */
@Service
public class ShipAvailabilityService {

    static final String LOCATION_AT_PORT = "AT_PORT";
    static final String LOCATION_IN_TRANSIT = "IN_TRANSIT";
    static final String LOCATION_UNLOCATED = "UNLOCATED";

    static final String SCOPE_PASSENGER = "PASSENGER";
    static final String SCOPE_SELLER = "SELLER";

    private static final int MAX_UPCOMING_PER_PORT = 5;

    private final ShipRepository shipRepository;
    private final RouteRepository routeRepository;
    private final ScheduleRepository scheduleRepository;
    private final SeatRepository seatRepository;
    private final TicketRepository ticketRepository;
    private final Clock clock;

    public ShipAvailabilityService(ShipRepository shipRepository,
                                   RouteRepository routeRepository,
                                   ScheduleRepository scheduleRepository,
                                   SeatRepository seatRepository,
                                   TicketRepository ticketRepository,
                                   Clock clock) {
        this.shipRepository = shipRepository;
        this.routeRepository = routeRepository;
        this.scheduleRepository = scheduleRepository;
        this.seatRepository = seatRepository;
        this.ticketRepository = ticketRepository;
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

        LocalDateTime now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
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
        Map<Long, Schedule> activeByShip = new HashMap<>();
        Map<Long, Schedule> lastArrivedByShip = new HashMap<>();
        Map<Long, Schedule> nextDepartureByShip = new HashMap<>();
        Set<Long> overlappingShips = new HashSet<>();

        if (!shipIds.isEmpty()) {
            for (Schedule schedule : scheduleRepository.findActiveAt(shipIds, now)) {
                activeByShip.merge(schedule.getShipId(), schedule,
                        (a, b) -> b.getDepartTime().isAfter(a.getDepartTime()) ? b : a);
            }
            for (Schedule schedule : scheduleRepository.findLatestArrivedBefore(shipIds, now)) {
                lastArrivedByShip.merge(schedule.getShipId(), schedule,
                        (a, b) -> b.getArriveTime().isAfter(a.getArriveTime()) ? b : a);
            }
            for (Schedule schedule : scheduleRepository.findEarliestUpcomingAfter(shipIds, now)) {
                nextDepartureByShip.merge(schedule.getShipId(), schedule,
                        (a, b) -> b.getDepartTime().isBefore(a.getDepartTime()) ? b : a);
            }
            if (hasFrom) {
                overlappingShips.addAll(scheduleRepository.findShipIdsOverlapping(shipIds, departTime, arriveTime));
            }
        }

        Map<String, List<PortViews.ShipLocation>> idleByPort = new LinkedHashMap<>();
        Map<String, List<PortViews.ShipLocation>> busyByPort = new LinkedHashMap<>();
        List<PortViews.ShipLocation> inTransit = new ArrayList<>();
        List<PortViews.ShipLocation> unlocated = new ArrayList<>();
        String portFilter = normalizePort(port);

        for (Ship ship : ships) {
            Schedule active = activeByShip.get(ship.getId());
            if (active != null) {
                Route route = routeById.get(active.getRouteId());
                inTransit.add(toLocation(ship, LOCATION_IN_TRANSIT, null, false, "在途",
                        active, route, progressPercent(active, now)));
                continue;
            }

            Schedule lastArrived = lastArrivedByShip.get(ship.getId());
            Schedule nextDeparture = nextDepartureByShip.get(ship.getId());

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
            boolean windowConflict = hasFrom && overlappingShips.contains(ship.getId());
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

    /** 乘客视角实时航线地图（仅公开运营态，不返回内部统计与停运/维修信息）。 */
    @Transactional(readOnly = true)
    public PortViews.LiveMapView liveMapForPassenger(String port) {
        return buildLiveMap(port, false);
    }

    /** 售票员视角实时航线态势图（含在途/近期班次已售、余票与已检统计，不含管理排班冲突与草稿）。 */
    @Transactional(readOnly = true)
    public PortViews.LiveMapView liveMapForSeller(String port) {
        return buildLiveMap(port, true);
    }

    private PortViews.LiveMapView buildLiveMap(String port, boolean includeStaffMetrics) {
        LocalDateTime now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
        String portFilter = normalizePort(port);

        List<Route> activeRoutes = routeRepository.findAll().stream()
                .filter(r -> "正常".equals(r.getStatus()))
                .toList();
        Map<Long, Route> routeById = new LinkedHashMap<>();
        Set<String> portNames = new LinkedHashSet<>();
        for (Route route : activeRoutes) {
            routeById.put(route.getId(), route);
            addPort(portNames, route.getStartPort());
            addPort(portNames, route.getEndPort());
        }

        List<Ship> normalShips = shipRepository.findAll().stream()
                .filter(s -> "正常".equals(s.getStatus()))
                .toList();
        Map<Long, Ship> shipById = normalShips.stream()
                .collect(Collectors.toMap(Ship::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        List<Long> shipIds = normalShips.stream().map(Ship::getId).toList();

        Map<Long, Schedule> activeByShip = new HashMap<>();
        Map<Long, Schedule> lastArrivedByShip = new HashMap<>();
        Map<Long, Schedule> nextDepartureByShip = new HashMap<>();
        if (!shipIds.isEmpty()) {
            for (Schedule schedule : scheduleRepository.findActiveAt(shipIds, now)) {
                if ("待发布".equals(schedule.getStatus())) {
                    continue;
                }
                activeByShip.merge(schedule.getShipId(), schedule,
                        (a, b) -> b.getDepartTime().isAfter(a.getDepartTime()) ? b : a);
            }
            for (Schedule schedule : scheduleRepository.findLatestArrivedBefore(shipIds, now)) {
                if ("待发布".equals(schedule.getStatus())) {
                    continue;
                }
                lastArrivedByShip.merge(schedule.getShipId(), schedule,
                        (a, b) -> b.getArriveTime().isAfter(a.getArriveTime()) ? b : a);
            }
            for (Schedule schedule : scheduleRepository.findEarliestUpcomingAfter(shipIds, now)) {
                if ("待发布".equals(schedule.getStatus())) {
                    continue;
                }
                nextDepartureByShip.merge(schedule.getShipId(), schedule,
                        (a, b) -> b.getDepartTime().isBefore(a.getDepartTime()) ? b : a);
            }
        }

        List<Schedule> onSaleUpcoming = scheduleRepository.findOnSaleUpcoming(now).stream()
                .filter(s -> routeById.containsKey(s.getRouteId()) && shipById.containsKey(s.getShipId()))
                .toList();
        Map<Long, Schedule> nextOnSaleByShip = new HashMap<>();
        Map<String, List<Schedule>> upcomingByPort = new LinkedHashMap<>();
        for (Schedule schedule : onSaleUpcoming) {
            nextOnSaleByShip.putIfAbsent(schedule.getShipId(), schedule);
            Route route = routeById.get(schedule.getRouteId());
            if (route != null && route.getStartPort() != null) {
                upcomingByPort.computeIfAbsent(route.getStartPort(), k -> new ArrayList<>()).add(schedule);
            }
        }

        List<Schedule> transitSchedules = new ArrayList<>();
        Map<String, List<PortViews.LiveDockedShip>> dockedByPort = new LinkedHashMap<>();
        for (Ship ship : normalShips) {
            Schedule active = activeByShip.get(ship.getId());
            if (active != null) {
                if (routeById.containsKey(active.getRouteId())) {
                    transitSchedules.add(active);
                }
                // 船只正在停运航线上航行时同样不在港停泊，直接跳过停泊推导
                continue;
            }
            Schedule lastArrived = lastArrivedByShip.get(ship.getId());
            Schedule nextDeparture = nextDepartureByShip.get(ship.getId());
            String currentPort = null;
            if (lastArrived != null) {
                Route route = routeById.get(lastArrived.getRouteId());
                if (route != null) {
                    currentPort = route.getEndPort();
                }
            } else if (nextDeparture != null) {
                Route route = routeById.get(nextDeparture.getRouteId());
                if (route != null) {
                    currentPort = route.getStartPort();
                }
            }
            if (currentPort == null && ship.getHomePort() != null && !ship.getHomePort().isBlank()) {
                currentPort = ship.getHomePort().trim();
            }
            if (currentPort != null) {
                addPort(portNames, currentPort);
                Schedule nextOnSale = nextOnSaleByShip.get(ship.getId());
                Route nextRoute = nextOnSale == null ? null : routeById.get(nextOnSale.getRouteId());
                dockedByPort.computeIfAbsent(currentPort, k -> new ArrayList<>())
                        .add(new PortViews.LiveDockedShip(
                                ship.getId(),
                                ship.getShipName(),
                                ship.getShipType(),
                                ship.getTotalSeats(),
                                nextOnSale == null ? null : nextOnSale.getId(),
                                nextRoute == null ? null : nextRoute.getRouteName(),
                                nextOnSale == null ? null : nextOnSale.getDepartTime()));
            }
        }

        // 汇总需要统计座位数与检票数的班次 ID（批量查询，避免 N+1）
        Set<Long> statScheduleIds = new LinkedHashSet<>();
        if (includeStaffMetrics) {
            for (Schedule s : transitSchedules) {
                statScheduleIds.add(s.getId());
            }
        }
        Map<String, List<Schedule>> limitedUpcomingByPort = new LinkedHashMap<>();
        for (String name : portNames) {
            if (portFilter != null && !portFilter.equals(name)) {
                continue;
            }
            List<Schedule> portUpcoming = upcomingByPort.getOrDefault(name, List.of());
            List<Schedule> capped = portUpcoming.size() > MAX_UPCOMING_PER_PORT
                    ? portUpcoming.subList(0, MAX_UPCOMING_PER_PORT)
                    : portUpcoming;
            limitedUpcomingByPort.put(name, capped);
            for (Schedule s : capped) {
                statScheduleIds.add(s.getId());
            }
        }

        Map<Long, SeatRepository.SeatCountSummary> seatStats = new HashMap<>();
        Map<Long, Long> checkedInStats = new HashMap<>();
        if (!statScheduleIds.isEmpty()) {
            for (SeatRepository.SeatCountSummary summary : seatRepository.summarizeByScheduleIds(statScheduleIds, now)) {
                seatStats.put(summary.getScheduleId(), summary);
            }
            if (includeStaffMetrics) {
                for (TicketRepository.ScheduleCount count : ticketRepository.countCheckedInByScheduleIds(statScheduleIds)) {
                    checkedInStats.put(count.getScheduleId(), count.getTotal());
                }
            }
        }

        List<PortViews.LiveTransitShip> inTransit = transitSchedules.stream()
                .sorted(Comparator.comparing(Schedule::getDepartTime).thenComparing(Schedule::getId))
                .map(schedule -> {
                    Ship ship = shipById.get(schedule.getShipId());
                    Route route = routeById.get(schedule.getRouteId());
                    Long sold = null;
                    Long remaining = null;
                    Long checkedIn = null;
                    if (includeStaffMetrics) {
                        SeatRepository.SeatCountSummary seatSummary = seatStats.get(schedule.getId());
                        long soldCnt = seatSummary == null ? 0L : seatSummary.getSoldCount();
                        long takenCnt = seatSummary == null ? 0L : seatSummary.getUnavailableCount();
                        sold = soldCnt;
                        remaining = Math.max(0L, schedule.getTotalSeats() - takenCnt);
                        checkedIn = checkedInStats.getOrDefault(schedule.getId(), 0L);
                    }
                    return new PortViews.LiveTransitShip(
                            schedule.getId(),
                            ship.getId(),
                            ship.getShipName(),
                            ship.getShipType(),
                            ship.getTotalSeats(),
                            route.getId(),
                            route.getRouteName(),
                            route.getStartPort(),
                            route.getEndPort(),
                            schedule.getDepartTime(),
                            schedule.getArriveTime(),
                            progressPercent(schedule, now),
                            schedule.getStatus(),
                            sold,
                            remaining,
                            checkedIn);
                })
                .toList();

        List<PortViews.LivePortGroup> groups = new ArrayList<>();
        for (String name : portNames) {
            if (portFilter != null && !portFilter.equals(name)) {
                continue;
            }
            List<PortViews.LiveDockedShip> docked = dockedByPort.getOrDefault(name, List.of());
            List<Schedule> allUpcoming = upcomingByPort.getOrDefault(name, List.of());
            List<PortViews.LiveUpcomingSchedule> upcomingViews = limitedUpcomingByPort
                    .getOrDefault(name, List.of()).stream()
                    .map(schedule -> {
                        Route route = routeById.get(schedule.getRouteId());
                        Ship ship = shipById.get(schedule.getShipId());
                        SeatRepository.SeatCountSummary seatSummary = seatStats.get(schedule.getId());
                        long soldCnt = seatSummary == null ? 0L : seatSummary.getSoldCount();
                        long takenCnt = seatSummary == null ? 0L : seatSummary.getUnavailableCount();
                        long remainingCnt = Math.max(0L, schedule.getTotalSeats() - takenCnt);
                        return new PortViews.LiveUpcomingSchedule(
                                schedule.getId(),
                                route.getId(),
                                route.getRouteName(),
                                route.getStartPort(),
                                route.getEndPort(),
                                ship.getId(),
                                ship.getShipName(),
                                schedule.getDepartTime(),
                                schedule.getArriveTime(),
                                schedule.getPrice(),
                                schedule.getTotalSeats(),
                                includeStaffMetrics ? soldCnt : null,
                                remainingCnt,
                                includeStaffMetrics ? checkedInStats.getOrDefault(schedule.getId(), 0L) : null);
                    })
                    .toList();
            groups.add(new PortViews.LivePortGroup(name, docked.size(), docked, allUpcoming.size(), upcomingViews));
        }

        List<PortViews.RouteInfo> routeInfos = activeRoutes.stream()
                .map(r -> new PortViews.RouteInfo(r.getId(), r.getRouteName(), r.getStartPort(),
                        r.getEndPort(), r.getDurationMin(), r.getStatus()))
                .toList();

        return new PortViews.LiveMapView(
                includeStaffMetrics ? SCOPE_SELLER : SCOPE_PASSENGER,
                now,
                groups,
                inTransit,
                routeInfos);
    }

    private static String normalizePort(String port) {
        return port == null || port.isBlank() ? null : port.trim();
    }

    private static void addPort(Set<String> ports, String port) {
        if (port != null && !port.isBlank()) {
            ports.add(port);
        }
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
                progress,
                schedule == null ? null : schedule.getId()
        );
    }
}
