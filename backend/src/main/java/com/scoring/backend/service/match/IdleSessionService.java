package com.scoring.backend.service.match;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.scoring.backend.common.ConflictException;
import com.scoring.backend.common.ForbiddenException;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import com.scoring.backend.service.tournament.TournamentAccessGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

import static com.scoring.backend.service.match.MatchLockService.MATCH_LOCK_SECONDS;

@Service
public class IdleSessionService {
    private static final Logger log = LoggerFactory.getLogger(IdleSessionService.class);
    private static final long RELEASE_AFTER = 40;
    private final MatchLockService locks;
    private final MatchRecordMapper matches;
    private final TournamentDivisionMapper divisions;
    private final MatchAccessGuard operators;
    private final TournamentAccessGuard managers;

    public IdleSessionService(MatchLockService locks, MatchRecordMapper matches, TournamentDivisionMapper divisions,
                              MatchAccessGuard operators, TournamentAccessGuard managers) {
        this.locks = locks;
        this.matches = matches;
        this.divisions = divisions;
        this.operators = operators;
        this.managers = managers;
    }

    public record Session(boolean supported, boolean success, boolean sameSession, String lockToken,
                          String version, String previousVersion, long remainingMs, Long activitySeq) {}
    public record Management(String version, long idleSeconds, boolean releasable,
                             boolean heartbeat, boolean pending, boolean lineupProtected) {}
    public record ReleaseResult(boolean pending) {}

    public static Management management(MatchRecord match, LocalDateTime now) {
        if (match.getLockSessionVersion() == null || match.getLockExpireTime() == null) return null;
        boolean heartbeat = match.getLegacyActivityAt() != null;
        boolean pending = heartbeat && match.getLockReleaseBy() != null;
        LocalDateTime last = heartbeat ? match.getLegacyActivityAt() : match.getLockExpireTime().minusSeconds(MATCH_LOCK_SECONDS);
        long idle = Math.max(0, Duration.between(last, now).getSeconds());
        // 操作后旧弹窗即永久失效，即使又过了 40 秒。
        return new Management(match.getLockSessionVersion() + "@" + last, idle,
                idle >= RELEASE_AFTER && !pending && match.getLockExpireTime().isAfter(now),
                heartbeat, pending, heartbeat && MatchLockService.waitingForLineup(match));
    }

    private Session current(MatchRecord match, boolean same, String previous) {
        long remaining = Duration.between(LocalDateTime.now(), match.getLockExpireTime()).toMillis();
        return new Session(true, true, same, match.getLockToken(), match.getLockSessionVersion(),
                previous, Math.max(0, remaining), match.getLockActivitySeq());
    }

    @Transactional
    public Session acquire(String user, String id, String resumeToken) {
        MatchRecord match = locks.requireMatchForUpdate(id);
        Tournament tournament = operators.requireMatchOperator(user, match.getTournamentId());
        TournamentDivision division = divisions.selectById(match.getDivisionId());
        if (!Objects.equals(tournament.getSportType(), 0) || !Objects.equals(tournament.getParticipantType(), 0)
                || division == null || !Objects.equals(division.getParticipantType(), 0)
                || (division.getEntryPlayerCount() != null && division.getEntryPlayerCount() != 1)) {
            return new Session(false, false, false, null, null, null, 0, null);
        }
        requirePlayable(match);
        String previous = match.getLockSessionVersion();
        boolean active = locks.isLockActive(match);
        if (resumeToken != null && active && previous != null && match.getLockActivitySeq() != null
                && user.equals(match.getLockedByUserId())
                && resumeToken.equals(match.getLockToken())) {
            return current(match, true, previous);
        }
        // 带旧凭证的恢复只能查询会话，不能静默创建新会话。
        if (active || resumeToken != null) return new Session(true, false, false, null, null, null, 0, null);
        MatchRecord update = new MatchRecord();
        update.setId(id);
        update.setLockToken("idle:" + UUID.randomUUID());
        update.setLockedByUserId(user);
        update.setLockSessionVersion(UUID.randomUUID().toString());
        update.setLockActivitySeq(0L);
        update.setLockExpireTime(LocalDateTime.now().plusSeconds(MATCH_LOCK_SECONDS));
        matches.update(update, new UpdateWrapper<MatchRecord>().eq("id", id)
                .set("legacy_activity_at", null).set("lock_release_by", null));
        return current(update, false, previous);
    }

    @Transactional
    public long check(String user, String id, String token, Long sequence) {
        MatchRecord match = locks.requireMatchForUpdate(id);
        operators.requireMatchOperator(user, match.getTournamentId());
        locks.requireActiveMatchLock(match, user, token);
        requirePlayable(match);
        if (match.getLockSessionVersion() == null || match.getLockActivitySeq() == null) throw new ForbiddenException("请重新进入比赛");
        // 空序号为心跳。重复和乱序触控不延长租约。
        if (sequence != null && sequence > match.getLockActivitySeq()) {
            locks.recordActivity(match, sequence);
            match.setLockActivitySeq(sequence);
        }
        return Math.max(0, Duration.between(LocalDateTime.now(), match.getLockExpireTime()).toMillis());
    }

    @Transactional
    public ReleaseResult forceRelease(String user, String tournament, String id, String version) {
        MatchRecord match = locks.requireMatchForUpdate(id);
        if (!tournament.equals(match.getTournamentId())) throw new ForbiddenException("场次不属于本赛事");
        var event = managers.requireTournament(tournament);
        try {
            managers.requireCreatorOrAdmin(user, event);
        } catch (IllegalArgumentException denied) {
            throw new ForbiddenException(denied.getMessage());
        }
        requirePlayable(match);
        // 只检查操作者的管理权限。创建者和管理员作为持锁人时也可被释放。
        Management state = management(match, LocalDateTime.now());
        if (state == null || !state.releasable() || !state.version().equals(version) || !locks.isLockActive(match)) {
            log.info("idle-release rejected operator={} match={} reason=stale-or-active", user, id);
            throw new ConflictException("执裁状态已变化或空闲不足 40 秒，请刷新后重试");
        }
        if (state.heartbeat()) {
            matches.update(null, new UpdateWrapper<MatchRecord>().eq("id", id).set("lock_release_by", user));
            log.info("heartbeat-release requested operator={} match={} holder={} idleSeconds={}",
                    user, id, match.getLockedByUserId(), state.idleSeconds());
            return new ReleaseResult(true);
        }
        locks.clearMatchLock(id);
        log.info("idle-release success operator={} match={} holder={} idleSeconds={}",
                user, id, match.getLockedByUserId(), state.idleSeconds());
        return new ReleaseResult(false);
    }

    private void requirePlayable(MatchRecord match) {
        if (match.getStatus() >= 2 || match.getLeftPlayerId() == null || match.getRightPlayerId() == null) {
            throw new ConflictException("比赛已结束或对阵尚未确定");
        }
    }
}
