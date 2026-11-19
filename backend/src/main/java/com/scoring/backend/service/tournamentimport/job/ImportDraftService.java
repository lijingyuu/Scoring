package com.scoring.backend.service.tournamentimport.job;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.domain.entity.TournamentImportDraft;
import com.scoring.backend.domain.entity.TournamentImportMappingFailure;
import com.scoring.backend.domain.vo.TournamentImportDraftDetailVO;
import com.scoring.backend.domain.vo.TournamentImportDraftSummaryVO;
import com.scoring.backend.domain.vo.TournamentImportMappingFailureVO;
import com.scoring.backend.mapper.TournamentImportDraftMapper;
import com.scoring.backend.mapper.TournamentImportMappingFailureMapper;
import com.scoring.backend.security.ForbiddenException;
import com.scoring.backend.service.TournamentService;
import com.scoring.backend.service.tournamentimport.Draft;
import com.scoring.backend.service.tournamentimport.DraftConverter;
import com.scoring.backend.service.tournamentimport.MapAnchoringTextProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 导入草稿复核服务：列表 / 详情 / 增量保存 / 提交建赛。
 *
 * <p>权限沿用项目惯例：草稿不存在 → 400「草稿不存在」；存在但属他人 → 403。
 * 仅 EDITING 状态可保存与提交；提交时 PENDING 的映射失败项必须先处理完——
 * 例外：复核页勾选「该组别暂不导入」（divisions[].excluded=true，决策③ §8.5.7）的组别，
 * 其当年写入的 PENDING 失败行随提交自动置为 REJECTED（弃用），不再阻断。</p>
 */
@Service
public class ImportDraftService {

    private static final DateTimeFormatter DATETIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final TournamentImportDraftMapper draftMapper;
    private final TournamentImportMappingFailureMapper failureMapper;
    private final TournamentService tournamentService;
    private final ObjectMapper objectMapper;

    public ImportDraftService(TournamentImportDraftMapper draftMapper,
                              TournamentImportMappingFailureMapper failureMapper,
                              TournamentService tournamentService,
                              ObjectMapper objectMapper) {
        this.draftMapper = draftMapper;
        this.failureMapper = failureMapper;
        this.tournamentService = tournamentService;
        this.objectMapper = objectMapper;
    }

    public List<TournamentImportDraftSummaryVO> listDrafts(String userId) {
        List<TournamentImportDraft> drafts = draftMapper.selectList(new QueryWrapper<TournamentImportDraft>()
                .eq("user_id", userId)
                .orderByDesc("updated_at"));
        List<TournamentImportDraftSummaryVO> result = new ArrayList<>(drafts.size());
        for (TournamentImportDraft draft : drafts) {
            result.add(toSummary(draft));
        }
        return result;
    }

    public TournamentImportDraftDetailVO getDraft(String userId, long draftId) {
        TournamentImportDraft draft = requireOwned(userId, draftId);
        TournamentImportDraftDetailVO vo = new TournamentImportDraftDetailVO();
        fillSummary(vo, draft);
        try {
            vo.setDraft(objectMapper.readTree(draft.getDraftJson()));
        } catch (Exception e) {
            throw new IllegalStateException("草稿数据已损坏，请重新发起解析", e);
        }
        List<TournamentImportMappingFailure> failures = failureMapper.selectList(
                new QueryWrapper<TournamentImportMappingFailure>().eq("draft_id", draftId));
        List<TournamentImportMappingFailureVO> failureVOs = new ArrayList<>(failures.size());
        for (TournamentImportMappingFailure failure : failures) {
            failureVOs.add(toFailureVO(failure));
        }
        vo.setMappingFailures(failureVOs);
        return vo;
    }

    /** 复核页增量保存：覆盖 draft_json（前端 debounce 调用），状态必须为 EDITING */
    public void saveDraft(String userId, long draftId, JsonNode body) {
        TournamentImportDraft draft = requireEditable(userId, draftId);
        if (body == null || !body.isObject()) {
            throw new IllegalArgumentException("草稿内容必须是 JSON 对象");
        }
        // 形状校验（W1-shape）：按中间 Schema 反序列化一次，脏形状（如裸值被包进 wrapper：
        // ruleMapping.rule.bestOf.value）在保存阶段即 400，避免持久化到提交才炸。
        // 严格模式：未知字段视为形状错误（Spring 默认忽略未知字段，会放过 wrapper 误用）。
        try {
            objectMapper.readerFor(Draft.class)
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(body.toString());
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("草稿内容结构不符合中间 Schema：字段 " + jsonPathOf(e)
                    + "（" + e.getOriginalMessage() + "）", e);
        }
        JsonNode schemaVersion = body.get("schemaVersion");
        if (schemaVersion != null && schemaVersion.isInt()) {
            draft.setSchemaVersion(schemaVersion.asInt());
        }
        draft.setDraftJson(body.toString());
        draft.setUpdatedAt(LocalDateTime.now());
        draftMapper.updateById(draft);
    }

