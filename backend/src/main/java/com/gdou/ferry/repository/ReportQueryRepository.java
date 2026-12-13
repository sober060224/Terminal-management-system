package com.gdou.ferry.repository;

import com.gdou.ferry.dto.PageQuery;
import com.gdou.ferry.dto.ReportViews;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 模块五的只读 native SQL 查询。
 *
 * <p>这里刻意不新增 JPA 实体或 Spring Data 派生查询，避免改变现有
 * {@code ddl-auto=validate} 的映射面；所有查询都通过 EntityManager 执行。
 */
@Repository
public class ReportQueryRepository {

    private static final String SCHEDULE_METRICS = """
            SELECT
                sch.id AS id,
                sch.id AS schedule_id,
                sch.route_id AS route_id,
                COALESCE(NULLIF(TRIM(r.route_name), ''), '未知航线') AS route_name,
                sch.ship_id AS ship_id,
                COALESCE(NULLIF(TRIM(sh.ship_name), ''), '未知船舶') AS ship_name,
                COALESCE(NULLIF(TRIM(sh.ship_type), ''), '未知船型') AS ship_type,
                sch.depart_time AS depart_time,
                sch.status AS schedule_status,
                sch.total_seats AS total_seats,
                (SELECT COUNT(*) FROM ticket tv
                  WHERE tv.schedule_id = sch.id
                    AND tv.status IN ('已支付', '已检票', '已完成')) AS valid_tickets,
                (SELECT COUNT(*) FROM ticket ti
                  WHERE ti.schedule_id = sch.id
                    AND ti.status IN ('已支付', '已检票', '已完成', '已退票')) AS issued_tickets,
                (SELECT COUNT(*) FROM ticket tr
                  WHERE tr.schedule_id = sch.id
                    AND tr.status = '已退票'
                    AND COALESCE(tr.refund_reason, '') <> '改签') AS refunded_tickets,
                (SELECT COALESCE(SUM(o.total_amount), 0)
                   FROM orders o
                  WHERE o.schedule_id = sch.id
                    AND o.pay_time IS NOT NULL
                    AND o.status <> '已取消') AS order_net_revenue
            FROM schedule sch
            LEFT JOIN route r ON r.id = sch.route_id
            LEFT JOIN ship sh ON sh.id = sch.ship_id
            WHERE sch.deleted = 0
              AND sch.status NOT IN ('待发布', '已取消')
              AND sch.depart_time >= :startAt
              AND sch.depart_time < :endExclusive
            """;

    private final EntityManager entityManager;

