package com.gdou.ferry.service;

import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.RouteFare;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.repository.RouteFareRepository;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.ShipRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 票价标准逻辑删除、港口模糊搜索排序与港口态势窄查询的 JPA 回归测试（H2 MySQL 模式）。
 */
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:route_fare_jpa_test;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class RouteFareJpaRepositoryTest {

    @Autowired
    private RouteRepository routeRepository;
    @Autowired
    private RouteFareRepository routeFareRepository;
    @Autowired
    private ShipRepository shipRepository;
    @Autowired
    private ScheduleRepository scheduleRepository;
    @Autowired
    private EntityManager em;

    @Test
    void 票价标准逻辑删除后被SQLRestriction过滤且可重建同航线标准() {
        Route r1 = saveRoute("广州-香港", "广州港", "香港港");
        RouteFare first = new RouteFare();
        first.setRouteId(r1.getId());
        first.setBasePrice(new BigDecimal("100.00"));
        first.setExtraFee(new BigDecimal("50.00"));
        routeFareRepository.saveAndFlush(first);

        first.setDeleted(first.getId());
        routeFareRepository.saveAndFlush(first);
        em.flush();
        em.clear();

        assertTrue(routeFareRepository.findByRouteId(r1.getId()).isEmpty());

        RouteFare rebuilt = new RouteFare();
        rebuilt.setRouteId(r1.getId());
        rebuilt.setBasePrice(new BigDecimal("110.00"));
        rebuilt.setExtraFee(new BigDecimal("40.00"));
        routeFareRepository.saveAndFlush(rebuilt);
        em.flush();
        em.clear();

        RouteFare loaded = routeFareRepository.findByRouteId(r1.getId()).orElseThrow();
        assertEquals(rebuilt.getId(), loaded.getId());
        assertEquals(0, loaded.standardPrice().compareTo(new BigDecimal("150.00")));
    }

    @Test
    void 航线按港口模糊分页支持ID升序稳定排序() {
        Route r1 = saveRoute("广州-香港", "广州港", "香港港");
        Route r2 = saveRoute("深圳-广州", "深圳港", "广州港");
        saveRoute("深圳-珠海", "深圳港", "珠海港");
        em.flush();
        em.clear();

        var page = routeRepository.searchByPort("广州", PageRequest.of(0, 10, Sort.by(Sort.Direction.ASC, "id")));
        assertEquals(2, page.getTotalElements());
        assertEquals(List.of(r1.getId(), r2.getId()),
                page.getContent().stream().map(Route::getId).toList());
    }

    @Test
    void 港口态势窄查询排除已逻辑删除和已取消班次并正确命中最近与最早班次() {
        Route route = saveRoute("广州-香港", "广州港", "香港港");
        Ship ship = new Ship();
        ship.setShipName("粤港01");
        ship.setHomePort("广州港");
        ship.setTotalSeats(120);
        ship.setShipType("高速船");
        ship.setStatus("正常");
        shipRepository.saveAndFlush(ship);

        LocalDateTime now = LocalDateTime.of(2026, 12, 20, 12, 0);

        // 已到达：两条正常 + 一条更晚但已逻辑删除（不得抢占 max(arriveTime)）
        Schedule arrivedOld = saveSchedule(route.getId(), ship.getId(), now.minusHours(8), now.minusHours(6), "已完成");
        Schedule arrivedLatest = saveSchedule(route.getId(), ship.getId(), now.minusHours(5), now.minusHours(3), "已完成");
        Schedule arrivedDeleted = saveSchedule(route.getId(), ship.getId(), now.minusHours(2), now.minusHours(1), "已完成");
        arrivedDeleted.setDeleted(arrivedDeleted.getId());
        scheduleRepository.saveAndFlush(arrivedDeleted);

        // 未来班次：一条更早但已逻辑删除 + 一条有效在售 + 一条更晚在售
        Schedule upcomingDeleted = saveSchedule(route.getId(), ship.getId(), now.plusMinutes(30), now.plusHours(2), "售票中");
        upcomingDeleted.setDeleted(upcomingDeleted.getId());
        scheduleRepository.saveAndFlush(upcomingDeleted);
        Schedule upcomingFirst = saveSchedule(route.getId(), ship.getId(), now.plusHours(2), now.plusHours(4), "售票中");
        Schedule upcomingLater = saveSchedule(route.getId(), ship.getId(), now.plusHours(6), now.plusHours(8), "售票中");

        // 已取消但未删除班次：不进入位置推导，但参与排班时段冲突
        Schedule cancelled = saveSchedule(route.getId(), ship.getId(), now.plusHours(10), now.plusHours(12), "已取消");

        em.flush();
        em.clear();

        List<Schedule> latestArrived = scheduleRepository.findLatestArrivedBefore(List.of(ship.getId()), now);
        assertEquals(1, latestArrived.size());
        assertEquals(arrivedLatest.getId(), latestArrived.get(0).getId());
        assertTrue(!arrivedOld.getId().equals(latestArrived.get(0).getId()));

        List<Schedule> earliestUpcoming = scheduleRepository.findEarliestUpcomingAfter(List.of(ship.getId()), now);
        assertEquals(1, earliestUpcoming.size());
        assertEquals(upcomingFirst.getId(), earliestUpcoming.get(0).getId());

        List<Long> overlapCancelled = scheduleRepository.findShipIdsOverlapping(
                List.of(ship.getId()), now.plusHours(10).plusMinutes(30), now.plusHours(11));
        assertEquals(List.of(ship.getId()), overlapCancelled);
        assertTrue(cancelled.getId() > 0);

        List<Schedule> onSale = scheduleRepository.findOnSaleUpcoming(now);
        assertEquals(List.of(upcomingFirst.getId(), upcomingLater.getId()),
                onSale.stream().map(Schedule::getId).toList());
    }

    private Route saveRoute(String name, String start, String end) {
        Route r = new Route();
        r.setRouteName(name);
        r.setStartPort(start);
        r.setEndPort(end);
        r.setDurationMin(120);
        r.setStatus("正常");
        return routeRepository.saveAndFlush(r);
    }

    private Schedule saveSchedule(Long routeId, Long shipId,
                                  LocalDateTime depart, LocalDateTime arrive, String status) {
        Schedule s = new Schedule();
        s.setRouteId(routeId);
        s.setShipId(shipId);
        s.setDepartTime(depart);
        s.setArriveTime(arrive);
        s.setPrice(new BigDecimal("150.00"));
        s.setTotalSeats(120);
        s.setStatus(status);
        return scheduleRepository.saveAndFlush(s);
    }
}
