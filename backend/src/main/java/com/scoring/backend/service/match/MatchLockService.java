package com.scoring.backend.service.match;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.scoring.backend.domain.dto.MatchLockReq;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.vo.MatchLockStatusVO;
import com.scoring.backend.domain.vo.MatchLockVO;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.common.ForbiddenException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.Map;
import com.scoring.backend.common.JsonUtils;
import java.util.UUID;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 执裁会话锁（租约）服务：acquire / heartbeat / release 与锁校验。
 *
 * 语义红线（改动前必须与团队确认）：
 * - 锁租约 75s，前端心跳 15s，5 倍冗余是有意设计，两者需同步评估；
 * - acquire 允许"锁空闲"或"同一 userId 重取"，创建者抢占他人锁已被有意移除；
 * - sameSession 仅在 token + userId 双重匹配时为 true，前端据此区分重连与抢锁。
 */
@Service
public class MatchLockService {

    private static final Logger log = LoggerFactory.getLogger(MatchLockService.class);
    static final long LEGACY_IDLE_SECONDS = 180;
    static final long MATCH_LOCK_SECONDS = 75L;
    private static final DateTimeFormatter DATETIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final MatchRecordMapper matchRecordMapper;
    private final MatchAccessGuard matchAccessGuard;

    public static boolean isRelay(Tournament tournament) {
        return Objects.equals(tournament.getSportType(), 0)
                && Objects.equals(tournament.getParticipantType(), 1)
                && Objects.equals(tournament.getTeamMatchTemplate(), 2);
    }

    public static int pendingRelaySegment(Map<String, Object> payload, int gameNo) {
        return payload.get("runtime") instanceof Map<?, ?> state
                && Boolean.TRUE.equals(state.get("segmentSwitchPending"))
                && !Boolean.TRUE.equals(state.get("matchEnded")) ? gameNo + 1 : 0;
    }

    // 仅首次进入增强锁时需要从升级前的比分记录恢复等待状态。
    private int initialRelayWait(String matchId) {
        if (matchRecordMapper.relayLineupSize(matchId) == 0) return 1;
        var last = matchRecordMapper.latestRelaySnapshot(matchId);
        return last == null ? 0 : pendingRelaySegment(JsonUtils.parseObject(last.getPayloadJson()), last.getGameNo());
    }

    public MatchLockService(MatchRecordMapper matchRecordMapper, MatchAccessGuard matchAccessGuard) {
        this.matchRecordMapper = matchRecordMapper;
        this.matchAccessGuard = matchAccessGuard;
    }

    @Transactional(rollbackFor = Exception.class)
    public MatchLockVO acquireMatchLock(String userId, String matchId, MatchLockReq req) {
        String lockToken = requireLockToken(req);
        Integer parentStatus = matchRecordMapper.lockTeamParentStatus(matchId);
        MatchRecord match = requireMatchForUpdate(matchId);
        Tournament tournament = requireLockOperator(userId, match.getTournamentId());
        LocalDateTime now = LocalDateTime.now();
        if (isClosedTeamParent(parentStatus)) {
            return buildLockVO(false, false, null, null);
        }
        boolean sameSession = StrUtil.equals(match.getLockToken(), lockToken)
                && StrUtil.equals(match.getLockedByUserId(), userId);

        // 旧版同账号顶替只适用于旧版会话。已释放或过期的新版凭证不能被旧入口复活。
        if (lockToken.startsWith("idle:") || (match.getLockActivitySeq() != null && isLockActive(match))) {
            return buildLockVO(false, false, null, match.getLockExpireTime());
        }
        if (isLockAvailable(match, now)
                || StrUtil.equals(match.getLockedByUserId(), userId)) {
            LocalDateTime expireTime = now.plusSeconds(MATCH_LOCK_SECONDS);
            MatchRecord update = new MatchRecord();
            update.setId(matchId);
            update.setLockedByUserId(userId);
            update.setLockToken(lockToken);
            update.setLockExpireTime(expireTime);
            boolean volleyball = Objects.equals(tournament.getSportType(), 1);
            boolean supported = volleyball || isRelay(tournament) || (Objects.equals(tournament.getSportType(), 0)
                    && Objects.equals(tournament.getParticipantType(), 0));
            boolean playable = !Integer.valueOf(2).equals(match.getStatus()) && !Integer.valueOf(3).equals(match.getStatus())
                    && StrUtil.isNotBlank(match.getLeftPlayerId()) && StrUtil.isNotBlank(match.getRightPlayerId());
            if (sameSession && isLockActive(match)) {
                // 页面跳转、重复申请只续租，不取消已经登记的申请。
                matchRecordMapper.updateById(update);
            } else {
                boolean managed = supported && playable;
                UpdateWrapper<MatchRecord> fields = new UpdateWrapper<MatchRecord>().eq("id", matchId)
                        .set("lock_session_version", managed ? UUID.randomUUID().toString() : null)
                        .set("lock_activity_seq", null).set("lock_release_by", null)
                        .set("legacy_activity_at", managed ? now : null);
                if (managed && volleyball && match.getLineupPendingGame() == null) {
                    fields.set("lineup_pending_game", matchRecordMapper.pendingLineupGame(matchId));
                }
                // 接力共用等待字段，1 表示尚未保存首份阵容，2 起表示等待进入对应段。
                // 释锁不清比赛进度，接场时保留换段保护。重开会将字段重置为 null。
                if (managed && isRelay(tournament) && match.getLineupPendingGame() == null) {
                    fields.set("lineup_pending_game", initialRelayWait(matchId));
                }
                matchRecordMapper.update(update, fields);
            }
            // 顶锁提示：同账号换设备接管了仍有效的旧锁（首次加锁/过期接管不算 kicked）
            MatchLockVO vo = buildLockVO(true, sameSession, userId, expireTime);
            vo.setKicked(!sameSession && isLockActive(match));
            return vo;
        }

        // 抢锁失败不下发持锁人 userId，避免跨账号信息泄露（与 MatchLockStatusVO 口径一致，A4）
        return buildLockVO(false, false, null, match.getLockExpireTime());
    }

