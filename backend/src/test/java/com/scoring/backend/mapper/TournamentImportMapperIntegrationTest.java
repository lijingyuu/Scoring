package com.scoring.backend.mapper;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.config.LlmProperties;
import com.scoring.backend.domain.entity.TournamentImportDraft;
import com.scoring.backend.domain.entity.TournamentImportJob;
import com.scoring.backend.domain.entity.TournamentImportMappingFailure;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V33 AI 导入三表（tournament_import_job / draft / mapping_failure）持久层冒烟：
 * H2（跟随既有集成测试惯例，schema-h2.sql 同步建表）验证三表可插入可查询可更新，
 * 以及 LlmProperties 配置骨架注册与默认值（不发任何 LLM 网络调用）。
 */
@SpringBootTest(classes = ScoringBackendApplication.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:tournament_import_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret",
        // 钉死无密钥基线：外部 config/application.yml 可能含真实 key（本机开发），
        // TestPropertySource 优先级更高，确保本测试不依赖环境、不发网络调用
        "llm.providers.glm.api-key=",
        "llm.providers.qwen.api-key=",
        "llm.providers.deepseek.api-key=",
        "llm.primary=glm",
        "llm.crosscheck=deepseek"
})
class TournamentImportMapperIntegrationTest {

    @Autowired
    private TournamentImportJobMapper jobMapper;
    @Autowired
    private TournamentImportDraftMapper draftMapper;
    @Autowired
    private TournamentImportMappingFailureMapper failureMapper;
    @Autowired
    private LlmProperties llmProperties;

    @Test
    void jobInsertAndQueryRoundTrip() {
        TournamentImportJob job = new TournamentImportJob();
        job.setUserId("user-import-1");
        job.setStatus(TournamentImportJob.STATUS_PARSING);
        job.setDocType(TournamentImportJob.DOC_TYPE_XLSX);
        job.setFileName("南湘杯秩序册.xlsx");
        job.setFileHash("a".repeat(64));
        job.setPageCount(42);
        job.setModelGl("glm-flash-placeholder");
        job.setModelDs("ds-flash-placeholder");
        job.setPromptVersion("v1");
        // createdAt/updatedAt 留空，由 DB DEFAULT CURRENT_TIMESTAMP 兜底
        jobMapper.insert(job);
        assertNotNull(job.getId());

        TournamentImportJob loaded = jobMapper.selectById(job.getId());
        assertNotNull(loaded);
        assertEquals("user-import-1", loaded.getUserId());
        assertEquals(TournamentImportJob.STATUS_PARSING, loaded.getStatus());
        assertEquals(TournamentImportJob.DOC_TYPE_XLSX, loaded.getDocType());
        assertEquals("南湘杯秩序册.xlsx", loaded.getFileName());
        assertEquals(42, loaded.getPageCount());
        assertNotNull(loaded.getCreatedAt(), "created_at 应由 DB 默认值回填");
        assertNull(loaded.getErrorCode());
    }

    @Test
    void draftInsertUpdateAndListByUser() {
        TournamentImportDraft draft = new TournamentImportDraft();
        draft.setJobId(101L);
        draft.setUserId("user-import-2");
        draft.setSchemaVersion(1);
        draft.setDraftJson("{\"schemaVersion\":1,\"tournament\":{}}");
        draft.setStatus(TournamentImportDraft.STATUS_EDITING);
        draft.setExpiresAt(LocalDateTime.now().plusDays(7));
        draftMapper.insert(draft);
        assertNotNull(draft.getId());

        TournamentImportDraft loaded = draftMapper.selectById(draft.getId());
        assertEquals(TournamentImportDraft.STATUS_EDITING, loaded.getStatus());
        assertEquals("{\"schemaVersion\":1,\"tournament\":{}}", loaded.getDraftJson());

        // 提交建赛：状态推进 + 回填赛事 id
        loaded.setStatus(TournamentImportDraft.STATUS_SUBMITTED);
        loaded.setSubmittedTournamentId("tour-abc-123");
        draftMapper.updateById(loaded);

        TournamentImportDraft after = draftMapper.selectById(draft.getId());
        assertEquals(TournamentImportDraft.STATUS_SUBMITTED, after.getStatus());
        assertEquals("tour-abc-123", after.getSubmittedTournamentId());

        // 我的草稿列表（idx_user）
        List<TournamentImportDraft> mine = draftMapper.selectList(
                new QueryWrapper<TournamentImportDraft>().eq("user_id", "user-import-2"));
        assertEquals(1, mine.size());
    }

    @Test
    void mappingFailureInsertResolveAndPendingCount() {
        for (int i = 0; i < 2; i++) {
            TournamentImportMappingFailure failure = new TournamentImportMappingFailure();
            failure.setDraftId(201L);
            failure.setDivisionName("研究生男子组" + i);
            failure.setRawRuleText("每队限报 8 人，允许跨年级");
            failure.setNearestSuggestion("研一般组规则（相似度 0.71）");
            // resolution 留空，由 DB 默认 'PENDING' 兜底
            failureMapper.insert(failure);
            assertNotNull(failure.getId());
        }

        List<TournamentImportMappingFailure> pending = failureMapper.selectList(
                new QueryWrapper<TournamentImportMappingFailure>()
                        .eq("draft_id", 201L)
                        .eq("resolution", TournamentImportMappingFailure.RESOLUTION_PENDING));
        assertEquals(2, pending.size(), "未显式指定 resolution 时应默认 PENDING");

        // 人工采纳建议 → 清零 PENDING（submit 前置条件）
        TournamentImportMappingFailure first = pending.get(0);
        first.setResolution(TournamentImportMappingFailure.RESOLUTION_MAPPED);
        failureMapper.updateById(first);
        Long pendingLeft = failureMapper.selectCount(
                new QueryWrapper<TournamentImportMappingFailure>()
                        .eq("draft_id", 201L)
                        .eq("resolution", TournamentImportMappingFailure.RESOLUTION_PENDING));
        assertEquals(1L, pendingLeft);
    }

    @Test
    void llmPropertiesSkeletonRegisteredWithQuotaDefaults() {
        // 配置骨架（角色槽位 + 厂家预设池）：yml 预置 glm/qwen/deepseek 三个 profile，
        // key 均为空环境变量占位 → 未配置（导入功能整体降级）；槽位默认 glm/deepseek；配额默认 5/20/120（2026-11-19 页数 60→120）
        assertTrue(llmProperties.getProviders().containsKey("glm"));
        assertTrue(llmProperties.getProviders().containsKey("qwen"));
        assertTrue(llmProperties.getProviders().containsKey("deepseek"));
        assertEquals("glm", llmProperties.getPrimary());
        assertEquals("deepseek", llmProperties.getCrosscheck());
        assertTrue(llmProperties.isCrossCheckEnabled());
        assertFalse(llmProperties.getPrimaryProvider().isConfigured());
        assertFalse(llmProperties.getCrossCheckProvider().isConfigured());
        // yml 占位 ${GLM_API_KEY:} 解析为空串（非 null），以 blank 判定未配置
        assertTrue(llmProperties.getProviders().get("glm").getApiKey() == null
                || llmProperties.getProviders().get("glm").getApiKey().isBlank());
        assertEquals(5, llmProperties.getQuota().getDailyParsePerUser());
        assertEquals(20, llmProperties.getQuota().getMaxFileMb());
        assertEquals(120, llmProperties.getQuota().getMaxPages());
    }
}