    /** Jackson 反序列化失败路径 → 点号路径（如 ruleMapping.rule.bestOf），用于 400 提示定位 */
    private static String jsonPathOf(JsonProcessingException e) {
        StringBuilder path = new StringBuilder();
        if (e instanceof JsonMappingException mapping) {
            for (JsonMappingException.Reference ref : mapping.getPath()) {
                if (ref.getFieldName() != null) {
                    if (path.length() > 0) {
                        path.append('.');
                    }
                    path.append(ref.getFieldName());
                } else if (ref.getIndex() >= 0) {
                    path.append('[').append(ref.getIndex()).append(']');
                }
            }
        }
        return path.length() == 0 ? "根对象" : path.toString();
    }

    /**
     * 提交建赛：草稿 → CreateTournamentReq → TournamentService.createTournament，
     * 成功后置 SUBMITTED 并回填赛事 id。校验阻断由调用方按 ValidationBlockedException 处理。
     *
     * <p>并发幂等（B1）：入口先以 CAS（条件更新 EDITING→SUBMITTING）抢占草稿；
     * 影响行≠1 说明另一请求已在提交或已提交，直接拒绝。建赛与状态回填同事务，
     * 任一步失败整体回滚（SUBMITTING 回到 EDITING），下次可重试自愈。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submit(String userId, long draftId, DraftConverter.SubmitOptions options) {
        TournamentImportDraft draft = requireOwned(userId, draftId);
        claimForSubmit(draftId, userId);
        draft.setStatus(TournamentImportDraft.STATUS_SUBMITTING);
        Draft parsed;
        try {
            parsed = objectMapper.readValue(draft.getDraftJson(), Draft.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("草稿数据无法解析，请刷新后重试");
        }
        // 决策③收尾：先按 excluded 组别自动弃用对应 PENDING 失败行，再检查剩余阻断——
        // 否则勾选「该组别暂不导入」后提交仍会被其 UNMAPPABLE 行错误拒绝
        rejectPendingFailuresOfExcludedDivisions(draftId, parsed);
        Long pending = failureMapper.selectCount(new QueryWrapper<TournamentImportMappingFailure>()
                .eq("draft_id", draftId)
                .eq("resolution", TournamentImportMappingFailure.RESOLUTION_PENDING));
        if (pending != null && pending > 0) {
            throw new IllegalArgumentException("仍有 " + pending + " 条待处理的规则映射失败项，请先处理后再提交");
        }

        // 提交阶段不再保留解析原文：锚定未命中只降置信（warning），不阻断转换
        DraftConverter converter = new DraftConverter(new MapAnchoringTextProvider());
        var req = converter.convert(parsed, options == null ? new DraftConverter.SubmitOptions() : options);

        String tournamentId = tournamentService.createTournament(userId, req);
        draft.setStatus(TournamentImportDraft.STATUS_SUBMITTED);
        draft.setSubmittedTournamentId(tournamentId);
        draft.setUpdatedAt(LocalDateTime.now());
        draftMapper.updateById(draft);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("draftId", draft.getId());
        data.put("tournamentId", tournamentId);
        data.put("status", draft.getStatus());
        return data;
    }

    // ---------- 辅助 ----------

    /**
     * B1 并发幂等：CAS 抢占 EDITING→SUBMITTING（同用户同草稿）。
     * 影响行≠1 ⇒ 已被并发提交抢占，或草稿已提交/过期；抛出用户可读的 400。
     * 与 submit 同事务：后续建赛/落库异常回滚，SUBMITTING 自然回到 EDITING（自愈）。
     */
    private void claimForSubmit(long draftId, String userId) {
        TournamentImportDraft patch = new TournamentImportDraft();
        patch.setStatus(TournamentImportDraft.STATUS_SUBMITTING);
        patch.setUpdatedAt(LocalDateTime.now());
        int updated = draftMapper.update(patch, new QueryWrapper<TournamentImportDraft>()
                .eq("id", draftId)
                .eq("user_id", userId)
                .eq("status", TournamentImportDraft.STATUS_EDITING));
        if (updated != 1) {
            throw new IllegalArgumentException("草稿正在提交或已提交，请刷新后查看");
        }
    }

