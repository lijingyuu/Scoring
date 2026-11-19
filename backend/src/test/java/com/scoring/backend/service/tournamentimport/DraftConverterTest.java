package com.scoring.backend.service.tournamentimport;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.domain.dto.CreateTournamentReq;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DraftConverter 单元测试（TDD，先于实现编写）。
 * 事实来源：《AI秩序册一键建赛-中间Schema-v1.0.md》§7.1/§7.2 黄金样例 + §8 转换规则 + §10 勘误。
 * 全部使用规范假名（张三/李四/王五/赵六/孙七/周八/钱一/吴二/郑三/冯四/陈五/褚六），严禁真实样本姓名。
 */
class DraftConverterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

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
        // 羽毛球团体（形态 B）名册行
        provider.put("row", 20, "羽毛球团体 甲队 1  张三  队长 2  李四");
        provider.put("row", 21, "羽毛球团体 乙队 1  王五  队长 2  赵六");
    }

    // ---------- 基础工具 ----------

    private static Draft parse(String json) throws Exception {
        return MAPPER.readValue(json, Draft.class);
    }

    private static DraftConverter converter() {
        return new DraftConverter(provider);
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

    private static CreateTournamentReq.RuleConfig rule(Integer bestOf, Integer gamesToWin, Integer pointsToWin,
                                                       Integer decidingPointsToWin, Boolean enableDeuce,
                                                       Integer capPoint, Boolean forceFullGames) {
        CreateTournamentReq.RuleConfig r = new CreateTournamentReq.RuleConfig();
        r.setBestOf(bestOf);
        r.setGamesToWin(gamesToWin);
        r.setPointsToWin(pointsToWin);
        r.setDecidingPointsToWin(decidingPointsToWin);
        r.setEnableDeuce(enableDeuce);
        r.setCapPoint(capPoint);
        r.setForceFullGames(forceFullGames);
        return r;
    }

    private static CreateTournamentReq.RoundRuleConfig rr(int stageType, int roundNum, CreateTournamentReq.RuleConfig rule) {
        CreateTournamentReq.RoundRuleConfig c = new CreateTournamentReq.RoundRuleConfig();
        c.setStageType(stageType);
        c.setRoundNum(roundNum);
        c.setRule(rule);
        return c;
    }

    private static Draft.RuleMappingDraft okRuleMapping(int tournamentType) {
        Draft.RuleMappingDraft rm = new Draft.RuleMappingDraft();
        rm.setStatus("OK");
        rm.setEvidence(List.of(ev("sheet", "规程", "排球联赛采用五局三胜、每局 25 分")));
        rm.setTournamentType(wv(tournamentType, "high", (Draft.Evidence) null));
        rm.setKnockoutSlots(w(null, null));
        rm.setKnockoutRounds(w(null, null));
        rm.setQualifiersPerGroup(w(null, null));
        rm.setRoundRobinRounds(w(null, null));
        rm.setRankingPriorities(w(null, null));
        rm.setThirdPlaceEnabled(w(null, null));
        rm.setDrawMode(null);
        rm.setGroups(w(null, null));
        rm.setRoundRules(new java.util.ArrayList<>());
        rm.setRule(new CreateTournamentReq.RuleConfig());
        return rm;
    }

    private static Draft.PlayerDraft player(String name, String quote) {
        Draft.PlayerDraft p = new Draft.PlayerDraft();
        p.setName(wv(name, "high", ev("page", 3, quote)));
        p.setSeed(w(null, null));
        return p;
    }

    private static Draft.DivisionDraft division(String name, Integer playerCount,
                                                List<Draft.PlayerDraft> players, Draft.RuleMappingDraft rm) {
        Draft.DivisionDraft div = new Draft.DivisionDraft();
        div.setName(wv(name, "high", ev("page", 3, "第一组别：男子单打")));
        div.setPlayerCount(playerCount == null ? null : wv(playerCount, "high", ev("page", 3, "男子单打")));
        div.setPlayers(players);
        div.setRuleMapping(rm);
        return div;
    }

    private static Draft baseDraft(int sportType, int participantType) {
        Draft d = new Draft();
        d.setSchemaVersion(1);
        d.setSportType(wv(sportType, "high", ev("page", 1, "2026 年春季教职工羽毛球赛竞赛规程")));
        d.setParticipantType(wv(participantType, "high",
                sportType == 1 ? ev("sheet", "名册", "各队报名名单") : ev("page", 1, "设男子单打、男子双打两个组别")));
        Draft.TournamentBlock tb = new Draft.TournamentBlock();
        tb.setName(wv("测试赛", "high", ev("page", 1, "2026 年春季教职工羽毛球赛")));
        d.setTournament(tb);
        return d;
    }

    private static Draft.TeamMemberDraft member(String name, Object ref, String quote,
                                                Draft.Wrapped<Integer> jersey, Draft.Wrapped<Boolean> libero,
                                                boolean captain) {
        Draft.TeamMemberDraft m = new Draft.TeamMemberDraft();
        m.setName(wv(name, "high", ev("row", ref, quote)));
        m.setJerseyNumber(jersey);
        m.setLibero(libero);
        m.setCaptain(wv(captain, "high", (Draft.Evidence) null));
        return m;
    }

    private static Draft.TeamDraft team(String name, Object nameRef, List<Draft.TeamMemberDraft> members) {
        Draft.TeamDraft t = new Draft.TeamDraft();
        t.setName(wv(name, "high", ev("row", nameRef, name)));
        t.setSeed(w(null, null));
        t.setMembers(members);
        return t;
    }

    private static List<Draft.TeamMemberDraft> vbMembers(int baseJersey, String captain) {
        return List.of(
                member("张三", 3, "1  张三  主攻  队长", w(baseJersey, "high"), w(false, "high"), "张三".equals(captain)),
                member("李四", 4, "7  李四  自由人", w(baseJersey + 1, "high"), w(true, "high"), "李四".equals(captain)),
                member("王五", 5, "3  王五  副攻", w(baseJersey + 2, "high"), w(false, "high"), "王五".equals(captain)),
                member("赵六", 6, "4  赵六  二传", w(baseJersey + 3, "high"), w(false, "high"), "赵六".equals(captain)),
                member("孙七", 7, "5  孙七  接应", w(baseJersey + 4, "high"), w(false, "high"), "孙七".equals(captain)),
                member("周八", 8, "6  周八  主攻", w(baseJersey + 5, "high"), w(false, "high"), "周八".equals(captain)));
    }

    private static Draft volleyballDraft(Draft.RuleMappingDraft rm) {
        Draft d = baseDraft(1, 1);
        d.setTournament(new Draft.TournamentBlock());
        d.getTournament().setName(wv("2026 排球联赛", "high", ev("sheet", "规程", "2026 排球联赛")));
        // 乙队复用规范假名（跨队重名仅 warning 不阻断），队长落在李四
        d.setTeams(List.of(
                team("甲队", 2, vbMembers(1, "张三")),
                team("乙队", 9, vbMembers(10, "李四"))));
        d.setRuleMapping(rm);
        return d;
    }

    /** 羽毛球团体（形态 B）：甲/乙两队各 2 人，各 1 名队长，号码/自由人未抽取 */
    private static Draft badmintonTeamDraft(Draft.RuleMappingDraft rm) {
        Draft d = baseDraft(0, 1);
        Draft.TeamMemberDraft a1 = member("张三", 20, "1  张三  队长", w(null, null), w(null, null), true);
        Draft.TeamMemberDraft a2 = member("李四", 20, "1  张三  队长", w(null, null), w(null, null), false);
        Draft.TeamMemberDraft b1 = member("王五", 21, "1  王五  队长", w(null, null), w(null, null), true);
        Draft.TeamMemberDraft b2 = member("赵六", 21, "1  王五  队长", w(null, null), w(null, null), false);
        d.setTeams(List.of(team("甲队", 20, List.of(a1, a2)), team("乙队", 21, List.of(b1, b2))));
        d.setRuleMapping(rm);
        return d;
    }

    // ---------- §7.1 黄金样例：形态 A ----------

    private static final String GOLDEN_FORM_A_JSON = """
            {
              "schemaVersion": 1,
              "meta": { "docType": "PDF_TEXT", "fileName": "示例-春季羽毛球赛秩序册.pdf", "fileHash": "sha256:fake", "pageCount": 8 },
              "sportType":       { "value": 0, "confidence": "high", "evidence": [ { "source": "page", "ref": 1, "quote": "2026 年春季教职工羽毛球赛竞赛规程" } ] },
              "participantType": { "value": 0, "confidence": "high", "evidence": [ { "source": "page", "ref": 1, "quote": "设男子单打、男子双打两个组别" } ] },
              "tournament": {
                "name":     { "value": "2026 年春季教职工羽毛球赛", "confidence": "high", "evidence": [ { "source": "page", "ref": 1, "quote": "2026 年春季教职工羽毛球赛" } ] },
                "location": { "value": "学校体育馆", "confidence": "low", "evidence": [ { "source": "page", "ref": 2, "quote": "比赛地点：学校体育馆" } ] }
              },
              "divisions": [
                {
                  "name":        { "value": "男子单打", "confidence": "high", "evidence": [ { "source": "page", "ref": 3, "quote": "第一组别：男子单打" } ] },
                  "playerCount": { "value": 1, "confidence": "high", "evidence": [ { "source": "page", "ref": 3, "quote": "男子单打" } ] },
                  "players": [
                    { "name": { "value": "张三", "confidence": "high", "evidence": [ { "source": "page", "ref": 3, "quote": "1  张三" } ] },
                      "seed": { "value": 1, "confidence": "high", "evidence": [ { "source": "page", "ref": 3, "quote": "1  张三" } ] } },
                    { "name": { "value": "李四", "confidence": "high", "evidence": [ { "source": "page", "ref": 3, "quote": "2  李四" } ] },
                      "seed": { "value": null, "confidence": null, "evidence": [] } },
                    { "name": { "value": "王五", "confidence": "high", "evidence": [ { "source": "page", "ref": 3, "quote": "3  王五" } ] },
                      "seed": { "value": null, "confidence": null, "evidence": [] } },
                    { "name": { "value": "赵六", "confidence": "low", "evidence": [ { "source": "page", "ref": 3, "quote": "4  赵六（疑似）" } ] },
                      "seed": { "value": null, "confidence": null, "evidence": [] } }
                  ],
                  "ruleMapping": {
                    "status": "OK",
                    "evidence": [ { "source": "page", "ref": 2, "quote": "单打采用 21 分每球得分，三局两胜，20 平后净胜 2 分，30 分封顶；小组单循环后取前两名进行淘汰赛，决赛前进行三轮淘汰" } ],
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
                  "name":        { "value": "男子双打", "confidence": "high", "evidence": [ { "source": "page", "ref": 4, "quote": "第二组别：男子双打" } ] },
                  "playerCount": { "value": 2, "confidence": "high", "evidence": [ { "source": "page", "ref": 4, "quote": "双打比赛，每对两名队员" } ] },
                  "players": [
                    { "name": { "value": "张三/李四", "confidence": "high", "evidence": [ { "source": "page", "ref": 4, "quote": "张三 / 李四" } ] },
                      "seed": { "value": null, "confidence": null, "evidence": [] },
                      "members": ["张三", "李四"] },
                    { "name": { "value": "王五/赵六", "confidence": "high", "evidence": [ { "source": "page", "ref": 4, "quote": "王五 / 赵六" } ] },
                      "seed": { "value": null, "confidence": null, "evidence": [] },
                      "members": ["王五", "赵六"] },
                    { "name": { "value": "孙七/周八", "confidence": "high", "evidence": [ { "source": "page", "ref": 4, "quote": "孙七 / 周八" } ] },
                      "seed": { "value": null, "confidence": null, "evidence": [] },
                      "members": ["孙七", "周八"] }
                  ],
                  "ruleMapping": {
                    "status": "OK",
                    "evidence": [ { "source": "page", "ref": 2, "quote": "双打采用单淘汰制，一局 21 分定胜负" } ],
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

    @Test
    void goldenFormA_mapsTwoDivisionsWithDefaults() throws Exception {
        Draft draft = parse(GOLDEN_FORM_A_JSON);
        CreateTournamentReq req = converter().convert(draft, new DraftConverter.SubmitOptions());

        assertEquals("2026 年春季教职工羽毛球赛", req.getName());
        assertEquals("学校体育馆", req.getLocation());
        assertEquals(0, req.getSportType());
        assertEquals(0, req.getParticipantType());
        assertNull(req.getTeams());
        assertNull(req.getPlayers());
        assertEquals(2, req.getDivisions().size());

        // 组别 1：男子单打（小组+淘汰）
        CreateTournamentReq.DivisionSpec d1 = req.getDivisions().get(0);
        assertEquals("男子单打", d1.getName());
        assertEquals(1, d1.getPlayerCount());
        assertEquals(1, d1.getTournamentType());
        assertEquals(4, d1.getKnockoutSlots());
        assertEquals(2, d1.getQualifiersPerGroup());
        assertNull(d1.getKnockoutRounds());      // type1 由 slots 推导，转换器不落 knockoutRounds
        assertNull(d1.getRoundRobinRounds());    // 仅 type2 落
        assertEquals("auto", d1.getDrawMode());  // §10.1：rm 内 drawMode 兜底
        assertNull(d1.getGroups());              // 非 manual-groups 不透传
        assertTrue(d1.getRoundRuleEnabled());    // roundRules 非空 ⇒ true
        assertEquals(3, d1.getRoundRules().size());
        assertEquals(0, d1.getRoundRules().get(0).getStageType());
        assertEquals(0, d1.getRoundRules().get(0).getRoundNum());
        assertEquals(15, d1.getRoundRules().get(1).getRule().getPointsToWin());
        assertEquals(21, d1.getRoundRules().get(1).getRule().getCapPoint());
        assertEquals(21, d1.getRoundRules().get(2).getRule().getPointsToWin());
        assertFalse(d1.getThirdPlaceEnabled());  // null ⇒ false（§8.1）
        assertNull(d1.getThirdPlaceRule());      // 恒省略
        assertNull(d1.getRankingTemplate());     // §8.2 恒省略
        assertNull(d1.getKnockoutSlotOrder());   // P1 排除
        assertEquals(4, d1.getPlayers().size());
        assertEquals("张三", d1.getPlayers().get(0).getName());
        assertEquals(1, d1.getPlayers().get(0).getSeed());
        assertNull(d1.getPlayers().get(1).getSeed());
        assertNull(d1.getPlayers().get(0).getMembers()); // 单打不带 members
        // 主规则原样归一（羽毛球默认本就匹配）
        assertEquals(3, d1.getRule().getBestOf());
        assertEquals(2, d1.getRule().getGamesToWin());
        assertEquals(21, d1.getRule().getPointsToWin());
        assertNull(d1.getRule().getDecidingPointsToWin());
        assertTrue(d1.getRule().getEnableDeuce());
        assertEquals(30, d1.getRule().getCapPoint());
        assertFalse(d1.getRule().getForceFullGames());

        // 组别 2：男子双打（纯淘汰，双打组合）
        CreateTournamentReq.DivisionSpec d2 = req.getDivisions().get(1);
        assertEquals("男子双打", d2.getName());
        assertEquals(2, d2.getPlayerCount());
        assertEquals(0, d2.getTournamentType());
        assertEquals(2, d2.getKnockoutRounds()); // 草稿显式值透传
        assertNull(d2.getKnockoutSlots());       // 仅 type1 落
        assertFalse(d2.getRoundRuleEnabled());   // roundRules 空 ⇒ false
        assertEquals("张三/李四", d2.getPlayers().get(0).getName());
        // 双打 members 原样透传（同一引用，不做拷贝/加工）
        assertSame(draft.getDivisions().get(1).getPlayers().get(0).getMembers(),
                d2.getPlayers().get(0).getMembers());
        assertEquals(List.of("张三", "李四"), d2.getPlayers().get(0).getMembers());
        assertEquals(List.of("孙七", "周八"), d2.getPlayers().get(2).getMembers());
    }

    // ---------- §7.2 黄金样例：形态 B（排球，顶层扁平 payload） ----------

    private static String vbMemberJson(String name, String quote, int jersey, boolean libero, boolean captain) {
        return """
                { "name": { "value": "%s", "confidence": "high", "evidence": [ { "source": "row", "ref": %d, "quote": "%s" } ] },
                  "jerseyNumber": { "value": %d, "confidence": "high" },
                  "libero": { "value": %s, "confidence": "high" },
                  "captain": { "value": %s, "confidence": "high" } }
                """.formatted(name, jerseyRef(quote), quote, jersey, libero, captain);
    }

    private static int jerseyRef(String quote) {
        return switch (quote) {
            case "1  张三  主攻  队长" -> 3;
            case "7  李四  自由人" -> 4;
            case "3  王五  副攻" -> 5;
            case "4  赵六  二传" -> 6;
            case "5  孙七  接应" -> 7;
            default -> 8;
        };
    }

    @Test
    void goldenFormB_outputsFlatPayloadForVolleyball() throws Exception {
        // 按 §7.2 样例构造（名册补足为每队 6 人以满足校验器 blocking）
        Draft draft = parse(GOLDEN_FORM_B_JSON);
        DraftConverter.SubmitOptions opts = new DraftConverter.SubmitOptions();
        opts.setRankingTemplate("VOLLEYBALL_COMMON_1");
        opts.setRefereePassword("12345678");
        opts.setTeamMatchTemplate(1); // 排球形态忽略：恒 0

        CreateTournamentReq req = converter().convert(draft, opts);

        assertEquals("2026 排球联赛", req.getName());
        assertNull(req.getLocation());
        assertEquals(1, req.getSportType());
        assertEquals(1, req.getParticipantType());
        // 旧扁平 payload：顶层 teams + 顶层赛制字段，divisions 必须为空（工厂归一化为单匿名组别）
        assertNull(req.getDivisions());
        assertNull(req.getPlayers());
        assertEquals(2, req.getTeams().size());
        assertEquals("甲队", req.getTeams().get(0).getName());
        assertEquals(6, req.getTeams().get(0).getMembers().size());
        assertEquals(Integer.valueOf(1), req.getTeams().get(0).getMembers().get(0).getJerseyNumber());
        assertEquals(Boolean.TRUE, req.getTeams().get(0).getMembers().get(0).getCaptain());
        assertEquals(Boolean.FALSE, req.getTeams().get(0).getMembers().get(0).getLibero());
        assertEquals(Boolean.TRUE, req.getTeams().get(0).getMembers().get(1).getLibero());
        assertEquals(Integer.valueOf(13), req.getTeams().get(1).getMembers().get(5).getJerseyNumber());
        // 赛制字段在顶层
        assertEquals(2, req.getTournamentType());
        assertEquals(1, req.getRoundRobinRounds());
        assertNull(req.getKnockoutSlots());
        assertNull(req.getQualifiersPerGroup());
        assertNull(req.getKnockoutRounds());
        assertEquals("auto", req.getDrawMode()); // §10.1：顶层缺省 ⇒ rm 兜底
        assertNull(req.getGroups());
        assertFalse(req.getRoundRuleEnabled());
        assertTrue(req.getRoundRules().isEmpty());
        assertFalse(req.getThirdPlaceEnabled());
        assertNull(req.getThirdPlaceRule());
        // 排球计分默认/透传 + forceFullGames 归一
        assertEquals(5, req.getRule().getBestOf());
        assertEquals(3, req.getRule().getGamesToWin());
        assertEquals(25, req.getRule().getPointsToWin());
        assertEquals(15, req.getRule().getDecidingPointsToWin());
        assertTrue(req.getRule().getEnableDeuce());
        assertEquals(99, req.getRule().getCapPoint());
        assertFalse(req.getRule().getForceFullGames());
        // 排球恒 template=0；rankingTemplate/密码注入
        assertEquals(0, req.getTeamMatchTemplate());
        assertNull(req.getCustomItems());
        assertEquals("VOLLEYBALL_COMMON_1", req.getRankingTemplate());
        assertEquals("12345678", req.getRefereePassword());
        assertNull(req.getAdminRefereePassword());
    }

    /** §7.2 原样 JSON（名册补足 6 人/队，号码与队长满足校验器） */
    private static final String GOLDEN_FORM_B_JSON = """
            {
              "schemaVersion": 1,
              "meta": { "docType": "EXCEL", "fileName": "示例-排球联赛名册.xlsx", "fileHash": "sha256:fake", "pageCount": 0 },
              "sportType":       { "value": 1, "confidence": "high", "evidence": [ { "source": "sheet", "ref": "规程", "quote": "排球联赛采用五局三胜、每局 25 分" } ] },
              "participantType": { "value": 1, "confidence": "high", "evidence": [ { "source": "sheet", "ref": "名册", "quote": "各队报名名单" } ] },
              "tournament": {
                "name":     { "value": "2026 排球联赛", "confidence": "high", "evidence": [ { "source": "sheet", "ref": "规程", "quote": "2026 排球联赛" } ] },
                "location": { "value": null, "confidence": null, "evidence": [] }
              },
              "divisions": null,
              "teams": [
                {
                  "name": { "value": "甲队", "confidence": "high", "evidence": [ { "source": "row", "ref": 2, "quote": "甲队" } ] },
                  "seed": { "value": null, "confidence": null, "evidence": [] },
                  "members": [
                    %s,
                    %s,
                    %s,
                    %s,
                    %s,
                    %s
                  ]
                },
                {
                  "name": { "value": "乙队", "confidence": "high", "evidence": [ { "source": "row", "ref": 9, "quote": "乙队" } ] },
                  "seed": { "value": null, "confidence": null, "evidence": [] },
                  "members": [
                    { "name": { "value": "钱一", "confidence": "high", "evidence": [ { "source": "row", "ref": 10, "quote": "8  钱一  主攻  队长" } ] },
                      "jerseyNumber": { "value": 8, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": true, "confidence": "high" } },
                    { "name": { "value": "吴二", "confidence": "high", "evidence": [ { "source": "row", "ref": 11, "quote": "9  吴二  副攻" } ] },
                      "jerseyNumber": { "value": 9, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } },
                    { "name": { "value": "郑三", "confidence": "high", "evidence": [ { "source": "row", "ref": 12, "quote": "10  郑三  二传" } ] },
                      "jerseyNumber": { "value": 10, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } },
                    { "name": { "value": "冯四", "confidence": "high", "evidence": [ { "source": "row", "ref": 13, "quote": "11  冯四  接应" } ] },
                      "jerseyNumber": { "value": 11, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } },
                    { "name": { "value": "陈五", "confidence": "high", "evidence": [ { "source": "row", "ref": 14, "quote": "12  陈五  主攻" } ] },
                      "jerseyNumber": { "value": 12, "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } },
                    { "name": { "value": "褚六", "confidence": "high", "evidence": [ { "source": "row", "ref": 15, "quote": "13  褚六  自由人" } ] },
                      "jerseyNumber": { "value": 13, "confidence": "high" }, "libero": { "value": true, "confidence": "high" }, "captain": { "value": false, "confidence": "high" } }
                  ]
                }
              ],
              "ruleMapping": {
                "status": "OK",
                "evidence": [ { "source": "sheet", "ref": "规程", "quote": "采用单循环积分制；五局三胜，前四局 25 分、决胜局 15 分" } ],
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
            """.formatted(
            vbMemberJson("张三", "1  张三  主攻  队长", 1, false, true),
            vbMemberJson("李四", "7  李四  自由人", 7, true, false),
            vbMemberJson("王五", "3  王五  副攻", 3, false, false),
            vbMemberJson("赵六", "4  赵六  二传", 4, false, false),
            vbMemberJson("孙七", "5  孙七  接应", 5, false, false),
            vbMemberJson("周八", "6  周八  主攻", 6, false, false));

    // ---------- 形态 B：羽毛球团体（字段省略路径） ----------

    @Test
    void badmintonTeam_omitsJerseyAndLibero_andDefaultsTemplateToSudirman() {
        Draft.RuleMappingDraft rm = okRuleMapping(0);
        rm.setKnockoutRounds(w(1, "high"));
        Draft draft = badmintonTeamDraft(rm);

        CreateTournamentReq req = converter().convert(draft, new DraftConverter.SubmitOptions());

        assertEquals(0, req.getSportType());
        assertEquals(1, req.getParticipantType());
        assertNull(req.getDivisions()); // 旧扁平 payload
        assertEquals(2, req.getTeams().size());
        CreateTournamentReq.TeamEntry t = req.getTeams().get(0);
        assertEquals("甲队", t.getName());
        assertEquals(2, t.getMembers().size());
        // 羽毛球形态：号码/自由人恒省略；队长映射
        assertNull(t.getMembers().get(0).getJerseyNumber());
        assertNull(t.getMembers().get(0).getLibero());
        assertEquals(Boolean.TRUE, t.getMembers().get(0).getCaptain());
        assertEquals(Boolean.FALSE, t.getMembers().get(1).getCaptain());
        // 羽毛球计分默认（rule 全空 ⇒ §6.3 默认）
        assertEquals(3, req.getRule().getBestOf());
        assertEquals(21, req.getRule().getPointsToWin());
        assertNull(req.getRule().getDecidingPointsToWin());
        assertEquals(30, req.getRule().getCapPoint());
        assertFalse(req.getRule().getForceFullGames());
        assertEquals(0, req.getTournamentType());
        assertEquals(1, req.getKnockoutRounds());
        // 缺省苏迪曼 1（创建工厂 :397-411 缺省口径）
        assertEquals(1, req.getTeamMatchTemplate());
        assertNull(req.getCustomItems());
    }

    @Test
    void badmintonTeam_template3CarriesCustomItemsThrough() {
        Draft draft = badmintonTeamDraft(okRuleMapping(0));
        DraftConverter.SubmitOptions opts = new DraftConverter.SubmitOptions();
        opts.setTeamMatchTemplate(3);
        CreateTournamentReq.CustomItemSpec item = new CreateTournamentReq.CustomItemSpec();
        item.setDisplayOrder(1);
        item.setItemType("MS");
        opts.setCustomItems(List.of(item));

        CreateTournamentReq req = converter().convert(draft, opts);

        assertEquals(3, req.getTeamMatchTemplate());
        assertSame(opts.getCustomItems(), req.getCustomItems());
    }

    @Test
    void relayTemplate2_abortsConversion() {
        Draft draft = badmintonTeamDraft(okRuleMapping(0));
        DraftConverter.SubmitOptions opts = new DraftConverter.SubmitOptions();
        opts.setTeamMatchTemplate(2);

        RelayUnmappableException ex = assertThrows(RelayUnmappableException.class,
                () -> converter().convert(draft, opts));
        assertTrue(ex.getMessage().contains("人工建赛"));
    }

    @Test
    void teamMatchTemplate_onIndividualForm_isRejected() {
        Draft draft = parseOrThrow(GOLDEN_FORM_A_JSON);
        DraftConverter.SubmitOptions opts = new DraftConverter.SubmitOptions();
        opts.setTeamMatchTemplate(1);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> converter().convert(draft, opts));
        assertTrue(ex.getMessage().contains("teamMatchTemplate"));
    }

    @Test
    void illegalTemplateValue_isRejected() {
        Draft draft = badmintonTeamDraft(okRuleMapping(0));
        DraftConverter.SubmitOptions opts = new DraftConverter.SubmitOptions();
        opts.setTeamMatchTemplate(9);

        assertThrows(IllegalArgumentException.class, () -> converter().convert(draft, opts));
    }

    // ---------- 提交时注入：密码三条校验（§8.4） ----------

    @Test
    void refereePassword_mustBeEightDigitsOrMore() {
        Draft draft = parseOrThrow(GOLDEN_FORM_A_JSON);
        DraftConverter.SubmitOptions opts = new DraftConverter.SubmitOptions();
        opts.setRefereePassword("1234567"); // 7 位

        assertThrows(IllegalArgumentException.class, () -> converter().convert(draft, opts));

        opts.setRefereePassword("1234567a"); // 含非数字
        assertThrows(IllegalArgumentException.class, () -> converter().convert(draft, opts));
    }

    @Test
    void adminPassword_requiresRefereePassword() {
        Draft draft = parseOrThrow(GOLDEN_FORM_A_JSON);
        DraftConverter.SubmitOptions opts = new DraftConverter.SubmitOptions();
        opts.setAdminRefereePassword("87654321"); // 无 refereePassword

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> converter().convert(draft, opts));
        assertTrue(ex.getMessage().contains("refereePassword"));
    }

    @Test
    void twoPasswords_mustDiffer() {
        Draft draft = parseOrThrow(GOLDEN_FORM_A_JSON);
        DraftConverter.SubmitOptions opts = new DraftConverter.SubmitOptions();
        opts.setRefereePassword("12345678");
        opts.setAdminRefereePassword("12345678"); // 相同

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> converter().convert(draft, opts));
        assertTrue(ex.getMessage().contains("不得相同"));
    }

    @Test
    void validPasswords_areInjectedIntoReq() throws Exception {
        Draft draft = parse(GOLDEN_FORM_A_JSON);
        DraftConverter.SubmitOptions opts = new DraftConverter.SubmitOptions();
        opts.setRefereePassword("12345678");
        opts.setAdminRefereePassword("87654321");

        CreateTournamentReq req = converter().convert(draft, opts);

        assertEquals("12345678", req.getRefereePassword());
        assertEquals("87654321", req.getAdminRefereePassword());
    }

    // ---------- forceFullGames 前置归一（§6.3 / 创建工厂:959-963/:986/:1004-1008） ----------

    @Test
    void forceFullGames_badmintonIsAlwaysFalse_evenWhenDraftSaysTrue() {
        Draft.RuleMappingDraft rm = okRuleMapping(1);
        rm.setKnockoutSlots(w(4, "high"));
        rm.setQualifiersPerGroup(w(2, "high"));
        rm.setRule(rule(3, 2, 21, null, true, 30, true)); // 羽毛球主规则 draft=true
        rm.setRoundRules(new java.util.ArrayList<>(List.of(
                rr(0, 0, rule(3, 2, 21, null, true, 30, true)),  // 小组赛 scope
                rr(1, 1, rule(3, 2, 15, null, false, 21, true)), // 淘汰轮 scope
                rr(1, 2, rule(3, 2, 21, null, true, 30, true)))));
        Draft draft = formADraft(division("男子单打", 1,
                List.of(player("张三", "1  张三"), player("李四", "2  李四"),
                        player("王五", "3  王五"), player("赵六", "4  赵六（疑似）")), rm));

        CreateTournamentReq req = converter().convert(draft, new DraftConverter.SubmitOptions());
        CreateTournamentReq.DivisionSpec spec = req.getDivisions().get(0);

        assertFalse(spec.getRule().getForceFullGames());              // 非排球 ⇒ false（:1004-1008）
        assertFalse(spec.getRoundRules().get(0).getRule().getForceFullGames()); // 羽毛球小组 scope ⇒ false
        assertFalse(spec.getRoundRules().get(1).getRule().getForceFullGames()); // 淘汰轮 ⇒ false（:959-963）
        assertFalse(spec.getRoundRules().get(2).getRule().getForceFullGames());
    }

    @Test
    void decidingPointsToWin_badmintonAlwaysNull_evenWhenDraftSaysGamesToWin() {
        Draft.RuleMappingDraft rm = okRuleMapping(1);
        rm.setKnockoutSlots(w(4, "high"));
        rm.setQualifiersPerGroup(w(2, "high"));
        // 模型把 gamesToWin=2 误塞进 decidingPointsToWin（羽毛球该字段不适用）
        rm.setRule(rule(3, 2, 21, 2, true, 30, null));
        rm.setRoundRules(new java.util.ArrayList<>(List.of(
                rr(0, 0, rule(3, 2, 15, 2, true, 20, null)),
                rr(1, 1, rule(3, 2, 21, 2, true, 30, null)),
                rr(1, 2, rule(3, 2, 21, 2, true, 30, null)))));
        Draft draft = formADraft(division("男子单打", 1,
                List.of(player("张三", "1  张三"), player("李四", "2  李四"),
                        player("王五", "3  王五"), player("赵六", "4  赵六（疑似）")), rm));

        CreateTournamentReq req = converter().convert(draft, new DraftConverter.SubmitOptions());
        CreateTournamentReq.DivisionSpec spec = req.getDivisions().get(0);

        assertNull(spec.getRule().getDecidingPointsToWin(), "羽毛球主规则 deciding 应前置归 null");
        for (com.scoring.backend.domain.dto.CreateTournamentReq.RoundRuleConfig rrc : spec.getRoundRules()) {
            assertNull(rrc.getRule().getDecidingPointsToWin(), "羽毛球分轮 deciding 应前置归 null");
            assertFalse(rrc.getRule().getForceFullGames(), "羽毛球分轮 forceFullGames 应恒 false（null→false）");
        }
    }

    @Test
    void forceFullGames_volleyballKeptOnlyForGroupScopeWithBestOf3() {
        Draft.RuleMappingDraft rm = okRuleMapping(1);
        rm.setKnockoutSlots(w(2, "high"));
        rm.setQualifiersPerGroup(w(2, "high"));
        rm.setRule(rule(3, 2, 25, 15, true, 99, true)); // 排球 bestOf=3 主规则 true
        rm.setRoundRules(new java.util.ArrayList<>(List.of(
                rr(0, 0, rule(3, 2, 25, 15, true, 99, true)),   // 小组赛 scope：排球 bestOf3 ⇒ 保留 true
                rr(1, 1, rule(3, 2, 25, 15, true, 99, true))))); // 淘汰轮 scope：强制 false
        Draft draft = volleyballDraft(rm);

        CreateTournamentReq req = converter().convert(draft, new DraftConverter.SubmitOptions());

        assertTrue(req.getRule().getForceFullGames());                     // 排球∧bestOf3 主规则保留
        assertTrue(req.getRoundRules().get(0).getRule().getForceFullGames());
        assertFalse(req.getRoundRules().get(1).getRule().getForceFullGames()); // (1,1) ⇒ false
    }

    @Test
    void forceFullGames_volleyballBestOf5KnockoutTrue_normalizedToFalse() {
        Draft.RuleMappingDraft rm = okRuleMapping(2);
        rm.setRule(rule(5, 3, 25, 15, true, 99, true)); // bestOf=5 ⇒ 后端拒绝 true，前置归一为 false
        Draft draft = volleyballDraft(rm);

        CreateTournamentReq req = converter().convert(draft, new DraftConverter.SubmitOptions());

        assertFalse(req.getRule().getForceFullGames());
    }

    // ---------- §8.1 默认值表 ----------

    @Test
    void defaults_playerCountAndBadmintonRule_andDrawMode() {
        // playerCount 缺省、rule 全空、无任何 drawMode（组别级与 ruleMapping 均无）
        Draft.RuleMappingDraft rm = okRuleMapping(0);
        rm.setKnockoutRounds(w(1, "high"));
        rm.setRule(null);
        Draft draft = formADraft(division("男子单打", null,
                List.of(player("张三", "1  张三"), player("李四", "2  李四")), rm));

        CreateTournamentReq req = converter().convert(draft, new DraftConverter.SubmitOptions());
        CreateTournamentReq.DivisionSpec spec = req.getDivisions().get(0);

        assertEquals(1, spec.getPlayerCount());      // playerCount → 1
        assertEquals("auto", spec.getDrawMode());    // drawMode → "auto"
        assertEquals(0, spec.getTournamentType());   // 透传 0
        // rule 全 null ⇒ 羽毛球默认（§6.3）
        assertEquals(3, spec.getRule().getBestOf());
        assertEquals(2, spec.getRule().getGamesToWin());
        assertEquals(21, spec.getRule().getPointsToWin());
        assertNull(spec.getRule().getDecidingPointsToWin());
        assertTrue(spec.getRule().getEnableDeuce());
        assertEquals(30, spec.getRule().getCapPoint());
        assertFalse(spec.getRule().getForceFullGames());
    }

    @Test
    void defaults_tournamentTypeNull_fallsBackToZero() {
        // tournamentType=null 被 §8.5.4 阻断、无法端到端到达转换，故直接测转换器兜底函数
        Draft.RuleMappingDraft rm = okRuleMapping(1);
        rm.setTournamentType(w(null, null));
        assertEquals(0, DraftConverter.effectiveTournamentType(rm));
        assertEquals(0, DraftConverter.effectiveTournamentType(null));
    }

    @Test
    void defaults_type1SlotsAndQualifiers_knockoutRoundsNotSet() {
        Draft.RuleMappingDraft rm = okRuleMapping(1);
        rm.setKnockoutSlots(w(null, null)); // slots 缺省
        rm.setQualifiersPerGroup(w(null, null)); // qualifiers 缺省
        Draft draft = formADraft(division("男子单打", 1,
                List.of(player("张三", "1  张三"), player("李四", "2  李四"),
                        player("王五", "3  王五"), player("赵六", "4  赵六（疑似）")), rm));

        CreateTournamentReq req = converter().convert(draft, new DraftConverter.SubmitOptions());
        CreateTournamentReq.DivisionSpec spec = req.getDivisions().get(0);

        assertEquals(8, spec.getKnockoutSlots());        // type1 slots → 8
        assertEquals(2, spec.getQualifiersPerGroup());   // type1 qualifiers → 2
        assertNull(spec.getKnockoutRounds());            // type1 不落 rounds
        assertFalse(spec.getRoundRuleEnabled());         // roundRules 空 ⇒ false
    }

    @Test
    void defaults_type0KnockoutRounds_ceilsParticipantsToPowerOfTwo() {
        Draft.RuleMappingDraft rm3 = okRuleMapping(0);
        rm3.setKnockoutRounds(w(null, null));
        Draft.RuleMappingDraft rm5 = okRuleMapping(0);
        rm5.setKnockoutRounds(w(null, null));
        Draft draft = formADraft(
                division("男子单打", 1,
                        List.of(player("张三", "1  张三"), player("李四", "2  李四"), player("王五", "3  王五")), rm3),
                division("女子单打", 1,
                        List.of(player("张三", "1  张三"), player("李四", "2  李四"), player("王五", "3  王五"),
                                player("赵六", "4  赵六（疑似）"), player("孙七", "3  王五")), rm5));

        CreateTournamentReq req = converter().convert(draft, new DraftConverter.SubmitOptions());

        assertEquals(2, req.getDivisions().get(0).getKnockoutRounds()); // 3 人 ⇒ 4 签位 2 轮
        assertEquals(3, req.getDivisions().get(1).getKnockoutRounds()); // 5 人 ⇒ 8 签位 3 轮
    }

    @Test
    void defaults_type2RoundRobinRounds_andVolleyballRuleDefaults() {
        Draft.RuleMappingDraft rm = okRuleMapping(2);
        rm.setRoundRobinRounds(w(null, null)); // rounds 缺省
        rm.setRule(new CreateTournamentReq.RuleConfig()); // 全 null
        Draft draft = volleyballDraft(rm);

        CreateTournamentReq req = converter().convert(draft, new DraftConverter.SubmitOptions());

        assertEquals(1, req.getRoundRobinRounds()); // type2 rounds → 1
        // 排球默认（§6.3）
        assertEquals(3, req.getRule().getBestOf());
        assertEquals(2, req.getRule().getGamesToWin());
        assertEquals(25, req.getRule().getPointsToWin());
        assertEquals(15, req.getRule().getDecidingPointsToWin());
        assertTrue(req.getRule().getEnableDeuce());
        assertEquals(99, req.getRule().getCapPoint());
        assertFalse(req.getRule().getForceFullGames());
    }

    // ---------- manual-groups 透传 + §10.1 双读优先级 ----------

    @Test
    void groups_passedThroughOnlyForManualGroups_withCanonicalPriority() {
        // 组别 1：组别级 drawMode=manual-groups（规范位置，优先于 rm 内 auto）+ groups
        Draft.RuleMappingDraft rm1 = okRuleMapping(1);
        rm1.setKnockoutSlots(w(4, "high"));
        rm1.setQualifiersPerGroup(w(2, "high"));
        rm1.setDrawMode(w("auto", "high")); // rm 内旧位置，应被组别级覆盖
        Draft.DivisionDraft div1 = division("男子单打", 1,
                List.of(player("张三", "1  张三"), player("李四", "2  李四"),
                        player("王五", "3  王五"), player("赵六", "4  赵六（疑似）")), rm1);
        div1.setDrawMode(wv("manual-groups", "high", ev("page", 3, "第一组别：男子单打")));
        div1.setGroups(wv(List.of(List.of(0, 1), List.of(2, 3)), "high", ev("page", 3, "第一组别：男子单打")));

        // 组别 2：drawMode=auto（rm 内兜底）但带 groups ⇒ 不透传
        Draft.RuleMappingDraft rm2 = okRuleMapping(0);
        rm2.setKnockoutRounds(w(1, "high"));
        rm2.setDrawMode(w("auto", "high"));
        Draft.DivisionDraft div2 = division("男子双打", 2,
                List.of(player("张三", "1  张三"), player("李四", "2  李四")), rm2);
        div2.getPlayers().get(0).setMembers(List.of("张三", "李四"));
        div2.getPlayers().get(1).setMembers(List.of("王五", "赵六"));
        div2.setGroups(wv(List.of(List.of(0, 1)), "high", ev("page", 4, "第二组别：男子双打")));

        CreateTournamentReq req = converter().convert(formADraft(div1, div2), new DraftConverter.SubmitOptions());

        assertEquals("manual-groups", req.getDivisions().get(0).getDrawMode()); // 规范位置优先
        assertEquals(List.of(List.of(0, 1), List.of(2, 3)), req.getDivisions().get(0).getGroups());
        assertEquals("auto", req.getDivisions().get(1).getDrawMode());          // rm 兜底
        assertNull(req.getDivisions().get(1).getGroups());                      // 非 manual-groups 不透传
    }

    // ---------- 阻断前置 ----------

    @Test
    void blockingValidation_abortsConversionWithResult() {
        Draft draft = parseOrThrow(GOLDEN_FORM_A_JSON);
        draft.setSportType(null); // sportType 缺失 ⇒ §8.5.1 blocking

        ValidationBlockedException ex = assertThrows(ValidationBlockedException.class,
                () -> converter().convert(draft, new DraftConverter.SubmitOptions()));

        ValidationResult result = ex.getResult();
        assertNotNull(result);
        assertFalse(result.isSubmittable());
        assertTrue(result.hasBlockingRule("missing-required"));
    }

    @Test
    void statusNotOk_abortsBeforeConversion() {
        Draft draft = parseOrThrow(GOLDEN_FORM_A_JSON);
        draft.getDivisions().get(0).getRuleMapping().setStatus("NEAR_MATCH");

        ValidationBlockedException ex = assertThrows(ValidationBlockedException.class,
                () -> converter().convert(draft, new DraftConverter.SubmitOptions()));

        assertTrue(ex.getResult().hasBlockingRule("status-not-ok"));
    }

    // ---------- 组别排除（2026-11-17 产品决策③，Schema §5.2/§8.5.7） ----------

    @Test
    void excludedDivisionIsNotConverted() throws Exception {
        Draft draft = parse(GOLDEN_FORM_A_JSON);
        draft.getDivisions().get(1).setExcluded(true); // 复核页勾选「该组别暂不导入」

        CreateTournamentReq req = converter().convert(draft, new DraftConverter.SubmitOptions());

        assertEquals(1, req.getDivisions().size(), "被排除组别不应进入 CreateTournamentReq");
        assertEquals("男子单打", req.getDivisions().get(0).getName());
    }

    @Test
    void allDivisionsExcluded_abortsConversionViaValidator() throws Exception {
        Draft draft = parse(GOLDEN_FORM_A_JSON);
        draft.getDivisions().forEach(div -> div.setExcluded(true));

        ValidationBlockedException ex = assertThrows(ValidationBlockedException.class,
                () -> converter().convert(draft, new DraftConverter.SubmitOptions()));
        assertTrue(ex.getResult().hasBlockingRule("all-divisions-excluded"),
                "全排应由校验器前置阻断（至少导入一个组别）：" + ex.getResult().getBlockings());
    }

    // ---------- 工具 ----------

    private static Draft formADraft(Draft.DivisionDraft... divs) {
        Draft d = baseDraft(0, 0);
        d.setDivisions(List.of(divs));
        return d;
    }

    private static Draft parseOrThrow(String json) {
        try {
            return parse(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
