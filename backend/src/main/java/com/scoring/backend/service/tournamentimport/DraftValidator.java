package com.scoring.backend.service.tournamentimport;

import com.scoring.backend.domain.dto.CreateTournamentReq;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * AI 秩序册草稿校验器（纯 Java，无 Spring/DB 依赖）。
 *
 * <p>分级口径（实施方案 §5）：blocking=提交按钮不可点，warning=可提交但计数展示；
 * 全部校验在后端复算，前端只做即时反馈。事实来源：《AI秩序册一键建赛-中间Schema-v1.0.md》§1/§2/§6.4/§8.5 +
 * 实施方案 §5 校验清单。</p>
 *
 * <p>evidence 归一化规则：去所有空白 + 全半角统一后，quote 必须能在对应解析文本中命中；
 * 未命中 ⇒ 该字段 confidence 强制降 low + warning（不阻断，实施方案 §5#5）。</p>
 *
 * <p>人工录入字段（复核页 manualFields，见 {@link ManualFields}）：仅这些路径免「必须有 evidence」与
 * evidence 锚定两项，取值域、value/confidence 一致性、名单/规则/重复等业务校验一律照旧；
 * 构造入参 manualEvidenceBasis 为空时行为与人工录入接入前逐字一致。</p>
 *
 * <p>组别排除（Schema §5.2/§8.5.7，2026-11-17 产品决策③）：excluded=true 的组别跳过全部阻断项与
 * 计数（组别名/重名/规则映射均不参与），全部组别被排除 ⇒ 新阻断 all-divisions-excluded；
 * 当草稿携带 stats 块且存在排除组别时，同步重算 stats（不计被排除组别，disagreements 同步剔除
 * 被排除组别的路径）。</p>
 */
public class DraftValidator {

    /** §2 合法的"已抽取"置信度取值 */
    private static final Set<String> EXTRACTED_CONFIDENCE = Set.of("high", "low");

    private static final int MAX_DIVISIONS = 16;

    private static final int MAX_DIVISION_NAME_LENGTH = 64;

    private static final int VOLLEYBALL_MIN_MEMBERS = 6;

    private static final int VOLLEYBALL_ON_COURT = 6;

    private static final int BADMINTON_TEAM_MIN_MEMBERS = 2;

    /** 合法出线数（创建工厂:1432） */
    private static final Set<Integer> LEGAL_QUALIFIERS = Set.of(1, 2, 4);

    private static final String MANUAL_GROUPS = "manual-groups";

    private final AnchoringTextProvider anchoring;

    /**
     * 复核页人工录入字段：键=canonical path（集合即白名单命中集），值=该字段人工编辑前的 evidence。
     * 人工字段自身只免「必须有 evidence + evidence 锚定」两项（值以人工输入为准，天生无原文出处）；
     * 但它原先借给子字段的出处从本表继承，未改的 seed / 号码 / 队长等照常校验，
     * 名单、规则、重复等业务校验一律不变。
     */
    private final Map<String, List<Draft.Evidence>> manualEvidenceBasis;

    public DraftValidator(AnchoringTextProvider anchoringTextProvider) {
        this(anchoringTextProvider, Collections.emptyMap());
    }

    public DraftValidator(AnchoringTextProvider anchoringTextProvider,
                          Map<String, List<Draft.Evidence>> manualEvidenceBasis) {
        this.anchoring = anchoringTextProvider;
        this.manualEvidenceBasis = manualEvidenceBasis == null
                ? Collections.emptyMap() : manualEvidenceBasis;
    }

    /** 该路径是否为复核页人工录入字段 */
    private boolean isManualField(String path) {
        return !manualEvidenceBasis.isEmpty() && manualEvidenceBasis.containsKey(path);
    }

    /**
     * 校验草稿，输出 blockings / warnings / confidenceDowngrades。
     * 草稿为 null 时返回单条阻断，不抛异常。
     */
    public ValidationResult validate(Draft draft) {
        ValidationResult r = new ValidationResult();
        if (draft == null) {
            r.addBlocking("draft", "missing-required", "草稿对象为空");
            return r;
        }

        checkSchemaVersion(draft, r);

        Integer sportType = wrappedValue(draft.getSportType());
        Integer participantType = wrappedValue(draft.getParticipantType());
        boolean volleyball = sportType != null && sportType == 1;
        boolean badminton = sportType != null && sportType == 0;

        // §8.5.1 缺失即阻断
        requireExtracted("sportType", draft.getSportType(), "运动类型 sportType", r);
        requireExtracted("participantType", draft.getParticipantType(), "参赛类型 participantType", r);
        requireTournamentName(draft.getTournament(), r);

        // §2 置信配对 + §3/§5#5 evidence 锚定（顶层字段）
        checkWrapped("sportType", draft.getSportType(), null, r);
        checkWrapped("participantType", draft.getParticipantType(), null, r);
        if (draft.getTournament() != null) {
            checkWrapped("tournament.name", draft.getTournament().getName(), null, r);
            checkWrapped("tournament.location", draft.getTournament().getLocation(), null, r);
        }

        // 形态内结构与名册校验（含各 ruleMapping / drawMode / groups）
        if (isFormA(participantType)) {
            validateFormA(draft, r);
        } else if (isFormB(participantType)) {
            validateFormB(draft, volleyball, badminton, r);
        }

        // §1 形态判定（排球 ⇒ 团体）
        if (volleyball && participantType != null && participantType != 1) {
            r.addBlocking("participantType", "form-conflict",
                    "排球必须为团体赛（participantType=1），草稿中为 " + participantType);
        }
        return r;
    }

