package com.scoring.backend.service.ops;

import cn.hutool.core.util.StrUtil;
import com.auth0.jwt.JWT;
import com.auth0.jwt.JWTVerifier;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.scoring.backend.config.OpsProperties;
import com.scoring.backend.config.RateLimitProperties;
import com.scoring.backend.domain.entity.OpsAdmin;
import com.scoring.backend.domain.vo.OpsAdminVO;
import com.scoring.backend.domain.vo.OpsLoginVO;
import com.scoring.backend.mapper.OpsAdminMapper;
import com.scoring.backend.common.FailureLockTracker;
import com.scoring.backend.common.RequestRateLimiter;
import com.scoring.backend.domain.entity.OpsAuditLog;
import com.scoring.backend.security.ClientIpResolver;
import com.scoring.backend.security.ForbiddenException;
import com.scoring.backend.security.OpsContext;
import com.scoring.backend.security.TooManyRequestsException;
import com.scoring.backend.security.UnauthorizedException;
import cn.hutool.crypto.digest.BCrypt;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.Locale;

/**
 * 运维后台认证（方案 B）：独立 ops_admin 表、独立 JWT 密钥、独立拦截器。
 * <p>
 * 与用户体系刻意不同的一点：token 带 tv（token_version），拦截器每次回查表比对，
 * 因此改密 / 登出 / 停用都能让旧 token 立即失效（用户体系的 30 天 JWT 做不到这点）。
 * 文案规则：401 文案不得命中 admin-web 用户侧 api.js 的鉴权失效正则
 * （/401|登录态已失效|请先登录|无效token/），运维请求层 opsApi.js 有独立处理。
 */
@Service
public class OpsAuthService implements ApplicationRunner {

    public static final String MSG_NOT_LOGGED_IN = "运维登录已失效，请重新登录";
    public static final String SCOPE = "ops";

    private static final Logger log = LoggerFactory.getLogger(OpsAuthService.class);
    private static final String DEFAULT_SECRET = "change-me-ops-jwt-secret";
    private static final String USERNAME_PATTERN = "^[a-z0-9_]{3,32}$";
    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final int MAX_PASSWORD_LENGTH = 72;
    private static final Duration RATE_WINDOW = Duration.ofMinutes(1);

    private final OpsAdminMapper adminMapper;
    private final OpsProperties properties;
    private final RateLimitProperties rateLimitProperties;
    private final RequestRateLimiter rateLimiter;
    private final OpsAuditService auditService;
    /** username@clientIp 复合维度：5 次失败锁 15 分钟，与用户登录同策略 */
    private final FailureLockTracker passwordFailures = new FailureLockTracker(5, Duration.ofMinutes(15));

    private Algorithm algorithm;
    private JWTVerifier verifier;
    /** 用户不存在分支用同 cost 哑哈希校验，消除计时差枚举 */
    private String dummyHash;

    @Autowired
    public OpsAuthService(OpsAdminMapper adminMapper,
                          OpsProperties properties,
                          RateLimitProperties rateLimitProperties,
                          RequestRateLimiter rateLimiter,
                          OpsAuditService auditService) {
        this.adminMapper = adminMapper;
        this.properties = properties;
        this.rateLimitProperties = rateLimitProperties;
        this.rateLimiter = rateLimiter;
        this.auditService = auditService;
    }

    @PostConstruct
    void init() {
        String secret = StrUtil.blankToDefault(properties.getJwtSecret(), DEFAULT_SECRET);
        if (secret.equals(DEFAULT_SECRET)) {
            log.warn("OPS_JWT_SECRET not configured, using dev default (prod startup checker rejects this)");
        }
        this.algorithm = Algorithm.HMAC256(secret);
        this.verifier = JWT.require(algorithm).build();
        this.dummyHash = BCrypt.hashpw("dummy-password-for-timing", BCrypt.gensalt(10));
    }

