package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.llm.ChatMessage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PromptBuilder 提示词形状测试（C 板 job14 分片修复的「单片零变化」保证）。
 *
 * <p>核心口径：</p>
 * <ol>
 *   <li>{@code PROMPT_VERSION=v7}（全局，Ring3d 节级组别+单位名段级注入），单片勘探 {@code RECON_SINGLE=v3}
 *       （v3=匿名队命名规则修复 GLM 漂移；v2 字节锚时代经用户裁决结束），不带任何分片措辞；</li>
 *   <li>多片勘探只允许两处差异：系统提示的版本号一处、任务文本在 wrapped 之前插入一段分片说明；
 *       其余部分（含 Spotlighting 分隔符、不可信声明、输出结构说明）必须与单片逐字节相同；</li>
 *   <li>规则映射 / 重试的形状不得被分片改造波及；名册抽取只在「白名单空 + 骨架恰 1 个实体」
 *       （job18 单支匿名队）时换「唯一实体」措辞，<b>命名实体路径逐字节不变</b>。</li>
 * </ol>
 * 纯字符串断言，零 LLM 调用、零外网。假名沿用仓库规范（张三/李四）。
 */
class PromptBuilderTest {

    private final PromptBuilder pb = new PromptBuilder();

    private static String joined(List<ChatMessage> msgs) {
        return msgs.stream().map(ChatMessage::getText).collect(Collectors.joining("\n"));
    }

    /** 版本号口径：全局 v7（Ring3d 节组别+单位段级注入），单片勘探 v3（v3=匿名队命名规则，2026-11-20 GLM 漂移修复） */
    @Test
    void promptVersionBumpedToV7WhileSingleChunkReconAtV3() {
        assertEquals("v7", PromptBuilder.PROMPT_VERSION, "提示词/模型输入改动须升版（Ring3d 节级组别+单位名注入）");
        assertEquals("v3", PromptBuilder.RECON_SINGLE_PROMPT_VERSION,
                "单片勘探 v3（v2 字节锚时代结束：漂移修复经用户裁决升版）");

        assertTrue(joined(pb.reconMessages("示例内容")).contains("提示词版本 v3"), "单片勘探 v3");
        assertTrue(joined(pb.reconMessagesChunk("示例内容", 1, 2)).contains("提示词版本 v7"), "分片勘探 v7");
        assertTrue(joined(pb.ruleMappingMessages("示例内容", "组别「男子单打」")).contains("提示词版本 v7"),
                "规则映射随全局版本 v7");
        assertTrue(joined(pb.rosterMessages(true, List.of("男子单打"), rosterSeg())).contains("提示词版本 v7"),
                "名册随全局版本 v7");
    }

    /** v3 匿名队命名规则：单/分片路径共用 base 都必须带（GLM 漂移把匿名队命名为主办者名） */
    @Test
    void reconBothPathsCarryAnonymousTeamNamingRule() {
        String single = pb.reconMessages("示例内容").get(1).getText();
        String chunked = pb.reconMessagesChunk("示例内容", 1, 2).get(1).getText();
        for (String user : List.of(single, chunked)) {
            assertTrue(user.contains("不得以主办者/协会/赛事名充当队名"),
                    "匿名队命名禁令必须在位（job90/108/109 漂移修复）");
            assertTrue(user.contains("文档未明确给出队伍名称时"), "null 口径触发条件须明确");
        }
    }

    /** 单片勘探：无分片措辞、无「第 x/y 片」，与 v2 时代形状一致 */
    @Test
    void singleChunkReconCarriesNoChunkNotice() {
        String user = pb.reconMessages("[source=page,ref=1] 示例内容").get(1).getText();

        assertFalse(user.contains("分片"), "单片不得出现任何分片字样");
        assertFalse(user.startsWith("任务类型：勘探\n" + "文档"), "任务标签后须直接进入输出结构说明");
        assertTrue(user.startsWith("任务类型：勘探"));
        assertTrue(user.contains("\"divisions\"") && user.contains("\"teams\""), "勘探仍须索要完整骨架");
        assertTrue(user.contains("骨架顺序必须与文档中出现顺序一致"), "保序口径不得被削弱");
    }

