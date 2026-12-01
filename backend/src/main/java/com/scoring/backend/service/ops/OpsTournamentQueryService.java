package com.scoring.backend.service.ops;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.domain.entity.TournamentImportDraft;
import com.scoring.backend.domain.entity.TournamentRefereeGrant;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.domain.vo.OpsDivisionSummaryVO;
import com.scoring.backend.domain.vo.OpsPageVO;
import com.scoring.backend.domain.vo.OpsTournamentDetailVO;
import com.scoring.backend.domain.vo.OpsTournamentListItemVO;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentRefereeGrantMapper;
import com.scoring.backend.mapper.UserMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 运维后台赛事查询与归档（契约 B-Tournaments 只读部分 + archive 开关）。
 * <p>列表计数用 GROUP BY 批量取避免 N+1；favoriteCount 直接读 tournament.favorite_count 列
 * （收藏动作时已同步维护）；keyword 命中创建者昵称时先查用户表再 in(creator_user_id)。
 * 归档不受 status=2 限制，直接定向 UPDATE，只动 archived 位。</p>
 */
@Service
public class OpsTournamentQueryService {

    private final TournamentMapper tournamentMapper;
    private final TournamentDivisionMapper divisionMapper;
    private final PlayerMapper playerMapper;
    private final MatchRecordMapper matchRecordMapper;
    private final TournamentRefereeGrantMapper refereeGrantMapper;
    private final TournamentImportDraftMapper draftMapper;
    private final UserMapper userMapper;
    private final OpsAuditService auditService;

    public OpsTournamentQueryService(TournamentMapper tournamentMapper,
                                     TournamentDivisionMapper divisionMapper,
                                     PlayerMapper playerMapper,
                                     MatchRecordMapper matchRecordMapper,
                                     TournamentRefereeGrantMapper refereeGrantMapper,
                                     TournamentImportDraftMapper draftMapper,
                                     UserMapper userMapper,
                                     OpsAuditService auditService) {
        this.tournamentMapper = tournamentMapper;
        this.divisionMapper = divisionMapper;
        this.playerMapper = playerMapper;
        this.matchRecordMapper = matchRecordMapper;
        this.refereeGrantMapper = refereeGrantMapper;
        this.draftMapper = draftMapper;
        this.userMapper = userMapper;
        this.auditService = auditService;
    }

    /** GET /tournaments：keyword 模糊匹配 name/location/id/创建者昵称；status/archived/creatorId 精确过滤 */
    public OpsPageVO<OpsTournamentListItemVO> listTournaments(String keyword, Integer status, String archived,
                                                              String creatorId, Integer page, Integer size) {
        LambdaQueryWrapper<Tournament> wrapper = new LambdaQueryWrapper<>();
        String kw = StrUtil.trimToNull(keyword);
        if (kw != null) {
            List<String> nicknameCreatorIds = userMapper.selectList(new LambdaQueryWrapper<User>()
                            .select(User::getId).like(User::getNickname, kw))
                    .stream().map(User::getId).toList();
            if (nicknameCreatorIds.isEmpty()) {
                // 昵称无命中：只用 name/location/id 三个维度，命中不了自然空页
                wrapper.and(w -> w.like(Tournament::getName, kw)
                        .or().like(Tournament::getLocation, kw)
                        .or().eq(Tournament::getId, kw));
            } else {
                wrapper.and(w -> w.like(Tournament::getName, kw)
                        .or().like(Tournament::getLocation, kw)
                        .or().eq(Tournament::getId, kw)
                        .or().in(Tournament::getCreatorUserId, nicknameCreatorIds));
            }
        }
        if (status != null) {
            wrapper.eq(Tournament::getStatus, status);
        }
        Boolean archivedFilter = parseArchived(archived);
        if (archivedFilter != null) {
            wrapper.eq(Tournament::getArchived, archivedFilter);
        }
        String creator = StrUtil.trimToNull(creatorId);
        if (creator != null) {
            wrapper.eq(Tournament::getCreatorUserId, creator);
        }
        OpsPageVO<Tournament> result = OpsImportQueryService.pageOf(tournamentMapper, wrapper,
                w -> w.orderByDesc(Tournament::getCreateTime).orderByDesc(Tournament::getId), page, size);
        List<String> pageIds = pageIdsOf(result.getItems());
        Map<String, Long> divisionCounts = groupCount(divisionMapper, pageIds);
        Map<String, Long> playerCounts = groupCount(playerMapper, pageIds);
        Map<String, Long> matchCounts = groupCount(matchRecordMapper, pageIds);
        Map<String, String> nicknames = nicknameMap(creatorIdsOf(result.getItems()));
        List<OpsTournamentListItemVO> items = new ArrayList<>(result.getItems().size());
        for (Tournament tournament : result.getItems()) {
            OpsTournamentListItemVO vo = new OpsTournamentListItemVO();
            fillListItem(vo, tournament,
                    divisionCounts.getOrDefault(tournament.getId(), 0L),
                    playerCounts.getOrDefault(tournament.getId(), 0L),
                    matchCounts.getOrDefault(tournament.getId(), 0L),
                    nicknames.get(tournament.getCreatorUserId()));
            items.add(vo);
        }
        return OpsPageVO.of(result.getTotal(), result.getPage(), result.getSize(), items);
    }