    // ---------- Schema §4 版本 ----------

    private void checkSchemaVersion(Draft draft, ValidationResult r) {
        Integer v = draft.getSchemaVersion();
        if (v == null) {
            r.addBlocking("schemaVersion", "schema-version", "schemaVersion 缺失");
        } else if (v > 1) {
            r.addBlocking("schemaVersion", "schema-version",
                    "schemaVersion=" + v + " 高于当前支持的版本 1，请升级导入服务");
        }
    }

    // ---------- §8.5.1 缺失即阻断 ----------

    private void requireExtracted(String path, Draft.Wrapped<?> w, String label, ValidationResult r) {
        if (w == null || w.getValue() == null || w.getConfidence() == null) {
            r.addBlocking(path, "missing-required", label + "未抽取到（缺失即阻断，需在复核页补录）");
        }
    }

    private void requireTournamentName(Draft.TournamentBlock tournament, ValidationResult r) {
        if (tournament == null || tournament.getName() == null || tournament.getName().getValue() == null) {
            r.addBlocking("tournament.name", "missing-required", "赛事名称未抽取到（缺失即阻断）");
        }
    }

    // ---------- §2 置信配对 + 锚定 ----------

    /**
     * 校验单个包装字段的置信配对规则，并对自有 evidence 执行锚定命中检查。
     * 自有 evidence 缺失时回退到上下文 evidence（仅用于配对判定，不再重复锚定）。
     *
     * @return 该字段的生效 evidence（供子字段兜底），字段整体缺失时返回上下文 evidence
     */
    private List<Draft.Evidence> checkWrapped(String path, Draft.Wrapped<?> w,
                                              List<Draft.Evidence> contextEvidence, ValidationResult r) {
        if (w == null) {
            return contextEvidence == null ? Collections.emptyList() : contextEvidence;
        }
        String confidence = w.getConfidence();
        List<Draft.Evidence> own = w.getEvidence();
        boolean hasOwn = own != null && !own.isEmpty();
        List<Draft.Evidence> effective = hasOwn ? own : contextEvidence;

        boolean manual = isManualField(path);
        if (confidence == null) {
            // null ⇒ value=null 且 evidence=[]
            if (w.getValue() != null) {
                r.addBlocking(path, "confidence-pairing", "confidence 为 null（未抽到）时 value 必须为 null");
            }
            if (hasOwn) {
                r.addBlocking(path, "confidence-pairing", "confidence 为 null（未抽到）时 evidence 必须为空数组");
            }
        } else {
            if (!EXTRACTED_CONFIDENCE.contains(confidence)) {
                r.addBlocking(path, "confidence-pairing", "confidence 取值非法（只允许 high/low/null）：" + confidence);
            }
            if (w.getValue() == null) {
                r.addBlocking(path, "confidence-pairing", "confidence 为 " + confidence + " 时 value 不能为 null");
            }
            // 人工录入字段（复核页手填/清除）天生没有原文出处：只免"必须有 evidence"与锚定两项，
            // 取值域与 value/confidence 一致性照旧复算
            if (!manual && !hasOwn && (contextEvidence == null || contextEvidence.isEmpty())) {
                r.addBlocking(path, "confidence-pairing",
                        "confidence 为 " + confidence + " 时必须有 evidence");
            }
            if (!manual && hasOwn) {
                anchorEvidence(path, own, r);
            }
        }
        if (manual) {
            // 借用本字段出处的子字段，改用人工编辑前的 evidence 作配对基准
            List<Draft.Evidence> basis = hasOwn ? own : manualEvidenceBasis.get(path);
            return basis == null ? Collections.emptyList() : basis;
        }
        return effective == null ? Collections.emptyList() : effective;
    }

    /** 对一组自有 evidence 逐条锚定；未命中 ⇒ warning + 该字段降级（§3 规则 2） */
    private void anchorEvidence(String path, List<Draft.Evidence> evidence, ValidationResult r) {
        int missed = 0;
        for (Draft.Evidence e : evidence) {
            if (e == null) {
                missed++;
                r.addWarning(path, "anchor-miss", "evidence 条目缺失 source/ref/quote");
                continue;
            }
            String text = anchoring == null ? null
                    : anchoring.lookup(e.getSource(), e.getRef(), e.getSheet(), e.getFile());
            if (text == null || e.getQuote() == null
                    || !normalize(text).contains(normalize(e.getQuote()))) {
                missed++;
                r.addWarning(path, "anchor-miss", "锚定未命中：" + describe(e));
            }
        }
        if (missed > 0) {
            r.addConfidenceDowngrade(path, "evidence 锚定未命中（" + missed + " 条），confidence 强制降为 low");
        }
    }

