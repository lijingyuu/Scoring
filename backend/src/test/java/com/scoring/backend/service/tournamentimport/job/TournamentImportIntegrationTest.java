package com.scoring.backend.service.tournamentimport.job;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.domain.dto.CreateTournamentReq;
import com.scoring.backend.domain.entity.TournamentImportDraft;
import com.scoring.backend.domain.entity.TournamentImportJob;
import com.scoring.backend.domain.entity.TournamentImportMappingFailure;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportJobMapper;
import com.scoring.backend.mapper.TournamentImportMappingFailureMapper;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.service.AuthService;
import com.scoring.backend.service.TournamentService;
import com.scoring.backend.service.tournamentimport.Draft;
import com.scoring.backend.service.tournamentimport.AiImportAccessService;
import com.scoring.backend.service.tournamentimport.extract.ExtractionResult;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T11 导入任务编排集成测试（H2）：真实解析层 + 真实持久层，LLM 抽取与建赛工厂用桩替换。
 * 覆盖：全链路（创建→轮询→编辑→提交）/ 每日配额 / 越权 / 过期清理；
 * LLM 未配置场景见 {@link TournamentImportLlmUnconfiguredIntegrationTest}。
 */
@SpringBootTest(classes = ScoringBackendApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:tournament_import_flow;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret",
        "llm.providers.glm.api-key=test-glm-key",
        "llm.providers.deepseek.api-key=test-ds-key",
        "import.purge-enabled=true"
})
class TournamentImportIntegrationTest {

    private static final String AUTH = "Bearer test-token";
    private static final Path STORAGE = Path.of(System.getProperty("java.io.tmpdir"),
            "scoring-import-it-" + UUID.randomUUID());