    /** 多片勘探：在 v2 原文模板之后追加「分片说明 + 多组别消歧」，wrapped 主体仍逐字节相同 */
    @Test
    void chunkedReconAddsChunkNoticeAndMultiGroupGuidanceOnTopOfSingleTemplate() {
        String content = "[source=page,ref=4] 第四页名单标题\n[source=page,ref=4] 1 张三";
        List<ChatMessage> single = pb.reconMessages(content);
        List<ChatMessage> chunked = pb.reconMessagesChunk(content, 2, 3);

        String singleSys = single.get(0).getText();
        String chunkSys = chunked.get(0).getText();
        assertEquals(singleSys.replace("提示词版本 v3", "提示词版本 v7"), chunkSys,
                "系统提示只允许版本号一处不同（其余硬性规则逐字节一致）");

        String singleUser = single.get(1).getText();
        String chunkUser = chunked.get(1).getText();
        int singleBegin = singleUser.indexOf(PromptBuilder.DOC_BEGIN);
        int chunkBegin = chunkUser.indexOf(PromptBuilder.DOC_BEGIN);
        assertTrue(singleBegin > 0 && chunkBegin > singleBegin, "分片说明必须插在 Spotlighting 之前");
        assertEquals(singleUser.substring(singleBegin), chunkUser.substring(chunkBegin),
                "分片路径的 wrapped 主体（不可信声明 + 文档内容 + 结束分隔符）必须逐字节一致");
        String singleTask = singleUser.substring(0, singleBegin);
        String chunkTask = chunkUser.substring(0, chunkBegin);
        assertTrue(chunkTask.startsWith(singleTask), "分片路径不得改写 v2 既有任务措辞，只允许在其后追加");
        String inserted = chunkTask.substring(singleTask.length());
        assertTrue(inserted.startsWith("文档分片提供"), "任务标签/结构说明之后先接分片说明");
        assertTrue(inserted.contains("本片为文档一部分"), "多片须声明本片只是文档一部分（job14 根因措辞）");
        assertTrue(inserted.contains("第 2/3 片"), "分片序号须可核对（1 起）");
        assertTrue(inserted.contains("只输出本片可见的组别/队伍"), "骨架范围限定在本片");
        assertTrue(inserted.contains("元信息本片未见则 value 输出 null"),
                "元信息允许缺失（否则只含名单页的片会整片校验失败）");
        assertTrue(inserted.contains("（{组别}）") && inserted.contains("同一参赛单位跨组别"),
                "形态 B 多组别消歧指令只在分片路径追加");
        assertTrue(inserted.contains("报名/名单"), "骨架只从报名/名单结构抽取");
        assertTrue(inserted.contains("正赛名"), "赛事名口径：正赛名优先");
        assertFalse(singleUser.contains("同一参赛单位跨组别"), "单片 v2 锚严禁动：不得出现消歧指令");
    }

    /** Ring4：形态 B 检测到 ≥2 组别 ⇒ 规则映射须判 UNMAPPABLE */
    @Test
    void ruleMappingRequiresUnmappableForMultiGroupFormB() {
        String user = pb.ruleMappingMessages("[source=page,ref=2] 规则内容", "整个赛事").get(1).getText();

        assertTrue(user.contains("形态 B") && user.contains("多组别"), "须点明形态 B 多组别判定");
        assertTrue(user.contains("UNMAPPABLE"), "多组别压单匿名组别不可表达 ⇒ UNMAPPABLE");
        assertTrue(user.contains("manual-groups"), "nearestSuggestion 口径");
    }

    /** Spotlighting 与百炼 JSON 关键词硬约束：三类任务都不得丢 */
    @Test
    void allTasksKeepSpotlightingAndJsonKeyword() {
        List<List<ChatMessage>> all = List.of(
                pb.reconMessages("示例内容"),
                pb.reconMessagesChunk("示例内容", 1, 2),
                pb.ruleMappingMessages("示例内容", "组别「男子单打」"),
                pb.rosterMessages(true, List.of("男子单打"), rosterSeg()),
                pb.rosterMessages(false, List.of("甲队"), rosterSeg()));

        for (List<ChatMessage> msgs : all) {
            String sys = msgs.get(0).getText();
            String user = joined(msgs);
            assertTrue(sys.contains("JSON"), "系统提示须含字面量 JSON（百炼服务端硬校验，删则换厂商直接报错）");
            assertTrue(sys.contains("不要输出 confidence"), "置信度由系统合成，禁止模型自报");
            assertTrue(user.contains(PromptBuilder.DOC_BEGIN) && user.contains(PromptBuilder.DOC_END),
                    "文档内容必须被显式分隔符包裹");
            assertTrue(user.contains(PromptBuilder.UNTRUSTED_NOTICE), "分隔符内首行须声明不可信数据");
            assertTrue(user.indexOf(PromptBuilder.DOC_BEGIN) < user.indexOf(PromptBuilder.DOC_END));
        }
    }

