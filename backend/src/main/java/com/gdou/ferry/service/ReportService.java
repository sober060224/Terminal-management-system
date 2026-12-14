package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.dto.PageQuery;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.dto.ReportViews;
import com.gdou.ferry.dto.UserReference;
import com.gdou.ferry.repository.ReportQueryRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 模块五：统计报表口径、参数校验、趋势补零与个人业绩身份隔离。 */
@Service
@Transactional(readOnly = true)
public class ReportService {

    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    private final ReportQueryRepository reportQueryRepository;
    private final UserDirectoryService userDirectoryService;
    private final ReportCsvExporter reportCsvExporter;
    private final Clock clock;

    public ReportService(
            ReportQueryRepository reportQueryRepository,
            UserDirectoryService userDirectoryService,
            ReportCsvExporter reportCsvExporter,
            Clock clock) {
        this.reportQueryRepository = reportQueryRepository;
        this.userDirectoryService = userDirectoryService;
        this.reportCsvExporter = reportCsvExporter;
        this.clock = clock;
    }

    public ReportViews.OverviewView overview(LocalDate dateFrom, LocalDate dateTo) {
        DateWindow window = resolveDefaultWindow(dateFrom, dateTo);
        ReportQueryRepository.OverviewAggregate totals =
                reportQueryRepository.overview(window.startAt(), window.endExclusive());
        return new ReportViews.OverviewView(
                window.dateFrom(),
                window.dateTo(),
                totals.paidOrderCount(),
                totals.validTickets(),
                totals.issuedTickets(),
                totals.refundedTickets(),
                money(totals.netRevenue()),
                money(totals.refundLoss()),
                totals.scheduleCount(),
                totals.totalSeats(),
                totals.scheduleValidTickets(),
                rate(totals.scheduleValidTickets(), totals.totalSeats()),
                totals.lowOccupancyCount());
    }

    public ReportViews.SalesReportView sales(
            LocalDate dateFrom, LocalDate dateTo, String granularity, PageQuery pageQuery) {
        DateWindow window = resolveDefaultWindow(dateFrom, dateTo);
        return buildSales(window, normalizeGranularity(granularity), pageQuery);
    }

    public ReportViews.OccupancyReportView occupancy(
            LocalDate dateFrom,
            LocalDate dateTo,
            String sort,
            boolean onlyLowOccupancy,
            PageQuery pageQuery) {
        DateWindow window = resolveDefaultWindow(dateFrom, dateTo);
        return buildOccupancy(window, normalizeSort(sort), onlyLowOccupancy, pageQuery);
    }

    public ReportViews.RevenueReportView revenue(
            LocalDate dateFrom, LocalDate dateTo, String granularity) {
        DateWindow window = resolveDefaultWindow(dateFrom, dateTo);
        return buildRevenue(window, normalizeGranularity(granularity));
    }

    public ReportViews.SellerRankingView sellers(LocalDate dateFrom, LocalDate dateTo) {
        DateWindow window = resolveOptionalWindow(dateFrom, dateTo);
        if (window == null) {
            return new ReportViews.SellerRankingView(
                    false, null, null, enrichSellers(reportQueryRepository.sellerPerformanceAll()));
        }
        return new ReportViews.SellerRankingView(
                true,
                window.dateFrom(),
                window.dateTo(),
                enrichSellers(reportQueryRepository.sellerPerformanceFiltered(
                        window.startAt(), window.endExclusive())));
    }

