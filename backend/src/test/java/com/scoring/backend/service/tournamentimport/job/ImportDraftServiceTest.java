package com.scoring.backend.service.tournamentimport.job;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.domain.entity.TournamentImportDraft;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportMappingFailureMapper;
import com.scoring.backend.service.TournamentService;
import com.scoring.backend.service.tournamentimport.DraftConverter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 复核草稿服务并发/形状护栏用例（P1 Batch A）：
 * <ul>
 *   <li>B1：submit 用 CAS（EDITING→SUBMITTING）抢占，条件更新影响行≠1 ⇒ 拒绝提交且不建赛；</li>
 *   <li>W1-shape：saveDraft 按中间 Schema 形状校验，脏 JSON（裸值被包进 wrapper）在保存阶段即 400；落库同样是 status=EDITING 条件更新（人工录入接入后与提交 CAS 互斥），因此桩走 selectList（行锁读）+ update(entity, wrapper)。</li>
 * </ul>
 * 纯 Mockito（不触网、不起 Spring）。
 */
class ImportDraftServiceTest {

    private TournamentImportDraftMapper draftMapper;
    private TournamentImportMappingFailureMapper failureMapper;
    private TournamentService tournamentService;
    private ImportDraftService service;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        draftMapper = mock(TournamentImportDraftMapper.class);
        failureMapper = mock(TournamentImportMappingFailureMapper.class);
        tournamentService = mock(TournamentService.class);
        service = new ImportDraftService(draftMapper, failureMapper, tournamentService, objectMapper);
    }

    /** B1 红测：CAS 影响行=0（并发竞争者已抢占）⇒ 抛「正在提交或已提交」，绝不建赛 */
    @Test
    void submitRejectsWhenCasLosesRaceAndNeverCreatesTournament() {
        when(draftMapper.selectById(7L)).thenReturn(editingDraft(7L));
        when(draftMapper.update(any(TournamentImportDraft.class), any(QueryWrapper.class))).thenReturn(0);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> service.submit("user-1", 7L, new DraftConverter.SubmitOptions()));

        assertTrue(e.getMessage().contains("草稿正在提交或已提交"), "提示语应指明并发/重复提交：" + e.getMessage());
        verify(tournamentService, never()).createTournament(any(), any());
    }

    /** B1 红测：状态已进入 SUBMITTING（另一请求在途）⇒ 同一提示语，不建赛 */
    @Test
    void submitRejectsWhenDraftAlreadySubmitting() {
        TournamentImportDraft submitting = editingDraft(8L);
        submitting.setStatus(TournamentImportDraft.STATUS_SUBMITTING);
        when(draftMapper.selectById(8L)).thenReturn(submitting);
        when(draftMapper.update(any(TournamentImportDraft.class), any(QueryWrapper.class))).thenReturn(0);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> service.submit("user-1", 8L, new DraftConverter.SubmitOptions()));

        assertTrue(e.getMessage().contains("草稿正在提交或已提交"), "SUBMITTING 应视为在途提交：" + e.getMessage());
        verify(tournamentService, never()).createTournament(any(), any());
    }

    /** B1 绿测：CAS 抢占发生在转换/建赛之前（本例草稿内容不完整，转换阻断也应已先抢占） */
    @Test
    void submitClaimsDraftBeforeRunningValidation() {
        when(draftMapper.selectById(9L)).thenReturn(editingDraft(9L));
        // CAS 抢占成功后改走锁定读取最新内容，桩需同时满足 selectById（鉴权）与 selectList（取内容）
        when(draftMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(editingDraft(9L)));
        when(draftMapper.update(any(TournamentImportDraft.class), any(QueryWrapper.class))).thenReturn(1);

        assertThrows(com.scoring.backend.service.tournamentimport.ValidationBlockedException.class,
                () -> service.submit("user-1", 9L, new DraftConverter.SubmitOptions()));

        ArgumentCaptor<TournamentImportDraft> captor = ArgumentCaptor.forClass(TournamentImportDraft.class);
        verify(draftMapper, org.mockito.Mockito.atLeastOnce()).update(captor.capture(), any(QueryWrapper.class));
        assertTrue(captor.getAllValues().stream()
                        .anyMatch(d -> TournamentImportDraft.STATUS_SUBMITTING.equals(d.getStatus())),
                "提交入口必须先以 UPDATE 抢占 SUBMITTING");
        verify(tournamentService, never()).createTournament(any(), any());
    }

    /** W1-shape 红测：裸值被包进 wrapper（rule.bestOf.value）⇒ 保存阶段即拒绝，并指明字段路径 */
    @Test
    void saveDraftRejectsWrappedBareValueWithPath() throws Exception {
        when(draftMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(editingDraft(10L)));
        JsonNode body = objectMapper.readTree("{\"ruleMapping\":{\"rule\":{\"bestOf\":{\"value\":5}}}}");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> service.saveDraft("user-1", 10L, body));

        assertTrue(e.getMessage().contains("ruleMapping.rule.bestOf"),
                "400 提示须指明出错路径：" + e.getMessage());
        verify(draftMapper, never()).update(any(TournamentImportDraft.class), any(QueryWrapper.class));
    }

    /** W1-shape 绿测：合法中间 Schema 形状照旧保存（唯一名锚回归：不得误伤正常草稿） */
    @Test
    void saveDraftAcceptsValidSchemaShape() throws Exception {
        when(draftMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(editingDraft(11L)));
        when(draftMapper.update(any(TournamentImportDraft.class), any(QueryWrapper.class))).thenReturn(1);
        JsonNode body = objectMapper.readTree("{\"schemaVersion\":1,"
                + "\"sportType\":{\"value\":1,\"confidence\":\"high\"},"
                + "\"tournament\":{\"name\":{\"value\":\"示例赛事\"}},"
                + "\"ruleMapping\":{\"status\":\"OK\",\"rule\":{\"bestOf\":3}},"
                + "\"teams\":[{\"name\":{\"value\":\"甲队\"}}]}");

        service.saveDraft("user-1", 11L, body);

        ArgumentCaptor<TournamentImportDraft> captor = ArgumentCaptor.forClass(TournamentImportDraft.class);
        verify(draftMapper).update(captor.capture(), any(QueryWrapper.class));
        assertEquals(body.toString(), captor.getValue().getDraftJson());
        assertEquals(1, captor.getValue().getSchemaVersion());
    }

    private static TournamentImportDraft editingDraft(long id) {
        TournamentImportDraft draft = new TournamentImportDraft();
        draft.setId(id);
        draft.setUserId("user-1");
        draft.setStatus(TournamentImportDraft.STATUS_EDITING);
        draft.setSchemaVersion(1);
        draft.setDraftJson("{}");
        return draft;
    }
}
