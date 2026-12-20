package com.scoring.backend.service.tournament;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.common.ConflictException;
import com.scoring.backend.common.ForbiddenException;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.TournamentMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.Set;
import java.util.List;

@Service
public class MatchCourtService {
    private final TournamentMapper tournaments;
    private final MatchRecordMapper matches;
    private final TournamentAccessGuard access;
    private final ObjectMapper json;

    public MatchCourtService(TournamentMapper tournaments, MatchRecordMapper matches,
                             TournamentAccessGuard access, ObjectMapper json) {
        this.tournaments = tournaments;
        this.matches = matches;
        this.access = access;
        this.json = json;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void setCourt(String user, String tournamentId, String matchId, Integer court) {
        // 与结算同序，父场、子场、赛事。记分也先锁场次，读历史时可见刚提交的首分。
        MatchRecord match = matches.selectByIdForUpdate(matchId);
        if (match == null || !tournamentId.equals(match.getTournamentId())) {
            throw new IllegalArgumentException("场次不属于当前赛事");
        }
        matches.lockChildren(matchId);
        var tournament = tournaments.selectByIdForUpdate(tournamentId);
        if (tournament == null) throw new IllegalArgumentException("赛事不存在");
        if (!user.equals(tournament.getCreatorUserId()) && !access.hasAdminGrant(user, tournamentId)) {
            throw new ForbiddenException("仅创建者或赛务管理员可安排场地");
        }
        if (Boolean.TRUE.equals(tournament.getArchived())) throw new ConflictException("赛事已归档");
        if (Integer.valueOf(2).equals(match.getStageType())) throw new ConflictException("请在团体父场安排场地");
        if (match.getStatus() != null && match.getStatus() >= 2) {
            throw new ConflictException("已结束或轮空的场次不能修改场地");
        }
        if (!lockedCourts(List.of(matchId)).isEmpty()) {
            throw new ConflictException("比赛已记分或终局，不能修改场地");
        }
        matches.updateCourt(matchId, court);
    }

    public void markLockedCourts(List<MatchRecord> rows) {
        var ids = rows.stream().filter(m -> m.getStatus() == null || m.getStatus() < 2)
                .map(MatchRecord::getId).toList();
        if (ids.isEmpty()) return;
        var locked = lockedCourts(ids);
        rows.stream().filter(m -> locked.contains(m.getId())).forEach(m -> m.setCourtLocked(true));
    }

    private Set<String> lockedCourts(List<String> ids) {
        Set<String> locked = new HashSet<>();
        for (var event : matches.courtEvidence(ids)) {
            if (locked.contains(event.matchId())) continue;
            if (event.status() != null && event.status() >= 2) {
                locked.add(event.matchId());
                continue;
            }
            if (event.payloadJson() == null) continue;
            try {
                var payload = json.readTree(event.payloadJson());
                String reason = payload.path("reason").asText();
                if ("score".equals(reason) || "retire".equals(reason)
                        || payload.path("runtime").path("matchEnded").asBoolean()) {
                    locked.add(event.matchId());
                }
            } catch (JsonProcessingException ex) {
                // 旧记录无法解析时保守只读，不影响查看其他场次。
                locked.add(event.matchId());
            }
        }
        return locked;
    }
}
