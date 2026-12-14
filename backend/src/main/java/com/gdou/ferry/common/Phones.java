package com.gdou.ferry.common;

import org.springframework.http.HttpStatus;

import java.util.regex.Pattern;

/**
 * 手机号校验：11 位，1 开头且第二位为 3 至 9。
 * 前端对应实现见 frontend/src/utils/presetPassengers.js（PHONE_PATTERN / normalizePhone），修改规则须同步两端。
 */
public final class Phones {

    public static final String PATTERN = "^1[3-9]\\d{9}$";
    public static final Pattern REGEX = Pattern.compile(PATTERN);

    private Phones() {
    }

    public static String normalize(String phone) {
        return phone == null ? "" : phone.trim();
    }

    public static boolean valid(String phone) {
        return phone != null && REGEX.matcher(phone).matches();
    }

    public static void require(String phone) {
        if (!valid(phone)) {
            throw new BizException("手机号格式不正确", HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
        }
    }
}
