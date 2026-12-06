package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.Draft;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 主/交叉模型结果比对与分歧记录（A4b 自 {@link ExtractionOrchestrator} 原样抽离的纯静态辅助）：
 * 包装字段逐字段归一化比对（不一致 ⇒ 记 disagreements 并降 low）、规则映射 raw object 比对、
 * 名册按实体配对的逐成员比对。全部方法无状态、模型无关。
 */
final class CrossChecker {

    private CrossChecker() {
    }

    static void addDisagreement(List<Draft.Disagreement> disagreements, String path, Object glm, Object ds) {
        for (Draft.Disagreement existing : disagreements) {
            if (path.equals(existing.getPath())) {
                return; // 分片循环会重复比对全量实体：同 path 仅保留首次登记
            }
        }
        Draft.Disagreement d = new Draft.Disagreement();
        d.setPath(path);
        d.setGlm(EntityResolver.disp(glm));
        d.setDs(EntityResolver.disp(ds));
        d.setResolution(null); // 复核页人工裁决后回填
        disagreements.add(d);
    }

    static void crossCheckWrapped(String path, Draft.Wrapped<?> glm, Draft.Wrapped<?> ds,
                                  List<Draft.Disagreement> disagreements, Set<String> downgrades) {
        Object gv = glm == null ? null : glm.getValue();
        Object dv = ds == null ? null : ds.getValue();
        if (!EntityResolver.sameValue(gv, dv)) {
            addDisagreement(disagreements, path, gv, dv);
            downgrades.add(path);
        }
    }

    /** 规则映射交叉：包装子字段分歧 ⇒ 降 low；status / rule（raw object）分歧 ⇒ 仅记录 */
    static void crossCheckRuleMapping(String rmPath, Draft.RuleMappingDraft rm, Draft.RuleMappingDraft dsRm,
                                      List<Draft.Disagreement> disagreements, Set<String> downgrades) {
        if (rm == null || dsRm == null) {
            return;
        }
        if (!EntityResolver.sameValue(rm.getStatus(), dsRm.getStatus())) {
            addDisagreement(disagreements, rmPath + ".status", rm.getStatus(), dsRm.getStatus());
        }
        crossCheckWrapped(rmPath + ".tournamentType", rm.getTournamentType(), dsRm.getTournamentType(), disagreements, downgrades);
        crossCheckWrapped(rmPath + ".knockoutSlots", rm.getKnockoutSlots(), dsRm.getKnockoutSlots(), disagreements, downgrades);
        crossCheckWrapped(rmPath + ".knockoutRounds", rm.getKnockoutRounds(), dsRm.getKnockoutRounds(), disagreements, downgrades);
        crossCheckWrapped(rmPath + ".qualifiersPerGroup", rm.getQualifiersPerGroup(), dsRm.getQualifiersPerGroup(), disagreements, downgrades);
        crossCheckWrapped(rmPath + ".roundRobinRounds", rm.getRoundRobinRounds(), dsRm.getRoundRobinRounds(), disagreements, downgrades);
        crossCheckWrapped(rmPath + ".rankingPriorities", rm.getRankingPriorities(), dsRm.getRankingPriorities(), disagreements, downgrades);
        crossCheckWrapped(rmPath + ".thirdPlaceEnabled", rm.getThirdPlaceEnabled(), dsRm.getThirdPlaceEnabled(), disagreements, downgrades);
        compareRuleObjects(rmPath + ".rule", rm.getRule(), dsRm.getRule(), disagreements);
        List<ExtractionOrchestrator.RoundRuleView> g = RuleMappingSupport.wrapRoundRules(rm.getRoundRules());
        List<ExtractionOrchestrator.RoundRuleView> d = RuleMappingSupport.wrapRoundRules(dsRm.getRoundRules());
        if (g.size() != d.size()) {
            addDisagreement(disagreements, rmPath + ".roundRules", "共" + g.size() + "条", "共" + d.size() + "条");
            return;
        }
        for (int i = 0; i < g.size(); i++) {
            ExtractionOrchestrator.RoundRuleView gi = g.get(i);
            ExtractionOrchestrator.RoundRuleView di = d.get(i);
            if (!EntityResolver.sameValue(gi.stageType(), di.stageType()) || !EntityResolver.sameValue(gi.roundNum(), di.roundNum())) {
                addDisagreement(disagreements, rmPath + ".roundRules[" + i + "]",
                        gi.stageType() + ":" + gi.roundNum(), di.stageType() + ":" + di.roundNum());
                continue;
            }
            compareRuleObjects(rmPath + ".roundRules[" + i + "].rule", gi.rule(), di.rule(), disagreements);
        }
    }

