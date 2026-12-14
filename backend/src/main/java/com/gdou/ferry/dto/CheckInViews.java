package com.gdou.ferry.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 检票乘船管理的只读响应契约。
 *
 * <p>这里只允许出现检票业务需要展示的安全字段，不包含身份证号、手机号、
 * 密码或密码哈希。
 */
public final class CheckInViews {

    private CheckInViews() {
    }

    public record PreviewItemView(
            Long ticketId,
            Long orderId,
            Long scheduleId,
            String seatNo,
            String passengerName,
            String ticketStatus,
            boolean checkable,
            String failReason) {
    }

    public record PreviewView(
            String mode,
            ScheduleReference schedule,
            Long orderId,
            String orderStatus,
            int totalCount,
            int checkableCount,
            int uncheckableCount,
            List<PreviewItemView> items) {
    }

    public record SubmitItemView(
            Long checkInId,
            Long ticketId,
            Long orderId,
            Long scheduleId,
            String seatNo,
            String passengerName,
            String ticketStatus,
            String outcome,
            String failReason,
            LocalDateTime checkTime) {
    }

    public record SubmitView(
            String mode,
            ScheduleReference schedule,
            Long orderId,
            String orderStatus,
            int successCount,
            int failedCount,
            int skippedCount,
            UserReference seller,
            List<SubmitItemView> items) {
    }

    public record RecordView(
            Long id,
            Long ticketId,
            Long orderId,
            Long scheduleId,
            String seatNo,
            String passengerName,
            String status,
            String failReason,
            LocalDateTime checkTime,
            UserReference seller) {
    }

    public record SummaryView(
            ScheduleReference schedule,
            long totalSold,
            long checkedInCount,
            long uncheckedCount) {
    }
}
