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
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportJobMapper;
import com.scoring.backend.mapper.TournamentImportMappingFailureMapper;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.service.AuthService;
import com.scoring.backend.service.TournamentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDateTime;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 人工录入契约的 H2 集成测试：旧 raw Draft PUT 兼容、review envelope 落库与详情回显、
 * 越权路径/值不一致/类型不符 400、删行后复用下标再编辑的回归、提交使用人工名单、提交后禁止再保存。
 */
@SpringBootTest(classes = ScoringBackendApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:tournament_import_manual;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret",
        "llm.providers.glm.api-key=test-glm-key",
        "llm.providers.deepseek.api-key=test-ds-key"
})
class TournamentImportManualFieldsIntegrationTest {

    private static final String AUTH = "Bearer test-token";

    /** 形态 A 最小可提交草稿：一组别 3 人，姓名带出处、seed 借姓名出处 */
    private static final String DRAFT_JSON = """
            {"schemaVersion":1,
             "sportType":{"value":0,"confidence":"high","evidence":[{"source":"sheet","ref":"名册","quote":"羽毛球"}]},
             "participantType":{"value":0,"confidence":"high","evidence":[{"source":"sheet","ref":"名册","quote":"男子单打"}]},
             "tournament":{"name":{"value":"测试赛事","confidence":"high",
                   "evidence":[{"source":"sheet","ref":"名册","quote":"测试赛事"}]},
                 "location":{"value":null,"confidence":null,"evidence":[]}},
             "meta":{"docType":"EXCEL","fileName":"秩序册.xlsx","fileHash":"h","pageCount":0},
             "divisions":[{"name":{"value":"研究生男子组","confidence":"high",
                       "evidence":[{"source":"sheet","ref":"名册","quote":"研究生男子组"}]},
                 "playerCount":{"value":1,"confidence":"high",
                   "evidence":[{"source":"sheet","ref":"名册","quote":"男子单打"}]},
                 "players":[
                   {"name":{"value":"甲一","confidence":"high",
                     "evidence":[{"source":"sheet","ref":"名册","quote":"甲一"}]},
                    "seed":{"value":1,"confidence":"high","evidence":[]}},
                   {"name":{"value":"甲二","confidence":"high",
                     "evidence":[{"source":"sheet","ref":"名册","quote":"甲二"}]},
                    "seed":{"value":null,"confidence":null,"evidence":[]}},
                   {"name":{"value":"甲三","confidence":"low",
                     "evidence":[{"source":"sheet","ref":"名册","quote":"甲三"}]},
                    "seed":{"value":null,"confidence":null,"evidence":[]}}],
                 "ruleMapping":{"status":"OK","evidence":[{"source":"sheet","ref":"名册","quote":"单淘汰"}],
                   "tournamentType":{"value":0,"confidence":"high"},
                   "knockoutSlots":{"value":null,"confidence":null},
                   "knockoutRounds":{"value":2,"confidence":"high"},
                   "qualifiersPerGroup":{"value":null,"confidence":null},
                   "roundRobinRounds":{"value":null,"confidence":null},
                   "rankingPriorities":{"value":null,"confidence":null},
                   "thirdPlaceEnabled":{"value":null,"confidence":null},
                   "drawMode":{"value":"auto","confidence":"high"},
                   "groups":{"value":null,"confidence":null},
                   "rule":{"bestOf":3,"gamesToWin":2,"pointsToWin":21},
                   "roundRules":[]}}]}
            """;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private TournamentImportDraftMapper draftMapper;
    @Autowired
    private TournamentImportJobMapper jobMapper;
    @Autowired
    private TournamentImportMappingFailureMapper failureMapper;
    @Autowired
    private UserMapper userMapper;

    @MockBean
    private AuthService authService;
    @MockBean
    private TournamentService tournamentService;
    @MockBean
    private ExtractionRunner extractionRunner;

