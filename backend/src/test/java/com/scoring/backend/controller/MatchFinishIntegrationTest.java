package com.scoring.backend.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.domain.entity.MatchEvent;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TournamentMapper;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.scoring.backend.controller.MatchLockTestSupport.withMatchLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = ScoringBackendApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:match_finish_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret"
})
class MatchFinishIntegrationTest {

    @Autowired
    private com.scoring.backend.mapper.TournamentDivisionMapper tournamentDivisionMapper;

    private static final String TOURNAMENT_ID = "t-finish-1";
    private static final String MATCH_ID = "m-finish-1";
    private static final String NEXT_MATCH_ID = "m-finish-2";
    private static final String LEFT_ID = "p-left";
    private static final String RIGHT_ID = "p-right";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private TournamentMapper tournamentMapper;
    @Autowired
    private PlayerMapper playerMapper;
    @Autowired
    private MatchRecordMapper matchRecordMapper;

    @Autowired
    private com.scoring.backend.mapper.MatchEventMapper matchEventMapper;
    @Autowired
    private UserMapper userMapper;

    @MockBean
    private AuthService authService;

    @BeforeEach
    void setUp() {
        when(authService.verifyToken(anyString())).thenReturn("user-creator");
        matchEventMapper.delete(new QueryWrapper<>());
        matchRecordMapper.delete(new QueryWrapper<>());
        playerMapper.delete(new QueryWrapper<>());
        tournamentMapper.delete(new QueryWrapper<>());
        tournamentDivisionMapper.delete(new QueryWrapper<>());
        userMapper.delete(new QueryWrapper<>());
        userMapper.insert(buildUser("user-creator"));
    }

