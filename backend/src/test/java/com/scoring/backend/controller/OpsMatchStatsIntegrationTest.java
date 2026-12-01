package com.scoring.backend.controller;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.MatchReportMeta;
import com.scoring.backend.domain.entity.OpsAuditLog;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.domain.entity.TournamentImportJob;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.MatchReportMetaMapper;
import com.scoring.backend.mapper.OpsAuditLogMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import com.scoring.backend.mapper.TournamentImportJobMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.service.ops.OpsMatchService;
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
import java.util.List;

import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 运维后台比赛重置 / 清锁 / 总览（B3）集成测试。
 * 夹具：tournament + division + player×4 + 3 场淘汰链（m1、m2 → m3），m1 已完赛且胜者已晋级 m3 左槽。
 * 覆盖：比赛列表（分页 / 姓名 / 轮次 / canReset）、重置级联（本场 + 下游槽位清空）、
 * 封存 409、持锁 409 与 release-lock、force 清下游锁、overview 计数与最近审计。
 * 独立 H2 库（ops_match_test）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:ops_match_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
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
class OpsMatchStatsIntegrationTest {

    private static final String T_ID = "t-ops-m";
    private static final String D_ID = "d-ops-m";
    private static final String M1 = "m-ops-1";
    private static final String M2 = "m-ops-2";
    private static final String M3 = "m-ops-3";
    private static final String P1 = "p-ops-1";
    private static final String P2 = "p-ops-2";
    private static final String P3 = "p-ops-3";
    private static final String P4 = "p-ops-4";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private OpsMatchService matchService;
    @Autowired
    private TournamentMapper tournamentMapper;
    @Autowired
    private TournamentDivisionMapper divisionMapper;
    @Autowired
    private PlayerMapper playerMapper;
    @Autowired
    private MatchRecordMapper matchRecordMapper;
    @Autowired
    private MatchReportMetaMapper reportMetaMapper;
    @Autowired
    private UserMapper userMapper;
    @Autowired
    private TournamentImportJobMapper jobMapper;
    @Autowired
    private OpsAuditLogMapper auditLogMapper;

