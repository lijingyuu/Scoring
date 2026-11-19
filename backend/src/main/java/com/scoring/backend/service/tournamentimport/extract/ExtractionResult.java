package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.Draft;

import java.util.List;

/**
 * 抽取编排结果：中间 Schema 草稿 + 人工补录失败清单。
 *
 * <p>failures 收录"解析失败段转人工补录：&lt;段标签&gt;"之类的条目——某段 LLM 输出两次均不合法、
 * 或字段缺 evidence 被置空时记录于此，复核页据此提示用户补录；对应字段/成员在草稿中保持
 * 缺席或 null（宁 null 勿猜）。除 LLM 配额熔断（{@link ExtractionAbortException}）外，
 * 编排器不抛异常，一律以 failures 表达问题。</p>
 */
public class ExtractionResult {

    private final Draft draft;

    private final List<String> failures;

    public ExtractionResult(Draft draft, List<String> failures) {
        this.draft = draft;
        this.failures = List.copyOf(failures);
    }

    public Draft getDraft() {
        return draft;
    }

    /** 不可变失败清单（每条为面向复核页的中文提示） */
    public List<String> getFailures() {
        return failures;
    }
}
