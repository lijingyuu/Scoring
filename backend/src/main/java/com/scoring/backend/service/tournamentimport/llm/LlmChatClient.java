package com.scoring.backend.service.tournamentimport.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.config.LlmProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * LLM 传输客户端（OpenAI 兼容 chat/completions），按「厂家预设池」的 profile 名调用。
 * 只做传输与重试，不含任何提示词/schema 业务：
 * <ul>
 *   <li>POST {baseUrl}/chat/completions，Authorization: Bearer {apiKey}；</li>
 *   <li>JSON 模式：response_format={"type":"json_object"}（各厂家均为非严格约束解码，
 *       schema 校验/重试管线归解析层，见 spike §三.3）；</li>
 *   <li>超时默认 180s、失败重试 2 次（指数退避 1s→4s，倍率 4），
 *       仅对 5xx / 超时 / IO 异常重试；4xx 不重试直接抛 {@link LlmClientException}（带状态码）；</li>
 *   <li><b>429 独立熔断线</b>：厂家速率限制走单独计数（默认 3 次，退避 5s→10s→20s + 抖动），
 *       响应带 {@code Retry-After} 时优先尊重；与普通 retry 计数互不消耗；</li>
 *   <li><b>空内容（0 字符）独立重试线</b>：JSON 模式下 {@code choices[0].message.content} 为空白时
 *       视为可重试（默认 {@code llm.empty-content-retry-attempts=2}，退避 2s→4s，倍率 2），
 *       同样不消耗普通 retry / 429 配额；耗尽后<b>原样返回空正文</b>（不抛异常），保留上层
 *       结构校验重试自愈的机会，同时打 WARN/ERROR 记录 {@code completion_tokens}/{@code max_tokens}/
 *       {@code finish_reason}/{@code reasoning_chars} 根因签名（思考模型 thinking 吃满输出预算的现场）；</li>
 *   <li><b>跨 job 全局并发闸</b>：单例 Semaphore（默认 4，{@code <=0} 不限），
 *       complete/completeJson 最外层 acquire、finally release，防多 job 叠加打穿限额；</li>
 *   <li>以上参数及 max_tokens/temperature 均可被 profile 级同名属性覆盖（缺省继承全局）；
 *       {@code llm.reasoning-effort}（{@code max|high|low}）仅显式配置时下发，默认不改变请求体。</li>
 *   <li>profile 未配置（api-key 空）抛 {@link LlmNotConfiguredException}（消息带 profile 名），
 *       调用方提示「功能未开通」；未知 profile 名抛 {@link LlmClientException}（消息带已配置清单）。</li>
 * </ul>
 * 设计取舍见 git 历史 docs/plans/AI建赛-LLM选型spike.md（含百炼 compatible-mode 端点：base-url 保留路径段 + 斜杠归一化）。
 */
@Component
public class LlmChatClient {

    private static final Logger log = LoggerFactory.getLogger(LlmChatClient.class);

    private static final String CHAT_COMPLETIONS_PATH = "/chat/completions";
    /** 指数退避倍率：默认首退避 1s，第二次 4s */
    private static final int RETRY_BACKOFF_MULTIPLIER = 4;
    /** 429 退避倍率：默认 5s → 10s → 20s */
    private static final int RATE_LIMIT_BACKOFF_MULTIPLIER = 2;
    private static final int ERROR_BODY_SNIPPET_LENGTH = 300;
    /** 调试落盘字段截断长度（仅 {@code llm.debug-dump=true} 时使用） */
    private static final int DEBUG_DUMP_MAX_CHARS = 4000;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final LlmProperties properties;
    /** 按 effective timeout 缓存的 RestClient（RestClient 线程安全，可复用） */
    private final Map<Integer, RestClient> restClientsByTimeout = new ConcurrentHashMap<>();
    /** 调试落盘序号（仅开关开启时递增） */
    private final AtomicInteger dumpSeq = new AtomicInteger();
    /** 跨 job 全局并发闸：null = 不限；非公平/公平均可，这里用公平锁防饿死 */
    private final Semaphore concurrencyGate;

    public LlmChatClient(LlmProperties properties) {
        this.properties = properties;
        restClientsByTimeout.put(properties.getTimeoutMillis(), restClient(properties.getTimeoutMillis()));
        Integer maxConcurrent = properties.getMaxConcurrentCalls();
        this.concurrencyGate = maxConcurrent != null && maxConcurrent > 0
                ? new Semaphore(maxConcurrent, true) : null;
    }