    public ReportViews.PersonalPerformanceView personalPerformance(
            Long sellerId, LocalDate dateFrom, LocalDate dateTo) {
        DateWindow window = resolveDefaultWindow(dateFrom, dateTo);
        ReportViews.SellerPerformanceItem allTime =
                reportQueryRepository.sellerPerformanceAll(sellerId);
        ReportViews.SellerPerformanceItem period =
                reportQueryRepository.sellerPerformanceFiltered(sellerId, window.startAt(), window.endExclusive());
        UserReference user = userDirectoryService.findById(sellerId).orElse(null);

        String sellerName = user != null ? user.name() : fallbackSellerName(allTime, sellerId);
        String username = user != null ? user.username() : null;
        String role = user != null ? user.role().name() : null;
        String status = user != null ? user.status().name() : null;

        ReportViews.SellerSummary allTimeSummary = new ReportViews.SellerSummary(
                allTime == null ? 0 : allTime.totalOrders(),
                allTime == null ? 0 : allTime.totalTickets(),
                allTime == null ? 0 : allTime.validTickets(),
                allTime == null ? ZERO : money(allTime.totalRevenue()));
        ReportViews.SellerPeriodSummary periodSummary = new ReportViews.SellerPeriodSummary(
                window.dateFrom(),
                window.dateTo(),
                period == null ? 0 : period.totalOrders(),
                period == null ? 0 : period.totalTickets(),
                period == null ? 0 : period.validTickets(),
                period == null ? ZERO : money(period.totalRevenue()));

        Map<LocalDate, ReportQueryRepository.SellerDailyRow> daily = new HashMap<>();
        for (ReportQueryRepository.SellerDailyRow row :
                reportQueryRepository.sellerDailyTrend(sellerId, window.startAt(), window.endExclusive())) {
            daily.put(row.date(), row);
        }
        List<ReportViews.SellerDailyTrendItem> dailyTrend = new ArrayList<>();
        for (LocalDate date = window.dateFrom(); !date.isAfter(window.dateTo()); date = date.plusDays(1)) {
            ReportQueryRepository.SellerDailyRow row = daily.get(date);
            dailyTrend.add(new ReportViews.SellerDailyTrendItem(
                    date,
                    row == null ? 0 : row.paidOrderCount(),
                    row == null ? 0 : row.issuedTickets(),
                    row == null ? 0 : row.validTickets(),
                    row == null ? ZERO : money(row.netRevenue())));
        }

        return new ReportViews.PersonalPerformanceView(
                sellerId,
                username,
                sellerName,
                role,
                status,
                dateFrom != null || dateTo != null,
                allTimeSummary,
                periodSummary,
                dailyTrend);
    }
    public ExportResult export(
            String type, LocalDate dateFrom, LocalDate dateTo, String granularity) {
        String normalizedType = normalizeExportType(type);
        String normalizedGranularity = normalizeGranularity(granularity);
        if ("sellers".equals(normalizedType)) {
            ReportViews.SellerRankingView ranking = sellers(dateFrom, dateTo);
            String scope = ranking.filtered()
                    ? ranking.dateFrom() + "_" + ranking.dateTo()
                    : "all";
            return new ExportResult(
                    "ferry-report-sellers-" + scope + ".csv",
                    reportCsvExporter.sellers(ranking));
        }

        DateWindow window = resolveDefaultWindow(dateFrom, dateTo);
        String filename = "ferry-report-" + normalizedType + "-"
                + window.dateFrom() + "_" + window.dateTo() + ".csv";
        return switch (normalizedType) {
            case "sales" -> {
                List<ReportViews.ScheduleSalesItem> items = reportQueryRepository
                        .salesSchedules(window.startAt(), window.endExclusive()).stream()
                        .map(this::toScheduleSalesItem)
                        .toList();
                yield new ExportResult(filename, reportCsvExporter.sales(new ReportViews.SalesReportView(
                        window.dateFrom(), window.dateTo(), normalizedGranularity,
                        List.of(), List.of(),
                        new PageView<>(items.size(), 1, Math.max(1, items.size()), items))));
            }
            case "occupancy" -> {
                List<ReportViews.ScheduleOccupancyItem> items = reportQueryRepository
                        .occupancySchedules(window.startAt(), window.endExclusive(), "asc", false).stream()
                        .map(this::toScheduleOccupancyItem)
                        .toList();
                yield new ExportResult(filename, reportCsvExporter.occupancy(new ReportViews.OccupancyReportView(
                        window.dateFrom(), window.dateTo(), "asc", false,
                        0, 0, 0, ZERO, 0,
                        new PageView<>(items.size(), 1, Math.max(1, items.size()), items),
                        List.of(), List.of())));
            }
            case "revenue" -> new ExportResult(filename,
                    reportCsvExporter.revenue(buildRevenue(window, normalizedGranularity)));
            default -> throw validation("type 仅支持 sales、occupancy、revenue、sellers");
        };
    }

