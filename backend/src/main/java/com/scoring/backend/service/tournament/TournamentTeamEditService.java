package com.scoring.backend.service.tournament;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.scoring.backend.domain.dto.UpdateTournamentTeamReq;
import com.scoring.backend.domain.entity.MatchEvent;
import com.scoring.backend.domain.entity.MatchLineupConfig;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.TeamMatchItem;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentTeamMember;
import com.scoring.backend.mapper.MatchEventMapper;
import com.scoring.backend.mapper.MatchLineupConfigMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TeamMatchItemMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentTeamMemberMapper;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.mapper.MatchRecordMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 创建者或赛务管理员（ADMIN 认证）编辑队伍：修改队名、追加队员、修改已有队员姓名/号码/队长身份、删除队员。
 * 开赛/完赛后仍可修改（归档后拒绝）：签位、晋级链与战报均按 playerId/memberId 外键联查，
 * 名字与名单实时读取，不构成结构风险。
 * 有意不支持增删队伍（需求约定收窄）。
 * 校验采用「原子合并」模型：先在内存合并出删除/更新/新增后的最终名单，再对最终态统一校验
 * （排球号码全队唯一、全队恰 1 名队长），因此删除现任队长的同时补设新队长、互换号码等
 * 组合操作可在同一请求内完成。
 * 删除守卫：被删队员若出现在该赛事任何比赛数据（排球阵容快照、团体赛子场名单、记分事件快照）中，
 * 一律拒绝删除（宁拦勿漏）。
 */
@Service
public class TournamentTeamEditService {

    private static final int SPORT_VOLLEYBALL = 1;
    private static final int PARTICIPANT_TEAM = 1;
    /** player.name / tournament_team_member.name 列宽 VARCHAR(64)，超长会以数据库截断异常炸成 500，须在校验层拦下 */
    private static final int MAX_NAME_LENGTH = 64;

    private final TournamentMapper tournamentMapper;
    private final PlayerMapper playerMapper;
    private final TournamentTeamMemberMapper tournamentTeamMemberMapper;
    private final MatchRecordMapper matchRecordMapper;
    private final TeamMatchItemMapper teamMatchItemMapper;
    private final MatchLineupConfigMapper matchLineupConfigMapper;
    private final MatchEventMapper matchEventMapper;
    private final TournamentAccessGuard accessGuard;

