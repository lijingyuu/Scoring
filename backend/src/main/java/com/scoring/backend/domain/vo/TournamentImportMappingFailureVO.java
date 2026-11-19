package com.scoring.backend.domain.vo;

/**
 * 需人工处理的规则映射失败项（复核页逐条采纳/手录/弃用）。
 */
public class TournamentImportMappingFailureVO {

    private Long id;
    private String divisionName;
    private String rawRuleText;
    private String nearestSuggestion;
    private String resolution;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getDivisionName() { return divisionName; }
    public void setDivisionName(String divisionName) { this.divisionName = divisionName; }
    public String getRawRuleText() { return rawRuleText; }
    public void setRawRuleText(String rawRuleText) { this.rawRuleText = rawRuleText; }
    public String getNearestSuggestion() { return nearestSuggestion; }
    public void setNearestSuggestion(String nearestSuggestion) { this.nearestSuggestion = nearestSuggestion; }
    public String getResolution() { return resolution; }
    public void setResolution(String resolution) { this.resolution = resolution; }
}
