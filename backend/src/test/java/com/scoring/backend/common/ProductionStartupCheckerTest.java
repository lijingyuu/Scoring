package com.scoring.backend.common;

import com.scoring.backend.config.AuthProperties;
import com.scoring.backend.config.CorsProperties;
import com.scoring.backend.config.OpsProperties;
import com.scoring.backend.config.ProductionStartupChecker;
import com.scoring.backend.config.WechatProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationArguments;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProductionStartupCheckerTest {

    @Test
    void run_shortOrDefaultJwtSecret_shouldThrow() {
        assertThrows(IllegalStateException.class,
                () -> buildChecker("change-me-jwt-secret").run(args()));
        assertThrows(IllegalStateException.class,
                () -> buildChecker("short-secret").run(args()));
        // 仓库示例文件里的固定串与 change-me 同级拒绝
        assertThrows(IllegalStateException.class,
                () -> buildChecker("scoring-real-test-secret-2026-very-long-string").run(args()));
    }

    @Test
    void run_exampleCorsOrigin_shouldThrow() {
        assertThrows(IllegalStateException.class,
                () -> buildChecker("0123456789abcdef0123456789abcdef",
                        "https://www.example.com").run(args()));
    }

    @Test
    void run_validProdConfig_shouldPass() {
        assertDoesNotThrow(() -> buildChecker("0123456789abcdef0123456789abcdef").run(args()));
    }

    @Test
    void run_opsSecretMissingOrSameAsUserSecret_shouldThrow() {
        // 运维后台独立密钥：空 / 默认值 / 与用户密钥相同 都拒绝启动
        assertThrows(IllegalStateException.class, () -> buildChecker("0123456789abcdef0123456789abcdef", "https://scoreboard.example.org", null).run(args()));
        assertThrows(IllegalStateException.class,
                () -> buildChecker("0123456789abcdef0123456789abcdef", "https://scoreboard.example.org", "change-me-ops-jwt-secret").run(args()));
        assertThrows(IllegalStateException.class,
                () -> buildChecker("0123456789abcdef0123456789abcdef", "https://scoreboard.example.org", "0123456789abcdef0123456789abcdef").run(args()));
    }

    @Test
    void run_opsSecretDistinctAndLong_shouldPass() {
        assertDoesNotThrow(() -> buildChecker("0123456789abcdef0123456789abcdef", "https://scoreboard.example.org",
                "ops-fedcba9876543210fedcba987654").run(args()));
    }

    private ProductionStartupChecker buildChecker(String jwtSecret) {
        return buildChecker(jwtSecret, "https://scoreboard.example.org");
    }

    private ProductionStartupChecker buildChecker(String jwtSecret, String allowedOrigin) {
        return buildChecker(jwtSecret, allowedOrigin, "ops-0123456789abcdef0123456789abcd");
    }

    private ProductionStartupChecker buildChecker(String jwtSecret, String allowedOrigin, String opsSecret) {
        AuthProperties authProperties = new AuthProperties();
        authProperties.setJwtSecret(jwtSecret);

        OpsProperties opsProperties = new OpsProperties();
        opsProperties.setJwtSecret(opsSecret);

        WechatProperties wechatProperties = new WechatProperties();
        wechatProperties.setAppId("wx-app-id");
        wechatProperties.setAppSecret("wx-app-secret");

        CorsProperties corsProperties = new CorsProperties();
        corsProperties.setAllowedOrigins(java.util.List.of(allowedOrigin));

        return new ProductionStartupChecker(authProperties, wechatProperties, corsProperties, opsProperties);
    }

    private ApplicationArguments args() {
        return new org.springframework.boot.DefaultApplicationArguments();
    }
}
