package com.scoring.backend.service.ops;

import cn.hutool.core.util.StrUtil;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.config.RateLimitProperties;
import com.scoring.backend.domain.entity.OpsAuditLog;
import com.scoring.backend.mapper.OpsAuditLogMapper;
import com.scoring.backend.security.ClientIpResolver;
import com.scoring.backend.security.OpsContext;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 运维操作审计。成功记录由各 OpsService 在业务事务内显式写入（随业务一起回滚）；
 * 失败记录由 {@link com.scoring.backend.security.OpsAuthInterceptor#afterCompletion} 兜底（事务外，独立提交）。
 * 审计写入本身失败只记日志，不阻断业务。
 */
@Service
public class OpsAuditService {

    private static final Logger log = LoggerFactory.getLogger(OpsAuditService.class);

    private final OpsAuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;
    private final RateLimitProperties rateLimitProperties;

    public OpsAuditService(OpsAuditLogMapper auditLogMapper,
                           ObjectMapper objectMapper,
                           RateLimitProperties rateLimitProperties) {
        this.auditLogMapper = auditLogMapper;
        this.objectMapper = objectMapper;
        this.rateLimitProperties = rateLimitProperties;
    }

    /** 以当前登录管理员身份记录成功操作 */
    public void record(String action, String targetType, String targetId, Object summary) {
        record(action, targetType, targetId, summary, OpsAuditLog.RESULT_OK, null);
    }

    public void record(String action, String targetType, String targetId, Object summary, String snapshotPath) {
        record(action, targetType, targetId, summary, OpsAuditLog.RESULT_OK, snapshotPath);
    }

    /** 显式记录（可指定结果 / 快照路径） */
    public void record(String action, String targetType, String targetId, Object summary, String result, String snapshotPath) {
        OpsContext.Principal principal = OpsContext.get();
        recordAs(principal == null ? "-" : principal.username(), action, targetType, targetId, summary, result, snapshotPath);
    }

    /** 以指定管理员名记录（登录接口尚无上下文时用） */
    public void recordAs(String adminUsername, String action, String targetType, String targetId,
                         Object summary, String result, String snapshotPath) {
        try {
            OpsAuditLog row = new OpsAuditLog();
            row.setAdminUsername(StrUtil.sub(adminUsername, 0, 32));
            row.setAction(StrUtil.sub(action, 0, 64));
            row.setTargetType(StrUtil.sub(targetType, 0, 32));
            row.setTargetId(StrUtil.sub(targetId, 0, 64));
            row.setSummaryJson(toJson(summary));
            row.setSnapshotPath(StrUtil.sub(snapshotPath, 0, 255));
            row.setResult(StrUtil.blankToDefault(result, OpsAuditLog.RESULT_OK));
            row.setClientIp(StrUtil.sub(currentClientIp(), 0, 64));
            row.setCreatedAt(LocalDateTime.now());
            auditLogMapper.insert(row);
        } catch (RuntimeException e) {
            log.error("ops audit write failed action={} target={}/{}", action, targetType, targetId, e);
        }
    }

    /** 拦截器兜底：变更类请求以 >=400 结束且本次未显式写过失败记录时，补一条 FAILED */
    public void recordFailure(String method, String path, int status) {
        OpsContext.Principal principal = OpsContext.get();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("method", method);
        summary.put("path", path);
        summary.put("status", status);
        recordAs(principal == null ? "-" : principal.username(), "http." + method, null, path, summary,
                OpsAuditLog.RESULT_FAILED, null);
    }

    /** 鉴权拒绝（401）：没有管理员上下文，按匿名留痕，action 固定 auth.rejected */
    public void recordRejected(String method, String path, RuntimeException cause) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("method", method);
        summary.put("path", path);
        summary.put("status", 401);
        summary.put("reason", cause == null ? "unknown" : cause.getClass().getSimpleName());
        recordAs("-", "auth.rejected", null, path, summary, OpsAuditLog.RESULT_FAILED, null);
    }

    private String toJson(Object summary) {
        if (summary == null) {
            return null;
        }
        if (summary instanceof String s) {
            return s;
        }
        try {
            return objectMapper.writeValueAsString(summary);
        } catch (JsonProcessingException e) {
            return "{\"error\":\"summary not serializable\"}";
        }
    }

    private String currentClientIp() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest request = attrs.getRequest();
            boolean trustProxy = Boolean.TRUE.equals(rateLimitProperties.getTrustProxyHeaders());
            return ClientIpResolver.resolve(request, trustProxy);
        }
        return null;
    }
}
