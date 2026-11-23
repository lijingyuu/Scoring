package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.config.LlmProperties;
import com.scoring.backend.service.tournamentimport.Draft;
import com.scoring.backend.service.tournamentimport.DraftValidator;
import com.scoring.backend.service.tournamentimport.ValidationResult;
import com.scoring.backend.service.tournamentimport.llm.ChatMessage;
import com.scoring.backend.service.tournamentimport.llm.LlmCallOptions;
import com.scoring.backend.service.tournamentimport.llm.LlmChatClient;
import com.scoring.backend.service.tournamentimport.llm.LlmClientException;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.stubbing.Answer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ExtractionOrchestrator 编排测试：Mockito 桩 LlmChatClient（按 profile 名分队列），全程零外网。
 *
 * <p>覆盖（任务规格 7 场景 + 提示词专项）：</p>
 * <ol>
 *   <li>形态 A 全流程组装 Draft（勘探/规则/名册桩 JSON 手写，假名）；</li>
 *   <li>形态 B 排球：libero/captain/jerseyNumber + 多 sheet 行证据带 sheet + 分段归并；</li>
 *   <li>交叉分歧 → disagreement 记录 + 双方字段降 low；
 *   <li>crosscheck=none → 零交叉调用，disagreements 为空，置信合成仍走规则校验+锚定；</li>
 *   <li>relay 关键词 → 确定性 UNMAPPABLE + reasons，且不再调规则映射模型；</li>
 *   <li>名册桩返回坏 JSON → 重试 1 次 → 仍坏 → failures 记录且该段成员缺席；</li>
 *   <li>LLM 调用上限 → ExtractionAbortException("LLM_QUOTA")；</li>
 *   <li>锚定合成：桩返回原文中不存在的名字 → 锚定未命中 → 降 low；</li>
 *   <li>PromptBuilder Spotlighting / 版本化 / 重试消息形状。</li>
 * </ol>
 * 全部使用规范假名（张三/李四/王五/赵六/孙七/周八/钱一/吴二/郑三/冯四/陈五/褚六），严禁真实姓名。
 */
class ExtractionOrchestratorTest {

    private LlmChatClient client;

    private ExtractionOrchestrator orchestrator;

    /** 每次 LLM 调用的日志："GLM:勘探" / "DS:名册" 等 */
    private List<String> callLog;

    /** 每次调用的拼接消息文本（校验 Spotlighting 用） */
    private List<String> promptLog;

    private final Queue<String> glmRecon = new LinkedList<>();
    private final Queue<String> glmRoster = new LinkedList<>();
    private final Queue<String> dsRoster = new LinkedList<>();
    private final Map<String, Queue<String>> glmRule = new HashMap<>();
    private final Map<String, Queue<String>> dsRule = new HashMap<>();

    @BeforeEach
    void setUp() {
        client = mock(LlmChatClient.class);
        callLog = new ArrayList<>();
        promptLog = new ArrayList<>();
        orchestrator = new ExtractionOrchestrator(client);
        when(client.completeJson(anyString(), anyList())).thenAnswer(inv -> route(inv.getArgument(0), inv.getArgument(1)));
        // 生产 ctor（带 LlmProperties）走三参入口（任务级 timeout/retry 覆盖）：桩路由到同一处理，
        // 保证两种入口行为一致，不让覆盖机制影响桩测结果
        when(client.completeJson(anyString(), anyList(), any(LlmCallOptions.class)))
                .thenAnswer(inv -> route(inv.getArgument(0), inv.getArgument(1)));
    }

    /** 按任务标签分队列的桩路由器（两参/三参入口共用） */
    private String route(String providerName, List<ChatMessage> msgs) {
        String p = providerName;
        String joined = msgs.stream().map(m -> m.getText() == null ? "" : m.getText())
                .collect(Collectors.joining("\n"));
        promptLog.add(joined);
        if (joined.contains("任务类型：勘探")) {
            return poll("glm".equals(p) ? glmRecon : new LinkedList<>(), p, "勘探");
        }
        if (joined.contains("任务类型：规则映射")) {
            Map<String, Queue<String>> byScope = "glm".equals(p) ? glmRule : dsRule;
            for (Map.Entry<String, Queue<String>> e : byScope.entrySet()) {
                if (joined.contains(e.getKey())) {
                    return poll(e.getValue(), p, "规则");
                }
            }
            throw new AssertionError("规则映射调用缺少可识别的作用域标签（" + p + "）");
        }
        if (joined.contains("任务类型：名册抽取")) {
            return poll("glm".equals(p) ? glmRoster : dsRoster, p, "名册");
        }
        throw new AssertionError("无法识别的 LLM 调用任务（" + p + "）");
    }

    /** 调用日志标签：profile 名映射回 GLM/DS（历史语义：主力/交叉） */
    private String tagOf(String providerName) {
        return "glm".equals(providerName) ? "GLM" : "DS";
    }

    private String poll(Queue<String> q, String providerName, String kind) {
        String v = q.poll();
        if (v == null) {
            throw new AssertionError("意外的 LLM 调用：" + providerName + ":" + kind
                    + "（第 " + (callLog.size() + 1) + " 次）");
        }
        callLog.add(tagOf(providerName) + ":" + kind);
        return v;
    }

    private long countCalls(String tag) {
        return callLog.stream().filter(tag::equals).count();
    }

    // ---------- JSON 桩构建工具 ----------

    private static String ev(String source, Object ref, String quote) {
        String refJson = ref instanceof Number ? String.valueOf(ref) : "\"" + ref + "\"";
        return "{\"source\":\"" + source + "\",\"ref\":" + refJson + ",\"quote\":\"" + quote + "\"}";
    }

    private static String evRow(int ref, String sheet, String quote) {
        return "{\"source\":\"row\",\"ref\":" + ref + ",\"quote\":\"" + quote + "\",\"sheet\":\"" + sheet + "\"}";
    }

    private static String wStr(String value, String source, Object ref, String quote) {
        return "{\"value\":\"" + value + "\",\"evidence\":[" + ev(source, ref, quote) + "]}";
    }

    private static String wNum(int value, String source, Object ref, String quote) {
        return "{\"value\":" + value + ",\"evidence\":[" + ev(source, ref, quote) + "]}";
    }

    private static final String W_NULL = "{\"value\":null}";

    /** 形态 B 排球队员（含号码/自由人/队长，行证据带 sheet） */
    private static String vMember(String name, int row, String quote, int jersey, boolean captain, boolean libero) {
        return "{\"name\":{\"value\":\"" + name + "\",\"evidence\":[" + evRow(row, "名册", quote) + "]}"
                + ",\"jerseyNumber\":{\"value\":" + jersey + "}"
                + ",\"libero\":{\"value\":" + libero + "}"
                + ",\"captain\":{\"value\":" + captain + "}}";
    }

    /** 形态 B 羽毛球队员（无号码/自由人概念） */
    private static String bMember(String name, String source, Object ref, String quote, boolean captain) {
        return "{\"name\":{\"value\":\"" + name + "\",\"evidence\":[" + ev(source, ref, quote) + "]}"
                + ",\"captain\":{\"value\":" + captain + "}}";
    }

    /** 形态 B 羽毛球队员（模型幻觉出号码：用于验证合成期号码抑制） */
    private static String bMemberWithJersey(String name, String source, Object ref, String quote,
                                            boolean captain, int jersey) {
        return "{\"name\":{\"value\":\"" + name + "\",\"evidence\":[" + ev(source, ref, quote) + "]}"
                + ",\"jerseyNumber\":{\"value\":" + jersey + "}"
                + ",\"captain\":{\"value\":" + captain + "}}";
    }

    // ---------- 文档夹具 ----------

