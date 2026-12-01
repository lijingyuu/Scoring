package com.scoring.backend.service.ops;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.config.ImportProperties;
import com.scoring.backend.config.LlmProperties;
import com.scoring.backend.domain.entity.TournamentImportDraft;
import com.scoring.backend.domain.entity.TournamentImportJob;
import com.scoring.backend.domain.entity.User;
import com.scoring.backend.domain.vo.OpsAiConfigVO;
import com.scoring.backend.domain.vo.OpsAiDraftVO;
import com.scoring.backend.domain.vo.OpsAiJobVO;
import com.scoring.backend.domain.vo.OpsPageVO;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportJobMapper;
import com.scoring.backend.mapper.UserMapper;
import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 运维后台 AI 导入只读查询：任务 / 草稿清单与运行时配置展示。
 * 绝不返回 api key；displayName 规则与用户侧 ImportDraftService 清单标题一致。
 */
@Service
public class OpsImportQueryService {

    static final DateTimeFormatter DATETIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final TournamentImportJobMapper jobMapper;
    private final TournamentImportDraftMapper draftMapper;
    private final UserMapper userMapper;
    private final LlmProperties llmProperties;
    private final ImportProperties importProperties;
    private final ObjectMapper objectMapper;

    public OpsImportQueryService(TournamentImportJobMapper jobMapper,
                                 TournamentImportDraftMapper draftMapper,
                                 UserMapper userMapper,
                                 LlmProperties llmProperties,
                                 ImportProperties importProperties,
                                 ObjectMapper objectMapper) {
        this.jobMapper = jobMapper;
        this.draftMapper = draftMapper;
        this.userMapper = userMapper;
        this.llmProperties = llmProperties;
        this.importProperties = importProperties;
        this.objectMapper = objectMapper;
    }

    /**
     * 最小分页：先 count 再 LIMIT/OFFSET 取页（按 id 倒序由调用方在 wrapper 上先行设置）。
     * <p>项目未注册 PaginationInnerInterceptor，{@code selectPage} 不生效（total 恒 0 且不截断），
     * 故手工分页；count 先于 {@code last()} 应用，LIMIT 子句不会混入 count SQL。</p>
     */
    /**
     * 最小分页：先 count（不带 ORDER BY——H2 严格模式 / MySQL ONLY_FULL_GROUP_BY 下聚合查询
     * 的 ORDER BY 列必须在 GROUP BY 内），再在 wrapper 上补排序并 LIMIT/OFFSET 取页。
     * <p>项目未注册 PaginationInnerInterceptor，{@code selectPage} 不生效（total 恒 0 且不截断），
     * 故手工分页；排序经由 {@code ordering} 回调在 count 之后应用，不会混入 count SQL。</p>
     */
    public static <T, W extends AbstractWrapper<T, ?, W>> OpsPageVO<T> pageOf(
            BaseMapper<T> mapper, W wrapper, Consumer<W> ordering, Integer page, Integer size) {
        long p = page == null || page < 1 ? 1 : page;
        long s = size == null || size < 1 ? 20 : Math.min(size, 200);
        long total = mapper.selectCount(wrapper);
        List<T> rows;
        if (total == 0) {
            rows = List.of();
        } else {
            ordering.accept(wrapper);
            wrapper.last("LIMIT " + s + " OFFSET " + (p - 1) * s);
            rows = mapper.selectList(wrapper);
        }
        return OpsPageVO.of(total, p, s, rows);
    }

    /** GET /ai/jobs：status / userId 精确过滤，id 倒序 */
    public OpsPageVO<OpsAiJobVO> listJobs(String status, String userId, Integer page, Integer size) {
        LambdaQueryWrapper<TournamentImportJob> wrapper = new LambdaQueryWrapper<>();
        if (StrUtil.isNotBlank(status)) {
            wrapper.eq(TournamentImportJob::getStatus, status.trim());
        }
        if (StrUtil.isNotBlank(userId)) {
            wrapper.eq(TournamentImportJob::getUserId, userId.trim());
        }
        OpsPageVO<TournamentImportJob> result = pageOf(jobMapper, wrapper,
                w -> w.orderByDesc(TournamentImportJob::getId), page, size);
        Map<String, String> nicknames = nicknameMap(userIdsOf(result.getItems(), TournamentImportJob::getUserId));
        List<OpsAiJobVO> items = new ArrayList<>(result.getItems().size());
        for (TournamentImportJob job : result.getItems()) {
            OpsAiJobVO vo = new OpsAiJobVO();
            vo.setId(job.getId());
            vo.setUserId(job.getUserId());
            vo.setUserNickname(nicknames.get(job.getUserId()));
            vo.setStatus(job.getStatus());
            vo.setDocType(job.getDocType());
            vo.setFileName(job.getFileName());
            vo.setPageCount(job.getPageCount());
            vo.setErrorCode(job.getErrorCode());
            vo.setModelGl(job.getModelGl());
            vo.setModelDs(job.getModelDs());
            vo.setPromptVersion(job.getPromptVersion());
            vo.setCreatedAt(format(job.getCreatedAt()));
            vo.setUpdatedAt(format(job.getUpdatedAt()));
            items.add(vo);
        }
        return OpsPageVO.of(result.getTotal(), result.getPage(), result.getSize(), items);
    }

