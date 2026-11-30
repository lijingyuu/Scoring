package com.scoring.backend.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentRefereeGrant;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.MatchEventMapper;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentRefereeGrantMapper;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.service.AuthService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = ScoringBackendApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:match_lock_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret"
})
class MatchLockIntegrationTest {

    @Autowired
    private com.scoring.backend.mapper.TournamentDivisionMapper tournamentDivisionMapper;

    private static final String TOURNAMENT_ID = "t-lock-1";
    private static final String MATCH_ID = "m-lock-1";
    private static final String CREATOR_ID = "user-creator";
    private static final String REFEREE_A_ID = "user-referee-a";
    private static final String REFEREE_B_ID = "user-referee-b";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MatchRecordMapper matchRecordMapper;

    @Autowired
    private MatchEventMapper matchEventMapper;

    @Autowired
    private TournamentMapper tournamentMapper;

    @Autowired
    private PlayerMapper playerMapper;

    @Autowired
    private TournamentRefereeGrantMapper tournamentRefereeGrantMapper;

    @Autowired
    private UserMapper userMapper;

    @MockBean
    private AuthService authService;

    @BeforeEach
    void setUp() {
        when(authService.verifyToken(anyString())).thenReturn(REFEREE_A_ID);
        matchEventMapper.delete(new QueryWrapper<>());
        matchRecordMapper.delete(new QueryWrapper<>());
        tournamentRefereeGrantMapper.delete(new QueryWrapper<>());
        playerMapper.delete(new QueryWrapper<>());
        tournamentMapper.delete(new QueryWrapper<>());
        tournamentDivisionMapper.delete(new QueryWrapper<>());
        userMapper.delete(new QueryWrapper<>());

        userMapper.insert(buildUser(CREATOR_ID));
        userMapper.insert(buildUser(REFEREE_A_ID));
        userMapper.insert(buildUser(REFEREE_B_ID));
        prepareMatch();
        grantReferee(REFEREE_A_ID);
        grantReferee(REFEREE_B_ID);
    }

