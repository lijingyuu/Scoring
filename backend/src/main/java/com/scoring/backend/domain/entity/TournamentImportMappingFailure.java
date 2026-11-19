package com.scoring.backend.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * AI 导入规则映射失败记录（V33，实施方案 §7）。
 * LLM 无法确定映射的组别规则逐条落库，复核页逐条人工处理；
 * 全部处理完（无 PENDING）才允许 submit（校验清单 §5 决策 7）。
 */
@TableName("tournament_import_mapping_failure")
public class TournamentImportMappingFailure {

    /** 待人工处理 */
    public static final String RESOLUTION_PENDING = "PENDING";
    /** 已采纳 nearest_suggestion 映射 */
    public static final String RESOLUTION_MAPPED = "MAPPED";
    /** 人工手录 */
    public static final String RESOLUTION_MANUAL = "MANUAL";
    /** 弃用（不参与建赛） */
    public static final String RESOLUTION_REJECTED = "REJECTED";

    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField("draft_id")
    private Long draftId;

    @TableField("division_name")
    private String divisionName;

    @TableField("raw_rule_text")
    private String rawRuleText;

    @TableField("nearest_suggestion")
    private String nearestSuggestion;

    private String resolution;

    @TableField("created_at")
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getDraftId() { return draftId; }
    public void setDraftId(Long draftId) { this.draftId = draftId; }
    public String getDivisionName() { return divisionName; }
    public void setDivisionName(String divisionName) { this.divisionName = divisionName; }
    public String getRawRuleText() { return rawRuleText; }
    public void setRawRuleText(String rawRuleText) { this.rawRuleText = rawRuleText; }
    public String getNearestSuggestion() { return nearestSuggestion; }
    public void setNearestSuggestion(String nearestSuggestion) { this.nearestSuggestion = nearestSuggestion; }
    public String getResolution() { return resolution; }
    public void setResolution(String resolution) { this.resolution = resolution; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
