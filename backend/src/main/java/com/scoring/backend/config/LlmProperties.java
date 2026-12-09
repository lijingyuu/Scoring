package com.scoring.backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 导入 LLM 配置（角色槽位 + 厂家预设池，2026-11-18 多厂家重构）。
 * 只做配置载体与槽位解析，不发任何网络调用；api-key 一律走环境变量占位，不入库不入 git。
 *
 * <p>设计（替代原 glm.* 与 ds.* 固定双厂商块）：</p>
 * <ul>
 *   <li>{@code providers}：厂家预设池，key = profile 名（glm / qwen / deepseek…）。
 *       新增/切换厂家零代码——yml 加一个 profile 或改一个槽位值即可；</li>
 *   <li>{@code primary}：主力槽位，勘探/规则映射/名册抽取走该 profile（默认 glm）；</li>
 *   <li>{@code crosscheck}：交叉槽位，同 prompt 同 schema 的交叉校验走该 profile
 *       （默认 deepseek）；特殊值 {@code none} = 跳过全部交叉调用（置信合成仍走规则校验+锚定）；</li>
 *   <li>传输层参数（timeout/retry/maxTokens/temperature）保留全局默认，
 *       profile 内同名属性非空时覆盖全局（缺省继承）。</li>
 * </ul>
 * <p>历史兼容：DB 列 model_gl/model_ds 与草稿 schema disagreements[].glm/ds 键名不改，
 * 语义=主力值/交叉值（见 TournamentImportJob、Draft.Disagreement Javadoc）。
 * 见 docs/plans/AI建赛-LLM选型spike.md §五。</p>
 */
@ConfigurationProperties(prefix = "llm")
public class LlmProperties {

    /** 厂家预设池：profile 名 → 接入配置（yml llm.providers.*） */
    private Map<String, Provider> providers = new LinkedHashMap<>();

    /** 主力槽位：勘探/规则映射/名册抽取走该 profile，默认 glm */
    private String primary = "glm";

    /** 交叉槽位：交叉校验走该 profile；特殊值 "none" = 跳过全部交叉调用，默认 deepseek */
    private String crosscheck = "deepseek";

    private final Quota quota = new Quota();

    /**
     * 单任务 LLM 调用上限（主力 + 交叉、含抽取级重试，全部计数），默认 100。
     * 旧默认 40 是单文件时代假设；多文件（规程 PDF + 名册 XLSX）下每个 sheet 都是一次名册分片
     * 调用，再乘交叉模型，14 队合法导入就能吃到 40+ 次。调高默认以免把合法任务误判 FAILED(LLM_QUOTA)；
     * 熔断防 runaway 的语义保留（超限仍整单中止）。
     */
    private Integer maxCallsPerJob = 100;

    /**
     * LLM 分片并行度（性能方案 b，yml {@code llm.roster-parallelism}），默认 null = <b>串行</b>
     * （由 {@code ExtractionOrchestrator.DEFAULT_ROSTER_PARALLELISM} 决定，行为与并行改造之前逐字一致）。
     *
     * <p><b>现 govern 三个阶段</b>：① 勘探分片（长文档逐片勘探——单片 ~287s，串行时 16 片≈76min，
     * 是批量泛化吞吐量的关键瓶颈）；② 名册分片；③ 形态 A 逐组规则映射。三阶段均为
     * 「跨分片并行发起 LLM 调用 + 按分片/下标序串行归并」：墙钟约按并行度线性下降，
     * 归并结果、骨架与成员顺序、failures/disagreements 顺序与调用总数与串行完全相同（已由回归用例锁定）。
     * 生效值上限 6（{@code ExtractionOrchestrator.MAX_ROSTER_PARALLELISM}），{@code <1} 视为未配置。
     * 总并发另受过 {@code llm.max-concurrent-calls}（跨 job 进程内 Semaphore）夹住，本旋钮只决定单 job 内的发起度。
     * 建议先以 {@code 4} 观察中转端点的 429/超时率再长期开启。</p>
     */
    private Integer rosterParallelism;

    /**
     * 任务级传输参数覆盖（job6 B2，yml {@code llm.tasks.<任务名>.*}）：目前支持
     * {@code rule-mapping}（规则映射非流式长生成实测最慢，需比全局更宽的 timeout 与更少的重试次数）
     * 与 {@code recon}（勘探/分片勘探，job24：GLM 慢时段单次 ~287s 超全局 180s）。
     * 优先级：任务级 &gt; profile 级同名属性 &gt; 全局默认；未配置的任务名不覆盖任何东西
     * （其他任务行为完全不变）。
     */
    private Map<String, Task> tasks = new LinkedHashMap<>();

