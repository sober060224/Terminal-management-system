package com.gdou.ferry.dto;

import com.gdou.ferry.common.Phones;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.UserStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 管理员用户管理请求。
 *
 * <p>更新请求显式声明 username、password、status 为禁止字段，并通过 Bean Validation
 * 拒绝非 null 值；其余未知字段不会扩展为可修改字段。
 */
public final class AdminUserForms {

    private AdminUserForms() {
    }

    public record CreateUserRequest(
            @NotBlank(message = "用户名不能为空")
            @Size(min = 4, max = 20, message = "用户名长度为4-20字符")
            String username,

            @NotBlank(message = "密码不能为空")
            @Size(min = 6, max = 50, message = "密码长度为6-50字符")
            String password,

            @NotBlank(message = "姓名不能为空")
            @Size(max = 50, message = "姓名不能超过50个字符")
            String name,

            @NotBlank(message = "手机号不能为空")
            @Pattern(regexp = Phones.PATTERN, message = "手机号格式不正确")
            String phone,

            @NotBlank(message = "身份证号不能为空")
            @Size(min = 18, max = 18, message = "身份证号必须为18位")
            String idCard,

            @NotBlank(message = "角色不能为空")
            String role
    ) {
    }

    public record UpdateUserRequest(
            @Size(min = 1, max = 50, message = "姓名长度为1-50字符")
            String name,

            @Pattern(regexp = Phones.PATTERN, message = "手机号格式不正确")
            String phone,

            @Size(min = 18, max = 18, message = "身份证号必须为18位")
            String idCard,

            Role role,

            @Null(message = "用户名不可修改")
            String username,

            @Null(message = "密码不可通过资料编辑接口修改")
            String password,

            @Null(message = "状态请使用启用/禁用接口修改")
            String status
    ) {
        public boolean hasAnyField() {
            return name != null || phone != null || idCard != null || role != null;
        }
    }

    public record ResetPasswordRequest(
            @NotBlank(message = "新密码不能为空")
            @Size(min = 6, max = 50, message = "密码长度为6-50字符")
            String newPassword
    ) {
    }

    public record StatusRequest(
            @NotBlank(message = "状态不能为空")
            String status
    ) {
        public UserStatus parsedStatus() {
            try {
                return UserStatus.valueOf(status);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }
}
