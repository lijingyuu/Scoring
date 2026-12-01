package com.scoring.backend.service.ops;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.common.ConflictException;
import com.scoring.backend.config.OpsProperties;
import com.scoring.backend.domain.entity.MatchEvent;
import com.scoring.backend.domain.entity.MatchLineupConfig;
import com.scoring.backend.domain.entity.MatchRecord;
import com.scoring.backend.domain.entity.MatchReportMeta;
import com.scoring.backend.domain.entity.OpsDeleteSnapshot;
import com.scoring.backend.domain.entity.Player;
import com.scoring.backend.domain.entity.TeamMatchItem;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentCustomItem;
import com.scoring.backend.domain.entity.TournamentDivision;
import com.scoring.backend.domain.entity.TournamentFavorite;
import com.scoring.backend.domain.entity.TournamentImportDraft;
import com.scoring.backend.domain.entity.TournamentQualificationOverride;
import com.scoring.backend.domain.entity.TournamentRankingConfig;
import com.scoring.backend.domain.entity.TournamentRefereeConfig;
import com.scoring.backend.domain.entity.TournamentRefereeGrant;
import com.scoring.backend.domain.entity.TournamentRoundRule;
import com.scoring.backend.domain.entity.TournamentTeamMember;
import com.scoring.backend.domain.vo.OpsDeletePreviewVO;
import com.scoring.backend.domain.vo.OpsDeletePreviewVO.TableCount;
import com.scoring.backend.domain.vo.OpsDeleteResultVO;
import com.scoring.backend.domain.vo.OpsPageVO;
import com.scoring.backend.domain.vo.OpsRestoreResultVO;
import com.scoring.backend.domain.vo.OpsTrashItemVO;
import com.scoring.backend.mapper.MatchEventMapper;
import com.scoring.backend.mapper.MatchLineupConfigMapper;
import com.scoring.backend.mapper.MatchRecordMapper;
import com.scoring.backend.mapper.MatchReportMetaMapper;
import com.scoring.backend.mapper.OpsDeleteSnapshotMapper;
import com.scoring.backend.mapper.PlayerMapper;
import com.scoring.backend.mapper.TeamMatchItemMapper;
import com.scoring.backend.mapper.TournamentCustomItemMapper;
import com.scoring.backend.mapper.TournamentDivisionMapper;
import com.scoring.backend.mapper.TournamentFavoriteMapper;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentQualificationOverrideMapper;
import com.scoring.backend.mapper.TournamentRankingConfigMapper;
import com.scoring.backend.mapper.TournamentRefereeConfigMapper;
import com.scoring.backend.mapper.TournamentRefereeGrantMapper;
import com.scoring.backend.mapper.TournamentRoundRuleMapper;
import com.scoring.backend.mapper.TournamentTeamMemberMapper;
import com.scoring.backend.security.OpsContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 运维删除赛事（快照可恢复硬删，契约 B-Tournaments 删除组 + 回收站组）。
 *
 * <p>删除流程（同一事务）：确认名称 → 持锁判定（force 清锁）→ 冻结（archived=1）→
 * 按契约表顺序逐表快照（gzip JSON + SHA-256，写完并回读校验）→ 逐表删除并比对预览行数
 * （不一致抛异常整体回滚，快照文件保留供排查）→ 草稿回填置空 → 写快照索引与审计。</p>
 *
 * <p>恢复：读快照文件，按删除顺序的逆序逐表回插（tournament 最先、叶子工件最后），
 * 任何一表失败整体回滚、快照保持 DELETED；成功后快照置 RESTORED。</p>
 *
 * <p>match_runtime_state 无 Java 实体（V21 建表，业务走 JdbcTemplate），计数/删除/回插
 * 统一用 JdbcTemplate 通用 SQL；其余表用对应 Mapper。</p>
 */
@Service
public class OpsTournamentDeleteService {

    private static final Logger log = LoggerFactory.getLogger(OpsTournamentDeleteService.class);

    private static final DateTimeFormatter SNAPSHOT_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter SNAPSHOT_FILE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** 删除顺序 = 快照顺序 = 恢复逆序（契约「删除赛事：表顺序」；draft 只置空不在此列） */
    private static final List<String> TABLE_ORDER = List.of(
            "match_event", "match_lineup_config", "match_report_meta", "match_runtime_state",
            "team_match_item", "tournament_qualification_override", "tournament_round_rule",
            "tournament_ranking_config", "tournament_custom_item", "tournament_team_member",
            "tournament_referee_grant", "tournament_referee_config", "tournament_favorite",
            "match_record", "player", "tournament_division", "tournament");

