package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.dto.PageQuery;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.dto.ReportViews;
import com.gdou.ferry.dto.UserReference;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.UserStatus;
import com.gdou.ferry.repository.ReportQueryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class ReportServiceTest {

    private ReportQueryRepository repository;
    private UserDirectoryService directory;
    private ReportCsvExporter exporter;
    private ReportService service;

    @BeforeEach
    void setUp() {
        repository = mock(ReportQueryRepository.class);
        directory = mock(UserDirectoryService.class);
        exporter = mock(ReportCsvExporter.class);
        Clock clock = Clock.fixed(
                Instant.parse("2026-12-13T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new ReportService(repository, directory, exporter, clock);
    }

    @Test
    void 默认区间按业务时钟取近三十天含当日() {
        ReportQueryRepository.OverviewAggregate aggregate = new ReportQueryRepository.OverviewAggregate(
                0, new BigDecimal("0.00"), 0, 0, 0, new BigDecimal("0.00"), 0, 0, 0, 0);
        when(repository.overview(any(), any())).thenReturn(aggregate);

        ReportViews.OverviewView view = service.overview(null, null);

        assertEquals(LocalDate.of(2026, 11, 14), view.dateFrom());
        assertEquals(LocalDate.of(2026, 12, 13), view.dateTo());
        verify(repository).overview(
                eq(LocalDateTime.of(2026, 11, 14, 0, 0)),
                eq(LocalDateTime.of(2026, 12, 14, 0, 0)));
    }

    @Test
    void 日期与枚举参数在服务入口拒绝非法值() {
        assertValidation(() -> service.overview(LocalDate.of(2026, 12, 1), null));
        assertValidation(() -> service.overview(
                LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 1)));
        assertValidation(() -> service.overview(
                LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 2)));
        assertValidation(() -> service.sales(
                null, null, "year", new PageQuery(1, 20)));
        assertValidation(() -> service.occupancy(
                null, null, "sideways", false, new PageQuery(1, 20)));
        assertValidation(() -> service.export("pdf", null, null, "day"));

        when(repository.overview(any(), any())).thenReturn(new ReportQueryRepository.OverviewAggregate(
                0, new BigDecimal("0.00"), 0, 0, 0, new BigDecimal("0.00"), 0, 0, 0, 0));
        service.overview(LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 1));
        verify(repository).overview(any(), any());
    }

    @Test
    void 上座率边界严格按座位数加权且低上座率阈值为百分之五十() {
        assertOccupancyBoundary(499, 1000, "49.90", true);
        assertOccupancyBoundary(500, 1000, "50.00", false);
        assertOccupancyBoundary(0, 10, "0.00", true);
        assertOccupancyBoundary(49999, 100000, "50.00", true);
    }

    @Test
    void 日周月趋势均补连续零值桶并裁剪首尾日期() {
        when(repository.salesTrend(any(), any())).thenReturn(List.of(
                salesDay(LocalDate.of(2026, 12, 1), 1, 1),
                salesDay(LocalDate.of(2026, 12, 3), 2, 2)));
        when(repository.salesByRoute(any(), any())).thenReturn(List.of());
        when(repository.salesSchedules(any(), any(), any())).thenReturn(
                new ReportQueryRepository.PageSlice<>(0, List.of()));

        ReportViews.SalesReportView day = service.sales(
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 5), "DAY", new PageQuery(1, 20));
        assertEquals(5, day.trend().size());
        assertEquals("2026-12-02", day.trend().get(1).bucket());
        assertEquals(0, day.trend().get(1).validTickets());

        ReportViews.SalesReportView week = service.sales(
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 12), "week", new PageQuery(1, 20));
        assertEquals(List.of("2026-W49", "2026-W50"),
                week.trend().stream().map(ReportViews.SalesTrendItem::bucket).toList());
        assertEquals(LocalDate.of(2026, 12, 1), week.trend().get(0).startDate());
        assertEquals(LocalDate.of(2026, 12, 6), week.trend().get(0).endDate());
        assertEquals(3, week.trend().get(0).validTickets());
        assertEquals(LocalDate.of(2026, 12, 7), week.trend().get(1).startDate());
        assertEquals(LocalDate.of(2026, 12, 12), week.trend().get(1).endDate());
        assertEquals(0, week.trend().get(1).validTickets());

        ReportViews.SalesReportView month = service.sales(
                LocalDate.of(2026, 11, 15), LocalDate.of(2027, 1, 10), "month", new PageQuery(1, 20));
        assertEquals(List.of("2026-11", "2026-12", "2027-01"),
                month.trend().stream().map(ReportViews.SalesTrendItem::bucket).toList());
        assertEquals(LocalDate.of(2026, 11, 15), month.trend().get(0).startDate());
        assertEquals(LocalDate.of(2027, 1, 10), month.trend().get(2).endDate());
    }

    @Test
    void 早午晚班固定返回三行且无班次补零() {
        when(repository.occupancyAggregate(any(), any(), eq(false)))
                .thenReturn(new ReportQueryRepository.OccupancyAggregate(2, 100, 49, 2));
        when(repository.occupancySchedules(any(), any(), eq("asc"), eq(false), any(PageQuery.class)))
                .thenReturn(new ReportQueryRepository.PageSlice<>(0, List.of()));
        when(repository.occupancyByRoute(any(), any(), eq(false))).thenReturn(List.of());
        when(repository.occupancyByTimeSlot(any(), any(), eq(false))).thenReturn(List.of(
                new ReportQueryRepository.TimeSlotAggregate(8, 1, 50, 10, 1),
                new ReportQueryRepository.TimeSlotAggregate(20, 1, 50, 39, 1)));

        ReportViews.OccupancyReportView view = service.occupancy(
                null, null, "asc", false, new PageQuery(1, 20));

        assertEquals(3, view.byTimeSlot().size());
        assertEquals("早班", view.byTimeSlot().get(0).label());
        assertEquals("午班", view.byTimeSlot().get(1).label());
        assertEquals(0, view.byTimeSlot().get(1).scheduleCount());
        assertEquals("晚班", view.byTimeSlot().get(2).label());
        assertEquals("00:00-11:59", view.byTimeSlot().get(0).timeRange());
    }

    @Test
    void 售票员全量与区间模式分别调用对应查询并经安全目录补齐身份() {
        ReportViews.SellerPerformanceItem raw = new ReportViews.SellerPerformanceItem(
                7L, null, "旧名字", null, null, 2, 3, 1, new BigDecimal("12.00"));
        when(repository.sellerPerformanceAll()).thenReturn(List.of(raw));
        when(directory.findAllByIds(any())).thenReturn(List.of(new UserReference(
                7L, "seller-7", "当前名字", Role.SELLER, UserStatus.DISABLED)));

        ReportViews.SellerRankingView all = service.sellers(null, null);
        assertFalse(all.filtered());
        assertEquals("seller-7", all.items().getFirst().username());
        assertEquals("当前名字", all.items().getFirst().sellerName());
        assertEquals("DISABLED", all.items().getFirst().status());
        verify(repository).sellerPerformanceAll();

        when(repository.sellerPerformanceFiltered(any(), any())).thenReturn(List.of(raw));
        ReportViews.SellerRankingView filtered = service.sellers(
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2));
        assertTrue(filtered.filtered());
        verify(repository).sellerPerformanceFiltered(any(), any());
    }

    @Test
    void 零业绩个人查询返回零值且不抛一四零四() {
        when(repository.sellerPerformanceAll(7L)).thenReturn(null);
        when(repository.sellerPerformanceFiltered(eq(7L), any(), any())).thenReturn(null);
        when(directory.findById(7L)).thenReturn(Optional.empty());
        when(repository.sellerDailyTrend(eq(7L), any(), any())).thenReturn(List.of());

        ReportViews.PersonalPerformanceView view = service.personalPerformance(7L, null, null);

        assertEquals(0, view.allTime().totalOrders());
        assertEquals(new BigDecimal("0.00"), view.allTime().totalRevenue());
        assertEquals("用户#7", view.sellerName());
        assertEquals(30, view.dailyTrend().size());
    }

    @Test
    void CSV导出带BOM并对公式前缀文本加单引号() {
        List<ReportViews.ScheduleSalesItem> schedules = List.of(
                new ReportViews.ScheduleSalesItem(
                        1L, 2L, "=CMD()", 3L, "+1", "-1",
                        LocalDateTime.of(2026, 12, 1, 8, 0), "@SUM", 10, 1, 1, 0,
                        new BigDecimal("10.00"), new BigDecimal("10.00"), true),
                new ReportViews.ScheduleSalesItem(
                        2L, 3L, "\t制表", 4L, "\r回车", "船,\"A\"\n线",
                        LocalDateTime.of(2026, 12, 2, 9, 0), "售票中", 20, 2, 2, 0,
                        new BigDecimal("20.50"), new BigDecimal("10.00"), true));
        ReportViews.SalesReportView view = new ReportViews.SalesReportView(
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2), "day",
                List.of(), List.of(), new PageView<>(2, 1, 20, schedules));

        byte[] bytes = new ReportCsvExporter().sales(view);

        assertArrayEquals(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF},
                new byte[]{bytes[0], bytes[1], bytes[2]});
        String text = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        assertTrue(text.contains("'=CMD(),3,'+1,'-1,2026-12-01T08:00:00,'@SUM,10,1,1,0,10.00,10.00,true"));
        assertTrue(text.contains("'\t制表"));
        assertTrue(text.contains("\"'\r回车\""));
        assertTrue(text.contains("\"船,\"\"A\"\"\n线\""));
        assertFalse(text.contains(",'10.00"));
        assertFalse(text.contains(",'2026-12-01"));
        assertTrue(text.contains("\r\n"));
    }

    @Test
    void CSV导出对行首换行与前导空白公式前缀加单引号() {
        List<ReportViews.ScheduleSalesItem> schedules = List.of(
                new ReportViews.ScheduleSalesItem(
                        10L, 2L, "\n=1", 3L, " =CMD()", "  +1",
                        LocalDateTime.of(2026, 12, 3, 8, 0), " -2", 10, 1, 1, 0,
                        new BigDecimal("10.00"), new BigDecimal("10.00"), true),
                new ReportViews.ScheduleSalesItem(
                        11L, 3L, " @SUM", 4L, " \t=2", "  普通航线",
                        LocalDateTime.of(2026, 12, 3, 9, 0), "售票中", 20, 2, 2, 0,
                        new BigDecimal("20.00"), new BigDecimal("10.00"), true));
        ReportViews.SalesReportView view = new ReportViews.SalesReportView(
                LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 3), "day",
                List.of(), List.of(), new PageView<>(2, 1, 20, schedules));

        byte[] bytes = new ReportCsvExporter().sales(view);
        String text = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);

        assertTrue(text.contains("\"'\n=1\""));
        assertTrue(text.contains("' =CMD()"));
        assertTrue(text.contains("'  +1"));
        assertTrue(text.contains("' -2"));
        assertTrue(text.contains("' @SUM"));
        assertTrue(text.contains("' \t=2"));
        assertTrue(text.contains(",  普通航线,"));
        assertFalse(text.contains(",'  普通航线,"));
    }

    @Test
    void 销售与上座率导出直查班次且全类型统一校验趋势粒度() {
        assertValidation(() -> service.export("sellers", null, null, "year"));

        when(repository.salesSchedules(any(), any())).thenReturn(List.of());
        when(exporter.sales(any())).thenReturn(new byte[]{1});
        service.export("sales", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2), "day");
        verify(repository).salesSchedules(
                LocalDateTime.of(2026, 12, 1, 0, 0), LocalDateTime.of(2026, 12, 3, 0, 0));
        verifyNoMoreInteractions(repository);

        when(repository.occupancySchedules(any(), any(), eq("asc"), eq(false))).thenReturn(List.of());
        when(exporter.occupancy(any())).thenReturn(new byte[]{2});
        service.export("occupancy", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 2), "day");
        verify(repository).occupancySchedules(
                LocalDateTime.of(2026, 12, 1, 0, 0), LocalDateTime.of(2026, 12, 3, 0, 0), "asc", false);
        verifyNoMoreInteractions(repository);
    }

    private ReportViews.SalesTrendItem salesDay(LocalDate date, long valid, long issued) {
        return new ReportViews.SalesTrendItem("", date, date, valid, issued, 0, new BigDecimal("10.00"));
    }

    private void assertOccupancyBoundary(long valid, long seats, String expectedRate, boolean expectedLow) {
        when(repository.occupancyAggregate(any(), any(), eq(false)))
                .thenReturn(new ReportQueryRepository.OccupancyAggregate(1, seats, valid, expectedLow ? 1 : 0));
        ReportQueryRepository.OccupancyScheduleRow row = new ReportQueryRepository.OccupancyScheduleRow(
                1L, 2L, "航线", 3L, "船", "普通船",
                LocalDateTime.of(2026, 12, 1, 8, 0), "售票中", (int) seats, valid);
        when(repository.occupancySchedules(any(), any(), eq("asc"), eq(false), any(PageQuery.class)))
                .thenReturn(new ReportQueryRepository.PageSlice<>(1, List.of(row)));
        when(repository.occupancyByRoute(any(), any(), eq(false))).thenReturn(List.of());
        when(repository.occupancyByTimeSlot(any(), any(), eq(false))).thenReturn(List.of());

        ReportViews.ScheduleOccupancyItem item = service.occupancy(
                null, null, "asc", false, new PageQuery(1, 20)).schedules().items().getFirst();
        assertEquals(new BigDecimal(expectedRate), item.occupancyRate());
        assertEquals(expectedLow, item.lowOccupancy());
    }

    private static void assertValidation(org.junit.jupiter.api.function.Executable executable) {
        BizException error = assertThrows(BizException.class, executable);
        assertEquals(ErrorCodes.VALIDATION_ERROR, error.getCode());
    }
}
