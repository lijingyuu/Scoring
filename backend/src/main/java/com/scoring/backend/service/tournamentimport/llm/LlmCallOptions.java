package com.scoring.backend.service.tournamentimport.llm;

/**
 * 任务级传输参数覆盖（不可变值对象）。
 *
 * <p>背景（job6 B）：规则映射任务输入是整卷文本 + 长结构化 JSON 输出，非流式生成实测最慢，
 * 全局 180s / retry-attempts=2 时「3 次全量重试」会把单任务拖到 ~9min 仍失败。这里给传输层
 * 一个最小的 per-task 覆盖口子：{@code options > profile 级同名属性 > 全局默认}，
 * 只覆盖 timeout/retry 两项（其余 max_tokens/temperature 不动），不影响其他任务。</p>
 *
 * <p>job24 复用同一机制给勘探（{@link #TASK_RECON}）开口子：长文档分片勘探输入 ~10K 字符，
 * GLM 端点慢时段单次可达 ~287s，旧口径（无任务级覆盖 → 全局 180s）会连吃 3 次读超时，
 * 骨架缺片整单近空壳。</p>
 *
 * <p>{@link #NONE} 表示不覆盖任何参数，与既有两参入口行为完全一致。</p>
 */
public final class LlmCallOptions {

    /** 规则映射任务名（yml 覆盖路径：{@code llm.tasks.rule-mapping.timeout-millis / retry-attempts}） */
    public static final String TASK_RULE_MAPPING = "rule-mapping";

    /**
     * 勘探任务名（含长文档分片勘探；yml 覆盖路径：
     * {@code llm.tasks.recon.timeout-millis / retry-attempts}）。job24：分片勘探单次 ~287s
     * 超全局 180s，需单独放宽。
     */
    public static final String TASK_RECON = "recon";

    /** 不覆盖任何传输参数（等价旧行为） */
    public static final LlmCallOptions NONE = new LlmCallOptions(null, null, null);

    private final String taskName;
    private final Integer timeoutMillis;
    private final Integer retryAttempts;

    private LlmCallOptions(String taskName, Integer timeoutMillis, Integer retryAttempts) {
        this.taskName = taskName;
        this.timeoutMillis = timeoutMillis;
        this.retryAttempts = retryAttempts;
    }

    /** 构造覆盖项；两项都为 null 时返回 {@link #NONE}（避免无意义对象） */
    public static LlmCallOptions of(String taskName, Integer timeoutMillis, Integer retryAttempts) {
        if (timeoutMillis == null && retryAttempts == null) {
            return NONE;
        }
        return new LlmCallOptions(taskName, timeoutMillis, retryAttempts);
    }

    public String taskName() {
        return taskName;
    }

    public Integer timeoutMillis() {
        return timeoutMillis;
    }

    public Integer retryAttempts() {
        return retryAttempts;
    }

    /** 是否不含任何覆盖（true = 与两参入口等价） */
    public boolean isEmpty() {
        return timeoutMillis == null && retryAttempts == null;
    }

    @Override
    public String toString() {
        return "LlmCallOptions{task=" + taskName + ", timeoutMillis=" + timeoutMillis
                + ", retryAttempts=" + retryAttempts + '}';
    }
}
