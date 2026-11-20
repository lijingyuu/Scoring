package com.scoring.backend.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * expected.json / draft.json 加载器，统一装载为 {@link EvalModel.Side}。
 *
 * <p>expected：Schema §9 同形投影（AI 抽取字段只留 .value；系统默认已由标注者按 §8.1 填；
 * 无 meta/crossCheck/stats）。draft：包装对象 {value, confidence, evidence}。
 *
 * <p>默认值补齐对两侧都执行（幂等：只填 null/缺省，不覆盖已填值）——既容忍 expected 中
 * 未填默认值的标注，也保证 draft 与 expected 在同一投影口径下比较：
 * "转换器兜底后的产物 vs 人工期望"，避免「未抽取但 §8.1 会兜底」被误计为错误。
 */
public final class DraftExpectedLoader {

    public static final String HIGH = "high";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** ruleMapping.rule（RuleConfig 同形）的 7 个子字段，§6.3。 */
    public static final List<String> RULE_CONFIG_FIELDS = List.of(
            "bestOf", "gamesToWin", "pointsToWin", "decidingPointsToWin",
            "enableDeuce", "capPoint", "forceFullGames");

    private DraftExpectedLoader() {
    }

    // ---------- 入口 ----------

    public static EvalModel.Side loadExpected(Path file) {
        return loadExpected(readTree(file));
    }

    public static EvalModel.Side loadDraft(Path file) {
        return loadDraft(readTree(file));
    }

    public static EvalModel.Side loadExpected(InputStream in) {
        return loadExpected(readTree(in));
    }

    public static EvalModel.Side loadDraft(InputStream in) {
        return loadDraft(readTree(in));
    }

    public static EvalModel.Side loadExpected(JsonNode root) {
        return toSide(root, false);
    }

    public static EvalModel.Side loadDraft(JsonNode root) {
        return toSide(root, true);
    }

    // ---------- 解析 ----------

    private static EvalModel.Side toSide(JsonNode root, boolean wrapped) {
        EvalModel.Side s = new EvalModel.Side();
        s.sportType = slot(root, "sportType", wrapped);
        s.participantType = slot(root, "participantType", wrapped);
        JsonNode t = root.get("tournament");
        s.tournamentName = slot(t, "name", wrapped);
        s.tournamentLocation = slot(t, "location", wrapped);
        for (JsonNode d : arrayNodes(root.get("divisions"))) {
            s.divisions.add(division(d, wrapped));
        }
        for (JsonNode tm : arrayNodes(root.get("teams"))) {
            s.teams.add(team(tm, wrapped));
        }
        JsonNode rmNode = root.get("ruleMapping");
        s.topRuleMapping = ruleMapping(rmNode, wrapped);
        // Schema §10 勘误：drawMode/groups 规范位置=顶层（形态 B），ruleMapping 内嵌属示例排版失误；
        // 兼容双读，但优先级统一为「顶层优先，ruleMapping 兜底」
        s.topDrawMode = slotOf(pick(root, "drawMode", rmNode), wrapped);
        s.topGroups = slotOf(pick(root, "groups", rmNode), wrapped);
        if (s.topRuleMapping != null) {
            s.topRuleMapping.drawMode = s.topDrawMode;
            s.topRuleMapping.groups = s.topGroups;
        }
        applyDefaults(s);
        return s;
    }

    private static EvalModel.DivisionSpec division(JsonNode d, boolean wrapped) {
        EvalModel.DivisionSpec spec = new EvalModel.DivisionSpec();
        spec.name = slot(d, "name", wrapped);
        spec.playerCount = slot(d, "playerCount", wrapped);
        JsonNode rmNode = d.get("ruleMapping");
        spec.ruleMapping = ruleMapping(rmNode, wrapped);
        // Schema §10 勘误：drawMode/groups 规范位置=组别级（形态 A）；兼容双读，
        // 优先级统一为「组别优先，ruleMapping 兜底」
        spec.drawMode = slotOf(pick(d, "drawMode", rmNode), wrapped);
        if (spec.ruleMapping != null) {
            spec.ruleMapping.drawMode = spec.drawMode;
            spec.ruleMapping.groups = slotOf(pick(d, "groups", rmNode), wrapped);
        }
        for (JsonNode p : arrayNodes(d.get("players"))) {
            EvalModel.PlayerSpec ps = new EvalModel.PlayerSpec();
            ps.name = slot(p, "name", wrapped);
            ps.seed = slot(p, "seed", wrapped);
            JsonNode mem = p.get("members");
            ps.members = mem == null || mem.isNull() ? null : mem;
            spec.players.add(ps);
        }
        return spec;
    }