    @Transactional(rollbackFor = Exception.class)
    public MatchLockVO heartbeatMatchLock(String userId, String matchId, MatchLockReq req) {
        String lockToken = requireLockToken(req);
        MatchRecord match = requireMatchForUpdate(matchId);
        Tournament tournament = requireLockOperator(userId, match.getTournamentId());
        LocalDateTime now = LocalDateTime.now();
        if (!StrUtil.equals(match.getLockToken(), lockToken)
                || !StrUtil.equals(match.getLockedByUserId(), userId)
                || match.getLockExpireTime() == null
                || expired(match, now)) {
            // F2（2026-11-21 夜间混沌 r4 S18 发现）：过期锁心跳不续租——与 acquire/lock-status 的
            // isLockActive 判活口径同源，防止原持有者迟到心跳「复活」过期锁，破坏「提示没锁=一定抢得到」
            // 与 75s 过期接管窗口保证。失败分支同样不下发持锁人 userId（A4 口径）。
            return buildLockVO(false, false, null, match.getLockExpireTime());
        }

        if (match.getLegacyActivityAt() != null) {
            boolean manual = match.getLockReleaseBy() != null
                    && matchAccessGuard.canReleaseLock(match.getLockReleaseBy(), tournament);
            if (manual || autoReleaseDue(match, now)) {
                clearMatchLock(matchId);
                log.info("heartbeat-release match={} holder={} reason={} operator={}", matchId,
                        userId, manual ? "manager" : "idle", match.getLockReleaseBy());
                return buildLockVO(false, false, null, null);
            }
        } else if (match.getLockSessionVersion() != null) {
            return buildLockVO(true, true, userId, match.getLockExpireTime());
        }
        LocalDateTime expireTime = now.plusSeconds(MATCH_LOCK_SECONDS);
        UpdateWrapper<MatchRecord> renewal = new UpdateWrapper<MatchRecord>().eq("id", matchId)
                .set("lock_expire_time", expireTime);
        if (match.getLockReleaseBy() != null) {
            // 申请人在等待心跳期间被撤权。保留原业务计时，不执行人工释放。
            renewal.set("lock_release_by", null);
            log.info("heartbeat-release cancelled match={} operator={} reason=revoked", matchId, match.getLockReleaseBy());
        }
        matchRecordMapper.update(null, renewal);
        return buildLockVO(true, true, userId, expireTime);
    }

    @Transactional(rollbackFor = Exception.class)
    public void releaseMatchLock(String userId, String matchId, MatchLockReq req) {
        String lockToken = requireLockToken(req);
        MatchRecord match = requireMatchForUpdate(matchId);
        requireLockOperator(userId, match.getTournamentId());
        if (StrUtil.equals(match.getLockToken(), lockToken)
                && StrUtil.equals(match.getLockedByUserId(), userId)) {
            clearMatchLock(matchId);
        }
    }

