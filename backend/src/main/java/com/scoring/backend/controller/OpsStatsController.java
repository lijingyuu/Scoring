package com.scoring.backend.controller;

import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.domain.vo.OpsOverviewVO;
import com.scoring.backend.service.ops.OpsStatsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 运维总览端点（/api/v1/ops/stats/overview，契约 B-Matches overview 组）。只读。
 */
@RestController
@RequestMapping("/api/v1/ops/stats")
public class OpsStatsController {

    private final OpsStatsService statsService;

    public OpsStatsController(OpsStatsService statsService) {
        this.statsService = statsService;
    }

    @GetMapping("/overview")
    public ApiResponse<OpsOverviewVO> overview() {
        return ApiResponse.ok(statsService.overview());
    }
}
