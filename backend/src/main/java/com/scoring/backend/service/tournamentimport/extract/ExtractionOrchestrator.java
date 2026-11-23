package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.Draft;
import com.scoring.backend.service.tournamentimport.DraftValidator;
import com.scoring.backend.service.tournamentimport.ValidationResult;
import com.scoring.backend.config.LlmProperties;
import com.scoring.backend.service.tournamentimport.llm.ChatMessage;
import com.scoring.backend.service.tournamentimport.llm.LlmCallOptions;
import com.scoring.backend.service.tournamentimport.llm.LlmClientException;

import com.scoring.backend.service.tournamentimport.parse.DocumentParseService;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 抽取编排器（P1 核心）：解析产物 + LLM → 中间 Schema 草稿（含双模型交叉与置信合成）。
 *
 * <p>流程（实施方案 §6 LLM 调用策略 + 中间 Schema v1.0 §2 confidence 语义）：</p>
 * <ol>
 *   <li><b>勘探</b>（主力模型 1 次）：文档摘要（首页/各 sheet 名 + 前几行）→ sportType /
 *       participantType / tournament.name/location + 组别/队伍结构骨架，全部带 evidence；
 *       排球强制团体为确定性纠偏（Schema §1 规则 1）。</li>
 *   <li><b>规则映射</b>（每组别/顶层 1 次）：规则文字 → ruleMapping；relay 关键词
 *       （接力/追分）仅在羽毛球团体（sportType=0 ∧ participantType=1）语境下确定性短路，
 *       命中 ⇒ 直接 UNMAPPABLE + reasons（§6.2.1，不再调模型；排球等其余语境交由 LLM 按原文判断）。</li>
 *   <li><b>名册抽取</b>（分片）：按解析单元切 ≤10 行/段（单请求名单 ≤10 行，防长名单精度下滑），
 *       逐段抽取并按勘探骨架的队伍/组别名归并；无法归属的行记入 failures。</li>
 *   <li><b>交叉模型交叉</b>（仅 PDF_TEXT/EXCEL/DOCX；PDF_SCAN 跳过；crosscheck=none
 *       时跳过全部交叉调用，disagreements 为空）：b/c 同 prompt 发交叉槽位模型，
 *       逐字段归一化比对（数字/去空白/全半角），不一致 ⇒ crossCheck.disagreements 记
 *       {path, glm=主力值, ds=交叉值} 且该字段降 low。</li>
 *   <li><b>置信合成</b>：DraftValidator + T8 锚定 provider 复算，按 §2 语义定 high/low
 *       （锚定未命中/交叉分歧/校验未过 ⇒ low；缺证据 ⇒ 宁 null 勿猜，置空并记 failures），
 *       回填 stats。</li>
 * </ol>
 *
 * <p>结构化输出：统一 schema 校验 + 1 次带"上次输出+错误说明"的重试，两次失败该段记
 * failures（"解析失败段转人工补录"），不猜值。LLM 调用总数上限默认 100（含重试与交叉调用，
 * 可配 {@code llm.max-calls-per-job}），超限抛 {@link ExtractionAbortException}("LLM_QUOTA")。</p>
 *
 * <p>模型槽位（2026-11-18 多厂家重构）：主力/交叉走 {@link LlmProperties} 的
 * primary/crosscheck 槽位按名查厂家预设池（providers），厂商可零代码切换。</p>
 *
 * <p>实例持有调用计数，<b>不跨任务共享</b>：每个导入任务新建一个实例。名册阶段（{@code
 * llm.roster-parallelism > 1}，性能方案 b）在实例内部起线程池并发发 LLM 调用，共享状态按
 * 以下方式保护：调用计数 {@code AtomicInteger} + 熔断标记 {@code volatile}、每段 failures/disagreements
 * 局部缓冲后<b>按段序串行归并</b>、勘探骨架（divisions/teams）与交叉比对只在归并阶段写入
 * ⇒ 并行结果与串行结果逐字段一致（含成员顺序与 disagreements 路径稳定性）。</p>
 */
