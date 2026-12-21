package com.scoring.backend.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.TournamentRefereeGrant;
import com.scoring.backend.domain.entity.TournamentTeamMember;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.TournamentRefereeGrantMapper;
import com.scoring.backend.mapper.TournamentTeamMemberMapper;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.ScoringBackendApplication;
import com.scoring.backend.service.AuthService;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        "spring.datasource.url=jdbc:h2:mem:relay_cups;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-h2.sql",
        "app.rate-limit.enabled=false",
        "app.auth.jwt-secret=test-secret",
        "logging.level.com.scoring.backend.infra.logging.RequestLoggingFilter=warn"
})
class RelayRoundRobinIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MatchRecordMapper matchRecordMapper;

    @Autowired
    private com.scoring.backend.mapper.TournamentMapper tournamentMapper;

    @Autowired
    private TournamentTeamMemberMapper tournamentTeamMemberMapper;

    @Autowired
    private TournamentRefereeGrantMapper tournamentRefereeGrantMapper;

    @Autowired
    private UserMapper userMapper;

    @MockBean
    private AuthService authService;

    private ExecutorService pool;
    private BufferedWriter matchWriter;
    private BufferedWriter cupWriter;
    private Path runDir;
    private String runLabel;
    private int seedBase;
    private final List<Map<String, Object>> failures = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger totalMatches = new AtomicInteger();
    private final AtomicInteger okMatches = new AtomicInteger();
    private final AtomicLong totalEvents = new AtomicLong();
    private final AtomicInteger totalSegments = new AtomicInteger();
    private final Map<Integer, Map<String, Object>> perPoints = new ConcurrentHashMap<>();

    private String relayLineupBody6(List<TournamentTeamMember> left, List<TournamentTeamMember> right) {
        return """
                {
                  "items": [
                    {"itemCode": "R1", "leftMemberIds": ["%s", "%s"], "rightMemberIds": ["%s", "%s"]},
                    {"itemCode": "R2", "leftMemberIds": ["%s", "%s"], "rightMemberIds": ["%s", "%s"]},
                    {"itemCode": "R3", "leftMemberIds": ["%s", "%s"], "rightMemberIds": ["%s", "%s"]},
                    {"itemCode": "R4", "leftMemberIds": ["%s", "%s"], "rightMemberIds": ["%s", "%s"]},
                    {"itemCode": "R5", "leftMemberIds": ["%s", "%s"], "rightMemberIds": ["%s", "%s"]},
                    {"itemCode": "R6", "leftMemberIds": ["%s", "%s"], "rightMemberIds": ["%s", "%s"]}
                  ]
                }
                """.formatted(
                left.get(0).getId(), left.get(1).getId(), right.get(0).getId(), right.get(1).getId(),
                left.get(1).getId(), left.get(2).getId(), right.get(1).getId(), right.get(2).getId(),
                left.get(2).getId(), left.get(3).getId(), right.get(2).getId(), right.get(3).getId(),
                left.get(3).getId(), left.get(4).getId(), right.get(3).getId(), right.get(4).getId(),
                left.get(4).getId(), left.get(5).getId(), right.get(4).getId(), right.get(5).getId(),
                left.get(5).getId(), left.get(0).getId(), right.get(5).getId(), right.get(0).getId()
        );
    }

    private List<TournamentTeamMember> membersByParticipant(String tournamentId, String participantId) {
        List<TournamentTeamMember> members = tournamentTeamMemberMapper.selectList(new QueryWrapper<TournamentTeamMember>()
                .eq("tournament_id", tournamentId)
                .eq("participant_id", participantId)
                .orderByAsc("display_order", "id"));
        assertEquals(6, members.size());
        return members;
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

    private void grantReferee(String tournamentId, String userId) {
        TournamentRefereeGrant grant = new TournamentRefereeGrant();
        grant.setTournamentId(tournamentId);
        grant.setUserId(userId);
        tournamentRefereeGrantMapper.insert(grant);
    }

    private MockHttpServletRequestBuilder buildRequest(String path, Object body) throws Exception {
        var request = body == null ? get(path) : path.endsWith("/lock") || path.endsWith("/release")
                || path.endsWith("/heartbeat") || path.endsWith("/tournaments") ? post(path) : put(path);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsBytes(body));
        return request;
    }

    private JsonNode rawCall(String user, String path, String token, Object body) throws Exception {
        var request = buildRequest(path, body);
        if (token != null) request.header("X-Match-Lock-Token", token);
        var response = mockMvc.perform(request.header("Authorization", "Bearer " + user)).andReturn().getResponse();
        return objectMapper.readTree(response.getContentAsByteArray());
    }

    private JsonNode call(String user, String path, String token, Object body, int expected) throws Exception {
        var json = rawCall(user, path, token, body);
        assertEquals(expected, json.path("code").asInt(-1), () -> path + " " + json);
        return json.path("data");
    }

    private String createCup(int pointsToWin, int n) throws Exception {
        var teams = new ArrayList<Object>();
        for (int i = 1; i <= 6; i++) {
            var members = new ArrayList<Object>();
            for (int j = 1; j <= 6; j++) members.add(Map.of("name", "T" + i + "P" + j, "captain", j == 1));
            teams.add(Map.of("name", "Team" + i, "members", members));
        }
        var body = Map.of("sportType", 0, "participantType", 1, "teamMatchTemplate", 2,
                "name", "Relay-" + pointsToWin + "-" + n,
                "tournamentType", 2, "roundRobinRounds", 1, "teams", teams,
                "rule", Map.of("bestOf", 1, "gamesToWin", 1, "pointsToWin", pointsToWin,
                        "enableDeuce", false, "capPoint", 6));
        String id = call("owner", "/api/v1/tournaments", null, body, 0).get("tournamentId").asText();
        for (int i = 0; i < 3; i++) grantReferee(id, "ref" + i);
        return id;
    }

    private static int[] parseInts(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return new int[]{fallback};
        String[] parts = raw.split(",");
        List<Integer> values = new ArrayList<>();
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) values.add(Integer.parseInt(trimmed));
        }
        if (values.isEmpty()) return new int[]{fallback};
        return values.stream().mapToInt(Integer::intValue).toArray();
    }

    private synchronized void writeLine(BufferedWriter writer, Map<String, Object> record) {
        try {
            writer.write(objectMapper.writeValueAsString(record));
            writer.newLine();
            writer.flush();
        } catch (IOException e) {
            throw new IllegalStateException("failed to write relay test log", e);
        }
    }

    private void recordMatchStats(int pointsToWin, int events, boolean ok) {
        Map<String, Object> stats = perPoints.computeIfAbsent(pointsToWin, k -> Collections.synchronizedMap(new LinkedHashMap<>()));
        synchronized (stats) {
            stats.merge("matchesAttempted", 1, (a, b) -> ((Integer) a) + ((Integer) b));
            if (ok) stats.merge("matchesOk", 1, (a, b) -> ((Integer) a) + ((Integer) b));
            stats.merge("events", events, (a, b) -> ((Integer) a) + ((Integer) b));
            stats.merge("segments", ok ? 6 : 0, (a, b) -> ((Integer) a) + ((Integer) b));
        }
    }

    private void recordCupStat(int pointsToWin, boolean ok) {
        Map<String, Object> stats = perPoints.computeIfAbsent(pointsToWin, k -> Collections.synchronizedMap(new LinkedHashMap<>()));
        synchronized (stats) {
            stats.merge("cupsAttempted", 1, (a, b) -> ((Integer) a) + ((Integer) b));
            if (ok) stats.merge("cupsOk", 1, (a, b) -> ((Integer) a) + ((Integer) b));
        }
    }

    @Test
    void threeCourts() throws Exception {
        when(authService.verifyToken(anyString())).thenAnswer(inv -> inv.getArgument(0));
        for (String user : List.of("owner", "ref0", "ref1", "ref2")) userMapper.insert(buildUser(user));

        int[] pointsConfig = parseInts(System.getProperty("relay.points", "10"), 10);
        int[] cupsConfig = parseInts(System.getProperty("relay.cups", "1"), 1);
        seedBase = Integer.parseInt(System.getProperty("relay.seedBase", "0"));
        runLabel = System.getProperty("relay.runLabel");
        if (runLabel == null || runLabel.isBlank()) {
            runLabel = "run-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        }
        Path baseDir = Paths.get(System.getProperty("relay.logDir", "target/relay-test-logs"));
        runDir = baseDir.resolve(runLabel);
        Files.createDirectories(runDir);
        matchWriter = Files.newBufferedWriter(runDir.resolve("matches.jsonl"), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        cupWriter = Files.newBufferedWriter(runDir.resolve("cups.jsonl"), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        String startedAt = LocalDateTime.now().toString();
        long suiteStart = System.currentTimeMillis();
        pool = Executors.newFixedThreadPool(3);
        try {
            for (int pi = 0; pi < pointsConfig.length; pi++) {
                int points = pointsConfig[pi];
                int cups = pi < cupsConfig.length ? cupsConfig[pi] : cupsConfig[cupsConfig.length - 1];
                for (int cup = 0; cup < cups; cup++) {
                    long cupStart = System.currentTimeMillis();
                    try {
                        runCup(points, cup);
                        recordCupStat(points, true);
                    } catch (Throwable t) {
                        recordCupStat(points, false);
                        Map<String, Object> failureCup = new LinkedHashMap<>();
                        failureCup.put("type", "cup-failure");
                        failureCup.put("pointsToWin", points);
                        failureCup.put("cupIndex", cup);
                        failureCup.put("timestamp", LocalDateTime.now().toString());
                        failureCup.put("error", t.toString());
                        failureCup.put("durationMs", System.currentTimeMillis() - cupStart);
                        writeLine(cupWriter, failureCup);
                        failures.add(Map.of("scope", "cup", "pointsToWin", points, "cupIndex", cup, "error", t.toString()));
                    }
                }
            }
        } finally {
            pool.shutdownNow();
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("runLabel", runLabel);
            summary.put("startedAt", startedAt);
            summary.put("finishedAt", LocalDateTime.now().toString());
            summary.put("durationMs", System.currentTimeMillis() - suiteStart);
            summary.put("pointsConfig", pointsConfig);
            summary.put("cupsConfig", cupsConfig);
            summary.put("seedBase", seedBase);
            summary.put("totalMatchesAttempted", totalMatches.get());
            summary.put("matchesOk", okMatches.get());
            summary.put("failedCount", failures.size());
            summary.put("totalSegments", totalSegments.get());
            summary.put("totalEvents", totalEvents.get());
            summary.put("byPoints", perPoints);
            summary.put("failures", failures);
            summary.put("logFiles", List.of("matches.jsonl", "cups.jsonl", "summary.json"));
            Files.writeString(runDir.resolve("summary.json"),
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(summary),
                    StandardCharsets.UTF_8);
            try {
                matchWriter.close();
                cupWriter.close();
            } catch (IOException ignored) {
            }
            System.out.println("Relay suite finished: label=" + runLabel
                    + " matches=" + okMatches.get() + "/" + totalMatches.get()
                    + " segments=" + totalSegments.get() + " events=" + totalEvents.get()
                    + " failures=" + failures.size() + " logDir=" + runDir.toAbsolutePath());
        }
        assertEquals(0, failures.size(), () -> "relay failures: " + failures);
    }

    private void runCup(int pointsToWin, int cupIndex) throws Exception {
        long cupStart = System.currentTimeMillis();
        Map<String, Object> cupLog = new LinkedHashMap<>();
        cupLog.put("type", "cup");
        cupLog.put("pointsToWin", pointsToWin);
        cupLog.put("cupIndex", cupIndex);
        cupLog.put("startedAt", LocalDateTime.now().toString());
        String id = createCup(pointsToWin, cupIndex);
        cupLog.put("tournamentId", id);
        var matches = matchRecordMapper.selectList(new QueryWrapper<MatchRecord>()
                .eq("tournament_id", id).orderByAsc("round_num", "id"));
        assertEquals(15, matches.size());
        cupLog.put("matchCount", matches.size());
        var pairs = new HashSet<Set<String>>();
        var wins = new HashMap<String, Integer>();
        List<Map<String, Object>> roundLogs = new ArrayList<>();
        for (int round = 0; round < 5; round++) {
            var playing = new HashSet<String>();
            var jobs = new ArrayList<Callable<String>>();
            var gate = new CyclicBarrier(3);
            List<Map<String, Object>> courtLogs = new ArrayList<>();
            for (int court = 0; court < 3; court++) {
                int index = round * 3 + court;
                var match = matches.get(index);
                assertTrue(pairs.add(Set.of(match.getLeftPlayerId(), match.getRightPlayerId())));
                playing.add(match.getLeftPlayerId());
                playing.add(match.getRightPlayerId());
                int seed = seedBase + 15 * cupIndex + index;
                int roundFinal = round;
                int courtFinal = court;
                courtLogs.add(new LinkedHashMap<>(Map.of(
                        "court", courtFinal + 1,
                        "matchId", match.getId(),
                        "leftParticipantId", match.getLeftPlayerId(),
                        "rightParticipantId", match.getRightPlayerId())));
                jobs.add(() -> playLogged(id, match, pointsToWin, seed, cupIndex, roundFinal, courtFinal, gate));
            }
            assertEquals(6, playing.size());
            var results = pool.invokeAll(jobs);
            for (var future : results) wins.merge(future.get(), 1, Integer::sum);
            Map<String, Object> roundLog = new LinkedHashMap<>();
            roundLog.put("round", round + 1);
            roundLog.put("courts", courtLogs);
            roundLog.put("distinctPlayers", playing.size());
            roundLog.put("status", "ok");
            roundLogs.add(roundLog);
        }
        var table = call("owner", "/api/v1/tournaments/" + id + "/group-standings", null, null, 0);
        assertTrue(table.path("allGroupMatchesFinished").asBoolean(), table::toString);
        var rows = table.at("/groups/0/standings");
        assertEquals(6, rows.size());
        List<Map<String, Object>> standingsLog = new ArrayList<>();
        for (var row : rows) {
            int won = wins.getOrDefault(row.get("playerId").asText(), 0);
            assertEquals(won, row.get("matchWins").asInt());
            assertEquals(5 - won, row.get("matchLosses").asInt());
            int pointsFor = 0;
            int pointsAgainst = 0;
            String team = row.get("playerId").asText();
            for (Map<String, Object> round : roundLogs) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> courts = (List<Map<String, Object>>) round.get("courts");
                for (Map<String, Object> court : courts) {
                    String[] score = matchRecordMapper.selectById((String) court.get("matchId"))
                            .getScoreDisplay().split(":");
                    int left = Integer.parseInt(score[0]);
                    int right = Integer.parseInt(score[1]);
                    if (team.equals(court.get("leftParticipantId"))) {
                        pointsFor += left;
                        pointsAgainst += right;
                    } else if (team.equals(court.get("rightParticipantId"))) {
                        pointsFor += right;
                        pointsAgainst += left;
                    }
                }
            }
            assertEquals(pointsFor, row.path("pointsFor").asInt());
            assertEquals(pointsAgainst, row.path("pointsAgainst").asInt());
            Map<String, Object> rowLog = new LinkedHashMap<>();
            rowLog.put("rank", row.path("rank").asInt());
            rowLog.put("playerId", row.get("playerId").asText());
            rowLog.put("matchWins", row.get("matchWins").asInt());
            rowLog.put("matchLosses", row.get("matchLosses").asInt());
            rowLog.put("expectedWins", won);
            standingsLog.add(rowLog);
        }
        cupLog.put("uniquePairs", pairs.size());
        cupLog.put("rounds", roundLogs);
        cupLog.put("allGroupMatchesFinished", true);
        cupLog.put("standings", standingsLog);
        cupLog.put("standingsVerified", true);
        call("owner", "/api/v1/tournaments/" + id + "/archive", null, Map.of(), 0);
        assertTrue(tournamentMapper.selectById(id).getArchived());
        cupLog.put("archived", true);
        cupLog.put("status", "ok");
        cupLog.put("durationMs", System.currentTimeMillis() - cupStart);
        writeLine(cupWriter, cupLog);
    }

    private String playLogged(String tournamentId, MatchRecord match, int pointsToWin, int seed,
                              int cupIndex, int roundIdx, int courtIdx, CyclicBarrier gate) throws Exception {
        long start = System.currentTimeMillis();
        Map<String, Object> log = new LinkedHashMap<>();
        log.put("type", "match");
        log.put("pointsToWin", pointsToWin);
        log.put("cupIndex", cupIndex);
        log.put("round", roundIdx + 1);
        log.put("court", courtIdx + 1);
        log.put("matchId", match.getId());
        log.put("tournamentId", tournamentId);
        log.put("leftParticipantId", match.getLeftPlayerId());
        log.put("rightParticipantId", match.getRightPlayerId());
        log.put("startedAt", LocalDateTime.now().toString());
        totalMatches.incrementAndGet();
        try {
            String winner = play(tournamentId, match, pointsToWin, seed, gate, log);
            Integer eventsCount = (Integer) log.get("eventsCount");
            totalEvents.addAndGet(eventsCount == null ? 0 : eventsCount);
            totalSegments.addAndGet(6);
            okMatches.incrementAndGet();
            recordMatchStats(pointsToWin, eventsCount == null ? 0 : eventsCount, true);
            log.put("status", "ok");
            return winner;
        } catch (Throwable t) {
            recordMatchStats(pointsToWin, 0, false);
            failures.add(Map.of("scope", "match", "pointsToWin", pointsToWin, "cupIndex", cupIndex,
                    "matchId", match.getId(), "error", t.toString()));
            log.put("status", "failed");
            log.put("error", t.toString());
            throw t;
        } finally {
            log.put("durationMs", System.currentTimeMillis() - start);
            writeLine(matchWriter, log);
        }
    }

    private String play(String id, MatchRecord m, int pointsToWin, int seed, CyclicBarrier gate, Map<String, Object> log) throws Exception {
        String path = "/api/v1/matches/" + m.getId();
        String user = "ref" + (seed % 3);
        String token = "device-" + seed;
        var session = Map.of("lockToken", token);
        log.put("referee", user);
        log.put("lockToken", token);
        JsonNode lock = call(user, path + "/lock", null, session, 0);
        assertTrue(lock.get("success").asBoolean());
        log.put("lockSuccess", true);
        JsonNode foreignLock = rawCall("owner", path + "/lock", null, Map.of("lockToken", "owner-other"));
        assertFalse(foreignLock.path("data").path("success").asBoolean(), foreignLock::toString);
        assertEquals(0, foreignLock.path("code").asInt(-1), foreignLock::toString);
        log.put("foreignAccountLockBlocked", Map.of(
                "code", foreignLock.path("code").asInt(-1),
                "success", foreignLock.path("data").path("success").asBoolean()));

        var lineup = objectMapper.readTree(relayLineupBody6(
                membersByParticipant(id, m.getLeftPlayerId()),
                membersByParticipant(id, m.getRightPlayerId())));
        JsonNode wrongLineup = rawCall(user, path + "/team-lineup", "wrong", lineup);
        assertEquals(403, wrongLineup.path("code").asInt(-1), wrongLineup::toString);
        log.put("wrongTokenLineup", Map.of(
                "code", wrongLineup.path("code").asInt(-1),
                "message", wrongLineup.path("message").asText("")));
        call(user, path + "/team-lineup", token, lineup, 0);

        int l = 0, r = 0;
        var random = new Random(seed);
        var segments = new ArrayList<Object>();
        var events = new ArrayList<Map<String, Object>>();
        var splits = new ArrayList<Map<String, Integer>>();
        Map<String, Object> runtime = Map.of();
        List<Map<String, Object>> segmentLogs = new ArrayList<>();
        Map<String, Object> rejectionLog = new LinkedHashMap<>();
        for (int g = 1; g <= 6; g++) {
            int from = events.size();
            int target = pointsToWin * g;
            if (g > 1) {
                runtime = RelayScoringFixture.append(objectMapper, events, runtime, splits, g, l, r,
                        (String) runtime.get("lastScoredSide"), "side_switch", false, false);
            }
            while (Math.max(l, r) < target) {
                boolean left = random.nextBoolean();
                if (left) l++; else r++;
                boolean reached = Math.max(l, r) == target;
                if (reached) splits.add(Map.of("segmentNo", g, "leftScore", l, "rightScore", r));
                runtime = RelayScoringFixture.append(objectMapper, events, runtime, splits, g, l, r,
                        left ? "left" : "right", "score", reached && g < 6, reached && g == 6);
            }
            segments.add(Map.of("gameNo", g, "leftScore", l, "rightScore", r, "winnerSide", l > r ? "left" : "right"));
            var batch = Map.of("events", events.subList(from, events.size()));
            if (g == 1) {
                JsonNode wrongEvents = rawCall(user, path + "/events", "wrong", batch);
                assertEquals(403, wrongEvents.path("code").asInt(-1), wrongEvents::toString);
                rejectionLog.put("wrongTokenEvents", Map.of(
                        "code", wrongEvents.path("code").asInt(-1),
                        "message", wrongEvents.path("message").asText("")));
            }
            call(user, path + "/events", token, batch, 0);
            Map<String, Object> segmentLog = new LinkedHashMap<>();
            segmentLog.put("gameNo", g);
            segmentLog.put("targetScore", target);
            segmentLog.put("leftScore", l);
            segmentLog.put("rightScore", r);
            segmentLog.put("winnerSide", l > r ? "left" : "right");
            segmentLog.put("eventsAdded", events.size() - from);
            segmentLog.put("scoringEventsAdded", events.size() - from - (g > 1 ? 1 : 0));
            segmentLog.put("eventsTotal", events.size());
            segmentLog.put("status", "ok");
            segmentLogs.add(segmentLog);
            if (g == 3) {
                JsonNode duplicate = rawCall(user, path + "/events", token, batch);
                assertEquals(0, duplicate.path("code").asInt(-1), duplicate::toString);
                JsonNode heartbeat = rawCall(user, path + "/heartbeat", null, session);
                assertEquals(0, heartbeat.path("code").asInt(-1), heartbeat::toString);
                assertTrue(heartbeat.path("data").path("success").asBoolean(), heartbeat::toString);
                int recordEvents = call(user, path + "/record", null, null, 0).path("events").size();
                assertEquals(events.size(), recordEvents);
                segmentLog.put("duplicateUpload", Map.of(
                        "code", duplicate.path("code").asInt(-1),
                        "eventsVisibleAfterDuplicate", recordEvents,
                        "expectedEvents", events.size()));
                segmentLog.put("heartbeatSuccess", true);
            }
        }
        log.put("segments", segmentLogs);
        log.put("rejections", rejectionLog);
        log.put("segmentCount", segments.size());
        log.put("eventsCount", events.size());

        String side = l > r ? "left" : "right";
        var finish = Map.of("winnerSide", side, "leftScore", l, "rightScore", r, "leftGameWins", l > r ? 1 : 0,
                "rightGameWins", l > r ? 0 : 1,
                "gameScores", List.of(Map.of("gameNo", 1, "leftScore", l, "rightScore", r, "winnerSide", side)),
                "relaySegmentScores", segments);
        JsonNode wrongFinish = rawCall(user, path + "/finish", "wrong", finish);
        assertEquals(403, wrongFinish.path("code").asInt(-1), wrongFinish::toString);
        rejectionLog.put("wrongTokenFinish", Map.of(
                "code", wrongFinish.path("code").asInt(-1),
                "message", wrongFinish.path("message").asText("")));
        gate.await(10, TimeUnit.SECONDS);
        call(user, path + "/finish", token, finish, 0);
        call(user, path + "/release", null, session, 0);
        var saved = matchRecordMapper.selectById(m.getId());
        String winner = l > r ? m.getLeftPlayerId() : m.getRightPlayerId();
        assertEquals(winner, saved.getWinnerId());
        assertNull(saved.getLockToken());
        assertEquals(objectMapper.valueToTree(segments), objectMapper.readTree(saved.getGameScores()));
        log.put("winnerSide", side);
        log.put("winnerId", winner);
        log.put("finalLeftScore", l);
        log.put("finalRightScore", r);
        log.put("persistedWinnerId", saved.getWinnerId());
        log.put("persistedLockToken", saved.getLockToken());
        log.put("persistedGameScores", objectMapper.readTree(saved.getGameScores()));
        var record = call(user, path + "/record", null, null, 0).path("events");
        assertEquals(events.size(), record.size());
        int mismatches = 0;
        for (int i = 0; i < events.size(); i++) {
            JsonNode expected = objectMapper.valueToTree(events.get(i));
            for (String field : List.of("eventSeq", "gameNo", "leftScore", "rightScore", "serveSide", "eventType", "payloadJson")) {
                if (!expected.get(field).equals(record.get(i).get(field))) mismatches++;
                assertEquals(expected.get(field), record.get(i).get(field), field);
            }
        }
        log.put("recordReadbackEvents", record.size());
        log.put("recordReadbackMismatches", mismatches);
        log.put("lockReleased", true);
        return winner;
    }
}
