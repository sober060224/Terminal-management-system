package com.gdou.ferry.common;

import org.springframework.http.HttpStatus;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Locale;

/**
 * 身份证号校验（GB 11643 18 位格式、末位校验位与合法出生日期）。
 *
 * 校验 1900-01-01 至当日的公历出生日期，不做联网实名核验。
 * 前端对应实现见 frontend/src/utils/presetPassengers.js（isValidIdCard / hasValidBirthDate），修改规则须同步两端。
 */
public final class IdCards {

    private static final int[] WEIGHTS = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};

    /** 校验位映射：sum % 11 的取值按 1、0、X、9、8、7、6、5、4、3、2 排列。 */
    private static final char[] CHECK_CODES = {'1', '0', 'X', '9', '8', '7', '6', '5', '4', '3', '2'};

    private IdCards() {
    }

    /** 仅做半角 trim 与大写转换，不折叠全角空格或全角数字。 */
    public static String normalize(String idCard) {
        return idCard == null ? "" : idCard.trim().toUpperCase(Locale.ROOT);
    }

    public static boolean valid(String idCard) {
        return idCard != null && checksumOf(idCard) == 0;
    }

    /** 校验身份证号，不合法抛 400 VALIDATION_ERROR。 */
    public static void require(String idCard) {
        if (!valid(idCard)) {
            throw new BizException("身份证号格式不正确", HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
        }
    }

    private static int checksumOf(String idCard) {
        if (idCard.length() != 18) {
            return -1;
        }
        String digits = idCard.substring(0, 17);
        for (int i = 0; i < 17; i++) {
            char c = digits.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
        }
        if (!hasValidBirthDate(digits)) {
            return -1;
        }
        int sum = 0;
        for (int i = 0; i < 17; i++) {
            sum += (digits.charAt(i) - '0') * WEIGHTS[i];
        }
        return CHECK_CODES[sum % 11] == Character.toUpperCase(idCard.charAt(17)) ? 0 : -1;
    }

    private static boolean hasValidBirthDate(String digits) {
        int year = Integer.parseInt(digits.substring(6, 10));
        int month = Integer.parseInt(digits.substring(10, 12));
        int day = Integer.parseInt(digits.substring(12, 14));
        if (year < 1900) {
            return false;
        }
        try {
            LocalDate birthDate = LocalDate.of(year, month, day);
            return !birthDate.isAfter(LocalDate.now());
        } catch (DateTimeException e) {
            return false;
        }
    }
}