    @BeforeEach
    void setUp() {
        auditLogMapper.delete(null);
        reportMetaMapper.delete(null);
        jobMapper.delete(null);
        matchRecordMapper.delete(null);
        playerMapper.delete(null);
        divisionMapper.delete(null);
        tournamentMapper.delete(null);
        userMapper.delete(null);
        insertFixture();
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

    /** 最简淘汰链：半决赛 m1/m2 → 决赛 m3；m1 已完赛（p1 胜）且 p1 已晋级 m3 左槽 */
    private void insertFixture() {
        Tournament tournament = new Tournament();
        tournament.setId(T_ID);
        tournament.setName("运维重置杯");
        tournament.setStatus(2);
        tournament.setCreatorUserId("ops-owner");
        tournament.setArchived(false);
        tournamentMapper.insert(tournament);

        TournamentDivision division = new TournamentDivision();
        division.setId(D_ID);
        division.setTournamentId(T_ID);
        division.setName("甲组");
        division.setSortOrder(1);
        division.setStatus(2);
        division.setKnockoutRounds(2);
        divisionMapper.insert(division);

        insertPlayer(P1, "选手一");
        insertPlayer(P2, "选手二");
        insertPlayer(P3, "选手三");
        insertPlayer(P4, "选手四");

        MatchRecord m1 = new MatchRecord();
        m1.setId(M1);
        m1.setTournamentId(T_ID);
        m1.setDivisionId(D_ID);
        m1.setStageType(1);
        m1.setMatchRole(0);
        m1.setRoundNum(1);
        m1.setMatchIndex(0);
        m1.setStatus(2);
        m1.setLeftPlayerId(P1);
        m1.setRightPlayerId(P2);
        m1.setWinnerId(P1);
        m1.setScoreDisplay("2:1");
        m1.setLeftGameWins(2);
        m1.setRightGameWins(1);
        m1.setNextMatchId(M3);
        m1.setNextMatchSlot("left");
        matchRecordMapper.insert(m1);

        MatchRecord m2 = new MatchRecord();
        m2.setId(M2);
        m2.setTournamentId(T_ID);
        m2.setDivisionId(D_ID);
        m2.setStageType(1);
        m2.setMatchRole(0);
        m2.setRoundNum(1);
        m2.setMatchIndex(1);
        m2.setStatus(0);
        m2.setLeftPlayerId(P3);
        m2.setRightPlayerId(P4);
        m2.setNextMatchId(M3);
        m2.setNextMatchSlot("right");
        matchRecordMapper.insert(m2);

        MatchRecord m3 = new MatchRecord();
        m3.setId(M3);
        m3.setTournamentId(T_ID);
        m3.setDivisionId(D_ID);
        m3.setStageType(1);
        m3.setMatchRole(0);
        m3.setRoundNum(2);
        m3.setMatchIndex(0);
        m3.setStatus(0);
        // m1 的胜者已传播进决赛左槽（模拟晋级槽位）
        m3.setLeftPlayerId(P1);
        m3.setNextMatchSlot(null);
        matchRecordMapper.insert(m3);

        User enabled = new User();
        enabled.setId("u-enabled");
        enabled.setOpenid("openid-enabled");
        enabled.setNickname("长期资格");
        enabled.setAiImportEnabled(true);
        userMapper.insert(enabled);

        User expired = new User();
        expired.setId("u-expired");
        expired.setOpenid("openid-expired");
        expired.setNickname("已过期");
        expired.setAiImportEnabled(true);
        expired.setAiImportExpiresAt(LocalDateTime.now().minusHours(1));
        userMapper.insert(expired);

        User disabled = new User();
        disabled.setId("u-off");
        disabled.setOpenid("openid-off");
        disabled.setNickname("无资格");
        disabled.setAiImportEnabled(false);
        userMapper.insert(disabled);

        TournamentImportJob today = new TournamentImportJob();
        today.setUserId("u-enabled");
        today.setStatus("DONE");
        today.setDocType("pdf");
        today.setFileName("今日.pdf");
        today.setCreatedAt(LocalDateTime.now());
        jobMapper.insert(today);

        TournamentImportJob old = new TournamentImportJob();
        old.setUserId("u-enabled");
        old.setStatus("DONE");
        old.setDocType("pdf");
        old.setFileName("前天.pdf");
        old.setCreatedAt(LocalDateTime.now().minusDays(2));
        jobMapper.insert(old);

        OpsAuditLog seed = new OpsAuditLog();
        seed.setAdminUsername("owner");
        seed.setAction("ops.seed");
        seed.setTargetType("MATCH");
        seed.setTargetId(M1);
        seed.setSummaryJson("{\"seed\":true}");
        seed.setResult("OK");
        seed.setCreatedAt(LocalDateTime.now());
        auditLogMapper.insert(seed);
    }

    private void insertPlayer(String id, String name) {
        Player player = new Player();
        player.setId(id);
        player.setTournamentId(T_ID);
        player.setDivisionId(D_ID);
        player.setName(name);
        playerMapper.insert(player);
    }

    private void lockMatch(String matchId) {
        matchRecordMapper.update(null, new LambdaUpdateWrapper<MatchRecord>()
                .eq(MatchRecord::getId, matchId)
                .set(MatchRecord::getLockedByUserId, "ref-1")
                .set(MatchRecord::getLockToken, "tok-ref-1")
                .set(MatchRecord::getLockExpireTime, LocalDateTime.now().plusMinutes(10)));
    }

    @Test
    void matchListShowsNamesRoundAndResetFlag() throws Exception {
        String token = login();
        mockMvc.perform(get("/api/v1/ops/tournaments/" + T_ID + "/matches")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(3))
                // id 倒序：m3、m2、m1
                .andExpect(jsonPath("$.data.items[0].id").value(M3))
                .andExpect(jsonPath("$.data.items[2].id").value(M1))
                .andExpect(jsonPath("$.data.items[2].divisionName").value("甲组"))
                .andExpect(jsonPath("$.data.items[2].leftPlayerName").value("选手一"))
                .andExpect(jsonPath("$.data.items[2].rightPlayerName").value("选手二"))
                .andExpect(jsonPath("$.data.items[2].round").value("半决赛"))
                .andExpect(jsonPath("$.data.items[0].round").value("决赛"))
                .andExpect(jsonPath("$.data.items[2].status").value(2))
                .andExpect(jsonPath("$.data.items[2].winnerId").value(P1))
                .andExpect(jsonPath("$.data.items[2].scoreDisplay").value("2:1"))
                .andExpect(jsonPath("$.data.items[2].canReset").value(true))
                .andExpect(jsonPath("$.data.items[2].resetBlockReason").value(nullValue()))
                .andExpect(jsonPath("$.data.items[0].canReset").value(true));

        // tournamentId 必填守卫：路径变量路由层面无法传空串，直接打服务层断言 400 文案来源
        assertThrows(IllegalArgumentException.class,
                () -> matchService.listMatches(" ", null, null, 1, 20));
    }

    @Test
    void resetClearsMatchAndDownstreamSlot() throws Exception {
        String token = login();
        mockMvc.perform(post("/api/v1/ops/matches/" + M1 + "/reset")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.matchId").value(M1))
                .andExpect(jsonPath("$.data.status").value(0));

        MatchRecord m1 = matchRecordMapper.selectById(M1);
        assertEquals(0, m1.getStatus(), "重置后本场回未开始");
        assertNull(m1.getWinnerId());
        assertNull(m1.getScoreDisplay());
        // m1 胜者不再晋级：m3 左槽被级联清空，m3 也回到未开始
        MatchRecord m3 = matchRecordMapper.selectById(M3);
        assertEquals(0, m3.getStatus());
        assertNull(m3.getLeftPlayerId(), "下游晋级槽位应被清空");

        List<OpsAuditLog> logs = auditLogMapper.selectList(null);
        assertTrue(logs.stream().anyMatch(l -> "match.reset".equals(l.getAction())
                && M1.equals(l.getTargetId()) && "OK".equals(l.getResult())), "重置应写审计");
    }

    @Test
    void resetRejectedWhenReportSealed() throws Exception {
        MatchReportMeta meta = new MatchReportMeta();
        meta.setMatchId(M1);
        meta.setMetaJson("{\"reportState\":{\"status\":\"sealed\",\"sealedAt\":\"2026-01-01 00:00:00\",\"sealedBy\":\"ref\"}}");
        reportMetaMapper.insert(meta);

        String token = login();
        mockMvc.perform(post("/api/v1/ops/matches/" + M1 + "/reset")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value("战报已封存，不可重置"));

        // 状态未被破坏
        MatchRecord m1 = matchRecordMapper.selectById(M1);
        assertEquals(2, m1.getStatus());
        assertEquals(P1, m1.getWinnerId());
        // 列表给出原因
        mockMvc.perform(get("/api/v1/ops/tournaments/" + T_ID + "/matches")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[2].canReset").value(false))
                .andExpect(jsonPath("$.data.items[2].resetBlockReason").value("战报已封存，不可重置"));
    }

    @Test
    void lockBlocksResetAndReleaseLockClearsIt() throws Exception {
        lockMatch(M1);
        String token = login();

        mockMvc.perform(get("/api/v1/ops/tournaments/" + T_ID + "/matches")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[2].canReset").value(false))
                .andExpect(jsonPath("$.data.items[2].lockedByUserId").value("ref-1"))
                .andExpect(jsonPath("$.data.items[2].resetBlockReason")
                        .value("比赛正在执裁，请先清锁或勾选强制"));

        mockMvc.perform(post("/api/v1/ops/matches/" + M1 + "/reset")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value("比赛正在执裁，请先清锁或勾选强制"));

        mockMvc.perform(post("/api/v1/ops/matches/" + M1 + "/release-lock")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        MatchRecord m1 = matchRecordMapper.selectById(M1);
        assertNull(m1.getLockedByUserId(), "release-lock 后锁应被清");
        assertNull(m1.getLockToken());
        assertNull(m1.getLockExpireTime());
        assertTrue(auditLogMapper.selectList(null).stream()
                .anyMatch(l -> "match.release_lock".equals(l.getAction()) && "OK".equals(l.getResult())));
    }

    @Test
    void forceResetClearsDownstreamLock() throws Exception {
        // 下游决赛持锁：不 force 应 409；force 先清本场及下游锁再重开
        lockMatch(M3);
        String token = login();

        mockMvc.perform(get("/api/v1/ops/tournaments/" + T_ID + "/matches")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[2].canReset").value(false))
                .andExpect(jsonPath("$.data.items[2].resetBlockReason")
                        .value("下游比赛正在执裁，请先清锁或勾选强制"));

        mockMvc.perform(post("/api/v1/ops/matches/" + M1 + "/reset")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/ops/matches/" + M1 + "/reset")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"force\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value(0));

        MatchRecord m1 = matchRecordMapper.selectById(M1);
        assertEquals(0, m1.getStatus());
        MatchRecord m3 = matchRecordMapper.selectById(M3);
        assertEquals(0, m3.getStatus());
        assertNull(m3.getLeftPlayerId());
        assertNull(m3.getLockedByUserId(), "force 应连带清掉下游锁");
        assertNull(m3.getLockToken());
    }

    @Test
    void overviewCountersMatchFixture() throws Exception {
        String token = login();
        mockMvc.perform(get("/api/v1/ops/stats/overview")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.users").value(3))
                .andExpect(jsonPath("$.data.tournaments").value(1))
                .andExpect(jsonPath("$.data.tournamentsByStatus['0']").value(0))
                .andExpect(jsonPath("$.data.tournamentsByStatus['1']").value(0))
                .andExpect(jsonPath("$.data.tournamentsByStatus['2']").value(1))
                .andExpect(jsonPath("$.data.archivedTournaments").value(0))
                .andExpect(jsonPath("$.data.matches").value(3))
                .andExpect(jsonPath("$.data.aiJobsToday").value(1))
                .andExpect(jsonPath("$.data.aiJobsTotal").value(2))
                .andExpect(jsonPath("$.data.enabledAiUsers").value(1))
                .andExpect(jsonPath("$.data.recentAudits").isArray());
    }
}