    /** 首个管理员引导：表为空且配置了 OPS_INIT_USERNAME/OPS_INIT_PASSWORD 时创建一行（幂等） */
    @Override
    public void run(ApplicationArguments args) {
        if (StrUtil.isBlank(properties.getInitUsername()) || StrUtil.isBlank(properties.getInitPassword())) {
            return;
        }
        Long count = adminMapper.selectCount(null);
        if (count != null && count > 0) {
            return;
        }
        // 引导凭据也要过强度与格式校验，否则拒绝创建并留下明确日志（不能创建一个永远登不上的管理员）
        final String username;
        try {
            username = normalize(properties.getInitUsername());
            validateNewPassword(properties.getInitPassword());
        } catch (IllegalArgumentException e) {
            log.error("ops admin bootstrap skipped, invalid OPS_INIT_*: {}", e.getMessage());
            return;
        }
        OpsAdmin admin = new OpsAdmin();
        admin.setUsername(username);
        admin.setPasswordHash(BCrypt.hashpw(properties.getInitPassword(), BCrypt.gensalt(10)));
        admin.setTokenVersion(0);
        admin.setEnabled(true);
        try {
            adminMapper.insert(admin);
            log.info("ops admin bootstrap: created initial admin '{}'", admin.getUsername());
        } catch (RuntimeException ex) {
            // 并发启动或已存在：唯一键兜底，不阻断启动
            log.warn("ops admin bootstrap skipped: {}", ex.getMessage());
        }
    }

