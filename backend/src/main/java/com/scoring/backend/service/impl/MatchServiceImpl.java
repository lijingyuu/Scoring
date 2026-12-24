package com.scoring.backend.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.scoring.backend.common.JsonUtils;
import com.scoring.backend.common.ConflictException;
import com.scoring.backend.domain.dto.FinishMatchReq;
import com.scoring.backend.domain.dto.MatchLockReq;
import com.scoring.backend.domain.dto.SaveMatchEventsReq;
import com.scoring.backend.domain.dto.SaveMatchLineupConfigReq;
import com.scoring.backend.domain.dto.SaveMatchReportMetaReq;
import com.scoring.backend.domain.entity.MatchEvent;
import com.scoring.backend.domain.entity.MatchLineupConfig;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.MatchReportMeta;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.TeamMatchItem;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentTeamMember;
import com.scoring.backend.domain.vo.MatchLineupConfigVO;
import com.scoring.backend.domain.vo.MatchLockStatusVO;
import com.scoring.backend.domain.vo.MatchLockVO;
import com.scoring.backend.domain.vo.MatchRecordDetailVO;
import com.scoring.backend.domain.vo.MatchRuleConfig;
import com.scoring.backend.mapper.MatchEventMapper;
import com.scoring.backend.mapper.MatchLineupConfigMapper;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.MatchReportMetaMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TeamMatchItemMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentQualificationOverrideMapper;
import com.scoring.backend.mapper.TournamentTeamMemberMapper;
import com.scoring.backend.service.match.MatchAccessGuard;
import com.scoring.backend.service.match.MatchDetailAssembler;
import com.scoring.backend.service.match.MatchReportAssembler;
import com.scoring.backend.service.match.MatchSettlementService;
import com.scoring.backend.service.match.MatchLockService;
import com.scoring.backend.common.ForbiddenException;
import com.scoring.backend.service.MatchService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.stream.Collectors;

@Service
public class MatchServiceImpl implements MatchService {

    private static final Map<Integer, Integer> OPPOSITE_SLOT_MAP = Map.of(
            0, 5,
            1, 4,
            2, 3,
            3, 2,
            4, 1,
            5, 0
    );

    private final MatchRecordMapper matchRecordMapper;
    private final PlayerMapper playerMapper;
    private final TournamentMapper tournamentMapper;
    private final TournamentDivisionMapper tournamentDivisionMapper;
    private final TournamentTeamMemberMapper tournamentTeamMemberMapper;
    private final MatchLineupConfigMapper matchLineupConfigMapper;
    private final MatchReportMetaMapper matchReportMetaMapper;
    private final MatchEventMapper matchEventMapper;
    private final TeamMatchItemMapper teamMatchItemMapper;
    private final TournamentQualificationOverrideMapper tournamentQualificationOverrideMapper;
    private final MatchAccessGuard matchAccessGuard;
    private final MatchLockService matchLockService;
    private final MatchReportAssembler reportAssembler;
    private final MatchDetailAssembler detailAssembler;
    private final MatchSettlementService settlementService;
    private final TournamentRuleResolver tournamentRuleResolver;