    /** rule 为 raw object（无 confidence 包装）：分歧仅记录，不降置信 */
    static void compareRuleObjects(String path,
                                   com.scoring.backend.domain.dto.CreateTournamentReq.RuleConfig g,
                                   com.scoring.backend.domain.dto.CreateTournamentReq.RuleConfig d,
                                   List<Draft.Disagreement> disagreements) {
        if (g == null && d == null) {
            return;
        }
        if (g == null || d == null) {
            addDisagreement(disagreements, path, g == null ? null : "有值", d == null ? null : "有值");
            return;
        }
        checkRuleField(path + ".bestOf", g.getBestOf(), d.getBestOf(), disagreements);
        checkRuleField(path + ".gamesToWin", g.getGamesToWin(), d.getGamesToWin(), disagreements);
        checkRuleField(path + ".pointsToWin", g.getPointsToWin(), d.getPointsToWin(), disagreements);
        checkRuleField(path + ".decidingPointsToWin", g.getDecidingPointsToWin(), d.getDecidingPointsToWin(), disagreements);
        checkRuleField(path + ".enableDeuce", g.getEnableDeuce(), d.getEnableDeuce(), disagreements);
        checkRuleField(path + ".capPoint", g.getCapPoint(), d.getCapPoint(), disagreements);
        checkRuleField(path + ".forceFullGames", g.getForceFullGames(), d.getForceFullGames(), disagreements);
    }

    static void checkRuleField(String path, Object g, Object d, List<Draft.Disagreement> disagreements) {
        if (!EntityResolver.sameValue(g, d)) {
            addDisagreement(disagreements, path, g, d);
        }
    }

