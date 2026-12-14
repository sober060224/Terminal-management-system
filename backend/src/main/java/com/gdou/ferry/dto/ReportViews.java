package com.gdou.ferry.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 统计报表与个人业绩的只读响应契约。
 *
 * <p>所有 record 只暴露报表展示所需字段，不包含身份证号、手机号、密码或密码哈希。
 */
public final class ReportViews {

    private ReportViews() {
    }

    public record OverviewView(
            LocalDate dateFrom,
            LocalDate dateTo,
            long paidOrderCount,
            long validTickets,
            long issuedTickets,
            long refundedTickets,
            BigDecimal netRevenue,
            BigDecimal refundLoss,
            long scheduleCount,
            long totalSeats,
            long scheduleValidTickets,
            BigDecimal averageOccupancyRate,
            long lowOccupancyCount) {
    }

    public record SalesTrendItem(
            String bucket,
            LocalDate startDate,
            LocalDate endDate,
            long validTickets,
            long issuedTickets,
            long refundedTickets,
            BigDecimal netRevenue) {
    }

    public record RouteSalesItem(
            Long routeId,
            String routeName,
            long scheduleCount,
            long totalSeats,
            long validTickets,
            long issuedTickets,
            long refundedTickets,
            BigDecimal orderNetRevenue) {
    }

    public record ScheduleSalesItem(
            Long scheduleId,
            Long routeId,
            String routeName,
            Long shipId,
            String shipName,
            String shipType,
            LocalDateTime departTime,
            String status,
            int totalSeats,
            long validTickets,
            long issuedTickets,
            long refundedTickets,
            BigDecimal orderNetRevenue,
            BigDecimal occupancyRate,
            boolean lowOccupancy) {
    }

    public record SalesReportView(
            LocalDate dateFrom,
            LocalDate dateTo,
            String granularity,
            java.util.List<SalesTrendItem> trend,
            java.util.List<RouteSalesItem> byRoute,
            PageView<ScheduleSalesItem> schedules) {
    }

    public record ScheduleOccupancyItem(
            Long scheduleId,
            Long routeId,
            String routeName,
            Long shipId,
            String shipName,
            String shipType,
            LocalDateTime departTime,
            String status,
            int totalSeats,
            long validTickets,
            BigDecimal occupancyRate,
            boolean lowOccupancy) {
    }

    public record RouteOccupancyItem(
            Long routeId,
            String routeName,
            long scheduleCount,
            long totalSeats,
            long validTickets,
            BigDecimal averageOccupancyRate,
            long lowOccupancyCount) {
    }

    public record TimeSlotOccupancyItem(
            String slot,
            String label,
            String timeRange,
            long scheduleCount,
            long totalSeats,
            long validTickets,
            BigDecimal averageOccupancyRate,
            long lowOccupancyCount) {
    }

    public record OccupancyReportView(
            LocalDate dateFrom,
            LocalDate dateTo,
            String sort,
            boolean onlyLowOccupancy,
            long scheduleCount,
            long totalSeats,
            long validTickets,
            BigDecimal averageOccupancyRate,
            long lowOccupancyCount,
            PageView<ScheduleOccupancyItem> schedules,
            java.util.List<RouteOccupancyItem> byRoute,
            java.util.List<TimeSlotOccupancyItem> byTimeSlot) {
    }

    public record RevenueTrendItem(
            String bucket,
            LocalDate startDate,
            LocalDate endDate,
            BigDecimal netRevenue,
            BigDecimal refundLoss,
            long refundedTickets) {
    }

    public record RouteRevenueItem(
            Long routeId,
            String routeName,
            long orderCount,
            BigDecimal netRevenue,
            BigDecimal shareRate) {
    }

    public record ShipTypeRevenueItem(
            String shipType,
            long orderCount,
            BigDecimal netRevenue,
            BigDecimal shareRate) {
    }

    public record RefundReasonItem(
            String reason,
            long refundedTickets,
            BigDecimal refundLoss) {
    }

    public record RevenueReportView(
            LocalDate dateFrom,
            LocalDate dateTo,
            String granularity,
            long paidOrderCount,
            long issuedTickets,
            long refundedTickets,
            BigDecimal netRevenue,
            BigDecimal refundLoss,
            BigDecimal refundRate,
            java.util.List<RevenueTrendItem> trend,
            java.util.List<RouteRevenueItem> byRoute,
            java.util.List<ShipTypeRevenueItem> byShipType,
            java.util.List<RefundReasonItem> refundReasons) {
    }

    public record SellerPerformanceItem(
            Long sellerId,
            String username,
            String sellerName,
            String role,
            String status,
            long totalOrders,
            long totalTickets,
            long validTickets,
            BigDecimal totalRevenue) {
    }

    public record SellerRankingView(
            boolean filtered,
            LocalDate dateFrom,
            LocalDate dateTo,
            java.util.List<SellerPerformanceItem> items) {
    }

    public record SellerSummary(
            long totalOrders,
            long totalTickets,
            long validTickets,
            BigDecimal totalRevenue) {
    }

    public record SellerPeriodSummary(
            LocalDate dateFrom,
            LocalDate dateTo,
            long totalOrders,
            long totalTickets,
            long validTickets,
            BigDecimal totalRevenue) {
    }

    public record SellerDailyTrendItem(
            LocalDate date,
            long paidOrderCount,
            long issuedTickets,
            long validTickets,
            BigDecimal netRevenue) {
    }

    public record PersonalPerformanceView(
            Long sellerId,
            String username,
            String sellerName,
            String role,
            String status,
            boolean filtered,
            SellerSummary allTime,
            SellerPeriodSummary period,
            java.util.List<SellerDailyTrendItem> dailyTrend) {
    }
}
