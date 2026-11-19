package com.scoring.backend.eval;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * draft × expected 字段级评分器（实施方案 §8 指标 + Schema §9 投影约定）。
 *
 * <p>口径：
 * <ul>
 *   <li><b>姓名/号码 P/R/F1</b>：按 expected 名册实体匹配——先精确姓名贪心配对，剩余按下标顺序
 *       1:1 结对为"错名对"（各计 1 FP + 1 FN），仍落单者计漏抽（FN）/多抽幻觉（FP）；</li>
 *   <li><b>组别归属准确率</b>：expected 实体姓名在对应 draft 组别中精确出现的比例；</li>
 *   <li><b>ruleMapping 字段准确率</b>：各子字段逐字段对错计数，跨组别/顶层聚合计数；</li>
 *   <li><b>静默错</b>：draft 值（经 §8.1 兜底）≠ expected 值且 draft confidence=high，目标恒 0，单独高亮；</li>
 *   <li><b>低置信召回率</b>：所有错误中被标 low/null 的比例（"错必被标"≥0.95 口径）；无错误时定义为 1.0。</li>
 * </ul>
 * 局限（骨架版，已知且可接受）：组别/队伍按出现顺序下标配对，顺序被打乱会级联误报；
 * roundRules/groups 作整块 JSON 相等比较，不做逐项对齐。
 */
public final class EvalScorer {

    private EvalScorer() {
    }

    // ---------- 结果模型 ----------

    /** 一处字段 diff。silent=true 表示 draft 侧 high 置信但值错（静默错）。 */
    public record FieldDiff(String path, String expected, String draft, String draftConfidence, boolean silent) {
    }

    /** 名册字段 tp/fp/fn 计数及 P/R/F1；无任何计例时 P/R 恒 1.0（口径为"无可评即不扣分"）。 */
    public record RosterFieldStat(int tp, int fp, int fn) {
        public double precision() {
            return tp + fp == 0 ? 1.0 : (double) tp / (tp + fp);
        }

        public double recall() {
            return tp + fn == 0 ? 1.0 : (double) tp / (tp + fn);
        }

        public double f1() {
            double p = precision(), r = recall();
            return p + r == 0 ? 0.0 : 2 * p * r / (p + r);
        }

        public boolean empty() {
            return tp + fp + fn == 0;
        }
    }

    /** ruleMapping 单个子字段的对/总计数。 */
    public record RuleFieldStat(int correct, int total) {
        public double accuracy() {
            return total == 0 ? 1.0 : (double) correct / total;
        }
    }

    /** 单样本评分结果。 */
    public record SampleScore(
            String sampleName,
            RosterFieldStat nameStat,
            RosterFieldStat jerseyStat,
            int assignCorrect,
            int assignTotal,
            int ruleCorrect,
            int ruleTotal,
            Map<String, RuleFieldStat> ruleFieldStats,
            List<FieldDiff> diffs,
            int errorCount,
            int silentErrorCount,
            int flaggedErrorCount,
            double lowConfidenceRecall) {
    }

    // ---------- 评分 ----------

    /** ruleMapping 标量子字段（§5.4，drawMode/groups 按示例约定读自 ruleMapping 块）。 */
    private static final List<String> RULE_SCALAR_FIELDS = List.of(
            "tournamentType", "knockoutSlots", "knockoutRounds", "qualifiersPerGroup",
            "roundRobinRounds", "rankingPriorities", "thirdPlaceEnabled", "drawMode", "groups");

