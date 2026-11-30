package com.scoring.backend.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * AI 导入中间草稿（V33，实施方案 §7）：复核页背后的中间 Schema JSON 全量。
 * 生命周期：EDITING（复核编辑，前端 debounce 增量保存覆盖 draft_json）
 *         → SUBMITTING（提交抢占中，CAS 短暂中间态；事务失败回滚回 EDITING）
 *         → SUBMITTED（服务端直调 createTournament 建赛成功）
 *         / EXPIRED（expires_at 到期，定时任务置过期并删文件）。
 */
@TableName("tournament_import_draft")
public class TournamentImportDraft {

    /** 复核编辑中 */
    public static final String STATUS_EDITING = "EDITING";
    /** 提交抢占中（CAS EDITING→SUBMITTING 的短暂中间态，防并发双提交建两场赛） */
    public static final String STATUS_SUBMITTING = "SUBMITTING";
    /** 已提交建赛（submitted_tournament_id 回填） */
    public static final String STATUS_SUBMITTED = "SUBMITTED";
    /** 已过期（文件已物理删除） */
    public static final String STATUS_EXPIRED = "EXPIRED";

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("job_id")
    private Long jobId;

    @TableField("user_id")
    private String userId;

    @TableField("schema_version")
    private Integer schemaVersion;

    @TableField("draft_json")
    private String draftJson;

    /**
     * 人工录入字段元数据（V34）：{ "&lt;canonical path&gt;": { value, original } }。
     * draft_json 存的是"生效草稿"（人工值已写入），本列只记录哪些字段是人工录入的、以及首次编辑前的
     * 整份 wrapper / 裸数组，供详情回显、提交时免配对出处判定与留档摘录。NULL 等价于无人工字段。
     */
    @TableField("manual_fields_json")
    private String manualFieldsJson;

    private String status;

    @TableField("submitted_tournament_id")
    private String submittedTournamentId;

    @TableField("expires_at")
    private LocalDateTime expiresAt;

    @TableField("created_at")
    private LocalDateTime createdAt;

    @TableField("updated_at")
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getJobId() { return jobId; }
    public void setJobId(Long jobId) { this.jobId = jobId; }
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public Integer getSchemaVersion() { return schemaVersion; }
    public void setSchemaVersion(Integer schemaVersion) { this.schemaVersion = schemaVersion; }
    public String getDraftJson() { return draftJson; }
    public void setDraftJson(String draftJson) { this.draftJson = draftJson; }
    public String getManualFieldsJson() { return manualFieldsJson; }
    public void setManualFieldsJson(String manualFieldsJson) { this.manualFieldsJson = manualFieldsJson; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSubmittedTournamentId() { return submittedTournamentId; }
    public void setSubmittedTournamentId(String submittedTournamentId) { this.submittedTournamentId = submittedTournamentId; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime expiresAt) { this.expiresAt = expiresAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
