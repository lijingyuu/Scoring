package com.scoring.backend.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 评分器自验证 fixture（Schema §7.1 假名样本的 §9 投影，见 src/test/resources/eval/fixture/）。
 * 普通 {@code @Test} 常跑，防止评分器回归。
 *
 * <p>fixture 设计（draft 含恰好 2 处故意错误，均为姓名错）：
 * <ul>
 *   <li>男子单打「王五」→ draft「王武」且 confidence=high ⇒ <b>静默错=1</b>；</li>
 *   <li>男子单打「赵六」→ draft「赵陆」且 confidence=low ⇒ 错误被正确标记。</li>
 * </ul>
 * 期望：姓名 F1=5/7≈0.714（&lt;1）、静默错=1、低置信召回=1/2=0.5、
 * 组别归属 5/7、ruleMapping 各子字段全对（1.0）。
 */
class EvalFixtureTest {

    private static final String EXPECTED = "/eval/fixture/expected.json";
    private static final String DRAFT = "/eval/fixture/draft.json";

    @Test
    void fixture_twoPlantedNameErrors_shouldScoreAsDesigned() throws IOException {
        EvalModel.Side expected = DraftExpectedLoader.loadExpected(readClasspathJson(EXPECTED));
        EvalModel.Side draft = DraftExpectedLoader.loadDraft(readClasspathJson(DRAFT));

        EvalScorer.SampleScore s = EvalScorer.score("fixture", expected, draft);

        // 指标断言：F1 < 1、静默错 = 1、低置信召回 = 0.5
        assertTrue(s.nameStat().f1() < 1.0, "存在故意错名，F1 应 < 1，实际 " + s.nameStat().f1());
        assertEquals(1, s.silentErrorCount(), "「王武」为 high 置信错名，静默错应恰为 1");
        assertEquals(0.5, s.lowConfidenceRecall(), 1e-9,
                "两处错误中仅一处被标 low，低置信召回应为 0.5，实际 " + s.lowConfidenceRecall());

        // 配对细节：张三/李四/双打 3 对全对 + 2 个错名对
        assertEquals(5, s.nameStat().tp());
        assertEquals(2, s.nameStat().fp());
        assertEquals(2, s.nameStat().fn());
        assertEquals(5.0 / 7, s.assignCorrect() / (double) s.assignTotal(), 1e-9, "组别归属应为 5/7");

        // 其余维度应全对：ruleMapping 逐子字段 accuracy = 1.0（验证 §8.1 兜底口径无假错）
        assertTrue(s.ruleTotal() > 0, "应产生 ruleMapping 子字段计数");
        s.ruleFieldStats().forEach((field, st) ->
                assertEquals(1.0, st.accuracy(), 1e-9, "ruleMapping 子字段不应有假错：" + field));
        assertTrue(s.ruleFieldStats().size() >= ruleFieldCount(), "子字段计数应覆盖全部维度");
        assertTrue(s.jerseyStat().empty(), "形态 A 无号码字段，号码指标应为空");
    }

    /** 标量子字段 9 + rule 子字段 7 + roundRules 1 = 17。 */
    private static int ruleFieldCount() {
        return 9 + 7 + 1;
    }

    /**
     * Schema §10 勘误：drawMode/groups 规范位置=组别级（形态 A）/顶层（形态 B），ruleMapping 内嵌属排版失误；
     * 兼容双读但优先级必须为「组别/顶层优先，ruleMapping 兜底」。两处同时存在且值不同时，必须取组别/顶层值。
     */
    @Test
    void drawModeAndGroups_canonicalPositionShouldOverrideRuleMapping() throws Exception {
        // 形态 B：顶层 "manual-groups" vs 顶层 ruleMapping 内 "auto" → 必取顶层值
        String draftFormB = """
                {
                  "schemaVersion": 1,
                  "sportType": { "value": 1, "confidence": "high" },
                  "participantType": { "value": 1, "confidence": "high" },
                  "tournament": { "name": { "value": "临时验证用赛例（假名）", "confidence": "high" } },
                  "drawMode": { "value": "manual-groups", "confidence": "high" },
                  "groups": { "value": [[0, 1]], "confidence": "high" },
                  "ruleMapping": {
                    "drawMode": { "value": "auto", "confidence": "high" },
                    "groups": { "value": null, "confidence": null }
                  }
                }
                """;
        EvalModel.Side b = DraftExpectedLoader.loadDraft(new ObjectMapper().readTree(draftFormB));
        assertEquals("manual-groups", b.topDrawMode.value().asText(), "§10：顶层优先于 ruleMapping 内嵌值");
        assertEquals("manual-groups", b.topRuleMapping.drawMode.value().asText(),
                "计分用的 rm.drawMode 应同步为规范位置取值");
        assertEquals("[[0,1]]", b.topRuleMapping.groups.value().toString(), "§10：顶层 groups 优先");

        // 形态 A：组别级 "manual-groups" vs 组别 ruleMapping 内 "auto" → 必取组别值
        String draftFormA = """
                {
                  "schemaVersion": 1,
                  "sportType": { "value": 0, "confidence": "high" },
                  "participantType": { "value": 0, "confidence": "high" },
                  "tournament": { "name": { "value": "临时验证用赛例（假名）", "confidence": "high" } },
                  "divisions": [
                    {
                      "name": { "value": "甲组（假名示例）", "confidence": "high" },
                      "playerCount": { "value": 1, "confidence": "high" },
                      "drawMode": { "value": "manual-groups", "confidence": "high" },
                      "groups": { "value": [[0], [1]], "confidence": "high" },
                      "players": [
                        { "name": { "value": "张三", "confidence": "high" } },
                        { "name": { "value": "李四", "confidence": "high" } }
                      ],
                      "ruleMapping": {
                        "drawMode": { "value": "auto", "confidence": "high" },
                        "groups": { "value": null, "confidence": null }
                      }
                    }
                  ]
                }
                """;
        EvalModel.Side a = DraftExpectedLoader.loadDraft(new ObjectMapper().readTree(draftFormA));
        assertEquals("manual-groups", a.divisions.get(0).drawMode.value().asText(), "§10：组别级优先于 ruleMapping 内嵌值");
        assertEquals("[[0],[1]]", a.divisions.get(0).ruleMapping.groups.value().toString(), "§10：组别级 groups 优先");

        // 兜底路径：规范位置缺省时回退 ruleMapping 内嵌值（兼容旧排版）
        String draftFallback = draftFormA.replace(
                "      \"drawMode\": { \"value\": \"manual-groups\", \"confidence\": \"high\" },\n      \"groups\": { \"value\": [[0], [1]], \"confidence\": \"high\" },\n", "");
        EvalModel.Side fb = DraftExpectedLoader.loadDraft(new ObjectMapper().readTree(draftFallback));
        assertEquals("auto", fb.divisions.get(0).drawMode.value().asText(), "组别级缺省时应回退 ruleMapping 内嵌值");

        // expected 侧（平铺值）同样遵循顶层优先
        String expectedFormB = draftFormB
                .replace("{ \"value\": \"manual-groups\", \"confidence\": \"high\" }", "\"manual-groups\"")
                .replace("{ \"value\": \"auto\", \"confidence\": \"high\" }", "\"auto\"")
                .replace("{ \"value\": [[0, 1]], \"confidence\": \"high\" }", "[[0, 1]]");
        EvalModel.Side eb = DraftExpectedLoader.loadExpected(new ObjectMapper().readTree(expectedFormB));
        assertEquals("manual-groups", eb.topDrawMode.value().asText(), "expected 侧顶层平铺值直读");
    }