    public ReportQueryRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public OverviewAggregate overview(LocalDateTime startAt, LocalDateTime endExclusive) {
        Query paid = windowQuery("""
                SELECT COUNT(*), COALESCE(SUM(o.total_amount), 0)
                  FROM orders o
                 WHERE o.pay_time IS NOT NULL
                   AND o.status <> '已取消'
                   AND o.pay_time >= :startAt
                   AND o.pay_time < :endExclusive
                """, startAt, endExclusive);
        Object[] paidRow = (Object[]) paid.getSingleResult();

        Query tickets = windowQuery("""
                SELECT
                    COALESCE(SUM(CASE WHEN t.status IN ('已支付', '已检票', '已完成') THEN 1 ELSE 0 END), 0),
                    COALESCE(SUM(CASE WHEN t.status IN ('已支付', '已检票', '已完成', '已退票') THEN 1 ELSE 0 END), 0)
                  FROM ticket t
                  JOIN orders o ON o.id = t.order_id
                 WHERE o.pay_time IS NOT NULL
                   AND o.status <> '已取消'
                   AND o.pay_time >= :startAt
                   AND o.pay_time < :endExclusive
                """, startAt, endExclusive);
        Object[] ticketRow = (Object[]) tickets.getSingleResult();

        Query refunds = windowQuery("""
                SELECT COUNT(*), COALESCE(SUM(COALESCE(t.refund_amount, 0)), 0)
                  FROM ticket t
                 WHERE t.status = '已退票'
                   AND COALESCE(t.refund_reason, '') <> '改签'
                   AND t.refund_time IS NOT NULL
                   AND t.refund_time >= :startAt
                   AND t.refund_time < :endExclusive
                """, startAt, endExclusive);
        Object[] refundRow = (Object[]) refunds.getSingleResult();

        Query schedules = windowQuery("""
                SELECT COUNT(*),
                       COALESCE(SUM(s.total_seats), 0),
                       COALESCE(SUM(s.valid_tickets), 0),
                       COALESCE(SUM(CASE WHEN s.total_seats > 0
                                           AND s.valid_tickets * 2 < s.total_seats
                                         THEN 1 ELSE 0 END), 0)
                  FROM (
                """ + SCHEDULE_METRICS + """
                  ) s
                """, startAt, endExclusive);
        Object[] scheduleRow = (Object[]) schedules.getSingleResult();

        return new OverviewAggregate(
                toLong(paidRow[0]), toBigDecimal(paidRow[1]),
                toLong(ticketRow[0]), toLong(ticketRow[1]),
                toLong(refundRow[0]), toBigDecimal(refundRow[1]),
                toLong(scheduleRow[0]), toLong(scheduleRow[1]),
                toLong(scheduleRow[2]), toLong(scheduleRow[3]));
    }
    public List<ReportViews.SalesTrendItem> salesTrend(LocalDateTime startAt, LocalDateTime endExclusive) {
        Map<LocalDate, SalesDay> days = new TreeMap<>();

        Query orderTotals = windowQuery("""
                SELECT CAST(o.pay_time AS DATE) AS bucket_date,
                       COALESCE(SUM(o.total_amount), 0) AS net_revenue
                  FROM orders o
                 WHERE o.pay_time IS NOT NULL
                   AND o.status <> '已取消'
                   AND o.pay_time >= :startAt
                   AND o.pay_time < :endExclusive
                 GROUP BY CAST(o.pay_time AS DATE)
                """, startAt, endExclusive);
        for (Object raw : orderTotals.getResultList()) {
            Object[] row = (Object[]) raw;
            LocalDate date = toLocalDate(row[0]);
            days.merge(date, new SalesDay(date, 0, 0, 0, toBigDecimal(row[1])), SalesDay::merge);
        }

        Query ticketTotals = windowQuery("""
                SELECT CAST(o.pay_time AS DATE) AS bucket_date,
                       COALESCE(SUM(CASE WHEN t.status IN ('已支付', '已检票', '已完成') THEN 1 ELSE 0 END), 0),
                       COALESCE(SUM(CASE WHEN t.status IN ('已支付', '已检票', '已完成', '已退票') THEN 1 ELSE 0 END), 0)
                  FROM ticket t
                  JOIN orders o ON o.id = t.order_id
                 WHERE o.pay_time IS NOT NULL
                   AND o.status <> '已取消'
                   AND o.pay_time >= :startAt
                   AND o.pay_time < :endExclusive
                 GROUP BY CAST(o.pay_time AS DATE)
                """, startAt, endExclusive);
        for (Object raw : ticketTotals.getResultList()) {
            Object[] row = (Object[]) raw;
            LocalDate date = toLocalDate(row[0]);
            days.merge(date, new SalesDay(date, toLong(row[1]), toLong(row[2]), 0, BigDecimal.ZERO),
                    SalesDay::merge);
        }

        Query refundTotals = windowQuery("""
                SELECT CAST(t.refund_time AS DATE) AS bucket_date, COUNT(*)
                  FROM ticket t
                 WHERE t.status = '已退票'
                   AND COALESCE(t.refund_reason, '') <> '改签'
                   AND t.refund_time IS NOT NULL
                   AND t.refund_time >= :startAt
                   AND t.refund_time < :endExclusive
                 GROUP BY CAST(t.refund_time AS DATE)
                """, startAt, endExclusive);
        for (Object raw : refundTotals.getResultList()) {
            Object[] row = (Object[]) raw;
            LocalDate date = toLocalDate(row[0]);
            days.merge(date, new SalesDay(date, 0, 0, toLong(row[1]), BigDecimal.ZERO), SalesDay::merge);
        }

        return days.values().stream()
                .map(day -> new ReportViews.SalesTrendItem("", day.date(), day.date(),
                        day.validTickets(), day.issuedTickets(), day.refundedTickets(), day.netRevenue()))
                .toList();
    }

    public List<ReportViews.RouteSalesItem> salesByRoute(LocalDateTime startAt, LocalDateTime endExclusive) {
        Query query = windowQuery("""
                SELECT s.route_id, s.route_name, COUNT(*),
                       COALESCE(SUM(s.total_seats), 0),
                       COALESCE(SUM(s.valid_tickets), 0),
                       COALESCE(SUM(s.issued_tickets), 0),
                       COALESCE(SUM(s.refunded_tickets), 0),
                       COALESCE(SUM(s.order_net_revenue), 0)
                  FROM (
                """ + SCHEDULE_METRICS + """
                  ) s
                 GROUP BY s.route_id, s.route_name
                """, startAt, endExclusive);
        List<ReportViews.RouteSalesItem> result = new ArrayList<>();
        for (Object raw : query.getResultList()) {
            Object[] row = (Object[]) raw;
            result.add(new ReportViews.RouteSalesItem(
                    toLong(row[0]), (String) row[1], toLong(row[2]), toLong(row[3]), toLong(row[4]),
                    toLong(row[5]), toLong(row[6]), toBigDecimal(row[7])));
        }
        result.sort((a, b) -> {
            int cmp = Long.compare(b.validTickets(), a.validTickets());
            if (cmp != 0) {
                return cmp;
            }
            cmp = b.orderNetRevenue().compareTo(a.orderNetRevenue());
            return cmp != 0 ? cmp : Long.compare(a.routeId(), b.routeId());
        });
        return result;
    }