    private ReportViews.SalesReportView buildSales(
            DateWindow window, String granularity, PageQuery pageQuery) {
        List<ReportViews.SalesTrendItem> trend = fillSalesTrend(
                reportQueryRepository.salesTrend(window.startAt(), window.endExclusive()),
                window.dateFrom(), window.dateTo(), granularity);
        List<ReportViews.RouteSalesItem> byRoute =
                reportQueryRepository.salesByRoute(window.startAt(), window.endExclusive());

        List<ReportQueryRepository.ScheduleSalesRow> rows;
        long total;
        int page;
        int size;
        if (pageQuery == null) {
            rows = reportQueryRepository.salesSchedules(window.startAt(), window.endExclusive());
            total = rows.size();
            page = 1;
            size = Math.max(1, rows.size());
        } else {
            ReportQueryRepository.PageSlice<ReportQueryRepository.ScheduleSalesRow> slice =
                    reportQueryRepository.salesSchedules(
                            window.startAt(), window.endExclusive(), pageQuery);
            rows = slice.items();
            total = slice.total();
            page = pageQuery.page();
            size = pageQuery.size();
        }
        List<ReportViews.ScheduleSalesItem> items = rows.stream()
                .map(this::toScheduleSalesItem)
                .toList();
        return new ReportViews.SalesReportView(
                window.dateFrom(), window.dateTo(), granularity, trend, byRoute,
                new PageView<>(total, page, size, items));
    }