    /**
     * §6.3/§8.1：羽毛球 rule.decidingPointsToWin 恒归 null，roundRules 缺省 forceFullGames null→false。
     * 场景：模型把 gamesToWin=2 误塞进 deciding，且 roundRules 未给 forceFullGames ⇒ 投影后应全对。
     */
    @Test
    void badmintonRuleDecidingAndRoundForce_defaultsNormalizedBeforeScoring() throws IOException {
        String expectedJson = """
                {
                  "sportType": 0, "participantType": 1,
                  "tournament": { "name": "测试赛（假名）" },
                  "teams": [ { "name": "甲队" } ],
                  "ruleMapping": {
                    "tournamentType": 1, "knockoutSlots": 4, "qualifiersPerGroup": 2,
                    "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21, "decidingPointsToWin": null,
                              "enableDeuce": true, "capPoint": 30, "forceFullGames": false },
                    "roundRules": [
                      { "stageType": 0, "roundNum": 0, "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21,
                        "decidingPointsToWin": null, "enableDeuce": true, "capPoint": 30, "forceFullGames": false } },
                      { "stageType": 1, "roundNum": 1, "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21,
                        "decidingPointsToWin": null, "enableDeuce": true, "capPoint": 30, "forceFullGames": false } }
                    ]
                  }
                }
                """;
        String draftJson = """
                {
                  "sportType": { "value": 0, "confidence": "high" },
                  "participantType": { "value": 1, "confidence": "high" },
                  "tournament": { "name": { "value": "测试赛（假名）", "confidence": "high" } },
                  "teams": [ { "name": { "value": "甲队", "confidence": "high" } } ],
                  "ruleMapping": {
                    "tournamentType": { "value": 1, "confidence": "high" },
                    "knockoutSlots": { "value": 4, "confidence": "high" },
                    "qualifiersPerGroup": { "value": 2, "confidence": "high" },
                    "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21, "decidingPointsToWin": 2,
                              "enableDeuce": true, "capPoint": 30, "forceFullGames": null },
                    "roundRules": [
                      { "stageType": 0, "roundNum": 0, "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21,
                        "decidingPointsToWin": 2, "enableDeuce": true, "capPoint": 30, "forceFullGames": null } },
                      { "stageType": 1, "roundNum": 1, "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21,
                        "decidingPointsToWin": 2, "enableDeuce": true, "capPoint": 30, "forceFullGames": null } }
                    ]
                  }
                }
                """;
        ObjectMapper mapper = new ObjectMapper();
        EvalModel.Side e = DraftExpectedLoader.loadExpected(mapper.readTree(expectedJson));
        EvalModel.Side d = DraftExpectedLoader.loadDraft(mapper.readTree(draftJson));

        assertNull(d.topRuleMapping.rule.get("decidingPointsToWin").value(), "羽毛球 rule.deciding 应归 null");
        JsonNode rr0 = d.topRuleMapping.roundRules.get(0).get("rule");
        assertTrue(rr0.get("decidingPointsToWin").isNull(), "roundRules.deciding 应归 null");
        assertFalse(rr0.get("forceFullGames").asBoolean(), "roundRules.forceFullGames null→false");

        EvalScorer.SampleScore s = EvalScorer.score("badminton-rule-defaults", e, d);
        assertEquals(17, s.ruleTotal(), "9 标量 + 7 rule + roundRules = 17");
        assertEquals(s.ruleTotal(), s.ruleCorrect(), "§8.1 投影后规则映射应全对");
    }

    private static JsonNode readClasspathJson(String resource) {
        try (InputStream in = EvalFixtureTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, "fixture 缺失：" + resource);
            return new ObjectMapper().readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
