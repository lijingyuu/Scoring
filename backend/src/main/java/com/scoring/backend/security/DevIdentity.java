package com.scoring.backend.security;

/**
 * 本地 dev profile 的固定调试身份。
 *
 * 只在未配置微信 AppID/Secret 时使用，保证本地反复 wx.login 仍落到同一用户；
 * 生产 profile 不读取本常量。
 */
public final class DevIdentity {

    public static final String OPENID = "dev_mock_web_debug";
    public static final String NICKNAME = "Dev调试";
    public static final String AVATAR_URL = "";

    private DevIdentity() {
    }
}