    private ReportViews.OccupancyReportView buildOccupancy(
            DateWindow window,
            String sort,
            boolean onlyLowOccupancy,
            PageQuery pageQuery) {
        ReportQueryRepository.OccupancyAggregate aggregate =
                reportQueryRepository.occupancyAggregate(
                        window.startAt(), window.endExclusive(), onlyLowOccupancy);

        List<ReportQueryRepository.OccupancyScheduleRow> rows;
        long total;
        int page;
        int size;
        if (pageQuery == null) {
            rows = reportQueryRepository.occupancySchedules(
                    window.startAt(), window.endExclusive(), sort, onlyLowOccupancy);
            total = rows.size();
            page = 1;
            size = Math.max(1, rows.size());
        } else {
            ReportQueryRepository.PageSlice<ReportQueryRepository.OccupancyScheduleRow> slice =
                    reportQueryRepository.occupancySchedules(
                            window.startAt(), window.endExclusive(), sort, onlyLowOccupancy, pageQuery);
            rows = slice.items();
            total = slice.total();
            page = pageQuery.page();
            size = pageQuery.size();
        }

        List<ReportViews.ScheduleOccupancyItem> scheduleItems = rows.stream()
                .map(this::toScheduleOccupancyItem)
                .toList();

        List<ReportViews.RouteOccupancyItem> byRoute =
                reportQueryRepository.occupancyByRoute(
                                window.startAt(), window.endExclusive(), onlyLowOccupancy).stream()
                        .map(row -> new ReportViews.RouteOccupancyItem(
                                row.routeId(), row.routeName(), row.scheduleCount(), row.totalSeats(),
                                row.validTickets(), rate(row.validTickets(), row.totalSeats()),
                                row.lowOccupancyCount()))
                        .sorted((a, b) -> {
                            int cmp = b.averageOccupancyRate().compareTo(a.averageOccupancyRate());
                            if (cmp != 0) {
                                return cmp;
                            }
                            cmp = Long.compare(b.validTickets(), a.validTickets());
                            return cmp != 0 ? cmp : Long.compare(a.routeId(), b.routeId());
                        })
                        .toList();

        Map<Integer, ReportQueryRepository.TimeSlotAggregate> slots = new HashMap<>();
        for (ReportQueryRepository.TimeSlotAggregate row :
                reportQueryRepository.occupancyByTimeSlot(
                        window.startAt(), window.endExclusive(), onlyLowOccupancy)) {
            slots.put(row.hour(), row);
        }
        ReportQueryRepository.TimeSlotAggregate morning = mergeSlot(slots, 0, 11);
        ReportQueryRepository.TimeSlotAggregate afternoon = mergeSlot(slots, 12, 17);
        ReportQueryRepository.TimeSlotAggregate evening = mergeSlot(slots, 18, 23);
        List<ReportViews.TimeSlotOccupancyItem> byTimeSlot = List.of(
                timeSlot("MORNING", "早班", "00:00-11:59", morning),
                timeSlot("AFTERNOON", "午班", "12:00-17:59", afternoon),
                timeSlot("EVENING", "晚班", "18:00-23:59", evening));

        return new ReportViews.OccupancyReportView(
                window.dateFrom(), window.dateTo(), sort, onlyLowOccupancy,
                aggregate.scheduleCount(), aggregate.totalSeats(), aggregate.validTickets(),
                rate(aggregate.validTickets(), aggregate.totalSeats()), aggregate.lowOccupancyCount(),
                new PageView<>(total, page, size, scheduleItems), byRoute, byTimeSlot);
    }
    private ReportViews.RevenueReportView buildRevenue(DateWindow window, String granularity) {
        ReportQueryRepository.RevenueAggregate totals =
                reportQueryRepository.revenueTotals(window.startAt(), window.endExclusive());
        List<ReportViews.RevenueTrendItem> trend = fillRevenueTrend(
                reportQueryRepository.revenueTrend(window.startAt(), window.endExclusive()),
                window.dateFrom(), window.dateTo(), granularity);

        List<ReportViews.RouteRevenueItem> byRoute =
                reportQueryRepository.revenueByRoute(window.startAt(), window.endExclusive()).stream()
                        .map(row -> new ReportViews.RouteRevenueItem(
                                row.routeId(), row.routeName(), row.orderCount(), money(row.netRevenue()),
                                share(row.netRevenue(), totals.netRevenue())))
                        .sorted((a, b) -> {
                            int cmp = b.netRevenue().compareTo(a.netRevenue());
                            if (cmp != 0) {
                                return cmp;
                            }
                            cmp = Long.compare(b.orderCount(), a.orderCount());
                            return cmp != 0 ? cmp : Long.compare(a.routeId(), b.routeId());
                        })
                        .toList();

        List<ReportViews.ShipTypeRevenueItem> byShipType =
                reportQueryRepository.revenueByShipType(window.startAt(), window.endExclusive()).stream()
                        .map(row -> new ReportViews.ShipTypeRevenueItem(
                                row.shipType(), row.orderCount(), money(row.netRevenue()),
                                share(row.netRevenue(), totals.netRevenue())))
                        .sorted((a, b) -> {
                            int cmp = b.netRevenue().compareTo(a.netRevenue());
                            if (cmp != 0) {
                                return cmp;
                            }
                            cmp = Long.compare(b.orderCount(), a.orderCount());
                            return cmp != 0 ? cmp : a.shipType().compareTo(b.shipType());
                        })
                        .toList();

        return new ReportViews.RevenueReportView(
                window.dateFrom(), window.dateTo(), granularity,
                totals.paidOrderCount(), totals.issuedTickets(), totals.refundedTickets(),
                money(totals.netRevenue()), money(totals.refundLoss()),
                rate(totals.refundedTickets(), totals.issuedTickets()),
                trend, byRoute, byShipType,
                reportQueryRepository.refundReasons(window.startAt(), window.endExclusive()));
    }