    public static SampleScore score(String sampleName, EvalModel.Side expected, EvalModel.Side draft) {
        List<FieldDiff> diffs = new ArrayList<>();
        // field -> {correct, total}
        Map<String, int[]> ruleCounters = new LinkedHashMap<>();
        int[] name = new int[3];     // tp fp fn
        int[] jersey = new int[3];   // tp fp fn
        int[] assign = new int[2];   // correct total

        diffSlot("sportType", expected.sportType, draft.sportType, diffs);
        diffSlot("participantType", expected.participantType, draft.participantType, diffs);
        diffSlot("tournament.name", expected.tournamentName, draft.tournamentName, diffs);
        diffSlot("tournament.location", expected.tournamentLocation, draft.tournamentLocation, diffs);

        // 形态 A：组别按下标配对
        int nDiv = Math.max(expected.divisions.size(), draft.divisions.size());
        for (int i = 0; i < nDiv; i++) {
            EvalModel.DivisionSpec e = i < expected.divisions.size() ? expected.divisions.get(i) : null;
            EvalModel.DivisionSpec d = i < draft.divisions.size() ? draft.divisions.get(i) : null;
            String pfx = "divisions[" + i + "]";
            if (e == null || d == null) {
                diffs.add(new FieldDiff(pfx,
                        e == null ? "(draft 多出)" : "(有)",
                        d == null ? "(draft 缺失)" : "(有)", null, false));
                continue;
            }
            diffSlot(pfx + ".name", e.name, d.name, diffs);
            diffSlot(pfx + ".playerCount", e.playerCount, d.playerCount, diffs);
            diffSlot(pfx + ".drawMode", e.drawMode, d.drawMode, diffs);
            scoreRuleMapping(pfx + ".ruleMapping", e.ruleMapping, d.ruleMapping, ruleCounters, diffs);
            scorePlayers(pfx, e, d, name, assign, diffs);
        }

        // 形态 B：顶层 teams + 顶层 ruleMapping
        if (!expected.teams.isEmpty() || !draft.teams.isEmpty()) {
            int nTeam = Math.max(expected.teams.size(), draft.teams.size());
            for (int i = 0; i < nTeam; i++) {
                EvalModel.TeamSpec e = i < expected.teams.size() ? expected.teams.get(i) : null;
                EvalModel.TeamSpec d = i < draft.teams.size() ? draft.teams.get(i) : null;
                if (e == null || d == null) {
                    diffs.add(new FieldDiff("teams[" + i + "]",
                            e == null ? "(draft 多出)" : "(有)",
                            d == null ? "(draft 缺失)" : "(有)", null, false));
                    continue;
                }
                scoreTeam(i, e, d, name, jersey, diffs);
            }
            scoreRuleMapping("ruleMapping", expected.topRuleMapping, draft.topRuleMapping, ruleCounters, diffs);
        }

        int errorCount = diffs.size();
        int silent = 0;
        for (FieldDiff f : diffs) {
            if (f.silent()) {
                silent++;
            }
        }
        int flagged = errorCount - silent;
        double lowRecall = errorCount == 0 ? 1.0 : (double) flagged / errorCount;

        Map<String, RuleFieldStat> stats = new LinkedHashMap<>();
        int ruleCorrect = 0;
        int ruleTotal = 0;
        for (Map.Entry<String, int[]> en : ruleCounters.entrySet()) {
            stats.put(en.getKey(), new RuleFieldStat(en.getValue()[0], en.getValue()[1]));
            ruleCorrect += en.getValue()[0];
            ruleTotal += en.getValue()[1];
        }

        return new SampleScore(sampleName,
                new RosterFieldStat(name[0], name[1], name[2]),
                new RosterFieldStat(jersey[0], jersey[1], jersey[2]),
                assign[0], assign[1],
                ruleCorrect, ruleTotal,
                stats, diffs,
                errorCount, silent, flagged, lowRecall);
    }

    // ---------- 名册：个人赛 ----------

