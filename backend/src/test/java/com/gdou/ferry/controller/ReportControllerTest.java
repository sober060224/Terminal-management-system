package com.gdou.ferry.controller;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.common.LoginUser;
import com.gdou.ferry.dto.ReportViews;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import com.gdou.ferry.service.ReportService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class ReportControllerTest {

    private final ReportService reportService = mock(ReportService.class);
    private final AdminReportController adminController = new AdminReportController(reportService);
    private final SellerPerformanceController sellerController = new SellerPerformanceController(reportService);

    @Test
    void 报表响应record不暴露敏感字段() {
        Set<String> forbidden = Set.of("idCard", "phone", "password", "passwordHash");
        for (Class<?> nested : ReportViews.class.getDeclaredClasses()) {
            if (!nested.isRecord()) {
                continue;
            }
            for (RecordComponent component : nested.getRecordComponents()) {
                assertFalse(forbidden.contains(component.getName()),
                        nested.getSimpleName() + " 暴露了敏感字段 " + component.getName());
            }
        }
    }

    @Test
    void 销售与上座率非法分页在控制器入口校验且不调用服务() {
        assertValidation(() -> adminController.sales(null, null, "day", 0, 20));
        assertValidation(() -> adminController.sales(null, null, "day", 1, 0));
        assertValidation(() -> adminController.sales(null, null, "day", 1, 101));
        assertValidation(() -> adminController.occupancy(null, null, "asc", false, 0, 20));
        assertValidation(() -> adminController.occupancy(null, null, "asc", false, 1, 0));
        assertValidation(() -> adminController.occupancy(null, null, "asc", false, 1, 101));
        verifyNoInteractions(reportService);
    }

    @Test
    void 个人业绩接口拒绝sellerId与userId含空串() {
        LoginUser loginUser = loginUser();
        assertValidation(() -> sellerController.performance(null, null, "99", null, loginUser));
        assertValidation(() -> sellerController.performance(null, null, null, "99", loginUser));
        assertValidation(() -> sellerController.performance(null, null, "", null, loginUser));
        assertValidation(() -> sellerController.performance(null, null, null, "", loginUser));
        verifyNoInteractions(reportService);
    }

    private static LoginUser loginUser() {
        User user = new User();
        user.setId(7L);
        user.setUsername("seller");
        user.setPassword("x");
        user.setRole(Role.SELLER);
        user.setStatus(UserStatus.ACTIVE);
        return new LoginUser(user);
    }

    private static void assertValidation(org.junit.jupiter.api.function.Executable executable) {
        BizException error = assertThrows(BizException.class, executable);
        assertEquals(ErrorCodes.VALIDATION_ERROR, error.getCode());
    }
}

@org.springframework.boot.test.context.SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:report-security;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "ferry.remember-me-key=test-remember-me-key-report-security"
})
class ReportApiSecurityTest {

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.web.context.WebApplicationContext wac;
    @org.springframework.beans.factory.annotation.Autowired
    private com.gdou.ferry.repository.UserRepository userRepository;
    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private org.springframework.test.web.servlet.MockMvc mockMvc;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        jdbc.execute(databaseViewSql());
        mockMvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(wac)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    @org.junit.jupiter.api.Test
    void 未登录返回四零一且乘客不能访问报表() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/admin/reports/overview"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.containsString("\"code\":\"NOT_LOGGED_IN\"")));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/seller/performance"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isUnauthorized());

        LoginUser passenger = loginFor(Role.PASSENGER);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/admin/reports/overview")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(passenger)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/admin/reports/export?type=sales")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(passenger)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/seller/performance")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(passenger)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
    }

    @org.junit.jupiter.api.Test
    void 售票员只能访问个人业绩且伪造身份返回参数错误() throws Exception {
        LoginUser seller = loginFor(Role.SELLER);
        String[] adminPaths = {
                "/api/admin/reports/overview",
                "/api/admin/reports/sales",
                "/api/admin/reports/occupancy",
                "/api/admin/reports/revenue",
                "/api/admin/reports/sellers",
                "/api/admin/reports/export?type=sales"
        };
        for (String path : adminPaths) {
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                            .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(seller)))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        }
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/seller/performance")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(seller)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/seller/performance?sellerId=99")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(seller)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.containsString("\"code\":\"VALIDATION_ERROR\"")));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/seller/performance?userId=99")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(seller)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
    }

    @org.junit.jupiter.api.Test
    void 管理员七个接口可访问且导出是带BOM的CSV() throws Exception {
        LoginUser admin = loginFor(Role.ADMIN);
        String[] paths = {
                "/api/admin/reports/overview",
                "/api/admin/reports/sales",
                "/api/admin/reports/occupancy",
                "/api/admin/reports/revenue",
                "/api/admin/reports/sellers",
                "/api/seller/performance"
        };
        for (String path : paths) {
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                            .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(admin)))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        }
        var result = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/admin/reports/export?type=sales")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(admin)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .contentTypeCompatibleWith("text/csv"))
                .andReturn();
        byte[] body = result.getResponse().getContentAsByteArray();
        org.junit.jupiter.api.Assertions.assertArrayEquals(
                new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF},
                new byte[]{body[0], body[1], body[2]});

        for (String exportType : new String[]{"occupancy", "revenue", "sellers"}) {
            mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                            "/api/admin/reports/export")
                            .param("type", exportType)
                            .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(admin)))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                            .contentTypeCompatibleWith("text/csv"));
        }
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/admin/reports/export")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(admin)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.containsString("\"code\":\"VALIDATION_ERROR\"")));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/seller/performance?sellerId=99")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(admin)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
    }

    @org.junit.jupiter.api.Test
    void 非法日期倒置半边日期和趋势粒度返回参数错误() throws Exception {
        LoginUser admin = loginFor(Role.ADMIN);
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/admin/reports/sales")
                        .param("dateFrom", "2026-12-10")
                        .param("dateTo", "2026-12-01")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(admin)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.containsString("\"code\":\"VALIDATION_ERROR\"")));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/admin/reports/overview")
                        .param("dateFrom", "2026-12-01")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(admin)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                        "/api/admin/reports/sales")
                        .param("granularity", "year")
                        .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(admin)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.containsString("\"code\":\"VALIDATION_ERROR\"")));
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

    private static String databaseViewSql() {
        try {
            java.nio.file.Path path = java.nio.file.Path.of("..", "database.sql");
            if (!java.nio.file.Files.exists(path)) {
                path = java.nio.file.Path.of("database.sql");
            }
            String sql = java.nio.file.Files.readString(path, java.nio.charset.StandardCharsets.UTF_8);
            int start = sql.indexOf("CREATE OR REPLACE VIEW v_seller_performance AS");
            int end = sql.indexOf("-- ====================", start);
            if (start < 0 || end < 0) {
                throw new IllegalStateException("database.sql 中找不到 v_seller_performance 原文");
            }
            return sql.substring(start, end).strip();
        } catch (java.io.IOException error) {
            throw new IllegalStateException("无法读取 database.sql", error);
        }
    }
}