public class ExtractionOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(ExtractionOrchestrator.class);

    /**
     * 单任务 LLM 调用上限的代码默认值（主力 + 交叉、含重试，全部计数）。
     *
     * <p>旧值 40 是<b>单文件时代</b>假设；A1 修复后多文件（规程 PDF + 名册 XLSX）的每个 sheet
     * 都要走一次名册分片（还要 × 交叉模型），14 队合法导入就需 ~40+ 次，会误撞熔断把整单判 FAILED。
     * 现默认 100，且可由 {@code llm.max-calls-per-job} 配置（{@link LlmProperties#getMaxCallsPerJob()}）；
     * <b>熔断防 runaway 的语义不变</b>：超限仍抛 {@link ExtractionAbortException}("LLM_QUOTA")、
     * 失败码与文案格式逐字不变。</p>
     */
    public static final int DEFAULT_MAX_LLM_CALLS = 100;

    /** 名册分片上限：单请求名单 ≤10 行（长名单精度实测下滑） */
    public static final int ROSTER_SEGMENT_MAX_LINES = 10;

    /**
     * 名册续段携带的表头上下文行数（F3）：Excel sheet / DOCX 段落的第 2+ 段前置该组前 3 行
     * （标题 / 队标签 / 表头），让续段知道球员该归哪一队；<b>上下文不占 ≤{@value #ROSTER_SEGMENT_MAX_LINES}
     * 的数据行预算</b>，仅第 1 段本就含这些行 ⇒ 不重复携带。
     */
    public static final int ROSTER_CONTEXT_HEADER_LINES = 3;

    /**
     * Ring3c（v6）/Ring3d（v7）：节级标题行的行长度上限（trim 后字符数）——尾锚判定的合理性边界，
     * 真实节标题（含赛事名前缀，r2 复核反例 21 字）应命中，长规程/日程行不在此限内。
     */
    public static final int SECTION_TITLE_MAX_CHARS = 40;

    /** Ring3c（v6）：尾锚窗口——后缀末端距行尾的容忍字数（「组/名单/赛」等装饰后缀） */
    public static final int SECTION_TITLE_TAIL_CHARS = 4;

    /** Ring3c（v6）：PDF 页名册段上下文注入的节级组别提示行前缀（后接白名单后缀原文） */
    public static final String SECTION_HEADER_PREFIX = "当前组别：";

    /**
     * Ring3d（v7）：PDF 页名册段上下文注入的当前单位提示行前缀（后接骨架单位前缀原文）。
     * gd2020 证明件（job125）揭示：多组别秩序册续页缺的是<b>单位名</b>（「深圳市」在上一页），
     * 组别标题反而常在续页数据行内——模型构造消歧名 {@code {单位}（{组别}）} 缺单位 ⇒ 仍合规跳过。
     */
    public static final String SECTION_UNIT_PREFIX = "当前单位：";

    /**
     * Ring3d（v7，审查 r1🔴1）：单位抬头固定装饰集——剥一层尾部装饰后与单位前缀全等即命中
     * （「广州市代表队」→广州市）。仅固定集，不做任意尾锚（单位前缀互为子串，包含匹配易误命中）。
     */
    static final String[] UNIT_DECORATIONS = {"代表队", "代表隊", "队"};

    /**
     * LLM 分片并行度的代码默认（性能方案 b，现 govern 勘探分片 / 名册分片 / 逐组规则映射三阶段）：
     * <b>1 = 串行</b>，与并行改造之前的行为逐字一致
     * （调用发起顺序、failures / disagreements 追加顺序、LLM 调用总数观测全部不变）。
     *
     * <p>并行机制已实现并通过回归测试（{@code llm.roster-parallelism: 4} 一行配置即开，解析口径见
     * {@link #rosterParallelismOf}），但代码默认不开：中转端点的并发限流阈值未经实测（本改造全程禁网、
     * 不允许跑真实 job），而并行下调失败的表现是「整段成员缺席 + failures」——属可用性回归而非纯性能收益。
     * 夜间无人值守阶段先保正确性，白天用真实 job 观测单次延迟与 429 率后再开。</p>
     */
    public static final int DEFAULT_ROSTER_PARALLELISM = 1;

    /** 并行度硬上限（池再大对 100 次配额与中转限流都无收益，只放大失败面） */
    public static final int MAX_ROSTER_PARALLELISM = 6;

    /** relay 关键词（P1 预置 UNMAPPABLE，§6.2.1；2026-11-17 裁决：仅限羽毛球团体语境，
     *  「轮转」移除——排球“轮转发球”是常规术语，排球/非羽毛球团体的 relay 判定交给规则映射 LLM 按原文判断） */
    static final Set<String> RELAY_KEYWORDS = Set.of("接力", "追分");

    /** 勘探摘要字符预算（PDF 各页全行 + 各 sheet 名及前几行；单请求预算 / 分片上限） */
    static final int RECON_SUMMARY_MAX_CHARS = 8000;

    /**
     * 勘探分片重叠字符数（C 板 job14 修复）：相邻分片共享上一片尾部约 500 字符的<b>完整行</b>，
     * 防止组别标题/名单行正好被切在片边界。重叠只用于去重，不重复计入骨架。
     */
    static final int RECON_CHUNK_OVERLAP_CHARS = 500;

    /** 规则映射全文本预算（防止超长文档撑爆上下文；超出截断） */
    static final int FULL_TEXT_MAX_CHARS = 40000;

    /** 规则映射专用超时/重试默认（job6 B2）：300s + 1 次重试（共 2 次），避免 3 次全量重试放大至 ~9min */
    public static final int DEFAULT_RULE_MAPPING_TIMEOUT_MILLIS = 300_000;
    public static final int DEFAULT_RULE_MAPPING_RETRY_ATTEMPTS = 1;
    static final LlmCallOptions DEFAULT_RULE_MAPPING_OPTIONS = LlmCallOptions.of(
            LlmCallOptions.TASK_RULE_MAPPING, DEFAULT_RULE_MAPPING_TIMEOUT_MILLIS, DEFAULT_RULE_MAPPING_RETRY_ATTEMPTS);

    /**
     * 勘探专用超时/重试默认（job24 修复）：分片勘探输入~9926 字符、非流式生成实测单次 ~287s，
     * 旧口径走全局 180s ⇒ SocketTimeoutException 三次全挂 ⇒ 骨架缺片（teams=[]/divisions=null）
     * ⇒ 名册抽到成员但归属失败。放宽至 360s（仍保留 2 次重试，共 3 次），yml 可用
     * {@code llm.tasks.recon.*} 覆盖（优先级：任务级 &gt; profile 级 &gt; 全局）。
     */
    public static final int DEFAULT_RECON_TIMEOUT_MILLIS = 360_000;
    public static final int DEFAULT_RECON_RETRY_ATTEMPTS = 2;
    static final LlmCallOptions DEFAULT_RECON_OPTIONS = LlmCallOptions.of(
            LlmCallOptions.TASK_RECON, DEFAULT_RECON_TIMEOUT_MILLIS, DEFAULT_RECON_RETRY_ATTEMPTS);

    private final LlmChatClientBridge client;
    private final PromptBuilder prompts = new PromptBuilder();
    private final int maxLlmCalls;
    /** 主力槽位 profile 名（勘探/规则映射/名册抽取） */
    private final String primaryName;
    /** 交叉槽位 profile 名；null（crosscheck=none）= 跳过全部交叉调用 */
    private final String crosscheckName;
    /** 规则映射任务的传输参数覆盖（其余任务仍走 profile/全局默认） */
    private final LlmCallOptions ruleMappingOptions;
    /** 勘探任务（含分片勘探）的传输参数覆盖（job24：分片单次 ~287s 超全局 180s） */
    private final LlmCallOptions reconOptions;
    /**
     * LLM 并行度（性能方案 b + C 板 job14 修复）：{@code <=1} = 串行（不建线程池）；
     * {@code >1} = 跨任务并行发起调用、按段/按组下标串行归并。
     *
     * <p><b>该旋钮现 govern 三个阶段</b>：① 勘探分片调用（{@link #callReconChunks}，长文档批量吞吐的关键）；
     * ② 名册分片调用（{@link #callRosterSegments}）；
     * ③ 形态 A 的逐组规则映射调用（{@link #callRuleMappings}）。三阶段都只并行「LLM 调用 + 局部校验」，
     * 结果按原始顺序串行归并 ⇒ 并行与串行的产物逐字段一致。全局并发仍由
     * {@code LlmChatClient} 的 Semaphore（429 修复）统一夹住，本类不另建闸。</p>
     */
    private final int rosterParallelism;
    /** LLM 调用计数（b：并行下改原子量，配额闸门 CAS 占位，计数永不越界） */
    private final AtomicInteger llmCalls = new AtomicInteger();
    /** 配额熔断标记（b：一段抛穿后其余并行任务立即短路，不再白烧中转额度） */
    private volatile boolean quotaAborted;

    /** 生产入口：真实 LLM 传输客户端 + 槽位配置（任务级 timeout/retry 覆盖透传到传输层） */
    public ExtractionOrchestrator(com.scoring.backend.service.tournamentimport.llm.LlmChatClient client,
                                  LlmProperties properties) {
        this(forwardingBridge(client),
                properties.getPrimary(),
                properties.isCrossCheckEnabled() ? properties.getCrosscheck().trim() : null,
                maxCallsPerJobOf(properties), ruleMappingOptionsOf(properties), reconOptionsOf(properties),
                rosterParallelismOf(properties));
    }

    /**
     * 生效并行度（性能方案 b）：yml {@code llm.roster-parallelism} 优先，未配置或非法值（{@code <1}）
     * 取代码默认 {@link #DEFAULT_ROSTER_PARALLELISM}（串行），并统一夹到 {@link #MAX_ROSTER_PARALLELISM}。
     */
    static int rosterParallelismOf(LlmProperties properties) {
        Integer configured = properties == null ? null : properties.getRosterParallelism();
        int effective = configured == null || configured < 1 ? DEFAULT_ROSTER_PARALLELISM : configured;
        if (effective > MAX_ROSTER_PARALLELISM) {
            log.warn("llm.roster-parallelism={} 超过上限，按 {} 生效", effective, MAX_ROSTER_PARALLELISM);
            return MAX_ROSTER_PARALLELISM;
        }
        return effective;
    }

    /** 生效上限：yml {@code llm.max-calls-per-job} 优先，未配置/非法值（≤0）取代码默认 100 */
    static int maxCallsPerJobOf(LlmProperties properties) {
        Integer configured = properties == null ? null : properties.getMaxCallsPerJob();
        return configured == null || configured < 1 ? DEFAULT_MAX_LLM_CALLS : configured;
    }

    /**
     * 测试入口：可注入调用上限（配额熔断用例），槽位取默认 glm/deepseek。
     *
     * <p>故意只绑两参 {@code completeJson}：任务级覆盖在桩侧自然降级为无覆盖，
     * 既有 Mockito 桩（全部按两参路径 stub）行为完全不变。</p>
     */
    ExtractionOrchestrator(com.scoring.backend.service.tournamentimport.llm.LlmChatClient client, int maxLlmCalls) {
        this(client, "glm", "deepseek", maxLlmCalls);
    }

    /** 测试入口：默认槽位 glm/deepseek */
    ExtractionOrchestrator(com.scoring.backend.service.tournamentimport.llm.LlmChatClient client) {
        this(client, "glm", "deepseek", DEFAULT_MAX_LLM_CALLS);
    }

    ExtractionOrchestrator(com.scoring.backend.service.tournamentimport.llm.LlmChatClient client,
                           String primaryName, String crosscheckName, int maxLlmCalls) {
        this(client::completeJson, primaryName, crosscheckName, maxLlmCalls, DEFAULT_RULE_MAPPING_OPTIONS,
                DEFAULT_ROSTER_PARALLELISM);
    }

    /** 测试入口（性能方案 b）：显式注入名册并行度（1=串行、{@code >1}=并行），其余取默认槽位与上限 */
    ExtractionOrchestrator(com.scoring.backend.service.tournamentimport.llm.LlmChatClient client,
                           String primaryName, String crosscheckName, int maxLlmCalls, int rosterParallelism) {
        this(client::completeJson, primaryName, crosscheckName, maxLlmCalls, DEFAULT_RULE_MAPPING_OPTIONS,
                rosterParallelism);
    }

    /** 生产桥接：两参与三参入口都转发给真实客户端，使任务级覆盖生效 */
    private static LlmChatClientBridge forwardingBridge(
            com.scoring.backend.service.tournamentimport.llm.LlmChatClient client) {
        return new LlmChatClientBridge() {
            @Override
            public String completeJson(String providerName, List<ChatMessage> messages) {
                return client.completeJson(providerName, messages);
            }

            @Override
            public String completeJson(String providerName, List<ChatMessage> messages, LlmCallOptions options) {
                return client.completeJson(providerName, messages, options);
            }
        };
    }

    /** 规则映射任务级覆盖：yml {@code llm.tasks.rule-mapping.*} 存在则用它，否则取代码默认 300s/1 次重试 */
    static LlmCallOptions ruleMappingOptionsOf(LlmProperties properties) {
        LlmProperties.Task task = properties == null ? null : properties.task(LlmCallOptions.TASK_RULE_MAPPING);
        if (task == null) {
            return DEFAULT_RULE_MAPPING_OPTIONS;
        }
        Integer timeout = task.getTimeoutMillis() != null
                ? task.getTimeoutMillis() : DEFAULT_RULE_MAPPING_OPTIONS.timeoutMillis();
        Integer retry = task.getRetryAttempts() != null
                ? task.getRetryAttempts() : DEFAULT_RULE_MAPPING_OPTIONS.retryAttempts();
        return LlmCallOptions.of(LlmCallOptions.TASK_RULE_MAPPING, timeout, retry);
    }

    /** 勘探任务级覆盖：yml {@code llm.tasks.recon.*} 存在则用它，否则取代码默认 360s/2 次重试 */
    static LlmCallOptions reconOptionsOf(LlmProperties properties) {
        LlmProperties.Task task = properties == null ? null : properties.task(LlmCallOptions.TASK_RECON);
        if (task == null) {
            return DEFAULT_RECON_OPTIONS;
        }
        Integer timeout = task.getTimeoutMillis() != null
                ? task.getTimeoutMillis() : DEFAULT_RECON_OPTIONS.timeoutMillis();
        Integer retry = task.getRetryAttempts() != null
                ? task.getRetryAttempts() : DEFAULT_RECON_OPTIONS.retryAttempts();
        return LlmCallOptions.of(LlmCallOptions.TASK_RECON, timeout, retry);
    }

    ExtractionOrchestrator(LlmChatClientBridge bridge, String primaryName, String crosscheckName,
                           int maxLlmCalls) {
        this(bridge, primaryName, crosscheckName, maxLlmCalls, DEFAULT_RULE_MAPPING_OPTIONS,
                DEFAULT_ROSTER_PARALLELISM);
    }

    /** 测试入口：只改规则映射覆盖（勘探覆盖取代码默认） */
    private ExtractionOrchestrator(LlmChatClientBridge bridge, String primaryName, String crosscheckName,
                                   int maxLlmCalls, LlmCallOptions ruleMappingOptions, int rosterParallelism) {
        this(bridge, primaryName, crosscheckName, maxLlmCalls, ruleMappingOptions, DEFAULT_RECON_OPTIONS,
                rosterParallelism);
    }

    private ExtractionOrchestrator(LlmChatClientBridge bridge, String primaryName, String crosscheckName,
                                   int maxLlmCalls, LlmCallOptions ruleMappingOptions,
                                   LlmCallOptions reconOptions, int rosterParallelism) {
        this.client = bridge;
        this.primaryName = primaryName;
        this.crosscheckName = crosscheckName;
        this.maxLlmCalls = Math.max(1, maxLlmCalls);
        this.ruleMappingOptions = ruleMappingOptions;
        this.reconOptions = reconOptions == null ? LlmCallOptions.NONE : reconOptions;
        this.rosterParallelism = Math.max(1, Math.min(rosterParallelism, MAX_ROSTER_PARALLELISM));
    }

    /** 传输桥接：只依赖 completeJson 签名，便于 Mockito 按 profile 名桩测 */
    @FunctionalInterface
    interface LlmChatClientBridge {
        String completeJson(String providerName, List<ChatMessage> messages);

        /**
         * 任务级覆盖入口。默认实现丢弃 options 回落两参路径 ⇒ 测试桩无需改造即可保持旧行为；
         * 生产桥接（{@link #forwardingBridge}）会 override 本方法把覆盖真正传给传输层。
         */
        default String completeJson(String providerName, List<ChatMessage> messages, LlmCallOptions options) {
            return completeJson(providerName, messages);
        }
    }

    // ---------- 对外 ----------

    /**
     * 编排一次完整抽取。
     *
     * @throws ExtractionAbortException LLM 调用总数超上限（LLM_QUOTA）
     */
    public ExtractionResult extract(ParsedDocument doc) {
        if (doc == null) {
            throw new IllegalArgumentException("ParsedDocument 为 null");
        }
        List<String> failures = new ArrayList<>();
        List<Draft.Disagreement> disagreements = new ArrayList<>();
        Set<String> downgrades = new HashSet<>();

        Draft draft = new Draft();
        draft.setSchemaVersion(1);
        draft.setMeta(buildMeta(doc));
        boolean crossEnabled = doc.getDocType() != ParsedDocument.DocType.PDF_SCAN && crosscheckName != null;

        // ---- a. 勘探（主力模型；长文档按 ≤8000 字符/片分片勘探后按文档顺序合并骨架） ----
        // C 板 job14 修复：旧实现把整篇摘要硬截断到 8000 字符，只覆盖前几页 ⇒ 骨架欠抽 ⇒
        // 名册白名单缺组 ⇒ 其余页静默返回空 divisions。现全文切分、每片一次勘探、合并去重。
        List<String> summaryBlocks = docSummaryBlocks(doc);
        String fullSummary = joinBlocks(summaryBlocks);
        List<ReconChunk> reconChunks = chunkSummary(fullSummary);
        int docChars = 0;
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (u.getText() != null) {
                docChars += u.getText().length();
            }
        }
        boolean summaryTruncated = fullSummary.length() > RECON_SUMMARY_MAX_CHARS;
        boolean singleRecon = reconChunks.size() == 1;
        log.info("[抽取统计] 解析页数={} 文档字符={} 勘探摘要字符={} 摘要截断={} 勘探分片={} 路径={}",
                doc.getPageCount(), docChars, fullSummary.length(), summaryTruncated, reconChunks.size(),
                singleRecon ? "单片(" + PromptBuilder.RECON_SINGLE_PROMPT_VERSION + ")"
                        : "分片(" + PromptBuilder.PROMPT_VERSION + ")");
        int callsBeforeRecon = llmCalls.get();
        // 勘探分片之间互不依赖 ⇒ 与名册/规则映射同一口径并行（按下标提交、按下标取回后按片序落
        // failures 与 parts，mergeRecon 的入参顺序与串行完全一致 ⇒ 并行 == 串行，见 callReconChunks）
        List<ReconPart> reconParts = callReconChunks(reconChunks, singleRecon, failures);
        int reconCalls = llmCalls.get() - callsBeforeRecon;
        if (reconParts.size() < reconChunks.size()) {
            // 部分片转人工 ⇒ 白名单必然缺组（job14 的静默漏抽形态），必须留可观测痕迹
            log.warn("勘探分片仅 {}/{} 片产出骨架，其余片已转人工：长文档可能仍有组别未进入名册白名单",
                    reconParts.size(), reconChunks.size());
        }
        if (reconParts.isEmpty()) {
            failures.add("文档结构未识别，请人工补录赛事类型与名单骨架");
            return finish(draft, disagreements, failures);
        }
        // 单片（含小文档）沿用旧路径：不进入合并逻辑（prompt 见 RECON_SINGLE v3，单/分片共用 base）
        // 审查 W3：非重叠同名合并实体集 ⇒ 名册阶段禁用去重（单片路径无合并，集恒空）
        Set<String> dedupSuppressed = new HashSet<>();
        SegmentJson.ReconResponse recon = reconParts.size() == 1
                ? reconParts.get(0).response()
                : mergeRecon(reconParts, failures, dedupSuppressed);
        // 审查 N3：recon 契约=骨架，单/分片路径统一裁剪越权字段（分片路径 mergeRecon 内已裁剪，此处幂等）
        stripNonSkeletonFields(recon);
        if (recon == null) {
            failures.add("文档结构未识别，请人工补录赛事类型与名单骨架");
            return finish(draft, disagreements, failures);
        }
        // 根因①最小诚实步：形态冲突已由 mergeRecon 落 failures ⇒ 同步把 participantType 降 low
        downgrades.addAll(reconDowngrades(failures));

        draft.setSportType(stripConfidence(recon.sportType));
        draft.setTournament(stripTournament(recon.tournament));
        draft.setParticipantType(forceTeamIfVolleyball(stripConfidence(recon.participantType), draft.getSportType()));

        Integer participantType = wrappedValue(draft.getParticipantType());
        boolean formA = participantType != null && participantType == 0;
        boolean formB = participantType != null && participantType == 1;
        if (!formA && !formB) {
            failures.add("参赛类型未识别，名册与规则映射抽取已跳过，请人工补录");
            return finish(draft, disagreements, failures);
        }

        // 名册骨架（勘探产出）+ 实体索引（归并与分歧路径定位）
        List<Draft.DivisionDraft> divisions = formA ? new ArrayList<>() : null;
        List<Draft.TeamDraft> teams = formB ? new ArrayList<>() : null;
        Map<String, List<Integer>> entityIndex = new LinkedHashMap<>();
        if (formA) {
            draft.setDivisions(divisions);
            if (recon.divisions != null) {
                for (Draft.DivisionDraft d : recon.divisions) {
                    if (d == null) {
                        continue;
                    }
                    d.setPlayers(new ArrayList<>());
                    d.setName(stripConfidence(d.getName()));
                    d.setPlayerCount(stripConfidence(d.getPlayerCount()));
                    d.setDrawMode(stripConfidence(d.getDrawMode()));
                    d.setGroups(stripConfidence(d.getGroups()));
                    divisions.add(d);
                }
            }
            indexEntities(entityIndex, divisions.size(), i -> wrappedValue(divisions.get(i).getName()));
        } else {
            draft.setTeams(teams);
            if (recon.teams != null) {
                for (Draft.TeamDraft t : recon.teams) {
                    if (t == null) {
                        continue;
                    }
                    t.setMembers(new ArrayList<>());
                    t.setName(stripConfidence(t.getName()));
                    t.setSeed(stripConfidence(t.getSeed()));
                    teams.add(t);
                }
            }
            draft.setDrawMode(stripConfidence(recon.drawMode));
            draft.setGroups(stripConfidence(recon.groups));
            indexEntities(entityIndex, teams.size(), i -> wrappedValue(teams.get(i).getName()));
        }
        List<String> entityNames = entityDisplayNames(entityIndex, formA ? divisions : teams);
        // 名册归属别名索引（A2 回退用）：强归一化名 → 实体下标列表，歧义项保留全量列表以便「宁缺勿乱归」判定
        Map<String, List<Integer>> aliasIndex = aliasIndexOf(entityIndex);
        // job18：白名单为空有两种截然不同的成因，必须区分对待（见 anonymousUniqueEntity 注释）
        int entityCount = (formA ? divisions : teams).size();
        // 匿名唯一实体：骨架确有 1 个实体、但文档未给出它的名称（entityNames 空 ⇔ 无一实体有名）。
        // 此时「一律跳过」措辞会把整份名单判为无法归属而静默全漏 ⇒ 改用「唯一实体」措辞 + 按下标 0 归并。
        boolean anonymousUniqueEntity = entityNames.isEmpty() && entityCount == 1;
        log.info("[抽取统计] 骨架{}数={}{}{}", formA ? "组" : "队伍", entityNames.size(),
                anonymousUniqueEntity ? " 匿名唯一实体归并模式=开（骨架唯一实体无名称，名册按下标 0 归并，name 保持 null）"
                        : (entityNames.isEmpty() && entityCount > 1
                        ? " 匿名实体数=" + entityCount + "（多个未命名实体⇒保留「一律跳过」措辞）" : ""),
                formA ? " 各组playerCount=" + divisionPlayerCounts(divisions) : "");
        if (entityNames.isEmpty()) {
            if (entityCount == 0) {
                // 空骨架 ⇒ 名册白名单为空 ⇒ 所有名单行都会被「无法归属」静默跳过（job14 同款形态）
                log.warn("勘探骨架未识别到任何{}（勘探分片={}），名册白名单为空 ⇒ 名单可能整体缺失，请核对文档结构",
                        formA ? "组别" : "队伍", reconChunks.size());
            } else if (!anonymousUniqueEntity) {
                // 多个匿名实体⇒归并目标不唯一，宁缺勿乱归（不改措辞），但不得继续静默：记 failure 供人工核对
                log.warn("勘探骨架识别到 {} 个全部未命名的{}（勘探分片={}）⇒ 名册白名单为空且归并目标不唯一，"
                        + "保留「无法归属一律跳过」措辞，已记 extractionFailures 请人工核对",
                        entityCount, formA ? "组别" : "队伍", reconChunks.size());
                failures.add("多个未命名实体，名册归属不确定，请人工核对");
            }
        }

        // ---- b. 规则映射（每组别/顶层 1 次；relay 确定性预检仅限羽毛球团体语境，
        //      勘探结果 sportType/participantType 未定时不短路，交由规则映射 LLM 按原文判断） ----
        int callsBeforeRule = llmCalls.get();
        String fullText = fullDocText(doc);
        // job6 B1：规则映射输入另走一份裁剪过的文本（剔除 Excel 名册行），不影响勘探/名册输入
        String ruleText = ruleMappingText(doc);
        boolean relayShortCircuit = formB
                && Integer.valueOf(0).equals(wrappedValue(draft.getSportType()))
                && containsRelay(doc);
        if (formA) {
            // C 板 job14 修复：逐组规则映射相互独立 ⇒ 复用名册并行执行器（同一 roster-parallelism 旋钮），
            // 结果按组别下标保序归并（并行 == 串行，与名册 b 修复的段序归并同一确定性口径）。
            for (RuleMappingCall call : callRuleMappings(divisions, relayShortCircuit, ruleText, fullText,
                    crossEnabled)) {
                failures.addAll(call.failures());
                disagreements.addAll(call.disagreements());
                downgrades.addAll(call.downgrades());
                divisions.get(call.index()).setRuleMapping(call.rm());
            }
        } else {
            Draft.RuleMappingDraft rm = buildRuleMapping("整个赛事", relayShortCircuit, ruleText, fullText,
                    crossEnabled, failures, disagreements, downgrades, "ruleMapping");
            draft.setRuleMapping(rm);
        }
        int ruleCalls = llmCalls.get() - callsBeforeRule;
        applyManualDrawModePolicy(draft, formA, failures);

        // ---- c. 名册抽取（分片 ≤10 行/段） ----
        // b（性能方案）：调用阶段可跨段并行（只做「LLM 调用 + 结构校验重试 + F2 后置纠正」，
        // 全部落在片段局部对象与局部 failures 列表上），归并/交叉阶段仍<b>按段序串行</b> ⇒
        // 共享骨架写入、disagreements 查重、failures 追加顺序与改造前的串行实现逐字同序。
        int callsBeforeRoster = llmCalls.get();
        Set<Integer> rosterMentioned = new HashSet<>();
        // Ring3c/d：形态 B 才传消歧后缀集+单位前缀集（形态 A divisions 名无消歧后缀 ⇒ 空集=功能关闭）
        List<RosterSeg> segments = rosterSegments(doc,
                formB ? rosterGroupSuffixes(entityNames) : Set.of(),
                formB ? rosterUnitPrefixes(entityNames) : Set.of());
        for (RosterCall call : callRosterSegments(segments, formA, entityNames, entityCount, crossEnabled)) {
            failures.addAll(call.glmFailures());
            if (call.glm() == null) {
                continue; // 两次失败已记 failures，该段成员缺席（宁缺勿猜），交叉调用同批跳过
            }
            RosterSeg seg = call.seg();
            collectMentionedEntities(formA, call.glm(), seg.sheet(), entityIndex, aliasIndex, rosterMentioned);
            MergeOutcome merged = mergeRoster(formA, call.glm(), entityIndex, aliasIndex, seg.sheet(),
                    divisions, teams, failures, dedupSuppressed);
            log.info("名册分片[{}] 来源={} sheet={} 行数={} 返回实体={} 归并人数={} 归属失败={} 累计failures={}",
                    seg.label(), seg.source(), seg.sheet(), seg.lines().size(),
                    merged.entries(), merged.merged(), merged.unresolved(), failures.size());
            failures.addAll(call.dsFailures());
            if (call.ds() != null) {
                crossCheckRoster(formA, call.glm(), call.ds(), entityIndex, disagreements, downgrades);
            }
        }
        int rosterCalls = llmCalls.get() - callsBeforeRoster;
        // job20 静默错修复：单打组别（playerCount≠2）的 players[].members 空数组 ⇒ null 确定性归一
        //（名册归并之后、置信合成之前做一次，与并行段序无关 ⇒ 并行==串行）
        normalizeSinglesMembers(formA, divisions);
        warnZeroMemberDivisions(formA, divisions, rosterMentioned, failures);
        log.info("[抽取统计] 勘探调用={} 规则映射调用={} 名册调用={} 总调用={}/{}",
                reconCalls, ruleCalls, rosterCalls, llmCalls.get(), maxLlmCalls);

        // ---- e. 置信合成（两轮：先合法化配对，再按锚定/分歧/校验降级） ----
        DraftValidator validator = new DraftValidator(DocumentParseService.toAnchoringProvider(doc));
        // 预合成：confidence 临时 high/null，保证 confidence 配对合法（§2），避免校验器 pairing 噪音
        synthesize(draft, formA, java.util.Set.of(), failures);
        ValidationResult vr = validator.validate(draft);
        // 锚定未命中（ConfidenceDowngrade/warning）与校验未过（blocking/warning）路径 ⇒ low（§2 语义）
        vr.getBlockings().forEach(issue -> downgrades.add(issue.getPath()));
        vr.getWarnings().forEach(issue -> downgrades.add(issue.getPath()));
        vr.getConfidenceDowngrades().forEach(cd -> downgrades.add(cd.getPath()));
        synthesize(draft, formA, downgrades, failures);

        return finish(draft, disagreements, failures);
    }

    /** 最近一次 extract 的 LLM 调用总数（主力 + 交叉 + 重试；供 job 表/测试观测） */
    public int getLastLlmCallCount() {
        return llmCalls.get();
    }

    /** 本实例生效的单任务调用上限（测试可见；生产侧来自 {@code llm.max-calls-per-job}） */
    int maxLlmCalls() {
        return maxLlmCalls;
    }

    // ---------- LLM 调用（配额 + 抽取级重试） ----------

    @FunctionalInterface
    interface JsonParser<T> {
        T parse(String raw) throws IllegalArgumentException;
    }

    /**
     * 单段 LLM JSON 调用（无任务级覆盖）：schema 校验失败 ⇒ 带"上次输出+错误说明"重发 1 次；仍失败 ⇒
     * failures 记"解析失败段转人工补录"并返回 null（不猜值）。
     * 每次真实 HTTP 调用（含重试）都计入配额；传输层异常（4xx/重试耗尽/未配置）该段直接失败。
     */
    private <T> T callLlmJson(String providerName, List<ChatMessage> messages,
                              JsonParser<T> parser, String label, List<String> failures) {
        return callLlmJson(providerName, messages, parser, label, failures, LlmCallOptions.NONE);
    }

    /**
     * 同上 + 任务级传输参数覆盖（job6 B2：规则映射单独 300s + 1 次重试）。
     * options 为 {@link LlmCallOptions#NONE} 时与旧行为逐字一致（其余任务全部走该入口）。
     */
    private <T> T callLlmJson(String providerName, List<ChatMessage> messages,
                              JsonParser<T> parser, String label, List<String> failures,
                              LlmCallOptions options) {
        String lastOutput = null;
        String lastError = null;
        int inputChars = messages.stream().mapToInt(m -> m.getText() == null ? 0 : m.getText().length()).sum();
        for (int attempt = 0; attempt < 2; attempt++) {
            List<ChatMessage> msgs = attempt == 0
                    ? messages
                    : prompts.retryMessages(messages, lastOutput, lastError);
            String raw;
            long startNanos = System.nanoTime();
            try {
                raw = callCounted(providerName, msgs, options);
            } catch (LlmClientException e) { // 含 LlmNotConfiguredException（其子类）：传输层失败该段直接转人工
                log.warn("LLM 调用失败→转人工：{} provider={} attempt={} 输入 {} 字符 耗时 {}ms{}：{}",
                        label, providerName, attempt + 1, inputChars, elapsedMillis(startNanos),
                        optionsHint(options), e.getMessage());
                failures.add("LLM 调用失败段转人工补录：" + label + "（" + e.getMessage() + "）");
                return null;
            }
            try {
                T parsed = parser.parse(raw);
                log.info("LLM 调用完成：{} provider={} attempt={} 输入 {} 字符 输出 {} 字符 耗时 {}ms{}",
                        label, providerName, attempt + 1, inputChars, raw == null ? 0 : raw.length(),
                        elapsedMillis(startNanos), optionsHint(options));
                return parsed;
            } catch (IllegalArgumentException e) {
                lastOutput = raw;
                lastError = e.getMessage();
                log.warn("LLM 输出未过结构校验：{} provider={} attempt={} 输出 {} 字符 耗时 {}ms：{}",
                        label, providerName, attempt + 1, raw == null ? 0 : raw.length(),
                        elapsedMillis(startNanos), lastError);
            }
        }
        failures.add("解析失败段转人工补录：" + label);
        return null;
    }

    private static long elapsedMillis(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /** 日志后缀：仅当带任务级覆盖时输出，保持无覆盖任务的日志形状不变 */
    private static String optionsHint(LlmCallOptions options) {
        return options == null || options.isEmpty() ? "" : " [" + options + "]";
    }

    /**
     * 配额闸门：每次调用前检查，超限整单熔断（实施方案 §6 FAILED(QUOTA)）。
     *
     * <p>b（并行改造）：检查与自增合成一次 <b>CAS 占位</b>，多个名册任务并发时计数也不会越过上限；
     * 串行路径与旧实现逐字等价（第 {@code maxLlmCalls+1} 次调用前抛出、已发生调用数仍为 maxLlmCalls、
     * 失败码 LLM_QUOTA 与文案格式不变）。越限后置 {@code quotaAborted}，其余并行任务立即短路。</p>
     */
    private String callCounted(String providerName, List<ChatMessage> msgs, LlmCallOptions options) {
        if (quotaAborted) {
            throw quotaExceeded();
        }
        while (true) {
            int called = llmCalls.get();
            if (called >= maxLlmCalls) {
                quotaAborted = true;
                throw quotaExceeded();
            }
            if (llmCalls.compareAndSet(called, called + 1)) {
                break;
            }
        }
        return client.completeJson(providerName, msgs, options);
    }

    /** 熔断异常（失败码 LLM_QUOTA 与文案格式与改造前逐字一致） */
    private ExtractionAbortException quotaExceeded() {
        return new ExtractionAbortException(ExtractionAbortException.LLM_QUOTA,
                "LLM 调用次数超过单任务上限 " + maxLlmCalls + "，导入中止（LLM_QUOTA）");
    }

    /**
     * 名册响应解析器。{@code anonymousUnique} = 本次任务的「匿名唯一实体」模式（job18），
     * 只影响 {@code teams[].name} / {@code divisions[].name} 能否为 null（见 {@link SegmentJson}）；
     * 命名路径仍走旧校验、错误文案逐字不变。
     */
    private JsonParser<Object> rosterParser(boolean formA, boolean anonymousUnique) {
        return formA
                ? raw -> SegmentJson.parse(raw, SegmentJson.RosterFormA.class,
                r -> SegmentJson.validateRosterFormA(r, anonymousUnique))
                : raw -> SegmentJson.parse(raw, SegmentJson.RosterFormB.class,
                r -> SegmentJson.validateRosterFormB(r, anonymousUnique));
    }

    // ---------- 文本切片 ----------

    /**
     * 名册片段：一个 ≤10 行的解析单元组，携带 evidence 定位信息（多文件时含源文件下标/名）。
     *
     * <p><b>job8 F2（ref 粒度）</b>：旧实现里一个 (file, sheet) 组只带<b>组首单元</b>的行号作 ref，
     * 切片后段内每一行都沿用该值 ⇒ 成员行的真实行号从未被交给锚定层，模型照抄组首 ref 必然 miss。
     * 现片段逐行携带各自的真实 ref（{@code lineRefs}，与 {@code lines} 一一对应），片段级 {@code ref}
     * 语义由「整组首行」收紧为「<b>段内首行</b>」。<b>提示词模板不变</b>（{@link #promptText()} 仍对段内
     * 每行打片段级 ref 标注，不升 {@code PROMPT_VERSION}）：真实行号由 {@link #tagRosterEvidence}
     * 在解析后做确定性纠正，模型仍可能输出错 ref。</p>
     *
     * <p><b>F3（续段表头上下文）</b>：Excel sheet / DOCX 段落的第 2+ 段额外携带该组前
     * {@value #ROSTER_CONTEXT_HEADER_LINES} 行（{@code contextLines} / {@code contextRefs}，逐行真实 ref），
     * 仅用于让模型知道队标签/表头、从而把尾段球员归队；这些行<b>不计入</b> {@code lines} 的 ≤10 数据行预算，
     * 也不参与成员抽取。第 1 段/PDF 页/DOCX 表格区的上下文恒为空 ⇒ 提示词与旧实现逐字一致。</p>
     */
    public record RosterSeg(String label, String source, Object ref, String sheet, List<String> lines,
                            Integer fileIndex, String fileName, List<Object> lineRefs,
                            List<String> contextLines, List<Object> contextRefs) {

        /** 逐行 ref 缺失或长度不齐 ⇒ 回落片段级 ref（与 F2 前的旧粒度逐字一致，绝不产生错位配对） */
        public RosterSeg {
            int size = lines == null ? 0 : lines.size();
            if (lineRefs == null || lineRefs.size() != size) {
                lineRefs = repeatRef(ref, size);
            }
            int contextSize = contextLines == null ? 0 : contextLines.size();
            if (contextLines == null) {
                contextLines = List.of();
            }
            if (contextRefs == null || contextRefs.size() != contextSize) {
                contextRefs = repeatRef(ref, contextSize);
            }
        }

        /** 单文件/旧调用兼容构造：无 fileIndex（锚定键与既有行为完全一致），逐行 ref 回落片段 ref */
        public RosterSeg(String label, String source, Object ref, String sheet, List<String> lines) {
            this(label, source, ref, sheet, lines, null, null, null, null, null);
        }

        /** F2 前的 7 参兼容构造：无逐行 ref（一律回落片段 ref） */
        public RosterSeg(String label, String source, Object ref, String sheet, List<String> lines,
                         Integer fileIndex, String fileName) {
            this(label, source, ref, sheet, lines, fileIndex, fileName, null, null, null);
        }

        /** F2 的 8 参兼容构造：无续段表头上下文 */
        public RosterSeg(String label, String source, Object ref, String sheet, List<String> lines,
                         Integer fileIndex, String fileName, List<Object> lineRefs) {
            this(label, source, ref, sheet, lines, fileIndex, fileName, lineRefs, null, null);
        }

        /**
         * 逐行带位置标注的片段文本（标注供模型落 evidence，不属于文档内容）。
         *
         * <p>F3：上下文行以 {@code context=header} 标注并带各自真实 ref，渲染在数据行之前；
         * 数据行仍用片段级 ref（第 1 段/无上下文片段逐字不变）。</p>
         */
        public String promptText() {
            StringBuilder sb = new StringBuilder();
            if (fileIndex != null) {
                sb.append("[文件").append(fileIndex).append(": ").append(fileName).append("]\n");
            }
            if (!contextLines.isEmpty() && DocumentParseService.SOURCE_PAGE.equals(source)) {
                // ② Ring3b 修正（job89：120 组内重复=120 静默错）：PDF 续页页首上下文可能是球员行，
                // 按数据行渲染会诱导模型重复抽取。显式标注「仅供识别组别/队名、禁止抽取」。
                // Excel/DOCX row 组 F3 上下文=表头行，渲染逐字节不变（既有锚）。
                sb.append("以下为本页开头上下文（仅供识别组别/队名；其中人员行可能已在前段抽取，禁止从中抽取成员/参赛方）：\n");
                for (String ctx : contextLines) {
                    sb.append("- ").append(ctx).append('\n');
                }
                sb.append("上下文结束，以下才是本段数据行：\n");
            } else {
                for (int i = 0; i < contextLines.size(); i++) {
                    sb.append(contextLocPrefix(source, contextRefs.get(i), fileIndex))
                      .append(' ').append(contextLines.get(i)).append('\n');
                }
            }
            for (String line : lines) {
                sb.append(locPrefix(source, ref, sheet, fileIndex)).append(' ').append(line).append('\n');
            }
            return sb.toString();
        }
    }

    /** 续段表头上下文的行标注：保留 source/ref（真实行号）但<b>不写 sheet</b>，避免与数据行指纹混淆 */
    private static String contextLocPrefix(String source, Object ref, Integer fileIndex) {
        StringBuilder sb = new StringBuilder("[");
        if (fileIndex != null) {
            sb.append("file=").append(fileIndex).append(',');
        }
        sb.append("source=").append(source).append(",ref=").append(ref).append(",context=header]");
        return sb.toString();
    }

    private static String locPrefix(String source, Object ref, String sheet) {
        return locPrefix(source, ref, sheet, null);
    }

    private static String locPrefix(String source, Object ref, String sheet, Integer fileIndex) {
        StringBuilder sb = new StringBuilder("[");
        if (fileIndex != null) {
            sb.append("file=").append(fileIndex).append(',');
        }
        sb.append("source=").append(source).append(",ref=").append(ref);
        if (sheet != null && !sheet.isBlank()) {
            sb.append(",sheet=").append(sheet);
        }
        return sb.append(']').toString();
    }

    /**
     * 名册分片（确定性，模型无关）：<b>按解析单元自身来源路由</b>，不依赖顶层 docType（job6 A1 修复）。
     *
     * <p>路由规则（unit.source → 分片策略）：</p>
     * <ul>
     *   <li>{@code page}（PDF）→ 逐页文本按行 ≤10 行/段；<b>例外（job8 A 性能修复）</b>：文档内
     *       存在会入组的 Excel 名册行时，PDF 页分片整批跳过——规程/秩序册 PDF 页正文不含球员，
     *       旧行为为每一页白跑一次名册抽取，约占多文件 job 一半的名册调用；</li>
     *   <li>{@code row} 且属 Excel（带非空 sheet，或所属文件 docType=EXCEL）→ 按
     *       (fileIndex, sheet) 分组后 ≤10 行/段（组键/标签与既有 EXCEL 分支逐字一致）；</li>
     *   <li>{@code row} 且无 sheet（DOCX 段落）→ 按 fileIndex 聚合 ≤10 行/段；</li>
     *   <li>{@code sheet} 且所属文件 docType=DOCX（表格聚合区，伪 sheet）→ 逐单元按行 ≤10 行/段；
     *       Excel 的 sheet 头区不入名册分片（与既有 EXCEL 分支一致，也避免多耗 LLM 配额）。</li>
     * </ul>
     *
     * <p>顶层 docType 在多文件合并时只取第一个文件的类型（DocumentParseService.parseMulti），
     * 故 PDF+Excel 混传时旧实现只会走 PDF 分支、Excel 名册行整批丢失（job6「成员全空」主因）；
     * 改为按单元自身来源路由后两类单元都会被处理。</p>
     *
     * <p>回归红线：分组按「组内首个单元的出现顺序」定序，而解析层单元本身按文件顺序产出，
     * 故<b>单文件 EXCEL / 单文件 PDF / 单文件 DOCX 的分片序列与旧实现完全一致</b>
     * （组键、标签、ref、sheet、≤10 行/段语义均不变）——PDF 跳过只在「同一文档另有 Excel
     * 名册行」时生效，单文件 PDF 永远不命中该条件。</p>
     *
     * <p>已知边界（A 有意取舍）：若 PDF 本身也含名册页且同批又传了 Excel 名册，PDF 名册页
     * 不再入名册分片，那部分成员缺失由既有的「实体零成员」failures 兑底报人工核对；
     * 当前真实样本（安邦秩序册 PDF + 名单 XLSX）PDF 无球员，不命中此边界。</p>
     *
     * <p>解析层没有"队伍→行区间"的可靠映射，故以解析单元为分片原子、由 prompt 内给出已知
     * 队伍/组别名要求归属——等效实现"单请求 ≤10 行"的精度目标（实施方案 §6 拆分初衷）。</p>
     */
    List<RosterSeg> rosterSegments(ParsedDocument doc) {
        return rosterSegments(doc, Set.of(), Set.of());
    }

    /** 兼容重载：无单位前缀集（Ring3d 单位注入关闭，仅组别传播，行为同 v6 段级入口态） */
    List<RosterSeg> rosterSegments(ParsedDocument doc, Set<String> groupSuffixes) {
        return rosterSegments(doc, groupSuffixes, Set.of());
    }

    /**
     * ② Ring3c（v6）+ Ring3d（v7）：节级组别标题 + 单位名状态化传播（段级入口态）。
     *
     * <p>根因（job104 gd2020）：多组别秩序册的组别标题（「甲组男子」等）只出现在<b>节首页</b>；节内
     * 续页页首 3 行上下文=队名/球员行，无组别信息 ⇒ 模型按 Ring3b 指引「片段与上下文均无法确定
     * 组别时跳过」合规跳过（134/147 段空跳，members 28）。页级 F3 上下文治标不治本。</p>
     *
     * <p>Ring3d 证明件修正（job125）：gd2020 续页真正缺的是<b>单位名</b>（「深圳市」在上一页 p21，
     * 续页 p22 只有组别标题行在数据内）——模型构造消歧名 {@code {单位}（{组别}）} 缺单位 ⇒ 仍跳过
     * （members 72/427，空跳 133/139）。故同时传播单位名：白名单=骨架消歧名括号前单位前缀
     * （{@link #rosterUnitPrefixes}），裸单位行归一化全等命中更新 {@code currentUnit}。</p>
     *
     * <p><b>段级入口态</b>（v7 细化，替代 v6 页级末次生效）：状态机随名册段切片逐段推进——每段注入
     * <b>该段起点处</b>的单位/组别状态（「当前单位：X」「当前组别：Y」，单位行在前），段内命中的
     * 标题/单位行更新状态供后续段携带（跨页连续）。<b>含命中的段不注入对应字段</b>（标题/单位行本就
     * 在该段数据行内，注入既冗余又可能与段内新标题矛盾）——纯续页段才注入，消除多组别同页的错注入。
     * 注入行随既有 PDF 禁抽块渲染，不占 ≤10 数据行预算。</p>
     *
     * <p><b>保守化闸</b>：① 组别后缀集为空（形态 A / 单组别无消歧名）⇒ 功能自动关闭，segments 与
     * 现状逐字节一致；② 只作用 PDF 页组（Excel/DOCX row 组 F3 上下文字节不动）；③ 注入行走上下文
     * 机制（不计数据行预算、不参与锚定）；④ <b>跨源文件重置</b>（fileIndex 变更即清空单位+组别状态）；
     * ⑤ 单位前缀集空 ⇒ 仅组别传播（单位注入关闭）；⑥ 标题歧义闸（多后缀同现/括号闸/尾锚）见
     * {@link #matchSectionTitle}，单位裸行全等或固定装饰剥一层全等命中（{@link #matchUnitLine}，宁缺勿错）。</p>
     *
     * @param groupSuffixes 骨架消歧名组别后缀集（normalize 后半角括号内容）；空集=功能关闭
     * @param unitPrefixes  骨架消歧名单位前缀集（normalize 后括号前部分）；空集=单位注入关闭
     */
    List<RosterSeg> rosterSegments(ParsedDocument doc, Set<String> groupSuffixes, Set<String> unitPrefixes) {
        List<RosterSeg> out = new ArrayList<>();
        Map<String, RosterGroup> groups = new LinkedHashMap<>();
        int seq = 0;
        // job8 A（性能）：先扫一遍单元判定是否存在 Excel 名册行；有则 PDF 页分片整批不入组
        // （规程/秩序册 PDF 页无球员，旧行为逐页白跑一次名册抽取，约占多文件 job 一半调用）。
        boolean hasExcelRoster = hasExcelRosterRow(doc);
        int skippedPdfPages = 0;
        // Ring3c/d：节级组别+单位状态（段级入口态，跨页传播）；fileIndex 变更即重置（跨文件不传播）
        boolean propagationOn = groupSuffixes != null && !groupSuffixes.isEmpty();
        SectionState state = propagationOn
                ? new SectionState(groupSuffixes, unitPrefixes == null ? Set.of() : unitPrefixes) : null;
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (u.getText() == null) {
                continue;
            }
            String source = u.getSource();
            String prefix = u.getFileIndex() == null ? "" : "文件" + u.getFileIndex() + "：";
            if (DocumentParseService.SOURCE_PAGE.equals(source)) {
                List<String> lines = nonBlankLines(u.getText());
                if (lines.isEmpty()) {
                    continue;
                }
                if (hasExcelRoster) {
                    // 本来会成为一个 PDF 页分片（空页不算），计数后跳过
                    skippedPdfPages++;
                    continue;
                }
                groups.put("page#" + (seq++), new RosterGroup(prefix + "第" + u.getRef() + "页",
                        DocumentParseService.SOURCE_PAGE, u.getRef(), null,
                        u.getFileIndex(), u.getFileName(), lines));
            } else if (DocumentParseService.SOURCE_ROW.equals(source)) {
                if (u.getText().isBlank()) {
                    continue;
                }
                if (isExcelRosterRow(doc, u)) {
                    String sheet = u.getSheet() == null ? "" : u.getSheet();
                    RosterGroup group = groups.computeIfAbsent("row|" + groupKey(u.getFileIndex(), sheet), k ->
                            new RosterGroup(prefix + "sheet:" + (sheet.isBlank() ? "（默认）" : sheet),
                                    DocumentParseService.SOURCE_ROW, u.getRef(),
                                    sheet.isBlank() ? null : sheet, u.getFileIndex(), u.getFileName(), null));
                    group.addLine(u.getRef(), u.getText()); // F2：行文本与真实行号配对入组
                } else {
                    // DOCX 段落（无 sheet 概念）：按源文件聚合，单文件 fileIndex=null 时与既有单组一致
                    RosterGroup group = groups.computeIfAbsent("para#" + u.getFileIndex(), k ->
                            new RosterGroup(prefix + "段落", DocumentParseService.SOURCE_ROW, u.getRef(),
                                    null, u.getFileIndex(), u.getFileName(), null));
                    group.addLine(u.getRef(), u.getText()); // F2：行文本与真实段落序号配对入组
                }
            } else if (DocumentParseService.SOURCE_SHEET.equals(source)
                    && docTypeOf(doc, u.getFileIndex()) == ParsedDocument.DocType.DOCX) {
                List<String> lines = nonBlankLines(u.getText());
                if (lines.isEmpty()) {
                    continue;
                }
                groups.put("sheet#" + (seq++), new RosterGroup(prefix + "表格区",
                        DocumentParseService.SOURCE_SHEET, u.getRef(), null,
                        u.getFileIndex(), u.getFileName(), lines));
            }
        }
        for (RosterGroup group : groups.values()) {
            // Ring3c/d：仅 PDF 页组携带传播状态（row/sheet 组传 null ⇒ F3 渲染字节不动）
            SectionState segState = state != null && DocumentParseService.SOURCE_PAGE.equals(group.source)
                    ? state : null;
            chunkLines(group.label, group.source, group.ref, group.sheet, group.lines, group.refs,
                    group.fileIndex, group.fileName, segState, out);
        }
        if (skippedPdfPages > 0) {
            log.info("[名册分片] 同一文档含 Excel 名册行 ⇒ 跳过 {} 个 PDF 页分片（省等量名册抽取调用），"
                    + "保留分片 {} 段", skippedPdfPages, out.size());
        }
        if (propagationOn) {
            long injected = out.stream().filter(s -> DocumentParseService.SOURCE_PAGE.equals(s.source())
                    && s.contextLines().stream().anyMatch(l ->
                            l.startsWith(SECTION_HEADER_PREFIX) || l.startsWith(SECTION_UNIT_PREFIX))).count();
            // r1🟡2 实证加固：落注入原文（distinct 单位/组别），gd2020 重跑核对是否落在组别/单位词汇域
            Set<String> injectedUnits = new LinkedHashSet<>();
            Set<String> injectedHeaders = new LinkedHashSet<>();
            for (RosterSeg s : out) {
                if (!DocumentParseService.SOURCE_PAGE.equals(s.source())) {
                    continue;
                }
                for (String l : s.contextLines()) {
                    if (l.startsWith(SECTION_UNIT_PREFIX)) {
                        injectedUnits.add(l.substring(SECTION_UNIT_PREFIX.length()));
                    } else if (l.startsWith(SECTION_HEADER_PREFIX)) {
                        injectedHeaders.add(l.substring(SECTION_HEADER_PREFIX.length()));
                    }
                }
            }
            log.info("[名册分片] Ring3d 节级组别+单位传播：组别后缀 {} 个 / 单位前缀 {} 个，注入 {} / {} 个 PDF 页段"
                            + "；注入单位={} 注入组别={}",
                    groupSuffixes.size(), state.unitPrefixes.size(), injected,
                    out.stream().filter(s -> DocumentParseService.SOURCE_PAGE.equals(s.source())).count(),
                    injectedUnits, injectedHeaders);
        }
        return out;
    }

    /**
     * Ring3c：节级组别标题行判定（审查 r1 加固 + r2 尾锚）。
     *
     * <p>接受形态（按强度递减）：</p>
     * <ol>
     *   <li><b>全等</b>：归一化行与后缀全等，或「（X）」整行包裹剥除后全等（任意长度——全等即无歧义）。</li>
     *   <li><b>尾锚包含</b>：单行恰命中一个后缀、无括号注记、行 ≤{@value #SECTION_TITLE_MAX_CHARS} 字、
     *       且后缀末端落在行尾 {@value #SECTION_TITLE_TAIL_CHARS} 字窗口内——真实节标题把组别放行尾
     *       （「…锦标赛甲组女子组」「甲组男子组名单」）；日程/页眉行把组别放行头
     *       （「甲组女子 8:00 1号场」「甲组男子：9:00-11:00」）⇒ 行尾窗口外被拒。</li>
     * </ol>
     *
     * <p>歧义闸（宁缺勿错——错误注入会跨组错并同名校队，比不注入更糟）：</p>
     * <ul>
     *   <li><b>多后缀同现 ⇒ 不更新</b>：组别列举/页眉行（如「甲组男子 甲组女子 乙组男子」）归属歧义；
     *       交叠集（{甲组, 甲组男子}）内标题恒双命中 ⇒ 该文档功能自动关闭=现状。</li>
     *   <li><b>含括号 ⇒ 仅整行包裹形态视为标题</b>：消歧队名行「代表队（甲组女子）」一律排除
     *       （防队名行翻转状态）。</li>
     * </ul>
     *
     * <p>r2 复核反例驱动：纯 20 字长度闸会拒绝白名单内的真实长标题（「2020年广州市中学生排球锦标赛
     * 甲组女子组」21 字）⇒ 该节永不重同步、前节状态跨组注入——改为尾锚判定后此类标题命中，
     * 长规程行（组别在行头/行中）仍被拒。</p>
     */
    static String matchSectionTitle(String line, Set<String> suffixes) {
        if (line == null || suffixes == null || suffixes.isEmpty()) {
            return null;
        }
        String trimmed = line.strip();
        if (trimmed.isEmpty() || trimmed.length() > SECTION_TITLE_MAX_CHARS) {
            return null;
        }
        String normalized = normalize(trimmed);
        String hit = null;
        for (String suffix : suffixes) {
            if (suffix == null || suffix.isEmpty() || !normalized.contains(suffix)) {
                continue;
            }
            if (hit != null) {
                return null; // 多后缀同现：列举/页眉行，歧义不更新
            }
            hit = suffix;
        }
        if (hit == null) {
            return null;
        }
        // 含括号：仅「（X）」整行包裹且剥除后与命中后缀全等才视为标题（队名行一律排除）
        if (normalized.indexOf('(') >= 0) {
            String bare = normalized.length() >= 2 && normalized.charAt(0) == '('
                    && normalized.charAt(normalized.length() - 1) == ')'
                    ? normalized.substring(1, normalized.length() - 1) : normalized;
            return hit.equals(bare) ? hit : null;
        }
        // 全等（任意长度均无歧义）或尾锚包含（组别在行尾的真实标题形态，含 r1🟡1 数字/冒号闸）
        return hit.equals(normalized) || suffixAnchorsTail(normalized, hit) ? hit : null;
    }

    /**
     * 后缀末端落在行尾 {@value #SECTION_TITLE_TAIL_CHARS} 字窗口内（装饰后缀「组/名单/赛」容忍度）。
     * 审查 r1🟡1 廉价闸：全行含冒号 ⇒ label/value 行（「胜者:甲组男子」「甲组男子:9:00」）拒；
     * 后缀末端之后的尾部窗口含 ASCII 数字 ⇒ 页脚/序号注记（「甲组男子第12页」）拒。
     * 真实标题「…锦标赛甲组女子组」「甲组男子组名单」无冒号/尾部数字 ⇒ 不受影响。
     */
    private static boolean suffixAnchorsTail(String normalized, String suffix) {
        if (normalized.indexOf(':') >= 0) {
            return false;
        }
        int end = normalized.lastIndexOf(suffix) + suffix.length();
        if (end < normalized.length() - SECTION_TITLE_TAIL_CHARS) {
            return false;
        }
        for (int i = end; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (c >= '0' && c <= '9') {
                return false;
            }
        }
        return true;
    }

    /**
     * Ring3d（v7）：单位名行判定——裸行归一化全等，或<b>剥一层尾部装饰后全等</b>命中白名单单位前缀。
     *
     * <p>接受形态：「广州市」（裸行）、「广州市代表队」「广州市队」（装饰态单位抬头）。比组别标题保守：
     * 不做尾锚包含/任意装饰容忍——单位前缀互为子串常见（「广州市」vs「广州市青年」），包含匹配易误命中；
     * 仅<b>固定装饰集</b>（{@link #UNIT_DECORATIONS}）剥一层后全等，「广州市青年队」剥「队」=广州市青年≠广州市 拒。
     * 行长度上限复用 {@value #SECTION_TITLE_MAX_CHARS}。</p>
     *
     * <p>审查 r1🔴1 根因修复：装饰态单位抬头（「佛山市代表队」）若被纯全等闸漏掉，跨市切换时
     * state.unit 不更新 ⇒ 陈旧单位跨组注入错并同名校队。接受装饰态后跨市切换即更新单位；市内组别切换
     * （无新单位行）单位照常携带（gd2020 同市多组别同页形态收益保留）。残余：单位名嵌长行/非常规装饰
     * 仍漏 ⇒ 陈旧携带（accepted residual，靠 gd2020 重跑注入原文日志实证）。</p>
     */
    static String matchUnitLine(String line, Set<String> unitPrefixes) {
        if (line == null || unitPrefixes == null || unitPrefixes.isEmpty()) {
            return null;
        }
        String trimmed = line.strip();
        if (trimmed.isEmpty() || trimmed.length() > SECTION_TITLE_MAX_CHARS) {
            return null;
        }
        String normalized = normalize(trimmed);
        for (String prefix : unitPrefixes) {
            if (prefix == null || prefix.isEmpty()) {
                continue;
            }
            if (prefix.equals(normalized)) {
                return prefix;
            }
            for (String deco : UNIT_DECORATIONS) {
                if (normalized.equals(prefix + deco)) {
                    return prefix;
                }
            }
        }
        return null;
    }

    /**
     * Ring3c/d：PDF 页名册段传播状态（段级入口态，跨页连续；fileIndex 变更重置）。
     * 白名单集随状态对象携带，供 {@link #chunkLines} 逐段命中扫描与注入判定复用。
     */
    private static final class SectionState {
        private final Set<String> groupSuffixes;
        private final Set<String> unitPrefixes;
        private String header;
        private String unit;
        private Integer fileIndex;
        private String fileName;

        private SectionState(Set<String> groupSuffixes, Set<String> unitPrefixes) {
            this.groupSuffixes = groupSuffixes;
            this.unitPrefixes = unitPrefixes;
        }
    }

    /**
     * Ring3c：合并骨架 teams 消歧名 {@code {单位}（{组别}）} 的组别后缀集（normalize 口径：
     * 全角括号已转半角、空白已剔除）。保守闸：纯 ASCII 字母数字（种子号 {@code （1）}/{@code （A）}
     * 形态）或单字符后缀不入集——既无组别语义，又极易在短行内误命中。
     */
    static Set<String> rosterGroupSuffixes(List<String> teamNames) {
        Set<String> out = new LinkedHashSet<>();
        if (teamNames == null) {
            return out;
        }
        for (String name : teamNames) {
            String normalized = normalize(name);
            int from = 0;
            while (true) {
                int open = normalized.indexOf('(', from);
                if (open < 0) {
                    break;
                }
                int close = normalized.indexOf(')', open + 1);
                if (close < 0) {
                    break;
                }
                String suffix = normalized.substring(open + 1, close);
                if (suffix.length() >= 2 && !suffix.matches("[0-9A-Za-z]+")) {
                    out.add(suffix);
                }
                from = close + 1;
            }
        }
        return out;
    }

    /**
     * Ring3d（v7）：合并骨架 teams 消歧名 {@code {单位}（{组别}）} 的单位前缀集（首个左括号前部分，
     * normalize 口径）。保守闸：长度 ≥2 且非纯 ASCII 字母数字（与后缀集同口径）；无括号名不入集。
     * 单位前缀用于 {@link #matchUnitLine} 裸行全等命中，传播续页缺失的单位名。
     */
    static Set<String> rosterUnitPrefixes(List<String> teamNames) {
        Set<String> out = new LinkedHashSet<>();
        if (teamNames == null) {
            return out;
        }
        for (String name : teamNames) {
            String normalized = normalize(name);
            int open = normalized.indexOf('(');
            if (open <= 0) {
                continue; // 无括号或括号在行首（无单位前缀）
            }
            String prefix = normalized.substring(0, open);
            if (prefix.length() >= 2 && !prefix.matches("[0-9A-Za-z]+")) {
                out.add(prefix);
            }
        }
        return out;
    }

    /**
     * 文档内是否存在「会入名册分片」的 Excel 名册行（job8 A 的 PDF 跳过开关）。
     *
     * <p>判定与主循环的 Excel 行入组条件逐字对齐：{@code source=row} 且文本非空白且
     * {@link #isExcelRosterRow}；只有空行 Excel（入不了组）不会误触跳过，保证 PDF 名册行为不缩水。
     * 单文件 PDF/DOCX（无 Excel 行）恒为 false ⇒ 分片序列与旧实现逐字节一致。</p>
     */
    private static boolean hasExcelRosterRow(ParsedDocument doc) {
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (DocumentParseService.SOURCE_ROW.equals(u.getSource())
                    && u.getText() != null && !u.getText().isBlank()
                    && isExcelRosterRow(doc, u)) {
                return true;
            }
        }
        return false;
    }

    /** 名册分组累加器：同一分片组（Excel sheet / DOCX 段落文件组 / PDF 单页 / DOCX 表格区）的行集合与元信息 */
    private static final class RosterGroup {

        private final String label;
        private final String source;
        private final Object ref;
        private final String sheet;
        private final Integer fileIndex;
        private final String fileName;
        private final List<String> lines = new ArrayList<>();
        /** 与 {@link #lines} 一一对应的逐行真实解析 ref（job8 F2：Excel 行号 / DOCX 段落序号 / 页内各行沿用页 ref） */
        private final List<Object> refs = new ArrayList<>();

        private RosterGroup(String label, String source, Object ref, String sheet, Integer fileIndex,
                            String fileName, List<String> initialLines) {
            this.label = label;
            this.source = source;
            this.ref = ref;
            this.sheet = sheet;
            this.fileIndex = fileIndex;
            this.fileName = fileName;
            if (initialLines != null) {
                // PDF 页 / DOCX 表格区：锚定单元就是整页/整表区，单元内每个文本行都沿用该单元 ref
                for (String line : initialLines) {
                    addLine(ref, line);
                }
            }
        }

        /** 追加一行：文本与其真实 ref 必须同步增长，否则切片后的配对会错位 */
        private void addLine(Object ref, String text) {
            lines.add(text);
            refs.add(ref);
        }
    }

    /**
     * 单元所属源文件的 docType：多文件合并取 {@code files[fileIndex]}（parseMulti 逐文件明细），
     * 单文件（fileIndex=null 或无 files 明细）取顶层 docType ⇒ 单文件行为与旧实现一致。
     */
    static ParsedDocument.DocType docTypeOf(ParsedDocument doc, Integer fileIndex) {
        if (fileIndex != null && doc.getFiles() != null
                && fileIndex >= 0 && fileIndex < doc.getFiles().size()) {
            ParsedDocument.DocType type = doc.getFiles().get(fileIndex).getDocType();
            if (type != null) {
                return type;
            }
        }
        return doc.getDocType();
    }

    /** Excel 名册行判定：row 单元带非空 sheet，或所属文件 docType=EXCEL（分片路由与规则映射输入裁剪共用） */
    private static boolean isExcelRosterRow(ParsedDocument doc, ParsedDocument.Unit u) {
        return (u.getSheet() != null && !u.getSheet().isBlank())
                || docTypeOf(doc, u.getFileIndex()) == ParsedDocument.DocType.EXCEL;
    }

    /** Excel 分组键：fileIndex 前缀 + sheet（单文件 fileIndex=null 时纯 sheet） */
    private static String groupKey(Integer fileIndex, String sheet) {
        return (fileIndex == null ? "" : fileIndex + "\u0001") + sheet;
    }

    private void chunkLines(String label, String source, Object ref, String sheet,
                            List<String> lines, List<RosterSeg> out) {
        chunkLines(label, source, ref, sheet, lines, null, null, null, out);
    }

    /** 兼容重载：无节级传播（Ring3c/d 注入关闭，行为与 v5 时代逐字节一致） */
    private void chunkLines(String label, String source, Object ref, String sheet, List<String> lines,
                            List<Object> refs, Integer fileIndex, String fileName, List<RosterSeg> out) {
        chunkLines(label, source, ref, sheet, lines, refs, fileIndex, fileName, null, out);
    }

    /**
     * 组 → 片段切片（≤{@link #ROSTER_SEGMENT_MAX_LINES} 行/段），行文本与真实 ref 同步切片。
     *
     * <p>job8 F2：片段级 ref 取<b>段内首行</b>的真实 ref（旧值为「整组首行」，第 2 段以后全部指到
     * 第一行）；单段组的取值与旧实现一致。每行的真实 ref 随片段带走（{@code lineRefs}），
     * 供 {@link #tagRosterEvidence} 做 quote→真实行 的确定性纠正。</p>
     *
     * <p>F3：<b>{@code source=row} 组（Excel sheet / DOCX 段落）</b>的第 2+ 段前置该组前
     * {@link #ROSTER_CONTEXT_HEADER_LINES} 行作为表头上下文（行文本与真实 ref 成对），不占数据行预算；
     * 第 1 段本就含这些行 ⇒ 不重复携带。② Ring3b（v4）：<b>PDF 页组（{@code source=page}）</b>
     * 第 2+ 段同样携带页首 {@value #ROSTER_CONTEXT_HEADER_LINES} 行上下文——多组别秩序册的组别标题
     * 通常在页首，缺上下文时名册模型无法构造消歧队名 ⇒ 整段静默跳过（job81）。
     * DOCX 表格区（{@code source=sheet}）行为不变。</p>
     *
     * <p>② Ring3c/d（v7）：{@code state} 非 null 时（仅 PDF 页组）按<b>段级入口态</b>注入——每段
     * 上下文首置该段起点处的「当前单位：X」（{@link #SECTION_UNIT_PREFIX}）/「当前组别：Y」
     * （{@link #SECTION_HEADER_PREFIX}，单位行在前）；<b>段内自身命中单位/标题行的字段不注入</b>
     * （行已在该段数据内，注入冗余且可能与段内新标题矛盾），纯续页段才注入。段发射后按行序扫描
     * 命中更新状态供后续段携带（跨页连续）；fileIndex 变更重置。注入行不占数据行预算、ref 取组级
     * 页 ref（page 上下文渲染不显示 ref）。row/sheet 组 {@code state} 恒 null ⇒ 渲染字节不动。</p>
     */
    private void chunkLines(String label, String source, Object ref, String sheet, List<String> lines,
                            List<Object> refs, Integer fileIndex, String fileName, SectionState state,
                            List<RosterSeg> out) {
        boolean paired = refs != null && refs.size() == lines.size();
        boolean rowGroup = DocumentParseService.SOURCE_ROW.equals(source);
        boolean pageGroup = DocumentParseService.SOURCE_PAGE.equals(source);
        boolean propagate = state != null && pageGroup;
        // 文件边界重置（r1🟢2：fileIndex 或 fileName 任一变更即重置——防 fileIndex=null 异常路径静默跨文件传播）
        if (propagate && (!Objects.equals(fileIndex, state.fileIndex)
                || !Objects.equals(fileName, state.fileName))) {
            state.header = null; // 文件边界：上一文件的节组别/单位不得带进新文件
            state.unit = null;
            state.fileIndex = fileIndex;
            state.fileName = fileName;
        }
        for (int from = 0; from < lines.size(); from += ROSTER_SEGMENT_MAX_LINES) {
            int to = Math.min(from + ROSTER_SEGMENT_MAX_LINES, lines.size());
            List<String> part = lines.subList(from, to);
            List<Object> partRefs = paired ? new ArrayList<>(refs.subList(from, to)) : repeatRef(ref, part.size());
            int first = from + 1;
            int last = from + part.size();
            String segLabel = label + " 第" + first + "-" + last + "行";
            Object segRef = partRefs.isEmpty() ? ref : partRefs.get(0);
            List<String> contextLines = null;
            List<Object> contextRefs = null;
            if ((rowGroup || pageGroup) && from > 0) {
                int contextTo = Math.min(ROSTER_CONTEXT_HEADER_LINES, lines.size());
                contextLines = new ArrayList<>(lines.subList(0, contextTo));
                contextRefs = paired
                        ? new ArrayList<>(refs.subList(0, contextTo))
                        : new ArrayList<>(repeatRef(ref, contextTo));
            }
            if (propagate) {
                // 段级入口态注入：段内自身命中的字段不注入（行已在数据内，避免冗余/矛盾）
                boolean segHasUnitHit = false;
                boolean segHasGroupHit = false;
                for (String line : part) {
                    if (!segHasUnitHit && matchUnitLine(line, state.unitPrefixes) != null) {
                        segHasUnitHit = true;
                    }
                    if (!segHasGroupHit && matchSectionTitle(line, state.groupSuffixes) != null) {
                        segHasGroupHit = true;
                    }
                }
                List<String> inject = new ArrayList<>(2);
                if (!segHasUnitHit && state.unit != null) {
                    inject.add(SECTION_UNIT_PREFIX + state.unit);
                }
                if (!segHasGroupHit && state.header != null) {
                    inject.add(SECTION_HEADER_PREFIX + state.header);
                }
                for (int i = inject.size() - 1; i >= 0; i--) {
                    if (contextLines == null) {
                        contextLines = new ArrayList<>();
                        contextRefs = new ArrayList<>();
                    }
                    contextLines.add(0, inject.get(i));
                    contextRefs.add(0, ref);
                }
            }
            out.add(new RosterSeg(segLabel, source, segRef, sheet, new ArrayList<>(part), fileIndex, fileName,
                    partRefs, contextLines, contextRefs));
            if (propagate) {
                // 段发射后按行序更新状态：段内标题/单位行供后续段（含跨页）携带
                for (String line : part) {
                    String unitHit = matchUnitLine(line, state.unitPrefixes);
                    if (unitHit != null) {
                        state.unit = unitHit;
                    }
                    String titleHit = matchSectionTitle(line, state.groupSuffixes);
                    if (titleHit != null) {
                        state.header = titleHit;
                    }
                }
            }
        }
    }

    /** 逐行 ref 回落：全部取片段级 ref（= F2 前的组级粒度） */
    private static List<Object> repeatRef(Object ref, int size) {
        List<Object> refs = new ArrayList<>(Math.max(0, size));
        for (int i = 0; i < size; i++) {
            refs.add(ref);
        }
        return refs;
    }

    private static List<String> nonBlankLines(String text) {
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\r?\n")) {
            if (!line.isBlank()) {
                lines.add(line.trim());
            }
        }
        return lines;
    }

    /**
     * 勘探摘要（v2 单片语义，<b>字节级不变</b>）：各 sheet/表头区全量 + 每 sheet 前 3 行 +
     * PDF 各页全部非空行，带位置标注；超 8000 字符按单元块截断。
     *
     * <p>长文档不再依赖本方法的截断产物：{@link #reconChunks} 用未截断的 {@link #docSummaryBlocks}
     * 切分全文。小文档（≤8000）两路径产物逐字节一致。</p>
     */
    String docSummary(ParsedDocument doc) {
        StringBuilder sb = new StringBuilder();
        for (String block : docSummaryBlocks(doc)) {
            sb.append(block);
            if (sb.length() > RECON_SUMMARY_MAX_CHARS) {
                sb.append("…（摘要截断）");
                break;
            }
        }
        return sb.toString();
    }

    /**
     * 勘探摘要的完整逐单元文本块（未截断，每块以 {@code \n} 结尾、可含多行）。
     *
     * <p>顺序与 {@link #docSummary} 旧实现逐字一致：① 全部 {@code sheet} 单元 →
     * ② 按 unit 顺序的每 sheet 前 3 行 / PDF 各页全行（含多文件分节标题）。</p>
     */
    List<String> docSummaryBlocks(ParsedDocument doc) {
        List<String> blocks = new ArrayList<>();
        // ① sheet 头区全量（与旧 appendUnits 完全同构）
        Integer lastFile = null;
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (DocumentParseService.SOURCE_SHEET.equals(u.getSource())
                    && u.getText() != null && !u.getText().isBlank()) {
                StringBuilder b = new StringBuilder();
                appendFileHeader(b, u, lastFile);
                lastFile = u.getFileIndex();
                appendUnit(b, u);
                blocks.add(b.toString());
            }
        }
        // ② 每 sheet 前 3 行 + PDF 各页全部非空行
        Map<String, Integer> rowCount = new HashMap<>();
        lastFile = null;
        for (ParsedDocument.Unit u : doc.getUnits()) {
            StringBuilder b = new StringBuilder();
            appendFileHeader(b, u, lastFile);
            lastFile = u.getFileIndex();
            if (DocumentParseService.SOURCE_ROW.equals(u.getSource()) && u.getText() != null && !u.getText().isBlank()) {
                String sheet = (u.getFileIndex() == null ? "" : u.getFileIndex() + "\u0001")
                        + (u.getSheet() == null ? "" : u.getSheet());
                int seen = rowCount.merge(sheet, 1, Integer::sum);
                if (seen <= 3) {
                    appendUnit(b, u);
                }
            } else if (DocumentParseService.SOURCE_PAGE.equals(u.getSource()) && u.getText() != null) {
                for (String line : nonBlankLines(u.getText())) {
                    b.append(locPrefix("page", u.getRef(), null, u.getFileIndex()))
                      .append(' ').append(line).append('\n');
                }
            }
            if (b.length() > 0) {
                blocks.add(b.toString());
            }
        }
        return blocks;
    }

    private static String joinBlocks(List<String> blocks) {
        StringBuilder sb = new StringBuilder();
        for (String b : blocks) {
            sb.append(b);
        }
        return sb.toString();
    }

    /** 勘探分片：一片文本 + 本片前若干行与上一片重叠的计数 + 逐行文本（去重定位用） */
    record ReconChunk(String text, int overlapLines, List<String> lines) {
    }

    /** 勘探调用结果与所属分片的配对（分片合并时需要重叠窗口信息） */
    record ReconPart(ReconChunk chunk, SegmentJson.ReconResponse response) {
    }

    /**
     * 摘要全文 → 勘探分片（确定性，模型无关）。
     *
     * <ul>
     *   <li>≤ {@link #RECON_SUMMARY_MAX_CHARS} ⇒ 单片、原文返回（与 v2 docSummary 逐字节一致）；</li>
     *   <li>超预算 ⇒ 按行贪心切分，每片 ≤8000 字符；相邻片共享上一片尾部约
     *       {@link #RECON_CHUNK_OVERLAP_CHARS} 字符的完整行（防组别标题被切断）；</li>
     *   <li>单行超预算的极端情况按字符硬切（保证每片 ≤8000）。</li>
     * </ul>
     */
    static List<ReconChunk> chunkSummary(String fullSummary) {
        if (fullSummary.length() <= RECON_SUMMARY_MAX_CHARS) {
            return List.of(new ReconChunk(fullSummary, 0, splitSummaryLines(fullSummary)));
        }
        List<String> lines = splitSummaryLines(fullSummary);
        int n = lines.size();
        List<ReconChunk> chunks = new ArrayList<>();
        int start = 0;
        int prevEnd = -1;
        while (start < n) {
            int overlap = prevEnd > start ? prevEnd - start : 0;
            int end = start + overlap;
            int len = 0;
            for (int k = start; k < end; k++) {
                len += lineLength(lines.get(k));
            }
            while (end < n && len + lineLength(lines.get(end)) <= RECON_SUMMARY_MAX_CHARS) {
                len += lineLength(lines.get(end));
                end++;
            }
            if (end == start) {
                // 单行超过整片预算：按字符硬切，保证每片不超过上限
                String line = lines.get(start);
                for (int off = 0; off < line.length(); off += RECON_SUMMARY_MAX_CHARS) {
                    String piece = line.substring(off, Math.min(line.length(), off + RECON_SUMMARY_MAX_CHARS));
                    chunks.add(new ReconChunk(piece, 0, List.of(piece)));
                }
                start++;
                prevEnd = start;
                continue;
            }
            List<String> part = new ArrayList<>(lines.subList(start, end));
            chunks.add(new ReconChunk(joinLines(part), overlap, part));
            if (end >= n) {
                break;
            }
            // 回退出上一片尾部 ≤500 字符的完整行作为本片开头（至少 1 行，避免边界切断）
            int nextStart = end;
            int overlapLen = 0;
            while (nextStart > start && overlapLen + lineLength(lines.get(nextStart - 1)) <= RECON_CHUNK_OVERLAP_CHARS) {
                overlapLen += lineLength(lines.get(nextStart - 1));
                nextStart--;
            }
            if (nextStart >= end) {
                nextStart = end - 1;
            }
            if (nextStart <= start) {
                nextStart = end; // 本片全部可容纳于重叠窗口：不重复整片，顺序前进
            }
            prevEnd = end;
            start = nextStart;
        }
        return chunks;
    }

    private static List<String> splitSummaryLines(String text) {
        List<String> out = new ArrayList<>();
        int from = 0;
        while (from < text.length()) {
            int nl = text.indexOf('\n', from);
            if (nl < 0) {
                out.add(text.substring(from));
                break;
            }
            out.add(text.substring(from, nl));
            from = nl + 1;
        }
        return out;
    }

    private static int lineLength(String line) {
        return line.length() + 1;
    }

    private static String joinLines(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    /**
     * 分片勘探结果合并（确定性，按分片/文档顺序）：
     *
     * <ol>
     *   <li>元信息（sportType / participantType / tournament.name / location / drawMode / groups）
     *       取各片<b>首个非 null</b>；</li>
     *   <li>divisions / teams 按分片顺序拼接；去重键 = <b>消歧后全名</b>（normalize，含组别括号）；
     *       重叠窗口内的同名静默去重，非重叠区同名也全局合并但记 warning（防误并，不做模糊归一）；</li>
     *   <li>重叠区命中同名时<b>字段级补齐</b>（Batch B W1）：合并后片非 null 字段而非整条丢弃，
     *       同名字段值冲突则保留先出现值并记 failure。</li>
     * </ol>
     */
    static SegmentJson.ReconResponse mergeRecon(List<ReconPart> parts, List<String> failures) {
        return mergeRecon(parts, failures, new HashSet<>());
    }

    /**
     * 审查 W3：{@code dedupSuppressed} 收集「非重叠区同名全局合并」实体的归一名——
     * 这类合并可能是两支真实队伍（分片缺组别标题致消歧名碰撞），名册阶段对其禁用去重，
     * 防止 (姓名+号码/种子) 判重把两个真实参赛方静默删成一个（宁留重复勿删真人）。
     */
    static SegmentJson.ReconResponse mergeRecon(List<ReconPart> parts, List<String> failures,
                                                Set<String> dedupSuppressed) {
        SegmentJson.ReconResponse merged = new SegmentJson.ReconResponse();
        List<Draft.DivisionDraft> divisions = new ArrayList<>();
        List<Draft.TeamDraft> teams = new ArrayList<>();
        Map<String, Integer> divisionIndex = new LinkedHashMap<>();
        Map<String, Integer> teamIndex = new LinkedHashMap<>();
        int groupsGiven = 0;
        boolean groupsAligned = false;
        for (ReconPart part : parts) {
            SegmentJson.ReconResponse r = part.response();
            if (r == null) {
                continue;
            }
            // 审查 B1：本片 teams 是否构成全局 teams 前缀（本片之前无队伍）⇒ 片内 groups 下标才可全局对齐
            boolean prefixAligned = teams.isEmpty();
            // 审查 W6：recon 契约=骨架（组别 name/playerCount/drawMode/groups；队伍 name/seed）。
            // 名册/规则/用户操作字段非 recon 产物，模型越权输出时统一裁剪，防混入骨架或被合并静默丢弃。
            if (r.divisions != null) {
                for (Draft.DivisionDraft d : r.divisions) {
                    if (d != null) {
                        d.setPlayers(null);
                        d.setRuleMapping(null);
                        d.setExcluded(null);
                    }
                }
            }
            if (r.teams != null) {
                for (Draft.TeamDraft t : r.teams) {
                    if (t != null) {
                        t.setMembers(null);
                    }
                }
            }
            if (merged.sportType == null && r.sportType != null && r.sportType.getValue() != null) {
                merged.sportType = r.sportType;
            }
            if (merged.participantType == null && r.participantType != null && r.participantType.getValue() != null) {
                merged.participantType = r.participantType;
            }
            if (merged.tournament == null) {
                merged.tournament = new Draft.TournamentBlock();
            }
            if (merged.tournament.getName() == null && r.tournament != null
                    && r.tournament.getName() != null && r.tournament.getName().getValue() != null) {
                merged.tournament.setName(r.tournament.getName());
            }
            if (merged.tournament.getLocation() == null && r.tournament != null
                    && r.tournament.getLocation() != null && r.tournament.getLocation().getValue() != null) {
                merged.tournament.setLocation(r.tournament.getLocation());
            }
            if (r.divisions != null) {
                for (Draft.DivisionDraft d : r.divisions) {
                    mergeDivision(part, d, divisions, divisionIndex, failures, dedupSuppressed);
                }
            }
            if (r.teams != null) {
                for (Draft.TeamDraft t : r.teams) {
                    mergeTeam(part, t, teams, teamIndex, failures, dedupSuppressed);
                }
            }
            if (merged.drawMode == null && r.drawMode != null && r.drawMode.getValue() != null) {
                merged.drawMode = r.drawMode;
            }
            // 审查 W1：空 groups（value=[]）不算「给出」，防多片空值触发误清空+噪声 failure
            if (r.groups != null && r.groups.getValue() != null && !r.groups.getValue().isEmpty()) {
                groupsGiven++;
                if (merged.groups == null) {
                    merged.groups = r.groups;
                    groupsAligned = prefixAligned && !teams.isEmpty();
                }
            }
        }
        if (merged.tournament != null && merged.tournament.getName() == null
                && merged.tournament.getLocation() == null) {
            merged.tournament = null;
        }
        merged.divisions = divisions.isEmpty() ? null : divisions;
        merged.teams = teams.isEmpty() ? null : teams;
        // Batch B W10（审查 B1 补全）：多片各自给 groups，或仅非前缀片给 groups 时，
        // 片内下标无法全局对齐（下标只在该片 teams 内成立）⇒ 不能取任一片值（会静默错排），清空并要求人工重排。
        if (groupsGiven > 1 || (groupsGiven == 1 && !groupsAligned)) {
            merged.groups = null;
            failures.add("勘探分片分组明细片内下标无法全局对齐（多片各自给出或仅非首片给出），已清空 groups，请人工重排分组");
        }
        logMetadataConflicts(parts, divisions.size(), teams.size(), failures);
        return merged;
    }

    /**
     * 分片间元信息冲突留痕：既记日志，也把「必须告知用户」的形态冲突持久化入 failures。
     *
     * <p>根因①最小诚实步（Spec 实施方案 line238）：participantType 多值 ⇒ 落
     * {@code extractionFailures} 且 participantType 置信降 low（由 {@link #reconDowngrades} 接续），
     * 把静默错变可见错；其余元信息仍只 WARN（首个非 null 胜出是既定口径）。</p>
     */
    private static void logMetadataConflicts(List<ReconPart> parts, int divisionCount, int teamCount,
                                             List<String> failures) {
        Set<String> sportTypes = new HashSet<>();
        // TreeSet：participantTypes 会拼进持久化 failure 文案，HashSet 迭代序不确定 ⇒ 落盘字符串抖动（审查 W7）
        Set<String> participantTypes = new TreeSet<>();
        Set<String> names = new HashSet<>();
        Set<String> locations = new HashSet<>();
        Set<String> drawModes = new HashSet<>();
        int groupsGiven = 0;
        for (ReconPart part : parts) {
            SegmentJson.ReconResponse r = part.response();
            if (r == null) {
                continue;
            }
            addIfPresent(sportTypes, wrappedValue(r.sportType));
            addIfPresent(participantTypes, wrappedValue(r.participantType));
            if (r.tournament != null) {
                addIfPresent(names, wrappedValue(r.tournament.getName()));
                addIfPresent(locations, wrappedValue(r.tournament.getLocation()));
            }
            addIfPresent(drawModes, wrappedValue(r.drawMode));
            if (r.groups != null && wrappedValue(r.groups) != null && !wrappedValue(r.groups).isEmpty()) {
                groupsGiven++;
            }
        }
        if (sportTypes.size() > 1) {
            log.warn("勘探分片对 sportType 给出不同值 {}，已按首个非 null 生效，请人工确认", sportTypes);
        }
        if (participantTypes.size() > 1) {
            log.warn("勘探分片对 participantType 给出不同值 {}，已按首个非 null 生效，participantType 置信降 low，请人工确认",
                    participantTypes);
            if (failures != null) {
                failures.add(PARTICIPANT_TYPE_CONFLICT_PREFIX + " " + participantTypes
                        + "，已按首个非 null 生效，participantType 置信降 low，请人工确认参赛类型");
            }
        }
        if (names.size() > 1) {
            log.warn("勘探分片对赛事名称给出不同值 {}，已按首个非 null 生效", names);
        }
        if (locations.size() > 1) {
            log.warn("勘探分片对比赛地点给出不同值 {}，已按首个非 null 生效", locations);
        }
        if (drawModes.size() > 1) {
            log.warn("勘探分片对 drawMode 给出不同值 {}，已按首个非 null 生效，请人工确认分组口径", drawModes);
        }
        if (groupsGiven > 1 && teamCount > 0) {
            log.warn("多个勘探分片各自给出 groups（下标仅在本片 teams 内成立），已清空并要求人工重排；"
                    + "全局队伍数={}，请核对分组是否需人工调整", teamCount);
        }
    }

    /** 根因①：形态冲突 failure 的稳定前缀（extract 据此把 participantType 置信降 low） */
    static final String PARTICIPANT_TYPE_CONFLICT_PREFIX = "勘探分片对 participantType 给出不同值";

    /** 由 recon failures 推导需降级的路径集合（当前只有形态冲突 ⇒ participantType 降 low） */
    static Set<String> reconDowngrades(List<String> failures) {
        Set<String> out = new HashSet<>();
        if (failures != null) {
            for (String f : failures) {
                if (f != null && f.startsWith(PARTICIPANT_TYPE_CONFLICT_PREFIX)) {
                    out.add("participantType");
                    break;
                }
            }
        }
        return out;
    }

    private static void addIfPresent(Set<String> sink, Object value) {
        if (value != null) {
            sink.add(String.valueOf(value));
        }
    }

    /** 审查 W6/N3：裁剪 recon 产物中的非骨架字段（名册/规则/用户操作字段非 recon 契约，防越权输出混入 draft） */
    private static void stripNonSkeletonFields(SegmentJson.ReconResponse recon) {
        if (recon == null) {
            return;
        }
        if (recon.divisions != null) {
            for (Draft.DivisionDraft d : recon.divisions) {
                if (d != null) {
                    d.setPlayers(null);
                    d.setRuleMapping(null);
                    d.setExcluded(null);
                }
            }
        }
        if (recon.teams != null) {
            for (Draft.TeamDraft t : recon.teams) {
                if (t != null) {
                    t.setMembers(null);
                }
            }
        }
    }

    private static void mergeDivision(ReconPart part, Draft.DivisionDraft d,
                                      List<Draft.DivisionDraft> out, Map<String, Integer> index,
                                      List<String> failures, Set<String> dedupSuppressed) {
        if (d == null) {
            return;
        }
        String name = wrappedValue(d.getName());
        String normalized = normalize(name == null ? "" : name);
        if (!normalized.isEmpty()) {
            Integer existing = index.get(normalized);
            if (existing != null) {
                Draft.DivisionDraft prev = out.get(existing);
                mergeDivisionFields(prev, d, name, failures);
                if (!inOverlapWindow(part, evidenceQuote(d.getName(), name))) {
                    failures.add("勘探分片同名组别「" + name + "」出现在非重叠区，已按消歧全名合并，请核对");
                    dedupSuppressed.add(normalized);
                }
                return;
            }
            index.put(normalized, out.size());
        }
        out.add(d);
    }

    private static void mergeTeam(ReconPart part, Draft.TeamDraft t,
                                  List<Draft.TeamDraft> out, Map<String, Integer> index,
                                  List<String> failures, Set<String> dedupSuppressed) {
        if (t == null) {
            return;
        }
        String name = wrappedValue(t.getName());
        String normalized = normalize(name == null ? "" : name);
        if (!normalized.isEmpty()) {
            Integer existing = index.get(normalized);
            if (existing != null) {
                Draft.TeamDraft prev = out.get(existing);
                mergeTeamFields(prev, t, name, failures);
                if (!inOverlapWindow(part, evidenceQuote(t.getName(), name))) {
                    failures.add("勘探分片同名队伍「" + name + "」出现在非重叠区，已按消歧全名合并，请核对");
                    dedupSuppressed.add(normalized);
                }
                return;
            }
            index.put(normalized, out.size());
        }
        out.add(t);
    }

    /** Batch B W1：重叠区命中同名的组别，合并后片非 null 字段（不整条丢弃） */
    private static void mergeDivisionFields(Draft.DivisionDraft prev, Draft.DivisionDraft later,
                                            String name, List<String> failures) {
        mergeWrappedField("组别", name, "name", prev.getName(), later.getName(), prev::setName, failures);
        mergeWrappedField("组别", name, "playerCount", prev.getPlayerCount(), later.getPlayerCount(), prev::setPlayerCount, failures);
        mergeWrappedField("组别", name, "drawMode", prev.getDrawMode(), later.getDrawMode(), prev::setDrawMode, failures);
        mergeWrappedField("组别", name, "groups", prev.getGroups(), later.getGroups(), prev::setGroups, failures);
    }

    /** Batch B W1：重叠区命中同名的队伍，合并后片非 null 字段（不整条丢弃） */
    private static void mergeTeamFields(Draft.TeamDraft prev, Draft.TeamDraft later,
                                        String name, List<String> failures) {
        mergeWrappedField("队伍", name, "name", prev.getName(), later.getName(), prev::setName, failures);
        mergeWrappedField("队伍", name, "seed", prev.getSeed(), later.getSeed(), prev::setSeed, failures);
    }

    /**
     * 字段级补齐：后片非 null 且先片为 null（含整个 Wrapped 缺失）⇒ 补入（含 evidence）；
     * 两侧均非 null 且不等 ⇒ 保留先出现值并记 failure（同名字段冲突需人工核对）。
     */
    private static <T> void mergeWrappedField(String kind, String entityName, String field,
                                              Draft.Wrapped<T> prev, Draft.Wrapped<T> later,
                                              Consumer<Draft.Wrapped<T>> setter,
                                              List<String> failures) {
        if (later == null || later.getValue() == null) {
            return;
        }
        if (prev == null) {
            setter.accept(later);
            return;
        }
        if (prev.getValue() == null) {
            prev.setValue(later.getValue());
            if (prev.getEvidence() == null || prev.getEvidence().isEmpty()) {
                prev.setEvidence(later.getEvidence());
            }
            return;
        }
        // 审查 W2：去重键已经 normalize 相等 ⇒ name 的 raw 差异（空白/全半角）不构成冲突，跳过防假阳性
        if (!"name".equals(field) && !sameValue(prev.getValue(), later.getValue())) {
            failures.add("重叠区同名" + kind + "「" + entityName + "」字段 " + field
                    + " 不一致（保留先出现的值），请核对");
        }
    }

    /** 实体锚点是否落在本片与上一片重叠的开头行窗口内（用于判定「重叠重复」而非真实同名） */
    private static boolean inOverlapWindow(ReconPart part, String probe) {
        int overlap = part.chunk().overlapLines();
        if (overlap <= 0) {
            return false;
        }
        String p = normalize(probe == null ? "" : probe);
        if (p.isEmpty()) {
            return false;
        }
        List<String> lines = part.chunk().lines();
        int limit = Math.min(overlap, lines.size());
        for (int i = 0; i < limit; i++) {
            if (normalize(lines.get(i)).contains(p)) {
                return true;
            }
        }
        return false;
    }

    private static String evidenceQuote(Draft.Wrapped<String> w, String fallback) {
        if (w == null || w.getEvidence() == null || w.getEvidence().isEmpty()) {
            return fallback;
        }
        Draft.Evidence first = w.getEvidence().get(0);
        String quote = first == null ? null : first.getQuote();
        return quote == null || quote.isBlank() ? fallback : quote;
    }

    /** 骨架各组 playerCount 的观测串（仅日志；组名不是个人信息） */
    private static String divisionPlayerCounts(List<Draft.DivisionDraft> divisions) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < divisions.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            Draft.DivisionDraft d = divisions.get(i);
            sb.append(i).append(':').append(displayName(d.getName())).append('=');
            Integer pc = wrappedValue(d.getPlayerCount());
            sb.append(pc == null ? "null" : pc);
        }
        return sb.append(']').toString();
    }

    /** 规则映射输入：全文档文本（带位置标注 + 多文件分节），超长截断 */
    String fullDocText(ParsedDocument doc) {
        StringBuilder sb = new StringBuilder();
        Integer lastFile = null;
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (u.getText() == null || u.getText().isBlank()) {
                continue;
            }
            appendFileHeader(sb, u, lastFile);
            lastFile = u.getFileIndex();
            appendUnit(sb, u);
            if (sb.length() > FULL_TEXT_MAX_CHARS) {
                sb.append("…（文档截断）");
                break;
            }
        }
        return sb.toString();
    }

    /**
     * 规则映射输入（job6 B1）：与 {@link #fullDocText} 同构，但<b>剔除 Excel 名册行</b>
     * （{@code source=row} 且带 sheet / 所属文件 docType=EXCEL）——88 行球员名单与赛制规则无关，
     * 却占了规则映射 prompt 的 27.7% 字符（实测 3304/11932），拉高非流式长生成的超时风险。
     *
     * <p>保留：PDF page 文本、<b>Excel sheet 头区单元</b>（规则常写在 sheet 头部）、DOCX 段落
     * （row 且无 sheet）。只影响规则映射任务，<b>不改勘探 docSummary / 名册 rosterSegments 的输入</b>；
     * 单文件 PDF/DOCX 的输出与 {@link #fullDocText} 逐字节一致。</p>
     */
    String ruleMappingText(ParsedDocument doc) {
        StringBuilder sb = new StringBuilder();
        Integer lastFile = null;
        int skipped = 0;
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (u.getText() == null || u.getText().isBlank()) {
                continue;
            }
            if (DocumentParseService.SOURCE_ROW.equals(u.getSource()) && isExcelRosterRow(doc, u)) {
                skipped++;
                continue;
            }
            appendFileHeader(sb, u, lastFile);
            lastFile = u.getFileIndex();
            appendUnit(sb, u);
            if (sb.length() > FULL_TEXT_MAX_CHARS) {
                sb.append("…（文档截断）");
                break;
            }
        }
        log.debug("规则映射输入裁剪：跳过 Excel 名册行 {} 条，输出 {} 字符", skipped, sb.length());
        return sb.toString();
    }

    private void appendUnits(StringBuilder sb, ParsedDocument doc, java.util.function.Predicate<ParsedDocument.Unit> filter) {
        Integer lastFile = null;
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (filter.test(u) && u.getText() != null && !u.getText().isBlank()) {
                appendFileHeader(sb, u, lastFile);
                lastFile = u.getFileIndex();
                appendUnit(sb, u);
            }
        }
    }

    /** 多文件分节标注：[文件0: 规程.pdf]（单文件 fileIndex=null 时不输出，行为不变） */
    private static void appendFileHeader(StringBuilder sb, ParsedDocument.Unit u, Integer lastFile) {
        if (u.getFileIndex() != null && !u.getFileIndex().equals(lastFile)) {
            sb.append("[文件").append(u.getFileIndex()).append(": ")
              .append(u.getFileName()).append("]\n");
        }
    }

    private static void appendUnit(StringBuilder sb, ParsedDocument.Unit u) {
        if (DocumentParseService.SOURCE_PAGE.equals(u.getSource())) {
            for (String line : nonBlankLines(u.getText())) {
                sb.append(locPrefix("page", u.getRef(), null, u.getFileIndex())).append(' ').append(line).append('\n');
            }
        } else {
            sb.append(locPrefix(u.getSource(), u.getRef(), u.getSheet(), u.getFileIndex())).append(' ')
              .append(u.getText().trim()).append('\n');
        }
    }

    // ---------- b. 规则映射 ----------

    private Draft.RuleMappingDraft buildRuleMapping(String scope, boolean relay, String ruleText, String relayText,
                                                    boolean crossEnabled, List<String> failures,
                                                    List<Draft.Disagreement> disagreements,
                                                    Set<String> downgrades, String rmPath) {
        if (relay) {
            log.info("规则映射短路（relay 确定性 UNMAPPABLE，不调模型）：scope={} 证据源文本 {} 字符",
                    scope, relayText == null ? 0 : relayText.length());
            return relayUnmappable(relayText); // §6.2.1：relay 一律 UNMAPPABLE，确定性判定仍用全量文本定位关键词
        }
        List<ChatMessage> msgs = prompts.ruleMappingMessages(ruleText, scope);
        long startNanos = System.nanoTime();
        log.info("规则映射开始：scope={} 裁剪后输入 {} 字符（全量文本对照未记）任务级覆盖={} 交叉={}",
                scope, ruleText == null ? 0 : ruleText.length(), ruleMappingOptions, crossEnabled);
        Draft.RuleMappingDraft rm = callLlmJson(primaryName, msgs,
                raw -> SegmentJson.parse(raw, Draft.RuleMappingDraft.class, SegmentJson::validateRuleMapping),
                "规则映射（" + scope + "）", failures, ruleMappingOptions);
        if (rm == null) {
            log.warn("规则映射失败→转人工补录：scope={} 耗时 {}ms（详见上一行 LLM 调用失败/解析失败日志）",
                    scope, (System.nanoTime() - startNanos) / 1_000_000);
            failures.add("规则映射失败转人工补录：" + scope);
            return null;
        }
        log.info("规则映射完成：scope={} status={} 耗时 {}ms",
                scope, rm.getStatus(), (System.nanoTime() - startNanos) / 1_000_000);
        sanitizeRuleMapping(rm);
        if (crossEnabled) {
            Draft.RuleMappingDraft dsRm = callLlmJson(crosscheckName, msgs,
                    raw -> SegmentJson.parse(raw, Draft.RuleMappingDraft.class, SegmentJson::validateRuleMapping),
                    "交叉校验规则映射（" + scope + "）", failures, ruleMappingOptions);
            crossCheckRuleMapping(rmPath, rm, dsRm, disagreements, downgrades);
        }
        return rm;
    }

    /** relay 确定性 UNMAPPABLE：定位首个含关键词的解析单元作 evidence 与原因原文 */
    private Draft.RuleMappingDraft relayUnmappable(String fullText) {
        String hitLine = null;
        String keyword = null;
        for (String line : fullText.split("\n")) {
            for (String k : RELAY_KEYWORDS) {
                if (line.contains(k)) {
                    hitLine = line.trim();
                    keyword = k;
                    break;
                }
            }
            if (hitLine != null) {
                break;
            }
        }
        String rawText = hitLine == null ? "" : hitLine;
        if (rawText.startsWith("[source=")) {
            int close = rawText.indexOf(']');
            if (close >= 0) {
                rawText = rawText.substring(close + 1).trim();
            }
        }
        if (rawText.length() > 100) {
            rawText = rawText.substring(0, 100);
        }

        Draft.RuleMappingDraft rm = new Draft.RuleMappingDraft();
        rm.setStatus("UNMAPPABLE");
        Draft.UnmappableReason reason = new Draft.UnmappableReason();
        reason.setRawText(rawText);
        reason.setField("teamMatchTemplate");
        reason.setNearestSuggestion("接力/追分赛制（关键词「" + keyword + "」）引擎不支持，请改用人工建赛");
        rm.setUnmappableReasons(new ArrayList<>(List.of(reason)));
        return rm;
    }

    /** status 域收敛：≠OK 必须有 unmappableReasons（缺则补通用原因）；抹掉模型自报的 confidence */
    private void sanitizeRuleMapping(Draft.RuleMappingDraft rm) {
        if (!"OK".equals(rm.getStatus())
                && (rm.getUnmappableReasons() == null || rm.getUnmappableReasons().isEmpty())) {
            Draft.UnmappableReason reason = new Draft.UnmappableReason();
            reason.setRawText("");
            reason.setField("赛制");
            reason.setNearestSuggestion("规则映射需人工确认后重试或人工建赛");
            rm.setUnmappableReasons(new ArrayList<>(List.of(reason)));
        }
        if (rm.getUnmappableReasons() != null) {
            rm.setUnmappableReasons(new ArrayList<>(rm.getUnmappableReasons()));
        }
        rm.setTournamentType(stripConfidence(rm.getTournamentType()));
        rm.setKnockoutSlots(stripConfidence(rm.getKnockoutSlots()));
        rm.setKnockoutRounds(stripConfidence(rm.getKnockoutRounds()));
        rm.setQualifiersPerGroup(stripConfidence(rm.getQualifiersPerGroup()));
        rm.setRoundRobinRounds(stripConfidence(rm.getRoundRobinRounds()));
        rm.setRankingPriorities(stripConfidence(rm.getRankingPriorities()));
        rm.setThirdPlaceEnabled(stripConfidence(rm.getThirdPlaceEnabled()));
        rm.setDrawMode(stripConfidence(rm.getDrawMode()));
        rm.setGroups(stripConfidence(rm.getGroups()));
        if (rm.getRoundRules() != null) {
            rm.setRoundRules(new ArrayList<>(rm.getRoundRules().stream().filter(java.util.Objects::nonNull).toList()));
        }
    }

    /** §6.2.3：drawMode="manual"（手写签表）不在 P1 Schema ⇒ 置空 + 所属映射 UNMAPPABLE */
    private void applyManualDrawModePolicy(Draft draft, boolean formA, List<String> failures) {
        List<Draft.Wrapped<String>> modes = new ArrayList<>();
        List<Draft.RuleMappingDraft> owners = new ArrayList<>();
        if (formA && draft.getDivisions() != null) {
            for (Draft.DivisionDraft d : draft.getDivisions()) {
                modes.add(d.getDrawMode());
                owners.add(d.getRuleMapping());
            }
        } else if (!formA) {
            modes.add(draft.getDrawMode());
            owners.add(draft.getRuleMapping());
        }
        for (int i = 0; i < modes.size(); i++) {
            Draft.Wrapped<String> mode = modes.get(i);
            if (mode == null || mode.getValue() == null || !"manual".equals(mode.getValue().trim())) {
                continue;
            }
            Draft.RuleMappingDraft rm = i < owners.size() ? owners.get(i) : null;
            if (rm != null && "OK".equals(rm.getStatus())) {
                rm.setStatus("UNMAPPABLE");
                Draft.UnmappableReason reason = new Draft.UnmappableReason();
                reason.setRawText(firstQuote(mode.getEvidence(), "drawMode=manual"));
                reason.setField("drawMode");
                reason.setNearestSuggestion("预排签表（手写签表）不在一键建赛范围，请改用既有手写签表功能");
                if (rm.getUnmappableReasons() == null) {
                    rm.setUnmappableReasons(new ArrayList<>());
                }
                rm.getUnmappableReasons().add(reason);
            }
            mode.setValue(null);
            mode.setConfidence(null);
            mode.setEvidence(null);
            failures.add("检测到手写签表（drawMode=manual），已置空并要求人工处理");
        }
    }

    /**
     * 单个勘探分片的调用产物：{@code part=null} 表示该片坏 JSON / 传输失败已转人工（其余片照常合并），
     * {@code failures} 为该片的<b>局部</b>失败缓冲（并行阶段不触碰共享容器，归并阶段按片序落全局）。
     */
    record ReconCall(int index, ReconPart part, List<String> failures) {
    }

    /**
     * 勘探分片调用（并行化：批量吞吐量的关键瓶颈）：各片只看自己那段摘要，输入输出互不依赖，
     * 唯一共享状态是配额计数器（{@code AtomicInteger llmCalls} 的 CAS 占位）与 {@code volatile quotaAborted}，
     * 故复用名册/规则映射的执行器与同一 {@code llm.roster-parallelism} 旋钮。
     *
     * <ul>
     *   <li>{@code 并行度 <=1} 或 {@code 片数 == 1} ⇒ <b>不建线程池</b>、串行直调，failures 直接落全局容器：
     *       调用发起顺序、失败追加顺序、日志形状、调用总数与并行化改造之前逐字一致
     *       （既有桩测的队列型 stub 依赖该顺序）；</li>
     *   <li>{@code >1} ⇒ 定长池 {@code min(并行度, 片数)}（守护线程，与名册/规则映射同一线程工厂），
     *       <b>按下标提交、按下标取回</b>，每片写自己的局部 failures；归并阶段按片序落全局 failures、
     *       按片序产出 {@code List<ReconPart>} ⇒ {@link #mergeRecon} 的入参顺序不变，
     *       保序合并 / 元信息首个非 null / 仅重叠区去重三种语义全部保留 ⇒ <b>并行 == 串行</b>
     *       （与 {@link #callRuleMappings} 同一确定性口径）；</li>
     *   <li>坏片降级：某片两次坏 JSON 或传输层失败 ⇒ 该片 {@code part=null} 并记「第 x/y 片」failure，
     *       其余片骨架照常合并，不整单转人工；</li>
     *   <li>配额熔断：任一任务超上限 ⇒ 取消其余任务并上抛 {@link ExtractionAbortException}（LLM_QUOTA），
     *       异常优先级「配额熔断 &gt; 其他」，与名册/规则映射一致；</li>
     *   <li>每片仍携带勘探任务级 {@link LlmCallOptions}（360s / 重试 2），全局总并发由
     *       {@code LlmChatClient} 的 Semaphore 夹住，本类不另建闸。</li>
     * </ul>
     *
     * <p>并行区内只读 {@code prompts}（无状态）/{@code primaryName}/{@code reconOptions}，
     * 不触碰 {@code draft}、骨架、{@code disagreements}、{@code downgrades}。</p>
     */
    private List<ReconPart> callReconChunks(List<ReconChunk> chunks, boolean singleRecon, List<String> failures) {
        if (chunks.isEmpty()) {
            return List.of();
        }
        if (rosterParallelism <= 1 || chunks.size() == 1) {
            List<ReconPart> out = new ArrayList<>(chunks.size());
            for (int i = 0; i < chunks.size(); i++) {
                // 串行路径直接把 failures 交给单片调用（写入时序与旧实现逐字一致）
                ReconCall call = callReconChunk(i, chunks.get(i), singleRecon, chunks.size(), failures, null, null);
                if (call.part() != null) {
                    out.add(call.part());
                }
            }
            return out;
        }
        int workers = Math.min(rosterParallelism, chunks.size());
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger peakInFlight = new AtomicInteger();
        long startNanos = System.nanoTime();
        log.info("勘探分片并行抽取：片数={} 线程池={} 已发生调用={}/{}", chunks.size(), workers,
                llmCalls.get(), maxLlmCalls);
        ExecutorService pool = Executors.newFixedThreadPool(workers, rosterThreadFactory());
        try {
            List<Future<ReconCall>> futures = new ArrayList<>(chunks.size());
            for (int i = 0; i < chunks.size(); i++) {
                final int index = i;
                final ReconChunk chunk = chunks.get(index);
                futures.add(pool.submit(() -> callReconChunk(index, chunk, singleRecon, chunks.size(),
                        new ArrayList<>(), inFlight, peakInFlight)));
            }
            List<ReconCall> calls = new ArrayList<>(chunks.size());
            // 异常优先级：配额熔断 > 其他异常（被取消任务的中断只是熔断的副产物）
            ExtractionAbortException abort = null;
            Throwable other = null;
            for (Future<ReconCall> f : futures) {
                try {
                    calls.add(f.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    other = new IllegalStateException("勘探分片并行抽取被中断（任务取消？）", e);
                    break;
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    if (cause instanceof ExtractionAbortException quota) {
                        if (abort == null) {
                            abort = quota;
                        }
                    } else if (abort == null && other == null) {
                        other = cause;
                    }
                }
            }
            if (abort != null) {
                futures.forEach(f -> f.cancel(true));
                log.warn("勘探分片并行抽取配额熔断：{}（已取回 {}/{} 片）", abort.getMessage(),
                        calls.size(), chunks.size());
                throw abort;
            }
            if (other != null) {
                futures.forEach(f -> f.cancel(true));
                log.warn("勘探分片并行抽取异常终止：{}（已取回 {}/{} 片）", other, calls.size(), chunks.size());
                if (other instanceof RuntimeException runtime) {
                    throw runtime;
                }
                if (other instanceof Error error) {
                    throw error;
                }
                throw new IllegalStateException("勘探分片并行抽取失败：" + other, other);
            }
            // 归并（单线程、按片序）：failures 与 parts 的相对顺序与串行实现逐字一致
            calls.sort((a, b) -> Integer.compare(a.index(), b.index()));
            List<ReconPart> out = new ArrayList<>(chunks.size());
            for (ReconCall call : calls) {
                failures.addAll(call.failures());
                if (call.part() != null) {
                    out.add(call.part());
                }
            }
            log.info("[抽取统计] 勘探分片并行完成：片数={} 产出骨架片={} 在飞峰值={} 线程池={} 耗时={}ms",
                    chunks.size(), out.size(), peakInFlight.get(), workers, elapsedMillis(startNanos));
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * 单个勘探分片的调用（片内语义与改造前逐字一致：一次 {@code callLlmJson}，含 1 次带错重试，
     * 坏片/传输失败返回 {@code part=null}）。
     *
     * @param sink        该片失败信息的落点——串行路径传全局 {@code failures}，并行路径传该片局部缓冲
     * @param inFlight    并行路径的在飞计数（串行路径传 {@code null} ⇒ 不做任何统计，零额外开销）
     * @param peakInFlight 并行路径的在飞峰值（与 {@code inFlight} 同生命周期，仅用于观测日志）
     */
    private ReconCall callReconChunk(int index, ReconChunk chunk, boolean singleRecon, int total,
                                     List<String> sink, AtomicInteger inFlight, AtomicInteger peakInFlight) {
        int ordinal = index + 1;
        List<ChatMessage> msgs = singleRecon
                ? prompts.reconMessages(chunk.text())
                : prompts.reconMessagesChunk(chunk.text(), ordinal, total);
        String label = singleRecon
                ? "勘探（文档摘要）"
                : "勘探（文档摘要 第" + ordinal + "/" + total + "片）";
        Function<SegmentJson.ReconResponse, String> validator = singleRecon
                ? SegmentJson::validateRecon : SegmentJson::validateReconChunk;
        SegmentJson.ReconResponse part;
        if (inFlight == null) {
            part = callReconLlm(msgs, label, validator, sink);
        } else {
            int now = inFlight.incrementAndGet();
            peakInFlight.accumulateAndGet(now, Math::max);
            try {
                part = callReconLlm(msgs, label, validator, sink);
            } finally {
                inFlight.decrementAndGet();
            }
        }
        return new ReconCall(index, part == null ? null : new ReconPart(chunk, part), sink);
    }

    /** 勘探单片的实际调用（携带勘探任务级 timeout/retry 覆盖） */
    private SegmentJson.ReconResponse callReconLlm(List<ChatMessage> msgs, String label,
                                                   Function<SegmentJson.ReconResponse, String> validator,
                                                   List<String> sink) {
        return callLlmJson(primaryName, msgs,
                raw -> SegmentJson.parse(raw, SegmentJson.ReconResponse.class, validator),
                label, sink, reconOptions);
    }

    // ---------- c. 名册归并 ----------

    /**
     * 单组规则映射的调用产物（C 板 job14 修复）：调用阶段只写局部容器，
     * 归并阶段按组别下标串行落全局 ⇒ 并行与串行的 failures / disagreements 顺序逐字一致。
     */
    record RuleMappingCall(int index, Draft.RuleMappingDraft rm, List<String> failures,
                           List<Draft.Disagreement> disagreements, Set<String> downgrades) {
    }

    /**
     * 形态 A 逐组规则映射（并行度复用 {@code llm.roster-parallelism} 旋钮）：
     * 各组调用相互独立，{@code <=1} 或单组 ⇒ 串行直调（调用顺序/日志形状与旧实现一致）；
     * {@code >1} ⇒ 定长池按组别下标提交、按下标取回，异常优先级与名册并行一致
     * （配额熔断优先，其余异常按序上抛）。全局总并发由传输层 Semaphore 夹住。
     */
    private List<RuleMappingCall> callRuleMappings(List<Draft.DivisionDraft> divisions, boolean relay,
                                                   String ruleText, String fullText, boolean crossEnabled) {
        if (divisions.isEmpty()) {
            return List.of();
        }
        if (rosterParallelism <= 1 || divisions.size() == 1) {
            List<RuleMappingCall> out = new ArrayList<>(divisions.size());
            for (int i = 0; i < divisions.size(); i++) {
                out.add(callRuleMapping(i, divisions.get(i), relay, ruleText, fullText, crossEnabled));
            }
            return out;
        }
        int workers = Math.min(rosterParallelism, divisions.size());
        log.info("规则映射并行抽取：组别={} 线程池={} 已发生调用={}/{}", divisions.size(), workers,
                llmCalls.get(), maxLlmCalls);
        ExecutorService pool = Executors.newFixedThreadPool(workers, rosterThreadFactory());
        try {
            List<Future<RuleMappingCall>> futures = new ArrayList<>(divisions.size());
            for (int i = 0; i < divisions.size(); i++) {
                final int index = i;
                futures.add(pool.submit(() -> callRuleMapping(index, divisions.get(index), relay,
                        ruleText, fullText, crossEnabled)));
            }
            List<RuleMappingCall> out = new ArrayList<>(divisions.size());
            ExtractionAbortException abort = null;
            Throwable other = null;
            for (Future<RuleMappingCall> f : futures) {
                try {
                    out.add(f.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    other = new IllegalStateException("规则映射并行抽取被中断（任务取消？）", e);
                    break;
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    if (cause instanceof ExtractionAbortException quota) {
                        if (abort == null) {
                            abort = quota;
                        }
                    } else if (abort == null && other == null) {
                        other = cause;
                    }
                }
            }
            if (abort != null) {
                futures.forEach(f -> f.cancel(true));
                log.warn("规则映射并行抽取配额熔断：{}（已取回 {}/{} 组）", abort.getMessage(),
                        out.size(), divisions.size());
                throw abort;
            }
            if (other != null) {
                futures.forEach(f -> f.cancel(true));
                log.warn("规则映射并行抽取异常终止：{}（已取回 {}/{} 组）", other, out.size(), divisions.size());
                if (other instanceof RuntimeException runtime) {
                    throw runtime;
                }
                if (other instanceof Error error) {
                    throw error;
                }
                throw new IllegalStateException("规则映射并行抽取失败：" + other, other);
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    /** 单组规则映射（局部 failures/disagreements/downgrades，不触碰共享容器） */
    private RuleMappingCall callRuleMapping(int index, Draft.DivisionDraft division, boolean relay,
                                            String ruleText, String fullText, boolean crossEnabled) {
        String scope = "组别「" + displayName(division.getName()) + "」";
        List<String> failures = new ArrayList<>();
        List<Draft.Disagreement> disagreements = new ArrayList<>();
        Set<String> downgrades = new HashSet<>();
        Draft.RuleMappingDraft rm = buildRuleMapping(scope, relay, ruleText, fullText, crossEnabled,
                failures, disagreements, downgrades, "divisions[" + index + "].ruleMapping");
        return new RuleMappingCall(index, rm, failures, disagreements, downgrades);
    }


    /**
     * 单个名册片段的调用产物（性能方案 b）：{@code glm}/{@code ds} 已解析并完成 F2 ref 纠正，
     * 两次调用各自的 failures 独立缓冲（并行阶段不触碰共享容器，归并阶段按段序落全局）。
     */
    record RosterCall(RosterSeg seg, Object glm, Object ds,
                      List<String> glmFailures, List<String> dsFailures) {
    }

    /**
     * 名册<b>调用阶段</b>（性能方案 b）：把「发调用 + 结构校验重试 + tagRosterEvidence」从归并阶段拆开。
     *
     * <ul>
     *   <li>并行度 {@code <=1} 或段数 {@code <=1} ⇒ 直接串行循环、<b>不建线程池</b>：调用发起顺序、
     *       failures 追加顺序、LLM 调用总数与改造前逐字一致（既有桩测的队列型 stub 依赖该顺序）；</li>
     *   <li>并行度 {@code >1} ⇒ 定长池（{@code min(并行度, 段数)}，守护线程、线程名 {@code roster-seg-N}）
     *       按段序提交、<b>按段序取回</b>；任一段抛异常时取消其余任务并按段序上抛首个异常
     *       （LLM_QUOTA 熔断失败码与文案不变）；</li>
     *   <li>段内语义不变：glm 段失败即不再发该段的交叉调用（不额外烧配额）。</li>
     * </ul>
     *
     * <p>并行区内允许触碰的共享状态只有：{@code AtomicInteger llmCalls}（CAS 占位）、
     * {@code volatile quotaAborted}、只读的 {@code entityNames}/{@code entityCount}/{@code primaryName}/
     * {@code crosscheckName}、无状态的 {@link PromptBuilder} 与线程安全的 {@code LlmChatClient}（RestClient 按 timeout 缓存于
     * ConcurrentHashMap）。<b>勘探骨架 divisions/teams、failures、disagreements、downgrades 全部只在
     * 调用线程（归并阶段）写入。</b></p>
     */
    private List<RosterCall> callRosterSegments(List<RosterSeg> segments, boolean formA,
                                                List<String> entityNames, int entityCount, boolean crossEnabled) {
        if (segments.isEmpty()) {
            return List.of();
        }
        if (rosterParallelism <= 1 || segments.size() == 1) {
            List<RosterCall> out = new ArrayList<>(segments.size());
            for (RosterSeg seg : segments) {
                out.add(callRosterSegment(seg, formA, entityNames, entityCount, crossEnabled));
            }
            return out;
        }
        int workers = Math.min(rosterParallelism, segments.size());
        log.info("名册分片并行抽取：片段={} 线程池={} 已发生调用={}/{}", segments.size(), workers,
                llmCalls.get(), maxLlmCalls);
        ExecutorService pool = Executors.newFixedThreadPool(workers, rosterThreadFactory());
        try {
            List<Future<RosterCall>> futures = new ArrayList<>(segments.size());
            for (RosterSeg seg : segments) {
                futures.add(pool.submit(() -> callRosterSegment(seg, formA, entityNames, entityCount, crossEnabled)));
            }
            List<RosterCall> out = new ArrayList<>(segments.size());
            // 异常优先级：配额熔断 > 其他异常（被取消任务的「中断」只是熔断的副产物，不得顶上来的语义）
            ExtractionAbortException abort = null;
            Throwable other = null;
            for (Future<RosterCall> f : futures) {
                try {
                    out.add(f.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    other = new IllegalStateException("名册并行抽取被中断（任务取消？）", e);
                    break;
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    if (cause instanceof ExtractionAbortException quota) {
                        if (abort == null) {
                            abort = quota;
                        }
                    } else if (abort == null && other == null) {
                        other = cause;
                    }
                }
            }
            if (abort != null) {
                futures.forEach(f -> f.cancel(true));
                log.warn("名册并行抽取配额熔断：{}（已取回 {}/{} 段）", abort.getMessage(),
                        out.size(), segments.size());
                throw abort;
            }
            if (other != null) {
                futures.forEach(f -> f.cancel(true));
                log.warn("名册并行抽取异常终止：{}（已取回 {}/{} 段）", other, out.size(), segments.size());
                if (other instanceof RuntimeException runtime) {
                    throw runtime;
                }
                if (other instanceof Error error) {
                    throw error;
                }
                throw new IllegalStateException("名册并行抽取失败：" + other, other);
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    /** 单段调用（段内顺序与改造前逐字一致：glm（含 1 次带错重试）→ tag → ds → tag） */
    private RosterCall callRosterSegment(RosterSeg seg, boolean formA, List<String> entityNames,
                                        int entityCount, boolean crossEnabled) {
        // 匿名唯一实体（job18）：prompt 措辞与结构校验必须同步切换，否则模型按新措辞输出的 name=null
        // 会被旧校验判为结构错误、重试后整段转人工（比静默漏抽更糟）
        boolean anonymousUnique = isAnonymousUnique(entityNames, entityCount);
        List<ChatMessage> msgs = prompts.rosterMessages(formA, entityNames, entityCount, seg);
        String label = "名册抽取（" + seg.label() + "）";
        List<String> glmFailures = new ArrayList<>();
        Object glm = callLlmJson(primaryName, msgs, rosterParser(formA, anonymousUnique), label, glmFailures);
        List<String> dsFailures = new ArrayList<>();
        Object ds = null;
        if (glm != null) {
            tagRosterEvidence(glm, seg);
            if (crossEnabled) {
                ds = callLlmJson(crosscheckName, msgs, rosterParser(formA, anonymousUnique),
                        "交叉校验" + label, dsFailures);
                if (ds != null) {
                    tagRosterEvidence(ds, seg);
                }
            }
        }
        return new RosterCall(seg, glm, ds, glmFailures, dsFailures);
    }

    /**
     * 白名单为空且骨架恰有 1 个实体 ⇒「匿名唯一实体」模式（文档通篇未给实体名，job18）。
     * 与 {@link #mergeRoster} 的匿名归并口径保持同一判定（那里从骨架实体直接看名称，不依赖白名单）。
     */
    static boolean isAnonymousUnique(List<String> entityNames, int entityCount) {
        return (entityNames == null || entityNames.isEmpty()) && entityCount == 1;
    }

    /**
     * 并行任务的线程工厂：守护线程（不留悬挂 JVM）+ 可观测线程名（jstack 一眼认出分片任务）。
     * 名册 / 规则映射 / 勘探分片三阶段共用同一工厂（线程名沿用 {@code roster-seg-N}）。
     */
    private static ThreadFactory rosterThreadFactory() {
        AtomicInteger seq = new AtomicInteger();
        return task -> {
            Thread thread = new Thread(task, "roster-seg-" + seq.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    /**
     * 名册片段的 evidence 确定性后置纠正（Schema §3 规则 5 + job8 F2）：
     *
     * <ol>
     *   <li><b>file</b>：多文件片段 ⇒ 覆写 evidence.file = 片段源文件下标（模型已填也以实际片段来源为准）；
     *       单文件（fileIndex=null）不触碰 file，既有锚定键完全不变；</li>
     *   <li><b>ref</b>（job8 F2）：仅对 {@code source="row"} 的 evidence，在<b>本片段的行集合</b>里按归一化
     *       包含唯一定位 quote 的真实行 ⇒ 确定性覆写 ref 为该行的真实 ref；0 命中或多行歧义
     *       ⇒ <b>保留原值</b>，让锚定 miss 如实报警（绝不猜）。</li>
     * </ol>
     *
     * <p>纠正范围严格限于模型实际看到的这一段（≤{@value #ROSTER_SEGMENT_MAX_LINES} 行）：quote 只能出自
     * 本段，段外命中一律视为歧义。PDF {@code page} / DOCX 表格区 {@code sheet} 源的 evidence 不改：
     * 它们的锚定单元（整页/整表区）与组级 ref 天然同粒度，逐行改写反而会把锚定键改歪。</p>
     *
     * <p>单文件（fileIndex=null）旧实现在此直接 return，现在仍执行 ref 纠正（单文件 Excel 名册同样有
     * 组级 ref 粒度问题）；file 不触碰 ⇒ 行为差异只在 ref。</p>
     */
    private void tagRosterEvidence(Object roster, RosterSeg seg) {
        if (roster == null || seg == null) {
            return;
        }
        if (roster instanceof SegmentJson.RosterFormA formA && formA.divisions != null) {
            for (SegmentJson.DivisionEntry d : formA.divisions) {
                if (d == null || d.players == null) {
                    continue;
                }
                for (Draft.PlayerDraft p : d.players) {
                    if (p == null) {
                        continue;
                    }
                    tagEvidenceField(p.getName(), seg);
                    tagEvidenceField(p.getSeed(), seg);
                }
            }
        } else if (roster instanceof SegmentJson.RosterFormB formB && formB.teams != null) {
            for (SegmentJson.TeamEntry t : formB.teams) {
                if (t == null || t.members == null) {
                    continue;
                }
                for (Draft.TeamMemberDraft m : t.members) {
                    if (m == null) {
                        continue;
                    }
                    tagEvidenceField(m.getName(), seg);
                    tagEvidenceField(m.getJerseyNumber(), seg);
                    tagEvidenceField(m.getLibero(), seg);
                    tagEvidenceField(m.getCaptain(), seg);
                }
            }
        }
    }

    /** 单字段 evidence 后置纠正：file 覆写（仅多文件）+ row 源的 ref 纠正（job8 F2） */
    private static void tagEvidenceField(Draft.Wrapped<?> wrapped, RosterSeg seg) {
        if (wrapped == null || wrapped.getEvidence() == null) {
            return;
        }
        if (seg.fileIndex() != null) {
            tagEvidence(wrapped, seg.fileIndex());
        }
        if (!DocumentParseService.SOURCE_ROW.equals(seg.source())) {
            return; // page / 表格区片段的锚定单元与组级 ref 同粒度，无需逐行纠正
        }
        for (Draft.Evidence e : wrapped.getEvidence()) {
            if (e == null || !DocumentParseService.SOURCE_ROW.equals(e.getSource())) {
                continue;
            }
            Object corrected = locateRowRef(seg, e.getQuote(), e.getRef());
            if (corrected != null) {
                e.setRef(corrected);
            }
        }
    }

    /**
     * 在本片段的行集合里按「归一化包含」唯一定位 quote 的真实 ref（job8 F2，确定性、非猜测）。
     *
     * <p>包含方向与 {@code DraftValidator.anchorEvidence} 一致（行文本包含 quote 即命中），
     * 因此本方法返回的 ref 必然能使该条 evidence 在对应锚定键（row:真实行号）下命中；
     * 反之 0 命中说明 quote 不来自本段（编造/跳段），多行歧义说明无法唯一定位 —— 两种情况都
     * 返回 null 保留模型原值，使错 ref 如实转为 anchor-miss。</p>
     *
     * @param currentRef 模型原值；定位结果与原值相同 ⇒ 返回 null（无需改写，不碰对象）
     * @return 需要覆写的新真实 ref；quote 为空 / 0 命中 / 多行不同 ref 歧义 / 已是真实行 ⇒ null（调用方保留原值）
     */
    static Object locateRowRef(RosterSeg seg, String quote, Object currentRef) {
        if (seg == null || quote == null) {
            return null;
        }
        String needle = DraftValidator.normalize(quote);
        if (needle.isEmpty()) {
            return null; // 空 quote 对任何行都「包含」，不具备定位信息
        }
        List<String> lines = seg.lines();
        List<Object> refs = seg.lineRefs();
        if (lines == null || refs == null || refs.size() != lines.size()) {
            return null;
        }
        int hits = 0;
        Object found = null;
        // F3：续段表头上下文也是模型实际看到的行，必须一起参与唯一定位；
        // 上下文只含标题/队标签/表头（与球员名 quote 不冲突），若与数据行同时命中按 F2 歧义规则保留原值。
        List<String> contextLines = seg.contextLines();
        List<Object> contextRefs = seg.contextRefs();
        if (contextLines != null && contextRefs != null && contextRefs.size() == contextLines.size()) {
            for (int i = 0; i < contextLines.size(); i++) {
                if (DraftValidator.normalize(contextLines.get(i)).indexOf(needle) < 0) {
                    continue;
                }
                Object ref = contextRefs.get(i);
                if (ref == null) {
                    return null;
                }
                if (hits > 0 && !String.valueOf(found).equals(String.valueOf(ref))) {
                    return null; // 上下文与数据行同时命中且 ref 不同 ⇒ 歧义，不猜
                }
                hits++;
                found = ref;
            }
        }
        for (int i = 0; i < lines.size(); i++) {
            if (DraftValidator.normalize(lines.get(i)).indexOf(needle) < 0) {
                continue;
            }
            Object ref = refs.get(i);
            if (ref == null) {
                return null; // 解析层无 ref ⇒ 无法确定性覆写
            }
            if (hits > 0 && !String.valueOf(found).equals(String.valueOf(ref))) {
                return null; // 多行歧义：不猜
            }
            hits++;
            found = ref;
        }
        if (hits == 0) {
            return null; // 0 命中：quote 不来自本段（编造/跳段）⇒ 不猜，保留原值让锚定 miss 报警
        }
        return String.valueOf(found).equals(String.valueOf(currentRef))
                ? null   // 模型本来就填对了行号 ⇒ 无需改写
                : found;
    }

    private static void tagEvidence(Draft.Wrapped<?> wrapped, Integer fileIndex) {
        if (wrapped == null || wrapped.getEvidence() == null) {
            return;
        }
        for (Draft.Evidence e : wrapped.getEvidence()) {
            if (e != null) {
                e.setFile(fileIndex);
            }
        }
    }

    /** 名册归并结果（可观测性用）：返回实体数 / 成功归并人次 / 归属失败（未命中或歧义）数 */
    record MergeOutcome(int entries, int merged, int unresolved) {
    }

    /** 记录本段名册响应中实际出现的骨架实体下标（含别名回退命中），供零成员告警区分「静默缺席」与「显式空名单」 */
    private static void collectMentionedEntities(boolean formA, Object roster, String segSheet,
                                                 Map<String, List<Integer>> entityIndex,
                                                 Map<String, List<Integer>> aliasIndex, Set<Integer> mentioned) {
        if (formA && roster instanceof SegmentJson.RosterFormA fa && fa.divisions != null) {
            for (SegmentJson.DivisionEntry entry : fa.divisions) {
                if (entry == null) {
                    continue;
                }
                EntityHit hit = resolveEntity(entry.name, segSheet, entityIndex, aliasIndex);
                if (hit != null) {
                    mentioned.add(hit.index());
                }
            }
        } else if (!formA && roster instanceof SegmentJson.RosterFormB fb && fb.teams != null) {
            for (SegmentJson.TeamEntry entry : fb.teams) {
                if (entry == null) {
                    continue;
                }
                EntityHit hit = resolveEntity(entry.name, segSheet, entityIndex, aliasIndex);
                if (hit != null) {
                    mentioned.add(hit.index());
                }
            }
        }
    }

    /**
     * 骨架组别零成员告警（C 板 job14 欠抽取的可观测性兜底，复用既有 extractionFailures 字段，
     * 不新增 Schema、不阻断）：组别最终 0 成员且<b>整轮名册从未返回该组</b> ⇒ 追加
     * 「组别{名}未抽到成员，请核对」。
     *
     * <p>「名册返回过该组但显式空名单」只记日志、不告警：名册已明确看见该组且返回 0 人，
     * 与 job14 那种「白名单缺组 ⇒ 模型完全跳过」的静默漏抽不同，避免噪声。</p>
     */
    private static void warnZeroMemberDivisions(boolean formA, List<Draft.DivisionDraft> divisions,
                                                Set<Integer> mentioned, List<String> failures) {
        if (!formA || divisions == null) {
            return;
        }
        for (int i = 0; i < divisions.size(); i++) {
            Draft.DivisionDraft d = divisions.get(i);
            if (d == null || d.getPlayers() == null || !d.getPlayers().isEmpty()) {
                continue;
            }
            String name = wrappedValue(d.getName());
            if (name == null || name.isBlank()) {
                continue;
            }
            if (mentioned.contains(i)) {
                log.info("骨架组别[{}]名册返回显式空名单（非静默漏抽，不记告警）", name);
                continue;
            }
            failures.add("组别" + name + "未抽到成员，请核对");
        }
    }

    /**
     * 单打组别的 {@code players[].members} 确定性归一：{@code [] ⇒ null}（C 板 job20：519 人零漏的
     * 活体重跑里，某个单打组别有 10 名选手输出了 {@code members:[]}，draft 侧 high 置信但黄金侧该字段
     * <b>不存在</b> ⇒ 10 处静默错，直接违反「静默错恒 0」目标）。
     *
     * <p>口径来源＝转换器生效值，不改 prompt：{@code DraftConverter#toDivisionSpec} 对
     * {@code playerCount≠2} 的组别恒 {@code entry.setMembers(null)}（单打 PlayerEntry 无 members 概念，
     * 中间 Schema §8.2/DTO 也无此字段的单打语义）；{@code playerCount} 缺省按 §8.1 视为 1（单打），
     * 判定式与转换器 {@code doubles = playerCount != null && playerCount == 2} 逐字一致。</p>
     *
     * <p><b>只归一空数组，不动非空值</b>：单打选手若真的被抽出 2 个姓名（模型多抽/组别 playerCount
     * 抽错），保留原值让校验与复核页可见，归一不得掩盖真实缺陷。归一目标只由不可变骨架决定 ⇒
     * 与匿名回退、段序归并同样是确定性映射。</p>
     */
    static void normalizeSinglesMembers(boolean formA, List<Draft.DivisionDraft> divisions) {
        if (!formA || divisions == null) {
            return;
        }
        int normalized = 0;
        StringBuilder where = new StringBuilder();
        final int pathLogBudget = 400; // 只给下标，不输姓名
        for (int i = 0; i < divisions.size(); i++) {
            Draft.DivisionDraft d = divisions.get(i);
            if (d == null || d.getPlayers() == null) {
                continue;
            }
            Integer playerCount = wrappedValue(d.getPlayerCount());
            boolean doubles = playerCount != null && playerCount == 2; // 镜像 DraftConverter:126
            if (doubles) {
                continue;                                               // 双打 members 原样保留
            }
            for (int j = 0; j < d.getPlayers().size(); j++) {
                Draft.PlayerDraft p = d.getPlayers().get(j);
                if (p != null && p.getMembers() != null && p.getMembers().isEmpty()) {
                    p.setMembers(null);
                    normalized++;
                    if (where.length() > 0) {
                        where.append(", ");
                    }
                    where.append("divisions[").append(i).append("].players[").append(j).append("]");
                }
            }
        }
        if (normalized > 0) {
            log.info("[名册归一] 单打组别 members []→null 共 {} 处：{}", normalized,
                    where.length() > pathLogBudget ? where.substring(0, pathLogBudget) + "…" : where);
        }
    }

    /**
     * 名册归并：按实体名归入勘探骨架。<b>精确匹配优先</b>；未命中时走 {@link #resolveEntity}
     * 的保守别名/后缀回退（A2）；回退仍有歧义 ⇒ 宁可记「名单归属失败」也不乱归。
     *
     * <p><b>匿名唯一实体回退（job18）</b>：骨架只有一个实体且该实体无名称（文档通篇未给队名/组别名）
     * ⇒ {@code entityIndex}/{@code aliasIndex} 对它天然无索引，{@link #resolveEntity} 必然 miss（白名单也
     * 因此为空）。此时名册条目无论 {@code name} 为 null 还是模型给的任意值，均按<b>下标 0</b> 归并，
     * 避免整张名单被判归属失败。该映射只由不行变的骨架决定 ⇒ <b>确定性</b>，不影喨并行段序归并
     * （并行结果与串行逐字段一致）。多实体场景（命名或部分命名）归并逻辑零改动。</p>
     */
    @SuppressWarnings("unchecked")
    MergeOutcome mergeRoster(boolean formA, Object roster, Map<String, List<Integer>> entityIndex,
                                     Map<String, List<Integer>> aliasIndex, String segSheet,
                                     List<Draft.DivisionDraft> divisions, List<Draft.TeamDraft> teams,
                                     List<String> failures, Set<String> dedupSuppressed) {
        int entries = 0;
        int merged = 0;
        int unresolved = 0;
        final boolean anonDivision = isUnnamedSingleSkeleton(divisions);
        final boolean anonTeam = isUnnamedSingleSkeleton(teams);
        if (formA) {
            for (SegmentJson.DivisionEntry entry : ((SegmentJson.RosterFormA) roster).divisions) {
                entries++;
                int size = entry.players == null ? 0 : entry.players.size();
                int failuresBefore = failures.size();
                EntityHit hit = resolveEntity(entry.name, segSheet, entityIndex, aliasIndex, failures);
                if (hit == null && anonDivision) {
                    hit = new EntityHit(0, ANONYMOUS_STRATEGY, UNNAMED_ENTITY_DISPLAY);
                }
                if (hit == null) {
                    unresolved++;
                    if (failures.size() == failuresBefore) {
                        failures.add("名单归属失败转人工补录：无法将名单归入已知组别「" + entry.name + "」（"
                                + size + " 个参赛方）");
                    }
                    continue;
                }
                hit.logIfFallback("组别", entry.name, size);
                if (size > 0) {
                    // Batch B W2：归并前按 (姓名+种子) 确定性去重（跨片段对已归并成员同样生效）
                    // 审查 W3：非重叠同名合并实体禁用去重（可能是两个真实组别，宁留重复勿删真人）
                    Draft.DivisionDraft target = divisions.get(hit.index());
                    int dup = 0;
                    if (dedupSuppressed.contains(normalize(wrappedValue(target.getName())))) {
                        target.getPlayers().addAll(entry.players);
                        // 审查 N1/N6：抑制去重 ⇒ 名册重叠真重复也会放行，必须可见（每实体一条 failure）
                        String warnMsg = "组别「" + entry.name + "」为非重叠同名合并实体，名册成员未去重（防误删真人），可能含重复参赛方，请人工核对";
                        if (!failures.contains(warnMsg)) {
                            failures.add(warnMsg);
                        }
                        log.warn("名册归并去重抑制：组别「{}」为非重叠同名合并实体，保留全部参赛方防误删真人（可能含重复）", entry.name);
                    } else {
                        dup = mergePlayersDedup(target.getPlayers(), entry.players);
                    }
                    if (dup > 0) {
                        log.warn("名册归并去重：组别「{}」剔除重复参赛方 {} 条（按姓名+种子）", entry.name, dup);
                    }
                    merged += size - dup;
                }
            }
        } else {
            for (SegmentJson.TeamEntry entry : ((SegmentJson.RosterFormB) roster).teams) {
                entries++;
                int size = entry.members == null ? 0 : entry.members.size();
                int failuresBefore = failures.size();
                EntityHit hit = resolveEntity(entry.name, segSheet, entityIndex, aliasIndex, failures);
                if (hit == null && anonTeam) {
                    hit = new EntityHit(0, ANONYMOUS_STRATEGY, UNNAMED_ENTITY_DISPLAY);
                }
                if (hit == null) {
                    unresolved++;
                    if (failures.size() == failuresBefore) {
                        failures.add("名单归属失败转人工补录：无法将名单归入已知队伍「" + entry.name + "」（"
                                + size + " 名成员）");
                    }
                    continue;
                }
                hit.logIfFallback("队伍", entry.name, size);
                if (size > 0) {
                    // Batch B W2：归并前按 (姓名+号码) 确定性去重（跨片段对已归并成员同样生效）
                    // 审查 W3：非重叠同名合并实体禁用去重（可能是两支真实队伍，宁留重复勿删真人）
                    Draft.TeamDraft target = teams.get(hit.index());
                    int dup = 0;
                    if (dedupSuppressed.contains(normalize(wrappedValue(target.getName())))) {
                        target.getMembers().addAll(entry.members);
                        // 审查 N1/N6：抑制去重 ⇒ 名册重叠真重复也会放行，必须可见（每实体一条 failure）
                        String warnMsg = "队伍「" + entry.name + "」为非重叠同名合并实体，名册成员未去重（防误删真人），可能含重复成员，请人工核对";
                        if (!failures.contains(warnMsg)) {
                            failures.add(warnMsg);
                        }
                        log.warn("名册归并去重抑制：队伍「{}」为非重叠同名合并实体，保留全部成员防误删真人（可能含重复）", entry.name);
                    } else {
                        dup = mergeTeamMembersDedup(target.getMembers(), entry.members);
                    }
                    if (dup > 0) {
                        log.warn("名册归并去重：队伍「{}」剔除重复成员 {} 条（按姓名+号码）", entry.name, dup);
                    }
                    merged += size - dup;
                }
            }
        }
        return new MergeOutcome(entries, merged, unresolved);
    }

    /**
     * Batch B W2：形态 B 归并去重——把 {@code incoming} 中与 target 已有成员或彼此之间
     * (normalize(姓名), jerseyNumber) 完全相同的条目剔除，其余按原序追加；返回剔除数。
     *
     * <p>次键（号码）缺失时不判重：同名无号的两行无法区分是「重复行」还是「真实同名两人」，
     * 宁可保留（宁缺勿误并）；排球号码唯一 ⇒ 真重复可确定性剔除。</p>
     */
    static int mergeTeamMembersDedup(List<Draft.TeamMemberDraft> target,
                                     List<Draft.TeamMemberDraft> incoming) {
        if (incoming == null || incoming.isEmpty()) {
            return 0;
        }
        Set<String> keys = new HashSet<>();
        for (Draft.TeamMemberDraft m : target) {
            String k = teamMemberDedupKey(m);
            if (k != null) {
                keys.add(k);
            }
        }
        int removed = 0;
        for (Draft.TeamMemberDraft m : incoming) {
            String k = teamMemberDedupKey(m);
            if (k != null && !keys.add(k)) {
                removed++;
                continue;
            }
            target.add(m);
        }
        return removed;
    }

    private static String teamMemberDedupKey(Draft.TeamMemberDraft m) {
        if (m == null) {
            return null;
        }
        String name = normalize(wrappedValue(m.getName()));
        Integer jersey = wrappedValue(m.getJerseyNumber());
        if (name.isEmpty() || jersey == null) {
            return null;
        }
        return name + "|" + jersey;
    }

    /** Batch B W2：形态 A 归并去重——(normalize(姓名), seed)；seed 缺失时不判重。 */
    static int mergePlayersDedup(List<Draft.PlayerDraft> target, List<Draft.PlayerDraft> incoming) {
        if (incoming == null || incoming.isEmpty()) {
            return 0;
        }
        Set<String> keys = new HashSet<>();
        for (Draft.PlayerDraft p : target) {
            String k = playerDedupKey(p);
            if (k != null) {
                keys.add(k);
            }
        }
        int removed = 0;
        for (Draft.PlayerDraft p : incoming) {
            String k = playerDedupKey(p);
            if (k != null && !keys.add(k)) {
                removed++;
                continue;
            }
            target.add(p);
        }
        return removed;
    }

    private static String playerDedupKey(Draft.PlayerDraft p) {
        if (p == null) {
            return null;
        }
        String name = normalize(wrappedValue(p.getName()));
        Integer seed = wrappedValue(p.getSeed());
        if (name.isEmpty() || seed == null) {
            return null;
        }
        return name + "|" + seed;
    }

    /** 匿名唯一实体的归属策略名（日志可观测：与 A2 回退链区分） */
    private static final String ANONYMOUS_STRATEGY = "anonymous-unique";
    /** 无名称骨架实体在日志里的展示名（与 {@link #displayName} 口径一致） */
    private static final String UNNAMED_ENTITY_DISPLAY = "未命名";

    /** 骨架是否「只有一个实体且它无名称」（匿名唯一归并判定；formA 传 divisions、formB 传 teams） */
    static boolean isUnnamedSingleSkeleton(List<?> entities) {
        return entities != null && entities.size() == 1 && !hasEntityName(entities.get(0));
    }

    /** 骨架实体是否带可展示名称（与 {@link #entityDisplayNames} 的 null/blank 过滤口径一致） */
    private static boolean hasEntityName(Object entity) {
        String name = entity instanceof Draft.DivisionDraft d ? wrappedValue(d.getName())
                : entity instanceof Draft.TeamDraft t ? wrappedValue(t.getName()) : null;
        return name != null && !name.isBlank();
    }

    /** 实体归属命中：命中下标 + 命中策略（exact/alias/sheet-composite/unique-prefix/unique-contained/anonymous-unique） */
    record EntityHit(int index, String strategy, String entityName) {

        void logIfFallback(String kind, String rosterName, int size) {
            if (!"exact".equals(strategy)) {
                log.info("名册归属回退命中：策略={} 片段{}名「{}」→ 已知{}「{}」（{} 条）",
                        strategy, kind, rosterName, kind, entityName, size);
            }
        }
    }

    /** 别名索引：强归一化实体名 → 实体下标列表（列表长度 &gt; 1 = 歧义源，回退时不得乱归） */
    static Map<String, List<Integer>> aliasIndexOf(Map<String, List<Integer>> entityIndex) {
        Map<String, List<Integer>> aliasIndex = new LinkedHashMap<>();
        entityIndex.forEach((normalized, indexes) -> {
            List<Integer> bucket = aliasIndex.computeIfAbsent(compact(normalized), k -> new ArrayList<>());
            bucket.addAll(indexes);
        });
        return aliasIndex;
    }

    /**
     * 保守回退链（仅在精确匹配未命中后执行，歧义 ⇒ 返回 null 走人工）：
     * <ol>
     *   <li>exact：normalize（去空白+全半角）后与勘探实体名全等；</li>
     *   <li>alias：再剔除分隔/修饰符后全等（「安邦-球队 1」≈「安邦球队1」）；</li>
     *   <li>sheet-composite：Excel 片段名 + 当前分片 sheet 名前缀拼接后全等
     *       （sheet「安邦」+ 行内「球队1」→ 勘探队名「安邦球队1」）；</li>
     *   <li>unique-prefix / unique-contained：片段名与实体名互为前缀，且**全局仅一个**
     *       实体命中（如「安邦」→ 唯一「安邦球队1」）；两个以上命中一律视为歧义不乱归。</li>
     * </ol>
     */
    static EntityHit resolveEntity(String rawName, String segSheet, Map<String, List<Integer>> entityIndex,
                                   Map<String, List<Integer>> aliasIndex) {
        return resolveEntity(rawName, segSheet, entityIndex, aliasIndex, null);
    }

    /**
     * 同 {@link #resolveEntity(String, String, Map, Map)}，额外把「同名实体歧义」写入 failures
     * （failures=null 时只判定不记录，供纯判定用例使用）。
     */
    static EntityHit resolveEntity(String rawName, String segSheet, Map<String, List<Integer>> entityIndex,
                                   Map<String, List<Integer>> aliasIndex, List<String> failures) {
        String normalized = normalize(rawName);
        if (normalized.isEmpty()) {
            return null;
        }
        List<Integer> exact = entityIndex.get(normalized);
        if (exact != null) {
            if (exact.size() == 1) {
                return new EntityHit(exact.get(0), "exact", rawName);
            }
            // 同名实体（归一化后完全同名）⇒ 无法确定归属，宁可不归并
            if (failures != null) {
                failures.add("同名实体歧义，宁可不归：「" + rawName + "」（命中 " + exact.size() + " 个实体）");
            }
            return null;
        }
        String key = compact(rawName);
        if (key.length() < 2) {
            return null; // 单字（或只剩修饰符）不足以判定唯一性
        }
        List<Integer> candidates = aliasIndex.get(key);
        String strategy = "alias";
        if (candidates == null && segSheet != null) {
            String sheetKey = compact(segSheet);
            if (!sheetKey.isEmpty()) {
                candidates = aliasIndex.get(sheetKey + key);
                strategy = "sheet-composite";
            }
        }
        if (candidates != null) {
            if (candidates.size() != 1) {
                return null; // 同一强归一化名命中多个实体⇒歧义
            }
            Integer index = candidates.get(0);
            return new EntityHit(index, strategy, entityDisplayName(entityIndex, index, rawName));
        }
        int prefixHits = 0;
        Integer prefixHit = null;
        int containedHits = 0;
        Integer containedHit = null;
        for (Map.Entry<String, List<Integer>> e : aliasIndex.entrySet()) {
            String name = e.getKey();
            for (Integer index : e.getValue()) {
                if (name.startsWith(key)) {
                    prefixHits++;
                    prefixHit = index;
                }
                if (name.length() >= 2 && key.startsWith(name)) {
                    containedHits++;
                    containedHit = index;
                }
            }
        }
        if (prefixHits == 1 && containedHits == 0) {
            return new EntityHit(prefixHit, "unique-prefix", entityDisplayName(entityIndex, prefixHit, rawName));
        }
        if (containedHits == 1 && prefixHits == 0) {
            return new EntityHit(containedHit, "unique-contained", entityDisplayName(entityIndex, containedHit, rawName));
        }
        return null; // 歧义（双向多命中 / 多命中互斥）⇒ 宁记归属失败
    }

    /** 命中实体在勘探骨架中的展示名（仅用于日志；entityIndex 反查失败时回退到片段名） */
    private static String entityDisplayName(Map<String, List<Integer>> entityIndex, Integer index, String fallback) {
        for (Map.Entry<String, List<Integer>> e : entityIndex.entrySet()) {
            if (e.getValue().contains(index)) {
                return e.getKey();
            }
        }
        return fallback;
    }

    /** normalize 基础上再剔除的分隔/修饰符（队名写法差异常见来源） */
    private static final String SEPARATOR_CHARS = "-_~/\\.()[]、,:;·•～（）【】，：；。—－「」『』";

    /** normalize 基础上再剔除分隔/修饰符，使「安邦-球队 1」≈「安邦球队1」 */
    static String compact(String s) {
        String base = normalize(s);
        StringBuilder sb = new StringBuilder(base.length());
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            if (SEPARATOR_CHARS.indexOf(c) < 0) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    // ---------- d. DS 交叉校验 ----------

    /** 归一化比对：数字按数值、字符串去空白 + 全半角统一（DraftValidator.normalize 同口径） */
    private static boolean sameValue(Object a, Object b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        if (a instanceof Number na && b instanceof Number nb) {
            return na.longValue() == nb.longValue();
        }
        if (a instanceof Boolean ba && b instanceof Boolean bb) {
            return ba.equals(bb);
        }
        return DraftValidator.normalize(String.valueOf(a)).equals(DraftValidator.normalize(String.valueOf(b)));
    }

    private static String disp(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private void addDisagreement(List<Draft.Disagreement> disagreements, String path, Object glm, Object ds) {
        for (Draft.Disagreement existing : disagreements) {
            if (path.equals(existing.getPath())) {
                return; // 分片循环会重复比对全量实体：同 path 仅保留首次登记
            }
        }
        Draft.Disagreement d = new Draft.Disagreement();
        d.setPath(path);
        d.setGlm(disp(glm));
        d.setDs(disp(ds));
        d.setResolution(null); // 复核页人工裁决后回填
        disagreements.add(d);
    }

    private void crossCheckWrapped(String path, Draft.Wrapped<?> glm, Draft.Wrapped<?> ds,
                                   List<Draft.Disagreement> disagreements, Set<String> downgrades) {
        Object gv = glm == null ? null : glm.getValue();
        Object dv = ds == null ? null : ds.getValue();
        if (!sameValue(gv, dv)) {
            addDisagreement(disagreements, path, gv, dv);
            downgrades.add(path);
        }
    }

    /** 规则映射交叉：包装子字段分歧 ⇒ 降 low；status / rule（raw object）分歧 ⇒ 仅记录 */
    private void crossCheckRuleMapping(String rmPath, Draft.RuleMappingDraft rm, Draft.RuleMappingDraft dsRm,
                                       List<Draft.Disagreement> disagreements, Set<String> downgrades) {
        if (rm == null || dsRm == null) {
            return;
        }
        if (!sameValue(rm.getStatus(), dsRm.getStatus())) {
            addDisagreement(disagreements, rmPath + ".status", rm.getStatus(), dsRm.getStatus());
        }
        crossCheckWrapped(rmPath + ".tournamentType", rm.getTournamentType(), dsRm.getTournamentType(), disagreements, downgrades);
        crossCheckWrapped(rmPath + ".knockoutSlots", rm.getKnockoutSlots(), dsRm.getKnockoutSlots(), disagreements, downgrades);
        crossCheckWrapped(rmPath + ".knockoutRounds", rm.getKnockoutRounds(), dsRm.getKnockoutRounds(), disagreements, downgrades);
        crossCheckWrapped(rmPath + ".qualifiersPerGroup", rm.getQualifiersPerGroup(), dsRm.getQualifiersPerGroup(), disagreements, downgrades);
        crossCheckWrapped(rmPath + ".roundRobinRounds", rm.getRoundRobinRounds(), dsRm.getRoundRobinRounds(), disagreements, downgrades);
        crossCheckWrapped(rmPath + ".rankingPriorities", rm.getRankingPriorities(), dsRm.getRankingPriorities(), disagreements, downgrades);
        crossCheckWrapped(rmPath + ".thirdPlaceEnabled", rm.getThirdPlaceEnabled(), dsRm.getThirdPlaceEnabled(), disagreements, downgrades);
        compareRuleObjects(rmPath + ".rule", rm.getRule(), dsRm.getRule(), disagreements);
        List<RoundRuleView> g = wrapRoundRules(rm.getRoundRules());
        List<RoundRuleView> d = wrapRoundRules(dsRm.getRoundRules());
        if (g.size() != d.size()) {
            addDisagreement(disagreements, rmPath + ".roundRules", "共" + g.size() + "条", "共" + d.size() + "条");
            return;
        }
        for (int i = 0; i < g.size(); i++) {
            RoundRuleView gi = g.get(i);
            RoundRuleView di = d.get(i);
            if (!sameValue(gi.stageType, di.stageType) || !sameValue(gi.roundNum, di.roundNum)) {
                addDisagreement(disagreements, rmPath + ".roundRules[" + i + "]",
                        gi.stageType + ":" + gi.roundNum, di.stageType + ":" + di.roundNum);
                continue;
            }
            compareRuleObjects(rmPath + ".roundRules[" + i + "].rule", gi.rule, di.rule, disagreements);
        }
    }

    /** roundRules 的空安全只读视图（比对用） */
    private record RoundRuleView(Integer stageType, Integer roundNum,
                                 com.scoring.backend.domain.dto.CreateTournamentReq.RuleConfig rule) {
    }

    private static List<RoundRuleView> wrapRoundRules(List<com.scoring.backend.domain.dto.CreateTournamentReq.RoundRuleConfig> rules) {
        List<RoundRuleView> out = new ArrayList<>();
        if (rules != null) {
            for (com.scoring.backend.domain.dto.CreateTournamentReq.RoundRuleConfig rr : rules) {
                if (rr != null) {
                    out.add(new RoundRuleView(rr.getStageType(), rr.getRoundNum(), rr.getRule()));
                }
            }
        }
        return out;
    }

    /** rule 为 raw object（无 confidence 包装）：分歧仅记录，不降置信 */
    private void compareRuleObjects(String path,
                                    com.scoring.backend.domain.dto.CreateTournamentReq.RuleConfig g,
                                    com.scoring.backend.domain.dto.CreateTournamentReq.RuleConfig d,
                                    List<Draft.Disagreement> disagreements) {
        if (g == null && d == null) {
            return;
        }
        if (g == null || d == null) {
            addDisagreement(disagreements, path, g == null ? null : "有值", d == null ? null : "有值");
            return;
        }
        checkRuleField(path + ".bestOf", g.getBestOf(), d.getBestOf(), disagreements);
        checkRuleField(path + ".gamesToWin", g.getGamesToWin(), d.getGamesToWin(), disagreements);
        checkRuleField(path + ".pointsToWin", g.getPointsToWin(), d.getPointsToWin(), disagreements);
        checkRuleField(path + ".decidingPointsToWin", g.getDecidingPointsToWin(), d.getDecidingPointsToWin(), disagreements);
        checkRuleField(path + ".enableDeuce", g.getEnableDeuce(), d.getEnableDeuce(), disagreements);
        checkRuleField(path + ".capPoint", g.getCapPoint(), d.getCapPoint(), disagreements);
        checkRuleField(path + ".forceFullGames", g.getForceFullGames(), d.getForceFullGames(), disagreements);
    }

    private void checkRuleField(String path, Object g, Object d, List<Draft.Disagreement> disagreements) {
        if (!sameValue(g, d)) {
            addDisagreement(disagreements, path, g, d);
        }
    }

    /** 名册交叉：实体按归一化名配对到草稿下标，成员按下标配对，逐字段归一化比对 */
    private void crossCheckRoster(boolean formA, Object glmResp, Object dsResp,
                                  Map<String, List<Integer>> entityIndex,
                                  List<Draft.Disagreement> disagreements, Set<String> downgrades) {
        Map<String, SegmentJson.DivisionEntry> gDiv = new HashMap<>();
        Map<String, SegmentJson.DivisionEntry> dDiv = new HashMap<>();
        Map<String, SegmentJson.TeamEntry> gTeam = new HashMap<>();
        Map<String, SegmentJson.TeamEntry> dTeam = new HashMap<>();
        if (formA) {
            for (SegmentJson.DivisionEntry e : ((SegmentJson.RosterFormA) glmResp).divisions) {
                gDiv.put(normalize(e.name), e);
            }
            for (SegmentJson.DivisionEntry e : ((SegmentJson.RosterFormA) dsResp).divisions) {
                dDiv.put(normalize(e.name), e);
            }
        } else {
            for (SegmentJson.TeamEntry e : ((SegmentJson.RosterFormB) glmResp).teams) {
                gTeam.put(normalize(e.name), e);
            }
            for (SegmentJson.TeamEntry e : ((SegmentJson.RosterFormB) dsResp).teams) {
                dTeam.put(normalize(e.name), e);
            }
        }
        for (Map.Entry<String, List<Integer>> en : entityIndex.entrySet()) {
            String norm = en.getKey();
            // 同名实体（多值时）无法按名与名册条目一一配对 ⇒ 跳过交叉，避免把两侧同名条目错配成噪声分歧；
            // 归属阶段已按「宁可不归」记 failures。
            if (en.getValue().size() != 1) {
                continue;
            }
            int idx = en.getValue().get(0);
            if (formA) {
                SegmentJson.DivisionEntry g = gDiv.get(norm);
                SegmentJson.DivisionEntry d = dDiv.get(norm);
                if (g == null && d == null) {
                    continue;
                }
                List<Draft.PlayerDraft> gm = g == null ? List.of() : g.players;
                List<Draft.PlayerDraft> dm = d == null ? List.of() : d.players;
                if (g == null || d == null) {
                    if ((g == null ? dm : gm).isEmpty()) {
                        continue; // 单侧缺席且存在侧为空名单 ⇒ 纯噪声，不登记
                    }
                    addDisagreement(disagreements, "divisions[" + idx + "].players",
                            g == null ? null : "共" + gm.size() + "个参赛方", d == null ? null : "共" + dm.size() + "个参赛方");
                    continue;
                }
                int n = Math.min(gm.size(), dm.size());
                for (int j = 0; j < n; j++) {
                    String pp = "divisions[" + idx + "].players[" + j + "]";
                    crossCheckWrapped(pp + ".name", gm.get(j).getName(), dm.get(j).getName(), disagreements, downgrades);
                    crossCheckWrapped(pp + ".seed", gm.get(j).getSeed(), dm.get(j).getSeed(), disagreements, downgrades);
                    List<String> gMembers = gm.get(j).getMembers() == null ? List.of() : gm.get(j).getMembers();
                    List<String> dMembers = dm.get(j).getMembers() == null ? List.of() : dm.get(j).getMembers();
                    for (int k = 0; k < Math.min(gMembers.size(), dMembers.size()); k++) {
                        if (!sameValue(gMembers.get(k), dMembers.get(k))) {
                            addDisagreement(disagreements, pp + ".members[" + k + "]", gMembers.get(k), dMembers.get(k));
                        }
                    }
                    rosterSizeDisagreement(pp + ".members", gMembers.size(), dMembers.size(), disagreements);
                }
                rosterSizeDisagreement("divisions[" + idx + "].players", gm.size(), dm.size(), disagreements);
            } else {
                SegmentJson.TeamEntry g = gTeam.get(norm);
                SegmentJson.TeamEntry d = dTeam.get(norm);
                if (g == null && d == null) {
                    continue;
                }
                List<Draft.TeamMemberDraft> gm = g == null ? List.of() : g.members;
                List<Draft.TeamMemberDraft> dm = d == null ? List.of() : d.members;
                if (g == null || d == null) {
                    if ((g == null ? dm : gm).isEmpty()) {
                        continue; // 单侧缺席且存在侧为空名单 ⇒ 纯噪声，不登记
                    }
                    addDisagreement(disagreements, "teams[" + idx + "].members",
                            g == null ? null : "共" + gm.size() + "名成员", d == null ? null : "共" + dm.size() + "名成员");
                    continue;
                }
                int n = Math.min(gm.size(), dm.size());
                for (int j = 0; j < n; j++) {
                    String mp = "teams[" + idx + "].members[" + j + "]";
                    crossCheckWrapped(mp + ".name", gm.get(j).getName(), dm.get(j).getName(), disagreements, downgrades);
                    crossCheckWrapped(mp + ".jerseyNumber", gm.get(j).getJerseyNumber(), dm.get(j).getJerseyNumber(), disagreements, downgrades);
                    crossCheckWrapped(mp + ".libero", gm.get(j).getLibero(), dm.get(j).getLibero(), disagreements, downgrades);
                    crossCheckWrapped(mp + ".captain", gm.get(j).getCaptain(), dm.get(j).getCaptain(), disagreements, downgrades);
                }
                rosterSizeDisagreement("teams[" + idx + "].members", gm.size(), dm.size(), disagreements);
            }
        }
    }

    private void rosterSizeDisagreement(String path, int gSize, int dSize, List<Draft.Disagreement> disagreements) {
        if (gSize != dSize) {
            addDisagreement(disagreements, path, "共" + gSize + "条", "共" + dSize + "条");
        }
    }

    // ---------- e. 置信合成 ----------

    /**
     * §2 语义收口：value 为空或（自有证据字段）证据为空 ⇒ 三元组全置 null（宁 null 勿猜，
     * 记 failures 供复核页补录）；否则 confidence = 分歧/锚定/校验命中过该路径 ⇒ low，否则 high。
     * 继承字段（seed/jerseyNumber/libero/captain、ruleMapping 子字段）不落自有 evidence，
     * 配对与锚定由校验器经借用证据完成（Schema §2 evidence 继承）。
     */
    private void synthesize(Draft draft, boolean formA, Set<String> downgrades, List<String> failures) {
        // 羽毛球（sportType=0）无球衣号码概念：号码属模型幻觉高发字段，合成期确定性置空
        //（与 DraftValidator 的 badminton-jersey warning 同口径；排球 sportType=1 不受影响）
        boolean badminton = Integer.valueOf(0).equals(wrappedValue(draft.getSportType()));
        synthOwn(draft.getSportType(), "sportType", downgrades, failures);
        synthOwn(draft.getParticipantType(), "participantType", downgrades, failures);
        if (draft.getTournament() != null) {
            synthOwn(draft.getTournament().getName(), "tournament.name", downgrades, failures);
            synthOwn(draft.getTournament().getLocation(), "tournament.location", downgrades, failures);
        }
        if (formA && draft.getDivisions() != null) {
            for (int i = 0; i < draft.getDivisions().size(); i++) {
                Draft.DivisionDraft div = draft.getDivisions().get(i);
                String dp = "divisions[" + i + "]";
                synthOwn(div.getName(), dp + ".name", downgrades, failures);
                synthOwn(div.getPlayerCount(), dp + ".playerCount", downgrades, failures);
                synthOwn(div.getDrawMode(), dp + ".drawMode", downgrades, failures);
                synthOwn(div.getGroups(), dp + ".groups", downgrades, failures);
                if (div.getPlayers() != null) {
                    for (int j = 0; j < div.getPlayers().size(); j++) {
                        Draft.PlayerDraft p = div.getPlayers().get(j);
                        String pp = dp + ".players[" + j + "]";
                        synthOwn(p.getName(), pp + ".name", downgrades, failures);
                        synthInherited(p.getSeed(), evidenceOf(p.getName()), pp + ".seed", downgrades, failures);
                    }
                }
                synthRuleMapping(dp + ".ruleMapping", div.getRuleMapping(), downgrades, failures);
            }
        } else if (!formA) {
            if (draft.getTeams() != null) {
                for (int i = 0; i < draft.getTeams().size(); i++) {
                    Draft.TeamDraft team = draft.getTeams().get(i);
                    String tp = "teams[" + i + "]";
                    synthOwn(team.getName(), tp + ".name", downgrades, failures);
                    synthInherited(team.getSeed(), evidenceOf(team.getName()), tp + ".seed", downgrades, failures);
                    if (team.getMembers() != null) {
                        for (int j = 0; j < team.getMembers().size(); j++) {
                            Draft.TeamMemberDraft m = team.getMembers().get(j);
                            String mp = tp + ".members[" + j + "]";
                            synthOwn(m.getName(), mp + ".name", downgrades, failures);
                            List<Draft.Evidence> nameEv = evidenceOf(m.getName());
                            if (badminton && m.getJerseyNumber() != null) {
                                // 置 null 后走既有 synth 空值路径：value/confidence/evidence 一并清空
                                m.getJerseyNumber().setValue(null);
                            }
                            synthInherited(m.getJerseyNumber(), nameEv, mp + ".jerseyNumber", downgrades, failures);
                            synthInherited(m.getLibero(), nameEv, mp + ".libero", downgrades, failures);
                            synthInherited(m.getCaptain(), nameEv, mp + ".captain", downgrades, failures);
                        }
                    }
                }
            }
            synthOwn(draft.getDrawMode(), "drawMode", downgrades, failures);
            synthOwn(draft.getGroups(), "groups", downgrades, failures);
            synthRuleMapping("ruleMapping", draft.getRuleMapping(), downgrades, failures);
        }
    }

    /** 自有证据字段收口 */
    private void synthOwn(Draft.Wrapped<?> w, String path, Set<String> downgrades, List<String> failures) {
        synth(w, evidenceOf(w), path, false, true, downgrades, failures);
    }

    /** 继承字段收口：借用来源 evidence（name / ruleMapping 级），不落自有 evidence */
    private void synthInherited(Draft.Wrapped<?> w, List<Draft.Evidence> inherited, String path,
                                Set<String> downgrades, List<String> failures) {
        synth(w, inherited, path, false, false, downgrades, failures);
    }

    /** ruleMapping 子字段收口：共用 ruleMapping 级 evidence；整块锚定未命中 ⇒ 全部 low */
    private void synthRuleMapping(String rmPath, Draft.RuleMappingDraft rm,
                                  Set<String> downgrades, List<String> failures) {
        if (rm == null) {
            return;
        }
        List<Draft.Evidence> shared = rm.getEvidence();
        boolean rmLow = downgrades.contains(rmPath) || downgrades.contains(rmPath + ".evidence");
        synth(rm.getTournamentType(), shared, rmPath + ".tournamentType", rmLow, false, downgrades, failures);
        synth(rm.getKnockoutSlots(), shared, rmPath + ".knockoutSlots", rmLow, false, downgrades, failures);
        synth(rm.getKnockoutRounds(), shared, rmPath + ".knockoutRounds", rmLow, false, downgrades, failures);
        synth(rm.getQualifiersPerGroup(), shared, rmPath + ".qualifiersPerGroup", rmLow, false, downgrades, failures);
        synth(rm.getRoundRobinRounds(), shared, rmPath + ".roundRobinRounds", rmLow, false, downgrades, failures);
        synth(rm.getRankingPriorities(), shared, rmPath + ".rankingPriorities", rmLow, false, downgrades, failures);
        synth(rm.getThirdPlaceEnabled(), shared, rmPath + ".thirdPlaceEnabled", rmLow, false, downgrades, failures);
        synth(rm.getDrawMode(), shared, rmPath + ".drawMode", rmLow, false, downgrades, failures);
        synth(rm.getGroups(), shared, rmPath + ".groups", rmLow, false, downgrades, failures);
    }

    private void synth(Draft.Wrapped<?> w, List<Draft.Evidence> ev, String path, boolean forceLow,
                       boolean keepOwnEvidence, Set<String> downgrades, List<String> failures) {
        if (w == null) {
            return;
        }
        boolean evOk = ev != null && !ev.isEmpty();
        if (w.getValue() == null || !evOk) {
            if (w.getValue() != null) {
                failures.add("字段缺 evidence 已置空转人工补录：" + path + "（值=" + w.getValue() + "）");
            }
            w.setValue(null);
            w.setConfidence(null);
            w.setEvidence(null);
            return;
        }
        w.setConfidence(forceLow || downgrades.contains(path) ? "low" : "high");
        if (!keepOwnEvidence) {
            w.setEvidence(null); // 继承语义（§7.2 示例：子字段不落 evidence）
        }
    }

    // ---------- stats ----------

    private ExtractionResult finish(Draft draft, List<Draft.Disagreement> disagreements, List<String> failures) {
        int[] counts = new int[2]; // [low, null]
        java.util.function.Consumer<Draft.Wrapped<?>> count = w -> {
            if (w == null) {
                return;
            }
            if ("low".equals(w.getConfidence())) {
                counts[0]++;
            } else if (w.getConfidence() == null) {
                counts[1]++;
            }
        };
        count.accept(draft.getSportType());
        count.accept(draft.getParticipantType());
        if (draft.getTournament() != null) {
            count.accept(draft.getTournament().getName());
            count.accept(draft.getTournament().getLocation());
        }
        if (draft.getDivisions() != null) {
            for (Draft.DivisionDraft div : draft.getDivisions()) {
                count.accept(div.getName());
                count.accept(div.getPlayerCount());
                count.accept(div.getDrawMode());
                count.accept(div.getGroups());
                if (div.getPlayers() != null) {
                    for (Draft.PlayerDraft p : div.getPlayers()) {
                        count.accept(p.getName());
                        count.accept(p.getSeed());
                    }
                }
                countRuleMapping(div.getRuleMapping(), count);
            }
        }
        if (draft.getTeams() != null) {
            for (Draft.TeamDraft team : draft.getTeams()) {
                count.accept(team.getName());
                count.accept(team.getSeed());
                if (team.getMembers() != null) {
                    for (Draft.TeamMemberDraft m : team.getMembers()) {
                        count.accept(m.getName());
                        count.accept(m.getJerseyNumber());
                        count.accept(m.getLibero());
                        count.accept(m.getCaptain());
                    }
                }
            }
        }
        count.accept(draft.getDrawMode());
        count.accept(draft.getGroups());
        countRuleMapping(draft.getRuleMapping(), count);

        Draft.CrossCheck crossCheck = new Draft.CrossCheck();
        crossCheck.setDisagreements(new ArrayList<>(disagreements));
        draft.setCrossCheck(crossCheck);
        Draft.Stats stats = new Draft.Stats();
        stats.setLowConfidenceCount(counts[0]);
        stats.setNullCount(counts[1]);
        stats.setDisagreementCount(disagreements.size());
        draft.setStats(stats);
        return new ExtractionResult(draft, failures);
    }

    private void countRuleMapping(Draft.RuleMappingDraft rm, java.util.function.Consumer<Draft.Wrapped<?>> count) {
        if (rm == null) {
            return;
        }
        count.accept(rm.getTournamentType());
        count.accept(rm.getKnockoutSlots());
        count.accept(rm.getKnockoutRounds());
        count.accept(rm.getQualifiersPerGroup());
        count.accept(rm.getRoundRobinRounds());
        count.accept(rm.getRankingPriorities());
        count.accept(rm.getThirdPlaceEnabled());
        count.accept(rm.getDrawMode());
        count.accept(rm.getGroups());
    }

    // ---------- 小工具 ----------

    private Draft.Meta buildMeta(ParsedDocument doc) {
        Draft.Meta meta = new Draft.Meta();
        meta.setDocType(doc.getDocType().name());
        meta.setFileName(doc.getFileName());
        meta.setFileHash(doc.getFileHash());
        meta.setPageCount(doc.getPageCount());
        // 多文件：逐文件明细（Schema §3/§5.1 规则 5）；单文件 files 为空列表保持既有输出形状
        if (doc.getFiles() != null && !doc.getFiles().isEmpty()) {
            List<Draft.FileMeta> files = new ArrayList<>();
            for (ParsedDocument.FileInfo info : doc.getFiles()) {
                Draft.FileMeta fm = new Draft.FileMeta();
                fm.setFileName(info.getFileName());
                fm.setDocType(info.getDocType().name());
                fm.setPageCount(info.getPageCount());
                fm.setFileHash(info.getFileHash());
                files.add(fm);
            }
            meta.setFiles(files);
        }
        return meta;
    }

    /** 排球强制团体（Schema §1 规则 1，确定性纠偏；证据借 sportType 的） */
    private Draft.Wrapped<Integer> forceTeamIfVolleyball(Draft.Wrapped<Integer> participantType,
                                                         Draft.Wrapped<Integer> sportType) {
        Integer sport = wrappedValue(sportType);
        if (sport == null || sport != 1) {
            return participantType;
        }
        if (participantType == null) {
            participantType = new Draft.Wrapped<>();
            participantType.setEvidence(sportType.getEvidence());
        }
        participantType.setValue(1);
        return participantType;
    }

    private static <T> Draft.Wrapped<T> stripConfidence(Draft.Wrapped<T> w) {
        if (w != null) {
            w.setConfidence(null); // 置信由校验层合成，禁止模型自报（Schema §2）
            if (w.getValue() instanceof String s) {
                w.setValue((T) s.trim());
            }
        }
        return w;
    }

    private static Draft.TournamentBlock stripTournament(Draft.TournamentBlock t) {
        if (t == null) {
            return null;
        }
        t.setName(stripConfidence(t.getName()));
        t.setLocation(stripConfidence(t.getLocation()));
        return t;
    }

    /**
     * 实体名归一化索引：一个归一化名可对应多个骨架下标（同名两队/两组）。
     * 旧实现 {@code putIfAbsent} 只保留首下标 ⇒ 同名第二实体永远命中不到、名册被灌进第一实体。
     */
    private static void indexEntities(Map<String, List<Integer>> entityIndex, int size,
                                      java.util.function.IntFunction<String> nameOf) {
        for (int i = 0; i < size; i++) {
            String name = nameOf.apply(i);
            if (name != null && !name.isBlank()) {
                entityIndex.computeIfAbsent(normalize(name), k -> new ArrayList<>()).add(i);
            }
        }
    }

    private static List<String> entityDisplayNames(Map<String, List<Integer>> entityIndex, List<?> entities) {
        List<String> names = new ArrayList<>();
        entities.forEach(e -> {
            String n = e instanceof Draft.DivisionDraft d ? wrappedValue(d.getName())
                    : e instanceof Draft.TeamDraft t ? wrappedValue(t.getName()) : null;
            if (n != null && !n.isBlank()) {
                names.add(n);
            }
        });
        if (names.isEmpty()) {
            names.addAll(entityIndex.keySet());
        }
        return names;
    }

    private static String displayName(Draft.Wrapped<String> w) {
        String v = wrappedValue(w);
        return v == null || v.isBlank() ? "未命名" : v;
    }

    private static String firstQuote(List<Draft.Evidence> evidence, String fallback) {
        if (evidence != null && !evidence.isEmpty() && evidence.get(0) != null
                && evidence.get(0).getQuote() != null) {
            return evidence.get(0).getQuote();
        }
        return fallback;
    }

    private static boolean containsRelay(ParsedDocument doc) {
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (u.getText() == null) {
                continue;
            }
            for (String k : RELAY_KEYWORDS) {
                if (u.getText().contains(k)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<Draft.Evidence> evidenceOf(Draft.Wrapped<?> w) {
        return w == null ? null : w.getEvidence();
    }

    private static String normalize(String s) {
        return DraftValidator.normalize(s == null ? "" : s);
    }

    private static <T> T wrappedValue(Draft.Wrapped<T> w) {
        return w == null ? null : w.getValue();
    }
}