    /** 按 match_id IN（本场赛事全部比赛）定位的四张表 */
    private static final List<String> MATCH_KEY_TABLES =
            List.of("match_event", "match_lineup_config", "match_report_meta", "match_runtime_state");

    /** 回插时允许的列名字符集（与迁移文件中全部列名一致） */
    private static final java.util.regex.Pattern IDENTIFIER_PATTERN = java.util.regex.Pattern.compile("^[a-z0-9_]+$");

    private final TournamentMapper tournamentMapper;
    private final TournamentDivisionMapper divisionMapper;
    private final PlayerMapper playerMapper;
    private final MatchRecordMapper matchRecordMapper;
    private final MatchEventMapper matchEventMapper;
    private final MatchLineupConfigMapper matchLineupConfigMapper;
    private final MatchReportMetaMapper matchReportMetaMapper;
    private final TeamMatchItemMapper teamMatchItemMapper;
    private final TournamentQualificationOverrideMapper qualificationOverrideMapper;
    private final TournamentRoundRuleMapper roundRuleMapper;
    private final TournamentRankingConfigMapper rankingConfigMapper;
    private final TournamentCustomItemMapper customItemMapper;
    private final TournamentTeamMemberMapper teamMemberMapper;
    private final TournamentRefereeGrantMapper refereeGrantMapper;
    private final TournamentRefereeConfigMapper refereeConfigMapper;
    private final TournamentFavoriteMapper favoriteMapper;
    private final TournamentImportDraftMapper draftMapper;
    private final OpsDeleteSnapshotMapper snapshotMapper;
    private final JdbcTemplate jdbcTemplate;
    private final OpsAuditService auditService;
    private final ObjectMapper objectMapper;
    private final OpsProperties opsProperties;

    public OpsTournamentDeleteService(TournamentMapper tournamentMapper,
                                      TournamentDivisionMapper divisionMapper,
                                      PlayerMapper playerMapper,
                                      MatchRecordMapper matchRecordMapper,
                                      MatchEventMapper matchEventMapper,
                                      MatchLineupConfigMapper matchLineupConfigMapper,
                                      MatchReportMetaMapper matchReportMetaMapper,
                                      TeamMatchItemMapper teamMatchItemMapper,
                                      TournamentQualificationOverrideMapper qualificationOverrideMapper,
                                      TournamentRoundRuleMapper roundRuleMapper,
                                      TournamentRankingConfigMapper rankingConfigMapper,
                                      TournamentCustomItemMapper customItemMapper,
                                      TournamentTeamMemberMapper teamMemberMapper,
                                      TournamentRefereeGrantMapper refereeGrantMapper,
                                      TournamentRefereeConfigMapper refereeConfigMapper,
                                      TournamentFavoriteMapper favoriteMapper,
                                      TournamentImportDraftMapper draftMapper,
                                      OpsDeleteSnapshotMapper snapshotMapper,
                                      JdbcTemplate jdbcTemplate,
                                      OpsAuditService auditService,
                                      ObjectMapper objectMapper,
                                      OpsProperties opsProperties) {
        this.tournamentMapper = tournamentMapper;
        this.divisionMapper = divisionMapper;
        this.playerMapper = playerMapper;
        this.matchRecordMapper = matchRecordMapper;
        this.matchEventMapper = matchEventMapper;
        this.matchLineupConfigMapper = matchLineupConfigMapper;
        this.matchReportMetaMapper = matchReportMetaMapper;
        this.teamMatchItemMapper = teamMatchItemMapper;
        this.qualificationOverrideMapper = qualificationOverrideMapper;
        this.roundRuleMapper = roundRuleMapper;
        this.rankingConfigMapper = rankingConfigMapper;
        this.customItemMapper = customItemMapper;
        this.teamMemberMapper = teamMemberMapper;
        this.refereeGrantMapper = refereeGrantMapper;
        this.refereeConfigMapper = refereeConfigMapper;
        this.favoriteMapper = favoriteMapper;
        this.draftMapper = draftMapper;
        this.snapshotMapper = snapshotMapper;
        this.jdbcTemplate = jdbcTemplate;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.opsProperties = opsProperties;
    }

