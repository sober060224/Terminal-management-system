package com.gdou.ferry.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模块二表单的字段级校验。
 *
 * <p>重点覆盖票价下限：任务书的完整性约束写的是「票价大于 0」，
 * 只写 {@code @DecimalMin("0.00")} 会让 0 元票通过（PR #11 审阅 P2-2）。
 */
class AdminFormsValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private static AdminForms.ScheduleForm schedule(String price) {
        return new AdminForms.ScheduleForm(1L, 1L,
                LocalDateTime.of(2026, 12, 1, 8, 0), new BigDecimal(price));
    }

    @Test
    void 新增班次的票价为0时报错() {
        Set<ConstraintViolation<AdminForms.ScheduleForm>> violations = validator.validate(schedule("0"));

        assertFalse(violations.isEmpty());
        assertTrue(violations.stream().anyMatch(v -> v.getMessage().contains("票价")));
    }

    @Test
    void 新增班次的票价为0点00时报错() {
        Set<ConstraintViolation<AdminForms.ScheduleForm>> violations = validator.validate(schedule("0.00"));

        assertFalse(violations.isEmpty());
    }

    @Test
    void 新增班次的票价为负时报错() {
        Set<ConstraintViolation<AdminForms.ScheduleForm>> violations = validator.validate(schedule("-1"));

        assertFalse(violations.isEmpty());
    }

    @Test
    void 新增班次的票价为0点01时通过() {
        assertTrue(validator.validate(schedule("0.01")).isEmpty());
    }

    @Test
    void 编辑班次只传0元票价时报错() {
        AdminForms.ScheduleUpdateForm form =
                new AdminForms.ScheduleUpdateForm(null, null, new BigDecimal("0.00"));

        assertFalse(validator.validate(form).isEmpty());
    }

    @Test
    void 批量生成的票价为0时报错() {
        AdminForms.BatchScheduleForm form = new AdminForms.BatchScheduleForm(1L, 1L,
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3),
                LocalTime.of(8, 0), BigDecimal.ZERO);

        assertFalse(validator.validate(form).isEmpty());
    }
}
