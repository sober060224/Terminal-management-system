package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.dto.PortViews;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.ShipRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

/**
 * 港口空闲船只推导口径单测（docs/api.md §8.7）。
 */
@ExtendWith(MockitoExtension.class)
class ShipAvailabilityServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 20, 10, 0);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Mock
    private ShipRepository shipRepository;
    @Mock
    private RouteRepository routeRepository;
    @Mock
    private ScheduleRepository scheduleRepository;

    private ShipAvailabilityService service;

    @BeforeEach
    void setUp() {
        service = new ShipAvailabilityService(shipRepository, routeRepository, scheduleRepository,
                Clock.fixed(NOW.atZone(ZONE).toInstant(), ZONE));
    }

    @Test
    void 有未来班次的船按出发港落在港口() {
        Route route = route(1L, "广州-香港", "广州港", "香港港");
        Ship ship = ship(1L, "粤港01", "正常");
        Schedule upcoming = schedule(100L, 1L, 1L, NOW.plusDays(1).withHour(8), NOW.plusDays(1).withHour(10), "待发布");

        stub(List.of(ship), List.of(route), List.of(upcoming));

        PortViews.PortIdleShipsView view = service.idleShips(null, null, null);

        PortViews.PortGroup group = group(view, "广州港");
        assertEquals(1, group.idleCount());
        assertEquals("粤港01", group.idleShips().get(0).shipName());
        assertEquals("AT_PORT", group.idleShips().get(0).locationType());
        assertTrue(group.idleShips().get(0).idle());
        assertNull(group.idleShips().get(0).busyReason());
        assertTrue(view.inTransit().isEmpty());
    }

    @Test
    void 已到达的船按最近一次班次的到达港落位() {
        Route route = route(2L, "深圳-珠海", "深圳港", "珠海港");
        Ship ship = ship(2L, "粤港02", "正常");
        Schedule arrived = schedule(200L, 2L, 2L, NOW.minusDays(1).withHour(8), NOW.minusDays(1).withHour(9), "已完成");

        stub(List.of(ship), List.of(route), List.of(arrived));

        PortViews.PortIdleShipsView view = service.idleShips(null, null, null);

        PortViews.PortGroup group = group(view, "珠海港");
        assertEquals(1, group.idleCount());
        assertEquals("粤港02", group.idleShips().get(0).shipName());
    }

    @Test
    void 处于班次时间区间内的船显示在途并带进度() {
        Route route = route(1L, "广州-香港", "广州港", "香港港");
        Ship ship = ship(1L, "粤港01", "正常");
        // 10:00 时已出发 30 分钟、全程 120 分钟 → 25%
        Schedule active = schedule(300L, 1L, 1L, NOW.minusMinutes(30), NOW.plusMinutes(90), "售票中");

        stub(List.of(ship), List.of(route), List.of(active));

        PortViews.PortIdleShipsView view = service.idleShips(null, null, null);

        assertEquals(1, view.inTransit().size());
        PortViews.ShipLocation location = view.inTransit().get(0);
        assertEquals("粤港01", location.shipName());
        assertEquals("IN_TRANSIT", location.locationType());
        assertEquals(25, location.progressPercent());
        assertNull(location.port());
        assertTrue(location.busyReason().contains("在途"));
    }

    @Test
    void 批次时段内有重叠班次的船不算空闲() {
        Route route = route(1L, "广州-香港", "广州港", "香港港");
        Ship busy = ship(1L, "粤港01", "正常");
        Ship free = ship(3L, "粤澳01", "正常");
        LocalDateTime from = NOW.plusDays(1).withHour(7);
        LocalDateTime to = NOW.plusDays(1).withHour(10);
        Schedule overlap = schedule(400L, 1L, 1L, NOW.plusDays(1).withHour(8), NOW.plusDays(1).withHour(10), "待发布");
        Schedule tomorrow = schedule(401L, 1L, 3L, NOW.plusDays(2).withHour(8), NOW.plusDays(2).withHour(10), "待发布");

        stub(List.of(busy, free), List.of(route), List.of(overlap, tomorrow));

        PortViews.PortIdleShipsView view = service.idleShips("广州港", from, to);

        assertEquals(1, view.ports().size());
        PortViews.PortGroup group = view.ports().get(0);
        assertEquals("广州港", group.port());
        assertEquals(1, group.idleCount());
        assertEquals("粤澳01", group.idleShips().get(0).shipName());
        assertEquals(1, group.busyShips().size());
        assertEquals("粤港01", group.busyShips().get(0).shipName());
        assertEquals("该时段已有班次", group.busyShips().get(0).busyReason());
    }

    @Test
    void 没有有效班次的船归入未定位() {
        Ship ship = ship(9L, "新船", "正常");

        stub(List.of(ship), List.of(), List.of());

        PortViews.PortIdleShipsView view = service.idleShips(null, null, null);

        assertEquals(1, view.unlocated().size());
        assertEquals("UNLOCATED", view.unlocated().get(0).locationType());
        assertNull(view.unlocated().get(0).port());
    }

    @Test
    void 非正常状态的船即使在港也不算空闲() {
        Route route = route(1L, "广州-香港", "广州港", "香港港");
        Ship ship = ship(4L, "维修中", "维修");
        Schedule upcoming = schedule(500L, 1L, 4L, NOW.plusDays(1).withHour(8), NOW.plusDays(1).withHour(10), "待发布");

        stub(List.of(ship), List.of(route), List.of(upcoming));

        PortViews.PortIdleShipsView view = service.idleShips("广州港", null, null);

        assertEquals(1, view.ports().get(0).busyShips().size());
        assertEquals("船舶状态不是正常", view.ports().get(0).busyShips().get(0).busyReason());
    }

    @Test
    void 没有班次的船按定位港落位并视为在港空闲() {
        Route route = route(1L, "广州-香港", "广州港", "香港港");
        Ship ship = ship(6L, "新船", "正常");
        ship.setHomePort("珠海港");

        stub(List.of(ship), List.of(route), List.of());

        PortViews.PortIdleShipsView view = service.idleShips("珠海港", null, null);

        assertEquals(1, view.ports().size());
        PortViews.PortGroup group = view.ports().get(0);
        assertEquals("珠海港", group.port());
        assertEquals(1, group.idleCount());
        assertEquals("AT_PORT", group.idleShips().get(0).locationType());
        assertEquals("珠海港", group.idleShips().get(0).port());
        assertTrue(view.unlocated().isEmpty());
    }

    @Test
    void 只传一个时间参数返回400() {
        BizException e = assertThrows(BizException.class,
                () -> service.idleShips(null, NOW, null));
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        assertEquals("发船时间与到达时间必须同时提供", e.getMessage());
    }

    @Test
    void 到达时间不晚于发船时间返回400() {
        BizException e = assertThrows(BizException.class,
                () -> service.idleShips(null, NOW, NOW));
        assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        assertEquals("到达时间必须晚于发船时间", e.getMessage());
    }

    // ------------------------------------------------------------------ 工具

    private static PortViews.PortGroup group(PortViews.PortIdleShipsView view, String port) {
        return view.ports().stream().filter(g -> port.equals(g.port())).findFirst()
                .orElseThrow(() -> new AssertionError("没有港口分组：" + port));
    }

    private void stub(List<Ship> ships, List<Route> routes, List<Schedule> schedules) {
        when(shipRepository.findAll()).thenReturn(ships);
        when(routeRepository.findAll()).thenReturn(routes);
        when(scheduleRepository.findByShipIdInOrderByDepartTimeAsc(anyList())).thenReturn(schedules);
    }

    private static Route route(Long id, String name, String start, String end) {
        Route route = new Route();
        route.setId(id);
        route.setRouteName(name);
        route.setStartPort(start);
        route.setEndPort(end);
        route.setDurationMin(120);
        route.setStatus("正常");
        return route;
    }

    private static Ship ship(Long id, String name, String status) {
        Ship ship = new Ship();
        ship.setId(id);
        ship.setShipName(name);
        ship.setTotalSeats(120);
        ship.setShipType("高速船");
        ship.setStatus(status);
        return ship;
    }

    private static Schedule schedule(Long id, Long routeId, Long shipId,
                                     LocalDateTime depart, LocalDateTime arrive, String status) {
        Schedule s = new Schedule();
        s.setId(id);
        s.setRouteId(routeId);
        s.setShipId(shipId);
        s.setDepartTime(depart);
        s.setArriveTime(arrive);
        s.setPrice(new java.math.BigDecimal("150.00"));
        s.setTotalSeats(120);
        s.setStatus(status);
        return s;
    }
}
