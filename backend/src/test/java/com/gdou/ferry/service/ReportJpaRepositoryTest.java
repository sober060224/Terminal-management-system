package com.gdou.ferry.service;

import com.gdou.ferry.dto.PageQuery;
import com.gdou.ferry.repository.ReportQueryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:report-jpa;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(ReportQueryRepository.class)
class ReportJpaRepositoryTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 2, 0, 0);
    private static final LocalDateTime END = LocalDateTime.of(2026, 12, 3, 0, 0);

    @Autowired
    private ReportQueryRepository repository;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        jdbc.execute(databaseViewSql());
        insertFixture();
    }

    @Test
    void 订单收入直接汇总不因三张票扇出且退票按退款时间归属() {
        ReportQueryRepository.OverviewAggregate overview = repository.overview(START, END);

        assertEquals(5, overview.paidOrderCount());
        assertEquals(new BigDecimal("425.00"), overview.netRevenue());
        assertEquals(8, overview.validTickets());
        assertEquals(13, overview.issuedTickets());
        assertEquals(3, overview.refundedTickets());
        assertEquals(new BigDecimal("65.00"), overview.refundLoss());
        assertEquals(4, overview.scheduleCount());
        assertEquals(1030, overview.totalSeats());
        assertEquals(8, overview.scheduleValidTickets());
        assertEquals(3, overview.lowOccupancyCount());
    }

    @Test
    void 退票原因保留空原因并排除改签() {
        List<com.gdou.ferry.dto.ReportViews.RefundReasonItem> reasons =
                repository.refundReasons(START, END);
        Map<String, com.gdou.ferry.dto.ReportViews.RefundReasonItem> byReason = reasons.stream()
                .collect(Collectors.toMap(com.gdou.ferry.dto.ReportViews.RefundReasonItem::reason,
                        Function.identity()));

        assertEquals(2, byReason.get("未填写原因").refundedTickets());
        assertEquals(new BigDecimal("60.00"), byReason.get("未填写原因").refundLoss());
        assertEquals(1, byReason.get("普通原因").refundedTickets());
        assertEquals(new BigDecimal("5.00"), byReason.get("普通原因").refundLoss());
        assertFalse(byReason.containsKey("改签"));
        assertFalse(byReason.containsKey("跨边界退票"));
    }

    @Test
    void 上座率排除取消逻辑删除班次并支持低上座率与双向排序() {
        List<ReportQueryRepository.OccupancyScheduleRow> asc = repository.occupancySchedules(
                START, END, "asc", false);
        List<ReportQueryRepository.OccupancyScheduleRow> desc = repository.occupancySchedules(
                START, END, "desc", false);
        List<ReportQueryRepository.OccupancyScheduleRow> low = repository.occupancySchedules(
                START, END, "asc", true);

        assertEquals(List.of(101L, 100L, 102L, 105L),
                asc.stream().map(ReportQueryRepository.OccupancyScheduleRow::scheduleId).toList());
        assertEquals(List.of(105L, 102L, 100L, 101L),
                desc.stream().map(ReportQueryRepository.OccupancyScheduleRow::scheduleId).toList());
        assertEquals(3, low.size());
        assertTrue(low.stream().noneMatch(row -> row.scheduleId() == 105L));
        assertEquals("Active Route", asc.getFirst().routeName());
    }

    @Test
    void 早午晚班按发船小时准确切分() {
        List<ReportQueryRepository.TimeSlotAggregate> slots = repository.occupancyByTimeSlot(
                START, END, false);
        Map<Integer, ReportQueryRepository.TimeSlotAggregate> byHour = slots.stream()
                .collect(Collectors.toMap(ReportQueryRepository.TimeSlotAggregate::hour,
                        Function.identity()));

        assertEquals(1, byHour.get(8).scheduleCount());
        assertEquals(1, byHour.get(10).scheduleCount());
        assertEquals(1, byHour.get(14).scheduleCount());
        assertEquals(1, byHour.get(20).scheduleCount());
    }

    @Test
    void 路线与船型逻辑删除后仍保留历史名称且收入构成总和等于净收入() {
        var routes = repository.revenueByRoute(START, END);
        var shipTypes = repository.revenueByShipType(START, END);
        var salesRoutes = repository.salesByRoute(START, END);
        var schedules = repository.salesSchedules(START, END);

        assertTrue(routes.stream().anyMatch(row -> row.routeName().equals("Deleted Route")
                && row.netRevenue().compareTo(new BigDecimal("50.00")) == 0));
        assertTrue(shipTypes.stream().anyMatch(row -> row.shipType().equals("高速船")
                && row.netRevenue().compareTo(new BigDecimal("50.00")) == 0));
        assertTrue(salesRoutes.stream().anyMatch(row -> row.routeName().equals("Deleted Route")));
        assertEquals(new BigDecimal("425.00"),
                salesRoutes.stream().map(row -> row.orderNetRevenue()).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2));
        assertTrue(schedules.stream().anyMatch(row -> row.scheduleId() == 102L
                && row.routeName().equals("Deleted Route") && row.shipName().equals("Deleted Ship")));
        assertEquals(repository.revenueTotals(START, END).netRevenue().setScale(2),
                routes.stream().map(row -> row.netRevenue()).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2));
        assertEquals(repository.revenueTotals(START, END).netRevenue().setScale(2),
                shipTypes.stream().map(row -> row.netRevenue()).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2));
    }

    @Test
    void 售票员全量与区间查询保留零业绩禁用与历史管理员() {
        Map<Long, com.gdou.ferry.dto.ReportViews.SellerPerformanceItem> all = repository.sellerPerformanceAll()
                .stream().collect(Collectors.toMap(com.gdou.ferry.dto.ReportViews.SellerPerformanceItem::sellerId,
                        Function.identity()));
        Map<Long, com.gdou.ferry.dto.ReportViews.SellerPerformanceItem> filtered =
                repository.sellerPerformanceFiltered(START, END)
                        .stream().collect(Collectors.toMap(com.gdou.ferry.dto.ReportViews.SellerPerformanceItem::sellerId,
                                Function.identity()));

        assertTrue(all.containsKey(4L));
        assertTrue(all.containsKey(2L));
        assertTrue(all.containsKey(3L));
        assertEquals(5, all.get(1L).totalOrders());
        assertEquals(12, all.get(1L).totalTickets());
        assertEquals(9, all.get(1L).validTickets());
        assertEquals(new BigDecimal("355.00"), all.get(1L).totalRevenue());
        assertEquals(0, all.get(4L).totalRevenue().compareTo(BigDecimal.ZERO));
        assertEquals(all.keySet(), filtered.keySet());
        assertEquals(4, filtered.get(1L).totalOrders());
        assertEquals(10, filtered.get(1L).totalTickets());
        assertEquals(7, filtered.get(1L).validTickets());
        assertEquals(new BigDecimal("275.00"), filtered.get(1L).totalRevenue());

        var singleAll = repository.sellerPerformanceAll(1L);
        var singleFiltered = repository.sellerPerformanceFiltered(1L, START, END);
        var daily = repository.sellerDailyTrend(1L, START, END);
        assertEquals(all.get(1L).totalRevenue(), singleAll.totalRevenue());
        assertEquals(filtered.get(1L).totalTickets(), singleFiltered.totalTickets());
        assertEquals(filtered.get(1L).validTickets(), singleFiltered.validTickets());
        assertEquals(1, daily.size());
        assertEquals(LocalDate.of(2026, 12, 2), daily.getFirst().date());
        assertEquals(3, daily.getFirst().paidOrderCount());
        assertEquals(10, daily.getFirst().issuedTickets());
        assertEquals(7, daily.getFirst().validTickets());
        assertEquals(new BigDecimal("275.00"), daily.getFirst().netRevenue());
    }

    @Test
    void 趋势航线上座率及分页大页码溢出保护返回准确结果() {
        var salesTrend = repository.salesTrend(START, END);
        var revenueTrend = repository.revenueTrend(START, END);
        var occByRoute = repository.occupancyByRoute(START, END, false).stream()
                .collect(Collectors.toMap(ReportQueryRepository.RouteOccupancyRow::routeId, Function.identity()));

        assertEquals(1, salesTrend.size());
        assertEquals(8, salesTrend.getFirst().validTickets());
        assertEquals(13, salesTrend.getFirst().issuedTickets());
        assertEquals(3, salesTrend.getFirst().refundedTickets());
        assertEquals(new BigDecimal("425.00"), salesTrend.getFirst().netRevenue());

        assertEquals(1, revenueTrend.size());
        assertEquals(new BigDecimal("425.00"), revenueTrend.getFirst().netRevenue());
        assertEquals(new BigDecimal("65.00"), revenueTrend.getFirst().refundLoss());
        assertEquals(3, revenueTrend.getFirst().refundedTickets());

        assertEquals(2, occByRoute.size());
        assertEquals(3, occByRoute.get(10L).scheduleCount());
        assertEquals(1020, occByRoute.get(10L).totalSeats());
        assertEquals(7, occByRoute.get(10L).validTickets());
        assertEquals(2, occByRoute.get(10L).lowOccupancyCount());

        var salesPage = repository.salesSchedules(START, END, new PageQuery(1, 2));
        var salesOverflow = repository.salesSchedules(START, END, new PageQuery(200_000_000, 20));
        var occPage = repository.occupancySchedules(START, END, "asc", false, new PageQuery(1, 2));
        var occOverflow = repository.occupancySchedules(START, END, "desc", false, new PageQuery(200_000_000, 20));
        assertEquals(4, salesPage.total());
        assertEquals(2, salesPage.items().size());
        assertEquals(4, salesOverflow.total());
        assertTrue(salesOverflow.items().isEmpty());
        assertEquals(4, occPage.total());
        assertEquals(2, occPage.items().size());
        assertEquals(4, occOverflow.total());
        assertTrue(occOverflow.items().isEmpty());
    }

    @Test
    void 待发布班次不计入概览售票与上座率统计() {
        ReportQueryRepository.OverviewAggregate overview = repository.overview(START, END);
        assertEquals(4, overview.scheduleCount());
        assertEquals(1030, overview.totalSeats());
        assertTrue(repository.salesSchedules(START, END).stream()
                .noneMatch(row -> row.scheduleId() == 107L));
        assertTrue(repository.occupancySchedules(START, END, "asc", false).stream()
                .noneMatch(row -> row.scheduleId() == 107L));
        assertTrue(repository.occupancySchedules(START, END, "asc", true).stream()
                .noneMatch(row -> row.scheduleId() == 107L));
        assertTrue(repository.occupancyByTimeSlot(START, END, false).stream()
                .noneMatch(slot -> slot.hour() == 16));
    }

    private void insertFixture() {
        insertUser(1, "seller-a", "SELLER", "Seller A", "ACTIVE");
        insertUser(2, "seller-disabled", "SELLER", "Disabled Seller", "DISABLED");
        insertUser(3, "admin-legacy", "ADMIN", "Admin Legacy", "ACTIVE");
        insertUser(4, "seller-zero", "SELLER", "Zero Seller", "ACTIVE");
        insertUser(5, "passenger", "PASSENGER", "Passenger", "ACTIVE");

        jdbc.update("INSERT INTO route (id, route_name, start_port, end_port, duration_min, status, deleted) VALUES (10, 'Active Route', 'A', 'B', 60, '正常', 0)");
        jdbc.update("INSERT INTO route (id, route_name, start_port, end_port, duration_min, status, deleted) VALUES (20, 'Deleted Route', 'C', 'D', 60, '正常', 20)");
        jdbc.update("INSERT INTO ship (id, ship_name, home_port, total_seats, ship_type, status, deleted) VALUES (30, 'Active Ship', '广州港', 1000, '普通船', '正常', 0)");
        jdbc.update("INSERT INTO ship (id, ship_name, home_port, total_seats, ship_type, status, deleted) VALUES (40, 'Deleted Ship', '广州港', 10, '高速船', '正常', 40)");

        insertSchedule(100, 10, 30, "2026-12-02 08:00:00", 1000, "售票中", 0);
        insertSchedule(101, 10, 30, "2026-12-02 14:00:00", 10, "已完成", 0);
        insertSchedule(102, 20, 40, "2026-12-02 20:00:00", 10, "售票中", 0);
        insertSchedule(103, 10, 30, "2026-12-02 11:00:00", 100, "已取消", 0);
        insertSchedule(104, 10, 30, "2026-12-02 08:00:00", 100, "售票中", 104);
        insertSchedule(105, 10, 30, "2026-12-02 10:00:00", 10, "售票中", 0);
        insertSchedule(106, 10, 30, "2026-12-03 00:00:00", 100, "售票中", 0);
        insertSchedule(107, 10, 30, "2026-12-02 16:00:00", 100, "待发布", 0);

        insertOrder(200, 100, 5, 1, 210, "已支付", "2026-12-02 08:00:00", "2026-12-02 09:00:00");
        insertOrder(201, 101, 5, 2, 100, "已支付", "2026-12-02 08:00:00", "2026-12-02 09:00:00");
        insertOrder(202, 102, 5, 3, 50, "已支付", "2026-12-02 08:00:00", "2026-12-02 09:00:00");
        insertOrder(204, 100, 5, 1, 10, "已支付", "2026-12-02 08:00:00", "2026-12-02 09:00:00");
        insertOrder(210, 105, 5, 1, 55, "已支付", "2026-12-02 08:00:00", "2026-12-02 09:00:00");
        insertOrder(211, 106, 5, 1, 80, "已支付", "2026-12-01 22:00:00", "2026-12-01 23:59:59");
        insertOrder(212, 106, 5, 1, 90, "已取消", "2026-12-02 08:30:00", "2026-12-02 09:30:00");

        insertTicket(300, 200, 100, 1, 100, "已支付", null, null, null);
        insertTicket(301, 200, 100, 2, 50, "已退票", 50, null, "2026-12-02 10:00:00");
        insertTicket(302, 200, 100, 3, 60, "已检票", null, null, null);
        insertTicket(303, 201, 101, 4, 100, "已退票", 20, "改签", "2026-12-02 12:30:00");
        insertTicket(304, 202, 102, 5, 50, "已支付", null, null, null);
        insertTicket(305, 204, 100, 6, 4, "已退票", 10, "", "2026-12-02 11:00:00");
        insertTicket(306, 204, 100, 7, 6, "已退票", 5, "普通原因", "2026-12-02 12:00:00");
        insertTicket(307, 201, 101, 8, 30, "已退票", 30, "跨边界退票", "2026-12-03 00:00:00");
        for (int i = 0; i < 5; i++) {
            insertTicket(310 + i, 210, 105, 10 + i, 11, i == 0 ? "已完成" : "已支付", null, null, null);
        }
        insertTicket(315, 211, 106, 15, 80, "已支付", null, null, null);
        insertTicket(316, 212, 106, 16, 90, "已支付", null, null, null);
    }
    private void insertUser(int id, String username, String role, String name, String status) {
        jdbc.update("INSERT INTO user (id, username, password, role, name, phone, id_card, status, auth_version, create_time) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, username, "x", role, name, "13800138000", "440100199001010015", status, 0,
                java.sql.Timestamp.valueOf("2026-12-01 00:00:00"));
    }

    private void insertSchedule(
            int id, int routeId, int shipId, String depart, int totalSeats, String status, int deleted) {
        jdbc.update("INSERT INTO schedule (id, route_id, ship_id, depart_time, arrive_time, price, total_seats, sold_seats, status, deleted) VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?, ?)",
                id, routeId, shipId, java.sql.Timestamp.valueOf(depart),
                java.sql.Timestamp.valueOf(depart.replace("T", " ").substring(0, 10) + " 23:59:00"),
                new BigDecimal("10.00"), totalSeats, status, deleted);
    }

    private void insertOrder(
            int id, int scheduleId, int passengerId, int sellerId, int amount, String status,
            String createTime, String payTime) {
        jdbc.update("INSERT INTO orders (id, schedule_id, passenger_id, seller_id, total_amount, status, create_time, pay_time) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                id, scheduleId, passengerId, sellerId, new BigDecimal(amount), status,
                java.sql.Timestamp.valueOf(createTime), java.sql.Timestamp.valueOf(payTime));
    }

    private void insertTicket(
            int id, int orderId, int scheduleId, int seatId, int price, String status,
            Integer refundAmount, String refundReason, String refundTime) {
        jdbc.update("INSERT INTO ticket (id, order_id, schedule_id, seat_id, passenger_name, id_card, phone, price, status, refund_amount, refund_reason, refund_time) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id, orderId, scheduleId, seatId, "乘客" + id, "440100199001010015", "13800138000",
                new BigDecimal(price), status,
                refundAmount == null ? null : new BigDecimal(refundAmount), refundReason,
                refundTime == null ? null : java.sql.Timestamp.valueOf(refundTime));
    }

    private static String databaseViewSql() {
        try {
            Path path = Path.of("..", "database.sql");
            if (!Files.exists(path)) {
                path = Path.of("database.sql");
            }
            String sql = Files.readString(path, StandardCharsets.UTF_8);
            int start = sql.indexOf("CREATE OR REPLACE VIEW v_seller_performance AS");
            int end = sql.indexOf("-- ====================", start);
            if (start < 0 || end < 0) {
                throw new IllegalStateException("database.sql 中找不到 v_seller_performance 原文");
            }
            return sql.substring(start, end).strip();
        } catch (java.io.IOException error) {
            throw new IllegalStateException("无法读取 database.sql", error);
        }
    }
}