    /** GET /tournaments/{id}/delete-preview：tables 按契约表顺序列出（含 0 行表），draft 不出现 */
    public OpsDeletePreviewVO preview(String tournamentId) {
        Tournament tournament = requireTournament(tournamentId);
        List<String> matchIds = matchIdsOf(tournamentId);
        Map<String, Long> counts = countAllTables(tournamentId, matchIds);
        OpsDeletePreviewVO vo = new OpsDeletePreviewVO();
        vo.setTournamentId(tournament.getId());
        vo.setName(tournament.getName());
        vo.setStatus(tournament.getStatus());
        vo.setLockedMatchCount(OpsTournamentQueryService.countLockedMatches(matchRecordMapper, tournamentId));
        vo.setTables(toTableCounts(counts));
        vo.setTotalRows(counts.values().stream().mapToLong(Long::longValue).sum());
        return vo;
    }

    /**
     * POST /tournaments/{id}/delete：快照可恢复硬删。
     * 确认名不匹配 400；持锁未 force 409；逐表删除行数与预览不符 → IllegalStateException 回滚。
     */
    @Transactional(rollbackFor = Exception.class)
    public OpsDeleteResultVO delete(String tournamentId, String confirmName, boolean force) {
        Tournament tournament = requireTournament(tournamentId);
        if (confirmName == null || !confirmName.trim().equals(StrUtil.trimToEmpty(tournament.getName()))) {
            throw new IllegalArgumentException("确认名称与赛事名不一致");
        }
        long locked = OpsTournamentQueryService.countLockedMatches(matchRecordMapper, tournamentId);
        long forceClearedLocks = 0;
        if (locked > 0 && !force) {
            throw new ConflictException("有比赛正在执裁，请先清锁或勾选强制");
        }
        if (locked > 0) {
            forceClearedLocks = matchRecordMapper.update(null, new LambdaUpdateWrapper<MatchRecord>()
                    .eq(MatchRecord::getTournamentId, tournamentId)
                    .isNotNull(MatchRecord::getLockedByUserId)
                    .set(MatchRecord::getLockedByUserId, null)
                    .set(MatchRecord::getLockToken, null)
                    .set(MatchRecord::getLockExpireTime, null));
        }

        // 冻结：archived=1 在快照之前执行，恢复后自然保持 archived=1
        tournamentMapper.update(null, new LambdaUpdateWrapper<Tournament>()
                .eq(Tournament::getId, tournamentId)
                .set(Tournament::getArchived, true));

        List<String> matchIds = matchIdsOf(tournamentId);
        Map<String, Long> counts = countAllTables(tournamentId, matchIds);

        // 快照：写盘 + 回读校验，失败抛异常让事务回滚（此时仅清锁/冻结生效，也会一并回滚）
        SnapshotFile snapshotFile = writeSnapshot(tournament, counts, matchIds);

        List<TableCount> resultTables = new ArrayList<>(TABLE_ORDER.size());
        long totalDeleted = 0;
        for (String table : TABLE_ORDER) {
            long expected = counts.getOrDefault(table, 0L);
            int deleted = deleteTable(table, tournamentId, matchIds);
            if (deleted != expected) {
                // 快照文件刻意保留（不入库的孤儿文件），供人工排查/恢复
                throw new IllegalStateException("删除行数与预览不一致: " + table + " 预期 " + expected + " 实删 " + deleted);
            }
            totalDeleted += deleted;
            resultTables.add(new TableCount(table, deleted));
        }

        // 草稿只置空回填，不计入删除行数
        draftMapper.update(null, new LambdaUpdateWrapper<TournamentImportDraft>()
                .eq(TournamentImportDraft::getSubmittedTournamentId, tournamentId)
                .set(TournamentImportDraft::getSubmittedTournamentId, null));

        OpsContext.Principal principal = OpsContext.get();
        OpsDeleteSnapshot snapshot = new OpsDeleteSnapshot();
        snapshot.setTargetType(OpsDeleteSnapshot.TYPE_TOURNAMENT);
        snapshot.setTargetId(tournamentId);
        snapshot.setDisplayName(tournament.getName());
        snapshot.setRowCount((int) totalDeleted);
        snapshot.setFilePath(snapshotFile.path());
        snapshot.setFileSha256(snapshotFile.sha256());
        snapshot.setStatus(OpsDeleteSnapshot.STATUS_DELETED);
        snapshot.setCreatedBy(principal == null ? "-" : principal.username());
        snapshot.setCreatedAt(LocalDateTime.now());
        snapshotMapper.insert(snapshot);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("tables", resultTables);
        summary.put("rowCount", totalDeleted);
        summary.put("force", force);
        summary.put("forceClearedLocks", forceClearedLocks);
        auditService.record("tournament.delete", "TOURNAMENT", tournamentId, summary, snapshotFile.path());

        OpsDeleteResultVO vo = new OpsDeleteResultVO();
        vo.setSnapshotId(snapshot.getId());
        vo.setRowCount(totalDeleted);
        vo.setTables(resultTables);
        return vo;
    }

