package com.scoring.backend.controller;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.common.ApiResponse;
import com.scoring.backend.domain.entity.OpsAuditLog;
import com.scoring.backend.domain.vo.OpsAuditLogVO;
import com.scoring.backend.domain.vo.OpsPageVO;
import com.scoring.backend.mapper.OpsAuditLogMapper;
import com.scoring.backend.service.ops.OpsImportQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * 运维审计日志查询（/api/v1/ops/audit-logs，契约 B-Users）。
 * 只读；action/targetType/targetId 精确过滤，id 倒序。summary_json 解析失败静默给 null，
 * 不让单条脏数据拖垮清单。
 */
@RestController
@RequestMapping("/api/v1/ops/audit-logs")
public class OpsAuditController {

    private final OpsAuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;

    public OpsAuditController(OpsAuditLogMapper auditLogMapper, ObjectMapper objectMapper) {
        this.auditLogMapper = auditLogMapper;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public ApiResponse<OpsPageVO<OpsAuditLogVO>> list(
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String targetType,
            @RequestParam(required = false) String targetId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        LambdaQueryWrapper<OpsAuditLog> wrapper = new LambdaQueryWrapper<>();
        if (StrUtil.isNotBlank(action)) {
            wrapper.eq(OpsAuditLog::getAction, action.trim());
        }
        if (StrUtil.isNotBlank(targetType)) {
            wrapper.eq(OpsAuditLog::getTargetType, targetType.trim());
        }
        if (StrUtil.isNotBlank(targetId)) {
            wrapper.eq(OpsAuditLog::getTargetId, targetId.trim());
        }
        OpsPageVO<OpsAuditLog> result = OpsImportQueryService.pageOf(auditLogMapper, wrapper,
                w -> w.orderByDesc(OpsAuditLog::getId), page, size);
        List<OpsAuditLogVO> items = new ArrayList<>(result.getItems().size());
        for (OpsAuditLog log : result.getItems()) {
            items.add(toVO(log));
        }
        return ApiResponse.ok(OpsPageVO.of(result.getTotal(), result.getPage(), result.getSize(), items));
    }

    private OpsAuditLogVO toVO(OpsAuditLog log) {
        OpsAuditLogVO vo = new OpsAuditLogVO();
        vo.setId(log.getId());
        vo.setAdminUsername(log.getAdminUsername());
        vo.setAction(log.getAction());
        vo.setTargetType(log.getTargetType());
        vo.setTargetId(log.getTargetId());
        vo.setSummary(parseSummary(log.getSummaryJson()));
        vo.setSnapshotPath(log.getSnapshotPath());
        vo.setResult(log.getResult());
        vo.setClientIp(log.getClientIp());
        vo.setCreatedAt(OpsImportQueryService.format(log.getCreatedAt()));
        return vo;
    }

    private JsonNode parseSummary(String summaryJson) {
        if (StrUtil.isBlank(summaryJson)) {
            return null;
        }
        try {
            return objectMapper.readTree(summaryJson);
        } catch (Exception e) {
            return null;
        }
    }
}
