package com.scoring.backend.service.tournament;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.domain.entity.MatchEvent;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.domain.vo.TournamentLiveVO;
import com.scoring.backend.mapper.MatchEventMapper;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import com.scoring.backend.mapper.UserMapper;
import com.scoring.backend.service.match.MatchLockService;
import com.scoring.backend.service.match.IdleSessionService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
public class TournamentLiveService {
    private final TournamentAccessGuard access;
    private final TournamentDivisionMapper divisions;
    private final MatchRecordMapper matches;
    private final MatchEventMapper events;
    private final PlayerMapper players;
    private final UserMapper users;
    private final ObjectMapper json;
    private final MatchLockService lockService;

    public TournamentLiveService(TournamentAccessGuard access,
            TournamentDivisionMapper divisions, MatchRecordMapper matches, MatchEventMapper events,
            PlayerMapper players, UserMapper users, ObjectMapper json, MatchLockService lockService) {
        this.access = access;
        this.divisions = divisions;
        this.matches = matches;
        this.events = events;
        this.players = players;
        this.users = users;
        this.json = json;
        this.lockService = lockService;
    }

    public record RefereeSession(String matchId, String refereeName, IdleSessionService.Management session) {}

    @Transactional(readOnly = true)
    public List<RefereeSession> refereeSessions(String userId, String tournamentId, String divisionId) {
        access.requireCreatorOrAdmin(userId, tournamentId);
        TournamentDivision division = divisions.selectById(divisionId);
        if (division == null || !tournamentId.equals(division.getTournamentId())) {
            throw new IllegalArgumentException("组别不存在");
        }
        LocalDateTime now = LocalDateTime.now();
        List<MatchRecord> locked = matches.selectList(new QueryWrapper<MatchRecord>()
                .eq("tournament_id", tournamentId).eq("division_id", divisionId)
                .notIn("status", 2, 3).isNotNull("legacy_activity_at").gt("lock_expire_time", now)
                .orderByAsc("round_num", "match_index", "id"))
                .stream().filter(lockService::isLockActive).toList();
        if (locked.isEmpty()) return List.of();
        Map<String, String> names = new HashMap<>();
        for (User user : users.selectBatchIds(locked.stream().map(MatchRecord::getLockedByUserId).distinct().toList())) {
            names.put(user.getId(), user.getNickname());
        }
        return locked.stream().map(m -> new RefereeSession(m.getId(), names.get(m.getLockedByUserId()),
                IdleSessionService.management(m, now))).toList();
    }

    @Transactional(readOnly = true)
    public TournamentLiveVO get(String userId, String tournamentId, String divisionId) {
        Tournament tournament = access.requireTournament(tournamentId);
        access.requireCreatorOrAdmin(userId, tournament);
        TournamentDivision division = divisions.selectById(divisionId);
        if (division == null || !tournamentId.equals(division.getTournamentId())) {
            throw new IllegalArgumentException("组别不存在");
        }
        if (!Objects.equals(tournament.getSportType(), 0) || !Objects.equals(tournament.getParticipantType(), 0)
                || !Objects.equals(division.getParticipantType(), 0)
                || (division.getEntryPlayerCount() != null && division.getEntryPlayerCount() != 1)) {
            throw new IllegalArgumentException("现场摘要仅支持羽毛球个人单打");
        }

        Map<String, String> playerNames = new HashMap<>();
        for (Player player : players.selectList(new QueryWrapper<Player>()
                .select("id", "name").eq("division_id", divisionId).eq("tournament_id", tournamentId))) {
            playerNames.put(player.getId(), player.getName());
        }
        List<MatchRecord> rows = matches.selectList(new QueryWrapper<MatchRecord>()
                .eq("division_id", divisionId).eq("tournament_id", tournamentId)
                .orderByAsc("stage_type", "group_no", "round_num", "match_index", "id"));
        List<TournamentLiveVO.Fixture> fixtures = new ArrayList<>();
        List<MatchRecord> active = new ArrayList<>();
        for (MatchRecord match : rows) {
            boolean finished = Objects.equals(match.getStatus(), 2) || Objects.equals(match.getStatus(), 3);
            boolean paired = hasParticipant(match.getLeftPlayerId()) && hasParticipant(match.getRightPlayerId());
            // 自动轮空不计入进度，等待晋级的半决赛、决赛仍计入赛程分母。
            if (finished && !paired) continue;
            fixtures.add(new TournamentLiveVO.Fixture(match.getId(), match.getStageType(), match.getGroupNo(),
                    match.getRoundNum(), match.getMatchRole(), playerNames.get(match.getLeftPlayerId()),
                    playerNames.get(match.getRightPlayerId()), finished, match.getCourtNo()));
            if (paired && !finished) active.add(match);
        }

        TournamentLiveVO result = new TournamentLiveVO();
        result.setServerTime(LocalDateTime.now());
        result.setKnockoutGenerated(Boolean.TRUE.equals(division.getKnockoutGenerated()));
        result.setFixtures(fixtures);
        result.setMatches(active.isEmpty() ? List.of() : summarize(active, true));
        return result;
    }

