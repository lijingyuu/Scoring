package com.scoring.backend.controller;

import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.service.tournamentimport.RelayUnmappableException;
import com.scoring.backend.service.tournamentimport.ValidationBlockedException;
import com.scoring.backend.service.tournamentimport.ValidationResult;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 导入端点专属错误映射（只作用于 TournamentImportController，避免改动全局处理器）：
 * 校验阻断时把完整 blockings 返回给复核页，接力模板预置 UNMAPPABLE 走 400 可预期提示。
 */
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
