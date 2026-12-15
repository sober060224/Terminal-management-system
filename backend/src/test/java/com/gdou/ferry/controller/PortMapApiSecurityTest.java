package com.gdou.ferry.controller;

import com.gdou.ferry.common.LoginUser;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import com.gdou.ferry.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 三端实时航线图与票价标准接口的安全边界集成测试（H2 + Spring Security）。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:port_map_sec_test;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "ferry.remember-me-key=test-remember-me-key-port-map-sec"
})
class PortMapApiSecurityTest {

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
    void 乘客地图接口要求登录且三端放行() throws Exception {
        mockMvc.perform(get("/api/ports/map"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("NOT_LOGGED_IN"));

        mockMvc.perform(get("/api/ports/map").with(user(loginFor(Role.PASSENGER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.scope").value("PASSENGER"));

        mockMvc.perform(get("/api/ports/map").with(user(loginFor(Role.SELLER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scope").value("PASSENGER"));

        mockMvc.perform(get("/api/ports/map").with(user(loginFor(Role.ADMIN))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scope").value("PASSENGER"));
    }

    @Test
    void 售票员地图接口拒绝乘客并放行售票员与管理员() throws Exception {
        mockMvc.perform(get("/api/seller/ports/map"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("NOT_LOGGED_IN"));

        mockMvc.perform(get("/api/seller/ports/map").with(user(loginFor(Role.PASSENGER))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(get("/api/seller/ports/map").with(user(loginFor(Role.SELLER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scope").value("SELLER"));

        mockMvc.perform(get("/api/seller/ports/map").with(user(loginFor(Role.ADMIN))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scope").value("SELLER"));
    }

    @Test
    void 管理员空闲船只与票价标准接口仅放行管理员并受CSRF保护() throws Exception {
        mockMvc.perform(get("/api/admin/ports/idle-ships").with(user(loginFor(Role.PASSENGER))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(get("/api/admin/ports/idle-ships").with(user(loginFor(Role.SELLER))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(get("/api/admin/ports/idle-ships").with(user(loginFor(Role.ADMIN))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(get("/api/admin/route-fares").with(user(loginFor(Role.SELLER))))
                .andExpect(status().isForbidden());

        LoginUser admin = loginFor(Role.ADMIN);
        mockMvc.perform(put("/api/admin/route-fares/1")
                        .with(user(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"basePrice\":100,\"extraFee\":20}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/admin/route-fares/1")
                        .with(user(admin))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"basePrice\":60000000,\"extraFee\":50000000}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    private LoginUser loginFor(Role role) {
        User u = new User();
        u.setUsername("pm" + role.name().charAt(0) + (System.nanoTime() % 1_000_000_000L));
        u.setPassword("{noop}x");
        u.setRole(role);
        u.setName("安全测试" + role.name());
        u.setPhone("13800138000");
        u.setIdCard("440101199001011233");
        u.setStatus(UserStatus.ACTIVE);
        return new LoginUser(userRepository.saveAndFlush(u));
    }
}
