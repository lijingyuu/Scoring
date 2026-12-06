package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.Draft;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 草稿合成与收尾（A4b 自 {@link ExtractionOrchestrator} 原样抽离的纯静态辅助）：
 * §2 置信语义合成（自有证据 / 继承证据 / ruleMapping 共享证据三类收口）、stats 统计收尾、
 * meta 构建与排球强制团体确定性纠偏。全部方法无状态、模型无关。
 */
final class DraftSynthesizer {

    private DraftSynthesizer() {
    }

    /**
     * §2 语义收口：value 为空或（自有证据字段）证据为空 ⇒ 三元组全置 null（宁 null 勿猜，
     * 记 failures 供复核页补录）；否则 confidence = 分歧/锚定/校验命中过该路径 ⇒ low，否则 high。
     * 继承字段（seed/jerseyNumber/libero/captain、ruleMapping 子字段）不落自有 evidence，
     * 配对与锚定由校验器经借用证据完成（Schema §2 evidence 继承）。
     */
    static void synthesize(Draft draft, boolean formA, Set<String> downgrades, List<String> failures) {
        // 羽毛球（sportType=0）无球衣号码概念：号码属模型幻觉高发字段，合成期确定性置空
        //（与 DraftValidator 的 badminton-jersey warning 同口径；排球 sportType=1 不受影响）
        boolean badminton = Integer.valueOf(0).equals(ExtractionOrchestrator.wrappedValue(draft.getSportType()));
        synthOwn(draft.getSportType(), "sportType", downgrades, failures);
        synthOwn(draft.getParticipantType(), "participantType", downgrades, failures);
        if (draft.getTournament() != null) {
            synthOwn(draft.getTournament().getName(), "tournament.name", downgrades, failures);
            synthOwn(draft.getTournament().getLocation(), "tournament.location", downgrades, failures);
        }
        if (formA && draft.getDivisions() != null) {
            for (int i = 0; i < draft.getDivisions().size(); i++) {
                Draft.DivisionDraft div = draft.getDivisions().get(i);
                String dp = "divisions[" + i + "]";
                synthOwn(div.getName(), dp + ".name", downgrades, failures);
                synthOwn(div.getPlayerCount(), dp + ".playerCount", downgrades, failures);
                synthOwn(div.getDrawMode(), dp + ".drawMode", downgrades, failures);
                synthOwn(div.getGroups(), dp + ".groups", downgrades, failures);
                if (div.getPlayers() != null) {
                    for (int j = 0; j < div.getPlayers().size(); j++) {
                        Draft.PlayerDraft p = div.getPlayers().get(j);
                        String pp = dp + ".players[" + j + "]";
                        synthOwn(p.getName(), pp + ".name", downgrades, failures);
                        synthInherited(p.getSeed(), ExtractionOrchestrator.evidenceOf(p.getName()), pp + ".seed", downgrades, failures);
                    }
                }
                synthRuleMapping(dp + ".ruleMapping", div.getRuleMapping(), downgrades, failures);
            }
        } else if (!formA) {
            if (draft.getTeams() != null) {
                for (int i = 0; i < draft.getTeams().size(); i++) {
                    Draft.TeamDraft team = draft.getTeams().get(i);
                    String tp = "teams[" + i + "]";
                    synthOwn(team.getName(), tp + ".name", downgrades, failures);
                    synthInherited(team.getSeed(), ExtractionOrchestrator.evidenceOf(team.getName()), tp + ".seed", downgrades, failures);
                    if (team.getMembers() != null) {
                        for (int j = 0; j < team.getMembers().size(); j++) {
                            Draft.TeamMemberDraft m = team.getMembers().get(j);
                            String mp = tp + ".members[" + j + "]";
                            synthOwn(m.getName(), mp + ".name", downgrades, failures);
                            List<Draft.Evidence> nameEv = ExtractionOrchestrator.evidenceOf(m.getName());
                            if (badminton && m.getJerseyNumber() != null) {
                                // 置 null 后走既有 synth 空值路径：value/confidence/evidence 一并清空
                                m.getJerseyNumber().setValue(null);
                            }
                            synthInherited(m.getJerseyNumber(), nameEv, mp + ".jerseyNumber", downgrades, failures);
                            synthInherited(m.getLibero(), nameEv, mp + ".libero", downgrades, failures);
                            synthInherited(m.getCaptain(), nameEv, mp + ".captain", downgrades, failures);
                        }
                    }
                }
            }
            synthOwn(draft.getDrawMode(), "drawMode", downgrades, failures);
            synthOwn(draft.getGroups(), "groups", downgrades, failures);
            synthRuleMapping("ruleMapping", draft.getRuleMapping(), downgrades, failures);
        }
    }

