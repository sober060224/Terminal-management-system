package com.gdou.ferry.config;

import com.gdou.ferry.common.LoginUser;
import com.gdou.ferry.entity.Role;
import com.gdou.ferry.entity.User;
import com.gdou.ferry.entity.UserStatus;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityConfigAuthChecksTest {

    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final String hash = encoder.encode("secret123");
    private final Map<String, LoginUser> users = Map.of(
            "activeUser", loginUser("activeUser", UserStatus.ACTIVE),
            "disabledUser", loginUser("disabledUser", UserStatus.DISABLED),
            "pendingUser", loginUser("pendingUser", UserStatus.PENDING),
            "rejectedUser", loginUser("rejectedUser", UserStatus.REJECTED)
    );
    private final UserDetailsService userDetailsService = username -> {
        LoginUser found = users.get(username);
        if (found == null) {
            throw new UsernameNotFoundException("用户不存在");
        }
        return found;
    };
    private final DaoAuthenticationProvider provider =
            new SecurityConfig().authenticationProvider(userDetailsService, encoder);

    @Test
    void wrongPasswordOnInactiveAccountsThrowsBadCredentialsWithoutEnumeration() {
        assertThrows(BadCredentialsException.class, () -> authenticate("disabledUser", "wrong"));
        assertThrows(BadCredentialsException.class, () -> authenticate("pendingUser", "wrong"));
        assertThrows(BadCredentialsException.class, () -> authenticate("rejectedUser", "wrong"));
    }

    @Test
    void correctPasswordOnInactiveAccountsReportsDistinctStatusMessage() {
        DisabledException disabled = assertThrows(DisabledException.class,
                () -> authenticate("disabledUser", "secret123"));
        assertEquals("账号已被禁用", disabled.getMessage());

        DisabledException pending = assertThrows(DisabledException.class,
                () -> authenticate("pendingUser", "secret123"));
        assertEquals("账号待审核，暂不可登录", pending.getMessage());

        DisabledException rejected = assertThrows(DisabledException.class,
                () -> authenticate("rejectedUser", "secret123"));
        assertEquals("账号审核未通过，无法登录", rejected.getMessage());
    }

    @Test
    void correctPasswordOnActiveAccountSucceeds() {
        Authentication auth = authenticate("activeUser", "secret123");
        assertTrue(auth.isAuthenticated());
    }

    private Authentication authenticate(String username, String password) {
        return provider.authenticate(new UsernamePasswordAuthenticationToken(username, password));
    }

    private LoginUser loginUser(String username, UserStatus status) {
        User user = new User();
        user.setId(1L);
        user.setUsername(username);
        user.setPassword(hash);
        user.setRole(Role.PASSENGER);
        user.setStatus(status);
        return new LoginUser(user);
    }
}
