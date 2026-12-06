package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.Draft;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 名册去重与单人归一阶段（A3 自 {@link ExtractionOrchestrator} 原样抽离的纯静态辅助）：
 * 单打组别 {@code players[].members} 空数组归一，与归并阶段按 (姓名+种子/号码) 的确定性去重。
 * 全部方法无状态、模型无关。
 */
final class RosterDedup {

    private RosterDedup() {
    }

    /**
     * 单打组别的 {@code players[].members} 确定性归一：{@code [] ⇒ null}（C 板 job20：519 人零漏的
     * 活体重跑里，某个单打组别有 10 名选手输出了 {@code members:[]}，draft 侧 high 置信但黄金侧该字段
     * <b>不存在</b> ⇒ 10 处静默错，直接违反「静默错恒 0」目标）。
     *
     * <p>口径来源＝转换器生效值，不改 prompt：{@code DraftConverter#toDivisionSpec} 对
     * {@code playerCount≠2} 的组别恒 {@code entry.setMembers(null)}（单打 PlayerEntry 无 members 概念，
     * 中间 Schema §8.2/DTO 也无此字段的单打语义）；{@code playerCount} 缺省按 §8.1 视为 1（单打），
     * 判定式与转换器 {@code doubles = playerCount != null && playerCount == 2} 逐字一致。</p>
     *
     * <p><b>只归一空数组，不动非空值</b>：单打选手若真的被抽出 2 个姓名（模型多抽/组别 playerCount
     * 抽错），保留原值让校验与复核页可见，归一不得掩盖真实缺陷。归一目标只由不可变骨架决定 ⇒
     * 与匿名回退、段序归并同样是确定性映射。</p>
     */
    static void normalizeSinglesMembers(boolean formA, List<Draft.DivisionDraft> divisions) {
        if (!formA || divisions == null) {
            return;
        }
        int normalized = 0;
        StringBuilder where = new StringBuilder();
        final int pathLogBudget = 400; // 只给下标，不输姓名
        for (int i = 0; i < divisions.size(); i++) {
            Draft.DivisionDraft d = divisions.get(i);
            if (d == null || d.getPlayers() == null) {
                continue;
            }
            Integer playerCount = ExtractionOrchestrator.wrappedValue(d.getPlayerCount());
            boolean doubles = playerCount != null && playerCount == 2; // 镜像 DraftConverter:126
            if (doubles) {
                continue;                                               // 双打 members 原样保留
            }
            for (int j = 0; j < d.getPlayers().size(); j++) {
                Draft.PlayerDraft p = d.getPlayers().get(j);
                if (p != null && p.getMembers() != null && p.getMembers().isEmpty()) {
                    p.setMembers(null);
                    normalized++;
                    if (where.length() > 0) {
                        where.append(", ");
                    }
                    where.append("divisions[").append(i).append("].players[").append(j).append("]");
                }
            }
        }
        if (normalized > 0) {
            ExtractionOrchestrator.log.info("[名册归一] 单打组别 members []→null 共 {} 处：{}", normalized,
                    where.length() > pathLogBudget ? where.substring(0, pathLogBudget) + "…" : where);
        }
    }

    /**
     * Batch B W2：形态 B 归并去重——把 {@code incoming} 中与 target 已有成员或彼此之间
     * (normalize(姓名), jerseyNumber) 完全相同的条目剔除，其余按原序追加；返回剔除数。
     *
     * <p>次键（号码）缺失时不判重：同名无号的两行无法区分是「重复行」还是「真实同名两人」，
     * 宁可保留（宁缺勿误并）；排球号码唯一 ⇒ 真重复可确定性剔除。</p>
     */
    static int mergeTeamMembersDedup(List<Draft.TeamMemberDraft> target,
                                     List<Draft.TeamMemberDraft> incoming) {
        if (incoming == null || incoming.isEmpty()) {
            return 0;
        }
        Set<String> keys = new HashSet<>();
        for (Draft.TeamMemberDraft m : target) {
            String k = teamMemberDedupKey(m);
            if (k != null) {
                keys.add(k);
            }
        }
        int removed = 0;
        for (Draft.TeamMemberDraft m : incoming) {
            String k = teamMemberDedupKey(m);
            if (k != null && !keys.add(k)) {
                removed++;
                continue;
            }
            target.add(m);
        }
        return removed;
    }

    private static String teamMemberDedupKey(Draft.TeamMemberDraft m) {
        if (m == null) {
            return null;
        }
        String name = ExtractionOrchestrator.normalize(ExtractionOrchestrator.wrappedValue(m.getName()));
        Integer jersey = ExtractionOrchestrator.wrappedValue(m.getJerseyNumber());
        if (name.isEmpty() || jersey == null) {
            return null;
        }
        return name + "|" + jersey;
    }

    /** Batch B W2：形态 A 归并去重——(normalize(姓名), seed)；seed 缺失时不判重。 */
    static int mergePlayersDedup(List<Draft.PlayerDraft> target, List<Draft.PlayerDraft> incoming) {
        if (incoming == null || incoming.isEmpty()) {
            return 0;
        }
        Set<String> keys = new HashSet<>();
        for (Draft.PlayerDraft p : target) {
            String k = playerDedupKey(p);
            if (k != null) {
                keys.add(k);
            }
        }
        int removed = 0;
        for (Draft.PlayerDraft p : incoming) {
            String k = playerDedupKey(p);
            if (k != null && !keys.add(k)) {
                removed++;
                continue;
            }
            target.add(p);
        }
        return removed;
    }

    private static String playerDedupKey(Draft.PlayerDraft p) {
        if (p == null) {
            return null;
        }
        String name = ExtractionOrchestrator.normalize(ExtractionOrchestrator.wrappedValue(p.getName()));
        Integer seed = ExtractionOrchestrator.wrappedValue(p.getSeed());
        if (name.isEmpty() || seed == null) {
            return null;
        }
        return name + "|" + seed;
    }

    /** 骨架是否「只有一个实体且它无名称」（匿名唯一归并判定；formA 传 divisions、formB 传 teams） */
    static boolean isUnnamedSingleSkeleton(List<?> entities) {
        return entities != null && entities.size() == 1 && !EntityResolver.hasEntityName(entities.get(0));
    }
}
