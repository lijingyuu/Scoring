package com.scoring.backend.domain.vo;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 草稿详情：draft 为中间 Schema JSON（前端直接编辑回传），mappingFailures 为待人工处理项，
 * manualFields 为人工录入字段元数据（键=canonical path，值={value, original}；无人工字段时为 {}）。
 */
public class TournamentImportDraftDetailVO extends TournamentImportDraftSummaryVO {

    private JsonNode draft;
    private List<TournamentImportMappingFailureVO> mappingFailures;
    private Map<String, JsonNode> manualFields = new LinkedHashMap<>();

    public JsonNode getDraft() { return draft; }
    public void setDraft(JsonNode draft) { this.draft = draft; }
    public Map<String, JsonNode> getManualFields() { return manualFields; }
    public void setManualFields(Map<String, JsonNode> manualFields) {
        this.manualFields = manualFields == null ? new LinkedHashMap<>() : manualFields;
    }
    public List<TournamentImportMappingFailureVO> getMappingFailures() { return mappingFailures; }
    public void setMappingFailures(List<TournamentImportMappingFailureVO> mappingFailures) { this.mappingFailures = mappingFailures; }
}