    public PageSlice<ScheduleSalesRow> salesSchedules(
            LocalDateTime startAt, LocalDateTime endExclusive, PageQuery pageQuery) {
        long total = count("SELECT COUNT(*) FROM (" + SCHEDULE_METRICS + ") s",
                startAt, endExclusive);
        long offset = (long) (pageQuery.page() - 1) * pageQuery.size();
        if (offset >= total) {
            return new PageSlice<>(total, List.of());
        }
        Query query = windowQuery("""
                SELECT s.schedule_id, s.route_id, s.route_name, s.ship_id, s.ship_name,
                       s.ship_type, s.depart_time, s.schedule_status, s.total_seats,
                       s.valid_tickets, s.issued_tickets, s.refunded_tickets, s.order_net_revenue
                  FROM (
                """ + SCHEDULE_METRICS + """
                  ) s
                 ORDER BY s.depart_time DESC, s.schedule_id DESC
                """, startAt, endExclusive);
        query.setFirstResult(Math.toIntExact(offset));
        query.setMaxResults(pageQuery.size());
        return new PageSlice<>(total, mapSalesSchedules(query.getResultList()));
    }

    public List<ScheduleSalesRow> salesSchedules(LocalDateTime startAt, LocalDateTime endExclusive) {
        Query query = windowQuery("""
                SELECT s.schedule_id, s.route_id, s.route_name, s.ship_id, s.ship_name,
                       s.ship_type, s.depart_time, s.schedule_status, s.total_seats,
                       s.valid_tickets, s.issued_tickets, s.refunded_tickets, s.order_net_revenue
                  FROM (
                """ + SCHEDULE_METRICS + """
                  ) s
                 ORDER BY s.depart_time DESC, s.schedule_id DESC
                """, startAt, endExclusive);
        return mapSalesSchedules(query.getResultList());
    }
    public OccupancyAggregate occupancyAggregate(
            LocalDateTime startAt, LocalDateTime endExclusive, boolean onlyLowOccupancy) {
        Query query = windowQuery("""
                SELECT COUNT(*),
                       COALESCE(SUM(s.total_seats), 0),
                       COALESCE(SUM(s.valid_tickets), 0),
                       COALESCE(SUM(CASE WHEN s.total_seats > 0
                                           AND s.valid_tickets * 2 < s.total_seats
                                         THEN 1 ELSE 0 END), 0)
                  FROM (
                """ + SCHEDULE_METRICS + """
                  ) s
                """ + lowOccupancyWhere(onlyLowOccupancy), startAt, endExclusive);
        Object[] row = (Object[]) query.getSingleResult();
        return new OccupancyAggregate(toLong(row[0]), toLong(row[1]), toLong(row[2]), toLong(row[3]));
    }

    public PageSlice<OccupancyScheduleRow> occupancySchedules(
            LocalDateTime startAt, LocalDateTime endExclusive, String sort,
            boolean onlyLowOccupancy, PageQuery pageQuery) {
        String where = lowOccupancyWhere(onlyLowOccupancy);
        long total = count("SELECT COUNT(*) FROM (" + SCHEDULE_METRICS + ") s" + where,
                startAt, endExclusive);
        long offset = (long) (pageQuery.page() - 1) * pageQuery.size();
        if (offset >= total) {
            return new PageSlice<>(total, List.of());
        }
        Query query = windowQuery("""
                SELECT s.schedule_id, s.route_id, s.route_name, s.ship_id, s.ship_name,
                       s.ship_type, s.depart_time, s.schedule_status, s.total_seats, s.valid_tickets
                  FROM (
                """ + SCHEDULE_METRICS + """
                  ) s
                """ + where + occupancyOrderBy(sort), startAt, endExclusive);
        query.setFirstResult(Math.toIntExact(offset));
        query.setMaxResults(pageQuery.size());
        return new PageSlice<>(total, mapOccupancySchedules(query.getResultList()));
    }

    public List<OccupancyScheduleRow> occupancySchedules(
            LocalDateTime startAt, LocalDateTime endExclusive, String sort, boolean onlyLowOccupancy) {
        Query query = windowQuery("""
                SELECT s.schedule_id, s.route_id, s.route_name, s.ship_id, s.ship_name,
                       s.ship_type, s.depart_time, s.schedule_status, s.total_seats, s.valid_tickets
                  FROM (
                """ + SCHEDULE_METRICS + """
                  ) s
                """ + lowOccupancyWhere(onlyLowOccupancy) + occupancyOrderBy(sort), startAt, endExclusive);
        return mapOccupancySchedules(query.getResultList());
    }

    public List<RouteOccupancyRow> occupancyByRoute(
            LocalDateTime startAt, LocalDateTime endExclusive, boolean onlyLowOccupancy) {
        Query query = windowQuery("""
                SELECT s.route_id, s.route_name, COUNT(*),
                       COALESCE(SUM(s.total_seats), 0),
                       COALESCE(SUM(s.valid_tickets), 0),
                       COALESCE(SUM(CASE WHEN s.total_seats > 0
                                           AND s.valid_tickets * 2 < s.total_seats
                                         THEN 1 ELSE 0 END), 0)
                  FROM (
                """ + SCHEDULE_METRICS + """
                  ) s
                """ + lowOccupancyWhere(onlyLowOccupancy) + """
                 GROUP BY s.route_id, s.route_name
                """, startAt, endExclusive);
        List<RouteOccupancyRow> rows = new ArrayList<>();
        for (Object raw : query.getResultList()) {
            Object[] row = (Object[]) raw;
            rows.add(new RouteOccupancyRow(toLong(row[0]), (String) row[1], toLong(row[2]),
                    toLong(row[3]), toLong(row[4]), toLong(row[5])));
        }
        return rows;
    }

