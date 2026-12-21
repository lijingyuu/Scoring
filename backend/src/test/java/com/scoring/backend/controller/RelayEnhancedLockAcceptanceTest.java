package com.scoring.backend.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.domain.entity.MatchEvent;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.TeamMatchItem;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentCustomItem;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.domain.entity.TournamentRefereeConfig;
import com.scoring.backend.domain.entity.TournamentRefereeGrant;
import com.scoring.backend.domain.entity.TournamentTeamMember;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.MatchEventMapper;
import com.scoring.backend.mapper.MatchLineupConfigMapper;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.MatchReportMetaMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TeamMatchItemMapper;
import com.scoring.backend.mapper.TournamentCustomItemMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentRefereeConfigMapper;
import com.scoring.backend.mapper.TournamentRefereeGrantMapper;
import com.scoring.backend.mapper.TournamentTeamMemberMapper;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.service.AuthService;
import com.scoring.backend.service.match.IdleSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@SpringBootTest(classes = ScoringBackendApplication.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=${relay.test.url:jdbc:h2:mem:relay_enhanced_lock_acceptance;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE}",
        "spring.datasource.driver-class-name=${relay.test.driver:org.h2.Driver}",
        "spring.datasource.username=${relay.test.username:sa}",
        "spring.datasource.password=",
        "spring.flyway.enabled=${relay.test.flyway:false}",
        "spring.sql.init.mode=${relay.test.init:always}",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret",
        "logging.level.com.scoring.backend.infra.logging.RequestLoggingFilter=warn"
})
class RelayEnhancedLockAcceptanceTest {

    private static final String OWNER = "owner";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MatchRecordMapper matchRecordMapper;
    @Autowired private MatchEventMapper matchEventMapper;
    @Autowired private TeamMatchItemMapper teamMatchItemMapper;
    @Autowired private TournamentTeamMemberMapper teamMemberMapper;
    @Autowired private TournamentRefereeGrantMapper grantMapper;
    @Autowired private TournamentMapper tournamentMapper;
    @Autowired private TournamentDivisionMapper divisionMapper;
    @Autowired private UserMapper userMapper;
    @Autowired private PlayerMapper playerMapper;
    @Autowired private MatchReportMetaMapper reportMetaMapper;
    @Autowired private MatchLineupConfigMapper lineupConfigMapper;
    @Autowired private TournamentCustomItemMapper customItemMapper;
    @Autowired private TournamentRefereeConfigMapper refereeConfigMapper;
    @org.springframework.beans.factory.annotation.Value("${spring.datasource.url}")
    private String datasourceUrl;

    @MockBean private AuthService authService;

