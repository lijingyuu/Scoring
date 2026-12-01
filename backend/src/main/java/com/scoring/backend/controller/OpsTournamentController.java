package com.scoring.backend.controller;

import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.domain.vo.OpsDeletePreviewVO;
import com.scoring.backend.domain.vo.OpsDeleteResultVO;
import com.scoring.backend.domain.vo.OpsPageVO;
import com.scoring.backend.domain.vo.OpsTournamentDetailVO;
import com.scoring.backend.domain.vo.OpsTournamentListItemVO;
import com.scoring.backend.service.ops.OpsTournamentDeleteService;
import com.scoring.backend.service.ops.OpsTournamentQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 运维后台赛事端点（/api/v1/ops/tournaments，契约 B-Tournaments）。
 * 鉴权由 OpsAuthInterceptor 统一硬门禁；删除是全系统风险最高的操作：
 * 预览（GET delete-preview）→ 确认名 + 可选强制（POST delete，快照可恢复），前端必须先预览再删。
 */
@RestController
@RequestMapping("/api/v1/ops/tournaments")
public class OpsTournamentController {

    private final OpsTournamentQueryService queryService;
    private final OpsTournamentDeleteService deleteService;

    public OpsTournamentController(OpsTournamentQueryService queryService,
                                   OpsTournamentDeleteService deleteService) {
        this.queryService = queryService;
        this.deleteService = deleteService;
    }

    @GetMapping
    public ApiResponse<OpsPageVO<OpsTournamentListItemVO>> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) String archived,
            @RequestParam(required = false) String creatorId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(queryService.listTournaments(keyword, status, archived, creatorId, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<OpsTournamentDetailVO> detail(@PathVariable String id) {
        return ApiResponse.ok(queryService.detail(id));
    }

    /** body: { archived: boolean } → { archived }；审计 tournament.archive / tournament.unarchive */
    @PutMapping("/{id}/archive")
    public ApiResponse<Map<String, Object>> setArchived(@PathVariable String id,
                                                        @RequestBody(required = false) Map<String, Object> body) {
        if (!(body != null && body.get("archived") instanceof Boolean archived)) {
            throw new IllegalArgumentException("archived 不能为空");
        }
        return ApiResponse.ok(queryService.setArchived(id, archived));
    }

    @GetMapping("/{id}/delete-preview")
    public ApiResponse<OpsDeletePreviewVO> deletePreview(@PathVariable String id) {
        return ApiResponse.ok(deleteService.preview(id));
    }

    /** body: { confirmName: string, force?: boolean } → { snapshotId, rowCount, tables } */
    @PostMapping("/{id}/delete")
    public ApiResponse<OpsDeleteResultVO> delete(@PathVariable String id,
                                                 @RequestBody(required = false) Map<String, Object> body) {
        if (!(body != null && body.get("confirmName") instanceof String confirmName)) {
            throw new IllegalArgumentException("confirmName 不能为空");
        }
        boolean force = Boolean.TRUE.equals(body.get("force"));
        return ApiResponse.ok(deleteService.delete(id, confirmName, force));
    }
}
