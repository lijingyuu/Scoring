package com.scoring.backend.opc;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.MatchEventMapper;
import com.scoring.backend.mapper.MatchLineupConfigMapper;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.MatchReportMetaMapper;
import com.scoring.backend.mapper.MatchThemeConfigMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TeamMatchItemMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentQualificationOverrideMapper;
import com.scoring.backend.mapper.TournamentRankingConfigMapper;
import com.scoring.backend.mapper.TournamentRefereeConfigMapper;
import com.scoring.backend.mapper.TournamentRefereeGrantMapper;
import com.scoring.backend.mapper.TournamentRoundRuleMapper;
import com.scoring.backend.mapper.TournamentTeamMemberMapper;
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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import com.scoring.backend.service.match.IdleSessionService;
import com.scoring.backend.service.match.MatchLockService;
import com.scoring.backend.domain.entity.TournamentTeamMember;
import com.scoring.backend.domain.entity.TournamentRefereeGrant;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 当前已实现的现场摘要专项：只走真实 Controller、Service 和 H2，不模拟现场读接口。 */
@SpringBootTest(classes = ScoringBackendApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:opc_live_lifecycle;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=opc-test-secret"
})
class TournamentLiveLifecycleIntegrationTest {
    private static final String CREATOR_ID = "opc-creator";
    private static final String CREATOR_TOKEN = "opc-creator-token";
    private static final String LOCK_TOKEN = "opc-test-session-token";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private TournamentMapper tournamentMapper;
    @Autowired private TournamentDivisionMapper divisionMapper;
    @Autowired private PlayerMapper playerMapper;
    @Autowired private MatchRecordMapper matchMapper;
    @Autowired private MatchEventMapper eventMapper;
    @Autowired private MatchLineupConfigMapper lineupMapper;
    @Autowired private MatchReportMetaMapper reportMapper;
    @Autowired private MatchThemeConfigMapper themeMapper;
    @Autowired private TeamMatchItemMapper teamItemMapper;
    @Autowired private TournamentRoundRuleMapper roundRuleMapper;
    @Autowired private TournamentRankingConfigMapper rankingMapper;
    @Autowired private TournamentQualificationOverrideMapper qualificationMapper;
    @Autowired private TournamentRefereeConfigMapper refereeConfigMapper;
    @Autowired private TournamentRefereeGrantMapper refereeGrantMapper;
    @Autowired private TournamentTeamMemberMapper memberMapper;
    @Autowired private UserMapper userMapper;

    @MockBean private AuthService authService;

    @BeforeEach
    void setUp() {
        when(authService.verifyToken(anyString())).thenReturn(CREATOR_ID);
        when(authService.verifyToken("guest")).thenReturn("guest");
        qualificationMapper.delete(new QueryWrapper<>());
        eventMapper.delete(new QueryWrapper<>());
        lineupMapper.delete(new QueryWrapper<>());
        reportMapper.delete(new QueryWrapper<>());
        themeMapper.delete(new QueryWrapper<>());
        teamItemMapper.delete(new QueryWrapper<>());
        matchMapper.delete(new QueryWrapper<>());
        roundRuleMapper.delete(new QueryWrapper<>());
        rankingMapper.delete(new QueryWrapper<>());
        refereeGrantMapper.delete(new QueryWrapper<>());
        refereeConfigMapper.delete(new QueryWrapper<>());
        memberMapper.delete(new QueryWrapper<>());
        playerMapper.delete(new QueryWrapper<>());
        divisionMapper.delete(new QueryWrapper<>());
        tournamentMapper.delete(new QueryWrapper<>());
        userMapper.delete(new QueryWrapper<>());

        User creator = new User();
        creator.setId(CREATOR_ID);
        creator.setOpenid("opc-openid-creator");
        creator.setNickname("OPC Creator");
        creator.setProfileCompleted(true);
        userMapper.insert(creator);
    }

    @Test
    void scoreThenSideSwitch_shouldKeepOriginalCoordinatesAndScoreHistory() throws Exception {
        String tournamentId = createTournament(singlesRequest());
        TournamentDivision division = divisionOf(tournamentId);
        MatchRecord match = firstPairedMatch(division.getId());
        acquireLock(match.getId());

        saveEvent(match.getId(), 1, "score_snapshot", "score",
                runtime(7, 4, 1, 0, 2, "right", false, false));
        saveEvent(match.getId(), 2, "side_switch", "manual",
                runtime(7, 4, 1, 0, 2, "right", false, true));

        JsonNode data = readLive(tournamentId, division.getId());
        assertEquals(2, eventMapper.selectCount(new QueryWrapper<>()));
        assertLiveFieldWhitelist(data);
        assertEquals(match.getId(), data.path("matches").get(0).path("matchId").asText());
        assertTrue(data.path("matches").get(0).path("hasScored").asBoolean());
        assertTrue(data.path("matches").get(0).path("locked").asBoolean());
        assertEquals(7, data.path("matches").get(0).path("leftScore").asInt());
        assertEquals(4, data.path("matches").get(0).path("rightScore").asInt());
        assertEquals(1, data.path("matches").get(0).path("leftGameWins").asInt());
        assertEquals(0, data.path("matches").get(0).path("rightGameWins").asInt());
        assertEquals(2, data.path("matches").get(0).path("currentGameNo").asInt());
        assertEquals("right", data.path("matches").get(0).path("serveSide").asText());
        assertEquals("OPC Creator", data.path("matches").get(0).path("refereeName").asText());
        assertEquals("S01", data.path("fixtures").get(0).path("leftName").asText());
        assertEquals("S02", data.path("fixtures").get(0).path("rightName").asText());
    }