    private List<ReportViews.SellerPerformanceItem> enrichSellers(
            List<ReportViews.SellerPerformanceItem> rows) {
        Set<Long> ids = new HashSet<>();
        for (ReportViews.SellerPerformanceItem row : rows) {
            if (row.sellerId() != null) {
                ids.add(row.sellerId());
            }
        }
        Map<Long, UserReference> users = new HashMap<>();
        for (UserReference user : userDirectoryService.findAllByIds(ids)) {
            users.put(user.id(), user);
        }
        List<ReportViews.SellerPerformanceItem> result = new ArrayList<>();
        for (ReportViews.SellerPerformanceItem row : rows) {
            UserReference user = users.get(row.sellerId());
            String sellerName = user != null ? user.name() : fallbackSellerName(row, row.sellerId());
            result.add(new ReportViews.SellerPerformanceItem(
                    row.sellerId(),
                    user == null ? null : user.username(),
                    sellerName,
                    user == null ? null : user.role().name(),
                    user == null ? null : user.status().name(),
                    row.totalOrders(),
                    row.totalTickets(),
                    row.validTickets(),
                    money(row.totalRevenue())));
        }
        result.sort((a, b) -> {
            int cmp = b.totalRevenue().compareTo(a.totalRevenue());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Long.compare(b.totalTickets(), a.totalTickets());
            if (cmp != 0) {
                return cmp;
            }
            cmp = Long.compare(b.totalOrders(), a.totalOrders());
            return cmp != 0 ? cmp : Long.compare(a.sellerId(), b.sellerId());
        });
        return result;
    }

    private ReportViews.ScheduleSalesItem toScheduleSalesItem(
            ReportQueryRepository.ScheduleSalesRow row) {
        return new ReportViews.ScheduleSalesItem(
                row.scheduleId(), row.routeId(), row.routeName(), row.shipId(), row.shipName(),
                row.shipType(), row.departTime(), row.status(), row.totalSeats(),
                row.validTickets(), row.issuedTickets(), row.refundedTickets(),
                money(row.orderNetRevenue()), rate(row.validTickets(), row.totalSeats()),
                isLowOccupancy(row.validTickets(), row.totalSeats()));
    }

    private ReportViews.ScheduleOccupancyItem toScheduleOccupancyItem(
            ReportQueryRepository.OccupancyScheduleRow row) {
        return new ReportViews.ScheduleOccupancyItem(
                row.scheduleId(), row.routeId(), row.routeName(), row.shipId(),
                row.shipName(), row.shipType(), row.departTime(), row.status(),
                row.totalSeats(), row.validTickets(),
                rate(row.validTickets(), row.totalSeats()),
                isLowOccupancy(row.validTickets(), row.totalSeats()));
    }

    private static ReportQueryRepository.TimeSlotAggregate mergeSlot(
            Map<Integer, ReportQueryRepository.TimeSlotAggregate> slots, int fromHour, int toHour) {
        long schedules = 0;
        long seats = 0;
        long valid = 0;
        long low = 0;
        for (int hour = fromHour; hour <= toHour; hour++) {
            ReportQueryRepository.TimeSlotAggregate row = slots.get(hour);
            if (row != null) {
                schedules += row.scheduleCount();
                seats += row.totalSeats();
                valid += row.validTickets();
                low += row.lowOccupancyCount();
            }
        }
        return new ReportQueryRepository.TimeSlotAggregate(fromHour, schedules, seats, valid, low);
    }

