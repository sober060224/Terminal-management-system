package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.dto.PortViews;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.SeatRepository;
import com.gdou.ferry.repository.ShipRepository;
import com.gdou.ferry.repository.TicketRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 港口空闲船只与三端实时航线态势图单测（docs/api.md §8.7）。
 */
@ExtendWith(MockitoExtension.class)
class ShipAvailabilityServiceTest {

    private static final LocalDateTime NOW_WITH_NANOS = LocalDateTime.of(2026, 12, 20, 10, 0, 5, 123_456_789);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 20, 10, 0, 5);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Mock
    private ShipRepository shipRepository;
    @Mock
    private RouteRepository routeRepository;
    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private SeatRepository seatRepository;
    @Mock
    private TicketRepository ticketRepository;

    private ShipAvailabilityService service;

    @BeforeEach
    void setUp() {
        service = new ShipAvailabilityService(shipRepository, routeRepository, scheduleRepository,
                seatRepository, ticketRepository,
                Clock.fixed(NOW_WITH_NANOS.atZone(ZONE).toInstant(), ZONE));
        lenient().when(scheduleRepository.findActiveAt(anyCollection(), any())).thenReturn(List.of());
        lenient().when(scheduleRepository.findLatestArrivedBefore(anyCollection(), any())).thenReturn(List.of());
        lenient().when(scheduleRepository.findEarliestUpcomingAfter(anyCollection(), any())).thenReturn(List.of());
        lenient().when(scheduleRepository.findShipIdsOverlapping(anyCollection(), any(), any())).thenReturn(List.of());
        lenient().when(scheduleRepository.findOnSaleUpcoming(any())).thenReturn(List.of());
        lenient().when(seatRepository.summarizeByScheduleIds(anyCollection(), any())).thenReturn(List.of());
        lenient().when(ticketRepository.countCheckedInByScheduleIds(anyCollection())).thenReturn(List.of());
    }

    @Test
    void 有未来班次的船按出发港落在港口且asOf截断纳秒() {
        Route route = route(1L, "广州-香港", "广州港", "香港港", "正常");
        Ship ship = ship(1L, "粤港01", "正常");
        Schedule upcoming = schedule(100L, 1L, 1L, NOW.plusDays(1).withHour(8), NOW.plusDays(1).withHour(10), "待发布");

        when(shipRepository.findAll()).thenReturn(List.of(ship));
        when(routeRepository.findAll()).thenReturn(List.of(route));
        when(scheduleRepository.findEarliestUpcomingAfter(anyCollection(), any())).thenReturn(List.of(upcoming));

        PortViews.PortIdleShipsView view = service.idleShips(null, null, null);

        assertEquals(NOW, view.asOf());
        assertEquals(0, view.asOf().getNano());
        PortViews.PortGroup group = group(view, "广州港");
        assertEquals(1, group.idleCount());
        assertEquals("粤港01", group.idleShips().get(0).shipName());
        assertEquals("AT_PORT", group.idleShips().get(0).locationType());
        assertEquals(100L, group.idleShips().get(0).scheduleId());
        assertTrue(group.idleShips().get(0).idle());
        assertNull(group.idleShips().get(0).busyReason());
        assertTrue(view.inTransit().isEmpty());
    }

    @Test
    void 已到达的船按最近一次班次的到达港落位() {
        Route route = route(2L, "深圳-珠海", "深圳港", "珠海港", "正常");
        Ship ship = ship(2L, "粤港02", "正常");
        Schedule arrived = schedule(200L, 2L, 2L, NOW.minusDays(1).withHour(8), NOW.minusDays(1).withHour(9), "已完成");

        when(shipRepository.findAll()).thenReturn(List.of(ship));
        when(routeRepository.findAll()).thenReturn(List.of(route));
        when(scheduleRepository.findLatestArrivedBefore(anyCollection(), any())).thenReturn(List.of(arrived));

        PortViews.PortIdleShipsView view = service.idleShips(null, null, null);

        PortViews.PortGroup group = group(view, "珠海港");
        assertEquals(1, group.idleCount());
        assertEquals("粤港02", group.idleShips().get(0).shipName());
    }

    @Test
    void 处于班次时间区间内的船显示在途并带进度和班次ID() {
        Route route = route(1L, "广州-香港", "广州港", "香港港", "正常");
        Ship ship = ship(1L, "粤港01", "正常");
        Schedule active = schedule(300L, 1L, 1L, NOW.minusMinutes(30), NOW.plusMinutes(90), "售票中");

        when(shipRepository.findAll()).thenReturn(List.of(ship));
        when(routeRepository.findAll()).thenReturn(List.of(route));
        when(scheduleRepository.findActiveAt(anyCollection(), any())).thenReturn(List.of(active));

        PortViews.PortIdleShipsView view = service.idleShips(null, null, null);

        assertEquals(1, view.inTransit().size());
        PortViews.ShipLocation location = view.inTransit().get(0);
        assertEquals("粤港01", location.shipName());
        assertEquals("IN_TRANSIT", location.locationType());
        assertEquals(25, location.progressPercent());
        assertEquals(300L, location.scheduleId());
        assertNull(location.port());
        assertTrue(location.busyReason().contains("在途"));
    }

    @Test
    void 批次时段内有重叠班次的船不算空闲() {
        Route route = route(1L, "广州-香港", "广州港", "香港港", "正常");
        Ship busy = ship(1L, "粤港01", "正常");
        Ship free = ship(3L, "粤澳01", "正常");
        LocalDateTime from = NOW.plusDays(1).withHour(7);
        LocalDateTime to = NOW.plusDays(1).withHour(10);
        Schedule overlap = schedule(400L, 1L, 1L, NOW.plusDays(1).withHour(8), NOW.plusDays(1).withHour(10), "待发布");
        Schedule tomorrow = schedule(401L, 1L, 3L, NOW.plusDays(2).withHour(8), NOW.plusDays(2).withHour(10), "待发布");

        when(shipRepository.findAll()).thenReturn(List.of(busy, free));
        when(routeRepository.findAll()).thenReturn(List.of(route));
        when(scheduleRepository.findEarliestUpcomingAfter(anyCollection(), any())).thenReturn(List.of(overlap, tomorrow));
        when(scheduleRepository.findShipIdsOverlapping(anyCollection(), any(), any())).thenReturn(List.of(1L));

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
    void 未定位船只按状态与时段冲突决定可排班标志() {
        Ship okShip = ship(9L, "新船正常", "正常");
        Ship maintShip = ship(10L, "新船维修", "维修");
        Ship conflictShip = ship(11L, "新船冲突", "正常");

        when(shipRepository.findAll()).thenReturn(List.of(okShip, maintShip, conflictShip));
        when(routeRepository.findAll()).thenReturn(List.of());
        when(scheduleRepository.findShipIdsOverlapping(anyCollection(), any(), any())).thenReturn(List.of(11L));

        PortViews.PortIdleShipsView view = service.idleShips(null, NOW.plusHours(1), NOW.plusHours(3));

        assertEquals(3, view.unlocated().size());
        assertTrue(view.unlocated().get(0).idle());
        assertNull(view.unlocated().get(0).busyReason());
        assertFalse(view.unlocated().get(1).idle());
        assertEquals("船舶状态不是正常", view.unlocated().get(1).busyReason());
        assertFalse(view.unlocated().get(2).idle());
        assertEquals("该时段已有班次", view.unlocated().get(2).busyReason());
    }

    @Test
    void 非正常状态的船即使在港也不算空闲() {
        Route route = route(1L, "广州-香港", "广州港", "香港港", "正常");
        Ship ship = ship(4L, "维修中", "维修");
        Schedule upcoming = schedule(500L, 1L, 4L, NOW.plusDays(1).withHour(8), NOW.plusDays(1).withHour(10), "待发布");

        when(shipRepository.findAll()).thenReturn(List.of(ship));
        when(routeRepository.findAll()).thenReturn(List.of(route));
        when(scheduleRepository.findEarliestUpcomingAfter(anyCollection(), any())).thenReturn(List.of(upcoming));

        PortViews.PortIdleShipsView view = service.idleShips("广州港", null, null);

        assertEquals(1, view.ports().get(0).busyShips().size());
        assertEquals("船舶状态不是正常", view.ports().get(0).busyShips().get(0).busyReason());
    }

    @Test
    void 没有班次的船按定位港落位并视为在港空闲() {
        Route route = route(1L, "广州-香港", "广州港", "香港港", "正常");
        Ship ship = ship(6L, "新船", "正常");
        ship.setHomePort("珠海港");

        when(shipRepository.findAll()).thenReturn(List.of(ship));
        when(routeRepository.findAll()).thenReturn(List.of(route));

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

    @Test
    void 乘客实时航线图过滤停运航线维修船且不返回内部售检票统计() {
        Route activeRoute = route(1L, "广州-香港", "广州港", "香港港", "正常");
        Route suspendedRoute = route(2L, "停运航线", "验收出发港", "验收到达港", "停运");
        Ship sailingShip = ship(1L, "粤港01", "正常");
        Ship dockedShip = ship(2L, "粤港02", "正常");
        Ship maintShip = ship(3L, "维修船", "维修");
        Schedule active = schedule(300L, 1L, 1L, NOW.minusMinutes(30), NOW.plusMinutes(90), "已发船");
        Schedule upcoming = schedule(301L, 1L, 2L, NOW.plusHours(2), NOW.plusHours(4), "售票中");

        when(routeRepository.findAll()).thenReturn(List.of(activeRoute, suspendedRoute));
        when(shipRepository.findAll()).thenReturn(List.of(sailingShip, dockedShip, maintShip));
        when(scheduleRepository.findActiveAt(anyCollection(), any())).thenReturn(List.of(active));
        when(scheduleRepository.findEarliestUpcomingAfter(anyCollection(), any())).thenReturn(List.of(upcoming));
        when(scheduleRepository.findOnSaleUpcoming(any())).thenReturn(List.of(upcoming));
        when(seatRepository.summarizeByScheduleIds(anyCollection(), any()))
                .thenReturn(List.of(seatSummary(301L, 15L, 18L)));

        PortViews.LiveMapView view = service.liveMapForPassenger(null);

        assertEquals("PASSENGER", view.scope());
        assertEquals(1, view.routes().size());
        assertEquals("广州-香港", view.routes().get(0).routeName());
        assertEquals(1, view.inTransit().size());
        assertNull(view.inTransit().get(0).soldSeats());
        assertNull(view.inTransit().get(0).remainingSeats());
        assertNull(view.inTransit().get(0).checkedInCount());

        PortViews.LivePortGroup gz = view.ports().stream().filter(p -> "广州港".equals(p.port())).findFirst().orElseThrow();
        assertEquals(1, gz.dockedCount());
        assertEquals("粤港02", gz.dockedShips().get(0).shipName());
        assertEquals(1, gz.upcomingCount());
        assertEquals(102L, gz.upcomingSchedules().get(0).remainingSeats());
        assertNull(gz.upcomingSchedules().get(0).soldSeats());
        assertNull(gz.upcomingSchedules().get(0).checkedInCount());
        verify(ticketRepository, never()).countCheckedInByScheduleIds(anyCollection());
    }

    @Test
    void 售票员实时航线图包含已售余票和已检统计但同样隐藏停运与维修() {
        Route activeRoute = route(1L, "广州-香港", "广州港", "香港港", "正常");
        Route suspendedRoute = route(2L, "停运航线", "甲港", "乙港", "停运");
        Ship sailingShip = ship(1L, "粤港01", "正常");
        Ship maintShip = ship(3L, "维修船", "维修");
        Schedule active = schedule(300L, 1L, 1L, NOW.minusMinutes(60), NOW.plusMinutes(60), "已发船");

        when(routeRepository.findAll()).thenReturn(List.of(activeRoute, suspendedRoute));
        when(shipRepository.findAll()).thenReturn(List.of(sailingShip, maintShip));
        when(scheduleRepository.findActiveAt(anyCollection(), any())).thenReturn(List.of(active));
        when(seatRepository.summarizeByScheduleIds(anyCollection(), any()))
                .thenReturn(List.of(seatSummary(300L, 40L, 42L)));
        when(ticketRepository.countCheckedInByScheduleIds(anyCollection()))
                .thenReturn(List.of(ticketCount(300L, 38L)));

        PortViews.LiveMapView view = service.liveMapForSeller(null);

        assertEquals("SELLER", view.scope());
        assertEquals(1, view.routes().size());
        assertEquals(1, view.inTransit().size());
        assertEquals(50, view.inTransit().get(0).progressPercent());
        assertEquals(40L, view.inTransit().get(0).soldSeats());
        assertEquals(78L, view.inTransit().get(0).remainingSeats());
        assertEquals(38L, view.inTransit().get(0).checkedInCount());
    }

    // ------------------------------------------------------------------ 工具

    private static PortViews.PortGroup group(PortViews.PortIdleShipsView view, String port) {
        return view.ports().stream().filter(g -> port.equals(g.port())).findFirst()
                .orElseThrow(() -> new AssertionError("没有港口分组：" + port));
    }

    private static Route route(Long id, String name, String start, String end, String status) {
        Route route = new Route();
        route.setId(id);
        route.setRouteName(name);
        route.setStartPort(start);
        route.setEndPort(end);
        route.setDurationMin(120);
        route.setStatus(status);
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
        s.setPrice(new BigDecimal("150.00"));
        s.setTotalSeats(120);
        s.setStatus(status);
        return s;
    }

    private static SeatRepository.SeatCountSummary seatSummary(Long scheduleId, long sold, long unavailable) {
        return new SeatRepository.SeatCountSummary() {
            @Override
            public Long getScheduleId() {
                return scheduleId;
            }

            @Override
            public long getSoldCount() {
                return sold;
            }

            @Override
            public long getUnavailableCount() {
                return unavailable;
            }
        };
    }

    @Test
    void liveMap排除待发布草稿班次且停运航线在途船不误报为在港停泊() {
        Route activeRoute = route(1L, "广州-香港", "广州港", "香港港", "正常");
        Route suspendedRoute = route(2L, "停运线", "深圳港", "珠海港", "停运");
        Ship draftShip = ship(10L, "草稿船", "正常");
        Ship suspendedTransitShip = ship(11L, "停运在途船", "正常");

        Schedule draftActive = schedule(501L, 1L, 10L, NOW.minusMinutes(10), NOW.plusMinutes(50), "待发布");
        Schedule suspendedActive = schedule(502L, 2L, 11L, NOW.minusMinutes(10), NOW.plusMinutes(50), "已发船");
        Schedule earlierArrived = schedule(503L, 1L, 11L, NOW.minusHours(5), NOW.minusHours(3), "已完成");

        when(routeRepository.findAll()).thenReturn(List.of(activeRoute, suspendedRoute));
        when(shipRepository.findAll()).thenReturn(List.of(draftShip, suspendedTransitShip));
        when(scheduleRepository.findActiveAt(List.of(10L, 11L), NOW)).thenReturn(List.of(draftActive, suspendedActive));
        when(scheduleRepository.findLatestArrivedBefore(List.of(10L, 11L), NOW)).thenReturn(List.of(earlierArrived));
        when(scheduleRepository.findEarliestUpcomingAfter(List.of(10L, 11L), NOW)).thenReturn(List.of());
        when(scheduleRepository.findOnSaleUpcoming(NOW)).thenReturn(List.of());

        PortViews.LiveMapView passengerView = service.liveMapForPassenger(null);
        PortViews.LiveMapView sellerView = service.liveMapForSeller(null);

        assertTrue(passengerView.inTransit().isEmpty());
        assertTrue(sellerView.inTransit().isEmpty());
        assertTrue(passengerView.ports().stream().allMatch(p -> p.dockedShips().isEmpty()));
        assertTrue(sellerView.ports().stream().allMatch(p -> p.dockedShips().isEmpty()));
    }

    private static TicketRepository.ScheduleCount ticketCount(Long scheduleId, long total) {
        return new TicketRepository.ScheduleCount() {
            @Override
            public Long getScheduleId() {
                return scheduleId;
            }

            @Override
            public long getTotal() {
                return total;
            }
        };
    }
}
