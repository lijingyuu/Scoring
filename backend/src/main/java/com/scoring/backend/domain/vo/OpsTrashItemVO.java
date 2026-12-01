package com.scoring.backend.domain.vo;

/** 运维回收站列表项（契约 B-Tournaments GET /trash） */
public class OpsTrashItemVO {

    /** 快照 id */
    private Long id;
    private String targetId;
    private String displayName;
    private Integer rowCount;
    /** DELETED | RESTORED */
    private String status;
    private String createdBy;
    private String createdAt;
    private String restoredAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTargetId() { return targetId; }
    public void setTargetId(String targetId) { this.targetId = targetId; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public Integer getRowCount() { return rowCount; }
    public void setRowCount(Integer rowCount) { this.rowCount = rowCount; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getRestoredAt() { return restoredAt; }
    public void setRestoredAt(String restoredAt) { this.restoredAt = restoredAt; }
}
