package com.scoring.backend.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.domain.entity.MatchEvent;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.OpsAuditLog;
import com.scoring.backend.domain.entity.OpsDeleteSnapshot;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.domain.entity.TournamentFavorite;
import com.scoring.backend.domain.entity.TournamentImportDraft;
import com.scoring.backend.domain.entity.TournamentImportJob;
import com.scoring.backend.domain.entity.TournamentRefereeGrant;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.MatchEventMapper;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.OpsAuditLogMapper;
import com.scoring.backend.mapper.OpsDeleteSnapshotMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import com.scoring.backend.mapper.TournamentFavoriteMapper;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportJobMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentRefereeGrantMapper;
import com.scoring.backend.mapper.UserMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 运维后台赛事列表 / 详情 / 归档 / 快照可恢复硬删 / 回收站（B2）集成测试。
 * 夹具为一套最小赛事（tournament + division + player×2 + match_record + match_event +
 * favorite + referee_grant + import_draft），覆盖：预览表序与行数、确认名拒绝、删除落快照、
 * 恢复回插、持锁 409 与 force 清锁、归档审计、回收站清单。
 * 独立 H2 库（ops_delete_test）；快照目录指向 java.io.tmpdir 下随机目录。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:ops_delete_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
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
class OpsTournamentDeleteIntegrationTest {

    private static final Path SNAPSHOT_DIR = Path.of(System.getProperty("java.io.tmpdir"),
            "ops-delete-snap-" + UUID.randomUUID());
    private static final String AUTH = "Authorization";
    private static final String T_ID = "t-del-1";
    private static final String D_ID = "d-del-1";
    private static final String M_ID = "m-del-1";
    private static final String NAME = "删除演练杯";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private TournamentMapper tournamentMapper;
    @Autowired
    private TournamentDivisionMapper divisionMapper;
    @Autowired
    private PlayerMapper playerMapper;
    @Autowired
    private MatchRecordMapper matchRecordMapper;
    @Autowired
    private MatchEventMapper matchEventMapper;
    @Autowired
    private TournamentFavoriteMapper favoriteMapper;
    @Autowired
    private TournamentRefereeGrantMapper refereeGrantMapper;
    @Autowired
    private TournamentImportJobMapper jobMapper;
    @Autowired
    private TournamentImportDraftMapper draftMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private OpsDeleteSnapshotMapper snapshotMapper;
    @Autowired
    private OpsAuditLogMapper auditLogMapper;

    @DynamicPropertySource
    static void snapshotProps(DynamicPropertyRegistry registry) {
        registry.add("app.ops.snapshot-directory", () -> SNAPSHOT_DIR.toString());
    }

    @BeforeEach
    void cleanTables() {
        snapshotMapper.delete(null);
        auditLogMapper.delete(null);
        draftMapper.delete(null);
        jobMapper.delete(null);
        favoriteMapper.delete(null);
        refereeGrantMapper.delete(null);
        matchEventMapper.delete(null);
        matchRecordMapper.delete(null);
        playerMapper.delete(null);
        divisionMapper.delete(null);
        tournamentMapper.delete(null);
        userMapper.delete(null);
        cleanSnapshotDirectory();
    }

