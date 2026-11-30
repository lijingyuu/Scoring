package com.scoring.backend.service.tournamentimport;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 人工录入字段（manualFields）单测：白名单边界、值一致性、生效草稿改写，以及 original 归属
 * （删/移后下标复用不得串到别行、凭空引文不予采信、点选确认只改 confidence 可容许但还原）。
 */
class ManualFieldsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 同时含形态 A（divisions/players/members）与形态 B（teams/members）的最小草稿 */
    private static ObjectNode draft() throws Exception {
        return (ObjectNode) MAPPER.readTree("""
                {
                  "schemaVersion": 1,
                  "tournament": {
                    "name": {"value": "测试赛", "confidence": "high",
                      "evidence": [{"source": "sheet", "ref": "名册", "quote": "测试赛"}]},
                    "location": {"value": null, "confidence": null, "evidence": []}
                  },
                  "divisions": [{
                    "name": {"value": "男单", "confidence": "high", "evidence": []},
                    "playerCount": {"value": 2, "confidence": "high", "evidence": []},
                    "players": [
                      {"name": {"value": "甲", "confidence": "high",
                        "evidence": [{"source": "row", "ref": 3, "quote": "1 甲 张三"}]},
                       "seed": {"value": null, "confidence": null, "evidence": []},
                       "members": ["甲", "乙"]},
                      {"name": {"value": "乙", "confidence": "low",
                        "evidence": [{"source": "row", "ref": 4, "quote": "2 乙 李四"}]},
                       "seed": {"value": 1, "confidence": "high",
                        "evidence": [{"source": "row", "ref": 4, "quote": "2 乙 李四"}]}}
                    ]
                  }],
                  "teams": [
                    {"name": {"value": "甲队", "confidence": "high",
                      "evidence": [{"source": "row", "ref": 2, "quote": "甲队"}]},
                     "members": [
                       {"name": {"value": "张三", "confidence": "low",
                         "evidence": [{"source": "row", "ref": 3, "quote": "1 张三 主攻"}]},
                        "jerseyNumber": {"value": 1, "confidence": "high", "evidence": []},
                        "captain": {"value": true, "confidence": "high", "evidence": []},
                        "libero": {"value": false, "confidence": "high", "evidence": []}}
                     ]},
                    {"name": {"value": "乙队", "confidence": "high",
                      "evidence": [{"source": "row", "ref": 9, "quote": "乙队"}]},
                     "members": [
                       {"name": {"value": "王五", "confidence": "high",
                         "evidence": [{"source": "row", "ref": 10, "quote": "3 王五 副攻"}]}}
                     ]}
                  ]
                }
                """);
    }

    private static Map<String, ManualFields.Entry> parse(String json) throws Exception {
        return ManualFields.parse(MAPPER.readTree(json));
    }

    /** 模拟复核页：先把新值写进草稿，再按契约声明同值的人工字段 */
    private static void setDraftValue(ObjectNode root, String path, String valueJson) throws Exception {
        String[] parts = path.split("\\.");
        JsonNode node = root;
        for (int i = 0; i < parts.length - 1; i++) {
            String part = parts[i];
            int bracket = part.indexOf('[');
            if (bracket < 0) {
                node = node.get(part);
            } else {
                node = node.get(part.substring(0, bracket)).get(Integer.parseInt(
                        part.substring(bracket + 1, part.indexOf(']', bracket + 1))));
            }
        }
        String leaf = parts[parts.length - 1];
        JsonNode current = node.get(leaf);
        if (current != null && current.isObject()) {
            ((ObjectNode) current).set("value", MAPPER.readTree(valueJson));
        } else {
            ((ObjectNode) node).set(leaf, MAPPER.readTree(valueJson));
        }
    }

    // ---------- 白名单 ----------

    @Test
    void whitelistCoversAllAgreedPaths() {
        for (String path : new String[]{
                "tournament.name", "tournament.location",
                "divisions[0].players[1].name", "divisions[0].players[1].seed",
                "divisions[0].players[1].members",
                "teams[1].name", "teams[1].seed",
                "teams[0].members[0].name", "teams[0].members[0].jerseyNumber",
                "teams[0].members[0].captain", "teams[0].members[0].libero"}) {
            assertTrue(ManualFields.target(path).isPresent(), "白名单应包含 " + path);
        }
    }

    /** 组别名、人数、规则映射、形态字段等一律不放开 */
    @Test
    void rejectsPathsOutsideWhitelist() throws Exception {
        for (String path : new String[]{
                "divisions[0].name", "divisions[0].playerCount", "divisions[0].excluded",
                "divisions[0].players[0].org", "divisions[0].players[0].jerseyNumber",
                "teams[0].members[0].position", "ruleMapping.tournamentType",
                "divisions[0].ruleMapping.rule.bestOf", "sportType", "participantType",
                "extractionFailures", "meta.fileName", "crossCheck.disagreements[0].path"}) {
            assertFalse(ManualFields.target(path).isPresent(), "不应放开 " + path);
            ObjectNode root = draft();
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> ManualFields.applyAndMerge(root,
                            parse("{" + quote(path) + ":{\"value\":\"x\"}}"), Map.of(), root), path);
            assertTrue(e.getMessage().contains("白名单"), e.getMessage());
        }
    }

    /** 条目只认 value / original：多塞 evidence 即伪造出处；缺 value 也不允许当清空用 */
    @Test
    void rejectsUnknownEntryKeysAndMissingValue() throws Exception {
        ObjectNode root = draft();
        IllegalArgumentException evidence = assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(root, parse("""
                        {"tournament.location":{"value":null,"evidence":[{"source":"page","ref":1,"quote":"伪造"}]}}"""),
                        Map.of(), root.deepCopy()));
        assertTrue(evidence.getMessage().contains("未知键"), evidence.getMessage());

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(root,
                        parse("{\"tournament.location\":{\"original\":null}}"), Map.of(), root.deepCopy()));
        assertTrue(missing.getMessage().contains("缺少 value"), missing.getMessage());
    }

    // ---------- 生效草稿改写 ----------

    /** 人工值改写成规范 wrapper：confidence 随 value 是否为空推导，evidence 恒空 */
    @Test
    void appliesCanonicalWrapperAndTreatsNullAsManualClear() throws Exception {
        ObjectNode stored = draft();
        ObjectNode incoming = draft();
        setDraftValue(incoming, "tournament.name", "\"人工赛事名\"");

        ManualFields.applyAndMerge(incoming, parse("""
                {"tournament.name":{"value":"人工赛事名","original":{"value":"测试赛","confidence":"high",
                   "evidence":[{"source":"sheet","ref":"名册","quote":"测试赛"}]}},
                 "tournament.location":{"value":null}}"""), Map.of(), stored);

        JsonNode name = incoming.path("tournament").path("name");
        assertEquals("人工赛事名", name.path("value").asText());
        assertEquals("high", name.path("confidence").asText());
        assertTrue(name.path("evidence").isArray() && name.path("evidence").isEmpty(),
                "人工字段不得携带原文证据：" + name);
        JsonNode location = incoming.path("tournament").path("location");
        assertTrue(location.path("value").isNull());
        assertTrue(location.path("confidence").isNull(), "value 为空即人工清除，置信度回到 null");
    }

    /** 双打 members 保持裸数组，不套 wrapper */
    @Test
    void membersStayBareArray() throws Exception {
        ObjectNode stored = draft();
        ObjectNode incoming = draft();
        setDraftValue(incoming, "divisions[0].players[0].members", "[\"张三丰\",\"李四\"]");

        ManualFields.applyAndMerge(incoming, parse("""
                {"divisions[0].players[0].members":{"value":["张三丰","李四"],
                  "original":["甲","乙"]}}"""), Map.of(), stored);

        JsonNode members = incoming.path("divisions").get(0).path("players").get(0).path("members");
        assertTrue(members.isArray(), "members 必须是裸数组：" + members);
        assertEquals(2, members.size());
        assertEquals("李四", members.get(1).asText());
    }

    @Test
    void rejectsWrongValueTypes() throws Exception {
        assertTypeRejected("divisions[0].players[1].seed", "\"12\"");
        assertTypeRejected("teams[0].members[0].jerseyNumber", "\"1\"");
        assertTypeRejected("teams[0].members[0].captain", "\"true\"");
        assertTypeRejected("teams[0].members[0].name", "1");
        assertTypeRejected("divisions[0].players[0].members", "[\"甲\",2]");
        assertTypeRejected("divisions[0].players[0].members", "{\"a\":1}");
    }

    private static void assertTypeRejected(String path, String value) throws Exception {
        ObjectNode root = draft();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(root,
                        parse("{" + quote(path) + ":{\"value\":" + value + "}}"), Map.of(), root),
                path + "=" + value);
        assertTrue(e.getMessage().contains("必须是"), e.getMessage());
    }

    /** 声明值必须与草稿同值；下标越界/容器缺失同样拒绝 */
    @Test
    void rejectsValueMismatchAndMissingPath() throws Exception {
        ObjectNode root = draft();
        IllegalArgumentException mismatch = assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(root,
                        parse("{\"teams[0].members[0].jerseyNumber\":{\"value\":77}}"), Map.of(), root.deepCopy()));
        assertTrue(mismatch.getMessage().contains("不一致"), mismatch.getMessage());
        assertTrue(mismatch.getMessage().contains("teams[0].members[0].jerseyNumber"), mismatch.getMessage());

        IllegalArgumentException outOfRange = assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(root,
                        parse("{\"teams[5].name\":{\"value\":\"x\"}}"), Map.of(), root.deepCopy()));
        assertTrue(outOfRange.getMessage().contains("不存在"), outOfRange.getMessage());
    }

    /** 旧契约（整份 raw Draft）：已登记人工字段被绕开改动即拒绝，一致则放行 */
    @Test
    void legacyRawBodyMustAgreeWithStoredManualEntries() throws Exception {
        ObjectNode root = draft();
        Map<String, ManualFields.Entry> stored = parse(
                "{\"teams[0].members[0].name\":{\"value\":\"张三\",\"original\":null}}");
        ManualFields.assertConsistent(root, stored);

        setDraftValue(root, "teams[0].members[0].name", "\"改了名\"");
        assertThrows(IllegalArgumentException.class, () -> ManualFields.assertConsistent(root, stored));
    }

    // ---------- original 归属 ----------

    /** 未带 original 的新路径：按该路径从上次草稿推定整份 wrapper */
    @Test
    void derivesOriginalFromStoredDraftWhenOmitted() throws Exception {
        ObjectNode stored = draft();
        ObjectNode incoming = draft();
        setDraftValue(incoming, "teams[0].members[0].jerseyNumber", "9");

        Map<String, ManualFields.Entry> merged = ManualFields.applyAndMerge(incoming,
                parse("{\"teams[0].members[0].jerseyNumber\":{\"value\":9}}"), Map.of(), stored);

        JsonNode original = merged.get("teams[0].members[0].jerseyNumber").original();
        assertEquals(9 - 8, original.path("value").asInt());
        assertEquals("high", original.path("confidence").asText());
    }

    /** 显式 original:null = 新增行，服务端历史不得倒灌 */
    @Test
    void explicitNullOriginalMeansNewEntry() throws Exception {
        ObjectNode stored = draft();
        ObjectNode incoming = draft();
        Map<String, ManualFields.Entry> merged = ManualFields.applyAndMerge(incoming,
                parse("{\"tournament.location\":{\"value\":null,\"original\":null}}"), Map.of(), stored);
        assertNull(merged.get("tournament.location").original());
    }

    /** 凭空写的出处不予采信 */
    @Test
    void rejectsUnattestedOriginal() throws Exception {
        ObjectNode stored = draft();
        ObjectNode incoming = draft();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(incoming, parse("""
                        {"teams[0].members[0].jerseyNumber":{"value":1,"original":{"value":1,"confidence":"high",
                          "evidence":[{"source":"page","ref":99,"quote":"根本没出现过的原文"}]}}}"""),
                        Map.of(), stored));
        assertTrue(e.getMessage().contains("不予采信"), e.getMessage());
    }

    /** 边界：复核页把 low 点选确认成 high 后首次自动保存前又改了值 —— 只允许 confidence 偏差，且留档还原成 low */
    @Test
    void acceptsConfidenceOnlyDifferenceButRestoresServerConfidence() throws Exception {
        ObjectNode stored = draft();   // 上次落库：name confidence=low
        ObjectNode incoming = draft();
        setDraftValue(incoming, "teams[0].members[0].name", "\"张三丰\"");

        Map<String, ManualFields.Entry> merged = ManualFields.applyAndMerge(incoming, parse("""
                {"teams[0].members[0].name":{"value":"张三丰","original":{"value":"张三","confidence":"high",
                  "evidence":[{"source":"row","ref":3,"quote":"1 张三 主攻"}]}}}"""), Map.of(), stored);

        JsonNode original = merged.get("teams[0].members[0].name").original();
        assertEquals("low", original.path("confidence").asText(), "点选确认不得改写留档置信度");
        assertEquals("张三", original.path("value").asText());
        assertEquals("1 张三 主攻", original.path("evidence").get(0).path("quote").asText());
    }

    /** 同上，但值或出处被改动就不属于"只改 confidence"，一律拒绝 */
    @Test
    void rejectsConfidenceToleranceAbuseOnValueOrEvidence() throws Exception {
        ObjectNode stored = draft();

        ObjectNode valueChanged = draft();
        setDraftValue(valueChanged, "teams[0].members[0].name", "\"张三丰\"");
        IllegalArgumentException value = assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(valueChanged, parse("""
                        {"teams[0].members[0].name":{"value":"张三丰","original":{"value":"张叁","confidence":"low",
                          "evidence":[{"source":"row","ref":3,"quote":"1 张三 主攻"}]}}}"""), Map.of(), stored));
        assertTrue(value.getMessage().contains("不予采信"), value.getMessage());

        ObjectNode evidenceChanged = draft();
        setDraftValue(evidenceChanged, "teams[0].members[0].name", "\"张三丰\"");
        IllegalArgumentException evidence = assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(evidenceChanged, parse("""
                        {"teams[0].members[0].name":{"value":"张三丰","original":{"value":"张三","confidence":"low",
                          "evidence":[{"source":"row","ref":3,"quote":"改了引文"}]}}}"""), Map.of(), stored));
        assertTrue(evidence.getMessage().contains("不予采信"), evidence.getMessage());
    }

    /** 回归（删第一人）：原第二人复用 players[0] 后，快照必须是乙自己的，不能沿用被删的甲 */
    @Test
    void deleteFirstPlayerReindexKeepsInheritedRowOriginal() throws Exception {
        ObjectNode storedDraft = draft();
        Map<String, ManualFields.Entry> storedManual = parse("""
                {"divisions[0].players[0].name":{"value":"甲","original":{"value":"甲","confidence":"high",
                  "evidence":[{"source":"row","ref":3,"quote":"1 甲 张三"}]}}}""");
        ObjectNode incoming = draft();
        ((ArrayNode) incoming.path("divisions").get(0).path("players")).remove(0);

        Map<String, ManualFields.Entry> merged = ManualFields.applyAndMerge(incoming, parse("""
                {"divisions[0].players[0].name":{"value":"乙","original":{"value":"乙","confidence":"low",
                  "evidence":[{"source":"row","ref":4,"quote":"2 乙 李四"}]}}}"""), storedManual, storedDraft);

        JsonNode original = merged.get("divisions[0].players[0].name").original();
        assertEquals("乙", original.path("value").asText(), "复用下标必须换上本行快照");
        assertEquals("2 乙 李四", original.path("evidence").get(0).path("quote").asText());
        assertEquals("low", original.path("confidence").asText());
        assertEquals("乙", incoming.path("divisions").get(0).path("players").get(0)
                .path("name").path("value").asText());
        assertTrue(incoming.path("divisions").get(0).path("players").get(0)
                .path("name").path("evidence").isEmpty(), "改写后不留 AI 出处");
    }

    /** 同一场景但前端没带 original：值变了又无快照，只能拒绝，绝不沿用被删行的 original */
    @Test
    void rejectsReindexedValueChangeWithoutOriginal() throws Exception {
        ObjectNode storedDraft = draft();
        Map<String, ManualFields.Entry> storedManual = parse("""
                {"divisions[0].players[0].name":{"value":"甲","original":{"value":"甲","confidence":"high",
                  "evidence":[{"source":"row","ref":3,"quote":"1 甲 张三"}]}}}""");
        ObjectNode incoming = draft();
        ((ArrayNode) incoming.path("divisions").get(0).path("players")).remove(0);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(incoming,
                        parse("{\"divisions[0].players[0].name\":{\"value\":\"乙\"}}"), storedManual, storedDraft));
        assertTrue(e.getMessage().contains("未提交 original"), e.getMessage());
    }

    /** 回归（跨队移动后刷新再改）：新下标重述快照可验真；第二次改值必须带同一份 original，快照保持锁定 */
    @Test
    void crossTeamMoveThenRefreshAndEditAgain() throws Exception {
        ObjectNode storedDraft = (ObjectNode) MAPPER.readTree("""
                {"schemaVersion":1,"teams":[
                  {"name":{"value":"甲队","confidence":"high","evidence":[]},"members":[
                    {"name":{"value":"李四","confidence":"high","evidence":[{"source":"row","ref":4,"quote":"7 李四"}]},
                     "jerseyNumber":{"value":7,"confidence":"high","evidence":[{"source":"row","ref":4,"quote":"7 李四"}]}}]},
                  {"name":{"value":"乙队","confidence":"high","evidence":[]},"members":[
                    {"name":{"value":"张三","confidence":"high","evidence":[{"source":"row","ref":3,"quote":"1 张三 主攻"}]},
                     "jerseyNumber":{"value":1,"confidence":"high","evidence":[{"source":"row","ref":3,"quote":"1 张三 主攻"}]}}]}
                ]}
                """);
        ObjectNode incoming = (ObjectNode) MAPPER.readTree(storedDraft.toString());
        Map<String, ManualFields.Entry> afterMove = ManualFields.applyAndMerge(incoming, parse("""
                {"teams[1].members[0].jerseyNumber":{"value":1,"original":{"value":1,"confidence":"high",
                  "evidence":[{"source":"row","ref":3,"quote":"1 张三 主攻"}]}}}"""), Map.of(), storedDraft);
        assertEquals("1 张三 主攻", afterMove.get("teams[1].members[0].jerseyNumber")
                .original().path("evidence").get(0).path("quote").asText());

        // 第二次修改：值改成 11，original 原样带回（快照锁定，不随改值漂移）
        setDraftValue(incoming, "teams[1].members[0].jerseyNumber", "11");
        Map<String, ManualFields.Entry> afterSecondEdit = ManualFields.applyAndMerge(incoming, parse("""
                {"teams[1].members[0].jerseyNumber":{"value":11,"original":{"value":1,"confidence":"high",
                  "evidence":[{"source":"row","ref":3,"quote":"1 张三 主攻"}]}}}"""), afterMove, storedDraft);
        assertEquals(1, afterSecondEdit.get("teams[1].members[0].jerseyNumber").original().path("value").asInt());
        assertEquals(11, afterSecondEdit.get("teams[1].members[0].jerseyNumber").value().asInt());

        // 第二次修改若省略 original：同路径已登记且值变了 ⇒ 拒绝（与"上游行被移动"不可区分）
        setDraftValue(incoming, "teams[1].members[0].jerseyNumber", "12");
        assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(incoming,
                        parse("{\"teams[1].members[0].jerseyNumber\":{\"value\":12}}"), afterMove, storedDraft));
    }

    /** 元数据落库 JSON 读回一致（详情缺省 {} 依赖这点） */
    @Test
    void persistsAndReadsBackEntries() throws Exception {
        ObjectNode stored = draft();
        ObjectNode incoming = draft();
        setDraftValue(incoming, "teams[0].members[0].captain", "false");
        Map<String, ManualFields.Entry> merged = ManualFields.applyAndMerge(incoming,
                parse("{\"teams[0].members[0].captain\":{\"value\":false}}"), Map.of(), stored);

        String json = ManualFields.toJson(merged).toString();
        Map<String, ManualFields.Entry> reread = ManualFields.parse(MAPPER.readTree(json));
        assertTrue(reread.get("teams[0].members[0].captain").value().isBoolean());
        assertTrue(reread.get("teams[0].members[0].captain").original().path("evidence").isArray(), json);
        assertTrue(json.contains("\"original\""), json);
    }

    /** 容器整体缺失（空数组 / 没有 tournament 块）报错而非静默跳过 */
    @Test
    void rejectsPathWhoseContainerIsAbsent() throws Exception {
        ObjectNode root = (ObjectNode) MAPPER.readTree("""
                {"schemaVersion":1,"teams":[],"divisions":[]}""");
        IllegalArgumentException teams = assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(root,
                        parse("{\"teams[0].name\":{\"value\":\"x\"}}"), Map.of(), root.deepCopy()));
        assertTrue(teams.getMessage().contains("不存在"), teams.getMessage());

        IllegalArgumentException tournament = assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(root,
                        parse("{\"tournament.name\":{\"value\":\"x\"}}"), Map.of(), root.deepCopy()));
        assertTrue(tournament.getMessage().contains("不存在"), tournament.getMessage());

        IllegalArgumentException division = assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(root,
                        parse("{\"divisions[0].players[0].members\":{\"value\":[]}}"), Map.of(), root.deepCopy()));
        assertTrue(division.getMessage().contains("不存在"), division.getMessage());
    }

    /** 字段节点缺失但声明了非空值：属于"往草稿里塞值"，按值不一致拒绝；声明 null 才允许补齐空 wrapper */
    @Test
    void absentLeafAcceptsOnlyManualClear() throws Exception {
        ObjectNode stored = draft();
        ObjectNode withValue = draft();
        ((ObjectNode) withValue.path("tournament")).remove("location");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ManualFields.applyAndMerge(withValue,
                        parse("{\"tournament.location\":{\"value\":\"体育馆\"}}"), Map.of(), stored));
        assertTrue(e.getMessage().contains("不一致"), e.getMessage());

        ObjectNode withClear = draft();
        ((ObjectNode) withClear.path("tournament")).remove("location");
        ManualFields.applyAndMerge(withClear, parse("{\"tournament.location\":{\"value\":null}}"),
                Map.of(), stored);
        assertTrue(withClear.path("tournament").path("location").path("value").isNull());
        assertTrue(withClear.path("tournament").path("location").path("confidence").isNull());
    }

    /** 空声明合法：本次起不再有人工字段（前端删/移后同步路径的机制） */
    @Test
    void emptyDeclarationClearsManualEntries() throws Exception {
        ObjectNode root = draft();
        Map<String, ManualFields.Entry> merged = ManualFields.applyAndMerge(root, parse("{}"),
                parse("{\"tournament.name\":{\"value\":\"测试赛\",\"original\":null}}"), root.deepCopy());
        assertTrue(merged.isEmpty());
        assertEquals("{}", ManualFields.toJson(merged).toString());
    }

    private static String quote(String value) {
        return "\"" + value + "\"";
    }
}