    /**
     * 只读探测锁状态（不抢锁、不加行锁、不写库）。
     * 供前端「抢锁前先确认」：判断锁是否有效、是否为本账号持有，据此决定遮罩文案与顶替确认。
     * 判活口径复用 {@link #isLockActive}（与 acquire 的锁空闲判定、requireActiveMatchLock 同源），
     * 因此 locked=false 时一定可以抢锁成功，避免"提示被占但其实能抢"的不一致。
     * sameToken：locked 且库内 lockToken 与请求头 X-Match-Lock-Token（requestToken）一致，
     * 即「锁由本设备当前会话持有」；同样只返回布尔，不下发 token 本身。
     */
    public MatchLockStatusVO getMatchLockStatus(String userId, String matchId, String requestToken) {
        MatchRecord match = requireMatch(matchId);
        requireLockOperator(userId, match.getTournamentId());
        boolean locked = isLockActive(match);
        boolean sameAccount = locked && StrUtil.equals(match.getLockedByUserId(), userId);
        boolean sameToken = locked && StrUtil.equals(match.getLockToken(), requestToken);
        MatchLockStatusVO vo = new MatchLockStatusVO();
        vo.setLocked(locked);
        vo.setSameAccount(sameAccount);
        vo.setSameToken(sameToken);
        vo.setLockExpireTime(locked ? formatLockExpireTime(match.getLockExpireTime()) : null);
        return vo;
    }

    /**
     * 写接口前置校验：当前请求必须持有未过期的有效锁，否则抛 ForbiddenException。
     */
    public void requireActiveMatchLock(MatchRecord match, String userId, String lockToken) {
        LocalDateTime now = LocalDateTime.now();
        if (match == null
                || StrUtil.isBlank(userId)
                || !StrUtil.equals(match.getLockedByUserId(), userId)
                || StrUtil.isBlank(lockToken)
                || !StrUtil.equals(match.getLockToken(), StrUtil.trim(lockToken))
                || match.getLockExpireTime() == null
                || expired(match, now)) {
            throw new ForbiddenException("执裁会话已失效，请重新进入比赛");
        }
    }

    /**
     * 是否存在未过期的有效锁持有者（restart 级联清理前的前置检查用，不做抛异常处理）。
     * 判活口径与 {@link #requireActiveMatchLock} 一致：token 非空且 expireTime 未过期。
     */
    public boolean isLockActive(MatchRecord match) {
        return match != null
                && StrUtil.isNotBlank(match.getLockedByUserId())
                && StrUtil.isNotBlank(match.getLockToken())
                && match.getLockExpireTime() != null
                && !expired(match, LocalDateTime.now());
    }

    private boolean expired(MatchRecord match, LocalDateTime now) {
        return match.getLockSessionVersion() == null ? match.getLockExpireTime().isBefore(now)
                : !match.getLockExpireTime().isAfter(now);
    }

    // 调用方已经持有该场行锁。仅更新租约，避免覆盖比分和结算字段。
    public void recordActivity(MatchRecord match, Long sequence) {
        LocalDateTime deadline = LocalDateTime.now().plusSeconds(MATCH_LOCK_SECONDS);
        UpdateWrapper<MatchRecord> update = new UpdateWrapper<MatchRecord>()
                .eq("id", match.getId()).set("lock_expire_time", deadline);
        if (sequence != null) update.set("lock_activity_seq", sequence);
        matchRecordMapper.update(null, update);
        match.setLockExpireTime(deadline);
    }

    public static boolean autoReleaseDue(MatchRecord match, LocalDateTime now) {
        return match.getLegacyActivityAt() != null && !waitingForLineup(match)
                && !now.isBefore(match.getLegacyActivityAt().plusSeconds(LEGACY_IDLE_SECONDS));
    }

    static boolean waitingForLineup(MatchRecord match) {
        return match.getLineupPendingGame() != null && match.getLineupPendingGame() > 0;
    }

    // 调用方已校验持锁人与凭证并锁定比赛。旧版业务动作不替代心跳。
    public void recordLegacyAction(MatchRecord match) {
        matchRecordMapper.update(null, new UpdateWrapper<MatchRecord>().eq("id", match.getId())
                .set("legacy_activity_at", LocalDateTime.now()).set("lock_release_by", null)
                .set("lineup_pending_game", match.getLineupPendingGame()));
        if (match.getLockReleaseBy() != null) {
            log.info("heartbeat-release cancelled match={} operator={} reason=activity", match.getId(), match.getLockReleaseBy());
        }
    }