    /**
     * 名册归属措辞逐字保留（job14 的另一半根因是白名单，不由提示词承担；
     * 主 agent 亦要求本批不动白名单/归属措辞，此处钉住现状防误改）。
     */
    @Test
    void rosterAttributionWordingStaysUnchangedByChunkingFix() {
        String formA = pb.rosterMessages(true, List.of("男子单打", "男子双打"), rosterSeg()).get(1).getText();
        assertTrue(formA.contains("已知组别（只能归入这些组别，无法确定归属的参赛方一律跳过，不要编造归属）"),
                "形态 A 归属措辞不得改动");
        assertTrue(formA.contains("男子单打、男子双打"), "白名单按传入顺序拼接");

        String formB = pb.rosterMessages(false, List.of("甲队", "乙队"), rosterSeg()).get(1).getText();
        assertTrue(formB.contains("已知队伍（只能归入这些队伍，无法确定归属的成员一律跳过，不要编造归属）"),
                "形态 B 归属措辞不得改动");

        assertFalse(formA.contains("分片") && formB.contains("分片"),
                "名册提示词不引入勘探分片概念（名册分片是另一套机制）");
    }

    /** ② Ring3b（v4）：消歧白名单条件触发匹配指引——裸队名/形态A/匿名分支提示词零变化 */
    @Test
    void disambiguatedWhitelistAddsRosterMatchingGuidanceOnlyWhenNeeded() {
        String withGroups = pb.rosterMessages(false,
                List.of("广州市（甲组男子）", "广州市（乙组男子）"), rosterSeg()).get(1).getText();
        assertTrue(withGroups.contains("构造完整消歧队名"), "消歧白名单须追加匹配指引（job81 静默全漏修复）");
        assertTrue(withGroups.contains("禁止归入错误组别"), "须禁止跨组别错归");
        assertFalse(withGroups.contains("分片"), "指引不得引入勘探分片概念");

        String plain = pb.rosterMessages(false, List.of("甲队", "乙队"), rosterSeg()).get(1).getText();
        assertFalse(plain.contains("构造完整消歧队名"), "裸队名白名单不追加（单组别文档提示词零变化）");

        String formA = pb.rosterMessages(true, List.of("男子单打"), rosterSeg()).get(1).getText();
        assertFalse(formA.contains("构造完整消歧队名"), "形态 A 不追加");

        String anon = pb.rosterMessages(false, List.of(), 1, rosterSeg()).get(1).getText();
        assertFalse(anon.contains("构造完整消歧队名"), "匿名唯一实体分支不追加");
    }

    /**
     * job18 单匿名队（形态 B）：白名单空集但骨架恰有 1 队 ⇒ 措辞换「唯一实体」，
     * 不得再出现「一律跳过」（否则模型把整张名单判为无法归属 ⇒ members=0/14 静默全漏）。
     */
    @Test
    void anonymousSingleTeamSwitchesWhitelistToUniqueEntity() {
        List<ChatMessage> msgs = pb.rosterMessages(false, List.of(), 1, rosterSeg());
        String user = msgs.get(1).getText();

        assertTrue(user.contains("本文档仅一支队伍（文档未给出队名，白名单为空）"), "单匿名队须换唯一实体措辞");
        assertTrue(user.contains("一律归入该唯一实体"), "必须明确「全归唯一实体」而非「无法归属即跳过」");
        assertTrue(user.contains("输出 name 置 null（不得编造名称）"), "禁止编造队名（黄金故意 name=null，编造应计错）");
        assertTrue(user.contains("{ \"teams\": [ { \"name\": null（文档未命名）,"),
                "输出结构行须同步改 name: null（否则模型照旧输出字串队名）");
        assertFalse(user.contains("一律跳过"), "不得残留跳过措辞：" + user);
        assertFalse(user.contains("已知队伍（只能归入这些队伍"), "不得残留白名单硬限定");
        assertFalse(user.contains("<队名，逐字照抄已知队名>"), "JSON 结构行不得仍要求照抄已知队名");
        assertTrue(joined(msgs).contains("提示词版本 " + PromptBuilder.PROMPT_VERSION),
                "匿名措辞并入已升的 v3，不再另升版");
    }

