package com.gdou.ferry.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/**
 * 航线票价标准表单（基础价 + 航程附加费）。
 *
 * <p>系统计算标准价 = 基础价 + 航程附加费，不要求管理员直接填总价。
 */
public record RouteFareForm(
        @NotNull(message = "基础票价不能为空")
        @DecimalMin(value = "0.0", inclusive = false, message = "基础票价必须大于 0")
        @Digits(integer = 8, fraction = 2, message = "基础票价最多 8 位整数、2 位小数")
        BigDecimal basePrice,

        @NotNull(message = "航程附加费不能为空")
        @DecimalMin(value = "0.0", message = "航程附加费不能为负数")
        @Digits(integer = 8, fraction = 2, message = "航程附加费最多 8 位整数、2 位小数")
        BigDecimal extraFee
) {
}
