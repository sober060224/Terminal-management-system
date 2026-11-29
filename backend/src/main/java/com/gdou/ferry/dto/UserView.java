package com.gdou.ferry.dto;

import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;

import java.time.LocalDateTime;

/**
 * 管理员用户列表和本人资料使用的完整用户视图。
 * 不包含密码或密码哈希。
 */
public record UserView(
        Long id,
        String username,
        Role role,
        String name,
        String phone,
        String idCard,
        UserStatus status,
        LocalDateTime createTime) {

    public static UserView from(User user) {
        return new UserView(
                user.getId(),
                user.getUsername(),
                user.getRole(),
                user.getName(),
                user.getPhone(),
                user.getIdCard(),
                user.getStatus(),
                user.getCreateTime()
        );
    }
}
