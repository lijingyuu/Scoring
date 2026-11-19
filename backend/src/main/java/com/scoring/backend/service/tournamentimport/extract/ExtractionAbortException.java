package com.scoring.backend.service.tournamentimport.extract;

/**
 * 抽取编排中止异常（实施方案 §6：单任务 LLM 调用上限 40 次，超出整单 FAILED(QUOTA)）。
 * code 当前仅 "LLM_QUOTA"；上层捕获后把导入 job 置为失败并提示用户，而不是降级出半成品草稿。
 */
public class ExtractionAbortException extends RuntimeException {

    public static final String LLM_QUOTA = "LLM_QUOTA";

    private final String code;

    public ExtractionAbortException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