    /** 名册交叉：实体按归一化名配对到草稿下标，成员按下标配对，逐字段归一化比对 */
    static void crossCheckRoster(boolean formA, Object glmResp, Object dsResp,
                                 Map<String, List<Integer>> entityIndex,
                                 List<Draft.Disagreement> disagreements, Set<String> downgrades) {
        Map<String, SegmentJson.DivisionEntry> gDiv = new HashMap<>();
        Map<String, SegmentJson.DivisionEntry> dDiv = new HashMap<>();
        Map<String, SegmentJson.TeamEntry> gTeam = new HashMap<>();
        Map<String, SegmentJson.TeamEntry> dTeam = new HashMap<>();
        if (formA) {
            for (SegmentJson.DivisionEntry e : ((SegmentJson.RosterFormA) glmResp).divisions) {
                gDiv.put(ExtractionOrchestrator.normalize(e.name), e);
            }
            for (SegmentJson.DivisionEntry e : ((SegmentJson.RosterFormA) dsResp).divisions) {
                dDiv.put(ExtractionOrchestrator.normalize(e.name), e);
            }
        } else {
            for (SegmentJson.TeamEntry e : ((SegmentJson.RosterFormB) glmResp).teams) {
                gTeam.put(ExtractionOrchestrator.normalize(e.name), e);
            }
            for (SegmentJson.TeamEntry e : ((SegmentJson.RosterFormB) dsResp).teams) {
                dTeam.put(ExtractionOrchestrator.normalize(e.name), e);
            }
        }
        for (Map.Entry<String, List<Integer>> en : entityIndex.entrySet()) {
            String norm = en.getKey();
            // 同名实体（多值时）无法按名与名册条目一一配对 ⇒ 跳过交叉，避免把两侧同名条目错配成噪声分歧；
            // 归属阶段已按「宁可不归」记 failures。
            if (en.getValue().size() != 1) {
                continue;
            }
            int idx = en.getValue().get(0);
            if (formA) {
                SegmentJson.DivisionEntry g = gDiv.get(norm);
                SegmentJson.DivisionEntry d = dDiv.get(norm);
                if (g == null && d == null) {
                    continue;
                }
                List<Draft.PlayerDraft> gm = g == null ? List.of() : g.players;
                List<Draft.PlayerDraft> dm = d == null ? List.of() : d.players;
                if (g == null || d == null) {
                    if ((g == null ? dm : gm).isEmpty()) {
                        continue; // 单侧缺席且存在侧为空名单 ⇒ 纯噪声，不登记
                    }
                    addDisagreement(disagreements, "divisions[" + idx + "].players",
                            g == null ? null : "共" + gm.size() + "个参赛方", d == null ? null : "共" + dm.size() + "个参赛方");
                    continue;
                }
                int n = Math.min(gm.size(), dm.size());
                for (int j = 0; j < n; j++) {
                    String pp = "divisions[" + idx + "].players[" + j + "]";
                    crossCheckWrapped(pp + ".name", gm.get(j).getName(), dm.get(j).getName(), disagreements, downgrades);
                    crossCheckWrapped(pp + ".seed", gm.get(j).getSeed(), dm.get(j).getSeed(), disagreements, downgrades);
                    List<String> gMembers = gm.get(j).getMembers() == null ? List.of() : gm.get(j).getMembers();
                    List<String> dMembers = dm.get(j).getMembers() == null ? List.of() : dm.get(j).getMembers();
                    for (int k = 0; k < Math.min(gMembers.size(), dMembers.size()); k++) {
                        if (!EntityResolver.sameValue(gMembers.get(k), dMembers.get(k))) {
                            addDisagreement(disagreements, pp + ".members[" + k + "]", gMembers.get(k), dMembers.get(k));
                        }
                    }
                    rosterSizeDisagreement(pp + ".members", gMembers.size(), dMembers.size(), disagreements);
                }
                rosterSizeDisagreement("divisions[" + idx + "].players", gm.size(), dm.size(), disagreements);
            } else {
                SegmentJson.TeamEntry g = gTeam.get(norm);
                SegmentJson.TeamEntry d = dTeam.get(norm);
                if (g == null && d == null) {
                    continue;
                }
                List<Draft.TeamMemberDraft> gm = g == null ? List.of() : g.members;
                List<Draft.TeamMemberDraft> dm = d == null ? List.of() : d.members;
                if (g == null || d == null) {
                    if ((g == null ? dm : gm).isEmpty()) {
                        continue; // 单侧缺席且存在侧为空名单 ⇒ 纯噪声，不登记
                    }
                    addDisagreement(disagreements, "teams[" + idx + "].members",
                            g == null ? null : "共" + gm.size() + "名成员", d == null ? null : "共" + dm.size() + "名成员");
                    continue;
                }
                int n = Math.min(gm.size(), dm.size());
                for (int j = 0; j < n; j++) {
                    String mp = "teams[" + idx + "].members[" + j + "]";
                    crossCheckWrapped(mp + ".name", gm.get(j).getName(), dm.get(j).getName(), disagreements, downgrades);
                    crossCheckWrapped(mp + ".jerseyNumber", gm.get(j).getJerseyNumber(), dm.get(j).getJerseyNumber(), disagreements, downgrades);
                    crossCheckWrapped(mp + ".libero", gm.get(j).getLibero(), dm.get(j).getLibero(), disagreements, downgrades);
                    crossCheckWrapped(mp + ".captain", gm.get(j).getCaptain(), dm.get(j).getCaptain(), disagreements, downgrades);
                }
                rosterSizeDisagreement("teams[" + idx + "].members", gm.size(), dm.size(), disagreements);
            }
        }
    }

    static void rosterSizeDisagreement(String path, int gSize, int dSize, List<Draft.Disagreement> disagreements) {
        if (gSize != dSize) {
            addDisagreement(disagreements, path, "共" + gSize + "条", "共" + dSize + "条");
        }
    }
}
