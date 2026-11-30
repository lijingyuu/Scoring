package com.scoring.backend.controller;

import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.service.tournamentimport.RelayUnmappableException;
import com.scoring.backend.service.tournamentimport.ValidationBlockedException;
import com.scoring.backend.service.tournamentimport.ValidationResult;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 导入端点专属错误映射（只作用于 TournamentImportController，避免改动全局处理器）：
 * 校验阻断时把完整 blockings 返回给复核页，接力模板预置 UNMAPPABLE 走 400 可预期提示。
 *
 * <p>必须显式排在 GlobalExceptionHandler 之前：后者有无条件的 {@code @ExceptionHandler(Exception.class)}
 * 兜底，两个 advice 都未排序时按扫描顺序取先命中的，导入域异常会被它当成未知异常吞成 500
 * （复核页拿不到 blockings，问题无法定位）。本类只声明 ValidationBlockedException 与
 * RelayUnmappableException 两个处理器，其余异常在此 resolveMethod 返回 null、继续落到全局处理器，
 * 因此提前排序不会遮盖 400/401/403/409/429 等既有映射。</p>
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = TournamentImportController.class)
public class TournamentImportExceptionHandler {

    @ExceptionHandler(ValidationBlockedException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiResponse<ValidationResult> handleValidationBlocked(ValidationBlockedException e) {
        return new ApiResponse<>(400, "草稿存在阻断项，请修正后再提交", e.getResult());
    }

    @ExceptionHandler(RelayUnmappableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ApiResponse<Void> handleRelayUnmappable(RelayUnmappableException e) {
        return new ApiResponse<>(400, e.getMessage(), null);
    }
}