    /** JSON 模式补全（response_format=json_object），只返回 content */
    public String completeJson(String providerName, List<ChatMessage> messages) {
        return completeJson(providerName, messages, LlmCallOptions.NONE);
    }

    /**
     * JSON 模式补全 + <b>任务级传输参数覆盖</b>（job6 B2）：options 内的 timeout/retry
     * 优先级高于 profile 级同名属性与全局默认；{@link LlmCallOptions#NONE} 与两参入口等价。
     */
    public String completeJson(String providerName, List<ChatMessage> messages, LlmCallOptions options) {
        return complete(providerName, messages, true, options).getContent();
    }

    /** 普通文本补全，返回全量 {@link LlmResponse}（含 usage） */
    public LlmResponse complete(String providerName, List<ChatMessage> messages) {
        return complete(providerName, messages, false, LlmCallOptions.NONE);
    }

    /**
     * 全量控制入口：按 profile 名查厂家预设池；jsonMode 决定是否带 response_format=json_object。
     *
     * @throws LlmNotConfiguredException profile 未配置（api-key 空）
     * @throws LlmClientException       未知 profile 名、4xx（带状态码不重试）或重试耗尽 / 响应协议异常
     */
    public LlmResponse complete(String providerName, List<ChatMessage> messages, boolean jsonMode) {
        return complete(providerName, messages, jsonMode, LlmCallOptions.NONE);
    }