    /** 自有证据字段收口 */
    static void synthOwn(Draft.Wrapped<?> w, String path, Set<String> downgrades, List<String> failures) {
        synth(w, ExtractionOrchestrator.evidenceOf(w), path, false, true, downgrades, failures);
    }

    /** 继承字段收口：借用来源 evidence（name / ruleMapping 级），不落自有 evidence */
    static void synthInherited(Draft.Wrapped<?> w, List<Draft.Evidence> inherited, String path,
                               Set<String> downgrades, List<String> failures) {
        synth(w, inherited, path, false, false, downgrades, failures);
    }

    /** ruleMapping 子字段收口：共用 ruleMapping 级 evidence；整块锚定未命中 ⇒ 全部 low */
    static void synthRuleMapping(String rmPath, Draft.RuleMappingDraft rm,
                                 Set<String> downgrades, List<String> failures) {
        if (rm == null) {
            return;
        }
        List<Draft.Evidence> shared = rm.getEvidence();
        boolean rmLow = downgrades.contains(rmPath) || downgrades.contains(rmPath + ".evidence");
        synth(rm.getTournamentType(), shared, rmPath + ".tournamentType", rmLow, false, downgrades, failures);
        synth(rm.getKnockoutSlots(), shared, rmPath + ".knockoutSlots", rmLow, false, downgrades, failures);
        synth(rm.getKnockoutRounds(), shared, rmPath + ".knockoutRounds", rmLow, false, downgrades, failures);
        synth(rm.getQualifiersPerGroup(), shared, rmPath + ".qualifiersPerGroup", rmLow, false, downgrades, failures);
        synth(rm.getRoundRobinRounds(), shared, rmPath + ".roundRobinRounds", rmLow, false, downgrades, failures);
        synth(rm.getRankingPriorities(), shared, rmPath + ".rankingPriorities", rmLow, false, downgrades, failures);
        synth(rm.getThirdPlaceEnabled(), shared, rmPath + ".thirdPlaceEnabled", rmLow, false, downgrades, failures);
        synth(rm.getDrawMode(), shared, rmPath + ".drawMode", rmLow, false, downgrades, failures);
        synth(rm.getGroups(), shared, rmPath + ".groups", rmLow, false, downgrades, failures);
    }

    static void synth(Draft.Wrapped<?> w, List<Draft.Evidence> ev, String path, boolean forceLow,
                      boolean keepOwnEvidence, Set<String> downgrades, List<String> failures) {
        if (w == null) {
            return;
        }
        boolean evOk = ev != null && !ev.isEmpty();
        if (w.getValue() == null || !evOk) {
            if (w.getValue() != null) {
                failures.add("字段缺 evidence 已置空转人工补录：" + path + "（值=" + w.getValue() + "）");
            }
            w.setValue(null);
            w.setConfidence(null);
            w.setEvidence(null);
            return;
        }
        w.setConfidence(forceLow || downgrades.contains(path) ? "low" : "high");
        if (!keepOwnEvidence) {
            w.setEvidence(null); // 继承语义（§7.2 示例：子字段不落 evidence）
        }
    }

    // ---------- stats ----------