    /**
     * 调试落盘开关（job6 C，默认关）：开启后把<b>截断后</b>的 prompt/response 逐次写入
     * {@link #debugDumpDir}（默认 target/llm-debug，已在 .gitignore 内）。
     * INFO 日志永不打完整 prompt/response，完整体只在这个显式开关下落盘。
     */
    private boolean debugDump = false;

    /** 调试落盘目录（仅 {@link #debugDump} 为 true 时使用） */
    private String debugDumpDir = "target/llm-debug";

    // ===== 传输层客户端行为全局默认（profile 级同名属性非空时覆盖；T9 语义不变） =====
    /** 单次 HTTP 调用连接/读取超时（毫秒），默认 60s */
    // 非流式响应下 readTimeout = 服务端整段生成时间（thinking+长文档抽取可达数分钟），
    // 60s 实测必超时（2026-11-17 首测事故）；默认 180s，profile 级可覆盖
    private Integer timeoutMillis = 180000;
    /** 失败重试次数（不含首次），默认 2，仅对 5xx/超时/IO 重试 */
    private Integer retryAttempts = 2;
    /** 首次重试退避毫秒数，指数退避倍数为 4（默认 1s → 4s） */
    private Integer retryBackoffMillis = 1000;

    /**
     * 429（厂家速率限制）专用的额外重试次数，默认 3（共 1+3 次 HTTP）。
     *
     * <p>429 与普通 {@link #retryAttempts} 计数<b>互相独立</b>：普通重试只管 5xx/超时/IO，
     * 429 走自己的指数退避（{@link #rateLimitBackoffMillis} 倍增 5s→10s→20s + 随机抖动），
     * 响应带 {@code Retry-After} 时优先尊重该值。多 job 并发 × 段内并行会叠加打穿账号限额，
     * 见 2026-11-18 job15/16 事故。</p>
     */
    private Integer rateLimitRetryAttempts = 3;

    /** 429 首次退避毫秒数，指数倍数为 2（默认 5s → 10s → 20s）；仅在没有 Retry-After 时使用 */
    private Integer rateLimitBackoffMillis = 5000;

    /**
     * <b>空内容（0 字符）专用额外重试次数</b>，默认 2（共 1+2 次 HTTP）；{@code <0} 视为 0，0 = 关闭。
     *
     * <p>仅作用于 JSON 模式：思考型厂家（GLM-5.3-Flash 强制 thinking）在 {@code max_tokens} 被推理吃满时
     * 会正常返回 HTTP 200、{@code choices[0].message.content=""}、{@code completion_tokens==max_tokens}，
     * 旧代码把它当合法输出交给 JSON 解析，日志只剩「输出不是合法 JSON：No content to map due to end-of-input」，
     * 真实根因（输出预算耗尽）被伪装成结构问题（2026-11-19 00:15–00:38 复杂文档批次复现）。</p>
     *
     * <p>与 429 同理，本计数<b>独立于</b> {@link #retryAttempts} 与限流计数；重试用同一请求体原样重发
     * （实测同配置重发有概率自愈）。耗尽后不抛异常、原样返回空内容，让上层结构校验仍有机会重试一次。</p>
     */
    private Integer emptyContentRetryAttempts = 2;

    /** 空内容重试首次退避毫秒数，指数倍数为 2（默认 2s → 4s） */
    private Integer emptyContentBackoffMillis = 2000;

    /**
     * {@code reasoning_effort} 透传（{@code max|high|low}）；{@code null}/空白 = <b>不下发</b>，
     * 完全沿用厂家默认（GLM-5.3/5.3-Flash/5.3-FlashX 默认 {@code max}=深度思考，思考不可关，但可用本参数降档）。
     *
     * <p>这是 thinking token 吃满 {@code max_tokens} 的对症旋钮：调小可大幅减少推理 token 占用，
     * 但会改变模型行为，故默认保持关闭，由配置显式开启。</p>
     */
    private String reasoningEffort;

