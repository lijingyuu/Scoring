package com.scoring.backend.controller;

import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentFavorite;
import com.scoring.backend.domain.entity.TournamentImportDraft;
import com.scoring.backend.domain.entity.TournamentImportJob;
import com.scoring.backend.domain.entity.TournamentRefereeGrant;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.OpsAuditLogMapper;
import com.scoring.backend.mapper.TournamentFavoriteMapper;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportJobMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentRefereeGrantMapper;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.service.tournamentimport.AiImportAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 运维后台用户与 AI 资格链路集成测试（B1）：列表/过滤、详情计数、资格开关（含到期校验与
 * AiImportAccessService 联动）、批量开关、审计可查、AI 任务/草稿列表与 config（不含密钥）。
 * 独立 H2 库（ops_users_test），schema 与 OpsAuthIntegrationTest 同源。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:ops_users_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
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
        "app.ops.init-password=initial-pass-123",
        "import.storage-directory=${java.io.tmpdir}/ops-users-test-import-${random.long}"
})
class OpsUsersIntegrationTest {

    private static final DateTimeFormatter DATETIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String AUTH = "Authorization";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private TournamentMapper tournamentMapper;
    @Autowired
    private TournamentFavoriteMapper favoriteMapper;
    @Autowired
    private TournamentRefereeGrantMapper refereeGrantMapper;
    @Autowired
    private TournamentImportJobMapper jobMapper;
    @Autowired
    private TournamentImportDraftMapper draftMapper;
    @Autowired
    private OpsAuditLogMapper auditLogMapper;
    @Autowired
    private AiImportAccessService aiImportAccessService;

    @BeforeEach
    void cleanTables() {
        auditLogMapper.delete(null);
        draftMapper.delete(null);
        jobMapper.delete(null);
        favoriteMapper.delete(null);
        refereeGrantMapper.delete(null);
        tournamentMapper.delete(null);
        userMapper.delete(null);
    }

