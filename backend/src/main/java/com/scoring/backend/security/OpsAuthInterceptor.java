package com.scoring.backend.security;

import cn.hutool.core.util.StrUtil;
import com.scoring.backend.service.ops.OpsAuditService;
import com.scoring.backend.service.ops.OpsAuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 运维后台硬门禁：挂 /api/v1/ops/**（登录接口在注册处排除）。
 * 与用户侧 AuthInterceptor 的「尽力解析」不同，这里是强制拦截：
 * 无 token / 验签失败 / 已停用 / tv 不一致 → 401，文案不命中用户侧 api.js 的鉴权失效正则。
 * afterCompletion 兜底记录变更类失败请求的审计，并清理 ThreadLocal。
 */
@Component
public class OpsAuthInterceptor implements HandlerInterceptor {

    private final OpsAuthService authService;
    private final OpsAuditService auditService;

    public OpsAuthInterceptor(OpsAuthService authService, OpsAuditService auditService) {
        this.authService = authService;
        this.auditService = auditService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        try {
            String token = bearerToken(request);
            if (StrUtil.isBlank(token)) {
                throw new UnauthorizedException(OpsAuthService.MSG_NOT_LOGGED_IN);
            }
            OpsContext.Principal principal = authService.verifyToken(token);
            authService.requireActive(principal);
            OpsContext.set(principal);
            return true;
        } catch (RuntimeException e) {
            // preHandle 抛异常时 Spring 不会调用自己的 afterCompletion，未授权试探要在这里留痕
            auditService.recordRejected(request.getMethod(), request.getRequestURI(), e);
            throw e;
        }
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        try {
            String method = request.getMethod();
            int status = response.getStatus();
            if (!"GET".equalsIgnoreCase(method) && !"OPTIONS".equalsIgnoreCase(method) && status >= 400) {
                auditService.recordFailure(method, request.getRequestURI(), status);
            }
        } finally {
            OpsContext.clear();
        }
    }

    static String bearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (StrUtil.isBlank(header) || !header.startsWith("Bearer ")) {
            return null;
        }
        return header.substring(7).trim();
    }
}
