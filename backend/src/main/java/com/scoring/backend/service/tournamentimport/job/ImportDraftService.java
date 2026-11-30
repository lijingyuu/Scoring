package com.scoring.backend.service.tournamentimport.job;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import com.scoring.backend.service.tournamentimport.ManualFields;
import com.scoring.backend.service.tournamentimport.MapAnchoringTextProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 导入草稿复核服务：列表 / 详情 / 增量保存 / 提交建赛。
 *
 * <p>权限沿用项目惯例：草稿不存在 → 400「草稿不存在」；存在但属他人 → 403。
 * 仅 EDITING 状态可保存与提交（保存同样走 status='EDITING' 条件更新，与提交 CAS 互斥）；
 * 人工录入字段（manualFields）随保存落 manual_fields_json 并在提交时生效；
 * 提交时 PENDING 的映射失败项必须先处理完——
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
        vo.setManualFields(manualFieldsForVO(draft));
        return vo;
    }

    /**
     * 复核页增量保存（前端 debounce 调用），整份覆盖 draft_json，状态必须为 EDITING。
     *
     * <p>两种请求体都接受（旧调用零改动）：</p>
     * <ol>
     *   <li>raw Draft：请求体即中间 Schema 草稿（历史契约）。已登记的人工字段必须仍与草稿同值，
     *       否则 400；不改动 manual_fields_json。</li>
     *   <li>review envelope：<code>{draft: 同 raw, manualFields: {"&lt;canonical path&gt;":
     *       {value, original?}}}</code>。人工路径由服务端改写成规范
     *       {value, confidence: value==null?null:'high', evidence: []}（客户端塞的 evidence 一律丢弃），
     *       元数据落 manual_fields_json；本次未列出的路径即"不再人工"，删/移行后由前端同步路径。</li>
     * </ol>
     *
     * <p>原子性：落库走 UPDATE ... WHERE id AND user_id AND status='EDITING'，影响行≠1 即
     * 提交已在途/已完成，直接拒绝，避免边提交边写入。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveDraft(String userId, long draftId, JsonNode body) {
        TournamentImportDraft draft = requireEditable(userId, draftId);
        if (body == null || !body.isObject()) {
            throw new IllegalArgumentException("草稿内容必须是 JSON 对象");
        }
        JsonNode draftNode = body;
        JsonNode manualNode = null;
        if (body.has("draft")) {
            Set<String> keys = new LinkedHashSet<>();
            body.fieldNames().forEachRemaining(keys::add);
            keys.remove("draft");
            keys.remove("manualFields");
            if (!keys.isEmpty()) {
                throw new IllegalArgumentException("请求体含未知字段（人工录入信封只支持 draft / manualFields）：" + keys);
            }
            draftNode = body.get("draft");
            manualNode = body.get("manualFields");
        }
        validateShape(draftNode);

        String draftJson;
        String manualFieldsJson = null;
        if (manualNode == null) {
            ManualFields.assertConsistent(draftNode, ManualFields.parse(manualFieldsNode(draft)));
            draftJson = draftNode.toString();
        } else {
            if (!draftNode.isObject()) {
                throw new IllegalArgumentException("draft 必须是 JSON 对象");
            }
            ObjectNode root = (ObjectNode) draftNode;
            Map<String, ManualFields.Entry> merged = ManualFields.applyAndMerge(root,
                    ManualFields.parse(manualNode),
                    ManualFields.parse(manualFieldsNode(draft)),
                    draftTreeOrNull(draft));
            draftJson = root.toString();
            manualFieldsJson = ManualFields.toJson(merged).toString();
        }

        TournamentImportDraft patch = new TournamentImportDraft();
        JsonNode schemaVersion = draftNode.get("schemaVersion");
        if (schemaVersion != null && schemaVersion.isInt()) {
            patch.setSchemaVersion(schemaVersion.asInt());
        }
        patch.setDraftJson(draftJson);
        patch.setManualFieldsJson(manualFieldsJson);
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
     * 形状校验（W1-shape）：按中间 Schema 反序列化一次，脏形状（如裸值被包进 wrapper：
     * ruleMapping.rule.bestOf.value）在保存阶段即 400，避免持久化到提交才炸。
     * 严格模式：未知字段视为形状错误（Spring 默认忽略未知字段，会放过 wrapper 误用）。
     */
    private void validateShape(JsonNode draftNode) {
        try {
            objectMapper.readerFor(Draft.class)
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(draftNode.toString());
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("草稿内容结构不符合中间 Schema：字段 " + jsonPathOf(e)
                    + "（" + e.getOriginalMessage() + "）", e);
        }
    }

    /** manual_fields_json → 声明树；NULL/空即无人工字段，损坏视同草稿损坏 */
    private JsonNode manualFieldsNode(TournamentImportDraft draft) {
        String json = draft.getManualFieldsJson();
        if (StrUtil.isBlank(json)) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            return node == null || node.isNull() ? null : node;
        } catch (Exception e) {
            throw new IllegalStateException("人工字段元数据已损坏，请重新发起解析", e);
        }
    }

    /** 详情回显用：保持落库顺序，值即 {value, original}；缺省空 map */
    private Map<String, JsonNode> manualFieldsForVO(TournamentImportDraft draft) {
        JsonNode node = manualFieldsNode(draft);
        Map<String, JsonNode> result = new LinkedHashMap<>();
        if (node == null || !node.isObject()) {
            return result;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            result.put(field.getKey(), field.getValue());
        }
        return result;
    }

    /**
     * 人工字段的出处基准表（提交时喂给校验器）：键=白名单路径（集合即"免置信配对 + 免 evidence 锚定"
     * 的范围），值=该字段人工编辑前的 evidence。
     *
     * <p>之所以要带 evidence 而不是只给一个路径集合：形态 A 的 seed、形态 B 的号码/队长/自由人都靠
     * 所属姓名的 evidence 兜底配对，姓名一旦被改成人工（evidence 置空）而未改的号码就会凭空变成
     * "high 却无出处"的阻断项。这里把编辑前的出处继续借给未改动的子字段，业务校验范围不因人工而扩大。</p>
     */
    private Map<String, List<Draft.Evidence>> manualEvidenceBasis(TournamentImportDraft draft) {
        JsonNode node = manualFieldsNode(draft);
        Map<String, List<Draft.Evidence>> basis = new LinkedHashMap<>();
        if (node == null || !node.isObject()) {
            return basis;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            JsonNode evidence = field.getValue() == null
                    ? null : field.getValue().path("original").path("evidence");
            List<Draft.Evidence> parsed = evidence != null && evidence.isArray() && !evidence.isEmpty()
                    ? toEvidenceList(evidence) : List.of();
            basis.put(field.getKey(), parsed);
        }
        return basis;
    }

    /** original 快照来源是服务端已校验过的草稿节点；解析失败按"无基准"降级，不影响免锚定判定 */
    private List<Draft.Evidence> toEvidenceList(JsonNode evidence) {
        try {
            return objectMapper.convertValue(evidence, new TypeReference<List<Draft.Evidence>>() {
            });
        } catch (IllegalArgumentException e) {
            return List.of();
        }
    }

    /** 上次持久化的草稿树（original 推定与验真依据）；不可用时返回 null，由 ManualFields 退回客户端值 */
    private JsonNode draftTreeOrNull(TournamentImportDraft draft) {
        try {
            JsonNode node = objectMapper.readTree(draft.getDraftJson());
            return node != null && node.isObject() ? node : null;
        } catch (Exception e) {
            return null;
        }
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
     * 影响行≠1 说明另一请求已在提交或已提交，直接拒绝。抢占成功后改用锁定读取最新草稿内容
     * （普通 SELECT 在 RR 下读的是事务快照，可能早于并发保存），终态回写同样只动状态列，
     * 不会把 draft_json / manual_fields_json 覆成旧值。建赛与状态回填同事务，
     * 任一步失败整体回滚（SUBMITTING 回到 EDITING），下次可重试自愈。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submit(String userId, long draftId, DraftConverter.SubmitOptions options) {
        // 鉴权读（不存在 400 / 越权 403 语义不变），内容一律以 CAS 之后的锁定读为准：
        // 抢占前若有一次并发保存落地，读旧快照会把刚保存的草稿提交掉
        requireOwned(userId, draftId);
        claimForSubmit(draftId, userId);
        // CAS 已持有本行写锁，此处锁定读拿到的就是最新已提交内容（含并发保存后的 draft_json 与元数据）
        TournamentImportDraft draft = lockOwned(userId, draftId);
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
        // 人工录入字段（manual_fields_json）：仅这些路径免配对出处/姓名锚定，名单/规则/重复等校验照旧
        DraftConverter converter = new DraftConverter(new MapAnchoringTextProvider(), manualEvidenceBasis(draft));
        var req = converter.convert(parsed, options == null ? new DraftConverter.SubmitOptions() : options);

        String tournamentId = tournamentService.createTournament(userId, req);
        // 终态只回填状态与赛事 id 两列：绝不写回整份实体，否则会把 CAS 之后落地的
        // draft_json / manual_fields_json 覆成抢占前读到的旧快照
        TournamentImportDraft finalize = new TournamentImportDraft();
        finalize.setStatus(TournamentImportDraft.STATUS_SUBMITTED);
        finalize.setSubmittedTournamentId(tournamentId);
        finalize.setUpdatedAt(LocalDateTime.now());
        int finalized = draftMapper.update(finalize, new QueryWrapper<TournamentImportDraft>()
                .eq("id", draftId)
                .eq("user_id", userId)
                .eq("status", TournamentImportDraft.STATUS_SUBMITTING));
        if (finalized != 1) {
            throw new IllegalStateException("草稿状态已变更，提交未落库，请刷新后重试");
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("draftId", draft.getId());
        data.put("tournamentId", tournamentId);
        data.put("status", TournamentImportDraft.STATUS_SUBMITTED);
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

    /**
     * 保存入口的可编辑校验：行锁读（SELECT ... FOR UPDATE）。
     * 人工字段的 original 推定/验真要吃上次持久化内容，读旧快照会把元数据推回历史状态，
     * 因此这里必须与提交、与其他保存串行；锁在事务提交时释放。
     */
    private TournamentImportDraft requireEditable(String userId, long draftId) {
        TournamentImportDraft draft = lockOwned(userId, draftId);
        if (!TournamentImportDraft.STATUS_EDITING.equals(draft.getStatus())) {
            throw new IllegalArgumentException("草稿当前状态不可编辑：" + draft.getStatus());
        }
        return draft;
    }

    /** 归属校验 + 锁定读当前行（MySQL RR 下普通 SELECT 走事务快照，锁定读才保证读到最新已提交内容） */
    private TournamentImportDraft lockOwned(String userId, long draftId) {
        List<TournamentImportDraft> rows = draftMapper.selectList(new QueryWrapper<TournamentImportDraft>()
                .eq("id", draftId)
                .last("FOR UPDATE"));
        if (rows == null || rows.isEmpty()) {
            throw new IllegalArgumentException("草稿不存在");
        }
        TournamentImportDraft draft = rows.get(0);
        if (!StrUtil.equals(userId, draft.getUserId())) {
            throw new ForbiddenException("仅本人可访问该草稿");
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
        vo.setDisplayName(resolveDisplayName(draft));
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

    /**
     * 草稿清单标题：取已存 draft_json 的 tournament.name.value，无值回退 meta.fileName，均无则 null，
     * 这样运营在清单里看到的是赛事名而不是编号。只用赛事级字段（个人/队名等名册字段不进标题）；
     * draft_json 是列表本来就已加载的列，不再额外查库。内容损坏时静默给 null——清单展示不该因为
     * 单份脏草稿整体报错，详情接口另有显式的"草稿数据已损坏"。
     */
    private String resolveDisplayName(TournamentImportDraft draft) {
        if (StrUtil.isBlank(draft.getDraftJson())) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(draft.getDraftJson());
            String tournamentName = textualValue(root.path("tournament").path("name").path("value"));
            if (tournamentName != null) {
                return tournamentName;
            }
            return textualValue(root.path("meta").path("fileName"));
        } catch (Exception e) {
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

    private static String format(LocalDateTime time) {
        return time == null ? null : time.format(DATETIME_FORMATTER);
    }
}
