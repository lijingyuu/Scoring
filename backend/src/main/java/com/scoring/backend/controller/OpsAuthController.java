package com.scoring.backend.controller;

import cn.hutool.core.util.StrUtil;
import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.config.RateLimitProperties;
import com.scoring.backend.domain.entity.OpsAdmin;
import com.scoring.backend.domain.vo.OpsAdminVO;
import com.scoring.backend.domain.vo.OpsLoginVO;
import com.scoring.backend.security.OpsContext;
import com.scoring.backend.service.ops.OpsAuditService;
import com.scoring.backend.service.ops.OpsAuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 运维后台认证端点。login 由 OpsAuthInterceptor 注册处排除；其余需要运维 token。
 * 请求体用 Map 接收以保持与其它 ops 端点一致的最小依赖。
 */
@RestController
@RequestMapping("/api/v1/ops/auth")
public class OpsAuthController {

    private final OpsAuthService authService;
    private final OpsAuditService auditService;
    private final RateLimitProperties rateLimitProperties;

    public OpsAuthController(OpsAuthService authService, OpsAuditService auditService,
                             RateLimitProperties rateLimitProperties) {
        this.authService = authService;
        this.auditService = auditService;
        this.rateLimitProperties = rateLimitProperties;
    }

    /** 公开端点：{ username, password, rememberMe? } */
    @PostMapping("/login")
    public ApiResponse<OpsLoginVO> login(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        boolean trustProxy = Boolean.TRUE.equals(rateLimitProperties.getTrustProxyHeaders());
        String ip = OpsAuthService.clientIpOf(request, trustProxy);
        String username = body == null || body.get("username") == null ? null : String.valueOf(body.get("username"));
        String password = body == null || body.get("password") == null ? null : String.valueOf(body.get("password"));
        boolean rememberMe = body != null && Boolean.TRUE.equals(body.get("rememberMe"));
        return ApiResponse.ok(authService.login(username, password, ip, rememberMe));
    }

    @GetMapping("/me")
    public ApiResponse<OpsAdminVO> me() {
        OpsAdmin admin = authService.requireActive(OpsContext.get());
        return ApiResponse.ok(authService.toVO(admin));
    }

    /** 改密后当前 token 立即失效，前端清 token 回登录页 */
    @PostMapping("/password")
    public ApiResponse<Void> changePassword(@RequestBody Map<String, Object> body) {
        OpsAdmin admin = authService.requireActive(OpsContext.get());
        String oldPassword = body == null || body.get("oldPassword") == null ? null : String.valueOf(body.get("oldPassword"));
        String newPassword = body == null || body.get("newPassword") == null ? null : String.valueOf(body.get("newPassword"));
        authService.changePassword(admin, oldPassword, newPassword);
        auditService.record("auth.change_password", "OPS_ADMIN", String.valueOf(admin.getId()),
                Map.of("username", admin.getUsername()));
        return ApiResponse.ok();
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout() {
        OpsAdmin admin = authService.requireActive(OpsContext.get());
        authService.logout(admin);
        auditService.record("auth.logout", "OPS_ADMIN", String.valueOf(admin.getId()),
                Map.of("username", StrUtil.blankToDefault(admin.getUsername(), "")));
        return ApiResponse.ok();
    }
}
