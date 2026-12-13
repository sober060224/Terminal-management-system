package com.gdou.ferry.controller;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.common.LoginUser;
import com.gdou.ferry.common.Result;
import com.gdou.ferry.dto.ReportViews;
import com.gdou.ferry.service.ReportService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** 售票员个人业绩接口；身份只读取登录态，不接受 sellerId/userId。 */
@RestController
@RequestMapping("/api/seller/performance")
public class SellerPerformanceController {

    private final ReportService reportService;

    public SellerPerformanceController(ReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping
    public Result<ReportViews.PersonalPerformanceView> performance(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(required = false) String sellerId,
            @RequestParam(required = false) String userId,
            @AuthenticationPrincipal LoginUser loginUser) {
        if (sellerId != null || userId != null) {
            throw new BizException(
                    "个人业绩接口不允许指定 sellerId 或 userId",
                    HttpStatus.BAD_REQUEST,
                    ErrorCodes.VALIDATION_ERROR);
        }
        return Result.ok(reportService.personalPerformance(loginUser.getId(), dateFrom, dateTo));
    }
}
