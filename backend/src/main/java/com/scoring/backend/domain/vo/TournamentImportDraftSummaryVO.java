package com.scoring.backend.domain.vo;

/**
 * 我的导入草稿列表项。
 */
public class TournamentImportDraftSummaryVO {

    private Long id;
    private Long jobId;
    /** 清单标题（可选）：赛事名优先，缺失回退上传文件名，两者皆无则 null */
    private String displayName;
    private Integer schemaVersion;
    private String status;
    private String submittedTournamentId;
    private String expiresAt;
    private String updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getJobId() { return jobId; }
    public void setJobId(Long jobId) { this.jobId = jobId; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public Integer getSchemaVersion() { return schemaVersion; }
    public void setSchemaVersion(Integer schemaVersion) { this.schemaVersion = schemaVersion; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSubmittedTournamentId() { return submittedTournamentId; }
    public void setSubmittedTournamentId(String submittedTournamentId) { this.submittedTournamentId = submittedTournamentId; }
    public String getExpiresAt() { return expiresAt; }
    public void setExpiresAt(String expiresAt) { this.expiresAt = expiresAt; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
