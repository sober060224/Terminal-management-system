package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Seat;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.SeatRepository;
import com.gdou.ferry.repository.ShipRepository;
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
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link ScheduleQueryService} 离线单测（覆盖售票中列表过滤、详情与座位实时状态口径）。
 */
@ExtendWith(MockitoExtension.class)
class ScheduleQueryServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 25, 10, 0);

    @Mock
    private ScheduleRepository scheduleRepository;
    @Mock
    private RouteRepository routeRepository;
    @Mock
    private ShipRepository shipRepository;
    @Mock
    private SeatRepository seatRepository;

    private ScheduleQueryService service;

    @BeforeEach
    void setUp() {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        Clock clock = Clock.fixed(NOW.atZone(zone).toInstant(), zone);
        service = new ScheduleQueryService(scheduleRepository, routeRepository, shipRepository, seatRepository, clock);
    }

    @Test
    void listOnSale过滤已发船与到点班次并计算实时余票() {
        Schedule departed = schedule(1L, 10L, 20L, NOW.minusMinutes(1), NOW.plusHours(1), "50.00", 100);
        Schedule exactNow = schedule(2L, 10L, 20L, NOW, NOW.plusHours(1), "50.00", 100);
        Schedule upcoming = schedule(3L, 10L, 20L, NOW.plusHours(2), NOW.plusHours(3), "68.50", 100);

        Route route = route(10L, "海安线", "徐闻港", "海口新海港");
        Ship ship = ship(20L, "紫荆二十二号");

        when(scheduleRepository.findByStatusOrderByDepartTimeAsc("售票中"))
                .thenReturn(List.of(departed, exactNow, upcoming));
        when(routeRepository.findById(10L)).thenReturn(Optional.of(route));
        when(shipRepository.findById(20L)).thenReturn(Optional.of(ship));
        when(seatRepository.countUnavailable(3L, NOW)).thenReturn(27L);

        List<Map<String, Object>> rows = service.listOnSale();

        assertEquals(1, rows.size());
        Map<String, Object> row = rows.get(0);
        assertEquals(3L, row.get("id"));
        assertEquals(10L, row.get("routeId"));
        assertEquals(20L, row.get("shipId"));
        assertEquals(NOW.plusHours(2), row.get("departTime"));
        assertEquals(NOW.plusHours(3), row.get("arriveTime"));
        assertEquals(new BigDecimal("68.50"), row.get("price"));
        assertEquals(100, row.get("totalSeats"));
        assertEquals("海安线", row.get("routeName"));
        assertEquals("徐闻港", row.get("startPort"));
        assertEquals("海口新海港", row.get("endPort"));
        assertEquals("紫荆二十二号", row.get("shipName"));
        assertEquals(73L, row.get("remainingSeats"));
    }

    @Test
    void listOnSale无在售班次时返回空列表且不查关联仓储() {
        when(scheduleRepository.findByStatusOrderByDepartTimeAsc("售票中")).thenReturn(List.of());

        List<Map<String, Object>> rows = service.listOnSale();

        assertTrue(rows.isEmpty());
        verifyNoInteractions(routeRepository, shipRepository, seatRepository);
    }

    @Test
    void listOnSale关联航线或船舶缺失时展示字段置空() {
        Schedule upcoming = schedule(4L, 99L, 88L, NOW.plusHours(1), NOW.plusHours(2), "40.00", 60);
        when(scheduleRepository.findByStatusOrderByDepartTimeAsc("售票中")).thenReturn(List.of(upcoming));
        when(routeRepository.findById(99L)).thenReturn(Optional.empty());
        when(shipRepository.findById(88L)).thenReturn(Optional.empty());
        when(seatRepository.countUnavailable(4L, NOW)).thenReturn(10L);

        List<Map<String, Object>> rows = service.listOnSale();

        assertEquals(1, rows.size());
        Map<String, Object> row = rows.get(0);
        assertNull(row.get("routeName"));
        assertNull(row.get("startPort"));
        assertNull(row.get("endPort"));
        assertNull(row.get("shipName"));
        assertEquals(50L, row.get("remainingSeats"));
    }

    @Test
    void detail返回班次视图并在缺失时抛404() {
        Schedule target = schedule(5L, 11L, 21L, NOW.plusHours(4), NOW.plusHours(5), "80.00", 120);
        when(scheduleRepository.findById(5L)).thenReturn(Optional.of(target));
        when(routeRepository.findById(11L)).thenReturn(Optional.of(route(11L, "北海线", "北海港", "涠洲岛")));
        when(shipRepository.findById(21L)).thenReturn(Optional.of(ship(21L, "北游25")));
        when(seatRepository.countUnavailable(5L, NOW)).thenReturn(5L);

        Map<String, Object> view = service.detail(5L);
        assertEquals(5L, view.get("id"));
        assertEquals("北海线", view.get("routeName"));
        assertEquals("北游25", view.get("shipName"));
        assertEquals(115L, view.get("remainingSeats"));

        when(scheduleRepository.findById(404L)).thenReturn(Optional.empty());
        BizException ex = assertThrows(BizException.class, () -> service.detail(404L));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
        assertEquals(ErrorCodes.NOT_FOUND, ex.getCode());
    }

    @Test
    @SuppressWarnings("unchecked")
    void seatState按当前时间惰性判定已售锁定与已过期锁定() {
        Schedule target = schedule(6L, 11L, 21L, NOW.plusHours(2), NOW.plusHours(3), "60.00", 4);
        when(scheduleRepository.findById(6L)).thenReturn(Optional.of(target));
        when(seatRepository.findByScheduleIdOrderByIdAsc(6L)).thenReturn(List.of(
                seat(101L, 6L, "A01", "已售", null),
                seat(102L, 6L, "A02", "锁定", NOW.plusMinutes(5)),
                seat(103L, 6L, "A03", "锁定", NOW),
                seat(104L, 6L, "A04", "可选", null)
        ));

        Map<String, Object> result = service.seatState(6L);
        assertEquals(6L, result.get("scheduleId"));
        List<Map<String, Object>> seats = (List<Map<String, Object>>) result.get("seats");
        assertEquals(4, seats.size());
        assertEquals(Map.of("seatId", 101L, "seatNo", "A01", "state", "已售"), seats.get(0));
        assertEquals(Map.of("seatId", 102L, "seatNo", "A02", "state", "锁定"), seats.get(1));
        assertEquals(Map.of("seatId", 103L, "seatNo", "A03", "state", "可选"), seats.get(2));
        assertEquals(Map.of("seatId", 104L, "seatNo", "A04", "state", "可选"), seats.get(3));
    }

    @Test
    void seatState班次不存在时抛404且不查座位表() {
        when(scheduleRepository.findById(999L)).thenReturn(Optional.empty());

        BizException ex = assertThrows(BizException.class, () -> service.seatState(999L));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
        assertEquals(ErrorCodes.NOT_FOUND, ex.getCode());
        verifyNoInteractions(seatRepository);
    }

    private static Schedule schedule(Long id, Long routeId, Long shipId,
                                     LocalDateTime departTime, LocalDateTime arriveTime,
                                     String price, int totalSeats) {
        Schedule s = new Schedule();
        s.setId(id);
        s.setRouteId(routeId);
        s.setShipId(shipId);
        s.setDepartTime(departTime);
        s.setArriveTime(arriveTime);
        s.setPrice(new BigDecimal(price));
        s.setTotalSeats(totalSeats);
        s.setStatus("售票中");
        return s;
    }

    private static Route route(Long id, String name, String startPort, String endPort) {
        Route r = new Route();
        r.setId(id);
        r.setRouteName(name);
        r.setStartPort(startPort);
        r.setEndPort(endPort);
        return r;
    }

    private static Ship ship(Long id, String name) {
        Ship s = new Ship();
        s.setId(id);
        s.setShipName(name);
        return s;
    }

    private static Seat seat(Long id, Long scheduleId, String seatNo, String status, LocalDateTime lockUntil) {
        Seat s = new Seat();
        s.setId(id);
        s.setScheduleId(scheduleId);
        s.setSeatNo(seatNo);
        s.setSeatStatus(status);
        s.setLockUntil(lockUntil);
        return s;
    }
}
