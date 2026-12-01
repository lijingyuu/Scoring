package com.scoring.backend.service.ops;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.scoring.backend.domain.entity.Tournament;
import com.scoring.backend.domain.entity.TournamentFavorite;
import com.scoring.backend.domain.entity.TournamentImportDraft;
import com.scoring.backend.domain.entity.TournamentImportJob;
import com.scoring.backend.domain.entity.TournamentRefereeGrant;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.domain.vo.OpsAiImportVO;
import com.scoring.backend.domain.vo.OpsPageVO;
import com.scoring.backend.domain.vo.OpsUserDetailVO;
import com.scoring.backend.domain.vo.OpsUserDetailVO.RecentTournamentVO;
import com.scoring.backend.domain.vo.OpsUserListItemVO;
import com.scoring.backend.mapper.TournamentFavoriteMapper;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportJobMapper;
import com.scoring.backend.mapper.TournamentMapper;
import com.scoring.backend.mapper.TournamentRefereeGrantMapper;
import com.scoring.backend.mapper.UserMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 运维后台用户管理：用户列表 / 详情（只读）与 AI 导入资格开关（变更，带审计）。
 * <p>更新一律走定向 LambdaUpdateWrapper，不整实体 updateById，避免显式压住 update_time 的
 * ON UPDATE 语义；审计成功记录随业务事务写入，失败由 OpsAuthInterceptor 兜底。</p>
 */
@Service
public class OpsUserService {

    private static final DateTimeFormatter DATETIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_BATCH = 500;

    private final UserMapper userMapper;
    private final TournamentMapper tournamentMapper;
    private final TournamentFavoriteMapper favoriteMapper;
    private final TournamentRefereeGrantMapper refereeGrantMapper;
    private final TournamentImportJobMapper jobMapper;
    private final TournamentImportDraftMapper draftMapper;
    private final OpsAuditService auditService;

    public OpsUserService(UserMapper userMapper,
                          TournamentMapper tournamentMapper,
                          TournamentFavoriteMapper favoriteMapper,
                          TournamentRefereeGrantMapper refereeGrantMapper,
                          TournamentImportJobMapper jobMapper,
                          TournamentImportDraftMapper draftMapper,
                          OpsAuditService auditService) {
        this.userMapper = userMapper;
        this.tournamentMapper = tournamentMapper;
        this.favoriteMapper = favoriteMapper;
        this.refereeGrantMapper = refereeGrantMapper;
        this.jobMapper = jobMapper;
        this.draftMapper = draftMapper;
        this.auditService = auditService;
    }

