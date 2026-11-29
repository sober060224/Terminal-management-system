package com.gdou.ferry.controller;

import com.gdou.ferry.common.Result;
import com.gdou.ferry.dto.AdminUserForms;
import com.gdou.ferry.dto.PageQuery;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.dto.UserView;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.service.UserService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/users")
public class AdminUserController {

    private final UserService userService;

    public AdminUserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping
    public Result<PageView<UserView>> list(
            @RequestParam(required = false) String username,
            @RequestParam(required = false) String name,
            @RequestParam(required = false) Role role,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return Result.ok(userService.searchUsers(username, name, role, new PageQuery(page, size)));
    }

    @PostMapping
    public Result<UserView> create(@Valid @RequestBody AdminUserForms.CreateUserRequest form) {
        return Result.ok("用户创建成功", UserView.from(userService.createUser(form)));
    }

    @PatchMapping("/{id}")
    public Result<UserView> update(@PathVariable Long id,
                                   @Valid @RequestBody AdminUserForms.UpdateUserRequest form) {
        return Result.ok("用户信息修改成功", UserView.from(userService.updateUser(id, form)));
    }

    @PutMapping("/{id}/password")
    public Result<Void> resetPassword(@PathVariable Long id,
                                      @Valid @RequestBody AdminUserForms.ResetPasswordRequest form) {
        userService.resetPassword(id, form.newPassword());
        return Result.ok("密码重置成功", null);
    }

    @PatchMapping("/{id}/status")
    public Result<UserView> changeStatus(@PathVariable Long id,
                                         @Valid @RequestBody AdminUserForms.StatusRequest form) {
        return Result.ok("用户状态修改成功",
                UserView.from(userService.changeStatus(id, form.parsedStatus())));
    }
}