    /** job18 同理（形态 A）：单个匿名组别——rosterMessages 形态 A 分支同机制 */
    @Test
    void anonymousSingleDivisionFormAUsesTheSameUniqueEntityWording() {
        String user = pb.rosterMessages(true, List.of(), 1, rosterSeg()).get(1).getText();

        assertTrue(user.contains("本文档仅一个组别（文档未给出组别名，白名单为空）"), "单匿名组别同换措辞");
        assertTrue(user.contains("一律归入该唯一实体"));
        assertTrue(user.contains("{ \"divisions\": [ { \"name\": null（文档未命名）,"));
        assertFalse(user.contains("一律跳过"));
        assertFalse(user.contains("已知组别（只能归入这些组别"));
    }

    /**
     * 白名单空但有多个匿名实体 ⇒ 归并目标不唯一，宁可继续“宁缺勿乱归”：
     * 措辞与改造前逐字节一致（冒号后为空），告警由编排层记 extractionFailures。
     */
    @Test
    void multipleUnnamedEntitiesKeepLegacySkipWording() {
        List<ChatMessage> legacy = pb.rosterMessages(false, List.of(), rosterSeg());
        List<ChatMessage> multi = pb.rosterMessages(false, List.of(), 3, rosterSeg());
        String user = multi.get(1).getText();

        assertTrue(user.contains("已知队伍（只能归入这些队伍，无法确定归属的成员一律跳过，不要编造归属）：\n"),
                "多匿名实体保留原跳过措辞，冒号后为空");
        assertFalse(user.contains("唯一实体"), "多实体场景不得提示归入唯一实体");
        assertEquals(joined(legacy), joined(multi),
                "旧 3 参入口（空列表⇒count=0）与新 count>1 入口同走命名分支⇒逐字节一致");
    }

    /** 命名实体（含部分实体无名的场景）：措辞与旧 3 参入口逐字节一致 ⇒ named 多实体零改动 */
    @Test
    void namedEntitiesProduceByteIdenticalPromptToLegacyEntry() {
        for (boolean formA : List.of(true, false)) {
            for (List<String> names : List.of(List.of("甲队"), List.of("甲队", "乙队", "丙队"))) {
                String legacy = joined(pb.rosterMessages(formA, names, rosterSeg()));
                assertEquals(legacy, joined(pb.rosterMessages(formA, names, names.size(), rosterSeg())),
                        "同名同数⇒措辞不得变（formA=" + formA + "）");
                assertEquals(legacy, joined(pb.rosterMessages(formA, names, names.size() + 2, rosterSeg())),
                        "白名单非空（即使部分实体无名）⇒仍走命名措辞（formA=" + formA + "）");
                assertTrue(legacy.contains(formA
                                ? "已知组别（只能归入这些组别，无法确定归属的参赛方一律跳过，不要编造归属）：甲队"
                                : "已知队伍（只能归入这些队伍，无法确定归属的成员一律跳过，不要编造归属）：甲队"),
                        "白名单按传入顺序拼接（formA=" + formA + "）");
                assertFalse(legacy.contains("唯一实体"), "命名场景不得出现匿名措辞");
            }
        }
    }