    @DynamicPropertySource
    static void storageProps(DynamicPropertyRegistry registry) {
        registry.add("import.storage-directory", STORAGE::toString);
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private TournamentImportJobMapper jobMapper;
    @Autowired
    private TournamentImportDraftMapper draftMapper;
    @Autowired
    private TournamentImportMappingFailureMapper failureMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private ImportPurgeScheduler purgeScheduler;

    @MockBean
    private AuthService authService;
    @MockBean
    private ExtractionRunner extractionRunner;
    @MockBean
    private TournamentService tournamentService;

    @BeforeEach
    void setUp() {
        when(authService.verifyToken(anyString())).thenReturn("user-1");
        when(extractionRunner.extract(any())).thenAnswer(invocation -> new ExtractionResult(validDraft(), List.of()));
        when(tournamentService.createTournament(anyString(), any())).thenReturn("tour-generated-1");
        // V35 资格门：user-1 必须是 app_user 里真实存在且有资格的账号
        AiImportTestUsers.enabled(userMapper, "user-1");
        failureMapper.delete(new QueryWrapper<>());
        draftMapper.delete(new QueryWrapper<>());
        jobMapper.delete(new QueryWrapper<>());
    }

    @Test
    void fullFlow_uploadPollEditAndSubmit() throws Exception {
        long jobId = uploadXlsx();
        JsonNode job = awaitTerminalJob(jobId);
        assertEquals("COMPLETED", job.path("status").asText(), "任务应完成，errorCode="
                + job.path("errorCode").asText());
        long draftId = job.path("draftId").asLong();
        assertTrue(draftId > 0);
        assertTrue(Files.exists(STORAGE.resolve(jobId + ".xlsx")), "文件应落在 data/import/{jobId}{ext}");

        JsonNode detail = getDraft(draftId);
        assertEquals("EDITING", detail.path("status").asText());
        assertEquals("测试赛事", detail.path("draft").path("tournament").path("name").path("value").asText());

        ObjectNode edited = (ObjectNode) detail.path("draft").deepCopy();
        ((ObjectNode) edited.path("tournament").path("name")).put("value", "已编辑赛事");
        mockMvc.perform(put("/api/v1/tournament-import/drafts/" + draftId)
                        .header("Authorization", AUTH)
                        .characterEncoding("UTF-8")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(edited)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mockMvc.perform(post("/api/v1/tournament-import/drafts/" + draftId + "/submit")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tournamentId").value("tour-generated-1"))
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"));

        TournamentImportDraft submitted = draftMapper.selectById(draftId);
        assertEquals(TournamentImportDraft.STATUS_SUBMITTED, submitted.getStatus());
        assertEquals("tour-generated-1", submitted.getSubmittedTournamentId());

        ArgumentCaptor<CreateTournamentReq> captor = ArgumentCaptor.forClass(CreateTournamentReq.class);
        verify(tournamentService).createTournament(eq("user-1"), captor.capture());
        assertEquals("已编辑赛事", captor.getValue().getName(), "提交应使用复核页增量保存后的草稿");
        assertEquals(0, captor.getValue().getSportType());
    }

    @Test
    void dailyQuota_sixthUploadIsRejected() throws Exception {
        List<Long> jobIds = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            jobIds.add(uploadXlsx());
        }
        mockMvc.perform(multipart("/api/v1/tournament-import/jobs")
                        .file(xlsxFile("第6次.xlsx"))
                        .param("consent", "true")
                        .header("Authorization", AUTH))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value(429));

        for (Long id : jobIds) {
            awaitTerminalJob(id);
        }
    }

    @Test
    void unmappableRuleIsRecordedAsPendingMappingFailure() throws Exception {
        when(extractionRunner.extract(any()))
                .thenAnswer(invocation -> new ExtractionResult(unmappableDraft(), List.of()));
        long jobId = uploadXlsx();
        JsonNode job = awaitTerminalJob(jobId);
        assertEquals("COMPLETED", job.path("status").asText());

        var failures = failureMapper.selectList(new QueryWrapper<com.scoring.backend.domain.entity.TournamentImportMappingFailure>()
                .eq("draft_id", job.path("draftId").asLong()));
        assertEquals(1, failures.size());
        assertEquals("研究生男子组", failures.get(0).getDivisionName());
        assertEquals("PENDING", failures.get(0).getResolution());
        assertTrue(failures.get(0).getRawRuleText().contains("接力"));
    }

    @Test
    void submitAutoRejectsPendingFailureOfExcludedDivision() throws Exception {
        // 决策③（Schema §5.2 / §8.5.7）：UNMAPPABLE 组别勾选「暂不导入」后，
        // 其 PENDING 失败行随提交自动置 REJECTED，不再阻断建赛
        when(extractionRunner.extract(any()))
                .thenAnswer(invocation -> new ExtractionResult(twoDivisionDraft(false), List.of()));
        long draftId = awaitTerminalJob(uploadXlsx()).path("draftId").asLong();
        assertEquals(1, failureMapper.selectCount(new QueryWrapper<TournamentImportMappingFailure>()
                .eq("draft_id", draftId).eq("resolution", "PENDING")), "UNMAPPABLE 组别应落一条 PENDING 失败行");

        JsonNode detail = getDraft(draftId);
        ObjectNode edited = (ObjectNode) detail.path("draft").deepCopy();
        ((ObjectNode) edited.path("divisions").get(0)).put("excluded", true);
        mockMvc.perform(put("/api/v1/tournament-import/drafts/" + draftId)
                        .header("Authorization", AUTH)
                        .characterEncoding("UTF-8")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(edited)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mockMvc.perform(post("/api/v1/tournament-import/drafts/" + draftId + "/submit")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUBMITTED"));

        List<TournamentImportMappingFailure> failures = failureMapper.selectList(
                new QueryWrapper<TournamentImportMappingFailure>().eq("draft_id", draftId));
        assertEquals(1, failures.size());
        assertEquals(TournamentImportMappingFailure.RESOLUTION_REJECTED, failures.get(0).getResolution(),
                "被排除组别的失败行应随提交自动弃用");

        ArgumentCaptor<CreateTournamentReq> captor = ArgumentCaptor.forClass(CreateTournamentReq.class);
        verify(tournamentService).createTournament(eq("user-1"), captor.capture());
        assertEquals(1, captor.getValue().getDivisions().size(), "被排除组别不应进入建赛请求");
        assertEquals("公开男子组", captor.getValue().getDivisions().get(0).getName());
    }

    @Test
    void submitStillBlockedWhenUnexcludedDivisionHasPendingFailure() throws Exception {
        // 未排除组别的 PENDING 失败行是真未处理：仍阻断提交；事务回滚后两行均保持 PENDING
        when(extractionRunner.extract(any()))
                .thenAnswer(invocation -> new ExtractionResult(twoDivisionDraft(true), List.of()));
        long draftId = awaitTerminalJob(uploadXlsx()).path("draftId").asLong();
        assertEquals(2, failureMapper.selectCount(new QueryWrapper<TournamentImportMappingFailure>()
                .eq("draft_id", draftId).eq("resolution", "PENDING")));

        JsonNode detail = getDraft(draftId);
        ObjectNode edited = (ObjectNode) detail.path("draft").deepCopy();
        ((ObjectNode) edited.path("divisions").get(0)).put("excluded", true);
        mockMvc.perform(put("/api/v1/tournament-import/drafts/" + draftId)
                        .header("Authorization", AUTH)
                        .characterEncoding("UTF-8")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(edited)))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/tournament-import/drafts/" + draftId + "/submit")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("仍有 1 条待处理的规则映射失败项，请先处理后再提交"));

        verify(tournamentService, never()).createTournament(anyString(), any());
        List<TournamentImportMappingFailure> failures = failureMapper.selectList(
                new QueryWrapper<TournamentImportMappingFailure>().eq("draft_id", draftId));
        assertEquals(2, failures.size());
        assertTrue(failures.stream().allMatch(f -> TournamentImportMappingFailure.RESOLUTION_PENDING.equals(f.getResolution())),
                "提交被阻断即回滚，失败行不应残留 REJECTED");
    }

    /**
     * B1 自愈：提交抢占 SUBMITTING 后建赛异常 ⇒ 同事务回滚回 EDITING（可再次提交），不残留卡死状态。
     */
    @Test
    void submitRollsBackClaimingStateWhenCreateTournamentFails() throws Exception {
        long draftId = awaitTerminalJob(uploadXlsx()).path("draftId").asLong();
        doThrow(new IllegalStateException("模拟建赛失败"))
                .when(tournamentService).createTournament(anyString(), any());

        mockMvc.perform(post("/api/v1/tournament-import/drafts/" + draftId + "/submit")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isInternalServerError());

        assertEquals(TournamentImportDraft.STATUS_EDITING, draftMapper.selectById(draftId).getStatus(),
                "建赛失败须整体回滚，草稿回到 EDITING（不得残留 SUBMITTING）");

        doReturn("tour-healed-1").when(tournamentService).createTournament(anyString(), any());
        mockMvc.perform(post("/api/v1/tournament-import/drafts/" + draftId + "/submit")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tournamentId").value("tour-healed-1"));
        assertEquals(TournamentImportDraft.STATUS_SUBMITTED, draftMapper.selectById(draftId).getStatus());
    }

    /** W1-shape：脏形状（rule.bestOf 被包成 wrapper）在保存阶段即 400，并指明字段路径 */
    @Test
    void saveDraftRejectsWrappedRuleValueWith400AndPath() throws Exception {
        long draftId = awaitTerminalJob(uploadXlsx()).path("draftId").asLong();
        ObjectNode edited = (ObjectNode) getDraft(draftId).path("draft").deepCopy();
        ObjectNode rule = (ObjectNode) edited.path("divisions").get(0).path("ruleMapping").path("rule");
        ObjectNode wrapped = rule.putObject("bestOf");
        wrapped.put("value", 3);

        mockMvc.perform(put("/api/v1/tournament-import/drafts/" + draftId)
                        .header("Authorization", AUTH)
                        .characterEncoding("UTF-8")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsBytes(edited)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("ruleMapping.rule.bestOf")));

        assertEquals(TournamentImportDraft.STATUS_EDITING, draftMapper.selectById(draftId).getStatus(),
                "脏形状不得落库（draft_json 保持原值）");
    }

    @Test
    void consentMustBeTrue() throws Exception {
        mockMvc.perform(multipart("/api/v1/tournament-import/jobs")
                        .file(xlsxFile("未同意.xlsx"))
                        .param("consent", "false")
                        .header("Authorization", AUTH))
                .andExpect(status().isBadRequest());
    }

    /** V35 资格门：app_user.ai_import_enabled=0（列默认）的账号上传被 403 拦下，不落 job 行、不进 LLM */
    @Test
    void uploadIsForbiddenWithoutAiImportAccess() throws Exception {
        AiImportTestUsers.upsert(userMapper, "user-2", false);
        when(authService.verifyToken("no-access-token")).thenReturn("user-2");

        mockMvc.perform(multipart("/api/v1/tournament-import/jobs")
                        .file(xlsxFile("无资格.xlsx"))
                        .param("consent", "true")
                        .header("Authorization", "Bearer no-access-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value(AiImportAccessService.MESSAGE_NOT_ENABLED));

        assertEquals(0L, jobMapper.selectCount(new QueryWrapper<TournamentImportJob>().eq("user_id", "user-2")),
                "无资格的上传不应落库");
        verify(extractionRunner, never()).extract(any());
    }

    /** /users/me 回传 aiImportEnabled（前端据此展示锁定态）；列为 0 的账号回 false 而非 null */
    @Test
    void meExposesAiImportEnabled() throws Exception {
        AiImportTestUsers.upsert(userMapper, "user-2", false);
        when(authService.verifyToken("no-access-token")).thenReturn("user-2");

        mockMvc.perform(get("/api/v1/users/me").header("Authorization", AUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aiImportEnabled").value(true));
        mockMvc.perform(get("/api/v1/users/me").header("Authorization", "Bearer no-access-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aiImportEnabled").value(false));
    }

    @Test
    void extractionFailuresArePersistedWithDraft() throws Exception {
        // Schema §5.5（2026-11-17 增补）：抽取失败清单随草稿持久化，复核页读回展示
        when(extractionRunner.extract(any()))
                .thenAnswer(invocation -> new ExtractionResult(validDraft(),
                        List.of("解析失败段转人工补录：小组赛名册（第 3 段）")));
        long jobId = uploadXlsx();
        JsonNode job = awaitTerminalJob(jobId);
        assertEquals("COMPLETED", job.path("status").asText());

        JsonNode detail = getDraft(job.path("draftId").asLong());
        assertEquals(1, detail.path("draft").path("extractionFailures").size(),
                "抽取失败清单应随草稿持久化");
        assertEquals("解析失败段转人工补录：小组赛名册（第 3 段）",
                detail.path("draft").path("extractionFailures").get(0).asText());
    }

    @Test
    void foreignDraftAccessIsForbidden() throws Exception {
        TournamentImportDraft draft = editableDraft("user-1");
        draftMapper.insert(draft);
        when(authService.verifyToken("other-token")).thenReturn("user-2");

        mockMvc.perform(get("/api/v1/tournament-import/drafts/" + draft.getId())
                        .header("Authorization", "Bearer other-token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void purgeExpiredMarksExpiredAndDeletesFile() throws Exception {
        TournamentImportJob job = new TournamentImportJob();
        job.setUserId("user-1");
        job.setStatus(TournamentImportJob.STATUS_COMPLETED);
        job.setDocType(TournamentImportJob.DOC_TYPE_XLSX);
        job.setFileName("过期秩序册.xlsx");
        jobMapper.insert(job);

        Path file = STORAGE.resolve(job.getId() + ".xlsx");
        Files.createDirectories(STORAGE);
        Files.writeString(file, "stale");

        TournamentImportDraft expired = new TournamentImportDraft();
        expired.setJobId(job.getId());
        expired.setUserId("user-1");
        expired.setSchemaVersion(1);
        expired.setDraftJson("{}");
        expired.setStatus(TournamentImportDraft.STATUS_EDITING);
        expired.setExpiresAt(LocalDateTime.now().minusDays(1));
        draftMapper.insert(expired);

        TournamentImportDraft fresh = editableDraft("user-1");
        draftMapper.insert(fresh);

        purgeScheduler.purgeExpiredDrafts();

        assertEquals(TournamentImportDraft.STATUS_EXPIRED, draftMapper.selectById(expired.getId()).getStatus());
        assertFalse(Files.exists(file), "过期草稿对应文件应被物理删除");
        assertEquals(TournamentImportDraft.STATUS_EDITING, draftMapper.selectById(fresh.getId()).getStatus());
    }

    // ---------- 多文件上传（2026-11-17）----------

    @Test
    void uploadMultipleFilesParsesMergedDocumentAndListsNames() throws Exception {
        long jobId = uploadFiles(xlsxFile("files", "规程.xlsx"), xlsxFile("files", "名单.xlsx"));
        JsonNode job = awaitTerminalJob(jobId);
        assertEquals("COMPLETED", job.path("status").asText(),
                "多文件任务应完成，errorCode=" + job.path("errorCode").asText());
        assertTrue(job.path("fileName").asText().contains("规程.xlsx"));
        assertTrue(job.path("fileName").asText().contains("名单.xlsx"));
        assertTrue(Files.exists(STORAGE.resolve(jobId + ".xlsx")), "首文件路径保持 {jobId}{ext}");
        assertTrue(Files.exists(STORAGE.resolve(jobId + "_1.xlsx")), "第 2 个文件路径 {jobId}_1{ext}");

        ArgumentCaptor<com.scoring.backend.service.tournamentimport.parse.ParsedDocument> captor =
                ArgumentCaptor.forClass(com.scoring.backend.service.tournamentimport.parse.ParsedDocument.class);
        verify(extractionRunner).extract(captor.capture());
        var parsed = captor.getValue();
        assertEquals(2, parsed.getFiles().size(), "解析层应产出逐文件明细");
        assertTrue(parsed.getUnits().stream().anyMatch(u -> Integer.valueOf(0).equals(u.getFileIndex())));
        assertTrue(parsed.getUnits().stream().anyMatch(u -> Integer.valueOf(1).equals(u.getFileIndex())));
    }

    @Test
    void uploadRejectsMoreThanThreeFiles() throws Exception {
        mockMvc.perform(multipart("/api/v1/tournament-import/jobs")
                        .file(xlsxFile("files", "一.xlsx"))
                        .file(xlsxFile("files", "二.xlsx"))
                        .file(xlsxFile("files", "三.xlsx"))
                        .file(xlsxFile("files", "四.xlsx"))
                        .param("consent", "true")
                        .header("Authorization", AUTH))
                .andExpect(status().isBadRequest());
    }

    @Test
    void uploadRejectsTotalSizeOver40Mb() throws Exception {
        int chunk = 14 * 1024 * 1024;
        mockMvc.perform(multipart("/api/v1/tournament-import/jobs")
                        .file(dummyFile("files", "一.xlsx", chunk))
                        .file(dummyFile("files", "二.xlsx", chunk))
                        .file(dummyFile("files", "三.xlsx", chunk))
                        .param("consent", "true")
                        .header("Authorization", AUTH))
                .andExpect(status().isBadRequest());
    }

    // ---------- 辅助 ----------

    private long uploadXlsx() throws Exception {
        return uploadFiles(xlsxFile("秩序册.xlsx"));
    }

    private long uploadFiles(MockMultipartFile... files) throws Exception {
        var request = multipart("/api/v1/tournament-import/jobs");
        for (MockMultipartFile file : files) {
            request.file(file);
        }
        String response = mockMvc.perform(request
                        .param("consent", "true")
                        .header("Authorization", AUTH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long jobId = objectMapper.readTree(response).path("data").path("id").asLong();
        assertTrue(jobId > 0);
        return jobId;
    }

    private static MockMultipartFile dummyFile(String field, String name, int size) {
        return new MockMultipartFile(field, name,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", new byte[size]);
    }

    private JsonNode awaitTerminalJob(long jobId) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        JsonNode job = null;
        while (System.currentTimeMillis() < deadline) {
            String body = mockMvc.perform(get("/api/v1/tournament-import/jobs/" + jobId)
                            .header("Authorization", AUTH))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            job = objectMapper.readTree(body).path("data");
            String status = job.path("status").asText();
            if ("COMPLETED".equals(status) || "FAILED".equals(status)) {
                return job;
            }
            Thread.sleep(40);
        }
        throw new AssertionError("任务未在超时内进入终态：" + (job == null ? "null" : job.toString()));
    }

    private JsonNode getDraft(long draftId) throws Exception {
        String body = mockMvc.perform(get("/api/v1/tournament-import/drafts/" + draftId)
                        .header("Authorization", AUTH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readTree(body).path("data");
    }

    private static MockMultipartFile xlsxFile(String name) throws Exception {
        return xlsxFile("file", name);
    }

    private static MockMultipartFile xlsxFile(String field, String name) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("名册");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("组别");
            header.createCell(1).setCellValue("姓名");
            var row1 = sheet.createRow(1);
            row1.createCell(0).setCellValue("研究生男子组");
            row1.createCell(1).setCellValue("甲一");
            var row2 = sheet.createRow(2);
            row2.createCell(0).setCellValue("研究生男子组");
            row2.createCell(1).setCellValue("甲二");
            workbook.write(out);
            return new MockMultipartFile(field, name,
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", out.toByteArray());
        }
    }

    private TournamentImportDraft editableDraft(String userId) {
        TournamentImportDraft draft = new TournamentImportDraft();
        draft.setJobId(999_000L);
        draft.setUserId(userId);
        draft.setSchemaVersion(1);
        draft.setDraftJson(validDraftJson());
        draft.setStatus(TournamentImportDraft.STATUS_EDITING);
        draft.setExpiresAt(LocalDateTime.now().plusDays(7));
        return draft;
    }

    private Draft validDraft() throws Exception {
        return objectMapper.readValue(validDraftJson(), Draft.class);
    }

    private Draft unmappableDraft() throws Exception {
        ObjectNode root = (ObjectNode) objectMapper.readTree(validDraftJson());
        markUnmappable((ObjectNode) root.path("divisions").get(0).path("ruleMapping"));
        return objectMapper.treeToValue(root, Draft.class);
    }

    /**
     * 双组别草稿：divisions[0]=研究生男子组（UNMAPPABLE，落 PENDING 失败行）、
     * divisions[1]=公开男子组；secondUnmappable=true 时第二组别也置 UNMAPPABLE（再落一条）。
     * 保留恰好一个可导入组别，避开校验器 all-divisions-excluded 阻断。
     */
    private Draft twoDivisionDraft(boolean secondUnmappable) throws Exception {
        ObjectNode root = (ObjectNode) objectMapper.readTree(validDraftJson());
        ObjectNode second = root.path("divisions").get(0).deepCopy();
        ((ObjectNode) second.path("name")).put("value", "公开男子组");
        if (secondUnmappable) {
            markUnmappable((ObjectNode) second.path("ruleMapping"));
        }
        ((ArrayNode) root.path("divisions")).add(second);
        markUnmappable((ObjectNode) root.path("divisions").get(0).path("ruleMapping"));
        return objectMapper.treeToValue(root, Draft.class);
    }

    private static void markUnmappable(ObjectNode ruleMapping) {
        ruleMapping.put("status", "UNMAPPABLE");
        var reasons = ruleMapping.get("unmappableReasons");
        ArrayNode array = reasons instanceof ArrayNode existing
                ? existing : ruleMapping.putArray("unmappableReasons");
        array.removeAll();
        ObjectNode reason = array.addObject();
        reason.put("rawText", "团体赛采用接力追分制，每队轮转 8 人");
        reason.put("field", "teamMatchTemplate");
        reason.put("nearestSuggestion", "接力/追分赛制引擎不支持，请改用人工建赛");
    }

    /** 最小合法形态 A 草稿（单组别 2 人，纯淘汰 1 轮；evidence 仅需结构合法） */
    private static String validDraftJson() {
        return """
                {
                  "schemaVersion": 1,
                  "sportType": {"value": 0, "confidence": "high",
                    "evidence": [{"source": "sheet", "ref": "名册", "quote": "羽毛球"}]},
                  "participantType": {"value": 0, "confidence": "high",
                    "evidence": [{"source": "sheet", "ref": "名册", "quote": "男子单打"}]},
                  "tournament": {
                    "name": {"value": "测试赛事", "confidence": "high",
                      "evidence": [{"source": "sheet", "ref": "名册", "quote": "测试赛事"}]},
                    "location": {"value": null, "confidence": null, "evidence": []}
                  },
                  "divisions": [{
                    "name": {"value": "研究生男子组", "confidence": "high",
                      "evidence": [{"source": "sheet", "ref": "名册", "quote": "研究生男子组"}]},
                    "playerCount": {"value": 1, "confidence": "high",
                      "evidence": [{"source": "sheet", "ref": "名册", "quote": "男子单打"}]},
                    "players": [
                      {"name": {"value": "甲一", "confidence": "high",
                        "evidence": [{"source": "sheet", "ref": "名册", "quote": "甲一"}]},
                       "seed": {"value": null, "confidence": null, "evidence": []}},
                      {"name": {"value": "甲二", "confidence": "high",
                        "evidence": [{"source": "sheet", "ref": "名册", "quote": "甲二"}]},
                       "seed": {"value": null, "confidence": null, "evidence": []}}
                    ],
                    "ruleMapping": {
                      "status": "OK",
                      "evidence": [{"source": "sheet", "ref": "规程", "quote": "单淘汰，三局两胜"}],
                      "tournamentType": {"value": 0, "confidence": "high"},
                      "knockoutSlots": {"value": null, "confidence": null},
                      "knockoutRounds": {"value": 1, "confidence": "high"},
                      "qualifiersPerGroup": {"value": null, "confidence": null},
                      "roundRobinRounds": {"value": null, "confidence": null},
                      "rule": {"bestOf": 3, "gamesToWin": 2, "pointsToWin": 21,
                        "enableDeuce": true, "capPoint": 30},
                      "roundRules": [],
                      "thirdPlaceEnabled": {"value": false, "confidence": "high"},
                      "drawMode": {"value": "auto", "confidence": "high"},
                      "groups": {"value": null, "confidence": null}
                    }
                  }]
                }
                """;
    }
}
