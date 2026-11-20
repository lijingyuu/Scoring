package com.scoring.backend.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link DraftExpectedLoader} 的评测镜像测试（C 板 job14 第④项）。
 *
 * <p>job14 样本（29 组 / 519 人）评测里 43 个「假错」都来自 loader 的默认值镜像缺口：</p>
 * <ul>
 *   <li>{@code DivisionSpec.drawMode} 只在 expected 侧有值（draft 侧 null），而 {@code EvalScorer:120}
 *       比的正是组别级 drawMode ⇒ 每组一条假错（镜像 {@code DraftConverter:247-249} 的 "auto" 兜底）；</li>
 *   <li>expected.json 整块没有 {@code rule}（notes 声明「全默认」），draft 有 rule 块但 7 字段全 null
 *       ⇒ 旧实现只在「rule 块非空」时补默认 ⇒ expected 保持 null、draft 被补成 21/3/2 ⇒ 每字段假错；</li>
 *   <li>roundRules 一侧 null / 一侧 [] ⇒ null≠[] 假错。</li>
 * </ul>
 * <p>本测试钉住修复后的口径，并且必须保证「两侧都没有 ruleMapping 时不凭空创建」。</p>
 * 纯离线：不读 samples/、不调 LLM。姓名一律用仓库规范假名。
 */
class DraftExpectedLoaderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** job14 真实形状：expected 无 rule 块、无 roundRules；draft rule 7 字段全 null、roundRules=[] */
    private static final String EXPECTED_JOB14 = """
            {
              "sportType": 0,
              "participantType": 0,
              "tournament": { "name": "示例羽毛球赛（假名）" },
              "divisions": [
                {
                  "name": "男子甲组单打",
                  "playerCount": 1,
                  "drawMode": "auto",
                  "players": [ { "name": "张三" }, { "name": "李四" } ],
                  "ruleMapping": {
                    "status": "OK",
                    "tournamentType": 1,
                    "knockoutSlots": 4,
                    "qualifiersPerGroup": 2
                  }
                },
                {
                  "name": "男子甲组双打",
                  "playerCount": 2,
                  "drawMode": "auto",
                  "players": [ { "name": "王五/赵六", "members": ["王五", "赵六"] } ],
                  "ruleMapping": {
                    "status": "UNMAPPABLE",
                    "tournamentType": null
                  }
                }
              ]
            }
            """;

    private static final String DRAFT_JOB14 = """
            {
              "schemaVersion": 1,
              "sportType": { "value": 0, "confidence": "high" },
              "participantType": { "value": 0, "confidence": "high" },
              "tournament": { "name": { "value": "示例羽毛球赛（假名）", "confidence": "high" } },
              "divisions": [
                {
                  "name": { "value": "男子甲组单打", "confidence": "high" },
                  "playerCount": { "value": 1, "confidence": "high" },
                  "players": [
                    { "name": { "value": "张三", "confidence": "high" } },
                    { "name": { "value": "李四", "confidence": "high" } }
                  ],
                  "ruleMapping": {
                    "status": "OK",
                    "tournamentType": { "value": 1, "confidence": "high" },
                    "knockoutSlots": { "value": 4, "confidence": "high" },
                    "qualifiersPerGroup": { "value": 2, "confidence": "high" },
                    "drawMode": { "value": null, "confidence": null },
                    "rule": { "bestOf": null, "gamesToWin": null, "pointsToWin": null,
                              "decidingPointsToWin": null, "enableDeuce": null, "capPoint": null,
                              "forceFullGames": null },
                    "roundRules": []
                  }
                },
                {
                  "name": { "value": "男子甲组双打", "confidence": "high" },
                  "playerCount": { "value": 2, "confidence": "high" },
                  "players": [
                    { "name": { "value": "王五/赵六", "confidence": "high" }, "members": ["王五", "赵六"] }
                  ],
                  "ruleMapping": {
                    "status": "UNMAPPABLE",
                    "tournamentType": { "value": null, "confidence": null },
                    "drawMode": { "value": null, "confidence": null },
                    "rule": { "bestOf": null, "gamesToWin": null, "pointsToWin": null,
                              "decidingPointsToWin": null, "enableDeuce": null, "capPoint": null,
                              "forceFullGames": null }
                  }
                }
              ]
            }
            """;

    private static EvalModel.Side expected(String json) throws Exception {
        return DraftExpectedLoader.loadExpected(MAPPER.readTree(json));
    }

    private static EvalModel.Side draft(String json) throws Exception {
        return DraftExpectedLoader.loadDraft(MAPPER.readTree(json));
    }

    private static JsonNode ruleValue(EvalModel.Side side, int division, String field) {
        EvalModel.RuleMappingSpec rm = side.divisions.get(division).ruleMapping;
        assertNotNull(rm, "ruleMapping 应存在");
        EvalModel.Slot slot = rm.rule.get(field);
        return slot == null ? null : slot.value();
    }

    /**
     * job14 核心口径：rule 容器两侧都补齐、羽毛球 decidingPointsToWin 归 null、
     * roundRules 缺省按 [] 比较 ⇒ 逐字段相等（旧实现这里 6×7=42 个假错）。
     */
    @Test
    void ruleContainerIsCompletedOnBothSidesWhenOneSideOmitsIt() throws Exception {
        EvalModel.Side e = expected(EXPECTED_JOB14);
        EvalModel.Side d = draft(DRAFT_JOB14);

        assertFalse(e.divisions.get(0).ruleMapping.rule.isEmpty(),
                "expected 侧整块缺 rule 时也必须补出完整容器（否则 draft 侧默认值成单边补全）");
        for (int side = 0; side < 2; side++) {
            EvalModel.Side s = side == 0 ? e : d;
            for (int div = 0; div < 2; div++) {
                assertEquals(3, ruleValue(s, div, "bestOf").asInt(), "镜像 DraftConverter:282-305");
                assertEquals(2, ruleValue(s, div, "gamesToWin").asInt());
                assertEquals(21, ruleValue(s, div, "pointsToWin").asInt(), "羽毛球 21 分");
                assertTrue(ruleValue(s, div, "enableDeuce").asBoolean());
                assertEquals(30, ruleValue(s, div, "capPoint").asInt());
                assertFalse(ruleValue(s, div, "forceFullGames").asBoolean());
                assertNull(ruleValue(s, div, "decidingPointsToWin"),
                        "羽毛球不适用决定分：两侧都须归一为 null（创建工厂:1005 恒 null）");
            }
        }
        assertEquals(7, e.divisions.get(0).ruleMapping.rule.size(), "rule 容器须齐 7 个子字段");
    }

    /** 组别级 drawMode：draft 侧 null 也必须镜像成 "auto"（EvalScorer:120 比的正是 DivisionSpec.drawMode） */
    @Test
    void divisionLevelDrawModeDefaultsToAutoOnBothSides() throws Exception {
        EvalModel.Side e = expected(EXPECTED_JOB14);
        EvalModel.Side d = draft(DRAFT_JOB14);

        assertEquals("auto", e.divisions.get(0).drawMode.value().asText());
        assertEquals("auto", d.divisions.get(0).drawMode.value().asText(), "形态 A 勘探按 prompt 省略 drawMode ⇒ 镜像兜底");
        assertEquals("auto", d.divisions.get(1).drawMode.value().asText());
        assertEquals("auto", d.divisions.get(0).ruleMapping.drawMode.value().asText(),
                "ruleMapping.drawMode 与组别级同步（§10 勘误）");
    }

    /** 非 null 的 drawMode 不得被默认值覆盖（manual-groups 是真实抽取值） */
    @Test
    void explicitDrawModeIsNeverOverwrittenByDefault() throws Exception {
        String json = """
                { "schemaVersion": 1,
                  "sportType": { "value": 0, "confidence": "high" },
                  "participantType": { "value": 0, "confidence": "high" },
                  "divisions": [ { "name": { "value": "男子单打", "confidence": "high" },
                                   "drawMode": { "value": "manual-groups", "confidence": "high" },
                                   "players": [ { "name": { "value": "张三", "confidence": "high" } } ],
                                   "ruleMapping": { "status": "OK", "tournamentType": { "value": 0 } } } ] }
                """;

        EvalModel.Side s = draft(json);

        assertEquals("manual-groups", s.divisions.get(0).drawMode.value().asText(), "幂等：只填 null/缺省");
        assertEquals("manual-groups", s.divisions.get(0).ruleMapping.drawMode.value().asText());
    }

    /** roundRules：一侧缺省、一侧 [] ⇒ 两侧统一按空数组比较（不再 null≠[]） */
    @Test
    void absentRoundRulesCompareAsEmptyArrayOnBothSides() throws Exception {
        EvalModel.Side e = expected(EXPECTED_JOB14);
        EvalModel.Side d = draft(DRAFT_JOB14);

        for (int div = 0; div < 2; div++) {
            JsonNode en = e.divisions.get(div).ruleMapping.roundRules;
            JsonNode dn = d.divisions.get(div).ruleMapping.roundRules;
            assertNotNull(en, "expected 侧缺 roundRules 须补 []");
            assertNotNull(dn);
            assertTrue(en.isArray() && en.isEmpty(), "expected roundRules 应为空数组");
            assertTrue(dn.isArray() && dn.isEmpty(), "draft roundRules 应保持空数组");
        }
    }

    /** 两侧都没有 ruleMapping ⇒ 不凭空创建（保持「结构缺失」这一事实可见） */
    @Test
    void missingRuleMappingOnBothSidesIsNotInvented() throws Exception {
        String e = """
                { "sportType": 0, "participantType": 0,
                  "divisions": [ { "name": "男子单打", "playerCount": 1,
                                   "players": [ { "name": "张三" } ] } ] }
                """;
        String d = """
                { "schemaVersion": 1,
                  "sportType": { "value": 0, "confidence": "high" },
                  "participantType": { "value": 0, "confidence": "high" },
                  "divisions": [ { "name": { "value": "男子单打", "confidence": "high" },
                                   "playerCount": { "value": 1, "confidence": "high" },
                                   "players": [ { "name": { "value": "张三", "confidence": "high" } } ] } ] }
                """;

        EvalModel.Side es = expected(e);
        EvalModel.Side ds = draft(d);

        assertNull(es.divisions.get(0).ruleMapping, "无 ruleMapping 不得凭空创建");
        assertNull(ds.divisions.get(0).ruleMapping);
        assertNull(es.topRuleMapping);
        assertNull(ds.topRuleMapping);
        assertEquals(1, es.divisions.size());
        assertEquals(1, ds.divisions.size());
    }

    /** 排球：默认值走排球分支（25 分 / 决胜局 15 / 封顶 99） */
    @Test
    void volleyballRuleDefaultsMirrorConverterBranch() throws Exception {
        String json = """
                { "schemaVersion": 1,
                  "sportType": { "value": 1, "confidence": "high" },
                  "participantType": { "value": 1, "confidence": "high" },
                  "teams": [ { "name": { "value": "甲队", "confidence": "high" },
                               "members": [ { "name": { "value": "张三", "confidence": "high" } } ] } ],
                  "ruleMapping": { "status": "OK", "tournamentType": { "value": 2, "confidence": "high" },
                                   "rule": { "bestOf": null } } }
                """;

        EvalModel.Side s = draft(json);
        Map<String, EvalModel.Slot> rule = s.topRuleMapping.rule;

        assertEquals(3, rule.get("bestOf").value().asInt());
        assertEquals(2, rule.get("gamesToWin").value().asInt());
        assertEquals(25, rule.get("pointsToWin").value().asInt(), "排球 25 分");
        assertEquals(15, rule.get("decidingPointsToWin").value().asInt(), "排球决胜局 15 分");
        assertTrue(rule.get("enableDeuce").value().asBoolean());
        assertEquals(99, rule.get("capPoint").value().asInt(), "排球封顶 99");
        assertFalse(rule.get("forceFullGames").value().asBoolean());
        assertEquals(7, rule.size(), "ruleMapping 存在 ⇒ rule 容器必须齐 7 子字段（一侧只填 bestOf 也补齐其余）");
        assertEquals(1, s.teams.size());
    }

    /** 已抽取到的真实值不得被默认值覆盖（幂等） */
    @Test
    void explicitlyExtractedRuleValuesSurviveDefaults() throws Exception {
        String json = """
                { "schemaVersion": 1,
                  "sportType": { "value": 0, "confidence": "high" },
                  "participantType": { "value": 0, "confidence": "high" },
                  "divisions": [ { "name": { "value": "男子单打", "confidence": "high" },
                                   "players": [ { "name": { "value": "张三", "confidence": "high" } } ],
                                   "ruleMapping": { "status": "OK", "tournamentType": { "value": 0 },
                                     "rule": { "bestOf": 5, "gamesToWin": 3, "pointsToWin": 15,
                                               "decidingPointsToWin": 11, "enableDeuce": false,
                                               "capPoint": 20, "forceFullGames": true } } } ] }
                """;

        EvalModel.Side s = draft(json);
        Map<String, EvalModel.Slot> rule = s.divisions.get(0).ruleMapping.rule;

        assertEquals(5, rule.get("bestOf").value().asInt());
        assertEquals(3, rule.get("gamesToWin").value().asInt());
        assertEquals(15, rule.get("pointsToWin").value().asInt());
        assertFalse(rule.get("enableDeuce").value().asBoolean());
        assertEquals(20, rule.get("capPoint").value().asInt());
        assertTrue(rule.get("forceFullGames").value().asBoolean());
        assertNull(rule.get("decidingPointsToWin").value(),
                "羽毛球例外：decidingPointsToWin 无论抽取到什么，转换器都恒归 null ⇒ 镜像同样归一");
    }

    /**
     * 端到端验收（loader → EvalScorer）：job14 形状在修复后应「规则映射全对、零字段 diff」，
     * 只剩下真实的组别缺失（此处用第二条组别已对齐的夹具，故应为 0 错）。
     */
    @Test
    void job14ShapeScoresFullRuleMappingWithZeroDiffs() throws Exception {
        EvalScorer.SampleScore score = EvalScorer.score("job14镜像样本",
                expected(EXPECTED_JOB14), draft(DRAFT_JOB14));

        assertEquals(score.ruleTotal(), score.ruleCorrect(),
                "规则映射子字段不得有假错：" + score.diffs());
        assertEquals(34, score.ruleTotal(), "2 组 × 17 子字段");
        assertTrue(score.diffs().isEmpty(), "应零 diff：" + paths(score.diffs()));
        assertEquals(0, score.errorCount());
        assertEquals(0, score.silentErrorCount(), "静默错目标恒 0");
        assertEquals(1.0, score.nameStat().f1(), 1e-9);
    }

    /** 真实缺失仍必须暴露：draft 少一组 ⇒ 只能报「组别缺失」，不得被默认值镜像抹平 */
    @Test
    void genuinelyMissingDivisionStillReported() throws Exception {
        EvalModel.Side d = draft(DRAFT_JOB14);
        d.divisions.remove(1);

        EvalScorer.SampleScore score = EvalScorer.score("job14欠抽形态", expected(EXPECTED_JOB14), d);

        assertEquals(1, score.errorCount(), "只应剩组别缺失这一条真实错误：" + paths(score.diffs()));
        assertEquals("divisions[1]", score.diffs().get(0).path());
        assertTrue(score.diffs().get(0).draft().contains("draft 缺失")
                        || score.diffs().get(0).expected().contains("有"),
                "缺失组别的 diff 形状不变");
        assertEquals(0, score.silentErrorCount());
    }

    /**
     * job20 镜像（单打 members []）：活体 draft.json 给单打选手输出了 {@code "members":[]}（10 处），
     * expected 侧该字段根本不存在 ⇒ {@code EvalScorer#diffNodes} 把 high 置信的 {@code []} vs 缺失
     * 计成 10 条静默错。镜像 {@code DraftConverter:137}（playerCount≠2 恒 setMembers(null)）后
     * 两侧均按 null 比较 ⇒ 0 diff；而单打侧真被抽出非空 members 仍要报（不得掩盖）。
     */
    @Test
    void singlesEmptyMembersCompareAsMissingWhileNonEmptyStillDiffs() throws Exception {
        String e = """
                { "sportType": 0, "participantType": 0,
                  "divisions": [ { "name": "男子单打", "playerCount": 1,
                                   "players": [ { "name": "张三" }, { "name": "李四" } ] } ] }
                """;
        String d = """
                { "schemaVersion": 1,
                  "sportType": { "value": 0, "confidence": "high" },
                  "participantType": { "value": 0, "confidence": "high" },
                  "divisions": [ { "name": { "value": "男子单打", "confidence": "high" },
                                   "playerCount": { "value": 1, "confidence": "high" },
                                   "players": [
                                     { "name": { "value": "张三", "confidence": "high" }, "members": [] },
                                     { "name": { "value": "李四", "confidence": "high" },
                                       "members": ["李四", "王五"] } ] } ] }
                """;
        EvalScorer.SampleScore score = EvalScorer.score("job20镜像样本", expected(e), draft(d));

        assertNull(draft(d).divisions.get(0).players.get(0).members,
                "单打空数组⇒镜像后按字段缺失比较（与编排层 normalizeSinglesMembers 同口径）");
        assertTrue(score.diffs().stream().noneMatch(x -> x.path().endsWith("players[0].members")),
                "[] vs 缺失不得再计错：" + paths(score.diffs()));
        assertEquals(1, score.diffs().stream().filter(x -> x.path().endsWith("players[1].members")).count(),
                "单打被抽出非空 members（真实多抽）仍必须报，镜像不得掩盖");
        assertEquals(1, score.silentErrorCount(), "那条仍是 high 静默错（属真实缺陷，非假错）");
    }

    /** 双打组别（playerCount=2）的 members 不受镜像影响；playerCount 缺省按 §8.1 视为单打 */
    @Test
    void doublesMembersUntouchedAndNullPlayerCountCountsAsSingles() throws Exception {
        String json = """
                { "schemaVersion": 1,
                  "sportType": { "value": 0, "confidence": "high" },
                  "participantType": { "value": 0, "confidence": "high" },
                  "divisions": [
                    { "name": { "value": "男子双打", "confidence": "high" },
                      "playerCount": { "value": 2, "confidence": "high" },
                      "players": [ { "name": { "value": "张三/李四", "confidence": "high" },
                                     "members": ["张三", "李四"] },
                                   { "name": { "value": "王五/赵六", "confidence": "high" },
                                     "members": [] } ] },
                    { "name": { "value": "男子单打", "confidence": "high" },
                      "playerCount": { "value": null, "confidence": null },
                      "players": [ { "name": { "value": "孙七", "confidence": "high" }, "members": [] } ] } ] }
                """;
        EvalModel.Side s = draft(json);

        assertEquals(2, s.divisions.get(0).players.get(0).members.size(),
                "双打 members 原样比较（恰好 2 人由转换器/校验层负责，不在评测镜像里动）");
        assertNotNull(s.divisions.get(0).players.get(1).members, "双打侧的空数组不归一（属 members-size 真错）");
        assertTrue(s.divisions.get(0).players.get(1).members.isArray());
        assertNull(s.divisions.get(1).players.get(0).members,
                "playerCount=null 按 §8.1 视为 1⇒单打⇒[] 归一为缺失");
    }

    /**
     * job21 captain 调查结论的镜像：{@code DraftConverter#toTeamEntry:200} 对 captain 恒输出布尔
     * （{@code Boolean.TRUE.equals(...)} ⇒ null/缺失 ⇒ false，已有 DraftConverterTest
     * {@code absentVolleyballCaptainBecomesFalseNotNull} 钉住），因此 loader 两侧统一把未标注的
     * captain 补为 false ⇒ 14 条「expected=false vs draft=缺失」的 flagged 假错不再计入；
     * 已抽到/已标注的真值差异仍报。
     */
    @Test
    void unannotatedCaptainComparesAsFalseButRealDifferenceStillDiffs() throws Exception {
        String e = """
                { "sportType": 1, "participantType": 1,
                  "teams": [ { "name": "甲队", "members": [
                    { "name": "张三", "jerseyNumber": 6, "captain": false },
                    { "name": "李四", "jerseyNumber": 7, "captain": true } ] } ] }
                """;
        String d = """
                { "schemaVersion": 1,
                  "sportType": { "value": 1, "confidence": "high" },
                  "participantType": { "value": 1, "confidence": "high" },
                  "teams": [ { "name": { "value": "甲队", "confidence": "high" }, "members": [
                    { "name": { "value": "张三", "confidence": "high" },
                      "jerseyNumber": { "value": 6, "confidence": "high" } },
                    { "name": { "value": "李四", "confidence": "high" },
                      "jerseyNumber": { "value": 7, "confidence": "high" },
                      "captain": { "value": null, "confidence": null } } ] } ] }
                """;
        EvalModel.Side ds = draft(d);
        assertEquals(2, ds.teams.get(0).members.size());
        assertTrue(ds.teams.get(0).members.get(0).captain.value().isBoolean(),
                "draft 侧 captain 缺失⇒镜像补 false（与转换器生效值同口径）");
        assertFalse(ds.teams.get(0).members.get(0).captain.value().asBoolean());
        assertNull(ds.teams.get(0).members.get(0).captain.confidence(),
                "只补 value，confidence 仍 null⇒不得把未抽到伪装成 high（静默/flagged 分类不变）");

        EvalScorer.SampleScore score = EvalScorer.score("job21 captain镜像", expected(e), ds);
        assertTrue(score.diffs().stream().noneMatch(x -> x.path().endsWith("members[0].captain")),
                "未标注 captain 不再计错：" + paths(score.diffs()));
        assertEquals(1, score.diffs().stream().filter(x -> x.path().endsWith("members[1].captain")).count(),
                "黄金标了队长而 draft 未抽到⇒仍报（只是 flagged，不属静默）");
        assertEquals(0, score.silentErrorCount());
    }

    /** 队名比较归一：两侧同步 strip 括号+whitespace，桥接北京 `{单位}（{组别}）` 与广州 `{城市}{组}{性别}` */
    @Test
    void teamNameComparisonStripsParenthesesAndWhitespaceOnBothSides() throws Exception {
        String e = """
                { "sportType": 1, "participantType": 1,
                  "teams": [ { "name": "广州市甲组男子" },
                             { "name": "北京市陈经纶中学高中男子组" } ] }
                """;
        String d = """
                { "schemaVersion": 1,
                  "sportType": { "value": 1, "confidence": "high" },
                  "participantType": { "value": 1, "confidence": "high" },
                  "teams": [ { "name": { "value": "广州市（甲组男子）", "confidence": "high" } },
                             { "name": { "value": " 北京市陈经纶中学 （高中男子组） ", "confidence": "high" } } ] }
                """;

        EvalModel.Side es = expected(e);
        EvalModel.Side ds = draft(d);

        assertEquals("广州市甲组男子", es.teams.get(0).name.value().asText());
        assertEquals("广州市甲组男子", ds.teams.get(0).name.value().asText(), "draft 侧同样 strip");
        assertEquals("北京市陈经纶中学高中男子组", ds.teams.get(1).name.value().asText(),
                "括号与空白均剔除（两侧同口径）");

        EvalScorer.SampleScore score = EvalScorer.score("队名括号归一", es, ds);
        assertTrue(score.diffs().stream().noneMatch(x -> x.path().endsWith(".name")
                        && x.path().startsWith("teams[")),
                "两种黄金队名格式须按比较归一后对齐：" + paths(score.diffs()));
    }

    private static List<String> paths(List<EvalScorer.FieldDiff> diffs) {
        return diffs.stream().map(EvalScorer.FieldDiff::path).toList();
    }
}
