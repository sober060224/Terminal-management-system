package com.gdou.ferry.dto;

import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserViewTest {

    @Test
    void serializedUserViewNeverContainsPassword() {
        User user = new User();
        user.setId(7L);
        user.setUsername("seller1");
        user.setPassword("hashed-password");
        user.setName("张售票");
        user.setPhone("13800000002");
        user.setIdCard("440100199001010015");
        user.setRole(Role.SELLER);
        user.setStatus(UserStatus.ACTIVE);

        String json = new ObjectMapper().writeValueAsString(UserView.from(user));

        assertTrue(json.contains("\"idCard\":\"440100199001010015\""));
        assertFalse(json.contains("password"));
        assertFalse(json.contains("hashed-password"));
    }
}