    /** 形态 A 双打成员逐名锚定（Schema §5.2：原始字符串数组，锚定逐名执行，借用所属参赛方 name 的 evidence） */
    private void anchorMember(String path, String member, List<Draft.Evidence> nameEvidence, ValidationResult r) {
        // 人工补录的双打成员（divisions[i].players[j].members 整数组）没有文档出处，跳过锚定；
        // 成员数、空名、重名等名单校验照旧
        int bracket = path.lastIndexOf('[');
        if (bracket > 0 && isManualField(path.substring(0, bracket))) {
            return;
        }
        if (nameEvidence == null || nameEvidence.isEmpty() || nameEvidence.get(0) == null || member == null) {
            return;
        }
        Draft.Evidence e = nameEvidence.get(0);
        String text = anchoring == null ? null
                : anchoring.lookup(e.getSource(), e.getRef(), e.getSheet(), e.getFile());
        if (text == null || !normalize(text).contains(normalize(member))) {
            r.addWarning(path, "anchor-miss", "成员锚定未命中：" + member);
            r.addConfidenceDowngrade(path, "成员姓名锚定未命中，建议人工复核");
        }
    }

    private String describe(Draft.Evidence e) {
        String quote = e.getQuote();
        if (quote != null && quote.length() > 20) {
            quote = quote.substring(0, 20) + "…";
        }
        return e.getSource() + "#" + e.getRef() + "「" + quote + "」";
    }