    /** 全量控制入口 + 任务级 timeout/retry 覆盖（options=null 等价 {@link LlmCallOptions#NONE}） */
    public LlmResponse complete(String providerName, List<ChatMessage> messages, boolean jsonMode,
                                LlmCallOptions options) {
        ProfileSettings settings = settingsOf(providerName, options);
        Map<String, Object> body = buildRequestBody(settings, messages, jsonMode);
        int maxAttempts = Math.max(1, settings.retryAttempts() + 1);
        int rateLimitRetries = rateLimitRetryAttempts();
        // 空内容重试只对 JSON 模式有意义（文本模式返回空串可能是合法结果，保持旧行为）
        int emptyContentRetries = jsonMode ? emptyContentRetryAttempts() : 0;
        long submittedNanos = System.nanoTime();
        RuntimeException lastFailure = null;
        int attempt = 1;
        int rateLimitedTries = 0;
        int blankContentTries = 0;
        acquireGate();
        // 耗时口径（2026-11-19 修正）：旧实现 startNanos 取在 acquireGate 之前，把「等并发闸」的时间
        // 一起计进日志里的「耗时」，导致 recon 360s 超时看似未生效（实测 507s 且 attempt=1、未重试）。
        // 现在 queuedMillis 单列，startNanos 起算的是 HTTP 侧（含传输重试与其退避 sleep）。
        long queuedMillis = (System.nanoTime() - submittedNanos) / 1_000_000;
        long startNanos = System.nanoTime();
        try {
            while (attempt <= maxAttempts) {
                try {
                    LlmResponse response = doCall(providerName, settings, body);
                    if (jsonMode && response.isContentBlank()) {
                        // 0 字符正文：思考型厂家把 max_tokens 吃满时返回 HTTP 200 + content=""（thinking
                        // 计入 completion_tokens），2026-11-19 复杂文档批次 8/8 空样本 completion_tokens
                        // 精确等于 max_tokens。它是可重试的传输层软失败，不该直接当成结构校验失败。
                        // 独立计数（同 429），不消耗普通 retry / 限流配额；同参重发实测有概率自愈。
                        blankContentTries++;
                        if (blankContentTries <= emptyContentRetries) {
                            long waitMillis = emptyContentSleepMillis(blankContentTries);
                            log.warn("LLM {} 返回空正文（0 字符，任务级覆盖 {}），疑似 thinking 吃满输出预算{}："
                                            + "第 {}/{} 次空内容重试，等待 {}ms",
                                    providerName, settings.taskName(), blankContentSignature(response, settings),
                                    blankContentTries, emptyContentRetries, waitMillis);
                            sleepQuietly(waitMillis, "empty-content backoff");
                            continue;
                        }
                        if (emptyContentRetries == 0) {
                            log.warn("LLM {} 返回空正文（0 字符，任务级覆盖 {}）{}，空内容重试已关闭"
                                    + "（llm.empty-content-retry-attempts=0），原样返回交上层判定",
                                    providerName, settings.taskName(), blankContentSignature(response, settings));
                        } else {
                            log.error("LLM {} 空内容重试耗尽（共 {} 次 HTTP 均为 0 字符，任务级覆盖 {}）{}；"
                                            + "判定：输出预算耗尽（thinking 吃满 max_tokens）而非厂家软失败；"
                                            + "原样返回空正文，由上层结构校验重试并决定是否转人工（不吞掉上层自愈机会）",
                                    providerName, blankContentTries, settings.taskName(),
                                    blankContentSignature(response, settings));
                        }
                    }
                    logSuccess(providerName, settings, messages, response, jsonMode, options,
                            (System.nanoTime() - startNanos) / 1_000_000, queuedMillis, attempt);
                    return response;
                } catch (RateLimitedException e) {
                    // 429：走独立计数与退避，不消耗普通 retry-attempts（两类失败语义不同）
                    rateLimitedTries++;
                    if (rateLimitedTries > rateLimitRetries) {
                        throw new LlmClientException(429,
                                "LLM " + providerName + " rate limited, gave up after " + rateLimitedTries
                                        + " attempt(s): " + e.getMessage(), e);
                    }
                    long waitMillis = e.retryAfterMillis() != null
                            ? e.retryAfterMillis() : rateLimitSleepMillis(rateLimitedTries);
                    log.warn("LLM {} 触发 429 限流（阶段={}），第 {}/{} 次限流重试，等待 {}ms：{}",
                            providerName,
                            settings.taskName() == null ? "default" : settings.taskName(),
                            rateLimitedTries, rateLimitRetries, waitMillis, e.getMessage());
                    sleepQuietly(waitMillis, "rate-limit backoff");
                } catch (LlmClientException e) {
                    throw e;
                } catch (HttpServerErrorException e) {
                    // 5xx：可重试，交给外层退避循环
                    lastFailure = e;
                    if (attempt >= maxAttempts) {
                        break;
                    }
                    log.warn("LLM {} 调用失败（5xx，任务级覆盖 {}），第 {} 次重试：{}",
                            providerName, settings.taskName(), attempt, e.getMessage());
                    sleepBackoff(settings.retryBackoffMillis(), attempt);
                    attempt++;
                } catch (RestClientException e) {
                    // 超时/IO：请求执行阶段的 ResourceAccessException 与响应读取阶段被包装成
                    // 普通 RestClientException 的 SocketTimeoutException 均可重试
                    // （4xx/协议异常已在 doCall 内转成 LlmClientException，不会进入此分支）
                    lastFailure = e;
                    if (attempt >= maxAttempts) {
                        break;
                    }
                    log.warn("LLM {} 调用失败（超时/IO，timeout={}ms，任务级覆盖 {}），第 {} 次重试：{}",
                            providerName, settings.timeoutMillis(), settings.taskName(), attempt, e.getMessage());
                    sleepBackoff(settings.retryBackoffMillis(), attempt);
                    attempt++;
                }
            }
        } finally {
            releaseGate();
        }
        // 保留根因类名：RestClient 会把读取阶段 IOException（含 SocketTimeoutException）
        // 包装成同一句 "Error while extracting response..."，不带根因无法区分超时与协议错误
        Throwable root = lastFailure;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        throw new LlmClientException(
                "LLM " + providerName + " call failed after " + maxAttempts + " attempt(s): " + lastFailure.getMessage()
                        + " (root: " + root.getClass().getSimpleName() + ": " + root.getMessage() + ")",
                lastFailure);
    }

    // ---------- 429 限流 + 全局并发闸 ----------

    /** 429 专用重试次数：yml/代码默认 3；{@code <0} 视为 0（不重试）。null 兜底 3，与 LlmProperties 字段默认一致 */
    private static final int DEFAULT_RATE_LIMIT_RETRY_ATTEMPTS = 3;
    /** 空内容（0 字符）专用重试次数默认 2（与 LlmProperties 字段默认一致） */
    private static final int DEFAULT_EMPTY_CONTENT_RETRY_ATTEMPTS = 2;

