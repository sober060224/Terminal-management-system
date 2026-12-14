package com.gdou.ferry.common;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.security.authentication.DisabledException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 破损 JSON 与路径参数类型错误过去会落到兜底 500，调用方看不出是自己写错了（P2-1）。
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void 破损JSON返回400校验错误() {
        ResponseEntity<Result<Void>> response = handler.handleBadRequest(
                new HttpMessageNotReadableException("bad", new MockHttpInputMessage(new byte[0])));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertFalse(response.getBody().isSuccess());
        assertEquals(ErrorCodes.VALIDATION_ERROR, response.getBody().getCode());
        assertTrue(response.getBody().getMessage().contains("JSON"));
    }

    @Test
    void 路径参数类型不对返回400并指出参数名() {
        ResponseEntity<Result<Void>> response = handler.handleBadRequest(
                new MethodArgumentTypeMismatchException("abc", Long.class, "id", null, null));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertFalse(response.getBody().isSuccess());
        assertEquals(ErrorCodes.VALIDATION_ERROR, response.getBody().getCode());
        assertTrue(response.getBody().getMessage().contains("id"));
    }

    @Test
    void 查询参数日期格式不对返回400并指出参数名() {
        ResponseEntity<Result<Void>> response = handler.handleBadRequest(
                new MethodArgumentTypeMismatchException("abc", LocalDate.class, "dateFrom", null, null));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertFalse(response.getBody().isSuccess());
        assertEquals(ErrorCodes.VALIDATION_ERROR, response.getBody().getCode());
        assertTrue(response.getBody().getMessage().contains("dateFrom"));
    }

    @Test
    void 非活跃账号异常按中文状态映射并兜底默认禁用文案() {
        ResponseEntity<Result<Void>> pending = handler.handleAuthError(
                new DisabledException("账号待审核，暂不可登录"));
        assertEquals(HttpStatus.FORBIDDEN, pending.getStatusCode());
        assertEquals(ErrorCodes.FORBIDDEN, pending.getBody().getCode());
        assertEquals("账号待审核，暂不可登录", pending.getBody().getMessage());

        ResponseEntity<Result<Void>> rejected = handler.handleAuthError(
                new DisabledException("账号审核未通过，无法登录"));
        assertEquals(HttpStatus.FORBIDDEN, rejected.getStatusCode());
        assertEquals("账号审核未通过，无法登录", rejected.getBody().getMessage());

        ResponseEntity<Result<Void>> unavailable = handler.handleAuthError(
                new DisabledException("账号当前不可登录"));
        assertEquals(HttpStatus.FORBIDDEN, unavailable.getStatusCode());
        assertEquals(ErrorCodes.FORBIDDEN, unavailable.getBody().getCode());
        assertEquals("账号当前不可登录", unavailable.getBody().getMessage());

        ResponseEntity<Result<Void>> nullMessage = handler.handleAuthError(
                new DisabledException(null));
        assertEquals(HttpStatus.FORBIDDEN, nullMessage.getStatusCode());
        assertEquals(ErrorCodes.FORBIDDEN, nullMessage.getBody().getCode());
        assertEquals("账号已被禁用", nullMessage.getBody().getMessage());

        ResponseEntity<Result<Void>> fallback = handler.handleAuthError(
                new DisabledException("User is disabled"));
        assertEquals(HttpStatus.FORBIDDEN, fallback.getStatusCode());
        assertEquals("账号已被禁用", fallback.getBody().getMessage());
    }
}
