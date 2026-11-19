package com.scoring.backend.domain.vo;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * 草稿详情：draft 为中间 Schema JSON（前端直接编辑回传），mappingFailures 为待人工处理项。
 */
public class TournamentImportDraftDetailVO extends TournamentImportDraftSummaryVO {

    private JsonNode draft;
    private List<TournamentImportMappingFailureVO> mappingFailures;

    public JsonNode getDraft() { return draft; }
    public void setDraft(JsonNode draft) { this.draft = draft; }
    public List<TournamentImportMappingFailureVO> getMappingFailures() { return mappingFailures; }
    public void setMappingFailures(List<TournamentImportMappingFailureVO> mappingFailures) { this.mappingFailures = mappingFailures; }
}