    /**
     * POST /trash/{snapshotId}/restore：按删除顺序逆序回插；任一表失败整体回滚，快照保持 DELETED。
     */
    @Transactional(rollbackFor = Exception.class)
    public OpsRestoreResultVO restore(Long snapshotId) {
        OpsDeleteSnapshot snapshot = snapshotId == null ? null : snapshotMapper.selectById(snapshotId);
        if (snapshot == null) {
            throw new IllegalArgumentException("快照不存在");
        }
        if (!OpsDeleteSnapshot.STATUS_DELETED.equals(snapshot.getStatus())) {
            throw new ConflictException("该快照不可恢复");
        }
        if (tournamentMapper.selectById(snapshot.getTargetId()) != null) {
            throw new ConflictException("目标赛事已存在，无法恢复");
        }
        // 防御纵深：文件必须位于配置的快照目录内，且 sha256 与索引一致（文件损坏/篡改一律拒绝）
        Path file = requireSnapshotInsideDirectory(snapshot.getFilePath());
        verifySnapshotSha256(file, snapshot.getFileSha256());

        JsonNode root = readSnapshotFile(file.toString());
        List<String> order = snapshotTableOrder(root);
        Collections.reverse(order);

        long restoredRows = 0;
        for (String table : order) {
            JsonNode rows = root.path("tables").path(table);
            if (!rows.isArray()) {
                continue;
            }
            for (JsonNode row : rows) {
                insertRow(table, objectMapper.convertValue(row, new TypeReference<LinkedHashMap<String, Object>>() {
                }));
                restoredRows++;
            }
        }

        snapshotMapper.update(null, new LambdaUpdateWrapper<OpsDeleteSnapshot>()
                .eq(OpsDeleteSnapshot::getId, snapshotId)
                .set(OpsDeleteSnapshot::getStatus, OpsDeleteSnapshot.STATUS_RESTORED)
                .set(OpsDeleteSnapshot::getRestoredAt, LocalDateTime.now()));
        // 重建草稿↔赛事关联（删除时只置空未删行）
        int relinkedDrafts = 0;
        JsonNode draftIds = root.path("meta").path("draftIds");
        if (draftIds.isArray() && !draftIds.isEmpty()) {
            List<Long> ids = new ArrayList<>();
            for (JsonNode id : draftIds) {
                if (id.canConvertToLong()) {
                    ids.add(id.asLong());
                }
            }
            if (!ids.isEmpty()) {
                relinkedDrafts = draftMapper.update(null, new LambdaUpdateWrapper<TournamentImportDraft>()
                        .in(TournamentImportDraft::getId, ids)
                        .set(TournamentImportDraft::getSubmittedTournamentId, snapshot.getTargetId()));
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("rowCount", restoredRows);
        summary.put("relinkedDrafts", relinkedDrafts);
        auditService.record("tournament.restore", "TOURNAMENT", snapshot.getTargetId(), summary);
        return new OpsRestoreResultVO(restoredRows);
    }

    /** GET /trash：快照索引分页，id 倒序 */
    public OpsPageVO<OpsTrashItemVO> listTrash(Integer page, Integer size) {
        LambdaQueryWrapper<OpsDeleteSnapshot> wrapper = new LambdaQueryWrapper<>();
        OpsPageVO<OpsDeleteSnapshot> result = OpsImportQueryService.pageOf(snapshotMapper, wrapper,
                w -> w.orderByDesc(OpsDeleteSnapshot::getId), page, size);
        List<OpsTrashItemVO> items = new ArrayList<>(result.getItems().size());
        for (OpsDeleteSnapshot snapshot : result.getItems()) {
            OpsTrashItemVO vo = new OpsTrashItemVO();
            vo.setId(snapshot.getId());
            vo.setTargetId(snapshot.getTargetId());
            vo.setDisplayName(snapshot.getDisplayName());
            vo.setRowCount(snapshot.getRowCount());
            vo.setStatus(snapshot.getStatus());
            vo.setCreatedBy(snapshot.getCreatedBy());
            vo.setCreatedAt(OpsImportQueryService.format(snapshot.getCreatedAt()));
            vo.setRestoredAt(OpsImportQueryService.format(snapshot.getRestoredAt()));
            items.add(vo);
        }
        return OpsPageVO.of(result.getTotal(), result.getPage(), result.getSize(), items);
    }

    // ---------- 内部：统计 / 删除 ----------

    private Tournament requireTournament(String tournamentId) {
        Tournament tournament = StrUtil.isBlank(tournamentId) ? null : tournamentMapper.selectById(tournamentId);
        if (tournament == null) {
            throw new IllegalArgumentException("赛事不存在");
        }
        return tournament;
    }

    private List<String> matchIdsOf(String tournamentId) {
        return matchRecordMapper.selectList(new LambdaQueryWrapper<MatchRecord>()
                        .select(MatchRecord::getId)
                        .eq(MatchRecord::getTournamentId, tournamentId))
                .stream().map(MatchRecord::getId).toList();
    }

    private LinkedHashMap<String, Long> countAllTables(String tournamentId, List<String> matchIds) {
        LinkedHashMap<String, Long> counts = new LinkedHashMap<>();
        for (String table : TABLE_ORDER) {
            counts.put(table, countTable(table, tournamentId, matchIds));
        }
        return counts;
    }

    private long countTable(String table, String tournamentId, List<String> matchIds) {
        return switch (table) {
            case "match_event" -> matchIds.isEmpty() ? 0 : matchEventMapper.selectCount(
                    new LambdaQueryWrapper<MatchEvent>().in(MatchEvent::getMatchId, matchIds));
            case "match_lineup_config" -> matchIds.isEmpty() ? 0 : matchLineupConfigMapper.selectCount(
                    new LambdaQueryWrapper<MatchLineupConfig>().in(MatchLineupConfig::getMatchId, matchIds));
            case "match_report_meta" -> matchIds.isEmpty() ? 0 : matchReportMetaMapper.selectCount(
                    new LambdaQueryWrapper<MatchReportMeta>().in(MatchReportMeta::getMatchId, matchIds));
            case "match_runtime_state" -> matchIds.isEmpty() ? 0 : queryCount(
                    "SELECT COUNT(*) FROM `match_runtime_state` WHERE `match_id` IN (" + placeholders(matchIds) + ")",
                    matchIds.toArray());
            case "team_match_item" -> teamMatchItemMapper.selectCount(new LambdaQueryWrapper<TeamMatchItem>()
                    .eq(TeamMatchItem::getTournamentId, tournamentId));
            case "tournament_qualification_override" -> qualificationOverrideMapper.selectCount(
                    new LambdaQueryWrapper<TournamentQualificationOverride>()
                            .eq(TournamentQualificationOverride::getTournamentId, tournamentId));
            case "tournament_round_rule" -> roundRuleMapper.selectCount(new LambdaQueryWrapper<TournamentRoundRule>()
                    .eq(TournamentRoundRule::getTournamentId, tournamentId));
            case "tournament_ranking_config" -> rankingConfigMapper.selectCount(
                    new LambdaQueryWrapper<TournamentRankingConfig>()
                            .eq(TournamentRankingConfig::getTournamentId, tournamentId));
            case "tournament_custom_item" -> customItemMapper.selectCount(new LambdaQueryWrapper<TournamentCustomItem>()
                    .eq(TournamentCustomItem::getTournamentId, tournamentId));
            case "tournament_team_member" -> teamMemberMapper.selectCount(new LambdaQueryWrapper<TournamentTeamMember>()
                    .eq(TournamentTeamMember::getTournamentId, tournamentId));
            case "tournament_referee_grant" -> refereeGrantMapper.selectCount(
                    new LambdaQueryWrapper<TournamentRefereeGrant>()
                            .eq(TournamentRefereeGrant::getTournamentId, tournamentId));
            case "tournament_referee_config" -> refereeConfigMapper.selectCount(
                    new LambdaQueryWrapper<TournamentRefereeConfig>()
                            .eq(TournamentRefereeConfig::getTournamentId, tournamentId));
            case "tournament_favorite" -> favoriteMapper.selectCount(new LambdaQueryWrapper<TournamentFavorite>()
                    .eq(TournamentFavorite::getTournamentId, tournamentId));
            case "match_record" -> matchRecordMapper.selectCount(new LambdaQueryWrapper<MatchRecord>()
                    .eq(MatchRecord::getTournamentId, tournamentId));
            case "player" -> playerMapper.selectCount(new LambdaQueryWrapper<Player>()
                    .eq(Player::getTournamentId, tournamentId));
            case "tournament_division" -> divisionMapper.selectCount(new LambdaQueryWrapper<TournamentDivision>()
                    .eq(TournamentDivision::getTournamentId, tournamentId));
            case "tournament" -> tournamentMapper.selectCount(new LambdaQueryWrapper<Tournament>()
                    .eq(Tournament::getId, tournamentId));
            default -> throw new IllegalStateException("未知的删除目标表: " + table);
        };
    }

    private int deleteTable(String table, String tournamentId, List<String> matchIds) {
        return switch (table) {
            case "match_event" -> matchIds.isEmpty() ? 0 : matchEventMapper.delete(
                    new LambdaQueryWrapper<MatchEvent>().in(MatchEvent::getMatchId, matchIds));
            case "match_lineup_config" -> matchIds.isEmpty() ? 0 : matchLineupConfigMapper.delete(
                    new LambdaQueryWrapper<MatchLineupConfig>().in(MatchLineupConfig::getMatchId, matchIds));
            case "match_report_meta" -> matchIds.isEmpty() ? 0 : matchReportMetaMapper.delete(
                    new LambdaQueryWrapper<MatchReportMeta>().in(MatchReportMeta::getMatchId, matchIds));
            case "match_runtime_state" -> matchIds.isEmpty() ? 0 : jdbcTemplate.update(
                    "DELETE FROM `match_runtime_state` WHERE `match_id` IN (" + placeholders(matchIds) + ")",
                    matchIds.toArray());
            case "team_match_item" -> teamMatchItemMapper.delete(new LambdaQueryWrapper<TeamMatchItem>()
                    .eq(TeamMatchItem::getTournamentId, tournamentId));
            case "tournament_qualification_override" -> qualificationOverrideMapper.delete(
                    new LambdaQueryWrapper<TournamentQualificationOverride>()
                            .eq(TournamentQualificationOverride::getTournamentId, tournamentId));
            case "tournament_round_rule" -> roundRuleMapper.delete(new LambdaQueryWrapper<TournamentRoundRule>()
                    .eq(TournamentRoundRule::getTournamentId, tournamentId));
            case "tournament_ranking_config" -> rankingConfigMapper.delete(
                    new LambdaQueryWrapper<TournamentRankingConfig>()
                            .eq(TournamentRankingConfig::getTournamentId, tournamentId));
            case "tournament_custom_item" -> customItemMapper.delete(new LambdaQueryWrapper<TournamentCustomItem>()
                    .eq(TournamentCustomItem::getTournamentId, tournamentId));
            case "tournament_team_member" -> teamMemberMapper.delete(new LambdaQueryWrapper<TournamentTeamMember>()
                    .eq(TournamentTeamMember::getTournamentId, tournamentId));
            case "tournament_referee_grant" -> refereeGrantMapper.delete(new LambdaQueryWrapper<TournamentRefereeGrant>()
                    .eq(TournamentRefereeGrant::getTournamentId, tournamentId));
            case "tournament_referee_config" -> refereeConfigMapper.delete(
                    new LambdaQueryWrapper<TournamentRefereeConfig>()
                            .eq(TournamentRefereeConfig::getTournamentId, tournamentId));
            case "tournament_favorite" -> favoriteMapper.delete(new LambdaQueryWrapper<TournamentFavorite>()
                    .eq(TournamentFavorite::getTournamentId, tournamentId));
            case "match_record" -> matchRecordMapper.delete(new LambdaQueryWrapper<MatchRecord>()
                    .eq(MatchRecord::getTournamentId, tournamentId));
            case "player" -> playerMapper.delete(new LambdaQueryWrapper<Player>()
                    .eq(Player::getTournamentId, tournamentId));
            case "tournament_division" -> divisionMapper.delete(new LambdaQueryWrapper<TournamentDivision>()
                    .eq(TournamentDivision::getTournamentId, tournamentId));
            case "tournament" -> tournamentMapper.deleteById(tournamentId);
            default -> throw new IllegalStateException("未知的删除目标表: " + table);
        };
    }

    private long queryCount(String sql, Object... args) {
        Long count = jdbcTemplate.queryForObject(sql, Long.class, args);
        return count == null ? 0L : count;
    }

    private static String placeholders(List<String> values) {
        return String.join(",", Collections.nCopies(values.size(), "?"));
    }

    private static List<TableCount> toTableCounts(Map<String, Long> counts) {
        List<TableCount> tables = new ArrayList<>(counts.size());
        for (Map.Entry<String, Long> entry : counts.entrySet()) {
            tables.add(new TableCount(entry.getKey(), entry.getValue()));
        }
        return tables;
    }

    // ---------- 内部：快照写 / 读 ----------

    private record SnapshotFile(String path, String sha256) {
    }

    private SnapshotFile writeSnapshot(Tournament tournament, Map<String, Long> counts, List<String> matchIds) {
        LocalDateTime now = LocalDateTime.now();
        OpsContext.Principal principal = OpsContext.get();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("tournamentId", tournament.getId());
        meta.put("name", tournament.getName());
        meta.put("deletedBy", principal == null ? "-" : principal.username());
        meta.put("deletedAt", now.format(SNAPSHOT_TIME_FORMATTER));
        meta.put("tables", toTableCounts(counts));
        // 被量空的草稿回填 id 记进快照，恢复时重建草稿↔赛事关联
        meta.put("draftIds", draftMapper.selectList(new LambdaQueryWrapper<TournamentImportDraft>()
                        .select(TournamentImportDraft::getId)
                        .eq(TournamentImportDraft::getSubmittedTournamentId, tournament.getId()))
                .stream().map(TournamentImportDraft::getId).toList());
        Map<String, List<Map<String, Object>>> tables = new LinkedHashMap<>();
        for (String table : TABLE_ORDER) {
            tables.put(table, snapshotRows(table, tournament.getId(), matchIds));
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("meta", meta);
        root.put("tables", tables);

        Path dir = Path.of(opsProperties.getSnapshotDirectory());
        Path target = dir.resolve(now.format(SNAPSHOT_FILE_FORMATTER) + "-" + tournament.getId() + ".json.gz");
        try {
            Files.createDirectories(dir);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (OutputStream fileOut = new FileOutputStream(target.toFile());
                 DigestOutputStream digestOut = new DigestOutputStream(fileOut, digest);
                 GZIPOutputStream gzip = new GZIPOutputStream(digestOut, 8192)) {
                objectMapper.writeValue(gzip, root);
            }
            // 写完必须确认可读可解析，否则视为失败并回滚（不留下不可恢复的删除）
            try (InputStream in = new GZIPInputStream(new FileInputStream(target.toFile()))) {
                JsonNode parsed = objectMapper.readTree(in);
                if (parsed == null || !parsed.has("tables")) {
                    throw new IOException("快照文件回读缺少 tables 字段");
                }
            }
            String sha256 = HexFormat.of().formatHex(digest.digest());
            log.info("ops delete snapshot written {} rows={} file={}", tournament.getId(),
                    counts.values().stream().mapToLong(Long::longValue).sum(), target);
            return new SnapshotFile(target.toString(), sha256);
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("删除快照写入失败: " + target, e);
        }
    }

    /** 逐表 SELECT *（列名保持数据库 snake_case 原名），值按快照序列化规则转 JSON 安全类型 */
    private List<Map<String, Object>> snapshotRows(String table, String tournamentId, List<String> matchIds) {
        String sql;
        Object[] args;
        if (MATCH_KEY_TABLES.contains(table)) {
            if (matchIds.isEmpty()) {
                return List.of();
            }
            sql = "SELECT * FROM `" + table + "` WHERE `match_id` IN (" + placeholders(matchIds) + ")";
            args = matchIds.toArray();
        } else if ("tournament".equals(table)) {
            sql = "SELECT * FROM `tournament` WHERE `id` = ?";
            args = new Object[]{tournamentId};
        } else {
            sql = "SELECT * FROM `" + table + "` WHERE `tournament_id` = ?";
            args = new Object[]{tournamentId};
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql, args);
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Map<String, Object> serialized = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : row.entrySet()) {
                serialized.put(entry.getKey(), serializeValue(entry.getValue()));
            }
            out.add(serialized);
        }
        return out;
    }

    /** null→null；Number/Boolean 原样；时间类型→"yyyy-MM-dd HH:mm:ss"；其余 toString */
    private static Object serializeValue(Object value) {
        if (value == null || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toLocalDateTime().format(SNAPSHOT_TIME_FORMATTER);
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.format(SNAPSHOT_TIME_FORMATTER);
        }
        if (value instanceof LocalDate date) {
            return date.atStartOfDay().format(SNAPSHOT_TIME_FORMATTER);
        }
        return value.toString();
    }

    private JsonNode readSnapshotFile(String filePath) {
        try (InputStream in = new GZIPInputStream(new FileInputStream(filePath))) {
            JsonNode root = objectMapper.readTree(in);
            if (root == null || !root.has("tables")) {
                throw new IOException("快照文件缺少 tables 字段");
            }
            return root;
        } catch (IOException e) {
            throw new IllegalStateException("快照文件读取失败: " + filePath, e);
        }
    }

    /** 快照里记录的表顺序（meta.tables），缺失时退回当前代码的 TABLE_ORDER；白名单外的表名直接拒绝 */
    private static List<String> snapshotTableOrder(JsonNode root) {
        List<String> order = new ArrayList<>();
        for (JsonNode entry : root.path("meta").path("tables")) {
            String table = entry.path("table").asText(null);
            if (StrUtil.isBlank(table)) {
                continue;
            }
            if (!TABLE_ORDER.contains(table)) {
                throw new IllegalStateException("快照含未知表名，拒绝恢复: " + table);
            }
            order.add(table);
        }
        return order.isEmpty() ? new ArrayList<>(TABLE_ORDER) : order;
    }

    /** 快照文件必须位于配置目录内（防 DB 行被改后读任意文件） */
    private Path requireSnapshotInsideDirectory(String filePath) {
        if (StrUtil.isBlank(filePath)) {
            throw new IllegalStateException("快照路径为空");
        }
        Path dir = Path.of(opsProperties.getSnapshotDirectory()).toAbsolutePath().normalize();
        Path file = dir.resolve(filePath).toAbsolutePath().normalize();
        // filePath 可能是绝对路径（delete 时写入的是 dir.resolve(...) 的绝对值），先按绝对再按相对各试一次
        Path absolute = Path.of(filePath).toAbsolutePath().normalize();
        Path candidate = absolute.startsWith(dir) ? absolute : file;
        if (!candidate.startsWith(dir)) {
            throw new IllegalStateException("快照路径不在配置目录内，拒绝恢复");
        }
        return candidate;
    }

    /** 文件内容 sha256 必须与删除时写入索引的一致；索引未存哈希时跳过（历史快照） */
    private void verifySnapshotSha256(Path file, String expected) {
        if (StrUtil.isBlank(expected) || !Files.isRegularFile(file)) {
            throw new IllegalStateException("快照文件不存在或索引缺少校验值: " + file);
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new java.io.BufferedInputStream(Files.newInputStream(file))) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    digest.update(buf, 0, n);
                }
            }
            String actual = HexFormat.of().formatHex(digest.digest());
            if (!actual.equalsIgnoreCase(expected)) {
                throw new ConflictException("快照文件校验失败，拒绝恢复");
            }
        } catch (NoSuchAlgorithmException | IOException e) {
            throw new IllegalStateException("快照文件校验失败: " + file, e);
        }
    }

    /** 通用回插：列名来自快照行 key，反引号包裹兼容 MySQL/H2；DATETIME 以字符串传参两库都接受。
     *  表名必须在 TABLE_ORDER 白名单内，列名只允许 [a-z0-9_]，防被篡改的快照注入标识符 */
    private void insertRow(String table, Map<String, Object> row) {
        if (row == null || row.isEmpty()) {
            return;
        }
        if (!TABLE_ORDER.contains(table)) {
            throw new IllegalStateException("快照含未知表名，拒绝回插: " + table);
        }
        List<String> columns = new ArrayList<>(row.keySet());
        for (String column : columns) {
            if (column == null || !IDENTIFIER_PATTERN.matcher(column).matches()) {
                throw new IllegalStateException("快照含非法列名，拒绝回插: " + column);
            }
        }
        Object[] values = new Object[columns.size()];
        for (int i = 0; i < columns.size(); i++) {
            values[i] = row.get(columns.get(i));
        }
        StringBuilder sql = new StringBuilder("INSERT INTO `").append(table).append("` (");
        StringBuilder marks = new StringBuilder();
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) {
                sql.append(", ");
                marks.append(", ");
            }
            sql.append('`').append(columns.get(i)).append('`');
            marks.append('?');
        }
        sql.append(") VALUES (").append(marks).append(')');
        jdbcTemplate.update(sql.toString(), values);
    }
}