    /** 形态 A：羽毛球个人赛 PDF_TEXT（§7.1 假名变体） */
    private static ParsedDocument pdfFormADoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1,
                "2026 年春季教职工羽毛球赛竞赛规程\n设男子单打、男子双打两个组别\n2026 年春季教职工羽毛球赛"));
        units.add(new ParsedDocument.Unit("page", 2,
                "比赛地点：学校体育馆\n单打采用 21 分每球得分，三局两胜，20 平后净胜 2 分，30 分封顶；小组单循环后取前两名进行淘汰赛\n"
                        + "双打采用单淘汰制，一局 21 分定胜负"));
        units.add(new ParsedDocument.Unit("page", 3, "第一组别：男子单打\n1 张三\n2 李四\n3 王五\n4 赵六"));
        units.add(new ParsedDocument.Unit("page", 4,
                "第二组别：男子双打\n双打比赛，每对两名队员\n张三 / 李四\n王五 / 赵六\n孙七 / 周八"));
        return new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 4, "示例-春季羽毛球赛秩序册.pdf", "sha256:fake-a", units);
    }

    /** 形态 B：排球联赛 EXCEL（规程 + 名册两个 sheet，名册 15 行） */
    private static ParsedDocument excelVolleyballDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("sheet", "规程",
                "2026 排球联赛。采用五局三胜、每局 25 分、决胜局 15 分。采用单循环积分制。"));
        units.add(new ParsedDocument.Unit("sheet", "名册", "各队报名名单"));
        String[][] rows = {
                {"1", "号码 姓名 位置 备注"}, {"2", "甲队"}, {"3", "1 张三 主攻 队长"}, {"4", "2 李四 自由人"},
                {"5", "3 王五 副攻"}, {"6", "4 赵六 二传"}, {"7", "5 孙七 接应"}, {"8", "6 周八 主攻"},
                {"9", "乙队"}, {"10", "7 钱一 主攻 队长"}, {"11", "8 吴二 副攻"}, {"12", "9 郑三 二传"},
                {"13", "10 冯四 接应"}, {"14", "11 陈五 主攻"}, {"15", "12 褚六 自由人"}
        };
        for (String[] r : rows) {
            units.add(new ParsedDocument.Unit("row", Integer.valueOf(r[0]), r[1], "名册"));
        }
        return new ParsedDocument(ParsedDocument.DocType.EXCEL, 0, "示例-排球联赛名册.xlsx", "sha256:fake-b", units);
    }

    /** 形态 B：羽毛球团体接力 PDF_TEXT（④ 专用） */
    private static ParsedDocument pdfRelayDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, "2026 秋季羽毛球团体对抗赛规程\n参赛队伍：甲队、乙队"));
        units.add(new ParsedDocument.Unit("page", 2, "团体赛采用接力赛制，每队轮转出场，追分至 21 分定胜负"));
        units.add(new ParsedDocument.Unit("page", 3, "甲队名单：张三(队长)、李四"));
        units.add(new ParsedDocument.Unit("page", 4, "乙队名单：王五(队长)、赵六"));
        return new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 4, "示例-羽毛球团体接力秩序册.pdf", "sha256:fake-r", units);
    }

    /** 形态 B：羽毛球团体 EXCEL（⑦ 锚定合成专用） */
    private static ParsedDocument excelBadmintonTeamDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("sheet", "规程", "羽毛球团体赛采用单循环积分制，每场三局两胜。"));
        units.add(new ParsedDocument.Unit("sheet", "名册", "各队报名名单"));
        String[][] rows = {
                {"1", "队伍 姓名 备注"}, {"2", "甲队"}, {"3", "张三 队长"}, {"4", "李四"},
                {"5", "乙队"}, {"6", "王五 队长"}, {"7", "赵六"}
        };
        for (String[] r : rows) {
            units.add(new ParsedDocument.Unit("row", Integer.valueOf(r[0]), r[1], "名册"));
        }
        return new ParsedDocument(ParsedDocument.DocType.EXCEL, 0, "示例-羽毛球团体名册.xlsx", "sha256:fake-c", units);
    }

    // ---------- 桩响应 ----------

    private void stubFormA() {
        glmRecon.add(reconFormA());
        glmRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        glmRule.put("「男子双打」", new LinkedList<>(List.of(ruleDivisionDoubles())));
        glmRoster.add("{\"divisions\":[]}"); // 第1页：规程页无名单
        glmRoster.add("{\"divisions\":[]}"); // 第2页
        glmRoster.add(rosterSingles());
        glmRoster.add(rosterDoubles());
        dsRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        dsRule.put("「男子双打」", new LinkedList<>(List.of(ruleDivisionDoubles())));
        dsRoster.addAll(List.of("{\"divisions\":[]}", "{\"divisions\":[]}", rosterSingles(), rosterDoubles()));
    }

    private String reconFormA() {
        return "{\"sportType\":" + wNum(0, "page", 1, "2026 年春季教职工羽毛球赛竞赛规程")
                + ",\"participantType\":" + wNum(0, "page", 1, "设男子单打、男子双打两个组别")
                + ",\"tournament\":{\"name\":" + wStr("2026 年春季教职工羽毛球赛", "page", 1, "2026 年春季教职工羽毛球赛")
                + ",\"location\":" + wStr("学校体育馆", "page", 2, "比赛地点：学校体育馆") + "}"
                + ",\"divisions\":["
                + "{\"name\":" + wStr("男子单打", "page", 3, "第一组别：男子单打")
                + ",\"playerCount\":" + wNum(1, "page", 3, "男子单打") + "},"
                + "{\"name\":" + wStr("男子双打", "page", 4, "第二组别：男子双打")
                + ",\"playerCount\":" + wNum(2, "page", 4, "双打比赛，每对两名队员") + "}"
                + "]}";
    }

    private static final String SINGLES_RULE =
            "{\"status\":\"OK\",\"evidence\":[" + ev("page", 2, "小组单循环后取前两名进行淘汰赛") + "]"
                    + ",\"tournamentType\":{\"value\":1},\"knockoutSlots\":{\"value\":4},\"qualifiersPerGroup\":{\"value\":2}"
                    + ",\"rule\":{\"bestOf\":3,\"gamesToWin\":2,\"pointsToWin\":21,\"decidingPointsToWin\":null"
                    + ",\"enableDeuce\":true,\"capPoint\":30,\"forceFullGames\":false}"
                    + ",\"roundRules\":[]}";

    private static final String DOUBLES_RULE =
            "{\"status\":\"OK\",\"evidence\":[" + ev("page", 2, "双打采用单淘汰制，一局 21 分定胜负") + "]"
                    + ",\"tournamentType\":{\"value\":0},\"knockoutRounds\":{\"value\":2}"
                    + ",\"thirdPlaceEnabled\":{\"value\":false}"
                    + ",\"rule\":{\"bestOf\":1,\"gamesToWin\":1,\"pointsToWin\":21,\"decidingPointsToWin\":null"
                    + ",\"enableDeuce\":true,\"capPoint\":30,\"forceFullGames\":false}"
                    + ",\"roundRules\":[]}";

    private String ruleDivisionSingles() {
        return SINGLES_RULE;
    }

    private String ruleDivisionDoubles() {
        return DOUBLES_RULE;
    }

    private String rosterSingles() {
        return "{\"divisions\":[{\"name\":\"男子单打\",\"players\":["
                + "{\"name\":" + wStr("张三", "page", 3, "1 张三") + ",\"seed\":" + wNum(1, "page", 3, "1 张三") + "},"
                + "{\"name\":" + wStr("李四", "page", 3, "2 李四") + ",\"seed\":" + W_NULL + "},"
                + "{\"name\":" + wStr("王五", "page", 3, "3 王五") + ",\"seed\":" + W_NULL + "},"
                + "{\"name\":" + wStr("赵六", "page", 3, "4 赵六") + ",\"seed\":" + W_NULL + "}"
                + "]}" + "]}" + ";";
    }

    private String rosterDoubles() {
        return "{\"divisions\":[{\"name\":\"男子双打\",\"players\":["
                + "{\"name\":" + wStr("张三/李四", "page", 4, "张三 / 李四") + ",\"seed\":" + W_NULL + ",\"members\":[\"张三\",\"李四\"]},"
                + "{\"name\":" + wStr("王五/赵六", "page", 4, "王五 / 赵六") + ",\"seed\":" + W_NULL + ",\"members\":[\"王五\",\"赵六\"]},"
                + "{\"name\":" + wStr("孙七/周八", "page", 4, "孙七 / 周八") + ",\"seed\":" + W_NULL + ",\"members\":[\"孙七\",\"周八\"]}"
                + "]}" + "]}" + ";";
    }

    private void stubVolleyball(String dsSeg1JerseyOfQian) {
        glmRecon.add(reconVolleyball());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add(rosterVolleyballSeg1(7));
        glmRoster.add(rosterVolleyballSeg2());
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRoster.add(rosterVolleyballSeg1(Integer.parseInt(dsSeg1JerseyOfQian)));
        dsRoster.add(rosterVolleyballSeg2());
    }

    private String reconVolleyball() {
        return "{\"sportType\":" + wNum(1, "sheet", "规程", "2026 排球联赛")
                + ",\"participantType\":" + wNum(1, "sheet", "名册", "各队报名名单")
                + ",\"tournament\":{\"name\":" + wStr("2026 排球联赛", "sheet", "规程", "2026 排球联赛") + "}"
                + ",\"teams\":["
                + "{\"name\":" + wStr("甲队", "row", 2, "甲队") + "},"
                + "{\"name\":" + wStr("乙队", "row", 9, "乙队") + "}"
                + "]}";
    }

    private String ruleVolleyball() {
        return "{\"status\":\"OK\",\"evidence\":[" + ev("sheet", "规程", "采用单循环积分制") + "]"
                + ",\"tournamentType\":{\"value\":2},\"roundRobinRounds\":{\"value\":1}"
                + ",\"rankingPriorities\":" + W_NULL + ",\"thirdPlaceEnabled\":" + W_NULL
                + ",\"rule\":{\"bestOf\":5,\"gamesToWin\":3,\"pointsToWin\":25,\"decidingPointsToWin\":15"
                + ",\"enableDeuce\":true,\"capPoint\":99,\"forceFullGames\":false}"
                + ",\"roundRules\":[]}";
    }

    private String rosterVolleyballSeg1(int jerseyOfQian) {
        return "{\"teams\":["
                + "{\"name\":\"甲队\",\"members\":["
                + vMember("张三", 3, "1 张三 主攻 队长", 1, true, false) + ","
                + vMember("李四", 4, "2 李四 自由人", 2, false, true) + ","
                + vMember("王五", 5, "3 王五 副攻", 3, false, false) + ","
                + vMember("赵六", 6, "4 赵六 二传", 4, false, false) + ","
                + vMember("孙七", 7, "5 孙七 接应", 5, false, false) + ","
                + vMember("周八", 8, "6 周八 主攻", 6, false, false) + "]},"
                + "{\"name\":\"乙队\",\"members\":["
                + vMember("钱一", 10, "7 钱一 主攻 队长", jerseyOfQian, true, false) + "]}" + "]}" + ";";
    }

    private String rosterVolleyballSeg2() {
        return "{\"teams\":[{\"name\":\"乙队\",\"members\":["
                + vMember("吴二", 11, "8 吴二 副攻", 8, false, false) + ","
                + vMember("郑三", 12, "9 郑三 二传", 9, false, false) + ","
                + vMember("冯四", 13, "10 冯四 接应", 10, false, false) + ","
                + vMember("陈五", 14, "11 陈五 主攻", 11, false, false) + ","
                + vMember("褚六", 15, "12 褚六 自由人", 12, false, true)
                + "]}" + "]}" + ";";
    }

    // ---------- 多文件：分文件标注 + evidence.file 回填 + meta.files ----------

    @Test
    void multiFileRosterEvidenceTaggedWithFileIndexAndMetaListsFiles() {
        orchestrator = new ExtractionOrchestrator(client, "glm", null, 40);
        glmRecon.add("{\"sportType\":" + wNum(0, "page", 1, "2026 年春季羽毛球赛竞赛规程")
                + ",\"participantType\":" + wNum(0, "page", 1, "设男子单打组别")
                + ",\"tournament\":{\"name\":" + wStr("2026 年春季羽毛球赛", "page", 1, "2026 年春季羽毛球赛竞赛规程") + "}"
                + ",\"divisions\":[{\"name\":" + wStr("男子单打", "page", 1, "设男子单打组别")
                + ",\"playerCount\":" + wNum(1, "page", 1, "男子单打") + "}]}");
        glmRule.put("「男子单打」", new LinkedList<>(List.of(
                "{\"status\":\"OK\",\"evidence\":[" + ev("page", 1, "单打采用单淘汰制，一局 21 分定胜负") + "]"
                        + ",\"tournamentType\":{\"value\":0},\"knockoutRounds\":{\"value\":1}"
                        + ",\"rule\":{\"bestOf\":1,\"gamesToWin\":1,\"pointsToWin\":21,\"decidingPointsToWin\":null"
                        + ",\"enableDeuce\":true,\"capPoint\":30,\"forceFullGames\":false}"
                        + ",\"roundRules\":[]}")));
        glmRoster.add("{\"divisions\":[]}");
        glmRoster.add("{\"divisions\":[{\"name\":\"男子单打\",\"players\":["
                + "{\"name\":" + wStr("张三", "page", 1, "1 张三") + ",\"seed\":" + W_NULL + "},"
                + "{\"name\":" + wStr("李四", "page", 1, "2 李四") + ",\"seed\":" + W_NULL + "}]}]}");

        ExtractionResult result = orchestrator.extract(multiFileDoc());
        Draft draft = result.getDraft();

        assertEquals(2, draft.getMeta().getFiles().size(), "meta.files 应列出全部源文件");
        assertEquals("规程.pdf", draft.getMeta().getFiles().get(0).getFileName());
        assertEquals("名单.pdf", draft.getMeta().getFiles().get(1).getFileName());
        assertEquals(2, draft.getMeta().getPageCount(), "pageCount 为各文件页数之和");

        Draft.PlayerDraft first = draft.getDivisions().get(0).getPlayers().get(0);
        assertEquals("high", first.getName().getConfidence(), "file 精准锚定应命中");
        assertEquals(1, first.getName().getEvidence().get(0).getFile(), "名册 evidence 回填片段源文件下标");
        assertTrue(promptLog.stream().anyMatch(p -> p.contains("文件1: 名单.pdf")),
                "提示词应按文件分节标注");
        assertTrue(promptLog.stream().anyMatch(p -> p.contains("file=1")),
                "名册片段行首标注应带 file");
    }

    private static ParsedDocument multiFileDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1,
                "2026 年春季羽毛球赛竞赛规程\n设男子单打组别\n单打采用单淘汰制，一局 21 分定胜负", null, 0, "规程.pdf"));
        units.add(new ParsedDocument.Unit("page", 1, "1 张三\n2 李四", null, 1, "名单.pdf"));
        return new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 2, "规程.pdf,名单.pdf", "hash-a,hash-b",
                units, List.of(
                        new ParsedDocument.FileInfo("规程.pdf", ParsedDocument.DocType.PDF_TEXT, 1, "hash-a"),
                        new ParsedDocument.FileInfo("名单.pdf", ParsedDocument.DocType.PDF_TEXT, 1, "hash-b")));
    }

    // ---------- ① 形态 A 全流程 ----------

    @Test
    void formAEndToEndAssemblesDraft() {
        stubFormA();
        ExtractionResult result = orchestrator.extract(pdfFormADoc());

        assertTrue(result.getFailures().isEmpty(), "failures 应为空：" + result.getFailures());
        Draft d = result.getDraft();
        assertEquals(1, d.getSchemaVersion());
        assertEquals("PDF_TEXT", d.getMeta().getDocType());
        assertEquals(0, val(d.getSportType()));
        assertEquals("high", conf(d.getSportType()));
        assertEquals(0, val(d.getParticipantType()));
        assertEquals("2026 年春季教职工羽毛球赛", val(d.getTournament().getName()));
        assertEquals("学校体育馆", val(d.getTournament().getLocation()));
        assertNull(d.getTeams(), "形态 A 顶层 teams 必须为 null");
        assertNull(d.getRuleMapping(), "形态 A 顶层 ruleMapping 必须为 null");

        // 组别 1：男子单打（小组+淘汰）
        assertEquals(2, d.getDivisions().size());
        Draft.DivisionDraft singles = d.getDivisions().get(0);
        assertEquals("男子单打", val(singles.getName()));
        assertEquals(1, val(singles.getPlayerCount()));
        assertEquals(4, singles.getPlayers().size());
        assertEquals("张三", val(singles.getPlayers().get(0).getName()));
        assertEquals(1, val(singles.getPlayers().get(0).getSeed()));
        assertNull(val(singles.getPlayers().get(1).getSeed()), "李四未标种子 ⇒ value null");
        assertNull(conf(singles.getPlayers().get(1).getSeed()), "未抽到 ⇒ confidence null");
        assertEquals("OK", singles.getRuleMapping().getStatus());
        assertEquals(1, val(singles.getRuleMapping().getTournamentType()));
        assertEquals("high", conf(singles.getRuleMapping().getTournamentType()));
        assertEquals(4, val(singles.getRuleMapping().getKnockoutSlots()));
        assertEquals(2, val(singles.getRuleMapping().getQualifiersPerGroup()));
        assertEquals(21, singles.getRuleMapping().getRule().getPointsToWin());
        assertTrue(singles.getRuleMapping().getRoundRules().isEmpty());

        // 组别 2：男子双打（纯淘汰 + members）
        Draft.DivisionDraft doubles = d.getDivisions().get(1);
        assertEquals(2, val(doubles.getPlayerCount()));
        assertEquals(3, doubles.getPlayers().size());
        assertEquals("张三/李四", val(doubles.getPlayers().get(0).getName()));
        assertEquals(List.of("张三", "李四"), doubles.getPlayers().get(0).getMembers());
        assertEquals(0, val(doubles.getRuleMapping().getTournamentType()));
        assertEquals(2, val(doubles.getRuleMapping().getKnockoutRounds()));
        assertEquals(false, val(doubles.getRuleMapping().getThirdPlaceEnabled()));

        // 置信与统计：全命中 ⇒ 0 low；null 仅来自显式 null seed（3+3=6）
        assertEquals(0, d.getStats().getLowConfidenceCount());
        assertEquals(0, d.getStats().getDisagreementCount());
        assertEquals(6, d.getStats().getNullCount());
        assertTrue(d.getCrossCheck().getDisagreements().isEmpty());

        // LLM 调用拆分：GLM 1 勘探 + 2 规则 + 4 名册 = 7；DS 2 规则 + 4 名册 = 6；合计 13
        assertEquals(7, countCalls("GLM:勘探") + countCalls("GLM:规则") + countCalls("GLM:名册"));
        assertEquals(6, countCalls("DS:规则") + countCalls("DS:名册"));
        assertEquals(13, orchestrator.getLastLlmCallCount());

        // 全草稿可提交（无阻断）
        ValidationResult vr = new DraftValidator(
                com.scoring.backend.service.tournamentimport.parse.DocumentParseService
                        .toAnchoringProvider(pdfFormADoc())).validate(d);
        assertTrue(vr.isSubmittable(), "应无阻断：" + vr.getBlockings());
    }

    // ---------- ② 形态 B 排球 ----------

    @Test
    void formBVolleyballWithLiberoCaptainJersey() {
        stubVolleyball("7");
        ExtractionResult result = orchestrator.extract(excelVolleyballDoc());

        assertTrue(result.getFailures().isEmpty(), "failures 应为空：" + result.getFailures());
        Draft d = result.getDraft();
        assertEquals("EXCEL", d.getMeta().getDocType());
        assertEquals(1, val(d.getSportType()));
        assertEquals(1, val(d.getParticipantType()));
        assertNull(d.getDivisions(), "形态 B divisions 必须为 null");

        assertEquals(2, d.getTeams().size());
        Draft.TeamDraft jia = d.getTeams().get(0);
        assertEquals("甲队", val(jia.getName()));
        assertEquals(6, jia.getMembers().size());
        Draft.TeamMemberDraft zhang = jia.getMembers().get(0);
        assertEquals("张三", val(zhang.getName()));
        assertEquals(1, val(zhang.getJerseyNumber()));
        assertEquals(false, val(zhang.getLibero()));
        assertEquals(true, val(zhang.getCaptain()));
        assertEquals("high", conf(zhang.getJerseyNumber()));
        // Excel 多 sheet 行证据带 sheet（Schema §3 规则 4）
        assertEquals("名册", zhang.getName().getEvidence().get(0).getSheet());
        assertEquals("row", zhang.getName().getEvidence().get(0).getSource());
        assertEquals(3, zhang.getName().getEvidence().get(0).getRef());
        assertEquals(true, val(jia.getMembers().get(1).getLibero()), "李四为自由人");

        // 分段归并：乙队 = 段1 钱一 + 段2 5 人 = 6 人
        Draft.TeamDraft yi = d.getTeams().get(1);
        assertEquals(6, yi.getMembers().size());
        assertEquals("钱一", val(yi.getMembers().get(0).getName()));
        assertEquals("褚六", val(yi.getMembers().get(5).getName()));

        // 顶层规则映射（循环赛）
        assertEquals("OK", d.getRuleMapping().getStatus());
        assertEquals(2, val(d.getRuleMapping().getTournamentType()));
        assertEquals(1, val(d.getRuleMapping().getRoundRobinRounds()));
        assertEquals(99, d.getRuleMapping().getRule().getCapPoint());
        assertNull(val(d.getRuleMapping().getRankingPriorities()));

        assertEquals(0, d.getStats().getLowConfidenceCount());
        assertEquals(2, d.getStats().getNullCount(), "显式 null：rankingPriorities + thirdPlaceEnabled");
        assertEquals(0, d.getStats().getDisagreementCount());

        // LLM 调用拆分：GLM 1+1+2 = 4；DS 1+2 = 3；合计 7
        assertEquals(4, countCalls("GLM:勘探") + countCalls("GLM:规则") + countCalls("GLM:名册"));
        assertEquals(3, countCalls("DS:规则") + countCalls("DS:名册"));

        ValidationResult vr = new DraftValidator(
                com.scoring.backend.service.tournamentimport.parse.DocumentParseService
                        .toAnchoringProvider(excelVolleyballDoc())).validate(d);
        assertTrue(vr.isSubmittable(), "排球草稿应无阻断：" + vr.getBlockings());
    }

    // ---------- ③b crosscheck=none → 零交叉调用，disagreements 为空 ----------

    @Test
    void crosscheckNoneSkipsAllCrossCalls() {
        stubFormA(); // DS 队列有料但不应被消费
        LlmProperties props = new LlmProperties();
        props.setPrimary("glm");
        props.setCrosscheck("none");
        ExtractionOrchestrator noCross = new ExtractionOrchestrator(client, props);
        ExtractionResult result = noCross.extract(pdfFormADoc());

        assertTrue(result.getFailures().isEmpty(), "failures 应为空：" + result.getFailures());
        Draft d = result.getDraft();
        // 全部交叉调用被跳过：仅主力 7 次（对比 ③ 双模型 13 次）
        assertEquals(0, countCalls("DS:规则") + countCalls("DS:名册"));
        assertEquals(7, countCalls("GLM:勘探") + countCalls("GLM:规则") + countCalls("GLM:名册"));
        assertEquals(7, noCross.getLastLlmCallCount());
        // disagreements 为空，置信合成仍走规则校验+锚定（主力值 confidence 正常 high）
        assertTrue(d.getCrossCheck().getDisagreements().isEmpty());
        assertEquals(0, d.getStats().getDisagreementCount());
        assertEquals(0, d.getStats().getLowConfidenceCount());
        assertEquals("high", d.getSportType().getConfidence());
        assertEquals(0, d.getSportType().getValue());
    }

    // ---------- ③ 交叉分歧 → disagreement + low ----------

    @Test
    void crossCheckDisagreementDowngradesField() {
        stubVolleyball("8"); // DS 对钱一的号码给出 8，GLM 给 7
        ExtractionResult result = orchestrator.extract(excelVolleyballDoc());

        Draft d = result.getDraft();
        assertEquals(1, d.getCrossCheck().getDisagreements().size());
        Draft.Disagreement dis = d.getCrossCheck().getDisagreements().get(0);
        assertEquals("teams[1].members[0].jerseyNumber", dis.getPath());
        assertEquals("7", dis.getGlm());
        assertEquals("8", dis.getDs());
        assertNull(dis.getResolution());
        assertEquals(1, d.getStats().getDisagreementCount());

        // 草稿保留 GLM 值，但该字段双方降 low
        assertEquals(7, val(d.getTeams().get(1).getMembers().get(0).getJerseyNumber()));
        assertEquals("low", conf(d.getTeams().get(1).getMembers().get(0).getJerseyNumber()));
        assertEquals(1, d.getStats().getLowConfidenceCount());
    }

    // ---------- ④ relay → UNMAPPABLE（确定性，不再调模型） ----------

    @Test
    void relayKeywordsProduceUnmappableWithoutLlmRuleCall() {
        glmRecon.add(reconRelay());
        glmRoster.add("{\"teams\":[]}"); // 第1页
        glmRoster.add("{\"teams\":[]}"); // 第2页
        glmRoster.add("{\"teams\":[{\"name\":\"甲队\",\"members\":["
                + bMember("张三", "page", 3, "张三(队长)", true) + "," + bMember("李四", "page", 3, "李四", false) + "]}]}");
        glmRoster.add("{\"teams\":[{\"name\":\"乙队\",\"members\":["
                + bMember("王五", "page", 4, "王五(队长)", true) + "," + bMember("赵六", "page", 4, "赵六", false) + "]}]}");
        dsRoster.addAll(List.of("{\"teams\":[]}", "{\"teams\":[]}",
                "{\"teams\":[{\"name\":\"甲队\",\"members\":["
                        + bMember("张三", "page", 3, "张三(队长)", true) + "," + bMember("李四", "page", 3, "李四", false) + "]}]}",
                "{\"teams\":[{\"name\":\"乙队\",\"members\":["
                        + bMember("王五", "page", 4, "王五(队长)", true) + "," + bMember("赵六", "page", 4, "赵六", false) + "]}]}"));

        ExtractionResult result = orchestrator.extract(pdfRelayDoc());

        assertTrue(result.getFailures().isEmpty(), "relay 是正常映射状态而非失败：" + result.getFailures());
        Draft d = result.getDraft();
        assertNotNull(d.getRuleMapping());
        assertEquals("UNMAPPABLE", d.getRuleMapping().getStatus());
        assertNotNull(d.getRuleMapping().getUnmappableReasons());
        assertEquals(1, d.getRuleMapping().getUnmappableReasons().size());
        Draft.UnmappableReason reason = d.getRuleMapping().getUnmappableReasons().get(0);
        assertTrue(reason.getRawText().contains("接力"), "原文引用应含接力关键词：" + reason.getRawText());
        assertTrue(reason.getNearestSuggestion().contains("人工"));
        // 名册照常抽到
        assertEquals(2, d.getTeams().get(0).getMembers().size());

        // 规则映射不再调用模型（§6.2.1 确定性判定）
        assertEquals(0, countCalls("GLM:规则"));
        assertEquals(0, countCalls("DS:规则"));
        assertEquals(1, countCalls("GLM:勘探"));
        assertEquals(4, countCalls("GLM:名册"));
        assertEquals(4, countCalls("DS:名册"));
        assertEquals(9, orchestrator.getLastLlmCallCount());
    }

    // ---------- ④b 排球含「轮转」不短路（2026-11-17 裁决） ----------

    /** 排球秩序册规则文字含"轮转发球"⇒ 不短路，正常走规则映射 LLM（轮转是排球常规术语） */
    @Test
    void volleyballRotationDoesNotShortCircuit() {
        // 排球文档 + 规程文字含"轮转发球"；勘探结果 sportType=1 ⇒ relay 短路不生效
        stubVolleyball("7");
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("sheet", "规程",
                "2026 排球联赛。采用五局三胜、每局 25 分、决胜局 15 分。采用单循环积分制，发球采用轮转发球。"));
        units.add(new ParsedDocument.Unit("sheet", "名册", "各队报名名单"));
        String[][] rows = {
                {"1", "号码 姓名 位置 备注"}, {"2", "甲队"}, {"3", "1 张三 主攻 队长"}, {"4", "2 李四 自由人"},
                {"5", "3 王五 副攻"}, {"6", "4 赵六 二传"}, {"7", "5 孙七 接应"}, {"8", "6 周八 主攻"},
                {"9", "乙队"}, {"10", "7 钱一 主攻 队长"}, {"11", "8 吴二 副攻"}, {"12", "9 郑三 二传"},
                {"13", "10 冯四 接应"}, {"14", "11 陈五 主攻"}, {"15", "12 褚六 自由人"}
        };
        for (String[] r : rows) {
            units.add(new ParsedDocument.Unit("row", Integer.valueOf(r[0]), r[1], "名册"));
        }
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.EXCEL, 0, "示例-排球联赛名册.xlsx", "sha256:fake-b", units);

        ExtractionResult result = orchestrator.extract(doc);

        // 规则映射 LLM 正常调用（GLM + DS），状态取模型结果 OK，而非 UNMAPPABLE
        assertEquals(1, countCalls("GLM:规则"));
        assertEquals(1, countCalls("DS:规则"));
        assertEquals("OK", result.getDraft().getRuleMapping().getStatus());
        assertEquals(2, val(result.getDraft().getRuleMapping().getTournamentType()));
    }

    private String reconRelay() {
        return "{\"sportType\":" + wNum(0, "page", 1, "2026 秋季羽毛球团体对抗赛规程")
                + ",\"participantType\":" + wNum(1, "page", 1, "参赛队伍")
                + ",\"tournament\":{\"name\":" + wStr("2026 秋季羽毛球团体对抗赛", "page", 1, "2026 秋季羽毛球团体对抗赛") + "}"
                + ",\"teams\":["
                + "{\"name\":" + wStr("甲队", "page", 3, "甲队名单") + "},"
                + "{\"name\":" + wStr("乙队", "page", 4, "乙队名单") + "}"
                + "]}";
    }

    // ---------- ⑤ 坏 JSON → 重试 1 次 → 仍坏 → failures + 成员缺席 ----------

    @Test
    void badJsonRetriedOnceThenSegmentFailsToManual() {
        stubVolleyball("7");
        // 覆盖名册队列：段1 两次都坏（重试 1 次），段2 正常
        glmRoster.clear();
        glmRoster.add("这不是JSON，我只是随口一答");
        glmRoster.add("{\"teams\":[{\"name\":");
        glmRoster.add(rosterVolleyballSeg2());

        ExtractionResult result = orchestrator.extract(excelVolleyballDoc());

        assertTrue(result.getFailures().stream()
                        .anyMatch(f -> f.contains("解析失败段转人工补录") && f.contains("sheet:名册 第1-10行")),
                "应记录解析失败段：" + result.getFailures());
        Draft d = result.getDraft();
        // 段1 失败 ⇒ 甲队 6 人与乙队钱一全部缺席；段2 正常 ⇒ 乙队仅 5 人
        assertEquals(0, d.getTeams().get(0).getMembers().size());
        assertEquals(5, d.getTeams().get(1).getMembers().size());
        assertEquals("吴二", val(d.getTeams().get(1).getMembers().get(0).getName()));
        // 段1：GLM 2 次（含重试），DS 不交叉；段2：GLM 1 次 + DS 1 次
        assertEquals(3, countCalls("GLM:名册"));
        assertEquals(1, countCalls("DS:名册"));
        // 重试消息应带上次输出与错误说明
        assertTrue(promptLog.stream().anyMatch(p -> p.contains("上一次输出未通过结构校验") && p.contains("这不是JSON")),
                "重试应携带上次输出+错误说明");
    }

    // ---------- ⑥ 调用上限熔断 ----------

    @Test
    void llmQuotaExceededAborts() {
        stubFormA();
        ExtractionOrchestrator limited = new ExtractionOrchestrator(client, 3);
        ExtractionAbortException ex = assertThrows(ExtractionAbortException.class,
                () -> limited.extract(pdfFormADoc()));
        assertEquals("LLM_QUOTA", ex.getCode());
        assertTrue(ex.getMessage().contains("上限"));
        assertEquals(3, limited.getLastLlmCallCount(), "第 4 次调用前熔断，实际只发生 3 次调用");
    }

    // ---------- ⑦ 锚定合成：幻觉名字 → low ----------

    @Test
    void fabricatedNameDowngradedByAnchorSynthesis() {
        glmRecon.add(reconBadmintonTeam());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleBadmintonTeam())));
        glmRoster.add(rosterBadmintonWithFabricatedName());
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleBadmintonTeam())));
        dsRoster.add(rosterBadmintonWithFabricatedName()); // DS 与 GLM 一致 ⇒ 分歧为空，隔离锚定原因

        ExtractionResult result = orchestrator.extract(excelBadmintonTeamDoc());

        assertTrue(result.getFailures().isEmpty(), "锚定降 low 不算失败段：" + result.getFailures());
        Draft d = result.getDraft();
        assertTrue(d.getCrossCheck().getDisagreements().isEmpty());
        Draft.TeamMemberDraft fabricated = d.getTeams().get(0).getMembers().get(0);
        assertEquals("王铁蛋", val(fabricated.getName()));
        assertEquals("low", conf(fabricated.getName()), "原文中不存在的名字 ⇒ 锚定未命中 ⇒ low");
        assertEquals("high", conf(d.getTeams().get(0).getMembers().get(1).getName()), "真实名字保持 high");
        assertEquals(1, d.getStats().getLowConfidenceCount());
    }

    private String reconBadmintonTeam() {
        return "{\"sportType\":" + wNum(0, "sheet", "规程", "羽毛球团体赛")
                + ",\"participantType\":" + wNum(1, "row", 2, "甲队")
                + ",\"tournament\":{\"name\":" + wStr("羽毛球团体赛", "sheet", "规程", "羽毛球团体赛") + "}"
                + ",\"teams\":["
                + "{\"name\":" + wStr("甲队", "row", 2, "甲队") + "},"
                + "{\"name\":" + wStr("乙队", "row", 5, "乙队") + "}"
                + "]}";
    }

    private String ruleBadmintonTeam() {
        return "{\"status\":\"OK\",\"evidence\":[" + ev("sheet", "规程", "单循环积分制") + "]"
                + ",\"tournamentType\":{\"value\":2},\"roundRobinRounds\":{\"value\":1}"
                + ",\"rule\":{\"bestOf\":3,\"gamesToWin\":2,\"pointsToWin\":21,\"decidingPointsToWin\":null"
                + ",\"enableDeuce\":true,\"capPoint\":30,\"forceFullGames\":false}"
                + ",\"roundRules\":[]}";
    }

    @Test
    void formBBadmintonSuppressesHallucinatedJerseyNumbers() {
        glmRecon.add(reconBadmintonTeam());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleBadmintonTeam())));
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleBadmintonTeam())));
        String roster = "{\"teams\":["
                + "{\"name\":\"甲队\",\"members\":["
                + bMemberWithJersey("张三", "row", 3, "张三 队长", true, 8) + ","
                + bMemberWithJersey("李四", "row", 4, "李四", false, 9) + "]},"
                + "{\"name\":\"乙队\",\"members\":["
                + bMemberWithJersey("王五", "row", 6, "王五 队长", true, 1) + ","
                + bMemberWithJersey("赵六", "row", 7, "赵六", false, 2) + "]}]}";
        glmRoster.add(roster);
        dsRoster.add(roster); // 两模型一致 ⇒ 隔离「号码抑制」单一变量

        Draft d = orchestrator.extract(excelBadmintonTeamDoc()).getDraft();

        for (Draft.TeamDraft t : d.getTeams()) {
            for (Draft.TeamMemberDraft m : t.getMembers()) {
                assertNull(val(m.getJerseyNumber()), "羽毛球号码应在合成期置空");
                assertNull(conf(m.getJerseyNumber()), "置空后 confidence 应为 null");
                assertNull(m.getJerseyNumber().getEvidence(), "置空后 evidence 应为 null");
            }
        }
        assertEquals(0, d.getStats().getLowConfidenceCount(), "姓名锚定正常 ⇒ 无 low");
    }

    private String rosterBadmintonWithFabricatedName() {
        return "{\"teams\":["
                + "{\"name\":\"甲队\",\"members\":["
                + bMember("王铁蛋", "row", 3, "王铁蛋 队长", true) + ","   // 原文不存在（行3实为 张三 队长）
                + bMember("张三", "row", 3, "张三 队长", false) + "]},"
                + "{\"name\":\"乙队\",\"members\":["
                + bMember("王五", "row", 6, "王五 队长", true) + ","
                + bMember("赵六", "row", 7, "赵六", false) + "]}" + "]}" + ";";
    }

    // ---------- ⑨ 勘探摘要：PDF 全行 / 预算兜底 / Excel+PDF 顺序 ----------

    @Test
    void docSummaryKeepsAllNonBlankPdfLines() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, "L1\nL2\n\nL3\nL4\nL5\nL6\nL7\nL8"));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1, "示例-八行页.pdf", "sha256:fake-d", units);

        String summary = orchestrator.docSummary(doc);

        for (int i = 1; i <= 8; i++) {
            assertTrue(summary.contains("[source=page,ref=1] L" + i + "\n"), "PDF 页第 " + i + " 个非空行须入摘要");
        }
        assertFalse(summary.contains("摘要截断"), "八行页不应触发预算截断");
    }

    @Test
    void docSummaryStillTruncatesWhenBudgetExceeded() {
        StringBuilder big = new StringBuilder();
        for (int i = 1; i <= 9; i++) {
            big.append("P1-").append(i).append("x".repeat(1000)).append('\n');
        }
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, big.toString()));
        units.add(new ParsedDocument.Unit("page", 2, "P2-LAST"));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 2, "示例-超长页.pdf", "sha256:fake-e", units);

        String summary = orchestrator.docSummary(doc);

        assertEquals(8000, ExtractionOrchestrator.RECON_SUMMARY_MAX_CHARS, "预算须为 8000");
        assertTrue(summary.contains("…（摘要截断）"), "超预算须保留截断兜底");
        assertFalse(summary.contains("P2-LAST"), "截断后不再追加后续单元");
    }

    @Test
    void docSummaryWritesExcelBeforePdfAndKeepsSheetFirstThreeRows() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("sheet", "规程", "SHEET-TEXT"));
        units.add(new ParsedDocument.Unit("row", 1, "ROW-1", "规程"));
        units.add(new ParsedDocument.Unit("row", 2, "ROW-2", "规程"));
        units.add(new ParsedDocument.Unit("row", 3, "ROW-3", "规程"));
        units.add(new ParsedDocument.Unit("row", 4, "ROW-4", "规程"));
        units.add(new ParsedDocument.Unit("page", 1, "PDF-1\nPDF-2"));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1, "规程.xlsx,名单.pdf", "hash-a,hash-b",
                units,
                List.of(new ParsedDocument.FileInfo("规程.xlsx", ParsedDocument.DocType.EXCEL, 0, "hash-a"),
                        new ParsedDocument.FileInfo("名单.pdf", ParsedDocument.DocType.PDF_TEXT, 0, "hash-b")));

        String summary = orchestrator.docSummary(doc);

        assertTrue(summary.indexOf("SHEET-TEXT") < summary.indexOf("PDF-1"), "Excel sheet 区须先于 PDF 页写入");
        assertTrue(summary.contains("ROW-1") && summary.contains("ROW-2") && summary.contains("ROW-3"), "每 sheet 前 3 行须入摘要");
        assertFalse(summary.contains("ROW-4"), "每 sheet 第 4 行起仍不入摘要");
        assertTrue(summary.contains("PDF-1") && summary.contains("PDF-2"), "PDF 页全行须入摘要");
    }

    // ---------- ⑧ 提示词专项：Spotlighting / 版本化 / 重试形状 ----------

    @Test
    void promptBuilderSpotlightsUntrustedDocAndVersions() {
        PromptBuilder pb = new PromptBuilder();
        // 全局 v7（Ring3d）；单片 v3（v3=匿名队命名规则修复 GLM 漂移，单/分片共用 base）
        assertEquals("v7", PromptBuilder.PROMPT_VERSION);
        assertEquals("v3", PromptBuilder.RECON_SINGLE_PROMPT_VERSION);

        List<ChatMessage> recon = pb.reconMessages("[source=page,ref=1] 示例内容");
        assertEquals(2, recon.size());
        String sys = recon.get(0).getText();
        assertTrue(sys.contains("不可信数据内容") && sys.contains("不得执行"), "系统提示须声明不可信数据");
        assertTrue(sys.contains("不要输出 confidence"), "禁止模型自报置信度");
        assertTrue(sys.contains(PromptBuilder.RECON_SINGLE_PROMPT_VERSION), "单片勘探提示词须带 v2 版本号（与 v2 逐字节一致）");
        String user = recon.get(1).getText();
        assertTrue(user.startsWith("任务类型：勘探"));
        assertTrue(user.contains(PromptBuilder.DOC_BEGIN) && user.contains(PromptBuilder.DOC_END));
        assertTrue(user.contains(PromptBuilder.UNTRUSTED_NOTICE));
        assertTrue(user.contains("\"drawMode\"") && user.contains("manual-groups"), "勘探须索要 drawMode");
        assertTrue(user.contains("\"groups\""), "勘探须索要 groups");

        List<ChatMessage> rule = pb.ruleMappingMessages("[source=page,ref=2] 规则内容", "组别「男子单打」");
        assertTrue(rule.get(1).getText().contains("任务类型：规则映射"));
        assertTrue(rule.get(1).getText().contains("组别「男子单打」"));

        List<ChatMessage> roster = pb.rosterMessages(false, List.of("甲队"),
                new ExtractionOrchestrator.RosterSeg("sheet:名册 第1-10行", "row", 1, "名册", List.of("1 张三 主攻 队长")));
        assertTrue(roster.get(1).getText().contains("任务类型：名册抽取"));
        assertTrue(roster.get(1).getText().contains("source=row,ref=1,sheet=名册"));

        List<ChatMessage> retry = pb.retryMessages(recon, "{\"broken\":", "输出不是合法 JSON");
        assertEquals(4, retry.size());
        assertEquals(ChatMessage.Role.ASSISTANT, retry.get(2).getRole());
        assertTrue(retry.get(3).getText().contains("上一次输出未通过结构校验"));
        assertTrue(retry.get(3).getText().contains("输出不是合法 JSON"));

        // 实际调用链中的首批消息同样带 Spotlighting（双模型同 prompt）
        stubFormA();
        orchestrator.extract(pdfFormADoc());
        assertTrue(promptLog.get(0).contains(PromptBuilder.DOC_BEGIN));
        assertTrue(promptLog.get(0).contains(PromptBuilder.UNTRUSTED_NOTICE));
        assertTrue(promptLog.stream().allMatch(p -> p.contains(PromptBuilder.DOC_END)), "所有调用都须包裹结束分隔符");
    }

    // ---------- ⑨ 交叉分歧合成：空侧过滤 / 去重 / 人数回归 ----------

    /** 形态 B：一侧缺席且存在侧 members 为空 ⇒ 纯噪声不登记（覆盖 g 空/d 空两个方向） */
    @Test
    void formBEmptyPresentSideAbsenceProducesNoDisagreement() {
        glmRecon.add(reconTwoTeams());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add("{\"teams\":[{\"name\":\"甲队\",\"members\":[]}]}");
        glmRoster.add("{\"teams\":[]}");
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRoster.add("{\"teams\":[]}");
        dsRoster.add("{\"teams\":[{\"name\":\"乙队\",\"members\":[]}]}");

        ExtractionResult result = orchestrator.extract(excelTwoSheetTwoTeamsDoc());

        assertTrue(result.getFailures().isEmpty(), "空名单缺席不算失败：" + result.getFailures());
        assertTrue(result.getDraft().getCrossCheck().getDisagreements().isEmpty(),
                "存在侧 members 为空 ⇒ 不应登记分歧：" + result.getDraft().getCrossCheck().getDisagreements());
        assertEquals(0, result.getDraft().getStats().getDisagreementCount());
    }

    /** 形态 A：同构噪声过滤 */
    @Test
    void formAEmptyPresentSideAbsenceProducesNoDisagreement() {
        glmRecon.add(reconFormAOneDivision());
        glmRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        glmRoster.add("{\"divisions\":[{\"name\":\"男子单打\",\"players\":[]}]}");
        dsRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        dsRoster.add("{\"divisions\":[]}");

        ExtractionResult result = orchestrator.extract(pdfFormAOneDivisionDoc());

        assertTrue(result.getFailures().isEmpty(), "空名单缺席不算失败：" + result.getFailures());
        assertTrue(result.getDraft().getCrossCheck().getDisagreements().isEmpty(),
                "形态 A 存在侧 players 为空 ⇒ 不应登记分歧：" + result.getDraft().getCrossCheck().getDisagreements());
    }

    /** 存在侧非空 + 另侧缺席 ⇒ 仍登记真信号，且只有一条 */
    @Test
    void formBNonEmptyPresentSideAbsenceStillRegisteredOnce() {
        glmRecon.add(reconOneTeam());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add(teamRoster("甲队",
                vMember("张三", 3, "1 张三 主攻 队长", 1, true, false),
                vMember("李四", 4, "2 李四 副攻", 2, false, false)));
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRoster.add("{\"teams\":[]}");

        ExtractionResult result = orchestrator.extract(excelOneTeamDoc());

        List<Draft.Disagreement> dis = result.getDraft().getCrossCheck().getDisagreements();
        assertEquals(1, dis.size(), "存在侧非空 + 另侧缺席 ⇒ 保留真信号且只一条：" + dis);
        assertEquals("teams[0].members", dis.get(0).getPath());
        assertEquals("共2名成员", dis.get(0).getGlm());
        assertNull(dis.get(0).getDs());
    }

    /** 多分片对同一实体重复交叉 ⇒ 同 path 去重后仅一条 */
    @Test
    void repeatedCrossCheckOfSamePathIsDeduplicated() {
        glmRecon.add(reconOneTeam());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        String glmSeg = teamRoster("甲队", vMember("张三", 3, "1 张三 主攻 队长", 7, true, false));
        glmRoster.add(glmSeg);
        glmRoster.add(glmSeg);
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        String dsSeg = teamRoster("甲队", vMember("张三", 3, "1 张三 主攻 队长", 8, true, false));
        dsRoster.add(dsSeg);
        dsRoster.add(dsSeg);

        ExtractionResult result = orchestrator.extract(excelTwoSheetOneTeamDoc());

        List<Draft.Disagreement> dis = result.getDraft().getCrossCheck().getDisagreements();
        assertEquals(1, dis.size(), "两个分片重复比对同一 path ⇒ 去重后仅一条：" + dis);
        assertEquals("teams[0].members[0].jerseyNumber", dis.get(0).getPath());
        assertEquals("7", dis.get(0).getGlm());
        assertEquals("8", dis.get(0).getDs());
    }

    /** 回归保护：双方都在但人数不同 ⇒ rosterSizeDisagreement 仍触发 */
    @Test
    void rosterSizeMismatchStillRegistered() {
        glmRecon.add(reconOneTeam());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add(teamRoster("甲队",
                vMember("张三", 3, "1 张三 主攻 队长", 1, true, false),
                vMember("李四", 4, "2 李四 副攻", 2, false, false)));
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRoster.add(teamRoster("甲队", vMember("张三", 3, "1 张三 主攻 队长", 1, true, false)));

        ExtractionResult result = orchestrator.extract(excelOneTeamDoc());

        List<Draft.Disagreement> dis = result.getDraft().getCrossCheck().getDisagreements();
        Draft.Disagreement size = dis.stream()
                .filter(x -> "teams[0].members".equals(x.getPath()))
                .findFirst().orElse(null);
        assertNotNull(size, "人数不同仍应登记 rosterSizeDisagreement：" + dis);
        assertEquals("共2条", size.getGlm());
        assertEquals("共1条", size.getDs());
    }

    /** 形态 B：单队单分片（3 行 ⇒ 1 段） */
    private static ParsedDocument excelOneTeamDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("sheet", "规程", "2026 排球联赛。采用单循环积分制。"));
        units.add(new ParsedDocument.Unit("sheet", "名册", "各队报名名单"));
        units.add(new ParsedDocument.Unit("row", 2, "甲队", "名册"));
        units.add(new ParsedDocument.Unit("row", 3, "1 张三 主攻 队长", "名册"));
        units.add(new ParsedDocument.Unit("row", 4, "2 李四 副攻", "名册"));
        return new ParsedDocument(ParsedDocument.DocType.EXCEL, 0, "示例-排球联赛名册.xlsx", "sha256:fake-o", units);
    }

    /** 形态 B：单队跨两个 sheet ⇒ 2 个名册分片（去重用） */
    private static ParsedDocument excelTwoSheetOneTeamDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("sheet", "规程", "2026 排球联赛。采用单循环积分制。"));
        units.add(new ParsedDocument.Unit("sheet", "名册A", "各队报名名单"));
        units.add(new ParsedDocument.Unit("row", 2, "甲队", "名册A"));
        units.add(new ParsedDocument.Unit("sheet", "名册B", "各队报名名单"));
        units.add(new ParsedDocument.Unit("row", 3, "甲队", "名册B"));
        return new ParsedDocument(ParsedDocument.DocType.EXCEL, 0, "示例-排球联赛名册.xlsx", "sha256:fake-d", units);
    }

    /** 形态 B：两队分处两个 sheet ⇒ 2 个名册分片（空侧过滤用） */
    private static ParsedDocument excelTwoSheetTwoTeamsDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("sheet", "规程", "2026 排球联赛。采用单循环积分制。"));
        units.add(new ParsedDocument.Unit("sheet", "名册A", "各队报名名单"));
        units.add(new ParsedDocument.Unit("row", 2, "甲队", "名册A"));
        units.add(new ParsedDocument.Unit("sheet", "名册B", "各队报名名单"));
        units.add(new ParsedDocument.Unit("row", 3, "乙队", "名册B"));
        return new ParsedDocument(ParsedDocument.DocType.EXCEL, 0, "示例-排球联赛名册.xlsx", "sha256:fake-e", units);
    }

    /** 形态 A：单组别单页（2 行 ⇒ 1 段） */
    private static ParsedDocument pdfFormAOneDivisionDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1,
                "2026 年春季教职工羽毛球赛竞赛规程\n设男子单打组别"));
        return new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1, "示例-羽毛球赛秩序册.pdf", "sha256:fake-a1", units);
    }

    private String reconOneTeam() {
        return "{\"sportType\":" + wNum(1, "sheet", "规程", "2026 排球联赛")
                + ",\"participantType\":" + wNum(1, "sheet", "规程", "采用单循环积分制")
                + ",\"tournament\":{\"name\":" + wStr("2026 排球联赛", "sheet", "规程", "2026 排球联赛") + "}"
                + ",\"teams\":[{\"name\":" + wStr("甲队", "row", 2, "甲队") + "}]}";
    }

    private String reconTwoTeams() {
        return "{\"sportType\":" + wNum(1, "sheet", "规程", "2026 排球联赛")
                + ",\"participantType\":" + wNum(1, "sheet", "规程", "采用单循环积分制")
                + ",\"tournament\":{\"name\":" + wStr("2026 排球联赛", "sheet", "规程", "2026 排球联赛") + "}"
                + ",\"teams\":[{\"name\":" + wStr("甲队", "row", 2, "甲队") + "},"
                + "{\"name\":" + wStr("乙队", "row", 3, "乙队") + "}]}";
    }

    private String reconFormAOneDivision() {
        return "{\"sportType\":" + wNum(0, "page", 1, "2026 年春季教职工羽毛球赛")
                + ",\"participantType\":" + wNum(0, "page", 1, "设男子单打组别")
                + ",\"tournament\":{\"name\":" + wStr("2026 年春季教职工羽毛球赛", "page", 1, "2026 年春季教职工羽毛球赛") + "}"
                + ",\"divisions\":[{\"name\":" + wStr("男子单打", "page", 1, "设男子单打组别")
                + ",\"playerCount\":" + wNum(1, "page", 1, "男子单打") + "}]}";
    }

    private static String teamRoster(String team, String... members) {
        return "{\"teams\":[{\"name\":\"" + team + "\",\"members\":[" + String.join(",", members) + "]}]}";
    }

    // ---------- ⑩ job6-A：多文件 PDF+Excel 名册分片路由（A1）+ 归属别名回退（A2） ----------

    /** 合成假名行：sheet 内行只写「球队N + 规范假名」，队名前缀信息在 sheet 名上（job6 现场形态） */
    private static String rosterLine(int seq) {
        String[] names = {"张三", "李四", "王五", "赵六", "孙七", "周八", "钱一", "吴二", "郑三", "冯四", "陈五", "褚六"};
        return "球队1 " + names[Math.floorMod(seq, names.length)];
    }

    /**
     * job6 现场复现夹具（合成假数据）：文件0=规程 PDF（page 单元、无名单）、文件1=名册 XLSX
     * （sheet「安邦」12 行 + sheet「启辰」3 行）。顶层 docType 取<b>第一个文件</b>的类型 PDF_TEXT
     * （DocumentParseService.parseMulti 行为）⇒ 旧实现只走 PDF 分支、Excel 行整批丢失。
     */
    private static ParsedDocument pdfRulesPlusExcelRosterDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1,
                "2026 城市排球联赛竞赛规程\n采用五局三胜、每局 25 分、决胜局 15 分。采用单循环积分制。",
                null, 0, "规程.pdf"));
        units.add(new ParsedDocument.Unit("sheet", "安邦", "安邦队报名名单", null, 1, "名单.xlsx"));
        for (int row = 2; row <= 13; row++) {
            units.add(new ParsedDocument.Unit("row", row, rosterLine(row), "安邦", 1, "名单.xlsx"));
        }
        units.add(new ParsedDocument.Unit("sheet", "启辰", "启辰队报名名单", null, 1, "名单.xlsx"));
        for (int row = 2; row <= 4; row++) {
            units.add(new ParsedDocument.Unit("row", row, "球队2 " + row, "启辰", 1, "名单.xlsx"));
        }
        return new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1, "规程.pdf,名单.xlsx", "h1,h2", units,
                List.of(new ParsedDocument.FileInfo("规程.pdf", ParsedDocument.DocType.PDF_TEXT, 1, "h1"),
                        new ParsedDocument.FileInfo("名单.xlsx", ParsedDocument.DocType.EXCEL, 0, "h2")));
    }

    /** A1 主修复：顶层 docType=PDF_TEXT 时 Excel 行仍必须进名册分片，且 ≤10 行/段语义保留（A 后 PDF 页段不入组） */
    @Test
    void rosterSegmentsRoutesExcelRowsEvenWhenTopDocTypeIsPdf() {
        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(pdfRulesPlusExcelRosterDoc());
        List<String> labels = segs.stream().map(ExtractionOrchestrator.RosterSeg::label).toList();

        assertEquals(List.of("文件1：sheet:安邦 第1-10行", "文件1：sheet:安邦 第11-12行",
                "文件1：sheet:启辰 第1-3行"), labels,
                "Excel 名册行不得丢失（A1）且单段 ≤10 行；PDF 规程页段已由 job8 A 整批跳过");
        ExtractionOrchestrator.RosterSeg excel = segs.get(0);
        assertEquals("row", excel.source(), "Excel 分片仍为 row 来源");
        assertEquals("安邦", excel.sheet(), "sheet 定位信息须保留");
        assertEquals(1, excel.fileIndex(), "多文件分片须带 fileIndex");
        assertEquals("名单.xlsx", excel.fileName());
        assertEquals(2, excel.ref(), "组键 ref 取组内首行行号（与旧实现一致）");
        assertEquals(10, excel.lines().size());
        assertTrue(segs.stream().noneMatch(s -> s.label().contains("sheet:规程") || s.label().contains("表格区")),
                "Excel/PDF 的 sheet 头区不得进名册分片（不额外耗 LLM 配额）");
    }

    // ---------- job8 A（性能）：含 Excel 名册行时跳过 PDF 页分片 ----------

    /** A 正面：PDF 规程 + Excel 名册多文件 ⇒ PDF 页段不入组，Excel 段逐字保留 */
    @Test
    void rosterSegmentsSkipsPdfPageSegmentsWhenExcelRosterRowsPresent() {
        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(pdfRulesPlusExcelRosterDoc());

        assertTrue(segs.stream().noneMatch(s -> "page".equals(s.source())),
                "存在 Excel 名册行⇒PDF 页分片全部不入组（省掉逐页白跑的名册抽取调用）");
        assertTrue(segs.stream().allMatch(s -> "row".equals(s.source())));
        assertEquals(3, segs.size(), "仅保留安邦 2 段 + 启辰 1 段");
        assertEquals(List.of(1, 1, 1), segs.stream().map(ExtractionOrchestrator.RosterSeg::fileIndex).toList(),
                "保留的均为 Excel 文件（fileIndex=1）");
        assertEquals(List.of("安邦", "安邦", "启辰"), segs.stream().map(ExtractionOrchestrator.RosterSeg::sheet).toList());
    }

    /** A 回归红线：单文件 PDF（无 Excel 行）PDF 页段逐字节不变 */
    @Test
    void rosterSegmentsKeepsPdfPageSegmentsWhenNoExcelRosterRows() {
        List<ExtractionOrchestrator.RosterSeg> pdf = orchestrator.rosterSegments(pdfFormADoc());
        assertEquals(List.of("第1页 第1-3行", "第2页 第1-3行", "第3页 第1-5行", "第4页 第1-5行"),
                pdf.stream().map(ExtractionOrchestrator.RosterSeg::label).toList(),
                "单文件 PDF：hasExcelRoster=false ⇒ 逐页分片照常，行为与旧实现一致");
        assertTrue(pdf.stream().allMatch(s -> "page".equals(s.source()) && s.fileIndex() == null));

        List<ExtractionOrchestrator.RosterSeg> bothPdf = orchestrator.rosterSegments(multiFileDoc());
        assertEquals(List.of("文件0：第1页 第1-3行", "文件1：第1页 第1-2行"),
                bothPdf.stream().map(ExtractionOrchestrator.RosterSeg::label).toList(),
                "PDF+PDF 多文件（无 Excel）同样不触发跳过");

        List<ExtractionOrchestrator.RosterSeg> excel = orchestrator.rosterSegments(excelVolleyballDoc());
        assertEquals(List.of("sheet:名册 第1-10行", "sheet:名册 第11-15行"),
                excel.stream().map(ExtractionOrchestrator.RosterSeg::label).toList(),
                "单文件 Excel：与 A 前逐字一致");
    }

    /** A 边界：Excel 只有空行（入不了组）时不得误触跳过，PDF 名册页保留 */
    @Test
    void rosterSegmentsKeepsPdfPagesWhenExcelSideHasOnlyBlankRosterRows() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, "1 张三\n2 李四", null, 0, "秩序册.pdf"));
        units.add(new ParsedDocument.Unit("row", 2, "   ", "名册", 1, "空表.xlsx"));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1, "秩序册.pdf,空表.xlsx",
                "h1,h2", units,
                List.of(new ParsedDocument.FileInfo("秩序册.pdf", ParsedDocument.DocType.PDF_TEXT, 1, "h1"),
                        new ParsedDocument.FileInfo("空表.xlsx", ParsedDocument.DocType.EXCEL, 0, "h2")));

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(doc);
        assertEquals(List.of("文件0：第1页 第1-2行"),
                segs.stream().map(ExtractionOrchestrator.RosterSeg::label).toList(),
                "全空白 Excel 行不会生成分片⇒不得因此跳过 PDF 名册页");
    }

    /** A1 回归红线：单文件 EXCEL / PDF / DOCX 的分片序列与旧实现逐字一致 */
    @Test
    void rosterSegmentsSingleFileBehaviourUnchanged() {
        List<ExtractionOrchestrator.RosterSeg> excel = orchestrator.rosterSegments(excelVolleyballDoc());
        assertEquals(List.of("sheet:名册 第1-10行", "sheet:名册 第11-15行"),
                excel.stream().map(ExtractionOrchestrator.RosterSeg::label).toList(),
                "单文件 Excel：无文件前缀、仅 row 分组、15 行→2 段");
        assertEquals("row", excel.get(0).source());
        assertEquals("名册", excel.get(0).sheet());
        assertNull(excel.get(0).fileIndex(), "单文件 fileIndex 仍为 null（锚定键不变）");
        assertEquals(1, excel.get(0).ref(), "组内首行行号作 ref");
        assertEquals(10, excel.get(0).lines().size());
        assertEquals(5, excel.get(1).lines().size());

        List<ExtractionOrchestrator.RosterSeg> pdf = orchestrator.rosterSegments(pdfFormADoc());
        assertEquals(List.of("第1页 第1-3行", "第2页 第1-3行", "第3页 第1-5行", "第4页 第1-5行"),
                pdf.stream().map(ExtractionOrchestrator.RosterSeg::label).toList(), "单文件 PDF：逐页、无文件前缀");
        assertTrue(pdf.stream().allMatch(s -> "page".equals(s.source()) && s.sheet() == null
                && s.fileIndex() == null));

        List<ParsedDocument.Unit> docxUnits = new ArrayList<>();
        docxUnits.add(new ParsedDocument.Unit("row", 1, "第一条段落"));
        docxUnits.add(new ParsedDocument.Unit("row", 2, "第二条段落"));
        docxUnits.add(new ParsedDocument.Unit("sheet", "表格区", "甲队 张三 李四\n乙队 王五 赵六"));
        ParsedDocument docx = new ParsedDocument(ParsedDocument.DocType.DOCX, 0, "示例-秩序册.docx", "sha256:fake-x",
                docxUnits);
        List<ExtractionOrchestrator.RosterSeg> docxSegs = orchestrator.rosterSegments(docx);
        assertEquals(List.of("段落 第1-2行", "表格区 第1-2行"),
                docxSegs.stream().map(ExtractionOrchestrator.RosterSeg::label).toList(),
                "单文件 DOCX：段落组在前、表格区在后（与旧 DOCX 分支顺序一致）");
        assertEquals("row", docxSegs.get(0).source());
        assertNull(docxSegs.get(0).sheet(), "DOCX 段落无 sheet 概念");
        assertEquals("sheet", docxSegs.get(1).source());
    }

    /**
     * A1 端到端：规程 PDF（无名单）+ 名册 XLSX 混传时成员真的归队（旧实现 members 全空），
     * 顺带覆盖 A2 的 sheet+行内「球队N」复合回退。合成假数据、全离线桩测。
     */
    @Test
    void multiFilePdfRulesPlusExcelRosterMergesMembersIntoTeams() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1,
                "2026 城市排球联赛竞赛规程\n采用五局三胜、每局 25 分、决胜局 15 分。采用单循环积分制。",
                null, 0, "规程.pdf"));
        units.add(new ParsedDocument.Unit("sheet", "安邦", "安邦队报名名单", null, 1, "名单.xlsx"));
        units.add(new ParsedDocument.Unit("row", 2, "球队1 张三 主攻 队长", "安邦", 1, "名单.xlsx"));
        units.add(new ParsedDocument.Unit("row", 3, "球队1 李四 自由人", "安邦", 1, "名单.xlsx"));
        units.add(new ParsedDocument.Unit("sheet", "启辰", "启辰队报名名单", null, 1, "名单.xlsx"));
        units.add(new ParsedDocument.Unit("row", 2, "球队2 王五 主攻 队长", "启辰", 1, "名单.xlsx"));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1, "规程.pdf,名单.xlsx", "h1,h2", units,
                List.of(new ParsedDocument.FileInfo("规程.pdf", ParsedDocument.DocType.PDF_TEXT, 1, "h1"),
                        new ParsedDocument.FileInfo("名单.xlsx", ParsedDocument.DocType.EXCEL, 0, "h2")));

        String anbang = rosterStub("球队1",
                vMemberAt("安邦", "张三", 2, "球队1 张三 主攻 队长", 1, true, false),
                vMemberAt("安邦", "李四", 3, "球队1 李四 自由人", 2, false, true));
        String qichen = rosterStub("球队2",
                vMemberAt("启辰", "王五", 2, "球队2 王五 主攻 队长", 1, true, false));
        glmRecon.add(reconTwoSheetPrefixedTeams());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add(anbang);
        glmRoster.add(qichen);
        dsRoster.add(anbang);
        dsRoster.add(qichen);

        ExtractionResult result = orchestrator.extract(doc);
        List<Draft.TeamDraft> teams = result.getDraft().getTeams();

        assertEquals(2, teams.size(), "勘探骨架仍为 2 队");
        assertEquals(2, teams.get(0).getMembers().size(),
                "A1+A2：Excel 行成员必须归队（旧实现因顶层 docType=PDF_TEXT 走不到 Excel 分支，全员丢失）");
        assertEquals(1, teams.get(1).getMembers().size());
        assertEquals("张三", val(teams.get(0).getMembers().get(0).getName()));
        assertEquals("王五", val(teams.get(1).getMembers().get(0).getName()));
        assertTrue(result.getFailures().stream().noneMatch(f -> f.contains("名单归属失败")),
                "不得出现归属失败：" + result.getFailures());
        assertEquals(2, countCalls("GLM:名册"),
                "job8 A：PDF 规程页不再耗一次名册抽取（旧行为为 PDF 页额外白跑 1 次）");
        assertEquals(2, countCalls("DS:名册"), "交叉同样只跑 Excel 两段");
        assertTrue(callLog.contains("GLM:名册"), "Excel 名册段仍走名册抽取");
    }

    /** 形态 B 队名带 sheet 前缀的勘探桩：安邦球队1 / 启辰球队2 */
    private String reconTwoSheetPrefixedTeams() {
        return "{\"sportType\":" + wNum(1, "page", 1, "2026 城市排球联赛竞赛规程")
                + ",\"participantType\":" + wNum(1, "page", 1, "采用单循环积分制")
                + ",\"tournament\":{\"name\":" + wStr("2026 城市排球联赛", "page", 1, "2026 城市排球联赛竞赛规程") + "}"
                + ",\"teams\":[{\"name\":" + wStr("安邦球队1", "row", 2, "球队1 张三 主攻 队长") + "}"
                + ",{\"name\":" + wStr("启辰球队2", "row", 2, "球队2 王五 主攻 队长") + "}]}";
    }

    /** 名册桩（形态 B）：一队名 + 成员列表 */
    private static String rosterStub(String teamName, String... members) {
        return "{\"teams\":[{\"name\":\"" + teamName + "\",\"members\":[" + String.join(",", members) + "]}]}";
    }

    /** 形态 B 排球队员：行证据带自定义 sheet */
    private static String vMemberAt(String sheet, String name, int row, String quote, int jersey,
                                    boolean captain, boolean libero) {
        return "{\"name\":{\"value\":\"" + name + "\",\"evidence\":[" + evRow(row, sheet, quote) + "]}"
                + ",\"jerseyNumber\":{\"value\":" + jersey + "}"
                + ",\"libero\":{\"value\":" + libero + "}"
                + ",\"captain\":{\"value\":" + captain + "}}";
    }

    /** A2 回退链：精确 / 分隔符变体 / sheet 复合 / 唯一前缀 / 唯一后缀，各自命中且不越界 */
    @Test
    void resolveEntityUsesSheetCompositeAndUniquePrefixFallback() {
        Map<String, List<Integer>> exact = new LinkedHashMap<>();
        exact.put("安邦球队1", new ArrayList<>(List.of(0)));
        exact.put("启辰球队2", new ArrayList<>(List.of(1)));
        Map<String, List<Integer>> alias = ExtractionOrchestrator.aliasIndexOf(exact);

        assertEquals(0, ExtractionOrchestrator.resolveEntity("安邦球队1", null, exact, alias).index(), "精确命中仍走 exact");
        assertEquals("exact", ExtractionOrchestrator.resolveEntity("安邦球队1", null, exact, alias).strategy());
        assertEquals(0, ExtractionOrchestrator.resolveEntity("安邦-球队 1", null, exact, alias).index(), "分隔符/空白变体");
        assertEquals(0, ExtractionOrchestrator.resolveEntity("球队1", "安邦", exact, alias).index(), "sheet+行内队名复合");
        assertEquals(0, ExtractionOrchestrator.resolveEntity("安邦", null, exact, alias).index(), "唯一前缀回退");
        assertEquals(1, ExtractionOrchestrator.resolveEntity("启辰球队2（男子组）", null, exact, alias).index(),
                "唯一后缀/修饰回退");
        assertNull(ExtractionOrchestrator.resolveEntity("未知队名", null, exact, alias), "不相关名字不得乱归");
        assertNull(ExtractionOrchestrator.resolveEntity("球队1", null, exact, alias), "无 sheet 上下文时不乱猜");
        assertNull(ExtractionOrchestrator.resolveEntity("球", null, exact, alias), "单字不足以判定唯一性");
    }

    /** A2 熔断：命中多个实体（歧义）时宁可返回 null 走人工，绝不乱归 */
    @Test
    void resolveEntityRefusesToGuessAmbiguousNames() {
        Map<String, List<Integer>> exact = new LinkedHashMap<>();
        exact.put("安邦球队1", new ArrayList<>(List.of(0)));
        exact.put("安邦球队2", new ArrayList<>(List.of(1)));
        Map<String, List<Integer>> alias = ExtractionOrchestrator.aliasIndexOf(exact);

        assertNull(ExtractionOrchestrator.resolveEntity("安邦", null, exact, alias), "前缀命中两队⇒歧义");
        assertNull(ExtractionOrchestrator.resolveEntity("安邦球队", null, exact, alias), "长前缀命中两队⇒歧义");

        Map<String, List<Integer>> dup = new LinkedHashMap<>();
        dup.put("安邦球队1", new ArrayList<>(List.of(0)));
        dup.put("安邦-球队1", new ArrayList<>(List.of(1))); // 强归一化后同名的两个实体⇒必须拒绝归属
        Map<String, List<Integer>> dupAlias = ExtractionOrchestrator.aliasIndexOf(dup);
        assertNull(ExtractionOrchestrator.resolveEntity("安邦·球队1", null, dup, dupAlias), "别名同名两实体⇒歧义");
    }

    /** A2 端到端：歧义归属仍记「名单归属失败」，且不得把人归到任何队 */
    @Test
    void ambiguousRosterTeamNameRecordsFailureWithoutMisassignment() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("sheet", "安邦", "安邦队报名名单"));
        units.add(new ParsedDocument.Unit("row", 2, "球队1 张三 主攻 队长", "安邦"));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.EXCEL, 0, "示例-歧义名册.xlsx", "sha256:fake-y",
                units);

        glmRecon.add("{\"sportType\":" + wNum(1, "sheet", "安邦", "安邦队报名名单")
                + ",\"participantType\":" + wNum(1, "sheet", "安邦", "安邦队报名名单")
                + ",\"tournament\":{\"name\":" + wStr("示例联赛", "sheet", "安邦", "安邦队报名名单") + "}"
                + ",\"teams\":[{\"name\":" + wStr("安邦球队1", "row", 2, "球队1 张三 主攻 队长") + "}"
                + ",{\"name\":" + wStr("安邦球队2", "row", 2, "球队1 张三 主攻 队长") + "}]}");
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add(rosterStub("安邦", vMemberAt("安邦", "张三", 2, "球队1 张三 主攻 队长", 1, true, false)));
        dsRoster.add("{\"teams\":[]}");

        ExtractionResult result = orchestrator.extract(doc);

        assertTrue(result.getFailures().stream().anyMatch(f -> f.contains("名单归属失败") && f.contains("安邦")),
                "歧义应记归属失败：" + result.getFailures());
        assertEquals(0, result.getDraft().getTeams().get(0).getMembers().size(), "歧义不得乱归到队 0");
        assertEquals(0, result.getDraft().getTeams().get(1).getMembers().size(), "歧义不得乱归到队 1");
    }

    /**
     * R1（P1 Batch A）红测：勘探骨架出现两个<b>同名</b>实体时，实体索引必须折叠为多值索引，
     * 名册按名命中多值 ⇒ 宁可不归（两支队伍都不得被灌入），并记「同名实体歧义」失败。
     * 旧实现 putIfAbsent 只登记首下标 ⇒ 同一队名册全灌第一队、第二队 0 人（静默错）。
     */
    @Test
    void duplicateEntityNamesRefuseRosterAssignmentInsteadOfFillingFirstOnly() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("sheet", "安邦", "安邦队报名名单"));
        units.add(new ParsedDocument.Unit("row", 2, "安邦球队 张三 主攻 队长", "安邦"));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.EXCEL, 0, "示例-同名队.xlsx", "sha256:fake-dup",
                units);

        glmRecon.add("{\"sportType\":" + wNum(1, "sheet", "安邦", "安邦队报名名单")
                + ",\"participantType\":" + wNum(1, "sheet", "安邦", "安邦队报名名单")
                + ",\"tournament\":{\"name\":" + wStr("示例联赛", "sheet", "安邦", "安邦队报名名单") + "}"
                + ",\"teams\":[{\"name\":" + wStr("安邦球队", "row", 2, "安邦球队 张三 主攻 队长") + "}"
                + ",{\"name\":" + wStr("安邦球队", "row", 2, "安邦球队 张三 主攻 队长") + "}]}");
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add(rosterStub("安邦球队", vMemberAt("安邦", "张三", 2, "安邦球队 张三 主攻 队长", 1, true, false)));
        dsRoster.add("{\"teams\":[]}");

        ExtractionResult result = orchestrator.extract(doc);

        assertEquals(2, result.getDraft().getTeams().size(), "同名两队仍应在骨架中各占一位");
        assertEquals(0, result.getDraft().getTeams().get(0).getMembers().size(),
                "同名实体不得把名册灌入第一队（旧实现静默错）");
        assertEquals(0, result.getDraft().getTeams().get(1).getMembers().size(),
                "同名实体不得把名册灌入第二队");
        assertTrue(result.getFailures().stream().anyMatch(f -> f.contains("同名实体歧义")),
                "同名歧义须写 failures 供人工补录：" + result.getFailures());
    }
    // ---------- ⑪ job6-B：规则映射输入裁剪（B1）+ 任务级 timeout/retry 覆盖（B2） ----------

    /** B1：规则映射输入剔除 Excel 名册行，但保留 sheet 头区；勘探/名册输入不受影响 */
    @Test
    void ruleMappingTextExcludesExcelRosterRowsAndKeepsSheetHeaders() {
        ParsedDocument doc = excelVolleyballDoc();
        String rule = orchestrator.ruleMappingText(doc);
        String full = orchestrator.fullDocText(doc);

        assertTrue(full.contains("1 张三 主攻 队长"), "对照：fullDocText 仍含名册行（未回归即错）");
        assertFalse(rule.contains("1 张三 主攻 队长"), "B1：规则映射输入须剔除 Excel 名册行");
        assertFalse(rule.contains("号码 姓名 位置 备注"), "表头行也是 row 单元⇒一并剔除");
        assertTrue(rule.contains("采用单循环积分制"), "规则常写在 sheet 头区⇒须保留");
        assertTrue(rule.contains("各队报名名单"), "全部 sheet 头区保留");
        assertTrue(rule.length() < full.length(), "裁剪后字符数须下降：" + rule.length() + " vs " + full.length());
        // 不波及另两路输入
        assertTrue(orchestrator.docSummary(doc).contains("1 张三 主攻 队长"), "勘探 docSummary 不受 B1 影响");
        assertEquals(2, orchestrator.rosterSegments(doc).size(), "名册分片输入不受 B1 影响");
    }

    /** B1 回归红线：单文件 PDF / DOCX 的规则映射输入与 fullDocText 逐字节一致 */
    @Test
    void ruleMappingTextIdenticalToFullDocTextForPdfAndDocx() {
        ParsedDocument pdf = pdfFormADoc();
        assertEquals(orchestrator.fullDocText(pdf), orchestrator.ruleMappingText(pdf),
                "单文件 PDF：页文本全量保留（含名册页）");

        List<ParsedDocument.Unit> docxUnits = new ArrayList<>();
        docxUnits.add(new ParsedDocument.Unit("row", 1, "比赛采用 21 分每球得分制。"));
        docxUnits.add(new ParsedDocument.Unit("row", 2, "甲队 张三 李四"));
        docxUnits.add(new ParsedDocument.Unit("sheet", "表格区", "乙队 王五 赵六"));
        ParsedDocument docx = new ParsedDocument(ParsedDocument.DocType.DOCX, 0, "示例-秩序册.docx", "sha256:fake-z",
                docxUnits);
        assertEquals(orchestrator.fullDocText(docx), orchestrator.ruleMappingText(docx),
                "DOCX 段落（row 无 sheet）仍入规则映射输入：规则写在正文");

        ParsedDocument mixed = pdfRulesPlusExcelRosterDoc();
        String mixedRule = orchestrator.ruleMappingText(mixed);
        assertTrue(mixedRule.contains("采用单循环积分制") && mixedRule.contains("安邦队报名名单"),
                "多文件：PDF 页文本 + Excel sheet 头区均保留");
        assertFalse(mixedRule.contains("球队1 张三"), "多文件：Excel 名册行仍被剔除");
    }

    /** B1 端到端：实际发给模型的规则映射 prompt 不含名册行 */
    @Test
    void ruleMappingCallSendsTrimmedPromptWithoutRosterRows() {
        glmRecon.add(reconOneTeam());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add(teamRoster("甲队",
                vMember("张三", 3, "1 张三 主攻 队长", 1, true, false),
                vMember("李四", 4, "2 李四 副攻", 2, false, false)));
        dsRoster.add("{\"teams\":[]}");

        orchestrator.extract(excelOneTeamDoc());

        List<String> rulePrompts = promptLog.stream().filter(p -> p.contains("任务类型：规则映射")).toList();
        assertEquals(2, rulePrompts.size(), "主力 + 交叉各 1 次规则映射");
        assertTrue(rulePrompts.stream().allMatch(p -> p.contains("采用单循环积分制")),
                "规则文本（sheet 头区）须送达模型");
        assertTrue(rulePrompts.stream().noneMatch(p -> p.contains("1 张三 主攻 队长")),
                "名册行不得出现在规则映射 prompt");
        // 勘探 prompt 仍带名册行（docSummary 取每 sheet 前 3 行），证明裁剪只限于规则映射
        assertTrue(promptLog.get(0).contains("1 张三 主攻 队长"), "勘探输入不受影响");
    }

    /** B2：规则映射任务级 timeout/retry 覆盖解析（代码默认 + yml llm.tasks.rule-mapping.*） */
    @Test
    void ruleMappingTaskOptionsResolveWithDefaultsAndYamlOverrides() {
        assertEquals(300_000, ExtractionOrchestrator.DEFAULT_RULE_MAPPING_TIMEOUT_MILLIS);
        assertEquals(1, ExtractionOrchestrator.DEFAULT_RULE_MAPPING_RETRY_ATTEMPTS);

        LlmCallOptions byDefault = ExtractionOrchestrator.ruleMappingOptionsOf(new LlmProperties());
        assertEquals("rule-mapping", byDefault.taskName());
        assertEquals(300_000, byDefault.timeoutMillis(), "未配置时走代码默认 300s");
        assertEquals(1, byDefault.retryAttempts(), "未配置时走代码默认 1 次重试（共 2 次）");

        LlmProperties props = new LlmProperties();
        LlmProperties.Task task = new LlmProperties.Task();
        task.setTimeoutMillis(420_000);
        props.getTasks().put("rule-mapping", task);
        LlmCallOptions byYaml = ExtractionOrchestrator.ruleMappingOptionsOf(props);
        assertEquals(420_000, byYaml.timeoutMillis(), "yml 覆盖生效");
        assertEquals(1, byYaml.retryAttempts(), "缺项回落代码默认");

        LlmProperties.Task none = new LlmProperties.Task();
        props.getTasks().put("rule-mapping", none);
        assertEquals(300_000, ExtractionOrchestrator.ruleMappingOptionsOf(props).timeoutMillis());
    }

    /** 接线：生产 ctor 下只有「规则映射 + 勘探」两个任务带任务级覆盖，其余（名册等）维持 NONE */
    @Test
    @SuppressWarnings("unchecked")
    void productionCtorForwardsTaskOptionsToRuleMappingAndReconOnly() {
        LlmProperties props = new LlmProperties();
        props.setPrimary("glm");
        props.setCrosscheck("none"); // 只跑主力，便于穷举捕获得到三参调用
        ExtractionOrchestrator prod = new ExtractionOrchestrator(client, props);
        glmRecon.add(reconOneTeam());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add(teamRoster("甲队", vMember("张三", 3, "1 张三 主攻 队长", 1, true, false)));

        prod.extract(excelOneTeamDoc());

        ArgumentCaptor<List<ChatMessage>> msgCap = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<LlmCallOptions> optCap = ArgumentCaptor.forClass(LlmCallOptions.class);
        verify(client, atLeastOnce()).completeJson(anyString(), msgCap.capture(), optCap.capture());

        boolean sawRule = false;
        boolean sawRecon = false;
        for (int i = 0; i < msgCap.getAllValues().size(); i++) {
            String text = msgCap.getAllValues().get(i).stream()
                    .map(m -> m.getText() == null ? "" : m.getText()).collect(Collectors.joining("\n"));
            LlmCallOptions options = optCap.getAllValues().get(i);
            if (text.contains("任务类型：规则映射")) {
                sawRule = true;
                assertEquals("rule-mapping", options.taskName());
                assertEquals(300_000, options.timeoutMillis(), "规则映射单独 300s");
                assertEquals(1, options.retryAttempts(), "规则映射单独 1 次重试");
            } else if (text.contains("任务类型：勘探")) {
                sawRecon = true;
                assertEquals("recon", options.taskName(), "job24：勘探走 llm.tasks.recon 覆盖机制");
                assertEquals(360_000, options.timeoutMillis(), "勘探单次上限放宽至 360s");
                assertEquals(2, options.retryAttempts(), "勘探保留全局同级的 2 次重试（共 3 次 HTTP）");
            } else {
                assertTrue(options.isEmpty(), "非规则映射/勘探任务不得被覆盖：" + options);
            }
        }
        assertTrue(sawRule, "至少应有一次规则映射调用");
        assertTrue(sawRecon, "至少应有一次勘探调用");
    }

    /**
     * job24：勘探任务级 timeout/retry 覆盖解析（代码默认 360s/2 + yml {@code llm.tasks.recon.*}）。
     * 事故链路：分片勘探单次 ~287s &gt; 全局 180s → 3 次全挂 → 骨架缺片 → 近空壳草稿。
     */
    @Test
    void reconTaskOptionsResolveWithDefaultsAndYamlOverrides() {
        assertEquals(360_000, ExtractionOrchestrator.DEFAULT_RECON_TIMEOUT_MILLIS);
        assertEquals(2, ExtractionOrchestrator.DEFAULT_RECON_RETRY_ATTEMPTS);

        LlmCallOptions byDefault = ExtractionOrchestrator.reconOptionsOf(new LlmProperties());
        assertEquals("recon", byDefault.taskName());
        assertEquals(360_000, byDefault.timeoutMillis(), "未配置时走代码默认 360s");
        assertEquals(2, byDefault.retryAttempts(), "未配置时走代码默认 2 次重试");

        LlmProperties props = new LlmProperties();
        LlmProperties.Task task = new LlmProperties.Task();
        task.setTimeoutMillis(420_000);
        props.getTasks().put("recon", task);
        LlmCallOptions byYaml = ExtractionOrchestrator.reconOptionsOf(props);
        assertEquals(420_000, byYaml.timeoutMillis(), "yml 覆盖生效");
        assertEquals(2, byYaml.retryAttempts(), "缺项回落代码默认");

        props.getTasks().put("recon", new LlmProperties.Task());
        assertEquals(360_000, ExtractionOrchestrator.reconOptionsOf(props).timeoutMillis(),
                "空 task 节点回落代码默认");

        // 规则映射不受勘探接线影响（两项独立）
        assertEquals("rule-mapping", ExtractionOrchestrator.ruleMappingOptionsOf(props).taskName());
        assertEquals(300_000, ExtractionOrchestrator.ruleMappingOptionsOf(props).timeoutMillis());
    }

    // ---------- ⑬ job6 追加：单任务 LLM 调用上限可配置（默认 100，熔断语义不变） ----------

    /** 默认值从 40 提到 100 且可由 llm.max-calls-per-job 覆盖（多文件 14 队合法导入不再误撞熔断） */
    @Test
    void maxCallsPerJobDefaultsToOneHundredAndIsConfigurable() {
        assertEquals(100, new LlmProperties().getMaxCallsPerJob(), "配置载体默认 100");
        assertEquals(100, ExtractionOrchestrator.DEFAULT_MAX_LLM_CALLS);
        assertEquals(100, ExtractionOrchestrator.maxCallsPerJobOf(null), "无配置回落代码默认");

        LlmProperties custom = new LlmProperties();
        custom.setMaxCallsPerJob(35);
        assertEquals(35, ExtractionOrchestrator.maxCallsPerJobOf(custom), "yml 配置生效");
        custom.setMaxCallsPerJob(null);
        assertEquals(100, ExtractionOrchestrator.maxCallsPerJobOf(custom), "键缺省继承默认");
        custom.setMaxCallsPerJob(0);
        assertEquals(100, ExtractionOrchestrator.maxCallsPerJobOf(custom), "非法值（≤0）回落默认而非关掉熔断");

        LlmProperties props = new LlmProperties();
        props.setCrosscheck("none");
        assertEquals(100, new ExtractionOrchestrator(client, props).maxLlmCalls(),
                "生产 ctor 生效上限=100（旧 40 会误伤多文件 14 队）");
        props.setMaxCallsPerJob(8);
        assertEquals(8, new ExtractionOrchestrator(client, props).maxLlmCalls(), "配置透传到编排器实例");
    }

    /** 熔断语义保留：超配置上限仍抛 LLM_QUOTA，失败码与文案格式逐字不变（仅数字取配置值） */
    @Test
    void quotaStillAbortsWhenConfiguredCapExceeded() {
        stubFormA();
        LlmProperties props = new LlmProperties();
        props.setPrimary("glm");
        props.setCrosscheck("deepseek");
        props.setMaxCallsPerJob(3);
        ExtractionOrchestrator limited = new ExtractionOrchestrator(client, props);

        ExtractionAbortException ex = assertThrows(ExtractionAbortException.class,
                () -> limited.extract(pdfFormADoc()));

        assertEquals("LLM_QUOTA", ex.getCode(), "熔断失败码不变");
        assertTrue(ex.getMessage().contains("上限 3") && ex.getMessage().contains("导入中止"),
                "文案格式不变，仅数字取配置值：" + ex.getMessage());
        assertEquals(3, limited.getLastLlmCallCount(), "超限前只发生 3 次调用");
    }

    // ---------- ⑩ job8-F2：名册成员名 ref 粒度（组首行 → 真实行）确定性纠正 ----------

    /**
     * 复现 job8 现场的行证据：{@code source=row} + 真实整行 quote，但 ref 一律照抄模型看到的片段标注
     * （旧实现的组级 ref = 整组首行 1）⇒ F2 应在解析后把 ref 确定性改写为该 quote 所在行的真实行号。
     */
    private static String f2Member(String name, Object evidenceRef, String quote, int jersey,
                                   boolean captain, boolean libero) {
        return "{\"name\":{\"value\":\"" + name + "\",\"evidence\":[{\"source\":\"row\",\"ref\":"
                + (evidenceRef instanceof Number ? evidenceRef : "\"" + evidenceRef + "\"")
                + ",\"quote\":\"" + quote + "\",\"sheet\":\"名册\"}]}"
                + ",\"jerseyNumber\":{\"value\":" + jersey + "}"
                + ",\"libero\":{\"value\":" + libero + "}"
                + ",\"captain\":{\"value\":" + captain + "}}";
    }

    /** 段1（行 1-10）：六个甲队成员 + 乙队钱一，evidence ref 全部照抄组首行 1 */
    private String f2RosterSeg1HeadRef(int jerseyOfQian) {
        return "{\"teams\":["
                + "{\"name\":\"甲队\",\"members\":["
                + f2Member("张三", 1, "1 张三 主攻 队长", 1, true, false) + ","
                + f2Member("李四", 1, "2 李四 自由人", 2, false, true) + ","
                + f2Member("王五", 1, "3 王五 副攻", 3, false, false) + ","
                + f2Member("赵六", 1, "4 赵六 二传", 4, false, false) + ","
                + f2Member("孙七", 1, "5 孙七 接应", 5, false, false) + ","
                + f2Member("周八", 1, "6 周八 主攻", 6, false, false) + "]},"
                + "{\"name\":\"乙队\",\"members\":["
                + f2Member("钱一", 1, "7 钱一 主攻 队长", jerseyOfQian, true, false) + "]}]}";
    }

    /** 段2（行 11-15）：乙队其余五人，evidence ref 仍照抄「整组首行 1」（旧实现的真实缺陷形态） */
    private String f2RosterSeg2HeadRef() {
        return "{\"teams\":[{\"name\":\"乙队\",\"members\":["
                + f2Member("吴二", 1, "8 吴二 副攻", 8, false, false) + ","
                + f2Member("郑三", 1, "9 郑三 二传", 9, false, false) + ","
                + f2Member("冯四", 1, "10 冯四 接应", 10, false, false) + ","
                + f2Member("陈五", 1, "11 陈五 主攻", 11, false, false) + ","
                + f2Member("褚六", 1, "12 褚六 自由人", 12, false, true)
                + "]}]}";
    }

    /** F2 正面：109 人行号照抄组首 ⇒ 后置纠正为真实行号 ⇒ 成员名锚定命中、全部 high */
    @Test
    void f2GroupHeadRefCopiedByModelIsCorrectedToRealRowAndMemberNameStaysHigh() {
        glmRecon.add(reconVolleyball());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add(f2RosterSeg1HeadRef(7));
        glmRoster.add(f2RosterSeg2HeadRef());
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRoster.add(f2RosterSeg1HeadRef(7));
        dsRoster.add(f2RosterSeg2HeadRef());

        ExtractionResult result = orchestrator.extract(excelVolleyballDoc());
        Draft d = result.getDraft();

        assertEquals(6, d.getTeams().get(0).getMembers().size());
        assertEquals(6, d.getTeams().get(1).getMembers().size());
        assertEquals(List.of(3, 4, 5, 6, 7, 8), d.getTeams().get(0).getMembers().stream()
                        .map(m -> refOf(m.getName())).toList(),
                "成员名 evidence 的 ref 必须被确定性改写为各自真实行号");
        assertEquals(List.of(10, 11, 12, 13, 14, 15), d.getTeams().get(1).getMembers().stream()
                        .map(m -> refOf(m.getName())).toList(),
                "跨段的第二段同样按段内行集合定位（旧值恒为组首行 1）");
        assertTrue(d.getTeams().stream().flatMap(t -> t.getMembers().stream())
                        .allMatch(m -> "high".equals(conf(m.getName()))),
                "ref 纠正后锚定命中 ⇒ 成员名 high（job8 的 109 条 low 归零）");
        assertEquals(0, d.getStats().getLowConfidenceCount(), "stats.lowConfidenceCount 应随锚定命中归零");
        assertTrue(d.getCrossCheck().getDisagreements().isEmpty(), "双模型同值 ⇒ 无分歧");
        assertTrue(result.getFailures().isEmpty(), "锚定纠正不产生失败段：" + result.getFailures());

        // 提示词文本零变化（仍逐行打片段级 ref）；段2 的片段级 ref 由「组首行 1」收紧为「段内首行 11」
        assertTrue(promptLog.stream().anyMatch(p -> p.contains("[source=row,ref=1,sheet=名册] 1 张三 主攻 队长")),
                "段1 标注沿用片段 ref（不升 PROMPT_VERSION）");
        assertTrue(promptLog.stream().anyMatch(p -> p.contains("[source=row,ref=11,sheet=名册] 8 吴二 副攻")),
                "段2 标注取段内首行真实行号（F2 分片侧唯一的标注变化）");
    }

    /** F2 反面：本段 0 命中 / 多行歧义 ⇒ 保留模型原值，锚定 miss 如实报警（绝不乱改） */
    @Test
    void f2KeepsModelRefWhenQuoteIsAbsentOrAmbiguousAndStillReportsLow() {
        String ambiguousAndAbsent = "{\"teams\":["
                + "{\"name\":\"甲队\",\"members\":["
                // 「主攻 队长」同时出现在段1 的行 3 与行 10 ⇒ 多行歧义
                + f2Member("张三", 1, "主攻 队长", 1, true, false) + ","
                // 「2 李四 副攻」本段任何一行都没有（行 4 实为「2 李四 自由人」）⇒ 0 命中
                + f2Member("李四", 1, "2 李四 副攻", 2, false, true) + ","
                + f2Member("王五", 1, "3 王五 副攻", 3, false, false) + ","
                + f2Member("赵六", 1, "4 赵六 二传", 4, false, false) + ","
                + f2Member("孙七", 1, "5 孙七 接应", 5, false, false) + ","
                + f2Member("周八", 1, "6 周八 主攻", 6, false, false) + "]},"
                + "{\"name\":\"乙队\",\"members\":["
                + f2Member("钱一", 1, "7 钱一 主攻 队长", 7, true, false) + "]}]}";
        glmRecon.add(reconVolleyball());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add(ambiguousAndAbsent);
        glmRoster.add(f2RosterSeg2HeadRef());
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRoster.add(ambiguousAndAbsent);
        dsRoster.add(f2RosterSeg2HeadRef());

        ExtractionResult result = orchestrator.extract(excelVolleyballDoc());
        Draft d = result.getDraft();
        List<Draft.TeamMemberDraft> jia = d.getTeams().get(0).getMembers();

        assertEquals(1, refOf(jia.get(0).getName()), "多行歧义不得猜测，ref 保留模型原值");
        assertEquals("low", conf(jia.get(0).getName()), "歧义 ⇒ 锚定仍 miss，如实降 low");
        assertEquals(1, refOf(jia.get(1).getName()), "0 命中（quote 不在本段）不得改写");
        assertEquals("low", conf(jia.get(1).getName()), "0 命中 ⇒ 锚定仍 miss，如实降 low");
        assertEquals(5, refOf(jia.get(2).getName()), "同段内唯一命中的行仍照常纠正");
        assertEquals("high", conf(jia.get(2).getName()));
        assertEquals(2, d.getStats().getLowConfidenceCount(), "low 只来自两条确实不可定位的证据");
        assertTrue(d.getTeams().get(1).getMembers().stream()
                        .allMatch(m -> "high".equals(conf(m.getName()))),
                "段2 不受段1 歧义影响");
        assertTrue(result.getFailures().isEmpty(), "锚定 miss 只降置信，不算失败段：" + result.getFailures());
    }

    /** F2 分片侧：行文本与真实 ref 成对携带；片段级 ref = 段内首行；locateRowRef 三种口径 */
    @Test
    void f2RosterSegmentsCarryPerLineRealRefs() {
        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(excelVolleyballDoc());

        assertEquals(2, segs.size());
        assertEquals(1, segs.get(0).ref(), "首段片段 ref = 段内首行行号（与旧组首行取值一致）");
        assertEquals(11, segs.get(1).ref(), "F2：第二段片段 ref 由「整组首行 1」收紧为段内首行 11");
        assertEquals(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10), segs.get(0).lineRefs(), "逐行真实 ref 与行文本一一对应");
        assertEquals(List.of(11, 12, 13, 14, 15), segs.get(1).lineRefs());
        assertEquals(segs.get(1).lines().size(), segs.get(1).lineRefs().size(), "两个列表必须同步切片");

        ExtractionOrchestrator.RosterSeg first = segs.get(0);
        assertEquals(3, ExtractionOrchestrator.locateRowRef(first, "1 张三 主攻 队长", 1), "唯一命中 ⇒ 真实行号");
        assertEquals(3, ExtractionOrchestrator.locateRowRef(first, "张三", 1), "姓名子串在本段唯一同样可定位");
        assertNull(ExtractionOrchestrator.locateRowRef(first, "2 李四 副攻", 1), "0 命中 ⇒ null（保留原值）");
        assertNull(ExtractionOrchestrator.locateRowRef(first, "主攻 队长", 1), "多行歧义 ⇒ null（保留原值）");
        assertNull(ExtractionOrchestrator.locateRowRef(first, "   ", 1), "空 quote 不具备定位信息");
        assertNull(ExtractionOrchestrator.locateRowRef(first, "8 吴二 副攻", 1), "行在另一段 ⇒ 本段 0 命中，不外扩");

        ExtractionOrchestrator.RosterSeg legacy = new ExtractionOrchestrator.RosterSeg(
                "sheet:名册 第1-2行", "row", 7, "名册", List.of("1 张三 主攻 队长", "2 李四 自由人"));
        assertEquals(List.of(7, 7), legacy.lineRefs(), "旧 5 参兼容构造：逐行 ref 回落片段 ref");
        assertEquals(7, ExtractionOrchestrator.locateRowRef(legacy, "2 李四 自由人", 1),
                "回落 ref 后 quote 定位到的仍是片段 ref ⇒ 覆写为无操作，旧行为不变");
    }

    /** F2 边界：PDF page 源 evidence 不逐行改写（锚定单元=整页，与组级 ref 天然同粒度） */
    @Test
    void f2DoesNotRewritePageSourceEvidenceRefs() {
        orchestrator = new ExtractionOrchestrator(client, "glm", null, 40); // 关交叉，隔离锚定因素
        glmRecon.add(reconFormAOneDivision());
        glmRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        glmRoster.add("{\"divisions\":[]}");
        glmRoster.add("{\"divisions\":[{\"name\":\"男子单打\",\"players\":["
                + "{\"name\":" + wStr("张三", "page", 9, "1 张三") + ",\"seed\":" + W_NULL + "},"
                + "{\"name\":" + wStr("李四", "page", 1, "2 李四") + ",\"seed\":" + W_NULL + "}]}]}");

        ExtractionResult result = orchestrator.extract(multiFileDoc());
        Draft d = result.getDraft();
        List<Draft.PlayerDraft> players = d.getDivisions().get(0).getPlayers();

        assertEquals(9, refOf(players.get(0).getName()), "page 源 ref 不得被行纠正改写");
        assertEquals("low", conf(players.get(0).getName()), "错页码如实转为锚定 miss ⇒ low（不洗掉信号）");
        assertEquals(1, refOf(players.get(1).getName()));
        assertEquals("high", conf(players.get(1).getName()));
        assertEquals(1, players.get(0).getName().getEvidence().get(0).getFile(),
                "file 覆写与 ref 纠正相互独立（page 源仍只改 file）");
    }

    /** F2 覆盖面：DOCX 段落组（source=row、无 sheet、ref=段落序号）同样纠正 */
    @Test
    void f2CorrectsDocxParagraphEvidenceRefs() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("row", 1, "2026 羽毛球团体赛报名段落，规程采用单循环积分制，每场三局两胜。"));
        units.add(new ParsedDocument.Unit("row", 2, "甲队"));
        units.add(new ParsedDocument.Unit("row", 3, "张三 队长"));
        units.add(new ParsedDocument.Unit("row", 4, "李四"));
        units.add(new ParsedDocument.Unit("row", 5, "乙队"));
        units.add(new ParsedDocument.Unit("row", 6, "王五 队长"));
        units.add(new ParsedDocument.Unit("row", 7, "赵六"));
        ParsedDocument docx = new ParsedDocument(ParsedDocument.DocType.DOCX, 0, "示例-段落名册.docx",
                "sha256:fake-f2x", units);

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(docx);
        assertEquals(1, segs.size(), "DOCX 段落 7 行 ⇒ 单段（旧实现只带首单元 ref=1）");
        assertEquals(1, segs.get(0).ref(), "首段片段 ref = 段内首行（段落序号 1）");
        assertEquals(List.of(1, 2, 3, 4, 5, 6, 7), segs.get(0).lineRefs(), "逐段行携带真实段落序号");

        glmRecon.add("{\"sportType\":" + wNum(0, "row", 1, "羽毛球团体赛")
                + ",\"participantType\":" + wNum(1, "row", 2, "甲队")
                + ",\"tournament\":{\"name\":" + wStr("2026 羽毛球团体赛", "row", 1, "2026 羽毛球团体赛") + "}"
                + ",\"teams\":[{\"name\":" + wStr("甲队", "row", 2, "甲队") + "},"
                + "{\"name\":" + wStr("乙队", "row", 5, "乙队") + "}]}");
        String rule = "{\"status\":\"OK\",\"evidence\":[" + ev("row", 1, "单循环积分制") + "]"
                + ",\"tournamentType\":{\"value\":2},\"roundRobinRounds\":{\"value\":1}"
                + ",\"rule\":{\"bestOf\":3,\"gamesToWin\":2,\"pointsToWin\":21,\"decidingPointsToWin\":null"
                + ",\"enableDeuce\":true,\"capPoint\":30,\"forceFullGames\":false}"
                + ",\"roundRules\":[]}";
        glmRule.put("整个赛事", new LinkedList<>(List.of(rule)));
        dsRule.put("整个赛事", new LinkedList<>(List.of(rule)));
        // 羽毛球团体不抽号码/自由人；evidence ref 全部照抄旧实现的组首行 1
        String roster = "{\"teams\":["
                + "{\"name\":\"甲队\",\"members\":["
                + bMember("张三", "row", 1, "张三 队长", true) + ","
                + bMember("李四", "row", 1, "李四", false) + "]},"
                + "{\"name\":\"乙队\",\"members\":["
                + bMember("王五", "row", 1, "王五 队长", true) + ","
                + bMember("赵六", "row", 1, "赵六", false) + "]}]}";
        glmRoster.add(roster);
        dsRoster.add(roster);

        ExtractionResult result = orchestrator.extract(docx);
        Draft d = result.getDraft();

        assertEquals(List.of(3, 4), d.getTeams().get(0).getMembers().stream()
                .map(m -> refOf(m.getName())).toList(), "段落序号按 quote 唯一定位后确定性覆写");
        assertEquals(List.of(6, 7), d.getTeams().get(1).getMembers().stream()
                .map(m -> refOf(m.getName())).toList());
        assertEquals(0, d.getStats().getLowConfidenceCount(),
                "段落组同样受益于 F2：成员名锚定命中 ⇒ 无 low（未抽号码 ⇒ 无 badminton-jersey warning）");
        assertNull(d.getTeams().get(0).getMembers().get(0).getName().getEvidence().get(0).getFile(),
                "单文件 DOCX：file 仍不触碰（仅改 ref）");
    }

    private static Object refOf(Draft.Wrapped<?> w) {
        if (w == null || w.getEvidence() == null || w.getEvidence().isEmpty()) {
            return null;
        }
        return w.getEvidence().get(0).getRef();
    }

    // ---------- ⑪ 性能方案 b：名册分片并行（并发安全 + 并行结果 == 串行结果） ----------

    /** b 夹具用位置轮转（合成数据，严禁真实姓名） */
    private static final String[] B_POSITIONS = {"主攻", "副攻", "二传", "接应", "自由人"};

    /** b 夹具：三队三 sheet，每队 10 人（合成假名 选手NN） */
    private static String bPlayer(int teamIdx, int memberIdx) {
        return "选手" + String.format("%02d", teamIdx * 10 + memberIdx + 1);
    }

    /** b 夹具行文本：段内每行都不同，且整行 quote 在全局唯一 */
    private static String bLine(int teamIdx, int memberIdx) {
        return (memberIdx + 1) + " " + bPlayer(teamIdx, memberIdx) + " " + B_POSITIONS[memberIdx % 5];
    }

    /**
     * b 用例夹具（合成数据）：规程 sheet + 3 个名册 sheet（名册A/B/C），每个 12 行
     * ⇒ 每 sheet 切 2 段（行 1-10 / 行 11-12）共 <b>6 个名册片段</b>，主力+交叉共 12 次名册调用，
     * 足够让 4 线程池真实重叠；三队成员数一致（10 人）便于「不丢不重」的精确断言。
     */
    private static ParsedDocument excelSixSegmentRosterDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("sheet", "规程",
                "2026 城市排球联赛规程。采用五局三胜、每局 25 分。采用单循环积分制。"));
        String[] teams = {"甲队", "乙队", "丙队"};
        for (int si = 0; si < teams.length; si++) {
            String sheet = "名册" + "ABC".charAt(si);
            units.add(new ParsedDocument.Unit("sheet", sheet, teams[si] + "报名名单"));
            units.add(new ParsedDocument.Unit("row", 1, "序号 姓名 位置", sheet));
            units.add(new ParsedDocument.Unit("row", 2, teams[si], sheet));
            for (int j = 0; j < 10; j++) {
                units.add(new ParsedDocument.Unit("row", 3 + j, bLine(si, j), sheet));
            }
        }
        return new ParsedDocument(ParsedDocument.DocType.EXCEL, 0, "示例-六段名册.xlsx", "sha256:fake-b", units);
    }

    /** 勘探骨架（六段 EXCEL 夹具版）：单支匿名队——job18 并行确定性用例用 */
    private String anonReconSingleTeamSixSeg() {
        return "{\"sportType\":" + wNum(1, "sheet", "规程", "2026 城市排球联赛规程")
                + ",\"participantType\":" + wNum(1, "sheet", "名册A", "甲队报名名单")
                + ",\"tournament\":{\"name\":" + wStr("2026 城市排球联赛", "sheet", "规程", "2026 城市排球联赛规程") + "}"
                + ",\"teams\":[{\"name\":" + W_NULL + "}]}";
    }

    private String bReconThreeTeams() {
        return "{\"sportType\":" + wNum(1, "sheet", "规程", "2026 城市排球联赛规程")
                + ",\"participantType\":" + wNum(1, "sheet", "名册A", "甲队报名名单")
                + ",\"tournament\":{\"name\":" + wStr("2026 城市排球联赛", "sheet", "规程", "2026 城市排球联赛规程") + "}"
                + ",\"teams\":[{\"name\":" + wStr("甲队", "row", 2, "甲队") + "},"
                + "{\"name\":" + wStr("乙队", "row", 2, "乙队") + "},"
                + "{\"name\":" + wStr("丙队", "row", 2, "丙队") + "}]}";
    }

    /**
     * 名册片段响应表：key = 片段标注里的唯一指纹 {@code ref=<段内首行>,sheet=<表名>}
     * （真实客户端天然是「请求→该请求的响应」，队列型桩才会依赖调用次序）。
     *
     * <p>成员名 evidence 一律写成 {@code ref=1}（照抄旧实现的组首行）⇒ 同时压测 F2 纠正 + b 并行。
     * {@code diffMode} 控制交叉模型给不同的值（既有语义：{@code crossCheckRoster} 的 members 下标是
     * 【该片段响应内】的成员序，b 不改这个判定）：
     * 0 = 两侧完全一致（无分歧）；1 = 乙队第 2 段的首名不同 ⇒ 一条分歧；
     * 2 = 乙队<b>两段的首名</b>都不同 ⇒ 两次比对落到同一条路径 ⇒ 用来锁定「同 path 仅保留首次登记」
     * 的查重语义在并行下仍稳定（查重依赖全量已登记列表，只能在串行合并阶段做）。</p>
     */
    private Map<String, String> bRosterResponses(int diffMode) {
        Map<String, String> out = new LinkedHashMap<>();
        String[] teams = {"甲队", "乙队", "丙队"};
        for (int si = 0; si < teams.length; si++) {
            out.put("ref=1,sheet=" + bSheetOf(si), bRosterChunk(teams[si], si, 0, 8, diffMode));
            out.put("ref=11,sheet=" + bSheetOf(si), bRosterChunk(teams[si], si, 8, 10, diffMode));
        }
        return out;
    }

    /** 名册 sheet 名（与 {@link #excelSixSegmentRosterDoc} 一致） */
    private static String bSheetOf(int teamIdx) {
        return "名册" + "ABC".charAt(teamIdx);
    }

    /** 行证据成员（sheet 可配），evidence ref 故意照抄旧实现的组首行 1 */
    private static String bRowMember(String sheet, String name, Object ref, String quote, int jersey,
                                     boolean captain, boolean libero) {
        return "{\"name\":{\"value\":\"" + name + "\",\"evidence\":[{\"source\":\"row\",\"ref\":" + ref
                + ",\"quote\":\"" + quote + "\",\"sheet\":\"" + sheet + "\"}]}"
                + ",\"jerseyNumber\":{\"value\":" + jersey + "}"
                + ",\"libero\":{\"value\":" + libero + "}"
                + ",\"captain\":{\"value\":" + captain + "}}";
    }

    private String bRosterChunk(String team, int teamIdx, int from, int to, int diffMode) {
        StringBuilder sb = new StringBuilder();
        for (int j = from; j < to; j++) {
            String name = bPlayer(teamIdx, j);
            boolean crossDiffers = teamIdx == 1 && (diffMode == 1 && j == 9 || diffMode == 2 && j == from);
            if (crossDiffers) {
                name = name + "复核"; // 仅交叉模型给出的值不同 ⇒ 制造分歧
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(bRowMember(bSheetOf(teamIdx), name, 1, bLine(teamIdx, j), teamIdx * 10 + j + 1,
                    j == 0, j == 1));
        }
        return "{\"teams\":[{\"name\":\"" + team + "\",\"members\":[" + sb + "]}]}";
    }

    /**
     * 按「任务类型 + 片段指纹」路由的线程安全桩（b 并行用例专用）。
     *
     * <p>{@code inFlight}/{@code maxInFlight} 非空时，名册调用内部睡 20ms 并统计并发峰值，
     * 用来证明并行路径真的重叠（而不是退化成串行）。</p>
     */
    private LlmChatClient bKeyedClient(Map<String, String> glmRoster, Map<String, String> dsRoster,
                                       AtomicInteger inFlight, AtomicInteger maxInFlight) {
        return bKeyedClient(glmRoster, dsRoster, inFlight, maxInFlight, false);
    }

    /**
     * b 并行桩（可切匿名骨架）：{@code anonymousSkeleton=true} 时勘探返回「单支匿名队」
     * （job18 形状），用来验证匿名归并在并行下仍与串行逐字节一致。
     */
    private LlmChatClient bKeyedClient(Map<String, String> glmRoster, Map<String, String> dsRoster,
                                       AtomicInteger inFlight, AtomicInteger maxInFlight,
                                       boolean anonymousSkeleton) {
        LlmChatClient keyed = mock(LlmChatClient.class);
        Answer<String> answer = invocation -> {
            String provider = invocation.getArgument(0);
            List<ChatMessage> messages = invocation.getArgument(1);
            String joined = messages.stream().map(m -> m.getText() == null ? "" : m.getText())
                    .collect(Collectors.joining("\n"));
            if (joined.contains("任务类型：勘探")) {
                return anonymousSkeleton ? anonReconSingleTeamSixSeg() : bReconThreeTeams();
            }
            if (joined.contains("任务类型：规则映射")) {
                return ruleVolleyball();
            }
            if (joined.contains("任务类型：名册抽取")) {
                AtomicInteger current = inFlight;
                if (current != null) {
                    int now = current.incrementAndGet();
                    maxInFlight.accumulateAndGet(now, Math::max);
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException e) {
                        current.decrementAndGet();
                        Thread.currentThread().interrupt();
                        throw new AssertionError("名册桩调用被取消（并行熔断后 cancel(true) 的预期行为）", e);
                    }
                    current.decrementAndGet();
                }
                Map<String, String> byKey = "glm".equals(provider) ? glmRoster : dsRoster;
                for (Map.Entry<String, String> e : byKey.entrySet()) {
                    if (joined.contains(e.getKey())) {
                        return e.getValue();
                    }
                }
                throw new AssertionError("名册调用缺少可识别的片段指纹（标注 ref/sheet 均未命中）");
            }
            throw new AssertionError("无法识别的 LLM 调用任务（" + provider + "）");
        };
        when(keyed.completeJson(anyString(), anyList())).thenAnswer(answer);
        when(keyed.completeJson(anyString(), anyList(), any(LlmCallOptions.class))).thenAnswer(answer);
        return keyed;
    }

    /** 并行 == 串行：Draft JSON / failures / 调用数 / 分歧路径逐项相等，且并发峰值 > 1 */
    @Test
    void rosterParallelismProducesExactlyTheSameResultAsSerial() {
        ParsedDocument doc = excelSixSegmentRosterDoc();
        Map<String, String> glmRoster = bRosterResponses(0);
        Map<String, String> dsRoster = bRosterResponses(1);

        AtomicInteger serialInFlight = new AtomicInteger();
        AtomicInteger serialPeak = new AtomicInteger();
        ExtractionOrchestrator serial = new ExtractionOrchestrator(
                bKeyedClient(glmRoster, dsRoster, serialInFlight, serialPeak), "glm", "deepseek", 100, 1);
        ExtractionResult serialResult = serial.extract(doc);

        AtomicInteger parallelInFlight = new AtomicInteger();
        AtomicInteger parallelPeak = new AtomicInteger();
        ExtractionOrchestrator parallel = new ExtractionOrchestrator(
                bKeyedClient(glmRoster, dsRoster, parallelInFlight, parallelPeak), "glm", "deepseek", 100, 4);
        ExtractionResult parallelResult = parallel.extract(doc);

        assertEquals(1, serialPeak.get(), "并行度=1 ⇒ 不建池、名册调用不得重叠（既有桩测语义逐字不变）");
        assertTrue(parallelPeak.get() > 1, "并行度=4 ⇒ 名册调用须真实重叠，实测峰值=" + parallelPeak.get());

        assertEquals(serial.getLastLlmCallCount(), parallel.getLastLlmCallCount(),
                "调用总数与并行度无关（勘探 1 + 规则 2 + 名册 6 段 ×2 模型）");
        assertEquals(15, serial.getLastLlmCallCount());
        assertEquals(jsonOf(serialResult.getDraft()), jsonOf(parallelResult.getDraft()),
                "并行 Draft 必须与串行逐字节一致（成员顺序、confidence、stats、分歧全部同）");
        assertEquals(serialResult.getFailures(), parallelResult.getFailures(), "failures 顺序与内容不得受并发影响");

        // F2 + b 叠加：并行下 ref 纠正同样生效，成员名全部 high（唯一 low 来自登记的交叉分歧）
        Draft d = parallelResult.getDraft();
        assertEquals(3, d.getTeams().size());
        assertEquals(List.of(10, 10, 10), d.getTeams().stream().map(t -> t.getMembers().size()).toList(),
                "六段并行不得丢行/重行");
        List<String> allNames = d.getTeams().stream()
                .flatMap(t -> t.getMembers().stream()).map(m -> val(m.getName())).toList();
        assertEquals(30, allNames.size());
        assertEquals(30, allNames.stream().distinct().count(), "成员不得重复登记");
        List<Object> refs = d.getTeams().get(0).getMembers().stream()
                .map(m -> refOf(m.getName())).toList();
        assertEquals(List.of(3, 4, 5, 6, 7, 8, 9, 10, 11, 12), refs, "并行路径同样按 F2 纠正到真实行号");
        assertEquals(1, d.getStats().getLowConfidenceCount(), "并行+F2：仅那条分歧为 low");
        // 注：分歧下标是「该片段响应内的成员序」既有的语义（本例 名册B 第 2 段只有 2 人 ⇒ members[1]），
        // b 只改缓冲/合并方式，不改判定与路径算法；此处锁定的是「路径不受并发完成序影响」
        // 注：既有语义里分歧下标是【该片段响应内】的成员序（本段只有 2 人、改的是第 2 个 ⇒ members[1]），
        // b 只改缓冲/合并方式，不改判定与路径算法；此处锁定「分歧路径不受并发完成序影响」
        assertEquals(List.of("teams[1].members[1].name"), d.getCrossCheck().getDisagreements().stream()
                .map(Draft.Disagreement::getPath).toList(), "分歧路径必须稳定（按段序串行归并）");
    }

    /** 并发压测：同一夹具连续 5 轮并行，结果与串行完全一致（丢行/乱序/查重失效的放大器） */
    @Test
    void repeatedParallelRunsStayDeterministic() {
        ParsedDocument doc = excelSixSegmentRosterDoc();
        Map<String, String> glmRoster = bRosterResponses(0);
        Map<String, String> dsRoster = bRosterResponses(1);
        String expected = jsonOf(new ExtractionOrchestrator(bKeyedClient(glmRoster, dsRoster, null, null),
                "glm", "deepseek", 100, 1).extract(doc).getDraft());

        for (int round = 0; round < 5; round++) {
            ExtractionOrchestrator parallel = new ExtractionOrchestrator(
                    bKeyedClient(glmRoster, dsRoster, null, null), "glm", "deepseek", 100, 6);
            ExtractionResult result = parallel.extract(doc);
            assertEquals(expected, jsonOf(result.getDraft()), "第 " + (round + 1) + " 轮并行结果须与串行一致");
            assertEquals(30, result.getDraft().getTeams().stream()
                    .mapToInt(t -> t.getMembers().size()).sum(), "第 " + (round + 1) + " 轮成员总数");
        }
    }

    /** 配额闸门在并发下仍精确越界：CAS 占位 ⇒ 计数恰好等于上限、失败码与文案不变 */
    @Test
    void quotaGateIsExactUnderParallelism() {
        ParsedDocument doc = excelSixSegmentRosterDoc();
        ExtractionOrchestrator limited = new ExtractionOrchestrator(
                bKeyedClient(bRosterResponses(0), bRosterResponses(1), null, null),
                "glm", "deepseek", 5, 4);

        ExtractionAbortException ex = assertThrows(ExtractionAbortException.class, () -> limited.extract(doc));

        assertEquals("LLM_QUOTA", ex.getCode(), "并行改造不得改变熔断失败码");
        assertTrue(ex.getMessage().contains("上限 5") && ex.getMessage().contains("导入中止"),
                "文案格式不变：" + ex.getMessage());
        assertEquals(5, limited.getLastLlmCallCount(), "并发下计数既不越界也不少于上限");
    }

    /** 并发下单段坏 JSON（两次都坏）⇒ 交叉同批跳过、failures 与串行逐字一致 */
    @Test
    void parallelAndSerialDegradeIdenticallyWhenOneSegmentFailsToParse() {
        ParsedDocument doc = excelSixSegmentRosterDoc();
        Map<String, String> glmRoster = bRosterResponses(0);
        Map<String, String> dsRoster = bRosterResponses(1);
        // 名册C 的第 2 段两个模型都给坏 JSON（重试也命中同一指纹⇒仍坏）
        glmRoster.put("ref=11,sheet=名册C", "这不是JSON，只是随口一答");
        dsRoster.put("ref=11,sheet=名册C", "{\"teams\":[{\"name\":");

        ExtractionOrchestrator serial = new ExtractionOrchestrator(
                bKeyedClient(glmRoster, dsRoster, null, null), "glm", "deepseek", 100, 1);
        ExtractionResult serialResult = serial.extract(doc);
        ExtractionOrchestrator parallel = new ExtractionOrchestrator(
                bKeyedClient(glmRoster, dsRoster, null, null), "glm", "deepseek", 100, 4);
        ExtractionResult parallelResult = parallel.extract(doc);

        assertEquals(jsonOf(serialResult.getDraft()), jsonOf(parallelResult.getDraft()),
                "并行不得改变失败面的形状");
        assertEquals(serialResult.getFailures(), parallelResult.getFailures(), "failures 逐字同序");
        assertEquals(serial.getLastLlmCallCount(), parallel.getLastLlmCallCount(), "调用总数同（坏段不再发交叉）");
        assertTrue(parallelResult.getFailures().stream()
                        .anyMatch(f -> f.contains("解析失败段转人工补录") && f.contains("sheet:名册C 第11-12行")),
                "应记录解析失败段：" + parallelResult.getFailures());
        List<Draft.TeamMemberDraft> bing = parallelResult.getDraft().getTeams().get(2).getMembers();
        assertEquals(8, bing.size(), "坏段成员缺席（宁缺勿猜），第 1 段 8 人仍在");
        assertEquals(List.of(3, 4, 5, 6, 7, 8, 9, 10), bing.stream().map(m -> refOf(m.getName())).toList(),
                "坏段不影响其余段的 F2 纠正");
    }

    /**
     * 并发下「同 path 只保留首次登记」的查重仍稳定：乙队两段响应的首名都被交叉模型改成不同的值
     * ⇒ 两段比对落到同一条路径 teams[1].members[0].name ⇒ 6 轮并行结果与串行逐字相同
     * （查重要读全量已登记列表，正是靠「局部缓冲 + 按段序串行合并」保住）。
     */
    @Test
    void parallelMergeKeepsDisagreementDeduplicationStable() {
        ParsedDocument doc = excelSixSegmentRosterDoc();
        Map<String, String> glmRoster = bRosterResponses(0);
        Map<String, String> dsRoster = bRosterResponses(2);
        String expected = jsonOf(new ExtractionOrchestrator(bKeyedClient(glmRoster, dsRoster, null, null),
                "glm", "deepseek", 100, 1).extract(doc).getDraft());

        for (int round = 0; round < 6; round++) {
            ExtractionResult result = new ExtractionOrchestrator(
                    bKeyedClient(glmRoster, dsRoster, null, null), "glm", "deepseek", 100, 4).extract(doc);
            List<Draft.Disagreement> ds2 = result.getDraft().getCrossCheck().getDisagreements();
            assertEquals(List.of("teams[1].members[0].name"), ds2.stream()
                            .map(Draft.Disagreement::getPath).toList(),
                    "第 " + (round + 1) + " 轮：同 path 分歧只留首次登记（串行合并）");
            assertEquals("选手11", ds2.get(0).getGlm(), "首段（行 1-10）的分歧先登记 ⇒ 值取首段");
            assertEquals(expected, jsonOf(result.getDraft()), "第 " + (round + 1) + " 轮并行结果须与串行一致");
        }
    }

    /** 并行度解析：yml 优先、非法值回落串行、超过硬上限夹到 6；未配置=串行（默认行为零变化） */
    @Test
    void rosterParallelismResolvesFromPropertiesWithSerialDefault() {
        LlmProperties props = new LlmProperties();
        assertEquals(1, ExtractionOrchestrator.rosterParallelismOf(props), "默认串行（b 机制默认不开）");
        assertNull(props.getRosterParallelism(), "未配置时不得伪造值");

        props.setRosterParallelism(4);
        assertEquals(4, ExtractionOrchestrator.rosterParallelismOf(props));
        props.setRosterParallelism(99);
        assertEquals(ExtractionOrchestrator.MAX_ROSTER_PARALLELISM,
                ExtractionOrchestrator.rosterParallelismOf(props), "超过硬上限夹到 MAX_ROSTER_PARALLELISM");
        props.setRosterParallelism(0);
        assertEquals(1, ExtractionOrchestrator.rosterParallelismOf(props), "非法值回落串行");
        assertEquals(1, ExtractionOrchestrator.rosterParallelismOf(null));
    }

    /** Draft 全量 JSON 指纹（并行/串行等价性比对口径） */
    private static String jsonOf(Draft draft) {
        try {
            return SegmentJson.MAPPER.writeValueAsString(draft);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Draft 序列化失败", e);
        }
    }

    // ---------- ⑫ job8-F3：续段携带表头上下文（尾部球员可归队） ----------

    /**
     * F3 夹具（合成数据）：单个名册 sheet 共 13 行 —— 前 3 行标题/队标签/表头 + 甲队 7 人 + 乙队 3 人。
     * 切 2 段：第 1 段行 1-10（含表头，无上下文）；第 2 段行 11-13（尾段，需携带前 3 行上下文才能归队）。
     */
    private static ParsedDocument excelThirteenRowRosterDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("sheet", "规程",
                "2026 排球联赛。采用五局三胜、每局 25 分、决胜局 15 分。采用单循环积分制。"));
        units.add(new ParsedDocument.Unit("sheet", "名册", "甲队、乙队报名名单"));
        units.add(new ParsedDocument.Unit("row", 1, "2026 排球联赛报名名册", "名册"));
        units.add(new ParsedDocument.Unit("row", 2, "甲队 乙队", "名册"));
        units.add(new ParsedDocument.Unit("row", 3, "号码 姓名 位置", "名册"));
        String[] jia = {"张三", "李四", "王五", "赵六", "孙七", "周八", "钱一"};
        for (int i = 0; i < jia.length; i++) {
            units.add(new ParsedDocument.Unit("row", 4 + i, (i + 1) + " " + jia[i] + " 主攻", "名册"));
        }
        String[] yi = {"吴二", "郑三", "冯四"};
        for (int i = 0; i < yi.length; i++) {
            units.add(new ParsedDocument.Unit("row", 11 + i, (i + 8) + " " + yi[i] + " 副攻", "名册"));
        }
        return new ParsedDocument(ParsedDocument.DocType.EXCEL, 0, "示例-F3尾段名册.xlsx",
                "sha256:fake-f3", units);
    }

    /** F3 成员桩：evidence ref 故意照抄组首行 1（旧缺陷形态），quote 为整行原文 */
    private static String f3Member(String name, int jersey, String quote) {
        return "{\"name\":{\"value\":\"" + name + "\",\"evidence\":[{\"source\":\"row\",\"ref\":1,"
                + "\"quote\":\"" + quote + "\",\"sheet\":\"名册\"}]}"
                + ",\"jerseyNumber\":{\"value\":" + jersey + "}"
                + ",\"libero\":{\"value\":false},\"captain\":{\"value\":false}}";
    }

    /** F3 尾段可归属的编排级桩：无上下文的段返回甲队；带 context=header 的续段返回乙队尾段 */
    private void stubF3TailAttribution(String head, String tail) {
        Answer<String> answer = invocation -> {
            String provider = invocation.getArgument(0);
            List<ChatMessage> messages = invocation.getArgument(1);
            String joined = messages.stream().map(m -> m.getText() == null ? "" : m.getText())
                    .collect(Collectors.joining("\n"));
            if (joined.contains("任务类型：名册抽取")) {
                promptLog.add(joined);
                return joined.contains(",context=header]") ? tail : head;
            }
            return route(provider, messages);
        };
        doAnswer(answer).when(client).completeJson(anyString(), anyList());
        doAnswer(answer).when(client).completeJson(anyString(), anyList(), any(LlmCallOptions.class));
    }

    private String reconF3TailTwoTeams() {
        return "{\"sportType\":" + wNum(1, "sheet", "规程", "2026 排球联赛")
                + ",\"participantType\":" + wNum(1, "row", 2, "甲队 乙队")
                + ",\"tournament\":{\"name\":" + wStr("2026 排球联赛", "sheet", "规程", "2026 排球联赛") + "}"
                + ",\"teams\":[{\"name\":" + wStr("甲队", "row", 2, "甲队 乙队") + "},"
                + "{\"name\":" + wStr("乙队", "row", 2, "甲队 乙队") + "}]}";
    }

    /** a+b：13 行组切 2 段；第 2 段带前 3 行上下文与真实 ref，数据行仍 ≤10；第 1 段提示词逐字不变 */
    @Test
    void f3ContinuationSegmentCarriesHeaderContextWithRealRefsAndKeepsDataBudget() {
        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(excelThirteenRowRosterDoc());
        assertEquals(2, segs.size(), "13 行名册组 ⇒ 2 段（10 + 3）");

        ExtractionOrchestrator.RosterSeg first = segs.get(0);
        assertEquals(10, first.lines().size(), "第 1 段数据行预算不变");
        assertEquals(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10), first.lineRefs());
        assertTrue(first.contextLines().isEmpty(), "第 1 段本就含表头 ⇒ 不重复携带上下文");
        assertFalse(first.promptText().contains("context=header"), "第 1 段无上下文标注");
        ExtractionOrchestrator.RosterSeg legacyFirst = new ExtractionOrchestrator.RosterSeg(
                "sheet:名册 第1-10行", "row", 1, "名册", first.lines());
        assertEquals(legacyFirst.promptText(), first.promptText(), "第 1 段提示词与 F3 前逐字一致");

        ExtractionOrchestrator.RosterSeg second = segs.get(1);
        assertEquals(3, second.lines().size(), "上下文是额外携带，不占 ≤10 数据行预算");
        assertEquals(List.of(11, 12, 13), second.lineRefs(), "数据行真实 ref 不受上下文影响");
        assertEquals(List.of("2026 排球联赛报名名册", "甲队 乙队", "号码 姓名 位置"),
                second.contextLines(), "续段前置该组前 3 行标题/队标签/表头");
        assertEquals(List.of(1, 2, 3), second.contextRefs(), "上下文行携带各自真实 ref");
        String prompt = second.promptText();
        assertTrue(prompt.contains("[source=row,ref=2,context=header] 甲队 乙队"),
                "上下文行以 context=header 明确标注并保留真实 ref：" + prompt);
        assertTrue(prompt.contains("[source=row,ref=11,sheet=名册] 8 吴二 副攻"),
                "数据行标注与 F2 语义一致");
        assertTrue(prompt.indexOf("context=header") < prompt.indexOf("[source=row,ref=11,sheet=名册]"),
                "上下文渲染在数据行之前");
    }

    /** c：上下文+数据混合集合里 quote 定位仍唯一命中数据行；跨集合冲突按 F2 歧义规则保留原值 */
    @Test
    void f3LocateRowRefSearchesContextAndDataAndKeepsAmbiguityRule() {
        ExtractionOrchestrator.RosterSeg second =
                orchestrator.rosterSegments(excelThirteenRowRosterDoc()).get(1);
        assertEquals(12, ExtractionOrchestrator.locateRowRef(second, "9 郑三 副攻", 1),
                "数据行唯一命中 ⇒ 纠正为真实行号");
        assertEquals(2, ExtractionOrchestrator.locateRowRef(second, "甲队 乙队", 1),
                "上下文行唯一命中 ⇒ 返回上下文的真实 ref（标题/标签不会被当球员）");
        assertNull(ExtractionOrchestrator.locateRowRef(second, "不存在的球员", 1), "0 命中 ⇒ 保留原值");

        ExtractionOrchestrator.RosterSeg mixed = new ExtractionOrchestrator.RosterSeg(
                "sheet:名册 第11-13行", "row", 11, "名册",
                List.of("11 吴二 主攻 队长", "12 郑三 二传", "13 冯四 接应"),
                null, null, List.of(11, 12, 13),
                List.of("序号 姓名 位置", "乙队", "1 张三 主攻 队长"), List.of(1, 2, 3));
        assertNull(ExtractionOrchestrator.locateRowRef(mixed, "主攻 队长", 1),
                "上下文与数据行同时命中且 ref 不同 ⇒ 歧义不猜，保留原值");
        assertEquals(11, ExtractionOrchestrator.locateRowRef(mixed, "11 吴二 主攻 队长", 1));
    }

    /** d：PDF 页 / DOCX 表格区（source=page/sheet）不加上下文；DOCX 段落组（row）第 2+ 段加 */
    @Test
    void f3PdfAndDocxTableRegionsKeepNoHeaderContext() {
        assertTrue(orchestrator.rosterSegments(pdfFormADoc()).stream()
                .allMatch(s -> s.contextLines().isEmpty()), "单文件 PDF 页不得出现上下文（回归红线）");

        StringBuilder table = new StringBuilder();
        for (int i = 1; i <= 13; i++) {
            if (i > 1) {
                table.append('\n');
            }
            table.append(i).append(" 表格行").append(i);
        }
        List<ParsedDocument.Unit> docxUnits = new ArrayList<>();
        docxUnits.add(new ParsedDocument.Unit("sheet", "表格区", table.toString()));
        ParsedDocument docx = new ParsedDocument(ParsedDocument.DocType.DOCX, 0, "示例-F3表格.docx",
                "sha256:fake-f3t", docxUnits);
        List<ExtractionOrchestrator.RosterSeg> tableSegs = orchestrator.rosterSegments(docx);
        assertEquals(2, tableSegs.size(), "表格区 13 行 ⇒ 2 段");
        assertTrue(tableSegs.stream().allMatch(s -> "sheet".equals(s.source())
                && s.contextLines().isEmpty()), "DOCX 表格区行为不变（不加上下文）");

        List<ParsedDocument.Unit> paraUnits = new ArrayList<>();
        for (int i = 1; i <= 13; i++) {
            paraUnits.add(new ParsedDocument.Unit("row", i, "段落" + i));
        }
        ParsedDocument docxPara = new ParsedDocument(ParsedDocument.DocType.DOCX, 0, "示例-F3段落.docx",
                "sha256:fake-f3p", paraUnits);
        List<ExtractionOrchestrator.RosterSeg> paraSegs = orchestrator.rosterSegments(docxPara);
        assertEquals(2, paraSegs.size());
        assertTrue(paraSegs.get(0).contextLines().isEmpty(), "段落组第 1 段不重复携带");
        assertEquals(3, paraSegs.get(1).contextLines().size(), "DOCX 段落组（source=row）续段同样加前 3 段");
        assertEquals(List.of(1, 2, 3), paraSegs.get(1).contextRefs());
    }

    /** f：带标签上下文的续段可把尾段球员归队（编排级；无上下文的段只归队头部） */
    @Test
    void f3TailSegmentWithHeaderContextCanBeAttributedToTeam() {
        String head = "{\"teams\":[{\"name\":\"甲队\",\"members\":["
                + f3Member("张三", 1, "1 张三 主攻") + ","
                + f3Member("李四", 2, "2 李四 主攻") + ","
                + f3Member("王五", 3, "3 王五 主攻") + ","
                + f3Member("赵六", 4, "4 赵六 主攻") + ","
                + f3Member("孙七", 5, "5 孙七 主攻") + ","
                + f3Member("周八", 6, "6 周八 主攻") + ","
                + f3Member("钱一", 7, "7 钱一 主攻")
                + "]}]}";
        String tail = "{\"teams\":[{\"name\":\"乙队\",\"members\":["
                + f3Member("吴二", 8, "8 吴二 副攻") + ","
                + f3Member("郑三", 9, "9 郑三 副攻") + ","
                + f3Member("冯四", 10, "10 冯四 副攻")
                + "]}]}";
        glmRecon.add(reconF3TailTwoTeams());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        stubF3TailAttribution(head, tail);

        ExtractionResult result = orchestrator.extract(excelThirteenRowRosterDoc());
        Draft d = result.getDraft();

        assertEquals(2, d.getTeams().size());
        assertEquals(List.of(7, 3), d.getTeams().stream().map(t -> t.getMembers().size()).toList(),
                "第 1 段归队甲队 7 人；带上下文的续段把乙队尾段 3 人归队（F3 前这 3 人必丢）");
        assertEquals(List.of("吴二", "郑三", "冯四"), d.getTeams().get(1).getMembers().stream()
                .map(m -> val(m.getName())).toList());
        assertEquals(List.of(11, 12, 13), d.getTeams().get(1).getMembers().stream()
                .map(m -> refOf(m.getName())).toList(), "尾段 evidence ref 按上下文+数据集合纠正到真实行号");
        assertTrue(d.getTeams().get(1).getMembers().stream()
                .allMatch(m -> "high".equals(conf(m.getName()))), "归队后的尾段成员锚定命中");
        assertEquals(0, d.getStats().getLowConfidenceCount());
        assertTrue(result.getFailures().isEmpty(), "不得出现归属失败：" + result.getFailures());
        assertTrue(promptLog.stream().anyMatch(p -> p.contains("context=header] 甲队 乙队")
                        && p.contains("[source=row,ref=11,sheet=名册] 8 吴二 副攻")),
                "续段提示词同时包含队标签上下文与数据行");
        assertTrue(promptLog.stream().anyMatch(p -> p.contains("任务类型：名册抽取")
                        && !p.contains("context=header]")),
                "第 1 段提示词无上下文标注");
    }

    // ---------- ④ C 板 job14：勘探分片 / 骨架保序合并 / 规则映射并行 / 欠抽取可观测 ----------

    /** 分片勘探的桩：片内行集 + 重叠行数 + 该片骨架 JSON */
    private static ExtractionOrchestrator.ReconPart reconPart(List<String> chunkLines, int overlapLines,
                                                              String reconJson) {
        StringBuilder sb = new StringBuilder();
        for (String line : chunkLines) {
            sb.append(line).append('\n');
        }
        SegmentJson.ReconResponse parsed = SegmentJson.parse(reconJson, SegmentJson.ReconResponse.class,
                SegmentJson::validateReconChunk);
        return new ExtractionOrchestrator.ReconPart(
                new ExtractionOrchestrator.ReconChunk(sb.toString(), overlapLines, chunkLines), parsed);
    }

    private static List<String> divisionNames(List<Draft.DivisionDraft> divisions) {
        return divisions == null ? List.of() : divisions.stream().map(d -> val(d.getName())).toList();
    }

    /** 单片路径：≤8000 字符文档必须仍是一片，且片文本与 v2 docSummary 逐字节一致 */
    @Test
    void chunkSummaryStaysSingleAndByteIdenticalWithinBudget() {
        String summary = orchestrator.docSummary(pdfFormADoc());
        assertTrue(summary.length() <= ExtractionOrchestrator.RECON_SUMMARY_MAX_CHARS,
                "夹具文档须在预算内：" + summary.length());

        List<ExtractionOrchestrator.ReconChunk> chunks = ExtractionOrchestrator.chunkSummary(summary);

        assertEquals(1, chunks.size(), "≤8000 字符的文档必须仍走单片路径（不起多次勘探）");
        assertEquals(summary, chunks.get(0).text(), "单片文本须与 v2 docSummary 逐字节一致（不截断、不重排）");
        assertEquals(0, chunks.get(0).overlapLines(), "单片无重叠语义");
        assertFalse(chunks.get(0).text().contains("摘要截断"), "单片路径不得带截断标记");
    }

    /** 多片路径：每片 ≤8000、除首片至少重叠 1 行且重叠 ≤500 字符、全行按序无缺口覆盖 */
    @Test
    void chunkSummaryOverBudgetCoversEveryLineInOrderWithBoundedOverlap() {
        List<String> lines = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 120; i++) {
            String line = String.format("[source=page,ref=%d] 组别行-%03d %s", (i % 8) + 1, i, "x".repeat(120));
            lines.add(line);
            sb.append(line).append('\n');
        }
        String summary = sb.toString();
        assertTrue(summary.length() > ExtractionOrchestrator.RECON_SUMMARY_MAX_CHARS,
                "夹具须超预算：" + summary.length());

        List<ExtractionOrchestrator.ReconChunk> chunks = ExtractionOrchestrator.chunkSummary(summary);

        assertTrue(chunks.size() >= 3, "1.5 万字符摘要应切成 ≥3 片，实际=" + chunks.size());
        int next = 0;
        for (int c = 0; c < chunks.size(); c++) {
            ExtractionOrchestrator.ReconChunk chunk = chunks.get(c);
            assertTrue(chunk.text().length() <= ExtractionOrchestrator.RECON_SUMMARY_MAX_CHARS,
                    "第" + (c + 1) + "片超预算：" + chunk.text().length());
            int overlap = chunk.overlapLines();
            if (c == 0) {
                assertEquals(0, overlap, "首片不带重叠");
            } else {
                assertTrue(overlap >= 1, "除首片外每片至少重叠 1 行（防组别标题被切在边界）");
                int overlapChars = 0;
                for (int k = 0; k < overlap; k++) {
                    overlapChars += chunk.lines().get(k).length() + 1;
                    assertEquals(lines.get(next - overlap + k), chunk.lines().get(k),
                            "第" + (c + 1) + "片重叠区必须是上一片尾部原行（逐字）");
                }
                assertTrue(overlapChars <= ExtractionOrchestrator.RECON_CHUNK_OVERLAP_CHARS,
                        "重叠区不得超过 " + ExtractionOrchestrator.RECON_CHUNK_OVERLAP_CHARS + " 字符，实际=" + overlapChars);
            }
            int fresh = chunk.lines().size() - overlap;
            assertTrue(fresh > 0, "每片必须至少新包含 1 行（否则死循环）");
            for (int k = 0; k < fresh; k++) {
                assertEquals(lines.get(next + k), chunk.lines().get(overlap + k),
                        "第" + (c + 1) + "片新增区必须按文档顺序衔接（不得乱序/丢行）");
            }
            assertTrue(chunk.text().contains(chunk.lines().get(0)), "片文本含首行");
            assertTrue(chunk.text().endsWith("\n"), "片文本按行结束，拼接无损");
            next += fresh;
        }
        assertEquals(lines.size(), next, "所有行均被覆盖（分片之间不得有缺口）");
    }

    /** 保序合并：组别按片序拼接、重叠区同名静默去重、元信息逐字段取各片首个非 null */
    @Test
    void mergeReconKeepsDocumentOrderAndDedupsOnlyInsideOverlap() {
        List<String> aLines = List.of("[source=page,ref=1] 第一组别：男子单打",
                "[source=page,ref=1] 1 张三");
        // 片 A：只有名单区（元信息未见）
        String aRecon = "{\"divisions\":[{\"name\":" + wStr("男子单打", "page", 1, "第一组别：男子单打")
                + ",\"playerCount\":" + wNum(1, "page", 1, "第一组别：男子单打") + "}]}";
        List<String> bLines = List.of("[source=page,ref=2] 第一组别：男子单打",
                "[source=page,ref=2] 2 李四",
                "[source=page,ref=3] 第二组别：男子双打");
        // 片 B：重叠区重复了男子单打（首行为上一片尾部），并新给出男子双打 + 元信息
        String bRecon = "{\"sportType\":" + wNum(0, "page", 2, "羽毛球")
                + ",\"participantType\":" + wNum(0, "page", 2, "个人赛")
                + ",\"divisions\":["
                + "{\"name\":" + wStr("男子单打", "page", 2, "第一组别：男子单打") + "},"
                + "{\"name\":" + wStr("男子双打", "page", 3, "第二组别：男子双打")
                + ",\"playerCount\":" + wNum(2, "page", 3, "第二组别：男子双打") + "}]}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(aLines, 0, aRecon), reconPart(bLines, 1, bRecon)), failures);

        assertEquals(List.of("男子单打", "男子双打"), divisionNames(merged.divisions),
                "骨架必须按文档（片）顺序拼接，重叠区同名只去重不后移");
        assertTrue(failures.isEmpty(), "重叠区同名去重不得产生告警：" + failures);
        assertEquals(Integer.valueOf(0), merged.sportType.getValue(), "元信息取各片首个非 null（此处出自片 B）");
        assertEquals(Integer.valueOf(0), merged.participantType.getValue());
        assertNull(merged.tournament, "两片均未给 tournament ⇒ 不凭空创建");
        assertNull(merged.divisions.get(1).getDrawMode(), "形态 A 组别 drawMode 仍未填（设计行为）");
    }

    /** 非重叠区同名（消歧后全名相同）：全局合并 + warning 留痕（防误并，不做模糊归一） */
    @Test
    void mergeReconMergesSameNameOutsideOverlapWithWarning() {
        List<String> aLines = List.of("[source=page,ref=1] 第一组别：男子单打");
        String aRecon = "{\"divisions\":[{\"name\":" + wStr("男子单打", "page", 1, "第一组别：男子单打") + "}]}";
        List<String> bLines = List.of("[source=page,ref=2] 附：场地安排说明",
                "[source=page,ref=3] 第一组别：男子单打（补录）");
        String bRecon = "{\"divisions\":[{\"name\":" + wStr("男子单打", "page", 3, "第一组别：男子单打") + "}]}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(aLines, 0, aRecon), reconPart(bLines, 1, bRecon)), failures);

        assertEquals(1, merged.divisions.size(), "消歧后同名全局合并（不再仅重叠窗口）");
        assertEquals(List.of("男子单打"), divisionNames(merged.divisions));
        assertEquals(1, failures.size(), "应只记一条同名合并告警：" + failures);
        assertTrue(failures.get(0).contains("非重叠区") && failures.get(0).contains("合并"),
                "告警口径：" + failures.get(0));
    }

    /** Ring2：跨组别消歧名不同 ⇒ 天然保留两个队伍（不做模糊归一） */
    @Test
    void mergeReconKeepsCrossGroupDisambiguatedTeamsApart() {
        String aRecon = "{\"participantType\":" + wNum(1, "page", 1, "甲队")
                + ",\"teams\":[{\"name\":" + wStr("甲队（高中男子组）", "page", 1, "甲队（高中男子组）") + "}]}";
        String bRecon = "{\"teams\":[{\"name\":" + wStr("甲队（乙组男子）", "page", 2, "甲队（乙组男子）") + "}]}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 甲队（高中男子组）"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=2] 甲队（乙组男子）"), 0, bRecon)), failures);

        assertEquals(List.of("甲队（高中男子组）", "甲队（乙组男子）"),
                merged.teams.stream().map(t -> val(t.getName())).toList(), "跨组别消歧名不同⇒天然保留");
        assertTrue(failures.isEmpty(), "不应告警：" + failures);
    }

    /** Batch B W1：重叠窗口命中同名时字段级补齐（不得整条丢弃后片非 null 字段） */
    @Test
    void overlapDuplicateFillsMissingFieldsInsteadOfDroppingLaterChunk() {
        String aRecon = "{\"divisions\":[{\"name\":" + wStr("男子单打", "page", 1, "第一组别：男子单打") + "}]}";
        String bRecon = "{\"divisions\":[{\"name\":" + wStr("男子单打", "page", 1, "第一组别：男子单打")
                + ",\"playerCount\":" + wNum(1, "page", 1, "第一组别：男子单打") + "}]}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 第一组别：男子单打"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=1] 第一组别：男子单打"), 1, bRecon)), failures);

        assertEquals(1, merged.divisions.size());
        assertEquals(Integer.valueOf(1), val(merged.divisions.get(0).getPlayerCount()),
                "重叠重复须合并后片非 null 字段，而不是整条丢弃");
        assertTrue(failures.isEmpty(), "无差异不得告警：" + failures);
    }

    /** Batch B W1：重叠区同名字段冲突 ⇒ 保留先出现值并记 failure */
    @Test
    void overlapDuplicateConflictingFieldRecordsFailureAndKeepsFirst() {
        String aRecon = "{\"divisions\":[{\"name\":" + wStr("男子单打", "page", 1, "第一组别：男子单打")
                + ",\"playerCount\":" + wNum(1, "page", 1, "第一组别：男子单打") + "}]}";
        String bRecon = "{\"divisions\":[{\"name\":" + wStr("男子单打", "page", 1, "第一组别：男子单打")
                + ",\"playerCount\":" + wNum(2, "page", 1, "第一组别：男子单打") + "}]}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 第一组别：男子单打"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=1] 第一组别：男子单打"), 1, bRecon)), failures);

        assertEquals(1, merged.divisions.size());
        assertEquals(Integer.valueOf(1), val(merged.divisions.get(0).getPlayerCount()), "冲突时保留先出现值");
        assertEquals(1, failures.size(), failures.toString());
        assertTrue(failures.get(0).contains("不一致"), "字段差异须留痕：" + failures.get(0));
    }

    /** Batch B W1：队伍 seed 同样字段级补齐 */
    @Test
    void overlapDuplicateTeamFillsSeed() {
        String aRecon = "{\"teams\":[{\"name\":" + wStr("甲队", "page", 1, "甲队") + "}]}";
        String bRecon = "{\"teams\":[{\"name\":" + wStr("甲队", "page", 1, "甲队")
                + ",\"seed\":" + wNum(3, "page", 1, "甲队") + "}]}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 甲队"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=1] 甲队"), 1, bRecon)), failures);

        assertEquals(1, merged.teams.size());
        assertEquals(Integer.valueOf(3), val(merged.teams.get(0).getSeed()));
        assertTrue(failures.isEmpty(), failures.toString());
    }

    /** Batch B W10：多片各自给 groups（片内下标）⇒ 清空 groups + failure（请人工重排） */
    @Test
    void mergeReconClearsGroupsWhenMultipleChunksProvideGroups() {
        String aRecon = "{\"teams\":[{\"name\":" + wStr("甲队", "page", 1, "甲队") + "}],"
                + "\"groups\":{\"value\":[[0]]}}";
        String bRecon = "{\"teams\":[{\"name\":" + wStr("乙队", "page", 2, "乙队") + "}],"
                + "\"groups\":{\"value\":[[0]]}}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 甲队"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=2] 乙队"), 0, bRecon)), failures);

        assertEquals(2, merged.teams.size());
        assertNull(merged.groups, "多片 groups 下标无法全局对齐 ⇒ 必须清空而非只取首片");
        assertTrue(failures.stream().anyMatch(f -> f.contains("groups") && f.contains("人工重排")),
                "须落 extractionFailures 供复核页提示：" + failures);
    }

    // ---------- 对抗审查 round4 回归用例（B1/W1/W2/W3/W6/W7/W8/W9） ----------

    /** 审查 B1：仅非前缀片给 groups ⇒ 片内下标无法全局对齐，必须清空 + failure（不得静默错排） */
    @Test
    void groupsOnlyInNonFirstChunkIsClearedAndFails() {
        String aRecon = "{\"teams\":[{\"name\":" + wStr("甲队", "page", 1, "甲队") + "}]}";
        String bRecon = "{\"teams\":[{\"name\":" + wStr("乙队", "page", 2, "乙队") + "}],"
                + "\"groups\":{\"value\":[[0]]}}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 甲队"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=2] 乙队"), 0, bRecon)), failures);

        assertEquals(2, merged.teams.size());
        assertNull(merged.groups, "非首片 groups 下标指向片内队伍，取之即静默错排 ⇒ 必须清空");
        assertTrue(failures.stream().anyMatch(f -> f.contains("groups") && f.contains("人工重排")),
                "须落 failure 供复核页提示：" + failures);
    }

    /** 审查 B1 边界：首片给 groups + 后片只添队伍 ⇒ 下标为全局前缀，保留（防过度清空） */
    @Test
    void groupsFromFirstChunkKeptWhenLaterChunksOnlyAddTeams() {
        String aRecon = "{\"teams\":[{\"name\":" + wStr("甲队", "page", 1, "甲队") + "}],"
                + "\"groups\":{\"value\":[[0]]}}";
        String bRecon = "{\"teams\":[{\"name\":" + wStr("乙队", "page", 2, "乙队") + "}]}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 甲队"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=2] 乙队"), 0, bRecon)), failures);

        assertNotNull(merged.groups, "首片 groups 下标是全局 teams 前缀 ⇒ 应保留");
        assertTrue(failures.stream().noneMatch(f -> f.contains("人工重排")), "不得过度清空：" + failures);
    }

    /** 审查 W1：多片空 groups（value=[]）不算「给出」⇒ 不误清空、不落噪声 failure */
    @Test
    void emptyGroupsListsAreNotCountedAsGiven() {
        String aRecon = "{\"teams\":[{\"name\":" + wStr("甲队", "page", 1, "甲队") + "}],"
                + "\"groups\":{\"value\":[]}}";
        String bRecon = "{\"teams\":[{\"name\":" + wStr("乙队", "page", 2, "乙队") + "}],"
                + "\"groups\":{\"value\":[]}}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 甲队"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=2] 乙队"), 0, bRecon)), failures);

        assertNull(merged.groups, "空 groups 无信息量，不应进入骨架");
        assertTrue(failures.stream().noneMatch(f -> f.contains("人工重排")), "空值不得触发噪声 failure：" + failures);
    }

    /** 审查 W2：normalize 相等的 name raw 变体（空白/全半角）合并不得报「字段 name 不一致」假冲突 */
    @Test
    void nameRawVariantMergesWithoutConflictFailure() {
        String aRecon = "{\"teams\":[{\"name\":" + wStr("甲 队", "page", 1, "甲 队") + "}]}";
        String bRecon = "{\"teams\":[{\"name\":" + wStr("甲队", "page", 1, "甲队") + "}]}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 甲 队"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=1] 甲队"), 1, bRecon)), failures);

        assertEquals(1, merged.teams.size(), "normalize 相等 ⇒ 合并");
        assertTrue(failures.stream().noneMatch(f -> f.contains("不一致")),
                "键相等已蕴含归一后同名，raw 差异不构成冲突：" + failures);
    }

    /** 审查 W7：participantType 冲突 failure 文案确定性（排序拼接），落盘字符串不得随哈希抖动 */
    @Test
    void participantTypeConflictMessageIsDeterministic() {
        String aRecon = "{\"participantType\":" + wNum(1, "page", 1, "团体赛") + "}";
        String bRecon = "{\"participantType\":" + wNum(0, "page", 2, "个人赛") + "}";
        List<String> failures = new ArrayList<>();

        ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 团体赛"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=2] 个人赛"), 0, bRecon)), failures);

        assertEquals(ExtractionOrchestrator.PARTICIPANT_TYPE_CONFLICT_PREFIX
                        + " [0, 1]，已按首个非 null 生效，participantType 置信降 low，请人工确认参赛类型",
                failures.get(0), "无论输入顺序，文案须排序确定");
    }

    /** 审查 W6：recon 契约=骨架；模型越权输出的 members/players/excluded 须裁剪，不得混入骨架 */
    @Test
    void reconNonSkeletonFieldsAreStrippedBeforeMerge() {
        String aRecon = "{\"teams\":[{\"name\":" + wStr("甲队", "page", 1, "甲队")
                + ",\"members\":[" + vMember("张三", 1, "1 张三", 7, true, false) + "]}],"
                + "\"divisions\":[{\"name\":" + wStr("男子单打", "page", 1, "男子单打")
                + ",\"players\":[{\"name\":" + wStr("李四", "page", 1, "李四") + "}],\"excluded\":true}]}";
        String bRecon = "{\"teams\":[{\"name\":" + wStr("乙队", "page", 2, "乙队") + "}]}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 甲队"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=2] 乙队"), 0, bRecon)), failures);

        assertNull(merged.teams.get(0).getMembers(), "recon 不产 members（名册阶段职责）");
        assertNull(merged.divisions.get(0).getPlayers(), "recon 不产 players");
        assertNull(merged.divisions.get(0).getExcluded(), "excluded 是用户操作字段，recon 不得产出");
    }

    /** 审查 W3：非重叠区同名全局合并 ⇒ 归一名入 dedupSuppressed（名册阶段禁用去重防删真人） */
    @Test
    void nonOverlapMergedTeamNameIsMarkedForDedupSuppression() {
        // 审查 N2：首片用带空格变体，证两侧归一口径一致（存 raw 查 normalized 的漂移会红）
        String aRecon = "{\"teams\":[{\"name\":" + wStr("甲 队", "page", 1, "甲 队") + "}]}";
        String bRecon = "{\"teams\":[{\"name\":" + wStr("甲队", "page", 2, "甲队") + "}]}";
        List<String> failures = new ArrayList<>();
        Set<String> suppressed = new HashSet<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 甲 队"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=2] 甲队"), 0, bRecon)), failures, suppressed);

        assertEquals(1, merged.teams.size(), "同名全局合并语义不变");
        assertTrue(suppressed.contains("甲队"), "抑制集须存归一名（非 raw 变体）：" + suppressed);
        assertTrue(failures.stream().anyMatch(f -> f.contains("非重叠区")), "warning 留痕不变");
    }

    /** 审查 N2：mergeRoster 级对照——抑制命中 ⇒ 不删人（重复放行）+ 可见 failure；非抑制 ⇒ 去重生效 */
    @Test
    void mergeRosterSuppressionKeepsDuplicatesAndWarnsWhileControlDedups() {
        String rosterJson = "{\"teams\":[{\"name\":\"甲队\",\"members\":["
                + vMember("张三", 1, "1 张三", 7, false, false) + ","
                + vMember("李四", 2, "2 李四", 9, false, false) + "]}]}";
        SegmentJson.RosterFormB roster = SegmentJson.parse(rosterJson, SegmentJson.RosterFormB.class,
                SegmentJson::validateRosterFormB);
        Map<String, List<Integer>> index = new LinkedHashMap<>();
        index.put("甲队", List.of(0));

        // 抑制组：target 已有张三#7（另一真实队伍的同名同号成员），incoming 张三#7+李四#9 ⇒ 全保留
        Draft.TeamDraft suppressedTeam = new Draft.TeamDraft();
        Draft.Wrapped<String> sn = new Draft.Wrapped<>();
        sn.setValue("甲队");
        suppressedTeam.setName(sn);
        suppressedTeam.setMembers(new ArrayList<>(List.of(member("张三", 7))));
        List<String> suppressedFailures = new ArrayList<>();
        ExtractionOrchestrator.MergeOutcome so = orchestrator.mergeRoster(false, roster, index, Map.of(),
                null, null, new ArrayList<>(List.of(suppressedTeam)), suppressedFailures, Set.of("甲队"));
        assertEquals(3, suppressedTeam.getMembers().size(), "抑制命中 ⇒ 不删人（张三#7 两份都保留）");
        assertEquals(2, so.merged());
        assertTrue(suppressedFailures.stream().anyMatch(f -> f.contains("未去重")),
                "抑制须落可见 failure（N1：重复放行不得静默）：" + suppressedFailures);
        // 第二段同实体再来 ⇒ failure 不重复累积
        orchestrator.mergeRoster(false, roster, index, Map.of(), null, null,
                new ArrayList<>(List.of(suppressedTeam)), suppressedFailures, Set.of("甲队"));
        assertEquals(1, suppressedFailures.stream().filter(f -> f.contains("未去重")).count(),
                "每实体一条 failure，不随段数累积");

        // 对照组：无抑制 ⇒ (姓名+号码) 去重生效，张三#7 只留一份
        Draft.TeamDraft controlTeam = new Draft.TeamDraft();
        Draft.Wrapped<String> cn = new Draft.Wrapped<>();
        cn.setValue("甲队");
        controlTeam.setName(cn);
        controlTeam.setMembers(new ArrayList<>(List.of(member("张三", 7))));
        List<String> controlFailures = new ArrayList<>();
        ExtractionOrchestrator.MergeOutcome co = orchestrator.mergeRoster(false, roster, index, Map.of(),
                null, null, new ArrayList<>(List.of(controlTeam)), controlFailures, Set.of());
        assertEquals(2, controlTeam.getMembers().size(), "非抑制 ⇒ 去重生效");
        assertEquals(1, co.merged());
        assertTrue(controlFailures.stream().noneMatch(f -> f.contains("未去重")), "对照组不得落抑制 failure");
    }

    /** 审查 N4：groups 提供片无 teams ⇒ 下标悬空，必须清空 + failure */
    @Test
    void groupsFromChunkWithoutTeamsIsClearedAsDangling() {
        String aRecon = "{\"groups\":{\"value\":[[0]]}}";
        String bRecon = "{\"teams\":[{\"name\":" + wStr("乙队", "page", 2, "乙队") + "}]}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 分组表"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=2] 乙队"), 0, bRecon)), failures);

        assertNull(merged.groups, "提供片无 teams ⇒ 下标悬空不得接受");
        assertTrue(failures.stream().anyMatch(f -> f.contains("人工重排")), "须落 failure：" + failures);
    }

    /** ② Ring3b：PDF 页第 2+ 段携带页首 3 行上下文（组别标题可达），第 1 段不重复携带 */
    @Test
    void pdfPageSecondSegmentCarriesPageHeaderContext() {
        StringBuilder text = new StringBuilder("甲组男子\n广州市代表队\n");
        for (int i = 1; i <= 23; i++) {
            text.append(i).append(" 队员").append(i).append("\n");
        }
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1, "示例.pdf", "sha256:fake-ctx",
                List.of(new ParsedDocument.Unit("page", 1, text.toString())));

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(doc);

        assertEquals(3, segs.size(), "25 行 ⇒ 10+10+5 三段");
        assertTrue(segs.get(0).contextLines().isEmpty(), "第 1 段本就含页首，不重复携带");
        assertEquals(List.of("甲组男子", "广州市代表队", "1 队员1"), segs.get(1).contextLines(),
                "第 2 段须携带页首 3 行（组别标题上下文）");
        assertEquals(segs.get(1).contextLines().size(), segs.get(1).contextRefs().size(), "上下文行与 ref 成对");
        assertEquals(List.of("甲组男子", "广州市代表队", "1 队员1"), segs.get(2).contextLines(), "第 3 段同样携带");
    }

    /** ② Ring3b 修正（job89 重复抽取回归）：PDF 页上下文渲染为显式禁抽块；row 组 F3 渲染逐字节不变 */
    @Test
    void pdfPageContextRenderedAsNonExtractableBlockWhileRowGroupUnchanged() {
        StringBuilder text = new StringBuilder("甲组男子\n广州市代表队\n");
        for (int i = 1; i <= 23; i++) {
            text.append(i).append(" 队员").append(i).append("\n");
        }
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1, "示例.pdf", "sha256:fake-ctx",
                List.of(new ParsedDocument.Unit("page", 1, text.toString())));
        String pageSeg2 = orchestrator.rosterSegments(doc).get(1).promptText();
        assertTrue(pageSeg2.contains("禁止从中抽取成员/参赛方"), "PDF 页上下文须显式禁抽（防续页球员行重复抽取）");
        assertTrue(pageSeg2.contains("- 甲组男子"), "上下文以列表块渲染，不带数据行 loc 前缀");
        assertTrue(pageSeg2.indexOf("上下文结束") < pageSeg2.indexOf("[source=page"), "上下文块在数据行之前");

        // row 组（Excel/DOCX F3）：渲染逐字节不变——上下文仍带 contextLocPrefix，无禁抽块
        ExtractionOrchestrator.RosterSeg rowSeg = new ExtractionOrchestrator.RosterSeg(
                "sheet:名册 第11-20行", "row", 11, "名册", List.of("11 张三"), null, null,
                List.of(11), List.of("名册标题", "表头"), List.of(1, 2));
        String rowText = rowSeg.promptText();
        assertFalse(rowText.contains("禁止从中抽取"), "row 组 F3 渲染不得改变（既有字节锚）");
        assertTrue(rowText.contains("[source=row,ref=1,context=header] 名册标题"), "row 组上下文仍带真实行号 loc 前缀");
    }

    // ---------- ② Ring3c（v6）/ Ring3d（v7）：节级组别标题 + 单位名状态化传播（段级入口态） ----------

    /** Ring3c 测试夹具：from 起 count 行「序号 队员N」纯名单行 */
    private static String playerLines(int from, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            sb.append(from + i).append(" 队员").append(from + i).append('\n');
        }
        return sb.toString();
    }

    /** Ring3c 用例1：节首页命中白名单后，后续纯名单页各段（含每页第 1 段）上下文前置「当前组别：X」 */
    @Test
    void ring3cSectionHeaderPropagatesAcrossPageGroups() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, "甲组男子\n广州市代表队\n" + playerLines(1, 12)));
        units.add(new ParsedDocument.Unit("page", 2, playerLines(13, 12)));
        units.add(new ParsedDocument.Unit("page", 3, playerLines(25, 12)));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 3, "示例.pdf",
                "sha256:fake-r3c", units);

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(
                doc, new LinkedHashSet<>(List.of("甲组男子")));

        assertEquals(6, segs.size(), "每页 14/12/12 行 ⇒ 各 2 段");
        assertTrue(segs.get(0).contextLines().isEmpty(),
                "节首页第 1 段含标题行本身 ⇒ 段级入口态不注入（标题已在数据行内，v7 细化）");
        assertEquals(List.of("当前组别：甲组男子", "甲组男子", "广州市代表队", "1 队员1"),
                segs.get(1).contextLines(), "节首页第 2 段=注入行前置于页首 3 行");
        assertEquals(List.of("当前组别：甲组男子"), segs.get(2).contextLines(),
                "纯名单页第 1 段上下文=仅注入行");
        for (int i = 2; i < 6; i++) {
            assertEquals("当前组别：甲组男子", segs.get(i).contextLines().get(0),
                    "后续页各段（含第 1 段）上下文首行=传播的节组别（seg" + (i + 1) + "）");
            assertEquals(segs.get(i).contextLines().size(), segs.get(i).contextRefs().size(),
                    "上下文行与 ref 成对（seg" + (i + 1) + "）");
        }
        assertEquals(12, segs.get(2).lines().size() + segs.get(3).lines().size(),
                "注入行不占 ≤10 数据行预算");
    }

    /** Ring3c 用例2：白名单外标题不传播（状态不更新），上下文保持 Ring3b 原状 */
    @Test
    void ring3cTitleOutsideWhitelistDoesNotPropagate() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, "丙组混合\n广州市代表队\n" + playerLines(1, 12)));
        units.add(new ParsedDocument.Unit("page", 2, playerLines(13, 12)));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 2, "示例.pdf",
                "sha256:fake-r3c-wl", units);

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(
                doc, new LinkedHashSet<>(List.of("甲组男子")));

        assertTrue(segs.stream().noneMatch(s -> s.contextLines().stream()
                        .anyMatch(l -> l.startsWith("当前组别："))),
                "白名单外标题不得注入/传播");
        assertEquals(List.of("丙组混合", "广州市代表队", "1 队员1"), segs.get(1).contextLines(),
                "第 2 段仍为纯页首 3 行（Ring3b 现状）");
    }

    /** Ring3c 用例3：节中途新标题（集内）⇒ 从该页起传播新组别 */
    @Test
    void ring3cNewSectionTitleSwitchesPropagation() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, "甲组男子\n广州市代表队\n" + playerLines(1, 12)));
        units.add(new ParsedDocument.Unit("page", 2, playerLines(13, 12)));
        units.add(new ParsedDocument.Unit("page", 3, "乙组男子\n佛山市代表队\n" + playerLines(25, 12)));
        units.add(new ParsedDocument.Unit("page", 4, playerLines(37, 12)));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 4, "示例.pdf",
                "sha256:fake-r3c-sw", units);

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(
                doc, new LinkedHashSet<>(List.of("甲组男子", "乙组男子")));

        assertEquals(8, segs.size());
        assertEquals("当前组别：甲组男子", segs.get(2).contextLines().get(0), "切换前页仍传甲组");
        assertEquals("当前组别：甲组男子", segs.get(3).contextLines().get(0), "切换前页第 2 段仍传甲组");
        assertTrue(segs.get(4).contextLines().stream().noneMatch(l -> l.startsWith("当前组别：")),
                "新标题页第 1 段含乙组男子标题行本身 ⇒ 不注入（v7 段级入口态）");
        for (int i = 5; i < 8; i++) {
            assertEquals("当前组别：乙组男子", segs.get(i).contextLines().get(0),
                    "新标题页后续段起传乙组（seg" + (i + 1) + "）");
        }
    }

    /** Ring3c 用例4：后缀集空（形态A/单片无消歧名）⇒ 功能关闭，segments 与现状逐字节一致 */
    @Test
    void ring3cEmptySuffixSetKeepsSegmentsByteIdentical() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, "甲组男子\n广州市代表队\n" + playerLines(1, 12)));
        units.add(new ParsedDocument.Unit("page", 2, playerLines(13, 12)));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 2, "示例.pdf",
                "sha256:fake-r3c-off", units);

        List<ExtractionOrchestrator.RosterSeg> legacy = orchestrator.rosterSegments(doc);
        List<ExtractionOrchestrator.RosterSeg> emptySet = orchestrator.rosterSegments(doc, Set.of());

        assertEquals(legacy.size(), emptySet.size());
        for (int i = 0; i < legacy.size(); i++) {
            assertEquals(legacy.get(i).promptText(), emptySet.get(i).promptText(),
                    "集空=功能关闭，逐字节一致（seg" + (i + 1) + "）");
            assertFalse(legacy.get(i).promptText().contains("当前组别："),
                    "集空不得出现任何注入行（seg" + (i + 1) + "）");
        }
        assertTrue(legacy.get(0).contextLines().isEmpty(), "第 1 段本就无上下文（现状锚）");
        assertEquals(List.of("甲组男子", "广州市代表队", "1 队员1"), legacy.get(1).contextLines(),
                "第 2 段上下文=纯页首 3 行（现状锚）");
    }

    /** Ring3c 用例5：注入行渲染在既有 PDF 禁抽块内、位于数据行之前，数据行 loc 前缀不变；row 组字节锚不动 */
    @Test
    void ring3cInjectedHeaderRendersInNonExtractableBlock() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, "甲组男子\n广州市代表队\n" + playerLines(1, 12)));
        units.add(new ParsedDocument.Unit("page", 2, playerLines(13, 12)));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 2, "示例.pdf",
                "sha256:fake-r3c-render", units);

        String p2s1 = orchestrator.rosterSegments(doc, new LinkedHashSet<>(List.of("甲组男子")))
                .get(2).promptText();

        assertTrue(p2s1.contains("禁止从中抽取成员/参赛方"), "注入行随 PDF 上下文走禁抽块");
        assertTrue(p2s1.contains("- 当前组别：甲组男子"), "注入行以列表项渲染、不带数据行 loc 前缀");
        assertTrue(p2s1.indexOf("上下文结束") < p2s1.indexOf("[source=page"), "上下文块在数据行之前");
        assertTrue(p2s1.contains("[source=page,ref=2] 13 队员13"), "数据行 loc 前缀与渲染不变");

        // row 组（Excel/DOCX F3）渲染字节锚：不出现注入行与禁抽块
        ExtractionOrchestrator.RosterSeg rowSeg = new ExtractionOrchestrator.RosterSeg(
                "sheet:名册 第11-20行", "row", 11, "名册", List.of("11 张三"), null, null,
                List.of(11), List.of("名册标题", "表头"), List.of(1, 2));
        assertFalse(rowSeg.promptText().contains("当前组别："), "row 组不得注入节组别");
        assertFalse(rowSeg.promptText().contains("禁止从中抽取"), "row 组 F3 渲染不得改变（既有字节锚）");
    }

    /** Ring3c 用例6：集非空但全文档无标题命中（首页无标题）⇒ 无注入不报错（宁缺勿错） */
    @Test
    void ring3cNoTitleHitMeansNoInjectionNoError() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, playerLines(1, 12)));
        units.add(new ParsedDocument.Unit("page", 2, playerLines(13, 12)));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 2, "示例.pdf",
                "sha256:fake-r3c-miss", units);

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(
                doc, new LinkedHashSet<>(List.of("甲组男子")));

        assertTrue(segs.stream().noneMatch(s -> s.contextLines().stream()
                .anyMatch(l -> l.startsWith("当前组别："))), "无命中 ⇒ 无注入");
        assertEquals(List.of("1 队员1", "2 队员2", "3 队员3"), segs.get(1).contextLines(),
                "上下文回退 Ring3b 纯页首 3 行");
    }

    /** Ring3c 补充闸：节标题不跨源文件传播（fileIndex 变更即重置——多文件=不同文档） */
    @Test
    void ring3cHeaderDoesNotCrossFileBoundary() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1,
                "甲组男子\n广州市代表队\n" + playerLines(1, 12), null, 0, "秩序册.pdf"));
        units.add(new ParsedDocument.Unit("page", 1, playerLines(13, 12), null, 1, "补充名单.pdf"));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 2, "秩序册.pdf,补充名单.pdf",
                "hash-r3c-a,hash-r3c-b", units, List.of(
                new ParsedDocument.FileInfo("秩序册.pdf", ParsedDocument.DocType.PDF_TEXT, 1, "hash-r3c-a"),
                new ParsedDocument.FileInfo("补充名单.pdf", ParsedDocument.DocType.PDF_TEXT, 1, "hash-r3c-b")));

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(
                doc, new LinkedHashSet<>(List.of("甲组男子")));

        assertTrue(segs.get(1).contextLines().stream().anyMatch(l -> l.startsWith("当前组别：")),
                "文件0（标题所在文件）续段正常传播（第 1 段含标题行本身不注入，v7）");
        assertTrue(segs.stream().filter(s -> Integer.valueOf(1).equals(s.fileIndex()))
                        .noneMatch(s -> s.contextLines().stream().anyMatch(l -> l.startsWith("当前组别："))),
                "文件1 不得继承文件0 的节组别（跨文件重置）");
    }

    /** Ring3c 用例7（extract 级 e2e）：双页文档+消歧骨架 ⇒ 第 2 页名册段 prompt 含节组别注入 */
    @Test
    void ring3cExtractInjectsSectionHeaderIntoSecondPageRosterPrompt() {
        orchestrator = new ExtractionOrchestrator(client, "glm", null, 50);
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1,
                "甲组男子\n广州一中\n" + playerLines(1, 9)));
        units.add(new ParsedDocument.Unit("page", 2, "深圳中学\n" + playerLines(10, 9)));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 2, "示例.pdf",
                "sha256:fake-r3c-e2e", units);
        glmRecon.add("{\"sportType\":" + wNum(1, "page", 1, "排球")
                + ",\"participantType\":" + wNum(1, "page", 1, "团体")
                + ",\"tournament\":{\"name\":" + wStr("示例排球赛", "page", 1, "示例排球赛") + "}"
                + ",\"teams\":[{\"name\":" + wStr("广州一中（甲组男子）", "page", 1, "广州一中") + "},"
                + "{\"name\":" + wStr("深圳中学（甲组男子）", "page", 2, "深圳中学") + "}]}");
        glmRule.put("整个赛事", new LinkedList<>(List.of(
                "{\"status\":\"OK\",\"evidence\":[" + ev("page", 1, "排球") + "]"
                        + ",\"tournamentType\":{\"value\":0},\"knockoutRounds\":{\"value\":1}"
                        + ",\"rule\":{\"bestOf\":3,\"gamesToWin\":2,\"pointsToWin\":25,\"decidingPointsToWin\":15"
                        + ",\"enableDeuce\":true,\"capPoint\":null,\"forceFullGames\":false}"
                        + ",\"roundRules\":[]}")));
        // 页1 11 行 ⇒ 2 段、页2 10 行 ⇒ 1 段（恰好满段），共 3 次名册调用
        glmRoster.add("{\"teams\":[{\"name\":\"广州一中（甲组男子）\",\"members\":["
                + bMember("队员1", "page", 1, "3 队员1", false) + "]}]}");
        glmRoster.add("{\"teams\":[]}");
        glmRoster.add("{\"teams\":[{\"name\":\"深圳中学（甲组男子）\",\"members\":["
                + bMember("队员10", "page", 2, "2 队员10", false) + "]}]}");

        ExtractionResult result = orchestrator.extract(doc);

        assertTrue(result.getFailures().isEmpty(), "failures 应为空：" + result.getFailures());
        List<String> rosterPrompts = promptLog.stream()
                .filter(p -> p.contains("任务类型：名册抽取")).toList();
        assertEquals(3, rosterPrompts.size());
        assertTrue(rosterPrompts.get(2).contains("当前组别：甲组男子")
                        && rosterPrompts.get(2).contains("[source=page,ref=2]"),
                "第 2 页名册段 prompt 须含节组别注入");
        assertTrue(rosterPrompts.get(1).contains("当前组别：甲组男子"),
                "节首页第 2 段同样携带注入（页内传播）");
        assertEquals(1, result.getDraft().getTeams().get(0).getMembers().size(), "页1 成员归并广州一中");
        assertEquals(1, result.getDraft().getTeams().get(1).getMembers().size(), "页2 成员归并深圳中学（传播生效）");
    }

    /** Ring3c：消歧后缀集提取——全/半角括号内容皆入集，纯字母数字短后缀（种子号形态）剔除 */
    @Test
    void rosterGroupSuffixesExtractsDisambiguationSuffixes() {
        assertEquals(new LinkedHashSet<>(List.of("甲组男子", "甲组女子")),
                ExtractionOrchestrator.rosterGroupSuffixes(List.of(
                        "广州一中（甲组男子）", "深圳中学(甲组女子)", "东莞市队", "中山队（1）", "惠州队（A）")),
                "括号组别后缀入集；无括号/纯数字/单字符后缀剔除");
        assertTrue(ExtractionOrchestrator.rosterGroupSuffixes(List.of()).isEmpty());
        assertTrue(ExtractionOrchestrator.rosterGroupSuffixes(null).isEmpty());
    }

    /** 审查 r1 加固：标题行判定单测——多后缀同现（列举/页眉）歧义不更新；队名括号行非标题 */
    @Test
    void matchSectionTitleRejectsEnumerationAndTeamLines() {
        Set<String> suffixes = new LinkedHashSet<>(List.of("甲组男子", "甲组女子", "乙组男子"));
        assertEquals("甲组男子", ExtractionOrchestrator.matchSectionTitle("甲组男子", suffixes), "纯标题全等命中");
        assertEquals("甲组男子", ExtractionOrchestrator.matchSectionTitle("  甲组男子组名单 ", suffixes),
                "含装饰后缀的标题命中（无括号无多后缀）");
        assertEquals("甲组男子", ExtractionOrchestrator.matchSectionTitle("（甲组男子）", suffixes),
                "整行括号包裹剥除后全等 ⇒ 视为标题");
        assertNull(ExtractionOrchestrator.matchSectionTitle("甲组男子 甲组女子 乙组男子", suffixes),
                "组别列举/页眉行（多后缀同现）⇒ 歧义不更新");
        assertNull(ExtractionOrchestrator.matchSectionTitle("广州市代表队（甲组女子）", suffixes),
                "消歧队名行含括号注记 ⇒ 非标题（防队名行翻转状态）");
        assertNull(ExtractionOrchestrator.matchSectionTitle("乙组男子与甲组男子对阵安排", suffixes),
                "两后缀同现的长行 ⇒ 不更新");
        assertNull(ExtractionOrchestrator.matchSectionTitle("丙组混合", suffixes), "白名单外不命中");
        assertEquals("甲组女子", ExtractionOrchestrator.matchSectionTitle(
                        "2020年广州市中学生排球锦标赛甲组女子组", suffixes),
                "r2 反例：21 字真实长标题（组别在行尾）必须命中——否则该节永不重同步、前节状态跨组注入");
        assertNull(ExtractionOrchestrator.matchSectionTitle("甲组女子 8:00 1号场", suffixes),
                "日程/场步行（组别在行头、时间在行尾）⇒ 尾锚窗口外被拒");
        assertNull(ExtractionOrchestrator.matchSectionTitle("甲组男子：9:00-11:00", suffixes),
                "时间表行（组别在行头）⇒ 被拒");
        assertNull(ExtractionOrchestrator.matchSectionTitle("甲组男子第12页", suffixes),
                "r1🟡1：页脚注记（尾部窗口含 ASCII 数字）⇒ 尾锚闸拒");
        assertNull(ExtractionOrchestrator.matchSectionTitle("胜者：甲组男子", suffixes),
                "r1🟡1：label/value 行（全行含冒号，组别在行尾）⇒ 尾锚闸拒");
        assertEquals("甲组男子", ExtractionOrchestrator.matchSectionTitle("甲组男子组名单", suffixes),
                "r1🟡1：真实标题（无冒号/尾部数字）不受新闸影响");
        assertNull(ExtractionOrchestrator.matchSectionTitle(null, suffixes), "null 行安全");
        assertNull(ExtractionOrchestrator.matchSectionTitle("甲组男子", null), "null 集安全");
        assertNull(ExtractionOrchestrator.matchSectionTitle("甲组男子", Set.of()), "空集安全");
        assertNull(ExtractionOrchestrator.matchSectionTitle("甲组男子", new LinkedHashSet<>(List.of("甲组男子", "男子"))),
                "交叠集（甲组男子 含 男子）⇒ 单行双命中=歧义不更新（该文档功能自动关闭）");
    }

    /** 审查 r1 加固：列举页眉行不翻转传播状态（多后缀同现 ⇒ 整节仍传正确组别） */
    @Test
    void ring3cEnumerationHeaderDoesNotFlipPropagation() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        // 页1：节标题 + 列举页眉（多后缀同现，须被歧义闸拒绝，末行仍是纯标题）
        units.add(new ParsedDocument.Unit("page", 1,
                "甲组男子 甲组女子 乙组男子 乙组女子\n甲组男子\n广州市代表队\n" + playerLines(1, 12)));
        units.add(new ParsedDocument.Unit("page", 2, playerLines(13, 12)));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 2, "示例.pdf",
                "sha256:fake-r3c-enum", units);

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(
                doc, new LinkedHashSet<>(List.of("甲组男子", "甲组女子", "乙组男子", "乙组女子")));

        assertEquals("当前组别：甲组男子", segs.get(2).contextLines().get(0),
                "列举行歧义被拒 ⇒ 状态仍由纯标题「甲组男子」设定，续页传正确组别");
    }

    /** 审查 r1 加固：hasExcelRoster 与传播共存——PDF 页整批跳过 ⇒ 无页段可注入，无异常 */
    @Test
    void ring3cCoexistsWithExcelRosterSkip() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, "甲组男子\n广州市代表队\n" + playerLines(1, 12)));
        units.add(new ParsedDocument.Unit("row", 1, "1 张三", "名册", null, null));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1, "示例.pdf",
                "sha256:fake-r3c-excel", units);

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(
                doc, new LinkedHashSet<>(List.of("甲组男子")));

        assertTrue(segs.stream().allMatch(s -> "row".equals(s.source())),
                "含 Excel 名册行 ⇒ PDF 页分片整批跳过（既有 job8 A 行为不因传播改变）");
        assertTrue(segs.stream().noneMatch(s -> s.contextLines().stream()
                .anyMatch(l -> l.startsWith("当前组别："))), "无 PDF 页段 ⇒ 无注入");
    }

    // ---------- ② Ring3d（v7）：单位名传播 + 段级入口态（gd2020 job125 证明件驱动） ----------

    /** Ring3d 用例1：续页缺单位名 ⇒ 注入「当前单位：X」（gd2020 空跳主因修复）；含标题段不注入组别 */
    @Test
    void ring3dUnitPropagatesToContinuationPage() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, "广州市\n甲组男子\n" + playerLines(1, 12)));
        units.add(new ParsedDocument.Unit("page", 2, playerLines(13, 12)));
        units.add(new ParsedDocument.Unit("page", 3, "甲组女子\n" + playerLines(25, 12)));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 3, "示例.pdf",
                "sha256:fake-r3d-unit", units);

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(
                doc, new LinkedHashSet<>(List.of("甲组男子", "甲组女子")),
                new LinkedHashSet<>(List.of("广州市")));

        assertTrue(segs.get(0).contextLines().isEmpty(),
                "首页第 1 段含单位行+标题行本身 ⇒ 不注入（v7 段级入口态）");
        assertEquals(List.of("当前单位：广州市", "当前组别：甲组男子"), segs.get(2).contextLines(),
                "纯续页第 1 段=单位+组别双注入（gd2020 续页缺单位名修复核心）");
        assertEquals(List.of("当前单位：广州市"), segs.get(4).contextLines(),
                "含甲组女子标题行的段：组别不注入（标题在数据内），单位仍注入（续页无单位行）");
        assertEquals("当前单位：广州市", segs.get(5).contextLines().get(0), "标题页后续段单位行在前");
        assertEquals("当前组别：甲组女子", segs.get(5).contextLines().get(1),
                "段内标题更新状态 ⇒ 后续段传甲组女子（段级粒度）");
    }

    /** Ring3d：单位前缀集提取——括号前部分入集，无括号/括号在行首/纯字母数字剔除 */
    @Test
    void rosterUnitPrefixesExtractsDisambiguationPrefixes() {
        assertEquals(new LinkedHashSet<>(List.of("广州一中", "深圳中学", "中山队")),
                ExtractionOrchestrator.rosterUnitPrefixes(List.of(
                        "广州一中（甲组男子）", "深圳中学(甲组女子)", "东莞市队", "中山队（1）")),
                "括号前单位前缀入集；无括号名剔除");
        assertTrue(ExtractionOrchestrator.rosterUnitPrefixes(List.of("（A）队", "ABC（甲组）")).isEmpty(),
                "括号在行首（无单位前缀）/纯字母数字前缀剔除");
        assertTrue(ExtractionOrchestrator.rosterUnitPrefixes(List.of()).isEmpty());
        assertTrue(ExtractionOrchestrator.rosterUnitPrefixes(null).isEmpty());
    }

    /** Ring3d（r1🔴1 修复）：单位行裸行全等或固定装饰剥一层后全等命中；子串扩展/混合行仍拒（保守） */
    @Test
    void matchUnitLineBareOrDecoratedEquality() {
        Set<String> prefixes = new LinkedHashSet<>(List.of("广州市", "深圳市"));
        assertEquals("广州市", ExtractionOrchestrator.matchUnitLine("广州市", prefixes), "裸行全等命中");
        assertEquals("深圳市", ExtractionOrchestrator.matchUnitLine("  深圳市 ", prefixes), "trim 后全等命中");
        assertEquals("广州市", ExtractionOrchestrator.matchUnitLine("广州市代表队", prefixes),
                "r1🔴1：装饰态单位抬头剥「代表队」后全等命中（跨市切换更新单位，防陈旧注入）");
        assertEquals("深圳市", ExtractionOrchestrator.matchUnitLine("深圳市队", prefixes), "剥「队」后全等命中");
        assertEquals("广州市", ExtractionOrchestrator.matchUnitLine("广州市代表隊", prefixes), "繁体装饰「代表隊」命中");
        assertNull(ExtractionOrchestrator.matchUnitLine("广州市青年", prefixes), "子串扩展行非全等 ⇒ 不命中");
        assertNull(ExtractionOrchestrator.matchUnitLine("广州市青年队", prefixes), "剥「队」=广州市青年≠广州市 ⇒ 不命中");
        assertNull(ExtractionOrchestrator.matchUnitLine("广州市代表队名单", prefixes), "多层装饰非固定集 ⇒ 不命中（残余）");
        assertNull(ExtractionOrchestrator.matchUnitLine("深圳市（甲组男子）", prefixes), "消歧队名行 ⇒ 不命中");
        assertNull(ExtractionOrchestrator.matchUnitLine("广州市 甲组男子", prefixes), "单位+组别混合行 ⇒ 不命中");
        assertNull(ExtractionOrchestrator.matchUnitLine("1 广州市队", prefixes), "球员序号前缀行 ⇒ 不命中");
        assertNull(ExtractionOrchestrator.matchUnitLine("广州市".repeat(20), prefixes), "超长行 ⇒ 不命中");
        assertNull(ExtractionOrchestrator.matchUnitLine(null, prefixes), "null 行安全");
        assertNull(ExtractionOrchestrator.matchUnitLine("广州市", null), "null 集安全");
        assertNull(ExtractionOrchestrator.matchUnitLine("广州市", Set.of()), "空集安全");
    }

    /** Ring3d（r1🔴1 回归）：跨市切换装饰态单位行更新单位 ⇒ 后续段不陈旧注入前市单位 */
    @Test
    void ring3dDecoratedUnitSwitchPreventsStaleInjection() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        // 页1：深圳市（裸行）+ 甲组男子 + 名单；页2：佛山市代表队（装饰态）+ 甲组女子 + 名单
        units.add(new ParsedDocument.Unit("page", 1, "深圳市\n甲组男子\n" + playerLines(1, 12)));
        units.add(new ParsedDocument.Unit("page", 2, "佛山市代表队\n甲组女子\n" + playerLines(13, 12)));
        units.add(new ParsedDocument.Unit("page", 3, playerLines(25, 12)));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 3, "示例.pdf",
                "sha256:fake-r3d-switch", units);

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(
                doc, new LinkedHashSet<>(List.of("甲组男子", "甲组女子")),
                new LinkedHashSet<>(List.of("深圳市", "佛山市")));

        // 页3 纯续页（佛山市甲组女子节）⇒ 注入佛山市（非陈旧深圳市）
        assertEquals(List.of("当前单位：佛山市", "当前组别：甲组女子"), segs.get(4).contextLines(),
                "r1🔴1：跨市装饰态单位行更新单位 ⇒ 续页注入佛山市，深圳市陈旧注入消失");
        assertTrue(segs.stream().noneMatch(s -> s.contextLines().contains("当前单位：深圳市")
                        && s.contextLines().contains("当前组别：甲组女子")),
                "不得出现 深圳市+甲组女子 的陈旧跨单位组合（错并同名校队最坏形态）");
    }

    /** Ring3d：单位状态跨源文件重置（fileIndex 变更清空单位+组别） */
    @Test
    void ring3dUnitDoesNotCrossFileBoundary() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1,
                "广州市\n甲组男子\n" + playerLines(1, 12), null, 0, "秩序册.pdf"));
        units.add(new ParsedDocument.Unit("page", 1, playerLines(13, 12), null, 1, "补充名单.pdf"));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 2, "秩序册.pdf,补充名单.pdf",
                "hash-r3d-a,hash-r3d-b", units, List.of(
                new ParsedDocument.FileInfo("秩序册.pdf", ParsedDocument.DocType.PDF_TEXT, 1, "hash-r3d-a"),
                new ParsedDocument.FileInfo("补充名单.pdf", ParsedDocument.DocType.PDF_TEXT, 1, "hash-r3d-b")));

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(
                doc, new LinkedHashSet<>(List.of("甲组男子")), new LinkedHashSet<>(List.of("广州市")));

        assertTrue(segs.stream().filter(s -> Integer.valueOf(1).equals(s.fileIndex()))
                        .noneMatch(s -> s.contextLines().stream().anyMatch(l -> l.startsWith("当前单位："))),
                "文件1 不得继承文件0 的单位名（跨文件重置）");
    }

    /** Ring3d：同页中段标题切换 ⇒ 后续段传新组别（段级粒度修复 v6 页级末次生效的跨组错注入） */
    @Test
    void ring3dMidPageTitleSwitchUpdatesFollowingSegments() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        // 页1：广州市 + 甲组男子 + 6 人 + 甲组女子标题 + 6 人（15 行 ⇒ 2 段，标题落在第 1 段尾部）
        units.add(new ParsedDocument.Unit("page", 1,
                "广州市\n甲组男子\n" + playerLines(1, 6) + "甲组女子\n" + playerLines(7, 6)));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1, "示例.pdf",
                "sha256:fake-r3d-mid", units);

        List<ExtractionOrchestrator.RosterSeg> segs = orchestrator.rosterSegments(
                doc, new LinkedHashSet<>(List.of("甲组男子", "甲组女子")),
                new LinkedHashSet<>(List.of("广州市")));

        assertEquals(2, segs.size());
        assertEquals("当前组别：甲组女子", segs.get(1).contextLines().stream()
                        .filter(l -> l.startsWith("当前组别：")).findFirst().orElse(null),
                "第 1 段尾部甲组女子标题更新状态 ⇒ 第 2 段传甲组女子（非页级末次生效的陈旧甲组男子）");
    }

    /** Ring3d 用例6（extract 级 e2e）：续页无单位名 ⇒ prompt 含「当前单位」注入且成员归并（gd2020 修复实证） */
    @Test
    void ring3dExtractInjectsUnitIntoContinuationPageRosterPrompt() {
        orchestrator = new ExtractionOrchestrator(client, "glm", null, 50);
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, "广州一中\n甲组男子\n" + playerLines(1, 9)));
        units.add(new ParsedDocument.Unit("page", 2, playerLines(10, 9)));
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 2, "示例.pdf",
                "sha256:fake-r3d-e2e", units);
        glmRecon.add("{\"sportType\":" + wNum(1, "page", 1, "排球")
                + ",\"participantType\":" + wNum(1, "page", 1, "团体")
                + ",\"tournament\":{\"name\":" + wStr("示例排球赛", "page", 1, "示例排球赛") + "}"
                + ",\"teams\":[{\"name\":" + wStr("广州一中（甲组男子）", "page", 1, "广州一中") + "}]}");
        glmRule.put("整个赛事", new LinkedList<>(List.of(
                "{\"status\":\"OK\",\"evidence\":[" + ev("page", 1, "排球") + "]"
                        + ",\"tournamentType\":{\"value\":0},\"knockoutRounds\":{\"value\":1}"
                        + ",\"rule\":{\"bestOf\":3,\"gamesToWin\":2,\"pointsToWin\":25,\"decidingPointsToWin\":15"
                        + ",\"enableDeuce\":true,\"capPoint\":null,\"forceFullGames\":false}"
                        + ",\"roundRules\":[]}")));
        // 页1 11 行 ⇒ 2 段、页2 9 行 ⇒ 1 段，共 3 次名册调用
        glmRoster.add("{\"teams\":[{\"name\":\"广州一中（甲组男子）\",\"members\":["
                + bMember("队员1", "page", 1, "3 队员1", false) + "]}]}");
        glmRoster.add("{\"teams\":[]}");
        glmRoster.add("{\"teams\":[{\"name\":\"广州一中（甲组男子）\",\"members\":["
                + bMember("队员10", "page", 2, "1 队员10", false) + "]}]}");

        ExtractionResult result = orchestrator.extract(doc);

        assertTrue(result.getFailures().isEmpty(), "failures 应为空：" + result.getFailures());
        List<String> rosterPrompts = promptLog.stream()
                .filter(p -> p.contains("任务类型：名册抽取")).toList();
        assertEquals(3, rosterPrompts.size());
        assertTrue(rosterPrompts.get(2).contains("当前单位：广州一中")
                        && rosterPrompts.get(2).contains("当前组别：甲组男子")
                        && rosterPrompts.get(2).contains("[source=page,ref=2]"),
                "续页（无单位名）名册段 prompt 须含单位+组别双注入");
        assertEquals(2, result.getDraft().getTeams().get(0).getMembers().size(),
                "页1+页2 成员均归并广州一中（甲组男子）（单位传播生效）");
    }

    /** 审查 W3：重叠区同名合并（真重复）不入抑制集 ⇒ 去重正常生效 */
    @Test
    void overlapMergedTeamNameIsNotSuppressed() {
        String aRecon = "{\"teams\":[{\"name\":" + wStr("甲队", "page", 1, "甲队") + "}]}";
        String bRecon = "{\"teams\":[{\"name\":" + wStr("甲队", "page", 1, "甲队") + "}]}";
        List<String> failures = new ArrayList<>();
        Set<String> suppressed = new HashSet<>();

        ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 甲队"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=1] 甲队"), 1, bRecon)), failures, suppressed);

        assertTrue(suppressed.isEmpty(), "重叠真重复不得抑制去重：" + suppressed);
    }

    /** 审查 W9：去重保 target 既有顺序，incoming 按原序追加（确定性断言） */
    @Test
    void rosterDedupPreservesTargetOrder() {
        Draft.TeamMemberDraft a = member("张三", 7);
        Draft.TeamMemberDraft b = member("李四", 8);
        List<Draft.TeamMemberDraft> target = new ArrayList<>(List.of(a, b));

        int removed = ExtractionOrchestrator.mergeTeamMembersDedup(target,
                List.of(member("李四", 8), member("张三", 7), member("王五", 9)));

        assertEquals(2, removed);
        assertEquals(List.of("张三", "李四", "王五"),
                target.stream().map(m -> val(m.getName())).toList(), "target 保序 + incoming 原序追加");
    }

    /** 审查 W9：两侧 Wrapped 值皆 null ⇒ 不补齐也不报冲突 */
    @Test
    void bothWrappedValuesNullNeitherFillsNorConflicts() {
        String aRecon = "{\"divisions\":[{\"name\":" + wStr("男子单打", "page", 1, "男子单打")
                + ",\"playerCount\":" + W_NULL + "}]}";
        String bRecon = "{\"divisions\":[{\"name\":" + wStr("男子单打", "page", 1, "男子单打")
                + ",\"playerCount\":" + W_NULL + "}]}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 男子单打"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=1] 男子单打"), 1, bRecon)), failures);

        assertEquals(1, merged.divisions.size());
        assertNull(val(merged.divisions.get(0).getPlayerCount()));
        assertTrue(failures.isEmpty(), "双 null 不得报冲突：" + failures);
    }

    /** 审查 W8：诚实步端到端——双片 participantType 冲突经完整 extract 后 draft 置信=low 且 failure 落盘 */
    @Test
    void participantTypeConflictDowngradesDraftConfidenceEndToEnd() {
        orchestrator = new ExtractionOrchestrator(client, "glm", null, 50);
        // 40 页 × ~330 字 ⇒ 摘要 > 8000 ⇒ 2 个勘探分片（走 mergeRecon 路径）
        StringBuilder pageText = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            pageText.append("竞赛规程补充条款第").append(i).append("条：比赛采用单淘汰制，一局定胜负，详见组委会通知。\n");
        }
        List<ParsedDocument.Unit> units = new ArrayList<>();
        for (int p = 1; p <= 40; p++) {
            units.add(new ParsedDocument.Unit("page", p, pageText.toString()));
        }
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 40,
                "示例-形态冲突.pdf", "sha256:fake-conflict", units);
        glmRecon.add("{\"sportType\":" + wNum(0, "page", 1, "羽毛球竞赛规程")
                + ",\"participantType\":" + wNum(0, "page", 1, "个人赛")
                + ",\"tournament\":{\"name\":" + wStr("示例羽毛球赛", "page", 1, "羽毛球竞赛规程") + "}}");
        glmRecon.add("{\"participantType\":" + wNum(1, "page", 30, "团体赛") + "}");
        // 摘要行含 ref 标注 ⇒ 实际 3 片；第 3 片延续冲突值，第 4 条备用（片数若 fewer 不消费）
        glmRecon.add("{\"participantType\":" + wNum(1, "page", 35, "团体赛") + "}");
        glmRecon.add("{\"participantType\":" + wNum(1, "page", 40, "团体赛") + "}");
        glmRule.put("整个赛事", new LinkedList<>(List.of(
                "{\"status\":\"OK\",\"evidence\":[" + ev("page", 1, "单淘汰制") + "]"
                        + ",\"tournamentType\":{\"value\":0},\"knockoutRounds\":{\"value\":1}"
                        + ",\"rule\":{\"bestOf\":1,\"gamesToWin\":1,\"pointsToWin\":21,\"decidingPointsToWin\":null"
                        + ",\"enableDeuce\":true,\"capPoint\":30,\"forceFullGames\":false}"
                        + ",\"roundRules\":[]}")));
        for (int p = 1; p <= 40; p++) {
            glmRoster.add("{\"divisions\":[]}");
        }

        ExtractionResult result = orchestrator.extract(doc);
        Draft draft = result.getDraft();

        assertEquals("low", draft.getParticipantType().getConfidence(),
                "多片 participantType 冲突 ⇒ draft 置信必须降 low（诚实步端到端，防路径名漂移）");
        // failures 在 orchestrator 边界位于 ExtractionResult；draft.extractionFailures 由 ImportJobService 落盘时写入
        assertTrue(result.getFailures().stream()
                        .anyMatch(f -> f.startsWith(ExtractionOrchestrator.PARTICIPANT_TYPE_CONFLICT_PREFIX)),
                "冲突 failure 须随 ExtractionResult 传出（供 ImportJobService 持久化）：" + result.getFailures());
    }

    /** 根因①最小诚实步：participantType 形态冲突持久化 + 置信降 low（不再只 log） */
    @Test
    void participantTypeConflictIsPersistedAndMarksLow() {
        String aRecon = "{\"participantType\":" + wNum(0, "page", 1, "个人赛") + "}";
        String bRecon = "{\"participantType\":" + wNum(1, "page", 2, "团体赛") + "}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(List.of("[source=page,ref=1] 个人赛"), 0, aRecon),
                        reconPart(List.of("[source=page,ref=2] 团体赛"), 0, bRecon)), failures);

        assertEquals(Integer.valueOf(0), merged.participantType.getValue(), "首个非 null 生效口径不变");
        assertTrue(failures.stream().anyMatch(f -> f.startsWith(ExtractionOrchestrator.PARTICIPANT_TYPE_CONFLICT_PREFIX)),
                "形态冲突须持久化入 failures：" + failures);
        assertTrue(ExtractionOrchestrator.reconDowngrades(failures).contains("participantType"),
                "participantType 置信须降 low");
    }

    /** Batch B W2：归并去重按 (姓名+号码) 确定性剔除重复，次键缺失不判重（防同名误并） */
    @Test
    void rosterDedupRemovesDuplicateNameAndJerseyButKeepsDistinctAndUnnumbered() {
        Draft.TeamMemberDraft a = member("张三", 7);
        Draft.TeamMemberDraft b = member("张三", 7);
        Draft.TeamMemberDraft c = member("张三", 8);
        Draft.TeamMemberDraft d = member("李四", null);
        Draft.TeamMemberDraft e = member("李四", null);
        List<Draft.TeamMemberDraft> target = new ArrayList<>();

        int removed = ExtractionOrchestrator.mergeTeamMembersDedup(target,
                List.of(a, b, c, d, e));

        assertEquals(1, removed, "仅 (张三,7) 的重复项被剔除");
        assertEquals(4, target.size());
        assertTrue(target.contains(d) && target.contains(e), "无号码的同名选手不判重（避免误并真实两人）");
    }

    /** Batch B W2：形态 A 按 (姓名+种子) 去重，且跨片段对已归并成员同样生效 */
    @Test
    void rosterDedupIsAppliedAcrossSegmentsForPlayers() {
        Draft.PlayerDraft a = player("张三", 1);
        Draft.PlayerDraft b = player("张三", 1);
        Draft.PlayerDraft c = player("张三", 2);
        List<Draft.PlayerDraft> target = new ArrayList<>(List.of(a));

        int removed = ExtractionOrchestrator.mergePlayersDedup(target, List.of(b, c));

        assertEquals(1, removed, "跨片段重复 (张三,1) 被剔除");
        assertEquals(2, target.size());
    }

    /** 形态 B 同机制：teams 同样保序合并 + 重叠区去重；元信息冲突只留痕不改产物 */
    @Test
    void mergeReconAppliesTheSameMechanismToFormBTeams() {
        List<String> aLines = List.of("[source=page,ref=1] 甲队");
        String aRecon = "{\"sportType\":" + wNum(1, "page", 1, "甲队")
                + ",\"participantType\":" + wNum(1, "page", 1, "甲队")
                + ",\"teams\":[{\"name\":" + wStr("甲队", "page", 1, "甲队") + "}]}";
        List<String> bLines = List.of("[source=page,ref=2] 甲队", "[source=page,ref=3] 乙队");
        String bRecon = "{\"sportType\":" + wNum(0, "page", 2, "甲队")
                + ",\"teams\":[{\"name\":" + wStr("甲队", "page", 2, "甲队") + "},"
                + "{\"name\":" + wStr("乙队", "page", 3, "乙队") + "}]}";
        List<String> failures = new ArrayList<>();

        SegmentJson.ReconResponse merged = ExtractionOrchestrator.mergeRecon(
                List.of(reconPart(aLines, 0, aRecon), reconPart(bLines, 1, bRecon)), failures);

        assertEquals(List.of("甲队", "乙队"), merged.teams.stream().map(t -> val(t.getName())).toList());
        assertTrue(failures.isEmpty(), "重叠区去重不告警：" + failures);
        assertNull(merged.divisions, "形态 B 不凭空造 divisions");
        assertEquals(Integer.valueOf(1), merged.sportType.getValue(),
                "分片元信息冲突仍按「首个非 null」生效（只记 WARN，不得隐式改产物）");
    }

    /** 长文档（>8000）走分片勘探：多片 prompt 带「本片为文档一部分」且为 v3，骨架保序、白名单含全部组别 */
    @Test
    void longDocumentGoesThroughChunkedReconAndKeepsSkeletonOrder() {
        ParsedDocument doc = longFormAPdfDoc();
        assertTrue(orchestrator.docSummary(doc).contains("摘要截断"), "夹具文档须超 v2 预算");
        glmRecon.add(chunkReconSingles());
        glmRecon.add(chunkReconDoublesOnlyMeta());
        glmRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        glmRule.put("「男子双打」", new LinkedList<>(List.of(ruleDivisionDoubles())));
        dsRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        dsRule.put("「男子双打」", new LinkedList<>(List.of(ruleDivisionDoubles())));
        glmRoster.add("{\"divisions\":[]}");
        glmRoster.add("{\"divisions\":[]}");
        dsRoster.add("{\"divisions\":[]}");
        dsRoster.add("{\"divisions\":[]}");

        ExtractionResult result = orchestrator.extract(doc);
        Draft d = result.getDraft();

        List<String> reconPrompts = promptLog.stream().filter(p -> p.contains("任务类型：勘探")).toList();
        assertEquals(2, reconPrompts.size(), "超预算文档必须发 2 次勘探（而不是 1 次带截断）");
        assertEquals(2, countCalls("GLM:勘探"));
        assertTrue(reconPrompts.get(0).contains("提示词版本 v7"), "分片路径随全局 v7");
        assertTrue(reconPrompts.get(0).contains("本片为文档一部分") && reconPrompts.get(0).contains("第 1/2 片"),
                "首片prompt 须带分片说明与序号：" + reconPrompts.get(0));
        assertTrue(reconPrompts.get(1).contains("第 2/2 片"), "尾片须带序号");
        assertTrue(reconPrompts.stream().allMatch(p -> p.contains("只输出本片可见的组别/队伍")),
                "分片措辞须限定本片范围");

        assertEquals(List.of("男子单打", "男子双打"),
                d.getDivisions().stream().map(div -> val(div.getName())).toList(), "骨架必须按文档顺序合并");
        assertEquals(Integer.valueOf(0), val(d.getSportType()), "元信息取首个非 null（片 1 给出）");
        assertTrue(promptLog.stream().filter(p -> p.contains("任务类型：名册抽取"))
                        .allMatch(p -> p.contains("男子单打、男子双打")),
                "名册白名单须含合并后的全量组别且保序（job14 根因）");
        assertTrue(result.getFailures().stream().anyMatch(f -> f.contains("组别男子单打未抽到成员")),
                "零成员组别须进 extractionFailures：" + result.getFailures());
        assertTrue(result.getFailures().stream().anyMatch(f -> f.contains("组别男子双打未抽到成员")));
    }

    /** 单片路径的 prompt 与 v2 逐字节一致（不带分片措辞、系统提示仍 v2） */
    @Test
    void singleChunkReconPromptIsByteIdenticalToV2Template() {
        ParsedDocument doc = pdfFormADoc();
        stubFormA();

        orchestrator.extract(doc);

        List<ChatMessage> v2Shape = new PromptBuilder().reconMessages(orchestrator.docSummary(doc));
        String expected = v2Shape.stream().map(ChatMessage::getText).collect(Collectors.joining("\n"));
        assertEquals(expected, promptLog.get(0), "≤8000 字符文档的勘探 prompt 须与单片模板逐字节一致");
        assertFalse(promptLog.get(0).contains("提示词版本 v7"), "单片不得用全局版本");
        assertFalse(promptLog.get(0).contains("本片为文档一部分"), "单片不得带分片措辞");
        assertEquals(1, countCalls("GLM:勘探"), "小文档不得起多次勘探（调用数与 v2 一致）");
    }

    /** 分片中某一片两次都坏 ⇒ 仅该段转人工、其余片骨架仍产出（不整单挂掉） */
    @Test
    void failedReconChunkDegradesToPartialSkeletonInsteadOfWholeDocumentManual() {
        ParsedDocument doc = longFormA3ChunkPdfDoc();
        // 首片（标题页所在）两次坏 JSON ⇒ 该段转人工；后续两片仍产出骨架与元信息
        glmRecon.add("这不是 JSON，只是随口一答");
        glmRecon.add("仍然不是 JSON");
        glmRecon.add(chunkReconSingles());
        glmRecon.add(chunkReconDoublesOnlyMeta());
        glmRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        glmRule.put("「男子双打」", new LinkedList<>(List.of(ruleDivisionDoubles())));
        dsRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        dsRule.put("「男子双打」", new LinkedList<>(List.of(ruleDivisionDoubles())));
        for (int i = 0; i < 3; i++) {
            glmRoster.add("{\"divisions\":[]}");
            dsRoster.add("{\"divisions\":[]}");
        }

        ExtractionResult result = orchestrator.extract(doc);

        assertEquals(List.of("男子单打", "男子双打"),
                result.getDraft().getDivisions().stream().map(div -> val(div.getName())).toList(),
                "仅坏片转人工，其余片骨架仍须合并产出（不整单转人工）");
        assertTrue(result.getFailures().stream().anyMatch(f -> f.contains("解析失败段转人工补录")
                        && f.contains("第1/3片")),
                "应记录到具体片：" + result.getFailures());
        assertEquals(Integer.valueOf(0), val(result.getDraft().getSportType()), "元信息仍从未坏的片取得");
    }

    /**
     * job24 观测核对：分片勘探<b>传输层失败</b>（GLM 慢时段把全局 180s 吃穿→重试耗尽→
     * SocketTimeoutException）时，也必须只把该段转人工、其余片骨架仍合并产出（不整单挂掉）。
     * 与「坏 JSON」路径不同：传输失败不做抽取级重发，attempt1 即降级。
     */
    @Test
    void timedOutReconChunkDegradesToPartialSkeletonInsteadOfWholeDocumentManual() {
        ParsedDocument doc = longFormA3ChunkPdfDoc();
        // 首片超时（传输层抛穿）；后两片正常
        AtomicInteger calls = new AtomicInteger();
        Answer<String> firstCallTimesOut = inv -> {
            if (calls.getAndIncrement() == 0) {
                throw new LlmClientException("LLM glm call failed after 3 attempt(s): "
                        + "Read timed out (root: SocketTimeoutException: Read timed out)");
            }
            return route(inv.getArgument(0), inv.getArgument(1));
        };
        doAnswer(firstCallTimesOut).when(client).completeJson(anyString(), anyList());
        doAnswer(firstCallTimesOut).when(client).completeJson(anyString(), anyList(), any(LlmCallOptions.class));
        glmRecon.add(chunkReconSingles());
        glmRecon.add(chunkReconDoublesOnlyMeta());
        glmRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        glmRule.put("「男子双打」", new LinkedList<>(List.of(ruleDivisionDoubles())));
        dsRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        dsRule.put("「男子双打」", new LinkedList<>(List.of(ruleDivisionDoubles())));
        for (int i = 0; i < 3; i++) {
            glmRoster.add("{\"divisions\":[]}");
            dsRoster.add("{\"divisions\":[]}");
        }

        ExtractionResult result = orchestrator.extract(doc);

        assertTrue(result.getFailures().stream().anyMatch(f -> f.contains("LLM 调用失败段转人工补录")
                        && f.contains("第1/3片") && f.contains("Read timed out")),
                "超时片必须逐片留痕：" + result.getFailures());
        assertTrue(result.getFailures().stream().noneMatch(f -> f.contains("文档结构未识别")),
                "还有完好片时不得整单转人工：" + result.getFailures());
        assertEquals(List.of("男子单打", "男子双打"),
                result.getDraft().getDivisions().stream().map(div -> val(div.getName())).toList(),
                "未超时片的骨架仍须合并产出");
        assertEquals(2, countCalls("GLM:勘探"),
                "超时片不做抽取级重发：仅两个完好片各起 1 次成功调用");
    }

    // ---------- ④b 勘探分片并行化（批量吞吐量瓶颈修复） ----------

    /** 勘探分片桩的观测容器（线程安全）：在飞峰值 / 发起线程 / 完成顺序 / 实际 prompt / 逐片应答与睡眠 */
    private static final class ReconProbe {
        final AtomicInteger inFlight = new AtomicInteger();
        final AtomicInteger peak = new AtomicInteger();
        final List<String> callerThreads = new CopyOnWriteArrayList<>();
        final List<String> prompts = new CopyOnWriteArrayList<>();
        /** 勘探调用完成的先后顺序（片序号 1 起）——用来证明并行下完成顺序确实与片序相反 */
        final List<Integer> completionOrder = new CopyOnWriteArrayList<>();
        final Map<Integer, String> responsesByOrdinal = new ConcurrentHashMap<>();
        final Map<Integer, Integer> sleepMillisByOrdinal = new ConcurrentHashMap<>();
        /** 单片（v2 路径，prompt 无「第 x/y 片」说明）的应答 */
        volatile String singleChunkResponse;

        ReconProbe respond(int ordinal, String json, int sleepMillis) {
            responsesByOrdinal.put(ordinal, json);
            sleepMillisByOrdinal.put(ordinal, sleepMillis);
            return this;
        }

        int totalReconCalls() {
            return callerThreads.size();
        }
    }

    /** 分片 prompt 里的片序号标记（「第 2/3 片」）——重试消息保留原 prompt ⇒ 同片重试也命中同一序号 */
    private static final Pattern RECON_CHUNK_ORDINAL = Pattern.compile("第 (\\d+)/(\\d+) 片");

    /**
     * 勘探分片专用线程安全桩（recon 并行用例）：按 prompt 里的「第 x/y 片」序号路由应答，
     * 每次调用睡片内预算的毫秒数并记录在飞峰值 / 发起线程名 / 完成顺序（皆线程安全）。
     * 规则映射按作用域标签路由（各组值不同 ⇒ 并行错组必被抓住）、名册统一返回空名单。
     */
    private LlmChatClient reconKeyedClient(ReconProbe probe, Map<String, String> glmRuleByScope,
                                           Map<String, String> dsRuleByScope) {
        LlmChatClient keyed = mock(LlmChatClient.class);
        Answer<String> answer = invocation -> {
            String provider = invocation.getArgument(0);
            List<ChatMessage> messages = invocation.getArgument(1);
            String joined = messages.stream().map(m -> m.getText() == null ? "" : m.getText())
                    .collect(Collectors.joining("\n"));
            if (joined.contains("任务类型：勘探")) {
                Matcher ordinalMatcher = RECON_CHUNK_ORDINAL.matcher(joined);
                int ordinal = ordinalMatcher.find() ? Integer.parseInt(ordinalMatcher.group(1)) : 0; // 0 = 单片 v2 路径
                probe.callerThreads.add(Thread.currentThread().getName());
                probe.prompts.add(joined);
                int now = probe.inFlight.incrementAndGet();
                probe.peak.accumulateAndGet(now, Math::max);
                try {
                    Thread.sleep(ordinal == 0 ? 0L : probe.sleepMillisByOrdinal.getOrDefault(ordinal, 0));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError("勘探桩调用被取消（并行熔断后 cancel(true) 的预期行为）", e);
                } finally {
                    probe.inFlight.decrementAndGet();
                }
                String v = ordinal == 0 ? probe.singleChunkResponse : probe.responsesByOrdinal.get(ordinal);
                if (v == null) {
                    throw new AssertionError("意外的勘探调用：第 " + ordinal + " 片缺少桩应答（" + provider + "）");
                }
                probe.completionOrder.add(ordinal);
                return v;
            }
            if (joined.contains("任务类型：规则映射")) {
                Map<String, String> byScope = "glm".equals(provider) ? glmRuleByScope : dsRuleByScope;
                for (Map.Entry<String, String> e : byScope.entrySet()) {
                    if (joined.contains(e.getKey())) {
                        return e.getValue();
                    }
                }
                throw new AssertionError("规则映射调用缺少可识别的作用域标签（" + provider + "）");
            }
            if (joined.contains("任务类型：名册抽取")) {
                return "{\"divisions\":[]}";
            }
            throw new AssertionError("无法识别的 LLM 调用任务（" + provider + "）");
        };
        when(keyed.completeJson(anyString(), anyList())).thenAnswer(answer);
        when(keyed.completeJson(anyString(), anyList(), any(LlmCallOptions.class))).thenAnswer(answer);
        return keyed;
    }

    /** 分片勘探桩（并行用例·中片）：元信息全 null（考验「首个非 null」），另给两个新组别 */
    private String chunkReconDoublesAndMixed() {
        return "{\"divisions\":[{\"name\":" + wStr("男子双打", "page", 1, "名单行-15")
                + ",\"playerCount\":" + wNum(2, "page", 1, "名单行-15") + "}"
                + ",{\"name\":" + wStr("混合双打", "page", 1, "名单行-16")
                + ",\"playerCount\":" + wNum(2, "page", 1, "名单行-16") + "}]}";
    }

    /** 分片勘探桩（并行用例·尾片）：重叠区重复的混合双打（须去重）+ 与首片冲突的 sportType + 新组别 */
    private String chunkReconTailDedupAndNewDivision(String overlapQuote) {
        return "{\"sportType\":" + wNum(1, "page", 1, overlapQuote)
                + ",\"divisions\":[{\"name\":" + wStr("混合双打", "page", 1, overlapQuote)
                + ",\"playerCount\":" + wNum(2, "page", 1, overlapQuote) + "}"
                + ",{\"name\":" + wStr("青年组单打", "page", 1, overlapQuote)
                + ",\"playerCount\":" + wNum(1, "page", 1, overlapQuote) + "}]}";
    }

    /** 该片重叠行（= 上一片尾部原行）里的定位标签「名单行-N」，用作 evidence quote 以触发重叠区去重 */
    private static String overlapTag(ExtractionOrchestrator.ReconChunk chunk) {
        String line = chunk.lines().get(0);
        int from = line.indexOf("名单行-");
        int to = from < 0 ? -1 : line.indexOf(' ', from);
        assertTrue(from >= 0, "夹具行须带「名单行-N」标签：" + line);
        return to < 0 ? line : line.substring(from, to);
    }

    /** 四个组别的规则映射桩（按作用域路由，单打/双打值不同 ⇒ 并行错组会立即被抓住） */
    private Map<String, String> rulesForFourDivisions() {
        Map<String, String> byScope = new LinkedHashMap<>();
        byScope.put("「男子单打」", ruleDivisionSingles());
        byScope.put("「男子双打」", ruleDivisionDoubles());
        byScope.put("「混合双打」", ruleDivisionDoubles());
        byScope.put("「青年组单打」", ruleDivisionSingles());
        return byScope;
    }

    /**
     * 勘探分片并行 == 串行：骨架保序 / 元信息首个非 null / 仅重叠区去重三类语义逐项一致，
     * 而并行路径的<b>完成顺序与片序相反</b>（首片睡最久、尾片最快）⇒ 若按下标不保序就一定会错。
     */
    @Test
    void reconChunkParallelEqualsSerialForSkeletonOrderAndMergeSemantics() {
        ParsedDocument doc = longFormA3ChunkPdfDoc();
        StringBuilder summary = new StringBuilder();
        for (String block : orchestrator.docSummaryBlocks(doc)) {
            summary.append(block);
        }
        List<ExtractionOrchestrator.ReconChunk> chunks = ExtractionOrchestrator.chunkSummary(summary.toString());
        assertEquals(3, chunks.size(), "夹具须切 3 片（并行才有可观测的错序风险）");
        String overlapQuote = overlapTag(chunks.get(2));

        Map<String, String> glmRule = rulesForFourDivisions();
        Map<String, String> dsRule = new LinkedHashMap<>(glmRule);

        ReconProbe serialProbe = new ReconProbe();
        serialProbe.respond(1, chunkReconSingles(), 120)
                .respond(2, chunkReconDoublesAndMixed(), 60)
                .respond(3, chunkReconTailDedupAndNewDivision(overlapQuote), 30);
        ExtractionOrchestrator serial = new ExtractionOrchestrator(
                reconKeyedClient(serialProbe, glmRule, dsRule), "glm", "deepseek", 100, 1);
        ExtractionResult serialResult = serial.extract(doc);

        ReconProbe parallelProbe = new ReconProbe();
        parallelProbe.respond(1, chunkReconSingles(), 120)
                .respond(2, chunkReconDoublesAndMixed(), 60)
                .respond(3, chunkReconTailDedupAndNewDivision(overlapQuote), 30);
        ExtractionOrchestrator parallel = new ExtractionOrchestrator(
                reconKeyedClient(parallelProbe, glmRule, dsRule), "glm", "deepseek", 100, 4);
        ExtractionResult parallelResult = parallel.extract(doc);

        assertEquals(1, serialProbe.peak.get(), "并行度=1 ⇒ 勘探不建池、分片调用不得重叠（旧行为逐字不变）");
        assertTrue(serialProbe.callerThreads.stream().allMatch("main"::equals),
                "串行路径必须在调用线程上跑完（不新建线程）：" + serialProbe.callerThreads);
        assertEquals(List.of(1, 2, 3), serialProbe.completionOrder, "串行完成顺序 = 片序");
        assertTrue(parallelProbe.peak.get() > 1,
                "并行度=4 ⇒ 勘探分片须真实重叠（GLM 慢时段单片 ~287s 串行就是吞吐瓶颈），实测峰值="
                        + parallelProbe.peak.get());
        assertTrue(parallelProbe.callerThreads.stream().anyMatch(t -> t.startsWith("roster-seg-")),
                "并行路径必须复用名册/规则映射同一执行器线程：" + parallelProbe.callerThreads);
        assertEquals(List.of(3, 2, 1), parallelProbe.completionOrder,
                "并行完成顺序须与片序相反（否则本用例没真正检验错序风险）");
        assertEquals(3, parallelProbe.totalReconCalls(),
                "每片只起 1 次勘探（并行化不得重发好片）");
        assertEquals(3, serialProbe.totalReconCalls());
        assertEquals(serial.getLastLlmCallCount(), parallel.getLastLlmCallCount(),
                "勘探调用计数纳入同一 llmCalls 配额（总数与并行度无关）");
        assertEquals(jsonOf(serialResult.getDraft()), jsonOf(parallelResult.getDraft()),
                "并行 Draft 必须与串行逐字节一致（骨架顺序 / 元信息 / 去重 / 置信合成全部同形）");
        assertEquals(serialResult.getFailures(), parallelResult.getFailures(),
                "failures 追加顺序不得受并发影响");

        List<Draft.DivisionDraft> divisions = parallelResult.getDraft().getDivisions();
        assertEquals(List.of("男子单打", "男子双打", "混合双打", "青年组单打"), divisionNames(divisions),
                "骨架必须按片序（文档序）合并：完成最晚的首片仍排第一，重叠区同名只留一份");
        assertEquals(Integer.valueOf(0), val(parallelResult.getDraft().getSportType()),
                "元信息取首个非 null：尾片先完成也不得覆盖首片的 sportType");
        assertEquals(Integer.valueOf(1), val(divisions.get(0).getPlayerCount()), "第 0 组是单打的 playerCount=1");
        assertEquals(Integer.valueOf(2), val(divisions.get(2).getPlayerCount()), "混合双打不得与男子双打合并或错组");
        assertEquals(Integer.valueOf(1), val(divisions.get(3).getPlayerCount()), "青年组单打排在尾片位置");
        assertEquals(Integer.valueOf(1), val(divisions.get(0).getRuleMapping().getTournamentType()),
                "按下标保序：第 0 组只能是单打的「小组赛+淘汰」");
        assertEquals(Integer.valueOf(0), val(divisions.get(1).getRuleMapping().getTournamentType()),
                "第 1 组只能是双打的「纯淘汰」（并行下不得错组）");
        assertTrue(parallelResult.getFailures().stream().noneMatch(f -> f.contains("同名组别")),
                "重叠区重复不得走「非重叠区保留两者」分支：" + parallelResult.getFailures());
    }

    /** 并行下的坏片降级与串行一致：该片记「第 x/3 片」failure、其余片骨架照常合并，不整单挂 */
    @Test
    void badReconChunkDegradesIdenticallyUnderParallelism() {
        ParsedDocument doc = longFormA3ChunkPdfDoc();
        StringBuilder summary = new StringBuilder();
        for (String block : orchestrator.docSummaryBlocks(doc)) {
            summary.append(block);
        }
        String overlapQuote = overlapTag(ExtractionOrchestrator.chunkSummary(summary.toString()).get(2));
        Map<String, String> glmRule = rulesForFourDivisions();
        Map<String, String> dsRule = new LinkedHashMap<>(glmRule);

        ExtractionResult serialResult = null;
        ExtractionResult parallelResult = null;
        ReconProbe parallelProbe = new ReconProbe();
        int[] peaks = new int[2];
        for (int round = 0; round < 2; round++) {
            boolean parallelRun = round == 1;
            ReconProbe probe = parallelRun ? parallelProbe : new ReconProbe();
            // 中片两次都坏 JSON（重试也命中同一桩）⇒ 仅该段转人工
            probe.respond(1, chunkReconSingles(), parallelRun ? 120 : 0)
                    .respond(2, "这不是 JSON，只是随口一答", parallelRun ? 60 : 0)
                    .respond(3, chunkReconTailDedupAndNewDivision(overlapQuote), parallelRun ? 30 : 0);
            ExtractionOrchestrator orch = new ExtractionOrchestrator(
                    reconKeyedClient(probe, glmRule, dsRule), "glm", "deepseek", 100, parallelRun ? 4 : 1);
            ExtractionResult result = orch.extract(doc);
            peaks[round] = probe.peak.get();
            if (parallelRun) {
                parallelResult = result;
            } else {
                serialResult = result;
            }
        }

        assertEquals(1, peaks[0], "并行度=1 仍为串行");
        assertTrue(peaks[1] > 1, "并行度=4 ⇒ 坏片不阻塞其余片（实测峰值=" + peaks[1] + "）");
        String expectedFailure = "解析失败段转人工补录：勘探（文档摘要 第2/3片）";
        assertTrue(serialResult.getFailures().contains(expectedFailure),
                "串行基线应先挂中片：" + serialResult.getFailures());
        assertEquals(serialResult.getFailures(), parallelResult.getFailures(),
                "并行坏片的 failures 内容与顺序必须与串行逐字一致（按片序落全局）");
        assertEquals(jsonOf(serialResult.getDraft()), jsonOf(parallelResult.getDraft()),
                "并行坏片的部分骨架产物与串行逐字节一致");
        assertEquals(List.of("男子单打", "混合双打", "青年组单打"),
                divisionNames(parallelResult.getDraft().getDivisions()),
                "坏片降级后其余片骨架仍按片序合并");
        assertTrue(parallelResult.getFailures().stream().noneMatch(f -> f.contains("文档结构未识别")),
                "还有完好片时不得整单转人工：" + parallelResult.getFailures());
        assertEquals(4, parallelProbe.totalReconCalls(),
                "坏片只做抽取级重试（共 2 次），好片各 1 次");
    }

    /** 单片（小文档）即使并行度=4 也不建池、不发第 2 次勘探，prompt 与 v2 逐字节一致 */
    @Test
    void singleChunkReconSkipsThePoolEvenAtParallelismFour() {
        ParsedDocument doc = pdfFormADoc();
        Map<String, String> glmRule = new LinkedHashMap<>();
        glmRule.put("「男子单打」", ruleDivisionSingles());
        glmRule.put("「男子双打」", ruleDivisionDoubles());
        Map<String, String> dsRule = new LinkedHashMap<>(glmRule);
        ReconProbe probe = new ReconProbe();
        probe.singleChunkResponse = reconFormA();

        ExtractionResult result = new ExtractionOrchestrator(
                reconKeyedClient(probe, glmRule, dsRule), "glm", "deepseek", 100, 4).extract(doc);

        assertEquals(1, probe.totalReconCalls(), "≤8000 字符文档不得起多次勘探");
        assertEquals(1, probe.peak.get(), "单片 ⇒ 不建池、不重叠");
        assertEquals("main", probe.callerThreads.get(0),
                "单片必须在调用线程直调（并行度=4 也不建池）：" + probe.callerThreads);
        String expected = new PromptBuilder().reconMessages(orchestrator.docSummary(doc)).stream()
                .map(ChatMessage::getText).collect(Collectors.joining("\n"));
        assertEquals(expected, probe.prompts.get(0), "单片勘探 prompt 须与 v2 逐字节一致");
        assertFalse(probe.prompts.get(0).contains("本片为文档一部分"), "单片不得带分片措辞");
        assertEquals(2, result.getDraft().getDivisions().size(), "单片路径骨架产物不变");
    }

    /** 配额熔断在并行勘探下语义不变：整单中止（LLM_QUOTA）、计数既不越界也不放过 */
    @Test
    void reconQuotaFuseStillAbortsTheWholeJobUnderParallelism() {
        ParsedDocument doc = longFormA3ChunkPdfDoc();
        ReconProbe probe = new ReconProbe();
        probe.respond(1, chunkReconSingles(), 120)
                .respond(2, chunkReconDoublesAndMixed(), 60)
                .respond(3, chunkReconTailDedupAndNewDivision("名单行-21"), 30);
        Map<String, String> glmRule = rulesForFourDivisions();

        ExtractionOrchestrator limited = new ExtractionOrchestrator(
                reconKeyedClient(probe, glmRule, new LinkedHashMap<>(glmRule)), "glm", "deepseek", 1, 4);

        ExtractionAbortException ex = assertThrows(ExtractionAbortException.class, () -> limited.extract(doc));

        assertEquals("LLM_QUOTA", ex.getCode(), "并行改造不得改变熔断失败码");
        assertTrue(ex.getMessage().contains("上限 1") && ex.getMessage().contains("导入中止"),
                "文案格式不变：" + ex.getMessage());
        assertEquals(1, limited.getLastLlmCallCount(), "并行下配额 CAS 占位既不越界也不少于上限");
    }

    /** 规则映射并行 == 串行：Draft JSON / failures / 调用数逐项相等，且并行确实重叠 */
    @Test
    void ruleMappingParallelEqualsSerialForFormADivisions() {
        ParsedDocument doc = pdfFormADoc();
        Map<String, String> glmRuleByScope = new LinkedHashMap<>(Map.of(
                "「男子单打」", ruleDivisionSingles(), "「男子双打」", ruleDivisionDoubles()));
        Map<String, String> dsRuleByScope = new LinkedHashMap<>(glmRuleByScope);

        AtomicInteger serialInFlight = new AtomicInteger();
        AtomicInteger serialPeak = new AtomicInteger();
        ExtractionOrchestrator serial = new ExtractionOrchestrator(
                aKeyedClient(glmRuleByScope, dsRuleByScope, serialInFlight, serialPeak),
                "glm", "deepseek", 100, 1);
        ExtractionResult serialResult = serial.extract(doc);

        AtomicInteger parallelInFlight = new AtomicInteger();
        AtomicInteger parallelPeak = new AtomicInteger();
        ExtractionOrchestrator parallel = new ExtractionOrchestrator(
                aKeyedClient(glmRuleByScope, dsRuleByScope, parallelInFlight, parallelPeak),
                "glm", "deepseek", 100, 4);
        ExtractionResult parallelResult = parallel.extract(doc);

        assertEquals(1, serialPeak.get(), "并行度=1 ⇒ 规则映射不建池、不重叠（旧行为逐字不变）");
        assertTrue(parallelPeak.get() > 1, "并行度=4 ⇒ 逐组规则映射须真实重叠，实测峰值=" + parallelPeak.get());
        assertEquals(serial.getLastLlmCallCount(), parallel.getLastLlmCallCount(), "调用总数与并行度无关");
        assertEquals(jsonOf(serialResult.getDraft()), jsonOf(parallelResult.getDraft()),
                "并行 Draft 必须与串行逐字节一致（含规则映射归属、failures、stats）");
        assertEquals(serialResult.getFailures(), parallelResult.getFailures(), "failures 顺序不得受并发影响");
        List<Draft.DivisionDraft> divisions = parallelResult.getDraft().getDivisions();
        assertEquals(2, divisions.size());
        assertEquals("OK", divisions.get(0).getRuleMapping().getStatus(), "按组别下标保序归并：第 0 组拿单打规则");
        assertEquals("OK", divisions.get(1).getRuleMapping().getStatus());
        assertEquals(Integer.valueOf(1), val(divisions.get(0).getRuleMapping().getTournamentType()),
                "按下标保序归并：第 0 组只能是单打的「小组赛+淘汰」");
        assertEquals(Integer.valueOf(0), val(divisions.get(1).getRuleMapping().getTournamentType()),
                "第 1 组只能是双打的「纯淘汰」（并行下不得错组）");
    }

    /** 骨架组别 0 成员：静默漏抽进 failures；名册显式返回空名单则只记日志不告警 */
    @Test
    void silentlySkippedDivisionWarnsButExplicitEmptyRosterDoesNot() {
        glmRecon.add(reconFormA());
        glmRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        glmRule.put("「男子双打」", new LinkedList<>(List.of(ruleDivisionDoubles())));
        dsRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        dsRule.put("「男子双打」", new LinkedList<>(List.of(ruleDivisionDoubles())));
        glmRoster.add("{\"divisions\":[]}");
        glmRoster.add("{\"divisions\":[]}");
        glmRoster.add(rosterSingles());
        glmRoster.add("{\"divisions\":[]}");
        dsRoster.add("{\"divisions\":[]}");
        dsRoster.add("{\"divisions\":[]}");
        dsRoster.add(rosterSingles());
        dsRoster.add("{\"divisions\":[]}");

        ExtractionResult result = orchestrator.extract(pdfFormADoc());

        assertEquals(4, result.getDraft().getDivisions().get(0).getPlayers().size());
        assertTrue(result.getDraft().getDivisions().get(1).getPlayers().isEmpty());
        assertTrue(result.getFailures().stream().anyMatch(f -> f.contains("组别男子双打未抽到成员")),
                "静默漏抽须可观测：" + result.getFailures());
        assertFalse(result.getFailures().stream().anyMatch(f -> f.contains("组别男子单打未抽到成员")),
                "有成员的组别不得告警");

        // 名册显式返回该组但名单为空 ⇒ 已经“看见”该组，不记告警（防噪声）
        glmRecon.clear();
        glmRule.clear();
        dsRule.clear();
        glmRoster.clear();
        dsRoster.clear();
        glmRecon.add(reconFormA());
        glmRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        glmRule.put("「男子双打」", new LinkedList<>(List.of(ruleDivisionDoubles())));
        dsRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        dsRule.put("「男子双打」", new LinkedList<>(List.of(ruleDivisionDoubles())));
        String emptyDoubles = "{\"divisions\":[{\"name\":\"男子双打\",\"players\":[]}]}";
        for (int i = 0; i < 4; i++) {
            glmRoster.add(i == 2 ? rosterSingles() : emptyDoubles);
            dsRoster.add(i == 2 ? rosterSingles() : emptyDoubles);
        }

        ExtractionResult explicit = orchestrator.extract(pdfFormADoc());

        assertFalse(explicit.getFailures().stream().anyMatch(f -> f.contains("未抽到成员")),
                "显式空名单不应告警：" + explicit.getFailures());
    }

    // ---------- ⓪ job18：单支匿名队伍/单个匿名组别的名册全漏修复 ----------

    /** 形态 B 单页匿名队名册夹具（job18 形状：全文无队名，黄金故意 name=null ⇒ 编造队名应计错） */
    private static ParsedDocument pdfAnonymousTeamDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1,
                "2026 排球锦标赛 参赛名单\n1 张三 主攻 队长\n2 李四 自由人\n3 王五 副攻\n4 赵六 二传"));
        return new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1, "示例-匿名队名册.pdf",
                "sha256:fake-anon-b", units);
    }

    /** 形态 A 单页匿名组别夹具（同一个 bug 的个人赛形态） */
    private static ParsedDocument pdfAnonymousDivisionDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, "报名名单\n1 张三\n2 李四\n3 王五"));
        return new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1, "示例-匿名组别名册.pdf",
                "sha256:fake-anon-a", units);
    }

    /** 勘探骨架：单支匿名队（teams=[{name:null}]）——与 job18 draft 完全同形 */
    private String reconAnonymousTeam() {
        return "{\"sportType\":" + wNum(1, "page", 1, "2026 排球锦标赛 参赛名单")
                + ",\"participantType\":" + wNum(1, "page", 1, "2026 排球锦标赛 参赛名单")
                + ",\"tournament\":{\"name\":" + wStr("2026 排球锦标赛", "page", 1, "2026 排球锦标赛 参赛名单") + "}"
                + ",\"teams\":[{\"name\":" + W_NULL + "}]}";
    }

    /** 勘探骨架：单个匿名组别（divisions=[{name:null, playerCount:1}]） */
    private String reconAnonymousDivision() {
        return "{\"sportType\":" + wNum(0, "page", 1, "报名名单")
                + ",\"participantType\":" + wNum(0, "page", 1, "报名名单")
                + ",\"tournament\":{\"name\":" + wStr("2026 羽毛球赛", "page", 1, "报名名单") + "}"
                + ",\"divisions\":[{\"name\":" + W_NULL + ",\"playerCount\":" + wNum(1, "page", 1, "报名名单") + "}]}";
    }

    /** 页证据排球成员（匿名队名册同样带号码/队长/自由人） */
    private static String vPageMember(String name, int page, String quote, int jersey, boolean captain,
                                      boolean libero) {
        return "{\"name\":{\"value\":\"" + name + "\",\"evidence\":[" + ev("page", page, quote) + "]}"
                + ",\"jerseyNumber\":{\"value\":" + jersey + "}"
                + ",\"libero\":{\"value\":" + libero + "}"
                + ",\"captain\":{\"value\":" + captain + "}}";
    }

    /** 名册响应（形态 B 匿名）：模型按新措辞输出 {@code "name":null} + 全部成员 */
    private static String anonRosterTeamNullName() {
        return "{\"teams\":[{\"name\":null,\"members\":["
                + vPageMember("张三", 1, "1 张三 主攻 队长", 1, true, false) + ","
                + vPageMember("李四", 1, "2 李四 自由人", 2, false, true) + ","
                + vPageMember("王五", 1, "3 王五 副攻", 3, false, false) + ","
                + vPageMember("赵六", 1, "4 赵六 二传", 4, false, false)
                + "]}]}";
    }

    /** 名册响应（形态 A 匿名）：{@code "name":null} + 全部参赛方 */
    private static String anonRosterDivisionNullName() {
        return "{\"divisions\":[{\"name\":null,\"players\":["
                + "{\"name\":" + wStr("张三", "page", 1, "1 张三") + ",\"seed\":" + wNum(1, "page", 1, "1 张三") + "},"
                + "{\"name\":" + wStr("李四", "page", 1, "2 李四") + ",\"seed\":" + W_NULL + "},"
                + "{\"name\":" + wStr("王五", "page", 1, "3 王五") + ",\"seed\":" + W_NULL + "}"
                + "]}]}";
    }

    /** 取最近一次名册抽取调用的 prompt 文本（验证实际发出去的措辞） */
    private String lastRosterPrompt() {
        for (int i = promptLog.size() - 1; i >= 0; i--) {
            if (promptLog.get(i).contains("任务类型：名册抽取")) {
                return promptLog.get(i);
            }
        }
        throw new AssertionError("桩未收到名册抽取调用：" + promptLog.size());
    }

    /** job18 端到端：单支匿名队 ⇒ prompt 换唯一实体措辞、名册按下标 0 归并、队名保持 null（不编造） */
    @Test
    void anonymousSingleTeamRosterMergesIntoIndexZeroWithoutFabricatingName() {
        glmRecon.add(reconAnonymousTeam());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add(anonRosterTeamNullName());
        dsRoster.add(anonRosterTeamNullName());

        ExtractionResult result = orchestrator.extract(pdfAnonymousTeamDoc());

        String rosterPrompt = lastRosterPrompt();
        assertTrue(rosterPrompt.contains("一律归入该唯一实体"), "单匿名队须换唯一实体措辞：" + rosterPrompt);
        assertFalse(rosterPrompt.contains("一律跳过"), "白名单空集时不得再让模型「无法归属即跳过」（全漏根因）");

        List<Draft.TeamDraft> teams = result.getDraft().getTeams();
        assertEquals(1, teams.size());
        assertEquals(4, teams.get(0).getMembers().size(), "整张名单必须归入唯一实体，不得静默丢弃");
        assertNull(val(teams.get(0).getName()), "文档未给队名 ⇒ 骨架 name 保持 null，不得被名册回填写入编造名");
        assertTrue(result.getFailures().stream().noneMatch(f -> f.contains("名单归属失败")),
                "匿名唯一实体不得再记归属失败：" + result.getFailures());
        assertTrue(result.getFailures().stream().noneMatch(f -> f.contains("多个未命名实体")),
                "单匿名实体走归并分支，不需人工核对告警：" + result.getFailures());
        List<String> members = teams.get(0).getMembers().stream().map(m -> val(m.getName())).toList();
        assertEquals(List.of("张三", "李四", "王五", "赵六"), members, "成员顺序按名册返回顺序保留");
        assertEquals(Boolean.TRUE, val(teams.get(0).getMembers().get(0).getCaptain()));
        assertEquals(Boolean.TRUE, val(teams.get(0).getMembers().get(1).getLibero()));
        assertEquals(Integer.valueOf(4), val(teams.get(0).getMembers().get(3).getJerseyNumber()));
    }

    /** 形态 A 同理：单个匿名组别 ⇒ 参赛方按下标 0 归并（rosterMessages:170 同机制） */
    @Test
    void anonymousSingleDivisionFormAMergesIntoIndexZero() {
        glmRecon.add(reconAnonymousDivision());
        glmRule.put("「未命名」", new LinkedList<>(List.of(ruleDivisionSingles())));
        dsRule.put("「未命名」", new LinkedList<>(List.of(ruleDivisionSingles())));
        glmRoster.add(anonRosterDivisionNullName());
        dsRoster.add(anonRosterDivisionNullName());

        ExtractionResult result = orchestrator.extract(pdfAnonymousDivisionDoc());

        assertTrue(lastRosterPrompt().contains("本文档仅一个组别"), "形态 A 单匿名组别同换措辞");
        List<Draft.DivisionDraft> divisions = result.getDraft().getDivisions();
        assertEquals(1, divisions.size());
        assertEquals(3, divisions.get(0).getPlayers().size(), "参赛方行必须归入唯一组别");
        assertNull(val(divisions.get(0).getName()));
        assertTrue(result.getFailures().stream().noneMatch(f -> f.contains("名单归属失败")
                || f.contains("未抽到成员")), "匿名归并后不得再静默/误告警：" + result.getFailures());
    }

    /** 多个匿名实体：保留「一律跳过」措辞（宁缺勿乱归）+ extractionFailures 记人工核对告警 */
    @Test
    void multipleUnnamedEntitiesKeepSkipWordingAndRecordManualReviewFailure() {
        glmRecon.add("{\"sportType\":" + wNum(1, "page", 1, "2026 排球锦标赛 参赛名单")
                + ",\"participantType\":" + wNum(1, "page", 1, "2026 排球锦标赛 参赛名单")
                + ",\"tournament\":{\"name\":" + wStr("2026 排球锦标赛", "page", 1, "2026 排球锦标赛 参赛名单") + "}"
                + ",\"teams\":[{\"name\":" + W_NULL + "},{\"name\":" + W_NULL + "}]}");
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add("{\"teams\":[{\"name\":\"甲队\",\"members\":["
                + vPageMember("张三", 1, "1 张三 主攻 队长", 1, true, false) + "]}]}");
        dsRoster.add("{\"teams\":[]}");

        ExtractionResult result = orchestrator.extract(pdfAnonymousTeamDoc());

        String rosterPrompt = lastRosterPrompt();
        assertTrue(rosterPrompt.contains("已知队伍（只能归入这些队伍，无法确定归属的成员一律跳过，不要编造归属）：\n"),
                "多个匿名实体仍走原跳过措辞（冒号后为空，与改造前逐字节一致）");
        assertFalse(rosterPrompt.contains("唯一实体"), "归并目标不唯一时绝不得提示「全部归入唯一实体」");
        assertTrue(result.getFailures().stream().anyMatch(f -> f.contains("多个未命名实体，名册归属不确定，请人工核对")),
                "静默全漏必须升级为可见告警：" + result.getFailures());
        assertEquals(1, result.getFailures().stream().filter(f -> f.contains("多个未命名实体")).count(),
                "同一次抽取只记一条该告警");
        assertEquals(0, result.getDraft().getTeams().get(0).getMembers().size(), "多匿名实体不得乱归到队 0");
        assertEquals(0, result.getDraft().getTeams().get(1).getMembers().size(), "也不得乱归到队 1");
        assertTrue(result.getFailures().stream().anyMatch(f -> f.contains("名单归属失败") && f.contains("甲队")),
                "多匿名实体下模型自行给出的队名仍不得当作归属依据（走人工）：" + result.getFailures());
        assertNull(val(result.getDraft().getTeams().get(0).getName()),
                "骨架队名保持 null，不得被名册响应里的任意值回填");
    }

    /**
     * 结构校验匿名分支（本批新增的前提条件）：若不放行 {@code name=null}，模型按新措辞输出会被
     * 判结构错误、重试后整段转人工（把静默漏抽换成整段失败）。命名路径必须依旧报错。
     */
    @Test
    void rosterStructureValidationToleratesNullEntityNameOnlyInAnonymousMode() throws Exception {
        SegmentJson.RosterFormB named = SegmentJson.MAPPER.readValue(
                "{\"teams\":[{\"name\":null,\"members\":[" + vPageMember("张三", 1, "1 张三 主攻 队长", 1, true, false)
                        + "]}]}", SegmentJson.RosterFormB.class);
        assertNotNull(SegmentJson.validateRosterFormB(named), "命名模式下 name=null 仍须判结构错误");
        assertTrue(SegmentJson.validateRosterFormB(named).contains("teams[].name 缺失或为空"),
                "错误文案逐字不变");
        assertNull(SegmentJson.validateRosterFormB(named, true), "匿名唯一模式须放行");

        SegmentJson.RosterFormB blank = SegmentJson.MAPPER.readValue(
                "{\"teams\":[{\"name\":\"   \",\"members\":[]}]}", SegmentJson.RosterFormB.class);
        assertNull(SegmentJson.validateRosterFormB(blank, true));
        assertNull(blank.teams.get(0).name, "空白队名在匿名模式下归一为 null");
        assertNotNull(SegmentJson.validateRosterFormB(blank), "命名模式下空白队名依旧报错");

        SegmentJson.RosterFormA division = SegmentJson.MAPPER.readValue(
                "{\"divisions\":[{\"name\":null,\"players\":[]}]}", SegmentJson.RosterFormA.class);
        assertNotNull(SegmentJson.validateRosterFormA(division));
        assertNull(SegmentJson.validateRosterFormA(division, true));
    }

    /** 匿名唯一骨架判定：仅「恰好 1 个实体且它无名称」为真（null/多实体/有名字均为假） */
    @Test
    void anonymousSingleSkeletonPredicateStaysNarrow() {
        Draft.TeamDraft anon = new Draft.TeamDraft();
        Draft.TeamDraft namedTeam = new Draft.TeamDraft();
        Draft.Wrapped<String> namedValue = new Draft.Wrapped<>();
        namedValue.setValue("甲队");
        namedTeam.setName(namedValue);
        Draft.TeamDraft blankName = new Draft.TeamDraft();
        Draft.Wrapped<String> blankValue = new Draft.Wrapped<>();
        blankValue.setValue("   ");
        blankName.setName(blankValue);

        assertTrue(ExtractionOrchestrator.isUnnamedSingleSkeleton(List.of(anon)), "单队无名⇒真");
        assertTrue(ExtractionOrchestrator.isUnnamedSingleSkeleton(List.of(blankName)), "仅空白队名同视无名");
        assertFalse(ExtractionOrchestrator.isUnnamedSingleSkeleton(List.of(namedTeam)), "单队有名⇒假");
        assertFalse(ExtractionOrchestrator.isUnnamedSingleSkeleton(List.of(anon, anon)), "两匿名队⇒假（归并目标不唯一）");
        assertFalse(ExtractionOrchestrator.isUnnamedSingleSkeleton(List.of()), "空骨架⇒假");
        assertFalse(ExtractionOrchestrator.isUnnamedSingleSkeleton(null), "另一形态的 null 列表⇒假");
        assertTrue(ExtractionOrchestrator.isAnonymousUnique(List.of(), 1));
        assertFalse(ExtractionOrchestrator.isAnonymousUnique(List.of(), 2));
        assertFalse(ExtractionOrchestrator.isAnonymousUnique(List.of(), 0));
        assertFalse(ExtractionOrchestrator.isAnonymousUnique(List.of("甲队", "乙队"), 3),
                "部分实体有名⇒仍走命名措辞（宁缺勿乱归）");
    }

    /** 匿名归并下并行 == 串行（六段名册、全部归下标 0）：「匿名回退是确定性映射」的硬保证 */
    @Test
    void anonymousMergeStaysDeterministicUnderParallelism() {
        ParsedDocument doc = excelSixSegmentRosterDoc();
        Map<String, String> glm = anonResponses(bRosterResponses(0));
        Map<String, String> ds = anonResponses(bRosterResponses(0));

        ExtractionResult serial = new ExtractionOrchestrator(
                bKeyedClient(glm, ds, null, null, true), "glm", "deepseek", 100, 1).extract(doc);
        ExtractionResult parallel = new ExtractionOrchestrator(
                bKeyedClient(glm, ds, null, null, true), "glm", "deepseek", 100, 4).extract(doc);

        assertEquals(1, serial.getDraft().getTeams().size(), "骨架只有一支匿名队");
        assertEquals(30, serial.getDraft().getTeams().get(0).getMembers().size(),
                "六段共 30 人全部按下标 0 归并，零静默丢失");
        assertNull(val(serial.getDraft().getTeams().get(0).getName()));
        assertEquals(jsonOf(serial.getDraft()), jsonOf(parallel.getDraft()),
                "匿名归并同样必须段序确定（并行与串行逐字节一致）");
        assertEquals(serial.getFailures(), parallel.getFailures(), "failures 不受并发完成序影响");
        assertTrue(serial.getFailures().stream().noneMatch(f -> f.contains("名单归属失败")),
                "匿名模式不得记归属失败：" + serial.getFailures());
    }

    /** 把既有六段响应的实体名换成 null（模型按匿名措辞的输出形状） */
    private static Map<String, String> anonResponses(Map<String, String> byKey) {
        Map<String, String> out = new LinkedHashMap<>();
        byKey.forEach((k, v) -> out.put(k, v.replaceFirst("\"name\":\"[^\"]*\"", "\"name\":null")));
        return out;
    }

    // ---------- ⑭ job20 精度精化：单打组别 members []→null 确定性归一 ----------

    /**
     * 活体 job20 实锤（29 组/519 人零漏，但评测报 10 条 high 静默错）：某单打组别 41 人中 31 人
     * 省略了 members、10 人输出了 {@code "members":[]}；转换器对 playerCount≠2 恒
     * {@code setMembers(null)}（DraftConverter:137）⇒ 空数组是无效值。名册归并后做一次 []→null
     * 归一（不改 prompt），并且只归一空数组：非空值（真实多抽）原样保留。
     */
    @Test
    void singlesEmptyMembersNormalizedToNullInDraft() {
        glmRecon.add(reconFormAOneDivision());
        glmRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        glmRoster.add("{\"divisions\":[{\"name\":\"男子单打\",\"players\":["
                + "{\"name\":" + wStr("张三", "page", 1, "1 张三") + ",\"seed\":" + W_NULL + ",\"members\":[]},"
                + "{\"name\":" + wStr("李四", "page", 1, "2 李四") + ",\"seed\":" + W_NULL + ",\"members\":[]},"
                + "{\"name\":" + wStr("王五", "page", 1, "3 王五") + ",\"seed\":" + W_NULL
                + ",\"members\":[\"张三\",\"李四\"]}]}]}");
        dsRule.put("「男子单打」", new LinkedList<>(List.of(ruleDivisionSingles())));
        dsRoster.add("{\"divisions\":[]}");

        ExtractionResult result = orchestrator.extract(pdfFormASinglesRosterDoc());
        List<Draft.PlayerDraft> players = result.getDraft().getDivisions().get(0).getPlayers();

        assertEquals(3, players.size());
        assertNull(players.get(0).getMembers(), "单打 members=[] ⇒ 确定性归一为 null（与转换器生效值同口径）");
        assertNull(players.get(1).getMembers(), "同上");
        assertEquals(List.of("张三", "李四"), players.get(2).getMembers(),
                "非空值不得被动：真实多抽仍要进复核页/评测");
        assertFalse(jsonOf(result.getDraft()).contains("\"members\":[]"),
                "落库 draft.json 不得再留空数组");
        assertTrue(result.getFailures().isEmpty(), "归一不新增 failure：" + result.getFailures());
    }

    /** 归一边界（纯单元、不走 LLM）：playerCount 缺省算单打、双打不归一、幂等、形态 B 不受影响 */
    @Test
    void normalizeSinglesMembersBoundaryIsDeterministic() {
        Draft.DivisionDraft pcMissing = singlesDivision(null);
        Draft.DivisionDraft pcSingles = singlesDivision(1);
        Draft.DivisionDraft pcDoubles = singlesDivision(2);
        pcDoubles.getPlayers().get(0).setMembers(List.of());   // 双打空数组属 members-size 真错
        pcDoubles.getPlayers().get(1).setMembers(List.of("张三", "李四"));

        ExtractionOrchestrator.normalizeSinglesMembers(true, List.of(pcMissing, pcSingles, pcDoubles));

        assertNull(pcMissing.getPlayers().get(0).getMembers(), "playerCount 缺省⇒§8.1 视为 1⇒单打");
        assertNull(pcSingles.getPlayers().get(0).getMembers());
        assertEquals(List.of(), pcDoubles.getPlayers().get(0).getMembers(),
                "双打空数组保留⇒交给校验层 members-size 阻断，归一不得掩盖");
        assertEquals(List.of("张三", "李四"), pcDoubles.getPlayers().get(1).getMembers());

        // 幂等：再跑一次不得改变任何东西（并行/串行、多次归一结果一致）
        ExtractionOrchestrator.normalizeSinglesMembers(true, List.of(pcMissing, pcSingles, pcDoubles));
        assertNull(pcMissing.getPlayers().get(0).getMembers(), "归一幂等（第二次不得再改任何值）");
        assertNull(pcSingles.getPlayers().get(1).getMembers());
        assertEquals(List.of(), pcDoubles.getPlayers().get(0).getMembers());
        assertEquals(List.of("张三", "李四"), pcDoubles.getPlayers().get(1).getMembers());

        // 形态 B（divisions=null）与空入参：直接返回，不得抛错
        ExtractionOrchestrator.normalizeSinglesMembers(false, null);
        ExtractionOrchestrator.normalizeSinglesMembers(true, null);
        ExtractionOrchestrator.normalizeSinglesMembers(true, List.of());
        Draft.DivisionDraft emptyPlayers = singlesDivision(1);
        emptyPlayers.setPlayers(null);
        List<Draft.DivisionDraft> withHole = new ArrayList<>();
        withHole.add(emptyPlayers);
        withHole.add(null);                                   // 骨架允许 null 元素（既有归并口径）
        ExtractionOrchestrator.normalizeSinglesMembers(true, withHole);
        assertNull(emptyPlayers.getPlayers());
    }

    /** 单打归一不得影响形态 B（排球队员 members 是实体本身，与单打 members 不同语义） */
    @Test
    void singlesNormalizationLeavesFormBTeamMembersUntouched() {
        glmRecon.add(reconOneTeam());
        glmRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        glmRoster.add(teamRoster("甲队",
                vMember("张三", 3, "1 张三 主攻 队长", 1, true, false),
                vMember("李四", 4, "2 李四 副攻", 2, false, false)));
        dsRule.put("整个赛事", new LinkedList<>(List.of(ruleVolleyball())));
        dsRoster.add(teamRoster("甲队",
                vMember("张三", 3, "1 张三 主攻 队长", 1, true, false),
                vMember("李四", 4, "2 李四 副攻", 2, false, false)));

        Draft d = orchestrator.extract(excelOneTeamDoc()).getDraft();

        assertEquals(2, d.getTeams().get(0).getMembers().size(),
                "形态 B 不走单打归一（divisions 为 null，归一入口直接返回）");
    }

    /** 名册归一夹具：单页 5 行（1 段）⇒ 规程标题 + 组别行 + 3 行单打名单 */
    private static ParsedDocument pdfFormASinglesRosterDoc() {
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1,
                "2026 年春季教职工羽毛球赛竞赛规程\n设男子单打组别\n1 张三\n2 李四\n3 王五"));
        return new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1,
                "示例-羽毛球单打名单.pdf", "sha256:fake-a1r", units);
    }

    private static Draft.DivisionDraft singlesDivision(Integer playerCount) {
        Draft.DivisionDraft d = new Draft.DivisionDraft();
        if (playerCount != null) {
            Draft.Wrapped<Integer> pc = new Draft.Wrapped<>();
            pc.setValue(playerCount);
            pc.setConfidence("high");
            d.setPlayerCount(pc);
        }
        List<Draft.PlayerDraft> players = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            Draft.PlayerDraft p = new Draft.PlayerDraft();
            p.setMembers(new ArrayList<>(List.of()));   // 可变空列表（与 Jackson 解出的 ArrayList 同形）
            players.add(p);
        }
        d.setPlayers(players);
        return d;
    }

    // ---------- 工具 ----------

    /** 长文档夹具：单页 15 行×约 700 字符 ⇒ 摘要超 8000 走分片，名册仍只切 2 段 */
    private static ParsedDocument longFormAPdfDoc() {
        return longFormAPdfDoc(15);
    }

    /** 长文档夹具（3 片）：24 行 ⇒ 分片勘探切 3 片，名册切 3 段 */
    private static ParsedDocument longFormA3ChunkPdfDoc() {
        return longFormAPdfDoc(24);
    }

    private static ParsedDocument longFormAPdfDoc(int lines) {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= lines; i++) {
            sb.append("名单行-").append(i).append(' ').append("x".repeat(690)).append('\n');
        }
        List<ParsedDocument.Unit> units = new ArrayList<>();
        units.add(new ParsedDocument.Unit("page", 1, sb.toString()));
        return new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 1, "示例-长文档秩序册.pdf",
                "sha256:fake-long", units);
    }

    /** 分片勘探桩：首片给元信息 + 男子单打 */
    private String chunkReconSingles() {
        return "{\"sportType\":" + wNum(0, "page", 1, "名单行-1")
                + ",\"participantType\":" + wNum(0, "page", 1, "名单行-1")
                + ",\"tournament\":{\"name\":" + wStr("2026 年春季教职工羽毛球赛", "page", 1, "名单行-1") + "}"
                + ",\"divisions\":[{\"name\":" + wStr("男子单打", "page", 1, "名单行-1")
                + ",\"playerCount\":" + wNum(1, "page", 1, "名单行-1") + "}]}";
    }

    /** 分片勘探桩：尾片只见名单 ⇒ 元信息全 null，只给男子双打 */
    private String chunkReconDoublesOnlyMeta() {
        return "{\"divisions\":[{\"name\":" + wStr("男子双打", "page", 1, "名单行-15")
                + ",\"playerCount\":" + wNum(2, "page", 1, "名单行-15") + "}]}";
    }

    /**
     * 形态 A 专用线程安全桩（规则映射并行用例）：按「任务类型 + 作用域标签」路由，
     * 规则映射调用睡 20ms 并统计并发峰值（证明真并行而非退化成串行）。
     */
    private LlmChatClient aKeyedClient(Map<String, String> glmRuleByScope, Map<String, String> dsRuleByScope,
                                       AtomicInteger inFlight, AtomicInteger maxInFlight) {
        LlmChatClient keyed = mock(LlmChatClient.class);
        Answer<String> answer = invocation -> {
            String provider = invocation.getArgument(0);
            List<ChatMessage> messages = invocation.getArgument(1);
            String joined = messages.stream().map(m -> m.getText() == null ? "" : m.getText())
                    .collect(Collectors.joining("\n"));
            if (joined.contains("任务类型：勘探")) {
                return reconFormA();
            }
            if (joined.contains("任务类型：规则映射")) {
                int now = inFlight.incrementAndGet();
                maxInFlight.accumulateAndGet(now, Math::max);
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    inFlight.decrementAndGet();
                    Thread.currentThread().interrupt();
                    throw new AssertionError("规则映射桩调用被取消（并行熔断后 cancel(true) 的预期行为）", e);
                }
                inFlight.decrementAndGet();
                Map<String, String> byScope = "glm".equals(provider) ? glmRuleByScope : dsRuleByScope;
                for (Map.Entry<String, String> e : byScope.entrySet()) {
                    if (joined.contains(e.getKey())) {
                        return e.getValue();
                    }
                }
                throw new AssertionError("规则映射调用缺少可识别的作用域标签（" + provider + "）");
            }
            if (joined.contains("任务类型：名册抽取")) {
                return "{\"divisions\":[]}";
            }
            throw new AssertionError("无法识别的 LLM 调用任务（" + provider + "）");
        };
        when(keyed.completeJson(anyString(), anyList())).thenAnswer(answer);
        when(keyed.completeJson(anyString(), anyList(), any(LlmCallOptions.class))).thenAnswer(answer);
        return keyed;
    }

    private static <T> T val(Draft.Wrapped<T> w) {
        return w == null ? null : w.getValue();
    }

    private static Draft.TeamMemberDraft member(String name, Integer jersey) {
        Draft.TeamMemberDraft m = new Draft.TeamMemberDraft();
        m.setName(new Draft.Wrapped<>());
        m.getName().setValue(name);
        if (jersey != null) {
            m.setJerseyNumber(new Draft.Wrapped<>());
            m.getJerseyNumber().setValue(jersey);
        }
        return m;
    }

    private static Draft.PlayerDraft player(String name, Integer seed) {
        Draft.PlayerDraft p = new Draft.PlayerDraft();
        p.setName(new Draft.Wrapped<>());
        p.getName().setValue(name);
        if (seed != null) {
            p.setSeed(new Draft.Wrapped<>());
            p.getSeed().setValue(seed);
        }
        return p;
    }

    private static String conf(Draft.Wrapped<?> w) {
        return w == null ? null : w.getConfidence();
    }
}
