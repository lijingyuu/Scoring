package com.scoring.backend.service.tournament;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.common.ForbiddenException;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.domain.vo.TournamentDisplayVO;
import com.scoring.backend.domain.vo.TournamentDisplayVO.*;
import com.scoring.backend.domain.vo.TournamentLiveVO;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
public class TournamentDisplayService {
    private final TournamentAccessGuard access;
    private final TournamentDivisionMapper divisions;
    private final MatchRecordMapper matches;
    private final PlayerMapper players;
    private final TournamentLiveService live;
    private final TournamentRankingService ranking;
    private final ObjectMapper json;

    public TournamentDisplayService(TournamentAccessGuard access, TournamentDivisionMapper divisions,
            MatchRecordMapper matches, PlayerMapper players, TournamentLiveService live,
            TournamentRankingService ranking, ObjectMapper json) {
        this.access = access;
        this.divisions = divisions;
        this.matches = matches;
        this.players = players;
        this.live = live;
        this.ranking = ranking;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public TournamentDisplayVO get(String userId, String tournamentId, String divisionId) {
        Tournament t;
        try {
            t = access.requireTournament(tournamentId);
            access.requireCreatorOrAdmin(userId, t);
        } catch (IllegalArgumentException denied) {
            throw new ForbiddenException("无法展示该赛事");
        }
        TournamentDivision d = divisions.selectById(divisionId);
        if (d == null || !tournamentId.equals(d.getTournamentId())) {
            throw new ForbiddenException("无法展示该组别");
        }

        boolean points = Objects.equals(t.getSportType(), 0) && Objects.equals(t.getParticipantType(), 0)
                && Objects.equals(d.getParticipantType(), 0) && Objects.equals(d.getEntryPlayerCount(), 1);
        // League fixtures also use stage_type=1. Only the division determines their meaning.
        boolean league = Objects.equals(d.getTournamentType(), 2);
        boolean bracket = Objects.equals(d.getTournamentType(), 0)
                || (Objects.equals(d.getTournamentType(), 1) && Boolean.TRUE.equals(d.getKnockoutGenerated()));
        String stage = league ? "LEAGUE" : bracket ? "KNOCKOUT" : "GROUP";
        List<MatchRecord> rows = matches.selectList(new QueryWrapper<MatchRecord>()
                .eq("tournament_id", tournamentId).eq("division_id", divisionId)
                .ne(league, "stage_type", 2) // Exclude team submatches, as in loadAllTournamentMatches.
                .eq(!league, "stage_type", bracket ? 1 : 0)
                .orderByAsc("round_num", "group_no", "match_index", "id")).stream()
                .filter(m -> !finished(m) || paired(m)).toList();
        Map<String, String> names = new HashMap<>();
        for (Player p : players.selectList(new QueryWrapper<Player>().select("id", "name")
                .eq("tournament_id", tournamentId).eq("division_id", divisionId))) {
            names.put(p.getId(), safeName(p.getName()));
        }
        Map<String, TournamentLiveVO.Match> scores = new HashMap<>();
        if (points) {
            List<MatchRecord> active = rows.stream().filter(m -> paired(m) && !finished(m)).toList();
            if (!active.isEmpty()) {
                for (var score : live.summarize(active, false)) scores.put(score.getMatchId(), score);
            }
        }
        int finalRound = rows.stream().filter(m -> !Objects.equals(m.getMatchRole(), 1))
                .map(MatchRecord::getRoundNum).filter(Objects::nonNull).max(Integer::compare).orElse(0);
        List<Fixture> fixtures = new ArrayList<>();
        int done = 0;
        for (var m : rows) {
            if (finished(m)) done++;
            String label = roundLabel(m, bracket, finalRound);
            fixtures.add(fixture(m, scores.get(m.getId()), names, stage + "-" + fixtures.size(), label));
        }
        List<Standing> standings = new ArrayList<>();
        if (!bracket && done > 0 && done == rows.size()) {
            var table = ranking.getGroupStandings(t, d, userId);
            if (Boolean.TRUE.equals(table.getAllGroupMatchesFinished()) && Boolean.FALSE.equals(table.getHasUnresolvedTie())) {
                for (var group : table.getGroups()) {
                    for (var row : group.getStandings()) {
                        String rank = row.getDisplayRankText();
                        if (rank == null && row.getRank() != null) rank = row.getRank().toString();
                        standings.add(new Standing(group.getGroupNo(), safeName(row.getPlayerName()), rank,
                                !league && Boolean.TRUE.equals(row.getQualified())));
                    }
                }
            }
        }
        return new TournamentDisplayVO(safeName(t.getName()), safeName(d.getName()), d.getTournamentType(),
                points, stage, LocalDateTime.now(), new Progress(done, rows.size()), fixtures, standings);
    }

    private static String safeName(String name) {
        return name == null ? null : name.replaceAll("(?:\\+?86[- ]?)?1[3-9]\\d[- ]?\\d{4}[- ]?\\d{4}", "***");
    }

    private static boolean finished(MatchRecord m) {
        return Objects.equals(m.getStatus(), 2) || Objects.equals(m.getStatus(), 3);
    }

    private static boolean paired(MatchRecord m) {
        return m.getLeftPlayerId() != null && !m.getLeftPlayerId().isBlank()
                && m.getRightPlayerId() != null && !m.getRightPlayerId().isBlank();
    }

    private static String roundLabel(MatchRecord m, boolean bracket, int last) {
        Integer round = m.getRoundNum();
        if (bracket && Objects.equals(m.getMatchRole(), 1)) return "季军赛";
        if (round == null) return "";
        if (bracket && round == last) return "决赛";
        if (bracket && round == last - 1) return "半决赛";
        return "第 " + round + " 轮";
    }

    private Fixture fixture(MatchRecord m, TournamentLiveVO.Match s, Map<String, String> names,
                            String key, String label) {
        State state = State.UPCOMING;
        if (finished(m)) state = m.getRetiredSide() == null || m.getRetiredSide().isBlank() ? State.FINISHED : State.RETIRED;
        else if (s != null && s.isMatchEnded()) state = State.PENDING;
        else if (s != null && s.isHasScored()) state = s.isLocked() ? State.LIVE : State.BREAK;
        else if (s != null && s.isLocked()) state = State.READY;
        boolean show = state == State.LIVE || state == State.PENDING;
        boolean scored = show && s.isHasScored() && s.getLeftScore() != null && s.getRightScore() != null;
        String winner = null;
        if (finished(m) && m.getWinnerId() != null) {
            if (m.getWinnerId().equals(m.getLeftPlayerId())) winner = "left";
            if (m.getWinnerId().equals(m.getRightPlayerId())) winner = "right";
        }
        String serve = scored && state == State.LIVE ? s.getServeSide() : null;
        if (!"left".equals(serve) && !"right".equals(serve)) serve = null;
        return new Fixture(key, m.getGroupNo(), m.getRoundNum(), label, m.getCourtNo(),
                names.get(m.getLeftPlayerId()), names.get(m.getRightPlayerId()), state,
                show ? s.getCurrentGameNo() : null, scored ? s.getLeftScore() : null, scored ? s.getRightScore() : null,
                finished(m) ? m.getLeftGameWins() : show ? s.getLeftGameWins() : null,
                finished(m) ? m.getRightGameWins() : show ? s.getRightGameWins() : null,
                serve, winner, finished(m) ? games(m.getGameScores()) : null);
    }

    private List<Game> games(String data) {
        if (data == null) return null;
        try {
            JsonNode list = json.readTree(data);
            if (!list.isArray()) return null;
            List<Game> out = new ArrayList<>();
            for (JsonNode row : list) {
                var left = row.path("leftScore");
                var right = row.path("rightScore");
                if (!left.isInt() || !right.isInt()) return null;
                out.add(new Game(left.intValue(), right.intValue()));
            }
            return out;
        } catch (JsonProcessingException ignored) {
            return null;
        }
    }
}
