package com.scoring.backend.service.tournamentimport.extract;

import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.scoring.backend.service.tournamentimport.llm.ChatMessage;
import com.scoring.backend.service.tournamentimport.llm.LlmCallOptions;
import com.scoring.backend.service.tournamentimport.llm.LlmChatClient;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ExtractionOrchestrator golden 快照回归网：拆分 3,631 行编排器前的「输出字节级不变」保护。
 *
 * <p>4 个端到端用例（multi-file / pdf-form-a / excel-volleyball / pdf-relay）的文档构造器、
 * 桩路由器与全部应答字符串均原样复制自同目录 {@link ExtractionOrchestratorTest}
 * （来源：multiFileRosterEvidenceTaggedWithFileIndexAndMetaListsFiles、formAEndToEndAssemblesDraft、
 * formBVolleyballWithLiberoCaptainJersey、relayKeywordsProduceUnmappableWithoutLlmRuleCall），
 * 不修改原测试类任何一行。每个用例把 extract 产物（draft + failures）用确定性序列化
 * （属性字母序 + Map 键序 + 缩进）落盘为 golden JSON：</p>
 *
 * <ul>
 *   <li>写入模式：{@code mvn test -Dtest=ExtractionOrchestratorGoldenTest -Dgolden.write=true}
 *       把当前输出写到 {@code src/test/resources/eval/golden/<case>.json}（相对 Maven 工作目录 backend/）并直接通过；</li>
 *   <li>比对模式（默认）：读取 classpath 资源做字符串全等比对，不一致时在断言信息里
 *       给出首个差异行号与逐行差异（最多 60 处）。</li>
 * </ul>
 *
 * <p>序列化复用项目持久化 draft_json 的同一套方式（Jackson {@link ObjectMapper}，见
 * ImportJobService#persistDraftRows / ImportDraftService），另开确定性配置：
 * SORT_PROPERTIES_ALPHABETICALLY + ORDER_MAP_ENTRIES_BY_KEYS + INDENT_OUTPUT。
 * 全部使用规范假名（张三/李四/王五/赵六/孙七/周八/钱一/吴二/郑三/冯四/陈五/褚六），严禁真实姓名。</p>
 */
class ExtractionOrchestratorGoldenTest {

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

    /** 多文件：规程.pdf + 名单.pdf 两个源文件（evidence.file 回填 + meta.files） */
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

    private String reconRelay() {
        return "{\"sportType\":" + wNum(0, "page", 1, "2026 秋季羽毛球团体对抗赛规程")
                + ",\"participantType\":" + wNum(1, "page", 1, "参赛队伍")
                + ",\"tournament\":{\"name\":" + wStr("2026 秋季羽毛球团体对抗赛", "page", 1, "2026 秋季羽毛球团体对抗赛") + "}"
                + ",\"teams\":["
                + "{\"name\":" + wStr("甲队", "page", 3, "甲队名单") + "},"
                + "{\"name\":" + wStr("乙队", "page", 4, "乙队名单") + "}"
                + "]}";
    }

    // ---------- golden 快照基础设施 ----------

    /** 确定性序列化：属性按字母序、Map 按键序、缩进输出（换行统一为 LF，跨平台字节稳定） */
    private static final ObjectMapper GOLDEN_MAPPER = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(SerializationFeature.INDENT_OUTPUT)
            .build();

    /** golden 快照目录（Maven 工作目录 = backend/） */
    private static final Path GOLDEN_DIR = Paths.get("src", "test", "resources", "eval", "golden");

    /**
     * 序列化 {draft, failures} 并与 golden 资源比对。-Dgolden.write=true 时写入后直接通过。
     * 输出结构：{@code {"draft": <Draft 序列化结果>, "failures": [...]}}。
     */
    private void assertMatchesGolden(String caseName, ExtractionResult result) throws IOException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("draft", result.getDraft());
        payload.put("failures", result.getFailures());
        String actual = GOLDEN_MAPPER.writeValueAsString(payload).replace("\r\n", "\n");
        if ("true".equals(System.getProperty("golden.write"))) {
            Path target = GOLDEN_DIR.resolve(caseName + ".json");
            Files.createDirectories(target.getParent());
            Files.writeString(target, actual, StandardCharsets.UTF_8);
            return;
        }
        String expected;
        try (InputStream in = getClass().getResourceAsStream("/eval/golden/" + caseName + ".json")) {
            if (in == null) {
                throw new AssertionError("golden 资源缺失：eval/golden/" + caseName
                        + ".json（先用 mvn test -Dtest=ExtractionOrchestratorGoldenTest -Dgolden.write=true 生成）");
            }
            expected = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        if (!expected.equals(actual)) {
            fail(goldenDiffMessage(expected, actual));
        }
    }

    /** 逐行比对，标出首个差异行号，随后列出前 60 处差异的行号与内容 */
    private static String goldenDiffMessage(String expected, String actual) {
        String[] expectedLines = expected.split("\n", -1);
        String[] actualLines = actual.split("\n", -1);
        int firstDiff = -1;
        List<String> diffs = new ArrayList<>();
        int max = Math.max(expectedLines.length, actualLines.length);
        for (int i = 0; i < max; i++) {
            String e = i < expectedLines.length ? expectedLines[i] : "<缺失>";
            String a = i < actualLines.length ? actualLines[i] : "<缺失>";
            if (!e.equals(a)) {
                if (firstDiff < 0) {
                    firstDiff = i + 1;
                }
                if (diffs.size() < 60) {
                    diffs.add("  行 " + (i + 1) + " expected: " + e + "\n  行 " + (i + 1) + " actual  : " + a);
                }
            }
        }
        return "golden 快照与当前输出不一致（首个差异行 " + firstDiff + "，expected " + expectedLines.length
                + " 行 / actual " + actualLines.length + " 行，最多展示 60 处差异）\n" + String.join("\n", diffs);
    }

    // ---------- golden 用例（桩与文档构造器原样复制自 ExtractionOrchestratorTest） ----------

    /** 来源：multiFileRosterEvidenceTaggedWithFileIndexAndMetaListsFiles（构造器 (client, "glm", null, 40)，非 LlmProperties） */
    @Test
    void goldenMultiFile() throws IOException {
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
        assertMatchesGolden("multi-file", result);
    }

    /** 来源：formAEndToEndAssemblesDraft（一参构造器，形态 A 全流程） */
    @Test
    void goldenPdfFormA() throws IOException {
        stubFormA();
        ExtractionResult result = orchestrator.extract(pdfFormADoc());
        assertMatchesGolden("pdf-form-a", result);
    }

    /** 来源：formBVolleyballWithLiberoCaptainJersey（一参构造器，形态 B 排球全流程） */
    @Test
    void goldenExcelVolleyball() throws IOException {
        stubVolleyball("7");
        ExtractionResult result = orchestrator.extract(excelVolleyballDoc());
        assertMatchesGolden("excel-volleyball", result);
    }

    /** 来源：relayKeywordsProduceUnmappableWithoutLlmRuleCall（一参构造器，relay 确定性 UNMAPPABLE） */
    @Test
    void goldenPdfRelay() throws IOException {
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
        assertMatchesGolden("pdf-relay", result);
    }
}