    /** GET /users：keyword 模糊匹配 id/username/nickname/openid；aiImport 过滤与 AiImportAccessService 判定同口径 */
    public OpsPageVO<OpsUserListItemVO> listUsers(String keyword, String aiImport, Integer page, Integer size) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        String kw = StrUtil.trimToNull(keyword);
        if (kw != null) {
            wrapper.and(w -> w.like(User::getId, kw)
                    .or().like(User::getUsername, kw)
                    .or().like(User::getNickname, kw)
                    .or().like(User::getOpenid, kw));
        }
        appendAiImportFilter(wrapper, StrUtil.trimToEmpty(aiImport));
        OpsPageVO<User> result = OpsImportQueryService.pageOf(userMapper, wrapper,
                w -> w.orderByDesc(User::getCreateTime).orderByDesc(User::getId), page, size);
        Map<String, Long> tournamentCounts = countTournamentsByCreators(result.getItems());
        List<OpsUserListItemVO> items = new ArrayList<>(result.getItems().size());
        for (User user : result.getItems()) {
            items.add(toListItem(user, tournamentCounts.getOrDefault(user.getId(), 0L)));
        }
        return OpsPageVO.of(result.getTotal(), result.getPage(), result.getSize(), items);
    }

    /** GET /users/{id}：完整字段 + 计数 + 最近 10 场赛事 */
    public OpsUserDetailVO detail(String userId) {
        User user = StrUtil.isBlank(userId) ? null : userMapper.selectById(userId);
        if (user == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        OpsUserDetailVO vo = new OpsUserDetailVO();
        fillListItem(vo, user, countTournamentsByCreators(List.of(user)).getOrDefault(user.getId(), 0L));
        vo.setOpenid(user.getOpenid());
        vo.setAvatarUrl(user.getAvatarUrl());
        vo.setAiImportGrantedAt(format(user.getAiImportGrantedAt()));
        vo.setAiImportNote(user.getAiImportNote());
        vo.setFavoriteCount(favoriteMapper.selectCount(new LambdaQueryWrapper<TournamentFavorite>()
                .eq(TournamentFavorite::getUserId, userId)));
        vo.setRefereeGrantCount(refereeGrantMapper.selectCount(new LambdaQueryWrapper<TournamentRefereeGrant>()
                .eq(TournamentRefereeGrant::getUserId, userId)));
        vo.setAiJobCount(jobMapper.selectCount(new LambdaQueryWrapper<TournamentImportJob>()
                .eq(TournamentImportJob::getUserId, userId)));
        vo.setAiDraftCount(draftMapper.selectCount(new LambdaQueryWrapper<TournamentImportDraft>()
                .eq(TournamentImportDraft::getUserId, userId)));
        List<Tournament> recent = tournamentMapper.selectList(new LambdaQueryWrapper<Tournament>()
                .eq(Tournament::getCreatorUserId, userId)
                .orderByDesc(Tournament::getCreateTime)
                .orderByDesc(Tournament::getId)
                .last("LIMIT 10"));
        List<RecentTournamentVO> recentVOs = new ArrayList<>(recent.size());
        for (Tournament tournament : recent) {
            RecentTournamentVO item = new RecentTournamentVO();
            item.setId(tournament.getId());
            item.setName(tournament.getName());
            item.setStatus(tournament.getStatus());
            item.setArchived(tournament.getArchived());
            item.setCreateTime(format(tournament.getCreateTime()));
            recentVOs.add(item);
        }
        vo.setRecentTournaments(recentVOs);
        return vo;
    }

    /**
     * PUT /users/{id}/ai-import：定向更新资格四字段。
     * enabled=true 时 granted_at=now；false 时保留 granted_at 不动；expiresAt 早于 now 拒绝；note 截断 255。
     * expiresAtProvided / noteProvided 为 false 时表示请求体未携带该键 → 保留原值（行内开关只翻 enabled）；
     * 携带且为 null → 清空。
     */
    @Transactional
    public OpsAiImportVO setAiImport(String userId, boolean enabled,
                                     boolean expiresAtProvided, String expiresAtText,
                                     boolean noteProvided, String note) {
        User user = StrUtil.isBlank(userId) ? null : userMapper.selectById(userId);
        if (user == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        LocalDateTime expiresAt = expiresAtProvided ? parseExpiresAt(expiresAtText) : user.getAiImportExpiresAt();
        if (expiresAt != null && expiresAt.isBefore(LocalDateTime.now())) {
            throw new IllegalArgumentException(expiresAtProvided
                    ? "到期时间不能早于当前时间"
                    : "现有到期时间已过期，请提供新的到期时间或传 null 清空");
        }
        String trimmedNote = noteProvided ? StrUtil.sub(note, 0, 255) : user.getAiImportNote();
        LambdaUpdateWrapper<User> update = new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .set(User::getAiImportEnabled, enabled)
                .set(User::getAiImportExpiresAt, expiresAt)
                .set(User::getAiImportNote, trimmedNote)
                .set(User::getUpdateTime, LocalDateTime.now());
        if (enabled) {
            update.set(User::getAiImportGrantedAt, LocalDateTime.now());
        }
        userMapper.update(null, update);
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("enabled", Boolean.TRUE.equals(user.getAiImportEnabled()));
        before.put("expiresAt", format(user.getAiImportExpiresAt()));
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("enabled", enabled);
        after.put("expiresAt", format(expiresAt));
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("before", before);
        summary.put("after", after);
        summary.put("note", trimmedNote);
        auditService.record("user.ai_import.set", "USER", userId, summary);
        return readBack(userId);
    }

    /** POST /users/ai-import/batch：逐个定向更新，只翻 enabled 位；updated 为实际命中行数 */
    @Transactional
    public Map<String, Object> batchSetAiImport(List<String> userIds, boolean enabled) {
        if (userIds == null || userIds.isEmpty()) {
            throw new IllegalArgumentException("userIds 不能为空");
        }
        if (userIds.size() > MAX_BATCH) {
            throw new IllegalArgumentException("userIds 不能超过 " + MAX_BATCH + " 个");
        }
        long updated = 0;
        for (String rawId : userIds) {
            String id = StrUtil.trimToNull(rawId);
            if (id == null) {
                continue;
            }
            updated += userMapper.update(null, new LambdaUpdateWrapper<User>()
                    .eq(User::getId, id)
                    .set(User::getAiImportEnabled, enabled)
                    .set(User::getUpdateTime, LocalDateTime.now()));
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("count", updated);
        summary.put("enabled", enabled);
        auditService.record("user.ai_import.batch", "USER", null, summary);
        return Map.of("updated", updated);
    }

    /** 与 AiImportAccessService.isEnabled 同口径：enabled=1 且（无到期 或 到期在 now 之后） */
    private void appendAiImportFilter(LambdaQueryWrapper<User> wrapper, String aiImport) {
        if ("enabled".equalsIgnoreCase(aiImport)) {
            wrapper.eq(User::getAiImportEnabled, true)
                    .and(w -> w.isNull(User::getAiImportExpiresAt)
                            .or().gt(User::getAiImportExpiresAt, LocalDateTime.now()));
        } else if ("disabled".equalsIgnoreCase(aiImport)) {
            // 上面条件的否定：enabled<>1 或（expires 非空且 <= now）
            wrapper.and(w -> w.ne(User::getAiImportEnabled, true)
                    .or(x -> x.isNotNull(User::getAiImportExpiresAt)
                            .le(User::getAiImportExpiresAt, LocalDateTime.now())));
        }
    }

    /** 一次 GROUP BY 拿全页用户的建赛数，避免逐行 N+1 */
    private Map<String, Long> countTournamentsByCreators(List<User> users) {
        if (users.isEmpty()) {
            return Map.of();
        }
        List<String> ids = users.stream().map(User::getId).toList();
        List<Map<String, Object>> rows = tournamentMapper.selectMaps(new QueryWrapper<Tournament>()
                .select("creator_user_id", "count(*) AS cnt")
                .in("creator_user_id", ids)
                .groupBy("creator_user_id"));
        Map<String, Long> result = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            Object creator = row.get("creator_user_id");
            Object cnt = row.get("cnt");
            if (creator != null) {
                result.put(String.valueOf(creator), cnt instanceof Number number ? number.longValue() : 0L);
            }
        }
        return result;
    }

    private OpsAiImportVO readBack(String userId) {
        User user = userMapper.selectById(userId);
        OpsAiImportVO vo = new OpsAiImportVO();
        vo.setAiImportEnabled(user != null && Boolean.TRUE.equals(user.getAiImportEnabled()));
        vo.setAiImportExpiresAt(format(user == null ? null : user.getAiImportExpiresAt()));
        vo.setAiImportGrantedAt(format(user == null ? null : user.getAiImportGrantedAt()));
        vo.setAiImportNote(user == null ? null : user.getAiImportNote());
        return vo;
    }

    private static OpsUserListItemVO toListItem(User user, long tournamentCount) {
        OpsUserListItemVO vo = new OpsUserListItemVO();
        fillListItem(vo, user, tournamentCount);
        return vo;
    }

    private static void fillListItem(OpsUserListItemVO vo, User user, long tournamentCount) {
        vo.setId(user.getId());
        vo.setNickname(user.getNickname());
        vo.setUsername(user.getUsername());
        vo.setOpenidMasked(maskOpenid(user.getOpenid()));
        vo.setProfileCompleted(user.getProfileCompleted());
        vo.setAiImportEnabled(user.getAiImportEnabled());
        vo.setAiImportExpiresAt(format(user.getAiImportExpiresAt()));
        vo.setTournamentCount(tournamentCount);
        vo.setCreateTime(format(user.getCreateTime()));
        vo.setUpdateTime(format(user.getUpdateTime()));
    }

    /** 前4…后4；不足 8 位（含空串）全部打码为 ****，null 保持 null */
    static String maskOpenid(String openid) {
        if (openid == null) {
            return null;
        }
        if (openid.length() < 8) {
            return "****";
        }
        return openid.substring(0, 4) + "…" + openid.substring(openid.length() - 4);
    }

    private static LocalDateTime parseExpiresAt(String text) {
        if (StrUtil.isBlank(text)) {
            return null;
        }
        try {
            return LocalDateTime.parse(text.trim(), DATETIME_FORMATTER);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("到期时间格式不正确，应为 yyyy-MM-dd HH:mm:ss");
        }
    }

    static String format(LocalDateTime time) {
        return time == null ? null : time.format(DATETIME_FORMATTER);
    }
}
