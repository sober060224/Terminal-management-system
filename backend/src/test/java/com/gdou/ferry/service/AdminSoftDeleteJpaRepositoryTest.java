package com.gdou.ferry.service;

import com.gdou.ferry.entity.Route;
import com.gdou.ferry.entity.Schedule;
import com.gdou.ferry.entity.Ship;
import com.gdou.ferry.repository.RouteRepository;
import com.gdou.ferry.repository.ScheduleRepository;
import com.gdou.ferry.repository.ShipRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模块二逻辑删除的持久层验证。
 *
 * <p>单测里的 service 用的是 mock 仓库，证明不了「删除后真的查不到」；
 * 这里用 H2（MySQL 模式、由实体建表）跑真 SQL，验证 {@code @SQLRestriction("deleted = 0")}
 * 确实作用在按 id 查询、分页查询、派生 exists 查询和区间重叠判定上（PR #11 审阅 P1-1 / P1-2）。
 *
 * <p>每次重新读取前都 flush + clear 一级缓存：{@code em.find} 命中持久化上下文时根本不会发 SQL，
 * 不清缓存就测不到 {@code @SQLRestriction} 到底有没有生效。
 */
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:admin-soft-delete;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class AdminSoftDeleteJpaRepositoryTest {

    @Autowired
    private RouteRepository routeRepository;
    @Autowired
    private ShipRepository shipRepository;
    @Autowired
    private ScheduleRepository scheduleRepository;
    @Autowired
    private EntityManager em;

    /** 落库并清一级缓存，让后续读取真的走 SQL。 */
    private void flushAndClear() {
        em.flush();
        em.clear();
    }

    @Test
    void 航线逻辑删除后按id与分页都查不到() {
        Route route = routeRepository.saveAndFlush(route("广州-香港"));
        flushAndClear();
        assertTrue(routeRepository.findById(route.getId()).isPresent());
        assertTrue(routeRepository.existsByRouteName("广州-香港"));

        route.setDeleted(route.getId());
        routeRepository.saveAndFlush(route);
        flushAndClear();

        assertTrue(routeRepository.findById(route.getId()).isEmpty());
        assertEquals(0, routeRepository.findAll().size());
        assertEquals(0, routeRepository.search(null, null, null, PageRequest.of(0, 10)).getTotalElements());
        assertFalse(routeRepository.existsByRouteName("广州-香港"));
        assertTrue(routeRepository.findByIdForUpdate(route.getId()).isEmpty());
    }

    @Test
    void 船舶逻辑删除后按id与分页都查不到() {
        Ship ship = shipRepository.saveAndFlush(ship("粤港01"));
        flushAndClear();
        assertTrue(shipRepository.findById(ship.getId()).isPresent());

        ship.setDeleted(ship.getId());
        shipRepository.saveAndFlush(ship);
        flushAndClear();

        assertTrue(shipRepository.findById(ship.getId()).isEmpty());
        assertEquals(0, shipRepository.findAll().size());
        assertEquals(0, shipRepository.search(null, PageRequest.of(0, 10)).getTotalElements());
    }

    @Test
    void 班次逻辑删除后不再参与区间重叠判定() {
        Route route = routeRepository.saveAndFlush(route("广州-澳门"));
        Ship ship = shipRepository.saveAndFlush(ship("粤澳01"));
        Schedule schedule = scheduleRepository.saveAndFlush(
                schedule(route.getId(), ship.getId(), LocalDateTime.of(2026, 12, 1, 8, 0)));
        flushAndClear();

        // 未删除时：同船 08:30 起航与他重叠
        assertTrue(scheduleRepository.existsOverlapping(ship.getId(),
                LocalDateTime.of(2026, 12, 1, 8, 30), LocalDateTime.of(2026, 12, 1, 10, 30), 0L));

        schedule.setDeleted(schedule.getId());
        scheduleRepository.saveAndFlush(schedule);
        flushAndClear();

        assertTrue(scheduleRepository.findById(schedule.getId()).isEmpty());
        assertEquals(0, scheduleRepository.findAll().size());
        // 已删除的班次不该再把同一时段「占住」
        assertFalse(scheduleRepository.existsOverlapping(ship.getId(),
                LocalDateTime.of(2026, 12, 1, 8, 30), LocalDateTime.of(2026, 12, 1, 10, 30), 0L));
        // 航线/船舶守卫也不该再被它挡住
        assertEquals(0, scheduleRepository.countByRouteIdAndStatusIn(route.getId(), List.of("待发布")));
        assertFalse(scheduleRepository.existsByShipId(ship.getId()));
    }

    // ------------------------------------------------------------------ 工具

    private static Route route(String name) {
        Route route = new Route();
        route.setRouteName(name);
        route.setStartPort("广州港");
        route.setEndPort("香港港");
        route.setDurationMin(120);
        route.setStatus("正常");
        return route;
    }

    private static Ship ship(String name) {
        Ship ship = new Ship();
        ship.setShipName(name);
        ship.setHomePort("广州港");
        ship.setTotalSeats(120);
        ship.setShipType("高速船");
        ship.setStatus("正常");
        return ship;
    }

    private static Schedule schedule(Long routeId, Long shipId, LocalDateTime depart) {
        Schedule schedule = new Schedule();
        schedule.setRouteId(routeId);
        schedule.setShipId(shipId);
        schedule.setDepartTime(depart);
        schedule.setArriveTime(depart.plusHours(2));
        schedule.setPrice(new BigDecimal("150.00"));
        schedule.setTotalSeats(120);
        schedule.setStatus("待发布");
        return schedule;
    }
}
