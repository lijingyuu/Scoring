package com.scoring.backend.config;

import cn.hutool.core.util.StrUtil;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@Profile("prod")
public class ProductionStartupChecker implements ApplicationRunner {

    private static final int MIN_JWT_SECRET_LENGTH = 32;
    private static final String DEFAULT_JWT_SECRET = "change-me-jwt-secret";
    /** 仓库示例文件里出现过的固定串：拿到仓库的人即可伪造 token，必须与 change-me 同级拒绝 */
    private static final String EXAMPLE_JWT_SECRET = "scoring-real-test-secret-2026-very-long-string";

    private final AuthProperties authProperties;
    private final WechatProperties wechatProperties;
    private final CorsProperties corsProperties;
    private final OpsProperties opsProperties;

    public ProductionStartupChecker(AuthProperties authProperties,
                                    WechatProperties wechatProperties,
                                    CorsProperties corsProperties,
                                    OpsProperties opsProperties) {
        this.authProperties = authProperties;
        this.wechatProperties = wechatProperties;
        this.corsProperties = corsProperties;
        this.opsProperties = opsProperties;
    }

    @Override
    public void run(ApplicationArguments args) {
        String jwtSecret = authProperties.getJwtSecret();
        if (StrUtil.isBlank(jwtSecret)
                || DEFAULT_JWT_SECRET.equals(jwtSecret)
                || EXAMPLE_JWT_SECRET.equals(jwtSecret)
                || jwtSecret.length() < MIN_JWT_SECRET_LENGTH) {
            throw new IllegalStateException("JWT_SECRET must be configured in prod with at least 32 characters");
        }
        // 运维后台独立密钥：不得为空、不得是开发默认值、不得与用户 JWT_SECRET 相同（爆炸半径要分开）
        String opsSecret = opsProperties.getJwtSecret();
        if (StrUtil.isBlank(opsSecret)
                || "change-me-ops-jwt-secret".equals(opsSecret)
                || EXAMPLE_JWT_SECRET.equals(opsSecret)
                || opsSecret.length() < MIN_JWT_SECRET_LENGTH) {
            throw new IllegalStateException("OPS_JWT_SECRET must be configured in prod with at least 32 characters");
        }
        if (opsSecret.equals(jwtSecret)) {
            throw new IllegalStateException("OPS_JWT_SECRET must differ from JWT_SECRET");
        }
        if (StrUtil.isBlank(wechatProperties.getAppId()) || StrUtil.isBlank(wechatProperties.getAppSecret())) {
            throw new IllegalStateException("WECHAT_APP_ID and WECHAT_APP_SECRET must be configured in prod");
        }
        validateCorsAllowedOrigins();
    }

    private void validateCorsAllowedOrigins() {
        List<String> allowedOrigins = corsProperties.getAllowedOrigins() == null
                ? List.of()
                : corsProperties.getAllowedOrigins().stream()
                .filter(StrUtil::isNotBlank)
                .toList();
        boolean invalid = allowedOrigins.isEmpty()
                || allowedOrigins.stream().anyMatch(origin -> "*".equals(origin)
                || origin.contains("example.com"));
        if (invalid) {
            throw new IllegalStateException("CORS allowed origins must be configured with real domains in prod");
        }
    }
}