    private static void scorePlayers(String pfx, EvalModel.DivisionSpec e, EvalModel.DivisionSpec d,
                                     int[] name, int[] assign, List<FieldDiff> diffs) {
        List<EvalModel.PlayerSpec> el = e.players;
        List<EvalModel.PlayerSpec> dl = d.players;

        int[] pair = pairByExactNameThenPosition(el.size(), dl.size(),
                i -> text(el.get(i).name), j -> text(dl.get(j).name));

        // 组别归属：expected 实体姓名在对应 draft 组别中精确出现
        Set<String> draftNames = new HashSet<>();
        for (EvalModel.PlayerSpec p : dl) {
            String nm = text(p.name);
            if (nm != null) {
                draftNames.add(nm);
            }
        }
        for (EvalModel.PlayerSpec p : el) {
            String nm = text(p.name);
            if (nm == null) {
                continue;
            }
            assign[1]++;
            if (draftNames.contains(nm)) {
                assign[0]++;
            }
        }

        for (int i = 0; i < el.size(); i++) {
            EvalModel.PlayerSpec ep = el.get(i);
            int j = pair[i];
            if (j >= 0) {
                EvalModel.PlayerSpec dp = dl.get(j);
                if (valueEquals(ep.name.value(), dp.name.value())) {
                    name[0]++;
                } else {
                    name[1]++;
                    name[2]++;
                    diffSlot(pfx + ".players[" + j + "].name", ep.name, dp.name, diffs);
                }
                diffSlot(pfx + ".players[" + j + "].seed", ep.seed, dp.seed, diffs);
                // members 原始数组整块比较；confidence 随组别批次（取 name 包装的 confidence）
                diffNodes(pfx + ".players[" + j + "].members", ep.members, dp.members,
                        dp.name.confidence(), diffs);
            } else {
                // 漏抽实体
                name[2]++;
                diffs.add(new FieldDiff(pfx + ".players[" + i + "].name", str(ep.name.value()),
                        "(缺失)", null, false));
            }
        }
        for (int j = 0; j < dl.size(); j++) {
            EvalModel.PlayerSpec dp = dl.get(j);
            if (isUsed(pair, j)) {
                continue;
            }
            // 多抽（幻觉）：未与任何 expected 实体配对的 draft 实体
            name[1]++;
            String conf = dp.name.confidence();
            diffs.add(new FieldDiff(pfx + ".players[" + j + "].name", "(无)", str(dp.name.value()),
                    conf, "high".equals(conf)));
        }
        // 号码字段在个人赛 Schema 中不存在：jersey 计数保持 0/0/0 → 报告显示 n/a
    }

    // ---------- 名册：团体赛 ----------

    private static void scoreTeam(int i, EvalModel.TeamSpec e, EvalModel.TeamSpec d,
                                  int[] name, int[] jersey, List<FieldDiff> diffs) {
        String pfx = "teams[" + i + "]";
        diffSlot(pfx + ".name", e.name, d.name, diffs);
        diffSlot(pfx + ".seed", e.seed, d.seed, diffs);

        List<EvalModel.MemberSpec> el = e.members;
        List<EvalModel.MemberSpec> dl = d.members;
        int[] pair = pairByExactNameThenPosition(el.size(), dl.size(),
                idx -> text(el.get(idx).name), j -> text(dl.get(j).name));

        for (int k = 0; k < el.size(); k++) {
            EvalModel.MemberSpec ep = el.get(k);
            int j = pair[k];
            if (j >= 0) {
                EvalModel.MemberSpec dp = dl.get(j);
                if (valueEquals(ep.name.value(), dp.name.value())) {
                    name[0]++;
                } else {
                    name[1]++;
                    name[2]++;
                    diffSlot(pfx + ".members[" + j + "].name", ep.name, dp.name, diffs);
                }
                scoreJersey(pfx + ".members[" + j + "].jerseyNumber", ep.jerseyNumber, dp.jerseyNumber, jersey, diffs);
                diffSlot(pfx + ".members[" + j + "].libero", ep.libero, dp.libero, diffs);
                diffSlot(pfx + ".members[" + j + "].captain", ep.captain, dp.captain, diffs);
            } else {
                name[2]++;
                if (ep.jerseyNumber.value() != null) {
                    jersey[2]++;
                }
                diffs.add(new FieldDiff(pfx + ".members[" + k + "].name", str(ep.name.value()),
                        "(缺失)", null, false));
            }
        }
        for (int j = 0; j < dl.size(); j++) {
            EvalModel.MemberSpec dp = dl.get(j);
            if (isUsed(pair, j)) {
                continue;
            }
            name[1]++;
            if (dp.jerseyNumber.value() != null) {
                jersey[1]++;
            }
            String conf = dp.name.confidence();
            diffs.add(new FieldDiff(pfx + ".members[" + j + "].name", "(无)", str(dp.name.value()),
                    conf, "high".equals(conf)));
        }
    }