    public List<TimeSlotAggregate> occupancyByTimeSlot(
            LocalDateTime startAt, LocalDateTime endExclusive, boolean onlyLowOccupancy) {
        Query query = windowQuery("""
                SELECT EXTRACT(HOUR FROM s.depart_time), COUNT(*),
                       COALESCE(SUM(s.total_seats), 0),
                       COALESCE(SUM(s.valid_tickets), 0),
                       COALESCE(SUM(CASE WHEN s.total_seats > 0
                                           AND s.valid_tickets * 2 < s.total_seats
                                         THEN 1 ELSE 0 END), 0)
                  FROM (
                """ + SCHEDULE_METRICS + """
                  ) s
                """ + lowOccupancyWhere(onlyLowOccupancy) + """
                 GROUP BY EXTRACT(HOUR FROM s.depart_time)
                """, startAt, endExclusive);
        List<TimeSlotAggregate> rows = new ArrayList<>();
        for (Object raw : query.getResultList()) {
            Object[] row = (Object[]) raw;
            rows.add(new TimeSlotAggregate(toInt(row[0]), toLong(row[1]), toLong(row[2]),
                    toLong(row[3]), toLong(row[4])));
        }
        return rows;
    }
    public RevenueAggregate revenueTotals(LocalDateTime startAt, LocalDateTime endExclusive) {
        Query paid = windowQuery("""
                SELECT COUNT(*), COALESCE(SUM(o.total_amount), 0)
                  FROM orders o
                 WHERE o.pay_time IS NOT NULL
                   AND o.status <> '已取消'
                   AND o.pay_time >= :startAt
                   AND o.pay_time < :endExclusive
                """, startAt, endExclusive);
        Object[] paidRow = (Object[]) paid.getSingleResult();

        Query tickets = windowQuery("""
                SELECT COALESCE(SUM(CASE WHEN t.status IN ('已支付', '已检票', '已完成', '已退票')
                                         THEN 1 ELSE 0 END), 0)
                  FROM ticket t
                  JOIN orders o ON o.id = t.order_id
                 WHERE o.pay_time IS NOT NULL
                   AND o.status <> '已取消'
                   AND o.pay_time >= :startAt
                   AND o.pay_time < :endExclusive
                """, startAt, endExclusive);
        Object ticketCount = tickets.getSingleResult();

        Query refunds = windowQuery("""
                SELECT COUNT(*), COALESCE(SUM(COALESCE(t.refund_amount, 0)), 0)
                  FROM ticket t
                 WHERE t.status = '已退票'
                   AND COALESCE(t.refund_reason, '') <> '改签'
                   AND t.refund_time IS NOT NULL
                   AND t.refund_time >= :startAt
                   AND t.refund_time < :endExclusive
                """, startAt, endExclusive);
        Object[] refundRow = (Object[]) refunds.getSingleResult();
        return new RevenueAggregate(toLong(paidRow[0]), toLong(ticketCount), toLong(refundRow[0]),
                toBigDecimal(paidRow[1]), toBigDecimal(refundRow[1]));
    }

    public List<ReportViews.RevenueTrendItem> revenueTrend(
            LocalDateTime startAt, LocalDateTime endExclusive) {
        Map<LocalDate, RevenueDay> days = new TreeMap<>();
        Query orders = windowQuery("""
                SELECT CAST(o.pay_time AS DATE), COALESCE(SUM(o.total_amount), 0)
                  FROM orders o
                 WHERE o.pay_time IS NOT NULL
                   AND o.status <> '已取消'
                   AND o.pay_time >= :startAt
                   AND o.pay_time < :endExclusive
                 GROUP BY CAST(o.pay_time AS DATE)
                """, startAt, endExclusive);
        for (Object raw : orders.getResultList()) {
            Object[] row = (Object[]) raw;
            LocalDate date = toLocalDate(row[0]);
            days.merge(date, new RevenueDay(date, toBigDecimal(row[1]), BigDecimal.ZERO, 0),
                    RevenueDay::merge);
        }

        Query refunds = windowQuery("""
                SELECT CAST(t.refund_time AS DATE), COUNT(*),
                       COALESCE(SUM(COALESCE(t.refund_amount, 0)), 0)
                  FROM ticket t
                 WHERE t.status = '已退票'
                   AND COALESCE(t.refund_reason, '') <> '改签'
                   AND t.refund_time IS NOT NULL
                   AND t.refund_time >= :startAt
                   AND t.refund_time < :endExclusive
                 GROUP BY CAST(t.refund_time AS DATE)
                """, startAt, endExclusive);
        for (Object raw : refunds.getResultList()) {
            Object[] row = (Object[]) raw;
            LocalDate date = toLocalDate(row[0]);
            days.merge(date, new RevenueDay(date, BigDecimal.ZERO, toBigDecimal(row[2]), toLong(row[1])),
                    RevenueDay::merge);
        }
        return days.values().stream()
                .map(day -> new ReportViews.RevenueTrendItem("", day.date(), day.date(),
                        day.netRevenue(), day.refundLoss(), day.refundedTickets()))
                .toList();
    }

