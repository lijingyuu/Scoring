package com.scoring.backend.controller;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.scoring.backend.domain.entity.OpsAuditLog;
import com.scoring.backend.mapper.OpsAuditLogMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 运维后台认证链路（方案 B）集成测试：引导管理员 → 登录 → me → 无 token / 用户 token 一律 401 →
 * 登出与改密让旧 token 立即失效（token_version）→ 登录失败有审计。
 * OPS_JWT_SECRET 与 app.auth.jwt-secret 刻意不同，验证两套密钥互不认可对方 token。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:ops_auth_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret",
        "app.ops.jwt-secret=ops-test-secret-0123456789abcdef",
        "app.ops.init-username=owner",
        "app.ops.init-password=initial-pass-123"
})
class OpsAuthIntegrationTest {

    private static final String OPS_SECRET = "ops-test-secret-0123456789abcdef";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private OpsAuditLogMapper auditLogMapper;

    @BeforeEach
    void cleanAudit() {
        auditLogMapper.delete(null);
    }

    private String login(String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/ops/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"owner\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        String body = result.getResponse().getContentAsString();
        int start = body.indexOf("\"token\":\"") + 9;
        return body.substring(start, body.indexOf('"', start));
    }

    @Test
    void bootstrapLoginMeAndLogout() throws Exception {
        String token = login("initial-pass-123");
        assertFalse(token.isBlank());

        mockMvc.perform(get("/api/v1/ops/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value("owner"));

        // 登出：tv+1，旧 token 立即失效
        mockMvc.perform(post("/api/v1/ops/auth/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/ops/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("运维登录已失效，请重新登录"));
    }

    @Test
    void missingOrForeignTokenIsRejected() throws Exception {
        mockMvc.perform(get("/api/v1/ops/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        // 用用户侧密钥签的 token（结构再像也不认）
        String userToken = JWT.create()
                .withClaim("aid", 1).withClaim("sub", "owner").withClaim("scope", "ops").withClaim("tv", 0)
                .sign(Algorithm.HMAC256("test-secret"));
        mockMvc.perform(get("/api/v1/ops/auth/me").header("Authorization", "Bearer " + userToken))
                .andExpect(status().isUnauthorized());

        // 运维密钥但 scope 不对
        String wrongScope = JWT.create().withClaim("aid", 1).withClaim("sub", "owner").withClaim("scope", "user")
                .sign(Algorithm.HMAC256(OPS_SECRET));
        mockMvc.perform(get("/api/v1/ops/auth/me").header("Authorization", "Bearer " + wrongScope))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void changePasswordInvalidatesOldTokenAndAudits() throws Exception {
        String token = login("initial-pass-123");
        mockMvc.perform(post("/api/v1/ops/auth/password")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"initial-pass-123\",\"newPassword\":\"new-pass-456\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/ops/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());

        String fresh = login("new-pass-456");
        assertNotEquals(token, fresh);
        mockMvc.perform(get("/api/v1/ops/auth/me").header("Authorization", "Bearer " + fresh))
                .andExpect(status().isOk());

        List<OpsAuditLog> logs = auditLogMapper.selectList(null);
        assertTrue(logs.stream().anyMatch(l -> "auth.change_password".equals(l.getAction())
                && "OK".equals(l.getResult())), "改密应写审计");
    }

    @Test
    void badPasswordIs400AndAudited() throws Exception {
        mockMvc.perform(post("/api/v1/ops/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"owner\",\"password\":\"wrong-pass\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("用户名或密码错误"));

        List<OpsAuditLog> logs = auditLogMapper.selectList(null);
        assertEquals(1, logs.size(), "登录失败应记一条审计");
        assertEquals("auth.login", logs.get(0).getAction());
        assertEquals("FAILED", logs.get(0).getResult());
        assertEquals("owner", logs.get(0).getAdminUsername());
    }

    @Test
    void mutatingFailureIsAuditedByInterceptor() throws Exception {
        String token = login("initial-pass-123");
        // 改密原密码错 → 400 → 拦截器 afterCompletion 兜底记 FAILED
        mockMvc.perform(post("/api/v1/ops/auth/password")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"nope\",\"newPassword\":\"new-pass-456\"}"))
                .andExpect(status().isBadRequest());
        assertTrue(auditLogMapper.selectList(null).stream()
                .anyMatch(l -> "http.POST".equals(l.getAction()) && "FAILED".equals(l.getResult())));
    }

    /** preHandle 阶段的 401 不会触发 afterCompletion，必须单独留痕（未授权试探可追溯） */
    @Test
    void unauthorizedMutationIsAuditedAsRejected() throws Exception {
        mockMvc.perform(post("/api/v1/ops/matches/x/reset")
                        .header("Authorization", "Bearer not-a-ops-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/ops/tournaments/x/delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmName\":\"x\"}"))
                .andExpect(status().isUnauthorized());

        List<OpsAuditLog> rejected = auditLogMapper.selectList(null).stream()
                .filter(l -> "auth.rejected".equals(l.getAction())).toList();
        assertEquals(2, rejected.size(), "无 token 与坏 token 的变更请求各留一条");
        assertTrue(rejected.stream().allMatch(l -> "FAILED".equals(l.getResult()) && "-".equals(l.getAdminUsername())));
    }
}
