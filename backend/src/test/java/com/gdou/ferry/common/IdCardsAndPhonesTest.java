package com.gdou.ferry.common;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdCardsAndPhonesTest {

    private static final int[] WEIGHTS = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
    private static final String CHECK_CODES = "10X98765432";

    @Test
    void acceptsValidIdCardAndNormalizesLowercaseX() {
        assertTrue(IdCards.valid("44010019900101100X"));
        assertTrue(IdCards.valid("44010019900101100x"));
        assertEquals("44010019900101100X", IdCards.normalize(" 44010019900101100x "));
    }

    @Test
    void rejectsWrongChecksumAndInvalidLengths() {
        assertFalse(IdCards.valid("440101199001011234"));
        assertFalse(IdCards.valid("44010019900101100"));
        assertFalse(IdCards.valid("44010019900101100XX"));
    }

    @Test
    void validatesGregorianBirthDateRange() {
        assertTrue(IdCards.valid(makeIdCard("44010020000229001")));
        assertFalse(IdCards.valid(makeIdCard("44010020010229001")));
        assertFalse(IdCards.valid(makeIdCard("44010019900230001")));
        assertFalse(IdCards.valid(makeIdCard("44010019901301001")));
        assertFalse(IdCards.valid(makeIdCard("44010018991231001")));
    }

    @Test
    void rejectsFutureBirthDate() {
        String tomorrow = LocalDate.now().plusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE);
        assertFalse(IdCards.valid(makeIdCard("440100" + tomorrow + "001")));
    }

    @Test
    void idCardRequireReturnsValidationError() {
        BizException exception = assertThrows(BizException.class, () -> IdCards.require("440101199001011234"));
        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals(ErrorCodes.VALIDATION_ERROR, exception.getCode());
        assertEquals("身份证号格式不正确", exception.getMessage());
    }

    @Test
    void acceptsPhoneSegmentsThreeThroughNine() {
        for (int second = 3; second <= 9; second++) {
            assertTrue(Phones.valid("1" + second + "800138000"));
        }
    }

    @Test
    void rejectsUnsupportedPhoneSegmentsAndLengths() {
        assertFalse(Phones.valid(null));
        assertFalse(Phones.valid("10800138000"));
        assertFalse(Phones.valid("11800138000"));
        assertFalse(Phones.valid("12800138000"));
        assertFalse(Phones.valid("1380013800"));
        assertFalse(Phones.valid("138001380000"));
    }

    @Test
    void normalizesPhoneWhitespaceAndRequiresSupportedFormat() {
        assertEquals("13800138000", Phones.normalize(" 13800138000 "));
        assertEquals("", Phones.normalize(null));

        BizException exception = assertThrows(BizException.class, () -> Phones.require("12012345678"));
        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatus());
        assertEquals(ErrorCodes.VALIDATION_ERROR, exception.getCode());
        assertEquals("手机号格式不正确", exception.getMessage());
    }

    private static String makeIdCard(String body17) {
        if (body17.length() != 17 || !body17.chars().allMatch(Character::isDigit)) {
            throw new IllegalArgumentException("body17 must contain 17 digits");
        }
        int sum = 0;
        for (int i = 0; i < body17.length(); i++) {
            sum += (body17.charAt(i) - '0') * WEIGHTS[i];
        }
        return body17 + CHECK_CODES.charAt(sum % 11);
    }
}
