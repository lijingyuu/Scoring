package com.scoring.backend.service.tournamentimport;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.domain.dto.CreateTournamentReq;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DraftValidator 单元测试。
 * 数据来源：《AI秩序册一键建赛-中间Schema-v1.0.md》§7.1 / §7.2 黄金样例（假名）+ 针对每条阻断规则的变异用例。
 * 严禁使用 samples/ 目录下的任何真实姓名，本文件全部使用 张三/李四/王五/赵六/孙七/周八 等规范假名。
 */
class DraftValidatorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    /** 所有 builder 共用的"能命中锚定文本库"的 evidence，保证变异用例只触发目标规则 */
    private static Draft.Evidence evOk() {
        return ev("sheet", "规程", "排球联赛采用五局三胜、每局 25 分");
    }

    private static MapAnchoringTextProvider provider;

    @BeforeAll
    static void setUpProvider() {
        provider = new MapAnchoringTextProvider();
        // §7.1 形态 A 的解析文本（page 1~4）
        provider.put("page", 1, "2026 年春季教职工羽毛球赛竞赛规程 设男子单打、男子双打两个组别 2026 年春季教职工羽毛球赛");
        provider.put("page", 2, "比赛地点：学校体育馆 单打采用 21 分每球得分，三局两胜，20 平后净胜 2 分，30 分封顶；"
                + "小组单循环后取前两名进行淘汰赛，决赛前进行三轮淘汰 双打采用单淘汰制，一局 21 分定胜负");
        provider.put("page", 3, "第一组别：男子单打 男子单打 1  张三 2  李四 3  王五 4  赵六（疑似）");
        provider.put("page", 4, "第二组别：男子双打 双打比赛，每对两名队员 张三 / 李四 王五 / 赵六 孙七 / 周八");
        // §7.2 形态 B 的解析文本（sheet + row）
        provider.put("sheet", "规程", "排球联赛采用五局三胜、每局 25 分。2026 排球联赛。采用单循环积分制；五局三胜，前四局 25 分、决胜局 15 分。");
        provider.put("sheet", "名册", "各队报名名单：甲队、乙队");
        provider.put("row", 2, "甲队");
        provider.put("row", 3, "1  张三  主攻  队长");
        provider.put("row", 4, "7  李四  自由人");
        provider.put("row", 5, "3  王五  副攻");
        provider.put("row", 6, "4  赵六  二传");
        provider.put("row", 7, "5  孙七  接应");
        provider.put("row", 8, "6  周八  主攻");
        provider.put("row", 9, "乙队");
        provider.put("row", 10, "8  钱一  主攻  队长");
        provider.put("row", 11, "9  吴二  副攻");
        provider.put("row", 12, "10  郑三  二传");
        provider.put("row", 13, "11  冯四  接应");
        provider.put("row", 14, "12  陈五  主攻");
        provider.put("row", 15, "13  褚六  自由人");
    }

    // ---------- 基础工具 ----------

    private static Draft parse(String json) throws Exception {
        return MAPPER.readValue(json, Draft.class);
    }

    private static ValidationResult validate(Draft d) {
        return new DraftValidator(provider).validate(d);
    }

    private static Draft.Evidence ev(String source, Object ref, String quote) {
        Draft.Evidence e = new Draft.Evidence();
        e.setSource(source);
        e.setRef(ref);
        e.setQuote(quote);
        return e;
    }

    private static <T> Draft.Wrapped<T> w(T value, String confidence) {
        Draft.Wrapped<T> wrapped = new Draft.Wrapped<>();
        wrapped.setValue(value);
        wrapped.setConfidence(confidence);
        return wrapped;
    }

    private static <T> Draft.Wrapped<T> wv(T value, String confidence, Draft.Evidence evidence) {
        Draft.Wrapped<T> wrapped = w(value, confidence);
        wrapped.setEvidence(evidence == null ? null : List.of(evidence));
        return wrapped;
    }

    private static Draft.TournamentBlock tournament(String name) {
        Draft.TournamentBlock tb = new Draft.TournamentBlock();
        tb.setName(wv(name, "high", evOk()));
        tb.setLocation(w(null, null));
        return tb;
    }

    private static Draft baseDraft(int sportType, int participantType) {
        Draft d = new Draft();
        d.setSchemaVersion(1);
        d.setSportType(wv(sportType, "high", evOk()));
        d.setParticipantType(wv(participantType, "high", evOk()));
        d.setTournament(tournament("测试赛"));
        return d;
    }

    private static Draft.RuleMappingDraft okRuleMapping(int tournamentType) {
        Draft.RuleMappingDraft rm = new Draft.RuleMappingDraft();
        rm.setStatus("OK");
        rm.setEvidence(List.of(evOk()));
        rm.setTournamentType(wv(tournamentType, "high", (Draft.Evidence) null));
        rm.setKnockoutSlots(w(null, null));
        rm.setKnockoutRounds(w(null, null));
        rm.setQualifiersPerGroup(w(null, null));
        rm.setRoundRobinRounds(w(null, null));
        rm.setRankingPriorities(w(null, null));
        rm.setThirdPlaceEnabled(w(null, null));
        rm.setDrawMode(w("auto", "high"));
        rm.setGroups(w(null, null));
        rm.setRoundRules(new ArrayList<>());
        rm.setRule(new CreateTournamentReq.RuleConfig());
        return rm;
    }

    private static CreateTournamentReq.RoundRuleConfig rr(int stageType, int roundNum) {
        CreateTournamentReq.RoundRuleConfig c = new CreateTournamentReq.RoundRuleConfig();
        c.setStageType(stageType);
        c.setRoundNum(roundNum);
        c.setRule(new CreateTournamentReq.RuleConfig());
        return c;
    }

    private static Draft.PlayerDraft player(String name) {
        Draft.PlayerDraft p = new Draft.PlayerDraft();
        p.setName(wv(name, "high", evOk()));
        p.setSeed(w(null, null));
        return p;
    }

    private static List<Draft.PlayerDraft> players(String... names) {
        List<Draft.PlayerDraft> list = new ArrayList<>();
        for (String n : names) {
            list.add(player(n));
        }
        return list;
    }

    private static Draft.DivisionDraft badmintonDivision(String name, List<Draft.PlayerDraft> players) {
        Draft.DivisionDraft div = new Draft.DivisionDraft();
        div.setName(wv(name, "high", evOk()));
        div.setPlayerCount(wv(1, "high", evOk()));
        div.setPlayers(players);
        Draft.RuleMappingDraft rm = okRuleMapping(0);
        rm.setKnockoutRounds(w(1, "high"));
        div.setRuleMapping(rm);
        return div;
    }

    private static Draft.TeamMemberDraft vbMember(String name, int jersey, boolean libero, boolean captain) {
        Draft.TeamMemberDraft m = new Draft.TeamMemberDraft();
        m.setName(wv(name, "high", evOk()));
        m.setJerseyNumber(w(jersey, "high"));
        m.setLibero(w(libero, "high"));
        m.setCaptain(w(captain, "high"));
        return m;
    }

    private static Draft.TeamDraft vbTeam(String name, List<Draft.TeamMemberDraft> members) {
        Draft.TeamDraft t = new Draft.TeamDraft();
        t.setName(wv(name, "high", evOk()));
        t.setSeed(w(null, null));
        t.setMembers(members);
        return t;
    }

    /** 标准排球团体草稿：甲队/乙队各 6 人，各 1 名队长，队内号码唯一且跨队不重复 */
    private static Draft volleyballDraft() {
        Draft d = baseDraft(1, 1);
        List<Draft.TeamMemberDraft> teamA = List.of(
                vbMember("张三", 1, false, true),
                vbMember("李四", 2, true, false),
                vbMember("王五", 3, false, false),
                vbMember("赵六", 4, false, false),
                vbMember("孙七", 5, false, false),
                vbMember("周八", 6, false, false));
        List<Draft.TeamMemberDraft> teamB = List.of(
                vbMember("钱一", 7, false, true),
                vbMember("吴二", 8, false, false),
                vbMember("郑三", 9, false, false),
                vbMember("冯四", 10, false, false),
                vbMember("陈五", 11, false, false),
                vbMember("褚六", 12, true, false));
        d.setTeams(List.of(vbTeam("甲队", teamA), vbTeam("乙队", teamB)));
        Draft.RuleMappingDraft rm = okRuleMapping(2);
        rm.setRoundRobinRounds(w(1, "high"));
        d.setRuleMapping(rm);
        return d;
    }

    /** 标准羽毛球个人赛草稿：单组别单打 2 人 */
    private static Draft badmintonSinglesDraft() {
        Draft d = baseDraft(0, 0);
        d.setDivisions(List.of(badmintonDivision("男子单打", players("张三", "李四"))));
        return d;
    }

    /** 羽毛球团体草稿（羽毛球 min 2 人/队） */
    private static Draft badmintonTeamDraft() {
        Draft d = baseDraft(0, 1);
        Draft.TeamMemberDraft m1 = vbMember("张三", 0, false, true);
        m1.setJerseyNumber(w(null, null));
        m1.setLibero(w(null, null));
        Draft.TeamMemberDraft m2 = vbMember("李四", 0, false, false);
        m2.setJerseyNumber(w(null, null));
        m2.setLibero(w(null, null));
        Draft.TeamMemberDraft m3 = vbMember("王五", 0, false, true);
        m3.setJerseyNumber(w(null, null));
        m3.setLibero(w(null, null));
        Draft.TeamMemberDraft m4 = vbMember("赵六", 0, false, false);
        m4.setJerseyNumber(w(null, null));
        m4.setLibero(w(null, null));
        d.setTeams(List.of(vbTeam("甲队", List.of(m1, m2)), vbTeam("乙队", List.of(m3, m4))));
        Draft.RuleMappingDraft rm = okRuleMapping(0);
        rm.setKnockoutRounds(w(1, "high"));
        d.setRuleMapping(rm);
        return d;
    }

    /** 小组+淘汰（type1）的个人赛草稿，签位/出线数/分轮规则可定制 */
    private static Draft type1SinglesDraft(Integer slots, Integer qualifiers, List<CreateTournamentReq.RoundRuleConfig> roundRules) {
        Draft d = baseDraft(0, 0);
        Draft.DivisionDraft div = badmintonDivision("男子单打", players("张三", "李四", "王五", "赵六"));
        Draft.RuleMappingDraft rm = div.getRuleMapping();
        rm.setStatus("OK");
        rm.setTournamentType(w(1, "high"));
        rm.setKnockoutSlots(slots == null ? w(null, null) : w(slots, "high"));
        rm.setQualifiersPerGroup(qualifiers == null ? w(null, null) : w(qualifiers, "high"));
        rm.setRoundRules(roundRules == null ? new ArrayList<>() : new ArrayList<>(roundRules));
        d.setDivisions(List.of(div));
        return d;
    }

    private static Draft manualGroupsDraft(List<List<Integer>> groups) {
        Draft d = baseDraft(0, 0);
        Draft.DivisionDraft div = badmintonDivision("男子单打", players("张三", "李四", "王五"));
        div.setDrawMode(w("manual-groups", "high"));
        div.setGroups(w(groups, "high"));
        d.setDivisions(List.of(div));
        return d;
    }

    // ---------- 黄金样例（Schema §7.1 / §7.2） ----------

    @Test
    void 形态A黄金样例_零阻断() throws Exception {
        ValidationResult r = validate(parse(GOLDEN_A));
        assertTrue(r.getBlockings().isEmpty(), "阻断项: " + r.getBlockings());
        assertTrue(r.getConfidenceDowngrades().isEmpty(), "降级项: " + r.getConfidenceDowngrades());
        assertTrue(r.getWarnings().stream().allMatch(i -> "name-duplicate".equals(i.getRule())),
                "预期仅跨组别名册重名 warning: " + r.getWarnings());
        assertTrue(r.isSubmittable());
    }

    @Test
    void 形态B黄金样例_零阻断零警告() throws Exception {
        ValidationResult r = validate(parse(GOLDEN_B));
        assertTrue(r.getBlockings().isEmpty(), "阻断项: " + r.getBlockings());
        assertTrue(r.getConfidenceDowngrades().isEmpty(), "降级项: " + r.getConfidenceDowngrades());
        assertTrue(r.getWarnings().isEmpty(), "警告项: " + r.getWarnings());
    }

    @Test
    void builder基线_两形态草稿均零阻断零警告() {
        ValidationResult vb = validate(volleyballDraft());
        assertTrue(vb.getBlockings().isEmpty(), "排球 builder 阻断项: " + vb.getBlockings());
        assertTrue(vb.getWarnings().isEmpty(), "排球 builder 警告项: " + vb.getWarnings());
        assertTrue(vb.getConfidenceDowngrades().isEmpty());

        ValidationResult bs = validate(badmintonSinglesDraft());
        assertTrue(bs.getBlockings().isEmpty(), "羽毛球 builder 阻断项: " + bs.getBlockings());
        assertTrue(bs.getWarnings().isEmpty(), "羽毛球 builder 警告项: " + bs.getWarnings());
        assertTrue(bs.getConfidenceDowngrades().isEmpty());
    }

    // ---------- 归一化 / 锚定文本库 ----------

    @Test
    void normalize_去空白与全半角统一() {
        assertEquals("123ABCxyz", DraftValidator.normalize("１２３ＡＢＣ　ｘｙｚ"));
        assertEquals("2026年春季", DraftValidator.normalize(" 2026 年\t春\n季 "));
        assertEquals("1分", DraftValidator.normalize("１分"));
        assertEquals("", DraftValidator.normalize(null));
    }

    @Test
    void mapProvider_ref数字字符串兼容() {
        assertEquals("甲队", provider.lookup("row", 2));
        assertEquals("甲队", provider.lookup("row", "2"));
        assertEquals(null, provider.lookup("row", 99));
        assertEquals(null, provider.lookup(null, 2));
    }

    // ---------- §8.5.1 缺失即阻断 ----------

    @Test
    void blocking_运动类型缺失() {
        Draft d = volleyballDraft();
        d.setSportType(w(null, null));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("missing-required"), String.valueOf(r.getBlockings()));
    }

    @Test
    void blocking_参赛类型缺失() {
        Draft d = volleyballDraft();
        d.setParticipantType(w(null, null));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("missing-required"));
    }

    @Test
    void blocking_赛事名称缺失() {
        Draft d = volleyballDraft();
        d.setTournament(tournament(null));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("missing-required"));
    }

    @Test
    void blocking_schemaVersion缺失或超限() {
        Draft d1 = volleyballDraft();
        d1.setSchemaVersion(null);
        assertTrue(validate(d1).hasBlockingRule("schema-version"));

        Draft d2 = volleyballDraft();
        d2.setSchemaVersion(2);
        assertTrue(validate(d2).hasBlockingRule("schema-version"));
    }

    // ---------- §1 形态判定 ----------

    @Test
    void blocking_排球必须团体() {
        Draft d = volleyballDraft();
        d.setParticipantType(wv(0, "high", evOk()));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("form-conflict"), String.valueOf(r.getBlockings()));
    }

    @Test
    void blocking_形态A禁顶层teams() {
        Draft d = badmintonSinglesDraft();
        d.setTeams(List.of(vbTeam("甲队", List.of(vbMember("张三", 0, false, true), vbMember("李四", 0, false, false)))));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("form-conflict"));
    }

    @Test
    void blocking_形态B禁divisions() {
        Draft d = volleyballDraft();
        d.setDivisions(List.of(badmintonDivision("男子单打", players("张三", "李四"))));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("form-conflict"));
    }

    @Test
    void blocking_个人赛缺divisions() {
        Draft d = baseDraft(0, 0);
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("divisions-required"));
    }

    @Test
    void blocking_组别数量超上限() {
        Draft d = baseDraft(0, 0);
        List<Draft.DivisionDraft> divisions = new ArrayList<>();
        for (int i = 0; i < 17; i++) {
            Draft.DivisionDraft div = new Draft.DivisionDraft();
            div.setName(wv("组别" + i, "high", evOk()));
            divisions.add(div);
        }
        d.setDivisions(divisions);
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("divisions-count"));
    }

    @Test
    void blocking_组别名缺失() {
        Draft d = baseDraft(0, 0);
        Draft.DivisionDraft div = badmintonDivision("男子单打", players("张三", "李四"));
        div.setName(w(null, null));
        d.setDivisions(List.of(div));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("division-name"));
    }

    @Test
    void blocking_组别名重复() {
        Draft d = baseDraft(0, 0);
        d.setDivisions(List.of(
                badmintonDivision("男子单打", players("张三", "李四")),
                badmintonDivision("男子单打", players("王五", "赵六"))));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("division-name"));
    }

    // ---------- §8.5.2 形态 A 名册 ----------

    @Test
    void blocking_参赛方少于2() {
        Draft d = baseDraft(0, 0);
        d.setDivisions(List.of(badmintonDivision("男子单打", players("张三"))));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("players-count"));
    }

    @Test
    void blocking_双打成员不是恰好2人() {
        Draft d = baseDraft(0, 0);
        Draft.DivisionDraft div = badmintonDivision("男子双打", players("张三/李四", "王五/赵六"));
        div.setPlayerCount(wv(2, "high", evOk()));
        div.getPlayers().get(0).setMembers(List.of("张三", "李四", "王五"));
        div.getPlayers().get(1).setMembers(List.of("赵六", "孙七"));
        d.setDivisions(List.of(div));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("members-size"), String.valueOf(r.getBlockings()));
    }

    // ---------- §8.5.3 形态 B 名册 ----------

    @Test
    void blocking_队伍少于2支() {
        Draft d = volleyballDraft();
        d.setTeams(List.of(d.getTeams().get(0)));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("teams-required"));
    }

    @Test
    void blocking_缺队长() {
        Draft d = volleyballDraft();
        List<Draft.TeamMemberDraft> teamA = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            teamA.add(vbMember("张三李四王五赵六孙七周八".substring(i, i + 1) + "员", i + 1, false, false));
        }
        d.getTeams().get(0).setMembers(teamA);
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("captain-count"), String.valueOf(r.getBlockings()));
    }

    @Test
    void blocking_多队长() {
        Draft d = volleyballDraft();
        d.getTeams().get(0).setMembers(List.of(
                vbMember("张三", 1, false, true),
                vbMember("李四", 2, false, true),
                vbMember("王五", 3, false, false),
                vbMember("赵六", 4, false, false),
                vbMember("孙七", 5, false, false),
                vbMember("周八", 6, false, false)));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("captain-count"));
    }

    @Test
    void blocking_队内号码重复() {
        Draft d = volleyballDraft();
        d.getTeams().get(0).setMembers(List.of(
                vbMember("张三", 1, false, true),
                vbMember("李四", 2, true, false),
                vbMember("王五", 3, false, false),
                vbMember("赵六", 3, false, false),
                vbMember("孙七", 5, false, false),
                vbMember("周八", 6, false, false)));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("jersey-number"), String.valueOf(r.getBlockings()));
    }

    @Test
    void blocking_号码非正数() {
        Draft d = volleyballDraft();
        d.getTeams().get(0).setMembers(List.of(
                vbMember("张三", 1, false, true),
                vbMember("李四", 2, true, false),
                vbMember("王五", 0, false, false),
                vbMember("赵六", 4, false, false),
                vbMember("孙七", 5, false, false),
                vbMember("周八", 6, false, false)));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("jersey-number"));
    }

    @Test
    void blocking_排球号码缺失() {
        Draft d = volleyballDraft();
        Draft.TeamMemberDraft m = vbMember("王五", 3, false, false);
        m.setJerseyNumber(w(null, null));
        d.getTeams().get(0).setMembers(List.of(
                vbMember("张三", 1, false, true),
                vbMember("李四", 2, true, false),
                m,
                vbMember("赵六", 4, false, false),
                vbMember("孙七", 5, false, false),
                vbMember("周八", 6, false, false)));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("jersey-number"));
    }

    @Test
    void blocking_排球每队人数不足6() {
        Draft d = volleyballDraft();
        d.getTeams().get(0).setMembers(d.getTeams().get(0).getMembers().subList(0, 5));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("team-size"));
    }

    // ---------- §8.5.4 规则映射 ----------

    @Test
    void blocking_规则状态非OK() {
        Draft d = volleyballDraft();
        d.getRuleMapping().setStatus("NEAR_MATCH");
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("status-not-ok"));
    }

    @Test
    void blocking_UNMAPPABLE缺原因() {
        Draft d = volleyballDraft();
        d.getRuleMapping().setStatus("UNMAPPABLE");
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("status-not-ok"));
        assertTrue(r.hasBlockingRule("unmappable-reasons"));
    }

    @Test
    void blocking_赛制类型缺失() {
        Draft d = volleyballDraft();
        d.getRuleMapping().setTournamentType(w(null, null));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("tournament-type-required"), String.valueOf(r.getBlockings()));
    }

    @Test
    void blocking_组别缺规则映射() {
        Draft d = badmintonSinglesDraft();
        d.getDivisions().get(0).setRuleMapping(null);
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("tournament-type-required"));
    }

    // ---------- §2 置信配对 ----------

    @Test
    void blocking_置信配对_high无值() {
        Draft d = volleyballDraft();
        d.setSportType(w(null, "high"));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("confidence-pairing"), String.valueOf(r.getBlockings()));
    }

    @Test
    void blocking_置信配对_null有值() {
        Draft d = volleyballDraft();
        d.getTournament().setLocation(w("学校体育馆", null));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("confidence-pairing"));
    }

    @Test
    void blocking_置信配对_high无evidence() {
        Draft d = badmintonSinglesDraft();
        // 组别名不在 ruleMapping 内，无共用 evidence 可兜底
        d.getDivisions().get(0).setName(w("男子单打", "high"));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("confidence-pairing"), String.valueOf(r.getBlockings()));
    }

    // ---------- Schema §3 规则 4：row evidence 可选 sheet 字段 ----------

    @Test
    void anchor_row带sheet_精准命中该sheet文本() {
        provider.put("row", "名册:21", "名册第21行：张三 主攻");
        provider.put("row", "替补:21", "替补第21行：无关文本");
        Draft d = volleyballDraft();
        Draft.Evidence e = ev("row", 21, "名册第21行：张三 主攻");
        e.setSheet("名册");
        d.setSportType(wv(1, "high", e));
        ValidationResult r = validate(d);
        assertTrue(r.getBlockings().isEmpty(), String.valueOf(r.getBlockings()));
        assertTrue(r.getConfidenceDowngrades().isEmpty(), "带 sheet 应精准命中，不降级: " + r.getConfidenceDowngrades());
        assertFalse(r.hasWarningRule("anchor-miss"), String.valueOf(r.getWarnings()));
    }

    @Test
    void anchor_row不带sheet_宽松命中合并文本() {
        // 解析层对未带 sheet 的 row 按宽松语义产出"所有 sheet 同行号合并文本"的纯 ref 键
        provider.put("row", "22", "名册第22行：钱一 主攻；替补第22行：孙七 接应");
        Draft d = volleyballDraft();
        d.setSportType(wv(1, "high", ev("row", 22, "替补第22行：孙七 接应")));
        ValidationResult r = validate(d);
        assertTrue(r.getBlockings().isEmpty(), String.valueOf(r.getBlockings()));
        assertTrue(r.getConfidenceDowngrades().isEmpty(), "宽松语义应命中合并文本: " + r.getConfidenceDowngrades());
    }

    @Test
    void anchor_sheet指错_不命中并降low() {
        provider.put("row", "名册:23", "名册第23行：王五 副攻");
        provider.put("row", "替补:23", "替补第23行：无关文本");
        Draft d = volleyballDraft();
        Draft.Evidence e = ev("row", 23, "名册第23行：王五 副攻");
        e.setSheet("替补"); // 指错：quote 只在名册 sheet，复合键替补:23 命中文本不含 quote
        d.setSportType(wv(1, "high", e));
        ValidationResult r = validate(d);
        assertTrue(r.getBlockings().isEmpty(), "锚定未命中不阻断: " + r.getBlockings());
        assertTrue(r.getConfidenceDowngrades().stream().anyMatch(x -> "sportType".equals(x.getPath())),
                String.valueOf(r.getConfidenceDowngrades()));
        assertTrue(r.hasWarningRule("anchor-miss"), String.valueOf(r.getWarnings()));
    }

    // ---------- 实施方案 §5#5 锚定未命中 → 降级 ----------

    @Test
    void downgrade_锚定未命中() {
        Draft d = volleyballDraft();
        d.setSportType(wv(1, "high", ev("sheet", "规程", "根本不存在的幻觉锚文本XYZ")));
        ValidationResult r = validate(d);
        assertTrue(r.getBlockings().isEmpty(), "锚定未命中不应阻断，只降级: " + r.getBlockings());
        assertTrue(r.getConfidenceDowngrades().stream().anyMatch(x -> "sportType".equals(x.getPath())),
                String.valueOf(r.getConfidenceDowngrades()));
        assertTrue(r.hasWarningRule("anchor-miss"));
    }

    // ---------- 实施方案 §5#1 / Schema §6.4 roundRules 作用域覆盖 ----------

    @Test
    void blocking_分轮覆盖缺口() {
        Draft d = type1SinglesDraft(4, 2, List.of(rr(0, 0), rr(1, 1)));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("round-rules-coverage"), String.valueOf(r.getBlockings()));
    }

    @Test
    void blocking_分轮作用域重复() {
        Draft d = type1SinglesDraft(4, 2, List.of(rr(0, 0), rr(1, 1), rr(1, 1), rr(1, 2)));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("round-rules-coverage"));
    }

    @Test
    void blocking_分轮多余作用域() {
        Draft d = type1SinglesDraft(4, 2, List.of(rr(0, 0), rr(1, 1), rr(1, 2), rr(1, 3)));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("round-rules-coverage"));
    }

    @Test
    void blocking_循环赛不支持分轮() {
        Draft d = volleyballDraft();
        d.getRuleMapping().setRoundRules(List.of(rr(0, 0)));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("round-rules-coverage"), String.valueOf(r.getBlockings()));
    }

    @Test
    void 覆盖完整_分轮零阻断() {
        Draft d = type1SinglesDraft(4, 2, List.of(rr(0, 0), rr(1, 1), rr(1, 2)));
        ValidationResult r = validate(d);
        assertFalse(r.hasBlockingRule("round-rules-coverage"), String.valueOf(r.getBlockings()));
    }

    // ---------- 实施方案 §5#4 签位/出线数 ----------

    @Test
    void blocking_签位非2的幂() {
        Draft d = type1SinglesDraft(6, 2, new ArrayList<>());
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("knockout-slots"));
    }

    @Test
    void blocking_签位超参赛方数() {
        Draft d = type1SinglesDraft(8, 2, new ArrayList<>());
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("knockout-slots"), String.valueOf(r.getBlockings()));
    }

    @Test
    void blocking_出线数非法() {
        Draft d = type1SinglesDraft(4, 3, new ArrayList<>());
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("knockout-slots"));
    }

    @Test
    void blocking_签位不被出线数整除() {
        // slots=2 是合法 2 的幂，但 qualifiers=4 时 2 % 4 != 0（组数 = slots/q 必须为整数）
        Draft d = type1SinglesDraft(2, 4, new ArrayList<>());
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("knockout-slots"), String.valueOf(r.getBlockings()));
    }

    // ---------- 实施方案 §5#3 手写分组 ----------

    @Test
    void blocking_手写分组下标越界() {
        Draft d = manualGroupsDraft(List.of(List.of(0, 1), List.of(4)));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("groups-scope"), String.valueOf(r.getBlockings()));
    }

    @Test
    void blocking_手写分组未全覆盖() {
        Draft d = manualGroupsDraft(List.of(List.of(0), List.of(1)));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("groups-scope"));
    }

    @Test
    void blocking_手写分组下标重复() {
        Draft d = manualGroupsDraft(List.of(List.of(0, 1), List.of(2, 0)));
        ValidationResult r = validate(d);
        assertTrue(r.hasBlockingRule("groups-scope"));
    }

    @Test
    void 覆盖完整_手写分组零阻断() {
        Draft d = manualGroupsDraft(List.of(List.of(0, 1), List.of(2)));
        ValidationResult r = validate(d);
        assertFalse(r.hasBlockingRule("groups-scope"), String.valueOf(r.getBlockings()));
    }

    // ---------- 实施方案 §5 warning 项 ----------

    @Test
    void warning_跨队号码重复() {
        Draft d = volleyballDraft();
        d.getTeams().get(1).setMembers(List.of(
                vbMember("钱一", 1, false, true),
                vbMember("吴二", 8, false, false),
                vbMember("郑三", 9, false, false),
                vbMember("冯四", 10, false, false),
                vbMember("陈五", 11, false, false),
                vbMember("褚六", 12, true, false)));
        ValidationResult r = validate(d);
        assertTrue(r.hasWarningRule("jersey-cross-team"), String.valueOf(r.getWarnings()));
        assertFalse(r.hasBlockingRule("jersey-number"), String.valueOf(r.getBlockings()));
        assertTrue(r.getBlockings().isEmpty());
    }

    @Test
    void warning_全名单重名() {
        Draft d = volleyballDraft();
        d.getTeams().get(1).setMembers(List.of(
                vbMember("张三", 7, false, true),
                vbMember("吴二", 8, false, false),
                vbMember("郑三", 9, false, false),
                vbMember("冯四", 10, false, false),
                vbMember("陈五", 11, false, false),
                vbMember("褚六", 12, true, false)));
        ValidationResult r = validate(d);
        assertTrue(r.hasWarningRule("name-duplicate"), String.valueOf(r.getWarnings()));
        assertTrue(r.getBlockings().isEmpty());
    }

    @Test
    void warning_排球名册超过上场人数() {
        Draft d = volleyballDraft();
        List<Draft.TeamMemberDraft> teamA = new ArrayList<>(d.getTeams().get(0).getMembers());
        teamA.add(vbMember("替补", 13, false, false));
        d.getTeams().get(0).setMembers(teamA);
        ValidationResult r = validate(d);
        assertTrue(r.hasWarningRule("roster-size-hint"), String.valueOf(r.getWarnings()));
        assertTrue(r.getBlockings().isEmpty());
    }

    @Test
    void warning_羽毛球团体抽到号码与自由人() {
        Draft d = badmintonTeamDraft();
        d.getTeams().get(0).getMembers().get(1).setJerseyNumber(w(9, "high"));
        d.getTeams().get(0).getMembers().get(1).setLibero(w(true, "high"));
        ValidationResult r = validate(d);
        assertTrue(r.hasWarningRule("badminton-jersey"), String.valueOf(r.getWarnings()));
        assertTrue(r.hasWarningRule("badminton-libero"), String.valueOf(r.getWarnings()));
        assertTrue(r.getBlockings().isEmpty(), String.valueOf(r.getBlockings()));
    }

    // ---------- Schema §7 黄金样例原文（JSON，无注释；§7.2 名册按"排球每队≥6 人"补全为假名） ----------

    private static final String GOLDEN_A = """
            {
              "schemaVersion": 1,
              "meta": { "docType": "PDF_TEXT", "fileName": "示例-春季羽毛球赛秩序册.pdf", "fileHash": "sha256:fake", "pageCount": 8 },
              "sportType":       { "value": 0, "confidence": "high", "evidence": [{ "source": "page", "ref": 1, "quote": "2026 年春季教职工羽毛球赛竞赛规程" }] },
              "participantType": { "value": 0, "confidence": "high", "evidence": [{ "source": "page", "ref": 1, "quote": "设男子单打、男子双打两个组别" }] },
              "tournament": {
                "name":     { "value": "2026 年春季教职工羽毛球赛", "confidence": "high", "evidence": [{ "source": "page", "ref": 1, "quote": "2026 年春季教职工羽毛球赛" }] },
                "location": { "value": "学校体育馆", "confidence": "low", "evidence": [{ "source": "page", "ref": 2, "quote": "比赛地点：学校体育馆" }] }
              },
              "divisions": [
                {
                  "name":        { "value": "男子单打", "confidence": "high", "evidence": [{ "source": "page", "ref": 3, "quote": "第一组别：男子单打" }] },
                  "playerCount": { "value": 1, "confidence": "high", "evidence": [{ "source": "page", "ref": 3, "quote": "男子单打" }] },
                  "players": [
                    { "name": { "value": "张三", "confidence": "high", "evidence": [{ "source": "page", "ref": 3, "quote": "1  张三" }] },
                      "seed": { "value": 1, "confidence": "high", "evidence": [{ "source": "page", "ref": 3, "quote": "1  张三" }] } },
                    { "name": { "value": "李四", "confidence": "high", "evidence": [{ "source": "page", "ref": 3, "quote": "2  李四" }] },
                      "seed": { "value": null, "confidence": null, "evidence": [] } },
                    { "name": { "value": "王五", "confidence": "high", "evidence": [{ "source": "page", "ref": 3, "quote": "3  王五" }] },
                      "seed": { "value": null, "confidence": null, "evidence": [] } },
                    { "name": { "value": "赵六", "confidence": "low", "evidence": [{ "source": "page", "ref": 3, "quote": "4  赵六（疑似）" }] },
                      "seed": { "value": null, "confidence": null, "evidence": [] } }
                  ],
                  "ruleMapping": {
                    "status": "OK",
                    "evidence": [{ "source": "page", "ref": 2, "quote": "单打采用 21 分每球得分，三局两胜，20 平后净胜 2 分，30 分封顶；小组单循环后取前两名进行淘汰赛，决赛前进行三轮淘汰" }],
                    "tournamentType":     { "value": 1, "confidence": "high" },
                    "knockoutSlots":      { "value": 4, "confidence": "high" },
                    "knockoutRounds":     { "value": null, "confidence": null },
                    "qualifiersPerGroup": { "value": 2, "confidence": "high" },
                    "roundRobinRounds":   { "value": null, "confidence": null },
                    "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21, "decidingPointsToWin": null, "enableDeuce": true, "capPoint": 30, "forceFullGames": false },
                    "roundRules": [
                      { "stageType": 0, "roundNum": 0, "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21, "decidingPointsToWin": null, "enableDeuce": true, "capPoint": 30, "forceFullGames": false } },
                      { "stageType": 1, "roundNum": 1, "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 15, "decidingPointsToWin": null, "enableDeuce": false, "capPoint": 21, "forceFullGames": false } },
                      { "stageType": 1, "roundNum": 2, "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21, "decidingPointsToWin": null, "enableDeuce": true, "capPoint": 30, "forceFullGames": false } }
                    ],
                    "rankingPriorities":  { "value": null, "confidence": null },
                    "thirdPlaceEnabled":  { "value": null, "confidence": null },
                    "drawMode": { "value": "auto", "confidence": "high" },
                    "groups":   { "value": null, "confidence": null }
                  }
                },
                {
                  "name":        { "value": "男子双打", "confidence": "high", "evidence": [{ "source": "page", "ref": 4, "quote": "第二组别：男子双打" }] },
                  "playerCount": { "value": 2, "confidence": "high", "evidence": [{ "source": "page", "ref": 4, "quote": "双打比赛，每对两名队员" }] },
                  "players": [
                    { "name": { "value": "张三/李四", "confidence": "high", "evidence": [{ "source": "page", "ref": 4, "quote": "张三 / 李四" }] },
                      "seed": { "value": null, "confidence": null, "evidence": [] },
                      "members": ["张三", "李四"] },
                    { "name": { "value": "王五/赵六", "confidence": "high", "evidence": [{ "source": "page", "ref": 4, "quote": "王五 / 赵六" }] },
                      "seed": { "value": null, "confidence": null, "evidence": [] },
                      "members": ["王五", "赵六"] },
                    { "name": { "value": "孙七/周八", "confidence": "high", "evidence": [{ "source": "page", "ref": 4, "quote": "孙七 / 周八" }] },
                      "seed": { "value": null, "confidence": null, "evidence": [] },
                      "members": ["孙七", "周八"] }
                  ],
                  "ruleMapping": {
                    "status": "OK",
                    "evidence": [{ "source": "page", "ref": 2, "quote": "双打采用单淘汰制，一局 21 分定胜负" }],
                    "tournamentType":     { "value": 0, "confidence": "high" },
                    "knockoutSlots":      { "value": null, "confidence": null },
                    "knockoutRounds":     { "value": 2, "confidence": "high" },
                    "qualifiersPerGroup": { "value": null, "confidence": null },
                    "roundRobinRounds":   { "value": null, "confidence": null },
                    "rule": { "bestOf": 1, "gamesToWin": 1, "pointsToWin": 21, "decidingPointsToWin": null, "enableDeuce": true, "capPoint": 30, "forceFullGames": false },
                    "roundRules": [],
                    "rankingPriorities":  { "value": null, "confidence": null },
                    "thirdPlaceEnabled":  { "value": false, "confidence": "high" },
                    "drawMode": { "value": "auto", "confidence": "high" },
                    "groups":   { "value": null, "confidence": null }
                  }
                }
              ],
              "teams": null,
              "ruleMapping": null,
              "crossCheck": { "disagreements": [] },
              "stats": { "lowConfidenceCount": 2, "nullCount": 9, "disagreementCount": 0 }
            }
            """;

    private static final String GOLDEN_B = """
            {
              "schemaVersion": 1,
              "meta": { "docType": "EXCEL", "fileName": "示例-排球联赛名册.xlsx", "fileHash": "sha256:fake", "pageCount": 0 },
              "sportType":       { "value": 1, "confidence": "high", "evidence": [{ "source": "sheet", "ref": "规程", "quote": "排球联赛采用五局三胜、每局 25 分" }] },
              "participantType": { "value": 1, "confidence": "high", "evidence": [{ "source": "sheet", "ref": "名册", "quote": "各队报名名单" }] },
              "tournament": {
                "name":     { "value": "2026 排球联赛", "confidence": "high", "evidence": [{ "source": "sheet", "ref": "规程", "quote": "2026 排球联赛" }] },
                "location": { "value": null, "confidence": null, "evidence": [] }
              },
              "divisions": null,
              "teams": [
                {
                  "name": { "value": "甲队", "confidence": "high", "evidence": [{ "source": "row", "ref": 2, "quote": "甲队" }] },
                  "seed": { "value": null, "confidence": null, "evidence": [] },
                  "members": [
                    { "name": { "value": "张三", "confidence": "high", "evidence": [{ "source": "row", "ref": 3, "quote": "1  张三  主攻  队长" }] },
                      "jerseyNumber": { "value": 1, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": true, "confidence": "high" } },
                    { "name": { "value": "李四", "confidence": "high", "evidence": [{ "source": "row", "ref": 4, "quote": "7  李四  自由人" }] },
                      "jerseyNumber": { "value": 7, "confidence": "high" }, "libero": { "value": true, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } },
                    { "name": { "value": "王五", "confidence": "high", "evidence": [{ "source": "row", "ref": 5, "quote": "3  王五  副攻" }] },
                      "jerseyNumber": { "value": 3, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } },
                    { "name": { "value": "赵六", "confidence": "high", "evidence": [{ "source": "row", "ref": 6, "quote": "4  赵六  二传" }] },
                      "jerseyNumber": { "value": 4, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } },
                    { "name": { "value": "孙七", "confidence": "high", "evidence": [{ "source": "row", "ref": 7, "quote": "5  孙七  接应" }] },
                      "jerseyNumber": { "value": 5, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } },
                    { "name": { "value": "周八", "confidence": "high", "evidence": [{ "source": "row", "ref": 8, "quote": "6  周八  主攻" }] },
                      "jerseyNumber": { "value": 6, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } }
                  ]
                },
                {
                  "name": { "value": "乙队", "confidence": "high", "evidence": [{ "source": "row", "ref": 9, "quote": "乙队" }] },
                  "seed": { "value": null, "confidence": null, "evidence": [] },
                  "members": [
                    { "name": { "value": "钱一", "confidence": "high", "evidence": [{ "source": "row", "ref": 10, "quote": "8  钱一  主攻  队长" }] },
                      "jerseyNumber": { "value": 8, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": true, "confidence": "high" } },
                    { "name": { "value": "吴二", "confidence": "high", "evidence": [{ "source": "row", "ref": 11, "quote": "9  吴二  副攻" }] },
                      "jerseyNumber": { "value": 9, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } },
                    { "name": { "value": "郑三", "confidence": "high", "evidence": [{ "source": "row", "ref": 12, "quote": "10  郑三  二传" }] },
                      "jerseyNumber": { "value": 10, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } },
                    { "name": { "value": "冯四", "confidence": "high", "evidence": [{ "source": "row", "ref": 13, "quote": "11  冯四  接应" }] },
                      "jerseyNumber": { "value": 11, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } },
                    { "name": { "value": "陈五", "confidence": "high", "evidence": [{ "source": "row", "ref": 14, "quote": "12  陈五  主攻" }] },
                      "jerseyNumber": { "value": 12, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } },
                    { "name": { "value": "褚六", "confidence": "high", "evidence": [{ "source": "row", "ref": 15, "quote": "13  褚六  自由人" }] },
                      "jerseyNumber": { "value": 13, "confidence": "high" }, "libero": { "value": true, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } }
                  ]
                }
              ],
              "ruleMapping": {
                "status": "OK",
                "evidence": [{ "source": "sheet", "ref": "规程", "quote": "采用单循环积分制；五局三胜，前四局 25 分、决胜局 15 分" }],
                "tournamentType":     { "value": 2, "confidence": "high" },
                "knockoutSlots":      { "value": null, "confidence": null },
                "knockoutRounds":     { "value": null, "confidence": null },
                "qualifiersPerGroup": { "value": null, "confidence": null },
                "roundRobinRounds":   { "value": 1, "confidence": "high" },
                "rule": { "bestOf": 5, "gamesToWin": 3, "pointsToWin": 25, "decidingPointsToWin": 15, "enableDeuce": true, "capPoint": 99, "forceFullGames": false },
                "roundRules": [],
                "rankingPriorities":  { "value": null, "confidence": null },
                "thirdPlaceEnabled":  { "value": null, "confidence": null },
                "drawMode": { "value": "auto", "confidence": "high" },
                "groups":   { "value": null, "confidence": null }
              },
              "crossCheck": { "disagreements": [] },
              "stats": { "lowConfidenceCount": 0, "nullCount": 7, "disagreementCount": 0 }
            }
            """;

    // ---------- 组别排除与抽取失败清单（2026-11-17 产品决策③，Schema §5.2/§5.5/§8.5.7） ----------

    @Test
    void excludedDivisionSkipsAllBlockingsAndWarnings() {
        Draft draft = baseDraft(0, 0);
        Draft.DivisionDraft bad = new Draft.DivisionDraft();
        bad.setExcluded(true); // 复核页勾选「该组别暂不导入」
        bad.setName(wv("残缺组别", "high", evOk()));
        bad.setPlayerCount(w(null, null));
        bad.setPlayers(List.of()); // 名单 <2 人本应阻断
        Draft.RuleMappingDraft rm = okRuleMapping(0);
        rm.setStatus("UNMAPPABLE"); // status≠OK 本应阻断 + unmappableReasons 缺失本应阻断
        rm.setTournamentType(w(null, null)); // tournamentType null 本应阻断
        rm.setUnmappableReasons(null);
        bad.setRuleMapping(rm);
        draft.setDivisions(List.of(badmintonDivision("男子单打", players("张三", "李四")), bad));

        ValidationResult result = validate(draft);
        assertTrue(result.isSubmittable(), "被排除组别的缺陷不应阻断：" + result.getBlockings());
        assertTrue(result.getWarnings().isEmpty(), "被排除组别不应产生任何警告：" + result.getWarnings());
    }

    @Test
    void excludedDivisionDefectsDoNotHideRemainingDefects() {
        Draft draft = baseDraft(0, 0);
        Draft.DivisionDraft kept = badmintonDivision("男子单打", List.of()); // 名单 <2 人 → 仍阻断
        Draft.DivisionDraft excluded = badmintonDivision("男子双打", players("张三", "李四"));
        excluded.getRuleMapping().setStatus("UNMAPPABLE"); // 被排除 ⇒ 不阻断
        excluded.setExcluded(true);
        draft.setDivisions(List.of(kept, excluded));

        ValidationResult result = validate(draft);
        assertFalse(result.isSubmittable());
        assertTrue(result.getBlockings().stream().allMatch(i -> i.getPath().startsWith("divisions[0]")),
                "阻断应只来自未排除组别：" + result.getBlockings());
        assertFalse(result.hasBlockingRule("all-divisions-excluded"));
        assertFalse(result.hasBlockingRule("status-not-ok"));
    }

    @Test
    void allDivisionsExcludedIsBlocked() {
        Draft draft = baseDraft(0, 0);
        Draft.DivisionDraft a = badmintonDivision("男子单打", players("张三", "李四"));
        Draft.DivisionDraft b = badmintonDivision("男子双打", players("王五", "赵六"));
        a.setExcluded(true);
        b.setExcluded(true);
        draft.setDivisions(List.of(a, b));

        ValidationResult result = validate(draft);
        assertFalse(result.isSubmittable());
        assertTrue(result.hasBlockingRule("all-divisions-excluded"),
                "全部组别被排除应阻断（至少导入一个组别）：" + result.getBlockings());
        assertEquals(1, result.getBlockings().size(), "除全排阻断外不应有其他阻断：" + result.getBlockings());
        assertEquals("divisions", result.getBlockings().get(0).getPath());
    }

    @Test
    void statsRecomputedExcludingExcludedDivisions() {
        Draft draft = baseDraft(0, 0);
        draft.getSportType().setConfidence("low"); // 全局唯一 low：计 1

        // 被排除组别：携 low/null 包装字段 + UNMAPPABLE，全部不计入 stats
        Draft.DivisionDraft excluded = new Draft.DivisionDraft();
        excluded.setExcluded(true);
        excluded.setName(wv("残缺组别", "low", evOk()));
        excluded.setPlayerCount(w(null, null));
        excluded.setPlayers(players("张三", "李四"));
        Draft.RuleMappingDraft badRm = okRuleMapping(0);
        badRm.setStatus("UNMAPPABLE");
        badRm.setUnmappableReasons(new ArrayList<>());
        excluded.setRuleMapping(badRm);

        // 保留组别：全部包装字段显式 high（无隐性 null），便于精确断言
        Draft.DivisionDraft kept = new Draft.DivisionDraft();
        kept.setName(wv("男子单打", "high", evOk()));
        kept.setPlayerCount(wv(1, "high", evOk()));
        kept.setPlayers(players("李四", "王五"));
        kept.getPlayers().forEach(p -> p.setSeed(wv(1, "high", (Draft.Evidence) null)));
        kept.setDrawMode(wv("auto", "high", evOk()));
        kept.setGroups(wv(List.of(List.of(0, 1)), "high", evOk()));
        Draft.RuleMappingDraft goodRm = okRuleMapping(0);
        goodRm.setKnockoutSlots(wv(2, "high", (Draft.Evidence) null));
        goodRm.setKnockoutRounds(wv(1, "high", (Draft.Evidence) null));
        goodRm.setQualifiersPerGroup(wv(1, "high", (Draft.Evidence) null));
        goodRm.setRoundRobinRounds(wv(1, "high", (Draft.Evidence) null));
        goodRm.setRankingPriorities(wv(List.of("积分"), "high", (Draft.Evidence) null));
        goodRm.setThirdPlaceEnabled(wv(false, "high", (Draft.Evidence) null));
        goodRm.setGroups(wv(List.of(List.of(0, 1)), "high", (Draft.Evidence) null));
        kept.setRuleMapping(goodRm);
        draft.setDivisions(List.of(excluded, kept));

        Draft.CrossCheck cc = new Draft.CrossCheck();
        Draft.Disagreement dropped = new Draft.Disagreement();
        dropped.setPath("divisions[0].name"); // 被排除组别 ⇒ 剔除
        Draft.Disagreement keptDiv = new Draft.Disagreement();
        keptDiv.setPath("divisions[1].players[0].name");
        Draft.Disagreement topLevel = new Draft.Disagreement();
        topLevel.setPath("sportType");
        cc.setDisagreements(List.of(dropped, keptDiv, topLevel));
        draft.setCrossCheck(cc);

        Draft.Stats stale = new Draft.Stats();
        stale.setLowConfidenceCount(99);
        stale.setNullCount(99);
        stale.setDisagreementCount(99);
        draft.setStats(stale);

        ValidationResult result = validate(draft);
        assertTrue(result.isSubmittable(), "保留组别应完整合法：" + result.getBlockings());
        assertEquals(1, draft.getStats().getLowConfidenceCount(), "仅 sportType 计 low；被排除组别的 low 不计");
        assertEquals(1, draft.getStats().getNullCount(), "仅 location 计 null；被排除组别的 null 不计");
        assertEquals(2, draft.getStats().getDisagreementCount(), "被排除组别路径的 disagreement 剔除");
    }

    @Test
    void statsBlockUntouchedWhenNothingExcluded() {
        Draft draft = badmintonSinglesDraft();
        Draft.Stats stale = new Draft.Stats();
        stale.setLowConfidenceCount(7);
        stale.setNullCount(8);
        stale.setDisagreementCount(9);
        draft.setStats(stale);

        validate(draft);
        assertEquals(7, draft.getStats().getLowConfidenceCount(), "无排除时不得改写编排器产出的 stats");
        assertEquals(8, draft.getStats().getNullCount());
        assertEquals(9, draft.getStats().getDisagreementCount());
    }

    @Test
    void excludedFlagAndExtractionFailuresSurviveJsonRoundTrip() throws Exception {
        Draft draft = parse(GOLDEN_A);
        draft.getDivisions().get(1).setExcluded(true);
        draft.setExtractionFailures(List.of("解析失败段转人工补录：小组赛名册（第 3 段）"));

        Draft back = parse(MAPPER.writeValueAsString(draft));
        assertEquals(Boolean.TRUE, back.getDivisions().get(1).getExcluded(), "excluded 应随 draft_json 持久化");
        assertNull(back.getDivisions().get(0).getExcluded(), "未排除组别缺省应为 null");
        assertEquals(List.of("解析失败段转人工补录：小组赛名册（第 3 段）"), back.getExtractionFailures(),
                "extractionFailures 应随 draft_json 持久化");
    }
}
