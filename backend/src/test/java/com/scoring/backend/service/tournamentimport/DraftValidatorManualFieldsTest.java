package com.scoring.backend.service.tournamentimport;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 校验器对人工录入字段的豁免边界：只免该路径自身的"置信配对 + evidence 锚定"，
 * 并且把该字段人工编辑前的出处继续借给未改动的子字段；名单、号码、队长、重复等校验一律照旧。
 */
class DraftValidatorManualFieldsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 锚定文本：每行都含 "号码 姓名 位置"，与下方 evidence.quote 对得上 */
    private static MapAnchoringTextProvider provider() {
        return new MapAnchoringTextProvider()
                .put("row", 2, "1 张三 主攻 队长")
                .put("row", 3, "2 李四 副攻")
                .put("row", 4, "3 王五 二传")
                .put("row", 5, "4 赵六 接应")
                .put("row", 6, "5 孙七 自由人")
                .put("row", 7, "6 周八 主攻")
                .put("row", 12, "1 张山 主攻 队长")
                .put("row", 13, "2 李水 副攻")
                .put("row", 14, "3 王川 二传")
                .put("row", 15, "4 赵海 接应")
                .put("row", 16, "5 孙河 自由人")
                .put("row", 17, "6 周湖 主攻")
                .put("sheet", "名册", "甲队 乙队 报名名单")
                .put("sheet", "规程", "2026 排球联赛 五局三胜")
                .put("page", 1, "2026 排球联赛秩序册");
    }

    private static Draft.Evidence ev(String source, Object ref, String quote) {
        Draft.Evidence e = new Draft.Evidence();
        e.setSource(source);
        e.setRef(ref);
        e.setQuote(quote);
        return e;
    }

    /** AI 抽取形态：姓名自带出处，号码/队长/自由人 evidence=[] 借姓名出处（合法旧记录） */
    private static String member(String name, int row, int jersey, boolean captain) {
        return """
                {"name":{"value":"%s","confidence":"high","evidence":[{"source":"row","ref":%d,"quote":"%d %s 主攻"}]},
                 "jerseyNumber":{"value":%d,"confidence":"high","evidence":[]},
                 "captain":{"value":%s,"confidence":"high","evidence":[]},
                 "libero":{"value":false,"confidence":"high","evidence":[]}}"""
                .formatted(name, row, jersey, name, jersey, captain ? "true" : "false");
    }

    /** 人工改过姓名的形态：姓名 wrapper 已被改写成 evidence=[]，其余字段原样（仍借姓名出处） */
    private static String manualNameMember(String name, int jersey, boolean captain) {
        return """
                {"name":{"value":"%s","confidence":"high","evidence":[]},
                 "jerseyNumber":{"value":%d,"confidence":"high","evidence":[]},
                 "captain":{"value":%s,"confidence":"high","evidence":[]},
                 "libero":{"value":false,"confidence":"high","evidence":[]}}"""
                .formatted(name, jersey, captain ? "true" : "false");
    }

    private static String team(String name, String sheetRef, List<String> members) {
        return """
                {"name":{"value":"%s","confidence":"high","evidence":[{"source":"sheet","ref":"%s","quote":"%s"}]},
                 "seed":{"value":null,"confidence":null,"evidence":[]},
                 "members":[%s]}"""
                .formatted(name, sheetRef, name, String.join(",", members));
    }

    private static Draft draft(String teamsJson) throws Exception {
        String json = """
                {"schemaVersion":1,
                 "sportType":{"value":1,"confidence":"high","evidence":[{"source":"page","ref":1,"quote":"2026 排球联赛秩序册"}]},
                 "participantType":{"value":1,"confidence":"high","evidence":[{"source":"sheet","ref":"名册","quote":"报名名单"}]},
                 "tournament":{"name":{"value":"2026 排球联赛","confidence":"high",
                       "evidence":[{"source":"sheet","ref":"规程","quote":"2026 排球联赛"}]},
                     "location":{"value":null,"confidence":null,"evidence":[]}},
                 "teams":[%s],
                 "ruleMapping":{"status":"OK","evidence":[{"source":"sheet","ref":"规程","quote":"2026 排球联赛 五局三胜"}],
                   "tournamentType":{"value":0,"confidence":"high"},
                   "knockoutSlots":{"value":null,"confidence":null},
                   "knockoutRounds":{"value":null,"confidence":null},
                   "qualifiersPerGroup":{"value":null,"confidence":null},
                   "roundRobinRounds":{"value":null,"confidence":null},
                   "rankingPriorities":{"value":null,"confidence":null},
                   "thirdPlaceEnabled":{"value":null,"confidence":null},
                   "drawMode":{"value":"auto","confidence":"high"},
                   "groups":{"value":null,"confidence":null},
                   "rule":{"bestOf":5,"gamesToWin":3,"pointsToWin":25},
                   "roundRules":[]}}
                """.formatted(teamsJson);
        return MAPPER.readValue(json, Draft.class);
    }

    private static String sixMembers(String first, int baseRow, int baseJersey) {
        return List.of(
                member(first, baseRow, baseJersey, true),
                member("李四", baseRow + 1, baseJersey + 1, false),
                member("王五", baseRow + 2, baseJersey + 2, false),
                member("赵六", baseRow + 3, baseJersey + 3, false),
                member("孙七", baseRow + 4, baseJersey + 4, false),
                member("周八", baseRow + 5, baseJersey + 5, false)).stream()
                .reduce(new StringBuilder(), (sb, s) -> sb.append(sb.length() == 0 ? "" : ",").append(s),
                        (a, b) -> a)
                .toString();
    }

    private static ValidationResult validate(Draft draft,
                                             Map<String, List<Draft.Evidence>> manualBasis) {
        return new DraftValidator(provider(), manualBasis).validate(draft);
    }

    private static boolean hasBlockingOn(ValidationResult result, String path) {
        return result.getBlockings().stream().anyMatch(issue -> path.equals(issue.getPath()));
    }

    // ---------- 豁免只作用于人工字段自身 ----------

    /** 基线：无人工登记时，"high + evidence=[]" 就是配对阻断（证明豁免确实必要） */
    @Test
    void evidenceLessHighConfidenceBlocksWithoutManualDeclaration() throws Exception {
        Draft draft = draft(team("甲队", "名册", List.of(sixMembers("张三", 2, 1))) + ","
                + team("乙队", "名册", List.of(sixMembers("张山", 12, 11))));
        ValidationResult plain = validate(draft, Map.of());
        assertTrue(plain.isSubmittable(), "AI 原始形态应可提交：" + plain.getBlockings());

        Draft manualStyled = draft(team("甲队", "名册", List.of(
                manualNameMember("张三丰", 1, true),
                member("李四", 3, 2, false), member("王五", 4, 3, false),
                member("赵六", 5, 4, false), member("孙七", 6, 5, false),
                member("周八", 7, 6, false))) + ","
                + team("乙队", "名册", List.of(sixMembers("张山", 12, 11))));
        ValidationResult unregistered = validate(manualStyled, Map.of());
        assertTrue(hasBlockingOn(unregistered, "teams[0].members[0].name"),
                "未登记的 evidence 空 high 姓名必须阻断：" + unregistered.getBlockings());
        assertTrue(hasBlockingOn(unregistered, "teams[0].members[0].jerseyNumber"),
                "姓名失去出处后，借出处的号码也应阻断：" + unregistered.getBlockings());
    }

    /** 登记后：姓名自身放行；未改动的号码沿用姓名编辑前的出处，仍然可提交 */
    @Test
    void manualNameKeepsBorrowingSiblingsSubmittable() throws Exception {
        Draft manualStyled = draft(team("甲队", "名册", List.of(
                manualNameMember("张三丰", 1, true),
                member("李四", 3, 2, false), member("王五", 4, 3, false),
                member("赵六", 5, 4, false), member("孙七", 6, 5, false),
                member("周八", 7, 6, false))) + ","
                + team("乙队", "名册", List.of(sixMembers("张山", 12, 11))));

        ValidationResult result = validate(manualStyled, Map.of(
                "teams[0].members[0].name",
                List.of(ev("row", 2, "1 张三 主攻"))));

        assertFalse(hasBlockingOn(result, "teams[0].members[0].name"),
                "人工姓名不该再要求出处：" + result.getBlockings());
        assertFalse(hasBlockingOn(result, "teams[0].members[0].jerseyNumber"),
                "未改动的号码应继续借姓名编辑前的出处：" + result.getBlockings());
        assertTrue(result.isSubmittable(), "整份草稿应仍可提交：" + result.getBlockings());
    }

    /** 没有可继承的出处时（AI 本来就没抽到姓名出处），号码该阻断还是阻断——豁免不扩大 */
    @Test
    void manualNameWithoutBasisDoesNotRescueSiblings() throws Exception {
        Draft manualStyled = draft(team("甲队", "名册", List.of(
                manualNameMember("张三丰", 1, true),
                member("李四", 3, 2, false), member("王五", 4, 3, false),
                member("赵六", 5, 4, false), member("孙七", 6, 5, false),
                member("周八", 7, 6, false))) + ","
                + team("乙队", "名册", List.of(sixMembers("张山", 12, 11))));

        ValidationResult result = validate(manualStyled, Map.of("teams[0].members[0].name", List.of()));
        assertTrue(hasBlockingOn(result, "teams[0].members[0].jerseyNumber"),
                "无继承出处时号码仍缺配对出处：" + result.getBlockings());
        assertFalse(hasBlockingOn(result, "teams[0].members[0].name"), "人工姓名自身仍应放行");
    }

    /** 豁免只针对"有无出处"：人工字段的取值域与 value/confidence 一致性仍在复算 */
    @Test
    void manualFieldStillSubjectToConfidenceDomainAndPairing() throws Exception {
        String illegalConfidence = """
                {"name":{"value":"张三丰","confidence":"mid","evidence":[]},
                 "jerseyNumber":{"value":1,"confidence":"high","evidence":[{"source":"row","ref":2,"quote":"1 张三丰"}]},
                 "captain":{"value":true,"confidence":"high","evidence":[]},
                 "libero":{"value":false,"confidence":"high","evidence":[]}}""";
        Draft d = draft(team("甲队", "名册", List.of(illegalConfidence,
                member("李四", 3, 2, false), member("王五", 4, 3, false), member("赵六", 5, 4, false),
                member("孙七", 6, 5, false), member("周八", 7, 6, false))) + ","
                + team("乙队", "名册", List.of(sixMembers("张山", 12, 11))));
        ValidationResult illegal = validate(d, Map.of("teams[0].members[0].name", List.of()));
        assertTrue(illegal.getBlockings().stream().anyMatch(i -> i.getMessage().contains("取值非法")),
                "人工字段也应复算 confidence 取值域：" + illegal.getBlockings());

        String nullValueHighConfidence = """
                {"name":{"value":null,"confidence":"high","evidence":[]},
                 "jerseyNumber":{"value":1,"confidence":"high","evidence":[{"source":"row","ref":2,"quote":"1 张三丰"}]},
                 "captain":{"value":true,"confidence":"high","evidence":[]},
                 "libero":{"value":false,"confidence":"high","evidence":[]}}""";
        Draft mismatch = draft(team("甲队", "名册", List.of(nullValueHighConfidence,
                member("李四", 3, 2, false), member("王五", 4, 3, false), member("赵六", 5, 4, false),
                member("孙七", 6, 5, false), member("周八", 7, 6, false))) + ","
                + team("乙队", "名册", List.of(sixMembers("张山", 12, 11))));
        ValidationResult result = validate(mismatch, Map.of("teams[0].members[0].name", List.of()));
        assertTrue(result.getBlockings().stream().anyMatch(i -> i.getMessage().contains("value 不能为 null")),
                "人工字段 high 却无值仍应阻断：" + result.getBlockings());
    }

    /** 只登记姓名，不代表整队免检：别的字段伪造出处照样阻断 */
    @Test
    void exemptionDoesNotSpreadToOtherPaths() throws Exception {
        Draft d = draft(team("甲队", "名册", List.of(
                manualNameMember("张三丰", 1, true),
                member("李四", 3, 2, false), member("王五", 4, 3, false),
                member("赵六", 5, 4, false), member("孙七", 6, 5, false),
                member("周八", 7, 6, false))) + ","
                + team("乙队", "名册", List.of(sixMembers("张山", 12, 11))));
        // 乙队首位姓名被抬成 high 却无出处，且没有登记人工：配对检查必须照旧拦
        d.getTeams().get(1).getMembers().get(0).getName().setEvidence(List.of());

        ValidationResult result = validate(d, Map.of("teams[0].members[0].name",
                List.of(ev("row", 2, "1 张三 主攻"))));
        assertTrue(hasBlockingOn(result, "teams[1].members[0].name"),
                "未登记路径的配对检查必须照旧：" + result.getBlockings());
        assertTrue(hasBlockingOn(result, "teams[1].members[0].jerseyNumber"),
                "豁免不得外溢到同队其他字段：" + result.getBlockings());
        assertFalse(hasBlockingOn(result, "teams[0].members[0].name"), "已登记路径仍应放行");
    }

    // ---------- 业务校验不因人工而放松 ----------

    /** 人工改出重名 / 队内号码重复 / 队长缺失，依旧各自报警或阻断 */
    @Test
    void rosterRulesStillApplyToManualEdits() throws Exception {
        String teamA = team("甲队", "名册", List.of(
                manualNameMember("张山", 1, true),          // 人工改成与乙队队长同名
                member("李四", 3, 2, false), member("王五", 4, 3, false),
                member("赵六", 5, 1, false),                 // 队内号码与首位重复
                member("孙七", 6, 5, false), member("周八", 7, 6, false)));
        Draft d = draft(teamA + "," + team("乙队", "名册", List.of(sixMembers("张山", 12, 11))));

        ValidationResult result = validate(d, Map.of("teams[0].members[0].name", List.of()));

        assertTrue(result.hasBlockingRule("jersey-number"), "队内号码重复仍应阻断：" + result.getBlockings());
        assertTrue(result.getBlockings().stream().anyMatch(i -> i.getMessage().contains("队内号码重复")),
                result.getBlockings().toString());
        assertTrue(result.getWarnings().stream().anyMatch(i -> i.getMessage().contains("张山")),
                "跨队重名仍应给 warning：" + result.getWarnings());
    }

    /** 双打 members 走人工：跳过逐名锚定，但"恰好 2 人"的名单校验仍在 */
    @Test
    void manualMembersSkipAnchoringButKeepSizeRule() throws Exception {
        String doubles = """
                {"schemaVersion":1,
                 "sportType":{"value":0,"confidence":"high","evidence":[{"source":"page","ref":1,"quote":"2026 排球联赛秩序册"}]},
                 "participantType":{"value":0,"confidence":"high","evidence":[{"source":"page","ref":1,"quote":"2026 排球联赛秩序册"}]},
                 "tournament":{"name":{"value":"2026 排球联赛","confidence":"high",
                       "evidence":[{"source":"page","ref":1,"quote":"2026 排球联赛秩序册"}]}},
                 "divisions":[{"name":{"value":"男双","confidence":"high",
                            "evidence":[{"source":"page","ref":1,"quote":"男双"}]},
                     "playerCount":{"value":2,"confidence":"high","evidence":[]},
                     "players":[
                       {"name":{"value":"张三丰","confidence":"high","evidence":[]},
                        "seed":{"value":null,"confidence":null,"evidence":[]},
                        "members":["甲一","甲二"]},
                       {"name":{"value":"李四","confidence":"high",
                         "evidence":[{"source":"page","ref":1,"quote":"2026 排球联赛秩序册"}]},
                        "seed":{"value":null,"confidence":null,"evidence":[]},
                        "members":["乙一","乙二"]}],
                     "ruleMapping":{"status":"OK","evidence":[{"source":"page","ref":1,"quote":"男双"}],
                       "tournamentType":{"value":0,"confidence":"high"},"roundRules":[],
                       "rule":{"bestOf":3,"gamesToWin":2,"pointsToWin":21}}}]}
                """;
        Draft d = MAPPER.readValue(doubles, Draft.class);

        ValidationResult withoutManual = new DraftValidator(provider()).validate(d);
        assertTrue(hasBlockingOn(withoutManual, "divisions[0].players[0].name"),
                "未登记的人工姓名应被配对规则拦下：" + withoutManual.getBlockings());

        ValidationResult result = validate(d, Map.of(
                "divisions[0].players[0].name", List.of(),
                "divisions[0].players[0].members", List.of()));
        assertFalse(hasBlockingOn(result, "divisions[0].players[0].members"),
                "人工成员不该被名单数量规则误伤：" + result.getBlockings());
        assertFalse(result.getWarnings().stream()
                        .anyMatch(i -> i.getPath().startsWith("divisions[0].players[0].members")),
                "人工成员不应再逐名锚定：" + result.getWarnings());

        d.getDivisions().get(0).getPlayers().get(0).setMembers(List.of("只有一人"));
        ValidationResult shortened = validate(d, Map.of(
                "divisions[0].players[0].name", List.of(),
                "divisions[0].players[0].members", List.of()));
        assertTrue(shortened.hasBlockingRule("members-size"),
                "双打成员数校验必须保留：" + shortened.getBlockings());
    }

    /** 形态 A 的 seed 同样靠姓名出处兜底：人工姓名 + 继承出处 ⇒ 不误伤；无继承出处 ⇒ 照旧阻断 */
    @Test
    void individualSeedFollowsSameInheritanceRule() throws Exception {
        String singles = """
                {"schemaVersion":1,
                 "sportType":{"value":0,"confidence":"high","evidence":[{"source":"page","ref":1,"quote":"秩序册"}]},
                 "participantType":{"value":0,"confidence":"high","evidence":[{"source":"page","ref":1,"quote":"秩序册"}]},
                 "tournament":{"name":{"value":"羽毛球赛","confidence":"high",
                       "evidence":[{"source":"page","ref":1,"quote":"秩序册"}]}},
                 "divisions":[{"name":{"value":"男单","confidence":"high","evidence":[]},
                     "playerCount":{"value":1,"confidence":"high","evidence":[]},
                     "players":[
                       {"name":{"value":"张三丰","confidence":"high","evidence":[]},
                        "seed":{"value":3,"confidence":"high","evidence":[]}},
                       {"name":{"value":"李四","confidence":"high",
                         "evidence":[{"source":"page","ref":1,"quote":"秩序册"}]}}],
                     "ruleMapping":{"status":"OK","evidence":[{"source":"page","ref":1,"quote":"男单"}],
                       "tournamentType":{"value":0,"confidence":"high"},"roundRules":[],
                       "rule":{"bestOf":3,"gamesToWin":2,"pointsToWin":21}}}]}
                """;
        Draft d = MAPPER.readValue(singles, Draft.class);

        ValidationResult orphan = validate(d, Map.of("divisions[0].players[0].name", List.of()));
        assertTrue(hasBlockingOn(orphan, "divisions[0].players[0].seed"),
                "姓名没有可继承出处时种子仍算缺配对：" + orphan.getBlockings());

        ValidationResult inherited = validate(d, Map.of("divisions[0].players[0].name",
                List.of(ev("page", 1, "秩序册"))));
        assertFalse(hasBlockingOn(inherited, "divisions[0].players[0].seed"),
                "继承出处后种子应放行：" + inherited.getBlockings());
    }
}
