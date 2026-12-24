package com.scoring.backend.service.match;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.scoring.backend.common.ConflictException;
import com.scoring.backend.common.ForbiddenException;
import com.scoring.backend.domain.dto.FinishMatchReq;
import com.scoring.backend.domain.entity.MatchEvent;
import com.scoring.backend.domain.entity.MatchLineupConfig;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.MatchReportMeta;
import com.scoring.backend.domain.entity.TeamMatchItem;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.domain.entity.TournamentQualificationOverride;
import com.scoring.backend.domain.vo.MatchRuleConfig;
import com.scoring.backend.mapper.MatchEventMapper;
import com.scoring.backend.mapper.MatchLineupConfigMapper;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.MatchReportMetaMapper;
import com.scoring.backend.mapper.TeamMatchItemMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import com.scoring.backend.mapper.TournamentQualificationOverrideMapper;
import com.scoring.backend.service.impl.TeamMatchServiceImpl;
import com.scoring.backend.service.impl.TournamentRuleResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 比赛写入与结算服务：比分更新、完赛、团体赛父场结算、重启比赛、晋级传播链。
 *
 * 事务语义：本类 public 入口均显式声明 @Transactional(rollbackFor = Exception.class)，
 * 经 Spring 容器注入调用（Facade 委托），确保 AOP 代理生效；
 * 晋级传播（propagateFinishedMatch -> finishTournamentIfReady / settleParentTeamMatch）
 * 与父场更新在同一物理事务内提交，调用方已有事务时按 REQUIRED 传播加入。
 *
 * 状态机红线（修改前必须与团队确认）：
 * - 已封存战报的比赛不可重启；
 * - 多项团体淘汰赛胜项过半即结算，循环赛全部处理后结算；
 * - 晋级槽位写入前必须经 FOR UPDATE 行锁。
 * - 组别状态机：division.status 0 未开始 / 1 进行中 / 2 已结束；任一组别开赛 → 赛事进行中，
 *   全部组别完赛 → 赛事完赛；聚合判定必须在 match 行锁 + 该赛事全部组别行锁下完成（防并发漏判）。
 */
@Service
public class MatchSettlementService {

    private static final Logger log = LoggerFactory.getLogger(MatchSettlementService.class);

    private static final int STAGE_GROUP = 0;
    private static final int STAGE_KNOCKOUT = 1;
    private static final int STAGE_TEAM_CHILD = 2;

    /** 团体赛子项作废（双方退赛）时写入 team_match_item.winner_side / 子场 retired_side 的固定值 */
    private static final String TEAM_MATCH_VOID_SIDE = "void";
    private static final String TEAM_MATCH_BOTH_RETIRED = "both";

    // 固定的赛事创建时间分界，不能用进程启动时间，否则重启会改变同一赛事的规则。
    @Value("${app.team-knockout-auto-from:#{null}}")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime autoSettlementFrom;

    private final MatchRecordMapper matchRecordMapper;
    private final TournamentMapper tournamentMapper;
    private final TournamentDivisionMapper tournamentDivisionMapper;
    private final TeamMatchItemMapper teamMatchItemMapper;
    private final MatchEventMapper matchEventMapper;
    private final MatchLineupConfigMapper matchLineupConfigMapper;
    private final MatchReportMetaMapper matchReportMetaMapper;
    private final TournamentQualificationOverrideMapper tournamentQualificationOverrideMapper;
    private final TournamentRuleResolver tournamentRuleResolver;
    private final MatchAccessGuard matchAccessGuard;
    private final MatchReportAssembler reportAssembler;
    private final MatchLockService matchLockService;

    /**
     * 建子场复用入口载体（{@link TeamMatchServiceImpl#createChildMatchForItem}，供 voidTeamMatchItemByCode 调用）。
     * 本类构造器签名被既有手工构造的测试锁定（Chaos/单元测试逐参 new），无法追加参数，故经 setter 注入；
     * 该字段仅被 voidTeamMatchItemByCode 使用，手工构造本服务的测试不受影响。
     */
    private TeamMatchServiceImpl teamMatchServiceImpl;

    @Autowired
    public void setTeamMatchServiceImpl(TeamMatchServiceImpl teamMatchServiceImpl) {
        this.teamMatchServiceImpl = teamMatchServiceImpl;
    }

