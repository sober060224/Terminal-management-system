package com.gdou.ferry.config;

import com.gdou.ferry.common.LoginUser;

/**
 * Remember Me 自动登录使用的用户快照。
 *
 * <p>getPassword() 返回 token 签名材料，真实密码哈希仍由 LoginUser 提供，
 * 以免过滤器把 Remember Me 会话误判为密码已变化。
 */
public final class RememberMeLoginUser extends LoginUser {

    private final String rememberMePassword;

    public RememberMeLoginUser(LoginUser source) {
        super(source);
        this.rememberMePassword = LoginUser.rememberMeSecret(this);
    }

    @Override
    public String getPassword() {
        return rememberMePassword;
    }
}
