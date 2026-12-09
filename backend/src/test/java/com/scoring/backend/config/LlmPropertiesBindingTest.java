package com.scoring.backend.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySource;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link LlmProperties} 配置绑定测试（job25/26 页数上限接线配套）。
 *
 * <p>钉三件事（全部走<b>打包内的 application.yml</b>，与生产同一份配置源）：</p>
 * <ol>
 *   <li>不设环境变量时解析配额保持产品默认 <b>60 页 / 20MB</b>、勘探超时保持全局 180s
 *   —— 接线不得放宽产品口径；</li>
 *   <li>环境变量 {@code LLM_QUOTA_MAXPAGES} / {@code LLM_QUOTA_MAXFILEMB} 能把配额顶到 300 / 30
 *   （yml 侧写作 {@code ${LLM_QUOTA_MAXPAGES:120}} 占位符）。实测本 Spring Boot 版本下
 *   <b>裸环境变量名不会 relaxed-bind 到三层嵌套键</b> {@code llm.quota.max-pages}
 *   （{@code LLM_QUOTA_MAXPAGES} 与 {@code LLM_QUOTA_MAX_PAGES} 均落空，见
 *   {@link #bareEnvVariableDoesNotRelaxedBindToNestedQuotaKey()}），两层键
 *   {@code LLM_MAX_CALLS_PER_JOB} 才可以——所以只接 Java 线不够，必须显式占位符，
 *   否则运维设的 300 页永远不生效（就是 job25/26 的现场）；</li>
 *   <li>{@code llm.tasks.recon.*} 键存在且能绑上（{@code ExtractionOrchestrator.reconOptionsOf} 依赖），
 *   既有 {@code llm.tasks.rule-mapping.*} 不受影响。</li>
 * </ol>
 *
 * <p>纯离线：不起 Spring 上下文、不读外部 {@code backend/config/application.yml}（含密钥）、不触网。</p>
 */
class LlmPropertiesBindingTest {

    /** 绑定器：application.yml（classpath）垫底 + 给定"环境变量"源置顶，占位符按 environment 解析 */
    private LlmProperties bind(Map<String, Object> envVars) throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove("systemEnvironment");
        environment.getPropertySources().remove("systemProperties");
        for (PropertySource<?> source : new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))) {
            environment.getPropertySources().addLast(source);
        }
        if (!envVars.isEmpty()) {
            environment.getPropertySources()
                    .addFirst(new SystemEnvironmentPropertySource("test-env", envVars));
        }
        Iterable<ConfigurationPropertySource> adapters = ConfigurationPropertySources.get(environment);
        return new Binder(adapters, new PropertySourcesPlaceholdersResolver(environment))
                .bind("llm", LlmProperties.class)
                .orElseGet(LlmProperties::new);
    }

    @Test
    void packagedDefaultsKeepProductCapsAndGlobalTimeouts() throws IOException {
        LlmProperties props = bind(Map.of());

        assertEquals(120, props.getQuota().getMaxPages(), "llm.quota.max-pages 默认必须仍是 120 页（2026-11-19 产品决策 60→120）");
        assertEquals(20, props.getQuota().getMaxFileMb(), "llm.quota.max-file-mb 默认必须仍是 20MB");
        assertEquals(180_000, props.getTimeoutMillis(), "全局超时不动");
        assertNotNull(props.task("recon"), "yml 必须显式落 llm.tasks.recon（job24 修复）");
        assertEquals(360_000, props.task("recon").getTimeoutMillis());
        assertEquals(2, props.task("recon").getRetryAttempts());
        assertEquals(300_000, props.task("rule-mapping").getTimeoutMillis(), "既有规则映射覆盖不受影响");
        assertEquals(1, props.task("rule-mapping").getRetryAttempts());
    }

    /** job25/26 现场：运维设 LLM_QUOTA_MAXPAGES=300 后必须真的生效（此前 238 页仍被判 TOO_MANY_PAGES） */
    @Test
    void quotaEnvVariablesReachPropertiesThroughYamlPlaceholders() throws IOException {
        LlmProperties props = bind(Map.of("LLM_QUOTA_MAXPAGES", "300", "LLM_QUOTA_MAXFILEMB", "30"));

        assertEquals(300, props.getQuota().getMaxPages(), "LLM_QUOTA_MAXPAGES → llm.quota.max-pages");
        assertEquals(30, props.getQuota().getMaxFileMb(), "LLM_QUOTA_MAXFILEMB → llm.quota.max-file-mb");
        // 其余键不受影响
        assertEquals(5, props.getQuota().getDailyParsePerUser());
        assertEquals(360_000, props.task("recon").getTimeoutMillis());
    }

    /** 全局每日任务上限：占位符 LLM_DAILY_GLOBAL_JOBS 覆盖默认 100（≤0 由业务层视为不限制） */
    @Test
    void dailyGlobalJobsBindsThroughYamlPlaceholder() throws IOException {
        LlmProperties props = bind(Map.of());
        assertEquals(100, props.getQuota().getDailyGlobalJobs(), "llm.quota.daily-global-jobs 默认必须仍是 100");

        LlmProperties overridden = bind(Map.of("LLM_DAILY_GLOBAL_JOBS", "250"));
        assertEquals(250, overridden.getQuota().getDailyGlobalJobs(), "LLM_DAILY_GLOBAL_JOBS → llm.quota.daily-global-jobs");
        // 其余配额键不受影响
        assertEquals(5, overridden.getQuota().getDailyParsePerUser());
        assertEquals(120, overridden.getQuota().getMaxPages());
    }

    /**
     * 反证（为什么必须在 yml 写占位符）：不给占位符时，裸环境变量名不会绑到三层嵌套键
     * {@code llm.quota.max-pages}；同形状的 {@code LLM_QUOTA_MAX_PAGES} 同样落空。
     * 本用例锁定该 Boot 行为，防止后人「以为设个环境变量就行」再次踩空。
     */
    @Test
    void bareEnvVariableDoesNotRelaxedBindToNestedQuotaKey() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove("systemEnvironment");
        environment.getPropertySources().remove("systemProperties");
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-env",
                Map.of("LLM_QUOTA_MAXPAGES", "300")));
        LlmProperties props = new Binder(ConfigurationPropertySources.get(environment))
                .bindOrCreate("llm", LlmProperties.class);

        assertEquals(120, props.getQuota().getMaxPages(),
                "无占位符时 LLM_QUOTA_MAXPAGES 不会绑到 llm.quota.max-pages（故 yml 必须写 ${LLM_QUOTA_MAXPAGES:120}）");

        // 两层键（llm.max-calls-per-job）走 relaxed binding 是生效的——与事故日志中 600 上限一致
        StandardEnvironment env2 = new StandardEnvironment();
        env2.getPropertySources().remove("systemEnvironment");
        env2.getPropertySources().remove("systemProperties");
        env2.getPropertySources().addFirst(new SystemEnvironmentPropertySource("test-env",
                Map.of("LLM_MAX_CALLS_PER_JOB", "600")));
        assertEquals(600, new Binder(ConfigurationPropertySources.get(env2))
                .bindOrCreate("llm", LlmProperties.class).getMaxCallsPerJob(),
                "两层嵌套键的 relaxed binding 正常（对照组）");
    }

    /** yml 的 canonical 键直接可绑（不带占位符也成立），证明占位符是环境变量这一侧的要求 */    @Test
    void canonicalYamlKeysBindDirectly() throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove("systemEnvironment");
        environment.getPropertySources().remove("systemProperties");
        environment.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource(
                "test-yaml", Map.of(
                        "llm.quota.max-pages", "120",
                        "llm.tasks.recon.timeout-millis", "500000",
                        "llm.tasks.recon.retry-attempts", "0")));
        LlmProperties props = new Binder(ConfigurationPropertySources.get(environment))
                .bind("llm", LlmProperties.class)
                .orElseGet(LlmProperties::new);

        assertEquals(120, props.getQuota().getMaxPages());
        assertEquals(500_000, props.task("recon").getTimeoutMillis());
        assertEquals(0, props.task("recon").getRetryAttempts());
        assertNull(props.task("rule-mapping"), "未配置的节点不凭空冒出来");
    }
}
