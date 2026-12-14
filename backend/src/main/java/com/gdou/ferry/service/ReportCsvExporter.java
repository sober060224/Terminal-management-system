package com.gdou.ferry.service;

import com.gdou.ferry.dto.ReportViews;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 零依赖 CSV 导出器。
 *
 * <p>文件固定使用 UTF-8 BOM 与 CRLF，文本单元格会转义 CSV 特殊字符，并对行首控制字符或跳过前导空白后的公式前缀加单引号。
 */
@Service
public class ReportCsvExporter {

    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    public byte[] sales(ReportViews.SalesReportView view) {
        List<String> rows = new ArrayList<>();
        rows.add(row(
                text("scheduleId"), text("routeId"), text("routeName"), text("shipId"),
                text("shipName"), text("shipType"), text("departTime"), text("status"),
                text("totalSeats"), text("validTickets"), text("issuedTickets"),
                text("refundedTickets"), text("orderNetRevenue"), text("occupancyRate"),
                text("lowOccupancy")));
        for (ReportViews.ScheduleSalesItem item : view.schedules().items()) {
            rows.add(row(
                    number(item.scheduleId()), number(item.routeId()), text(item.routeName()),
                    number(item.shipId()), text(item.shipName()), text(item.shipType()),
                    dateTime(item.departTime()), text(item.status()), number(item.totalSeats()),
                    number(item.validTickets()), number(item.issuedTickets()),
                    number(item.refundedTickets()), decimal(item.orderNetRevenue()),
                    decimal(item.occupancyRate()), bool(item.lowOccupancy())));
        }
        return encode(rows);
    }

    public byte[] occupancy(ReportViews.OccupancyReportView view) {
        List<String> rows = new ArrayList<>();
        rows.add(row(
                text("scheduleId"), text("routeId"), text("routeName"), text("shipId"),
                text("shipName"), text("shipType"), text("departTime"), text("status"),
                text("totalSeats"), text("validTickets"), text("occupancyRate"),
                text("lowOccupancy")));
        for (ReportViews.ScheduleOccupancyItem item : view.schedules().items()) {
            rows.add(row(
                    number(item.scheduleId()), number(item.routeId()), text(item.routeName()),
                    number(item.shipId()), text(item.shipName()), text(item.shipType()),
                    dateTime(item.departTime()), text(item.status()), number(item.totalSeats()),
                    number(item.validTickets()), decimal(item.occupancyRate()),
                    bool(item.lowOccupancy())));
        }
        return encode(rows);
    }

    public byte[] revenue(ReportViews.RevenueReportView view) {
        List<String> rows = new ArrayList<>();
        rows.add(row(text("metric"), text("value")));
        rows.add(row(text("dateFrom"), date(view.dateFrom())));
        rows.add(row(text("dateTo"), date(view.dateTo())));
        rows.add(row(text("paidOrderCount"), number(view.paidOrderCount())));
        rows.add(row(text("issuedTickets"), number(view.issuedTickets())));
        rows.add(row(text("refundedTickets"), number(view.refundedTickets())));
        rows.add(row(text("netRevenue"), decimal(view.netRevenue())));
        rows.add(row(text("refundLoss"), decimal(view.refundLoss())));
        rows.add(row(text("refundRate"), decimal(view.refundRate())));
        rows.add("");
        rows.add(row(text("bucket"), text("startDate"), text("endDate"), text("netRevenue"),
                text("refundLoss"), text("refundedTickets")));
        for (ReportViews.RevenueTrendItem item : view.trend()) {
            rows.add(row(text(item.bucket()), date(item.startDate()), date(item.endDate()),
                    decimal(item.netRevenue()), decimal(item.refundLoss()), number(item.refundedTickets())));
        }
        rows.add("");
        rows.add(row(text("routeId"), text("routeName"), text("orderCount"), text("netRevenue"),
                text("shareRate")));
        for (ReportViews.RouteRevenueItem item : view.byRoute()) {
            rows.add(row(number(item.routeId()), text(item.routeName()), number(item.orderCount()),
                    decimal(item.netRevenue()), decimal(item.shareRate())));
        }
        rows.add("");
        rows.add(row(text("shipType"), text("orderCount"), text("netRevenue"), text("shareRate")));
        for (ReportViews.ShipTypeRevenueItem item : view.byShipType()) {
            rows.add(row(text(item.shipType()), number(item.orderCount()), decimal(item.netRevenue()),
                    decimal(item.shareRate())));
        }
        rows.add("");
        rows.add(row(text("reason"), text("refundedTickets"), text("refundLoss")));
        for (ReportViews.RefundReasonItem item : view.refundReasons()) {
            rows.add(row(text(item.reason()), number(item.refundedTickets()), decimal(item.refundLoss())));
        }
        return encode(rows);
    }

    public byte[] sellers(ReportViews.SellerRankingView view) {
        List<String> rows = new ArrayList<>();
        rows.add(row(text("sellerId"), text("username"), text("sellerName"), text("role"),
                text("status"), text("totalOrders"), text("totalTickets"), text("validTickets"),
                text("totalRevenue")));
        for (ReportViews.SellerPerformanceItem item : view.items()) {
            rows.add(row(number(item.sellerId()), text(item.username()), text(item.sellerName()),
                    text(item.role()), text(item.status()), number(item.totalOrders()),
                    number(item.totalTickets()), number(item.validTickets()), decimal(item.totalRevenue())));
        }
        return encode(rows);
    }
    private static String row(String... cells) {
        return String.join(",", cells);
    }

    private static String text(String value) {
        if (value == null) {
            return "";
        }
        String safe = needsFormulaEscape(value) ? "'" + value : value;
        if (safe.indexOf(',') >= 0 || safe.indexOf('"') >= 0 || safe.indexOf('\r') >= 0
                || safe.indexOf('\n') >= 0) {
            return "\"" + safe.replace("\"", "\"\"") + "\"";
        }
        return safe;
    }

    private static boolean needsFormulaEscape(String value) {
        if (value.isEmpty()) {
            return false;
        }
        char first = value.charAt(0);
        if (first == '\t' || first == '\r' || first == '\n') {
            return true;
        }
        int index = 0;
        while (index < value.length() && Character.isWhitespace(value.charAt(index))) {
            index++;
        }
        if (index >= value.length()) {
            return false;
        }
        char lead = value.charAt(index);
        return lead == '=' || lead == '+' || lead == '-' || lead == '@';
    }

    private static String number(Long value) {
        return value == null ? "" : value.toString();
    }

    private static String number(long value) {
        return Long.toString(value);
    }

    private static String decimal(BigDecimal value) {
        return value == null ? "" : value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private static String date(LocalDate value) {
        return value == null ? "" : value.toString();
    }

    private static String dateTime(LocalDateTime value) {
        return value == null ? "" : value.format(DATE_TIME_FORMATTER);
    }

    private static String bool(boolean value) {
        return Boolean.toString(value);
    }

    private static byte[] encode(List<String> rows) {
        StringBuilder builder = new StringBuilder();
        for (String row : rows) {
            builder.append(row).append("\r\n");
        }
        byte[] content = builder.toString().getBytes(StandardCharsets.UTF_8);
        byte[] result = new byte[BOM.length + content.length];
        System.arraycopy(BOM, 0, result, 0, BOM.length);
        System.arraycopy(content, 0, result, BOM.length, content.length);
        return result;
    }
}