    public List<ReportViews.RouteRevenueItem> revenueByRoute(
            LocalDateTime startAt, LocalDateTime endExclusive) {
        Query query = windowQuery("""
                SELECT sch.route_id,
                       COALESCE(NULLIF(TRIM(r.route_name), ''), '未知航线') AS route_name,
                       COUNT(o.id), COALESCE(SUM(o.total_amount), 0)
                  FROM orders o
                  LEFT JOIN schedule sch ON sch.id = o.schedule_id
                  LEFT JOIN route r ON r.id = sch.route_id
                 WHERE o.pay_time IS NOT NULL
                   AND o.status <> '已取消'
                   AND o.pay_time >= :startAt
                   AND o.pay_time < :endExclusive
                 GROUP BY sch.route_id, COALESCE(NULLIF(TRIM(r.route_name), ''), '未知航线')
                """, startAt, endExclusive);
        List<ReportViews.RouteRevenueItem> rows = new ArrayList<>();
        for (Object raw : query.getResultList()) {
            Object[] row = (Object[]) raw;
            rows.add(new ReportViews.RouteRevenueItem(toLong(row[0]), (String) row[1],
                    toLong(row[2]), toBigDecimal(row[3]), BigDecimal.ZERO));
        }
        return rows;
    }

    public List<ReportViews.ShipTypeRevenueItem> revenueByShipType(
            LocalDateTime startAt, LocalDateTime endExclusive) {
        Query query = windowQuery("""
                SELECT COALESCE(NULLIF(TRIM(sh.ship_type), ''), '未知船型') AS ship_type,
                       COUNT(o.id), COALESCE(SUM(o.total_amount), 0)
                  FROM orders o
                  LEFT JOIN schedule sch ON sch.id = o.schedule_id
                  LEFT JOIN ship sh ON sh.id = sch.ship_id
                 WHERE o.pay_time IS NOT NULL
                   AND o.status <> '已取消'
                   AND o.pay_time >= :startAt
                   AND o.pay_time < :endExclusive
                 GROUP BY COALESCE(NULLIF(TRIM(sh.ship_type), ''), '未知船型')
                """, startAt, endExclusive);
        List<ReportViews.ShipTypeRevenueItem> rows = new ArrayList<>();
        for (Object raw : query.getResultList()) {
            Object[] row = (Object[]) raw;
            rows.add(new ReportViews.ShipTypeRevenueItem((String) row[0], toLong(row[1]),
                    toBigDecimal(row[2]), BigDecimal.ZERO));
        }
        return rows;
    }

    public List<ReportViews.RefundReasonItem> refundReasons(
            LocalDateTime startAt, LocalDateTime endExclusive) {
        Query query = windowQuery("""
                SELECT CASE WHEN t.refund_reason IS NULL OR TRIM(t.refund_reason) = ''
                            THEN '未填写原因'
                            ELSE TRIM(t.refund_reason) END AS reason,
                       COUNT(*), COALESCE(SUM(COALESCE(t.refund_amount, 0)), 0)
                  FROM ticket t
                 WHERE t.status = '已退票'
                   AND COALESCE(t.refund_reason, '') <> '改签'
                   AND t.refund_time IS NOT NULL
                   AND t.refund_time >= :startAt
                   AND t.refund_time < :endExclusive
                 GROUP BY CASE WHEN t.refund_reason IS NULL OR TRIM(t.refund_reason) = ''
                               THEN '未填写原因'
                               ELSE TRIM(t.refund_reason) END
                """, startAt, endExclusive);
        List<ReportViews.RefundReasonItem> rows = new ArrayList<>();
        for (Object raw : query.getResultList()) {
            Object[] row = (Object[]) raw;
            rows.add(new ReportViews.RefundReasonItem((String) row[0], toLong(row[1]),
                    toBigDecimal(row[2])));
        }
        rows.sort((a, b) -> {
            int cmp = b.refundLoss().compareTo(a.refundLoss());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Long.compare(b.refundedTickets(), a.refundedTickets());
            return cmp != 0 ? cmp : a.reason().compareTo(b.reason());
        });
        return rows;
    }
    public List<ReportViews.SellerPerformanceItem> sellerPerformanceAll() {
        Query view = entityManager.createNativeQuery("""
                SELECT seller_id, seller_name, total_orders, total_tickets, total_revenue
                  FROM v_seller_performance
                """);
        Map<Long, ReportViews.SellerPerformanceItem> rows = new HashMap<>();
        for (Object raw : view.getResultList()) {
            Object[] row = (Object[]) raw;
            Long id = toLong(row[0]);
            rows.put(id, new ReportViews.SellerPerformanceItem(
                    id, null, (String) row[1], null, null,
                    toLong(row[2]), toLong(row[3]), 0, toBigDecimal(row[4])));
        }

        Query valid = entityManager.createNativeQuery("""
                SELECT o.seller_id, COUNT(*)
                  FROM ticket t
                  JOIN orders o ON o.id = t.order_id
                 WHERE o.seller_id IS NOT NULL
                   AND t.status IN ('已支付', '已检票', '已完成')
                 GROUP BY o.seller_id
                """);
        for (Object raw : valid.getResultList()) {
            Object[] row = (Object[]) raw;
            Long id = toLong(row[0]);
            ReportViews.SellerPerformanceItem current = rows.get(id);
            if (current != null) {
                rows.put(id, new ReportViews.SellerPerformanceItem(
                        current.sellerId(), current.username(), current.sellerName(), current.role(), current.status(),
                        current.totalOrders(), current.totalTickets(), toLong(row[1]), current.totalRevenue()));
            }
        }
        return new ArrayList<>(rows.values());
    }