    private static EvalModel.TeamSpec team(JsonNode tm, boolean wrapped) {
        EvalModel.TeamSpec spec = new EvalModel.TeamSpec();
        spec.name = normalizeTeamName(slot(tm, "name", wrapped));
        spec.seed = slot(tm, "seed", wrapped);
        for (JsonNode m : arrayNodes(tm.get("members"))) {
            EvalModel.MemberSpec ms = new EvalModel.MemberSpec();
            ms.name = slot(m, "name", wrapped);
            ms.jerseyNumber = slot(m, "jerseyNumber", wrapped);
            ms.libero = slot(m, "libero", wrapped);
            ms.captain = slot(m, "captain", wrapped);
            spec.members.add(ms);
        }
        return spec;
    }

    private static EvalModel.RuleMappingSpec ruleMapping(JsonNode rm, boolean wrapped) {
        if (rm == null || !rm.isObject()) {
            return null;
        }
        EvalModel.RuleMappingSpec r = new EvalModel.RuleMappingSpec();
        r.tournamentType = slot(rm, "tournamentType", wrapped);
        r.knockoutSlots = slot(rm, "knockoutSlots", wrapped);
        r.knockoutRounds = slot(rm, "knockoutRounds", wrapped);
        r.qualifiersPerGroup = slot(rm, "qualifiersPerGroup", wrapped);
        r.roundRobinRounds = slot(rm, "roundRobinRounds", wrapped);
        r.rankingPriorities = slot(rm, "rankingPriorities", wrapped);
        r.thirdPlaceEnabled = slot(rm, "thirdPlaceEnabled", wrapped);
        r.drawMode = slot(rm, "drawMode", wrapped);
        r.groups = slot(rm, "groups", wrapped);
        JsonNode rr = rm.get("roundRules");
        r.roundRules = rr == null || rr.isNull() ? null : rr;
        JsonNode rule = rm.get("rule");
        if (rule != null && rule.isObject()) {
            for (String key : RULE_CONFIG_FIELDS) {
                r.rule.put(key, rawSlot(rule.get(key)));
            }
        }
        return r;
    }