    public MatchSettlementService(MatchRecordMapper matchRecordMapper,
                                  TournamentMapper tournamentMapper,
                                  TeamMatchItemMapper teamMatchItemMapper,
                                  TournamentDivisionMapper tournamentDivisionMapper,
                                  MatchEventMapper matchEventMapper,
                                  MatchLineupConfigMapper matchLineupConfigMapper,
                                  MatchReportMetaMapper matchReportMetaMapper,
                                  TournamentQualificationOverrideMapper tournamentQualificationOverrideMapper,
                                  TournamentRuleResolver tournamentRuleResolver,
                                  MatchAccessGuard matchAccessGuard,
                                  MatchReportAssembler reportAssembler,
                                  MatchLockService matchLockService) {
        this.matchRecordMapper = matchRecordMapper;
        this.tournamentMapper = tournamentMapper;
        this.teamMatchItemMapper = teamMatchItemMapper;
        this.tournamentDivisionMapper = tournamentDivisionMapper;
        this.matchEventMapper = matchEventMapper;
        this.matchLineupConfigMapper = matchLineupConfigMapper;
        this.matchReportMetaMapper = matchReportMetaMapper;
        this.tournamentQualificationOverrideMapper = tournamentQualificationOverrideMapper;
        this.tournamentRuleResolver = tournamentRuleResolver;
        this.matchAccessGuard = matchAccessGuard;
        this.reportAssembler = reportAssembler;
        this.matchLockService = matchLockService;
    }


    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void finishMatch(String userId, String matchId, FinishMatchReq req) {
        finishMatchInternal(userId, matchId, req, null, false);
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void finishMatch(String userId, String matchId, FinishMatchReq req, String lockToken) {
        finishMatchInternal(userId, matchId, req, lockToken, true);
    }

    private void finishMatchInternal(String userId, String matchId, FinishMatchReq req, String lockToken, boolean requireLock) {
        if (StrUtil.isBlank(matchId)) {
            throw new IllegalArgumentException("比赛 ID 不能为空");
        }
        if (req == null || StrUtil.isBlank(req.getWinnerSide())) {
            throw new IllegalArgumentException("获胜方不能为空");
        }

        // 锁序统一为 父场→子场（与 restartMatch / settleTeamMatch / saveLineup / startChildMatch 一致）：
        // 子场完赛先锁父场再锁子场，避免与父场重开（先父后子）形成 AB-BA 交叉死锁。
        // child_match_id 建立后不会被删除，无锁探查结果在事务内稳定。
        TeamMatchItem childItem = findTeamChildItem(matchId);
        Integer parentStatus = null;
        if (childItem != null && StrUtil.isNotBlank(childItem.getMatchId())) {
            parentStatus = requireMatchForUpdate(childItem.getMatchId()).getStatus();
        }
        MatchRecord current = requireMatchForUpdate(matchId);

        Tournament tournament = matchAccessGuard.requireMatchOperator(userId, current.getTournamentId());
        // 完赛状态校验先于执裁锁校验：已完赛比赛再次完赛应报「比赛已结束」的 400，
        // 而不是被失效锁拦截成 403「执裁会话已失效」误导用户重新抢锁。
        MatchLockService.requireOpenTeamParent(parentStatus);
        ensureMatchPlayableForResult(current);
        if (requireLock) {
            matchLockService.requireActiveMatchLock(current, userId, lockToken);
        }
        String winnerId;
        if ("left".equals(req.getWinnerSide())) {
            winnerId = current.getLeftPlayerId();
        } else if ("right".equals(req.getWinnerSide())) {
            winnerId = current.getRightPlayerId();
        } else {
            throw new IllegalArgumentException("获胜方参数不合法，只能为 left 或 right");
        }
        if (StrUtil.isBlank(winnerId)) {
            throw new IllegalStateException("winner participant is missing");
        }

        MatchRuleConfig matchRule = tournamentRuleResolver.resolveForMatch(tournament, current);
        validateFinishReq(req, matchRule);
        boolean relay = MatchLockService.isRelay(tournament);
        FinishMatchReq.GameScore relayResult = null;
        if (relay) {
            TournamentDivision division = tournamentRuleResolver.loadDivisionForMatch(current);
            int segmentCount = TournamentRuleResolver.relaySegmentCount(tournament, division);
            relayResult = RelaySettlementValidation.validate(req, current, segmentCount,
                    TournamentRuleResolver.relayBaseScore(matchRule),
                    teamMatchItemMapper, matchEventMapper);
            winnerId = "left".equals(relayResult.getWinnerSide())
                    ? current.getLeftPlayerId() : current.getRightPlayerId();
            Integer tournamentType = division != null && division.getTournamentType() != null
                    ? division.getTournamentType() : tournament.getTournamentType();
            if (Integer.valueOf(2).equals(tournamentType)) {
                // 串行发布同届循环赛结果。READ_COMMITTED 保证等锁后聚合能看见前一场已提交的结果。
                tournamentMapper.selectByIdForUpdate(tournament.getId());
            }
        }
        String scoreDisplay = relay ? relayResult.getLeftScore() + ":" + relayResult.getRightScore()
                : buildScoreDisplay(req);

        clearQualificationOverridesIfRankingMatch(current);
        MatchRecord updateCurrent = new MatchRecord();
        updateCurrent.setId(matchId);
        updateCurrent.setScoreDisplay(scoreDisplay);
        updateCurrent.setWinnerId(winnerId);
        updateCurrent.setLeftGameWins(req.getLeftGameWins());
        updateCurrent.setRightGameWins(req.getRightGameWins());
        if (relay) {
            updateCurrent.setGameScores(JSONUtil.toJsonStr(req.getRelaySegmentScores()));
        } else if (req.getGameScores() != null) {
            updateCurrent.setGameScores(JSONUtil.toJsonStr(req.getGameScores()));
        }
        updateCurrent.setStatus(2);
        if (StrUtil.isNotBlank(req.getRetiredSide())) {
            updateCurrent.setRetiredSide(req.getRetiredSide());
        }
        matchRecordMapper.updateById(updateCurrent);
        matchLockService.clearMatchLock(matchId);

        if (childItem != null) {
            TeamMatchItem updateItem = new TeamMatchItem();
            updateItem.setId(childItem.getId());
            updateItem.setStatus(2);
            updateItem.setWinnerSide(req.getWinnerSide());
            teamMatchItemMapper.updateById(updateItem);
            childItem.setStatus(2);
            childItem.setWinnerSide(req.getWinnerSide());
            finishParentTeamMatchIfSettled(childItem, tournament);
            return;
        }

        propagateFinishedMatch(current, tournament, winnerId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void settleTeamMatch(String userId, String matchId) {
        settleTeamMatchInternal(userId, matchId, null, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public void settleTeamMatch(String userId, String matchId, String lockToken) {
        settleTeamMatchInternal(userId, matchId, lockToken, true);
    }

    private void settleTeamMatchInternal(String userId, String matchId, String lockToken, boolean requireLock) {
        MatchRecord parent = requireMatchForUpdate(matchId);
        Tournament tournament = matchAccessGuard.requireMatchOperator(userId, parent.getTournamentId());
        if (requireLock) {
            matchLockService.requireActiveMatchLock(parent, userId, lockToken);
        }
        clearQualificationOverridesIfRankingMatch(parent);
        settleParentTeamMatch(parent, tournament, true);
        matchLockService.clearMatchLock(matchId);
    }

    private void propagateFinishedMatch(MatchRecord current, Tournament tournament, String winnerId) {
        propagateLoserIfNeeded(current, winnerId);
        if (StrUtil.isBlank(current.getNextMatchId())) {
            // 赛制以组别为准（多组别赛事各组赛制独立），组别缺失时退回赛事级字段（旧数据兜底）
            TournamentDivision division = loadDivision(current);
            Integer effectiveTournamentType = division != null && division.getTournamentType() != null
                    ? division.getTournamentType()
                    : tournament.getTournamentType();
            if (Integer.valueOf(STAGE_GROUP).equals(current.getStageType())
                    && Integer.valueOf(1).equals(effectiveTournamentType)) {
                return;
            }
            // Round robin: only end tournament when ALL matches of the division have finished
            if (Integer.valueOf(2).equals(effectiveTournamentType)) {
                if (!allTournamentMatchesFinished(current.getDivisionId(), current.getTournamentId())) {
                    return;
                }
            }
            finishTournamentIfReady(current, tournament, division);
            return;
        }

        MatchRecord next = matchRecordMapper.selectByIdForUpdate(current.getNextMatchId());
        if (next == null) {
            throw new IllegalStateException("next match not found: " + current.getNextMatchId());
        }

        MatchRecord updateNext = new MatchRecord();
        updateNext.setId(next.getId());
        if ("left".equals(current.getNextMatchSlot())) {
            updateNext.setLeftPlayerId(winnerId);
        } else if ("right".equals(current.getNextMatchSlot())) {
            updateNext.setRightPlayerId(winnerId);
        } else {
            throw new IllegalStateException("invalid nextMatchSlot: " + current.getNextMatchSlot());
        }

        matchRecordMapper.updateById(updateNext);
    }

    private void propagateLoserIfNeeded(MatchRecord current, String winnerId) {
        if (StrUtil.isBlank(current.getLoserNextMatchId())) {
            return;
        }
        String loserId = resolveLoserId(current, winnerId);
        if (StrUtil.isBlank(loserId)) {
            return;
        }
        MatchRecord loserNext = matchRecordMapper.selectByIdForUpdate(current.getLoserNextMatchId());
        if (loserNext == null) {
            throw new IllegalStateException("loser next match not found: " + current.getLoserNextMatchId());
        }
        MatchRecord updateLoserNext = new MatchRecord();
        updateLoserNext.setId(loserNext.getId());
        if ("left".equals(current.getLoserNextMatchSlot())) {
            updateLoserNext.setLeftPlayerId(loserId);
        } else if ("right".equals(current.getLoserNextMatchSlot())) {
            updateLoserNext.setRightPlayerId(loserId);
        } else {
            throw new IllegalStateException("invalid loserNextMatchSlot: " + current.getLoserNextMatchSlot());
        }
        matchRecordMapper.updateById(updateLoserNext);
    }

    private String resolveLoserId(MatchRecord current, String winnerId) {
        if (StrUtil.equals(winnerId, current.getLeftPlayerId())) {
            return current.getRightPlayerId();
        }
        if (StrUtil.equals(winnerId, current.getRightPlayerId())) {
            return current.getLeftPlayerId();
        }
        return null;
    }

    /**
     * 完赛判定入口（两级）：先判当前组别是否完结，再聚合赛事状态。
     * 组别行锁在 {@link #finishDivisionIfReady} 内获取，与当前事务已持有的 match 行锁同事务提交。
     */
    private void finishTournamentIfReady(MatchRecord current, Tournament tournament, TournamentDivision division) {
        if (division == null) {
            // V23 迁移后比赛均已回填 division_id；命中此分支说明数据异常，跳过状态写入以免误判
            return;
        }
        finishDivisionIfReady(current, tournament, division);
    }

    /**
     * 组别级完赛判定（方案 §5）：
     * - 开了季军赛且当前为淘汰阶段时，须全部"无后续场次的淘汰场"（决赛+季军赛）完赛才可完结组别；
     * - 组别完结后聚合：该赛事全部组别 status=2 才把 tournament.status 置 2。
     *
     * 并发安全：锁顺序统一为 tournament 行 → 全部组别行（按 id 升序 FOR UPDATE），
     * 与 generateKnockout 的加锁顺序一致，避免交叉死锁；两个组别（或同组别两场）
     * 并发完赛时以相同顺序竞争同一组行锁，后到者必能读到先到者已提交的 status=2，
     * 避免"双方都判定未全部完赛"导致赛事状态卡在进行中。
     */
    private void finishDivisionIfReady(MatchRecord current, Tournament tournament, TournamentDivision division) {
        if (tournament != null && StrUtil.isNotBlank(tournament.getId())) {
            tournamentMapper.selectByIdForUpdate(tournament.getId());
        }
        List<TournamentDivision> divisions = lockTournamentDivisions(division.getTournamentId());
        if (divisions.isEmpty()) {
            return;
        }
        TournamentDivision currentDivision = divisions.stream()
                .filter(item -> StrUtil.equals(item.getId(), division.getId()))
                .findFirst()
                .orElse(division);

        if (Boolean.TRUE.equals(currentDivision.getThirdPlaceEnabled())
                && Integer.valueOf(STAGE_KNOCKOUT).equals(current.getStageType())
                && !allTerminalKnockoutMatchesFinished(currentDivision.getId())) {
            return;
        }

        if (!Integer.valueOf(2).equals(currentDivision.getStatus())) {
            TournamentDivision updateDivision = new TournamentDivision();
            updateDivision.setId(currentDivision.getId());
            updateDivision.setStatus(2);
            tournamentDivisionMapper.updateById(updateDivision);
            mirrorDivisionStateToTournamentIfSole(currentDivision, 2, null, null);
        }

        // 当前组别刚置 2（或本已是 2），其余组别以加锁后的最新快照为准
        boolean allDivisionsFinished = divisions.stream()
                .allMatch(item -> StrUtil.equals(item.getId(), currentDivision.getId())
                        || Integer.valueOf(2).equals(item.getStatus()));
        if (allDivisionsFinished) {
            Tournament updateTournament = new Tournament();
            updateTournament.setId(currentDivision.getTournamentId());
            updateTournament.setStatus(2);
            tournamentMapper.updateById(updateTournament);
        }
    }

    /**
     * 对该赛事全部组别行加锁并返回加锁后的最新快照（按 id 升序，保证并发事务加锁顺序一致、不死锁）。
     * 组别创建后不可增删，先普通查询 id 列表再逐行 selectByIdForUpdate。
     */
    private List<TournamentDivision> lockTournamentDivisions(String tournamentId) {
        List<TournamentDivision> divisions = tournamentDivisionMapper.selectList(
                new QueryWrapper<TournamentDivision>().eq("tournament_id", tournamentId));
        if (CollUtil.isEmpty(divisions)) {
            return List.of();
        }
        List<String> divisionIds = divisions.stream()
                .map(TournamentDivision::getId)
                .filter(StrUtil::isNotBlank)
                .sorted()
                .toList();
        List<TournamentDivision> lockedDivisions = new ArrayList<>(divisionIds.size());
        for (String divisionId : divisionIds) {
            TournamentDivision locked = tournamentDivisionMapper.selectByIdForUpdate(divisionId);
            if (locked != null) {
                lockedDivisions.add(locked);
            }
        }
        return lockedDivisions;
    }

    /** 团体赛父场结算结果：SETTLED=已结算 / PENDING=子项未全部处理 / TIE=全部子项已处理但胜项数打平（父场挂起，等后台指定胜方） */
    enum SettleResult { SETTLED, PENDING, TIE }

    /**
     * 团体赛子项作废（双方退赛）：该子项双方都不得分但计入父场已处理子项，父场照常结算；
     * 若因此父场胜项数打平（x:y），自动路径不抛异常、父场保持未完赛挂起，等管理员
     * {@link #decideTeamMatchWinner} 指定胜方。返回 parentSettled/tie 供后台 UI 提示。
     *
     * 锁序与 finish 一致：父场行锁 → 子场行锁；权限口径复用 requireMatchRestartOperator（403）。
     */
    @Transactional(rollbackFor = Exception.class)
    public VoidResult voidTeamMatchItem(String userId, String childMatchId, String reason) {
        if (StrUtil.isBlank(reason)) {
            throw new IllegalArgumentException("作废原因不能为空");
        }
        if (reason.length() > 200) {
            throw new IllegalArgumentException("作废原因不能超过200字");
        }
        TeamMatchItem item = findTeamChildItem(childMatchId);
        if (item == null || StrUtil.isBlank(item.getMatchId())) {
            throw new IllegalArgumentException("该比赛不是团体赛子场，无法作废");
        }
        // 锁序：父场行锁 → 子场行锁（与 finishMatchInternal / restartMatch 一致，防 AB-BA 死锁）
        MatchRecord parent = requireMatchForUpdate(item.getMatchId());
        MatchRecord child = requireMatchForUpdate(childMatchId);

        Tournament tournament = requireVoidDecideOperator(userId, child);
        if (Integer.valueOf(2).equals(parent.getStatus()) || Integer.valueOf(3).equals(parent.getStatus())) {
            throw new ConflictException("父场已完赛，请先重开父场");
        }
        ensureChildVoidable(child);
        try {
            reportAssembler.ensureReportNotSealed(childMatchId);
        } catch (IllegalArgumentException e) {
            throw new ConflictException("该子场战报已封存，无法作废");
        }
        requireNoForeignActiveLock(parent, userId);
        requireNoForeignActiveLock(child, userId);

        // 子场：作废态（winnerId/gameScores 必须显式置空，updateById 忽略 null，弃权完赛的旧胜者/局分要清掉）
        writeChildMatchVoidState(childMatchId);

        TeamMatchItem updateItem = new TeamMatchItem();
        updateItem.setId(item.getId());
        updateItem.setStatus(2);
        updateItem.setWinnerSide(TEAM_MATCH_VOID_SIDE);
        teamMatchItemMapper.updateById(updateItem);

        SettleResult settleResult = settleParentTeamMatch(parent, tournament, false);

        // 父场比分读结算后的最新快照（未结算/挂起时 scoreDisplay 为 null）
        MatchRecord freshParent = matchRecordMapper.selectById(parent.getId());
        VoidResult result = new VoidResult();
        result.setParentMatchId(parent.getId());
        result.setParentSettled(settleResult == SettleResult.SETTLED);
        result.setTie(settleResult == SettleResult.TIE);
        result.setScoreDisplay(freshParent == null ? null : freshParent.getScoreDisplay());
        return result;
    }

    /**
     * 团体赛子项作废（双方退赛，子项级入口）：按父场 id + itemCode 定位子项，
     * 子项无需已开始——child_match_id 为空时按 TeamMatchServiceImpl.startChildMatch 同一逻辑
     * 先创建子场（复用 {@link TeamMatchServiceImpl#createChildMatchForItem}，不复制建场代码），
     * 再直接写成作废态（status=2、winner=null、score_display="双方退赛"、retired_side="both"）；
     * 子场已存在时复用 {@link #voidTeamMatchItem} 的同一套作废校验与写入
     * （{@link #writeChildMatchVoidState}）。之后父场照常结算，返回与子场级端点同形的 VoidResult。
     *
     * 锁序与 finish 一致：父场行锁 → 子场/子项；权限口径复用 requireMatchRestartOperator（403）。
     */
    @Transactional(rollbackFor = Exception.class)
    public VoidResult voidTeamMatchItemByCode(String userId, String parentMatchId, String itemCode, String reason) {
        if (StrUtil.isBlank(reason)) {
            throw new IllegalArgumentException("作废原因不能为空");
        }
        if (reason.length() > 200) {
            throw new IllegalArgumentException("作废原因不能超过200字");
        }
        // 锁序：父场行锁 → 子项/子场（与 finishMatchInternal / restartMatch 一致，防 AB-BA 死锁）
        MatchRecord parent = requireMatchForUpdate(parentMatchId);
        List<TeamMatchItem> items = teamMatchItemMapper.selectList(new QueryWrapper<TeamMatchItem>()
                .eq("match_id", parentMatchId));
        if (CollUtil.isEmpty(items)) {
            throw new IllegalArgumentException("该比赛不是团体赛父场，无法作废");
        }
        TeamMatchItem item = items.stream()
                .filter(row -> StrUtil.isNotBlank(itemCode) && itemCode.equals(row.getItemCode()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("子项不存在: " + itemCode));
        if (Integer.valueOf(2).equals(parent.getStatus()) || Integer.valueOf(3).equals(parent.getStatus())) {
            throw new ConflictException("父场已完赛，请先重开父场");
        }
        if (StrUtil.isNotBlank(item.getWinnerSide())) {
            throw new IllegalArgumentException("该子项已有结果，无法作废");
        }
        Tournament tournament = requireVoidDecideOperator(userId, parent);
        requireNoForeignActiveLock(parent, userId);

        if (StrUtil.isNotBlank(item.getChildMatchId())) {
            // 子场已存在：与 voidTeamMatchItem 同一套校验（可作废/未封存/无他人锁）与作废写入
            MatchRecord child = requireMatchForUpdate(item.getChildMatchId());
            ensureChildVoidable(child);
            try {
                reportAssembler.ensureReportNotSealed(child.getId());
            } catch (IllegalArgumentException e) {
                throw new ConflictException("该子场战报已封存，无法作废");
            }
            requireNoForeignActiveLock(child, userId);
            writeChildMatchVoidState(child.getId());
        } else {
            // 子场尚未创建（子项未开始）：按 startChildMatch 同一逻辑建场，再直接写成作废态
            MatchRecord child = teamMatchServiceImpl.createChildMatchForItem(parentMatchId, item);
            writeChildMatchVoidState(child.getId());
        }

        TeamMatchItem updateItem = new TeamMatchItem();
        updateItem.setId(item.getId());
        updateItem.setStatus(2);
        updateItem.setWinnerSide(TEAM_MATCH_VOID_SIDE);
        teamMatchItemMapper.updateById(updateItem);

        SettleResult settleResult = settleParentTeamMatch(parent, tournament, false);

        // 父场比分读结算后的最新快照（未结算/挂起时 scoreDisplay 为 null）
        MatchRecord freshParent = matchRecordMapper.selectById(parent.getId());
        VoidResult result = new VoidResult();
        result.setParentMatchId(parent.getId());
        result.setParentSettled(settleResult == SettleResult.SETTLED);
        result.setTie(settleResult == SettleResult.TIE);
        result.setScoreDisplay(freshParent == null ? null : freshParent.getScoreDisplay());
        return result;
    }

    /**
     * 子场写入作废态（双方退赛），两个作废入口共用：子场置 status=2、winner=null、
     * left/right_game_wins=0、game_scores=null、score_display="双方退赛"、retired_side="both"，
     * 并清除该子场执裁锁。winnerId/gameScores 必须显式置空（updateById 忽略 null）。
     */
    private void writeChildMatchVoidState(String childMatchId) {
        matchRecordMapper.update(null, new LambdaUpdateWrapper<MatchRecord>()
                .eq(MatchRecord::getId, childMatchId)
                .set(MatchRecord::getStatus, 2)
                .set(MatchRecord::getWinnerId, null)
                .set(MatchRecord::getLeftGameWins, 0)
                .set(MatchRecord::getRightGameWins, 0)
                .set(MatchRecord::getGameScores, null)
                .set(MatchRecord::getScoreDisplay, "双方退赛")
                .set(MatchRecord::getRetiredSide, TEAM_MATCH_BOTH_RETIRED));
        matchLockService.clearMatchLock(childMatchId);
    }

    /**
     * 团体赛父场胜方指定（后台）：前置条件 = 父场未完赛、全部子项已处理且胜项数打平（x:y）。
     * 写入 winnerId / 局分 / status=2 / scoreDisplay="x:y（后台判定）"，并走晋级传播链。
     */
    @Transactional(rollbackFor = Exception.class)
    public DecideResult decideTeamMatchWinner(String userId, String parentMatchId, String winnerSide, String reason) {
        if (StrUtil.isBlank(reason)) {
            throw new IllegalArgumentException("判定原因不能为空");
        }
        if (reason.length() > 200) {
            throw new IllegalArgumentException("判定原因不能超过200字");
        }
        if (!"left".equals(winnerSide) && !"right".equals(winnerSide)) {
            throw new IllegalArgumentException("获胜方参数不合法，只能为 left 或 right");
        }
        MatchRecord parent = requireMatchForUpdate(parentMatchId);
        Tournament tournament = requireVoidDecideOperator(userId, parent);
        if (Integer.valueOf(2).equals(parent.getStatus()) || Integer.valueOf(3).equals(parent.getStatus())) {
            throw new ConflictException("父场已完赛，无需再指定胜方");
        }
        requireNoForeignActiveLock(parent, userId);

        TeamMatchScore score = countTeamMatchScore(teamMatchItemMapper.selectListByMatchIdForUpdate(parentMatchId));
        if (score.totalItems == 0) {
            throw new IllegalArgumentException("未找到团体赛阵容数据");
        }
        if (score.finishedCount < score.totalItems) {
            throw new ConflictException("仍有未处理子项，无法指定父场胜方");
        }
        if (score.leftWins != score.rightWins) {
            throw new ConflictException("无需判定：当前 " + score.leftWins + ":" + score.rightWins);
        }

        String winnerId = "left".equals(winnerSide) ? parent.getLeftPlayerId() : parent.getRightPlayerId();
        if (StrUtil.isBlank(winnerId)) {
            throw new IllegalStateException("parent team match winner participant is missing");
        }

        String scoreDisplay = score.leftWins + ":" + score.rightWins + "（后台判定）";
        MatchRecord updateParent = new MatchRecord();
        updateParent.setId(parent.getId());
        updateParent.setScoreDisplay(scoreDisplay);
        updateParent.setWinnerId(winnerId);
        updateParent.setLeftGameWins(score.leftWins);
        updateParent.setRightGameWins(score.rightWins);
        updateParent.setStatus(2);
        matchRecordMapper.updateById(updateParent);
        matchLockService.clearMatchLock(parentMatchId);

        propagateFinishedMatch(parent, tournament, winnerId);

        DecideResult result = new DecideResult();
        result.setWinnerId(winnerId);
        result.setScoreDisplay(scoreDisplay);
        return result;
    }

    /** 权限失败语义是「无权操作」而非「参数错误」：守卫抛 IllegalArgumentException 时转 ForbiddenException(403)（同 MatchLockService 口径） */
    private Tournament requireVoidDecideOperator(String userId, MatchRecord match) {
        try {
            return matchAccessGuard.requireMatchRestartOperator(userId, match);
        } catch (IllegalArgumentException e) {
            throw new ForbiddenException(e.getMessage());
        }
    }

    /** 子场可作废：未完赛，或单方弃权完赛（retired_side 为 left/right 且无局分）；已正常打完（有局分）拒绝 */
    private void ensureChildVoidable(MatchRecord child) {
        boolean finished = Integer.valueOf(2).equals(child.getStatus()) || Integer.valueOf(3).equals(child.getStatus());
        if (!finished) {
            return;
        }
        boolean singleSideForfeit = ("left".equals(child.getRetiredSide()) || "right".equals(child.getRetiredSide()))
                && StrUtil.isBlank(child.getGameScores());
        if (!singleSideForfeit) {
            throw new IllegalArgumentException("该子场已正常完赛，不能作废");
        }
    }

    /** 他人活动执裁锁在场 → 409；本账号自己的锁放行（无需 token，语义同 restart 的锁会话） */
    private void requireNoForeignActiveLock(MatchRecord match, String userId) {
        if (matchLockService.isLockActive(match) && !StrUtil.equals(match.getLockedByUserId(), userId)) {
            throw new ConflictException("比赛 " + match.getId() + " 正在被他人执裁，无法操作");
        }
    }

    /** 团体赛子项作废（双方退赛）结果：parentSettled=父场已结算，tie=打平挂起待后台指定胜方 */
    public static class VoidResult {
        private String parentMatchId;
        private boolean parentSettled;
        private boolean tie;
        private String scoreDisplay;

        public String getParentMatchId() { return parentMatchId; }
        public void setParentMatchId(String parentMatchId) { this.parentMatchId = parentMatchId; }
        public boolean isParentSettled() { return parentSettled; }
        public void setParentSettled(boolean parentSettled) { this.parentSettled = parentSettled; }
        public boolean isTie() { return tie; }
        public void setTie(boolean tie) { this.tie = tie; }
        public String getScoreDisplay() { return scoreDisplay; }
        public void setScoreDisplay(String scoreDisplay) { this.scoreDisplay = scoreDisplay; }
    }

    /** 父场胜方指定结果 */
    public static class DecideResult {
        private String winnerId;
        private String scoreDisplay;

        public String getWinnerId() { return winnerId; }
        public void setWinnerId(String winnerId) { this.winnerId = winnerId; }
        public String getScoreDisplay() { return scoreDisplay; }
        public void setScoreDisplay(String scoreDisplay) { this.scoreDisplay = scoreDisplay; }
    }

    private void finishParentTeamMatchIfSettled(TeamMatchItem finishedItem, Tournament tournament) {
        if (finishedItem == null || StrUtil.isBlank(finishedItem.getMatchId())) {
            return;
        }
        // 父场行锁已在 finishMatchInternal 入口获取，此处 FOR UPDATE 为同事务重入（无额外开销）
        MatchRecord parent = matchRecordMapper.selectByIdForUpdate(finishedItem.getMatchId());
        settleParentTeamMatch(parent, tournament, false);
    }

    private SettleResult settleParentTeamMatch(MatchRecord parent, Tournament tournament, boolean directSettlement) {
        if (parent == null || Integer.valueOf(2).equals(parent.getStatus()) || Integer.valueOf(3).equals(parent.getStatus())) {
            return SettleResult.SETTLED;
        }
        // 已持有父场锁，锁定读避免 REPEATABLE READ 早期快照漏掉并发提交的胜项。
        List<TeamMatchItem> items = teamMatchItemMapper.selectListByMatchIdForUpdate(parent.getId());
        TeamMatchScore score = countTeamMatchScore(items);
        if (score.totalItems == 0) {
            throw new IllegalArgumentException("未找到团体赛阵容数据");
        }

        boolean allFinished = score.finishedCount >= score.totalItems;
        // 动态胜场门槛：ceil(totalItems / 2)，适配模板1（苏杯5项3胜）与模板3（自定义3/5/7项对应2/3/4胜）。
        // 注：模板2（接力追分赛）不建子比赛，单场通过 finishMatch 一次性结算，不走此处的子比赛提前判定。
        int winThreshold = (score.totalItems / 2) + 1;
        // 赛制以组别为准（tournament 同名列为下沉列）；组别缺失时退回赛事级字段兜底
        TournamentDivision parentDivision = loadDivision(parent);
        Integer effectiveTournamentType = parentDivision != null && parentDivision.getTournamentType() != null
                ? parentDivision.getTournamentType()
                : tournament.getTournamentType();
        boolean earlyKnockout = Integer.valueOf(STAGE_KNOCKOUT).equals(parent.getStageType())
                && !Integer.valueOf(2).equals(effectiveTournamentType)
                && (score.leftWins >= winThreshold || score.rightWins >= winThreshold);
        if (directSettlement) {
            if (!allFinished && !earlyKnockout) {
                throw new IllegalArgumentException("团体赛需全部子项完赛后才能结算，除非淘汰赛阶段一方已获得 " + winThreshold + " 胜");
            }
        } else if (!allFinished && (!earlyKnockout || !autoSettlementEnabled(tournament))) {
            return SettleResult.PENDING;
        }

        String winnerSide = score.leftWins > score.rightWins ? "left" : score.rightWins > score.leftWins ? "right" : null;
        if (winnerSide == null) {
            // 子项作废（winner_side="void"）计入已处理后可能出现 x:y 打平：不再抛异常炸掉整条事务
            // （自动路径会把子场完赛一起回滚），改为：自动路径告警后父场挂起等后台 decide，显式路径返回可读 409。
            if (directSettlement) {
                throw new ConflictException("子项作废导致双方胜项数打平（" + score.leftWins + ":" + score.rightWins + "），请在后台指定父场胜方");
            }
            log.warn("team match tie after void item, parent left unsettled: matchId={}, score={}:{}, waiting for admin decide",
                    parent.getId(), score.leftWins, score.rightWins);
            return SettleResult.TIE;
        }
        String winnerId = "left".equals(winnerSide) ? parent.getLeftPlayerId() : parent.getRightPlayerId();
        if (StrUtil.isBlank(winnerId)) {
            throw new IllegalStateException("parent team match winner participant is missing");
        }

        MatchRecord updateParent = new MatchRecord();
        updateParent.setId(parent.getId());
        updateParent.setScoreDisplay(score.leftWins + ":" + score.rightWins);
        updateParent.setWinnerId(winnerId);
        updateParent.setLeftGameWins(score.leftWins);
        updateParent.setRightGameWins(score.rightWins);
        updateParent.setStatus(2);
        matchRecordMapper.updateById(updateParent);

        // 未完项的事件、名单和赛果字段保持原样。父场心跳沿用原自动完赛流程。
        if (!allFinished) {
            for (TeamMatchItem item : items) {
                if (StrUtil.isBlank(item.getWinnerSide()) && StrUtil.isNotBlank(item.getChildMatchId())) {
                    matchLockService.clearMatchLock(item.getChildMatchId());
                }
            }
        }
        propagateFinishedMatch(parent, tournament, winnerId);
        return SettleResult.SETTLED;
    }

    private boolean autoSettlementEnabled(Tournament tournament) {
        return autoSettlementFrom == null || (tournament.getCreateTime() != null
                && !tournament.getCreateTime().isBefore(autoSettlementFrom));
    }

    private TeamMatchScore countTeamMatchScore(List<TeamMatchItem> items) {
        if (items == null || items.isEmpty()) {
            return new TeamMatchScore(0, 0, 0, 0);
        }
        int leftWins = 0;
        int rightWins = 0;
        int finishedCount = 0;
        for (TeamMatchItem item : items) {
            if ("left".equals(item.getWinnerSide())) {
                leftWins++;
                finishedCount++;
            } else if ("right".equals(item.getWinnerSide())) {
                rightWins++;
                finishedCount++;
            } else if (TEAM_MATCH_VOID_SIDE.equals(item.getWinnerSide())) {
                // 作废子项：双方都不得分，但计入已处理，父场可据此结算（或打平挂起待后台判定）
                finishedCount++;
            }
        }
        return new TeamMatchScore(leftWins, rightWins, finishedCount, items.size());
    }

    private static class TeamMatchScore {
        private final int leftWins;
        private final int rightWins;
        private final int finishedCount;
        private final int totalItems;

        private TeamMatchScore(int leftWins, int rightWins, int finishedCount, int totalItems) {
            this.leftWins = leftWins;
            this.rightWins = rightWins;
            this.finishedCount = finishedCount;
            this.totalItems = totalItems;
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void restartMatch(String userId, String matchId) {
        restartMatchInternal(userId, matchId, null, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public void restartMatch(String userId, String matchId, String lockToken) {
        restartMatchInternal(userId, matchId, lockToken, true);
    }

    private void restartMatchInternal(String userId, String matchId, String lockToken, boolean requireLock) {
        Integer parentStatus = matchRecordMapper.lockTeamParentStatus(matchId);
        MatchRecord match = requireMatchForUpdate(matchId);
        // 双级口令模型：未完赛可由 SCORER/ADMIN/创建者重开纠错；已完赛（status=2/3）仅创建者或 ADMIN 可重开
        matchAccessGuard.requireMatchRestartOperator(userId, match);
        MatchLockService.requireOpenTeamParent(parentStatus);
        // 淘汰赛已生成后，小组名次已是签表的组成部分：重开小组赛会让 standings 与已生成签表脱钩
        // （draw-slots type1 重排锚定的是首轮签位，而非实时 standings），因此一律拒绝。
        if (Integer.valueOf(STAGE_GROUP).equals(match.getStageType())) {
            // 与生成签表互斥，等待后读取最新标志，避免用旧快照重开已晋级的小组。
            tournamentMapper.selectByIdForUpdate(match.getTournamentId());
            TournamentDivision division = tournamentDivisionMapper.selectByIdForUpdate(match.getDivisionId());
            if (division != null && Boolean.TRUE.equals(division.getKnockoutGenerated())) {
                throw new IllegalArgumentException("淘汰赛已基于当前小组名次生成，小组赛不可重开");
            }
        }
        if (requireLock) {
            matchLockService.requireActiveMatchLock(match, userId, lockToken);
        }
        // 轮空自动判胜场（单侧参赛者缺失的已完结场）不可重开：重置后单侧为空永远无法再次完赛，
        // 且 clearDownstreamAfterRestart 会把晋级者从下游槽位清空，整棵淘汰赛树将缺人卡死。
        if ((Integer.valueOf(2).equals(match.getStatus()) || Integer.valueOf(3).equals(match.getStatus()))
                && (StrUtil.isBlank(match.getLeftPlayerId()) || StrUtil.isBlank(match.getRightPlayerId()))) {
            throw new IllegalArgumentException("轮空场次不支持重开");
        }
        reportAssembler.ensureReportNotSealed(matchId);
        clearQualificationOverridesIfRankingMatch(match);

        // P1-6：团体父场重开 = 全部重来，先清空子项与子场结果，否则旧结果会被后续 settle 复用出旧冠军
        resetTeamParentItemsForRestart(matchId);
        clearDownstreamAfterRestart(match);
        clearMatchArtifacts(matchId);
        resetMatchResult(matchId);
        markTournamentRunning(match);
    }

    private void clearDownstreamAfterRestart(MatchRecord source) {
        if (source == null) {
            return;
        }
        clearDownstreamSlotAfterRestart(source.getNextMatchId(), source.getNextMatchSlot());
        clearDownstreamSlotAfterRestart(source.getLoserNextMatchId(), source.getLoserNextMatchSlot());
    }

    private void clearDownstreamSlotAfterRestart(String nextMatchId, String nextMatchSlot) {
        if (StrUtil.isBlank(nextMatchId) || StrUtil.isBlank(nextMatchSlot)) {
            return;
        }

        MatchRecord next = matchRecordMapper.selectByIdForUpdate(nextMatchId);
        if (next == null) {
            throw new IllegalStateException("next match not found: " + nextMatchId);
        }
        requireDownstreamUnlocked(next);
        reportAssembler.ensureReportNotSealed(next.getId());

        boolean nextWinnerWasPropagated = StrUtil.isNotBlank(next.getWinnerId());
        clearMatchArtifacts(next.getId());
        resetMatchResult(next.getId());
        clearParticipantSlot(next.getId(), nextMatchSlot);

        if (nextWinnerWasPropagated) {
            clearDownstreamAfterRestart(next);
        }
    }

    /**
     * restart 级联清理的前置检查：下游场次若正被他人持锁执裁，直接删事件/重置比分会在对方
     * 前端 800ms 防抖窗口内被重新写回（幽灵事件），因此拒绝重开而不是静默清掉。
     */
    private void requireDownstreamUnlocked(MatchRecord downstream) {
        if (matchLockService.isLockActive(downstream)) {
            throw new IllegalArgumentException(
                    "下游比赛 " + downstream.getId() + " 正在被执裁，请等待其退出后再重开");
        }
    }

    private void clearMatchArtifacts(String matchId) {
        matchEventMapper.delete(new QueryWrapper<MatchEvent>()
                .eq("match_id", matchId));
        matchLineupConfigMapper.delete(new QueryWrapper<MatchLineupConfig>()
                .eq("match_id", matchId));
        matchReportMetaMapper.delete(new QueryWrapper<MatchReportMeta>()
                .eq("match_id", matchId));
    }

    private void resetMatchResult(String matchId) {
        // game_wins 必须置 NULL 而非 0：痕迹守卫（TournamentDrawService）把非 NULL 的 game_wins
        // 视为开赛痕迹，置 0 会让重开后的场次永远 400「已有比赛开始」，与
        // "重开=窗口重新打开"的语义矛盾。置 NULL 后重开场与新创建场状态完全一致；
        // 读侧（排名引擎等）均经 safeInt 容忍 NULL。
        matchRecordMapper.update(
                null,
                new LambdaUpdateWrapper<MatchRecord>()
                        .eq(MatchRecord::getId, matchId)
                        .set(MatchRecord::getScoreDisplay, null)
                        .set(MatchRecord::getWinnerId, null)
                        .set(MatchRecord::getLeftGameWins, null)
                        .set(MatchRecord::getRightGameWins, null)
                        .set(MatchRecord::getGameScores, null)
                        .set(MatchRecord::getStatus, 0)
                        .set(MatchRecord::getRetiredSide, null)
                        .set(MatchRecord::getLockedByUserId, null)
                        .set(MatchRecord::getLockToken, null)
                        .set(MatchRecord::getLegacyActivityAt, null)
                        .set(MatchRecord::getLockReleaseBy, null)
                        .set(MatchRecord::getLineupPendingGame, null)
                        .set(MatchRecord::getLockSessionVersion, null)
                        .set(MatchRecord::getLockActivitySeq, null)
                        .set(MatchRecord::getLockExpireTime, null)
        );
    }

    /**
     * P1-6 团体父场重开 = 全部重来：清空本场全部子项结果，并把已建子场整体重置回未开始。
     * 判定方式与 TeamMatchServiceImpl 一致：team_match_item.match_id 指向本场即为团体父场
     * （子场行只会出现在 child_match_id 列，不会被任何 item 的 match_id 引用）。
     *
     * 设计选择：保留 child_match_id 并重置子场行，而不是置 null 让 startChildMatch 另建新子场：
     * - allTournamentMatchesFinished 依赖 child_match_id 集合把子场排除在组别总场次之外，
     *   置 null 会让重置后的子场重新计入"未完成比赛"，单循环团体赛将永远无法完赛；
     * - 子场 id 可能被前端/战报等外部引用，删行或置空会留下悬挂引用。
     * 子场比分、事件、阵容配置、战报元数据均已清空，startChildMatch 复用该行是安全的。
     */
    private void resetTeamParentItemsForRestart(String matchId) {
        List<TeamMatchItem> items = teamMatchItemMapper.selectList(new QueryWrapper<TeamMatchItem>()
                .eq("match_id", matchId));
        if (CollUtil.isEmpty(items)) {
            // 非团体父场（或尚未保存布阵）：保持原有 restart 语义
            return;
        }
        for (TeamMatchItem item : items) {
            if (StrUtil.isNotBlank(item.getChildMatchId())) {
                resetChildMatchForRestart(item.getChildMatchId());
            }
        }
        List<String> itemIds = items.stream()
                .map(TeamMatchItem::getId)
                .filter(StrUtil::isNotBlank)
                .toList();
        if (itemIds.isEmpty()) {
            return;
        }
        // 批量回写：winner_side 必须显式 set null（updateById 会忽略 null 字段）
        teamMatchItemMapper.update(null, new LambdaUpdateWrapper<TeamMatchItem>()
                .in(TeamMatchItem::getId, itemIds)
                .set(TeamMatchItem::getStatus, 0)
                .set(TeamMatchItem::getWinnerSide, null));
    }

    /**
     * 重置单个子场：与父场一致地先清事件/阵容配置/战报元数据，再回到未开始（status=0、比分与胜者清空）。
     * 封存战报的子场与父场同规则拒绝被清（已封存战报不可被静默抹掉）。
     */
    private void resetChildMatchForRestart(String childMatchId) {
        MatchRecord child = matchRecordMapper.selectById(childMatchId);
        if (child == null) {
            // 子场行已丢失（异常数据）：保留 item 引用，startChildMatch 检测到空引用会重建
            return;
        }
        requireDownstreamUnlocked(child);
        reportAssembler.ensureReportNotSealed(child.getId());
        clearMatchArtifacts(child.getId());
        resetMatchResult(child.getId());
        // 子场重开 = 该子项重新比：item 的结果字段必须同步重置，否则旧 winner_side 会被
        // countTeamMatchScore 继续计入，且父场已 settle 时子场再完赛也永不修正父场比分（复审 P3）
        teamMatchItemMapper.update(null, new LambdaUpdateWrapper<TeamMatchItem>()
                .eq(TeamMatchItem::getChildMatchId, childMatchId)
                .set(TeamMatchItem::getStatus, 0)
                .set(TeamMatchItem::getWinnerSide, null));
    }

    private void clearParticipantSlot(String matchId, String slot) {
        LambdaUpdateWrapper<MatchRecord> wrapper = new LambdaUpdateWrapper<MatchRecord>()
                .eq(MatchRecord::getId, matchId);
        if ("left".equals(slot)) {
            wrapper.set(MatchRecord::getLeftPlayerId, null);
        } else if ("right".equals(slot)) {
            wrapper.set(MatchRecord::getRightPlayerId, null);
        } else {
            throw new IllegalStateException("invalid nextMatchSlot: " + slot);
        }
        matchRecordMapper.update(null, wrapper);
    }

    /**
     * 开赛/重开状态置位（幂等）：重启已完结比赛时，
     * 所属组别 status 非 1 即置 1（0→1 首次开赛，2→1 重开已完结组别）；
     * tournament.status 无条件置 1（重复写无害）。锁顺序：tournament → division。
     */
    private void markTournamentRunning(MatchRecord match) {
        tournamentMapper.selectByIdForUpdate(match.getTournamentId());
        TournamentDivision division = lockDivision(match);
        if (division != null && !Integer.valueOf(1).equals(division.getStatus())) {
            TournamentDivision updateDivision = new TournamentDivision();
            updateDivision.setId(division.getId());
            updateDivision.setStatus(1);
            tournamentDivisionMapper.updateById(updateDivision);
            mirrorDivisionStateToTournamentIfSole(division, 1, null, null);
        }
        Tournament update = new Tournament();
        update.setId(match.getTournamentId());
        update.setStatus(1);
        tournamentMapper.updateById(update);
    }

    /** 按 match.divisionId 加载组别并加行锁；divisionId 缺失（异常数据）时返回 null，仅走赛事级置位 */
    private TournamentDivision lockDivision(MatchRecord match) {
        if (match == null || StrUtil.isBlank(match.getDivisionId())) {
            return null;
        }
        return tournamentDivisionMapper.selectByIdForUpdate(match.getDivisionId());
    }

    /** 按 match.divisionId 普通加载组别（不加锁，用于读取创建后不变的属性，如赛制） */
    private TournamentDivision loadDivision(MatchRecord match) {
        if (match == null || StrUtil.isBlank(match.getDivisionId())) {
            return null;
        }
        return tournamentDivisionMapper.selectById(match.getDivisionId());
    }

    /**
     * 单组别镜像写（回滚保险，方案 §1.4）：赛事只有一个组别时，把组别
     * status / current_stage / knockout_generated 的变更同步镜像到 tournament 同名列，
     * 保证回滚到旧代码后单组别赛事仍可完整运维；多组别不镜像。null 字段不写入。
     */
    private void mirrorDivisionStateToTournamentIfSole(TournamentDivision division, Integer status, Integer currentStage, Boolean knockoutGenerated) {
        if (division == null || StrUtil.isBlank(division.getTournamentId())) {
            return;
        }
        Long divisionCount = tournamentDivisionMapper.selectCount(new QueryWrapper<TournamentDivision>()
                .eq("tournament_id", division.getTournamentId()));
        if (divisionCount == null || divisionCount != 1) {
            return;
        }
        Tournament mirror = new Tournament();
        mirror.setId(division.getTournamentId());
        mirror.setStatus(status);
        mirror.setCurrentStage(currentStage);
        mirror.setKnockoutGenerated(knockoutGenerated);
        tournamentMapper.updateById(mirror);
    }

    private void clearQualificationOverridesIfRankingMatch(MatchRecord match) {
        if (match == null
                || (match.getStageType() != STAGE_GROUP && match.getStageType() != STAGE_TEAM_CHILD)) {
            return;
        }
        if (StrUtil.isBlank(match.getDivisionId())) {
            return;
        }
        tournamentQualificationOverrideMapper.delete(
                new QueryWrapper<TournamentQualificationOverride>()
                        .eq("division_id", match.getDivisionId())
        );
    }

    private String buildScoreDisplay(FinishMatchReq req) {
        if (req.getGameScores() == null || req.getGameScores().isEmpty()) {
            return req.getLeftScore() + ":" + req.getRightScore();
        }

        return req.getGameScores().stream()
                .map(score -> score.getLeftScore() + ":" + score.getRightScore())
                .reduce((a, b) -> a + ", " + b)
                .orElse(req.getLeftScore() + ":" + req.getRightScore());
    }

    private void validateFinishReq(FinishMatchReq req, MatchRuleConfig rule) {
        int leftWins = req.getLeftGameWins() == null ? 0 : req.getLeftGameWins();
        int rightWins = req.getRightGameWins() == null ? 0 : req.getRightGameWins();
        if (leftWins < 0 || rightWins < 0) {
            throw new IllegalArgumentException("胜局数不能为负数");
        }

        int gamesToWin = rule == null || rule.getGamesToWin() == null
                ? Math.max(leftWins, rightWins)
                : rule.getGamesToWin();
        if (gamesToWin <= 0) {
            throw new IllegalArgumentException("制胜局数参数不合法");
        }
        // V32 打满三局：开关开启时终场条件改为打满 bestOf 局按胜局定胜负，胜方局数 ∈ [gamesToWin, bestOf]
        boolean forceFullGames = rule != null && Boolean.TRUE.equals(rule.getForceFullGames());
        int bestOf = rule == null || rule.getBestOf() == null ? gamesToWin * 2 - 1 : rule.getBestOf();

        if ("left".equals(req.getWinnerSide())) {
            if (forceFullGames) {
                if (leftWins <= rightWins || leftWins < gamesToWin || leftWins > bestOf) {
                    throw new IllegalArgumentException("left 方获胜与胜局数不符");
                }
            } else if (leftWins <= rightWins || leftWins != gamesToWin) {
                throw new IllegalArgumentException("left 方获胜与胜局数不符");
            }
        } else if ("right".equals(req.getWinnerSide())) {
            if (forceFullGames) {
                if (rightWins <= leftWins || rightWins < gamesToWin || rightWins > bestOf) {
                    throw new IllegalArgumentException("right 方获胜与胜局数不符");
                }
            } else if (rightWins <= leftWins || rightWins != gamesToWin) {
                throw new IllegalArgumentException("right 方获胜与胜局数不符");
            }
        } else {
            throw new IllegalArgumentException("获胜方参数不合法，只能为 left 或 right");
        }

        // 弃权（退赛）契约：记分端把胜方局数补满 gamesToWin，gameScores 只保留实际已打完的局，
        // 因此局数一致性校验放宽为上界约束；正常完赛仍要求严格一致。
        boolean retired = StrUtil.isNotBlank(req.getRetiredSide());
        // 打满三局且非退赛：总局数必须填满 bestOf（BO3 即 3 局：2:1 / 3:0），
        // 与下方 gameScores 严格一致校验叠加后等价于 gameScores.size() == bestOf
        if (forceFullGames && !retired && leftWins + rightWins != bestOf) {
            throw new IllegalArgumentException("打满局数模式下胜局数未填满总局数（bestOf）");
        }
        if (req.getGameScores() == null || req.getGameScores().isEmpty()) {
            if (!retired) {
                throw new IllegalArgumentException("各局比分不能为空");
            }
            return;
        }

        if (retired ? req.getGameScores().size() > leftWins + rightWins
                : req.getGameScores().size() != leftWins + rightWins) {
            throw new IllegalArgumentException("各局比分数量与胜局数不符");
        }

        int countedLeftWins = 0;
        int countedRightWins = 0;
        for (FinishMatchReq.GameScore score : req.getGameScores()) {
            if (score == null || score.getLeftScore() == null || score.getRightScore() == null) {
                throw new IllegalArgumentException("单局比分不能为空");
            }
            if (score.getLeftScore() < 0 || score.getRightScore() < 0) {
                throw new IllegalArgumentException("单局比分不能为负数");
            }
            if (score.getLeftScore().equals(score.getRightScore())) {
                throw new IllegalArgumentException("单局比分不能为平局");
            }

            String expectedWinner = score.getLeftScore() > score.getRightScore() ? "left" : "right";
            if (!expectedWinner.equals(score.getWinnerSide())) {
                throw new IllegalArgumentException("单局胜方与比分不符");
            }
            if ("left".equals(expectedWinner)) {
                countedLeftWins++;
            } else {
                countedRightWins++;
            }
        }

        if (retired ? countedLeftWins > leftWins || countedRightWins > rightWins
                : countedLeftWins != leftWins || countedRightWins != rightWins) {
            throw new IllegalArgumentException("各局胜方与总胜局数不符");
        }
    }

    private TeamMatchItem findTeamChildItem(String childMatchId) {
        if (StrUtil.isBlank(childMatchId)) {
            return null;
        }
        return teamMatchItemMapper.selectOne(new QueryWrapper<TeamMatchItem>()
                .eq("child_match_id", childMatchId));
    }

    /**
     * 单循环赛制完赛判定：该组别全部比赛（剔除团体赛子场）均已完赛。
     * 比赛计数按 division_id 维度；团体赛子场仍按 tournament_id 查询排除
     * （团体赛恒单组别，两维度等价；多组别个人赛无团体子场）。
     */
    private boolean allTournamentMatchesFinished(String divisionId, String tournamentId) {
        if (StrUtil.isBlank(divisionId)) {
            return false;
        }
        List<TeamMatchItem> childItems = teamMatchItemMapper.selectList(new QueryWrapper<TeamMatchItem>()
                .eq("tournament_id", tournamentId)
                .isNotNull("child_match_id"));
        if (childItems == null) {
            childItems = List.of();
        }
        List<String> childMatchIds = childItems.stream()
                .map(TeamMatchItem::getChildMatchId)
                .filter(StrUtil::isNotBlank)
                .toList();
        QueryWrapper<MatchRecord> totalQuery = new QueryWrapper<MatchRecord>().eq("division_id", divisionId);
        QueryWrapper<MatchRecord> finishedQuery = new QueryWrapper<MatchRecord>()
                .eq("division_id", divisionId)
                .in("status", List.of(2, 3));
        if (!childMatchIds.isEmpty()) {
            totalQuery.notIn("id", childMatchIds);
            finishedQuery.notIn("id", childMatchIds);
        }
        long total = matchRecordMapper.selectCount(totalQuery);
        long finished = matchRecordMapper.selectCount(finishedQuery);
        return finished >= total;
    }

    private boolean allTerminalKnockoutMatchesFinished(String divisionId) {
        if (StrUtil.isBlank(divisionId)) {
            return false;
        }
        QueryWrapper<MatchRecord> totalQuery = new QueryWrapper<MatchRecord>()
                .eq("division_id", divisionId)
                .eq("stage_type", STAGE_KNOCKOUT)
                .isNull("next_match_id");
        QueryWrapper<MatchRecord> finishedQuery = new QueryWrapper<MatchRecord>()
                .eq("division_id", divisionId)
                .eq("stage_type", STAGE_KNOCKOUT)
                .isNull("next_match_id")
                .in("status", List.of(2, 3));
        long total = matchRecordMapper.selectCount(totalQuery);
        long finished = matchRecordMapper.selectCount(finishedQuery);
        return total > 0 && finished >= total;
    }

    public void ensureMatchPlayableForResult(MatchRecord match) {
        if (Integer.valueOf(2).equals(match.getStatus()) || Integer.valueOf(3).equals(match.getStatus())) {
            throw new IllegalArgumentException("比赛已结束，无需重复提交");
        }
        ensureMatchParticipantsReady(match);
    }

    public void ensureMatchParticipantsReady(MatchRecord match) {
        if (StrUtil.isBlank(match.getLeftPlayerId()) || StrUtil.isBlank(match.getRightPlayerId())) {
            throw new IllegalArgumentException("比赛双方参赛者尚未确定");
        }
    }
    private MatchRecord requireMatchForUpdate(String matchId) {
        if (StrUtil.isBlank(matchId)) {
            throw new IllegalArgumentException("比赛 ID 不能为空");
        }
        MatchRecord match = matchRecordMapper.selectByIdForUpdate(matchId);
        if (match == null) {
            throw new IllegalArgumentException("比赛不存在：" + matchId);
        }
        return match;
    }
}