    /** GET /tournaments/{id}：列表项字段 + 锁/授权/草稿计数 + 组别摘要（playerCount/matchCount） */
    public OpsTournamentDetailVO detail(String tournamentId) {
        Tournament tournament = StrUtil.isBlank(tournamentId) ? null : tournamentMapper.selectById(tournamentId);
        if (tournament == null) {
            throw new IllegalArgumentException("赛事不存在");
        }
        OpsTournamentDetailVO vo = new OpsTournamentDetailVO();
        fillListItem(vo, tournament,
                divisionMapper.selectCount(new LambdaQueryWrapper<TournamentDivision>()
                        .eq(TournamentDivision::getTournamentId, tournamentId)),
                playerMapper.selectCount(new LambdaQueryWrapper<Player>()
                        .eq(Player::getTournamentId, tournamentId)),
                matchRecordMapper.selectCount(new LambdaQueryWrapper<MatchRecord>()
                        .eq(MatchRecord::getTournamentId, tournamentId)),
                nicknameMap(List.of(tournament.getCreatorUserId())).get(tournament.getCreatorUserId()));
        vo.setLockedMatchCount(countLockedMatches(tournamentId));
        vo.setRefereeGrantCount(refereeGrantMapper.selectCount(new LambdaQueryWrapper<TournamentRefereeGrant>()
                .eq(TournamentRefereeGrant::getTournamentId, tournamentId)));
        vo.setImportDraftCount(draftMapper.selectCount(new LambdaQueryWrapper<TournamentImportDraft>()
                .eq(TournamentImportDraft::getSubmittedTournamentId, tournamentId)));
        List<TournamentDivision> divisions = divisionMapper.selectList(new LambdaQueryWrapper<TournamentDivision>()
                .eq(TournamentDivision::getTournamentId, tournamentId)
                .orderByAsc(TournamentDivision::getSortOrder)
                .orderByAsc(TournamentDivision::getId));
        List<OpsDivisionSummaryVO> divisionVOs = new ArrayList<>(divisions.size());
        for (TournamentDivision division : divisions) {
            OpsDivisionSummaryVO item = new OpsDivisionSummaryVO();
            item.setId(division.getId());
            item.setName(division.getName());
            item.setSortOrder(division.getSortOrder());
            item.setStatus(division.getStatus());
            item.setPlayerCount(playerMapper.selectCount(new LambdaQueryWrapper<Player>()
                    .eq(Player::getDivisionId, division.getId())));
            item.setMatchCount(matchRecordMapper.selectCount(new LambdaQueryWrapper<MatchRecord>()
                    .eq(MatchRecord::getDivisionId, division.getId())));
            divisionVOs.add(item);
        }
        vo.setDivisions(divisionVOs);
        return vo;
    }