    @BeforeEach
    void setUp() {
        assertTrue(datasourceUrl.startsWith("jdbc:h2:mem:relay_enhanced_lock_acceptance;")
                        || datasourceUrl.startsWith("jdbc:mysql://127.0.0.1:39483/relay_settlement?"),
                "接力验收需使用独立测试库");
        matchEventMapper.delete(new QueryWrapper<>());
        teamMatchItemMapper.delete(new QueryWrapper<>());
        matchRecordMapper.delete(new QueryWrapper<>());
        lineupConfigMapper.delete(new QueryWrapper<>());
        reportMetaMapper.delete(new QueryWrapper<>());
        teamMemberMapper.delete(new QueryWrapper<>());
        playerMapper.delete(new QueryWrapper<>());
        grantMapper.delete(new QueryWrapper<>());
        refereeConfigMapper.delete(new QueryWrapper<>());
        customItemMapper.delete(new QueryWrapper<>());
        tournamentMapper.delete(new QueryWrapper<>());
        divisionMapper.delete(new QueryWrapper<>());
        userMapper.delete(new QueryWrapper<>());
        when(authService.verifyToken(anyString())).thenAnswer(inv -> inv.getArgument(0));
        for (String id : List.of(OWNER, "m", "m1", "m2", "r", "r1", "r2", "r3", "r4", "u", "x")) {
            userMapper.insert(buildUser(id));
        }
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

    private static final class HttpResult {
        final int status;
        final JsonNode json;

        HttpResult(int status, JsonNode json) {
            this.status = status;
            this.json = json;
        }

        JsonNode data() {
            return json.path("data");
        }

        String text() {
            return json.toString();
        }
    }

    private HttpResult request(String user, String method, String path, Object body, String lockToken) throws Exception {
        MockHttpServletRequestBuilder builder = switch (method) {
            case "GET" -> get(path);
            case "POST" -> post(path);
            case "PUT" -> put(path);
            default -> throw new IllegalArgumentException("unsupported method " + method);
        };
        builder.header("Authorization", "Bearer " + user);
        if (lockToken != null) builder.header("X-Match-Lock-Token", lockToken);
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON);
            if (body instanceof String raw) builder.content(raw);
            else builder.content(objectMapper.writeValueAsBytes(body));
        }
        var response = mockMvc.perform(builder).andReturn().getResponse();
        String content = response.getContentAsString(StandardCharsets.UTF_8);
        JsonNode json = content == null || content.isBlank()
                ? objectMapper.createObjectNode() : objectMapper.readTree(content);
        return new HttpResult(response.getStatus(), json);
    }

    private HttpResult assertStatus(HttpResult result, int expected) {
        assertEquals(expected, result.status, () -> "expected HTTP " + expected + " but body=" + result.text());
        return result;
    }

    private JsonNode ok(HttpResult result) {
        assertStatus(result, 200);
        assertEquals(0, result.json.path("code").asInt(-1), result::text);
        return result.json.path("data");
    }

    private Map<String, Object> relayCupBody(String label) {
        var teams = new ArrayList<Object>();
        for (int i = 1; i <= 6; i++) {
            var members = new ArrayList<Object>();
            for (int j = 1; j <= 6; j++) {
                members.add(Map.of("name", "T" + i + "P" + j, "captain", j == 1));
            }
            teams.add(Map.of("name", "Team" + i, "members", members));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sportType", 0);
        body.put("participantType", 1);
        body.put("teamMatchTemplate", 2);
        body.put("name", "Relay-" + label + "-" + System.nanoTime());
        body.put("tournamentType", 2);
        body.put("roundRobinRounds", 1);
        body.put("teams", teams);
        body.put("rule", Map.of("bestOf", 1, "gamesToWin", 1, "pointsToWin", 10,
                "enableDeuce", false, "capPoint", 6));
        return body;
    }

    private static final class Cup {
        final String tournamentId;
        final String divisionId;
        final List<MatchRecord> matches;

        Cup(String tournamentId, String divisionId, List<MatchRecord> matches) {
            this.tournamentId = tournamentId;
            this.divisionId = divisionId;
            this.matches = matches;
        }
    }

    private Cup createRelayCup(String user, String label) throws Exception {
        JsonNode data = ok(request(user, "POST", "/api/v1/tournaments", relayCupBody(label), null));
        String tid = data.path("tournamentId").asText();
        List<MatchRecord> matches = matchRecordMapper.selectList(new QueryWrapper<MatchRecord>()
                .eq("tournament_id", tid).orderByAsc("round_num", "id"));
        assertEquals(15, matches.size());
        return new Cup(tid, matches.get(0).getDivisionId(), new ArrayList<>(matches));
    }

    private void grant(String tid, String user, String role) {
        TournamentRefereeGrant grant = new TournamentRefereeGrant();
        grant.setTournamentId(tid);
        grant.setUserId(user);
        grant.setGrantRole(role);
        grantMapper.insert(grant);
    }

    private List<TournamentTeamMember> membersOf(String tid, String participantId) {
        List<TournamentTeamMember> members = teamMemberMapper.selectList(new QueryWrapper<TournamentTeamMember>()
                .eq("tournament_id", tid).eq("participant_id", participantId)
                .orderByAsc("display_order", "id"));
        assertEquals(6, members.size());
        return members;
    }

    private JsonNode lineup(String tid, MatchRecord match, int offset) {
        return lineupWithCodes(List.of("R1", "R2", "R3", "R4", "R5", "R6"),
                membersOf(tid, match.getLeftPlayerId()), membersOf(tid, match.getRightPlayerId()), offset);
    }

    private JsonNode lineupWithCodes(List<String> codes, List<TournamentTeamMember> left,
                                     List<TournamentTeamMember> right, int offset) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < codes.size(); i++) {
            int a = (i + offset) % 6;
            int b = (a + 1) % 6;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("itemCode", codes.get(i));
            item.put("leftMemberIds", List.of(left.get(a).getId(), left.get(b).getId()));
            item.put("rightMemberIds", List.of(right.get(a).getId(), right.get(b).getId()));
            items.add(item);
        }
        return objectMapper.valueToTree(Map.of("items", items));
    }

    private JsonNode customLineup(List<String> codes, List<List<String>> leftPairs, List<List<String>> rightPairs) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (int i = 0; i < codes.size(); i++) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("itemCode", codes.get(i));
            item.put("leftMemberIds", leftPairs.get(i));
            item.put("rightMemberIds", rightPairs.get(i));
            items.add(item);
        }
        return objectMapper.valueToTree(Map.of("items", items));
    }

    private HttpResult saveLineup(String user, String token, String matchId, JsonNode body) throws Exception {
        return request(user, "PUT", "/api/v1/matches/" + matchId + "/team-lineup", body, token);
    }

    private HttpResult lock(String user, String matchId, String token) throws Exception {
        return request(user, "POST", "/api/v1/matches/" + matchId + "/lock", Map.of("lockToken", token), null);
    }

    private HttpResult heartbeat(String user, String matchId, String token) throws Exception {
        return request(user, "POST", "/api/v1/matches/" + matchId + "/heartbeat", Map.of("lockToken", token), null);
    }

    private HttpResult releaseLock(String user, String matchId, String token) throws Exception {
        return request(user, "POST", "/api/v1/matches/" + matchId + "/release", Map.of("lockToken", token), null);
    }

    private HttpResult forceRelease(String user, String tournamentId, String matchId, String version) throws Exception {
        return request(user, "POST",
                "/api/v1/tournaments/" + tournamentId + "/matches/" + matchId + "/force-release",
                Map.of("version", version), null);
    }

    private HttpResult lockStatus(String user, String matchId, String token) throws Exception {
        return request(user, "GET", "/api/v1/matches/" + matchId + "/lock-status", null, token);
    }

    private HttpResult finish(String user, String token, String matchId, Object body) throws Exception {
        return request(user, "PUT", "/api/v1/matches/" + matchId + "/finish", body, token);
    }

    private HttpResult sendEvents(String user, String token, String matchId, Map<String, Object> event) throws Exception {
        return sendEvents(user, token, matchId, List.of(event));
    }

    private HttpResult sendEvents(String user, String token, String matchId,
                                  List<Map<String, Object>> events) throws Exception {
        return request(user, "PUT", "/api/v1/matches/" + matchId + "/events", Map.of("events", events), token);
    }

    private Map<String, Object> relayEvent(int seq, String reason, int gameNo, int left, int right,
                                           boolean pending, boolean matchEnded, Boolean sidesSwapped) throws Exception {
        Map<String, Object> runtime = new LinkedHashMap<>();
        runtime.put("leftScore", left);
        runtime.put("rightScore", right);
        runtime.put("currentSegmentNo", gameNo);
        runtime.put("currentGameNo", gameNo);
        runtime.put("serveSide", "left");
        runtime.put("segmentSwitchPending", pending);
        runtime.put("matchEnded", matchEnded);
        if (sidesSwapped != null) runtime.put("sidesSwapped", sidesSwapped);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reason", reason);
        payload.put("runtime", runtime);
        payload.put("prevRuntime", null);
        if ("score".equals(reason)) payload.put("scoringSide", "left");
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("eventSeq", seq);
        item.put("eventType", "score_snapshot");
        item.put("gameNo", gameNo);
        item.put("leftScore", left);
        item.put("rightScore", right);
        item.put("serveSide", "left");
        item.put("payloadJson", objectMapper.writeValueAsString(payload));
        return item;
    }

    private Map<String, Object> relayEvent(int seq, String reason, int gameNo, int left, int right,
                                           boolean pending, boolean matchEnded) throws Exception {
        return relayEvent(seq, reason, gameNo, left, right, pending, matchEnded, null);
    }

    private JsonNode sessionsData(String user, String tid, String divisionId) throws Exception {
        return ok(request(user, "GET", "/api/v1/tournaments/" + tid + "/divisions/" + divisionId
                + "/referee-sessions", null, null));
    }

    private JsonNode session(String user, String tid, String divisionId, String matchId) throws Exception {
        JsonNode data = sessionsData(user, tid, divisionId);
        for (JsonNode row : data) {
            if (matchId.equals(row.path("matchId").asText())) return row.path("session");
        }
        throw new AssertionError("session not found for " + matchId + " data=" + data);
    }

    private String sessionVersion(String user, String tid, String divisionId, String matchId) throws Exception {
        return session(user, tid, divisionId, matchId).path("version").asText();
    }

    private IdleSessionService.Management management(String matchId) {
        return IdleSessionService.management(matchRecordMapper.selectById(matchId), LocalDateTime.now());
    }

    private void setLegacyIdle(String matchId, int seconds) {
        LocalDateTime activityAt = LocalDateTime.now().minusSeconds(seconds).withNano(0);
        matchRecordMapper.update(null, new UpdateWrapper<MatchRecord>().eq("id", matchId)
                .set("legacy_activity_at", activityAt));
    }

    private void setLease(String matchId, LocalDateTime expire) {
        matchRecordMapper.update(null, new UpdateWrapper<MatchRecord>().eq("id", matchId)
                .set("lock_expire_time", expire));
    }

    private MatchRecord match(String id) {
        return matchRecordMapper.selectById(id);
    }

    private int pendingGame(String id) {
        Integer pending = match(id).getLineupPendingGame();
        return pending == null ? -1 : pending;
    }

    private int itemsCount(String id) {
        return Math.toIntExact(teamMatchItemMapper.selectCount(
                new QueryWrapper<TeamMatchItem>().eq("match_id", id)));
    }

    private int eventCount(String id) {
        return Math.toIntExact(matchEventMapper.selectCount(
                new QueryWrapper<MatchEvent>().eq("match_id", id)));
    }

    private List<Integer> eventSeqs(String id) {
        return matchEventMapper.selectList(new QueryWrapper<MatchEvent>()
                        .eq("match_id", id).orderByAsc("event_seq"))
                .stream().map(MatchEvent::getEventSeq).toList();
    }

    private MatchEvent latestEvent(String id) {
        return matchEventMapper.selectOne(new QueryWrapper<MatchEvent>()
                .eq("match_id", id).orderByDesc("event_seq").last("LIMIT 1"));
    }

    private void assertCleared(String id) {
        MatchRecord m = match(id);
        assertNull(m.getLockedByUserId());
        assertNull(m.getLockToken());
        assertNull(m.getLockExpireTime());
        assertNull(m.getLegacyActivityAt());
        assertNull(m.getLockReleaseBy());
    }

    private void assertLockHeld(String id, String user, String token) {
        MatchRecord m = match(id);
        assertEquals(user, m.getLockedByUserId());
        assertEquals(token, m.getLockToken());
        assertNotNull(m.getLockExpireTime());
    }

    private Map<String, Object> validFinishReq() {
        List<Map<String, Object>> segments = List.of(
                Map.of("gameNo", 1, "leftScore", 10, "rightScore", 3, "winnerSide", "left"),
                Map.of("gameNo", 2, "leftScore", 20, "rightScore", 9, "winnerSide", "left"),
                Map.of("gameNo", 3, "leftScore", 30, "rightScore", 15, "winnerSide", "left"),
                Map.of("gameNo", 4, "leftScore", 40, "rightScore", 22, "winnerSide", "left"),
                Map.of("gameNo", 5, "leftScore", 50, "rightScore", 28, "winnerSide", "left"),
                Map.of("gameNo", 6, "leftScore", 60, "rightScore", 35, "winnerSide", "left"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("winnerSide", "left");
        body.put("leftScore", 60);
        body.put("rightScore", 35);
        body.put("leftGameWins", 1);
        body.put("rightGameWins", 0);
        body.put("gameScores", List.of(Map.of("gameNo", 1, "leftScore", 60, "rightScore", 35,
                "winnerSide", "left")));
        body.put("relaySegmentScores", segments);
        return body;
    }

    private int matchWins(String tid, String participantId) throws Exception {
        JsonNode data = ok(request(OWNER, "GET", "/api/v1/tournaments/" + tid + "/group-standings", null, null));
        for (JsonNode group : data.path("groups")) {
            for (JsonNode row : group.path("standings")) {
                if (participantId.equals(row.path("playerId").asText())) {
                    return row.path("matchWins").asInt();
                }
            }
        }
        throw new AssertionError("standing not found for " + participantId + " data=" + data);
    }

    private void uploadRelayEvents(String user, String token, String id,
                                   List<Map<String, Object>> events) throws Exception {
        for (int i = 0; i < events.size(); i += 20) {
            ok(sendEvents(user, token, id, events.subList(i, Math.min(i + 20, events.size()))));
        }
    }

    // A02
    @Test
    void a02_concurrentFirstLockReentryOtherCourtsAndOwnerCannotPreempt() throws Exception {
        Cup cup = createRelayCup(OWNER, "a02");
        String tid = cup.tournamentId;
        for (String ref : List.of("r1", "r2", "r3", "r4")) grant(tid, ref, "SCORER");
        MatchRecord courtA = cup.matches.get(0);
        MatchRecord courtB = cup.matches.get(1);
        MatchRecord courtC = cup.matches.get(2);

        // R1 首锁后同凭证重入：只续租，不重置版本/空闲时间；O 无法抢占。
        assertTrue(ok(lock("r1", courtB.getId(), "r1-b")).path("success").asBoolean());
        ok(saveLineup("r1", "r1-b", courtB.getId(), lineup(tid, courtB, 0)));
        setLegacyIdle(courtB.getId(), 50);
        MatchRecord beforeReentry = match(courtB.getId());
        JsonNode reentry = ok(lock("r1", courtB.getId(), "r1-b"));
        assertTrue(reentry.path("success").asBoolean());
        assertTrue(reentry.path("sameSession").asBoolean());
        assertFalse(reentry.path("kicked").asBoolean());
        MatchRecord afterReentry = match(courtB.getId());
        assertEquals(beforeReentry.getLegacyActivityAt(), afterReentry.getLegacyActivityAt());
        assertEquals(beforeReentry.getLockSessionVersion(), afterReentry.getLockSessionVersion());
        assertTrue(afterReentry.getLockExpireTime().isAfter(beforeReentry.getLockExpireTime()));
        assertTrue(heartbeat("r1", courtB.getId(), "r1-b").data().path("success").asBoolean());
        JsonNode ownerPreempt = ok(lock(OWNER, courtB.getId(), "owner-b"));
        assertFalse(ownerPreempt.path("success").asBoolean());
        assertLockHeld(courtB.getId(), "r1", "r1-b");
        ok(releaseLock("r1", courtB.getId(), "r1-b"));
        assertCleared(courtB.getId());

        // 另外两场持续计分的同时，B 场 R1/R4 同时首次取锁。
        assertTrue(ok(lock("r2", courtA.getId(), "r2-a")).path("success").asBoolean());
        assertTrue(ok(lock("r3", courtC.getId(), "r3-c")).path("success").asBoolean());
        ok(saveLineup("r2", "r2-a", courtA.getId(), lineup(tid, courtA, 0)));
        ok(saveLineup("r3", "r3-c", courtC.getId(), lineup(tid, courtC, 0)));

        CyclicBarrier three = new CyclicBarrier(3);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> scoringA = pool.submit(() -> {
                three.await(5, TimeUnit.SECONDS);
                for (int seq = 1; seq <= 5; seq++) {
                    assertStatus(sendEvents("r2", "r2-a", courtA.getId(),
                            relayEvent(seq, "score", 1, seq, 0, false, false)), 200);
                    Thread.sleep(5);
                }
                return eventCount(courtA.getId());
            });
            Future<Integer> scoringC = pool.submit(() -> {
                three.await(5, TimeUnit.SECONDS);
                for (int seq = 1; seq <= 5; seq++) {
                    assertStatus(sendEvents("r3", "r3-c", courtC.getId(),
                            relayEvent(seq, "score", 1, seq, 0, false, false)), 200);
                    Thread.sleep(5);
                }
                return eventCount(courtC.getId());
            });

            CyclicBarrier two = new CyclicBarrier(2);
            Future<JsonNode> f1 = pool.submit(() -> {
                two.await(5, TimeUnit.SECONDS);
                return ok(lock("r1", courtB.getId(), "r1-b-first"));
            });
            Future<JsonNode> f4 = pool.submit(() -> {
                two.await(5, TimeUnit.SECONDS);
                return ok(lock("r4", courtB.getId(), "r4-b-first"));
            });
            three.await(5, TimeUnit.SECONDS);
            JsonNode l1 = f1.get(10, TimeUnit.SECONDS);
            JsonNode l4 = f4.get(10, TimeUnit.SECONDS);
            boolean r1Won = l1.path("success").asBoolean();
            boolean r4Won = l4.path("success").asBoolean();
            assertTrue(r1Won ^ r4Won, () -> "exactly one first lock must win: " + l1 + " / " + l4);
            String winner = r1Won ? "r1" : "r4";
            String winnerToken = r1Won ? "r1-b-first" : "r4-b-first";
            String loser = r1Won ? "r4" : "r1";
            String loserToken = r1Won ? "r4-b-first" : "r1-b-first";
            assertFalse(ok(lock(OWNER, courtB.getId(), "owner-b2")).path("success").asBoolean());
            assertFalse(ok(lock(loser, courtB.getId(), loserToken)).path("success").asBoolean());
            assertLockHeld(courtB.getId(), winner, winnerToken);
            assertEquals(0, eventCount(courtB.getId()));

            assertEquals(5, scoringA.get(10, TimeUnit.SECONDS));
            assertEquals(5, scoringC.get(10, TimeUnit.SECONDS));
            assertEquals(5, latestEvent(courtA.getId()).getLeftScore());
            assertEquals(5, latestEvent(courtC.getId()).getLeftScore());
            assertLockHeld(courtA.getId(), "r2", "r2-a");
            assertLockHeld(courtC.getId(), "r3", "r3-c");
            assertFalse(ok(lock(OWNER, courtA.getId(), "owner-a")).path("success").asBoolean());
        } finally {
            pool.shutdownNow();
        }
    }

    // A03
    @Test
    void a03_takeoverOnlyNewCredentialWorksAndCrossMatchTokensRejected() throws Exception {
        Cup cup = createRelayCup(OWNER, "a03");
        String tid = cup.tournamentId;
        grant(tid, "r1", "SCORER");
        grant(tid, "r4", "SCORER");
        MatchRecord match = cup.matches.get(0);
        MatchRecord other = cup.matches.get(1);
        String id = match.getId();
        JsonNode lineupBody = lineup(tid, match, 0);

        assertTrue(ok(lock("r1", id, "r1-dev-a")).path("success").asBoolean());
        JsonNode stA = ok(lockStatus("r1", id, "r1-dev-a"));
        assertTrue(stA.path("locked").asBoolean());
        assertTrue(stA.path("sameToken").asBoolean());
        JsonNode stB = ok(lockStatus("r1", id, "r1-dev-b"));
        assertTrue(stB.path("locked").asBoolean());
        assertFalse(stB.path("sameToken").asBoolean());
        // 取消顶替：不发请求，旧设备仍有效
        assertTrue(heartbeat("r1", id, "r1-dev-a").data().path("success").asBoolean());

        // 确认顶替：同账号新设备接管
        JsonNode takeover = ok(lock("r1", id, "r1-dev-b"));
        assertTrue(takeover.path("success").asBoolean());
        assertFalse(takeover.path("sameSession").asBoolean());
        assertTrue(takeover.path("kicked").asBoolean());
        assertLockHeld(id, "r1", "r1-dev-b");

        assertFalse(heartbeat("r1", id, "r1-dev-a").data().path("success").asBoolean());
        assertTrue(heartbeat("r1", id, "r1-dev-b").data().path("success").asBoolean());
        assertStatus(saveLineup("r1", "r1-dev-a", id, lineupBody), 403);
        assertStatus(sendEvents("r1", "r1-dev-a", id, relayEvent(1, "score", 1, 1, 0, false, false)), 403);
        assertStatus(finish("r1", "r1-dev-a", id, validFinishReq()), 403);
        // 迟到释放不清新锁
        assertStatus(releaseLock("r1", id, "r1-dev-a"), 200);
        assertLockHeld(id, "r1", "r1-dev-b");
        assertTrue(heartbeat("r1", id, "r1-dev-b").data().path("success").asBoolean());
        assertStatus(saveLineup("r1", "r1-dev-b", id, lineupBody), 200);
        assertStatus(sendEvents("r1", "r1-dev-b", id, relayEvent(1, "score", 1, 3, 0, false, false)), 200);
        assertEquals(6, itemsCount(id));
        assertEquals(1, eventCount(id));

        // 交换不同场凭证：两场互不接受对方凭证/锁
        assertTrue(ok(lock("r4", other.getId(), "r4-dev")).path("success").asBoolean());
        assertStatus(saveLineup("r1", "r1-dev-b", other.getId(), lineup(tid, other, 0)), 403);
        assertStatus(sendEvents("r1", "r1-dev-b", other.getId(), relayEvent(1, "score", 1, 1, 0, false, false)), 403);
        assertStatus(sendEvents("r4", "r4-dev", id, relayEvent(2, "score", 1, 4, 0, false, false)), 403);
        assertStatus(finish("r4", "r4-dev", id, validFinishReq()), 403);
        assertLockHeld(other.getId(), "r4", "r4-dev");
        assertLockHeld(id, "r1", "r1-dev-b");
    }

    // A04
    @Test
    void a04_lineupProtectionInvalidSameReplayAndLegalRechange() throws Exception {
        Cup cup = createRelayCup(OWNER, "a04");
        String tid = cup.tournamentId;
        grant(tid, "r1", "SCORER");
        MatchRecord match = cup.matches.get(0);
        String id = match.getId();
        String token = "r1-a04";
        assertTrue(ok(lock("r1", id, token)).path("success").asBoolean());
        assertEquals(1, pendingGame(id));
        setLegacyIdle(id, 210);
        assertTrue(heartbeat("r1", id, token).data().path("success").asBoolean());
        JsonNode protectedSession = session(OWNER, tid, cup.divisionId, id);
        assertTrue(protectedSession.path("lineupProtected").asBoolean());
        assertTrue(protectedSession.path("idleSeconds").asInt() >= 210);
        assertEquals(1, pendingGame(id));
        MatchRecord beforeInvalid = match(id);

        List<TournamentTeamMember> left = membersOf(tid, match.getLeftPlayerId());
        List<TournamentTeamMember> right = membersOf(tid, match.getRightPlayerId());
        List<Map<String, Object>> normalLeft = new ArrayList<>();
        List<Map<String, Object>> normalRight = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            int j = (i + 1) % 6;
            normalLeft.add(Map.of("itemCode", "R" + (i + 1),
                    "leftMemberIds", List.of(left.get(i).getId(), left.get(j).getId()),
                    "rightMemberIds", List.of(right.get(i).getId(), right.get(j).getId())));
        }
        List<String> codes6 = List.of("R1", "R2", "R3", "R4", "R5", "R6");
        List<List<String>> leftPairs = new ArrayList<>();
        List<List<String>> rightPairs = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            int j = (i + 1) % 6;
            leftPairs.add(List.of(left.get(i).getId(), left.get(j).getId()));
            rightPairs.add(List.of(right.get(i).getId(), right.get(j).getId()));
        }

        // 人数错误（缺一段）
        JsonNode wrongCount = lineupWithCodes(List.of("R1", "R2", "R3", "R4", "R5"), left, right, 0);
        assertStatus(saveLineup("r1", token, id, wrongCount), 400);
        // 重复成员
        List<List<String>> duplicateMemberLeft = new ArrayList<>(leftPairs);
        duplicateMemberLeft.set(0, List.of(left.get(0).getId(), left.get(0).getId()));
        assertStatus(saveLineup("r1", token, id,
                customLineup(codes6, duplicateMemberLeft, rightPairs)), 400);
        // 断链
        List<List<String>> brokenLeft = new ArrayList<>(leftPairs);
        brokenLeft.set(2, List.of(left.get(2).getId(), left.get(4).getId()));
        assertStatus(saveLineup("r1", token, id, customLineup(codes6, brokenLeft, rightPairs)), 400);
        // 跨队成员
        List<List<String>> crossTeamLeft = new ArrayList<>(leftPairs);
        crossTeamLeft.set(0, List.of(left.get(0).getId(), right.get(0).getId()));
        assertStatus(saveLineup("r1", token, id, customLineup(codes6, crossTeamLeft, rightPairs)), 400);
        // 缺段（不连续）
        assertStatus(saveLineup("r1", token, id,
                customLineup(List.of("R1", "R2", "R4", "R5", "R6", "R7"), leftPairs, rightPairs)), 400);
        // 重复段号
        assertStatus(saveLineup("r1", token, id,
                customLineup(List.of("R1", "R1", "R2", "R3", "R4", "R5"), leftPairs, rightPairs)), 400);

        assertEquals(0, itemsCount(id));
        assertEquals(1, pendingGame(id));
        assertEquals(beforeInvalid.getLegacyActivityAt(), match(id).getLegacyActivityAt());
        assertEquals(beforeInvalid.getLockSessionVersion(), match(id).getLockSessionVersion());

        // 合法保存退出保护
        JsonNode original = lineup(tid, match, 0);
        assertStatus(saveLineup("r1", token, id, original), 200);
        assertEquals(6, itemsCount(id));
        assertEquals(0, pendingGame(id));
        assertFalse(session(OWNER, tid, cup.divisionId, id).path("lineupProtected").asBoolean());
        setLegacyIdle(id, 50);
        assertTrue(session(OWNER, tid, cup.divisionId, id).path("releasable").asBoolean());

        // 原样重放不刷新
        setLegacyIdle(id, 50);
        LocalDateTime beforeReplay = match(id).getLegacyActivityAt();
        String versionBeforeReplay = management(id).version();
        assertStatus(saveLineup("r1", token, id, original), 200);
        assertEquals(beforeReplay, match(id).getLegacyActivityAt());
        assertEquals(versionBeforeReplay, management(id).version());
        assertEquals(6, itemsCount(id));

        // 数组顺序打乱（段号内容不变）不刷新
        setLegacyIdle(id, 50);
        LocalDateTime beforeShuffle = match(id).getLegacyActivityAt();
        String versionBeforeShuffle = management(id).version();
        ObjectNode shuffled = (ObjectNode) original.deepCopy();
        ArrayNode items = (ArrayNode) shuffled.path("items");
        ArrayNode reversed = objectMapper.createArrayNode();
        for (int i = items.size() - 1; i >= 0; i--) reversed.add(items.get(i));
        shuffled.set("items", reversed);
        assertStatus(saveLineup("r1", token, id, shuffled), 200);
        assertEquals(beforeShuffle, match(id).getLegacyActivityAt());
        assertEquals(versionBeforeShuffle, management(id).version());
        assertEquals(6, itemsCount(id));

        // 合法改序（换旋转起点，段号连续）实质变化并刷新
        setLegacyIdle(id, 50);
        LocalDateTime beforeChange = match(id).getLegacyActivityAt();
        String versionBeforeChange = management(id).version();
        assertStatus(saveLineup("r1", token, id, lineup(tid, match, 1)), 200);
        assertTrue(match(id).getLegacyActivityAt().isAfter(beforeChange));
        assertNotEquals(versionBeforeChange, management(id).version());
        assertEquals(0, pendingGame(id));
        assertEquals(6, itemsCount(id));
    }

    // A05
    @Test
    void a05_allFiveSegmentWaitsProtectAndLostConfirmationAppliesOnce() throws Exception {
        Cup cup = createRelayCup(OWNER, "a05");
        String tid = cup.tournamentId;
        grant(tid, "r1", "SCORER");
        MatchRecord match = cup.matches.get(0);
        String id = match.getId();
        String token = "r1-a05";
        assertTrue(ok(lock("r1", id, token)).path("success").asBoolean());
        assertStatus(saveLineup("r1", token, id, lineup(tid, match, 0)), 200);
        int seq = 0;
        for (int g = 1; g <= 5; g++) {
            int left = 10 * g;
            int right = g;
            boolean swapped = g % 2 == 1;
            seq++;
            Map<String, Object> end = relayEvent(seq, "score", g, left, right, true, false, swapped);
            assertStatus(sendEvents("r1", token, id, end), 200);
            assertEquals(g + 1, pendingGame(id));
            JsonNode waiting = session(OWNER, tid, cup.divisionId, id);
            assertTrue(waiting.path("lineupProtected").asBoolean());
            setLegacyIdle(id, 220);
            assertTrue(heartbeat("r1", id, token).data().path("success").asBoolean());
            assertTrue(session(OWNER, tid, cup.divisionId, id).path("lineupProtected").asBoolean());
            assertEquals(g + 1, pendingGame(id));
            MatchEvent latest = latestEvent(id);
            assertEquals(left, latest.getLeftScore());
            assertEquals(right, latest.getRightScore());
            JsonNode runtime = objectMapper.readTree(latest.getPayloadJson()).path("runtime");
            assertEquals(swapped, runtime.path("sidesSwapped").asBoolean());

            // 换段确认（丢响应后重发）
            setLegacyIdle(id, 50);
            seq++;
            String confirmReason = g % 2 == 1 ? "side_switch" : "segment_continue";
            Map<String, Object> confirm = relayEvent(seq, confirmReason, g + 1, left, right, false, false);
            assertStatus(sendEvents("r1", token, id, confirm), 200);
            assertEquals(0, pendingGame(id));
            assertFalse(session(OWNER, tid, cup.divisionId, id).path("lineupProtected").asBoolean());
            assertTrue(match(id).getLegacyActivityAt().isAfter(LocalDateTime.now().minusSeconds(5)));
            MatchEvent afterConfirm = latestEvent(id);
            assertEquals(left, afterConfirm.getLeftScore());
            assertEquals(right, afterConfirm.getRightScore());

            setLegacyIdle(id, 50);
            LocalDateTime beforeResend = match(id).getLegacyActivityAt();
            int countBeforeResend = eventCount(id);
            assertStatus(sendEvents("r1", token, id, confirm), 200);
            assertEquals(countBeforeResend, eventCount(id));
            assertEquals(0, pendingGame(id));
            assertEquals(beforeResend, match(id).getLegacyActivityAt());
            assertFalse(session(OWNER, tid, cup.divisionId, id).path("lineupProtected").asBoolean());
            assertEquals(left, latestEvent(id).getLeftScore());
            assertEquals(right, latestEvent(id).getRightScore());
        }
        assertEquals(10, eventCount(id));
        assertEquals(0, pendingGame(id));
    }

    // A06
    @Test
    void a06_undoSegmentReopenBackfillBatchOrderAndFinalEnd() throws Exception {
        Cup cup = createRelayCup(OWNER, "a06");
        String tid = cup.tournamentId;
        grant(tid, "r1", "SCORER");
        MatchRecord match = cup.matches.get(0);
        String id = match.getId();
        String token = "r1-a06";
        assertTrue(ok(lock("r1", id, token)).path("success").asBoolean());
        assertStatus(saveLineup("r1", token, id, lineup(tid, match, 0)), 200);

        assertStatus(sendEvents("r1", token, id, relayEvent(1, "score", 1, 10, 3, true, false)), 200);
        assertEquals(2, pendingGame(id));
        assertTrue(session(OWNER, tid, cup.divisionId, id).path("lineupProtected").asBoolean());
        assertStatus(sendEvents("r1", token, id, relayEvent(2, "undo", 1, 9, 3, false, false)), 200);
        assertEquals(0, pendingGame(id));
        assertFalse(session(OWNER, tid, cup.divisionId, id).path("lineupProtected").asBoolean());
        assertStatus(sendEvents("r1", token, id, relayEvent(3, "score", 1, 10, 3, true, false)), 200);
        assertEquals(2, pendingGame(id));
        assertStatus(sendEvents("r1", token, id, relayEvent(4, "segment_continue", 2, 10, 3, false, false)), 200);
        assertEquals(0, pendingGame(id));
        assertStatus(sendEvents("r1", token, id, relayEvent(5, "score", 2, 20, 5, true, false)), 200);
        assertEquals(3, pendingGame(id));
        assertStatus(sendEvents("r1", token, id, relayEvent(6, "undo", 1, 9, 3, false, false)), 200);
        assertEquals(0, pendingGame(id));

        // 同批段末与确认
        assertStatus(sendEvents("r1", token, id, List.of(
                relayEvent(7, "score", 1, 10, 3, true, false),
                relayEvent(8, "segment_continue", 2, 10, 3, false, false))), 200);
        assertEquals(0, pendingGame(id));
        assertEquals(8, eventCount(id));

        // 倒序批次：服务端按 seq 排序处理，最终状态取较大 seq
        assertStatus(sendEvents("r1", token, id, List.of(
                relayEvent(10, "segment_continue", 3, 20, 5, false, false),
                relayEvent(9, "score", 2, 20, 5, true, false))), 200);
        assertEquals(0, pendingGame(id));
        assertEquals(10, eventCount(id));

        // 新状态进入等待后，旧事件重传与缺号回填都不能覆盖新状态/刷新业务时间
        assertStatus(sendEvents("r1", token, id, relayEvent(12, "score", 3, 30, 9, true, false)), 200);
        assertEquals(4, pendingGame(id));
        setLegacyIdle(id, 50);
        LocalDateTime beforeOldReplay = match(id).getLegacyActivityAt();
        assertStatus(sendEvents("r1", token, id, relayEvent(6, "undo", 1, 9, 3, false, false)), 200);
        assertEquals(4, pendingGame(id));
        assertEquals(beforeOldReplay, match(id).getLegacyActivityAt());

        // 缺号 seq11 回填：新插入但低于原水位，不改状态、不刷业务时间
        setLegacyIdle(id, 50);
        LocalDateTime beforeBackfill = match(id).getLegacyActivityAt();
        assertStatus(sendEvents("r1", token, id, relayEvent(11, "score", 2, 20, 5, false, false)), 200);
        assertEquals(4, pendingGame(id));
        assertEquals(beforeBackfill, match(id).getLegacyActivityAt());
        assertTrue(eventSeqs(id).contains(11));

        assertStatus(sendEvents("r1", token, id, relayEvent(13, "segment_continue", 4, 30, 9, false, false)), 200);
        assertEquals(0, pendingGame(id));

        // 终场不永久保护
        assertStatus(sendEvents("r1", token, id, relayEvent(14, "score", 6, 60, 35, true, true)), 200);
        assertEquals(0, pendingGame(id));
        assertFalse(session(OWNER, tid, cup.divisionId, id).path("lineupProtected").asBoolean());
        setLegacyIdle(id, 181);
        assertFalse(heartbeat("r1", id, token).data().path("success").asBoolean());
        assertCleared(id);
        assertEquals(14, eventCount(id));
        assertEquals(60, latestEvent(id).getLeftScore());
        assertEquals(35, latestEvent(id).getRightScore());
    }

    // A07
    @Test
    void a07_idleBoundariesRefreshOnlyByValidAction() throws Exception {
        Cup cup = createRelayCup(OWNER, "a07");
        String tid = cup.tournamentId;
        grant(tid, "r1", "SCORER");
        MatchRecord match = cup.matches.get(0);
        String id = match.getId();
        String token = "r1-a07";
        assertTrue(ok(lock("r1", id, token)).path("success").asBoolean());
        assertStatus(saveLineup("r1", token, id, lineup(tid, match, 0)), 200);

        // 179 秒不早放；180 秒首次合法心跳失败并释锁；181 秒同样失败
        setLegacyIdle(id, 179);
        assertTrue(heartbeat("r1", id, token).data().path("success").asBoolean());
        assertLockHeld(id, "r1", token);
        setLegacyIdle(id, 180);
        assertFalse(heartbeat("r1", id, token).data().path("success").asBoolean());
        assertCleared(id);
        assertStatus(sendEvents("r1", token, id, relayEvent(1, "score", 1, 1, 0, false, false)), 403);

        assertTrue(ok(lock("r1", id, "r1-a07-2")).path("success").asBoolean());
        assertStatus(saveLineup("r1", "r1-a07-2", id, lineup(tid, match, 0)), 200);
        setLegacyIdle(id, 181);
        assertFalse(heartbeat("r1", id, "r1-a07-2").data().path("success").asBoolean());
        assertCleared(id);

        // 重连后先验证查询/心跳/重传不刷新业务时间
        String token3 = "r1-a07-3";
        assertTrue(ok(lock("r1", id, token3)).path("success").asBoolean());
        assertStatus(saveLineup("r1", token3, id, lineup(tid, match, 0)), 200);
        Map<String, Object> firstEvent = relayEvent(1, "score", 1, 1, 0, false, false);
        assertStatus(sendEvents("r1", token3, id, firstEvent), 200);
        setLegacyIdle(id, 50);
        LocalDateTime atFrozen = match(id).getLegacyActivityAt();
        LocalDateTime leaseBeforeHeartbeat = match(id).getLockExpireTime();
        assertStatus(request("r1", "GET", "/api/v1/matches/" + id + "/record", null, null), 200);
        assertStatus(lockStatus("r1", id, token3), 200);
        assertStatus(request(OWNER, "GET", "/api/v1/tournaments/" + tid + "/divisions/"
                + cup.divisionId + "/referee-sessions", null, null), 200);
        assertTrue(heartbeat("r1", id, token3).data().path("success").asBoolean());
        assertStatus(sendEvents("r1", token3, id, firstEvent), 200);
        assertEquals(atFrozen, match(id).getLegacyActivityAt());
        assertTrue(match(id).getLockExpireTime().isAfter(leaseBeforeHeartbeat));
        assertEquals(1, eventCount(id));

        // 得分、撤销、换边、继续四种动作都刷新
        String[] reasons = {"undo", "score", "side_switch", "segment_continue"};
        int seq = 1;
        for (String reason : reasons) {
            seq++;
            setLegacyIdle(id, 50);
            LocalDateTime before = match(id).getLegacyActivityAt();
            assertStatus(sendEvents("r1", token3, id, relayEvent(seq, reason, 1, seq, 0, false, false)), 200);
            assertTrue(match(id).getLegacyActivityAt().isAfter(before), reason);
            assertTrue(match(id).getLegacyActivityAt().isAfter(LocalDateTime.now().minusSeconds(5)), reason);
        }
        assertEquals(5, eventCount(id));
    }

    // A08
    @Test
    void a08_leaseBoundariesAcrossThreeStatesAndTakeoverRestoresState() throws Exception {
        Cup cup = createRelayCup(OWNER, "a08");
        String tid = cup.tournamentId;
        grant(tid, "r1", "SCORER");
        grant(tid, "r4", "SCORER");
        for (int state = 0; state < 3; state++) {
            MatchRecord match = cup.matches.get(state);
            String id = match.getId();
            String oldToken = "old-" + state;
            assertTrue(ok(lock("r1", id, oldToken)).path("success").asBoolean());
            int expectedPending;
            if (state == 0) {
                expectedPending = 1;
            } else if (state == 1) {
                assertStatus(saveLineup("r1", oldToken, id, lineup(tid, match, 0)), 200);
                assertStatus(sendEvents("r1", oldToken, id, relayEvent(1, "score", 1, 10, 3, true, false)), 200);
                expectedPending = 2;
            } else {
                assertStatus(saveLineup("r1", oldToken, id, lineup(tid, match, 0)), 200);
                assertStatus(sendEvents("r1", oldToken, id, relayEvent(1, "score", 1, 10, 3, false, false)), 200);
                expectedPending = 0;
            }
            assertEquals(expectedPending, pendingGame(id));
            // 末次成功心跳
            assertTrue(heartbeat("r1", id, oldToken).data().path("success").asBoolean());

            // 末次成功心跳后 74 秒：仍可续租
            setLease(id, LocalDateTime.now().plusSeconds(1));
            assertTrue(heartbeat("r1", id, oldToken).data().path("success").asBoolean(), "state " + state);
            assertTrue(match(id).getLockExpireTime().isAfter(LocalDateTime.now().plusSeconds(60)));
            // 75 秒：过期边界，心跳失败且不续租
            LocalDateTime at75 = LocalDateTime.now().minusNanos(1_000_000);
            setLease(id, at75);
            LocalDateTime stored75 = match(id).getLockExpireTime();
            assertFalse(heartbeat("r1", id, oldToken).data().path("success").asBoolean(), "state " + state);
            assertEquals(stored75, match(id).getLockExpireTime());
            assertTrue(stored75.isBefore(LocalDateTime.now()));
            // 76 秒：仍失败
            LocalDateTime at76 = LocalDateTime.now().minusSeconds(1);
            setLease(id, at76);
            LocalDateTime stored76 = match(id).getLockExpireTime();
            assertFalse(heartbeat("r1", id, oldToken).data().path("success").asBoolean(), "state " + state);
            assertEquals(stored76, match(id).getLockExpireTime());
            assertTrue(stored76.isBefore(LocalDateTime.now()));
            assertStatus(sendEvents("r1", oldToken, id, relayEvent(2, "score", 1, 99, 0, false, false)), 403);
            if (state == 0) {
                assertStatus(saveLineup("r1", oldToken, id, lineup(tid, match, 0)), 403);
            }

            // 过期后 R4 接场恢复最后已同步状态
            String newToken = "new-" + state;
            assertTrue(ok(lock("r4", id, newToken)).path("success").asBoolean(), "takeover state " + state);
            assertLockHeld(id, "r4", newToken);
            assertEquals(expectedPending, pendingGame(id));
            JsonNode restored = session(OWNER, tid, cup.divisionId, id);
            assertEquals(expectedPending > 0, restored.path("lineupProtected").asBoolean());
            if (state > 0) {
                assertEquals(10, latestEvent(id).getLeftScore());
                assertEquals(3, latestEvent(id).getRightScore());
            }
            assertTrue(heartbeat("r4", id, newToken).data().path("success").asBoolean());
            assertFalse(heartbeat("r1", id, oldToken).data().path("success").asBoolean());
            if (state == 0) {
                assertStatus(saveLineup("r4", newToken, id, lineup(tid, match, 0)), 200);
                assertEquals(0, pendingGame(id));
                assertFalse(session(OWNER, tid, cup.divisionId, id).path("lineupProtected").asBoolean());
            } else if (state == 1) {
                assertStatus(sendEvents("r4", newToken, id,
                        relayEvent(2, "segment_continue", 2, 10, 3, false, false)), 200);
                assertEquals(0, pendingGame(id));
                assertFalse(session(OWNER, tid, cup.divisionId, id).path("lineupProtected").asBoolean());
            } else {
                assertStatus(sendEvents("r4", newToken, id, relayEvent(2, "score", 1, 5, 0, false, false)), 200);
                assertEquals(5, latestEvent(id).getLeftScore());
                assertEquals(2, eventCount(id));
            }
        }
    }

    // A09
    @Test
    void a09_releaseAuthorizationBoundariesFinishedAndPreservesData() throws Exception {
        Cup cup = createRelayCup(OWNER, "a09");
        String tid = cup.tournamentId;
        String divisionId = cup.divisionId;
        grant(tid, "m", "ADMIN");
        grant(tid, "r", "SCORER");
        Cup other = createRelayCup("x", "a09-other");
        MatchRecord match = cup.matches.get(0);
        String id = match.getId();
        String token = "r-tok";
        assertTrue(ok(lock("r", id, token)).path("success").asBoolean());
        assertStatus(saveLineup("r", token, id, lineup(tid, match, 0)), 200);
        assertStatus(sendEvents("r", token, id, relayEvent(1, "score", 1, 7, 0, false, false)), 200);
        assertTrue(heartbeat("r", id, token).data().path("success").asBoolean());

        setLegacyIdle(id, 39);
        String v39 = sessionVersion(OWNER, tid, divisionId, id);
        assertStatus(forceRelease(OWNER, tid, id, v39), 409);
        assertStatus(forceRelease(OWNER, tid, id, ""), 409);
        assertStatus(forceRelease(OWNER, other.tournamentId, id, v39), 403);
        assertLockHeld(id, "r", token);

        setLegacyIdle(id, 40);
        String v40 = sessionVersion(OWNER, tid, divisionId, id);
        assertStatus(forceRelease(OWNER, tid, id, v39), 409);
        MatchRecord beforeDenied = match(id);
        for (String user : List.of("r", "u", "x")) {
            assertStatus(forceRelease(user, tid, id, v40), 403);
        }
        MatchRecord afterDenied = match(id);
        assertEquals(beforeDenied.getLockedByUserId(), afterDenied.getLockedByUserId());
        assertEquals(beforeDenied.getLockToken(), afterDenied.getLockToken());
        assertEquals(beforeDenied.getLegacyActivityAt(), afterDenied.getLegacyActivityAt());
        assertEquals(beforeDenied.getLockExpireTime(), afterDenied.getLockExpireTime());
        assertNull(afterDenied.getLockReleaseBy());
        assertEquals(v40, sessionVersion(OWNER, tid, divisionId, id));

        // O 在 40 秒正确释放
        JsonNode released = ok(forceRelease(OWNER, tid, id, v40));
        assertFalse(released.path("pending").asBoolean());
        assertCleared(id);
        MatchRecord afterRelease = match(id);
        assertEquals(match.getLeftPlayerId(), afterRelease.getLeftPlayerId());
        assertEquals(match.getRightPlayerId(), afterRelease.getRightPlayerId());
        assertEquals(6, itemsCount(id));
        assertEquals(1, eventCount(id));
        assertEquals(7, latestEvent(id).getLeftScore());
        assertFalse(heartbeat("r", id, token).data().path("success").asBoolean());
        assertStatus(sendEvents("r", token, id, relayEvent(2, "score", 1, 8, 0, false, false)), 403);
        assertStatus(forceRelease(OWNER, tid, id, v40), 409);

        // 重新执裁至 41 秒，M 释放
        String token2 = "r-tok-2";
        assertTrue(ok(lock("r", id, token2)).path("success").asBoolean());
        assertStatus(sendEvents("r", token2, id, relayEvent(2, "score", 1, 8, 0, false, false)), 200);
        setLegacyIdle(id, 41);
        String v41 = sessionVersion(OWNER, tid, divisionId, id);
        JsonNode releasedByM = ok(forceRelease("m", tid, id, v41));
        assertFalse(releasedByM.path("pending").asBoolean());
        assertCleared(id);
        assertEquals(2, eventCount(id));
        assertEquals(8, latestEvent(id).getLeftScore());

        // 已完赛场拒绝
        MatchRecord finishedMatch = cup.matches.get(1);
        String fid = finishedMatch.getId();
        assertTrue(ok(lock("r", fid, "r-fin")).path("success").asBoolean());
        assertStatus(saveLineup("r", "r-fin", fid, lineup(tid, finishedMatch, 0)), 200);
        uploadRelayEvents("r", "r-fin", fid, RelayScoringFixture.leftWins60To35(objectMapper));
        assertStatus(finish("r", "r-fin", fid, validFinishReq()), 200);
        assertEquals(2, match(fid).getStatus());
        assertStatus(forceRelease(OWNER, tid, fid, v41), 409);
    }

    // A10
    @Test
    void a10_staleConfirmationAndConcurrentAdminRelease() throws Exception {
        Cup cup = createRelayCup(OWNER, "a10");
        String tid = cup.tournamentId;
        String divisionId = cup.divisionId;
        grant(tid, "m1", "ADMIN");
        grant(tid, "m2", "ADMIN");
        grant(tid, "r1", "SCORER");
        grant(tid, "r4", "SCORER");
        MatchRecord match = cup.matches.get(0);
        String id = match.getId();
        String token = "r1-a10";
        assertTrue(ok(lock("r1", id, token)).path("success").asBoolean());
        assertStatus(saveLineup("r1", token, id, lineup(tid, match, 0)), 200);
        assertStatus(sendEvents("r1", token, id, relayEvent(1, "score", 1, 5, 0, false, false)), 200);

        setLegacyIdle(id, 42);
        String oldVersion = sessionVersion(OWNER, tid, divisionId, id);
        assertStatus(sendEvents("r1", token, id, relayEvent(2, "score", 1, 6, 0, false, false)), 200);
        assertNotEquals(oldVersion, management(id).version());
        setLegacyIdle(id, 41);
        String freshVersion = sessionVersion(OWNER, tid, divisionId, id);
        assertNotEquals(oldVersion, freshVersion);
        assertStatus(forceRelease("m1", tid, id, oldVersion), 409);
        assertTrue(heartbeat("r1", id, token).data().path("success").asBoolean());
        assertLockHeld(id, "r1", token);

        CyclicBarrier gate = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        int s1;
        int s2;
        try {
            Future<HttpResult> f1 = pool.submit(() -> {
                gate.await(5, TimeUnit.SECONDS);
                return forceRelease("m1", tid, id, freshVersion);
            });
            Future<HttpResult> f2 = pool.submit(() -> {
                gate.await(5, TimeUnit.SECONDS);
                return forceRelease("m2", tid, id, freshVersion);
            });
            s1 = f1.get(10, TimeUnit.SECONDS).status;
            s2 = f2.get(10, TimeUnit.SECONDS).status;
        } finally {
            pool.shutdownNow();
        }
        assertTrue((s1 == 200 && s2 == 409) || (s1 == 409 && s2 == 200),
                () -> "same version must release at most once, got " + s1 + "/" + s2);
        assertCleared(id);
        assertStatus(forceRelease("m1", tid, id, freshVersion), 409);

        // 无误放新会话
        String newToken = "r4-a10";
        assertTrue(ok(lock("r4", id, newToken)).path("success").asBoolean());
        assertLockHeld(id, "r4", newToken);
        assertStatus(forceRelease("m2", tid, id, freshVersion), 409);
        assertTrue(heartbeat("r4", id, newToken).data().path("success").asBoolean());
        assertLockHeld(id, "r4", newToken);
    }

    // A11
    @Test
    void a11_releaseRacesWithAllActionTypesAreSerializable() throws Exception {
        final class Feeder {
            Cup current;
            int idx = 0;
            int cups = 0;

            record Fx(String tid, String divisionId, MatchRecord match) {
            }

            Fx next() throws Exception {
                if (current == null || idx >= current.matches.size()) {
                    current = createRelayCup(OWNER, "a11-" + (++cups));
                    grant(current.tournamentId, "r1", "SCORER");
                    grant(current.tournamentId, "r4", "SCORER");
                    idx = 0;
                }
                return new Fx(current.tournamentId, current.divisionId, current.matches.get(idx++));
            }
        }
        Feeder feeder = new Feeder();
        Map<String, Map<String, Integer>> summary = new LinkedHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int rep = 0; rep < 20; rep++) {
                final int staggerMs = 60 + Math.floorMod(rep, 5) * 30;
                final boolean releaseLeads = rep % 2 == 0;
                // 1) 释放 vs 得分
                Feeder.Fx f = feeder.next();
                String id = f.match().getId();
                String token = "score-" + rep;
                assertTrue(ok(lock("r1", id, token)).path("success").asBoolean());
                assertStatus(saveLineup("r1", token, id, lineup(f.tid(), f.match(), 0)), 200);
                setLegacyIdle(id, 41);
                String ver = sessionVersion(OWNER, f.tid(), f.divisionId(), id);
                final String scoreId = id;
                final Feeder.Fx scoreFx = f;
                final String scoreToken = token;
                final String scoreVer = ver;
                final CyclicBarrier scoreGate = new CyclicBarrier(2);
                Future<HttpResult> rel = pool.submit(() -> {
                    scoreGate.await(5, TimeUnit.SECONDS);
                    if (!releaseLeads) Thread.sleep(staggerMs);
                    return forceRelease(OWNER, scoreFx.tid(), scoreId, scoreVer);
                });
                Future<HttpResult> wr = pool.submit(() -> {
                    scoreGate.await(5, TimeUnit.SECONDS);
                    if (releaseLeads) Thread.sleep(staggerMs);
                    return sendEvents("r1", scoreToken, scoreId, relayEvent(1, "score", 1, 1, 0, false, false));
                });
                HttpResult rr = rel.get(15, TimeUnit.SECONDS);
                HttpResult ww = wr.get(15, TimeUnit.SECONDS);
                if (rr.status == 200) {
                    assertEquals(403, ww.status, () -> "score after release " + ww.text());
                    assertEquals(0, eventCount(id));
                    assertCleared(id);
                } else {
                    assertEquals(409, rr.status, rr::text);
                    assertEquals(200, ww.status, ww::text);
                    assertEquals(1, eventCount(id));
                    assertTrue(heartbeat("r1", id, token).data().path("success").asBoolean());
                }
                recordRace(summary, "score", rr.status, ww.status);

                // 2) 释放 vs 阵容修改（首份未交）
                f = feeder.next();
                id = f.match().getId();
                token = "lineup-" + rep;
                assertTrue(ok(lock("r1", id, token)).path("success").asBoolean());
                assertEquals(1, pendingGame(id));
                setLegacyIdle(id, 41);
                ver = sessionVersion(OWNER, f.tid(), f.divisionId(), id);
                final String lineupId = id;
                final String lineupVer = ver;
                final CyclicBarrier lineupGate = new CyclicBarrier(2);
                final String lineupToken = token;
                final Feeder.Fx lineupFx = f;
                rel = pool.submit(() -> {
                    lineupGate.await(5, TimeUnit.SECONDS);
                    if (!releaseLeads) Thread.sleep(staggerMs);
                    return forceRelease(OWNER, lineupFx.tid(), lineupId, lineupVer);
                });
                Future<HttpResult> lw = pool.submit(() -> {
                    lineupGate.await(5, TimeUnit.SECONDS);
                    if (releaseLeads) Thread.sleep(staggerMs);
                    return saveLineup("r1", lineupToken, lineupId, lineup(lineupFx.tid(), lineupFx.match(), 0));
                });
                rr = rel.get(15, TimeUnit.SECONDS);
                HttpResult ll = lw.get(15, TimeUnit.SECONDS);
                if (rr.status == 200) {
                    assertEquals(403, ll.status, ll::text);
                    assertEquals(0, itemsCount(id));
                    assertEquals(1, pendingGame(id));
                    assertCleared(id);
                } else {
                    assertEquals(409, rr.status, rr::text);
                    assertEquals(200, ll.status, ll::text);
                    assertEquals(6, itemsCount(id));
                    assertEquals(0, pendingGame(id));
                    assertTrue(heartbeat("r1", id, token).data().path("success").asBoolean());
                }
                recordRace(summary, "lineup", rr.status, ll.status);

                // 3) 释放 vs 换段确认
                f = feeder.next();
                id = f.match().getId();
                token = "segment-" + rep;
                assertTrue(ok(lock("r1", id, token)).path("success").asBoolean());
                assertStatus(saveLineup("r1", token, id, lineup(f.tid(), f.match(), 0)), 200);
                assertStatus(sendEvents("r1", token, id, relayEvent(1, "score", 1, 10, 3, true, false)), 200);
                assertEquals(2, pendingGame(id));
                setLegacyIdle(id, 41);
                ver = sessionVersion(OWNER, f.tid(), f.divisionId(), id);
                final String segmentId = id;
                final String segmentVer = ver;
                final CyclicBarrier segmentGate = new CyclicBarrier(2);
                final Feeder.Fx segmentFx = f;
                final String segmentToken = token;
                rel = pool.submit(() -> {
                    segmentGate.await(5, TimeUnit.SECONDS);
                    if (!releaseLeads) Thread.sleep(staggerMs);
                    return forceRelease(OWNER, segmentFx.tid(), segmentId, segmentVer);
                });
                Future<HttpResult> sw = pool.submit(() -> {
                    segmentGate.await(5, TimeUnit.SECONDS);
                    if (releaseLeads) Thread.sleep(staggerMs);
                    return sendEvents("r1", segmentToken, segmentId, relayEvent(2, "segment_continue", 2, 10, 3, false, false));
                });
                rr = rel.get(15, TimeUnit.SECONDS);
                HttpResult ss = sw.get(15, TimeUnit.SECONDS);
                if (rr.status == 200) {
                    assertEquals(403, ss.status, ss::text);
                    assertEquals(1, eventCount(id));
                    assertEquals(2, pendingGame(id));
                    assertCleared(id);
                } else {
                    assertEquals(409, rr.status, rr::text);
                    assertEquals(200, ss.status, ss::text);
                    assertEquals(2, eventCount(id));
                    assertEquals(0, pendingGame(id));
                    assertTrue(heartbeat("r1", id, token).data().path("success").asBoolean());
                }
                recordRace(summary, "segment_continue", rr.status, ss.status);

                // 4) 释放 vs 结算
                f = feeder.next();
                id = f.match().getId();
                token = "finish-" + rep;
                assertTrue(ok(lock("r1", id, token)).path("success").asBoolean());
                assertStatus(saveLineup("r1", token, id, lineup(f.tid(), f.match(), 0)), 200);
                uploadRelayEvents("r1", token, id, RelayScoringFixture.leftWins60To35(objectMapper));
                setLegacyIdle(id, 41);
                ver = sessionVersion(OWNER, f.tid(), f.divisionId(), id);
                final String finishId = id;
                final String finishVer = ver;
                final CyclicBarrier finishGate = new CyclicBarrier(2);
                final Feeder.Fx finishFx = f;
                final String finishToken = token;
                rel = pool.submit(() -> {
                    finishGate.await(5, TimeUnit.SECONDS);
                    if (!releaseLeads) Thread.sleep(staggerMs);
                    return forceRelease(OWNER, finishFx.tid(), finishId, finishVer);
                });
                Future<HttpResult> fw = pool.submit(() -> {
                    finishGate.await(5, TimeUnit.SECONDS);
                    if (releaseLeads) Thread.sleep(staggerMs);
                    return finish("r1", finishToken, finishId, validFinishReq());
                });
                rr = rel.get(15, TimeUnit.SECONDS);
                HttpResult ff = fw.get(15, TimeUnit.SECONDS);
                if (rr.status == 200) {
                    assertEquals(403, ff.status, ff::text);
                    assertNotEquals(2, match(id).getStatus());
                    assertNull(match(id).getWinnerId());
                } else {
                    assertEquals(409, rr.status, rr::text);
                    assertEquals(200, ff.status, ff::text);
                    assertEquals(2, match(id).getStatus());
                    assertEquals(f.match().getLeftPlayerId(), match(id).getWinnerId());
                }
                assertCleared(id);
                recordRace(summary, "finish", rr.status, ff.status);

                // 5) 释放 vs 心跳
                f = feeder.next();
                id = f.match().getId();
                token = "heartbeat-" + rep;
                assertTrue(ok(lock("r1", id, token)).path("success").asBoolean());
                setLegacyIdle(id, 41);
                ver = sessionVersion(OWNER, f.tid(), f.divisionId(), id);
                final String heartbeatId = id;
                final String heartbeatVer = ver;
                final CyclicBarrier heartbeatGate = new CyclicBarrier(2);
                final Feeder.Fx hbFx = f;
                final String hbToken = token;
                rel = pool.submit(() -> {
                    heartbeatGate.await(5, TimeUnit.SECONDS);
                    if (!releaseLeads) Thread.sleep(staggerMs);
                    return forceRelease(OWNER, hbFx.tid(), heartbeatId, heartbeatVer);
                });
                Future<HttpResult> hb = pool.submit(() -> {
                    heartbeatGate.await(5, TimeUnit.SECONDS);
                    if (releaseLeads) Thread.sleep(staggerMs);
                    return heartbeat("r1", heartbeatId, hbToken);
                });
                rr = rel.get(15, TimeUnit.SECONDS);
                HttpResult hr = hb.get(15, TimeUnit.SECONDS);
                assertEquals(200, rr.status, rr::text);
                assertCleared(id);
                assertFalse(heartbeat("r1", id, token).data().path("success").asBoolean());
                recordRace(summary, "heartbeat", rr.status,
                        hr.data().path("success").asBoolean() ? 1 : 0);

                // 6) 释放 vs 新设备取锁
                f = feeder.next();
                id = f.match().getId();
                token = "old-device-" + rep;
                String newToken = "new-device-" + rep;
                assertTrue(ok(lock("r1", id, token)).path("success").asBoolean());
                setLegacyIdle(id, 41);
                ver = sessionVersion(OWNER, f.tid(), f.divisionId(), id);
                final String lockRaceId = id;
                final String lockRaceVer = ver;
                final CyclicBarrier lockRaceGate = new CyclicBarrier(2);
                final Feeder.Fx lockFx = f;
                final String raceNewToken = newToken;
                rel = pool.submit(() -> {
                    lockRaceGate.await(5, TimeUnit.SECONDS);
                    if (!releaseLeads) Thread.sleep(staggerMs);
                    return forceRelease(OWNER, lockFx.tid(), lockRaceId, lockRaceVer);
                });
                Future<HttpResult> nl = pool.submit(() -> {
                    lockRaceGate.await(5, TimeUnit.SECONDS);
                    if (releaseLeads) Thread.sleep(staggerMs);
                    return lock("r4", lockRaceId, raceNewToken);
                });
                rr = rel.get(15, TimeUnit.SECONDS);
                HttpResult lr = nl.get(15, TimeUnit.SECONDS);
                assertEquals(200, rr.status, rr::text);
                if (lr.data().path("success").asBoolean()) {
                    assertLockHeld(id, "r4", newToken);
                    assertTrue(heartbeat("r4", id, newToken).data().path("success").asBoolean());
                    assertFalse(heartbeat("r1", id, token).data().path("success").asBoolean());
                } else {
                    assertCleared(id);
                    assertFalse(heartbeat("r1", id, token).data().path("success").asBoolean());
                }
                recordRace(summary, "new_lock", rr.status,
                        lr.data().path("success").asBoolean() ? 1 : 0);
            }
        } finally {
            pool.shutdownNow();
        }
        System.out.println("A11 race summary: " + summary);
        assertEquals(Set.of("score", "lineup", "segment_continue", "finish", "heartbeat", "new_lock"),
                summary.keySet());
        for (var entry : summary.entrySet()) {
            int combos = entry.getValue().values().stream().mapToInt(Integer::intValue).sum();
            assertEquals(20, combos, entry.getKey());
        }
    }

    private void recordRace(Map<String, Map<String, Integer>> summary, String scenario, int a, int b) {
        summary.computeIfAbsent(scenario, k -> new LinkedHashMap<>())
                .merge(a + "/" + b, 1, Integer::sum);
    }

    // A12
    @Test
    void a12_concurrentDoubleFinishDuplicateAndLastEventInterleave() throws Exception {
        Cup cup = createRelayCup(OWNER, "a12");
        String tid = cup.tournamentId;
        grant(tid, "r", "SCORER");
        MatchRecord matchA = cup.matches.get(0);
        MatchRecord matchB = cup.matches.get(1);
        MatchRecord matchC = cup.matches.get(2);
        var events = RelayScoringFixture.leftWins60To35(objectMapper);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // A：双击结算 + 响应丢失重发
            String tokenA = "r-a12-a";
            assertTrue(ok(lock("r", matchA.getId(), tokenA)).path("success").asBoolean());
            assertStatus(saveLineup("r", tokenA, matchA.getId(), lineup(tid, matchA, 0)), 200);
            uploadRelayEvents("r", tokenA, matchA.getId(), events);
            CyclicBarrier gateA = new CyclicBarrier(2);
            Future<HttpResult> fa = pool.submit(() -> {
                gateA.await(5, TimeUnit.SECONDS);
                return finish("r", tokenA, matchA.getId(), validFinishReq());
            });
            Future<HttpResult> fb = pool.submit(() -> {
                gateA.await(5, TimeUnit.SECONDS);
                return finish("r", tokenA, matchA.getId(), validFinishReq());
            });
            int sa = fa.get(10, TimeUnit.SECONDS).status;
            int sb = fb.get(10, TimeUnit.SECONDS).status;
            assertTrue((sa == 200 && sb == 400) || (sa == 400 && sb == 200),
                    () -> "double finish statuses " + sa + "/" + sb);
            assertStatus(finish("r", tokenA, matchA.getId(), validFinishReq()), 400);
            MatchRecord finishedA = match(matchA.getId());
            assertEquals(2, finishedA.getStatus());
            assertEquals(matchA.getLeftPlayerId(), finishedA.getWinnerId());
            assertEquals("60:35", finishedA.getScoreDisplay());
            assertEquals(6, objectMapper.readTree(finishedA.getGameScores()).size());
            assertCleared(matchA.getId());
            assertEquals(1, matchWins(tid, matchA.getLeftPlayerId()));
            assertEquals(0, matchWins(tid, matchA.getRightPlayerId()));

            // B：结算与最后一批事件交错
            String tokenB = "r-a12-b";
            assertTrue(ok(lock("r", matchB.getId(), tokenB)).path("success").asBoolean());
            assertStatus(saveLineup("r", tokenB, matchB.getId(), lineup(tid, matchB, 0)), 200);
            uploadRelayEvents("r", tokenB, matchB.getId(), events.subList(0, events.size() - 1));
            CyclicBarrier gateB = new CyclicBarrier(2);
            Future<HttpResult> fbFinish = pool.submit(() -> {
                gateB.await(5, TimeUnit.SECONDS);
                return finish("r", tokenB, matchB.getId(), validFinishReq());
            });
            Future<HttpResult> fbEvent = pool.submit(() -> {
                gateB.await(5, TimeUnit.SECONDS);
                return sendEvents("r", tokenB, matchB.getId(), events.get(events.size() - 1));
            });
            HttpResult finishedB = fbFinish.get(10, TimeUnit.SECONDS);
            HttpResult eventB = fbEvent.get(10, TimeUnit.SECONDS);
            assertStatus(eventB, 200);
            if (finishedB.status == 409) {
                assertLockHeld(matchB.getId(), "r", tokenB);
                assertNull(match(matchB.getId()).getWinnerId());
                assertStatus(finish("r", tokenB, matchB.getId(), validFinishReq()), 200);
            } else {
                assertStatus(finishedB, 200);
            }
            assertEquals(2, match(matchB.getId()).getStatus());
            assertEquals(matchB.getLeftPlayerId(), match(matchB.getId()).getWinnerId());
            assertEquals(events.size(), eventCount(matchB.getId()));
            assertEquals(60, latestEvent(matchB.getId()).getLeftScore());
            assertEquals(35, latestEvent(matchB.getId()).getRightScore());
            assertEquals("60:35", match(matchB.getId()).getScoreDisplay());
            assertCleared(matchB.getId());
            assertEquals(1, matchWins(tid, matchB.getLeftPlayerId()));
            assertStatus(finish("r", tokenB, matchB.getId(), validFinishReq()), 400);

            // C：异常输入不得造成半结算
            String tokenC = "r-a12-c";
            assertTrue(ok(lock("r", matchC.getId(), tokenC)).path("success").asBoolean());
            assertStatus(saveLineup("r", tokenC, matchC.getId(), lineup(tid, matchC, 0)), 200);
            uploadRelayEvents("r", tokenC, matchC.getId(), events);
            Map<String, Object> bad = validFinishReq();
            bad.put("leftGameWins", 0);
            bad.put("rightGameWins", 1);
            assertStatus(finish("r", tokenC, matchC.getId(), bad), 400);
            MatchRecord untouched = match(matchC.getId());
            assertNotEquals(2, untouched.getStatus());
            assertNull(untouched.getWinnerId());
            assertNull(untouched.getScoreDisplay());
            assertTrue(heartbeat("r", matchC.getId(), tokenC).data().path("success").asBoolean());
            assertStatus(finish("r", tokenC, matchC.getId(), validFinishReq()), 200);
            assertEquals(2, match(matchC.getId()).getStatus());
            assertEquals(matchC.getLeftPlayerId(), match(matchC.getId()).getWinnerId());
            assertEquals(1, matchWins(tid, matchC.getLeftPlayerId()));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void a12_threeCourtsRaceFinalPointAndFinish() throws Exception {
        var events = RelayScoringFixture.leftWins60To35(objectMapper);
        var prefix = events.subList(0, events.size() - 1);
        var finalPoint = events.get(events.size() - 1);
        int finishedBeforeRetry = 0;
        int neededRetry = 0;
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            for (int round = 0; round < 7; round++) {
                final int order = round % 3;
                Cup cup = createRelayCup(OWNER, "a12-courts-" + round);
                grant(cup.tournamentId, "r", "SCORER");
                var courts = cup.matches.subList(0, 3);
                var gate = new CyclicBarrier(6);
                List<Future<HttpResult>> writes = new ArrayList<>();
                List<Future<HttpResult>> finishes = new ArrayList<>();
                for (MatchRecord court : courts) {
                    String id = court.getId();
                    assertTrue(ok(lock("r", id, id)).path("success").asBoolean());
                    ok(saveLineup("r", id, id, lineup(cup.tournamentId, court, 0)));
                    uploadRelayEvents("r", id, id, prefix);
                }
                for (MatchRecord court : courts) {
                    String id = court.getId();
                    writes.add(pool.submit(() -> {
                        gate.await(10, TimeUnit.SECONDS);
                        if (order == 1) Thread.sleep(120);
                        return sendEvents("r", id, id, finalPoint);
                    }));
                    finishes.add(pool.submit(() -> {
                        gate.await(10, TimeUnit.SECONDS);
                        if (order == 2) Thread.sleep(120);
                        return finish("r", id, id, validFinishReq());
                    }));
                }
                for (int i = 0; i < courts.size(); i++) {
                    MatchRecord court = courts.get(i);
                    String id = court.getId();
                    assertStatus(writes.get(i).get(15, TimeUnit.SECONDS), 200);
                    HttpResult response = finishes.get(i).get(15, TimeUnit.SECONDS);
                    if (response.status == 409) {
                        neededRetry++;
                        assertLockHeld(id, "r", id);
                        assertNull(match(id).getWinnerId());
                        ok(finish("r", id, id, validFinishReq()));
                    } else {
                        assertStatus(response, 200);
                        finishedBeforeRetry++;
                    }
                    assertCleared(id);
                    assertEquals(events.size(), eventCount(id));
                    assertEquals(60, latestEvent(id).getLeftScore());
                    assertEquals(35, latestEvent(id).getRightScore());
                    assertEquals("60:35", match(id).getScoreDisplay());
                    assertEquals(court.getLeftPlayerId(), match(id).getWinnerId());
                    assertEquals(objectMapper.valueToTree(validFinishReq().get("relaySegmentScores")),
                            objectMapper.readTree(match(id).getGameScores()));
                    assertStatus(finish("r", id, id, validFinishReq()), 400);
                }
                var standings = ok(request(OWNER, "GET", "/api/v1/tournaments/" + cup.tournamentId
                        + "/group-standings", null, null)).at("/groups/0/standings");
                for (JsonNode row : standings) {
                    String team = row.path("playerId").asText();
                    long wins = courts.stream().filter(m -> team.equals(m.getLeftPlayerId())).count();
                    long losses = courts.stream().filter(m -> team.equals(m.getRightPlayerId())).count();
                    assertEquals(wins, row.path("matchWins").asLong());
                    assertEquals(60 * wins + 35 * losses, row.path("pointsFor").asLong());
                    assertEquals(35 * wins + 60 * losses, row.path("pointsAgainst").asLong());
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertTrue(finishedBeforeRetry > 0);
        assertTrue(neededRetry > 0);
        System.out.println("FINAL_POINT_RACES firstFinishSucceeded=" + finishedBeforeRetry + " retried=" + neededRetry);
    }

    @Test
    void relaySettlementReplaysHistoricalPointsAfterUndo() throws Exception {
        Cup cup = createRelayCup(OWNER, "historical-undo");
        grant(cup.tournamentId, "r", "SCORER");
        MatchRecord court = cup.matches.get(0);
        String id = court.getId();
        assertTrue(ok(lock("r", id, id)).path("success").asBoolean());
        ok(saveLineup("r", id, id, lineup(cup.tournamentId, court, 0)));
        var events = new ArrayList<>(RelayScoringFixture.leftWins60To35(objectMapper));
        int winningPoint = events.size();
        var undo = relayEvent(winningPoint + 1, "undo", 6, 59, 35, false, false);
        var undoPayload = (com.fasterxml.jackson.databind.node.ObjectNode)
                objectMapper.readTree((String) undo.get("payloadJson"));
        undoPayload.put("revertToSeq", winningPoint - 1);
        undo.put("payloadJson", undoPayload.toString());
        events.add(undo);
        events.add(relayEvent(winningPoint + 2, "score", 6, 60, 35, false, true));
        uploadRelayEvents("r", id, id, events);
        ok(finish("r", id, id, validFinishReq()));
        assertEquals(events.size(), eventCount(id));
        assertEquals("60:35", match(id).getScoreDisplay());
        assertEquals(1, matchWins(cup.tournamentId, court.getLeftPlayerId()));
    }

    private void assertLineupBelongsTo(String tournamentId, MatchRecord match) {
        List<TeamMatchItem> items = teamMatchItemMapper.selectList(
                new QueryWrapper<TeamMatchItem>().eq("match_id", match.getId()));
        assertEquals(6, items.size());
        Set<String> leftIds = new HashSet<>(membersOf(tournamentId, match.getLeftPlayerId())
                .stream().map(TournamentTeamMember::getId).toList());
        Set<String> rightIds = new HashSet<>(membersOf(tournamentId, match.getRightPlayerId())
                .stream().map(TournamentTeamMember::getId).toList());
        for (TeamMatchItem item : items) {
            try {
                JsonNode left = objectMapper.readTree(item.getLeftMemberIdsJson());
                JsonNode right = objectMapper.readTree(item.getRightMemberIdsJson());
                for (JsonNode id : left) assertTrue(leftIds.contains(id.asText()));
                for (JsonNode id : right) assertTrue(rightIds.contains(id.asText()));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }
    }

    // A13
    @Test
    void a13_threeCourtsConcurrentRecoveryAndSecondTournamentIsolation() throws Exception {
        Cup t1 = createRelayCup(OWNER, "a13-t1");
        String tid = t1.tournamentId;
        String divisionId = t1.divisionId;
        for (String ref : List.of("r1", "r2", "r3", "r4")) grant(tid, ref, "SCORER");
        MatchRecord courtA = t1.matches.get(0);
        MatchRecord courtB = t1.matches.get(1);
        MatchRecord courtC = t1.matches.get(2);
        String tokenA = "a13-a";
        String tokenB = "a13-b";
        String tokenC = "a13-c";
        var courtCEvents = RelayScoringFixture.leftWins60To35(objectMapper);
        for (int i = 0; i < 3; i++) {
            MatchRecord m = t1.matches.get(i);
            String ref = "r" + (i + 1);
            String token = i == 0 ? tokenA : i == 1 ? tokenB : tokenC;
            assertTrue(ok(lock(ref, m.getId(), token)).path("success").asBoolean());
            assertStatus(saveLineup(ref, token, m.getId(), lineup(tid, m, 0)), 200);
            var firstEvent = i == 2 ? courtCEvents.get(0)
                    : relayEvent(1, "score", 1, i == 0 ? 3 : 2, 0, false, false);
            assertStatus(sendEvents(ref, token, m.getId(), firstEvent), 200);
        }
        String t1VersionA = sessionVersion(OWNER, tid, divisionId, courtA.getId());
        AtomicReference<Cup> t2Ref = new AtomicReference<>();
        AtomicReference<String> t2MatchIdRef = new AtomicReference<>();
        AtomicReference<String> t2VersionRef = new AtomicReference<>();
        CyclicBarrier gate = new CyclicBarrier(4);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            Future<?> taskA = pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                // 模拟断联：客户端放弃心跳直至租约过期
                setLease(courtA.getId(), LocalDateTime.now().minusSeconds(1));
                assertEquals(403, sendEvents("r1", tokenA, courtA.getId(),
                        relayEvent(2, "score", 1, 5, 0, false, false)).status);
                assertTrue(ok(lock("r4", courtA.getId(), "a13-r4-a")).path("success").asBoolean());
                assertTrue(heartbeat("r4", courtA.getId(), "a13-r4-a").data().path("success").asBoolean());
                assertStatus(sendEvents("r4", "a13-r4-a", courtA.getId(),
                        relayEvent(2, "score", 1, 5, 0, false, false)), 200);
                return null;
            });
            Future<?> taskB = pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                setLegacyIdle(courtB.getId(), 41);
                String ver = sessionVersion(OWNER, tid, divisionId, courtB.getId());
                assertStatus(forceRelease(OWNER, tid, courtB.getId(), ver), 200);
                assertFalse(heartbeat("r2", courtB.getId(), tokenB).data().path("success").asBoolean());
                assertTrue(ok(lock("r4", courtB.getId(), "a13-r4-b")).path("success").asBoolean());
                assertStatus(sendEvents("r4", "a13-r4-b", courtB.getId(),
                        relayEvent(2, "score", 1, 4, 0, false, false)), 200);
                return null;
            });
            Future<?> taskC = pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                uploadRelayEvents("r3", tokenC, courtC.getId(), courtCEvents.subList(1, courtCEvents.size()));
                assertStatus(finish("r3", tokenC, courtC.getId(), validFinishReq()), 200);
                return null;
            });
            Future<?> taskD = pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                Cup t2 = createRelayCup("x", "a13-t2");
                t2Ref.set(t2);
                MatchRecord xm = t2.matches.get(0);
                t2MatchIdRef.set(xm.getId());
                // 跨赛事与跨场凭证/版本隔离
                assertEquals(403, lock("x", courtA.getId(), "a13-x-foreign").status);
                assertEquals(403, forceRelease(OWNER, t2.tournamentId, xm.getId(), "whatever").status);
                assertTrue(ok(lock("x", xm.getId(), "a13-shared")).path("success").asBoolean());
                assertStatus(sendEvents("x", "a13-shared", xm.getId(),
                        relayEvent(1, "score", 1, 9, 0, false, false)), 200);
                setLegacyIdle(xm.getId(), 41);
                String t2Version = sessionVersion("x", t2.tournamentId, t2.divisionId, xm.getId());
                t2VersionRef.set(t2Version);
                assertEquals(409, forceRelease("x", t2.tournamentId, xm.getId(), t1VersionA).status);
                assertTrue(heartbeat("x", xm.getId(), "a13-shared").data().path("success").asBoolean());
                assertEquals(1, eventCount(xm.getId()));
                return null;
            });
            taskA.get(30, TimeUnit.SECONDS);
            taskB.get(30, TimeUnit.SECONDS);
            taskC.get(30, TimeUnit.SECONDS);
            taskD.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertEquals(2, eventCount(courtA.getId()));
        assertEquals(5, latestEvent(courtA.getId()).getLeftScore());
        assertLockHeld(courtA.getId(), "r4", "a13-r4-a");
        assertFalse(heartbeat("r1", courtA.getId(), tokenA).data().path("success").asBoolean());
        assertLineupBelongsTo(tid, courtA);

        assertEquals(2, eventCount(courtB.getId()));
        assertEquals(4, latestEvent(courtB.getId()).getLeftScore());
        assertLockHeld(courtB.getId(), "r4", "a13-r4-b");
        assertFalse(heartbeat("r2", courtB.getId(), tokenB).data().path("success").asBoolean());
        assertLineupBelongsTo(tid, courtB);

        assertEquals(courtCEvents.size(), eventCount(courtC.getId()));
        assertEquals(2, match(courtC.getId()).getStatus());
        assertEquals(courtC.getLeftPlayerId(), match(courtC.getId()).getWinnerId());
        assertCleared(courtC.getId());
        assertLineupBelongsTo(tid, courtC);
        assertEquals(1, matchWins(tid, courtC.getLeftPlayerId()));

        Cup t2 = t2Ref.get();
        assertNotNull(t2);
        assertNotEquals(divisionId, t2.divisionId);
        assertNotEquals(tid, t2.tournamentId);
        String t2MatchId = t2MatchIdRef.get();
        assertTrue(heartbeat("x", t2MatchId, "a13-shared").data().path("success").asBoolean());
        assertLockHeld(t2MatchId, "x", "a13-shared");
        assertEquals(1, eventCount(t2MatchId));
        assertEquals(9, latestEvent(t2MatchId).getLeftScore());
        assertEquals(0, eventCount(courtA.getId()) - 2);

        String t1SessionsText = sessionsData(OWNER, tid, divisionId).toString();
        assertFalse(t1SessionsText.contains(t2MatchId));
        assertFalse(t1SessionsText.contains("a13-r4-a") || t1SessionsText.contains("a13-r4-b")
                || t1SessionsText.contains("a13-shared"));
        JsonNode t1Sessions = sessionsData(OWNER, tid, divisionId);
        Set<String> t1LockedIds = new HashSet<>();
        Set<String> t1Versions = new HashSet<>();
        for (JsonNode row : t1Sessions) {
            t1LockedIds.add(row.path("matchId").asText());
            t1Versions.add(row.path("session").path("version").asText());
            assertFalse(row.path("session").toString().contains("token"));
            assertFalse(row.path("session").has("lockToken"));
        }
        assertEquals(Set.of(courtA.getId(), courtB.getId()), t1LockedIds);
        assertEquals(2, t1Versions.size());
        assertNotEquals(t2VersionRef.get(), t1VersionA);
        JsonNode t2Sessions = sessionsData("x", t2.tournamentId, t2.divisionId);
        assertEquals(1, t2Sessions.size());
        assertEquals(t2MatchId, t2Sessions.get(0).path("matchId").asText());
        assertFalse(t2Sessions.toString().contains("a13-shared"));
    }

    // A14
    @Test
    void a14_preUpgradeSnapshotsReleasesAndLegacyLockBoundary() throws Exception {
        Cup cup = createRelayCup(OWNER, "a14");
        String tid = cup.tournamentId;
        String divisionId = cup.divisionId;
        grant(tid, "r1", "SCORER");
        grant(tid, "r4", "SCORER");

        // 1) 最新快照已确认换段：不能从过早的等待快照复活旧段
        MatchRecord early = cup.matches.get(0);
        String earlyId = early.getId();
        setLegacyPreUpgradeLock(earlyId, "r1", "legacy-early");
        assertStatus(saveLineup("r1", "legacy-early", earlyId, lineup(tid, early, 0)), 200);
        assertStatus(sendEvents("r1", "legacy-early", earlyId,
                relayEvent(1, "score", 1, 10, 3, true, false)), 200);
        assertStatus(sendEvents("r1", "legacy-early", earlyId,
                relayEvent(2, "segment_continue", 2, 10, 3, false, false)), 200);
        clearLockFields(earlyId);
        assertTrue(ok(lock("r4", earlyId, "enhanced-early")).path("success").asBoolean());
        assertEquals(0, pendingGame(earlyId));
        assertFalse(session(OWNER, tid, divisionId, earlyId).path("lineupProtected").asBoolean());

        // 2) 最新快照处于段末等待：首次增强接管恢复等待；等待期主动释放、强制释放后仍恢复
        MatchRecord waiting = cup.matches.get(1);
        String waitingId = waiting.getId();
        setLegacyPreUpgradeLock(waitingId, "r1", "legacy-wait");
        assertStatus(saveLineup("r1", "legacy-wait", waitingId, lineup(tid, waiting, 0)), 200);
        assertStatus(sendEvents("r1", "legacy-wait", waitingId,
                relayEvent(1, "score", 2, 20, 7, true, false)), 200);
        clearLockFields(waitingId);
        assertTrue(ok(lock("r4", waitingId, "enhanced-wait-1")).path("success").asBoolean());
        assertEquals(3, pendingGame(waitingId));
        assertTrue(session(OWNER, tid, divisionId, waitingId).path("lineupProtected").asBoolean());
        assertStatus(releaseLock("r4", waitingId, "enhanced-wait-1"), 200);
        assertCleared(waitingId);
        assertEquals(3, pendingGame(waitingId));
        assertTrue(ok(lock("r1", waitingId, "enhanced-wait-2")).path("success").asBoolean());
        assertEquals(3, pendingGame(waitingId));
        assertTrue(session(OWNER, tid, divisionId, waitingId).path("lineupProtected").asBoolean());
        setLegacyIdle(waitingId, 41);
        String waitVersion = sessionVersion(OWNER, tid, divisionId, waitingId);
        assertStatus(forceRelease(OWNER, tid, waitingId, waitVersion), 200);
        assertCleared(waitingId);
        assertEquals(3, pendingGame(waitingId));
        assertFalse(heartbeat("r1", waitingId, "enhanced-wait-2").data().path("success").asBoolean());
        assertTrue(ok(lock("r4", waitingId, "enhanced-wait-3")).path("success").asBoolean());
        assertEquals(3, pendingGame(waitingId));
        assertTrue(session(OWNER, tid, divisionId, waitingId).path("lineupProtected").asBoolean());
        assertStatus(sendEvents("r4", "enhanced-wait-3", waitingId,
                relayEvent(2, "segment_continue", 3, 20, 7, false, false)), 200);
        assertEquals(0, pendingGame(waitingId));
        assertFalse(session(OWNER, tid, divisionId, waitingId).path("lineupProtected").asBoolean());

        // 3) 存量未换会话的旧锁单独记录：不进入增强会话列表，过期接管后才纳入
        MatchRecord legacy = cup.matches.get(2);
        String legacyId = legacy.getId();
        setLegacyPreUpgradeLock(legacyId, "r1", "legacy-old-lock");
        assertStatus(saveLineup("r1", "legacy-old-lock", legacyId, lineup(tid, legacy, 0)), 200);
        assertStatus(sendEvents("r1", "legacy-old-lock", legacyId,
                relayEvent(1, "score", 1, 10, 3, true, false)), 200);
        JsonNode beforeTakeoverSessions = sessionsData(OWNER, tid, divisionId);
        for (JsonNode row : beforeTakeoverSessions) {
            assertNotEquals(legacyId, row.path("matchId").asText());
        }
        JsonNode legacyHeartbeat = ok(heartbeat("r1", legacyId, "legacy-old-lock"));
        assertTrue(legacyHeartbeat.path("success").asBoolean());
        assertTrue(legacyHeartbeat.path("sameSession").asBoolean());
        assertNull(match(legacyId).getLockSessionVersion());
        assertNull(match(legacyId).getLegacyActivityAt());
        setLease(legacyId, LocalDateTime.now().minusSeconds(1));
        assertFalse(heartbeat("r1", legacyId, "legacy-old-lock").data().path("success").asBoolean());
        assertTrue(ok(lock("r4", legacyId, "enhanced-legacy-takeover")).path("success").asBoolean());
        assertNotNull(match(legacyId).getLockSessionVersion());
        assertEquals(2, pendingGame(legacyId));
        JsonNode takeoverSession = session(OWNER, tid, divisionId, legacyId);
        assertTrue(takeoverSession.path("lineupProtected").asBoolean());
        assertTrue(takeoverSession.path("heartbeat").asBoolean());
    }

    private void setLegacyPreUpgradeLock(String matchId, String user, String token) {
        matchRecordMapper.update(null, new UpdateWrapper<MatchRecord>().eq("id", matchId)
                .set("locked_by_user_id", user)
                .set("lock_token", token)
                .set("lock_expire_time", LocalDateTime.now().plusSeconds(75))
                .set("lock_session_version", null)
                .set("lock_activity_seq", null)
                .set("lock_release_by", null)
                .set("legacy_activity_at", null)
                .set("lineup_pending_game", null));
    }

    private void clearLockFields(String matchId) {
        matchRecordMapper.update(null, new UpdateWrapper<MatchRecord>().eq("id", matchId)
                .set("locked_by_user_id", null)
                .set("lock_token", null)
                .set("lock_expire_time", null)
                .set("lock_session_version", null)
                .set("lock_activity_seq", null)
                .set("lock_release_by", null)
                .set("legacy_activity_at", null)
                .set("lineup_pending_game", null));
    }

    // A15
    @Test
    void a15_gapsOutOfOrderConflictsFailedActionsAndRetry() throws Exception {
        Cup cup = createRelayCup(OWNER, "a15");
        String tid = cup.tournamentId;
        grant(tid, "r1", "SCORER");
        MatchRecord match = cup.matches.get(0);
        String id = match.getId();
        String token = "r1-a15";
        assertTrue(ok(lock("r1", id, token)).path("success").asBoolean());
        assertStatus(saveLineup("r1", token, id, lineup(tid, match, 0)), 200);

        // 缺号批：1、3 接收，2 缺失
        assertStatus(sendEvents("r1", token, id, List.of(
                relayEvent(1, "score", 1, 1, 0, false, false),
                relayEvent(3, "score", 1, 3, 0, false, false))), 200);
        assertEquals(List.of(1, 3), eventSeqs(id));
        assertEquals(0, pendingGame(id));

        // 回填旧序号：落库但不改变状态、不刷新业务时间
        setLegacyIdle(id, 50);
        LocalDateTime beforeBackfill = match(id).getLegacyActivityAt();
        assertStatus(sendEvents("r1", token, id, relayEvent(2, "score", 1, 2, 0, true, false)), 200);
        assertEquals(List.of(1, 2, 3), eventSeqs(id));
        assertEquals(0, pendingGame(id));
        assertEquals(beforeBackfill, match(id).getLegacyActivityAt());

        // 同包幂等重试不新增、不刷新、不改状态
        setLegacyIdle(id, 50);
        LocalDateTime beforeReplay = match(id).getLegacyActivityAt();
        assertStatus(sendEvents("r1", token, id, relayEvent(1, "score", 1, 1, 0, false, false)), 200);
        assertEquals(3, eventCount(id));
        assertEquals(beforeReplay, match(id).getLegacyActivityAt());
        assertEquals(0, pendingGame(id));

        // 同序不同内容 + 同批新事件：409 整批回滚且不刷新业务时间
        setLegacyIdle(id, 50);
        LocalDateTime beforeConflict = match(id).getLegacyActivityAt();
        assertStatus(sendEvents("r1", token, id, List.of(
                relayEvent(3, "score", 1, 33, 0, false, false),
                relayEvent(4, "score", 1, 4, 0, false, false))), 409);
        assertEquals(List.of(1, 2, 3), eventSeqs(id));
        assertEquals(beforeConflict, match(id).getLegacyActivityAt());
        assertEquals(0, pendingGame(id));

        // 倒序批次按 seq 排序落地，最终状态取较大序号
        assertStatus(sendEvents("r1", token, id, List.of(
                relayEvent(6, "score", 3, 30, 9, true, false),
                relayEvent(5, "segment_continue", 2, 20, 5, false, false))), 200);
        assertEquals(List.of(1, 2, 3, 5, 6), eventSeqs(id));
        assertEquals(4, pendingGame(id));

        // 非动作事件：落库但不刷新业务时间、不改状态
        setLegacyIdle(id, 50);
        LocalDateTime beforeNoop = match(id).getLegacyActivityAt();
        assertStatus(sendEvents("r1", token, id, relayEvent(7, "unknown_reason", 3, 31, 9, true, false)), 200);
        assertEquals(List.of(1, 2, 3, 5, 6, 7), eventSeqs(id));
        assertEquals(4, pendingGame(id));
        assertEquals(beforeNoop, match(id).getLegacyActivityAt());
        assertStatus(request("r1", "GET", "/api/v1/matches/" + id + "/record", null, null), 200);
        assertStatus(lockStatus("r1", id, token), 200);
        assertTrue(heartbeat("r1", id, token).data().path("success").asBoolean());
        assertStatus(sendEvents("r1", token, id, relayEvent(7, "unknown_reason", 3, 31, 9, true, false)), 200);
        assertEquals(beforeNoop, match(id).getLegacyActivityAt());
        assertEquals(4, pendingGame(id));

        // 网络恢复后新动作正常刷新
        setLegacyIdle(id, 50);
        LocalDateTime beforeValid = match(id).getLegacyActivityAt();
        assertStatus(sendEvents("r1", token, id, relayEvent(8, "segment_continue", 4, 31, 9, false, false)), 200);
        assertTrue(match(id).getLegacyActivityAt().isAfter(beforeValid));
        assertEquals(0, pendingGame(id));

        // 批次中途冲突：新 seq9 先被处理，随后 seq10 撞号 → 整批回滚
        assertStatus(sendEvents("r1", token, id, relayEvent(10, "score", 4, 40, 10, false, false)), 200);
        assertEquals(List.of(1, 2, 3, 5, 6, 7, 8, 10), eventSeqs(id));
        setLegacyIdle(id, 50);
        LocalDateTime beforeMidConflict = match(id).getLegacyActivityAt();
        assertStatus(sendEvents("r1", token, id, List.of(
                relayEvent(9, "score", 5, 50, 10, true, false),
                relayEvent(10, "score", 4, 99, 99, false, false))), 409);
        assertEquals(List.of(1, 2, 3, 5, 6, 7, 8, 10), eventSeqs(id));
        assertEquals(0, pendingGame(id));
        assertEquals(beforeMidConflict, match(id).getLegacyActivityAt());

        // 缺号单独核对：不能仅凭总数通过
        List<Integer> expected = List.of(1, 2, 3, 5, 6, 7, 8, 10);
        assertEquals(expected, eventSeqs(id));
        assertFalse(eventSeqs(id).contains(4));
        assertFalse(eventSeqs(id).contains(9));
        JsonNode record = ok(request("r1", "GET", "/api/v1/matches/" + id + "/record", null, null));
        assertEquals(expected.size(), record.path("events").size());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "RUN_REAL_CLOCK_ACCEPTANCE", matches = "true")
    void realClock_210SecondsOfHeartbeatsPreserveRelayLineupProtection() throws Exception {
        Cup cup = createRelayCup(OWNER, "real-clock");
        String tid = cup.tournamentId;
        grant(tid, "r1", "SCORER");
        MatchRecord match = cup.matches.get(0);
        String id = match.getId();
        String token = "r1-real-clock";
        assertTrue(ok(lock("r1", id, token)).path("success").asBoolean());
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime frozenActivity = match(id).getLegacyActivityAt();
        assertNotNull(frozenActivity);
        assertEquals(1, pendingGame(id));

        for (int beat = 1; beat <= 14; beat++) {
            Thread.sleep(15_000);
            HttpResult hb = heartbeat("r1", id, token);
            assertTrue(ok(hb).path("success").asBoolean(), "heartbeat " + beat);
            assertLockHeld(id, "r1", token);
            assertEquals(1, pendingGame(id));
            JsonNode session = session(OWNER, tid, cup.divisionId, id);
            assertTrue(session.path("lineupProtected").asBoolean());
            assertTrue(session.path("heartbeat").asBoolean());
            assertEquals(frozenActivity, match(id).getLegacyActivityAt());
            System.out.println("REAL_CLOCK_HEARTBEAT beat=" + beat
                    + " serverIdleSeconds=" + session.path("idleSeconds").asInt()
                    + " serverTime=" + LocalDateTime.now());
        }

        JsonNode finalSession = session(OWNER, tid, cup.divisionId, id);
        assertTrue(finalSession.path("idleSeconds").asInt() >= 210);
        assertTrue(finalSession.path("lineupProtected").asBoolean());
        assertTrue(finalSession.path("heartbeat").asBoolean());
        assertLockHeld(id, "r1", token);
        assertEquals(1, pendingGame(id));
        assertEquals(frozenActivity, match(id).getLegacyActivityAt());
        System.out.println("REAL_CLOCK_OK elapsedSeconds="
                + java.time.Duration.between(start, LocalDateTime.now()).getSeconds()
                + " idleSeconds=" + finalSession.path("idleSeconds").asInt()
                + " serverTime=" + LocalDateTime.now());
    }

    // A01 archived guard
    @Test
    void a01_archivedRelayRejectsOfficiatingAndPreservesReadData() throws Exception {
        Cup cup = createRelayCup(OWNER, "a01");
        String tid = cup.tournamentId;
        grant(tid, "r", "SCORER");
        MatchRecord match = cup.matches.get(0);
        String id = match.getId();
        String token = "r-a01";
        assertTrue(ok(lock("r", id, token)).path("success").asBoolean());
        assertStatus(saveLineup("r", token, id, lineup(tid, match, 0)), 200);
        assertStatus(sendEvents("r", token, id, relayEvent(1, "score", 1, 5, 0, false, false)), 200);

        Tournament update = new Tournament();
        update.setId(tid);
        update.setStatus(2);
        tournamentMapper.updateById(update);
        assertStatus(request(OWNER, "PUT", "/api/v1/tournaments/" + tid + "/archive", null, null), 200);
        assertTrue(tournamentMapper.selectById(tid).getArchived());

        assertStatus(lock("r", id, "after-archive"), 409);
        assertStatus(heartbeat("r", id, token), 409);
        assertStatus(releaseLock("r", id, token), 409);
        assertStatus(sendEvents("r", token, id, relayEvent(2, "score", 1, 6, 0, false, false)), 409);
        assertStatus(saveLineup("r", token, id, lineup(tid, match, 1)), 409);
        assertStatus(finish("r", token, id, validFinishReq()), 409);
        assertStatus(forceRelease(OWNER, tid, id, "v"), 409);
        assertLockHeld(id, "r", token);
        assertEquals(1, eventCount(id));
        assertEquals(6, itemsCount(id));
        assertEquals(5, latestEvent(id).getLeftScore());

        JsonNode record = ok(request(OWNER, "GET", "/api/v1/matches/" + id + "/record", null, null));
        assertEquals(1, record.path("events").size());
        assertStatus(request(OWNER, "GET", "/api/v1/tournaments/" + tid + "/group-standings", null, null), 200);
        assertStatus(request(OWNER, "GET", "/api/v1/tournaments/" + tid + "/divisions/"
                + cup.divisionId + "/referee-sessions", null, null), 409);
    }

    // 独立复核 A12：用 115 次得分和 5 次确认换段复现，不依赖测试库预置比分。
    @org.junit.jupiter.params.ParameterizedTest(name = "{0}")
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "control", "oppositeLastSegment", "lateFinalEvent", "missingSegments",
            "duplicateNumber", "targetNotReached", "decreasingScore", "wrongTotal",
            "wrongEarlierSplit", "noEvents", "missingMiddleEvent"
    })
    void relaySettlementIntegrity(String scenario) throws Exception {
        Cup cup = createRelayCup(OWNER, "integrity");
        grant(cup.tournamentId, "r", "SCORER");
        MatchRecord m = cup.matches.get(0);
        String id = m.getId();
        String token = "court-a";
        assertTrue(ok(lock("r", id, token)).get("success").asBoolean());
        ok(saveLineup("r", token, id, lineup(cup.tournamentId, m, 0)));

        var splits = new ArrayList<Map<String, Object>>();
        var history = new ArrayList<Map<String, Object>>();
        var events = new ArrayList<Map<String, Object>>();
        int x = 0, y = 0;
        JsonNode prev = null;
        for (int g = 1; g <= 6; g++) {
            while (x < g * 10) {
                boolean left = y >= g * 10 - 5;
                if (left) x++; else y++;
                boolean end = x == g * 10;
                String side = left ? "left" : "right";
                if (end) {
                    splits.add(new LinkedHashMap<>(Map.of("gameNo", g, "leftScore", x,
                            "rightScore", y, "winnerSide", "left")));
                    history.add(Map.of("segmentNo", g, "leftScore", x, "rightScore", y));
                }
                var ev = relayEvent(events.size() + 1, "score", g, x, y, end && g < 6, end && g == 6);
                ev.put("serveSide", side);
                var payload = (com.fasterxml.jackson.databind.node.ObjectNode)
                        objectMapper.readTree((String) ev.get("payloadJson"));
                payload.put("scoringSide", side);
                payload.set("prevRuntime", prev);
                var state = payload.withObject("/runtime");
                state.put("serveSide", side).put("lastScoredSide", side).put("sidesSwapped", false);
                state.set("segmentScores", objectMapper.valueToTree(history));
                prev = state;
                ev.put("payloadJson", payload.toString());
                events.add(ev);
            }
            if (g < 6) {
                var ev = relayEvent(events.size() + 1, "segment_continue", g + 1, x, y, false, false);
                var payload = (com.fasterxml.jackson.databind.node.ObjectNode)
                        objectMapper.readTree((String) ev.get("payloadJson"));
                payload.set("prevRuntime", prev);
                var state = payload.withObject("/runtime");
                state.put("lastScoredSide", "left").put("sidesSwapped", false);
                state.set("segmentScores", objectMapper.valueToTree(history));
                prev = state;
                ev.put("payloadJson", payload.toString());
                events.add(ev);
            }
        }
        assertEquals(120, events.size());
        var submitted = new ArrayList<>(events);
        switch (scenario) {
            case "lateFinalEvent" -> submitted.remove(119);
            case "noEvents" -> submitted.clear();
            case "missingMiddleEvent" -> submitted.remove(47);
        }
        for (int i = 0; i < submitted.size(); i += 20) {
            ok(sendEvents("r", token, id, submitted.subList(i, Math.min(i + 20, submitted.size()))));
        }

        var body = validFinishReq();
        body.put("rightScore", 55);
        body.put("gameScores", List.of(Map.of("gameNo", 1, "leftScore", 60, "rightScore", 55, "winnerSide", "left")));
        body.put("relaySegmentScores", splits);
        var good = objectMapper.valueToTree(body);
        int expected = switch (scenario) {
            case "control" -> 200;
            case "lateFinalEvent", "noEvents", "missingMiddleEvent", "wrongEarlierSplit" -> 409;
            default -> 400;
        };
        switch (scenario) {
            case "oppositeLastSegment" -> splits.set(5, Map.of("gameNo", 6, "leftScore", 55,
                    "rightScore", 60, "winnerSide", "right"));
            case "missingSegments" -> body.remove("relaySegmentScores");
            case "duplicateNumber" -> splits.get(3).put("gameNo", 3);
            case "targetNotReached" -> splits.get(2).put("leftScore", 29);
            case "decreasingScore" -> splits.get(3).put("rightScore", 24);
            case "wrongTotal" -> body.put("rightScore", 54);
            case "wrongEarlierSplit" -> splits.get(1).put("rightScore", 14);
        }
        String standingsPath = "/api/v1/tournaments/" + cup.tournamentId + "/group-standings";
        JsonNode standingsBefore = ok(request(OWNER, "GET", standingsPath, null, null)).path("groups");
        var response = finish("r", token, id, body);
        System.out.println("INTEGRITY " + scenario + " expected=" + expected + " actual=" + response.status
                + " events=" + eventCount(id) + " status=" + match(id).getStatus());
        assertStatus(response, expected);
        if (expected != 200) {
            assertEquals(expected, response.json.path("code").asInt());
            assertLockHeld(id, "r", token);
            assertNull(match(id).getWinnerId());
            assertNull(match(id).getGameScores());
            assertNull(match(id).getScoreDisplay());
            assertEquals(standingsBefore, ok(request(OWNER, "GET", standingsPath, null, null)).path("groups"));
            assertEquals(0, matchWins(cup.tournamentId, m.getLeftPlayerId()));
            assertEquals(submitted.size(), eventCount(id));
            if ("lateFinalEvent".equals(scenario)) ok(sendEvents("r", token, id, events.get(119)));
            if ("missingMiddleEvent".equals(scenario)) ok(sendEvents("r", token, id, events.get(47)));
            if ("noEvents".equals(scenario)) {
                for (int i = 0; i < events.size(); i += 20)
                    ok(sendEvents("r", token, id, events.subList(i, i + 20)));
            }
            ok(finish("r", token, id, good));
        }
        assertCleared(id);
        assertEquals(120, eventCount(id));
        assertEquals(60, latestEvent(id).getLeftScore());
        assertEquals(55, latestEvent(id).getRightScore());
        assertEquals("60:55", match(id).getScoreDisplay());
        assertEquals(good.get("relaySegmentScores"), objectMapper.readTree(match(id).getGameScores()));
        assertEquals(m.getLeftPlayerId(), match(id).getWinnerId());
        var table = ok(request(OWNER, "GET", standingsPath, null, null));
        var rows = table.at("/groups/0/standings");
        int checked = 0;
        for (JsonNode row : rows) {
            boolean left = m.getLeftPlayerId().equals(row.get("playerId").asText());
            if (!left && !m.getRightPlayerId().equals(row.get("playerId").asText())) continue;
            checked++;
            assertEquals(left ? 1 : 0, row.get("matchWins").asInt());
            assertEquals(left ? 60 : 55, row.get("pointsFor").asInt());
            assertEquals(left ? 55 : 60, row.get("pointsAgainst").asInt());
        }
        assertEquals(2, checked);
        assertStatus(finish("r", token, id, good), 400);
        assertEquals(table.path("groups"), ok(request(OWNER, "GET", standingsPath, null, null)).path("groups"));
    }

    @Test
    void relaySettlementSupportsThreeAndTwelveConfiguredSegments() throws Exception {
        for (int segmentCount : List.of(3, 12)) {
            var teams = new ArrayList<Map<String, Object>>();
            for (int team = 1; team <= 6; team++) {
                var members = new ArrayList<Map<String, Object>>();
                for (int member = 1; member <= segmentCount; member++) {
                    members.add(Map.of("name", "R" + segmentCount + "T" + team + "P" + member,
                            "captain", member == 1));
                }
                teams.add(Map.of("name", "R" + segmentCount + "Team" + team, "members", members));
            }
            Map<String, Object> body = new LinkedHashMap<>(relayCupBody("segments-" + segmentCount));
            body.put("teams", teams);
            body.put("rule", Map.of("bestOf", 1, "gamesToWin", 1, "pointsToWin", 10,
                    "enableDeuce", false, "capPoint", segmentCount));
            String tournamentId = ok(request(OWNER, "POST", "/api/v1/tournaments", body, null))
                    .path("tournamentId").asText();
            grant(tournamentId, "r", "SCORER");
            MatchRecord match = matchRecordMapper.selectList(new QueryWrapper<MatchRecord>()
                    .eq("tournament_id", tournamentId).orderByAsc("round_num", "id")).get(0);
            String token = "segments-" + segmentCount;
            ok(lock("r", match.getId(), token));
            var items = new ArrayList<Map<String, Object>>();
            List<TournamentTeamMember> leftMembers = teamMemberMapper.selectList(
                    new QueryWrapper<TournamentTeamMember>().eq("tournament_id", tournamentId)
                            .eq("participant_id", match.getLeftPlayerId()).orderByAsc("display_order", "id"));
            List<TournamentTeamMember> rightMembers = teamMemberMapper.selectList(
                    new QueryWrapper<TournamentTeamMember>().eq("tournament_id", tournamentId)
                            .eq("participant_id", match.getRightPlayerId()).orderByAsc("display_order", "id"));
            assertEquals(segmentCount, leftMembers.size());
            assertEquals(segmentCount, rightMembers.size());
            for (int segment = 1; segment <= segmentCount; segment++) {
                int index = segment - 1;
                items.add(Map.of("itemCode", "R" + segment,
                        "leftMemberIds", List.of(leftMembers.get(index).getId(),
                                leftMembers.get((index + 1) % segmentCount).getId()),
                        "rightMemberIds", List.of(rightMembers.get(index).getId(),
                                rightMembers.get((index + 1) % segmentCount).getId())));
            }
            ok(saveLineup("r", token, match.getId(), objectMapper.valueToTree(Map.of("items", items))));

            var events = new ArrayList<Map<String, Object>>();
            var splits = new ArrayList<Map<String, Integer>>();
            Map<String, Object> runtime = Map.of();
            for (int segment = 1; segment <= segmentCount; segment++) {
                int target = segment * 10;
                for (int score = (segment - 1) * 10 + 1; score <= target; score++) {
                    if (score == target) {
                        splits.add(Map.of("segmentNo", segment, "leftScore", target, "rightScore", 0));
                    }
                    runtime = RelayScoringFixture.append(objectMapper, events, runtime, splits, segment,
                            score, 0, "left", "score", score == target && segment < segmentCount,
                            score == target && segment == segmentCount);
                }
                if (segment < segmentCount) {
                    runtime = RelayScoringFixture.append(objectMapper, events, runtime, splits, segment + 1,
                            target, 0, "left", segment % 2 == 1 ? "side_switch" : "segment_continue",
                            false, false);
                }
            }
            uploadRelayEvents("r", token, match.getId(), events);
            var requestedSegments = new ArrayList<Map<String, Object>>();
            for (int segment = 1; segment <= segmentCount; segment++) {
                requestedSegments.add(Map.of("gameNo", segment, "leftScore", segment * 10,
                        "rightScore", 0, "winnerSide", "left"));
            }
            Map<String, Object> finishBody = validFinishReq();
            finishBody.put("leftScore", segmentCount * 10);
            finishBody.put("rightScore", 0);
            finishBody.put("gameScores", List.of(Map.of("gameNo", 1, "leftScore", segmentCount * 10,
                    "rightScore", 0, "winnerSide", "left")));
            finishBody.put("relaySegmentScores", requestedSegments);
            ok(finish("r", token, match.getId(), finishBody));
            assertEquals(segmentCount * 10 + segmentCount - 1, eventCount(match.getId()));
            assertEquals(segmentCount * 10 + ":0", match(match.getId()).getScoreDisplay());
            assertEquals(segmentCount, objectMapper.readTree(match(match.getId()).getGameScores()).size());
            JsonNode rows = ok(request(OWNER, "GET", "/api/v1/tournaments/" + tournamentId
                    + "/group-standings", null, null)).at("/groups/0/standings");
            int checked = 0;
            for (JsonNode row : rows) {
                String participant = row.path("playerId").asText();
                boolean left = match.getLeftPlayerId().equals(participant);
                if (!left && !match.getRightPlayerId().equals(participant)) continue;
                checked++;
                assertEquals(left ? 1 : 0, row.path("matchWins").asInt());
                assertEquals(left ? segmentCount * 10 : 0, row.path("pointsFor").asInt());
                assertEquals(left ? 0 : segmentCount * 10, row.path("pointsAgainst").asInt());
            }
            assertEquals(2, checked);
            assertStatus(finish("r", token, match.getId(), finishBody), 400);
            assertEquals(1, matchWins(tournamentId, match.getLeftPlayerId()));
            System.out.println("RELAY_SEGMENT_CONFIG segments=" + segmentCount
                    + " score=" + segmentCount * 10 + ":0 events=" + eventCount(match.getId()));
        }
    }
}