    /** 号码字段计分：expected 未标注号码而 draft 抽出 ⇒ 幻觉（FP）；expected 有而 draft 无 ⇒ FN。 */
    private static void scoreJersey(String path, EvalModel.Slot e, EvalModel.Slot d,
                                    int[] jersey, List<FieldDiff> diffs) {
        JsonNode ev = norm(e.value());
        JsonNode dv = norm(d.value());
        String conf = d.confidence();
        if (ev != null) {
            if (dv != null && valueEquals(ev, dv)) {
                jersey[0]++;
            } else if (dv != null) {
                jersey[1]++;
                jersey[2]++;
                diffs.add(new FieldDiff(path, str(ev), str(dv), conf, "high".equals(conf)));
            } else {
                jersey[2]++;
                diffs.add(new FieldDiff(path, str(ev), "(缺失)", conf, "high".equals(conf)));
            }
        } else if (dv != null) {
            jersey[1]++;
            diffs.add(new FieldDiff(path, "(无)", str(dv), conf, "high".equals(conf)));
        }
    }

    // ---------- ruleMapping ----------

    private static void scoreRuleMapping(String pfx, EvalModel.RuleMappingSpec e, EvalModel.RuleMappingSpec d,
                                         Map<String, int[]> ruleCounters, List<FieldDiff> diffs) {
        if (e == null || d == null) {
            if (e != null || d != null) {
                diffs.add(new FieldDiff(pfx,
                        e == null ? "(draft 多出)" : "(有)",
                        d == null ? "(draft 缺失)" : "(有)", null, false));
            }
            return;
        }
        for (String f : RULE_SCALAR_FIELDS) {
            EvalModel.Slot es = scalarSlot(e, f);
            EvalModel.Slot ds = scalarSlot(d, f);
            String path = pfx + "." + f;
            if (valueEquals(es.value(), ds.value())) {
                bump(ruleCounters, path, true);
            } else {
                bump(ruleCounters, path, false);
                diffSlot(path, es, ds, diffs);
            }
        }
        for (String f : DraftExpectedLoader.RULE_CONFIG_FIELDS) {
            EvalModel.Slot es = e.rule.get(f);
            EvalModel.Slot ds = d.rule.get(f);
            if (es == null && ds == null) {
                continue; // 双方均无 rule 块（结构缺失已在别处计）
            }
            JsonNode ev = es == null ? null : es.value();
            JsonNode dv = ds == null ? null : ds.value();
            String path = pfx + ".rule." + f;
            if (valueEquals(ev, dv)) {
                bump(ruleCounters, path, true);
            } else {
                bump(ruleCounters, path, false);
                String conf = ds == null ? null : ds.confidence();
                diffs.add(new FieldDiff(path, str(ev), str(dv), conf, "high".equals(conf)));
            }
        }
        // roundRules 整块 JSON 相等；confidence 共用 ruleMapping 级 evidence，无独立包装 → 计 flagged
        String path = pfx + ".roundRules";
        if (valueEquals(e.roundRules, d.roundRules)) {
            bump(ruleCounters, path, true);
        } else {
            bump(ruleCounters, path, false);
            diffNodes(path, e.roundRules, d.roundRules, null, diffs);
        }
    }

    private static EvalModel.Slot scalarSlot(EvalModel.RuleMappingSpec rm, String field) {
        return switch (field) {
            case "tournamentType" -> rm.tournamentType;
            case "knockoutSlots" -> rm.knockoutSlots;
            case "knockoutRounds" -> rm.knockoutRounds;
            case "qualifiersPerGroup" -> rm.qualifiersPerGroup;
            case "roundRobinRounds" -> rm.roundRobinRounds;
            case "rankingPriorities" -> rm.rankingPriorities;
            case "thirdPlaceEnabled" -> rm.thirdPlaceEnabled;
            case "drawMode" -> rm.drawMode;
            case "groups" -> rm.groups;
            default -> throw new IllegalArgumentException("未知 ruleMapping 字段：" + field);
        };
    }

