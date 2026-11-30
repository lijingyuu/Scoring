package com.scoring.backend.service.tournamentimport.job;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scoring.backend.domain.dto.CreateTournamentReq;
import com.scoring.backend.domain.entity.TournamentImportDraft;
import com.scoring.backend.domain.vo.TournamentImportDraftDetailVO;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportMappingFailureMapper;
import com.scoring.backend.service.TournamentService;
import com.scoring.backend.service.tournamentimport.DraftConverter;
import com.scoring.backend.service.tournamentimport.ValidationBlockedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 草稿服务的契约用例：旧 raw Draft 保存完全兼容、人工字段信封改写生效草稿并落元数据、
 * 保存与提交的 EDITING 竞态互斥、详情单独回显 manualFields、提交阶段真正使用人工元数据。
 * 纯 Mockito（不触网、不起 Spring）。
 */
class ImportDraftServiceManualFieldsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 羽毛球团体（形态 B）最小可提交草稿：teamMatchTemplate 缺省 1 苏迪曼，姓名带出处、
     * 队长 evidence=[] 借姓名出处。firstMemberWrapper 传 AI 原形态或人工形态。
     */
    private static final String DRAFT_TEMPLATE = """
            {"schemaVersion":1,
             "sportType":{"value":0,"confidence":"high","evidence":[{"source":"row","ref":20,"quote":"甲队"}]},
             "participantType":{"value":1,"confidence":"high","evidence":[{"source":"row","ref":20,"quote":"甲队"}]},
             "tournament":{"name":{"value":"新生杯团体赛","confidence":"high",
                   "evidence":[{"source":"row","ref":20,"quote":"新生杯团体赛"}]},
                 "location":{"value":"体育馆","confidence":"high",
                   "evidence":[{"source":"row","ref":20,"quote":"体育馆"}]}},
             "meta":{"docType":"EXCEL","fileName":"秩序册.xlsx","fileHash":"h","pageCount":0},
             "teams":[
               {"name":{"value":"甲队","confidence":"high","evidence":[{"source":"row","ref":20,"quote":"甲队"}]},
                "seed":{"value":null,"confidence":null,"evidence":[]},
                "members":[%s,
                  {"name":{"value":"李四","confidence":"high","evidence":[{"source":"row","ref":21,"quote":"李四"}]},
                   "jerseyNumber":{"value":null,"confidence":null,"evidence":[]},
                   "captain":{"value":false,"confidence":"high","evidence":[]},
                   "libero":{"value":null,"confidence":null,"evidence":[]}}]},
               {"name":{"value":"乙队","confidence":"high","evidence":[{"source":"row","ref":22,"quote":"乙队"}]},
                "seed":{"value":null,"confidence":null,"evidence":[]},
                "members":[
                  {"name":{"value":"王五","confidence":"high","evidence":[{"source":"row","ref":23,"quote":"王五"}]},
                   "jerseyNumber":{"value":null,"confidence":null,"evidence":[]},
                   "captain":{"value":true,"confidence":"high","evidence":[]},
                   "libero":{"value":null,"confidence":null,"evidence":[]}},
                  {"name":{"value":"赵六","confidence":"high","evidence":[{"source":"row","ref":24,"quote":"赵六"}]},
                   "jerseyNumber":{"value":null,"confidence":null,"evidence":[]},
                   "captain":{"value":false,"confidence":"high","evidence":[]},
                   "libero":{"value":null,"confidence":null,"evidence":[]}}]}],
             "ruleMapping":{"status":"OK","evidence":[{"source":"row","ref":25,"quote":"三局两胜"}],
               "tournamentType":{"value":0,"confidence":"high"},
               "knockoutSlots":{"value":null,"confidence":null},
               "knockoutRounds":{"value":1,"confidence":"high"},
               "qualifiersPerGroup":{"value":null,"confidence":null},
               "roundRobinRounds":{"value":null,"confidence":null},
               "rankingPriorities":{"value":null,"confidence":null},
               "thirdPlaceEnabled":{"value":null,"confidence":null},
               "drawMode":{"value":"auto","confidence":"high"},
               "groups":{"value":null,"confidence":null},
               "rule":{"bestOf":3,"gamesToWin":2,"pointsToWin":21},
               "roundRules":[]}}
            """;

    private static final String AI_FIRST_MEMBER = """
            {"name":{"value":"张三","confidence":"high","evidence":[{"source":"row","ref":20,"quote":"张三 队长"}]},
             "jerseyNumber":{"value":null,"confidence":null,"evidence":[]},
             "captain":{"value":true,"confidence":"high","evidence":[]},
             "libero":{"value":null,"confidence":null,"evidence":[]}}""";

    /** 人工改写后的姓名（evidence 已被服务端清空），队长等兄弟字段仍 evidence=[] 借姓名出处 */
    private static final String MANUAL_FIRST_MEMBER = """
            {"name":{"value":"张三丰","confidence":"high","evidence":[]},
             "jerseyNumber":{"value":null,"confidence":null,"evidence":[]},
             "captain":{"value":true,"confidence":"high","evidence":[]},
             "libero":{"value":null,"confidence":null,"evidence":[]}}""";

    /** 前端试图给人工姓名留一条"出处"（草稿侧夹带 evidence），服务端必须抹掉 */
    private static final String MANUAL_FIRST_MEMBER_WITH_FAKE_EVIDENCE = """
            {"name":{"value":"张三丰","confidence":"high",
              "evidence":[{"source":"page","ref":99,"quote":"前端伪造的出处"}]},
             "jerseyNumber":{"value":null,"confidence":null,"evidence":[]},
             "captain":{"value":true,"confidence":"high","evidence":[]},
             "libero":{"value":null,"confidence":null,"evidence":[]}}""";

    private TournamentImportDraftMapper draftMapper;
    private TournamentImportMappingFailureMapper failureMapper;
    private TournamentService tournamentService;
    private ImportDraftService service;

    @BeforeEach
    void setUp() {
        draftMapper = mock(TournamentImportDraftMapper.class);
        failureMapper = mock(TournamentImportMappingFailureMapper.class);
        tournamentService = mock(TournamentService.class);
        service = new ImportDraftService(draftMapper, failureMapper, tournamentService, MAPPER);
    }

    private static String draftJson(String firstMember) {
        return DRAFT_TEMPLATE.formatted(firstMember);
    }

    private static TournamentImportDraft row(long id, String draftJson, String manualFieldsJson) {
        TournamentImportDraft row = new TournamentImportDraft();
        row.setId(id);
        row.setJobId(1L);
        row.setUserId("user-1");
        row.setSchemaVersion(1);
        row.setStatus(TournamentImportDraft.STATUS_EDITING);
        row.setDraftJson(draftJson);
        row.setManualFieldsJson(manualFieldsJson);
        row.setExpiresAt(LocalDateTime.now().plusDays(7));
        row.setUpdatedAt(LocalDateTime.now());
        return row;
    }

    private void stubEditable(TournamentImportDraft draft) {
        when(draftMapper.selectById(draft.getId())).thenReturn(draft);
        when(draftMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(draft));
        when(draftMapper.update(any(TournamentImportDraft.class), any(QueryWrapper.class))).thenReturn(1);
    }

    private ArgumentCaptor<TournamentImportDraft> captureSavedUpdate() {
        ArgumentCaptor<TournamentImportDraft> captor = ArgumentCaptor.forClass(TournamentImportDraft.class);
        verify(draftMapper).update(captor.capture(), any(QueryWrapper.class));
        return captor;
    }

    // ---------- 旧契约兼容 ----------

    /** raw Draft 请求体照旧整份覆盖 draft_json，且不碰 manual_fields_json 列 */
    @Test
    void legacyRawBodyStillSavesAndLeavesManualColumnUntouched() throws Exception {
        TournamentImportDraft draft = row(1L, draftJson(AI_FIRST_MEMBER), null);
        stubEditable(draft);
        JsonNode body = MAPPER.readTree(draftJson(AI_FIRST_MEMBER));

        service.saveDraft("user-1", 1L, body);

        TournamentImportDraft patch = captureSavedUpdate().getValue();
        assertEquals(body.toString(), patch.getDraftJson(), "raw 形态不得改写调用方内容");
        assertNull(patch.getManualFieldsJson(), "未声明人工字段时不得回写该列");
    }

    /** 已登记人工字段后，raw 请求体绕开 manualFields 改值 ⇒ 拒绝，避免人工值被静默改掉 */
    @Test
    void legacyRawBodyCannotSilentlyChangeManualValue() throws Exception {
        TournamentImportDraft draft = row(2L, draftJson(MANUAL_FIRST_MEMBER),
                "{\"teams[0].members[0].name\":{\"value\":\"张三丰\",\"original\":{\"value\":\"张三\","
                        + "\"confidence\":\"high\",\"evidence\":[{\"source\":\"row\",\"ref\":20,\"quote\":\"张三 队长\"}]}}}");
        stubEditable(draft);
        JsonNode tampered = MAPPER.readTree(draftJson(MANUAL_FIRST_MEMBER));
        ((ObjectNode) tampered.path("teams").get(0).path("members").get(0).path("name"))
                .put("value", "偷偷改名");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> service.saveDraft("user-1", 2L, tampered));
        assertTrue(e.getMessage().contains("不一致"), e.getMessage());
        verify(draftMapper, never()).update(any(TournamentImportDraft.class), any(QueryWrapper.class));
    }

    // ---------- 人工字段信封保存 ----------

    /** 信封保存：生效草稿里人工姓名被改写成规范 wrapper（丢弃伪造 evidence），元数据落列并留首次快照 */
    @Test
    void envelopeSaveNormalizesDraftAndPersistsManualMetadata() throws Exception {
        TournamentImportDraft draft = row(3L, draftJson(AI_FIRST_MEMBER), null);
        stubEditable(draft);
        JsonNode body = MAPPER.readTree("""
                {"draft": %s,
                 "manualFields": {"teams[0].members[0].name": {"value": "张三丰"}}}
                """.formatted(draftJson(MANUAL_FIRST_MEMBER_WITH_FAKE_EVIDENCE)));

        service.saveDraft("user-1", 3L, body);

        TournamentImportDraft patch = captureSavedUpdate().getValue();
        JsonNode saved = MAPPER.readTree(patch.getDraftJson());
        JsonNode name = saved.path("teams").get(0).path("members").get(0).path("name");
        assertEquals("张三丰", name.path("value").asText());
        assertEquals("high", name.path("confidence").asText());
        assertTrue(name.path("evidence").isEmpty(), "客户端提交的 evidence 必须丢弃：" + name);

        JsonNode manual = MAPPER.readTree(patch.getManualFieldsJson());
        JsonNode entry = manual.path("teams[0].members[0].name");
        assertEquals("张三丰", entry.path("value").asText());
        assertEquals("张三", entry.path("original").path("value").asText(),
                "original 取服务端上次草稿，而非前端提交的值");
        assertEquals("张三 队长", entry.path("original").path("evidence").get(0).path("quote").asText());
    }

    /** 越权路径、类型不符、值不一致、未知信封键一律 400 且不落库 */
    @Test
    void envelopeRejectsIllegalDeclarationsWithoutPersisting() throws Exception {
        assertRejected(4L, """
                {"draft": %s, "manualFields": {"divisions[0].name": {"value": "男单"}}}"""
                .formatted(draftJson(AI_FIRST_MEMBER)), "白名单");
        assertRejected(40L, """
                {"draft": %s, "manualFields": {"teams[0].members[0].name": {"value": "张三",
                   "confidence": "high"}}}"""
                .formatted(draftJson(AI_FIRST_MEMBER)), "未知键");
        assertRejected(5L, """
                {"draft": %s, "manualFields": {"teams[0].members[0].jerseyNumber": {"value": "7"}}}"""
                .formatted(draftJson(AI_FIRST_MEMBER)), "必须是");
        assertRejected(6L, """
                {"draft": %s, "manualFields": {"tournament.name": {"value": "另一个赛事名"}}}"""
                .formatted(draftJson(AI_FIRST_MEMBER)), "不一致");
        assertRejected(7L, """
                {"draft": %s, "manualFields": {}, "extra": 1}"""
                .formatted(draftJson(AI_FIRST_MEMBER)), "未知字段");
    }

    private void assertRejected(long id, String bodyJson, String expectedInMessage) throws Exception {
        TournamentImportDraft draft = row(id, draftJson(AI_FIRST_MEMBER), null);
        stubEditable(draft);
        JsonNode body = MAPPER.readTree(bodyJson);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> service.saveDraft("user-1", id, body));
        assertTrue(e.getMessage().contains(expectedInMessage), expectedInMessage + " => " + e.getMessage());
        verify(draftMapper, never()).update(any(TournamentImportDraft.class), any(QueryWrapper.class));
    }

    /** 声明集合即最终集合：本次未列出的路径不再算人工（前端删/移后同步路径的机制） */
    @Test
    void omittedPathsStopBeingManual() throws Exception {
        TournamentImportDraft draft = row(8L, draftJson(MANUAL_FIRST_MEMBER),
                "{\"tournament.location\":{\"value\":\"体育馆\",\"original\":null}}");
        stubEditable(draft);

        service.saveDraft("user-1", 8L, MAPPER.readTree("""
                {"draft": %s, "manualFields": {}}"""
                .formatted(draftJson(MANUAL_FIRST_MEMBER))));

        TournamentImportDraft patch = captureSavedUpdate().getValue();
        assertEquals("{}", patch.getManualFieldsJson());
    }

    // ---------- 保存与提交的竞态 ----------

    /** 状态已非 EDITING（提交在途/已提交）⇒ 保存拒绝，不写库 */
    @Test
    void saveRejectedWhenDraftNoLongerEditing() throws Exception {
        TournamentImportDraft submitting = row(9L, draftJson(AI_FIRST_MEMBER), null);
        submitting.setStatus(TournamentImportDraft.STATUS_SUBMITTING);
        stubEditable(submitting);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> service.saveDraft("user-1", 9L, MAPPER.readTree(draftJson(AI_FIRST_MEMBER))));
        assertTrue(e.getMessage().contains("不可编辑"), e.getMessage());
        verify(draftMapper, never()).update(any(TournamentImportDraft.class), any(QueryWrapper.class));
    }

    /** 条件更新影响行≠1（提交 CAS 抢先）⇒ 保存按冲突拒绝 */
    @Test
    void saveRejectedWhenConditionalUpdateLosesRace() throws Exception {
        TournamentImportDraft draft = row(10L, draftJson(AI_FIRST_MEMBER), null);
        stubEditable(draft);
        when(draftMapper.update(any(TournamentImportDraft.class), any(QueryWrapper.class))).thenReturn(0);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> service.saveDraft("user-1", 10L, MAPPER.readTree("""
                        {"draft": %s, "manualFields": {"tournament.name": {"value": "新生杯团体赛"}}}"""
                        .formatted(draftJson(AI_FIRST_MEMBER)))));
        assertTrue(e.getMessage().contains("正在提交或已提交"), e.getMessage());
    }

    /** 保存只按 status=EDITING 条件更新（原子限定），不是无条件 updateById */
    @Test
    void saveNeverUsesUnconditionalUpdateById() throws Exception {
        TournamentImportDraft draft = row(11L, draftJson(AI_FIRST_MEMBER), null);
        stubEditable(draft);

        service.saveDraft("user-1", 11L, MAPPER.readTree(draftJson(AI_FIRST_MEMBER)));

        verify(draftMapper, never()).updateById(any(TournamentImportDraft.class));
        ArgumentCaptor<QueryWrapper<TournamentImportDraft>> wrapper = ArgumentCaptor.forClass(QueryWrapper.class);
        verify(draftMapper).update(any(TournamentImportDraft.class), wrapper.capture());
        String sql = wrapper.getValue().getSqlSegment();
        assertTrue(sql.contains("status"), "更新必须带状态条件：" + sql);
        assertTrue(sql.contains("user_id"), "更新必须限定归属用户：" + sql);
    }

    // ---------- 详情回显 ----------

    /** 无人工字段时详情返回 {}，有则单独返回 map（与 draft 平级） */
    @Test
    void detailExposesManualFieldsMapWithEmptyDefault() throws Exception {
        TournamentImportDraft plain = row(12L, draftJson(AI_FIRST_MEMBER), null);
        when(draftMapper.selectById(12L)).thenReturn(plain);
        when(failureMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of());
        assertEquals("{}", MAPPER.writeValueAsString(service.getDraft("user-1", 12L).getManualFields()));

        TournamentImportDraft withManual = row(13L, draftJson(MANUAL_FIRST_MEMBER),
                "{\"teams[0].members[0].name\":{\"value\":\"张三丰\",\"original\":{\"value\":\"张三\","
                        + "\"confidence\":\"high\",\"evidence\":[]}}}");
        when(draftMapper.selectById(13L)).thenReturn(withManual);
        TournamentImportDraftDetailVO vo = service.getDraft("user-1", 13L);
        assertEquals("张三丰", vo.getManualFields().get("teams[0].members[0].name").path("value").asText());
        assertEquals("张三", vo.getManualFields().get("teams[0].members[0].name").path("original")
                .path("value").asText());
    }

    /** 清单标题：赛事名优先、缺文件名回退、都没有则 null；名册字段不参与 */
    @Test
    void displayNameFallsBackToFileNaneThenNull() throws Exception {
        TournamentImportDraft named = row(14L, draftJson(AI_FIRST_MEMBER), null);
        when(draftMapper.selectById(14L)).thenReturn(named);
        when(failureMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of());
        assertEquals("新生杯团体赛", service.getDraft("user-1", 14L).getDisplayName());

        TournamentImportDraft noTournamentName = row(15L,
                draftJson(AI_FIRST_MEMBER).replace("\"value\":\"新生杯团体赛\"", "\"value\":null"), null);
        when(draftMapper.selectById(15L)).thenReturn(noTournamentName);
        assertEquals("秩序册.xlsx", service.getDraft("user-1", 15L).getDisplayName(), "赛事名空则回退上传文件名");

        TournamentImportDraft empty = row(16L, "{\"schemaVersion\":1}", null);
        when(draftMapper.selectById(16L)).thenReturn(empty);
        assertNull(service.getDraft("user-1", 16L).getDisplayName());

        TournamentImportDraft corrupt = row(17L, "{不是 JSON", null);
        when(draftMapper.selectById(17L)).thenReturn(corrupt);
        assertThrows(IllegalStateException.class, () -> service.getDraft("user-1", 17L));
    }

    // ---------- 提交真正使用人工元数据 ----------

    /** 人工姓名 + evidence=[] 的兄弟字段：带元数据可提交并建赛；没有元数据必须被配对规则阻断 */
    @Test
    void submitUsesManualMetadataAndCarriesManualRoster() throws Exception {
        String manualFieldsJson = "{\"teams[0].members[0].name\":{\"value\":\"张三丰\","
                + "\"original\":{\"value\":\"张三\",\"confidence\":\"high\","
                + "\"evidence\":[{\"source\":\"row\",\"ref\":20,\"quote\":\"张三 队长\"}]}}}";
        TournamentImportDraft draft = row(18L, draftJson(MANUAL_FIRST_MEMBER), manualFieldsJson);
        stubEditable(draft);
        when(tournamentService.createTournament(any(), any())).thenReturn("tour-9");

        var data = service.submit("user-1", 18L, new DraftConverter.SubmitOptions());
        assertEquals("SUBMITTED", data.get("status"));

        ArgumentCaptor<CreateTournamentReq> captor = ArgumentCaptor.forClass(CreateTournamentReq.class);
        verify(tournamentService).createTournament(org.mockito.ArgumentMatchers.eq("user-1"), captor.capture());
        List<CreateTournamentReq.TeamEntry> teams = captor.getValue().getTeams();
        assertEquals("张三丰", teams.get(0).getMembers().get(0).getName(), "提交应使用人工录入的名单");
        assertEquals("李四", teams.get(0).getMembers().get(1).getName());

        // 终态回写只动状态列，绝不把 draft_json / manual_fields_json 覆回旧值
        ArgumentCaptor<TournamentImportDraft> patches = ArgumentCaptor.forClass(TournamentImportDraft.class);
        verify(draftMapper, org.mockito.Mockito.atLeastOnce())
                .update(patches.capture(), any(QueryWrapper.class));
        TournamentImportDraft finalize = patches.getAllValues().get(patches.getAllValues().size() - 1);
        assertNull(finalize.getDraftJson(), "终态不得回写草稿内容");
        assertNull(finalize.getManualFieldsJson(), "终态不得回写人工字段元数据");
        assertEquals(TournamentImportDraft.STATUS_SUBMITTED, finalize.getStatus());
    }

    /** 同一份草稿若没有人工登记（出处丢了），提交仍会被 confidence-pairing 阻断 */
    @Test
    void submitStillBlockedWithoutManualMetadata() throws Exception {
        TournamentImportDraft draft = row(19L, draftJson(MANUAL_FIRST_MEMBER), null);
        stubEditable(draft);

        assertThrows(ValidationBlockedException.class,
                () -> service.submit("user-1", 19L, new DraftConverter.SubmitOptions()));
        verify(tournamentService, never()).createTournament(any(), any());
    }

    /** 提交入口的 draft_json 以 CAS 之后的锁定读为准：并发保存在抢占前落地时，提交的是新内容 */
    @Test
    void submitReadsDraftContentAfterClaiming() throws Exception {
        TournamentImportDraft stale = row(20L, draftJson(AI_FIRST_MEMBER), null);
        TournamentImportDraft fresh = row(20L, draftJson(AI_FIRST_MEMBER)
                .replace("新生杯团体赛", "已保存的赛事名"), null);
        when(draftMapper.selectById(20L)).thenReturn(stale);
        when(draftMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(fresh));
        when(draftMapper.update(any(TournamentImportDraft.class), any(QueryWrapper.class))).thenReturn(1);
        when(tournamentService.createTournament(any(), any())).thenReturn("tour-10");

        service.submit("user-1", 20L, new DraftConverter.SubmitOptions());

        ArgumentCaptor<CreateTournamentReq> captor = ArgumentCaptor.forClass(CreateTournamentReq.class);
        verify(tournamentService).createTournament(any(), captor.capture());
        assertEquals("已保存的赛事名", captor.getValue().getName(), "提交必须用抢占后锁定读到的最新草稿");
    }
}
