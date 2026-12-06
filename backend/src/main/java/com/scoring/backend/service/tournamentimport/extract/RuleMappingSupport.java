package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.Draft;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;

import java.util.ArrayList;
import java.util.List;

/**
 * 规则映射确定性辅助阶段（A4a 自 {@link ExtractionOrchestrator} 原样抽离的纯静态辅助）：
 * relay 确定性 UNMAPPABLE 产物、规则映射 status 域收敛、手写签表（drawMode=manual）策略、
 * relay 关键词扫描与 roundRules 只读视图。全部方法无状态、模型无关；
 * RELAY_KEYWORDS 常量、stripConfidence / firstQuote 原语、RoundRuleView 嵌套 record 与 log
 * 仍在编排器，按包级可见引用。
 */
final class RuleMappingSupport {

    private RuleMappingSupport() {
    }

    /** relay 确定性 UNMAPPABLE：定位首个含关键词的解析单元作 evidence 与原因原文 */
    static Draft.RuleMappingDraft relayUnmappable(String fullText) {
        String hitLine = null;
        String keyword = null;
        for (String line : fullText.split("\n")) {
            for (String k : ExtractionOrchestrator.RELAY_KEYWORDS) {
                if (line.contains(k)) {
                    hitLine = line.trim();
                    keyword = k;
                    break;
                }
            }
            if (hitLine != null) {
                break;
            }
        }
        String rawText = hitLine == null ? "" : hitLine;
        if (rawText.startsWith("[source=")) {
            int close = rawText.indexOf(']');
            if (close >= 0) {
                rawText = rawText.substring(close + 1).trim();
            }
        }
        if (rawText.length() > 100) {
            rawText = rawText.substring(0, 100);
        }

        Draft.RuleMappingDraft rm = new Draft.RuleMappingDraft();
        rm.setStatus("UNMAPPABLE");
        Draft.UnmappableReason reason = new Draft.UnmappableReason();
        reason.setRawText(rawText);
        reason.setField("teamMatchTemplate");
        reason.setNearestSuggestion("接力/追分赛制（关键词「" + keyword + "」）引擎不支持，请改用人工建赛");
        rm.setUnmappableReasons(new ArrayList<>(List.of(reason)));
        return rm;
    }

    /** status 域收敛：≠OK 必须有 unmappableReasons（缺则补通用原因）；抹掉模型自报的 confidence */
    static void sanitizeRuleMapping(Draft.RuleMappingDraft rm) {
        if (!"OK".equals(rm.getStatus())
                && (rm.getUnmappableReasons() == null || rm.getUnmappableReasons().isEmpty())) {
            Draft.UnmappableReason reason = new Draft.UnmappableReason();
            reason.setRawText("");
            reason.setField("赛制");
            reason.setNearestSuggestion("规则映射需人工确认后重试或人工建赛");
            rm.setUnmappableReasons(new ArrayList<>(List.of(reason)));
        }
        if (rm.getUnmappableReasons() != null) {
            rm.setUnmappableReasons(new ArrayList<>(rm.getUnmappableReasons()));
        }
        rm.setTournamentType(ExtractionOrchestrator.stripConfidence(rm.getTournamentType()));
        rm.setKnockoutSlots(ExtractionOrchestrator.stripConfidence(rm.getKnockoutSlots()));
        rm.setKnockoutRounds(ExtractionOrchestrator.stripConfidence(rm.getKnockoutRounds()));
        rm.setQualifiersPerGroup(ExtractionOrchestrator.stripConfidence(rm.getQualifiersPerGroup()));
        rm.setRoundRobinRounds(ExtractionOrchestrator.stripConfidence(rm.getRoundRobinRounds()));
        rm.setRankingPriorities(ExtractionOrchestrator.stripConfidence(rm.getRankingPriorities()));
        rm.setThirdPlaceEnabled(ExtractionOrchestrator.stripConfidence(rm.getThirdPlaceEnabled()));
        rm.setDrawMode(ExtractionOrchestrator.stripConfidence(rm.getDrawMode()));
        rm.setGroups(ExtractionOrchestrator.stripConfidence(rm.getGroups()));
        if (rm.getRoundRules() != null) {
            rm.setRoundRules(new ArrayList<>(rm.getRoundRules().stream().filter(java.util.Objects::nonNull).toList()));
        }
    }

    /** §6.2.3：drawMode="manual"（手写签表）不在 P1 Schema ⇒ 置空 + 所属映射 UNMAPPABLE */
    static void applyManualDrawModePolicy(Draft draft, boolean formA, List<String> failures) {
        List<Draft.Wrapped<String>> modes = new ArrayList<>();
        List<Draft.RuleMappingDraft> owners = new ArrayList<>();
        if (formA && draft.getDivisions() != null) {
            for (Draft.DivisionDraft d : draft.getDivisions()) {
                modes.add(d.getDrawMode());
                owners.add(d.getRuleMapping());
            }
        } else if (!formA) {
            modes.add(draft.getDrawMode());
            owners.add(draft.getRuleMapping());
        }
        for (int i = 0; i < modes.size(); i++) {
            Draft.Wrapped<String> mode = modes.get(i);
            if (mode == null || mode.getValue() == null || !"manual".equals(mode.getValue().trim())) {
                continue;
            }
            Draft.RuleMappingDraft rm = i < owners.size() ? owners.get(i) : null;
            if (rm != null && "OK".equals(rm.getStatus())) {
                rm.setStatus("UNMAPPABLE");
                Draft.UnmappableReason reason = new Draft.UnmappableReason();
                reason.setRawText(ExtractionOrchestrator.firstQuote(mode.getEvidence(), "drawMode=manual"));
                reason.setField("drawMode");
                reason.setNearestSuggestion("预排签表（手写签表）不在一键建赛范围，请改用既有手写签表功能");
                if (rm.getUnmappableReasons() == null) {
                    rm.setUnmappableReasons(new ArrayList<>());
                }
                rm.getUnmappableReasons().add(reason);
            }
            mode.setValue(null);
            mode.setConfidence(null);
            mode.setEvidence(null);
            failures.add("检测到手写签表（drawMode=manual），已置空并要求人工处理");
        }
    }

    static boolean containsRelay(ParsedDocument doc) {
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (u.getText() == null) {
                continue;
            }
            for (String k : ExtractionOrchestrator.RELAY_KEYWORDS) {
                if (u.getText().contains(k)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** roundRules 的空安全只读视图（比对用） */
    static List<ExtractionOrchestrator.RoundRuleView> wrapRoundRules(List<com.scoring.backend.domain.dto.CreateTournamentReq.RoundRuleConfig> rules) {
        List<ExtractionOrchestrator.RoundRuleView> out = new ArrayList<>();
        if (rules != null) {
            for (com.scoring.backend.domain.dto.CreateTournamentReq.RoundRuleConfig rr : rules) {
                if (rr != null) {
                    out.add(new ExtractionOrchestrator.RoundRuleView(rr.getStageType(), rr.getRoundNum(), rr.getRule()));
                }
            }
        }
        return out;
    }
}