    /**
     * 决策③（Schema §5.2 / §8.5.7）：提交前把 excluded=true 组别名命中的 PENDING 失败行
     * 批量置为 REJECTED（随组别排除而弃用）。组别名按 trim 匹配；未被任何 excluded 组别
     * 命中的 PENDING 行维持原状，交由后续计数检查阻断（真未处理的必须人工处理）。
     * 与提交同事务：提交被阻断即回滚，草稿 JSON 中的 excluded 标记仍在，下次提交会再次关闭。
     */
    private void rejectPendingFailuresOfExcludedDivisions(long draftId, Draft parsed) {
        if (parsed.getDivisions() == null || parsed.getDivisions().isEmpty()) {
            return;
        }
        Set<String> excludedNames = new HashSet<>();
        for (Draft.DivisionDraft division : parsed.getDivisions()) {
            if (division == null || !Boolean.TRUE.equals(division.getExcluded())
                    || division.getName() == null || division.getName().getValue() == null) {
                continue;
            }
            String name = division.getName().getValue().trim();
            if (!name.isEmpty()) {
                excludedNames.add(name);
            }
        }
        if (excludedNames.isEmpty()) {
            return;
        }
        List<TournamentImportMappingFailure> pendingRows = failureMapper.selectList(
                new QueryWrapper<TournamentImportMappingFailure>()
                        .eq("draft_id", draftId)
                        .eq("resolution", TournamentImportMappingFailure.RESOLUTION_PENDING));
        List<Long> toReject = new ArrayList<>();
        for (TournamentImportMappingFailure row : pendingRows) {
            if (row.getDivisionName() != null && excludedNames.contains(row.getDivisionName().trim())) {
                toReject.add(row.getId());
            }
        }
        if (toReject.isEmpty()) {
            return;
        }
        TournamentImportMappingFailure patch = new TournamentImportMappingFailure();
        patch.setResolution(TournamentImportMappingFailure.RESOLUTION_REJECTED);
        failureMapper.update(patch, new QueryWrapper<TournamentImportMappingFailure>().in("id", toReject));
    }

    private TournamentImportDraft requireOwned(String userId, long draftId) {
        TournamentImportDraft draft = draftMapper.selectById(draftId);
        if (draft == null) {
            throw new IllegalArgumentException("草稿不存在");
        }
        if (!StrUtil.equals(userId, draft.getUserId())) {
            throw new ForbiddenException("仅本人可访问该草稿");
        }
        return draft;
    }

    private TournamentImportDraft requireEditable(String userId, long draftId) {
        TournamentImportDraft draft = requireOwned(userId, draftId);
        if (!TournamentImportDraft.STATUS_EDITING.equals(draft.getStatus())) {
            throw new IllegalArgumentException("草稿当前状态不可编辑：" + draft.getStatus());
        }
        return draft;
    }

    private TournamentImportDraftSummaryVO toSummary(TournamentImportDraft draft) {
        TournamentImportDraftSummaryVO vo = new TournamentImportDraftSummaryVO();
        fillSummary(vo, draft);
        return vo;
    }

    private void fillSummary(TournamentImportDraftSummaryVO vo, TournamentImportDraft draft) {
        vo.setId(draft.getId());
        vo.setJobId(draft.getJobId());
        vo.setSchemaVersion(draft.getSchemaVersion());
        vo.setStatus(draft.getStatus());
        vo.setSubmittedTournamentId(draft.getSubmittedTournamentId());
        vo.setExpiresAt(format(draft.getExpiresAt()));
        vo.setUpdatedAt(format(draft.getUpdatedAt()));
    }

    private static TournamentImportMappingFailureVO toFailureVO(TournamentImportMappingFailure failure) {
        TournamentImportMappingFailureVO vo = new TournamentImportMappingFailureVO();
        vo.setId(failure.getId());
        vo.setDivisionName(failure.getDivisionName());
        vo.setRawRuleText(failure.getRawRuleText());
        vo.setNearestSuggestion(failure.getNearestSuggestion());
        vo.setResolution(failure.getResolution());
        return vo;
    }

    private static String format(LocalDateTime time) {
        return time == null ? null : time.format(DATETIME_FORMATTER);
    }
}