    public List<ReportViews.SellerPerformanceItem> sellerPerformanceFiltered(
            LocalDateTime startAt, LocalDateTime endExclusive) {
        Query query = windowQuery("""
                SELECT u.id, u.name,
                       (SELECT COUNT(*) FROM orders o1
                         WHERE o1.seller_id = u.id
                           AND o1.create_time >= :startAt
                           AND o1.create_time < :endExclusive),
                       (SELECT COUNT(*) FROM ticket t2
                          JOIN orders o2 ON o2.id = t2.order_id
                         WHERE o2.seller_id = u.id
                           AND o2.pay_time >= :startAt
                           AND o2.pay_time < :endExclusive
                           AND o2.status <> '已取消'
                           AND t2.status IN ('已支付', '已检票', '已完成', '已退票')),
                       (SELECT COUNT(*) FROM ticket t4
                          JOIN orders o4 ON o4.id = t4.order_id
                         WHERE o4.seller_id = u.id
                           AND o4.pay_time >= :startAt
                           AND o4.pay_time < :endExclusive
                           AND o4.status <> '已取消'
                           AND t4.status IN ('已支付', '已检票', '已完成')),
                       (SELECT COALESCE(SUM(o3.total_amount), 0)
                          FROM orders o3
                         WHERE o3.seller_id = u.id
                           AND o3.pay_time >= :startAt
                           AND o3.pay_time < :endExclusive
                           AND o3.status <> '已取消')
                  FROM user u
                 WHERE u.role = 'SELLER'
                    OR EXISTS (SELECT 1 FROM orders ox WHERE ox.seller_id = u.id)
                """, startAt, endExclusive);
        return mapSellerRows(query.getResultList());
    }

    public ReportViews.SellerPerformanceItem sellerPerformanceAll(Long sellerId) {
        Query query = entityManager.createNativeQuery("""
                SELECT seller_id, seller_name, total_orders, total_tickets, total_revenue
                  FROM v_seller_performance
                 WHERE seller_id = :sellerId
                """);
        query.setParameter("sellerId", sellerId);
        List<?> rows = query.getResultList();
        if (rows.isEmpty()) {
            return null;
        }
        Object[] row = (Object[]) rows.getFirst();
        Long id = toLong(row[0]);
        Query valid = entityManager.createNativeQuery("""
                SELECT COUNT(*)
                  FROM ticket t
                  JOIN orders o ON o.id = t.order_id
                 WHERE o.seller_id = :sellerId
                   AND t.status IN ('已支付', '已检票', '已完成')
                """);
        valid.setParameter("sellerId", sellerId);
        return new ReportViews.SellerPerformanceItem(
                id, null, (String) row[1], null, null,
                toLong(row[2]), toLong(row[3]), toLong(valid.getSingleResult()), toBigDecimal(row[4]));
    }

    public ReportViews.SellerPerformanceItem sellerPerformanceFiltered(
            Long sellerId, LocalDateTime startAt, LocalDateTime endExclusive) {
        Query query = windowQuery("""
                SELECT u.id, u.name,
                       (SELECT COUNT(*) FROM orders o1
                         WHERE o1.seller_id = u.id
                           AND o1.create_time >= :startAt
                           AND o1.create_time < :endExclusive),
                       (SELECT COUNT(*) FROM ticket t2
                          JOIN orders o2 ON o2.id = t2.order_id
                         WHERE o2.seller_id = u.id
                           AND o2.pay_time >= :startAt
                           AND o2.pay_time < :endExclusive
                           AND o2.status <> '已取消'
                           AND t2.status IN ('已支付', '已检票', '已完成', '已退票')),
                       (SELECT COUNT(*) FROM ticket t4
                          JOIN orders o4 ON o4.id = t4.order_id
                         WHERE o4.seller_id = u.id
                           AND o4.pay_time >= :startAt
                           AND o4.pay_time < :endExclusive
                           AND o4.status <> '已取消'
                           AND t4.status IN ('已支付', '已检票', '已完成')),
                       (SELECT COALESCE(SUM(o3.total_amount), 0)
                          FROM orders o3
                         WHERE o3.seller_id = u.id
                           AND o3.pay_time >= :startAt
                           AND o3.pay_time < :endExclusive
                           AND o3.status <> '已取消')
                  FROM user u
                 WHERE u.id = :sellerId
                """, startAt, endExclusive);
        query.setParameter("sellerId", sellerId);
        List<?> rows = query.getResultList();
        if (rows.isEmpty()) {
            return null;
        }
        Object[] row = (Object[]) rows.getFirst();
        return new ReportViews.SellerPerformanceItem(
                toLong(row[0]), null, (String) row[1], null, null,
                toLong(row[2]), toLong(row[3]), toLong(row[4]), toBigDecimal(row[5]));
    }

