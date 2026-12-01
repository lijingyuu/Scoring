package com.scoring.backend.controller;

import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.domain.vo.OpsPageVO;
import com.scoring.backend.domain.vo.OpsRestoreResultVO;
import com.scoring.backend.domain.vo.OpsTrashItemVO;
import com.scoring.backend.service.ops.OpsTournamentDeleteService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 运维回收站端点（/api/v1/ops/trash，契约 B-Tournaments 回收站组）。
 * 恢复按快照逆序回插整场赛事；快照非 DELETED 或目标 id 已存在一律 409。
 */
@RestController
@RequestMapping("/api/v1/ops/trash")
public class OpsTrashController {

    private final OpsTournamentDeleteService deleteService;

    public OpsTrashController(OpsTournamentDeleteService deleteService) {
        this.deleteService = deleteService;
    }

    @GetMapping
    public ApiResponse<OpsPageVO<OpsTrashItemVO>> list(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(deleteService.listTrash(page, size));
    }

    @PostMapping("/{snapshotId}/restore")
    public ApiResponse<OpsRestoreResultVO> restore(@PathVariable Long snapshotId) {
        return ApiResponse.ok(deleteService.restore(snapshotId));
    }
}
