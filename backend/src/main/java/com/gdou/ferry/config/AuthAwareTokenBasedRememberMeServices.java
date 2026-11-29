package com.gdou.ferry.config;

import com.gdou.ferry.common.LoginUser;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.authentication.rememberme.TokenBasedRememberMeServices;

/**
 * 将角色、状态和认证版本纳入 Remember Me token 的签名材料。
 */
public final class AuthAwareTokenBasedRememberMeServices extends TokenBasedRememberMeServices {

    public AuthAwareTokenBasedRememberMeServices(String key,
                                                 UserDetailsService userDetailsService,
                                                 RememberMeTokenAlgorithm algorithm) {
        super(key, userDetailsService, algorithm);
    }

    @Override
    protected String retrievePassword(Authentication authentication) {
        if (authentication.getPrincipal() instanceof LoginUser loginUser) {
            return LoginUser.rememberMeSecret(loginUser);
        }
        return super.retrievePassword(authentication);
    }
}
