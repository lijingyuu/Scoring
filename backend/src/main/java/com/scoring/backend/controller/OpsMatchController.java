package com.scoring.backend.controller;

import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.domain.vo.OpsMatchListItemVO;
import com.scoring.backend.domain.vo.OpsPageVO;
import com.scoring.backend.domain.vo.OpsResetResultVO;
import com.scoring.backend.service.ops.OpsMatchService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 运维后台比赛端点（/api/v1/ops/tournaments/{id}/matches、/api/v1/ops/matches/*，契约 B-Matches）。
 * 重置复用 MatchSettlementService 的重开级联（不自研清理）；持锁冲突 409，force=true 先清锁。
 */
@RestController
@RequestMapping("/api/v1/ops")
public class OpsMatchController {

    private final OpsMatchService matchService;

    public OpsMatchController(OpsMatchService matchService) {
        this.matchService = matchService;
    }

    @GetMapping("/tournaments/{id}/matches")
    public ApiResponse<OpsPageVO<OpsMatchListItemVO>> list(
            @PathVariable String id,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) String divisionId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(matchService.listMatches(id, divisionId, status, page, size));
    }

    /** body: {force?: boolean} → { matchId, status: 0 }；审计 match.reset */
    @PostMapping("/matches/{id}/reset")
    public ApiResponse<OpsResetResultVO> reset(@PathVariable String id,
                                               @RequestBody(required = false) Map<String, Object> body) {
        boolean force = Boolean.TRUE.equals(body == null ? null : body.get("force"));
        return ApiResponse.ok(matchService.reset(id, force));
    }

    /** → null；审计 match.release_lock */
    @PostMapping("/matches/{id}/release-lock")
    public ApiResponse<Void> releaseLock(@PathVariable String id) {
        matchService.releaseLock(id);
        return ApiResponse.ok(null);
    }
}