    /**
     * rule（RuleConfig 同形，§5.4 raw object）子字段无独立 {value, confidence} 包装（§3 规则 3：
     * 整块共用 ruleMapping 级 evidence），两侧均按原始值读取，confidence 记 null（错计 flagged 不计静默）。
     */
    private static EvalModel.Slot rawSlot(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return EvalModel.Slot.of(null, null);
        }
        return EvalModel.Slot.of(node, null);
    }

    /**
     * 读取包装/平铺字段。wrapped=false（expected）时缺省视为 Slot(null, HIGH)；
     * wrapped=true（draft）时遵循 §2 硬配对：value 缺失 ⇒ confidence 按 null（未抽到）。
     */
    /** 位置选择（§10 勘误）：canonical 字段存在（非 JSON null/缺省）则取之，否则回退 fallback。 */
    private static JsonNode pick(JsonNode canonicalParent, String field, JsonNode fallbackParent) {
        JsonNode c = canonicalParent == null ? null : canonicalParent.get(field);
        if (c != null && !c.isNull() && !c.isMissingNode()) {
            return c;
        }
        return fallbackParent == null ? null : fallbackParent.get(field);
    }

    private static EvalModel.Slot slot(JsonNode parent, String field, boolean wrapped) {
        return slotOf(parent == null ? null : parent.get(field), wrapped);
    }

    private static EvalModel.Slot slotOf(JsonNode f, boolean wrapped) {
        if (f == null || f.isNull() || f.isMissingNode()) {
            return EvalModel.Slot.of(null, wrapped ? null : HIGH);
        }
        if (!wrapped) {
            return EvalModel.Slot.of(f, HIGH);
        }
        JsonNode v = f.get("value");
        JsonNode c = f.get("confidence");
        if (v == null || v.isNull()) {
            return EvalModel.Slot.of(null, null);
        }
        String conf = c == null || c.isNull() ? null : c.asText();
        return EvalModel.Slot.of(v, conf);
    }

    /**
     * 队名比较归一（G2b 镜像先例，仅投影比较、不写回 expected.json / 不改 EvalScorer）：
     * 两侧同步剔除括号与空白，桥接两种黄金队名格式——北京 `{单位}（{组别}）`（有括号）
     * 与广州 `{城市}{组}{性别}`（无括号融合）。例：`广州市（甲组男子）`→`广州市甲组男子`。
     */
    private static EvalModel.Slot normalizeTeamName(EvalModel.Slot slot) {
        if (slot == null || slot.value() == null || !slot.value().isTextual()) {
            return slot;
        }
        String raw = slot.value().asText();
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '（' || c == '）' || c == '(' || c == ')'
                    || Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                continue;
            }
            sb.append(c);
        }
        String stripped = sb.toString();
        return stripped.equals(raw) ? slot : EvalModel.Slot.of(TextNode.valueOf(stripped), slot.confidence());
    }

    private static List<JsonNode> arrayNodes(JsonNode arr) {
        List<JsonNode> out = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            arr.forEach(out::add);
        }
        return out;
    }

    private static JsonNode readTree(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            return readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static JsonNode readTree(InputStream in) {
        try {
            return MAPPER.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---------- §8.1 默认值补齐（两侧都执行，幂等） ----------

    public static void applyDefaults(EvalModel.Side s) {
        boolean volleyball = intVal(s.sportType) == 1;
        for (EvalModel.DivisionSpec d : s.divisions) {
            d.playerCount = defaultInt(d.playerCount, 1);            // 创建工厂:1030-1033
            // G2b 镜像：组别级 drawMode 缺省 ⇒ "auto"（镜像 DraftConverter:247-249；
            // EvalScorer:120 比较的正是 DivisionSpec.drawMode，而不是 ruleMapping.drawMode）
            if (d.drawMode == null) {
                d.drawMode = EvalModel.Slot.of(new com.fasterxml.jackson.databind.node.TextNode("auto"), null);
            } else if (d.drawMode.value() == null) {
                d.drawMode = EvalModel.Slot.of(new com.fasterxml.jackson.databind.node.TextNode("auto"),
                        d.drawMode.confidence());
            }
            // job20 静默错镜像：单打组别（playerCount≠2）的 members 空数组 ⇒ 按「字段缺失」比较
            normalizeSinglesMembers(d);
            fillRuleMapping(d.ruleMapping, volleyball, d.players.size());
        }
        for (EvalModel.TeamSpec t : s.teams) {
            for (EvalModel.MemberSpec m : t.members) {
                // job21 captain 镜像：转换器对 member.captain 恒输出布尔（null/缺失 ⇒ false），
                // 未点选队长不得计成字段错（已抽到的 true 与期望 false 仍会报，不掩盖真错）。
                m.captain = defaultBool(m.captain, false);
            }
        }
        if (s.topRuleMapping != null) {
            fillRuleMapping(s.topRuleMapping, volleyball, s.teams.size());
        }
    }

    /**
     * 镜像 {@code DraftConverter#toDivisionSpec} 的单打 members 语义（playerCount 缺省按 1 ⇒
     * {@code entry.setMembers(doubles ? p.getMembers() : null)}，:137）：单打组别的 members <b>空数组</b>
     * 与「字段缺失」在同一口径下比较，否则旧 draft 里的 {@code []} 会被计成 high 静默错。
     *
     * <p>故意只归一空数组（不比转换器更宽）：单打侧真被抽出非空 members（模型多抽/组别 playerCount 错）
     * 仍与原值比 ⇒ 真错不得被镜像掩盖。与 {@code ExtractionOrchestrator#normalizeSinglesMembers}
     * 同一判定式（doubles ⇔ playerCount==2），两侧同步。{@code EvalScorer#diffNodes} 的
     * {@code norm} 把 null/缺失归同一态 ⇒ 两侧均为 null 即零 diff。</p>
     */
    private static void normalizeSinglesMembers(EvalModel.DivisionSpec d) {
        boolean doubles = d.playerCount != null && d.playerCount.value() != null
                && d.playerCount.value().isNumber() && d.playerCount.value().asInt() == 2;
        if (doubles) {
            return; // 双打 members 原样比较（恰好 2 人口径由转换器与校验层共同保证）
        }
        for (EvalModel.PlayerSpec p : d.players) {
            if (p.members != null && p.members.isArray() && p.members.isEmpty()) {
                p.members = null;
            }
        }
    }

    private static void fillRuleMapping(EvalModel.RuleMappingSpec rm, boolean volleyball, int participants) {
        if (rm == null) {
            return;
        }
        rm.tournamentType = defaultInt(rm.tournamentType, 0);        // 创建工厂:1380-1382
        int type = intVal(rm.tournamentType);
        if (type == 1) {
            rm.knockoutSlots = defaultInt(rm.knockoutSlots, 8);      // 创建工厂:1422-1424
            rm.qualifiersPerGroup = defaultInt(rm.qualifiersPerGroup, 2); // 创建工厂:1427-1428
        } else if (type == 0) {
            if (rm.knockoutRounds.value() == null) {
                // type0 缺省 ⇒ 人数向上取 2 的幂（创建工厂:1474-1476），rounds = log2(幂)
                int n = Math.max(participants, 2);
                int pow = Integer.highestOneBit(Math.max(n - 1, 1));
                if (pow < n) {
                    pow <<= 1;
                }
                rm.knockoutRounds = EvalModel.Slot.of(IntNode.valueOf(Integer.numberOfTrailingZeros(pow)),
                        rm.knockoutRounds.confidence());
            }
        } else if (type == 2) {
            rm.roundRobinRounds = defaultInt(rm.roundRobinRounds, 1); // 创建工厂:1410-1412
        }
        rm.thirdPlaceEnabled = defaultBool(rm.thirdPlaceEnabled, false); // 创建工厂:519
        // C 板 job14 评测镜像：只要 ruleMapping 存在，两侧都补齐完整 rule 容器并施加运动默认
        // （expected 可能整块缺 rule / draft 可能 7 字段全 null；旧实现仅「rule 块非空」才补，
        // 导致 expected 保持 null、draft 被补成 21/3/2 ⇒ 每字段假错）
        // §6.3 rule 子字段按运动默认（创建工厂:81-88、:966-996）
        defaultRule(rm.rule, "bestOf", IntNode.valueOf(3));
        defaultRule(rm.rule, "gamesToWin", IntNode.valueOf(2));
        defaultRule(rm.rule, "pointsToWin", IntNode.valueOf(volleyball ? 25 : 21));
        if (volleyball) {
            defaultRule(rm.rule, "decidingPointsToWin", IntNode.valueOf(15));
        }
        defaultRule(rm.rule, "enableDeuce", BooleanNode.TRUE);
        defaultRule(rm.rule, "capPoint", IntNode.valueOf(volleyball ? 99 : 30));
        defaultRule(rm.rule, "forceFullGames", BooleanNode.FALSE);
        if (!volleyball) {
            // 羽毛球不适用决定分：镜像转换器前置归一（§6.3 默认 null / 创建工厂:1005 非排球恒 null）
            EvalModel.Slot cur = rm.rule.get("decidingPointsToWin");
            rm.rule.put("decidingPointsToWin", EvalModel.Slot.of(null, cur == null ? null : cur.confidence()));
        }
        // C 板 job14 评测镜像：roundRules null/缺失 ⇒ 两侧统一按空数组比较（避免 null vs [] 假错）
        if (rm.roundRules == null || rm.roundRules.isNull() || rm.roundRules.isMissingNode()) {
            rm.roundRules = MAPPER.createArrayNode();
        }
        // §8.1/§6.3：roundRules 逐 scope 同样施加 rule 默认值与 forceFullGames 前置归一（镜像转换器）
        fillRoundRules(rm.roundRules, volleyball);
        if (rm.drawMode != null && rm.drawMode.value() == null) {
            rm.drawMode = EvalModel.Slot.of(new com.fasterxml.jackson.databind.node.TextNode("auto"),
                    rm.drawMode.confidence()); // 创建工厂:586-589
        }
    }

    private static void defaultRule(Map<String, EvalModel.Slot> rule, String key, JsonNode def) {
        EvalModel.Slot cur = rule.get(key);
        if (cur == null) {
            // 该侧整块缺 rule：仍补默认值，保证两侧投影口径一致（rule.container 缺省 ≠ 无 ruleMapping）
            rule.put(key, EvalModel.Slot.of(def, null));
        } else if (cur.value() == null) {
            rule.put(key, EvalModel.Slot.of(def, cur.confidence()));
        }
    }

    /**
     * roundRules 逐条施加 §6.3 默认值与 forceFullGames 前置归一（镜像 DraftConverter#normalizeRule）：
     * 缺省值只补 null/缺省；羽毛球 decidingPointsToWin 恒归 null；forceFullGames 仅
     * （排球 ∧ bestOf=3 ∧ 小组赛 scope (0,0)）保留 true，其余一律 false。
     */
    private static void fillRoundRules(JsonNode roundRules, boolean volleyball) {
        if (roundRules == null || !roundRules.isArray()) {
            return;
        }
        for (JsonNode rr : roundRules) {
            JsonNode ruleNode = rr.get("rule");
            if (ruleNode == null || !ruleNode.isObject()) {
                continue;
            }
            ObjectNode rule = (ObjectNode) ruleNode;
            fillRuleNode(rule, "bestOf", IntNode.valueOf(3));
            fillRuleNode(rule, "gamesToWin", IntNode.valueOf(2));
            fillRuleNode(rule, "pointsToWin", IntNode.valueOf(volleyball ? 25 : 21));
            if (volleyball) {
                fillRuleNode(rule, "decidingPointsToWin", IntNode.valueOf(15));
            } else {
                rule.set("decidingPointsToWin", NullNode.instance);
            }
            fillRuleNode(rule, "enableDeuce", BooleanNode.TRUE);
            fillRuleNode(rule, "capPoint", IntNode.valueOf(volleyball ? 99 : 30));
            boolean groupScope = rr.path("stageType").asInt(-1) == 0 && rr.path("roundNum").asInt(-1) == 0;
            boolean bestOf3 = rule.path("bestOf").asInt(3) == 3;
            boolean keep = volleyball && bestOf3 && groupScope && rule.path("forceFullGames").asBoolean(false);
            rule.set("forceFullGames", BooleanNode.valueOf(keep));
        }
    }

    private static void fillRuleNode(ObjectNode rule, String key, JsonNode def) {
        JsonNode cur = rule.get(key);
        if (cur == null || cur.isNull() || cur.isMissingNode()) {
            rule.set(key, def);
        }
    }

    private static EvalModel.Slot defaultInt(EvalModel.Slot slot, int def) {
        if (slot != null && slot.value() == null) {
            return EvalModel.Slot.of(IntNode.valueOf(def), slot.confidence());
        }
        return slot;
    }

    private static EvalModel.Slot defaultBool(EvalModel.Slot slot, boolean def) {
        if (slot != null && slot.value() == null) {
            return EvalModel.Slot.of(BooleanNode.valueOf(def), slot.confidence());
        }
        return slot;
    }

    private static int intVal(EvalModel.Slot slot) {
        return slot != null && slot.value() != null && slot.value().isNumber() ? slot.value().asInt() : -1;
    }
}