    /**
     * 归一化：去所有空白 + 全半角统一（全角 ASCII 区 FF01-FF5E → 半角，全角空格 3000 → 空格后剔除）。
     */
    public static String normalize(String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == 0x3000) {
                c = ' ';
            } else if (c >= 0xFF01 && c <= 0xFF5E) {
                c = (char) (c - 0xFEE0);
            }
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\f'
                    || c == 0x00A0 || Character.isWhitespace(c)) {
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    // ---------- 形态 A（§8.5.2 + §5.2） ----------

    private void validateFormA(Draft draft, ValidationResult r) {
        if (draft.getTeams() != null && !draft.getTeams().isEmpty()) {
            r.addBlocking("teams", "form-conflict", "个人赛（participantType=0）不允许出现顶层 teams 名单");
        }

        List<Draft.DivisionDraft> divisions = draft.getDivisions();
        if (divisions == null || divisions.isEmpty()) {
            r.addBlocking("divisions", "divisions-required", "个人赛缺少 divisions 组别");
            return;
        }
        if (divisions.size() > MAX_DIVISIONS) {
            r.addBlocking("divisions", "divisions-count",
                    "组别数量超过上限 " + MAX_DIVISIONS + "：" + divisions.size());
        }

        Map<String, Integer> divisionNameCount = new LinkedHashMap<>();
        Map<String, Integer> rosterNameCount = new LinkedHashMap<>();

        // 2026-11-17 产品决策③：被排除组别的下标（不参与阻断计数与 stats）
        Set<Integer> excludedIndexes = new LinkedHashSet<>();

        for (int i = 0; i < divisions.size(); i++) {
            Draft.DivisionDraft div = divisions.get(i);
            String path = "divisions[" + i + "]";

            if (isExcluded(div)) {
                // §8.5.7：excluded=true 的组别不参与本清单任何阻断项
                //（其自身 UNMAPPABLE/名单缺陷被排除动作覆盖），也不进入重名/锚定计数
                excludedIndexes.add(i);
                continue;
            }

            // 组别名（§1 规则 3：非空、≤64 字、赛事内唯一）
            String divName = wrappedValue(div.getName());
            checkWrapped(path + ".name", div.getName(), null, r);
            if (divName == null || divName.trim().isEmpty()) {
                r.addBlocking(path + ".name", "division-name", "组别名缺失或为空");
            } else {
                if (divName.length() > MAX_DIVISION_NAME_LENGTH) {
                    r.addBlocking(path + ".name", "division-name",
                            "组别名超过 " + MAX_DIVISION_NAME_LENGTH + " 字：" + divName);
                }
                divisionNameCount.merge(divName, 1, Integer::sum);
            }

            checkWrapped(path + ".playerCount", div.getPlayerCount(), null, r);
            checkWrapped(path + ".drawMode", div.getDrawMode(), null, r);
            checkWrapped(path + ".groups", div.getGroups(), null, r);

            Integer playerCount = wrappedValue(div.getPlayerCount());
            boolean doubles = playerCount != null && playerCount == 2;

            List<Draft.PlayerDraft> players = div.getPlayers();
            if (players == null || players.size() < 2) {
                r.addBlocking(path + ".players", "players-count",
                        "组别参赛方不足 2 个（当前 " + (players == null ? 0 : players.size()) + "）");
            } else {
                for (int j = 0; j < players.size(); j++) {
                    Draft.PlayerDraft p = players.get(j);
                    String pp = path + ".players[" + j + "]";
                    List<Draft.Evidence> nameEvidence = checkWrapped(pp + ".name", p.getName(), null, r);
                    String playerName = wrappedValue(p.getName());
                    if (playerName == null || playerName.trim().isEmpty()) {
                        r.addWarning(pp + ".name", "name-blank", "参赛方姓名缺失或为空，请在复核页补全");
                    } else {
                        rosterNameCount.merge(playerName, 1, Integer::sum);
                    }
                    // 种子借用所属参赛方 name 的 evidence 兜底（种子与姓名同出处，行首数字=种子）
                    checkWrapped(pp + ".seed", p.getSeed(), nameEvidence, r);

                    if (doubles) {
                        List<String> members = p.getMembers();
                        if (members == null || members.size() != 2) {
                            r.addBlocking(pp + ".members", "members-size",
                                    "双打组合成员必须恰好 2 人（当前 " + (members == null ? 0 : members.size()) + "）");
                        } else {
                            for (int k = 0; k < members.size(); k++) {
                                anchorMember(pp + ".members[" + k + "]", members.get(k), nameEvidence, r);
                                String member = members.get(k);
                                if (member != null && !member.trim().isEmpty()) {
                                    rosterNameCount.merge(member, 1, Integer::sum);
                                }
                            }
                        }
                    }
                }
            }

            validateRuleMapping(path + ".ruleMapping", div.getRuleMapping(),
                    players == null ? 0 : players.size(),
                    effectiveDrawMode(div.getDrawMode(), div.getRuleMapping()),
                    effectiveGroups(div.getGroups(), div.getRuleMapping()), r);
        }

        // 组别名唯一（§1 规则 3）
        divisionNameCount.forEach((name, count) -> {
            if (count > 1) {
                r.addBlocking("divisions", "division-name", "组别名重复：" + name + "（" + count + " 处）");
            }
        });
        warnDuplicateNames("divisions", rosterNameCount, r);

        // §8.5.7（2026-11-17 产品决策③）：全部组别被排除 ⇒ 阻断（至少导入一个组别）
        if (!excludedIndexes.isEmpty() && excludedIndexes.size() == divisions.size()) {
            r.addBlocking("divisions", "all-divisions-excluded",
                    "全部组别均被排除（暂不导入），至少需要保留一个组别");
        }

        // stats 不计被排除组别（Schema §5.5 系统块；仅在草稿携带 stats 时重算，同步剔除其 disagreements）
        if (!excludedIndexes.isEmpty() && draft.getStats() != null) {
            recomputeStatsExcludingExcluded(draft, excludedIndexes);
        }
    }

    /** Schema §5.2（2026-11-17 产品决策③）：用户勾选「该组别暂不导入」后的排除标记（缺省 null/false） */
    private static boolean isExcluded(Draft.DivisionDraft div) {
        return div != null && Boolean.TRUE.equals(div.getExcluded());
    }

    /**
     * 重算 stats（Schema §5.5）：与抽取编排器 finish() 同口径遍历包装字段（low/null 计数），
     * 但跳过被排除组别；disagreementCount 剔除路径落在被排除组别内的条目。
     * 仅在存在排除组别且草稿携带 stats 时调用，其余场景不得改动编排器产出的 stats。
     */
    private void recomputeStatsExcludingExcluded(Draft draft, Set<Integer> excludedIndexes) {
        int[] counts = new int[2]; // [low, null]
        java.util.function.Consumer<Draft.Wrapped<?>> count = wrapped -> {
            if (wrapped == null) {
                return;
            }
            if ("low".equals(wrapped.getConfidence())) {
                counts[0]++;
            } else if (wrapped.getConfidence() == null) {
                counts[1]++;
            }
        };
        count.accept(draft.getSportType());
        count.accept(draft.getParticipantType());
        if (draft.getTournament() != null) {
            count.accept(draft.getTournament().getName());
            count.accept(draft.getTournament().getLocation());
        }
        if (draft.getDivisions() != null) {
            for (int i = 0; i < draft.getDivisions().size(); i++) {
                if (excludedIndexes.contains(i)) {
                    continue; // 被排除组别的包装字段全部不计
                }
                Draft.DivisionDraft div = draft.getDivisions().get(i);
                count.accept(div.getName());
                count.accept(div.getPlayerCount());
                count.accept(div.getDrawMode());
                count.accept(div.getGroups());
                if (div.getPlayers() != null) {
                    for (Draft.PlayerDraft p : div.getPlayers()) {
                        count.accept(p.getName());
                        count.accept(p.getSeed());
                    }
                }
                countRuleMapping(div.getRuleMapping(), count);
            }
        }
        if (draft.getTeams() != null) {
            for (Draft.TeamDraft team : draft.getTeams()) {
                count.accept(team.getName());
                count.accept(team.getSeed());
                if (team.getMembers() != null) {
                    for (Draft.TeamMemberDraft m : team.getMembers()) {
                        count.accept(m.getName());
                        count.accept(m.getJerseyNumber());
                        count.accept(m.getLibero());
                        count.accept(m.getCaptain());
                    }
                }
            }
        }
        count.accept(draft.getDrawMode());
        count.accept(draft.getGroups());
        countRuleMapping(draft.getRuleMapping(), count);

        List<Draft.Disagreement> kept = new ArrayList<>();
        if (draft.getCrossCheck() != null && draft.getCrossCheck().getDisagreements() != null) {
            for (Draft.Disagreement d : draft.getCrossCheck().getDisagreements()) {
                if (d == null || belongsToExcludedDivision(d.getPath(), excludedIndexes)) {
                    continue;
                }
                kept.add(d);
            }
        }

        Draft.Stats stats = new Draft.Stats();
        stats.setLowConfidenceCount(counts[0]);
        stats.setNullCount(counts[1]);
        stats.setDisagreementCount(kept.size());
        draft.setStats(stats);
    }

    /** disagreement 路径（如 divisions[2].players[0].name）是否落在被排除组别内 */
    private static boolean belongsToExcludedDivision(String path, Set<Integer> excludedIndexes) {
        if (path == null) {
            return false;
        }
        for (Integer i : excludedIndexes) {
            if (path.startsWith("divisions[" + i + "]")) {
                return true;
            }
        }
        return false;
    }

    /** 与抽取编排器 countRuleMapping 同口径：规则映射内的包装子字段逐个计数（status/reasons/evidence 为普通字段不计） */
    private static void countRuleMapping(Draft.RuleMappingDraft rm, java.util.function.Consumer<Draft.Wrapped<?>> count) {
        if (rm == null) {
            return;
        }
        count.accept(rm.getTournamentType());
        count.accept(rm.getKnockoutSlots());
        count.accept(rm.getKnockoutRounds());
        count.accept(rm.getQualifiersPerGroup());
        count.accept(rm.getRoundRobinRounds());
        count.accept(rm.getRankingPriorities());
        count.accept(rm.getThirdPlaceEnabled());
        count.accept(rm.getDrawMode());
        count.accept(rm.getGroups());
    }

    // ---------- 形态 B（§8.5.3 + §5.3） ----------

    private void validateFormB(Draft draft, boolean volleyball, boolean badminton, ValidationResult r) {
        if (draft.getDivisions() != null && !draft.getDivisions().isEmpty()) {
            r.addBlocking("divisions", "form-conflict", "团体赛（participantType=1）不允许出现 divisions 组别");
        }

        List<Draft.TeamDraft> teams = draft.getTeams();
        int teamCount = teams == null ? 0 : teams.size();
        if (teams == null || teamCount < 2) {
            r.addBlocking("teams", "teams-required", "团体赛队伍数量不足：至少 2 支（当前 " + teamCount + "）");
        } else {
            Map<String, Integer> rosterNameCount = new LinkedHashMap<>();
            // 号码 -> 出现该号码的队伍下标集合（跨队重复 warning 用）
            Map<Integer, Set<Integer>> jerseyTeams = new HashMap<>();

            for (int i = 0; i < teams.size(); i++) {
                Draft.TeamDraft team = teams.get(i);
                String path = "teams[" + i + "]";

                List<Draft.Evidence> nameEvidence = checkWrapped(path + ".name", team.getName(), null, r);
                String teamName = wrappedValue(team.getName());
                if (teamName == null) {
                    r.addBlocking(path + ".name", "team-name", "队伍名称未抽取到（缺失即阻断）");
                } else if (teamName.trim().isEmpty()) {
                    r.addWarning(path + ".name", "name-blank", "队伍名称为空，请在复核页补全");
                }
                checkWrapped(path + ".seed", team.getSeed(), nameEvidence, r);

                List<Draft.TeamMemberDraft> members = team.getMembers();
                int memberCount = members == null ? 0 : members.size();
                int captainCount = 0;
                Set<Integer> jerseySeen = new HashSet<>();

                if (members != null) {
                    for (int j = 0; j < members.size(); j++) {
                        Draft.TeamMemberDraft m = members.get(j);
                        String mp = path + ".members[" + j + "]";

                        List<Draft.Evidence> mNameEvidence = checkWrapped(mp + ".name", m.getName(), null, r);
                        String mName = wrappedValue(m.getName());
                        if (mName == null || mName.trim().isEmpty()) {
                            r.addWarning(mp + ".name", "name-blank", "队员姓名缺失或为空，请在复核页补全");
                        } else {
                            rosterNameCount.merge(mName, 1, Integer::sum);
                        }

                        // 队长（两种运动都必填，每队恰 1 名；null 视同 false）
                        Boolean captain = wrappedValue(m.getCaptain());
                        checkWrapped(mp + ".captain", m.getCaptain(), mNameEvidence, r);
                        if (Boolean.TRUE.equals(captain)) {
                            captainCount++;
                        }

                        Integer jersey = wrappedValue(m.getJerseyNumber());
                        checkWrapped(mp + ".jerseyNumber", m.getJerseyNumber(), mNameEvidence, r);
                        Boolean libero = wrappedValue(m.getLibero());
                        checkWrapped(mp + ".libero", m.getLibero(), mNameEvidence, r);

                        if (volleyball) {
                            if (jersey == null) {
                                r.addBlocking(mp + ".jerseyNumber", "jersey-number", "排球队员号码缺失");
                            } else if (jersey <= 0) {
                                r.addBlocking(mp + ".jerseyNumber", "jersey-number",
                                        "排球队员号码必须为正整数：" + jersey);
                            } else if (!jerseySeen.add(jersey)) {
                                r.addBlocking(mp + ".jerseyNumber", "jersey-number",
                                        "队内号码重复：" + jersey + "（" + mName + "）");
                            } else {
                                jerseyTeams.computeIfAbsent(jersey, k -> new HashSet<>()).add(i);
                            }
                        } else if (badminton) {
                            // 羽毛球形态：号码/自由人必须为 null，抽了即 warning（后端强制丢弃）
                            if (jersey != null) {
                                r.addWarning(mp + ".jerseyNumber", "badminton-jersey",
                                        "羽毛球团体不需要号码，后端将忽略该值：" + jersey);
                            }
                            if (Boolean.TRUE.equals(libero)) {
                                r.addWarning(mp + ".libero", "badminton-libero",
                                        "羽毛球团体不需要自由人标注，后端将忽略该值：" + mName);
                            }
                        }
                    }
                }

                // 队长恰 1 名（§8.5.3）
                if (captainCount == 0) {
                    r.addBlocking(path, "captain-count", "队伍缺少队长：请在复核页点选 1 名队长（不自动指定）");
                } else if (captainCount > 1) {
                    r.addBlocking(path, "captain-count", "队伍队长超过 1 名（" + captainCount + "），请在复核页收敛为 1 名");
                }

                // 人数（§8.5.3）
                if (volleyball) {
                    if (memberCount < VOLLEYBALL_MIN_MEMBERS) {
                        r.addBlocking(path, "team-size",
                                "排球每队至少 " + VOLLEYBALL_MIN_MEMBERS + " 人（当前 " + memberCount + "）");
                    } else if (memberCount > VOLLEYBALL_ON_COURT) {
                        r.addWarning(path, "roster-size-hint",
                                "排球上场人数为 " + VOLLEYBALL_ON_COURT + "，名册 " + memberCount + " 人，请复核是否为替补/误录");
                    }
                } else if (badminton && memberCount < BADMINTON_TEAM_MIN_MEMBERS) {
                    r.addBlocking(path, "team-size",
                            "羽毛球团体每队至少 " + BADMINTON_TEAM_MIN_MEMBERS + " 人（当前 " + memberCount + "）");
                }
            }

            // 跨队号码重复（实施方案 §5#6：队内唯一 blocking，跨队重复 warning）
            jerseyTeams.forEach((jersey, teamIdxs) -> {
                if (teamIdxs.size() > 1) {
                    r.addWarning("teams", "jersey-cross-team",
                            "号码 " + jersey + " 在 " + teamIdxs.size() + " 支队伍中重复出现，请复核");
                }
            });
            warnDuplicateNames("teams", rosterNameCount, r);
        }

        // 顶层包装字段 + 顶层规则映射
        checkWrapped("drawMode", draft.getDrawMode(), null, r);
        checkWrapped("groups", draft.getGroups(), null, r);
        validateRuleMapping("ruleMapping", draft.getRuleMapping(), teamCount,
                effectiveDrawMode(draft.getDrawMode(), draft.getRuleMapping()),
                effectiveGroups(draft.getGroups(), draft.getRuleMapping()), r);
    }

    // ---------- 规则映射（§5.4 / §6 / 实施方案 §5#1/#4） ----------

    private void validateRuleMapping(String path, Draft.RuleMappingDraft rm, int participants,
                                     String drawMode, List<List<Integer>> groups, ValidationResult r) {
        if (rm == null) {
            r.addBlocking(path, "tournament-type-required", "缺少规则映射（ruleMapping）");
            return;
        }

        // status 三态（§8.5.4：status ≠ "OK" 阻断；≠OK 时 unmappableReasons 必填）
        String status = rm.getStatus();
        if (status == null || !"OK".equals(status)) {
            r.addBlocking(path + ".status", "status-not-ok",
                    "规则映射状态非 OK（" + status + "），须人工处理完才能提交");
            if (rm.getUnmappableReasons() == null || rm.getUnmappableReasons().isEmpty()) {
                r.addBlocking(path + ".unmappableReasons", "unmappable-reasons",
                        "status 非 OK 时必须给出 unmappableReasons 说明");
            }
        }

        // 共用 evidence 锚定（§3 规则 3：规则文字成段出现，不逐子项锚定）
        anchorEvidence(path + ".evidence", rm.getEvidence() == null ? Collections.emptyList() : rm.getEvidence(), r);

        // 子字段配对/锚定：无自有 evidence 时共用 ruleMapping 级 evidence
        List<Draft.Evidence> shared = rm.getEvidence();
        checkWrapped(path + ".tournamentType", rm.getTournamentType(), shared, r);
        checkWrapped(path + ".knockoutSlots", rm.getKnockoutSlots(), shared, r);
        checkWrapped(path + ".knockoutRounds", rm.getKnockoutRounds(), shared, r);
        checkWrapped(path + ".qualifiersPerGroup", rm.getQualifiersPerGroup(), shared, r);
        checkWrapped(path + ".roundRobinRounds", rm.getRoundRobinRounds(), shared, r);
        checkWrapped(path + ".rankingPriorities", rm.getRankingPriorities(), shared, r);
        checkWrapped(path + ".thirdPlaceEnabled", rm.getThirdPlaceEnabled(), shared, r);
        checkWrapped(path + ".drawMode", rm.getDrawMode(), shared, r);
        checkWrapped(path + ".groups", rm.getGroups(), shared, r);

        Integer type = wrappedValue(rm.getTournamentType());
        if (type == null) {
            r.addBlocking(path + ".tournamentType", "tournament-type-required", "赛制类型（tournamentType）未抽取到");
            return;
        }

        // 实施方案 §5#4：knockoutSlots 为 2 的幂；qualifiersPerGroup 合法且与签位/组数吻合
        Integer slots = wrappedValue(rm.getKnockoutSlots());
        Integer qualifiers = wrappedValue(rm.getQualifiersPerGroup());
        if (slots != null && type == 1) {
            boolean powerOfTwo = slots >= 2 && (slots & (slots - 1)) == 0;
            if (!powerOfTwo) {
                r.addBlocking(path + ".knockoutSlots", "knockout-slots",
                        "淘汰签位必须是 2 的幂且 ≥2：" + slots);
            } else if (participants >= 2 && slots > participants) {
                r.addBlocking(path + ".knockoutSlots", "knockout-slots",
                        "淘汰签位不能超过参赛方数：" + slots + " > " + participants);
            }
        }
        if (qualifiers != null) {
            if (!LEGAL_QUALIFIERS.contains(qualifiers)) {
                r.addBlocking(path + ".qualifiersPerGroup", "knockout-slots",
                        "每小组出线数只能为 1/2/4：" + qualifiers);
            } else if (type == 1 && slots != null && slots % qualifiers != 0) {
                r.addBlocking(path + ".qualifiersPerGroup", "knockout-slots",
                        "签位数必须被出线数整除：" + slots + " % " + qualifiers + " != 0");
            } else if (type == 1 && slots != null && groups != null && !groups.isEmpty()
                    && groups.size() * qualifiers > slots) {
                r.addBlocking(path + ".qualifiersPerGroup", "knockout-slots",
                        "出线数×组数不能超过签位数：" + qualifiers + "×" + groups.size() + " > " + slots);
            }
        }

        checkRoundRulesCoverage(path, rm, type, participants, r);
        checkGroupsScope(path, drawMode, groups, participants, r);
    }

    /** 实施方案 §5#1 + Schema §6.4：分轮规则启用时，作用域须恰好等于期望集合（全覆盖、不重不漏） */
    private void checkRoundRulesCoverage(String path, Draft.RuleMappingDraft rm, Integer type,
                                         int participants, ValidationResult r) {
        List<CreateTournamentReq.RoundRuleConfig> roundRules = rm.getRoundRules();
        if (roundRules == null || roundRules.isEmpty()) {
            return; // 未启用：roundRuleEnabled 推导为 false，type0 的覆盖校验只在启用时执行
        }
        if (type == null) {
            return; // 已另行阻断
        }
        if (type == 2) {
            r.addBlocking(path + ".roundRules", "round-rules-coverage", "循环赛（type=2）不支持分轮规则");
            return;
        }
        if (type != 0 && type != 1) {
            r.addBlocking(path + ".roundRules", "round-rules-coverage", "非法赛制类型：" + type);
            return;
        }

        // 期望作用域集合（§6.4）：小组赛恒为 (0,0)；淘汰轮 (1,N)，N=1..log2(容量)
        Set<String> expected = new TreeSet<>();
        if (type == 1) {
            Integer slots = wrappedValue(rm.getKnockoutSlots());
            if (slots == null) {
                slots = 8; // §8.1 缺省 8
            }
            if (slots < 2 || (slots & (slots - 1)) != 0) {
                r.addBlocking(path + ".roundRules", "round-rules-coverage",
                        "淘汰签位非法（" + slots + "），无法推定期望的分轮覆盖");
                return;
            }
            expected.add("0:0");
            for (int i = 1; i <= Integer.numberOfTrailingZeros(slots); i++) {
                expected.add("1:" + i);
            }
        } else {
            Integer rounds = wrappedValue(rm.getKnockoutRounds());
            if (rounds == null) {
                if (participants >= 2) {
                    rounds = ceilLog2(participants); // 人数向上取幂
                } else {
                    r.addBlocking(path + ".roundRules", "round-rules-coverage",
                            "纯淘汰赛缺少 knockoutRounds 且无法按人数推定覆盖范围");
                    return;
                }
            }
            for (int i = 1; i <= rounds; i++) {
                expected.add("1:" + i);
            }
        }

        Set<String> seen = new HashSet<>();
        for (int i = 0; i < roundRules.size(); i++) {
            CreateTournamentReq.RoundRuleConfig rr = roundRules.get(i);
            String ip = path + ".roundRules[" + i + "]";
            if (rr == null || rr.getStageType() == null) {
                r.addBlocking(ip, "round-rules-coverage", "分轮规则缺少 stageType");
                continue;
            }
            int stageType = rr.getStageType();
            Integer roundNum = rr.getRoundNum();
            if (stageType == 0 && (roundNum == null || roundNum != 0)) {
                r.addBlocking(ip, "round-rules-coverage", "小组赛作用域必须为 (stageType=0, roundNum=0)");
                continue;
            }
            if (stageType == 1 && (roundNum == null || roundNum < 1)) {
                r.addBlocking(ip, "round-rules-coverage", "淘汰轮 roundNum 必须从 1 开始");
                continue;
            }
            if (stageType != 0 && stageType != 1) {
                r.addBlocking(ip, "round-rules-coverage", "非法 stageType：" + stageType);
                continue;
            }
            if (rr.getRule() == null) {
                r.addBlocking(ip, "round-rules-coverage", "分轮规则缺少 rule 计分配置");
                continue;
            }
            String key = stageType + ":" + roundNum;
            if (!seen.add(key)) {
                r.addBlocking(ip, "round-rules-coverage", "分轮作用域重复：" + key);
            }
        }
        for (String key : expected) {
            if (!seen.contains(key)) {
                r.addBlocking(path + ".roundRules", "round-rules-coverage", "分轮作用域缺失：" + key);
            }
        }
        for (String key : seen) {
            if (!expected.contains(key)) {
                r.addBlocking(path + ".roundRules", "round-rules-coverage", "多余的分轮作用域：" + key);
            }
        }
    }

    /** 实施方案 §5#3：manual-groups 下标 ∈ [0, 参赛方数)，不重不漏全覆盖 */
    private void checkGroupsScope(String path, String drawMode, List<List<Integer>> groups,
                                  int participants, ValidationResult r) {
        if (!MANUAL_GROUPS.equals(drawMode)) {
            return;
        }
        if (groups == null || groups.isEmpty()) {
            r.addBlocking(path + ".groups", "groups-scope", "手写分组（manual-groups）缺少 groups 数据");
            return;
        }
        Set<Integer> seen = new HashSet<>();
        for (int gi = 0; gi < groups.size(); gi++) {
            List<Integer> group = groups.get(gi);
            String gp = path + ".groups[" + gi + "]";
            if (group == null || group.isEmpty()) {
                r.addBlocking(gp, "groups-scope", "分组为空");
                continue;
            }
            for (int idx = 0; idx < group.size(); idx++) {
                Integer member = group.get(idx);
                if (member == null) {
                    r.addBlocking(gp + "[" + idx + "]", "groups-scope", "分组下标缺失");
                } else if (member < 0 || member >= participants) {
                    r.addBlocking(gp + "[" + idx + "]", "groups-scope",
                            "分组下标越界：" + member + "（参赛方数 " + participants + "）");
                } else if (!seen.add(member)) {
                    r.addBlocking(gp + "[" + idx + "]", "groups-scope", "分组下标重复：" + member);
                }
            }
        }
        if (seen.size() < participants) {
            r.addBlocking(path + ".groups", "groups-scope",
                    "手写分组未全覆盖：" + seen.size() + "/" + participants);
        }
    }

    // ---------- 辅助 ----------

    private void warnDuplicateNames(String scopePath, Map<String, Integer> rosterNameCount, ValidationResult r) {
        rosterNameCount.forEach((name, count) -> {
            if (count > 1) {
                r.addWarning(scopePath, "name-duplicate", "全名单重名：" + name + "（" + count + " 处），请人工确认");
            }
        });
    }

    private static String effectiveDrawMode(Draft.Wrapped<String> outer, Draft.RuleMappingDraft rm) {
        String v = outer == null ? null : outer.getValue();
        if (v != null) {
            return v;
        }
        return rm == null || rm.getDrawMode() == null ? null : rm.getDrawMode().getValue();
    }

    private static List<List<Integer>> effectiveGroups(Draft.Wrapped<List<List<Integer>>> outer,
                                                       Draft.RuleMappingDraft rm) {
        if (outer != null && outer.getValue() != null) {
            return outer.getValue();
        }
        return rm == null || rm.getGroups() == null ? null : rm.getGroups().getValue();
    }

    private static <T> T wrappedValue(Draft.Wrapped<T> w) {
        return w == null ? null : w.getValue();
    }

    private static boolean isFormA(Integer participantType) {
        return participantType != null && participantType == 0;
    }

    private static boolean isFormB(Integer participantType) {
        return participantType != null && participantType == 1;
    }

    /** 最小 r 使 2^r >= n */
    private static int ceilLog2(int n) {
        int r = 0;
        while ((1 << r) < n) {
            r++;
        }
        return r;
    }
}
