package com.scoring.backend.domain.vo;

import com.fasterxml.jackson.databind.JsonNode;

/** 运维审计日志列表项（契约 B-Users）；summary 为解析后的 JSON 对象，解析失败给 null */
public class OpsAuditLogVO {

    private Long id;
    private String adminUsername;
    private String action;
    private String targetType;
    private String targetId;
    /** summary_json 解析结果；损坏时不让清单报错，静默给 null */
    private JsonNode summary;
    private String snapshotPath;
    private String result;
    private String clientIp;
    private String createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getAdminUsername() { return adminUsername; }
    public void setAdminUsername(String adminUsername) { this.adminUsername = adminUsername; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getTargetType() { return targetType; }
    public void setTargetType(String targetType) { this.targetType = targetType; }
    public String getTargetId() { return targetId; }
    public void setTargetId(String targetId) { this.targetId = targetId; }
    public JsonNode getSummary() { return summary; }
    public void setSummary(JsonNode summary) { this.summary = summary; }
    public String getSnapshotPath() { return snapshotPath; }
    public void setSnapshotPath(String snapshotPath) { this.snapshotPath = snapshotPath; }
    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
    public String getClientIp() { return clientIp; }
    public void setClientIp(String clientIp) { this.clientIp = clientIp; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
}
