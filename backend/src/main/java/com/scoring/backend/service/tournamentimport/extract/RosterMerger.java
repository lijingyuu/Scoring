package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.Draft;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 名册归并阶段（A4a 自 {@link ExtractionOrchestrator} 原样抽离的纯静态辅助）：
 * 名册片段按实体名归入勘探骨架（精确匹配优先 + 保守别名/后缀回退 + 匿名唯一实体按下标 0 归并）。
 * record MergeOutcome / RosterCall / EntityHit 留在编排器（冻结测试直接引用），按
 * {@code ExtractionOrchestrator.MergeOutcome} 之类引用；ANONYMOUS_STRATEGY / UNNAMED_ENTITY_DISPLAY
 * 常量、normalize / wrappedValue 原语与 log 仍在编排器，按包级可见引用；
 * 回退命中日志 {@code EntityHit.logIfFallback} 仍在编排器的 record 上（同包包级可见直接调用）。
 */
final class RosterMerger {

    private RosterMerger() {
    }

    /**
     * 名册归并：按实体名归入勘探骨架。<b>精确匹配优先</b>；未命中时走 {@link #resolveEntity}
     * 的保守别名/后缀回退（A2）；回退仍有歧义 ⇒ 宁可记「名单归属失败」也不乱归。
     *
     * <p><b>匿名唯一实体回退（job18）</b>：骨架只有一个实体且该实体无名称（文档通篇未给队名/组别名）
     * ⇒ {@code entityIndex}/{@code aliasIndex} 对它天然无索引，{@link #resolveEntity} 必然 miss（白名单也
     * 因此为空）。此时名册条目无论 {@code name} 为 null 还是模型给的任意值，均按<b>下标 0</b> 归并，
     * 避免整张名单被判归属失败。该映射只由不行变的骨架决定 ⇒ <b>确定性</b>，不影喨并行段序归并
     * （并行结果与串行逐字段一致）。多实体场景（命名或部分命名）归并逻辑零改动。</p>
     */
    @SuppressWarnings("unchecked")
    static ExtractionOrchestrator.MergeOutcome mergeRoster(boolean formA, Object roster, Map<String, List<Integer>> entityIndex,
                                     Map<String, List<Integer>> aliasIndex, String segSheet,
                                     List<Draft.DivisionDraft> divisions, List<Draft.TeamDraft> teams,
                                     List<String> failures, Set<String> dedupSuppressed) {
        int entries = 0;
        int merged = 0;
        int unresolved = 0;
        final boolean anonDivision = RosterDedup.isUnnamedSingleSkeleton(divisions);
        final boolean anonTeam = RosterDedup.isUnnamedSingleSkeleton(teams);
        if (formA) {
            for (SegmentJson.DivisionEntry entry : ((SegmentJson.RosterFormA) roster).divisions) {
                entries++;
                int size = entry.players == null ? 0 : entry.players.size();
                int failuresBefore = failures.size();
                ExtractionOrchestrator.EntityHit hit = EntityResolver.resolveEntity(entry.name, segSheet, entityIndex, aliasIndex, failures);
                if (hit == null && anonDivision) {
                    hit = new ExtractionOrchestrator.EntityHit(0, ExtractionOrchestrator.ANONYMOUS_STRATEGY, ExtractionOrchestrator.UNNAMED_ENTITY_DISPLAY);
                }
                if (hit == null) {
                    unresolved++;
                    if (failures.size() == failuresBefore) {
                        failures.add("名单归属失败转人工补录：无法将名单归入已知组别「" + entry.name + "」（"
                                + size + " 个参赛方）");
                    }
                    continue;
                }
                hit.logIfFallback("组别", entry.name, size);
                if (size > 0) {
                    // Batch B W2：归并前按 (姓名+种子) 确定性去重（跨片段对已归并成员同样生效）
                    // 审查 W3：非重叠同名合并实体禁用去重（可能是两个真实组别，宁留重复勿删真人）
                    Draft.DivisionDraft target = divisions.get(hit.index());
                    int dup = 0;
                    if (dedupSuppressed.contains(ExtractionOrchestrator.normalize(ExtractionOrchestrator.wrappedValue(target.getName())))) {
                        target.getPlayers().addAll(entry.players);
                        // 审查 N1/N6：抑制去重 ⇒ 名册重叠真重复也会放行，必须可见（每实体一条 failure）
                        String warnMsg = "组别「" + entry.name + "」为非重叠同名合并实体，名册成员未去重（防误删真人），可能含重复参赛方，请人工核对";
                        if (!failures.contains(warnMsg)) {
                            failures.add(warnMsg);
                        }
                        ExtractionOrchestrator.log.warn("名册归并去重抑制：组别「{}」为非重叠同名合并实体，保留全部参赛方防误删真人（可能含重复）", entry.name);
                    } else {
                        dup = RosterDedup.mergePlayersDedup(target.getPlayers(), entry.players);
                    }
                    if (dup > 0) {
                        ExtractionOrchestrator.log.warn("名册归并去重：组别「{}」剔除重复参赛方 {} 条（按姓名+种子）", entry.name, dup);
                    }
                    merged += size - dup;
                }
            }
        } else {
            for (SegmentJson.TeamEntry entry : ((SegmentJson.RosterFormB) roster).teams) {
                entries++;
                int size = entry.members == null ? 0 : entry.members.size();
                int failuresBefore = failures.size();
                ExtractionOrchestrator.EntityHit hit = EntityResolver.resolveEntity(entry.name, segSheet, entityIndex, aliasIndex, failures);
                if (hit == null && anonTeam) {
                    hit = new ExtractionOrchestrator.EntityHit(0, ExtractionOrchestrator.ANONYMOUS_STRATEGY, ExtractionOrchestrator.UNNAMED_ENTITY_DISPLAY);
                }
                if (hit == null) {
                    unresolved++;
                    if (failures.size() == failuresBefore) {
                        failures.add("名单归属失败转人工补录：无法将名单归入已知队伍「" + entry.name + "」（"
                                + size + " 名成员）");
                    }
                    continue;
                }
                hit.logIfFallback("队伍", entry.name, size);
                if (size > 0) {
                    // Batch B W2：归并前按 (姓名+号码) 确定性去重（跨片段对已归并成员同样生效）
                    // 审查 W3：非重叠同名合并实体禁用去重（可能是两支真实队伍，宁留重复勿删真人）
                    Draft.TeamDraft target = teams.get(hit.index());
                    int dup = 0;
                    if (dedupSuppressed.contains(ExtractionOrchestrator.normalize(ExtractionOrchestrator.wrappedValue(target.getName())))) {
                        target.getMembers().addAll(entry.members);
                        // 审查 N1/N6：抑制去重 ⇒ 名册重叠真重复也会放行，必须可见（每实体一条 failure）
                        String warnMsg = "队伍「" + entry.name + "」为非重叠同名合并实体，名册成员未去重（防误删真人），可能含重复成员，请人工核对";
                        if (!failures.contains(warnMsg)) {
                            failures.add(warnMsg);
                        }
                        ExtractionOrchestrator.log.warn("名册归并去重抑制：队伍「{}」为非重叠同名合并实体，保留全部成员防误删真人（可能含重复）", entry.name);
                    } else {
                        dup = RosterDedup.mergeTeamMembersDedup(target.getMembers(), entry.members);
                    }
                    if (dup > 0) {
                        ExtractionOrchestrator.log.warn("名册归并去重：队伍「{}」剔除重复成员 {} 条（按姓名+号码）", entry.name, dup);
                    }
                    merged += size - dup;
                }
            }
        }
        return new ExtractionOrchestrator.MergeOutcome(entries, merged, unresolved);
    }
}
