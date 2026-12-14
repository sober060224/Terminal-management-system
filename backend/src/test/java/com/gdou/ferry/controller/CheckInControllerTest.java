package com.gdou.ferry.controller;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.common.LoginUser;
import com.gdou.ferry.common.Result;
import com.gdou.ferry.dto.CheckInForms;
import com.gdou.ferry.dto.CheckInViews;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import com.gdou.ferry.repository.UserRepository;
import com.gdou.ferry.service.CheckInService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CheckInControllerTest {

    private final CheckInService checkInService = mock(CheckInService.class);
    private final CheckInController controller = new CheckInController(checkInService);
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void 提交请求拒绝伪造检票员字段并校验班次号() {
        assertViolation(new CheckInForms.SubmitRequest(1L, 1L, null, 99L, null), "sellerId");
        assertViolation(new CheckInForms.SubmitRequest(1L, 1L, null, null, 99L), "userId");
        assertViolation(new CheckInForms.SubmitRequest(null, 1L, null, null, null), "scheduleId");
        assertViolation(new CheckInForms.SubmitRequest(0L, 1L, null, null, null), "scheduleId");
        assertViolation(new CheckInForms.SubmitRequest(1L, 0L, null, null, null), "ticketId");
    }

    @Test
    void 记录分页非法页码与大小在控制器入口返回参数错误() {
        assertPageValidation(() -> controller.listRecords(1L, null, 0, 10));
        assertPageValidation(() -> controller.listRecords(1L, null, 1, 0));
        assertPageValidation(() -> controller.listRecords(1L, null, 1, 101));
        verifyNoInteractions(checkInService);
    }

    @Test
    void 提交成功部分成功与未通过使用固定消息且身份来自登录态() {
        LoginUser loginUser = loginUser(900L, Role.SELLER);
        CheckInForms.SubmitRequest form = new CheckInForms.SubmitRequest(1L, 10L, null, null, null);
        when(checkInService.submit(any(CheckInForms.SubmitRequest.class), same(loginUser)))
                .thenReturn(submitView(1, 0, 0))
                .thenReturn(submitView(1, 1, 0))
                .thenReturn(submitView(0, 1, 0));

        assertEquals("检票成功", controller.submit(form, loginUser).getMessage());
        assertEquals("部分检票成功", controller.submit(form, loginUser).getMessage());
        assertEquals("检票未通过", controller.submit(form, loginUser).getMessage());
        verify(checkInService, org.mockito.Mockito.times(3)).submit(
                any(CheckInForms.SubmitRequest.class), same(loginUser));
    }

    @Test
    void 全部检票响应视图不包含敏感字段名() {
        Set<String> forbidden = Set.of("idCard", "phone", "password", "passwordHash");
        for (Class<?> nested : CheckInViews.class.getDeclaredClasses()) {
            if (!nested.isRecord()) {
                continue;
            }
            Arrays.stream(nested.getRecordComponents())
                    .map(RecordComponent::getName)
                    .forEach(name -> assertFalse(forbidden.contains(name),
                            nested.getSimpleName() + " 暴露了敏感字段 " + name));
        }
    }

    @Test
    void 控制器直接转发预查查询参数() {
        CheckInViews.PreviewView preview = new CheckInViews.PreviewView(
                "TICKET", null, 20L, "已支付", 1, 1, 0, List.of());
        when(checkInService.preview(1L, 10L, null)).thenReturn(preview);

        Result<CheckInViews.PreviewView> result = controller.preview(1L, 10L, null);

        assertEquals(preview, result.getData());
    }

    private void assertViolation(CheckInForms.SubmitRequest request, String property) {
        Set<ConstraintViolation<CheckInForms.SubmitRequest>> violations = validator.validate(request);
        assertFalse(violations.isEmpty());
        assertEquals(true, violations.stream()
                .anyMatch(violation -> property.equals(violation.getPropertyPath().toString())));
    }

    private static void assertPageValidation(org.junit.jupiter.api.function.Executable executable) {
        BizException error = assertThrows(BizException.class, executable);
        assertEquals(ErrorCodes.VALIDATION_ERROR, error.getCode());
    }

    private static CheckInViews.SubmitView submitView(int success, int failed, int skipped) {
        return new CheckInViews.SubmitView(
                "TICKET", null, 20L, "已支付", success, failed, skipped, null, List.of());
    }

    private static LoginUser loginUser(Long id, Role role) {
        User user = new User();
        user.setId(id);
        user.setUsername("user" + id);
        user.setPassword("x");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        return new LoginUser(user);
    }
}

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:checkin-sec;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "ferry.remember-me-key=test-remember-me-key-checkin-sec"
})
class CheckInApiSecurityTest {

    @Autowired
    private WebApplicationContext wac;
    @Autowired
    private UserRepository userRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .apply(springSecurity())
                .build();
    }

    @Test
    void 检票接口未登录返回四零一且乘客返回四零三() throws Exception {
        mockMvc.perform(get("/api/seller/check-ins/schedules"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(containsString("\"code\":\"NOT_LOGGED_IN\"")));

        LoginUser passenger = loginFor(Role.PASSENGER);
        mockMvc.perform(get("/api/seller/check-ins/schedules").with(user(passenger)))
                .andExpect(status().isForbidden())
                .andExpect(content().string(containsString("\"code\":\"FORBIDDEN\"")));
    }

    @Test
    void 售票员与管理员均可访问检票班次列表() throws Exception {
        LoginUser seller = loginFor(Role.SELLER);
        LoginUser admin = loginFor(Role.ADMIN);

        mockMvc.perform(get("/api/seller/check-ins/schedules").with(user(seller)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/seller/check-ins/schedules").with(user(admin)))
                .andExpect(status().isOk());
    }

    @Test
    void 提交接口缺CSRF返回四零三且伪造sellerId返回参数错误() throws Exception {
        LoginUser seller = loginFor(Role.SELLER);
        String body = "{\"scheduleId\":1,\"ticketId\":1}";

        mockMvc.perform(post("/api/seller/check-ins")
                        .with(user(seller))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/seller/check-ins")
                        .with(user(seller))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduleId\":1,\"ticketId\":1,\"sellerId\":99}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("\"code\":\"VALIDATION_ERROR\"")));
    }

    private LoginUser loginFor(Role role) {
        String suffix = Long.toString(System.nanoTime() & 0x7fffffffL);
        User user = new User();
        user.setUsername(role.name().substring(0, 1).toLowerCase() + "-" + suffix);
        user.setPassword("x");
        user.setRole(role);
        user.setName(role.name() + "用户");
        user.setPhone("13800138000");
        user.setIdCard("440100199001010015");
        user.setStatus(UserStatus.ACTIVE);
        user = userRepository.saveAndFlush(user);
        return new LoginUser(user);
    }
}
