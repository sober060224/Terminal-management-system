package com.gdou.ferry.service;

import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Seat;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.SeatRepository;
import com.gdou.ferry.repository.ShipRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 验证 {@link SeatRepository#summarizeByScheduleIds} 的真实 JPQL 聚合与投影映射。
 */
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:schedule-query-opt;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ScheduleQueryOptimizationJpaTest {

    @Autowired
    private RouteRepository routeRepository;
    @Autowired
    private ShipRepository shipRepository;
    @Autowired
    private ScheduleRepository scheduleRepository;
    @Autowired
    private SeatRepository seatRepository;
    @Autowired
    private EntityManager em;

    @Test
    void summarizeByScheduleIds准确区分已售活跃锁空截止锁过期锁与全可选班次() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 2, 10, 0);
        Route route = routeRepository.saveAndFlush(route("广州-香港"));
        Ship ship = shipRepository.saveAndFlush(ship("粤港01"));
        Schedule mixed = scheduleRepository.saveAndFlush(schedule(route.getId(), ship.getId(), now.plusHours(2)));
        Schedule allOpen = scheduleRepository.saveAndFlush(schedule(route.getId(), ship.getId(), now.plusHours(5)));
        Schedule expiredOnly = scheduleRepository.saveAndFlush(schedule(route.getId(), ship.getId(), now.plusHours(8)));

        seatRepository.saveAllAndFlush(List.of(
                seat(mixed.getId(), "A1", "已售", null),
                seat(mixed.getId(), "A2", "已售", null),
                seat(mixed.getId(), "A3", "锁定", now.plusMinutes(5)),
                seat(mixed.getId(), "A4", "锁定", null),
                seat(mixed.getId(), "B1", "锁定", now),
                seat(mixed.getId(), "B2", "锁定", now.minusMinutes(1)),
                seat(mixed.getId(), "B3", "可选", null),
                seat(mixed.getId(), "B4", "不可用", null),
                seat(allOpen.getId(), "A1", "可选", null),
                seat(expiredOnly.getId(), "A1", "锁定", now.minusMinutes(2))
        ));
        em.flush();
        em.clear();

        Map<Long, SeatRepository.SeatCountSummary> byId = seatRepository
                .summarizeByScheduleIds(List.of(mixed.getId(), allOpen.getId(), expiredOnly.getId()), now)
                .stream()
                .collect(Collectors.toMap(SeatRepository.SeatCountSummary::getScheduleId, Function.identity()));

        SeatRepository.SeatCountSummary mixedRow = byId.get(mixed.getId());
        assertNotNull(mixedRow);
        assertEquals(2L, mixedRow.getSoldCount());
        assertEquals(5L, mixedRow.getUnavailableCount());
        assertFalse(byId.containsKey(allOpen.getId()));
        SeatRepository.SeatCountSummary expiredRow = byId.get(expiredOnly.getId());
        assertNotNull(expiredRow);
        assertEquals(0L, expiredRow.getSoldCount());
        assertEquals(0L, expiredRow.getUnavailableCount());
    }

    @Test
    void scheduleSearch按半开区间包含首尾整日并排除次日零点() {
        Route route = routeRepository.saveAndFlush(route("广州-澳门"));
        Ship ship = shipRepository.saveAndFlush(ship("粤澳01"));
        Schedule beforeDay = scheduleRepository.saveAndFlush(
                schedule(route.getId(), ship.getId(), LocalDateTime.of(2026, 12, 1, 23, 59, 59)));
        Schedule startOfDay = scheduleRepository.saveAndFlush(
                schedule(route.getId(), ship.getId(), LocalDateTime.of(2026, 12, 2, 0, 0, 0)));
        Schedule endOfDay = scheduleRepository.saveAndFlush(
                schedule(route.getId(), ship.getId(), LocalDateTime.of(2026, 12, 2, 23, 59, 59)));
        Schedule nextDayZero = scheduleRepository.saveAndFlush(
                schedule(route.getId(), ship.getId(), LocalDateTime.of(2026, 12, 3, 0, 0, 0)));
        em.flush();
        em.clear();

        PageRequest pageable = PageRequest.of(0, 10, Sort.by(Sort.Direction.ASC, "departTime"));
        Page<Schedule> singleDay = scheduleRepository.search(
                route.getId(), ship.getId(), "售票中",
                LocalDateTime.of(2026, 12, 2, 0, 0),
                LocalDateTime.of(2026, 12, 3, 0, 0),
                pageable);
        assertEquals(List.of(startOfDay.getId(), endOfDay.getId()),
                singleDay.getContent().stream().map(Schedule::getId).toList());

        Page<Schedule> unbounded = scheduleRepository.search(route.getId(), ship.getId(), null, null, null, pageable);
        assertEquals(List.of(beforeDay.getId(), startOfDay.getId(), endOfDay.getId(), nextDayZero.getId()),
                unbounded.getContent().stream().map(Schedule::getId).toList());
    }

    private static Route route(String name) {
        Route r = new Route();
        r.setRouteName(name);
        r.setStartPort("广州港");
        r.setEndPort("香港港");
        r.setDurationMin(120);
        r.setStatus("正常");
        return r;
    }

    private static Ship ship(String name) {
        Ship s = new Ship();
        s.setShipName(name);
        s.setHomePort("广州港");
        s.setTotalSeats(100);
        s.setShipType("高速船");
        s.setStatus("正常");
        return s;
    }

    private static Schedule schedule(Long routeId, Long shipId, LocalDateTime departTime) {
        Schedule s = new Schedule();
        s.setRouteId(routeId);
        s.setShipId(shipId);
        s.setDepartTime(departTime);
        s.setArriveTime(departTime.plusHours(2));
        s.setPrice(new BigDecimal("150.00"));
        s.setTotalSeats(100);
        s.setStatus("售票中");
        return s;
    }

    private static Seat seat(Long scheduleId, String seatNo, String status, LocalDateTime lockUntil) {
        Seat s = new Seat();
        s.setScheduleId(scheduleId);
        s.setSeatNo(seatNo);
        s.setSeatStatus(status);
        s.setLockUntil(lockUntil);
        return s;
    }
}
