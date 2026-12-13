package com.gdou.ferry.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.Positive;

/**
 * 检票提交请求。
 *
 * <p>检票员身份只能来自登录态；请求体显式拒绝 sellerId / userId，
 * 防止调用方伪造检票人。
 */
public final class CheckInForms {

    private CheckInForms() {
    }

    public record SubmitRequest(
            @NotNull(message = "班次 ID 不能为空")
            @Positive(message = "班次 ID 必须为正整数")
            Long scheduleId,

            @Positive(message = "票号必须为正整数")
            Long ticketId,

            @Positive(message = "订单号必须为正整数")
            Long orderId,

            @Null(message = "禁止传递 sellerId，检票员身份由登录态确定")
            Long sellerId,

            @Null(message = "禁止传递 userId，检票员身份由登录态确定")
            Long userId
    ) {
    }
}