    private ReportViews.TimeSlotOccupancyItem timeSlot(
            String slot, String label, String range, ReportQueryRepository.TimeSlotAggregate row) {
        return new ReportViews.TimeSlotOccupancyItem(
                slot, label, range, row.scheduleCount(), row.totalSeats(), row.validTickets(),
                rate(row.validTickets(), row.totalSeats()), row.lowOccupancyCount());
    }
    private static List<ReportViews.SalesTrendItem> fillSalesTrend(
            List<ReportViews.SalesTrendItem> raw,
            LocalDate dateFrom,
            LocalDate dateTo,
            String granularity) {
        Map<LocalDate, ReportViews.SalesTrendItem> daily = new HashMap<>();
        for (ReportViews.SalesTrendItem item : raw) {
            daily.put(item.startDate(), item);
        }
        List<ReportViews.SalesTrendItem> result = new ArrayList<>();
        for (Bucket bucket : buckets(dateFrom, dateTo, granularity)) {
            long valid = 0;
            long issued = 0;
            long refunded = 0;
            BigDecimal netRevenue = ZERO;
            for (LocalDate date = bucket.startDate(); !date.isAfter(bucket.endDate()); date = date.plusDays(1)) {
                ReportViews.SalesTrendItem item = daily.get(date);
                if (item != null) {
                    valid += item.validTickets();
                    issued += item.issuedTickets();
                    refunded += item.refundedTickets();
                    netRevenue = netRevenue.add(item.netRevenue());
                }
            }
            result.add(new ReportViews.SalesTrendItem(
                    bucket.bucket(), bucket.startDate(), bucket.endDate(), valid, issued, refunded,
                    money(netRevenue)));
        }
        return result;
    }

    private static List<ReportViews.RevenueTrendItem> fillRevenueTrend(
            List<ReportViews.RevenueTrendItem> raw,
            LocalDate dateFrom,
            LocalDate dateTo,
            String granularity) {
        Map<LocalDate, ReportViews.RevenueTrendItem> daily = new HashMap<>();
        for (ReportViews.RevenueTrendItem item : raw) {
            daily.put(item.startDate(), item);
        }
        List<ReportViews.RevenueTrendItem> result = new ArrayList<>();
        for (Bucket bucket : buckets(dateFrom, dateTo, granularity)) {
            BigDecimal netRevenue = ZERO;
            BigDecimal refundLoss = ZERO;
            long refunded = 0;
            for (LocalDate date = bucket.startDate(); !date.isAfter(bucket.endDate()); date = date.plusDays(1)) {
                ReportViews.RevenueTrendItem item = daily.get(date);
                if (item != null) {
                    netRevenue = netRevenue.add(item.netRevenue());
                    refundLoss = refundLoss.add(item.refundLoss());
                    refunded += item.refundedTickets();
                }
            }
            result.add(new ReportViews.RevenueTrendItem(
                    bucket.bucket(), bucket.startDate(), bucket.endDate(),
                    money(netRevenue), money(refundLoss), refunded));
        }
        return result;
    }

    private static List<Bucket> buckets(LocalDate dateFrom, LocalDate dateTo, String granularity) {
        List<Bucket> buckets = new ArrayList<>();
        switch (granularity) {
            case "day" -> {
                for (LocalDate date = dateFrom; !date.isAfter(dateTo); date = date.plusDays(1)) {
                    buckets.add(new Bucket(date.toString(), date, date));
                }
            }
            case "week" -> {
                LocalDate cursor = dateFrom.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                while (!cursor.isAfter(dateTo)) {
                    LocalDate end = cursor.plusDays(6);
                    LocalDate clippedStart = cursor.isBefore(dateFrom) ? dateFrom : cursor;
                    LocalDate clippedEnd = end.isAfter(dateTo) ? dateTo : end;
                    int year = cursor.get(IsoFields.WEEK_BASED_YEAR);
                    int week = cursor.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
                    buckets.add(new Bucket(String.format(Locale.ROOT, "%04d-W%02d", year, week),
                            clippedStart, clippedEnd));
                    cursor = cursor.plusWeeks(1);
                }
            }
            case "month" -> {
                YearMonth cursor = YearMonth.from(dateFrom);
                YearMonth last = YearMonth.from(dateTo);
                while (!cursor.isAfter(last)) {
                    LocalDate start = cursor.atDay(1);
                    LocalDate end = cursor.atEndOfMonth();
                    buckets.add(new Bucket(cursor.toString(),
                            start.isBefore(dateFrom) ? dateFrom : start,
                            end.isAfter(dateTo) ? dateTo : end));
                    cursor = cursor.plusMonths(1);
                }
            }
            default -> throw validation("granularity 仅支持 day、week、month");
        }
        return buckets;
    }