    static ExtractionResult finish(Draft draft, List<Draft.Disagreement> disagreements, List<String> failures) {
        int[] counts = new int[2]; // [low, null]
        java.util.function.Consumer<Draft.Wrapped<?>> count = w -> {
            if (w == null) {
                return;
            }
            if ("low".equals(w.getConfidence())) {
                counts[0]++;
            } else if (w.getConfidence() == null) {
                counts[1]++;
            }
        };
        count.accept(draft.getSportType());
        count.accept(draft.getParticipantType());
        if (draft.getTournament() != null) {
            count.accept(draft.getTournament().getName());
            count.accept(draft.getTournament().getLocation());
        }
        if (draft.getDivisions() != null) {
            for (Draft.DivisionDraft div : draft.getDivisions()) {
                count.accept(div.getName());
                count.accept(div.getPlayerCount());
                count.accept(div.getDrawMode());
                count.accept(div.getGroups());
                if (div.getPlayers() != null) {
                    for (Draft.PlayerDraft p : div.getPlayers()) {
                        count.accept(p.getName());
                        count.accept(p.getSeed());
                    }
                }
                countRuleMapping(div.getRuleMapping(), count);
            }
        }
        if (draft.getTeams() != null) {
            for (Draft.TeamDraft team : draft.getTeams()) {
                count.accept(team.getName());
                count.accept(team.getSeed());
                if (team.getMembers() != null) {
                    for (Draft.TeamMemberDraft m : team.getMembers()) {
                        count.accept(m.getName());
                        count.accept(m.getJerseyNumber());
                        count.accept(m.getLibero());
                        count.accept(m.getCaptain());
                    }
                }
            }
        }
        count.accept(draft.getDrawMode());
        count.accept(draft.getGroups());
        countRuleMapping(draft.getRuleMapping(), count);

        Draft.CrossCheck crossCheck = new Draft.CrossCheck();
        crossCheck.setDisagreements(new ArrayList<>(disagreements));
        draft.setCrossCheck(crossCheck);
        Draft.Stats stats = new Draft.Stats();
        stats.setLowConfidenceCount(counts[0]);
        stats.setNullCount(counts[1]);
        stats.setDisagreementCount(disagreements.size());
        draft.setStats(stats);
        return new ExtractionResult(draft, failures);
    }

    static void countRuleMapping(Draft.RuleMappingDraft rm, java.util.function.Consumer<Draft.Wrapped<?>> count) {
        if (rm == null) {
            return;
        }
        count.accept(rm.getTournamentType());
        count.accept(rm.getKnockoutSlots());
        count.accept(rm.getKnockoutRounds());
        count.accept(rm.getQualifiersPerGroup());
        count.accept(rm.getRoundRobinRounds());
        count.accept(rm.getRankingPriorities());
        count.accept(rm.getThirdPlaceEnabled());
        count.accept(rm.getDrawMode());
        count.accept(rm.getGroups());
    }

    // ---------- 小工具 ----------

    static Draft.Meta buildMeta(ParsedDocument doc) {
        Draft.Meta meta = new Draft.Meta();
        meta.setDocType(doc.getDocType().name());
        meta.setFileName(doc.getFileName());
        meta.setFileHash(doc.getFileHash());
        meta.setPageCount(doc.getPageCount());
        // 多文件：逐文件明细（Schema §3/§5.1 规则 5）；单文件 files 为空列表保持既有输出形状
        if (doc.getFiles() != null && !doc.getFiles().isEmpty()) {
            List<Draft.FileMeta> files = new ArrayList<>();
            for (ParsedDocument.FileInfo info : doc.getFiles()) {
                Draft.FileMeta fm = new Draft.FileMeta();
                fm.setFileName(info.getFileName());
                fm.setDocType(info.getDocType().name());
                fm.setPageCount(info.getPageCount());
                fm.setFileHash(info.getFileHash());
                files.add(fm);
            }
            meta.setFiles(files);
        }
        return meta;
    }

    /** 排球强制团体（Schema §1 规则 1，确定性纠偏；证据借 sportType 的） */
    static Draft.Wrapped<Integer> forceTeamIfVolleyball(Draft.Wrapped<Integer> participantType,
                                                        Draft.Wrapped<Integer> sportType) {
        Integer sport = ExtractionOrchestrator.wrappedValue(sportType);
        if (sport == null || sport != 1) {
            return participantType;
        }
        if (participantType == null) {
            participantType = new Draft.Wrapped<>();
            participantType.setEvidence(sportType.getEvidence());
        }
        participantType.setValue(1);
        return participantType;
    }
}
