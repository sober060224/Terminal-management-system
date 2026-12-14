package com.gdou.ferry.dto;

import com.gdou.ferry.entity.UserStatus;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminUserFormsTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void updateRejectsUsernamePasswordAndStatusFields() {
        assertRejected("{\"username\":\"another-name\"}", "用户名不可修改");
        assertRejected("{\"password\":\"123456\"}", "密码不可通过资料编辑接口修改");
        assertRejected("{\"status\":\"DISABLED\"}", "状态请使用启用/禁用接口修改");
    }

    @Test
    void updateAcceptsEditableFields() throws Exception {
        AdminUserForms.UpdateUserRequest form = mapper.readValue(
                "{\"name\":\"新姓名\",\"phone\":\"13800000000\"}",
                AdminUserForms.UpdateUserRequest.class);

        assertTrue(validator.validate(form).isEmpty());
        assertTrue(form.hasAnyField());
    }

    @Test
    void createUserUsernameBoundaryIsFourToTwenty() {
        assertTrue(validator.validate(create("abcd")).isEmpty());
        assertTrue(validator.validate(create("a".repeat(20))).isEmpty());
        assertEquals(1, validator.validate(create("abc")).size());
        assertEquals(1, validator.validate(create("a".repeat(21))).size());
    }

    @Test
    void statusRequestParsesOnlyKnownValues() {
        assertEquals(UserStatus.ACTIVE,
                new AdminUserForms.StatusRequest("ACTIVE").parsedStatus());
        assertEquals(UserStatus.DISABLED,
                new AdminUserForms.StatusRequest("DISABLED").parsedStatus());
        assertEquals(UserStatus.PENDING, new AdminUserForms.StatusRequest("PENDING").parsedStatus());
        assertNull(new AdminUserForms.StatusRequest("UNKNOWN").parsedStatus());
    }

    @Test
    void createAndUpdateRejectPhoneOutsideSupportedSegments() {
        AdminUserForms.CreateUserRequest create = new AdminUserForms.CreateUserRequest(
                "staff1", "123456", "员工", "12012345678", "440100199001010015", "SELLER");
        AdminUserForms.UpdateUserRequest update = new AdminUserForms.UpdateUserRequest(
                null, "12012345678", null, null, null, null, null);

        assertFalse(validator.validate(create).isEmpty());
        assertFalse(validator.validate(update).isEmpty());
    }

    private AdminUserForms.CreateUserRequest create(String username) {
        return new AdminUserForms.CreateUserRequest(
                username, "123456", "员工", "13800000000", "440100199001010015", "SELLER");
    }
    private void assertRejected(String json, String expectedMessage) {
        AdminUserForms.UpdateUserRequest form;
        try {
            form = mapper.readValue(json, AdminUserForms.UpdateUserRequest.class);
        } catch (Exception e) {
            throw new AssertionError("JSON 应可绑定，再由 Bean Validation 拒绝", e);
        }
        Set<? extends jakarta.validation.ConstraintViolation<?>> violations = validator.validate(form);
        assertEquals(1, violations.size());
        assertEquals(expectedMessage, violations.iterator().next().getMessage());
    }
}
