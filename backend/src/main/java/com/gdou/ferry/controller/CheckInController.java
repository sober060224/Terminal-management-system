package com.gdou.ferry.controller;

import com.gdou.ferry.common.LoginUser;
import com.gdou.ferry.common.Result;
import com.gdou.ferry.dto.CheckInForms;
import com.gdou.ferry.dto.CheckInViews;
import com.gdou.ferry.dto.PageQuery;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.dto.ScheduleReference;
import com.gdou.ferry.service.CheckInService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 模块四：检票乘船管理。
 *
 * <p>权限由 SecurityConfig 对 /api/seller/** 统一限定为 SELLER / ADMIN；
 * 检票员身份只取登录态，不从请求体读取。
 */
@RestController
@RequestMapping("/api/seller/check-ins")
public class CheckInController {

    private final CheckInService checkInService;

    public CheckInController(CheckInService checkInService) {
        this.checkInService = checkInService;
    }

    @GetMapping("/schedules")
    public Result<List<ScheduleReference>> listSchedules(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(required = false) String status) {
        return Result.ok(checkInService.listSchedules(dateFrom, dateTo, status));
    }

    @GetMapping("/preview")
    public Result<CheckInViews.PreviewView> preview(
            @RequestParam Long scheduleId,
            @RequestParam(required = false) Long ticketId,
            @RequestParam(required = false) Long orderId) {
        return Result.ok(checkInService.preview(scheduleId, ticketId, orderId));
    }

    @PostMapping
    public Result<CheckInViews.SubmitView> submit(
            @Valid @RequestBody CheckInForms.SubmitRequest form,
            @AuthenticationPrincipal LoginUser loginUser) {
        CheckInViews.SubmitView view = checkInService.submit(form, loginUser);
        String message;
        if (view.successCount() > 0 && view.failedCount() == 0 && view.skippedCount() == 0) {
            message = "检票成功";
        } else if (view.successCount() > 0) {
            message = "部分检票成功";
        } else {
            message = "检票未通过";
        }
        return Result.ok(message, view);
    }

    @GetMapping
    public Result<PageView<CheckInViews.RecordView>> listRecords(
            @RequestParam Long scheduleId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return Result.ok(checkInService.listRecords(scheduleId, status, new PageQuery(page, size)));
    }

    @GetMapping("/summary")
    public Result<CheckInViews.SummaryView> summary(@RequestParam Long scheduleId) {
        return Result.ok(checkInService.summary(scheduleId));
    }
}