    @Test
    void acquireLock_shouldBlockOtherRefereeBeforeExpire() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);

        // 抢锁失败分支不下发持锁人 userId（A4）
        acquireLock(REFEREE_B_ID, "token-b", false)
                .andExpect(jsonPath("$.data.lockedByUserId").value((Object) null));
    }

    @Test
    void acquireLock_shouldAllowExpiredLockTakeover() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);
        expireLock();

        acquireLock(REFEREE_B_ID, "token-b", true);

        MatchRecord match = matchRecordMapper.selectById(MATCH_ID);
        assertEquals(REFEREE_B_ID, match.getLockedByUserId());
        assertEquals("token-b", match.getLockToken());
    }

    @Test
    void acquireLock_sameUserNewToken_shouldKickActiveLockWithFlag() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);

        // 同账号换设备：接管成功并标记 kicked（前端提示"已在其他设备打开，本设备已接管"）
        acquireLock(REFEREE_A_ID, "token-b", true)
                .andExpect(jsonPath("$.data.kicked").value(true));
    }

    @Test
    void acquireLock_firstAcquireAndExpiredTakeover_shouldNotFlagKicked() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true)
                .andExpect(jsonPath("$.data.kicked").value(false));

        expireLock();
        acquireLock(REFEREE_B_ID, "token-b", true)
                .andExpect(jsonPath("$.data.kicked").value(false));
    }

    @Test
    void acquireLock_shouldBlockCreatorBeforeExpire() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);

        // 抢锁失败分支不下发持锁人 userId（A4）
        acquireLock(CREATOR_ID, "token-creator", false)
                .andExpect(jsonPath("$.data.lockedByUserId").value((Object) null));

        MatchRecord match = matchRecordMapper.selectById(MATCH_ID);
        assertEquals(REFEREE_A_ID, match.getLockedByUserId());
        assertEquals("token-a", match.getLockToken());
    }

    @Test
    void heartbeatAndRelease_shouldRequireCurrentToken() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);

        heartbeat(REFEREE_A_ID, "wrong-token", false);
        release(REFEREE_A_ID, "wrong-token");
        assertEquals("token-a", matchRecordMapper.selectById(MATCH_ID).getLockToken());

        heartbeat(REFEREE_A_ID, "token-a", true);
        release(REFEREE_A_ID, "token-a");

        MatchRecord match = matchRecordMapper.selectById(MATCH_ID);
        assertNull(match.getLockedByUserId());
        assertNull(match.getLockToken());
        assertNull(match.getLockExpireTime());
    }

    @Test
    void release_shouldRequireCurrentLockHolderEvenWhenTokenMatches() throws Exception {
        acquireLock(REFEREE_A_ID, "shared-token", true);

        release(REFEREE_B_ID, "shared-token");

        MatchRecord match = matchRecordMapper.selectById(MATCH_ID);
        assertEquals(REFEREE_A_ID, match.getLockedByUserId());
        assertEquals("shared-token", match.getLockToken());
    }

    @Test
    void writeGuard_shouldRejectAuthorizedUserWithOtherSessionToken() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);
        when(authService.verifyToken(anyString())).thenReturn(REFEREE_B_ID);

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token-b")
                        .header("X-Match-Lock-Token", "token-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(finishPayload())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void writeGuard_shouldSucceedWithValidLockAndClearLockAfterFinish() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .header("X-Match-Lock-Token", "token-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "winnerSide", "left",
                                "leftScore", 2,
                                "rightScore", 0,
                                "leftGameWins", 2,
                                "rightGameWins", 0,
                                "gameScores", List.of(
                                        Map.of("gameNo", 1, "leftScore", 21, "rightScore", 15, "winnerSide", "left"),
                                        Map.of("gameNo", 2, "leftScore", 21, "rightScore", 18, "winnerSide", "left")
                                )
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        // 终态清锁：比赛结束（finish）成功后锁字段应全部清空
        MatchRecord match = matchRecordMapper.selectById(MATCH_ID);
        assertNull(match.getLockedByUserId());
        assertNull(match.getLockToken());
        assertNull(match.getLockExpireTime());
    }

    @Test
    void writeGuard_shouldRejectExpiredLock() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);
        expireLock();

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .header("X-Match-Lock-Token", "token-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(finishPayload())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void writeGuard_shouldRejectLockHolderMismatchEvenWithOwnToken() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);

        // B 是授权裁判，用自己的 token，但锁由 A 持有 → 持有者不匹配，403
        when(authService.verifyToken(anyString())).thenReturn(REFEREE_B_ID);
        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token-b")
                        .header("X-Match-Lock-Token", "token-b")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(finishPayload())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void heartbeat_shouldExtendLockExpireTime() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);
        LocalDateTime beforeExpire = matchRecordMapper.selectById(MATCH_ID).getLockExpireTime();

        heartbeat(REFEREE_A_ID, "token-a", true);

        LocalDateTime afterExpire = matchRecordMapper.selectById(MATCH_ID).getLockExpireTime();
        assertNotNull(afterExpire);
        // lock_expire_time 是 DATETIME（秒级截断）：acquire 与心跳落在同一秒内时
        // 两者截断后相等，isAfter 会假失败，因此断言“不早于”即可。
        assertTrue(!afterExpire.isBefore(beforeExpire));
    }

    /**
     * F2（2026-11-21 夜间混沌 r4 S18 发现）：过期锁心跳不得续租「复活」——
     * heartbeat 判活口径必须与 acquire/lock-status（isLockActive 含过期判定）同源，
     * 否则原持有者迟到心跳会破坏「提示没锁=一定抢得到」与 75s 过期接管窗口保证。
     * 对照格：未过期心跳仍正常续租（heartbeat_shouldExtendLockExpireTime）。
     */
    @Test
    void heartbeat_shouldNotReviveExpiredLock_andTakeoverStillWorks() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);
        expireLock();

        // 过期后原持有者心跳：拒绝续租（修复前返回 success=true 并复活租约）
        heartbeat(REFEREE_A_ID, "token-a", false);
        LocalDateTime afterHeartbeat = matchRecordMapper.selectById(MATCH_ID).getLockExpireTime();
        assertTrue(afterHeartbeat.isBefore(LocalDateTime.now()), "过期锁心跳不得延长租约");

        // 他人接管仍成功（过期窗口保证不被复活破坏）
        acquireLock(REFEREE_B_ID, "token-b", true);
        // 接管后原持有者心跳同样拒绝（token 已不匹配）
        heartbeat(REFEREE_A_ID, "token-a", false);
    }

    @Test
    void acquireLock_shouldAllowSameTokenReentry() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);
        // 同会话（相同 token）重进 → 幂等成功，仍是同一持有者
        acquireLock(REFEREE_A_ID, "token-a", true)
                .andExpect(jsonPath("$.data.sameSession").value(true))
                .andExpect(jsonPath("$.data.lockedByUserId").value(REFEREE_A_ID));
    }

    @Test
    void acquireLock_shouldRejectSameTokenFromAnotherUser() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);

        // 抢锁失败分支不下发持锁人 userId（A4）
        acquireLock(REFEREE_B_ID, "token-a", false)
                .andExpect(jsonPath("$.data.lockedByUserId").value((Object) null));
    }

    @Test
    void lockEndpoints_shouldReturn403AfterRefereeGrantRevoked() throws Exception {
        // 被移出执裁名单的裁判（REFEREE_A 非创建者，删授权后无任何操作权）：
        // 权限失败必须是 403 而非 400，前端据此展示「已不在执裁名单」并禁用重试（A1）
        tournamentRefereeGrantMapper.delete(new QueryWrapper<TournamentRefereeGrant>()
                .eq("tournament_id", TOURNAMENT_ID)
                .eq("user_id", REFEREE_A_ID));

        mockMvc.perform(get("/api/v1/matches/{id}/lock-status", MATCH_ID)
                        .header("Authorization", "Bearer token"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权执裁该比赛，请确认仍在执裁名单中"));

        // 同一撤销顺带覆盖 POST /lock：也应 403
        mockMvc.perform(post("/api/v1/matches/{id}/lock", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockToken\":\"token-a\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权执裁该比赛，请确认仍在执裁名单中"));

        // heartbeat / release 的 403 同样只来自权限校验、且权限校验先于 token 校验：
        // 被撤权后即便带原 lockToken 也必 403（前端停心跳/遮罩依赖此前提）
        mockMvc.perform(post("/api/v1/matches/{id}/heartbeat", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockToken\":\"token-a\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权执裁该比赛，请确认仍在执裁名单中"));

        mockMvc.perform(post("/api/v1/matches/{id}/release", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockToken\":\"token-a\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("无权执裁该比赛，请确认仍在执裁名单中"));
    }

    @Test
    void lockStatus_shouldJudgeSameTokenByRequestHeader() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);

        // 带 token-a（库内一致）：锁由本设备当前会话持有
        mockMvc.perform(get("/api/v1/matches/{id}/lock-status", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .header("X-Match-Lock-Token", "token-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sameToken").value(true))
                .andExpect(jsonPath("$.data.sameAccount").value(true));

        // 带 token-b（同账号异 token，模拟换设备顶替后的旧会话）：sameToken=false
        mockMvc.perform(get("/api/v1/matches/{id}/lock-status", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .header("X-Match-Lock-Token", "token-b"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sameToken").value(false))
                .andExpect(jsonPath("$.data.sameAccount").value(true));

        // 不带 header：sameToken=false
        mockMvc.perform(get("/api/v1/matches/{id}/lock-status", MATCH_ID)
                        .header("Authorization", "Bearer token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sameToken").value(false))
                .andExpect(jsonPath("$.data.sameAccount").value(true));
    }

    @Test
    void acquireLock_shouldAllowSameUserWithFreshTokenBeforeExpire() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);
        acquireLock(REFEREE_A_ID, "token-b", true)
                .andExpect(jsonPath("$.data.sameSession").value(false))
                .andExpect(jsonPath("$.data.lockedByUserId").value(REFEREE_A_ID));

        MatchRecord match = matchRecordMapper.selectById(MATCH_ID);
        assertEquals("token-b", match.getLockToken());
        heartbeat(REFEREE_A_ID, "token-a", false);
    }

    @Test
    void replacedSessionToken_shouldNotBeAbleToWrite() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);
        acquireLock(REFEREE_A_ID, "token-b", true);

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .header("X-Match-Lock-Token", "token-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(finishPayload())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void restart_shouldRequireValidLockAndClearIt() throws Exception {
        acquireLock(REFEREE_A_ID, "token-a", true);

        mockMvc.perform(put("/api/v1/matches/{id}/restart", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .header("X-Match-Lock-Token", "token-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        // 重启成功同样清空锁字段（resetMatchResult 级联清锁）
        MatchRecord match = matchRecordMapper.selectById(MATCH_ID);
        assertNull(match.getLockedByUserId());
        assertNull(match.getLockToken());
        assertNull(match.getLockExpireTime());
    }

    @Test
    void restart_shouldRejectWhileDownstreamLocked_thenSucceedAfterRelease() throws Exception {
        // 下游场次被另一裁判持锁执裁：级联清理会删掉对方防抖中的事件（幽灵事件），必须先拒绝
        String downstreamId = "m-lock-downstream";
        MatchRecord downstream = new MatchRecord();
        downstream.setId(downstreamId);
        downstream.setTournamentId(TOURNAMENT_ID);
        downstream.setDivisionId(TOURNAMENT_ID + "D01");
        downstream.setRoundNum(1);
        downstream.setMatchIndex(2);
        downstream.setStageType(1);
        downstream.setStatus(1);
        downstream.setLockedByUserId(REFEREE_B_ID);
        downstream.setLockToken("token-b");
        downstream.setLockExpireTime(LocalDateTime.now().plusMinutes(5));
        matchRecordMapper.insert(downstream);

        MatchRecord source = new MatchRecord();
        source.setId(MATCH_ID);
        source.setNextMatchId(downstreamId);
        source.setNextMatchSlot("left");
        matchRecordMapper.updateById(source);

        acquireLock(REFEREE_A_ID, "token-a", true);

        when(authService.verifyToken(anyString())).thenReturn(REFEREE_A_ID);
        mockMvc.perform(put("/api/v1/matches/{id}/restart", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .header("X-Match-Lock-Token", "token-a"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message")
                        .value("下游比赛 " + downstreamId + " 正在被执裁，请等待其退出后再重开"));

        // 下游释放锁后可正常重开
        when(authService.verifyToken(anyString())).thenReturn(REFEREE_B_ID);
        mockMvc.perform(post("/api/v1/matches/{id}/release", downstreamId)
                        .header("Authorization", "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockToken\":\"token-b\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        when(authService.verifyToken(anyString())).thenReturn(REFEREE_A_ID);
        mockMvc.perform(put("/api/v1/matches/{id}/restart", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .header("X-Match-Lock-Token", "token-a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        // 下游被级联重置：比分清空、参赛位释放
        MatchRecord resetDownstream = matchRecordMapper.selectById(downstreamId);
        assertNull(resetDownstream.getWinnerId());
        assertNull(resetDownstream.getLeftPlayerId());
        assertEquals(0, resetDownstream.getStatus());
    }

    @Test
    void reportMeta_shouldNotRequireMatchLock() throws Exception {
        // report-meta 不受执裁锁守卫：无 X-Match-Lock-Token 头也应能写入战报草稿
        mockMvc.perform(put("/api/v1/matches/{id}/report-meta", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    private org.springframework.test.web.servlet.ResultActions acquireLock(String userId,
                                                                           String lockToken,
                                                                           boolean success) throws Exception {
        when(authService.verifyToken(anyString())).thenReturn(userId);
        return mockMvc.perform(post("/api/v1/matches/{id}/lock", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockToken\":\"" + lockToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.success").value(success));
    }

    private void heartbeat(String userId, String lockToken, boolean success) throws Exception {
        when(authService.verifyToken(anyString())).thenReturn(userId);
        mockMvc.perform(post("/api/v1/matches/{id}/heartbeat", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockToken\":\"" + lockToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.success").value(success));
    }

    private void release(String userId, String lockToken) throws Exception {
        when(authService.verifyToken(anyString())).thenReturn(userId);
        mockMvc.perform(post("/api/v1/matches/{id}/release", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockToken\":\"" + lockToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    private void expireLock() {
        MatchRecord update = new MatchRecord();
        update.setId(MATCH_ID);
        update.setLockExpireTime(LocalDateTime.now().minusSeconds(1));
        matchRecordMapper.updateById(update);
    }

    private void prepareMatch() {
        Tournament tournament = new Tournament();
        tournament.setId(TOURNAMENT_ID);
        tournament.setName("lock-test");
        tournament.setLocation("court");
        tournament.setStatus(1);
        tournament.setSportType(1);
        tournament.setTournamentType(0);
        tournament.setCurrentStage(1);
        tournament.setKnockoutGenerated(true);
        tournament.setBestOf(3);
        tournament.setGamesToWin(2);
        tournament.setPointsToWin(25);
        tournament.setEnableDeuce(true);
        tournament.setCapPoint(30);
        tournament.setCreatorUserId(CREATOR_ID);
        tournament.setFavoriteCount(0);
        tournamentMapper.insert(tournament);
        insertDefaultDivision(tournament);

        Player left = new Player();
        left.setId("p-lock-left");
        left.setTournamentId(TOURNAMENT_ID);
        left.setDivisionId(TOURNAMENT_ID + "D01");
        left.setName("Left");
        playerMapper.insert(left);

        Player right = new Player();
        right.setId("p-lock-right");
        right.setTournamentId(TOURNAMENT_ID);
        right.setDivisionId(TOURNAMENT_ID + "D01");
        right.setName("Right");
        playerMapper.insert(right);

        MatchRecord match = new MatchRecord();
        match.setId(MATCH_ID);
        match.setTournamentId(TOURNAMENT_ID);
        match.setDivisionId(TOURNAMENT_ID + "D01");
        match.setRoundNum(1);
        match.setMatchIndex(1);
        match.setStageType(1);
        match.setLeftPlayerId(left.getId());
        match.setRightPlayerId(right.getId());
        match.setStatus(1);
        matchRecordMapper.insert(match);
    }

    private void grantReferee(String userId) {
        TournamentRefereeGrant grant = new TournamentRefereeGrant();
        grant.setTournamentId(TOURNAMENT_ID);
        grant.setUserId(userId);
        tournamentRefereeGrantMapper.insert(grant);
    }

    private User buildUser(String id) {
        User user = new User();
        user.setId(id);
        user.setOpenid("openid-" + id);
        user.setNickname(id);
        user.setAvatarUrl("https://example.com/avatar.png");
        user.setProfileCompleted(true);
        return user;
    }
    private String insertDefaultDivision(com.scoring.backend.domain.entity.Tournament tournament) {
        com.scoring.backend.domain.entity.TournamentDivision division = new com.scoring.backend.domain.entity.TournamentDivision();
        division.setId(tournament.getId() + "D01");
        division.setTournamentId(tournament.getId());
        division.setName("默认组别");
        division.setSortOrder(0);
        division.setStatus(tournament.getStatus() == null ? 0 : tournament.getStatus());
        division.setParticipantType(0);
        division.setTournamentType(tournament.getTournamentType() == null ? 0 : tournament.getTournamentType());
        division.setGroupSize(tournament.getGroupSize());
        division.setKnockoutSlots(tournament.getKnockoutSlots());
        division.setKnockoutRounds(tournament.getKnockoutRounds());
        division.setQualifiersPerGroup(tournament.getQualifiersPerGroup());
        division.setRoundRobinRounds(tournament.getRoundRobinRounds());
        division.setCurrentStage(tournament.getCurrentStage() == null ? 1 : tournament.getCurrentStage());
        division.setKnockoutGenerated(tournament.getKnockoutGenerated() == null ? Boolean.TRUE : tournament.getKnockoutGenerated());
        division.setBestOf(tournament.getBestOf() == null ? 3 : tournament.getBestOf());
        division.setGamesToWin(tournament.getGamesToWin() == null ? 2 : tournament.getGamesToWin());
        division.setPointsToWin(tournament.getPointsToWin() == null ? 21 : tournament.getPointsToWin());
        division.setDecidingPointsToWin(tournament.getDecidingPointsToWin());
        division.setEnableDeuce(tournament.getEnableDeuce() == null ? Boolean.TRUE : tournament.getEnableDeuce());
        division.setCapPoint(tournament.getCapPoint() == null ? 30 : tournament.getCapPoint());
        division.setRoundRuleEnabled(tournament.getRoundRuleEnabled());
        division.setThirdPlaceEnabled(tournament.getThirdPlaceEnabled() == null ? Boolean.FALSE : tournament.getThirdPlaceEnabled());
        division.setThirdPlaceBestOf(tournament.getThirdPlaceBestOf());
        division.setThirdPlaceGamesToWin(tournament.getThirdPlaceGamesToWin());
        division.setThirdPlacePointsToWin(tournament.getThirdPlacePointsToWin());
        division.setThirdPlaceDecidingPointsToWin(tournament.getThirdPlaceDecidingPointsToWin());
        division.setThirdPlaceEnableDeuce(tournament.getThirdPlaceEnableDeuce());
        division.setThirdPlaceCapPoint(tournament.getThirdPlaceCapPoint());
        tournamentDivisionMapper.insert(division);
        return division.getId();
    }


    private Map<String, Object> finishPayload() {
        return Map.of(
                "winnerSide", "left",
                "leftScore", 2,
                "rightScore", 0,
                "leftGameWins", 2,
                "rightGameWins", 0,
                "gameScores", List.of(
                        Map.of("gameNo", 1, "leftScore", 21, "rightScore", 15, "winnerSide", "left"),
                        Map.of("gameNo", 2, "leftScore", 21, "rightScore", 18, "winnerSide", "left")
                ));
    }
}
