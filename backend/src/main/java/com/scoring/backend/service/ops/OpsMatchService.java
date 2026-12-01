package com.scoring.backend.service.ops;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.domain.vo.OpsMatchListItemVO;
import com.scoring.backend.domain.vo.OpsPageVO;
import com.scoring.backend.domain.vo.OpsResetResultVO;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import com.scoring.backend.service.match.MatchLockService;
import com.scoring.backend.service.match.MatchSettlementService;
import com.scoring.backend.service.ops.OpsImportQueryService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 运维后台比赛查询 / 重置 / 清锁（契约 B-Matches）。
 *
 * <p>重置完全复用 {@link MatchSettlementService} 的重开级联（restartMatchByOps），
 * 不自研清理；canReset/resetBlockReason 用其只读守卫 opsResetBlockReason，保证与真实重置同一口径。</p>
 */
@Service
public class OpsMatchService {

    /** match_record.match_role：季军赛 */
    private static final int MATCH_ROLE_THIRD_PLACE = 1;
    /** match_record.stage_type：小组 / 淘汰 */
    private static final int STAGE_GROUP = 0;
    private static final int STAGE_KNOCKOUT = 1;

    private final MatchRecordMapper matchRecordMapper;
    private final PlayerMapper playerMapper;
    private final TournamentDivisionMapper divisionMapper;
    private final MatchSettlementService settlementService;
    private final MatchLockService matchLockService;
    private final OpsAuditService auditService;

    public OpsMatchService(MatchRecordMapper matchRecordMapper,
                           PlayerMapper playerMapper,
                           TournamentDivisionMapper divisionMapper,
                           MatchSettlementService settlementService,
                           MatchLockService matchLockService,
                           OpsAuditService auditService) {
        this.matchRecordMapper = matchRecordMapper;
        this.playerMapper = playerMapper;
        this.divisionMapper = divisionMapper;
        this.settlementService = settlementService;
        this.matchLockService = matchLockService;
        this.auditService = auditService;
    }

    /** GET /tournaments/{id}/matches：tournamentId 必填；divisionId/status 精确过滤；id 倒序 */
    public OpsPageVO<OpsMatchListItemVO> listMatches(String tournamentId, String divisionId,
                                                     Integer status, Integer page, Integer size) {
        if (StrUtil.isBlank(tournamentId)) {
            throw new IllegalArgumentException("tournamentId 不能为空");
        }
        LambdaQueryWrapper<MatchRecord> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(MatchRecord::getTournamentId, tournamentId.trim());
        if (StrUtil.isNotBlank(divisionId)) {
            wrapper.eq(MatchRecord::getDivisionId, divisionId.trim());
        }
        if (status != null) {
            wrapper.eq(MatchRecord::getStatus, status);
        }
        OpsPageVO<MatchRecord> result = OpsImportQueryService.pageOf(matchRecordMapper, wrapper,
                w -> w.orderByDesc(MatchRecord::getId), page, size);
        return OpsPageVO.of(result.getTotal(), result.getPage(), result.getSize(),
                toListItems(result.getItems()));
    }

    /** POST /matches/{id}/reset {force?}：复用重开级联；审计 match.reset */
    @Transactional(rollbackFor = Exception.class)
    public OpsResetResultVO reset(String matchId, boolean force) {
        MatchRecord before = requireMatch(matchId);
        settlementService.restartMatchByOps(matchId, force);
        Map<String, Object> summary = new HashMap<>();
        summary.put("matchId", matchId);
        summary.put("tournamentId", before.getTournamentId());
        summary.put("force", force);
        auditService.record("match.reset", "MATCH", matchId, summary);
        // status 从库读回（重置成功恒为 0），避免与级联语义耦合
        MatchRecord after = requireMatch(matchId);
        OpsResetResultVO vo = new OpsResetResultVO();
        vo.setMatchId(matchId);
        vo.setStatus(after.getStatus());
        return vo;
    }

    /** POST /matches/{id}/release-lock：复用 MatchLockService 清锁；审计 match.release_lock */
    @Transactional(rollbackFor = Exception.class)
    public void releaseLock(String matchId) {
        requireMatch(matchId);
        matchLockService.clearMatchLock(matchId);
        Map<String, Object> summary = new HashMap<>();
        summary.put("matchId", matchId);
        auditService.record("match.release_lock", "MATCH", matchId, summary);
    }

    private MatchRecord requireMatch(String matchId) {
        if (StrUtil.isBlank(matchId)) {
            throw new IllegalArgumentException("matchId 不能为空");
        }
        MatchRecord match = matchRecordMapper.selectById(matchId);
        if (match == null) {
            throw new IllegalArgumentException("比赛不存在：" + matchId);
        }
        return match;
    }