    private int rateLimitRetryAttempts() {
        Integer configured = properties.getRateLimitRetryAttempts();
        // W7：配置字段被置 null 时不得退化为 0（文档口径 3 次），代码侧兜底与字段默认一致
        return configured == null ? DEFAULT_RATE_LIMIT_RETRY_ATTEMPTS : Math.max(0, configured);
    }

    /** 空内容（0 字符）专用重试次数：yml/代码默认 2；{@code <0} 视为 0（0 = 关闭） */
    private int emptyContentRetryAttempts() {
        Integer configured = properties.getEmptyContentRetryAttempts();
        // W7：同上，null 兜底 2（文档口径），不退化为 0
        return configured == null ? DEFAULT_EMPTY_CONTENT_RETRY_ATTEMPTS : Math.max(0, configured);
    }

    /** 空内容退避：base × 2^(第几次-1)（默认 2s → 4s）；不加抖动，同参重发只需错开厂家瞬时负载 */
    private long emptyContentSleepMillis(int blankContentTry) {
        Integer configured = properties.getEmptyContentBackoffMillis();
        long base = configured == null || configured < 1 ? 1 : configured;
        return base * (1L << Math.min(blankContentTry - 1, 20));
    }

    /** 空正文的根因签名：撞顶与否一目了然（旧日志只有「输出 0 字符」，无法区分预算耗尽与厂家降级） */
    private static String blankContentSignature(LlmResponse response, ProfileSettings settings) {
        boolean capped = response.getCompletionTokens() >= settings.maxTokens();
        return "（completion_tokens=" + response.getCompletionTokens()
                + " max_tokens=" + settings.maxTokens()
                + (capped ? " ⇒ 已撞输出上限" : " ⇒ 未撞上限，可能为厂家空输出")
                + " finish_reason=" + response.getFinishReason()
                + " reasoning_chars=" + response.getReasoningChars() + "）";
    }

    /** 429 退避：base × 2^(第几次-1) + 至多 25% 抖动（默认 5s → 10s → 20s） */
    private long rateLimitSleepMillis(int rateLimitedTry) {
        Integer configured = properties.getRateLimitBackoffMillis();
        long base = configured == null || configured < 1 ? 1 : configured;
        long wait = base * (1L << Math.min(rateLimitedTry - 1, 20));
        long jitter = ThreadLocalRandom.current().nextLong(0, Math.max(1, wait / 4));
        return wait + jitter;
    }

