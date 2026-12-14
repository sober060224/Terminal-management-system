package com.gdou.ferry.dto;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileFormsTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void updateProfileAcceptsNameAndPhone() throws Exception {
        ProfileForms.UpdateProfileRequest form = mapper.readValue(
                "{\"name\":\"新姓名\",\"phone\":\"13800000000\"}",
                ProfileForms.UpdateProfileRequest.class);

        assertTrue(validator.validate(form).isEmpty());
        assertTrue(form.hasAnyField());
    }

    @Test
    void updateProfileRejectsFieldsOwnedByAdminOrPasswordFlow() {
        assertRejected("username", "\"other-name\"", "用户名不可自行修改");
        assertRejected("role", "\"ADMIN\"", "角色不可自行修改");
        assertRejected("idCard", "\"440100199001010015\"", "身份证号不可自行修改");
        assertRejected("status", "\"DISABLED\"", "状态不可自行修改");
        assertRejected("password", "\"123456\"", "密码请通过修改密码接口更新");
    }

    @Test
    void updateProfileRejectsPhoneOutsideSupportedSegments() {
        ProfileForms.UpdateProfileRequest form = new ProfileForms.UpdateProfileRequest(
                null, "12012345678", null, null, null, null, null);

        assertFalse(validator.validate(form).isEmpty());
    }

    @Test
    void emptyUpdateHasNoEditableField() {
        assertFalse(new ProfileForms.UpdateProfileRequest(null, null, null, null, null, null, null).hasAnyField());
    }

    private void assertRejected(String field, String value, String expectedMessage) {
        ProfileForms.UpdateProfileRequest form;
        try {
            form = mapper.readValue("{\"" + field + "\":" + value + "}",
                    ProfileForms.UpdateProfileRequest.class);
        } catch (Exception e) {
            throw new AssertionError("JSON 应可绑定，再由 Bean Validation 拒绝", e);
        }
        Set<? extends jakarta.validation.ConstraintViolation<?>> violations = validator.validate(form);
        assertEquals(1, violations.size());
        assertEquals(expectedMessage, violations.iterator().next().getMessage());
    }
}