    private List<OpsMatchListItemVO> toListItems(List<MatchRecord> rows) {
        Map<String, String> playerNames = playerNames(rows);
        Map<String, TournamentDivision> divisions = divisionsOf(rows);
        List<OpsMatchListItemVO> items = new ArrayList<>(rows.size());
        for (MatchRecord match : rows) {
            items.add(toListItem(match, playerNames, divisions));
        }
        return items;
    }

    private OpsMatchListItemVO toListItem(MatchRecord match,
                                          Map<String, String> playerNames,
                                          Map<String, TournamentDivision> divisions) {
        OpsMatchListItemVO vo = new OpsMatchListItemVO();
        vo.setId(match.getId());
        vo.setDivisionId(match.getDivisionId());
        TournamentDivision division = divisions.get(match.getDivisionId());
        vo.setDivisionName(division == null ? null : division.getName());
        vo.setStageType(match.getStageType());
        vo.setMatchRole(match.getMatchRole());
        vo.setStatus(match.getStatus());
        vo.setRound(buildRoundLabel(match, division));
        vo.setLeftPlayerName(playerNames.get(match.getLeftPlayerId()));
        vo.setRightPlayerName(playerNames.get(match.getRightPlayerId()));
        vo.setWinnerId(match.getWinnerId());
        vo.setScoreDisplay(match.getScoreDisplay());
        vo.setLeftGameWins(match.getLeftGameWins());
        vo.setRightGameWins(match.getRightGameWins());
        vo.setNextMatchId(match.getNextMatchId());
        vo.setLoserNextMatchId(match.getLoserNextMatchId());
        // 过期锁不展示持锁人，避免运维把失效锁误当活跃执裁会话
        vo.setLockedByUserId(matchLockService.isLockActive(match) ? match.getLockedByUserId() : null);
        String blockReason = settlementService.opsResetBlockReason(match);
        vo.setCanReset(blockReason == null);
        vo.setResetBlockReason(blockReason);
        return vo;
    }

    /** 本页比赛的双方姓名（一方为空则 null）；selectBatchIds 一次取齐，避免逐行 N+1 */
    private Map<String, String> playerNames(List<MatchRecord> rows) {
        Set<String> ids = new HashSet<>();
        for (MatchRecord match : rows) {
            addIfNotBlank(ids, match.getLeftPlayerId());
            addIfNotBlank(ids, match.getRightPlayerId());
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<String, String> names = new HashMap<>();
        for (Player player : playerMapper.selectBatchIds(ids)) {
            names.put(player.getId(), player.getName());
        }
        return names;
    }

    /** 本页比赛的组别（divisionName + 淘汰轮次换算用 knockoutRounds），selectBatchIds 一次取齐 */
    private Map<String, TournamentDivision> divisionsOf(List<MatchRecord> rows) {
        Set<String> ids = new HashSet<>();
        for (MatchRecord match : rows) {
            addIfNotBlank(ids, match.getDivisionId());
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<String, TournamentDivision> divisions = new HashMap<>();
        for (TournamentDivision division : divisionMapper.selectBatchIds(ids)) {
            divisions.put(division.getId(), division);
        }
        return divisions;
    }

    private static void addIfNotBlank(Set<String> ids, String id) {
        if (StrUtil.isNotBlank(id)) {
            ids.add(id);
        }
    }

    /**
     * 可读轮次描述：季军赛（match_role=1）→「季军赛」；小组赛按 round_num →「第 N 轮」；
     * 淘汰赛结合组别 knockout_rounds 换算「决赛 / 半决赛 / 1/4 决赛 / 第 N 轮」；
     * 其余（团体子场等）或字段缺失给 null。
     */
    private String buildRoundLabel(MatchRecord match, TournamentDivision division) {
        if (match == null) {
            return null;
        }
        if (match.getMatchRole() != null && match.getMatchRole() == MATCH_ROLE_THIRD_PLACE) {
            return "季军赛";
        }
        Integer roundNum = match.getRoundNum();
        if (roundNum == null) {
            return null;
        }
        if (Integer.valueOf(STAGE_GROUP).equals(match.getStageType())) {
            return "第 " + roundNum + " 轮";
        }
        if (Integer.valueOf(STAGE_KNOCKOUT).equals(match.getStageType())) {
            Integer totalRounds = division == null ? null : division.getKnockoutRounds();
            if (totalRounds != null) {
                int remaining = totalRounds - roundNum;
                if (remaining == 0) {
                    return "决赛";
                }
                if (remaining == 1) {
                    return "半决赛";
                }
                if (remaining == 2) {
                    return "1/4 决赛";
                }
            }
            return "第 " + roundNum + " 轮";
        }
        return null;
    }
}