    /**
     * job21 精度精化（职员行过滤）：名单带「職稱/职务」列时 members 只收选手行，领队/教练/防护员/
     * 随队裁判等职员行不计入成员。该段是主体要求（不是白名单措辞）⇒ <b>named 与匿名分支都必须带</b>；
     * 形态 A 不引入（players 本身就是参赛方，无职员/选手之分）。同时钉住：不得出现既有断言忌用的
     * 「一律跳过」（匿名分支）/「唯一实体」（命名分支）字样，也不得削弱 job18 归属措辞。
     */
    @Test
    void formBRosterExcludesStaffRowsInBothWhitelistBranches() {
        String named = pb.rosterMessages(false, List.of("甲队", "乙队"), rosterSeg()).get(1).getText();
        String anon = pb.rosterMessages(false, List.of(), 1, rosterSeg()).get(1).getText();
        String multiAnon = pb.rosterMessages(false, List.of(), 3, rosterSeg()).get(1).getText();
        String formA = pb.rosterMessages(true, List.of("男子单打"), rosterSeg()).get(1).getText();

        for (String formB : List.of(named, anon, multiAnon)) {
            assertTrue(formB.contains("members 只收选手/运动员行"), "职员行过滤措辞必须存在：" + formB);
            assertTrue(formB.contains("職稱") && formB.contains("領隊") && formB.contains("教練")
                    && formB.contains("防護員") && formB.contains("隨隊裁判"), "繁体列名/职称原文须逐词给出（文档即此形状）");
            assertTrue(formB.contains("不得计入该队人数"), "职员行不得计入成员数");
            assertFalse(formB.contains("分片"), "名册提示词不引入勘探分片概念");
        }
        // 「一律跳过」只允许出现在命名/多匿名分支的白名单行（job18 已钉），不得由本批新措辞引入到匿名分支
        assertFalse(anon.contains("一律跳过"),
                "新措辞不得给匿名分支引入「一律跳过」字样：" + anon);
        assertTrue(named.contains("已知队伍（只能归入这些队伍，无法确定归属的成员一律跳过，不要编造归属）：甲队、乙队"),
                "job18 白名单/归属措辞不得被本批削弱（只相加不替换）");
        assertTrue(anon.contains("一律归入该唯一实体"), "匿名唯一实体措辞依旧在位");
        assertFalse(formA.contains("只收选手"), "形态 A 不引入职员行过滤（players 即参赛方）");
        assertTrue(joined(pb.rosterMessages(false, List.of("甲队"), rosterSeg()))
                .contains("提示词版本 " + PromptBuilder.PROMPT_VERSION), "职员过滤并入 v3，不另升版");
    }

    /** job21 号码 fn=5：jerseyNumber 必须逐行取选手编号列，职员编号段不得混用 */
    @Test
    void formBRosterAnchorsJerseyNumberToPlayerRowsOnly() {
        String named = pb.rosterMessages(false, List.of("甲队"), rosterSeg()).get(1).getText();
        String anon = pb.rosterMessages(false, List.of(), 1, rosterSeg()).get(1).getText();

        for (String formB : List.of(named, anon)) {
            assertTrue(formB.contains("jerseyNumber 取选手行的编号/球衣号/号码列"), "编号列取值口径");
            assertTrue(formB.contains("不得对部分选手行输出 null"),
                    "同一列已填齐时不得对部分选手行留空（job21 漏抽 5 个号的根因形状）");
            assertTrue(formB.contains("职员行的编号与选手的编号是两个不同编号段"), "两段编号语义不得混用");
        }
        assertTrue(named.contains("jerseyNumber：号码；libero：是否自由人"), "原有字段说明行逐字保留");
        assertTrue(named.contains("文档未标注的字段 value 输出 null。"), "防编造总则不得丢");
        assertTrue(pb.rosterMessages(true, List.of("男子单打"), rosterSeg()).get(1).getText()
                .contains("单打时省略 members"), "形态 A 的单打省略 members 口径仍在位（与编排层归一同步）");
    }

    /** 重试消息形状：原对话 + 上次输出（assistant）+ 纠错要求，且截断超长输出 */
    @Test
    void retryMessagesAppendLastOutputAndError() {
        List<ChatMessage> original = pb.reconMessagesChunk("示例内容", 1, 2);
        List<ChatMessage> retry = pb.retryMessages(original, "{\"broken\":", "输出不是合法 JSON");

        assertEquals(original.size() + 2, retry.size());
        assertEquals(ChatMessage.Role.ASSISTANT, retry.get(2).getRole());
        assertEquals("{\"broken\":", retry.get(2).getText());
        assertTrue(retry.get(3).getText().contains("上一次输出未通过结构校验"));
        assertTrue(retry.get(3).getText().contains("输出不是合法 JSON"));
        assertTrue(joined(retry).contains("本片为文档一部分"), "重试须保留原分片说明（不得回退成整篇口径）");
    }

    private static ExtractionOrchestrator.RosterSeg rosterSeg() {
        return new ExtractionOrchestrator.RosterSeg("sheet:名册 第1-10行", "row", 1, "名册",
                List.of("1 张三 主攻 队长"));
    }
}