    @Test
    void zeroScoreRetirement_shouldMoveFromPendingSettlementToFormalFinish() throws Exception {
        String tournamentId = createTournament(singlesRequest());
        TournamentDivision division = divisionOf(tournamentId);
        MatchRecord match = firstPairedMatch(division.getId());
        acquireLock(match.getId());

        Map<String, Object> retiredRuntime = runtime(0, 0, 0, 2, 1, "left", true, false);
        retiredRuntime.put("retiredSide", "left");
        saveEvent(match.getId(), 1, "score_snapshot", "retire", retiredRuntime);

        assertEquals(409, changeCourt(tournamentId, match.getId(), CREATOR_TOKEN, "{\"courtNo\":3}"));
        JsonNode before = readLive(tournamentId, division.getId());
        assertFalse(before.path("fixtures").get(0).path("finished").asBoolean());
        assertTrue(before.path("matches").get(0).path("matchEnded").asBoolean());
        assertFalse(before.path("matches").get(0).path("hasScored").asBoolean());
        assertTrue(before.path("matches").get(0).path("locked").asBoolean());

        var state = legacyIdle(match.getId(), 50);
        sessionPost("tournaments/" + tournamentId + "/matches/" + match.getId() + "/force-release",
                CREATOR_TOKEN, null, Map.of("version", state.version()), 200);
        Map<String, Object> finish = new LinkedHashMap<>();
        finish.put("winnerSide", "right");
        finish.put("leftScore", 0);
        finish.put("rightScore", 2);
        finish.put("leftGameWins", 0);
        finish.put("rightGameWins", 2);
        finish.put("retiredSide", "left");
        mockMvc.perform(put("/api/v1/matches/{id}/finish", match.getId())
                        .header("Authorization", "Bearer " + CREATOR_TOKEN)
                        .header("X-Match-Lock-Token", LOCK_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(finish)))
                .andExpect(status().isForbidden());
        grant(tournamentId, "replacement", "SCORER");
        assertTrue(sessionPost("matches/" + match.getId() + "/lock", "replacement", null,
                Map.of("lockToken", "replacement-token"), 200).get("success").asBoolean());
        mockMvc.perform(put("/api/v1/matches/{id}/finish", match.getId())
                        .header("Authorization", "Bearer replacement")
                        .header("X-Match-Lock-Token", "replacement-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(finish)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        MatchRecord stored = matchMapper.selectById(match.getId());
        assertEquals(2, stored.getStatus());
        assertNull(stored.getLockReleaseBy());
        assertNull(stored.getLegacyActivityAt());
        assertEquals(stored.getRightPlayerId(), stored.getWinnerId());
        assertEquals("left", stored.getRetiredSide());
        assertNull(stored.getLockToken());
        JsonNode after = readLive(tournamentId, division.getId());
        assertTrue(after.path("fixtures").get(0).path("finished").asBoolean());
        assertEquals(0, after.path("matches").size());
    }

    @Test
    void restart_shouldNotResurrectPreviousScoreRuntimeOrLock() throws Exception {
        String tournamentId = createTournament(singlesRequest());
        TournamentDivision division = divisionOf(tournamentId);
        MatchRecord match = firstPairedMatch(division.getId());
        acquireLock(match.getId());
        saveEvent(match.getId(), 1, "score_snapshot", "score",
                runtime(5, 3, 0, 0, 1, "left", false, false));
        assertEquals(5, readLive(tournamentId, division.getId())
                .path("matches").get(0).path("leftScore").asInt());

        mockMvc.perform(put("/api/v1/matches/{id}/restart", match.getId())
                        .header("Authorization", "Bearer " + CREATOR_TOKEN)
                        .header("X-Match-Lock-Token", LOCK_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        MatchRecord stored = matchMapper.selectById(match.getId());
        assertEquals(0, stored.getStatus());
        assertNull(stored.getLockToken());
        assertEquals(0L, eventMapper.selectCount(new QueryWrapper<>()));
        JsonNode after = readLive(tournamentId, division.getId());
        assertFalse(after.path("fixtures").get(0).path("finished").asBoolean());
        assertEquals(0, after.path("matches").size());

        // 重开前的会话不得把旧局重新写回。
        putEvent(match.getId(), 2, "score_snapshot", "score",
                runtime(6, 3, 0, 0, 1, "left", false, false), 403);
        assertEquals(0L, eventMapper.selectCount(new QueryWrapper<>()));
    }

    @Test
    void liveEndpoint_shouldRejectAnonymousAndUnsupportedTournamentShapes() throws Exception {
        String singlesId = createTournament(singlesRequest());
        String singlesDivisionId = divisionOf(singlesId).getId();
        mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{divisionId}/live", singlesId, singlesDivisionId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        String doublesId = createTournament(doublesRequest());
        mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{divisionId}/live",
                        doublesId, divisionOf(doublesId).getId())
                        .header("Authorization", "Bearer " + CREATOR_TOKEN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        String teamId = createTournament(teamRequest(0, 2));
        mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{divisionId}/live",
                        teamId, divisionOf(teamId).getId())
                        .header("Authorization", "Bearer " + CREATOR_TOKEN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        String volleyballId = createTournament(teamRequest(1, 6));
        mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{divisionId}/live",
                        volleyballId, divisionOf(volleyballId).getId())
                        .header("Authorization", "Bearer " + CREATOR_TOKEN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    private Map<String, Object> singlesRequest() {
        Map<String, Object> request = baseRequest("OPC 单打现场测试");
        request.put("playerCount", 1);
        List<Map<String, Object>> players = new ArrayList<>();
        for (int i = 1; i <= 2; i++) {
            players.add(new LinkedHashMap<>(Map.of("name", "S0" + i, "seed", i)));
        }
        request.put("players", players);
        return request;
    }

    private Map<String, Object> doublesRequest() {
        Map<String, Object> request = baseRequest("OPC 双打拒绝测试");
        request.put("playerCount", 2);
        request.put("players", List.of(
                Map.of("name", "组合甲", "members", List.of("甲一", "甲二")),
                Map.of("name", "组合乙", "members", List.of("乙一", "乙二"))));
        return request;
    }

    private Map<String, Object> teamRequest(int sportType, int membersPerTeam) {
        Map<String, Object> request = baseRequest(sportType == 1 ? "OPC 排球拒绝测试" : "OPC 团体拒绝测试");
        request.put("sportType", sportType);
        request.put("participantType", 1);
        request.put("teamMatchTemplate", sportType == 1 ? 0 : 1);
        List<Map<String, Object>> teams = new ArrayList<>();
        for (int team = 0; team < 2; team++) {
            List<Map<String, Object>> members = new ArrayList<>();
            for (int member = 0; member < membersPerTeam; member++) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", "T" + team + "M" + member);
                if (sportType == 1) {
                    item.put("jerseyNumber", member + 1);
                    item.put("libero", false);
                }
                item.put("captain", member == 0);
                members.add(item);
            }
            teams.add(Map.of("name", "队伍" + team, "seed", team + 1, "members", members));
        }
        request.put("teams", teams);
        if (sportType == 1) {
            request.put("rule", Map.of("bestOf", 5, "gamesToWin", 3, "pointsToWin", 25,
                    "decidingPointsToWin", 15, "enableDeuce", true, "capPoint", 30));
        }
        return request;
    }

    private Map<String, Object> baseRequest(String name) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", name);
        request.put("location", "隔离测试馆");
        request.put("sportType", 0);
        request.put("participantType", 0);
        request.put("tournamentType", 0);
        request.put("rule", Map.of("bestOf", 3, "gamesToWin", 2, "pointsToWin", 21,
                "enableDeuce", true, "capPoint", 30));
        return request;
    }

    private String createTournament(Map<String, Object> request) throws Exception {
        String body = mockMvc.perform(post("/api/v1/tournaments")
                        .header("Authorization", "Bearer " + CREATOR_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.tournamentId").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).path("data").path("tournamentId").asText();
    }

    private TournamentDivision divisionOf(String tournamentId) {
        return divisionMapper.selectList(new QueryWrapper<TournamentDivision>()
                        .eq("tournament_id", tournamentId).orderByAsc("sort_order"))
                .stream().findFirst().orElseThrow();
    }

    private MatchRecord firstPairedMatch(String divisionId) {
        return matchMapper.selectList(new QueryWrapper<MatchRecord>()
                        .eq("division_id", divisionId).orderByAsc("round_num", "match_index"))
                .stream().filter(match -> match.getLeftPlayerId() != null && match.getRightPlayerId() != null)
                .findFirst().orElseThrow();
    }

    private JsonNode sessionPost(String url, String user, String token, Map<String, ?> data, int statusCode)
            throws Exception {
        var request = post("/api/v1/" + url).header("Authorization", "Bearer " + user)
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(data));
        if (token != null) request.header("X-Match-Lock-Token", token);
        var response = mockMvc.perform(request).andExpect(status().is(statusCode)).andReturn().getResponse();
        return objectMapper.readTree(response.getContentAsString()).path("data");
    }

    private void grant(String tournament, String user, String role) {
        var grant = new TournamentRefereeGrant();
        grant.setTournamentId(tournament);
        grant.setUserId(user);
        grant.setGrantRole(role);
        refereeGrantMapper.insert(grant);
        when(authService.verifyToken(user)).thenReturn(user);
    }

    private void setIdle(String id, int seconds) {
        MatchRecord change = new MatchRecord();
        change.setId(id);
        change.setLockExpireTime(LocalDateTime.now().truncatedTo(ChronoUnit.MICROS).plusSeconds(75 - seconds));
        matchMapper.updateById(change);
    }

    @Test
    void releaseWindowHasExactBoundaries() {
        MatchRecord m = new MatchRecord();
        m.setLockSessionVersion("session");
        LocalDateTime start = LocalDateTime.now();
        m.setLockExpireTime(start.plusSeconds(75));
        assertFalse(IdleSessionService.management(m, start.plusSeconds(40).minusNanos(1)).releasable());
        assertTrue(IdleSessionService.management(m, start.plusSeconds(40)).releasable());
        assertTrue(IdleSessionService.management(m, start.plusSeconds(75).minusNanos(1)).releasable());
        assertFalse(IdleSessionService.management(m, start.plusSeconds(75)).releasable());
    }

    @Test
    void adminsCanReleaseCreatorAndOtherAdminsWithoutAffectingNextSession() throws Exception {
        String t = createTournament(singlesRequest());
        String d = divisionOf(t).getId();
        String id = firstPairedMatch(d).getId();
        grant(t, "admin1", "ADMIN");
        grant(t, "admin2", "ADMIN");
        grant(t, "scorer", "SCORER");
        String path = "matches/" + id + "/idle-lock";
        String release = "tournaments/" + t + "/matches/" + id + "/force-release";
        for (String holder : List.of(CREATOR_TOKEN, "admin1")) {
            JsonNode session = sessionPost(path, holder, null, Map.of(), 200);
            String token = session.get("lockToken").asText();
            assertFalse(sessionPost(path, holder, null, Map.of(), 200).get("success").asBoolean());
            setIdle(id, 20);
            var recent = IdleSessionService.management(matchMapper.selectById(id), LocalDateTime.now());
            sessionPost(release, "admin2", null, Map.of("version", recent.version()), 409);
            setIdle(id, 41);
            JsonNode live = readLive(t, d);
            assertFalse(live.toString().contains(token));
            String groups = mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{d}/groups", t, d)
                            .header("Authorization", "Bearer " + CREATOR_TOKEN))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertFalse(groups.contains(token));
            assertFalse(groups.contains("lockSessionVersion"));
            assertFalse(groups.contains("lockActivitySeq"));
            var state = live.path("matches").get(0).get("session");
            assertTrue(state.get("releasable").asBoolean());
            var body = Map.of("version", state.get("version").asText());
            sessionPost(release, "scorer", null, body, 403);
            sessionPost(release, "guest", null, body, 403);
            sessionPost(release, "admin2", null, body, 200);
            sessionPost(path + "/check", holder, token, Map.of(), 403);
            assertFalse(sessionPost(path, holder, token, Map.of(), 200).get("success").asBoolean());
            JsonNode next = sessionPost(path, "scorer", null, Map.of(), 200);
            assertTrue(next.get("success").asBoolean());
            setIdle(id, 45);
            sessionPost(release, "admin2", null, body, 409);
            sessionPost("matches/" + id + "/release", "scorer", null,
                    Map.of("lockToken", next.get("lockToken").asText()), 200);
        }
    }

    @Test
    void heartbeatAndDuplicateActivityNeverExtendIdleSession() throws Exception {
        String t = createTournament(singlesRequest());
        String d = divisionOf(t).getId();
        String id = firstPairedMatch(d).getId();
        String path = "matches/" + id + "/idle-lock";
        String token = sessionPost(path, CREATOR_TOKEN, null, Map.of(), 200).get("lockToken").asText();
        setIdle(id, 42);
        var before = matchMapper.selectById(id);
        var stale = IdleSessionService.management(before, LocalDateTime.now());
        sessionPost("matches/" + id + "/heartbeat", CREATOR_TOKEN, null, Map.of("lockToken", token), 200);
        sessionPost(path + "/check", CREATOR_TOKEN, token, Map.of(), 200);
        assertEquals(before.getLockExpireTime(), matchMapper.selectById(id).getLockExpireTime());
        sessionPost(path + "/check", CREATOR_TOKEN, token, Map.of("sequence", 1), 200);
        assertTrue(matchMapper.selectById(id).getLockExpireTime().isAfter(before.getLockExpireTime()));
        setIdle(id, 45);
        var deadline = matchMapper.selectById(id).getLockExpireTime();
        sessionPost(path + "/check", CREATOR_TOKEN, token, Map.of("sequence", 1), 200);
        assertEquals(deadline, matchMapper.selectById(id).getLockExpireTime());
        sessionPost("tournaments/" + t + "/matches/" + id + "/force-release", CREATOR_TOKEN, null,
                Map.of("version", stale.version()), 409);
        setIdle(id, 75);
        sessionPost(path + "/check", CREATOR_TOKEN, token, Map.of("sequence", 2), 403);
        assertTrue(readLive(t, d).get("matches").isEmpty());
        acquireLock(id);
        assertTrue(readLive(t, d).get("matches").get(0).path("session").path("heartbeat").asBoolean());
    }

    @Test
    void newScoreResetsIdleButReplayAndOldSessionCannotChangeIt() throws Exception {
        String t = createTournament(singlesRequest());
        String d = divisionOf(t).getId();
        String id = firstPairedMatch(d).getId();
        String path = "matches/" + id + "/idle-lock";
        String token = sessionPost(path, CREATOR_TOKEN, null, Map.of(), 200).get("lockToken").asText();
        setIdle(id, 50);
        var score = runtime(1, 0, 0, 0, 1, "left", false, false);
        putEvent(id, 1, "score_snapshot", "score", score, 200, token);
        assertFalse(IdleSessionService.management(matchMapper.selectById(id), LocalDateTime.now()).releasable());
        setIdle(id, 45);
        var deadline = matchMapper.selectById(id).getLockExpireTime();
        putEvent(id, 1, "score_snapshot", "score", score, 200, token);
        assertEquals(deadline, matchMapper.selectById(id).getLockExpireTime());
        var version = readLive(t, d).get("matches").get(0).get("session").get("version").asText();
        sessionPost("tournaments/" + t + "/matches/" + id + "/force-release", CREATOR_TOKEN, null,
                Map.of("version", version), 200);
        assertTrue(sessionPost(path, CREATOR_TOKEN, null, Map.of(), 200).get("success").asBoolean());
        putEvent(id, 2, "score_snapshot", "score", score, 403, token);
        assertEquals(1, readLive(t, d).get("matches").get(0).get("leftScore").asInt());
    }

    private IdleSessionService.Management legacyIdle(String id, int seconds) {
        MatchRecord change = new MatchRecord();
        change.setId(id);
        change.setLegacyActivityAt(LocalDateTime.now().minusSeconds(seconds));
        matchMapper.updateById(change);
        return IdleSessionService.management(matchMapper.selectById(id), LocalDateTime.now());
    }

    private boolean heartbeat(String id, String user, String token) throws Exception {
        return sessionPost("matches/" + id + "/heartbeat", user, null, Map.of("lockToken", token), 200)
                .get("success").asBoolean();
    }

    @Test
    void legacyIdleBoundariesAndHeartbeatExpiry() throws Exception {
        String t = createTournament(doublesRequest());
        String d = divisionOf(t).getId();
        String id = firstPairedMatch(d).getId();
        acquireLock(id);
        MatchRecord m = matchMapper.selectById(id);
        var start = m.getLegacyActivityAt();
        assertFalse(IdleSessionService.management(m, start.plusSeconds(40).minusNanos(1)).releasable());
        assertTrue(IdleSessionService.management(m, start.plusSeconds(40)).releasable());
        assertFalse(MatchLockService.autoReleaseDue(m, start.plusSeconds(180).minusNanos(1)));
        assertTrue(MatchLockService.autoReleaseDue(m, start.plusSeconds(180)));
        var prior = legacyIdle(id, 170);
        assertTrue(heartbeat(id, CREATOR_TOKEN, LOCK_TOKEN));
        assertEquals(prior.version(), readSessions(t, d).get(0).path("session").path("version").asText());
        legacyIdle(id, 180);
        saveEvent(id, 1, "lineup_snapshot", "court_swap", runtime(0, 0, 0, 0, 1, "left", false, false));
        assertTrue(heartbeat(id, CREATOR_TOKEN, LOCK_TOKEN));
        legacyIdle(id, 181);
        assertFalse(heartbeat(id, CREATOR_TOKEN, LOCK_TOKEN));
        assertTrue(readSessions(t, d).isEmpty());
        putEvent(id, 2, "score_snapshot", "score", runtime(1, 0, 0, 0, 1, "left", false, false), 403);
        acquireLock(id);
        setIdle(id, 76);
        assertFalse(heartbeat(id, CREATOR_TOKEN, LOCK_TOKEN));
    }

    private JsonNode readSessions(String t, String d) throws Exception {
        String body = mockMvc.perform(get("/api/v1/tournaments/{t}/divisions/{d}/referee-sessions", t, d)
                .header("Authorization", "Bearer " + CREATOR_TOKEN)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(LOCK_TOKEN) || body.contains("lockReleaseBy") || body.contains("lockedByUserId"));
        return objectMapper.readTree(body).path("data");
    }

    @Test
    void legacyReleaseRejectsStaleConfirmationAndImmediatelyBlocksOldWrites() throws Exception {
        String t = createTournament(singlesRequest());
        String d = divisionOf(t).getId();
        String id = firstPairedMatch(d).getId();
        grant(t, "admin", "ADMIN");
        grant(t, "scorer", "SCORER");
        acquireLock(id);
        String release = "tournaments/" + t + "/matches/" + id + "/force-release";
        var first = Map.of("version", legacyIdle(id, 45).version());
        sessionPost(release, "scorer", null, first, 403);
        sessionPost(release, "guest", null, first, 403);
        sessionPost(release.replace(t, "other"), "admin", null, first, 403);
        sessionPost("matches/" + id + "/idle-lock/check", CREATOR_TOKEN, LOCK_TOKEN, Map.of("sequence", 1), 403);
        var score = runtime(1, 0, 0, 0, 1, "left", false, false);
        saveEvent(id, 1, "score_snapshot", "score", score);
        sessionPost(release, "admin", null, first, 409);
        var second = Map.of("version", legacyIdle(id, 45).version());
        sessionPost(release, "admin", null, first, 409);
        assertFalse(sessionPost(release, "admin", null, second, 200).get("pending").asBoolean());
        assertTrue(readSessions(t, d).isEmpty());
        sessionPost(release, "admin", null, second, 409);
        putEvent(id, 2, "score_snapshot", "score", score, 403);
        assertEquals(1, eventMapper.selectCount(new QueryWrapper<>()));
        assertFalse(heartbeat(id, CREATOR_TOKEN, LOCK_TOKEN));
    }

    @Test
    void immediateHandoverRejectsLateHeartbeatAndRepeatedRelease() throws Exception {
        String t = createTournament(singlesRequest());
        String id = firstPairedMatch(divisionOf(t).getId()).getId();
        grant(t, "a1", "ADMIN");
        grant(t, "a2", "ADMIN");
        String path = "matches/" + id;
        String release = "tournaments/" + t + "/matches/" + id + "/force-release";
        sessionPost(path + "/lock", "a1", null, Map.of("lockToken", LOCK_TOKEN), 200);
        var original = Map.of("version", legacyIdle(id, 51).version());
        sessionPost(release, "a2", null, original, 200);
        assertTrue(sessionPost(path + "/lock", "a2", null, Map.of("lockToken", "other-device"), 200).get("success").asBoolean());
        assertFalse(heartbeat(id, "a1", LOCK_TOKEN));
        assertTrue(heartbeat(id, "a2", "other-device"));
        var next = Map.of("version", legacyIdle(id, 50).version());
        sessionPost(release, "a2", null, original, 409);
        sessionPost(release, "a2", null, next, 200);
        var h5 = sessionPost(path + "/idle-lock", "a1", null, Map.of(), 200);
        assertTrue(h5.get("success").asBoolean());
        assertNull(matchMapper.selectById(id).getLegacyActivityAt());
        assertFalse(heartbeat(id, "a2", "other-device"));
    }

    private Map<String, Object> court(String participant) {
        return Map.of("court", memberMapper.selectList(new QueryWrapper<TournamentTeamMember>()
                .eq("participant_id", participant).orderByAsc("id")).stream().map(TournamentTeamMember::getId).toList());
    }

    @Test
    void volleyballProtectsLineupDraftButStillAllowsManualRelease() throws Exception {
        String t = createTournament(teamRequest(1, 6));
        String d = divisionOf(t).getId();
        MatchRecord match = firstPairedMatch(d);
        String id = match.getId();
        acquireLock(id);
        assertTrue(legacyIdle(id, 210).lineupProtected());
        assertTrue(heartbeat(id, CREATOR_TOKEN, LOCK_TOKEN));
        var body = Map.of("gameNo", 1, "serveSide", "left", "left", court(match.getLeftPlayerId()),
                "right", court(match.getRightPlayerId()));
        for (int i = 0; i < 2; i++) {
            var old = legacyIdle(id, 91);
            mockMvc.perform(put("/api/v1/matches/{id}/lineup-config", id)
                    .header("Authorization", "Bearer " + CREATOR_TOKEN).header("X-Match-Lock-Token", LOCK_TOKEN)
                    .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)))
                    .andExpect(status().isOk());
            var current = readSessions(t, d).get(0).path("session");
            assertFalse(current.path("lineupProtected").asBoolean());
            assertEquals(i == 1, current.get("version").asText().equals(old.version()));
        }
        var next = runtime(0, 0, 1, 0, 2, "left", false, true);
        saveEvent(id, 1, "side_switch", "between_games", next);
        assertTrue(legacyIdle(id, 200).lineupProtected());
        assertTrue(heartbeat(id, CREATOR_TOKEN, LOCK_TOKEN));
        saveEvent(id, 2, "lineup_snapshot", "starting_rotation_adjust", next);
        assertFalse(readSessions(t, d).get(0).path("session").path("releasable").asBoolean());
        assertFalse(legacyIdle(id, 80).lineupProtected());
        saveEvent(id, 3, "side_switch", "between_games", runtime(0, 0, 1, 1, 3, "left", false, false));
        var state = legacyIdle(id, 49);
        assertTrue(state.lineupProtected());
        sessionPost("tournaments/" + t + "/matches/" + id + "/force-release", CREATOR_TOKEN, null,
                Map.of("version", state.version()), 200);
        assertFalse(heartbeat(id, CREATOR_TOKEN, LOCK_TOKEN));
    }

    @Test
    void revokedRequesterCannotExecuteReleaseAndTeamBadmintonIsExcluded() throws Exception {
        String team = createTournament(teamRequest(0, 2));
        String teamId = firstPairedMatch(divisionOf(team).getId()).getId();
        acquireLock(teamId);
        assertNull(matchMapper.selectById(teamId).getLegacyActivityAt());
        String t = createTournament(singlesRequest());
        String d = divisionOf(t).getId();
        String id = firstPairedMatch(d).getId();
        grant(t, "admin", "ADMIN");
        grant(t, "scorer", "SCORER");
        acquireLock(id);
        mockMvc.perform(get("/api/v1/tournaments/{t}/divisions/{d}/referee-sessions", t, d)
                .header("Authorization", "Bearer scorer")).andExpect(status().isBadRequest());
        var prior = legacyIdle(id, 50);
        refereeGrantMapper.delete(new QueryWrapper<TournamentRefereeGrant>().eq("user_id", "admin"));
        sessionPost("tournaments/" + t + "/matches/" + id + "/force-release", "admin", null,
                Map.of("version", prior.version()), 403);
        assertTrue(heartbeat(id, CREATOR_TOKEN, LOCK_TOKEN));
        assertNull(matchMapper.selectById(id).getLockReleaseBy());
        assertEquals(prior.version(), readSessions(t, d).get(0).path("session").get("version").asText());
    }

    @Test
    void concurrentReleaseAndScoreHaveOneConsistentOutcome() throws Exception {
        String t = createTournament(singlesRequest());
        String id = firstPairedMatch(divisionOf(t).getId()).getId();
        acquireLock(id);
        var version = legacyIdle(id, 51).version();
        var gate = new CyclicBarrier(2);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var release = workers.submit(() -> {
                var request = post("/api/v1/tournaments/{t}/matches/{id}/force-release", t, id)
                        .header("Authorization", "Bearer " + CREATOR_TOKEN).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("version", version)));
                gate.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(request).andReturn().getResponse().getStatus();
            });
            var write = workers.submit(() -> {
                var event = Map.of("eventSeq", 1, "eventType", "score_snapshot", "gameNo", 1, "leftScore", 1,
                        "rightScore", 0, "serveSide", "left", "payloadJson", objectMapper.writeValueAsString(Map.of("reason", "score")));
                var request = put("/api/v1/matches/{id}/events", id)
                        .header("Authorization", "Bearer " + CREATOR_TOKEN).header("X-Match-Lock-Token", LOCK_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("events", List.of(event))));
                gate.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(request).andReturn().getResponse().getStatus();
            });
            int result = release.get(10, TimeUnit.SECONDS);
            assertTrue(result == 200 || result == 409);
            boolean retained = result == 409;
            assertEquals(retained ? 200 : 403, write.get(10, TimeUnit.SECONDS));
            assertEquals(retained ? 1L : 0L, eventMapper.selectCount(new QueryWrapper<>()));
            assertEquals(retained, matchMapper.selectById(id).getLockedByUserId() != null);
            assertNull(matchMapper.selectById(id).getLockReleaseBy());
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void courtSupportsDoublesVolleyballAndTeamParents() throws Exception {
        for (var spec : List.of(doublesRequest(), teamRequest(1, 6), teamRequest(0, 2))) {
            String t = createTournament(spec);
            String d = divisionOf(t).getId();
            String id = firstPairedMatch(d).getId();
            assertEquals(200, changeCourt(t, id, CREATOR_TOKEN, "{\"courtNo\":8}"));
            mockMvc.perform(get("/api/v1/tournaments/{t}/divisions/{d}/bracket", t, d)
                    .header("Authorization", "Bearer " + CREATOR_TOKEN))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.matches[0].courtNo").value(8));
            if (Integer.valueOf(2).equals(spec.get("playerCount"))) {
                acquireLock(id);
                saveEvent(id, 1, "score_snapshot", "score", runtime(1,0,0,0,1,"left",false,false));
                assertEquals(409, changeCourt(t, id, CREATOR_TOKEN, "{\"courtNo\":null}"));
                mockMvc.perform(get("/api/v1/tournaments/{t}/divisions/{d}/bracket", t, d)
                        .header("Authorization", "Bearer " + CREATOR_TOKEN))
                        .andExpect(jsonPath("$.data.matches[0].courtLocked").value(true));
                mockMvc.perform(get("/api/v1/matches/{id}/record", id)
                        .header("Authorization", "Bearer " + CREATOR_TOKEN))
                        .andExpect(jsonPath("$.data.courtNo").value(8));
            }
        }
    }

    private int changeCourt(String t, String id, String user, String body) throws Exception {
        return mockMvc.perform(put("/api/v1/tournaments/{t}/matches/{id}/court", t, id)
                .header("Authorization", "Bearer " + user).contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void courtFollowsScoreHistoryAndPreservesPendingRelease() throws Exception {
        String t = createTournament(singlesRequest());
        String d = divisionOf(t).getId();
        String id = firstPairedMatch(d).getId();
        grant(t, "admin", "ADMIN");
        grant(t, "scorer", "SCORER");
        String field = "{\"courtNo\":";
        mockMvc.perform(put("/api/v1/tournaments/{t}/matches/{id}/court", t, id)
                        .contentType(MediaType.APPLICATION_JSON).content(field + "4}"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value(401));
        assertNull(matchMapper.selectById(id).getCourtNo());
        for (String bad : List.of("0", "-1", "1000", "1.5", "\"2\"", "true")) {
            assertEquals(400, changeCourt(t, id, CREATOR_TOKEN, field + bad + "}"));
        }
        assertEquals(400, changeCourt(t, id, CREATOR_TOKEN, "{}"));
        assertEquals(403, changeCourt(t, id, "scorer", field + "3}"));
        assertEquals(403, changeCourt(t, id, "guest", field + "3}"));
        assertEquals(400, changeCourt("other", id, CREATOR_TOKEN, field + "3}"));
        assertEquals(200, changeCourt(t, id, "admin", field + "3}"));
        assertEquals(3, matchMapper.selectById(id).getCourtNo());
        assertTrue(readLive(t, d).path("fixtures").findValues("courtNo").stream().anyMatch(n -> n.asInt() == 3));
        assertEquals(200, changeCourt(t, id, CREATOR_TOKEN, field + "null}"));
        assertNull(matchMapper.selectById(id).getCourtNo());
        acquireLock(id);
        legacyIdle(id, 45);
        MatchRecord before = matchMapper.selectById(id);
        assertEquals(200, changeCourt(t, id, "admin", field + "999}"));
        MatchRecord after = matchMapper.selectById(id);
        assertEquals(before.getLegacyActivityAt(), after.getLegacyActivityAt());
        assertEquals(before.getLockSessionVersion(), after.getLockSessionVersion());
        assertEquals(before.getLockReleaseBy(), after.getLockReleaseBy());
        assertEquals(before.getLockToken(), after.getLockToken());
        assertEquals(before.getLockExpireTime(), after.getLockExpireTime());
        saveEvent(id, 1, "score_snapshot", "score", runtime(1,0,0,0,1,"left",false,false));
        assertEquals(409, changeCourt(t, id, CREATOR_TOKEN, field + "4}"));
        saveEvent(id, 2, "score_snapshot", "undo", runtime(0,0,0,0,1,"left",false,false));
        assertEquals(409, changeCourt(t, id, CREATOR_TOKEN, field + "null}"));
        assertEquals(999, matchMapper.selectById(id).getCourtNo());
    }

    @Test
    void courtAndScoreSerialize() throws Exception {
        String t = createTournament(singlesRequest());
        String id = firstPairedMatch(divisionOf(t).getId()).getId();
        acquireLock(id);
        var barrier = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var write = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return changeCourt(t, id, CREATOR_TOKEN, "{\"courtNo\":7}");
            });
            barrier.await(5, TimeUnit.SECONDS);
            saveEvent(id, 1, "score_snapshot", "score", runtime(1,0,0,0,1,"left",false,false));
            int code = write.get(10, TimeUnit.SECONDS);
            assertTrue(code == 200 || code == 409);
            assertEquals(code == 200 ? Integer.valueOf(7) : null, matchMapper.selectById(id).getCourtNo());
            assertEquals(409, changeCourt(t, id, CREATOR_TOKEN, "{\"courtNo\":8}"));
        } finally {
            pool.shutdownNow();
        }
    }

    private void acquireLock(String matchId) throws Exception {
        mockMvc.perform(post("/api/v1/matches/{id}/lock", matchId)
                        .header("Authorization", "Bearer " + CREATOR_TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("lockToken", LOCK_TOKEN))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.success").value(true));
    }

    private Map<String, Object> runtime(int leftScore, int rightScore, int leftWins, int rightWins,
            int gameNo, String serveSide, boolean ended, boolean swapped) {
        Map<String, Object> runtime = new LinkedHashMap<>();
        runtime.put("leftScore", leftScore);
        runtime.put("rightScore", rightScore);
        runtime.put("leftGameWins", leftWins);
        runtime.put("rightGameWins", rightWins);
        runtime.put("currentGameNo", gameNo);
        runtime.put("serveSide", serveSide);
        runtime.put("matchEnded", ended);
        runtime.put("sidesSwapped", swapped);
        return runtime;
    }

    private void saveEvent(String matchId, int seq, String type, String reason, Map<String, Object> runtime)
            throws Exception {
        putEvent(matchId, seq, type, reason, runtime, 200);
    }

    private void putEvent(String matchId, int seq, String type, String reason, Map<String, Object> runtime,
            int expectedStatus) throws Exception {
        putEvent(matchId, seq, type, reason, runtime, expectedStatus, LOCK_TOKEN);
    }

    private void putEvent(String matchId, int seq, String type, String reason, Map<String, Object> runtime,
            int expectedStatus, String token) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reason", reason);
        payload.put("runtime", runtime);
        payload.put("prevRuntime", null);
        if ("score".equals(reason)) payload.put("scoringSide", "left");
        if ("retire".equals(reason)) payload.put("retiredSide", runtime.get("retiredSide"));
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("eventSeq", seq);
        event.put("eventType", type);
        event.put("gameNo", runtime.get("currentGameNo"));
        event.put("leftScore", runtime.get("leftScore"));
        event.put("rightScore", runtime.get("rightScore"));
        event.put("serveSide", runtime.get("serveSide"));
        event.put("payloadJson", objectMapper.writeValueAsString(payload));
        mockMvc.perform(put("/api/v1/matches/{id}/events", matchId)
                        .header("Authorization", "Bearer " + CREATOR_TOKEN)
                        .header("X-Match-Lock-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("events", List.of(event)))))
                .andExpect(status().is(expectedStatus));
    }

    private JsonNode readLive(String tournamentId, String divisionId) throws Exception {
        String body = mockMvc.perform(get("/api/v1/tournaments/{id}/divisions/{divisionId}/live",
                        tournamentId, divisionId).header("Authorization", "Bearer " + CREATOR_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(LOCK_TOKEN));
        return objectMapper.readTree(body).path("data");
    }

    private void assertLiveFieldWhitelist(JsonNode data) {
        Set<String> root = Set.of("serverTime", "knockoutGenerated", "fixtures", "matches");
        Set<String> fixture = Set.of("matchId", "stageType", "groupNo", "roundNum", "matchRole",
                "leftName", "rightName", "finished", "courtNo");
        Set<String> match = Set.of("matchId", "hasScored", "matchEnded", "locked", "refereeName",
                "currentGameNo", "leftScore", "rightScore", "leftGameWins", "rightGameWins", "serveSide", "lastEventAt", "session");
        Set<String> session = Set.of("version", "idleSeconds", "releasable", "heartbeat", "pending", "lineupProtected");
        data.fieldNames().forEachRemaining(key -> assertTrue(root.contains(key), "现场根响应多出字段：" + key));
        for (JsonNode row : data.path("fixtures")) {
            row.fieldNames().forEachRemaining(key -> assertTrue(fixture.contains(key), "fixture 多出字段：" + key));
        }
        for (JsonNode row : data.path("matches")) {
            row.path("session").fieldNames().forEachRemaining(key -> assertTrue(session.contains(key), key));
            row.fieldNames().forEachRemaining(key -> assertTrue(match.contains(key), "现场场次多出字段：" + key));
        }
    }
}