    public MatchServiceImpl(MatchRecordMapper matchRecordMapper,
                            PlayerMapper playerMapper,
                            TournamentMapper tournamentMapper,
                            TournamentDivisionMapper tournamentDivisionMapper,
                            TournamentTeamMemberMapper tournamentTeamMemberMapper,
                            MatchLineupConfigMapper matchLineupConfigMapper,
                            MatchReportMetaMapper matchReportMetaMapper,
                            MatchEventMapper matchEventMapper,
                            TeamMatchItemMapper teamMatchItemMapper,
                            TournamentQualificationOverrideMapper tournamentQualificationOverrideMapper,
                            TournamentRuleResolver tournamentRuleResolver,
                            MatchAccessGuard matchAccessGuard,
                            MatchLockService matchLockService,
                            MatchReportAssembler reportAssembler,
                            MatchDetailAssembler detailAssembler,
                            MatchSettlementService settlementService) {
        this.matchRecordMapper = matchRecordMapper;
        this.playerMapper = playerMapper;
        this.tournamentMapper = tournamentMapper;
        this.tournamentDivisionMapper = tournamentDivisionMapper;
        this.tournamentTeamMemberMapper = tournamentTeamMemberMapper;
        this.matchLineupConfigMapper = matchLineupConfigMapper;
        this.matchReportMetaMapper = matchReportMetaMapper;
        this.matchEventMapper = matchEventMapper;
        this.teamMatchItemMapper = teamMatchItemMapper;
        this.tournamentQualificationOverrideMapper = tournamentQualificationOverrideMapper;
        this.matchAccessGuard = matchAccessGuard;
        this.matchLockService = matchLockService;
        this.reportAssembler = reportAssembler;
        this.detailAssembler = detailAssembler;
        this.settlementService = settlementService;
        this.tournamentRuleResolver = tournamentRuleResolver;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MatchLockVO acquireMatchLock(String userId, String matchId, MatchLockReq req) {
        return matchLockService.acquireMatchLock(userId, matchId, req);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MatchLockVO heartbeatMatchLock(String userId, String matchId, MatchLockReq req) {
        return matchLockService.heartbeatMatchLock(userId, matchId, req);
    }

    @Override
    public MatchLockStatusVO getMatchLockStatus(String userId, String matchId, String lockToken) {
        // 只读探测：不加事务、不加行锁，避免探测请求与 acquire 争锁
        return matchLockService.getMatchLockStatus(userId, matchId, lockToken);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void releaseMatchLock(String userId, String matchId, MatchLockReq req) {
        matchLockService.releaseMatchLock(userId, matchId, req);
    }


    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void finishMatch(String userId, String matchId, FinishMatchReq req) {
        settlementService.finishMatch(userId, matchId, req);
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void finishMatch(String userId, String matchId, FinishMatchReq req, String lockToken) {
        settlementService.finishMatch(userId, matchId, req, lockToken);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void settleTeamMatch(String userId, String matchId) {
        settlementService.settleTeamMatch(userId, matchId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void settleTeamMatch(String userId, String matchId, String lockToken) {
        settlementService.settleTeamMatch(userId, matchId, lockToken);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MatchSettlementService.VoidResult voidTeamMatchItem(String userId, String childMatchId, String reason) {
        return settlementService.voidTeamMatchItem(userId, childMatchId, reason);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MatchSettlementService.VoidResult voidTeamMatchItemByCode(String userId, String parentMatchId, String itemCode, String reason) {
        return settlementService.voidTeamMatchItemByCode(userId, parentMatchId, itemCode, reason);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MatchSettlementService.DecideResult decideTeamMatchWinner(String userId, String parentMatchId, String winnerSide, String reason) {
        return settlementService.decideTeamMatchWinner(userId, parentMatchId, winnerSide, reason);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void restartMatch(String userId, String matchId) {
        settlementService.restartMatch(userId, matchId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void restartMatch(String userId, String matchId, String lockToken) {
        settlementService.restartMatch(userId, matchId, lockToken);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveLineupConfig(String userId, String matchId, SaveMatchLineupConfigReq req) {
        saveLineupConfigInternal(userId, matchId, req, null, false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveLineupConfig(String userId, String matchId, SaveMatchLineupConfigReq req, String lockToken) {
        saveLineupConfigInternal(userId, matchId, req, lockToken, true);
    }

    private void saveLineupConfigInternal(String userId, String matchId, SaveMatchLineupConfigReq req, String lockToken, boolean requireLock) {
        Integer parentStatus = matchRecordMapper.lockTeamParentStatus(matchId);
        MatchRecord match = requireMatchForUpdate(matchId);
        requireMatchOperator(userId, match.getTournamentId());
        MatchLockService.requireOpenTeamParent(parentStatus);
        if (requireLock) {
            requireActiveMatchLock(match, userId, lockToken);
        }
        int gameNo = validateAndNormalizeSaveLineupReq(match, req);

        MatchLineupConfig current = findLineupConfig(matchId, gameNo);
        // 更新走"只带 id+变更字段"的新实体：整实体回写会携带旧 update_time，抑制列的 ON UPDATE（update_time 停摆问题）
        MatchLineupConfig entity = new MatchLineupConfig();
        if (current != null) {
            entity.setId(current.getId());
        }
        entity.setMatchId(matchId);
        entity.setGameNo(gameNo);
        entity.setLeftCourtJson(JSONUtil.toJsonStr(normalizeCourt(req.getLeft().getCourt())));
        entity.setRightCourtJson(JSONUtil.toJsonStr(normalizeCourt(req.getRight().getCourt())));
        entity.setLeftMiddlePairIndexesJson(JSONUtil.toJsonStr(detailAssembler.normalizeMiddlePairIndexes(req.getLeft().getMiddlePairIndexes())));
        entity.setRightMiddlePairIndexesJson(JSONUtil.toJsonStr(detailAssembler.normalizeMiddlePairIndexes(req.getRight().getMiddlePairIndexes())));
        entity.setLeftLibero1Id(normalizeOptionalId(req.getLeft().getLibero1Id()));
        entity.setLeftLibero2Id(normalizeOptionalId(req.getLeft().getLibero2Id()));
        entity.setRightLibero1Id(normalizeOptionalId(req.getRight().getLibero1Id()));
        entity.setRightLibero2Id(normalizeOptionalId(req.getRight().getLibero2Id()));
        entity.setServeSide(normalizeServeSide(req.getServeSide()));

        if (current == null) {
            matchLineupConfigMapper.insert(entity);
        } else {
            entity.setUpdateTime(LocalDateTime.now());
            matchLineupConfigMapper.updateById(entity);
        }
        if (requireLock && match.getLegacyActivityAt() != null && !sameLineup(current, entity)
                && (match.getLineupPendingGame() == null || gameNo >= match.getLineupPendingGame())) {
            match.setLineupPendingGame(0);
            matchLockService.recordLegacyAction(match);
        }
    }

    private boolean sameLineup(MatchLineupConfig a, MatchLineupConfig b) {
        return a != null
                && Objects.equals(a.getLeftCourtJson(), b.getLeftCourtJson())
                && Objects.equals(a.getRightCourtJson(), b.getRightCourtJson())
                && Objects.equals(a.getLeftMiddlePairIndexesJson(), b.getLeftMiddlePairIndexesJson())
                && Objects.equals(a.getRightMiddlePairIndexesJson(), b.getRightMiddlePairIndexesJson())
                && Objects.equals(a.getLeftLibero1Id(), b.getLeftLibero1Id())
                && Objects.equals(a.getLeftLibero2Id(), b.getLeftLibero2Id())
                && Objects.equals(a.getRightLibero1Id(), b.getRightLibero1Id())
                && Objects.equals(a.getRightLibero2Id(), b.getRightLibero2Id())
                && Objects.equals(a.getServeSide(), b.getServeSide());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveMatchReportMeta(String userId, String matchId, SaveMatchReportMetaReq req) {
        MatchRecord match = requireMatchForUpdate(matchId);
        requireReportOperator(userId, match.getTournamentId());
        ensureMatchParticipantsReady(match);

        MatchReportMeta current = findMatchReportMeta(matchId);
        JSONObject currentJson = parseObject(current == null ? null : current.getMetaJson());
        ensureReportDraft(currentJson);
        MatchReportMeta entity = new MatchReportMeta();
        if (current != null) {
            entity.setId(current.getId());
        }
        entity.setMatchId(matchId);
        entity.setMetaJson(buildReportMetaJson(req, currentJson));
        if (current == null) {
            matchReportMetaMapper.insert(entity);
        } else {
            entity.setUpdateTime(LocalDateTime.now());
            matchReportMetaMapper.updateById(entity);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void sealMatchReport(String userId, String matchId) {
        MatchRecord match = requireMatchForUpdate(matchId);
        requireReportOperator(userId, match.getTournamentId());
        ensureMatchParticipantsReady(match);
        if (!Integer.valueOf(2).equals(match.getStatus()) && !Integer.valueOf(3).equals(match.getStatus())) {
            throw new IllegalArgumentException("战报只能在比赛结束后封存");
        }

        MatchReportMeta current = findMatchReportMeta(matchId);
        JSONObject root = parseObject(current == null ? null : current.getMetaJson());
        JSONObject state = reportStateObject(root);
        if ("sealed".equals(state.getStr("status"))) {
            return;
        }
        ensureReportComplete(root);

        state.set("status", "sealed");
        state.set("sealedAt", LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
        state.set("sealedBy", userId);
        root.set("reportState", state);

        // 更新走"只带 id+变更字段"的新实体：整实体回写会携带旧 update_time，抑制列的 ON UPDATE（update_time 停摆问题）
        MatchReportMeta entity = new MatchReportMeta();
        if (current != null) {
            entity.setId(current.getId());
        }
        entity.setMatchId(matchId);
        entity.setMetaJson(JSONUtil.toJsonStr(root));
        if (current == null) {
            matchReportMetaMapper.insert(entity);
        } else {
            entity.setUpdateTime(LocalDateTime.now());
            matchReportMetaMapper.updateById(entity);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveMatchEvents(String userId, String matchId, SaveMatchEventsReq req) {
        saveMatchEventsInternal(userId, matchId, req, null, false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveMatchEvents(String userId, String matchId, SaveMatchEventsReq req, String lockToken) {
        saveMatchEventsInternal(userId, matchId, req, lockToken, true);
    }

    private void saveMatchEventsInternal(String userId, String matchId, SaveMatchEventsReq req, String lockToken, boolean requireLock) {
        Integer parentStatus = matchRecordMapper.lockTeamParentStatus(matchId);
        MatchRecord match = requireMatchForUpdate(matchId);
        Tournament tournament = requireMatchOperator(userId, match.getTournamentId());
        MatchLockService.requireOpenTeamParent(parentStatus);
        if (requireLock) {
            requireActiveMatchLock(match, userId, lockToken);
        }
        ensureMatchPlayableForResult(match);
        if (req == null || CollUtil.isEmpty(req.getEvents())) {
            throw new IllegalArgumentException("比赛事件不能为空");
        }

        List<SaveMatchEventsReq.EventItem> normalizedEvents = req.getEvents().stream()
                .sorted((left, right) -> Integer.compare(left.getEventSeq(), right.getEventSeq()))
                .toList();

        Set<Integer> uniqueSeqs = new HashSet<>();
        for (SaveMatchEventsReq.EventItem item : normalizedEvents) {
            if (!uniqueSeqs.add(item.getEventSeq())) {
                throw new IllegalArgumentException("同一请求中事件序号不能重复");
            }
            validateMatchEventItem(item);
        }

        List<Integer> eventSeqs = normalizedEvents.stream()
                .map(SaveMatchEventsReq.EventItem::getEventSeq)
                .toList();
        List<MatchEvent> existingEvents = matchEventMapper.selectList(
                new QueryWrapper<MatchEvent>()
                        .eq("match_id", matchId)
                        .in("event_seq", eventSeqs)
        );
        Map<Integer, MatchEvent> existingBySeq = existingEvents.stream()
                .collect(Collectors.toMap(MatchEvent::getEventSeq, item -> item, (left, right) -> left));

        // 并发同 seq（两个执裁请求同时判定"该 seq 不存在"后一起插入）会撞唯一键
        // uk_match_event_seq，这里归位为 409：前端据此按服务端最大序号重排后重试，
        // 而不是冒泡成 500 让客户端无从自愈。
        boolean legacy = requireLock && match.getLegacyActivityAt() != null;
        int previousMax = legacy ? resolveServerMaxEventSeq(matchId) : 0;
        boolean activeInput = false;
        try {
            for (SaveMatchEventsReq.EventItem item : normalizedEvents) {
                MatchEvent existing = existingBySeq.get(item.getEventSeq());
                if (existing != null) {
                    // 同 seq 同内容 = 重复提交/重试，维持原有幂等跳过语义；
                    // 同 seq 不同内容 = 序号已被别的执裁会话（或清缓存后从 1 重来的旧设备）占用，
                    // 抛 409 让整批回滚、一条不写，由前端重排本地序号后重试。
                    if (!isSameEventPayload(existing, item)) {
                        throw new ConflictException("事件序号与已有记录冲突，请刷新后重试（服务端最大序号 "
                                + resolveServerMaxEventSeq(matchId) + "）");
                    }
                    continue;
                }
                MatchEvent entity = new MatchEvent();
                entity.setMatchId(matchId);
                entity.setEventSeq(item.getEventSeq());
                entity.setEventType(StrUtil.trim(item.getEventType()));
                entity.setGameNo(item.getGameNo());
                entity.setLeftScore(item.getLeftScore());
                entity.setRightScore(item.getRightScore());
                entity.setServeSide(normalizeServeSide(item.getServeSide()));
                entity.setPayloadJson(normalizePayloadJson(item.getPayloadJson()));
                matchEventMapper.insert(entity);
                if (legacy) {
                    // 只接受本次新增、超过原事件水位的动作。按事件顺序更新局间状态。
                    if (item.getEventSeq() > previousMax) {
                        activeInput |= legacyAction(match, entity, tournament);
                    }
                } else if (requireLock && match.getLockActivitySeq() != null) {
                    String reason = parseObject(item.getPayloadJson()).getStr("reason");
                    activeInput |= java.util.List.of("score", "undo", "retire", "manual", "between_games",
                            "deciding_technical", "court_setup", "court_swap").contains(reason == null ? "" : reason);
                }
            }
            if (activeInput) {
                if (legacy) matchLockService.recordLegacyAction(match);
                else matchLockService.recordActivity(match, null);
            }
        } catch (DuplicateKeyException ex) {
            throw new ConflictException("事件序号与已有记录冲突，请刷新后重试（服务端最大序号 "
                    + resolveServerMaxEventSeq(matchId) + "）");
        }
    }

    @Override
    public MatchLineupConfigVO getEffectiveLineupConfig(String currentUserId, String matchId, Integer gameNo) {
        MatchRecord match = requireMatch(matchId);
        requireMatchReadable(currentUserId, match);
        int targetGameNo = validateGameNo(gameNo);
        MatchReportMeta reportMeta = findMatchReportMeta(matchId);

        MatchLineupConfig exact = findLineupConfig(matchId, targetGameNo);
        if (exact != null) {
            return buildLineupConfigResponse(
                    targetGameNo,
                    true,
                    exact.getGameNo(),
                    toLineupConfigVO(exact, 0),
                    buildLineupReportMetaRecord(reportMeta)
            );
        }

        MatchLineupConfig previous = findLatestLineupConfigBefore(matchId, targetGameNo);
        if (previous == null) {
            return buildLineupConfigResponse(targetGameNo, false, null, emptyLineupConfig(), buildLineupReportMetaRecord(reportMeta));
        }

        int shiftCount = Math.max(0, targetGameNo - previous.getGameNo());
        return buildLineupConfigResponse(
                targetGameNo,
                false,
                previous.getGameNo(),
                toLineupConfigVO(previous, shiftCount),
                buildLineupReportMetaRecord(reportMeta)
        );
    }

    @Override
    public MatchRecordDetailVO getMatchRecordDetail(String currentUserId, String matchId) {
        MatchRecord match = requireMatch(matchId);
        Tournament tournament = requireMatchReadable(currentUserId, match);

        String leftPlayerId = StrUtil.trim(match.getLeftPlayerId());
        String rightPlayerId = StrUtil.trim(match.getRightPlayerId());
        List<String> participantIds = List.of(
                StrUtil.blankToDefault(leftPlayerId, ""),
                StrUtil.blankToDefault(rightPlayerId, "")
        ).stream().filter(StrUtil::isNotBlank).toList();

        Map<String, Player> participantMap = detailAssembler.loadParticipants(participantIds);
        List<TournamentTeamMember> members = detailAssembler.loadTeamMembers(tournament.getId(), participantIds);
        Map<String, List<TournamentTeamMember>> membersByParticipant = members.stream()
                .collect(Collectors.groupingBy(TournamentTeamMember::getParticipantId));
        Map<String, TournamentTeamMember> liveMemberMap = members.stream()
                .collect(Collectors.toMap(TournamentTeamMember::getId, item -> item, (left, right) -> left));
        List<MatchEvent> events = matchEventMapper.selectList(
                new QueryWrapper<MatchEvent>()
                        .eq("match_id", matchId)
                        .orderByAsc("event_seq")
        );
        List<MatchLineupConfig> lineupConfigs = matchLineupConfigMapper.selectList(
                new QueryWrapper<MatchLineupConfig>()
                        .eq("match_id", matchId)
                        .orderByAsc("game_no")
        );
        // 记录页/战报渲染球衣号与姓名优先取名单快照，赛后编辑球衣号不再追溯改写历史记录
        Map<String, TournamentTeamMember> memberMap = detailAssembler.mergeSnapshotMemberMap(events, liveMemberMap);
        MatchReportMeta reportMeta = findMatchReportMeta(matchId);

        MatchRecordDetailVO vo = new MatchRecordDetailVO();
        vo.setMatchId(match.getId());
        vo.setTournamentId(tournament.getId());
        vo.setTournamentName(tournament.getName());
        vo.setDivisionId(match.getDivisionId());
        com.scoring.backend.domain.entity.TournamentDivision division = loadDivision(match.getDivisionId());
        vo.setDivisionName(division == null ? null : division.getName());
        vo.setLocation(tournament.getLocation());
        vo.setRoundNum(match.getRoundNum());
        vo.setMatchIndex(match.getMatchIndex());
        vo.setCourtNo(match.getCourtNo());
        vo.setMatchRole(match.getMatchRole());
        vo.setStatus(match.getStatus());
        MatchRuleConfig matchRule = tournamentRuleResolver.resolveForMatch(tournament, match);
        vo.setBestOf(matchRule.getBestOf());
        vo.setGamesToWin(matchRule.getGamesToWin());
        vo.setPointsToWin(matchRule.getPointsToWin());
        vo.setDecidingPointsToWin(matchRule.getDecidingPointsToWin());
        vo.setEnableDeuce(matchRule.getEnableDeuce());
        vo.setCapPoint(matchRule.getCapPoint());
        vo.setForceFullGames(Boolean.TRUE.equals(matchRule.getForceFullGames()));
        vo.setPlayerCountPerParticipant(resolvePlayerCountPerParticipant(match, division));
        vo.setScoreDisplay(match.getScoreDisplay());
        vo.setLeftGameWins(match.getLeftGameWins());
        vo.setRightGameWins(match.getRightGameWins());
        vo.setWinnerSide(detailAssembler.resolveWinnerSide(match));
        vo.setRetiredSide(match.getRetiredSide());
        Player leftPlayer = StrUtil.isBlank(leftPlayerId) ? null : participantMap.get(leftPlayerId);
        Player rightPlayer = StrUtil.isBlank(rightPlayerId) ? null : participantMap.get(rightPlayerId);
        List<TournamentTeamMember> leftMembers = StrUtil.isBlank(leftPlayerId) ? null : membersByParticipant.get(leftPlayerId);
        List<TournamentTeamMember> rightMembers = StrUtil.isBlank(rightPlayerId) ? null : membersByParticipant.get(rightPlayerId);
        vo.setLeft(detailAssembler.buildParticipantRecord(leftPlayer, leftMembers));
        vo.setRight(detailAssembler.buildParticipantRecord(rightPlayer, rightMembers));
        vo.setGameScores(detailAssembler.parseGameScores(match.getGameScores()));
        vo.setRosterSnapshot(detailAssembler.buildRosterSnapshot(events, vo.getLeft(), vo.getRight()));
        vo.setLineupSnapshots(detailAssembler.buildLineupSnapshots(events, lineupConfigs, memberMap));
        vo.setEvents(detailAssembler.buildEventRecords(events, match, participantMap, memberMap));
        vo.setReportMeta(buildReportMetaRecord(reportMeta));
        vo.setReportRender(detailAssembler.buildReportRender(vo, match, events, memberMap));
        // 双级口令模型：下发重开权限（未完赛=创建者/ADMIN/SCORER；已完赛=仅创建者/ADMIN）
        vo.setCanRestartMatch(matchAccessGuard.canRestartMatch(currentUserId, match, tournament));
        return vo;
    }

    @Override
    public boolean canOperateMatch(String userId, String matchId) {
        if (StrUtil.isBlank(userId) || StrUtil.isBlank(matchId)) {
            return false;
        }
        MatchRecord match = matchRecordMapper.selectById(matchId);
        if (match == null || StrUtil.isBlank(match.getTournamentId())) {
            return false;
        }
        Tournament tournament = tournamentMapper.selectById(match.getTournamentId());
        if (tournament == null || Boolean.TRUE.equals(tournament.getArchived())) {
            return false;
        }
        // 双级口令模型：ADMIN/SCORER 任一授权均可执裁，判定统一收拢到 MatchAccessGuard（消除直查 Mapper 异味）
        return matchAccessGuard.isMatchOperator(userId, tournament.getId());
    }

    private Tournament requireMatchOperator(String userId, String tournamentId) {
        return matchAccessGuard.requireMatchOperator(userId, tournamentId);
    }

    private Tournament requireReportOperator(String userId, String tournamentId) {
        return matchAccessGuard.requireReportOperator(userId, tournamentId);
    }

    private Tournament requireMatchReadable(String userId, MatchRecord match) {
        return matchAccessGuard.requireMatchReadable(userId, match);
    }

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

    private void requireActiveMatchLock(MatchRecord match, String userId, String lockToken) {
        matchLockService.requireActiveMatchLock(match, userId, lockToken);
    }

    private void ensureMatchPlayableForResult(MatchRecord match) {
        settlementService.ensureMatchPlayableForResult(match);
    }

    private void ensureMatchParticipantsReady(MatchRecord match) {
        settlementService.ensureMatchParticipantsReady(match);
    }

    private int validateAndNormalizeSaveLineupReq(MatchRecord match, SaveMatchLineupConfigReq req) {
        if (req == null) {
            throw new IllegalArgumentException("阵容配置不能为空");
        }

        int gameNo = validateGameNo(req.getGameNo());
        ensureLineupConfigEditable(match, gameNo);

        if (req.getLeft() == null || req.getRight() == null) {
            throw new IllegalArgumentException("团体赛必须同时提供双方阵容");
        }

        String leftParticipantId = StrUtil.trimToEmpty(match.getLeftPlayerId());
        String rightParticipantId = StrUtil.trimToEmpty(match.getRightPlayerId());
        if (StrUtil.isBlank(leftParticipantId) || StrUtil.isBlank(rightParticipantId)) {
            throw new IllegalStateException("match participants are not ready");
        }

        normalizeServeSide(req.getServeSide());
        Map<String, TeamMemberScope> scopes = loadTeamMemberScopes(match.getTournamentId(), leftParticipantId, rightParticipantId);
        validateTeamLineupConfig(req.getLeft(), scopes.get(leftParticipantId), "left");
        validateTeamLineupConfig(req.getRight(), scopes.get(rightParticipantId), "right");
        return gameNo;
    }

    private MatchReportMeta findMatchReportMeta(String matchId) {
        return reportAssembler.findMatchReportMeta(matchId);
    }

    private void ensureReportDraft(JSONObject root) {
        reportAssembler.ensureReportDraft(root);
    }

    private void ensureReportComplete(JSONObject root) {
        reportAssembler.ensureReportComplete(root);
    }

    private JSONObject reportStateObject(JSONObject root) {
        return reportAssembler.reportStateObject(root);
    }

    private String buildReportMetaJson(SaveMatchReportMetaReq req, JSONObject current) {
        return reportAssembler.buildReportMetaJson(req, current);
    }

    private MatchRecordDetailVO.ReportMetaRecord buildReportMetaRecord(MatchReportMeta entity) {
        return reportAssembler.buildReportMetaRecord(entity);
    }

    private int validateGameNo(Integer gameNo) {
        int normalized = gameNo == null ? 0 : gameNo;
        if (normalized <= 0) {
            throw new IllegalArgumentException("局数必须大于 0");
        }
        return normalized;
    }

    private void ensureLineupConfigEditable(MatchRecord match, int gameNo) {
        if (Integer.valueOf(2).equals(match.getStatus()) || Integer.valueOf(3).equals(match.getStatus())) {
            throw new IllegalArgumentException("比赛已结束，无需重复提交");
        }
        if (StrUtil.isBlank(match.getLeftPlayerId()) || StrUtil.isBlank(match.getRightPlayerId())) {
            throw new IllegalArgumentException("比赛双方参赛者尚未确定");
        }

        int completedGameCount = countCompletedGames(match.getGameScores());
        if (gameNo <= completedGameCount) {
            throw new IllegalArgumentException("该局比赛已结束并锁定，不能修改阵容");
        }

        int latestSavedGameNo = findLatestSavedGameNo(match.getId());
        if (latestSavedGameNo > gameNo) {
            throw new IllegalArgumentException("该局阵容已被后续局的阵容配置锁定，不能修改");
        }
    }

    private int countCompletedGames(String gameScoresJson) {
        if (StrUtil.isBlank(gameScoresJson)) {
            return 0;
        }
        try {
            return JSONUtil.parseArray(gameScoresJson).size();
        } catch (Exception ex) {
            return 0;
        }
    }

    private int findLatestSavedGameNo(String matchId) {
        List<MatchLineupConfig> configs = matchLineupConfigMapper.selectList(
                new QueryWrapper<MatchLineupConfig>()
                        .eq("match_id", matchId)
                        .orderByDesc("game_no")
        );
        if (CollUtil.isEmpty(configs) || configs.get(0).getGameNo() == null) {
            return 0;
        }
        return configs.get(0).getGameNo();
    }

    private MatchLineupConfig findLineupConfig(String matchId, Integer gameNo) {
        return matchLineupConfigMapper.selectOne(
                new QueryWrapper<MatchLineupConfig>()
                        .eq("match_id", matchId)
                        .eq("game_no", gameNo)
        );
    }

    private MatchLineupConfig findLatestLineupConfigBefore(String matchId, int targetGameNo) {
        List<MatchLineupConfig> configs = matchLineupConfigMapper.selectList(
                new QueryWrapper<MatchLineupConfig>()
                        .eq("match_id", matchId)
                        .lt("game_no", targetGameNo)
                        .orderByDesc("game_no")
        );
        return CollUtil.isEmpty(configs) ? null : configs.get(0);
    }

    private Map<String, TeamMemberScope> loadTeamMemberScopes(String tournamentId,
                                                              String leftParticipantId,
                                                              String rightParticipantId) {
        List<TournamentTeamMember> members = tournamentTeamMemberMapper.selectList(
                new QueryWrapper<TournamentTeamMember>()
                        .eq("tournament_id", tournamentId)
                        .in("participant_id", List.of(leftParticipantId, rightParticipantId))
        );

        Map<String, TeamMemberScope> scopes = new HashMap<>();
        scopes.put(leftParticipantId, new TeamMemberScope());
        scopes.put(rightParticipantId, new TeamMemberScope());
        for (TournamentTeamMember member : members) {
            TeamMemberScope scope = scopes.get(member.getParticipantId());
            if (scope != null) {
                scope.memberIds.add(member.getId());
            }
        }
        return scopes;
    }

    private void validateTeamLineupConfig(SaveMatchLineupConfigReq.TeamLineupConfig config,
                                          TeamMemberScope scope,
                                          String sideLabel) {
        if (scope == null) {
            throw new IllegalStateException(sideLabel + " team members not found");
        }

        List<String> court = normalizeCourt(config.getCourt());
        Set<String> onCourt = new HashSet<>(court);
        for (String memberId : court) {
            if (!scope.memberIds.contains(memberId)) {
                throw new IllegalArgumentException(sideLabel + " 方场上存在不属于该队的队员");
            }
        }

        String libero1Id = normalizeOptionalId(config.getLibero1Id());
        String libero2Id = normalizeOptionalId(config.getLibero2Id());
        boolean hasLiberoBinding = StrUtil.isNotBlank(libero1Id) || StrUtil.isNotBlank(libero2Id);

        List<Integer> pairIndexes = detailAssembler.normalizeMiddlePairIndexes(config.getMiddlePairIndexes());
        if (hasLiberoBinding) {
            if (pairIndexes.size() != 2 || !isOppositePair(pairIndexes)) {
                throw new IllegalArgumentException(sideLabel + " 方对位搭档必须为一组有效的对位组合");
            }
        } else if (!pairIndexes.isEmpty() && !isOppositePair(pairIndexes)) {
            throw new IllegalArgumentException(sideLabel + " 方对位搭档必须为一组有效的对位组合");
        }

        validateLiberoMember(sideLabel, "libero1", libero1Id, scope, onCourt);
        validateLiberoMember(sideLabel, "libero2", libero2Id, scope, onCourt);
    }

    private List<String> normalizeCourt(List<String> rawCourt) {
        if (rawCourt == null || rawCourt.size() != 6) {
            throw new IllegalArgumentException("每队场上必须恰好 6 名队员");
        }

        List<String> court = new ArrayList<>(6);
        Set<String> uniqueIds = new HashSet<>();
        for (String memberId : rawCourt) {
            String normalized = StrUtil.trimToEmpty(memberId);
            if (StrUtil.isBlank(normalized)) {
                throw new IllegalArgumentException("场上队员不能为空");
            }
            if (!uniqueIds.add(normalized)) {
                throw new IllegalArgumentException("场上队员不能重复");
            }
            court.add(normalized);
        }
        return court;
    }

    private boolean isOppositePair(List<Integer> indexes) {
        return indexes != null
                && indexes.size() == 2
                && OPPOSITE_SLOT_MAP.get(indexes.get(0)) != null
                && OPPOSITE_SLOT_MAP.get(indexes.get(0)).equals(indexes.get(1));
    }

    private void validateLiberoMember(String sideLabel,
                                      String liberoLabel,
                                      String memberId,
                                      TeamMemberScope scope,
                                      Set<String> onCourt) {
        if (StrUtil.isBlank(memberId)) {
            return;
        }
        if (!scope.memberIds.contains(memberId)) {
            throw new IllegalArgumentException(sideLabel + " 方自由人必须属于本队");
        }
        if (onCourt.contains(memberId)) {
            throw new IllegalArgumentException(sideLabel + " 方自由人不能出现在首发六人中");
        }
    }

    private String normalizeServeSide(String serveSide) {
        String normalized = StrUtil.trimToEmpty(serveSide);
        if (!"left".equals(normalized) && !"right".equals(normalized)) {
            throw new IllegalArgumentException("发球方参数不合法，只能为 left 或 right");
        }
        return normalized;
    }

    private String normalizeOptionalId(String rawId) {
        return StrUtil.blankToDefault(StrUtil.trim(rawId), null);
    }

    private boolean legacyAction(MatchRecord match, MatchEvent event, Tournament tournament) {
        JSONObject data = parseObject(event.getPayloadJson());
        String reason = StrUtil.nullToEmpty(data.getStr("reason"));
        if (MatchLockService.isRelay(tournament)) {
            // mp 2.4.4 的换边、继续下一段、撤销都使用 score_snapshot。
            // 按序处理动作后的快照，允许撤销回上一段，重传不走这里。
            if (!"score_snapshot".equals(event.getEventType())
                    || !Set.of("score", "undo", "side_switch", "segment_continue").contains(reason)) return false;
            match.setLineupPendingGame(MatchLockService.pendingRelaySegment(data, event.getGameNo()));
            return true;
        }
        boolean volleyball = Objects.equals(tournament.getSportType(), 1);
        boolean action = switch (event.getEventType()) {
            case "score_snapshot" -> Set.of("score", "undo", "retire").contains(reason);
            case "side_switch" -> Set.of("manual", "between_games", "deciding_technical", "deciding_game_mid_switch").contains(reason);
            case "lineup_snapshot" -> Set.of("court_setup", "court_swap", "starting_rotation_adjust").contains(reason);
            case "captain_change" -> "manual".equals(data.getStr("source"));
            case "timeout", "substitution" -> true;
            default -> false;
        };
        if (!volleyball || !action) return action;
        int game = event.getGameNo();
        if (match.getLineupPendingGame() != null && game < match.getLineupPendingGame()) return false;
        boolean between = "side_switch".equals(event.getEventType()) && "between_games".equals(reason);
        match.setLineupPendingGame(between && findLineupConfig(match.getId(), game) == null ? game : 0);
        return true;
    }

    private void validateMatchEventItem(SaveMatchEventsReq.EventItem item) {
        if (item == null) {
            throw new IllegalArgumentException("事件条目不能为空");
        }
        if (item.getLeftScore() == null || item.getLeftScore() < 0) {
            throw new IllegalArgumentException("left 方比分不能为负数");
        }
        if (item.getRightScore() == null || item.getRightScore() < 0) {
            throw new IllegalArgumentException("right 方比分不能为负数");
        }
        validateGameNo(item.getGameNo());
        normalizeServeSide(item.getServeSide());
        String eventType = StrUtil.trimToEmpty(item.getEventType());
        if (!Set.of("roster_snapshot", "lineup_snapshot", "score_snapshot", "timeout", "substitution", "captain_change", "side_switch").contains(eventType)) {
            throw new IllegalArgumentException("事件类型不合法");
        }
        normalizePayloadJson(item.getPayloadJson());
    }

    private String normalizePayloadJson(String payloadJson) {
        String normalized = StrUtil.trimToEmpty(payloadJson);
        if (StrUtil.isBlank(normalized)) {
            throw new IllegalArgumentException("事件数据不能为空");
        }
        try {
            JSONUtil.parse(normalized);
            return normalized;
        } catch (Exception ex) {
            throw new IllegalArgumentException("事件数据必须是合法的 JSON");
        }
    }

    /**
     * 同 seq 的事件 payload 是否等价。字符串完全一致直接判等；两端序列化字段顺序
     * 可能不同，故再解析成 JSON 对象按字段比较（仅对象类 payload，解析失败/空对象不判等）。
     */
    private boolean isSameEventPayload(MatchEvent existing, SaveMatchEventsReq.EventItem item) {
        String existingPayload = StrUtil.trimToEmpty(existing.getPayloadJson());
        String incomingPayload = StrUtil.trimToEmpty(item.getPayloadJson());
        if (StrUtil.equals(existingPayload, incomingPayload)) {
            return true;
        }
        if (StrUtil.isBlank(existingPayload) || StrUtil.isBlank(incomingPayload)) {
            return false;
        }
        JSONObject existingObject = JsonUtils.parseObject(existingPayload);
        JSONObject incomingObject = JsonUtils.parseObject(incomingPayload);
        if (existingObject.isEmpty() || incomingObject.isEmpty()) {
            return false;
        }
        return existingObject.equals(incomingObject);
    }

    /**
     * 服务端当前最大事件序号：409 时前端据此把本地未同步事件重排到 N+1 之后重试。
     */
    private int resolveServerMaxEventSeq(String matchId) {
        MatchEvent latest = matchEventMapper.selectOne(
                new QueryWrapper<MatchEvent>()
                        .eq("match_id", matchId)
                        .orderByDesc("event_seq")
                        .last("LIMIT 1")
        );
        return latest == null || latest.getEventSeq() == null ? 0 : latest.getEventSeq();
    }

    private JSONObject parseObject(String json) {
        return JsonUtils.parseObject(json);
    }

    private MatchLineupConfigVO buildLineupConfigResponse(int gameNo,
                                                          boolean exists,
                                                          Integer effectiveFromGameNo,
                                                          MatchLineupConfigVO.LineupConfig config,
                                                          MatchLineupConfigVO.ReportMetaRecord reportMeta) {
        MatchLineupConfigVO vo = new MatchLineupConfigVO();
        vo.setGameNo(gameNo);
        vo.setExists(exists);
        vo.setEffectiveFromGameNo(effectiveFromGameNo);
        vo.setConfig(config);
        vo.setReportMeta(reportMeta);
        return vo;
    }

    private MatchLineupConfigVO.ReportMetaRecord buildLineupReportMetaRecord(MatchReportMeta entity) {
        JSONObject object = parseObject(entity == null ? null : entity.getMetaJson());
        MatchLineupConfigVO.ReportMetaRecord record = new MatchLineupConfigVO.ReportMetaRecord();
        record.setMatchTimeText(StrUtil.trimToEmpty(object.getStr("matchTimeText")));
        record.setChiefRefereeName(StrUtil.trimToEmpty(object.getStr("chiefRefereeName")));
        record.setAssistantRefereeName(StrUtil.trimToEmpty(object.getStr("assistantRefereeName")));
        return record;
    }

    private MatchLineupConfigVO.LineupConfig emptyLineupConfig() {
        MatchLineupConfigVO.LineupConfig config = new MatchLineupConfigVO.LineupConfig();
        config.setServeSide("left");
        config.setLeft(buildTeamLineupConfig(List.of("", "", "", "", "", ""), List.of(), null, null));
        config.setRight(buildTeamLineupConfig(List.of("", "", "", "", "", ""), List.of(), null, null));
        return config;
    }

    private MatchLineupConfigVO.LineupConfig toLineupConfigVO(MatchLineupConfig entity, int serveShiftCount) {
        MatchLineupConfigVO.LineupConfig config = new MatchLineupConfigVO.LineupConfig();
        config.setServeSide(shiftServeSide(entity.getServeSide(), serveShiftCount));
        config.setLeft(buildTeamLineupConfig(
                detailAssembler.normalizeCourtForResponse(detailAssembler.parseStringList(entity.getLeftCourtJson())),
                detailAssembler.normalizeMiddlePairIndexesForResponse(detailAssembler.parseIntegerList(entity.getLeftMiddlePairIndexesJson())),
                entity.getLeftLibero1Id(),
                entity.getLeftLibero2Id()
        ));
        config.setRight(buildTeamLineupConfig(
                detailAssembler.normalizeCourtForResponse(detailAssembler.parseStringList(entity.getRightCourtJson())),
                detailAssembler.normalizeMiddlePairIndexesForResponse(detailAssembler.parseIntegerList(entity.getRightMiddlePairIndexesJson())),
                entity.getRightLibero1Id(),
                entity.getRightLibero2Id()
        ));
        return config;
    }

    private MatchLineupConfigVO.TeamLineupConfig buildTeamLineupConfig(List<String> court,
                                                                       List<Integer> middlePairIndexes,
                                                                       String libero1Id,
                                                                       String libero2Id) {
        MatchLineupConfigVO.TeamLineupConfig config = new MatchLineupConfigVO.TeamLineupConfig();
        config.setCourt(court);
        config.setMiddlePairIndexes(middlePairIndexes == null ? List.of() : middlePairIndexes);
        config.setLibero1Id(StrUtil.blankToDefault(StrUtil.trim(libero1Id), ""));
        config.setLibero2Id(StrUtil.blankToDefault(StrUtil.trim(libero2Id), ""));
        return config;
    }

    private String shiftServeSide(String serveSide, int shiftCount) {
        String current = normalizeServeSide(serveSide);
        if (shiftCount % 2 == 0) {
            return current;
        }
        return "left".equals(current) ? "right" : "left";
    }

    private static class TeamMemberScope {

        private final Set<String> memberIds = new HashSet<>();
    }
    /** 组别名（记录页返回赛程页时用于定位组别）；组别不存在时返回 null。 */
    /**
     * 每参赛方人数（羽毛球四半区沙盘用）：团体赛子项取该项目出场人数
     * （team_match_item 选定成员数），其余取组别 entry_player_count（个人赛双打）。
     * division 由调用方一次性加载传入（与组别名装配共用同一次查询）。
     */
    private Integer resolvePlayerCountPerParticipant(MatchRecord match,
            com.scoring.backend.domain.entity.TournamentDivision division) {
        if (Integer.valueOf(com.scoring.backend.domain.MatchStages.STAGE_TEAM_CHILD).equals(match.getStageType())) {
            TeamMatchItem item = teamMatchItemMapper.selectOne(
                    new QueryWrapper<TeamMatchItem>()
                            .eq("child_match_id", match.getId())
                            .orderByDesc("id")
                            .last("LIMIT 1"));
            if (item != null) {
                // 布阵校验保证左右人数一致；仍做左右互备，畸形数据（一侧 JSON 空）时取另一侧
                int count = countMemberIds(item.getLeftMemberIdsJson());
                if (count <= 0) {
                    count = countMemberIds(item.getRightMemberIdsJson());
                }
                if (count > 0) {
                    return count;
                }
            }
            return 1;
        }
        Integer count = division == null ? null : division.getEntryPlayerCount();
        return count != null && count == 2 ? 2 : 1;
    }

    private int countMemberIds(String memberIdsJson) {
        if (StrUtil.isBlank(memberIdsJson)) {
            return 0;
        }
        try {
            return JSONUtil.parseArray(memberIdsJson).size();
        } catch (Exception ignored) {
            return 0;
        }
    }

    private com.scoring.backend.domain.entity.TournamentDivision loadDivision(String divisionId) {
        if (StrUtil.isBlank(divisionId)) {
            return null;
        }
        return tournamentDivisionMapper.selectById(divisionId);
    }
}
