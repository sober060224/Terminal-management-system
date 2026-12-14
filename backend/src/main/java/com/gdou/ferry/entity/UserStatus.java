package com.gdou.ferry.entity;

/**
 * 用户状态枚举
 */
public enum UserStatus {
    PENDING,
    ACTIVE,
    REJECTED,
    DISABLED;

    public static final String MSG_DISABLED = "账号已被禁用";
    public static final String MSG_PENDING = "账号待审核，暂不可登录";
    public static final String MSG_REJECTED = "账号审核未通过，无法登录";
    public static final String MSG_ACTIVE_UNAVAILABLE = "账号当前不可登录";
}