    /** PUT /tournaments/{id}/archive：定向只改 archived 位；审计 tournament.archive / tournament.unarchive */
    @Transactional
    public Map<String, Object> setArchived(String tournamentId, boolean archived) {
        Tournament tournament = StrUtil.isBlank(tournamentId) ? null : tournamentMapper.selectById(tournamentId);
        if (tournament == null) {
            throw new IllegalArgumentException("赛事不存在");
        }
        boolean before = Boolean.TRUE.equals(tournament.getArchived());
        if (before != archived) {
            tournamentMapper.update(null, new LambdaUpdateWrapper<Tournament>()
                    .eq(Tournament::getId, tournamentId)
                    .set(Tournament::getArchived, archived));
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("before", before);
        summary.put("after", archived);
        auditService.record(archived ? "tournament.archive" : "tournament.unarchive",
                "TOURNAMENT", tournamentId, summary);
        return Map.of("archived", archived);
    }

    /** 持锁判定口径：locked_by_user_id 非空且 lock_expire_time > now（删除服务同用此口径） */
    static long countLockedMatches(MatchRecordMapper matchRecordMapper, String tournamentId) {
        return matchRecordMapper.selectCount(new LambdaQueryWrapper<MatchRecord>()
                .eq(MatchRecord::getTournamentId, tournamentId)
                .isNotNull(MatchRecord::getLockedByUserId)
                .gt(MatchRecord::getLockExpireTime, LocalDateTime.now()));
    }

    private long countLockedMatches(String tournamentId) {
        return countLockedMatches(matchRecordMapper, tournamentId);
    }

    private static void fillListItem(OpsTournamentListItemVO vo, Tournament tournament,
                                     long divisionCount, long playerCount, long matchCount, String creatorNickname) {
        vo.setId(tournament.getId());
        vo.setName(tournament.getName());
        vo.setLocation(tournament.getLocation());
        vo.setStatus(tournament.getStatus());
        vo.setArchived(tournament.getArchived());
        vo.setSportType(tournament.getSportType());
        vo.setTournamentType(tournament.getTournamentType());
        vo.setParticipantType(tournament.getParticipantType());
        vo.setCreatorUserId(tournament.getCreatorUserId());
        vo.setCreatorNickname(creatorNickname);
        vo.setDivisionCount(divisionCount);
        vo.setPlayerCount(playerCount);
        vo.setMatchCount(matchCount);
        vo.setFavoriteCount(tournament.getFavoriteCount() == null ? 0L : tournament.getFavoriteCount());
        vo.setCreateTime(OpsImportQueryService.format(tournament.getCreateTime()));
        vo.setUpdateTime(OpsImportQueryService.format(tournament.getUpdateTime()));
    }

    private static List<String> pageIdsOf(List<Tournament> tournaments) {
        return tournaments.stream().map(Tournament::getId).toList();
    }

    /** 一次 GROUP BY 拿全页计数（division/player/match_record 都有 tournament_id 列）；count 不带 ORDER BY */
    private static <T> Map<String, Long> groupCount(com.baomidou.mybatisplus.core.mapper.BaseMapper<T> mapper,
                                                    List<String> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        QueryWrapper<T> wrapper = new QueryWrapper<T>()
                .select("tournament_id", "count(*) AS cnt")
                .in("tournament_id", ids)
                .groupBy("tournament_id");
        Map<String, Long> result = new HashMap<>();
        for (Map<String, Object> row : mapper.selectMaps(wrapper)) {
            Object id = row.get("tournament_id");
            Object cnt = row.get("cnt");
            if (id != null) {
                result.put(String.valueOf(id), cnt instanceof Number number ? number.longValue() : 0L);
            }
        }
        return result;
    }

    private Map<String, String> nicknameMap(List<String> userIds) {
        List<String> distinct = userIds.stream().filter(StrUtil::isNotBlank).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<String, String> result = new HashMap<>();
        for (User user : userMapper.selectBatchIds(distinct)) {
            result.put(user.getId(), user.getNickname());
        }
        return result;
    }

    private static List<String> creatorIdsOf(List<Tournament> tournaments) {
        return tournaments.stream().map(Tournament::getCreatorUserId).toList();
    }

    /** true/false 之外的值一律视为不过滤（契约：archived=true/false/空） */
    private static Boolean parseArchived(String archived) {
        if (StrUtil.isBlank(archived)) {
            return null;
        }
        if ("true".equalsIgnoreCase(archived.trim())) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(archived.trim())) {
            return Boolean.FALSE;
        }
        return null;
    }
}