    @BeforeEach
    void setUp() {
        when(authService.verifyToken(anyString())).thenReturn("user-1");
        when(tournamentService.createTournament(anyString(), any())).thenReturn("tour-manual-1");
        AiImportTestUsers.enabled(userMapper, "user-1");
        failureMapper.delete(new QueryWrapper<>());
        draftMapper.delete(new QueryWrapper<>());
        jobMapper.delete(new QueryWrapper<>());
    }

    private long insertDraft(String draftJson, String manualFieldsJson) {
        TournamentImportDraft row = new TournamentImportDraft();
        row.setJobId(1L);
        row.setUserId("user-1");
        row.setSchemaVersion(1);
        row.setStatus(TournamentImportDraft.STATUS_EDITING);
        row.setDraftJson(draftJson);
        row.setManualFieldsJson(manualFieldsJson);
        row.setExpiresAt(LocalDateTime.now().plusDays(7));
        draftMapper.insert(row);

        TournamentImportJob job = new TournamentImportJob();
        job.setUserId("user-1");
        job.setStatus(TournamentImportJob.STATUS_COMPLETED);
        job.setDocType("XLSX");
        jobMapper.insert(job);
        return row.getId();
    }

    private JsonNode detail(long draftId) throws Exception {
        String body = mockMvc.perform(get("/api/v1/tournament-import/drafts/" + draftId)
                        .header("Authorization", AUTH))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readTree(body).path("data");
    }

    /** 便于定位：提交失败时把响应体带进断言消息 */
    private void submitOk(long draftId) throws Exception {
        String body = mockMvc.perform(post("/api/v1/tournament-import/drafts/" + draftId + "/submit")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = objectMapper.readTree(body);
        assertEquals(0, json.path("code").asInt(), "提交应成功：" + body);
    }

    private ResultActions putDraft(long draftId, JsonNode body) throws Exception {
        return mockMvc.perform(put("/api/v1/tournament-import/drafts/" + draftId)
                .header("Authorization", AUTH)
                .characterEncoding("UTF-8")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(body)));
    }

    private ObjectNode envelope(String manualFieldsJson) throws Exception {
        return envelope(manualFieldsJson, DRAFT_JSON);
    }

    private ObjectNode envelope(String manualFieldsJson, String draftJson) throws Exception {
        ObjectNode body = objectMapper.createObjectNode();
        body.set("draft", objectMapper.readTree(draftJson));
        body.set("manualFields", objectMapper.readTree(manualFieldsJson));
        return body;
    }