    private void sleepQuietly(long millis, String what) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmClientException("LLM call interrupted during " + what, e);
        }
    }

    /** 全局并发闸 acquire（只在最外层 complete 入口持有一层，不存在嵌套获取） */
    private void acquireGate() {
        if (concurrencyGate == null) {
            return;
        }
        try {
            concurrencyGate.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmClientException("LLM call interrupted while waiting for concurrency slot", e);
        }
    }

    private void releaseGate() {
        if (concurrencyGate != null) {
            concurrencyGate.release();
        }
    }

    /** 429 响应：携带原始响应体文案与 Retry-After 解析结果，供外层独立退避循环处理 */
    private static final class RateLimitedException extends RuntimeException {

        private final Long retryAfterMillis;

        RateLimitedException(String message, Long retryAfterMillis) {
            super(message);
            this.retryAfterMillis = retryAfterMillis;
        }

        Long retryAfterMillis() {
            return retryAfterMillis;
        }
    }

    /** Retry-After：整数秒或 HTTP-date（RFC 1123）；无法解析返回 null（退回指数退避） */
    private static Long retryAfterMillis(HttpHeaders headers) {
        String raw = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        try {
            long seconds = Long.parseLong(value);
            return seconds < 0 ? null : seconds * 1000L;
        } catch (NumberFormatException ignored) {
            // 非整数秒，尝试 HTTP-date
        }
        try {
            ZonedDateTime at = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME);
            return Math.max(0L, Duration.between(ZonedDateTime.now(at.getZone()), at).toMillis());
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /**
     * 成功调用的一行 INFO：profile/model/attempt/输入字符/输出字符/<b>usage token</b>/HTTP 侧耗时ms。
     * usage 不再像旧 {@code completeJson} 那样丢弃（job6 C）；<b>不打完整 prompt/response</b>。
     *
     * <p>2026-11-19 口径修正：{@code 耗时} 只算 HTTP 侧（含传输重试与退避），并发闸排队另列
     * {@code 排队}；旧口径把排队计入耗时，会得出「耗时远超任务超时但未报 SocketTimeout」的误读。</p>
     */
    private void logSuccess(String providerName, ProfileSettings settings, List<ChatMessage> messages,
                            LlmResponse response, boolean jsonMode, LlmCallOptions options,
                            long elapsedMillis, long queuedMillis, int attempt) {
        String suffix = options == null || options.isEmpty() ? "" : " [" + options + "]";
        if (queuedMillis > 0) {
            suffix = suffix + " 排队 " + queuedMillis + "ms";
        }
        // finish_reason=length ⇒ 输出被 max_tokens 截断（正文非空但 JSON 不完整的常见根因）
        if ("length".equals(response.getFinishReason())) {
            suffix = suffix + " finish_reason=length(输出被 max_tokens=" + settings.maxTokens() + " 截断)";
        }
        log.info("LLM 调用成功: profile={} model={} jsonMode={} attempt={} 输入 {} 字符 输出 {} 字符 "
                        + "prompt_tokens={} completion_tokens={} 耗时 {}ms{}",
                providerName, settings.config().getModel(), jsonMode, attempt,
                inputChars(messages), response.getContent() == null ? 0 : response.getContent().length(),
                response.getPromptTokens(), response.getCompletionTokens(), elapsedMillis, suffix);
        if (properties.isDebugDump()) {
            dumpDebug(providerName, settings, messages, response, jsonMode, elapsedMillis);
        }
    }

    /** 输入体量：多模态块取块内 text，图片 base64 不计入体量 */
    private static int inputChars(List<ChatMessage> messages) {
        int total = 0;
        for (ChatMessage message : messages) {
            if (message.getText() != null) {
                total += message.getText().length();
            }
            if (message.getBlocks() != null) {
                for (ChatMessage.ContentBlock block : message.getBlocks()) {
                    if (block != null && block.getText() != null) {
                        total += block.getText().length();
                    }
                }
            }
        }
        return total;
    }

    /**
     * 可选调试落盘（{@code llm.debug-dump=true} 才执行，默认关）：截断后的 prompt/response 写
     * {@code llm.debug-dump-dir}（target/ 下，gitignored）。任何 IO 异常只记 WARN，不影响抽取链路。
     */
    private void dumpDebug(String providerName, ProfileSettings settings, List<ChatMessage> messages,
                          LlmResponse response, boolean jsonMode, long elapsedMillis) {
        try {
            Path dir = Path.of(properties.getDebugDumpDir());
            Files.createDirectories(dir);
            Map<String, Object> dump = new LinkedHashMap<>();
            int seq = dumpSeq.incrementAndGet();
            dump.put("seq", seq);
            dump.put("profile", providerName);
            dump.put("model", settings.config().getModel());
            dump.put("jsonMode", jsonMode);
            dump.put("taskOptions", settings.taskName());
            dump.put("timeoutMillis", settings.timeoutMillis());
            dump.put("retryAttempts", settings.retryAttempts());
            dump.put("maxTokens", settings.maxTokens());
            dump.put("reasoningEffort", properties.getReasoningEffort());
            dump.put("elapsedMillis", elapsedMillis);
            dump.put("promptTokens", response.getPromptTokens());
            dump.put("completionTokens", response.getCompletionTokens());
            // 思考模型诊断（job2026-11-19 空正文判定）：finish_reason 与 reasoning_content 原文（截断）
            dump.put("finishReason", response.getFinishReason());
            dump.put("reasoningChars", response.getReasoningChars());
            dump.put("messages", messages.stream().map(m -> Map.of(
                    "role", m.getRole().name().toLowerCase(),
                    "text", truncateForDump(m.getText() == null ? "" : m.getText()))).toList());
            dump.put("response", truncateForDump(response.getContent()));
            dump.put("reasoning", truncateForDump(response.getReasoningContent()));
            Files.writeString(dir.resolve(String.format("call-%04d-%s.json", seq, providerName)),
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(dump), StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("LLM 调试落盘失败（已忽略，不影响抽取）：{}", e.getMessage());
        }
    }

    private static String truncateForDump(String s) {
        if (s == null) {
            return "";
        }
        return s.length() <= DEBUG_DUMP_MAX_CHARS
                ? s : s.substring(0, DEBUG_DUMP_MAX_CHARS) + "…（调试截断）";
    }

    /** 单次调用的生效参数：profile 名 → 池内配置 → profile 级覆盖合并全局默认 */
    private ProfileSettings settingsOf(String providerName) {
        return settingsOf(providerName, LlmCallOptions.NONE);
    }

    /**
     * 生效参数解析（包内可见供测试断言）：优先级 <b>任务级 options &gt; profile 级同名属性 &gt; 全局默认</b>；
     * 只覆盖 timeout/retry 两项，其余参数与旧行为逐字一致。
     */
    ProfileSettings effectiveSettings(String providerName, LlmCallOptions options) {
        return settingsOf(providerName, options == null ? LlmCallOptions.NONE : options);
    }

    private ProfileSettings settingsOf(String providerName, LlmCallOptions options) {
        LlmProperties.Provider config = providerName == null ? null : properties.getProviders().get(providerName);
        if (config == null) {
            throw new LlmClientException("未知的 LLM provider profile「" + providerName
                    + "」，已配置：" + properties.getProviders().keySet());
        }
        if (!config.isConfigured()) {
            throw new LlmNotConfiguredException(
                    "LLM provider profile「" + providerName + "」is not configured (api-key/base-url/model missing)");
        }
        int timeout = options.timeoutMillis() != null ? options.timeoutMillis()
                : config.getTimeoutMillis() != null ? config.getTimeoutMillis() : properties.getTimeoutMillis();
        int retryAttempts = options.retryAttempts() != null ? options.retryAttempts()
                : config.getRetryAttempts() != null ? config.getRetryAttempts() : properties.getRetryAttempts();
        int retryBackoff = config.getRetryBackoffMillis() != null
                ? config.getRetryBackoffMillis() : properties.getRetryBackoffMillis();
        int maxTokens = config.getMaxTokens() != null ? config.getMaxTokens() : properties.getMaxTokens();
        double temperature = config.getTemperature() != null ? config.getTemperature() : properties.getTemperature();
        return new ProfileSettings(config, timeout, retryAttempts, retryBackoff, maxTokens, temperature,
                options.taskName());
    }

    /** profile + 任务级覆盖后的生效参数快照（单次调用内不变） */
    record ProfileSettings(LlmProperties.Provider config, int timeoutMillis, int retryAttempts,
                           int retryBackoffMillis, int maxTokens, double temperature, String taskName) {
    }

    private Map<String, Object> buildRequestBody(ProfileSettings settings,
                                                 List<ChatMessage> messages, boolean jsonMode) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", settings.config().getModel());
        if (jsonMode) {
            body.put("response_format", Map.of("type", "json_object"));
        }
        body.put("temperature", settings.temperature());
        body.put("max_tokens", settings.maxTokens());
        // reasoning_effort（max|high|low）仅在显式配置时下发：默认 null ⇒ 请求体与改动前逐字一致
        // （GLM-5.3-Flash 思考不可关，但可靠本参数降档；属模型行为改变，默认不静默开启）
        String reasoningEffort = properties.getReasoningEffort();
        if (reasoningEffort != null && !reasoningEffort.isBlank()) {
            body.put("reasoning_effort", reasoningEffort.trim());
        }
        body.put("messages", messages.stream().map(ChatMessage::toRequestMap).toList());
        return body;
    }

    private LlmResponse doCall(String providerName, ProfileSettings settings, Map<String, Object> body) {
        String responseBody;
        try {
            // 以字节流接收、自行 UTF-8 解码：部分中转网关（如 token-plan 端点）响应
            // Content-Type 为 application/octet-stream，String 转换器会因无匹配 converter 拒绝；
            // 响应体恒为 JSON，下游 parseResponse 用 Jackson 解析，与声明的 Content-Type 无关。
            byte[] responseBytes = restClient(settings.timeoutMillis()).post()
                    .uri(endpoint(settings.config()))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + settings.config().getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(byte[].class);
            responseBody = responseBytes == null ? null : new String(responseBytes, StandardCharsets.UTF_8);
        } catch (HttpClientErrorException e) {
            // 429 = 厂家速率限制：转成内部可重试标记，交给外层独立退避循环（不消耗普通 retry 配额）
            if (e.getStatusCode().value() == 429) {
                throw new RateLimitedException(
                        "HTTP 429 " + truncate(e.getResponseBodyAsString()),
                        retryAfterMillis(e.getResponseHeaders()));
            }
            // 其余 4xx：参数/鉴权问题，重试无意义，直接抛带状态码异常
            throw new LlmClientException(e.getStatusCode().value(),
                    "LLM " + providerName + " request rejected: HTTP " + e.getStatusCode().value()
                            + " " + truncate(e.getResponseBodyAsString()));
        } catch (HttpServerErrorException e) {
            // 5xx：可重试，交给外层退避循环
            throw e;
        } catch (RestClientResponseException e) {
            // 其余 HTTP 层异常（罕见）按协议错误处理，不重试
            throw new LlmClientException(e.getStatusCode().value(),
                    "LLM " + providerName + " unexpected HTTP response: " + e.getMessage(), e);
        }
        if (responseBody == null || responseBody.isBlank()) {
            // W8：HTTP 200 但响应体为空不是协议错误，与 content=""（思考吃满 max_tokens）同口径——
            // 交给外层「空内容重试线」（JSON 模式可重试；文本模式照旧返回空正文）。
            log.warn("LLM {} 返回 HTTP 200 空响应体，按空正文处理（JSON 模式走空内容重试线）", providerName);
            return new LlmResponse("", 0, 0, null, null);
        }
        return parseResponse(providerName, responseBody);
    }

    private LlmResponse parseResponse(String providerName, String responseBody) {
        JsonNode root;
        try {
            root = objectMapper.readTree(responseBody);
        } catch (JsonProcessingException e) {
            throw new LlmClientException("LLM " + providerName + " response is not valid JSON: "
                    + e.getOriginalMessage(), e);
        }
        JsonNode choice = root.path("choices").path(0);
        JsonNode message = choice.path("message");
        String content = textOrNull(message.path("content"));
        // 思考模型双字段兼容：GLM 类响应把推理放在 message.reasoning_content（个别厂家用 reasoning），
        // 正文可能为空串、也可能整个缺失。旧实现在后者直接抛「missing content」判协议异常；
        // 现在只要拿到任一侧文本就正常返回（正文空 ⇒ 走空内容重试线）。
        // <b>reasoning_content 永不作为正文返回</b>：它是自然语言推理，不是待解析的 JSON。
        String reasoning = textOrNull(message.path("reasoning_content"));
        if (reasoning == null) {
            reasoning = textOrNull(message.path("reasoning"));
        }
        if (content == null && reasoning == null) {
            throw new LlmClientException("LLM " + providerName + " response missing choices[0].message.content");
        }
        String finishReason = textOrNull(choice.path("finish_reason"));
        int promptTokens = root.path("usage").path("prompt_tokens").asInt(0);
        int completionTokens = root.path("usage").path("completion_tokens").asInt(0);
        return new LlmResponse(content, promptTokens, completionTokens, finishReason, reasoning);
    }

    /** textual 节点 → 文本；缺失节点 / null 节点 / 非文本节点 → null（区别于 {@code asText("")} 把 JSON null 吐成字面量） */
    private static String textOrNull(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : null;
    }

    /** base-url 结尾斜杠归一化后拼接 /chat/completions（保留路径段，如百炼 compatible-mode/v1） */
    private String endpoint(LlmProperties.Provider config) {
        String base = config.getBaseUrl().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + CHAT_COMPLETIONS_PATH;
    }

    /** 指数退避：backoffMillis × 4^(已失败次数-1) → 默认 1s、4s */
    private void sleepBackoff(int backoffMillis, int failedAttempt) {
        long sleepMillis = backoffMillis * (long) Math.pow(RETRY_BACKOFF_MULTIPLIER, failedAttempt - 1);
        try {
            Thread.sleep(sleepMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmClientException("LLM call interrupted during retry backoff", e);
        }
    }

    private RestClient restClient(int timeoutMillis) {
        return restClientsByTimeout.computeIfAbsent(timeoutMillis, t -> {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(t);
            factory.setReadTimeout(t);
            return RestClient.builder().requestFactory(factory).build();
        });
    }

    private static String truncate(String body) {
        if (body == null) {
            return "";
        }
        return body.length() <= ERROR_BODY_SNIPPET_LENGTH ? body : body.substring(0, ERROR_BODY_SNIPPET_LENGTH) + "...";
    }
}