    List<TournamentLiveVO.Match> summarize(List<MatchRecord> active, boolean includeManagement) {
        List<String> ids = active.stream().map(MatchRecord::getId).toList();
        Map<String, MatchEvent> latest = new HashMap<>();
        Map<String, JsonNode> runtimes = new HashMap<>();
        Set<String> scored = new HashSet<>();
        List<String> checkHistory = new ArrayList<>();
        for (MatchEvent event : events.selectLatestByMatchIds(ids)) {
            String id = event.getMatchId();
            latest.put(id, event);
            JsonNode payload = payload(event);
            runtimes.put(id, payload.path("runtime"));
            if ("score_snapshot".equals(event.getEventType()) && "score".equals(payload.path("reason").asText())) {
                scored.add(id);
            } else if (event.getEventSeq() > 1) {
                checkHistory.add(id);
            }
        }
        // 仅对最新动作为撤销、换边等的场次补查得分依据。撤销至 0:0 仍有开赛历史。
        if (!checkHistory.isEmpty()) {
            List<MatchEvent> snapshots = events.selectList(new QueryWrapper<MatchEvent>()
                    .select("match_id", "payload_json").in("match_id", checkHistory)
                    .eq("event_type", "score_snapshot"));
            for (MatchEvent event : snapshots) {
                if (!scored.contains(event.getMatchId()) && "score".equals(payload(event).path("reason").asText())) {
                    scored.add(event.getMatchId());
                }
            }
        }

        Map<String, String> holders = new HashMap<>();
        for (MatchRecord match : active) {
            if (lockService.isLockActive(match)) holders.put(match.getId(), match.getLockedByUserId());
        }
        Map<String, String> names = new HashMap<>();
        if (includeManagement && !holders.isEmpty()) {
            for (User user : users.selectBatchIds(new HashSet<>(holders.values()))) {
                names.put(user.getId(), user.getNickname());
            }
        }

        List<TournamentLiveVO.Match> out = new ArrayList<>();
        for (MatchRecord match : active) {
            String id = match.getId();
            MatchEvent last = latest.get(id);
            JsonNode runtime = runtimes.getOrDefault(id, MissingNode.getInstance());
            boolean ended = runtime.path("matchEnded").asBoolean(false);
            boolean locked = holders.containsKey(id);
            if (!locked && !scored.contains(id) && !ended) continue;
            TournamentLiveVO.Match row = new TournamentLiveVO.Match();
            row.setMatchId(id);
            row.setHasScored(scored.contains(id));
            row.setMatchEnded(ended);
            row.setLocked(locked);
            if (includeManagement && locked) {
                row.setRefereeName(names.get(holders.get(id)));
                row.setSession(IdleSessionService.management(match, LocalDateTime.now()));
            }
            row.setLeftGameWins(number(runtime, "leftGameWins", match.getLeftGameWins()));
            row.setRightGameWins(number(runtime, "rightGameWins", match.getRightGameWins()));
            if (last != null) {
                row.setCurrentGameNo(number(runtime, "currentGameNo", last.getGameNo()));
                row.setLeftScore(number(runtime, "leftScore", last.getLeftScore()));
                row.setRightScore(number(runtime, "rightScore", last.getRightScore()));
                row.setServeSide(runtime.path("serveSide").asText(last.getServeSide()));
                row.setLastEventAt(last.getCreateTime());
            }
            out.add(row);
        }
        return out;
    }

    private JsonNode payload(MatchEvent event) {
        if (event.getPayloadJson() == null) return MissingNode.getInstance();
        try {
            return json.readTree(event.getPayloadJson());
        } catch (JsonProcessingException ex) {
            return MissingNode.getInstance();
        }
    }

    private Integer number(JsonNode runtime, String key, Integer fallback) {
        JsonNode value = runtime.path(key);
        if (value.canConvertToInt()) return value.intValue();
        return fallback;
    }

    private boolean hasParticipant(String id) {
        return id != null && !id.isBlank();
    }
}
