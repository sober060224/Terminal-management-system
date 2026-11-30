package com.gdou.ferry.common;

import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

/**
 * Spring Security 的 UserDetails 实现，关联 User 实体
 */
public class LoginUser implements UserDetails {

    private final Long id;
    private final String username;
    private final String password;
    private final Role role;
    private final UserStatus status;
    private final long authVersion;

    public LoginUser(User user) {
        this.id = user.getId();
        this.username = user.getUsername();
        this.password = user.getPassword();
        this.role = user.getRole();
        this.status = user.getStatus();
        this.authVersion = user.getAuthVersion();
    }

    /**
     * 复制当前登录快照，供 Remember Me 使用。
     */
    protected LoginUser(LoginUser source) {
        this.id = source.id;
        this.username = source.username;
        this.password = source.password;
        this.role = source.role;
        this.status = source.status;
        this.authVersion = source.authVersion;
    }

    public Long getId() {
        return id;
    }

    public Role getRole() {
        return role;
    }

    public long getAuthVersion() {
        return authVersion;
    }

    public UserStatus getStatus() {
        return status;
    }

    /**
     * 过滤器比较凭据变化时使用真实密码哈希；Remember Me 子类会覆盖 getPassword()。
     */
    public String getPasswordHash() {
        return password;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return status == UserStatus.ACTIVE;
    }

    /**
     * 从可能为 null 的 UserDetails 中安全地提取角色
     */
    public static Role roleOf(LoginUser user) {
        return user != null ? user.getRole() : null;
    }

    /**
     * Remember Me token 的签名材料除了密码哈希，还必须绑定角色、状态和认证版本。
     * 这样角色变化、禁用后重新启用或密码变化都会使旧 Cookie 失效。
     */
    public static String rememberMeSecret(LoginUser user) {
        return user.getPasswordHash() + ":" + user.getRole() + ":" + user.getStatus() + ":" + user.getAuthVersion();
    }
}
