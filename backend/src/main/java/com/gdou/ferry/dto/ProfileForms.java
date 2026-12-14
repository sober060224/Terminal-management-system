package com.gdou.ferry.dto;

import com.gdou.ferry.common.Phones;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 本人资料和密码修改请求。本人只能修改姓名和手机号，密码走独立请求。
 */
public final class ProfileForms {

    private ProfileForms() {
    }

    public record UpdateProfileRequest(
            @Size(min = 1, max = 50, message = "姓名长度为1-50字符")
            String name,

            @Pattern(regexp = Phones.PATTERN, message = "手机号格式不正确")
            String phone,

            @Null(message = "用户名不可自行修改")
            String username,

            @Null(message = "角色不可自行修改")
            String role,

            @Null(message = "身份证号不可自行修改")
            String idCard,

            @Null(message = "状态不可自行修改")
            String status,

            @Null(message = "密码请通过修改密码接口更新")
            String password
    ) {
        public boolean hasAnyField() {
            return name != null || phone != null;
        }
    }

    public record ChangePasswordRequest(
            @NotBlank(message = "原密码不能为空")
            String oldPassword,

            @NotBlank(message = "新密码不能为空")
            @Size(min = 6, max = 50, message = "密码长度为6-50字符")
            String newPassword
    ) {
    }
}
