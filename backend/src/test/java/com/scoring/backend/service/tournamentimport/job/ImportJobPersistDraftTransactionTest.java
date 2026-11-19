package com.scoring.backend.service.tournamentimport.job;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.domain.entity.TournamentImportJob;
import com.scoring.backend.domain.entity.TournamentImportMappingFailure;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportMappingFailureMapper;
import com.scoring.backend.service.tournamentimport.Draft;
import com.scoring.backend.service.tournamentimport.parse.DocumentParseService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * W5（P1 Batch A）红测：草稿落库与映射失败行写入必须同事务。
 * 失败行插入异常时，草稿行不得残留（旧实现无事务 ⇒ 半成品 EDITING 草稿可见）。
 */
@SpringBootTest(classes = ScoringBackendApplication.class)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:import_persist_tx;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret"
})
class ImportJobPersistDraftTransactionTest {

    @Autowired
    private ImportJobService jobService;
    @Autowired
    private TournamentImportDraftMapper draftMapper;

    @MockBean
    private TournamentImportMappingFailureMapper failureMapper;
    @MockBean
    private DocumentParseService parseService;
    @MockBean
    private ExtractionRunner extractionRunner;

    @Test
    void failureInsertRollsBackDraftRow() {
        when(failureMapper.insert(any(TournamentImportMappingFailure.class)))
                .thenThrow(new IllegalStateException("模拟映射失败行写入异常"));

        TournamentImportJob job = new TournamentImportJob();
        job.setId(88L);
        job.setUserId("user-1");

        assertThrows(IllegalStateException.class, () -> jobService.persistDraft(job, unmappableDraft()));
        assertEquals(0, draftMapper.selectCount(new QueryWrapper<>()),
                "失败行插入异常必须回滚已插入的草稿行（不得残留半成品 EDITING 草稿）");
    }

    private static Draft unmappableDraft() {
        Draft draft = new Draft();
        draft.setSchemaVersion(1);
        Draft.RuleMappingDraft ruleMapping = new Draft.RuleMappingDraft();
        ruleMapping.setStatus("UNMAPPABLE");
        Draft.UnmappableReason reason = new Draft.UnmappableReason();
        reason.setRawText("接力规则无法映射");
        ruleMapping.setUnmappableReasons(List.of(reason));
        draft.setRuleMapping(ruleMapping);
        return draft;
    }
}