    /**
     * 进程级 LLM 并发调用硬上限（跨 job 全局闸，默认 4；{@code <=0} 视为不限）。
     *
     * <p>{@code LlmChatClient} 单例内以 Semaphore 实现，所有 complete/completeJson 入口
     * acquire、finally release。默认 4 与现网单 job {@code roster-parallelism=4} 兼容，
     * 两个 job 并发时总额被夹到 4，避免叠加打穿厂家限流。Semaphore 只在最外层入口持有一层，
     * 不存在嵌套 acquire。</p>
     */
    private Integer maxConcurrentCalls = 4;
    /**
     * 请求 max_tokens —— <b>输出总量上限（含 thinking 推理 token），不是目标用量</b>。
     *
     * <p>GLM 思考模型不可关思考，{@code completion_tokens = 推理 + 正文}。旧值 8192 在 job8
     * 真实日志中被证实是拦路虎：规则映射两次 attempt 均 {@code completion_tokens=8192} 而
     * 正文 {@code 0 字符}（推理吃满上限 → JSON 截断 → 非法 JSON → 校验失败转人工；耗时
     * 150s+138s，非超时），勘探 attempt1 同样撞 8192 截断后靠重试才过。</p>
     *
     * <p>16384 并未根治：2026-11-19 复杂多形态文档批次 8 次调用 {@code completion_tokens} <b>全部精确 = 16384</b>
     * 且正文 0 字符（同批 640 次非空调用最大只到 15016）⇒ 复杂文档的 thinking 单独就能吃满 16384。
     * 现提至 32768（官方口径 {@code glm-5.3-flash} 默认 65536、上限 131072，见
     * {@code docs.bigmodel.cn/cn/guide/start/concept-param}，32768 仍属保守），profile 级同名属性可覆盖。</p>
     *
     * <p>注意两点：① 抬上限只是推迟撞顶，真正对症的是 {@link #reasoningEffort}（默认不下发＝厂家 {@code max}
     * 深度思考）；② thinking token 变多会拉长真实 HTTP 时间，需与 {@code llm.tasks.*.timeout-millis} 一起复核。
     * 与超时预算的 fit 情况：勘探 &lt; 任务级 360s（{@code llm.tasks.recon.*}，job24 前走全局 180s），
     * 规则映射 &lt; 任务级 300s（{@code llm.tasks.rule-mapping.*}）。</p>
     */
    private Integer maxTokens = 32768;
    /** 抽取类任务低温采样 */
    private Double temperature = 0.1;

    public Map<String, Provider> getProviders() {
        return providers;
    }

    public void setProviders(Map<String, Provider> providers) {
        this.providers = providers;
    }

    public String getPrimary() {
        return primary;
    }

    public void setPrimary(String primary) {
        this.primary = primary;
    }

    public String getCrosscheck() {
        return crosscheck;
    }

    public void setCrosscheck(String crosscheck) {
        this.crosscheck = crosscheck;
    }

    public Quota getQuota() {
        return quota;
    }

    /** 单任务 LLM 调用上限（默认 100；{@code ExtractionOrchestrator} 熔断闸门读此值） */
    public Integer getMaxCallsPerJob() {
        return maxCallsPerJob;
    }

    public void setMaxCallsPerJob(Integer maxCallsPerJob) {
        this.maxCallsPerJob = maxCallsPerJob;
    }

    /** 名册分片并行度（null/非正值 = 串行；{@code ExtractionOrchestrator} 读此值建线程池） */
    public Integer getRosterParallelism() {
        return rosterParallelism;
    }

    public void setRosterParallelism(Integer rosterParallelism) {
        this.rosterParallelism = rosterParallelism;
    }

    public Map<String, Task> getTasks() {
        return tasks;
    }

    public void setTasks(Map<String, Task> tasks) {
        this.tasks = tasks == null ? new LinkedHashMap<>() : tasks;
    }

    /** 调试落盘开关 getter（默认 false；测试一律不启用） */
    public boolean isDebugDump() {
        return debugDump;
    }

    public void setDebugDump(boolean debugDump) {
        this.debugDump = debugDump;
    }

    public String getDebugDumpDir() {
        return debugDumpDir;
    }

    public void setDebugDumpDir(String debugDumpDir) {
        this.debugDumpDir = debugDumpDir;
    }

    /** 按任务名查覆盖配置（key 自动补 kebab-case）；未配置返回 null */
    public Task task(String name) {
        if (name == null || tasks.isEmpty()) {
            return null;
        }
        String key = name.trim();
        Task task = tasks.get(key);
        return task != null ? task : tasks.get(camelOf(key));
    }

    /** {@code rule-mapping} → {@code ruleMapping}（yml 两种写法都能绑上 Map key，做一层互补查找） */
    private static String camelOf(String kebab) {
        int idx = kebab.indexOf('-');
        if (idx < 0) {
            return kebab;
        }
        return kebab.substring(0, idx) + Character.toUpperCase(kebab.charAt(idx + 1))
                + (idx + 2 < kebab.length() ? kebab.substring(idx + 2) : "");
    }

