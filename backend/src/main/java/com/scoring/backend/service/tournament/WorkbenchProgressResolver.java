package com.scoring.backend.service.tournament;

import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.domain.vo.TournamentWorkbenchVO.*;
import com.scoring.backend.service.match.MatchLockService;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.scoring.backend.domain.MatchStages.*;

@Component
class WorkbenchProgressResolver {
    private final MatchLockService locks;

    WorkbenchProgressResolver(MatchLockService locks) {
        this.locks = locks;
    }

    record Evidence(boolean scored, Boolean ended) {}

    static boolean pointMode(Tournament t, TournamentDivision d) {
        return Objects.equals(t.getSportType(), 0) && Objects.equals(t.getParticipantType(), 0)
                && Objects.equals(d.getParticipantType(), 0) && Objects.equals(d.getEntryPlayerCount(), 1);
    }

    private static boolean finished(MatchRecord m) {
        return Objects.equals(m.getStatus(), 2) || Objects.equals(m.getStatus(), 3);
    }

    private static boolean paired(MatchRecord m) {
        return m.getLeftPlayerId() != null && !m.getLeftPlayerId().isBlank()
                && m.getRightPlayerId() != null && !m.getRightPlayerId().isBlank();
    }

    static boolean active(MatchRecord m) {
        return paired(m) && !finished(m);
    }

    private static Phase phase(TournamentDivision d) {
        if (Objects.equals(d.getTournamentType(), 2)) return Phase.ROUND_ROBIN;
        if (Objects.equals(d.getTournamentType(), 0)) return Phase.KNOCKOUT;
        if (!Objects.equals(d.getTournamentType(), 1)) return Phase.UNKNOWN;
        return Boolean.TRUE.equals(d.getKnockoutGenerated()) ? Phase.KNOCKOUT : Phase.GROUP;
    }

    Division division(Tournament t, TournamentDivision d, List<MatchRecord> matches,
                      Map<String, Evidence> events) {
        Phase phase = phase(d);
        boolean points = pointMode(t, d);
        int total = 0, done = 0, scoring = 0, claimed = 0, verify = 0, settle = 0;
        boolean uncertain = false, hasBracket = false, hasGroup = false, third = false;
        boolean scored = false;
        for (MatchRecord m : matches) {
            if (Objects.equals(m.getStageType(), STAGE_TEAM_CHILD)) continue;
            if (finished(m) && !paired(m)) continue; // 自动轮空不算赛果，未定的后续轮次保留分母
            total++;
            if (Objects.equals(m.getStageType(), STAGE_KNOCKOUT)) {
                hasBracket = true;
                if (Objects.equals(m.getMatchRole(), 1)) third = true;
            }
            if (Objects.equals(m.getStageType(), STAGE_GROUP)) hasGroup = true;
            if (finished(m)) {
                done++;
                continue;
            }
            if (!points || !paired(m)) continue;
            Evidence event = events.get(m.getId());
            if (event != null && event.scored()) scored = true;
            if (event != null && event.ended() == null) uncertain = true;
            else if (event != null && event.ended()) settle++;
            else if (event != null && event.scored()) {
                if (locks.isLockActive(m)) scoring++;
                else verify++;
            } else if (locks.isLockActive(m)) claimed++;
        }
        boolean all = total > 0 && done == total;
        boolean promote = phase == Phase.GROUP && all && hasGroup && !hasBracket
                && Boolean.FALSE.equals(d.getKnockoutGenerated());
        boolean finalStage = phase == Phase.ROUND_ROBIN || (phase == Phase.KNOCKOUT && hasBracket
                && (!Objects.equals(d.getTournamentType(), 1) || hasGroup)
                && (!Boolean.TRUE.equals(d.getThirdPlaceEnabled()) || third));
        State state;
        if (verify > 0) state = State.VERIFY;
        else if (settle > 0) state = State.SETTLE;
        else if (promote) state = State.PROMOTE;
        else if (scoring > 0) state = State.SCORING;
        else if (all && finalStage && Objects.equals(d.getStatus(), 2)) state = State.FINISHED;
        else if (done > 0 || scored) state = State.STARTED;
        else if (claimed > 0) state = State.CLAIMED;
        else if (uncertain || total == 0 || phase == Phase.UNKNOWN || !points) state = State.UNKNOWN;
        else state = State.READY;
        Target target = switch (state) {
            case FINISHED -> phase == Phase.ROUND_ROBIN ? Target.RANKINGS : Target.BRACKET;
            case READY, CLAIMED, UNKNOWN -> Target.OVERVIEW;
            default -> Target.LIVE;
        };
        boolean reliable = points && !uncertain;
        return new Division(d.getId(), d.getName(), d.getTournamentType(), phase, points, total, done,
                reliable ? scoring : null, reliable ? claimed : null, reliable ? verify : null,
                reliable ? settle : null, promote, state, target);
    }

    Item item(String user, Tournament t, List<Division> divisions) {
        // State 顺序即处理优先级。并列时交给用户选择，不按数据库返回顺序猜测。
        // 无论并列组别自身的推荐目标是概览还是现场，只要最高优先级组别不唯一就统一 CHOOSE，
        // 避免直接进入已结束或与当前进度不符的组别。
        State state = divisions.stream().map(Division::state).min(State::compareTo).orElse(State.UNKNOWN);
        List<Division> top = divisions.stream().filter(d -> d.state() == state).toList();
        Division single = top.size() == 1 ? top.get(0) : null;
        Target target;
        if (top.isEmpty()) target = Target.OVERVIEW;
        else if (single != null) target = single.recommendedTarget();
        else target = Target.CHOOSE;
        return new Item(t.getId(), t.getName(), t.getLocation(),
                user.equals(t.getCreatorUserId()) ? "CREATOR" : "ADMIN",
                t.getSportType(), t.getParticipantType(), t.getTeamMatchTemplate(), t.getTournamentType(),
                t.getStatus(), t.getFavoriteCount(), Boolean.TRUE.equals(t.getFavorite()), t.getCreateTime(),
                divisions.size(), state, target, single == null ? null : single.divisionId(), divisions);
    }
}