    private static void cleanSnapshotDirectory() {
        if (Files.exists(SNAPSHOT_DIR)) {
            try (var walk = Files.walk(SNAPSHOT_DIR)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                        // tmpdir 下清理失败不阻断测试
                    }
                });
            } catch (IOException ignored) {
                // 同上
            }
        }
        try {
            Files.createDirectories(SNAPSHOT_DIR);
        } catch (IOException e) {
            throw new IllegalStateException("无法创建快照目录: " + SNAPSHOT_DIR, e);
        }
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

    private void insertFixture() {
        User creator = new User();
        creator.setId("1001");
        creator.setOpenid("openid-creator");
        creator.setNickname("Alice");
        creator.setProfileCompleted(true);
        userMapper.insert(creator);
        User fan = new User();
        fan.setId("1002");
        fan.setOpenid("openid-fan");
        fan.setNickname("Bob");
        fan.setProfileCompleted(true);
        userMapper.insert(fan);

        Tournament tournament = new Tournament();
        tournament.setId(T_ID);
        tournament.setName(NAME);
        tournament.setLocation("体育馆");
        tournament.setStatus(2);
        tournament.setCreatorUserId("1001");
        tournament.setFavoriteCount(1);
        tournament.setArchived(false);
        tournamentMapper.insert(tournament);

        TournamentDivision division = new TournamentDivision();
        division.setId(D_ID);
        division.setTournamentId(T_ID);
        division.setName("甲组");
        division.setSortOrder(1);
        division.setStatus(0);
        divisionMapper.insert(division);

        Player p1 = new Player();
        p1.setId("p-1");
        p1.setTournamentId(T_ID);
        p1.setDivisionId(D_ID);
        p1.setName("选手一");
        playerMapper.insert(p1);
        Player p2 = new Player();
        p2.setId("p-2");
        p2.setTournamentId(T_ID);
        p2.setDivisionId(D_ID);
        p2.setName("选手二");
        playerMapper.insert(p2);

        MatchRecord match = new MatchRecord();
        match.setId(M_ID);
        match.setTournamentId(T_ID);
        match.setDivisionId(D_ID);
        match.setRoundNum(1);
        match.setMatchIndex(1);
        match.setStatus(0);
        match.setLeftPlayerId("p-1");
        match.setRightPlayerId("p-2");
        matchRecordMapper.insert(match);

        MatchEvent event = new MatchEvent();
        event.setId("e-del-1");
        event.setMatchId(M_ID);
        event.setEventSeq(1);
        event.setEventType("SCORE");
        event.setGameNo(1);
        event.setLeftScore(1);
        event.setRightScore(0);
        event.setServeSide("left");
        event.setPayloadJson("{\"type\":\"SCORE\"}");
        matchEventMapper.insert(event);

        TournamentFavorite favorite = new TournamentFavorite();
        favorite.setId("fav-del-1");
        favorite.setUserId("1002");
        favorite.setTournamentId(T_ID);
        favoriteMapper.insert(favorite);

        TournamentRefereeGrant grant = new TournamentRefereeGrant();
        grant.setId("grant-del-1");
        grant.setTournamentId(T_ID);
        grant.setUserId("1001");
        grant.setGrantRole(TournamentRefereeGrant.GRANT_ROLE_SCORER);
        refereeGrantMapper.insert(grant);

        TournamentImportJob job = new TournamentImportJob();
        job.setUserId("1001");
        job.setStatus("COMPLETED");
        job.setDocType(TournamentImportJob.DOC_TYPE_PDF);
        job.setFileName("rules.pdf");
        jobMapper.insert(job);

        TournamentImportDraft draft = new TournamentImportDraft();
        draft.setJobId(job.getId());
        draft.setUserId("1001");
        draft.setSchemaVersion(1);
        draft.setDraftJson("{\"meta\":{\"fileName\":\"rules.pdf\"}}");
        draft.setStatus(TournamentImportDraft.STATUS_SUBMITTED);
        draft.setSubmittedTournamentId(T_ID);
        draft.setExpiresAt(LocalDateTime.now().plusDays(3));
        draftMapper.insert(draft);
    }

    /** 夹具删除口径（契约表序）：match_event 1 / referee_grant 1 / favorite 1 / match_record 1 / player 2 / division 1 / tournament 1 */
    private static final int FIXTURE_TOTAL_ROWS = 8;

    private long snapshotFileCount() throws IOException {
        if (!Files.exists(SNAPSHOT_DIR)) {
            return 0;
        }
        try (var walk = Files.walk(SNAPSHOT_DIR)) {
            return walk.filter(Files::isRegularFile).count();
        }
    }

    private MvcResult performDelete(String token, String body) throws Exception {
        return mockMvc.perform(post("/api/v1/ops/tournaments/" + T_ID + "/delete")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
    }

    /** 走 API 删除并断言成功，返回 snapshotId */
    private long deleteViaApi(String token) throws Exception {
        MvcResult result = performDelete(token, "{\"confirmName\":\"" + NAME + "\"}");
        assertEquals(200, result.getResponse().getStatus(), result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
        return data.path("snapshotId").asLong();
    }

    @Test
    void previewListsTablesInContractOrderWithCounts() throws Exception {
        String token = login();
        insertFixture();

        MvcResult result = mockMvc.perform(get("/api/v1/ops/tournaments/" + T_ID + "/delete-preview")
                        .header(AUTH, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tournamentId").value(T_ID))
                .andExpect(jsonPath("$.data.name").value(NAME))
                .andExpect(jsonPath("$.data.status").value(2))
                .andExpect(jsonPath("$.data.lockedMatchCount").value(0))
                .andExpect(jsonPath("$.data.totalRows").value(FIXTURE_TOTAL_ROWS))
                .andExpect(jsonPath("$.data.tables.length()").value(17))
                .andExpect(jsonPath("$.data.tables[0].table").value("match_event"))
                .andExpect(jsonPath("$.data.tables[0].count").value(1))
                .andExpect(jsonPath("$.data.tables[1].table").value("match_lineup_config"))
                .andExpect(jsonPath("$.data.tables[1].count").value(0))
                .andExpect(jsonPath("$.data.tables[3].table").value("match_runtime_state"))
                .andExpect(jsonPath("$.data.tables[10].table").value("tournament_referee_grant"))
                .andExpect(jsonPath("$.data.tables[10].count").value(1))
                .andExpect(jsonPath("$.data.tables[13].table").value("match_record"))
                .andExpect(jsonPath("$.data.tables[13].count").value(1))
                .andExpect(jsonPath("$.data.tables[14].table").value("player"))
                .andExpect(jsonPath("$.data.tables[14].count").value(2))
                .andExpect(jsonPath("$.data.tables[16].table").value("tournament"))
                .andExpect(jsonPath("$.data.tables[16].count").value(1))
                .andReturn();

        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(body.contains("tournament_import_draft"), "draft 只置空不计数，不得出现在 tables 里");
    }

    @Test
    void previewMissingTournamentIs400() throws Exception {
        String token = login();
        mockMvc.perform(get("/api/v1/ops/tournaments/nope/delete-preview").header(AUTH, "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("赛事不存在"));
    }

    @Test
    void deleteWithWrongConfirmNameRejectedAndNothingChanged() throws Exception {
        String token = login();
        insertFixture();

        mockMvc.perform(post("/api/v1/ops/tournaments/" + T_ID + "/delete")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmName\":\"错误名称\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("确认名称与赛事名不一致"));

        assertEquals(1, tournamentMapper.selectCount(null));
        assertEquals(1, matchEventMapper.selectCount(null));
        assertEquals(1, matchRecordMapper.selectCount(null));
        assertEquals(2, playerMapper.selectCount(null));
        assertEquals(1, divisionMapper.selectCount(null));
        assertEquals(0, snapshotMapper.selectCount(null), "拒绝删除不得产生快照索引");
        assertEquals(0, snapshotFileCount(), "拒绝删除不得产生快照文件");
    }

    @Test
    void deleteSuccessRemovesAllRowsWritesSnapshotAndAudits() throws Exception {
        String token = login();
        insertFixture();

        MvcResult result = performDelete(token, "{\"confirmName\":\"" + NAME + "\"}");
        assertEquals(200, result.getResponse().getStatus(), result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("data");
        assertEquals(FIXTURE_TOTAL_ROWS, data.path("rowCount").asLong());
        assertEquals("match_event", data.path("tables").path(0).path("table").asText());
        assertEquals(1, data.path("tables").path(0).path("count").asLong());
        assertTrue(data.path("snapshotId").asLong() > 0, "应返回快照 id");

        assertEquals(0, matchEventMapper.selectCount(null), "match_event 应被删");
        assertEquals(0, matchRecordMapper.selectCount(null), "match_record 应被删");
        assertEquals(0, playerMapper.selectCount(null), "player 应被删");
        assertEquals(0, divisionMapper.selectCount(null), "tournament_division 应被删");
        assertEquals(0, favoriteMapper.selectCount(null), "tournament_favorite 应被删");
        assertEquals(0, refereeGrantMapper.selectCount(null), "tournament_referee_grant 应被删");
        assertNull(tournamentMapper.selectById(T_ID), "tournament 行应被删");

        TournamentImportDraft draft = draftMapper.selectList(null).get(0);
        assertNull(draft.getSubmittedTournamentId(), "draft 回填应置空");
        assertNotNull(draft.getId(), "draft 行本身保留，只置空不计删除");

        // 快照索引与文件：一行 DELETED、文件存在且非空、sha256 64 位
        assertEquals(1, snapshotFileCount());
        long snapshotId = data.path("snapshotId").asLong();
        OpsDeleteSnapshot snapshot = snapshotMapper.selectById(snapshotId);
        assertNotNull(snapshot);
        assertEquals(OpsDeleteSnapshot.STATUS_DELETED, snapshot.getStatus());
        assertEquals(FIXTURE_TOTAL_ROWS, snapshot.getRowCount());
        assertNotNull(snapshot.getFileSha256());
        assertEquals(64, snapshot.getFileSha256().length(), "sha256 应为 64 位十六进制");
        assertTrue(Files.exists(Path.of(snapshot.getFilePath())), "快照文件应存在: " + snapshot.getFilePath());
        assertTrue(Files.size(Path.of(snapshot.getFilePath())) > 0);

        // 审计 tournament.delete 含 snapshotPath
        OpsAuditLog audit = auditLogMapper.selectList(null).stream()
                .filter(l -> "tournament.delete".equals(l.getAction()))
                .findFirst().orElseThrow(() -> new AssertionError("删除成功应写审计"));
        assertEquals("OK", audit.getResult());
        assertEquals(T_ID, audit.getTargetId());
        assertEquals(snapshot.getFilePath(), audit.getSnapshotPath());
    }

    @Test
    void restoreRecoversFixtureStateThenSecondRestoreConflicts() throws Exception {
        String token = login();
        insertFixture();
        long snapshotId = deleteViaApi(token);

        mockMvc.perform(post("/api/v1/ops/trash/" + snapshotId + "/restore").header(AUTH, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.restoredRows").value(FIXTURE_TOTAL_ROWS));

        assertEquals(1, matchEventMapper.selectCount(null), "match_event 应恢复");
        assertEquals(1, matchRecordMapper.selectCount(null), "match_record 应恢复");
        assertEquals(2, playerMapper.selectCount(null), "player 应恢复");
        assertEquals(1, divisionMapper.selectCount(null), "tournament_division 应恢复");
        assertEquals(1, favoriteMapper.selectCount(null), "tournament_favorite 应恢复");
        assertEquals(1, refereeGrantMapper.selectCount(null), "tournament_referee_grant 应恢复");
        Tournament restored = tournamentMapper.selectById(T_ID);
        assertNotNull(restored, "tournament 应恢复");
        assertEquals(NAME, restored.getName());
        assertTrue(Boolean.TRUE.equals(restored.getArchived()), "恢复后 archived 保持 1（删除时冻结已写入快照）");
        MatchRecord restoredMatch = matchRecordMapper.selectById(M_ID);
        assertEquals("p-1", restoredMatch.getLeftPlayerId());
        assertNull(restoredMatch.getLockedByUserId(), "删除前已清锁，恢复后的比赛不应带锁");

        OpsDeleteSnapshot snapshot = snapshotMapper.selectById(snapshotId);
        assertEquals(OpsDeleteSnapshot.STATUS_RESTORED, snapshot.getStatus());
        assertNotNull(snapshot.getRestoredAt());
        TournamentImportDraft restoredDraft = draftMapper.selectList(null).get(0);
        assertEquals(T_ID, restoredDraft.getSubmittedTournamentId(),
                "恢复应重建草稿↔赛事关联（删除时只置空未删行）");

        // 二次恢复：快照已 RESTORED → 409
        mockMvc.perform(post("/api/v1/ops/trash/" + snapshotId + "/restore").header(AUTH, "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("该快照不可恢复"));

        // 回收站清单
        mockMvc.perform(get("/api/v1/ops/trash").header(AUTH, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value((int) snapshotId))
                .andExpect(jsonPath("$.data.items[0].targetId").value(T_ID))
                .andExpect(jsonPath("$.data.items[0].displayName").value(NAME))
                .andExpect(jsonPath("$.data.items[0].rowCount").value(FIXTURE_TOTAL_ROWS))
                .andExpect(jsonPath("$.data.items[0].status").value("RESTORED"))
                .andExpect(jsonPath("$.data.items[0].createdBy").value("owner"))
                .andExpect(jsonPath("$.data.items[0].restoredAt").isNotEmpty());

        // 审计 tournament.restore
        List<OpsAuditLog> audits = auditLogMapper.selectList(null);
        assertTrue(audits.stream().anyMatch(l -> "tournament.restore".equals(l.getAction())
                && T_ID.equals(l.getTargetId()) && "OK".equals(l.getResult())), "恢复应写审计");
    }

    @Test
    void restoreRejectsTamperedSnapshotFile() throws Exception {
        insertFixture();
        String token = login();
        long snapshotId = deleteViaApi(token);
        Path file = Path.of(snapshotMapper.selectById(snapshotId).getFilePath());
        byte[] original = Files.readAllBytes(file);

        // 篡改：追加一个字节，sha256 不再匹配 → 409，快照状态与数据均不变
        Files.write(file, java.util.Arrays.copyOf(original, original.length + 1));
        mockMvc.perform(post("/api/v1/ops/trash/" + snapshotId + "/restore").header(AUTH, "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("快照文件校验失败，拒绝恢复"));
        assertEquals(OpsDeleteSnapshot.STATUS_DELETED, snapshotMapper.selectById(snapshotId).getStatus(), "校验失败不得改变快照状态");
        assertNull(tournamentMapper.selectById(T_ID), "校验失败不得回插");

        // 还原文件后可正常恢复
        Files.write(file, original);
        mockMvc.perform(post("/api/v1/ops/trash/" + snapshotId + "/restore").header(AUTH, "Bearer " + token))
                .andExpect(status().isOk());
        assertNotNull(tournamentMapper.selectById(T_ID));
    }

    @Test
    void lockedMatchBlocksDeleteWithoutForceAndForceClearsLock() throws Exception {
        String token = login();
        insertFixture();
        // 写入有效锁
        matchRecordMapper.update(null, new LambdaUpdateWrapper<MatchRecord>()
                .eq(MatchRecord::getId, M_ID)
                .set(MatchRecord::getLockedByUserId, "u1")
                .set(MatchRecord::getLockToken, "lock-token")
                .set(MatchRecord::getLockExpireTime, LocalDateTime.now().plusSeconds(75)));

        mockMvc.perform(get("/api/v1/ops/tournaments/" + T_ID + "/delete-preview").header(AUTH, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lockedMatchCount").value(1));

        // 不带 force → 409 且无快照
        mockMvc.perform(post("/api/v1/ops/tournaments/" + T_ID + "/delete")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmName\":\"" + NAME + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("有比赛正在执裁，请先清锁或勾选强制"));
        assertEquals(0, snapshotMapper.selectCount(null));
        assertEquals(1, matchRecordMapper.selectCount(null));
        assertEquals("u1", matchRecordMapper.selectById(M_ID).getLockedByUserId(), "锁应保持不动");

        // 带 force → 成功且审计 summary 含 forceClearedLocks=1
        MvcResult result = performDelete(token, "{\"confirmName\":\"" + NAME + "\",\"force\":true}");
        assertEquals(200, result.getResponse().getStatus(), result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        MatchRecord match = matchRecordMapper.selectById(M_ID);
        assertNull(match, "force 删除后比赛应被删掉");

        OpsAuditLog deleteAudit = auditLogMapper.selectList(null).stream()
                .filter(l -> "tournament.delete".equals(l.getAction()) && "OK".equals(l.getResult()))
                .findFirst().orElseThrow(() -> new AssertionError("force 删除应写审计"));
        JsonNode summary = objectMapper.readTree(deleteAudit.getSummaryJson());
        assertEquals(1, summary.path("forceClearedLocks").asLong(), "summary 应记 forceClearedLocks=1");
        assertTrue(summary.path("force").asBoolean());
        assertEquals(FIXTURE_TOTAL_ROWS, summary.path("rowCount").asLong());
        assertNotNull(deleteAudit.getSnapshotPath());
    }

    @Test
    void archiveUnarchiveAuditsAndListFilters() throws Exception {
        String token = login();
        insertFixture();

        // 归档：定向只改 archived，审计 tournament.archive {before:false, after:true}
        mockMvc.perform(put("/api/v1/ops/tournaments/" + T_ID + "/archive")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"archived\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.archived").value(true));
        assertTrue(Boolean.TRUE.equals(tournamentMapper.selectById(T_ID).getArchived()));
        mockMvc.perform(put("/api/v1/ops/tournaments/" + T_ID + "/archive")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"archived\":false}"))
                .andExpect(status().isOk());
        assertTrue(Boolean.FALSE.equals(tournamentMapper.selectById(T_ID).getArchived()));

        List<OpsAuditLog> audits = auditLogMapper.selectList(null);
        assertTrue(audits.stream().anyMatch(l -> "tournament.archive".equals(l.getAction())
                && l.getSummaryJson() != null && l.getSummaryJson().contains("\"before\":false")
                && l.getSummaryJson().contains("\"after\":true")));
        assertTrue(audits.stream().anyMatch(l -> "tournament.unarchive".equals(l.getAction())));

        // 列表：全量与计数
        mockMvc.perform(get("/api/v1/ops/tournaments").header(AUTH, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(T_ID))
                .andExpect(jsonPath("$.data.items[0].name").value(NAME))
                .andExpect(jsonPath("$.data.items[0].creatorNickname").value("Alice"))
                .andExpect(jsonPath("$.data.items[0].divisionCount").value(1))
                .andExpect(jsonPath("$.data.items[0].playerCount").value(2))
                .andExpect(jsonPath("$.data.items[0].matchCount").value(1))
                .andExpect(jsonPath("$.data.items[0].favoriteCount").value(1))
                .andExpect(jsonPath("$.data.items[0].archived").value(false));

        // keyword：名称 / id / 创建者昵称
        mockMvc.perform(get("/api/v1/ops/tournaments").header(AUTH, "Bearer " + token).param("keyword", "演练"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/api/v1/ops/tournaments").header(AUTH, "Bearer " + token).param("keyword", T_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/api/v1/ops/tournaments").header(AUTH, "Bearer " + token).param("keyword", "lic"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/api/v1/ops/tournaments").header(AUTH, "Bearer " + token).param("keyword", "nomatch"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));

        // status / archived / creatorId 过滤
        mockMvc.perform(get("/api/v1/ops/tournaments").header(AUTH, "Bearer " + token)
                        .param("status", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/api/v1/ops/tournaments").header(AUTH, "Bearer " + token)
                        .param("status", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/api/v1/ops/tournaments").header(AUTH, "Bearer " + token)
                        .param("archived", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/api/v1/ops/tournaments").header(AUTH, "Bearer " + token)
                        .param("archived", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get("/api/v1/ops/tournaments").header(AUTH, "Bearer " + token)
                        .param("creatorId", "1001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/api/v1/ops/tournaments").header(AUTH, "Bearer " + token)
                        .param("creatorId", "9999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));

        // 详情：锁/授权/草稿计数 + 组别摘要
        mockMvc.perform(get("/api/v1/ops/tournaments/" + T_ID).header(AUTH, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lockedMatchCount").value(0))
                .andExpect(jsonPath("$.data.refereeGrantCount").value(1))
                .andExpect(jsonPath("$.data.importDraftCount").value(1))
                .andExpect(jsonPath("$.data.divisions.length()").value(1))
                .andExpect(jsonPath("$.data.divisions[0].id").value(D_ID))
                .andExpect(jsonPath("$.data.divisions[0].name").value("甲组"))
                .andExpect(jsonPath("$.data.divisions[0].playerCount").value(2))
                .andExpect(jsonPath("$.data.divisions[0].matchCount").value(1));

        // 归档后列表过滤翻转
        mockMvc.perform(put("/api/v1/ops/tournaments/" + T_ID + "/archive")
                        .header(AUTH, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"archived\":true}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/ops/tournaments").header(AUTH, "Bearer " + token).param("archived", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
        mockMvc.perform(get("/api/v1/ops/tournaments").header(AUTH, "Bearer " + token).param("archived", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
    }
}
