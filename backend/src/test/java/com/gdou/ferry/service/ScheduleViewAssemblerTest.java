package com.gdou.ferry.service;

import com.gdou.ferry.dto.AdminViews;
import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.SeatRepository;
import com.gdou.ferry.repository.ShipRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link ScheduleViewAssembler} 离线单测（覆盖空列表短路与单次批量聚合）。
 */
@ExtendWith(MockitoExtension.class)
class ScheduleViewAssemblerTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 9, 30);

    @Mock
    private RouteRepository routeRepository;
    @Mock
    private ShipRepository shipRepository;
    @Mock
    private SeatRepository seatRepository;

    private ScheduleViewAssembler assembler;

    @BeforeEach
    void setUp() {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        Clock clock = Clock.fixed(NOW.atZone(zone).toInstant(), zone);
        assembler = new ScheduleViewAssembler(routeRepository, shipRepository, seatRepository, clock);
    }

    @Test
    void toRows空列表直接返回且不访问仓储() {
        assertTrue(assembler.toRows(List.of()).isEmpty());
        verifyNoInteractions(routeRepository, shipRepository, seatRepository);
    }

    @Test
    void toRows批量加载关联实体与座位聚合且无占用行按零计() {
        Schedule s1 = schedule(101L, 1L, 10L, 120);
        Schedule s2 = schedule(102L, 1L, 10L, 80);

        when(routeRepository.findAllById(Set.of(1L)))
                .thenReturn(List.of(route(1L, "广州-香港", "广州港", "香港港")));
        when(shipRepository.findAllById(Set.of(10L)))
                .thenReturn(List.of(ship(10L, "粤港01")));
        when(seatRepository.summarizeByScheduleIds(Set.of(101L, 102L), NOW))
                .thenReturn(List.of(summary(101L, 18L, 25L)));

        List<AdminViews.AdminScheduleRowView> rows = assembler.toRows(List.of(s1, s2));

        assertEquals(2, rows.size());
        assertEquals(18L, rows.get(0).soldSeats());
        assertEquals(95L, rows.get(0).remainingSeats());
        assertEquals("广州-香港", rows.get(0).routeName());
        assertEquals("粤港01", rows.get(0).shipName());
        assertEquals(0L, rows.get(1).soldSeats());
        assertEquals(80L, rows.get(1).remainingSeats());
        verify(routeRepository, times(1)).findAllById(Set.of(1L));
        verify(shipRepository, times(1)).findAllById(Set.of(10L));
        verify(seatRepository, times(1)).summarizeByScheduleIds(Set.of(101L, 102L), NOW);
        verifyNoMoreInteractions(routeRepository, shipRepository, seatRepository);
    }

    @Test
    void toRows缺失航线或船舶时名称字段置空() {
        Schedule s1 = schedule(201L, 9L, 90L, 60);
        when(routeRepository.findAllById(Set.of(9L))).thenReturn(List.of());
        when(shipRepository.findAllById(Set.of(90L))).thenReturn(List.of());
        when(seatRepository.summarizeByScheduleIds(Set.of(201L), NOW))
                .thenReturn(List.of(summary(201L, 4L, 7L)));

        AdminViews.AdminScheduleRowView row = assembler.toRows(List.of(s1)).get(0);

        assertNull(row.routeName());
        assertNull(row.startPort());
        assertNull(row.endPort());
        assertNull(row.shipName());
        assertEquals(4L, row.soldSeats());
        assertEquals(53L, row.remainingSeats());
    }

    @Test
    void toRow复用单次聚合查询口径() {
        Schedule s1 = schedule(301L, 2L, 20L, 100);
        when(routeRepository.findAllById(Set.of(2L)))
                .thenReturn(List.of(route(2L, "广州-澳门", "广州港", "澳门港")));
        when(shipRepository.findAllById(Set.of(20L)))
                .thenReturn(List.of(ship(20L, "粤澳01")));
        when(seatRepository.summarizeByScheduleIds(Set.of(301L), NOW))
                .thenReturn(List.of(summary(301L, 10L, 14L)));

        AdminViews.AdminScheduleRowView row = assembler.toRow(s1);

        assertEquals(301L, row.id());
        assertEquals(10L, row.soldSeats());
        assertEquals(86L, row.remainingSeats());
        verify(seatRepository, times(1)).summarizeByScheduleIds(Set.of(301L), NOW);
    }

    private static SeatRepository.SeatCountSummary summary(Long scheduleId, long sold, long unavailable) {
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

    private static Schedule schedule(Long id, Long routeId, Long shipId, int totalSeats) {
        Schedule s = new Schedule();
        s.setId(id);
        s.setRouteId(routeId);
        s.setShipId(shipId);
        s.setDepartTime(NOW.plusHours(2));
        s.setArriveTime(NOW.plusHours(4));
        s.setPrice(new BigDecimal("150.00"));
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
}