    // ===== 槽位解析 =====

    /** 主力槽位对应的接入配置；槽位指向未知 profile 名时抛 IllegalArgumentException（配置错误应尽早暴露） */
    public Provider getPrimaryProvider() {
        return requireProfile(primary);
    }

    /**
     * 交叉槽位对应的接入配置；{@code crosscheck=none} 时返回 null（跳过全部交叉调用），
     * 槽位指向未知 profile 名时抛 IllegalArgumentException。
     */
    public Provider getCrossCheckProvider() {
        if (!isCrossCheckEnabled()) {
            return null;
        }
        return requireProfile(crosscheck);
    }

    /** 交叉是否启用：crosscheck 未设为 "none"（忽略大小写与首尾空白）即为启用 */
    public boolean isCrossCheckEnabled() {
        return crosscheck != null && !"none".equalsIgnoreCase(crosscheck.trim());
    }

    /** 按 profile 名查预设池；未知名字抛 IllegalArgumentException（带已配置清单，明确报错） */
    public Provider requireProfile(String name) {
        Provider p = name == null ? null : providers.get(name.trim());
        if (p == null) {
            throw new IllegalArgumentException(
                    "未知的 LLM provider profile「" + name + "」，已配置：" + providers.keySet());
        }
        return p;
    }

    // ===== 全局默认参数 =====

    public Integer getTimeoutMillis() {
        return timeoutMillis;
    }

    public void setTimeoutMillis(Integer timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
    }

    public Integer getRetryAttempts() {
        return retryAttempts;
    }

    public void setRetryAttempts(Integer retryAttempts) {
        this.retryAttempts = retryAttempts;
    }

    public Integer getRetryBackoffMillis() {
        return retryBackoffMillis;
    }

    public void setRetryBackoffMillis(Integer retryBackoffMillis) {
        this.retryBackoffMillis = retryBackoffMillis;
    }

    /** 429 专用额外重试次数（默认 3；{@code <0} 视为 0） */
    public Integer getRateLimitRetryAttempts() {
        return rateLimitRetryAttempts;
    }

    public void setRateLimitRetryAttempts(Integer rateLimitRetryAttempts) {
        this.rateLimitRetryAttempts = rateLimitRetryAttempts;
    }

    /** 429 首次退避毫秒数（默认 5000，倍率 2） */
    public Integer getRateLimitBackoffMillis() {
        return rateLimitBackoffMillis;
    }

    public void setRateLimitBackoffMillis(Integer rateLimitBackoffMillis) {
        this.rateLimitBackoffMillis = rateLimitBackoffMillis;
    }

    /** 空内容（0 字符）专用额外重试次数（默认 2；{@code <0} 视为 0；0 = 关闭） */
    public Integer getEmptyContentRetryAttempts() {
        return emptyContentRetryAttempts;
    }

    public void setEmptyContentRetryAttempts(Integer emptyContentRetryAttempts) {
        this.emptyContentRetryAttempts = emptyContentRetryAttempts;
    }

    /** 空内容重试首次退避毫秒数（默认 2000，倍率 2） */
    public Integer getEmptyContentBackoffMillis() {
        return emptyContentBackoffMillis;
    }

    public void setEmptyContentBackoffMillis(Integer emptyContentBackoffMillis) {
        this.emptyContentBackoffMillis = emptyContentBackoffMillis;
    }

    /** {@code reasoning_effort}（{@code max|high|low}）；{@code null}/空白 = 不下发，沿用厂家默认 */
    public String getReasoningEffort() {
        return reasoningEffort;
    }

    public void setReasoningEffort(String reasoningEffort) {
        this.reasoningEffort = reasoningEffort;
    }

    /** 跨 job 全局并发调用上限（默认 4；{@code <=0} = 不限） */
    public Integer getMaxConcurrentCalls() {
        return maxConcurrentCalls;
    }

    public void setMaxConcurrentCalls(Integer maxConcurrentCalls) {
        this.maxConcurrentCalls = maxConcurrentCalls;
    }

    public Integer getMaxTokens() {
        return maxTokens;
    }

    public void setMaxTokens(Integer maxTokens) {
        this.maxTokens = maxTokens;
    }

    public Double getTemperature() {
        return temperature;
    }

    public void setTemperature(Double temperature) {
        this.temperature = temperature;
    }

    /**
     * 单个任务的传输参数覆盖：两个字段均为 {@code null} 时等价于不覆盖（继承 profile/全局）。
     * 只开放 timeout/retry：max_tokens/temperature 会影响输出内容，不得按任务静默改。
     */
    public static class Task {