    public List<SellerDailyRow> sellerDailyTrend(
            Long sellerId, LocalDateTime startAt, LocalDateTime endExclusive) {
        Map<LocalDate, SellerDay> days = new TreeMap<>();
        Query orders = windowQuery("""
                SELECT CAST(o.pay_time AS DATE), COUNT(*), COALESCE(SUM(o.total_amount), 0)
                  FROM orders o
                 WHERE o.seller_id = :sellerId
                   AND o.pay_time IS NOT NULL
                   AND o.status <> '已取消'
                   AND o.pay_time >= :startAt
                   AND o.pay_time < :endExclusive
                 GROUP BY CAST(o.pay_time AS DATE)
                """, startAt, endExclusive);
        orders.setParameter("sellerId", sellerId);
        for (Object raw : orders.getResultList()) {
            Object[] row = (Object[]) raw;
            LocalDate date = toLocalDate(row[0]);
            days.merge(date, new SellerDay(date, toLong(row[1]), 0, 0, toBigDecimal(row[2])),
                    SellerDay::merge);
        }

        Query tickets = windowQuery("""
                SELECT CAST(o.pay_time AS DATE),
                       COALESCE(SUM(CASE WHEN t.status IN ('已支付', '已检票', '已完成', '已退票')
                                         THEN 1 ELSE 0 END), 0),
                       COALESCE(SUM(CASE WHEN t.status IN ('已支付', '已检票', '已完成')
                                         THEN 1 ELSE 0 END), 0)
                  FROM ticket t
                  JOIN orders o ON o.id = t.order_id
                 WHERE o.seller_id = :sellerId
                   AND o.pay_time IS NOT NULL
                   AND o.status <> '已取消'
                   AND o.pay_time >= :startAt
                   AND o.pay_time < :endExclusive
                 GROUP BY CAST(o.pay_time AS DATE)
                """, startAt, endExclusive);
        tickets.setParameter("sellerId", sellerId);
        for (Object raw : tickets.getResultList()) {
            Object[] row = (Object[]) raw;
            LocalDate date = toLocalDate(row[0]);
            days.merge(date, new SellerDay(date, 0, toLong(row[1]), toLong(row[2]), BigDecimal.ZERO),
                    SellerDay::merge);
        }
        return days.values().stream()
                .map(day -> new SellerDailyRow(day.date(), day.paidOrderCount(), day.issuedTickets(),
                        day.validTickets(), day.netRevenue()))
                .toList();
    }
    private List<ScheduleSalesRow> mapSalesSchedules(List<?> rows) {
        List<ScheduleSalesRow> result = new ArrayList<>();
        for (Object raw : rows) {
            Object[] row = (Object[]) raw;
            result.add(new ScheduleSalesRow(toLong(row[0]), toLong(row[1]), (String) row[2],
                    toLong(row[3]), (String) row[4], (String) row[5], toLocalDateTime(row[6]),
                    (String) row[7], toInt(row[8]), toLong(row[9]), toLong(row[10]), toLong(row[11]),
                    toBigDecimal(row[12])));
        }
        return result;
    }

    private List<OccupancyScheduleRow> mapOccupancySchedules(List<?> rows) {
        List<OccupancyScheduleRow> result = new ArrayList<>();
        for (Object raw : rows) {
            Object[] row = (Object[]) raw;
            result.add(new OccupancyScheduleRow(toLong(row[0]), toLong(row[1]), (String) row[2],
                    toLong(row[3]), (String) row[4], (String) row[5], toLocalDateTime(row[6]),
                    (String) row[7], toInt(row[8]), toLong(row[9])));
        }
        return result;
    }

    private List<ReportViews.SellerPerformanceItem> mapSellerRows(List<?> rows) {
        List<ReportViews.SellerPerformanceItem> result = new ArrayList<>();
        for (Object raw : rows) {
            Object[] row = (Object[]) raw;
            result.add(new ReportViews.SellerPerformanceItem(toLong(row[0]), null, (String) row[1],
                    null, null, toLong(row[2]), toLong(row[3]), toLong(row[4]), toBigDecimal(row[5])));
        }
        return result;
    }

    private Query windowQuery(String sql, LocalDateTime startAt, LocalDateTime endExclusive) {
        Query query = entityManager.createNativeQuery(sql);
        query.setParameter("startAt", startAt);
        query.setParameter("endExclusive", endExclusive);
        return query;
    }

    private long count(String sql, LocalDateTime startAt, LocalDateTime endExclusive) {
        return toLong(windowQuery(sql, startAt, endExclusive).getSingleResult());
    }