    public TournamentTeamEditService(TournamentMapper tournamentMapper,
                                     PlayerMapper playerMapper,
                                     TournamentTeamMemberMapper tournamentTeamMemberMapper,
                                     MatchRecordMapper matchRecordMapper,
                                     TeamMatchItemMapper teamMatchItemMapper,
                                     MatchLineupConfigMapper matchLineupConfigMapper,
                                     MatchEventMapper matchEventMapper,
                                     TournamentAccessGuard accessGuard) {
        this.tournamentMapper = tournamentMapper;
        this.playerMapper = playerMapper;
        this.tournamentTeamMemberMapper = tournamentTeamMemberMapper;
        this.matchRecordMapper = matchRecordMapper;
        this.teamMatchItemMapper = teamMatchItemMapper;
        this.matchLineupConfigMapper = matchLineupConfigMapper;
        this.matchEventMapper = matchEventMapper;
        this.accessGuard = accessGuard;
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateTeam(String userId, String tournamentId, String participantId, UpdateTournamentTeamReq req) {
        Tournament tournament = tournamentMapper.selectByIdForUpdate(tournamentId);
        if (tournament == null) {
            throw new IllegalArgumentException("赛事不存在: " + tournamentId);
        }
        accessGuard.requireCreatorOrAdmin(userId, tournament);
        boolean teamParticipant = isTeamParticipant(tournament);
        if (!teamParticipant) {
            // 个人赛无队伍成员结构，仅允许修改选手姓名。
            // 开赛后仍可改名——签位/晋级链/战报按 playerId 外键联查、名字实时读取，无结构风险；
            // 种子不支持后改——赛程与签表在创建时已按 seedRank 物化，后改只造成展示与实际不符。
            boolean nameOnly = req != null
                    && req.getName() != null
                    && isEmpty(req.getAddMembers())
                    && isEmpty(req.getUpdateMembers())
                    && isEmpty(req.getRemoveMemberIds());
            if (!nameOnly) {
                throw new IllegalArgumentException("个人赛仅支持修改选手姓名");
            }
        }

        Player participant = playerMapper.selectOne(new QueryWrapper<Player>()
                .eq("id", participantId)
                .eq("tournament_id", tournamentId));
        if (participant == null) {
            throw new IllegalArgumentException(teamParticipant ? "队伍不存在" : "选手不存在");
        }

        boolean volleyball = Integer.valueOf(SPORT_VOLLEYBALL).equals(tournament.getSportType());
        boolean renamed = applyRename(tournamentId, participant, req == null ? null : req.getName(),
                teamParticipant ? "队名" : "选手姓名");
        boolean memberChanged = applyMemberChanges(tournamentId, participant, volleyball,
                req == null ? null : req.getRemoveMemberIds(),
                req == null ? null : req.getUpdateMembers(),
                req == null ? null : req.getAddMembers());
        if (!renamed && !memberChanged) {
            throw new IllegalArgumentException("没有需要保存的修改");
        }
    }

    /**
     * 与 TournamentServiceImpl.safeParticipantType 同语义：participantType 显式有值时以其为准
     * （0=个人赛、1=团体赛）；仅当 participantType 为 null（存量无值数据）时才按
     * 「排球默认团体赛，其余按成员数据兜底」。
     * 个人双打（participantType=0 但搭档名单存在 tournament_team_member）必须走个人赛分支：
     * 双打比赛按 participant id 引用选手，若误判为团体赛会放开成员增删，破坏搭档结构。
     */
    private boolean isTeamParticipant(Tournament tournament) {
        Integer participantType = tournament.getParticipantType();
        if (Integer.valueOf(PARTICIPANT_TEAM).equals(participantType)) {
            return true;
        }
        if (participantType != null) {
            // 显式 0=个人赛：即使残留成员数据（如双打搭档名单）也不走团体分支
            return false;
        }
        // participantType 为 null 的存量数据：排球默认团体赛，其余按成员数据兜底
        if (Integer.valueOf(SPORT_VOLLEYBALL).equals(tournament.getSportType())) {
            return true;
        }
        return tournamentTeamMemberMapper.selectCount(new QueryWrapper<TournamentTeamMember>()
                .eq("tournament_id", tournament.getId())) > 0;
    }

    /** 是否有任何开赛痕迹（已有记分/小局/退赛/执裁锁/完赛）。 */
    public boolean hasStartedAnyMatch(String tournamentId) {
        return matchRecordMapper.selectCount(new QueryWrapper<MatchRecord>()
                .eq("tournament_id", tournamentId)
                .and(w -> w.isNotNull("score_display")
                        .or().isNotNull("game_scores")
                        .or().isNotNull("left_game_wins")
                        .or().isNotNull("right_game_wins")
                        .or().isNotNull("retired_side")
                        .or().isNotNull("lock_token"))) > 0;
    }

    private boolean applyRename(String tournamentId, Player participant, String rawName, String nameLabel) {
        if (rawName == null) {
            return false;
        }
        String name = StrUtil.trim(rawName);
        if (StrUtil.isBlank(name)) {
            throw new IllegalArgumentException(nameLabel + "不能为空");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException(nameLabel + "不能超过" + MAX_NAME_LENGTH + "个字符");
        }
        if (StrUtil.equals(name, participant.getName())) {
            return false;
        }
        Player update = new Player();
        update.setId(participant.getId());
        update.setName(name);
        playerMapper.updateById(update);
        return true;
    }

    /**
     * 队员结构变更（删除/更新/新增）的原子合并入口：
     * 先在内存合并出最终名单并对最终态校验，全部通过后统一持久化。
     * 返回是否存在实际变更（供「没有需要保存的修改」判定）。
     */
    private boolean applyMemberChanges(String tournamentId, Player participant, boolean volleyball,
                                       List<String> rawRemoveIds,
                                       List<UpdateTournamentTeamReq.MemberUpdateEntry> rawUpdates,
                                       List<UpdateTournamentTeamReq.TeamMemberEntry> rawMembers) {
        List<String> removeIds = normalizeRemoveMemberIds(rawRemoveIds);
        List<UpdateTournamentTeamReq.MemberUpdateEntry> updates = normalizeMemberUpdates(rawUpdates);
        List<UpdateTournamentTeamReq.TeamMemberEntry> adds = normalizeMembers(rawMembers, volleyball);
        if (removeIds.isEmpty() && updates.isEmpty() && adds.isEmpty()) {
            return false;
        }

        // 同一队员不能既删除又修改
        if (!removeIds.isEmpty() && !updates.isEmpty()) {
            Set<String> removeSet = new HashSet<>(removeIds);
            for (UpdateTournamentTeamReq.MemberUpdateEntry update : updates) {
                if (removeSet.contains(update.getMemberId())) {
                    throw new IllegalArgumentException("同一队员不能同时删除和修改");
                }
            }
        }

        List<TournamentTeamMember> existing = tournamentTeamMemberMapper.selectList(
                new QueryWrapper<TournamentTeamMember>()
                        .eq("participant_id", participant.getId())
                        .eq("tournament_id", tournamentId)
                        .orderByAsc("display_order", "id"));
        Map<String, TournamentTeamMember> originalById = new LinkedHashMap<>();
        for (TournamentTeamMember member : existing) {
            originalById.put(member.getId(), member);
        }

        // 删除项必须存在
        for (String removeId : removeIds) {
            if (!originalById.containsKey(removeId)) {
                throw new IllegalArgumentException("队员不存在或已被删除");
            }
        }
        // 删除守卫：已入比赛记录的队员不可删除
        if (!removeIds.isEmpty()) {
            guardRemovalsNotInMatchRecords(tournamentId, removeIds);
        }

        // ---- 内存合并：删除 → 更新 → 新增，得到最终名单 ----
        Set<String> removeSet = new HashSet<>(removeIds);
        List<TournamentTeamMember> survivors = new ArrayList<>();
        for (TournamentTeamMember member : existing) {
            if (!removeSet.contains(member.getId())) {
                survivors.add(copyMember(member));
            }
        }
        Map<String, TournamentTeamMember> survivorById = new LinkedHashMap<>();
        for (TournamentTeamMember member : survivors) {
            survivorById.put(member.getId(), member);
        }

        long captainTrueUpdates = updates.stream()
                .filter(update -> Boolean.TRUE.equals(update.getCaptain()))
                .count();
        if (captainTrueUpdates > 1) {
            throw new IllegalArgumentException(participant.getName() + " 同一请求只能将一名队员设为队长");
        }
        String newCaptainId = null;
        for (UpdateTournamentTeamReq.MemberUpdateEntry update : updates) {
            TournamentTeamMember member = survivorById.get(update.getMemberId());
            if (member == null) {
                throw new IllegalArgumentException("队员不存在或已被删除");
            }
            String name = update.getName() == null ? null : StrUtil.trim(update.getName());
            if (name != null && StrUtil.isBlank(name)) {
                throw new IllegalArgumentException("队员姓名不能为空");
            }
            if (name != null && name.length() > MAX_NAME_LENGTH) {
                throw new IllegalArgumentException("队员姓名不能超过" + MAX_NAME_LENGTH + "个字符");
            }
            if (volleyball && update.getJerseyNumber() != null && update.getJerseyNumber() <= 0) {
                throw new IllegalArgumentException(participant.getName() + " 球衣号码必须为正整数");
            }
            if (name != null) {
                member.setName(name);
            }
            if (volleyball && update.getJerseyNumber() != null) {
                member.setJerseyNumber(update.getJerseyNumber());
            }
            if (update.getCaptain() != null) {
                member.setCaptain(update.getCaptain());
            }
            if (Boolean.TRUE.equals(update.getCaptain())) {
                newCaptainId = update.getMemberId();
            }
        }
        // 换队长语义：同请求将某队员设为队长时，其余队员（含现任队长）自动撤销
        if (newCaptainId != null) {
            for (TournamentTeamMember member : survivors) {
                if (!StrUtil.equals(member.getId(), newCaptainId)) {
                    member.setCaptain(false);
                }
            }
        }

        List<TournamentTeamMember> addedEntities = new ArrayList<>();
        // 以现有名单的 max(display_order)（null 视为 0）为基线递增：
        // 用 existing.size() 会在删过人的名单上出现编号复用/跳跃
        int displayOrder = existing.stream()
                .map(TournamentTeamMember::getDisplayOrder)
                .filter(Objects::nonNull)
                .mapToInt(Integer::intValue)
                .max()
                .orElse(0);
        for (UpdateTournamentTeamReq.TeamMemberEntry member : adds) {
            if (volleyball) {
                Integer jerseyNumber = member.getJerseyNumber();
                if (jerseyNumber == null || jerseyNumber <= 0) {
                    throw new IllegalArgumentException(participant.getName() + " 新队员需要有效球衣号码");
                }
            }
            TournamentTeamMember entity = new TournamentTeamMember();
            entity.setTournamentId(tournamentId);
            entity.setParticipantId(participant.getId());
            entity.setName(member.getName());
            entity.setJerseyNumber(volleyball ? member.getJerseyNumber() : null);
            entity.setLibero(volleyball && Boolean.TRUE.equals(member.getLibero()));
            entity.setCaptain(Boolean.TRUE.equals(member.getCaptain()));
            entity.setDisplayOrder(++displayOrder);
            addedEntities.add(entity);
        }

        // ---- 最终态校验 ----
        List<TournamentTeamMember> finalMembers = new ArrayList<>(survivors);
        finalMembers.addAll(addedEntities);
        // 全队至少保留一人：原名单非空却删光时拒绝（本就是空名单的队加人不在此限）。
        // 必须在「恰 1 名队长」校验之前，否则删光全队会落到队长的报因上，误导调用方。
        if (!existing.isEmpty() && finalMembers.isEmpty()) {
            throw new IllegalArgumentException("队伍至少保留1名队员");
        }
        if (volleyball) {
            Set<Integer> seenNumbers = new HashSet<>();
            for (TournamentTeamMember member : finalMembers) {
                if (member.getJerseyNumber() != null && !seenNumbers.add(member.getJerseyNumber())) {
                    throw new IllegalArgumentException(participant.getName() + " 球衣号码 "
                            + member.getJerseyNumber() + " 已被使用");
                }
            }
        }
        long captainCount = finalMembers.stream()
                .filter(member -> Boolean.TRUE.equals(member.getCaptain()))
                .count();
        if (captainCount != 1) {
            throw new IllegalArgumentException(participant.getName() + " 全队必须有且仅有1名队长");
        }

        // ---- 持久化：删除 → 更新 → 新增 ----
        boolean changed = false;
        for (String removeId : removeIds) {
            tournamentTeamMemberMapper.deleteById(removeId);
            changed = true;
        }
        for (TournamentTeamMember survivor : survivors) {
            TournamentTeamMember original = originalById.get(survivor.getId());
            TournamentTeamMember updateEntity = new TournamentTeamMember();
            boolean dirty = false;
            if (!StrUtil.equals(survivor.getName(), original.getName())) {
                updateEntity.setName(survivor.getName());
                dirty = true;
            }
            if (!Objects.equals(survivor.getJerseyNumber(), original.getJerseyNumber())) {
                updateEntity.setJerseyNumber(survivor.getJerseyNumber());
                dirty = true;
            }
            if (!Objects.equals(survivor.getCaptain(), original.getCaptain())) {
                updateEntity.setCaptain(survivor.getCaptain());
                dirty = true;
            }
            if (dirty) {
                updateEntity.setId(survivor.getId());
                tournamentTeamMemberMapper.updateById(updateEntity);
                changed = true;
            }
        }
        for (TournamentTeamMember entity : addedEntities) {
            tournamentTeamMemberMapper.insert(entity);
            changed = true;
        }
        return changed;
    }

    /**
     * 删除守卫（保守口径）：被删队员出现在该赛事任何比赛数据中即拒绝删除。覆盖三类引用点：
     * 1. team_match_item.left/right_member_ids_json：羽毛球团体赛子场双方成员名单（自带 tournament_id）；
     * 2. match_lineup_config.left/right_court_json 与 left/right_libero1/2_id：排球各局阵容快照（经 match_record 关联赛事）；
     * 3. match_event.payload_json：roster_snapshot/lineup_snapshot 等记分事件快照（经 match_record 关联赛事），
     *    事件载荷结构多样，直接按原文包含 memberId 判断（宁拦勿漏）。
     * 快照语义：守卫读取的是当前快照；tournament 行锁只串行化队伍编辑，不阻塞并发比赛写入，
     * 极端并发下存在理论窗口（已知接受的风险）。
     */
    private void guardRemovalsNotInMatchRecords(String tournamentId, List<String> removeIds) {
        List<TeamMatchItem> items = teamMatchItemMapper.selectList(new QueryWrapper<TeamMatchItem>()
                .eq("tournament_id", tournamentId));
        for (TeamMatchItem item : items) {
            for (String memberId : removeIds) {
                if (jsonArrayContainsId(item.getLeftMemberIdsJson(), memberId)
                        || jsonArrayContainsId(item.getRightMemberIdsJson(), memberId)) {
                    throw new IllegalArgumentException("该队员已出现在比赛记录（阵容/团体子场）中，不可删除");
                }
            }
        }

        List<MatchRecord> matches = matchRecordMapper.selectList(new QueryWrapper<MatchRecord>()
                .eq("tournament_id", tournamentId)
                .select("id"));
        if (matches.isEmpty()) {
            return;
        }
        List<String> matchIds = matches.stream().map(MatchRecord::getId).toList();

        List<MatchLineupConfig> lineups = matchLineupConfigMapper.selectList(new QueryWrapper<MatchLineupConfig>()
                .in("match_id", matchIds));
        for (MatchLineupConfig lineup : lineups) {
            for (String memberId : removeIds) {
                if (jsonArrayContainsId(lineup.getLeftCourtJson(), memberId)
                        || jsonArrayContainsId(lineup.getRightCourtJson(), memberId)
                        || StrUtil.equals(memberId, lineup.getLeftLibero1Id())
                        || StrUtil.equals(memberId, lineup.getLeftLibero2Id())
                        || StrUtil.equals(memberId, lineup.getRightLibero1Id())
                        || StrUtil.equals(memberId, lineup.getRightLibero2Id())) {
                    throw new IllegalArgumentException("该队员已出现在比赛记录（阵容/团体子场）中，不可删除");
                }
            }
        }

        // LIKE 前置过滤：仅加载 payload_json 包含任一待删 memberId 的事件行，
        // 与原「Java 端 payload.contains(memberId) 即拦」语义等价（原文包含即拦），
        // 避免 payload_json 大字段整表加载进内存。memberId 为系统生成的无通配符 ID，可直接 LIKE。
        List<MatchEvent> events = matchEventMapper.selectList(new QueryWrapper<MatchEvent>()
                .in("match_id", matchIds)
                .and(w -> {
                    for (String memberId : removeIds) {
                        w.or().like("payload_json", memberId);
                    }
                }));
        for (MatchEvent event : events) {
            throw new IllegalArgumentException("该队员已出现在比赛记录（阵容/团体子场）中，不可删除");
        }
    }

    /** 判断 ID JSON 数组（如 ["id1","id2"]）是否包含指定 id；解析失败按包含处理（保守）。 */
    private boolean jsonArrayContainsId(String json, String memberId) {
        if (StrUtil.isBlank(json) || StrUtil.isBlank(memberId) || !json.contains(memberId)) {
            return false;
        }
        try {
            JSONArray array = JSONUtil.parseArray(json);
            for (Object item : array) {
                if (StrUtil.equals(memberId, StrUtil.trimToEmpty(String.valueOf(item)))) {
                    return true;
                }
            }
            return false;
        } catch (Exception ex) {
            return true;
        }
    }

    private TournamentTeamMember copyMember(TournamentTeamMember source) {
        TournamentTeamMember copy = new TournamentTeamMember();
        copy.setId(source.getId());
        copy.setTournamentId(source.getTournamentId());
        copy.setParticipantId(source.getParticipantId());
        copy.setName(source.getName());
        copy.setJerseyNumber(source.getJerseyNumber());
        copy.setLibero(source.getLibero());
        copy.setCaptain(source.getCaptain());
        copy.setDisplayOrder(source.getDisplayOrder());
        return copy;
    }

    private boolean isEmpty(List<?> list) {
        return list == null || list.isEmpty();
    }

    private List<String> normalizeRemoveMemberIds(List<String> rawIds) {
        if (rawIds == null) {
            return List.of();
        }
        Map<String, String> deduped = new LinkedHashMap<>();
        for (String rawId : rawIds) {
            if (StrUtil.isBlank(rawId)) {
                throw new IllegalArgumentException("队员删除项缺少队员标识");
            }
            String memberId = rawId.trim();
            deduped.putIfAbsent(memberId, memberId);
        }
        return List.copyOf(deduped.keySet());
    }

    private List<UpdateTournamentTeamReq.MemberUpdateEntry> normalizeMemberUpdates(
            List<UpdateTournamentTeamReq.MemberUpdateEntry> rawUpdates) {
        if (rawUpdates == null) {
            return List.of();
        }
        Map<String, UpdateTournamentTeamReq.MemberUpdateEntry> byMemberId = new LinkedHashMap<>();
        for (UpdateTournamentTeamReq.MemberUpdateEntry update : rawUpdates) {
            if (update == null || StrUtil.isBlank(update.getMemberId())) {
                throw new IllegalArgumentException("队员修改项缺少队员标识");
            }
            String memberId = update.getMemberId().trim();
            if (byMemberId.putIfAbsent(memberId, update) != null) {
                throw new IllegalArgumentException("同一队员的修改项重复");
            }
            update.setMemberId(memberId);
        }
        return List.copyOf(byMemberId.values());
    }

    private List<UpdateTournamentTeamReq.TeamMemberEntry> normalizeMembers(
            List<UpdateTournamentTeamReq.TeamMemberEntry> rawMembers, boolean volleyball) {
        if (rawMembers == null) {
            return List.of();
        }
        return rawMembers.stream()
                .filter(member -> member != null && StrUtil.isNotBlank(member.getName()))
                .map(member -> {
                    String name = member.getName().trim();
                    if (name.length() > MAX_NAME_LENGTH) {
                        throw new IllegalArgumentException("队员姓名不能超过" + MAX_NAME_LENGTH + "个字符");
                    }
                    UpdateTournamentTeamReq.TeamMemberEntry clean = new UpdateTournamentTeamReq.TeamMemberEntry();
                    clean.setName(name);
                    clean.setJerseyNumber(volleyball ? member.getJerseyNumber() : null);
                    clean.setLibero(volleyball && Boolean.TRUE.equals(member.getLibero()));
                    clean.setCaptain(Boolean.TRUE.equals(member.getCaptain()));
                    return clean;
                })
                .toList();
    }
}
