package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.config.LlmProperties;
import com.scoring.backend.service.tournamentimport.Draft;
import com.scoring.backend.service.tournamentimport.llm.LlmChatClient;
import com.scoring.backend.service.tournamentimport.parse.DocumentParseService;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 真实 LLM 抽取链路冒烟（手动诊断工具，默认禁用，全量回归不触网）。
 *
 * <p>运行（工作目录 backend/，PowerShell 先设槽位环境变量）：
 * <pre>
 * $env:LLM_PRIMARY='qwen'; $env:LLM_CROSSCHECK='glm'
 * $env:QWEN_BASE_URL='https://token-plan.maas.qianwenaiapi.com/compatible-mode/v1'
 * mvn test "-Dtest=LiveExtractionSmokeTest" "-Dllm.live=true"
 * </pre>
 * 密钥从 backend/config/application.yml 读取（进程内，不打印）；
 * 样本固定为南大新生杯秩序册（校本）。输出草稿骨架摘要与 extractionFailures。
 */
@Tag("live")
@EnabledIfSystemProperty(named = "llm.live", matches = "true")
class LiveExtractionSmokeTest {

    @Test
    @SuppressWarnings("unchecked")
    void extractFreshmanCupEndToEnd() throws Exception {
        Path sample = Path.of("../samples/2026南京大学新生杯羽毛球比赛_秩序册_校本/original.pdf");
        assumeTrue(Files.exists(sample), "样本不存在，跳过");
        Path localCfg = Path.of("config/application.yml");
        assumeTrue(Files.exists(localCfg), "无本地密钥文件，跳过");

        Map<String, Object> root;
        try (InputStream in = Files.newInputStream(localCfg)) {
            root = new Yaml().load(in);
        }
        Map<String, Object> llm = (Map<String, Object>) root.get("llm");
        Map<String, Object> providers = (Map<String, Object>) llm.get("providers");

        LlmProperties props = new LlmProperties();
        props.setPrimary(envOr("LLM_PRIMARY", "glm"));
        props.setCrosscheck(envOr("LLM_CROSSCHECK", "deepseek"));
        props.getProviders().put("glm", profile(keyOf(providers, "glm"),
                envOr("GLM_BASE_URL", "https://open.bigmodel.cn/api/paas/v4/"), envOr("GLM_MODEL", "glm-5.3-flash")));
        props.getProviders().put("qwen", profile(keyOf(providers, "qwen"),
                envOr("QWEN_BASE_URL", "https://dashscope.aliyuncs.com/compatible-mode/v1"), envOr("QWEN_MODEL", "qwen3.8-flash")));
        props.getProviders().put("deepseek", profile(keyOf(providers, "deepseek"),
                envOr("DS_BASE_URL", "https://api.deepseek.com"), envOr("DS_MODEL", "deepseek-flash")));

        ParsedDocument parsed = new DocumentParseService().parse(Files.readAllBytes(sample), sample.getFileName().toString());
        System.out.println("[LIVE] 解析: docType=" + parsed.getDocType() + " pages=" + parsed.getPageCount()
                + " units=" + parsed.getUnits().size());

        ExtractionResult result = new ExtractionOrchestrator(new LlmChatClient(props), props).extract(parsed);
        Draft d = result.getDraft();
        System.out.println("[LIVE] sportType=" + (d.getSportType() == null ? null : d.getSportType().getValue())
                + " participantType=" + (d.getParticipantType() == null ? null : d.getParticipantType().getValue())
                + " tournament=" + (d.getTournament() == null || d.getTournament().getName() == null ? null : d.getTournament().getName().getValue()));
        System.out.println("[LIVE] divisions=" + (d.getDivisions() == null ? 0 : d.getDivisions().size())
                + " teams=" + (d.getTeams() == null ? 0 : d.getTeams().size())
                + " stats=" + (d.getStats() == null ? null : d.getStats().getLowConfidenceCount() + "/" + d.getStats().getNullCount() + "/" + d.getStats().getDisagreementCount()));
        System.out.println("[LIVE] extractionFailures=" + result.getFailures());

        assertTrue(result.getFailures().isEmpty(), "存在抽取失败段: " + result.getFailures());
        assertNotNull(d.getSportType(), "sportType 未抽到");
        assertNotNull(d.getSportType().getValue(), "sportType value 为 null");
    }

    private static String envOr(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    @SuppressWarnings("unchecked")
    private static String keyOf(Map<String, Object> providers, String name) {
        Map<String, Object> cfg = (Map<String, Object>) providers.get(name);
        Object k = cfg == null ? null : cfg.get("api-key");
        return k == null ? "" : String.valueOf(k);
    }

    private static LlmProperties.Provider profile(String apiKey, String baseUrl, String model) {
        LlmProperties.Provider p = new LlmProperties.Provider();
        p.setApiKey(apiKey);
        p.setBaseUrl(baseUrl);
        p.setModel(model);
        return p;
    }
}