    // ---------- 配对与比较工具 ----------

    /** 精确姓名贪心配对 + 剩余按下标顺序 1:1 结对（错名对）。返回 expected→draft 下标数组，未配对为 -1。 */
    private interface NameOf {
        String of(int index);
    }

    private static int[] pairByExactNameThenPosition(int eSize, int dSize, NameOf eName, NameOf dName) {
        int[] pair = new int[eSize];
        Arrays.fill(pair, -1);
        boolean[] usedD = new boolean[dSize];
        Map<String, Deque<Integer>> byName = new HashMap<>();
        for (int j = 0; j < dSize; j++) {
            String nm = dName.of(j);
            if (nm != null) {
                byName.computeIfAbsent(nm, k -> new ArrayDeque<>()).add(j);
            }
        }
        for (int i = 0; i < eSize; i++) {
            String nm = eName.of(i);
            Deque<Integer> q = nm == null ? null : byName.get(nm);
            if (q != null && !q.isEmpty()) {
                int j = q.poll();
                pair[i] = j;
                usedD[j] = true;
            }
        }
        List<Integer> eLeft = new ArrayList<>();
        List<Integer> dLeft = new ArrayList<>();
        for (int i = 0; i < eSize; i++) {
            if (pair[i] < 0) {
                eLeft.add(i);
            }
        }
        for (int j = 0; j < dSize; j++) {
            if (!usedD[j]) {
                dLeft.add(j);
            }
        }
        int paired = Math.min(eLeft.size(), dLeft.size());
        for (int k = 0; k < paired; k++) {
            pair[eLeft.get(k)] = dLeft.get(k);
        }
        return pair;
    }

    private static boolean isUsed(int[] pair, int draftIdx) {
        for (int p : pair) {
            if (p == draftIdx) {
                return true;
            }
        }
        return false;
    }

    /** Slot 级 diff：值相等则不记；不等时 silent 取决于 draft 侧 confidence 是否 high。 */
    private static void diffSlot(String path, EvalModel.Slot e, EvalModel.Slot d, List<FieldDiff> diffs) {
        if (valueEquals(e == null ? null : e.value(), d == null ? null : d.value())) {
            return;
        }
        String conf = d == null ? null : d.confidence();
        diffs.add(new FieldDiff(path,
                str(e == null ? null : e.value()),
                str(d == null ? null : d.value()),
                conf, "high".equals(conf)));
    }

    /** 原始 JsonNode 级 diff（members/roundRules 等非包装块）。 */
    private static void diffNodes(String path, JsonNode ev, JsonNode dv, String draftConfidence,
                                  List<FieldDiff> diffs) {
        if (valueEquals(ev, dv)) {
            return;
        }
        diffs.add(new FieldDiff(path, str(ev), str(dv), draftConfidence, "high".equals(draftConfidence)));
    }

    private static void bump(Map<String, int[]> counters, String field, boolean correct) {
        int[] c = counters.computeIfAbsent(field, k -> new int[2]);
        c[1]++;
        if (correct) {
            c[0]++;
        }
    }

    private static boolean valueEquals(JsonNode a, JsonNode b) {
        JsonNode x = norm(a);
        JsonNode y = norm(b);
        if (x == null && y == null) {
            return true;
        }
        if (x == null || y == null) {
            return false;
        }
        return x.equals(y);
    }

    private static JsonNode norm(JsonNode n) {
        return n == null || n.isNull() || n.isMissingNode() ? null : n;
    }

    private static String text(EvalModel.Slot slot) {
        JsonNode v = slot == null ? null : norm(slot.value());
        return v != null && v.isTextual() ? v.asText() : null;
    }

    private static String str(JsonNode n) {
        JsonNode x = norm(n);
        if (x == null) {
            return "(缺失)";
        }
        return x.isTextual() ? x.asText() : x.toString();
    }
}
