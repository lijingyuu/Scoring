package com.scoring.backend.controller;

import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.domain.vo.OpsAiConfigVO;
import com.scoring.backend.domain.vo.OpsAiDraftVO;
import com.scoring.backend.domain.vo.OpsAiJobVO;
import com.scoring.backend.domain.vo.OpsPageVO;
import com.scoring.backend.service.ops.OpsImportQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 运维后台 AI 导入只读端点（/api/v1/ops/ai，契约 B-Users）。
 * 鉴权由 OpsAuthInterceptor 统一硬门禁；本组全部只读，不产生审计成功记录。
 */
@RestController
@RequestMapping("/api/v1/ops/ai")
public class OpsAiController {

    private final OpsImportQueryService importQueryService;

    public OpsAiController(OpsImportQueryService importQueryService) {
        this.importQueryService = importQueryService;
    }

    @GetMapping("/jobs")
    public ApiResponse<OpsPageVO<OpsAiJobVO>> jobs(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(importQueryService.listJobs(status, userId, page, size));
    }

    @GetMapping("/drafts")
    public ApiResponse<OpsPageVO<OpsAiDraftVO>> drafts(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(importQueryService.listDrafts(status, userId, page, size));
    }

    @GetMapping("/config")
    public ApiResponse<OpsAiConfigVO> config() {
        return ApiResponse.ok(importQueryService.config());
    }
}