        private Integer timeoutMillis;
        private Integer retryAttempts;

        public Integer getTimeoutMillis() {
            return timeoutMillis;
        }

        public void setTimeoutMillis(Integer timeoutMillis) {
            this.timeoutMillis = timeoutMillis;
        }

        public Integer getRetryAttempts() {
            return retryAttempts;
        }

        public void setRetryAttempts(Integer retryAttempts) {
            this.retryAttempts = retryAttempts;
        }
    }

    /**
     * 厂家预设池中的一个接入项（profile）：api-key / base-url / model 三要素 +
     * 可覆盖的传输层参数（null = 继承全局默认）。
     */
    public static class Provider {

        private String apiKey;
        private String baseUrl;
        private String model;

        /** 覆盖全局 timeout-millis；null 继承 */
        private Integer timeoutMillis;
        /** 覆盖全局 retry-attempts；null 继承 */
        private Integer retryAttempts;
        /** 覆盖全局 retry-backoff-millis；null 继承 */
        private Integer retryBackoffMillis;
        /** 覆盖全局 max-tokens；null 继承 */
        private Integer maxTokens;
        /** 覆盖全局 temperature；null 继承 */
        private Double temperature;

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public Integer getTimeoutMillis() {
            return timeoutMillis;
        }

        public void setTimeoutMillis(Integer timeoutMillis) {
            this.timeoutMillis = timeoutMillis;
        }

        public Integer getRetryAttempts() {
            return retryAttempts;
        }

        public void setRetryAttempts(Integer retryAttempts) {
            this.retryAttempts = retryAttempts;
        }

        public Integer getRetryBackoffMillis() {
            return retryBackoffMillis;
        }

        public void setRetryBackoffMillis(Integer retryBackoffMillis) {
            this.retryBackoffMillis = retryBackoffMillis;
        }

        public Integer getMaxTokens() {
            return maxTokens;
        }

        public void setMaxTokens(Integer maxTokens) {
            this.maxTokens = maxTokens;
        }

        public Double getTemperature() {
            return temperature;
        }

        public void setTemperature(Double temperature) {
            this.temperature = temperature;
        }

        /** api-key/base-url/model 是否齐备（未配置时导入功能应整体降级关闭） */
        public boolean isConfigured() {
            return apiKey != null && !apiKey.isBlank()
                    && baseUrl != null && !baseUrl.isBlank()
                    && model != null && !model.isBlank();
        }
    }

    /**
     * 配额：每用户每日 5 次解析、单文件 ≤20MB / PDF ≤120 页（§7；2026-11-19 产品决策页数默认 60→120）。
     *
     * <p>{@code maxFileMb} / {@code maxPages} 已接线到上传校验与
     * {@code DocumentParseService.parse(byte[], String, ParseOptions)}（job25/26：旧实现产品路径
     * 硬编码 {@code ParseOptions.defaults()} 的 60 页 / 20MB，yml 与 {@code LLM_QUOTA_MAXPAGES}
     * 均无效）。本类字段默认 20/120 即产品兜底口径；解析层 {@code MAX_PDF_PAGES=60} 硬兜底仅供
     * {@code ParseOptions.defaults()} 回退，产品路径走 configured(quota) 不触及。</p>
     */
    public static class Quota {

        private Integer dailyParsePerUser = 5;
        /**
         * 全局每日任务上限（全体用户合计，默认 100）：防开放注册下注册无限账号绕过每用户配额
         * 无限消耗 LLM；{@code null} 或 {@code <=0} 表示不限制。
         */
        private Integer dailyGlobalJobs = 100;
        private Integer maxFileMb = 20;
        private Integer maxPages = 120;

        public Integer getDailyParsePerUser() {
            return dailyParsePerUser;
        }

        public void setDailyParsePerUser(Integer dailyParsePerUser) {
            this.dailyParsePerUser = dailyParsePerUser;
        }

        public Integer getDailyGlobalJobs() {
            return dailyGlobalJobs;
        }

        public void setDailyGlobalJobs(Integer dailyGlobalJobs) {
            this.dailyGlobalJobs = dailyGlobalJobs;
        }

        public Integer getMaxFileMb() {
            return maxFileMb;
        }

        public void setMaxFileMb(Integer maxFileMb) {
            this.maxFileMb = maxFileMb;
        }

        public Integer getMaxPages() {
            return maxPages;
        }

        public void setMaxPages(Integer maxPages) {
            this.maxPages = maxPages;
        }
    }
}
