package com.scoring.backend.domain.vo;

/** 运维 AI 导入草稿列表项（契约 B-Users，只读） */
public class OpsAiDraftVO {

    private Long id;
    private Long jobId;
    private String userId;
    private String userNickname;
    private String status;
    /** 赛事名优先，其次上传文件名（与 ImportDraftService 清单标题同规则），均无则 null */
    private String displayName;
    private String submittedTournamentId;
    private String expiresAt;
    private String createdAt;
    private String updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getJobId() { return jobId; }
    public void setJobId(Long jobId) { this.jobId = jobId; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getUserNickname() { return userNickname; }
    public void setUserNickname(String userNickname) { this.userNickname = userNickname; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getSubmittedTournamentId() { return submittedTournamentId; }
    public void setSubmittedTournamentId(String submittedTournamentId) { this.submittedTournamentId = submittedTournamentId; }
    public String getExpiresAt() { return expiresAt; }
    public void setExpiresAt(String expiresAt) { this.expiresAt = expiresAt; }
    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