    private DateWindow resolveDefaultWindow(LocalDate dateFrom, LocalDate dateTo) {
        validateDatePair(dateFrom, dateTo);
        if (dateFrom == null) {
            LocalDate today = LocalDate.now(clock);
            dateFrom = today.minusDays(29);
            dateTo = today;
        }
        validateDateRange(dateFrom, dateTo);
        return new DateWindow(
                dateFrom,
                dateTo,
                dateFrom.atStartOfDay(),
                dateTo.plusDays(1).atStartOfDay());
    }

    private static DateWindow resolveOptionalWindow(LocalDate dateFrom, LocalDate dateTo) {
        validateDatePair(dateFrom, dateTo);
        if (dateFrom == null) {
            return null;
        }
        validateDateRange(dateFrom, dateTo);
        return new DateWindow(
                dateFrom,
                dateTo,
                dateFrom.atStartOfDay(),
                dateTo.plusDays(1).atStartOfDay());
    }

    private static void validateDatePair(LocalDate dateFrom, LocalDate dateTo) {
        if ((dateFrom == null) != (dateTo == null)) {
            throw validation("dateFrom 与 dateTo 必须同时传入或同时省略");
        }
    }

    private static void validateDateRange(LocalDate dateFrom, LocalDate dateTo) {
        if (dateFrom.isAfter(dateTo)) {
            throw validation("开始日期不能晚于结束日期");
        }
        if (ChronoUnit.DAYS.between(dateFrom, dateTo) + 1 > 366) {
            throw validation("查询日期跨度不能超过 366 天");
        }
    }

    private static String normalizeGranularity(String granularity) {
        if (granularity == null) {
            return "day";
        }
        String normalized = granularity.trim().toLowerCase(Locale.ROOT);
        if (!"day".equals(normalized) && !"week".equals(normalized) && !"month".equals(normalized)) {
            throw validation("granularity 仅支持 day、week、month");
        }
        return normalized;
    }

    private static String normalizeSort(String sort) {
        if (sort == null) {
            return "asc";
        }
        String normalized = sort.trim().toLowerCase(Locale.ROOT);
        if (!"asc".equals(normalized) && !"desc".equals(normalized)) {
            throw validation("sort 仅支持 asc、desc");
        }
        return normalized;
    }

    private static String normalizeExportType(String type) {
        if (type == null) {
            throw validation("type 仅支持 sales、occupancy、revenue、sellers");
        }
        String normalized = type.trim().toLowerCase(Locale.ROOT);
        if (!Set.of("sales", "occupancy", "revenue", "sellers").contains(normalized)) {
            throw validation("type 仅支持 sales、occupancy、revenue、sellers");
        }
        return normalized;
    }

    private static BizException validation(String message) {
        return new BizException(message, HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
    }

    private static BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal rate(long numerator, long denominator) {
        if (denominator <= 0) {
            return ZERO;
        }
        return BigDecimal.valueOf(numerator)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal share(BigDecimal value, BigDecimal total) {
        if (total == null || total.signum() == 0) {
            return ZERO;
        }
        return money(value).multiply(BigDecimal.valueOf(100))
                .divide(total, 2, RoundingMode.HALF_UP);
    }

    private static boolean isLowOccupancy(long validTickets, long totalSeats) {
        return totalSeats > 0 && validTickets * 2L < totalSeats;
    }

    private static String fallbackSellerName(ReportViews.SellerPerformanceItem row, Long sellerId) {
        if (row != null && row.sellerName() != null && !row.sellerName().isBlank()) {
            return row.sellerName();
        }
        return "用户#" + sellerId;
    }

    private record DateWindow(
            LocalDate dateFrom, LocalDate dateTo, LocalDateTime startAt, LocalDateTime endExclusive) {
    }

    private record Bucket(String bucket, LocalDate startDate, LocalDate endDate) {
    }

    public record ExportResult(String filename, byte[] content) {
    }
}