    public OpsLoginVO login(String username, String password, String clientIp, boolean rememberMe) {
        String ip = StrUtil.blankToDefault(clientIp, "unknown").trim();
        int limit = properties.getLoginLimitPerMinute() == null ? 5 : properties.getLoginLimitPerMinute();
        if (Boolean.FALSE.equals(rateLimitProperties.getEnabled())) {
            limit = 0; // 与全局限流开关联动：关闭时不计数（测试 / 本地联调）
        }
        if (!rateLimiter.allow("ops-login:" + ip, limit, RATE_WINDOW)) {
            throw new TooManyRequestsException("登录过于频繁，请稍后再试");
        }
        String name = normalize(username);
        if (StrUtil.isBlank(password)) {
            throw new IllegalArgumentException("密码不能为空");
        }
        String lockKey = name + "@" + ip;
        try {
            passwordFailures.requireNotLocked(lockKey);
        } catch (IllegalArgumentException e) {
            // 运维登录的锁定/限流统一用 429 语义，便于前端区分「凭据错」与「先等等」
            throw new TooManyRequestsException("失败次数过多，请 15 分钟后再试");
        }
        OpsAdmin admin = adminMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<OpsAdmin>()
                        .eq(OpsAdmin::getUsername, name));
        String storedHash = admin == null ? null : admin.getPasswordHash();
        boolean ok;
        if (StrUtil.isNotBlank(storedHash)) {
            ok = BCrypt.checkpw(password, storedHash);
        } else {
            BCrypt.checkpw(password, dummyHash);
            ok = false;
        }
        if (!ok) {
            passwordFailures.recordFailure(lockKey);
            auditService.recordAs(name, "auth.login", null, null,
                    java.util.Map.of("reason", "bad_credentials", "ip", ip), OpsAuditLog.RESULT_FAILED, null);
            throw new IllegalArgumentException("用户名或密码错误");
        }
        if (!Boolean.TRUE.equals(admin.getEnabled())) {
            throw new ForbiddenException("该管理员已停用");
        }
        passwordFailures.clear(lockKey);
        long ttl = rememberMe
                ? (properties.getRememberExpireSeconds() == null ? 604800L : properties.getRememberExpireSeconds())
                : (properties.getJwtExpireSeconds() == null ? 43200L : properties.getJwtExpireSeconds());
        Date expiresAt = new Date(System.currentTimeMillis() + ttl * 1000);
        String token = JWT.create()
                .withClaim("aid", admin.getId())
                .withClaim("sub", admin.getUsername())
                .withClaim("scope", SCOPE)
                .withClaim("tv", admin.getTokenVersion() == null ? 0 : admin.getTokenVersion())
                .withExpiresAt(expiresAt)
                .sign(algorithm);
        adminMapper.update(null, new LambdaUpdateWrapper<OpsAdmin>()
                .eq(OpsAdmin::getId, admin.getId())
                .set(OpsAdmin::getLastLoginTime, LocalDateTime.now()));
        auditService.recordAs(admin.getUsername(), "auth.login", null, null,
                java.util.Map.of("rememberMe", rememberMe), OpsAuditLog.RESULT_OK, null);
        OpsLoginVO vo = new OpsLoginVO();
        vo.setToken(token);
        vo.setUsername(admin.getUsername());
        vo.setExpiresAt(expiresAt.toInstant().toString());
        return vo;
    }

    /** 验签 + 过期 + scope，只解析 token，不查库；查库在 {@link #requireActive} */
    public OpsContext.Principal verifyToken(String token) {
        try {
            DecodedJWT jwt = verifier.verify(token);
            if (!SCOPE.equals(jwt.getClaim("scope").asString())) {
                throw new UnauthorizedException(MSG_NOT_LOGGED_IN);
            }
            Long adminId = jwt.getClaim("aid").asLong();
            String username = jwt.getClaim("sub").asString();
            if (adminId == null || StrUtil.isBlank(username)) {
                throw new UnauthorizedException(MSG_NOT_LOGGED_IN);
            }
            Integer tv = jwt.getClaim("tv").asInt();
            return new OpsContext.Principal(adminId, username, tv == null ? 0 : tv);
        } catch (JWTVerificationException e) {
            throw new UnauthorizedException(MSG_NOT_LOGGED_IN);
        }
    }

    /** 每次请求回查：存在、未停用、用户名一致、token_version 一致 */
    public OpsAdmin requireActive(OpsContext.Principal principal) {
        OpsAdmin admin = principal == null ? null : adminMapper.selectById(principal.adminId());
        if (admin == null
                || !Boolean.TRUE.equals(admin.getEnabled())
                || !StrUtil.equals(admin.getUsername(), principal.username())
                || !Integer.valueOf(admin.getTokenVersion() == null ? 0 : admin.getTokenVersion())
                        .equals(principal.tokenVersion())) {
            throw new UnauthorizedException(MSG_NOT_LOGGED_IN);
        }
        return admin;
    }

    public OpsAdminVO toVO(OpsAdmin admin) {
        OpsAdminVO vo = new OpsAdminVO();
        vo.setId(admin.getId());
        vo.setUsername(admin.getUsername());
        vo.setLastLoginTime(admin.getLastLoginTime() == null ? null : admin.getLastLoginTime().toString());
        vo.setCreateTime(admin.getCreateTime() == null ? null : admin.getCreateTime().toString());
        return vo;
    }

    /** 改密：tv+1，所有已签发 token（含当前）立即失效，前端清 token 回登录页 */
    public void changePassword(OpsAdmin admin, String oldPassword, String newPassword) {
        if (!BCrypt.checkpw(StrUtil.nullToEmpty(oldPassword), StrUtil.nullToEmpty(admin.getPasswordHash()))) {
            throw new IllegalArgumentException("原密码错误");
        }
        validateNewPassword(newPassword);
        adminMapper.update(null, new LambdaUpdateWrapper<OpsAdmin>()
                .eq(OpsAdmin::getId, admin.getId())
                .set(OpsAdmin::getPasswordHash, BCrypt.hashpw(newPassword, BCrypt.gensalt(10)))
                .set(OpsAdmin::getTokenVersion, current(admin) + 1)
                .set(OpsAdmin::getUpdateTime, LocalDateTime.now()));
    }

    /** 登出：tv+1 即吊销 */
    public void logout(OpsAdmin admin) {
        adminMapper.update(null, new LambdaUpdateWrapper<OpsAdmin>()
                .eq(OpsAdmin::getId, admin.getId())
                .set(OpsAdmin::getTokenVersion, current(admin) + 1)
                .set(OpsAdmin::getUpdateTime, LocalDateTime.now()));
    }

    private int current(OpsAdmin admin) {
        return admin.getTokenVersion() == null ? 0 : admin.getTokenVersion();
    }

    private static void validateNewPassword(String password) {
        if (StrUtil.isBlank(password) || password.length() < MIN_PASSWORD_LENGTH || password.length() > MAX_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("新密码长度需在 " + MIN_PASSWORD_LENGTH + "-" + MAX_PASSWORD_LENGTH + " 位之间");
        }
    }

    private static String normalize(String username) {
        String n = StrUtil.trim(username).toLowerCase(Locale.ROOT);
        if (StrUtil.isBlank(n)) {
            throw new IllegalArgumentException("用户名不能为空");
        }
        if (!n.matches(USERNAME_PATTERN)) {
            throw new IllegalArgumentException("用户名只能是 3-32 位小写字母、数字或下划线");
        }
        return n;
    }

    /** 供登录接口取客户端 IP（信任代理头与否沿用限流配置） */
    public static String clientIpOf(HttpServletRequest request, boolean trustProxy) {
        return ClientIpResolver.resolve(request, trustProxy);
    }
}