    @Test
    void finishMatch_withValid3to1_shouldUpdateMatchAndPropagateWinner() throws Exception {
        prepareMatchWithNextMatch();

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "left", 3, 1, List.of(
                                        buildGameScore(1, 25, 20, "left"),
                                        buildGameScore(2, 21, 25, "right"),
                                        buildGameScore(3, 25, 22, "left"),
                                        buildGameScore(4, 25, 18, "left")
                                )))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        // Verify source match updated
        MatchRecord source = matchRecordMapper.selectById(MATCH_ID);
        assertEquals(2, source.getStatus());
        assertEquals(LEFT_ID, source.getWinnerId());
        assertEquals(3, source.getLeftGameWins());
        assertEquals(1, source.getRightGameWins());
        assertNotNull(source.getScoreDisplay());
        assertNotNull(source.getGameScores());

        // Verify winner propagated to next match
        MatchRecord next = matchRecordMapper.selectById(NEXT_MATCH_ID);
        assertEquals(LEFT_ID, next.getLeftPlayerId());
    }

    @Test
    void finishMatch_finalMatch_shouldEndTournament() throws Exception {
        prepareFinalMatch();

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "left", 3, 0, List.of(
                                        buildGameScore(1, 25, 18, "left"),
                                        buildGameScore(2, 25, 20, "left"),
                                        buildGameScore(3, 25, 15, "left")
                                )))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        // Verify tournament ended
        Tournament tournament = tournamentMapper.selectById(TOURNAMENT_ID);
        assertEquals(2, tournament.getStatus());
    }

    /**
     * 审查 §5.4-①：restart 沿 loser_next 链的级联此前零覆盖——半决赛重开不仅要清
     * next（决赛）槽位，还要清 loser_next（季军赛）槽位与两场的 match_event；
     * 决赛/季军赛均未完赛（winnerId 空），级联到槽位清理为止、不再向下递归
     * （"已完赛才继续递归"的另一半由 restartMatch_shouldClearPropagatedDownstreamBracketState 覆盖）。
     */
    @Test
    void restart_semifinal_shouldCascadeThroughLoserNextAndClearThirdPlaceSlot() throws Exception {
        prepareThirdPlaceBracket();
        matchEventMapper.insert(buildEvent("ev-sf-1", "m-third-sf-1", 1));
        matchEventMapper.insert(buildEvent("ev-third-1", "m-third-place", 1));

        mockMvc.perform(put("/api/v1/matches/{id}/finish", "m-third-sf-1")
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, "m-third-sf-1", "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "left", 3, 0, List.of(
                                        buildGameScore(1, 25, 18, "left"),
                                        buildGameScore(2, 25, 20, "left"),
                                        buildGameScore(3, 25, 15, "left")
                                )))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        assertEquals("p-third-2", matchRecordMapper.selectById("m-third-place").getLeftPlayerId());

        mockMvc.perform(put("/api/v1/matches/{id}/restart", "m-third-sf-1")
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, "m-third-sf-1", "user-creator")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        MatchRecord sf1 = matchRecordMapper.selectById("m-third-sf-1");
        assertEquals(0, sf1.getStatus());
        assertNull(sf1.getWinnerId());
        assertNull(sf1.getGameScores());
        // next（决赛）与 loser_next（季军赛）两条下游链的槽位都必须被清
        assertNull(matchRecordMapper.selectById("m-third-final").getLeftPlayerId());
        MatchRecord thirdPlace = matchRecordMapper.selectById("m-third-place");
        assertNull(thirdPlace.getLeftPlayerId());
        assertEquals(0, thirdPlace.getStatus());
        assertNull(thirdPlace.getWinnerId());
        // 源场与 loser_next 下游的事件均被级联删除
        assertEquals(0, matchEventMapper.selectCount(new QueryWrapper<MatchEvent>().eq("match_id", "m-third-sf-1")));
        assertEquals(0, matchEventMapper.selectCount(new QueryWrapper<MatchEvent>().eq("match_id", "m-third-place")));
    }

    /**
     * 轮空修复回归：轮空自动判胜场（已完结且单侧参赛者缺失）重开后单侧为空，
     * ensureMatchParticipantsReady 会永远拦截再次完赛，且下游槽位已被清空 → 入口拒绝。
     */
    @Test
    void restart_byeMatch_shouldReject() throws Exception {
        prepareMatchWithNextMatch();
        matchRecordMapper.update(null, new UpdateWrapper<MatchRecord>()
                .set("right_player_id", null)
                .set("status", 2)
                .set("winner_id", LEFT_ID)
                .eq("id", MATCH_ID));

        mockMvc.perform(put("/api/v1/matches/{id}/restart", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("轮空场次不支持重开"));
    }

    /** 对照：未完赛的单侧空场（异常数据）不受轮空拦截，保持原 restart 语义 */
    @Test
    void restart_unfinishedMatchWithMissingOpponent_shouldKeepOriginalSemantics() throws Exception {
        prepareMatchWithNextMatch();
        matchRecordMapper.update(null, new UpdateWrapper<MatchRecord>()
                .set("right_player_id", null)
                .eq("id", MATCH_ID));

        mockMvc.perform(put("/api/v1/matches/{id}/restart", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
    }

    private MatchEvent buildEvent(String id, String matchId, int eventSeq) {
        MatchEvent event = new MatchEvent();
        event.setId(id);
        event.setMatchId(matchId);
        event.setEventSeq(eventSeq);
        event.setEventType("score_snapshot");
        event.setGameNo(1);
        event.setLeftScore(3);
        event.setRightScore(2);
        event.setServeSide("left");
        event.setPayloadJson("{}");
        return event;
    }
    @Test
    void finishMatch_thirdPlaceBracket_shouldPropagateLosersAndWaitForBothTerminalMatches() throws Exception {
        prepareThirdPlaceBracket();

        mockMvc.perform(put("/api/v1/matches/{id}/finish", "m-third-sf-1")
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, "m-third-sf-1", "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "left", 3, 0, List.of(
                                        buildGameScore(1, 25, 18, "left"),
                                        buildGameScore(2, 25, 20, "left"),
                                        buildGameScore(3, 25, 15, "left")
                                )))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        MatchRecord finalMatch = matchRecordMapper.selectById("m-third-final");
        MatchRecord thirdPlaceMatch = matchRecordMapper.selectById("m-third-place");
        assertEquals("p-third-1", finalMatch.getLeftPlayerId());
        assertEquals("p-third-2", thirdPlaceMatch.getLeftPlayerId());

        mockMvc.perform(put("/api/v1/matches/{id}/finish", "m-third-sf-2")
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, "m-third-sf-2", "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "right", 0, 3, List.of(
                                        buildGameScore(1, 18, 25, "right"),
                                        buildGameScore(2, 20, 25, "right"),
                                        buildGameScore(3, 15, 25, "right")
                                )))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        finalMatch = matchRecordMapper.selectById("m-third-final");
        thirdPlaceMatch = matchRecordMapper.selectById("m-third-place");
        assertEquals("p-third-4", finalMatch.getRightPlayerId());
        assertEquals("p-third-3", thirdPlaceMatch.getRightPlayerId());

        mockMvc.perform(put("/api/v1/matches/{id}/finish", "m-third-final")
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, "m-third-final", "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "left", 3, 0, List.of(
                                        buildGameScore(1, 25, 18, "left"),
                                        buildGameScore(2, 25, 20, "left"),
                                        buildGameScore(3, 25, 15, "left")
                                )))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        Tournament tournament = tournamentMapper.selectById(TOURNAMENT_ID);
        assertEquals(1, tournament.getStatus());

        mockMvc.perform(put("/api/v1/matches/{id}/finish", "m-third-place")
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, "m-third-place", "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "right", 1, 3, List.of(
                                        buildGameScore(1, 25, 20, "left"),
                                        buildGameScore(2, 20, 25, "right"),
                                        buildGameScore(3, 18, 25, "right"),
                                        buildGameScore(4, 21, 25, "right")
                                )))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        tournament = tournamentMapper.selectById(TOURNAMENT_ID);
        assertEquals(2, tournament.getStatus());
    }

    @Test
    void finishMatch_withRetirement_shouldNotRequireGameScores() throws Exception {
        prepareFinalMatch();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("winnerSide", "right");
        payload.put("leftScore", 0);
        payload.put("rightScore", 3);
        payload.put("leftGameWins", 0);
        payload.put("rightGameWins", 3);
        payload.put("retiredSide", "left");

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        MatchRecord source = matchRecordMapper.selectById(MATCH_ID);
        assertEquals(2, source.getStatus());
        assertEquals("left", source.getRetiredSide());
        assertEquals(RIGHT_ID, source.getWinnerId());
    }

    /**
     * 弃权修复回归：打完至少一局后弃权——记分端契约是胜方局数补满 gamesToWin、
     * gameScores 只保留实际已打完的局（例：五局三胜打完 3 局 2:1 后第 4 局退赛）。
     * 修复前 gameScores.size() 与补满局数不一致，真实弃权提交必 400。
     */
    @Test
    void finishMatch_withRetirementAfterGamesPlayed_shouldAcceptPartialGameScores() throws Exception {
        prepareFinalMatch();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("winnerSide", "left");
        payload.put("leftScore", 50);
        payload.put("rightScore", 38);
        payload.put("leftGameWins", 3);
        payload.put("rightGameWins", 1);
        payload.put("gameScores", List.of(
                buildGameScore(1, 25, 20, "left"),
                buildGameScore(2, 18, 21, "right"),
                buildGameScore(3, 25, 17, "left")
        ));
        payload.put("retiredSide", "right");

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        MatchRecord source = matchRecordMapper.selectById(MATCH_ID);
        assertEquals(2, source.getStatus());
        assertEquals("right", source.getRetiredSide());
        assertEquals(LEFT_ID, source.getWinnerId());
        assertEquals(3, source.getLeftGameWins());
        assertEquals(1, source.getRightGameWins());
    }

    @Test
    void finishMatch_withRetirement_gameScoresExceedingWins_shouldReject() throws Exception {
        prepareFinalMatch();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("winnerSide", "left");
        payload.put("leftScore", 75);
        payload.put("rightScore", 50);
        payload.put("leftGameWins", 3);
        payload.put("rightGameWins", 0);
        payload.put("gameScores", List.of(
                buildGameScore(1, 25, 20, "left"),
                buildGameScore(2, 25, 22, "left"),
                buildGameScore(3, 25, 17, "left"),
                buildGameScore(4, 21, 15, "left")
        ));
        payload.put("retiredSide", "right");

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("各局比分数量与胜局数不符"));
    }

    @Test
    void finishMatch_withRetirement_countedWinsExceedingDeclared_shouldReject() throws Exception {
        prepareFinalMatch();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("winnerSide", "left");
        payload.put("leftScore", 21);
        payload.put("rightScore", 30);
        payload.put("leftGameWins", 3);
        payload.put("rightGameWins", 0);
        payload.put("gameScores", List.of(buildGameScore(1, 20, 25, "right")));
        payload.put("retiredSide", "right");

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("各局胜方与总胜局数不符"));
    }

    @Test
    void finishMatch_withMissingOpponent_shouldReject() throws Exception {
        prepareFinalMatch();
        matchRecordMapper.update(null, new UpdateWrapper<MatchRecord>()
                .set("right_player_id", null)
                .eq("id", MATCH_ID));

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "left", 3, 0, List.of(
                                        buildGameScore(1, 25, 18, "left"),
                                        buildGameScore(2, 25, 20, "left"),
                                        buildGameScore(3, 25, 15, "left")
                                )))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("比赛双方参赛者尚未确定"));
    }

    @Test
    void finishMatch_alreadyFinishedOrRetired_shouldReject() throws Exception {
        prepareFinalMatch();
        MatchRecord match = new MatchRecord();
        match.setId(MATCH_ID);
        match.setStatus(2);
        matchRecordMapper.updateById(match);

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "left", 3, 0, List.of(
                                        buildGameScore(1, 25, 18, "left"),
                                        buildGameScore(2, 25, 20, "left"),
                                        buildGameScore(3, 25, 15, "left")
                                )))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("比赛已结束，无需重复提交"));

        match.setStatus(3);
        matchRecordMapper.updateById(match);

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "left", 3, 0, List.of(
                                        buildGameScore(1, 25, 18, "left"),
                                        buildGameScore(2, 25, 20, "left"),
                                        buildGameScore(3, 25, 15, "left")
                                )))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("比赛已结束，无需重复提交"));
    }

    @Test
    void finishMatch_repeatFinishWithStaleLock_shouldRejectAsAlreadyFinished() throws Exception {
        // F3 回归：已完赛比赛携带失效锁再次完赛，应报 400「比赛已结束」而非被锁校验拦成 403
        prepareFinalMatch();
        MatchRecord match = new MatchRecord();
        match.setId(MATCH_ID);
        match.setStatus(2);
        matchRecordMapper.updateById(match);

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .header("X-Match-Lock-Token", "stale-lock-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "left", 3, 0, List.of(
                                        buildGameScore(1, 25, 18, "left"),
                                        buildGameScore(2, 25, 20, "left"),
                                        buildGameScore(3, 25, 15, "left")
                                )))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("比赛已结束，无需重复提交"));
    }

    @Test
    void finishMatch_negativeGameWins_shouldReject() throws Exception {
        prepareFinalMatch();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("winnerSide", "left");
        payload.put("leftScore", -1); // negative
        payload.put("rightScore", 0);
        payload.put("leftGameWins", -1);
        payload.put("rightGameWins", 0);
        payload.put("gameScores", List.of(
                buildGameScore(1, 25, 20, "left")
        ));

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void finishMatch_wrongWinnerSide_shouldReject() throws Exception {
        prepareFinalMatch();

        // winnerSide=left but right has more game wins
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("winnerSide", "left");
        payload.put("leftScore", 1);
        payload.put("rightScore", 3);
        payload.put("leftGameWins", 1);
        payload.put("rightGameWins", 3);
        payload.put("gameScores", List.of(
                buildGameScore(1, 20, 25, "right"),
                buildGameScore(2, 25, 20, "left"),
                buildGameScore(3, 22, 25, "right"),
                buildGameScore(4, 18, 25, "right")
        ));

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void finishMatch_gameScoreDraw_shouldReject() throws Exception {
        prepareFinalMatch();

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "left", 3, 0, List.of(
                                        buildGameScore(1, 25, 25, "left")  // draw
                                )))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void finishMatch_winnerSideMismatch_shouldReject() throws Exception {
        prepareFinalMatch();

        // Total wins: 3 for left, but one game's winnerSide says right for a left-win game
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("winnerSide", "left");
        payload.put("leftScore", 3);
        payload.put("rightScore", 0);
        payload.put("leftGameWins", 3);
        payload.put("rightGameWins", 0);
        payload.put("gameScores", List.of(
                buildGameScore(1, 25, 20, "left"),
                buildGameScore(2, 25, 20, "left"),
                buildGameScore(3, 25, 18, "right")  // left won this game by score but winnerSide says right
        ));

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void finishMatch_missingGameScores_shouldReject() throws Exception {
        prepareFinalMatch();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("winnerSide", "left");
        payload.put("leftScore", 3);
        payload.put("rightScore", 0);
        payload.put("leftGameWins", 3);
        payload.put("rightGameWins", 0);

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }


    @Test
    void finishMatch_roundRobin_shouldEndTournamentOnlyAfterAllMatchesFinished() throws Exception {
        prepareRoundRobinMatches();

        mockMvc.perform(put("/api/v1/matches/{id}/finish", MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "left", 3, 0, List.of(
                                        buildGameScore(1, 25, 18, "left"),
                                        buildGameScore(2, 25, 20, "left"),
                                        buildGameScore(3, 25, 15, "left")
                                )))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        Tournament tournament = tournamentMapper.selectById(TOURNAMENT_ID);
        assertEquals(1, tournament.getStatus());

        mockMvc.perform(put("/api/v1/matches/{id}/finish", NEXT_MATCH_ID)
                        .header("Authorization", "Bearer token")
                        .with(withMatchLock(matchRecordMapper, NEXT_MATCH_ID, "user-creator"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(buildFinishPayload(
                                "left", 3, 0, List.of(
                                        buildGameScore(1, 25, 18, "left"),
                                        buildGameScore(2, 25, 20, "left"),
                                        buildGameScore(3, 25, 15, "left")
                                )))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        tournament = tournamentMapper.selectById(TOURNAMENT_ID);
        assertEquals(2, tournament.getStatus());
    }

    // ==================== helpers ====================


    private void prepareRoundRobinMatches() {
        Tournament tournament = new Tournament();
        tournament.setId(TOURNAMENT_ID);
        tournament.setName("round-robin-test");
        tournament.setLocation("court");
        tournament.setStatus(1);
        tournament.setSportType(1);
        tournament.setTournamentType(2);
        tournament.setRoundRobinRounds(1);
        tournament.setCurrentStage(0);
        tournament.setKnockoutGenerated(false);
        tournament.setBestOf(5);
        tournament.setGamesToWin(3);
        tournament.setPointsToWin(25);
        tournament.setEnableDeuce(true);
        tournament.setCapPoint(30);
        tournament.setCreatorUserId("user-creator");
        tournament.setFavoriteCount(0);
        tournamentMapper.insert(tournament);
        insertDefaultDivision(tournament);

        Player left = new Player();
        left.setId(LEFT_ID);
        left.setTournamentId(TOURNAMENT_ID);
        left.setDivisionId(TOURNAMENT_ID + "D01");
        left.setName("Left Team");
        playerMapper.insert(left);

        Player right = new Player();
        right.setId(RIGHT_ID);
        right.setTournamentId(TOURNAMENT_ID);
        right.setDivisionId(TOURNAMENT_ID + "D01");
        right.setName("Right Team");
        playerMapper.insert(right);

        Player third = new Player();
        third.setId("p-third");
        third.setTournamentId(TOURNAMENT_ID);
        third.setDivisionId(TOURNAMENT_ID + "D01");
        third.setName("Third Team");
        playerMapper.insert(third);

        MatchRecord firstMatch = new MatchRecord();
        firstMatch.setId(MATCH_ID);
        firstMatch.setTournamentId(TOURNAMENT_ID);
        firstMatch.setDivisionId(TOURNAMENT_ID + "D01");
        firstMatch.setRoundNum(1);
        firstMatch.setMatchIndex(0);
        firstMatch.setStageType(1);
        firstMatch.setLeftPlayerId(LEFT_ID);
        firstMatch.setRightPlayerId(RIGHT_ID);
        firstMatch.setStatus(1);
        matchRecordMapper.insert(firstMatch);

        MatchRecord secondMatch = new MatchRecord();
        secondMatch.setId(NEXT_MATCH_ID);
        secondMatch.setTournamentId(TOURNAMENT_ID);
        secondMatch.setDivisionId(TOURNAMENT_ID + "D01");
        secondMatch.setRoundNum(2);
        secondMatch.setMatchIndex(0);
        secondMatch.setStageType(1);
        secondMatch.setLeftPlayerId(LEFT_ID);
        secondMatch.setRightPlayerId("p-third");
        secondMatch.setStatus(1);
        matchRecordMapper.insert(secondMatch);
    }
    private void prepareMatchWithNextMatch() {
        Tournament tournament = new Tournament();
        tournament.setId(TOURNAMENT_ID);
        tournament.setName("finish-test");
        tournament.setLocation("court");
        tournament.setStatus(1);
        tournament.setSportType(1);
        tournament.setTournamentType(0);
        tournament.setCurrentStage(1);
        tournament.setKnockoutGenerated(true);
        tournament.setBestOf(5);
        tournament.setGamesToWin(3);
        tournament.setPointsToWin(25);
        tournament.setEnableDeuce(true);
        tournament.setCapPoint(30);
        tournament.setCreatorUserId("user-creator");
        tournament.setFavoriteCount(0);
        tournamentMapper.insert(tournament);
        insertDefaultDivision(tournament);

        Player left = new Player();
        left.setId(LEFT_ID);
        left.setTournamentId(TOURNAMENT_ID);
        left.setDivisionId(TOURNAMENT_ID + "D01");
        left.setName("Left Team");
        playerMapper.insert(left);

        Player right = new Player();
        right.setId(RIGHT_ID);
        right.setTournamentId(TOURNAMENT_ID);
        right.setDivisionId(TOURNAMENT_ID + "D01");
        right.setName("Right Team");
        playerMapper.insert(right);

        MatchRecord match = new MatchRecord();
        match.setId(MATCH_ID);
        match.setTournamentId(TOURNAMENT_ID);
        match.setDivisionId(TOURNAMENT_ID + "D01");
        match.setRoundNum(1);
        match.setMatchIndex(0);
        match.setStageType(1);
        match.setLeftPlayerId(LEFT_ID);
        match.setRightPlayerId(RIGHT_ID);
        match.setStatus(1);
        match.setNextMatchId(NEXT_MATCH_ID);
        match.setNextMatchSlot("left");
        matchRecordMapper.insert(match);

        MatchRecord next = new MatchRecord();
        next.setId(NEXT_MATCH_ID);
        next.setTournamentId(TOURNAMENT_ID);
        next.setDivisionId(TOURNAMENT_ID + "D01");
        next.setRoundNum(2);
        next.setMatchIndex(0);
        next.setStageType(1);
        next.setStatus(0);
        matchRecordMapper.insert(next);
    }

    private void prepareFinalMatch() {
        Tournament tournament = new Tournament();
        tournament.setId(TOURNAMENT_ID);
        tournament.setName("final-test");
        tournament.setLocation("court");
        tournament.setStatus(1);
        tournament.setSportType(1);
        tournament.setTournamentType(0);
        tournament.setCurrentStage(1);
        tournament.setKnockoutGenerated(true);
        tournament.setBestOf(5);
        tournament.setGamesToWin(3);
        tournament.setPointsToWin(25);
        tournament.setEnableDeuce(true);
        tournament.setCapPoint(30);
        tournament.setCreatorUserId("user-creator");
        tournament.setFavoriteCount(0);
        tournamentMapper.insert(tournament);
        insertDefaultDivision(tournament);

        Player left = new Player();
        left.setId(LEFT_ID);
        left.setTournamentId(TOURNAMENT_ID);
        left.setDivisionId(TOURNAMENT_ID + "D01");
        left.setName("Left Team");
        playerMapper.insert(left);

        Player right = new Player();
        right.setId(RIGHT_ID);
        right.setTournamentId(TOURNAMENT_ID);
        right.setDivisionId(TOURNAMENT_ID + "D01");
        right.setName("Right Team");
        playerMapper.insert(right);

        MatchRecord match = new MatchRecord();
        match.setId(MATCH_ID);
        match.setTournamentId(TOURNAMENT_ID);
        match.setDivisionId(TOURNAMENT_ID + "D01");
        match.setRoundNum(2);
        match.setMatchIndex(0);
        match.setStageType(1);
        match.setLeftPlayerId(LEFT_ID);
        match.setRightPlayerId(RIGHT_ID);
        match.setStatus(1);
        matchRecordMapper.insert(match);
    }

    private void prepareThirdPlaceBracket() {
        Tournament tournament = new Tournament();
        tournament.setId(TOURNAMENT_ID);
        tournament.setName("third-place-test");
        tournament.setLocation("court");
        tournament.setStatus(1);
        tournament.setSportType(1);
        tournament.setTournamentType(0);
        tournament.setCurrentStage(1);
        tournament.setKnockoutGenerated(true);
        tournament.setKnockoutRounds(2);
        tournament.setThirdPlaceEnabled(true);
        tournament.setBestOf(5);
        tournament.setGamesToWin(3);
        tournament.setPointsToWin(25);
        tournament.setEnableDeuce(true);
        tournament.setCapPoint(30);
        tournament.setCreatorUserId("user-creator");
        tournament.setFavoriteCount(0);
        tournamentMapper.insert(tournament);
        insertDefaultDivision(tournament);

        for (int i = 1; i <= 4; i++) {
            Player player = new Player();
            player.setId("p-third-" + i);
            player.setTournamentId(TOURNAMENT_ID);
            player.setDivisionId(TOURNAMENT_ID + "D01");
            player.setName("Third Player " + i);
            playerMapper.insert(player);
        }

        MatchRecord sf1 = new MatchRecord();
        sf1.setId("m-third-sf-1");
        sf1.setTournamentId(TOURNAMENT_ID);
        sf1.setDivisionId(TOURNAMENT_ID + "D01");
        sf1.setRoundNum(1);
        sf1.setMatchIndex(0);
        sf1.setStageType(1);
        sf1.setLeftPlayerId("p-third-1");
        sf1.setRightPlayerId("p-third-2");
        sf1.setStatus(1);
        sf1.setNextMatchId("m-third-final");
        sf1.setNextMatchSlot("left");
        sf1.setLoserNextMatchId("m-third-place");
        sf1.setLoserNextMatchSlot("left");
        matchRecordMapper.insert(sf1);

        MatchRecord sf2 = new MatchRecord();
        sf2.setId("m-third-sf-2");
        sf2.setTournamentId(TOURNAMENT_ID);
        sf2.setDivisionId(TOURNAMENT_ID + "D01");
        sf2.setRoundNum(1);
        sf2.setMatchIndex(1);
        sf2.setStageType(1);
        sf2.setLeftPlayerId("p-third-3");
        sf2.setRightPlayerId("p-third-4");
        sf2.setStatus(1);
        sf2.setNextMatchId("m-third-final");
        sf2.setNextMatchSlot("right");
        sf2.setLoserNextMatchId("m-third-place");
        sf2.setLoserNextMatchSlot("right");
        matchRecordMapper.insert(sf2);

        MatchRecord finalMatch = new MatchRecord();
        finalMatch.setId("m-third-final");
        finalMatch.setTournamentId(TOURNAMENT_ID);
        finalMatch.setDivisionId(TOURNAMENT_ID + "D01");
        finalMatch.setRoundNum(2);
        finalMatch.setMatchIndex(0);
        finalMatch.setStageType(1);
        finalMatch.setStatus(0);
        matchRecordMapper.insert(finalMatch);

        MatchRecord thirdPlace = new MatchRecord();
        thirdPlace.setId("m-third-place");
        thirdPlace.setTournamentId(TOURNAMENT_ID);
        thirdPlace.setDivisionId(TOURNAMENT_ID + "D01");
        thirdPlace.setRoundNum(2);
        thirdPlace.setMatchIndex(1);
        thirdPlace.setStageType(1);
        thirdPlace.setMatchRole(1);
        thirdPlace.setStatus(0);
        matchRecordMapper.insert(thirdPlace);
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

    private Map<String, Object> buildFinishPayload(String winnerSide, int leftScore, int rightScore,
                                                    List<Map<String, Object>> gameScores) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("winnerSide", winnerSide);
        payload.put("leftScore", leftScore);
        payload.put("rightScore", rightScore);
        payload.put("leftGameWins", leftScore);
        payload.put("rightGameWins", rightScore);
        payload.put("gameScores", gameScores);
        return payload;
    }

    private Map<String, Object> buildGameScore(int gameNo, int leftScore, int rightScore, String winnerSide) {
        Map<String, Object> score = new LinkedHashMap<>();
        score.put("gameNo", gameNo);
        score.put("leftScore", leftScore);
        score.put("rightScore", rightScore);
        score.put("winnerSide", winnerSide);
        return score;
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

}

