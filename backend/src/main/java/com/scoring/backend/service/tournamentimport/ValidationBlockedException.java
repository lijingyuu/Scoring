package com.scoring.backend.service.tournamentimport;

/**
 * 草稿存在 blocking 校验项时转换中止（《中间Schema v1.0》§8 转换前置 + §8.5 阻断清单）。
 * 携带完整 {@link ValidationResult}，供复核页逐条展示阻断原因。
 */
public class ValidationBlockedException extends RuntimeException {

    private final ValidationResult result;

    public ValidationBlockedException(ValidationResult result) {
        super("草稿存在阻断项，禁止转换提交：" + result);
        this.result = result;
    }

    public ValidationResult getResult() {
        return result;
    }
}
