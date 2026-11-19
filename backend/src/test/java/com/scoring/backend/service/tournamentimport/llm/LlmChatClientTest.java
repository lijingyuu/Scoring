package com.scoring.backend.service.tournamentimport.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.config.LlmProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LlmChatClient 传输层测试：本地 HttpServer 桩，零外部网络。
 * 覆盖：请求形状 / 正常解析 / 5xx 重试后成功 / 5xx 重试耗尽 / 4xx 不重试 /
 * 未配置降级 / 超时重试耗尽 / 预设池按名调用（百炼端点路径段+斜杠、未知 profile、
 * profile 级参数覆盖全局）。退避毫秒统一压到 10ms 保证测试速度。
 */
class LlmChatClientTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private StubServer stub;

    @AfterEach
    void stopStub() {
        if (stub != null) {
            stub.close();
            stub = null;
        }
    }

    // ---------- ① 请求形状：路径 / Authorization / response_format / model / 多模态块 ----------

    @Test
    void requestShapeJsonModeWithMultimodalBlock() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 0, okBody("{}")));
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        String content = client.completeJson("glm", List.of(
                ChatMessage.system("你是秩序册抽取器，schema 见系统提示"),
                ChatMessage.user("请抽取以下文本"),
                ChatMessage.user(List.of(
                        ChatMessage.ContentBlock.text("扫描页上下文说明"),
                        ChatMessage.ContentBlock.imageDataUrl("data:image/png;base64,QUJD")))));

        assertEquals("{}", content);
        assertEquals(1, stub.requests.size());
        RecordedRequest r = stub.requests.get(0);
        assertEquals("POST", r.method);
        assertEquals("/chat/completions", r.path);
        assertEquals("Bearer glm-key", r.authorization);
        assertEquals("glm-5.3-flash", r.body.path("model").asText());
        assertEquals("json_object", r.body.path("response_format").path("type").asText());
        assertEquals(0.1, r.body.path("temperature").asDouble(), 1e-9);
        // E 修复：全局默认 max_tokens 8192→16384（GLM 思考模型推理 token 计入 completion，
        // 旧值 8192 实测把规则映射正文挤成 0 字符→非法 JSON）；2026-11-19 同一根因第二次发作
        // （8/8 空样本 completion_tokens 精确=16384）⇒ 再抬 16384→32768；本例未显式设值⇒验证的是默认值
        assertEquals(32768, r.body.path("max_tokens").asInt());
        assertEquals(3, r.body.path("messages").size());
        assertEquals("system", r.body.path("messages").get(0).path("role").asText());
        // 多模态消息：content 为块数组（text + image_url，P2 扫描件预留形态）
        JsonNode blocks = r.body.path("messages").get(2).path("content");
        assertTrue(blocks.isArray());
        assertEquals("text", blocks.get(0).path("type").asText());
        assertEquals("扫描页上下文说明", blocks.get(0).path("text").asText());
        assertEquals("image_url", blocks.get(1).path("type").asText());
        assertEquals("data:image/png;base64,QUJD", blocks.get(1).path("image_url").path("url").asText());
    }

    // ---------- ② 正常返回：deepseek profile 映射 + content/usage 解析 + 非 JSON 模式无 response_format ----------

    @Test
    void normalReturnParsesContentAndUsage() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 0, okBody("交叉结论")));
        LlmChatClient client = new LlmChatClient(props("ds-key", 60_000));

        LlmResponse resp = client.complete("deepseek", List.of(ChatMessage.user("交叉检查")));

        assertEquals("交叉结论", resp.getContent());
        assertEquals(120, resp.getPromptTokens());
        assertEquals(45, resp.getCompletionTokens());
        assertEquals(1, stub.requests.size());
        RecordedRequest r = stub.requests.get(0);
        // deepseek profile 映射到池内配置
        assertEquals("Bearer ds-key", r.authorization);
        assertEquals("deepseek-flash", r.body.path("model").asText());
        // complete() 非 JSON 模式：不带 response_format
        assertFalse(r.body.has("response_format"));
    }

    // ---------- ③ 500 → 重试 → 成功 ----------

    @Test
    void retriesOn500ThenSucceeds() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(500, 0, "{\"error\":{\"message\":\"boom\"}}"));
        stub.script.add(StubServer.response(200, 0, okBody("{\"ok\":true}")));
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        LlmResponse resp = client.complete("glm", List.of(ChatMessage.user("抽取")));

        assertEquals("{\"ok\":true}", resp.getContent());
        assertEquals(2, stub.requests.size());
    }

    // ---------- ④ 500 三连 → 抛 LlmClientException，共 3 次请求 ----------

    @Test
    void throwsAfterThreeFailuresOnConsecutive500() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(500, 0, "{\"error\":\"e1\"}"));
        stub.script.add(StubServer.response(500, 0, "{\"error\":\"e2\"}"));
        stub.script.add(StubServer.response(500, 0, "{\"error\":\"e3\"}"));
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        LlmClientException e = assertThrows(LlmClientException.class,
                () -> client.completeJson("glm", List.of(ChatMessage.user("抽取"))));

        assertEquals(3, stub.requests.size());
        assertTrue(e.getMessage().contains("3 attempt(s)"), e.getMessage());
        assertFalse(e instanceof LlmNotConfiguredException);
    }

    // ---------- ⑤ 400 不重试，直接抛带状态码的 LlmClientException ----------

    @Test
    void doesNotRetryOn400() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(400, 0, "{\"error\":{\"code\":\"1210\",\"message\":\"invalid params\"}}"));
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        LlmClientException e = assertThrows(LlmClientException.class,
                () -> client.completeJson("glm", List.of(ChatMessage.user("抽取"))));

        assertEquals(400, e.getStatusCode());
        assertEquals(1, stub.requests.size());
    }

    // ---------- ⑤b 未知 profile 名 → LlmClientException 明确报错，不发请求 ----------

    @Test
    void unknownProfileNameFailsFastWithoutHttpCall() throws Exception {
        stub = startStub();
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        LlmClientException e = assertThrows(LlmClientException.class,
                () -> client.completeJson("nope", List.of(ChatMessage.user("抽取"))));

        assertEquals(0, stub.requests.size());
        assertTrue(e.getMessage().contains("nope"), e.getMessage());
        assertTrue(e.getMessage().contains("glm"), "错误应带已配置清单：" + e.getMessage());
        assertFalse(e instanceof LlmNotConfiguredException);
    }

    // ---------- ⑤c primary=qwen 槽位 → 请求发往百炼 compatible-mode 端点，model=qwen3.8-flash ----------

    @Test
    void qwenProfileTargetsBailianCompatibleEndpoint() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 0, okBody("{}")));
        LlmProperties props = props("glm-key", 60_000);
        props.setPrimary("qwen");
        LlmProperties.Provider qwen = new LlmProperties.Provider();
        qwen.setApiKey("qwen-key");
        // 百炼 compatible-mode：base-url 带路径段 + 结尾斜杠，端点拼接须保留路径段并归一化
        qwen.setBaseUrl(stub.url() + "/compatible-mode/v1/");
        qwen.setModel("qwen3.8-flash");
        props.getProviders().put("qwen", qwen);
        LlmChatClient client = new LlmChatClient(props);

        String content = client.completeJson(props.getPrimary(), List.of(ChatMessage.user("抽取")));

        assertEquals("{}", content);
        assertEquals(1, stub.requests.size());
        RecordedRequest r = stub.requests.get(0);
        assertEquals("/compatible-mode/v1/chat/completions", r.path);
        assertEquals("Bearer qwen-key", r.authorization);
        assertEquals("qwen3.8-flash", r.body.path("model").asText());
    }

    // ---------- ⑤d profile 级参数覆盖全局默认（temperature/max_tokens/重试次数） ----------

    @Test
    void profileLevelParamsOverrideGlobalDefaults() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(500, 0, "{\"error\":\"boom\"}"));
        stub.script.add(StubServer.response(200, 0, okBody("{}")));
        LlmProperties props = props("glm-key", 60_000);
        // 全局显式值：temperature 0.1 / max_tokens 16384 / retry 2；profile 覆盖：0.3 / 1024 / 0（500 不重试）
        props.setTemperature(0.1);
        props.setMaxTokens(16384);
        LlmProperties.Provider glm = props.getProviders().get("glm");
        glm.setTemperature(0.3);
        glm.setMaxTokens(1024);
        glm.setRetryAttempts(0);
        LlmChatClient client = new LlmChatClient(props);

        LlmClientException e = assertThrows(LlmClientException.class,
                () -> client.completeJson("glm", List.of(ChatMessage.user("抽取"))));

        // retryAttempts=0 ⇒ 500 也不重试，仅 1 次请求（继承逻辑未覆盖时默认 3 次）
        assertEquals(1, stub.requests.size());
        assertTrue(e.getMessage().contains("1 attempt(s)"), e.getMessage());
        RecordedRequest r = stub.requests.get(0);
        assertEquals(0.3, r.body.path("temperature").asDouble(), 1e-9);
        assertEquals(1024, r.body.path("max_tokens").asInt());
    }

    // ---------- ⑤e E 修复：max_tokens 全局默认 32768 + yml 覆盖 + profile 继承（纯离线，不绑网） ----------

    /**
     * E 修复三断言：①代码默认值 32768（旧 8192 被 GLM 推理 token 吃满——job8 规则映射两次 attempt 均
     * {@code completion_tokens=8192} / 正文 0 字符；16384 仍不够——2026-11-19 复杂多形态文档 8/8 空样本
     * {@code completion_tokens} 精确=16384）；
     * ②生产 {@code application.yml} 确实写了 {@code llm.max-tokens: 32768}（yml 不配套则部署后仍跑旧值）；
     * ③profile 级 maxTokens 缺省继承全局、非空仍覆盖（继承机制不动）。32768 仍是上限非目标，
     * 官方口径 glm-5.3-flash 默认 65536、上限 131072 ⇒ 本值属保守。
     */
    @Test
    void maxTokensDefaultsTo32768WithYamlOverrideAndProfileInheritance() throws Exception {
        assertEquals(32768, new LlmProperties().getMaxTokens(),
                "代码默认值：8192 → 16384 → 32768");

        String yaml;
        try (InputStream in = LlmChatClientTest.class.getResourceAsStream("/application.yml")) {
            assertNotNull(in, "classpath 应包含 src/main/resources/application.yml");
            yaml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(java.util.regex.Pattern.compile("(?m)^  max-tokens: 32768\\s*$").matcher(yaml).find(),
                "生产 yml 的全局 llm.max-tokens 需同步为 32768（两层一致，否则 yml 会盖回旧值）");
        assertFalse(yaml.contains("max-tokens: 8192"), "不得残留旧值 8192");
        assertFalse(java.util.regex.Pattern.compile("(?m)^  max-tokens: 16384\\s*$").matcher(yaml).find(),
                "不得残留旧值 16384（复杂文档 thinking 吃满⇒正文 0 字符）");

        LlmProperties props = new LlmProperties();
        props.setPrimary("glm");
        props.getProviders().put("glm", profile("glm-key", "http://127.0.0.1:1/", "glm-5.3-flash"));
        LlmChatClient client = new LlmChatClient(props);

        assertEquals(32768, client.effectiveSettings("glm", LlmCallOptions.NONE).maxTokens(),
                "profile 未写 max-tokens ⇒ 继承全局 32768");

        props.getProviders().get("glm").setMaxTokens(4096);
        assertEquals(4096, client.effectiveSettings("glm", LlmCallOptions.NONE).maxTokens(),
                "profile 写了 max-tokens ⇒ 覆盖全局（继承机制不变）");

        props.getProviders().get("glm").setMaxTokens(null);
        props.setMaxTokens(24576);
        assertEquals(24576, client.effectiveSettings("glm", LlmCallOptions.NONE).maxTokens(),
                "yml 绑定后的全局值仍是缺省来源（可覆盖）");
    }

    // ---------- ⑥ 未配置 key → LlmNotConfiguredException，不发请求 ----------

    @Test
    void throwsNotConfiguredWhenApiKeyBlank() throws Exception {
        stub = startStub();
        LlmProperties props = props("", 60_000);
        LlmChatClient client = new LlmChatClient(props);

        LlmNotConfiguredException e = assertThrows(LlmNotConfiguredException.class,
                () -> client.completeJson("glm", List.of(ChatMessage.user("抽取"))));

        assertEquals(0, stub.requests.size());
        assertTrue(e.getMessage().contains("glm"));
    }

    // ---------- ⑦ 超时（桩 sleep 超过短 timeout 配置）→ 重试耗尽抛异常 ----------

    @Test
    void timesOutAndExhaustsRetries() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 1_500, okBody("late")));
        stub.script.add(StubServer.response(200, 1_500, okBody("late")));
        stub.script.add(StubServer.response(200, 1_500, okBody("late")));
        LlmChatClient client = new LlmChatClient(props("glm-key", 200)); // 读超时 200ms < 桩延迟 1500ms

        LlmClientException e = assertThrows(LlmClientException.class,
                () -> client.completeJson("glm", List.of(ChatMessage.user("抽取"))));

        assertEquals(3, stub.requests.size());
        assertTrue(e.getMessage().contains("3 attempt(s)"), e.getMessage());
    }

    // ---------- ⑩ 任务级传输参数覆盖（job6 B2）：options > profile > 全局 ----------

    @Test
    void taskLevelOptionsOverrideProfileAndGlobalTimeoutAndRetry() throws Exception {
        stub = startStub();
        LlmProperties props = props("glm-key", 60_000);
        props.setTimeoutMillis(180_000);
        props.setRetryAttempts(2);
        LlmProperties.Provider glm = props.getProviders().get("glm");
        glm.setTimeoutMillis(90_000);
        LlmChatClient client = new LlmChatClient(props);

        LlmChatClient.ProfileSettings plain = client.effectiveSettings("glm", LlmCallOptions.NONE);
        assertEquals(90_000, plain.timeoutMillis(), "profile 覆盖全局（旧行为不变）");
        assertEquals(2, plain.retryAttempts());

        LlmChatClient.ProfileSettings rule = client.effectiveSettings("glm",
                LlmCallOptions.of(LlmCallOptions.TASK_RULE_MAPPING, 300_000, 1));
        assertEquals(300_000, rule.timeoutMillis(), "任务级 > profile > 全局");
        assertEquals(1, rule.retryAttempts(), "规则映射单独只重试 1 次（共 2 次 HTTP）");
        assertEquals("rule-mapping", rule.taskName());
        // 非覆盖项一律不变（不得静默改 max_tokens/temperature/退避）
        assertEquals(10, rule.retryBackoffMillis());
        assertEquals(new LlmProperties().getMaxTokens(), rule.maxTokens(),
                "E：任务级只覆盖 timeout/retry，max_tokens 维持全局默认（不钉具体值，以免上限再调时失真）");
        assertEquals(0.1, rule.temperature(), 1e-9);

        LlmChatClient.ProfileSettings nullOptions = client.effectiveSettings("glm", null);
        assertEquals(90_000, nullOptions.timeoutMillis(), "null options 与 NONE 等价（其余任务行为不变）");
        assertEquals(2, nullOptions.retryAttempts());
    }

    /**
     * job24：勘探任务级覆盖（yml {@code llm.tasks.recon.*}）走同一优先级链，
     * 不影响未带覆盖的任务（名册等仍按 profile/全局）。
     */
    @Test
    void reconTaskLevelOptionsOverrideProfileAndGlobal() throws Exception {
        stub = startStub();
        LlmProperties props = props("glm-key", 180_000);
        props.setRetryAttempts(2);
        props.getProviders().get("glm").setTimeoutMillis(90_000);
        LlmChatClient client = new LlmChatClient(props);

        LlmChatClient.ProfileSettings recon = client.effectiveSettings("glm",
                LlmCallOptions.of(LlmCallOptions.TASK_RECON, 360_000, 2));
        assertEquals(360_000, recon.timeoutMillis(), "勘探任务级 360s > profile 90s > 全局 180s");
        assertEquals(2, recon.retryAttempts(), "重试次数同全局（共 3 次 HTTP）");
        assertEquals("recon", recon.taskName());
        assertEquals(new LlmProperties().getMaxTokens(), recon.maxTokens(),
                "任务级只覆盖 timeout/retry，不动 max_tokens（取全局默认）");
        assertEquals(10, recon.retryBackoffMillis(), "退避仍取全局/profile（本桩压至 10ms）");

        LlmChatClient.ProfileSettings plain = client.effectiveSettings("glm", LlmCallOptions.NONE);
        assertEquals(90_000, plain.timeoutMillis(), "无任务级覆盖的调用行为逐字不变");
        assertNull(plain.taskName());
    }

    /** 任务级 retry=1 ⇒ 持续 500 时只发 2 次 HTTP（默认 3 次），避免全量重试放大耗时 */    @Test
    void taskLevelRetryOverrideCutsHttpAttemptsFromThreeToTwo() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(500, 0, "{\"error\":\"boom\"}"));
        stub.script.add(StubServer.response(500, 0, "{\"error\":\"boom\"}"));
        stub.script.add(StubServer.response(500, 0, "{\"error\":\"boom\"}"));
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        LlmClientException e = assertThrows(LlmClientException.class, () -> client.completeJson("glm",
                List.of(ChatMessage.user("任务类型：规则映射")),
                LlmCallOptions.of(LlmCallOptions.TASK_RULE_MAPPING, 300_000, 1)));

        assertEquals(2, stub.requests.size(), "retry-attempts=1 ⇒ 共 2 次 HTTP");
        assertTrue(e.getMessage().contains("2 attempt(s)"), e.getMessage());
    }

    /** 两参入口行为不变：仍按全局/ profile 重试次数（回归红线） */
    @Test
    void twoArgEntryKeepsGlobalRetryBehaviour() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(500, 0, "{\"error\":\"boom\"}"));
        stub.script.add(StubServer.response(500, 0, "{\"error\":\"boom\"}"));
        stub.script.add(StubServer.response(500, 0, "{\"error\":\"boom\"}"));
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        assertThrows(LlmClientException.class,
                () -> client.completeJson("glm", List.of(ChatMessage.user("任务类型：名册抽取"))));

        assertEquals(3, stub.requests.size(), "未带任务级覆盖的调用仍为 1+2=3 次");
    }

    // ---------- ⑩c 调试落盘开关（job6 C）：默认关，开启后只写截断体 ----------

    @Test
    void debugDumpWritesTruncatedArtifactOnlyWhenEnabled(@TempDir Path dir) throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 0, okBody("{\"a\":1}")));
        LlmProperties props = props("glm-key", 60_000);
        assertFalse(props.isDebugDump(), "默认必须关闭（测试不启用落盘）");
        assertEquals("target/llm-debug", new LlmProperties().getDebugDumpDir(), "默认目录须在 target/ 下");

        props.setDebugDump(true);
        props.setDebugDumpDir(dir.toString());
        new LlmChatClient(props).completeJson("glm", List.of(ChatMessage.user("X".repeat(9_000))));

        List<Path> files;
        try (var stream = Files.list(dir)) {
            files = stream.toList();
        }
        assertEquals(1, files.size(), "开启后逐次调用落一份盘");
        String dump = Files.readString(files.get(0), StandardCharsets.UTF_8);
        assertTrue(dump.contains("model") && dump.contains("promptTokens"), "落盘须含调用元信息与 usage");
        assertTrue(dump.contains("调试截断"), "落盘内容须截断");
        assertTrue(dump.length() < 9_000, "落盘体量须受控：" + dump.length());

        Path offDir = dir.resolve("must-not-exist");
        LlmProperties off = props("glm-key", 60_000);
        off.setDebugDumpDir(offDir.toString());
        stub.script.add(StubServer.response(200, 0, okBody("{\"b\":2}")));
        new LlmChatClient(off).completeJson("glm", List.of(ChatMessage.user("抽取")));
        assertFalse(Files.exists(offDir), "未开启开关时不得创建落盘目录");
    }

    // ---------- ⑪ 429 限流韧性（2026-11-18 job15/16 事故回归） ----------

    /** 429 → 退避 → 重试成功：不消耗普通 retry 计数也能自愈 */
    @Test
    void rateLimit429RetriesThenSucceeds() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(429, 0, rateLimitBody()));
        stub.script.add(StubServer.response(200, 0, okBody("{\"ok\":true}")));
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        String content = client.completeJson("glm", List.of(ChatMessage.user("抽取")));

        assertEquals("{\"ok\":true}", content);
        assertEquals(2, stub.requests.size(), "429 后应自动重试一次");
    }

    /** 429 持续 → 限流重试耗尽（默认 3 次）→ 抛异常且消息保留厂家 429 原文 */
    @Test
    void rateLimit429ExhaustsRetriesKeepingOriginalBody() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(429, 0, rateLimitBody()));
        LlmProperties props = props("glm-key", 60_000);
        props.setRateLimitRetryAttempts(2);
        LlmChatClient client = new LlmChatClient(props);

        LlmClientException e = assertThrows(LlmClientException.class,
                () -> client.completeJson("glm", List.of(ChatMessage.user("抽取"))));

        assertEquals(3, stub.requests.size(), "限流重试 2 次 ⇒ 共 3 次 HTTP");
        assertEquals(429, e.getStatusCode());
        assertTrue(e.getMessage().contains("1302"), "须保留厂家错误码：" + e.getMessage());
        assertTrue(e.getMessage().contains("速率限制"), "须保留 429 原文文案：" + e.getMessage());
        assertTrue(e.getMessage().contains("3 attempt(s)"), e.getMessage());
    }

    /** 429 重试独立于普通 retry-attempts：retry-attempts=0 时 429 仍能重试成功 */
    @Test
    void rateLimitRetriesAreIndependentOfRegularRetryAttempts() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(429, 0, rateLimitBody()));
        stub.script.add(StubServer.response(200, 0, okBody("{}")));
        LlmProperties props = props("glm-key", 60_000);
        props.setRetryAttempts(0);
        props.setRateLimitRetryAttempts(1);
        LlmChatClient client = new LlmChatClient(props);

        assertEquals("{}", client.completeJson("glm", List.of(ChatMessage.user("抽取"))));
        assertEquals(2, stub.requests.size(), "普通 retry=0 不得吞掉 429 专用重试");
    }

    /** W7：属性被显式置 null 时代码侧仍兜底 3 次限流重试（与文档/字段默认一致，不依赖 yml） */
    @Test
    void rateLimitRetryFallsBackToThreeWhenPropertyNull() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(429, 0, rateLimitBody()));
        LlmProperties props = props("glm-key", 60_000);
        props.setRateLimitRetryAttempts(null);
        LlmChatClient client = new LlmChatClient(props);

        LlmClientException e = assertThrows(LlmClientException.class,
                () -> client.completeJson("glm", List.of(ChatMessage.user("抽取"))));

        assertEquals(4, stub.requests.size(), "null ⇒ 兜底 3 次限流重试（1+3 次 HTTP）");
        assertEquals(429, e.getStatusCode());
    }

    /** W7：属性被显式置 null 时代码侧仍兜底 2 次空内容重试（1+2 次 HTTP） */
    @Test
    void emptyContentRetryFallsBackToTwoWhenPropertyNull() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 0, thinkingBody("", null, "length", 32768)));
        LlmProperties props = props("glm-key", 60_000);
        props.setEmptyContentRetryAttempts(null);
        LlmChatClient client = new LlmChatClient(props);

        LlmResponse resp = client.complete("glm", List.of(ChatMessage.user("抽取")), true);

        assertEquals(3, stub.requests.size(), "null ⇒ 兜底 2 次空内容重试（1+2 次 HTTP）");
        assertTrue(resp.isContentBlank());
    }

    /** W8：HTTP 200 但响应体为空 ⇒ 并入空内容重试线（旧实现直接抛 LlmClientException 不重试） */
    @Test
    void emptyHttp200BodyJoinsBlankContentRetryLine() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 0, ""));
        stub.script.add(StubServer.response(200, 0, okBody("{\"teams\":[]}")));
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        String content = client.completeJson("glm", List.of(ChatMessage.user("抽取")));

        assertEquals("{\"teams\":[]}", content);
        assertEquals(2, stub.requests.size(), "200 空 body 应触发空内容重试而非直接失败");
    }

    /** 响应带 Retry-After 时优先尊重其值，而不是配置的 5s 指数退避 */
    @Test
    void retryAfterHeaderIsHonouredOverConfiguredBackoff() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.responseWithHeaders(429, 0, rateLimitBody(),
                Map.of("Retry-After", "1")));
        stub.script.add(StubServer.response(200, 0, okBody("{}")));
        LlmProperties props = props("glm-key", 60_000);
        props.setRateLimitBackoffMillis(5_000);
        LlmChatClient client = new LlmChatClient(props);

        long start = System.nanoTime();
        assertEquals("{}", client.completeJson("glm", List.of(ChatMessage.user("抽取"))));
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

        assertEquals(2, stub.requests.size());
        assertTrue(elapsedMillis >= 800, "须按 Retry-After=1s 等待，实测 " + elapsedMillis + "ms");
        assertTrue(elapsedMillis < 3_000, "不得退回配置的 5s 退避，实测 " + elapsedMillis + "ms");
    }

    /** 跨 job 全局并发闸：max-concurrent-calls=2 时 4 个并发调用在途数不超过 2 */
    @Test
    void concurrencyGateCapsParallelInFlightCalls() throws Exception {
        stub = startStub();
        // 预置足量响应：并发下脚本出队与 lastScripted 赋值有竞态，不能只放 1 个
        for (int i = 0; i < 6; i++) {
            stub.script.add(StubServer.response(200, 300, okBody("{}")));
        }
        LlmProperties props = props("glm-key", 60_000);
        props.setMaxConcurrentCalls(2);
        LlmChatClient client = new LlmChatClient(props);

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(() ->
                        client.completeJson("glm", List.of(ChatMessage.user("抽取")))));
            }
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(4, stub.requests.size(), "4 个逻辑调用都应完成");
        assertTrue(stub.maxInFlight.get() <= 2,
                "闸门=2 时服务端在途调用不得超过 2，实测 " + stub.maxInFlight.get());
    }

    /** 新增配置键必须显式落在生产 yml（Spring 显式值优先于 Java 字段默认，60s 超时事故教训） */
    @Test
    void rateLimitAndConcurrencyDefaultsMatchProductionYaml() throws Exception {
        LlmProperties props = new LlmProperties();
        assertEquals(3, props.getRateLimitRetryAttempts());
        assertEquals(5_000, props.getRateLimitBackoffMillis());
        assertEquals(4, props.getMaxConcurrentCalls());
        assertEquals(2, props.getEmptyContentRetryAttempts(), "空内容重试默认 2");
        assertEquals(2_000, props.getEmptyContentBackoffMillis(), "空内容退避默认 2s");
        assertNull(props.getReasoningEffort(), "reasoning_effort 默认不下发");

        String yaml;
        try (InputStream in = LlmChatClientTest.class.getResourceAsStream("/application.yml")) {
            assertNotNull(in, "classpath 应包含 src/main/resources/application.yml");
            yaml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(java.util.regex.Pattern.compile("(?m)^  rate-limit-retry-attempts: 3\\s*$").matcher(yaml).find(),
                "yml 须显式写 llm.rate-limit-retry-attempts: 3");
        assertTrue(java.util.regex.Pattern.compile("(?m)^  rate-limit-backoff-millis: 5000\\s*$").matcher(yaml).find(),
                "yml 须显式写 llm.rate-limit-backoff-millis: 5000");
        assertTrue(java.util.regex.Pattern.compile("(?m)^  max-concurrent-calls: 4\\s*$").matcher(yaml).find(),
                "yml 须显式写 llm.max-concurrent-calls: 4");
        assertTrue(java.util.regex.Pattern.compile("(?m)^  empty-content-retry-attempts: 2\\s*$").matcher(yaml).find(),
                "yml 须显式写 llm.empty-content-retry-attempts: 2");
        assertTrue(java.util.regex.Pattern.compile("(?m)^  empty-content-backoff-millis: 2000\\s*$").matcher(yaml).find(),
                "yml 须显式写 llm.empty-content-backoff-millis: 2000");
        assertFalse(java.util.regex.Pattern.compile("(?m)^  reasoning-effort:").matcher(yaml).find(),
                "reasoning_effort 属模型行为变更，生产 yml 须保持注释态（默认不下发）");
    }

    // ---------- 桩与公共工具 ----------

    /** 配置一份指向本地桩的双 profile 预设池（glm/deepseek；重试退避压到 10ms 保证测试速度） */
    // ---------- ⑨ 中转网关 Content-Type 兼容：octet-stream 响应仍正常解析 ----------

    @Test
    void octetStreamContentTypeResponseStillParses() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 0, okBody("{\"ok\":true}"), "application/octet-stream"));
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        String content = client.completeJson("glm", List.of(ChatMessage.user("回复 JSON")));

        assertEquals("{\"ok\":true}", content);
        assertEquals(1, stub.requests.size());
    }

    private LlmProperties props(String apiKey, int timeoutMillis) {
        LlmProperties p = new LlmProperties();
        p.setPrimary("glm");
        p.setCrosscheck("deepseek");
        p.getProviders().put("glm", profile(apiKey, stub.url(), "glm-5.3-flash"));
        p.getProviders().put("deepseek", profile(apiKey, stub.url(), "deepseek-flash"));
        p.setTimeoutMillis(timeoutMillis);
        p.setRetryBackoffMillis(10);
        // 429 退避同样压到 10ms，保证限流用例不拖慢测试（Retry-After 用例单独覆盖为 5s）
        p.setRateLimitBackoffMillis(10);
        // 空内容退避同样压到 10ms（生产默认 2s→4s）
        p.setEmptyContentBackoffMillis(10);
        return p;
    }

    // ---------- ⑩ 空内容（0 字符）独立重试线（2026-11-19 thinking 吃满 max_tokens 事故回归） ----------

    /** JSON 模式 content="" ⇒ 走独立空内容重试，第二次拿到正文即成功 */
    @Test
    void blankJsonContentIsRetriedOnDedicatedCounterAndRecovers() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 0, thinkingBody("", null, "length", 32768)));
        stub.script.add(StubServer.response(200, 0, okBody("{\"teams\":[]}")));
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        String content = client.completeJson("glm", List.of(ChatMessage.user("勘探第3/9片")));

        assertEquals("{\"teams\":[]}", content);
        assertEquals(2, stub.requests.size(), "0 字符正文应自动重发，不得直接交给 JSON 解析");
    }

    /** 持续 0 字符 ⇒ 默认 1+2=3 次 HTTP 后原样返回空正文（不抛异常，保留上层结构校验的重试机会） */
    @Test
    void blankJsonContentRetryExhaustedReturnsBlankWithoutThrowing() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 0,
                thinkingBody("", "先梳理这一页的组别与项目形态……", "length", 32768)));
        LlmProperties props = props("glm-key", 60_000);
        assertEquals(2, props.getEmptyContentRetryAttempts(), "默认 2 次额外重试");
        LlmChatClient client = new LlmChatClient(props);

        LlmResponse resp = client.complete("glm", List.of(ChatMessage.user("勘探")), true);

        assertEquals(3, stub.requests.size(), "1+2 次 HTTP 后放弃");
        assertTrue(resp.isContentBlank(), "耗尽后原样返回空正文：" + resp);
        assertEquals(32768, resp.getCompletionTokens());
        assertEquals("length", resp.getFinishReason(), "finish_reason 须透出，供判定是否撞顶");
        assertTrue(resp.getReasoningChars() > 0, "reasoning_content 只作诊断，不计入正文");
    }

    /** 空内容重试与 429 / 普通 retry 计数互不消耗：429 → 500 → 0 字符 → 正文，共 4 次 HTTP */
    @Test
    void blankContentRetryIsIndependentOfRateLimitAndRegularRetryCounters() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(429, 0, rateLimitBody()));
        stub.script.add(StubServer.response(500, 0, "{\"error\":\"boom\"}"));
        stub.script.add(StubServer.response(200, 0, thinkingBody("   ", null, "length", 32768)));
        stub.script.add(StubServer.response(200, 0, okBody("{}")));
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        assertEquals("{}", client.completeJson("glm", List.of(ChatMessage.user("抽取"))));
        assertEquals(4, stub.requests.size(), "429/500/空内容 各消耗自己的计数：共 4 次 HTTP");
    }

    /** {@code llm.empty-content-retry-attempts=0} ⇒ 关闭重试，1 次 HTTP 原样返回空正文 */
    @Test
    void blankContentRetryDisabledByZeroSendsSingleRequest() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 0, thinkingBody("", null, "length", 32768)));
        LlmProperties props = props("glm-key", 60_000);
        props.setEmptyContentRetryAttempts(0);
        LlmChatClient client = new LlmChatClient(props);

        assertEquals("", client.completeJson("glm", List.of(ChatMessage.user("抽取"))));
        assertEquals(1, stub.requests.size());
    }

    /** 思考模型只回 reasoning_content（content 字段整个缺失）⇒ 按空内容处理，不再误判协议异常 */
    @Test
    void reasoningContentOnlyResponseIsTreatedAsBlankContentNotProtocolError() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 0, thinkingBody(null, "推理很长……", "length", 32768)));
        stub.script.add(StubServer.response(200, 0, okBody("{\"groups\":[]}")));
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        assertEquals("{\"groups\":[]}", client.completeJson("glm", List.of(ChatMessage.user("抽取"))));
        assertEquals(2, stub.requests.size(), "content 缺失 + reasoning 有值 ⇒ 走空内容重试，不是协议异常");
    }

    /** 非 JSON 模式的空正文仍是合法结果：不得触发空内容重试（旧行为不变） */
    @Test
    void blankContentInTextModeIsNotRetried() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 0, thinkingBody("", null, "stop", 12)));
        LlmChatClient client = new LlmChatClient(props("glm-key", 60_000));

        assertEquals("", client.complete("glm", List.of(ChatMessage.user("生成"))).getContent());
        assertEquals(1, stub.requests.size(), "非 JSON 模式保持旧行为：空正文即成功返回");
    }

    // ---------- ⑪ reasoning_effort 透传：默认不下发（行为零变化），显式配置才进请求体 ----------

    @Test
    void reasoningEffortOmittedByDefaultAndSentWhenConfigured() throws Exception {
        stub = startStub();
        stub.script.add(StubServer.response(200, 0, okBody("{}")));
        LlmProperties def = props("glm-key", 60_000);
        assertNull(def.getReasoningEffort(), "默认不得设值：厂家默认 max=深度思考，降档须显式开启");
        new LlmChatClient(def).completeJson("glm", List.of(ChatMessage.user("抽取")));
        assertFalse(stub.requests.get(0).body.has("reasoning_effort"), "默认请求体须与改动前逐字一致");

        LlmProperties low = props("glm-key", 60_000);
        low.setReasoningEffort(" low ");
        stub.script.add(StubServer.response(200, 0, okBody("{}")));
        new LlmChatClient(low).completeJson("glm", List.of(ChatMessage.user("抽取")));
        assertEquals("low", stub.requests.get(1).body.path("reasoning_effort").asText(), "配置值 trim 后下发");
    }

    /** 思考模型响应形态（空正文事故复现）：content / reasoning_content / finish_reason / completion_tokens 可控，
     *  传 null 的字段不下发（模拟字段缺失而非空串） */
    private static String thinkingBody(String content, String reasoning, String finishReason,
                                       int completionTokens) throws IOException {
        Map<String, Object> message = new java.util.LinkedHashMap<>();
        message.put("role", "assistant");
        if (content != null) {
            message.put("content", content);
        }
        if (reasoning != null) {
            message.put("reasoning_content", reasoning);
        }
        Map<String, Object> choice = new java.util.LinkedHashMap<>();
        choice.put("index", 0);
        choice.put("message", message);
        if (finishReason != null) {
            choice.put("finish_reason", finishReason);
        }
        Map<String, Object> usage = Map.of("prompt_tokens", 5648, "completion_tokens", completionTokens);
        return MAPPER.writeValueAsString(Map.of("choices", List.of(choice), "usage", usage));
    }

    /** 复刻 2026-11-18 job15/16 事故中 GLM 官方返回的 429 响应体 */
    private static String rateLimitBody() {
        return "{\"error\":{\"code\":\"1302\",\"message\":\"您的账户已达到速率限制，请您控制请求频率\"}}";
    }

    private static LlmProperties.Provider profile(String apiKey, String baseUrl, String model) {
        LlmProperties.Provider c = new LlmProperties.Provider();
        c.setApiKey(apiKey);
        c.setBaseUrl(baseUrl);
        c.setModel(model);
        return c;
    }

    private static String okBody(String content) throws IOException {
        Map<String, Object> usage = Map.of("prompt_tokens", 120, "completion_tokens", 45);
        Map<String, Object> message = Map.of("role", "assistant", "content", content);
        Map<String, Object> choice = Map.of("index", 0, "message", message);
        return MAPPER.writeValueAsString(Map.of("choices", List.of(choice), "usage", usage));
    }

    private static StubServer startStub() throws IOException {
        return new StubServer();
    }

    private static final class RecordedRequest {
        final String method;
        final String path;
        final String authorization;
        final JsonNode body;

        RecordedRequest(String method, String path, String authorization, JsonNode body) {
            this.method = method;
            this.path = path;
            this.authorization = authorization;
            this.body = body;
        }
    }

    /** 脚本化桩：按 script 顺序出队响应；记录每个请求的方法/路径/头/JSON body */
    private static final class StubServer implements AutoCloseable {
        final HttpServer server;
        final ExecutorService executor = Executors.newCachedThreadPool();
        final List<RecordedRequest> requests = Collections.synchronizedList(new ArrayList<>());
        final Deque<ScriptedResponse> script = new ConcurrentLinkedDeque<>();
        final java.util.concurrent.atomic.AtomicInteger inFlight = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger maxInFlight = new java.util.concurrent.atomic.AtomicInteger();
        volatile ScriptedResponse lastScripted;

        StubServer() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            // 并发 executor：慢响应（超时用例）不阻塞后续请求的接收与记录
            server.setExecutor(executor);
            server.createContext("/", this::handle);
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        static ScriptedResponse response(int status, long delayMillis, String body) {
            return new ScriptedResponse(status, delayMillis, body, null, null);
        }

        static ScriptedResponse response(int status, long delayMillis, String body, String contentType) {
            return new ScriptedResponse(status, delayMillis, body, contentType, null);
        }

        static ScriptedResponse responseWithHeaders(int status, long delayMillis, String body,
                                                    Map<String, String> headers) {
            return new ScriptedResponse(status, delayMillis, body, null, headers);
        }

        private void handle(HttpExchange exchange) throws IOException {
            int concurrent = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(concurrent, Math::max);
            try {
                byte[] raw = exchange.getRequestBody().readAllBytes();
                JsonNode bodyNode;
                try {
                    bodyNode = MAPPER.readTree(raw);
                } catch (IOException e) {
                    bodyNode = MAPPER.nullNode();
                }
                requests.add(new RecordedRequest(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("Authorization"), bodyNode));

                ScriptedResponse scripted = script.poll();
                if (scripted != null) {
                    lastScripted = scripted;
                } else {
                    scripted = lastScripted; // 脚本耗尽后复用最后一个响应
                }
                if (scripted != null) {
                    if (scripted.delayMillis > 0) {
                        try {
                            Thread.sleep(scripted.delayMillis);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    byte[] out = scripted.body == null ? new byte[0] : scripted.body.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type",
                            scripted.contentType == null ? "application/json" : scripted.contentType);
                    if (scripted.headers != null) {
                        scripted.headers.forEach((k, v) -> exchange.getResponseHeaders().set(k, v));
                    }
                    exchange.sendResponseHeaders(scripted.status, out.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(out);
                    }
                } else {
                    exchange.sendResponseHeaders(500, -1);
                    exchange.close();
                }
            } finally {
                inFlight.decrementAndGet();
            }
        }

        @Override
        public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    private record ScriptedResponse(int status, long delayMillis, String body, String contentType,
                                    Map<String, String> headers) {
    }
}
