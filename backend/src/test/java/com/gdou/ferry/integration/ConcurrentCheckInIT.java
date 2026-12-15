package com.gdou.ferry.integration;

import com.gdou.ferry.common.LoginUser;
import com.gdou.ferry.dto.CheckInForms;
import com.gdou.ferry.dto.CheckInViews;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import com.gdou.ferry.service.CheckInService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实 MySQL 并发检票与触发器回归。
 *
 * <p>设置 {@code FERRY_IT_DB=1} 后运行；未设置时由类级条件禁用，
 * 普通离线单测不会尝试连接真实数据库。
 */
@EnabledIfEnvironmentVariable(named = "FERRY_IT_DB", matches = "1")
@SpringBootTest(properties = "ferry.remember-me-key=test-remember-me-key-for-checkin-it")
class ConcurrentCheckInIT {

    private static final int THREADS = 6;

    @Autowired
    private CheckInService checkInService;
    @Autowired
    private JdbcTemplate jdbc;

    private Long userId;
    private Long routeId;
    private Long shipId;
    private Long scheduleId;
    private Long orderId;
    private Long ticketId;
    private String sellerUsername;

    @AfterEach
    void cleanup() {
        if (ticketId != null) {
            jdbc.update("delete from check_in where ticket_id = ?", ticketId);
            jdbc.update("delete from ticket where id = ?", ticketId);
        }
        if (orderId != null) {
            jdbc.update("delete from orders where id = ?", orderId);
        }
        if (scheduleId != null) {
            jdbc.update("delete from seat where schedule_id = ?", scheduleId);
            jdbc.update("delete from schedule where id = ?", scheduleId);
        }
        if (routeId != null) {
            jdbc.update("delete from route where id = ?", routeId);
        }
        if (shipId != null) {
            jdbc.update("delete from ship where id = ?", shipId);
        }
        if (userId != null) {
            jdbc.update("delete from user where id = ?", userId);
        }
        ticketId = null;
        orderId = null;
        scheduleId = null;
        routeId = null;
        shipId = null;
        userId = null;
        sellerUsername = null;
    }

    @Test
    void 六线程并发检票同一张票只成功一次其余记录已检票失败() throws Exception {
        preparePaidTicket();
        LoginUser seller = loginUser();

        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        List<Future<CheckInViews.SubmitView>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < THREADS; i++) {
                futures.add(executor.submit(() -> {
                    start.await(20, TimeUnit.SECONDS);
                    return checkInService.submit(
                            new CheckInForms.SubmitRequest(scheduleId, ticketId, null, null, null),
                            seller);
                }));
            }
            start.countDown();

            List<CheckInViews.SubmitView> results = new ArrayList<>();
            for (Future<CheckInViews.SubmitView> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }

            assertEquals(1, results.stream().filter(view -> view.successCount() == 1).count());
            assertEquals(THREADS - 1,
                    results.stream().filter(view -> view.failedCount() == 1).count());
            assertTrue(results.stream()
                    .filter(view -> view.failedCount() == 1)
                    .allMatch(view -> "已检票".equals(view.items().getFirst().failReason())
                            && "已检票".equals(view.items().getFirst().ticketStatus())));
        } finally {
            executor.shutdownNow();
        }

        assertEquals("已检票", jdbc.queryForObject(
                "select status from ticket where id = ?", String.class, ticketId));
        assertEquals("已检票", jdbc.queryForObject(
                "select status from orders where id = ?", String.class, orderId));
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from check_in where ticket_id = ? and status = '成功'",
                Integer.class, ticketId));
        assertEquals(THREADS - 1, jdbc.queryForObject(
                "select count(*) from check_in where ticket_id = ? and status = '失败'",
                Integer.class, ticketId));
    }

    @Test
    void 数据库触发器拒绝同一张票第二次成功记录() {
        preparePaidTicket();
        CheckInViews.SubmitView first = checkInService.submit(
                new CheckInForms.SubmitRequest(scheduleId, ticketId, null, null, null),
                loginUser());
        assertEquals(1, first.successCount());

        DataAccessException error = assertThrows(DataAccessException.class,
                () -> jdbc.update("insert into check_in "
                                + "(ticket_id, seller_id, check_time, status, fail_reason) "
                                + "values (?, ?, now(), '成功', null)",
                        ticketId, userId));

        assertTrue(hasSqlState(error, "45000"),
                "异常 cause 链未包含 SQLSTATE 45000：" + error);
    }

    private void preparePaidTicket() {
        String tag = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String username = "it-chk-" + tag;
        sellerUsername = username;
        jdbc.update("insert into user (username, password, role, name, phone, id_card, status) "
                        + "values (?, 'x', 'SELLER', 'IT检票员', ?, ?, 'ACTIVE')",
                username, phone(), idCard(1));
        userId = jdbc.queryForObject("select id from user where username = ?", Long.class, username);

        String routeName = "IT检票航线" + tag;
        jdbc.update("insert into route (route_name, start_port, end_port, duration_min) "
                + "values (?, '甲港', '乙港', 60)", routeName);
        routeId = jdbc.queryForObject("select id from route where route_name = ?", Long.class, routeName);

        String shipName = "IT检票船" + tag;
        jdbc.update("insert into ship (ship_name, home_port, total_seats, ship_type) values (?, '广州港', 8, '普通船')", shipName);
        shipId = jdbc.queryForObject("select id from ship where ship_name = ?", Long.class, shipName);

        LocalDateTime depart = LocalDateTime.now().plusHours(2);
        jdbc.update("insert into schedule "
                        + "(route_id, ship_id, depart_time, arrive_time, price, total_seats, status) "
                        + "values (?, ?, ?, ?, 100.00, 8, '售票中')",
                routeId, shipId, depart, depart.plusHours(2));
        scheduleId = jdbc.queryForObject(
                "select id from schedule where ship_id = ? order by id desc limit 1",
                Long.class, shipId);

        Long seatId = jdbc.queryForObject(
                "select id from seat where schedule_id = ? order by id limit 1",
                Long.class, scheduleId);

        jdbc.update("insert into orders "
                        + "(schedule_id, passenger_id, seller_id, total_amount, status, pay_time) "
                        + "values (?, ?, ?, 100.00, '已支付', ?)",
                scheduleId, userId, userId, LocalDateTime.now());
        orderId = jdbc.queryForObject(
                "select id from orders where passenger_id = ? order by id desc limit 1",
                Long.class, userId);

        jdbc.update("insert into ticket "
                        + "(order_id, schedule_id, seat_id, passenger_name, id_card, phone, price, status) "
                        + "values (?, ?, ?, 'IT乘客', ?, ?, 100.00, '已支付')",
                orderId, scheduleId, seatId, idCard(2), phone());
        ticketId = jdbc.queryForObject(
                "select id from ticket where order_id = ? order by id desc limit 1",
                Long.class, orderId);
        jdbc.update("update seat set seat_status = '已售', order_id = ?, lock_until = null where id = ?",
                orderId, seatId);
    }

    private LoginUser loginUser() {
        User user = new User();
        user.setId(userId);
        user.setUsername(sellerUsername == null ? "it-chk-" + userId : sellerUsername);
        user.setPassword("x");
        user.setRole(Role.SELLER);
        user.setStatus(UserStatus.ACTIVE);
        return new LoginUser(user);
    }

    private static boolean hasSqlState(Throwable throwable, String sqlState) {
        Throwable current = throwable;
        for (int depth = 0; current != null && depth < 20; depth++) {
            if (current instanceof SQLException sqlException
                    && sqlState.equals(sqlException.getSQLState())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    /** 18 位合法校验位身份证（GB 11643），不同 seed 生成不同号码。 */
    private static String idCard(int seed) {
        String base = "440100" + "19900101" + String.format("%03d", seed);
        int[] weight = { 7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2 };
        String check = "10X98765432";
        int sum = 0;
        for (int i = 0; i < 17; i++) {
            sum += (base.charAt(i) - '0') * weight[i];
        }
        return base + check.charAt(sum % 11);
    }

    private static String phone() {
        return "139" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode() % 100000000));
    }
}