    /** 旧调用（整份 raw Draft）零改动：200、draft_json 覆盖、manualFields 仍是 {} */
    @Test
    void legacyRawPutStillSavesAndDetailDefaultsManualFieldsToEmptyObject() throws Exception {
        long draftId = insertDraft(DRAFT_JSON, null);
        assertEquals("{}", detail(draftId).path("manualFields").toString(), "详情须单独回显 manualFields，缺省 {}");

        ObjectNode edited = (ObjectNode) objectMapper.readTree(DRAFT_JSON);
        ((ObjectNode) edited.path("tournament").path("name")).put("value", "旧契约赛事名");
        putDraft(draftId, edited).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));

        JsonNode after = detail(draftId);
        assertEquals("旧契约赛事名", after.path("draft").path("tournament").path("name").path("value").asText());
        assertEquals("{}", after.path("manualFields").toString());
        assertEquals("旧契约赛事名", after.path("displayName").asText(), "清单标题取赛事名");
    }

    /** envelope：人工姓名改写成规范 wrapper 并丢弃 evidence，元数据单独回显且留首次快照 */
    @Test
    void envelopePutNormalizesDraftPersistsMetadataAndSubmits() throws Exception {
        long draftId = insertDraft(DRAFT_JSON, null);
        ObjectNode draft = (ObjectNode) objectMapper.readTree(DRAFT_JSON);
        ObjectNode name = (ObjectNode) draft.path("divisions").get(0).path("players").get(0).path("name");
        name.put("value", "甲一改");
        name.putArray("evidence").addObject()
                .put("source", "sheet").put("ref", "名册").put("quote", "前端伪造的出处");
        ObjectNode body = objectMapper.createObjectNode();
        body.set("draft", draft);
        body.set("manualFields", objectMapper.readTree(
                "{\"divisions[0].players[0].name\":{\"value\":\"甲一改\"}}"));
        putDraft(draftId, body).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));

        JsonNode after = detail(draftId);
        JsonNode savedName = after.path("draft").path("divisions").get(0).path("players").get(0).path("name");
        assertEquals("甲一改", savedName.path("value").asText());
        assertEquals("high", savedName.path("confidence").asText());
        assertEquals("[]", savedName.path("evidence").toString(), "人工字段不得带原文证据：" + savedName);

        JsonNode entry = after.path("manualFields").path("divisions[0].players[0].name");
        assertEquals("甲一改", entry.path("value").asText());
        assertEquals("甲一", entry.path("original").path("value").asText(), "留档为首次编辑前的整份 wrapper");
        assertEquals("甲一", entry.path("original").path("evidence").get(0).path("quote").asText());

        // 未改动的 seed 仍靠姓名编辑前的出处配对，提交不该被阻断
        submitOk(draftId);
        assertEquals("SUBMITTED", detail(draftId).path("status").asText());

        ArgumentCaptor<CreateTournamentReq> captor = ArgumentCaptor.forClass(CreateTournamentReq.class);
        verify(tournamentService).createTournament(eq("user-1"), captor.capture());
        CreateTournamentReq.DivisionSpec division = captor.getValue().getDivisions().get(0);
        assertEquals("甲一改", division.getPlayers().get(0).getName(), "提交应使用人工录入名单");
        assertEquals(3, division.getPlayers().size());
    }

    /** 越权路径 / 值不一致 / 条目夹带 evidence 一律 400，且草稿与元数据都不变 */
    @Test
    void rejectsOutOfWhitelistValueMismatchAndExtraEntryKey() throws Exception {
        long draftId = insertDraft(DRAFT_JSON, null);

        putDraft(draftId, envelope("{\"divisions[0].name\":{\"value\":\"改组别名\"}}"))
                .andExpect(status().isBadRequest());
        putDraft(draftId, envelope("{\"divisions[0].players[0].seed\":{\"value\":99}}"))
                .andExpect(status().isBadRequest());
        putDraft(draftId, envelope("{\"divisions[0].players[0].name\":{\"value\":\"甲一\",\"evidence\":[]}}"))
                .andExpect(status().isBadRequest());
        putDraft(draftId, envelopeWithDraftValue("甲一被改", "{\"divisions[0].players[0].name\":{\"value\":\"别的值\"}}"))
                .andExpect(status().isBadRequest());

        JsonNode after = detail(draftId);
        assertEquals("甲一", after.path("draft").path("divisions").get(0).path("players").get(0)
                .path("name").path("value").asText(), "被拒绝的保存不得改动草稿");
        assertEquals("{}", after.path("manualFields").toString());
    }

    private ObjectNode envelopeWithDraftValue(String draftNameValue, String manualFieldsJson) throws Exception {
        ObjectNode draft = (ObjectNode) objectMapper.readTree(DRAFT_JSON);
        ((ObjectNode) draft.path("divisions").get(0).path("players").get(0).path("name"))
                .put("value", draftNameValue);
        ObjectNode body = objectMapper.createObjectNode();
        body.set("draft", draft);
        body.set("manualFields", objectMapper.readTree(manualFieldsJson));
        return body;
    }

    /**
     * 回归（删第一人 + 跨队/跨行移动后刷新再改）：先人工改第 1 人，再删掉他让第 2 人复用 players[0]，
     * 重登记必须换成第 2 人自己的快照；提交名单里不再出现被删的人。
     */
    @Test
    void deleteFirstPlayerThenEditReindexedRowKeepsOwnOriginal() throws Exception {
        long draftId = insertDraft(DRAFT_JSON, null);
        ObjectNode firstEdit = (ObjectNode) objectMapper.readTree(DRAFT_JSON);
        ((ObjectNode) firstEdit.path("divisions").get(0).path("players").get(0).path("name"))
                .put("value", "甲一人工");
        ObjectNode body1 = objectMapper.createObjectNode();
        body1.set("draft", firstEdit);
        body1.set("manualFields", objectMapper.readTree(
                "{\"divisions[0].players[0].name\":{\"value\":\"甲一人工\"}}"));
        putDraft(draftId, body1).andExpect(status().isOk());
        assertEquals("甲一", detail(draftId).path("manualFields")
                .path("divisions[0].players[0].name").path("original").path("value").asText());

        JsonNode refreshed = detail(draftId);
        ObjectNode afterDelete = (ObjectNode) refreshed.path("draft").deepCopy();
        ((ArrayNode) afterDelete.path("divisions").get(0).path("players")).remove(0);
        ((ObjectNode) afterDelete.path("divisions").get(0).path("players").get(0).path("name"))
                .put("value", "甲二人工");
        ObjectNode body2 = objectMapper.createObjectNode();
        body2.set("draft", afterDelete);
        body2.set("manualFields", objectMapper.readTree("""
                {"divisions[0].players[0].name":{"value":"甲二人工","original":{"value":"甲二","confidence":"high",
                  "evidence":[{"source":"sheet","ref":"名册","quote":"甲二"}]}}}"""));
        putDraft(draftId, body2).andExpect(status().isOk());

        JsonNode entry = detail(draftId).path("manualFields").path("divisions[0].players[0].name");
        assertEquals("甲二人工", entry.path("value").asText());
        assertEquals("甲二", entry.path("original").path("value").asText(),
                "复用下标必须换上本行快照，不能沿用被删的甲一");

        submitOk(draftId);
        ArgumentCaptor<CreateTournamentReq> captor = ArgumentCaptor.forClass(CreateTournamentReq.class);
        verify(tournamentService).createTournament(eq("user-1"), captor.capture());
        var players = captor.getValue().getDivisions().get(0).getPlayers();
        assertEquals(2, players.size());
        assertEquals("甲二人工", players.get(0).getName());
        assertTrue(players.stream().noneMatch(p -> "甲一人工".equals(p.getName())),
                "被删行不应再进入建赛名单");
    }

    /** 凭空写的 original 不予采信（防伪造留档出处） */
    @Test
    void rejectsFabricatedOriginal() throws Exception {
        long draftId = insertDraft(DRAFT_JSON, null);
        ObjectNode draft = (ObjectNode) objectMapper.readTree(DRAFT_JSON);
        ((ObjectNode) draft.path("divisions").get(0).path("players").get(0).path("name"))
                .put("value", "甲一改");
        ObjectNode body = objectMapper.createObjectNode();
        body.set("draft", draft);
        body.set("manualFields", objectMapper.readTree("""
                {"divisions[0].players[0].name":{"value":"甲一改","original":{"value":"甲一","confidence":"high",
                  "evidence":[{"source":"page","ref":77,"quote":"文档里没有的话"}]}}}"""));
        putDraft(draftId, body).andExpect(status().isBadRequest());
        assertEquals("{}", detail(draftId).path("manualFields").toString());
    }

    /**
     * 回归（问题能定位）：校验阻断必须走导入专属 advice 返回 400 并带 data.blockings[*].path
     * 明细，而不是被全局 Exception.class 兜底吞成 500；阻断提交不建赛、事务回滚后草稿仍是
     * EDITING 可继续保存，修好出处后再提交即成功。
     */
    @Test
    void blockedSubmitReturns400WithBlockingPathsAndDraftStaysEditable() throws Exception {
        ObjectNode blocked = (ObjectNode) objectMapper.readTree(DRAFT_JSON);
        ((ObjectNode) blocked.path("divisions").get(0).path("players").get(0).path("name"))
                .putArray("evidence");
        long draftId = insertDraft(blocked.toString(), null);

        String body = mockMvc.perform(post("/api/v1/tournament-import/drafts/" + draftId + "/submit")
                        .header("Authorization", AUTH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("草稿存在阻断项，请修正后再提交"))
                .andExpect(jsonPath("$.data.blockings[0].path").exists())
                .andExpect(jsonPath("$.data.blockings[0].rule").exists())
                .andExpect(jsonPath("$.data.warnings").isArray())
                .andExpect(jsonPath("$.data.confidenceDowngrades").isArray())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        List<String> paths = new ArrayList<>();
        objectMapper.readTree(body).path("data").path("blockings")
                .forEach(issue -> paths.add(issue.path("path").asText()));
        assertTrue(paths.contains("divisions[0].players[0].name"),
                "阻断明细要能定位到字段路径：" + body);
        assertTrue(objectMapper.readTree(body).path("data").path("blockings").get(0)
                .path("message").asText().contains("必须有 evidence"), body);

        verify(tournamentService, never()).createTournament(anyString(), any());
        assertEquals(TournamentImportDraft.STATUS_EDITING, draftMapper.selectById(draftId).getStatus(),
                "提交被阻断后应回滚到 EDITING，复核页可继续修");

        ObjectNode fixed = (ObjectNode) blocked.deepCopy();
        ((ObjectNode) fixed.path("divisions").get(0).path("players").get(0).path("name"))
                .putArray("evidence").addObject()
                .put("source", "sheet").put("ref", "名册").put("quote", "甲一");
        putDraft(draftId, fixed).andExpect(status().isOk());
        submitOk(draftId);
        verify(tournamentService).createTournament(eq("user-1"), any());
    }

    /** 其他异常仍归全局处理器（专属 advice 提前排序不得遮盖既有映射） */
    @Test
    void otherExceptionsStillUseGlobalHandler() throws Exception {
        long draftId = insertDraft(DRAFT_JSON, null);
        mockMvc.perform(get("/api/v1/tournament-import/drafts/999999").header("Authorization", AUTH))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        putDraft(draftId, (ObjectNode) objectMapper.readTree("{\"ruleMapping\":{\"rule\":{\"bestOf\":{\"value\":5}}}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("中间 Schema")));
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(get("/api/v1/tournament-import/drafts/" + draftId).header("Authorization", AUTH))
                .andExpect(status().isForbidden());
    }

    /** 提交后草稿不再可写（保存与提交互斥） */
    @Test
    void saveRejectedAfterSubmit() throws Exception {
        long draftId = insertDraft(DRAFT_JSON, null);
        submitOk(draftId);

        putDraft(draftId, (ObjectNode) objectMapper.readTree(DRAFT_JSON))
                .andExpect(status().isBadRequest());
        assertEquals(TournamentImportDraft.STATUS_SUBMITTED, draftMapper.selectById(draftId).getStatus());
    }

    /** 越权仍是 403（人工字段改动归属判定时不得放宽） */
    @Test
    void otherUserCannotReadOrSave() throws Exception {
        long draftId = insertDraft(DRAFT_JSON, null);
        when(authService.verifyToken(anyString())).thenReturn("user-2");
        mockMvc.perform(get("/api/v1/tournament-import/drafts/" + draftId).header("Authorization", AUTH))
                .andExpect(status().isForbidden());
        putDraft(draftId, envelope("{\"tournament.name\":{\"value\":\"越权改\"}}"))
                .andExpect(status().isForbidden());
        verify(tournamentService, never()).createTournament(eq("user-2"), any());
    }
}
