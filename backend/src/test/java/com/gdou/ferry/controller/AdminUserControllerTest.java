package com.gdou.ferry.controller;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.common.Result;
import com.gdou.ferry.dto.AdminUserForms;
import com.gdou.ferry.dto.UserView;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import com.gdou.ferry.service.UserService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminUserControllerTest {

    private final UserService userService = mock(UserService.class);
    private final AdminUserController controller = new AdminUserController(userService);

    @Test
    void listRejectsPageSizeAboveHundred() {
        BizException e = assertThrows(BizException.class,
                () -> controller.list(null, null, null, 1, 101));

        assertEquals(ErrorCodes.VALIDATION_ERROR, e.getCode());
    }

    @Test
    void createReturnsSafeUserView() {
        User user = user();
        when(userService.createUser(any(AdminUserForms.CreateUserRequest.class))).thenReturn(user);

        Result<UserView> result = controller.create(new AdminUserForms.CreateUserRequest(
                "staff1", "123456", "员工", "13800000000", "440100199001010015", "SELLER"));

        assertEquals("staff1", result.getData().username());
        assertFalse(result.getData().toString().contains("password"));
    }

    @Test
    void changeStatusDelegatesParsedStatus() {
        User user = user();
        user.setStatus(UserStatus.DISABLED);
        when(userService.changeStatus(7L, UserStatus.DISABLED)).thenReturn(user);

        Result<UserView> result = controller.changeStatus(
                7L, new AdminUserForms.StatusRequest("DISABLED"));

        assertEquals(UserStatus.DISABLED, result.getData().status());
        verify(userService).changeStatus(7L, UserStatus.DISABLED);
    }

    private User user() {
        User user = new User();
        user.setId(7L);
        user.setUsername("staff1");
        user.setPassword("hashed-password");
        user.setName("员工");
        user.setPhone("13800000000");
        user.setIdCard("440100199001010015");
        user.setRole(Role.SELLER);
        user.setStatus(UserStatus.ACTIVE);
        return user;
    }
}
