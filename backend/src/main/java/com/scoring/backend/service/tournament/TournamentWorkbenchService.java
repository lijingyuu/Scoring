package com.scoring.backend.service.tournament;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.scoring.backend.domain.MatchStages;
import com.scoring.backend.domain.entity.*;
import com.scoring.backend.domain.vo.TournamentWorkbenchVO;
import com.scoring.backend.domain.vo.TournamentWorkbenchVO.*;
import com.scoring.backend.mapper.*;
import com.scoring.backend.service.tournament.WorkbenchProgressResolver.Evidence;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class TournamentWorkbenchService {
    private final TournamentWorkbenchMapper workbench;
    private final TournamentDivisionMapper divisions;
    private final MatchRecordMapper matches;
    private final MatchEventMapper events;
    private final ObjectMapper json;
    private final WorkbenchProgressResolver progress;
    private final boolean h2;

    public TournamentWorkbenchService(TournamentWorkbenchMapper workbench, TournamentDivisionMapper divisions,
            MatchRecordMapper matches, MatchEventMapper events, ObjectMapper json,
            WorkbenchProgressResolver progress, @Value("${spring.datasource.driver-class-name}") String driver) {
        this.workbench = workbench;
        this.divisions = divisions;
        this.matches = matches;
        this.events = events;
        this.json = json;
        this.progress = progress;
        this.h2 = driver.equals("org.h2.Driver");
    }

    @Transactional(readOnly = true)
    public TournamentWorkbenchVO load(String user) {
        List<Tournament> allowed = workbench.managed(user);
        List<Item> result = new ArrayList<>();
        for (int i = 0; i < allowed.size(); i += 200) {
            result.addAll(summarize(user, allowed.subList(i, Math.min(i + 200, allowed.size()))));
        }
        return new TournamentWorkbenchVO(LocalDateTime.now(), result);
    }

    private List<Item> summarize(String user, List<Tournament> allowed) {
        Map<String, Tournament> byId = allowed.stream().collect(Collectors.toMap(Tournament::getId, Function.identity()));
        var groups = divisions.selectList(new QueryWrapper<TournamentDivision>()
                .select("id", "tournament_id", "name", "participant_type", "entry_player_count", "tournament_type",
                        "knockout_generated", "third_place_enabled", "status")
                .in("tournament_id", byId.keySet()).orderByAsc("sort_order", "id"));
        Map<String, TournamentDivision> byDivision = groups.stream()
                .collect(Collectors.toMap(TournamentDivision::getId, Function.identity()));
        var rows = matches.selectList(new QueryWrapper<MatchRecord>()
                .select("id", "tournament_id", "division_id", "stage_type", "match_role", "status",
                        "left_player_id", "right_player_id", "locked_by_user_id", "lock_token",
                        "lock_expire_time", "lock_session_version")
                .in("tournament_id", byId.keySet()).ne("stage_type", MatchStages.STAGE_TEAM_CHILD));
        Map<String, List<MatchRecord>> fixtures = new HashMap<>();
        List<String> active = new ArrayList<>();
        for (MatchRecord row : rows) {
            TournamentDivision d = byDivision.get(row.getDivisionId());
            if (d == null || !d.getTournamentId().equals(row.getTournamentId())) continue;
            fixtures.computeIfAbsent(d.getId(), k -> new ArrayList<>()).add(row);
            if (WorkbenchProgressResolver.active(row)
                    && WorkbenchProgressResolver.pointMode(byId.get(d.getTournamentId()), d)) active.add(row.getId());
        }
        Map<String, Evidence> evidence = new HashMap<>();
        for (int i = 0; i < active.size(); i += 1000) {
            readEvents(active.subList(i, Math.min(i + 1000, active.size())), evidence);
        }
        Map<String, List<Division>> summaries = new HashMap<>();
        for (TournamentDivision d : groups) {
            summaries.computeIfAbsent(d.getTournamentId(), k -> new ArrayList<>()).add(progress.division(
                    byId.get(d.getTournamentId()), d, fixtures.getOrDefault(d.getId(), List.of()), evidence));
        }
        return allowed.stream().map(t -> progress.item(user, t, summaries.getOrDefault(t.getId(), List.of()))).toList();
    }

    private void readEvents(List<String> ids, Map<String, Evidence> evidence) {
        List<String> checkHistory = new ArrayList<>();
        for (MatchEvent event : events.selectLatestByMatchIds(ids)) {
            String id = event.getMatchId();
            JsonNode payload = payload(event);
            boolean scored = "score_snapshot".equals(event.getEventType())
                    && "score".equals(payload.path("reason").asText());
            JsonNode runtime = payload.path("runtime");
            Boolean ended = runtime.isObject() ? runtime.path("matchEnded").asBoolean(false) : null;
            evidence.put(id, new Evidence(scored, ended));
            if (!scored && event.getEventSeq() > 1 && !Boolean.TRUE.equals(ended)) checkHistory.add(id);
        }
        if (checkHistory.isEmpty()) return;
        if (h2) {
            for (MatchEvent candidate : workbench.scoreCandidatesH2(checkHistory)) {
                String id = candidate.getMatchId();
                boolean confirmed = "score".equals(payload(candidate).path("reason").asText());
                evidence.put(id, new Evidence(confirmed, confirmed ? evidence.get(id).ended() : null));
            }
        } else {
            for (String id : workbench.withScore(checkHistory)) {
                evidence.put(id, new Evidence(true, evidence.get(id).ended()));
            }
        }
    }

    private JsonNode payload(MatchEvent event) {
        try {
            return json.readTree(event.getPayloadJson());
        } catch (JsonProcessingException e) {
            return MissingNode.getInstance();
        }
    }
}