    private String login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/ops/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"owner\",\"password\":\"initial-pass-123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn();
        String body = result.getResponse().getContentAsString();
        int start = body.indexOf("\"token\":\"") + 9;
        return body.substring(start, body.indexOf('"', start));
    }

    private User insertUser(String id, String username, String nickname, String openid,
                            boolean aiEnabled, LocalDateTime expiresAt) {
        User user = new User();
        user.setId(id);
        user.setOpenid(openid);
        user.setUsername(username);
        user.setNickname(nickname);
        user.setProfileCompleted(true);
        user.setAiImportEnabled(aiEnabled);
        user.setAiImportExpiresAt(expiresAt);
        userMapper.insert(user);
        return user;
    }

    private Tournament insertTournament(String id, String name, String creatorId, LocalDateTime createTime) {
        Tournament tournament = new Tournament();
        tournament.setId(id);
        tournament.setName(name);
        tournament.setStatus(0);
        tournament.setCreatorUserId(creatorId);
        tournament.setCreateTime(createTime);
        tournamentMapper.insert(tournament);
        return tournament;
    }

    @Test
    void userListKeywordAndAiImportFilter() throws Exception {
        String token = login();
        insertUser("1001", "alice", "alice", "1234567890", true, null);
        insertUser("1002", "bob", "bob", "2234567890", true, LocalDateTime.now().plusDays(7));
        insertUser("1003", "carol", "carol", "short", false, null);

        // 全量：total=3，openid 脱敏（前4…后4 / 不足8位全打码）
        mockMvc.perform(get("/api/v1/ops/users").header(AUTH, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.items[0].id").value("1003"))
                .andExpect(jsonPath("$.data.items[0].openidMasked").value("****"))
                .andExpect(jsonPath("$.data.items[1].openidMasked").value("2234…7890"))
                .andExpect(jsonPath("$.data.items[2].aiImportEnabled").value(true))
                .andExpect(jsonPath("$.data.items[2].tournamentCount").value(0));

        // keyword 命中 username / id / openid
        mockMvc.perform(get("/api/v1/ops/users").header(AUTH, "Bearer " + token).param("keyword", "ali"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value("1001"));
        mockMvc.perform(get("/api/v1/ops/users").header(AUTH, "Bearer " + token).param("keyword", "1002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value("1002"));
        mockMvc.perform(get("/api/v1/ops/users").header(AUTH, "Bearer " + token).param("keyword", "789"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2));

        // aiImport=enabled：u1（无到期）+ u2（未到期）
        mockMvc.perform(get("/api/v1/ops/users").header(AUTH, "Bearer " + token).param("aiImport", "enabled"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2));
        // aiImport=disabled：仅 u3
        mockMvc.perform(get("/api/v1/ops/users").header(AUTH, "Bearer " + token).param("aiImport", "disabled"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value("1003"));

        // u2 到期时间改成过去 → enabled/disabled 过滤结果随之翻转（前后一致）
        User u2 = userMapper.selectById("1002");
        u2.setAiImportExpiresAt(LocalDateTime.now().minusDays(1));
        userMapper.updateById(u2);
        mockMvc.perform(get("/api/v1/ops/users").header(AUTH, "Bearer " + token).param("aiImport", "enabled"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value("1001"));
        mockMvc.perform(get("/api/v1/ops/users").header(AUTH, "Bearer " + token).param("aiImport", "disabled"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2));
    }

    @Test
    void userDetailCountsAndRecentTournaments() throws Exception {
        String token = login();
        insertUser("1001", "alice", "alice", "1234567890", false, null);
        insertUser("1002", "bob", "bob", "2234567890", false, null);

        // 显式错开 createTime（H2 MySQL 模式 TIMESTAMP 秒精度，同秒插入会打平），保证倒序确定性
        insertTournament("t-older", "Autumn Cup", "1001", LocalDateTime.now().minusDays(2));
        Tournament newer = insertTournament("t-newer", "Spring Cup", "1001", LocalDateTime.now().minusDays(1));
        insertTournament("t-bob", "Bob Cup", "1002", LocalDateTime.now().minusDays(1));

        TournamentFavorite favorite = new TournamentFavorite();
        favorite.setId("fav-1");
        favorite.setUserId("1001");
        favorite.setTournamentId("t-newer");
        favoriteMapper.insert(favorite);

        TournamentRefereeGrant grant = new TournamentRefereeGrant();
        grant.setId("grant-1");
        grant.setTournamentId("t-newer");
        grant.setUserId("1001");
        grant.setGrantRole(TournamentRefereeGrant.GRANT_ROLE_SCORER);
        refereeGrantMapper.insert(grant);

        TournamentImportJob job = insertJob("1001", "COMPLETED");

        mockMvc.perform(get("/api/v1/ops/users/1001").header(AUTH, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value("1001"))
                .andExpect(jsonPath("$.data.openid").value("1234567890"))
                .andExpect(jsonPath("$.data.tournamentCount").value(2))
                .andExpect(jsonPath("$.data.favoriteCount").value(1))
                .andExpect(jsonPath("$.data.refereeGrantCount").value(1))
                .andExpect(jsonPath("$.data.aiJobCount").value(1))
                .andExpect(jsonPath("$.data.aiDraftCount").value(0))
                // 最近赛事按 createTime 倒序（同秒插入按 id 倒序兜底）
                .andExpect(jsonPath("$.data.recentTournaments[0].id").value("t-newer"))
                .andExpect(jsonPath("$.data.recentTournaments[0].name").value("Spring Cup"))
                .andExpect(jsonPath("$.data.recentTournaments[0].status").value(0))
                .andExpect(jsonPath("$.data.recentTournaments[0].archived").value(false))
                .andExpect(jsonPath("$.data.recentTournaments.length()").value(2));

        mockMvc.perform(get("/api/v1/ops/users/9999").header(AUTH, "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("用户不存在"));

        assertFalse(aiImportAccessService.isEnabled("1001"));
        assertNotNull(job.getId());
        assertNotNull(newer.getId());
    }

    @Test
    void aiImportToggleGrantsAndRejectsPastExpiry() throws Exception {
        String token = login();
        insertUser("1001", "alice", "alice", "1234567890", false, null);
        assertFalse(aiImportAccessService.isEnabled("1001"));

        String future = LocalDateTime.now().plusDays(30).format(DATETIME);
        MvcResult grantResult = mockMvc.perform(put("/api/v1/ops/users/1001/ai-import")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true,\"expiresAt\":\"" + future + "\",\"note\":\"monthly\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aiImportEnabled").value(true))
                .andExpect(jsonPath("$.data.aiImportGrantedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.aiImportNote").value("monthly"))
                .andReturn();
        assertTrue(aiImportAccessService.isEnabled("1001"), "开通后 AiImportAccessService 应判定有资格");

        // 到期时间早于当前时间 → 400，资格保持原状
        mockMvc.perform(put("/api/v1/ops/users/1001/ai-import")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true,\"expiresAt\":\"2020-01-01 00:00:00\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("到期时间不能早于当前时间"));
        assertTrue(aiImportAccessService.isEnabled("1001"));

        // note 超长截断 255
        String longNote = "n".repeat(300);
        MvcResult truncResult = mockMvc.perform(put("/api/v1/ops/users/1001/ai-import")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true,\"note\":\"" + longNote + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String truncatedNote = extractField(truncResult, "aiImportNote");
        assertEquals(255, truncatedNote == null ? 0 : truncatedNote.length(), "note 应截断为 255");
        // enabled=true 的每次写入都刷新 granted_at=now，以最后一次 enabled=true 为准
        String grantedAt = extractField(truncResult, "aiImportGrantedAt");

        // 关闭：granted_at 保留、expiresAt 不传则保留原值（行内开关不抹配置）、无资格
        mockMvc.perform(put("/api/v1/ops/users/1001/ai-import")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aiImportEnabled").value(false))
                .andExpect(jsonPath("$.data.aiImportExpiresAt").value(future))
                .andExpect(jsonPath("$.data.aiImportGrantedAt").value(grantedAt));
        assertFalse(aiImportAccessService.isEnabled("1001"), "关闭后应无资格");

        // 显式 null 才清空到期与备注
        mockMvc.perform(put("/api/v1/ops/users/1001/ai-import")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false,\"expiresAt\":null,\"note\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aiImportExpiresAt").value(nullValue()))
                .andExpect(jsonPath("$.data.aiImportNote").value(nullValue()));

        // 每次成功变更都可按 action 查到审计（400 那次不写成功记录，拦截器只记 http.PUT）；
        // id 倒序 → items[0]=显式清空、items[1]=关闭、items[2]=note 截断、items[3]=首次开通
        mockMvc.perform(get("/api/v1/ops/audit-logs")
                        .header(AUTH, "Bearer " + token).param("action", "user.ai_import.set"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(4))
                .andExpect(jsonPath("$.data.items[0].targetId").value("1001"))
                .andExpect(jsonPath("$.data.items[0].adminUsername").value("owner"))
                .andExpect(jsonPath("$.data.items[1].summary.before.enabled").value(true))
                .andExpect(jsonPath("$.data.items[1].summary.after.enabled").value(false))
                .andExpect(jsonPath("$.data.items[2].summary.after.enabled").value(true));
        String auditBody = mockMvc.perform(get("/api/v1/ops/audit-logs")
                        .header(AUTH, "Bearer " + token).param("action", "user.ai_import.set"))
                .andReturn().getResponse().getContentAsString();
        assertTrue(auditBody.contains("\"note\":\"" + "n".repeat(255) + "\""), "items[2].summary.note 应为 255 个 n");
        assertTrue(auditBody.contains("\"note\":\"monthly\""), "items[3].summary.note 应为 monthly");
    }

    @Test
    void batchToggleUpdatesAndAudits() throws Exception {
        String token = login();
        insertUser("1001", "alice", "alice", "1234567890", false, null);
        insertUser("1002", "bob", "bob", "2234567890", false, null);
        insertUser("1003", "carol", "carol", "short", false, null);

        mockMvc.perform(post("/api/v1/ops/users/ai-import/batch")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userIds\":[\"1001\",\"1002\"],\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.updated").value(2));
        assertTrue(aiImportAccessService.isEnabled("1001"));
        assertTrue(aiImportAccessService.isEnabled("1002"));
        assertFalse(aiImportAccessService.isEnabled("1003"));

        mockMvc.perform(get("/api/v1/ops/audit-logs")
                        .header(AUTH, "Bearer " + token).param("action", "user.ai_import.batch"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].summary.count").value(2))
                .andExpect(jsonPath("$.data.items[0].summary.enabled").value(true));

        // 参数校验：空列表 / 超 500 个 → 400
        mockMvc.perform(post("/api/v1/ops/users/ai-import/batch")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userIds\":[],\"enabled\":true}"))
                .andExpect(status().isBadRequest());
        String overMax = IntStream.rangeClosed(1, 501).mapToObj(i -> "\"x" + i + "\"")
                .reduce((a, b) -> a + "," + b).orElse("");
        mockMvc.perform(post("/api/v1/ops/users/ai-import/batch")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userIds\":[" + overMax + "],\"enabled\":true}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aiJobsDraftsAndConfig() throws Exception {
        String token = login();
        insertUser("1001", "alice", "alice", "1234567890", true, null);

        TournamentImportJob job = insertJob("1001", "COMPLETED");

        mockMvc.perform(get("/api/v1/ops/ai/jobs").header(AUTH, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(job.getId().intValue()))
                .andExpect(jsonPath("$.data.items[0].userId").value("1001"))
                .andExpect(jsonPath("$.data.items[0].userNickname").value("alice"))
                .andExpect(jsonPath("$.data.items[0].status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.items[0].fileName").value("rules.pdf"))
                .andExpect(jsonPath("$.data.items[0].modelGl").value("glm-5.3-flash"));
        mockMvc.perform(get("/api/v1/ops/ai/jobs")
                        .header(AUTH, "Bearer " + token).param("status", "FAILED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/api/v1/ops/ai/jobs")
                        .header(AUTH, "Bearer " + token).param("userId", "1002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));

        // 草稿：displayName 赛事名优先，其次 meta.fileName
        insertDraft(job.getId(), "1001", "{\"tournament\":{\"name\":{\"value\":\"Spring Cup\"}},\"meta\":{\"fileName\":\"rules.pdf\"}}");
        insertDraft(job.getId(), "1001", "{\"meta\":{\"fileName\":\"backup.xlsx\"}}");

        mockMvc.perform(get("/api/v1/ops/ai/drafts").header(AUTH, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.items[0].displayName").value("backup.xlsx"))
                .andExpect(jsonPath("$.data.items[0].userNickname").value("alice"))
                .andExpect(jsonPath("$.data.items[0].jobId").value(job.getId().intValue()))
                .andExpect(jsonPath("$.data.items[1].displayName").value("Spring Cup"));
        mockMvc.perform(get("/api/v1/ops/ai/drafts")
                        .header(AUTH, "Bearer " + token).param("status", "EDITING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2));

        // config：六个键齐全且不含任何 key/apiKey 字样
        MvcResult configResult = mockMvc.perform(get("/api/v1/ops/ai/config").header(AUTH, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.dailyParsePerUser").exists())
                .andExpect(jsonPath("$.data.maxFileMb").exists())
                .andExpect(jsonPath("$.data.maxPages").exists())
                .andExpect(jsonPath("$.data.storageDirectory").isNotEmpty())
                .andExpect(jsonPath("$.data.purgeEnabled").exists())
                .andExpect(jsonPath("$.data.primaryProviderConfigured").exists())
                .andReturn();
        String configBody = configResult.getResponse().getContentAsString();
        assertFalse(configBody.toLowerCase().contains("key"), "config 响应不得包含 api key 字样: " + configBody);
    }

    private TournamentImportJob insertJob(String userId, String status) {
        TournamentImportJob job = new TournamentImportJob();
        job.setUserId(userId);
        job.setStatus(status);
        job.setDocType(TournamentImportJob.DOC_TYPE_PDF);
        job.setFileName("rules.pdf");
        job.setPageCount(5);
        job.setModelGl("glm-5.3-flash");
        jobMapper.insert(job);
        return job;
    }

    private void insertDraft(Long jobId, String userId, String draftJson) {
        TournamentImportDraft draft = new TournamentImportDraft();
        draft.setJobId(jobId);
        draft.setUserId(userId);
        draft.setSchemaVersion(1);
        draft.setDraftJson(draftJson);
        draft.setStatus(TournamentImportDraft.STATUS_EDITING);
        draft.setExpiresAt(LocalDateTime.now().plusDays(3));
        draftMapper.insert(draft);
    }

    private static String extractField(MvcResult result, String field) throws java.io.UnsupportedEncodingException {
        String body = result.getResponse().getContentAsString();
        String key = "\"" + field + "\":\"";
        int start = body.indexOf(key);
        if (start < 0) {
            return null;
        }
        start += key.length();
        return body.substring(start, body.indexOf('"', start));
    }
}