    /** GET /ai/drafts：status / userId 精确过滤，id 倒序；displayName 从 draft_json 解析 */
    public OpsPageVO<OpsAiDraftVO> listDrafts(String status, String userId, Integer page, Integer size) {
        LambdaQueryWrapper<TournamentImportDraft> wrapper = new LambdaQueryWrapper<>();
        if (StrUtil.isNotBlank(status)) {
            wrapper.eq(TournamentImportDraft::getStatus, status.trim());
        }
        if (StrUtil.isNotBlank(userId)) {
            wrapper.eq(TournamentImportDraft::getUserId, userId.trim());
        }
        OpsPageVO<TournamentImportDraft> result = pageOf(draftMapper, wrapper,
                w -> w.orderByDesc(TournamentImportDraft::getId), page, size);
        Map<String, String> nicknames = nicknameMap(userIdsOf(result.getItems(), TournamentImportDraft::getUserId));
        List<OpsAiDraftVO> items = new ArrayList<>(result.getItems().size());
        for (TournamentImportDraft draft : result.getItems()) {
            OpsAiDraftVO vo = new OpsAiDraftVO();
            vo.setId(draft.getId());
            vo.setJobId(draft.getJobId());
            vo.setUserId(draft.getUserId());
            vo.setUserNickname(nicknames.get(draft.getUserId()));
            vo.setStatus(draft.getStatus());
            vo.setDisplayName(resolveDisplayName(objectMapper, draft.getDraftJson()));
            vo.setSubmittedTournamentId(draft.getSubmittedTournamentId());
            vo.setExpiresAt(format(draft.getExpiresAt()));
            vo.setCreatedAt(format(draft.getCreatedAt()));
            vo.setUpdatedAt(format(draft.getUpdatedAt()));
            items.add(vo);
        }
        return OpsPageVO.of(result.getTotal(), result.getPage(), result.getSize(), items);
    }

    /** GET /ai/config：六个展示键；api key 一律不出网 */
    public OpsAiConfigVO config() {
        OpsAiConfigVO vo = new OpsAiConfigVO();
        LlmProperties.Quota quota = llmProperties.getQuota();
        vo.setDailyParsePerUser(quota.getDailyParsePerUser());
        vo.setMaxFileMb(quota.getMaxFileMb());
        vo.setMaxPages(quota.getMaxPages());
        vo.setStorageDirectory(importProperties.getStorageDirectory());
        vo.setPurgeEnabled(importProperties.isPurgeEnabled());
        vo.setPrimaryProviderConfigured(primaryProviderConfigured());
        return vo;
    }

    private boolean primaryProviderConfigured() {
        try {
            return llmProperties.getPrimaryProvider().isConfigured();
        } catch (RuntimeException e) {
            // 主力槽位指向预设池里不存在的 profile 名：配置页不能 500，按未配置展示
            return false;
        }
    }

    /** 草稿清单标题：draft_json 的 tournament.name.value 优先，其次 meta.fileName，均无/损坏给 null（与 ImportDraftService 同规则） */
    public static String resolveDisplayName(ObjectMapper mapper, String draftJson) {
        if (StrUtil.isBlank(draftJson)) {
            return null;
        }
        try {
            JsonNode root = mapper.readTree(draftJson);
            String tournamentName = textualValue(root.path("tournament").path("name").path("value"));
            if (tournamentName != null) {
                return tournamentName;
            }
            return textualValue(root.path("meta").path("fileName"));
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static String textualValue(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String text = node.asText().trim();
        return text.isEmpty() ? null : text;
    }

    private Map<String, String> nicknameMap(Set<String> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        Map<String, String> result = new HashMap<>();
        for (User user : userMapper.selectBatchIds(userIds)) {
            result.put(user.getId(), user.getNickname());
        }
        return result;
    }

    private <T> Set<String> userIdsOf(List<T> rows, java.util.function.Function<T, String> getter) {
        Set<String> ids = new HashSet<>();
        for (T row : rows) {
            String id = getter.apply(row);
            if (StrUtil.isNotBlank(id)) {
                ids.add(id);
            }
        }
        return ids;
    }

    public static String format(java.time.LocalDateTime time) {
        return time == null ? null : time.format(DATETIME_FORMATTER);
    }
}