    public void clearMatchLock(String matchId) {
        if (StrUtil.isBlank(matchId)) {
            return;
        }
        matchRecordMapper.update(
                null,
                new UpdateWrapper<MatchRecord>()
                        .eq("id", matchId)
                        .set("locked_by_user_id", null)
                        .set("lock_token", null)
                        .set("legacy_activity_at", null)
                        .set("lock_release_by", null)
                        .set("lock_expire_time", null)
        );
    }

    /**
     * 锁接口的权限失败语义是「无权执裁」而非「参数错误」：转 ForbiddenException(403) 让前端
     * 展示「已不在执裁名单」并禁用重试，避免无限重试遮罩（A1）。
     * requireMatchOperator 抛出的 IllegalArgumentException 有「无权」与「赛事不存在」两种：
     * 正常数据下 match 存在则其 tournament 必存在，但 match_record.tournament_id 悬空的
     * 脏数据仍会落入后者（MatchAccessGuard.requireTournament 本就在防御该状态），此时同样
     * 转 403 属 fail-closed（宁拒不放）——代价是文案「请确认仍在执裁名单中」对该场景略有
     * 误导，取舍记录于此；仍统一按权限失败转 403，不按 message 字符串区分（太脆）；
     * 归档走 ConflictException(409) 不经过此 catch。
     */
    private Tournament requireLockOperator(String userId, String tournamentId) {
        try {
            return matchAccessGuard.requireMatchOperator(userId, tournamentId);
        } catch (IllegalArgumentException e) {
            throw new ForbiddenException("无权执裁该比赛，请确认仍在执裁名单中");
        }
    }

    /** 非锁定读（不做 FOR UPDATE）：只读探测与权限校验用，避免把读请求卷进行锁排队。 */
    private MatchRecord requireMatch(String matchId) {
        if (StrUtil.isBlank(matchId)) {
            throw new IllegalArgumentException("比赛 ID 不能为空");
        }
        MatchRecord match = matchRecordMapper.selectById(matchId);
        if (match == null) {
            throw new IllegalArgumentException("比赛不存在：" + matchId);
        }
        return match;
    }

    private static boolean isClosedTeamParent(Integer status) {
        return Integer.valueOf(2).equals(status) || Integer.valueOf(3).equals(status);
    }

    public static void requireOpenTeamParent(Integer status) {
        if (isClosedTeamParent(status)) {
            throw new IllegalArgumentException("团体赛已结束，请先重开父场");
        }
    }

    MatchRecord requireMatchForUpdate(String matchId) {
        if (StrUtil.isBlank(matchId)) {
            throw new IllegalArgumentException("比赛 ID 不能为空");
        }
        MatchRecord match = matchRecordMapper.selectByIdForUpdate(matchId);
        if (match == null) {
            throw new IllegalArgumentException("比赛不存在：" + matchId);
        }
        return match;
    }

    private String requireLockToken(MatchLockReq req) {
        if (req == null || StrUtil.isBlank(req.getLockToken())) {
            throw new IllegalArgumentException("lockToken cannot be blank");
        }
        return StrUtil.trim(req.getLockToken());
    }

    private boolean isLockAvailable(MatchRecord match, LocalDateTime now) {
        return match == null
                || StrUtil.isBlank(match.getLockedByUserId())
                || StrUtil.isBlank(match.getLockToken())
                || match.getLockExpireTime() == null
                || expired(match, now);
    }

    private MatchLockVO buildLockVO(boolean success, boolean sameSession, String lockedByUserId, LocalDateTime lockExpireTime) {
        MatchLockVO vo = new MatchLockVO();
        vo.setSuccess(success);
        vo.setEditable(success);
        vo.setSameSession(sameSession);
        vo.setLockedByUserId(lockedByUserId);
        vo.setLockExpireTime(lockExpireTime == null ? null : lockExpireTime.format(DATETIME_FORMATTER));
        return vo;
    }

    /** 锁过期时间序列化：与 buildLockVO 中 lockExpireTime 完全同源同格式（yyyy-MM-dd HH:mm:ss） */
    private String formatLockExpireTime(LocalDateTime lockExpireTime) {
        return lockExpireTime == null ? null : lockExpireTime.format(DATETIME_FORMATTER);
    }
}
