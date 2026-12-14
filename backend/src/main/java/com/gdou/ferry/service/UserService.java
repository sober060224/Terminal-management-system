package com.gdou.ferry.service;

import com.gdou.ferry.common.BizException;
import com.gdou.ferry.common.ErrorCodes;
import com.gdou.ferry.common.IdCards;
import com.gdou.ferry.common.LoginUser;
import com.gdou.ferry.common.Phones;
import com.gdou.ferry.dto.AdminUserForms;
import com.gdou.ferry.dto.PageQuery;
import com.gdou.ferry.dto.PageView;
import com.gdou.ferry.dto.ProfileForms;
import com.gdou.ferry.dto.UserView;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import com.gdou.ferry.repository.UserRepository;
import jakarta.persistence.PersistenceException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;

@Service
public class UserService implements UserDetailsService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("用户不存在"));
        return new LoginUser(user);
    }

    @Transactional
    public User register(String username, String password, String name, String phone, String idCard) {
        String normalizedUsername = username.trim();
        if (normalizedUsername.length() < 4 || normalizedUsername.length() > 20) {
            throw validation("用户名长度为4-20字符");
        }
        if (userRepository.existsByUsername(normalizedUsername)) {
            throw new BizException("用户名已存在", HttpStatus.CONFLICT, ErrorCodes.USERNAME_EXISTS);
        }

        validatePassword(password);
        User user = new User();
        user.setUsername(normalizedUsername);
        user.setPassword(passwordEncoder.encode(password));
        user.setName(requiredName(name));
        user.setPhone(requiredPhone(phone));
        user.setIdCard(requiredIdCard(idCard));
        user.setRole(Role.PASSENGER);
        user.setStatus(UserStatus.ACTIVE);
        return saveWithUniqueUsernameCheck(user);
    }

    @Transactional(readOnly = true)
    public PageView<UserView> searchUsers(String username, String name, Role role, PageQuery query) {
        Page<User> result = userRepository.searchForAdmin(
                escapeLike(username),
                escapeLike(name),
                role,
                query.pageable(Sort.by(Sort.Direction.DESC, "id")));
        return PageView.from(result.map(UserView::from));
    }

    @Transactional
    public User createUser(AdminUserForms.CreateUserRequest form) {
        String username = form.username().trim();
        if (username.length() < 4 || username.length() > 20) {
            throw validation("用户名长度为4-20字符");
        }
        if (userRepository.existsByUsername(username)) {
            throw new BizException("用户名已存在", HttpStatus.CONFLICT, ErrorCodes.USERNAME_EXISTS);
        }
        Role role = parseEmployeeRole(form.role());
        validatePassword(form.password());

        User user = new User();
        user.setUsername(username);
        user.setPassword(passwordEncoder.encode(form.password()));
        user.setName(requiredName(form.name()));
        user.setPhone(requiredPhone(form.phone()));
        user.setIdCard(requiredIdCard(form.idCard()));
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        return saveWithUniqueUsernameCheck(user);
    }

    /**
     * 先锁定全部启用管理员，再锁定目标用户，保证最后管理员判断与写入在同一事务内。
     */
    @Transactional
    public User updateUser(Long id, AdminUserForms.UpdateUserRequest form) {
        if (!form.hasAnyField()) {
            throw validation("至少需要修改一个字段");
        }
        List<User> activeAdmins = lockActiveAdmins();
        User target = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new BizException("用户不存在", HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND));

        Role newRole = form.role() == null ? target.getRole() : form.role();
        boolean removesActiveAdmin = isActiveAdmin(target)
                && newRole != Role.ADMIN;
        if (removesActiveAdmin && activeAdmins.size() <= 1) {
            throw lastAdmin();
        }

        if (form.name() != null) {
            target.setName(requiredName(form.name()));
        }
        if (form.phone() != null) {
            target.setPhone(requiredPhone(form.phone()));
        }
        if (form.idCard() != null) {
            target.setIdCard(requiredIdCard(form.idCard()));
        }
        if (target.getRole() != newRole) {
            target.setRole(newRole);
            bumpAuthVersion(target);
        }
        return userRepository.save(target);
    }

    @Transactional
    public User resetPassword(Long id, String newPassword) {
        User target = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new BizException("用户不存在", HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND));
        validatePassword(newPassword);
        target.setPassword(passwordEncoder.encode(newPassword));
        bumpAuthVersion(target);
        return userRepository.save(target);
    }

    @Transactional
    public User changeStatus(Long id, UserStatus newStatus) {
        if (newStatus != UserStatus.ACTIVE && newStatus != UserStatus.DISABLED) {
            throw validation("状态只允许 ACTIVE 或 DISABLED");
        }
        List<User> activeAdmins = lockActiveAdmins();
        User target = userRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new BizException("用户不存在", HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND));

        if (target.getStatus() == newStatus) {
            return target;
        }
        if (isActiveAdmin(target) && newStatus == UserStatus.DISABLED && activeAdmins.size() <= 1) {
            throw lastAdmin();
        }
        target.setStatus(newStatus);
        bumpAuthVersion(target);
        return userRepository.save(target);
    }

    @Transactional
    public User updateProfile(Long userId, ProfileForms.UpdateProfileRequest form) {
        if (!form.hasAnyField()) {
            throw validation("至少需要修改一个字段");
        }
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new BizException("用户不存在", HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND));
        if (form.name() != null) {
            user.setName(requiredName(form.name()));
        }
        if (form.phone() != null) {
            user.setPhone(requiredPhone(form.phone()));
        }
        return userRepository.save(user);
    }

    @Transactional
    public User changePassword(Long userId, String oldPassword, String newPassword) {
        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new BizException("用户不存在", HttpStatus.NOT_FOUND, ErrorCodes.NOT_FOUND));
        if (!passwordEncoder.matches(oldPassword, user.getPassword())) {
            throw new BizException("原密码错误", HttpStatus.BAD_REQUEST, ErrorCodes.OLD_PASSWORD_INCORRECT);
        }
        validatePassword(newPassword);
        user.setPassword(passwordEncoder.encode(newPassword));
        bumpAuthVersion(user);
        return userRepository.save(user);
    }

    public User findById(Long id) {
        return userRepository.findById(id)
                .orElseThrow(() -> new BizException("用户不存在"));
    }

    private List<User> lockActiveAdmins() {
        return userRepository.findForUpdateByRoleAndStatus(Role.ADMIN, UserStatus.ACTIVE);
    }

    private boolean isActiveAdmin(User user) {
        return user.getRole() == Role.ADMIN && user.getStatus() == UserStatus.ACTIVE;
    }

    private Role parseEmployeeRole(String role) {
        try {
            Role parsed = Role.valueOf(role.trim().toUpperCase(Locale.ROOT));
            if (parsed != Role.ADMIN && parsed != Role.SELLER) {
                throw validation("员工角色只允许 ADMIN 或 SELLER");
            }
            return parsed;
        } catch (IllegalArgumentException e) {
            throw validation("员工角色只允许 ADMIN 或 SELLER");
        }
    }

    /**
     * 兜底并发注册/建号时的用户名唯一索引冲突，统一返回 409 USERNAME_EXISTS。
     */
    private User saveWithUniqueUsernameCheck(User user) {
        try {
            return userRepository.save(user);
        } catch (DataIntegrityViolationException | PersistenceException ex) {
            if (isDuplicateUsernameViolation(ex)) {
                throw new BizException("用户名已存在", HttpStatus.CONFLICT, ex, ErrorCodes.USERNAME_EXISTS);
            }
            throw ex;
        }
    }

    private boolean isDuplicateUsernameViolation(Throwable ex) {
        Throwable current = ex;
        for (int depth = 0; current != null && depth < 10; depth++) {
            String message = current.getMessage();
            String lower = message == null ? "" : message.toLowerCase(Locale.ROOT);
            if (lower.contains("for key 'user.primary'") || lower.contains("for key 'primary'")) {
                return false;
            }
            if (current instanceof SQLException sqlEx
                    && (sqlEx.getErrorCode() == 1062 || "23505".equals(sqlEx.getSQLState()))) {
                return true;
            }
            if (lower.contains("duplicate entry")
                    || lower.contains("unique index")
                    || lower.contains("unique constraint")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private String requiredName(String name) {
        String value = name == null ? "" : name.trim();
        if (value.isEmpty() || value.length() > 50) {
            throw validation("姓名长度为1-50字符");
        }
        return value;
    }

    private String requiredPhone(String phone) {
        String value = Phones.normalize(phone);
        Phones.require(value);
        return value;
    }

    private String requiredIdCard(String idCard) {
        String value = IdCards.normalize(idCard);
        IdCards.require(value);
        return value;
    }

    private void validatePassword(String password) {
        if (password == null || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw validation("密码不能超过72字节");
        }
    }

    private void bumpAuthVersion(User user) {
        user.setAuthVersion(user.getAuthVersion() + 1);
    }

    private String escapeLike(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim()
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
    }

    private BizException validation(String message) {
        return new BizException(message, HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR);
    }

    private BizException lastAdmin() {
        return new BizException("不能禁用或降级最后一名启用管理员",
                HttpStatus.CONFLICT, ErrorCodes.LAST_ADMIN);
    }
}
