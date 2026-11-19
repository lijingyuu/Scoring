package com.scoring.backend.service.tournamentimport.llm;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * LLM 三厂家连通性冒烟（手动诊断工具，非常规回归）。
 *
 * <p>仅当 backend/config/application.yml（本地密钥覆盖文件，gitignored）存在时运行；
 * CI / 无密钥环境自动跳过。进程自行读取密钥，<b>绝不打印密钥值</b>，
 * 输出仅含 provider 名 / HTTP 状态 / 响应片段 / token usage。
 *
 * <p>运行：{@code mvn test -Dtest=LlmConnectivitySmokeTest -Dllm.smoke=true}（工作目录 backend/）。
 * 默认禁用（全量回归不触网）；仅手动诊断时以 -Dllm.smoke=true 启用。
 */
@Tag("smoke")
@EnabledIfSystemProperty(named = "llm.smoke", matches = "true")
class LlmConnectivitySmokeTest {

    /** 与 application.yml 默认值一致的厂家端点（可被 -Dllm.smoke.<name>.baseUrl 覆盖）。 */
    private static final Map<String, String[]> DEFAULTS = new LinkedHashMap<>();
    static {
        DEFAULTS.put("glm", new String[]{"https://open.bigmodel.cn/api/paas/v4/", "glm-5.3-flash"});
        DEFAULTS.put("qwen", new String[]{"https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen3.8-flash"});
        DEFAULTS.put("deepseek", new String[]{"https://api.deepseek.com", "deepseek-flash"});
    }

    @Test
    @SuppressWarnings("unchecked")
    void smokeAllConfiguredProviders() throws Exception {
        Path local = Path.of("config/application.yml");
        assumeTrue(Files.exists(local), "无本地密钥文件，跳过冒烟");

        Map<String, Object> root;
        try (InputStream in = Files.newInputStream(local)) {
            root = new Yaml().load(in);
        }
        Map<String, Object> llm = (Map<String, Object>) root.get("llm");
        Map<String, Object> providers = (Map<String, Object>) llm.get("providers");

        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        int tested = 0;
        java.util.List<String> failures = new java.util.ArrayList<>();
        for (Map.Entry<String, String[]> e : DEFAULTS.entrySet()) {
            String name = e.getKey();
            Map<String, Object> cfg = (Map<String, Object>) providers.get(name);
            String apiKey = cfg == null ? "" : String.valueOf(cfg.getOrDefault("api-key", ""));
            if (apiKey == null || apiKey.isBlank() || "null".equals(apiKey)) {
                System.out.println("[SMOKE] " + name + ": SKIP（未配置 key）");
                continue;
            }
            String baseUrl = System.getProperty("llm.smoke." + name + ".baseUrl", e.getValue()[0]);
            String model = System.getProperty("llm.smoke." + name + ".model", e.getValue()[1]);
            String url = baseUrl.endsWith("/") ? baseUrl + "chat/completions" : baseUrl + "/chat/completions";

            // 最小请求：要求回一个 JSON；messages 含 "JSON" 字面量（百炼硬性要求，智谱/DS 亦兼容）
            String body = "{\"model\":\"" + model + "\",\"max_tokens\":300,\"temperature\":0,"
                    + "\"response_format\":{\"type\":\"json_object\"},"
                    + "\"messages\":[{\"role\":\"user\",\"content\":\"只回复一个 JSON 对象：{\\\"ok\\\":true}，不要任何其他文字。\"}]}";
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(60))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> resp;
            try {
                resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            } catch (Exception ex) {
                System.out.println("[SMOKE] " + name + ": 请求异常 " + ex.getClass().getSimpleName() + " " + ex.getMessage());
                failures.add(name + " 请求异常");
                tested++;
                continue;
            }
            String snippet = resp.body() == null ? "" : resp.body();
            if (snippet.length() > 400) {
                snippet = snippet.substring(0, 400) + "…";
            }
            System.out.println("[SMOKE] " + name + " (" + model + " @ " + baseUrl + "): HTTP " + resp.statusCode());
            System.out.println("[SMOKE] " + name + " 响应片段: " + snippet);
            if (resp.statusCode() != 200) {
                failures.add(name + " HTTP " + resp.statusCode());
            }
            tested++;
        }
        assumeTrue(tested > 0, "三家均未配置 key，跳过");
        System.out.println("[SMOKE] 完成：共测试 " + tested + " 家，失败 " + failures.size() + " 家 " + failures);
        assertEquals(java.util.List.of(), failures, "存在连通失败的厂家（详见上方各家响应片段）");
    }
}