    private static String lowOccupancyWhere(boolean onlyLowOccupancy) {
        return onlyLowOccupancy
                ? " WHERE s.total_seats > 0 AND s.valid_tickets * 2 < s.total_seats"
                : "";
    }

    private static String occupancyOrderBy(String sort) {
        return "desc".equalsIgnoreCase(sort)
                ? " ORDER BY CASE WHEN s.total_seats <= 0 THEN 0.0 ELSE (s.valid_tickets * 1.000000 / s.total_seats) END DESC, s.valid_tickets DESC, s.depart_time DESC, s.id DESC"
                : " ORDER BY CASE WHEN s.total_seats <= 0 THEN 0.0 ELSE (s.valid_tickets * 1.000000 / s.total_seats) END ASC, s.valid_tickets ASC, s.depart_time DESC, s.id DESC";
    }

    private static long toLong(Object value) {
        if (value == null) {
            return 0L;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(value.toString());
    }

    private static int toInt(Object value) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        return Integer.parseInt(value.toString());
    }

    private static BigDecimal toBigDecimal(Object value) {
        if (value == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.setScale(2, RoundingMode.HALF_UP);
        }
        if (value instanceof Number number) {
            return new BigDecimal(number.toString()).setScale(2, RoundingMode.HALF_UP);
        }
        return new BigDecimal(value.toString()).setScale(2, RoundingMode.HALF_UP);
    }

    private static LocalDate toLocalDate(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate();
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.toLocalDate();
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime().toLocalDate();
        }
        if (value instanceof CharSequence text) {
            return LocalDate.parse(text.toString().substring(0, 10));
        }
        throw new IllegalStateException("不支持的日期类型: " + value.getClass().getName());
    }

    private static LocalDateTime toLocalDateTime(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime;
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toLocalDateTime();
        }
        if (value instanceof CharSequence text) {
            return LocalDateTime.parse(text.toString().replace(' ', 'T'));
        }
        throw new IllegalStateException("不支持的日期时间类型: " + value.getClass().getName());
    }

    public record OverviewAggregate(
            long paidOrderCount, BigDecimal netRevenue, long validTickets, long issuedTickets,
            long refundedTickets, BigDecimal refundLoss, long scheduleCount, long totalSeats,
            long scheduleValidTickets, long lowOccupancyCount) {
    }

    public record PageSlice<T>(long total, List<T> items) {
    }

    public record ScheduleSalesRow(
            Long scheduleId, Long routeId, String routeName, Long shipId, String shipName,
            String shipType, LocalDateTime departTime, String status, int totalSeats,
            long validTickets, long issuedTickets, long refundedTickets, BigDecimal orderNetRevenue) {
    }

    public record OccupancyScheduleRow(
            Long scheduleId, Long routeId, String routeName, Long shipId, String shipName,
            String shipType, LocalDateTime departTime, String status, int totalSeats,
            long validTickets) {
    }

    public record OccupancyAggregate(
            long scheduleCount, long totalSeats, long validTickets, long lowOccupancyCount) {
    }

    public record RouteOccupancyRow(
            Long routeId, String routeName, long scheduleCount, long totalSeats,
            long validTickets, long lowOccupancyCount) {
    }

    public record TimeSlotAggregate(
            int hour, long scheduleCount, long totalSeats, long validTickets, long lowOccupancyCount) {
    }

    public record RevenueAggregate(
            long paidOrderCount, long issuedTickets, long refundedTickets,
            BigDecimal netRevenue, BigDecimal refundLoss) {
    }

    public record SellerDailyRow(
            LocalDate date, long paidOrderCount, long issuedTickets, long validTickets,
            BigDecimal netRevenue) {
    }

    private record SalesDay(
            LocalDate date, long validTickets, long issuedTickets, long refundedTickets,
            BigDecimal netRevenue) {
        private SalesDay merge(SalesDay other) {
            return new SalesDay(date, validTickets + other.validTickets,
                    issuedTickets + other.issuedTickets, refundedTickets + other.refundedTickets,
                    netRevenue.add(other.netRevenue).setScale(2, RoundingMode.HALF_UP));
        }
    }

    private record RevenueDay(
            LocalDate date, BigDecimal netRevenue, BigDecimal refundLoss, long refundedTickets) {
        private RevenueDay merge(RevenueDay other) {
            return new RevenueDay(date,
                    netRevenue.add(other.netRevenue).setScale(2, RoundingMode.HALF_UP),
                    refundLoss.add(other.refundLoss).setScale(2, RoundingMode.HALF_UP),
                    refundedTickets + other.refundedTickets);
        }
    }

    private record SellerDay(
            LocalDate date, long paidOrderCount, long issuedTickets, long validTickets,
            BigDecimal netRevenue) {
        private SellerDay merge(SellerDay other) {
            return new SellerDay(date, paidOrderCount + other.paidOrderCount,
                    issuedTickets + other.issuedTickets, validTickets + other.validTickets,
                    netRevenue.add(other.netRevenue).setScale(2, RoundingMode.HALF_UP));
        }
    }
}
