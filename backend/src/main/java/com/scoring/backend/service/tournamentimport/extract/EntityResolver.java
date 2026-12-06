package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.Draft;
import com.scoring.backend.service.tournamentimport.DraftValidator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 实体对齐阶段（A1 自 {@link ExtractionOrchestrator} 原样抽离的纯静态辅助）：骨架实体名归一化索引、
 * 命中实体展示名与交叉比对归一化。归一化原语 normalize / wrappedValue / SEPARATOR_CHARS 仍在编排器，
 * 按包级可见引用。归属判定 resolveEntity/aliasIndexOf（A3 自编排器原样抽入；编排器保留同名委托桩供
 * 冻结测试直接引用），命中类型为 {@link ExtractionOrchestrator.EntityHit}。
 */
final class EntityResolver {

    private EntityResolver() {
    }

    /** 骨架实体是否带可展示名称（与 {@link #entityDisplayNames} 的 null/blank 过滤口径一致） */
    static boolean hasEntityName(Object entity) {
        String name = entity instanceof Draft.DivisionDraft d ? ExtractionOrchestrator.wrappedValue(d.getName())
                : entity instanceof Draft.TeamDraft t ? ExtractionOrchestrator.wrappedValue(t.getName()) : null;
        return name != null && !name.isBlank();
    }

    /** 命中实体在勘探骨架中的展示名（仅用于日志；entityIndex 反查失败时回退到片段名） */
    static String entityDisplayName(Map<String, List<Integer>> entityIndex, Integer index, String fallback) {
        for (Map.Entry<String, List<Integer>> e : entityIndex.entrySet()) {
            if (e.getValue().contains(index)) {
                return e.getKey();
            }
        }
        return fallback;
    }

    /** normalize 基础上再剔除分隔/修饰符，使「安邦-球队 1」≈「安邦球队1」 */
    static String compact(String s) {
        String base = ExtractionOrchestrator.normalize(s);
        StringBuilder sb = new StringBuilder(base.length());
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            if (ExtractionOrchestrator.SEPARATOR_CHARS.indexOf(c) < 0) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 归一化比对：数字按数值、字符串去空白 + 全半角统一（DraftValidator.normalize 同口径） */
    static boolean sameValue(Object a, Object b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        if (a instanceof Number na && b instanceof Number nb) {
            return na.longValue() == nb.longValue();
        }
        if (a instanceof Boolean ba && b instanceof Boolean bb) {
            return ba.equals(bb);
        }
        return DraftValidator.normalize(String.valueOf(a)).equals(DraftValidator.normalize(String.valueOf(b)));
    }

    static String disp(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    /**
     * 实体名归一化索引：一个归一化名可对应多个骨架下标（同名两队/两组）。
     * 旧实现 {@code putIfAbsent} 只保留首下标 ⇒ 同名第二实体永远命中不到、名册被灌进第一实体。
     */
    static void indexEntities(Map<String, List<Integer>> entityIndex, int size,
                              java.util.function.IntFunction<String> nameOf) {
        for (int i = 0; i < size; i++) {
            String name = nameOf.apply(i);
            if (name != null && !name.isBlank()) {
                entityIndex.computeIfAbsent(ExtractionOrchestrator.normalize(name), k -> new ArrayList<>()).add(i);
            }
        }
    }

    static List<String> entityDisplayNames(Map<String, List<Integer>> entityIndex, List<?> entities) {
        List<String> names = new ArrayList<>();
        entities.forEach(e -> {
            String n = e instanceof Draft.DivisionDraft d ? ExtractionOrchestrator.wrappedValue(d.getName())
                    : e instanceof Draft.TeamDraft t ? ExtractionOrchestrator.wrappedValue(t.getName()) : null;
            if (n != null && !n.isBlank()) {
                names.add(n);
            }
        });
        if (names.isEmpty()) {
            names.addAll(entityIndex.keySet());
        }
        return names;
    }

    static String displayName(Draft.Wrapped<String> w) {
        String v = ExtractionOrchestrator.wrappedValue(w);
        return v == null || v.isBlank() ? "未命名" : v;
    }

    /** 别名索引：强归一化实体名 → 实体下标列表（列表长度 &gt; 1 = 歧义源，回退时不得乱归） */
    static Map<String, List<Integer>> aliasIndexOf(Map<String, List<Integer>> entityIndex) {
        Map<String, List<Integer>> aliasIndex = new LinkedHashMap<>();
        entityIndex.forEach((normalized, indexes) -> {
            List<Integer> bucket = aliasIndex.computeIfAbsent(EntityResolver.compact(normalized), k -> new ArrayList<>());
            bucket.addAll(indexes);
        });
        return aliasIndex;
    }

    /**
     * 保守回退链（仅在精确匹配未命中后执行，歧义 ⇒ 返回 null 走人工）：
     * <ol>
     *   <li>exact：normalize（去空白+全半角）后与勘探实体名全等；</li>
     *   <li>alias：再剔除分隔/修饰符后全等（「安邦-球队 1」≈「安邦球队1」）；</li>
     *   <li>sheet-composite：Excel 片段名 + 当前分片 sheet 名前缀拼接后全等
     *       （sheet「安邦」+ 行内「球队1」→ 勘探队名「安邦球队1」）；</li>
     *   <li>unique-prefix / unique-contained：片段名与实体名互为前缀，且**全局仅一个**
     *       实体命中（如「安邦」→ 唯一「安邦球队1」）；两个以上命中一律视为歧义不乱归。</li>
     * </ol>
     */
    static ExtractionOrchestrator.EntityHit resolveEntity(String rawName, String segSheet, Map<String, List<Integer>> entityIndex,
                                                          Map<String, List<Integer>> aliasIndex) {
        return resolveEntity(rawName, segSheet, entityIndex, aliasIndex, null);
    }

    /**
     * 同 {@link #resolveEntity(String, String, Map, Map)}，额外把「同名实体歧义」写入 failures
     * （failures=null 时只判定不记录，供纯判定用例使用）。
     */
    static ExtractionOrchestrator.EntityHit resolveEntity(String rawName, String segSheet, Map<String, List<Integer>> entityIndex,
                                                          Map<String, List<Integer>> aliasIndex, List<String> failures) {
        String normalized = ExtractionOrchestrator.normalize(rawName);
        if (normalized.isEmpty()) {
            return null;
        }
        List<Integer> exact = entityIndex.get(normalized);
        if (exact != null) {
            if (exact.size() == 1) {
                return new ExtractionOrchestrator.EntityHit(exact.get(0), "exact", rawName);
            }
            // 同名实体（归一化后完全同名）⇒ 无法确定归属，宁可不归并
            if (failures != null) {
                failures.add("同名实体歧义，宁可不归：「" + rawName + "」（命中 " + exact.size() + " 个实体）");
            }
            return null;
        }
        String key = EntityResolver.compact(rawName);
        if (key.length() < 2) {
            return null; // 单字（或只剩修饰符）不足以判定唯一性
        }
        List<Integer> candidates = aliasIndex.get(key);
        String strategy = "alias";
        if (candidates == null && segSheet != null) {
            String sheetKey = EntityResolver.compact(segSheet);
            if (!sheetKey.isEmpty()) {
                candidates = aliasIndex.get(sheetKey + key);
                strategy = "sheet-composite";
            }
        }
        if (candidates != null) {
            if (candidates.size() != 1) {
                return null; // 同一强归一化名命中多个实体⇒歧义
            }
            Integer index = candidates.get(0);
            return new ExtractionOrchestrator.EntityHit(index, strategy, EntityResolver.entityDisplayName(entityIndex, index, rawName));
        }
        int prefixHits = 0;
        Integer prefixHit = null;
        int containedHits = 0;
        Integer containedHit = null;
        for (Map.Entry<String, List<Integer>> e : aliasIndex.entrySet()) {
            String name = e.getKey();
            for (Integer index : e.getValue()) {
                if (name.startsWith(key)) {
                    prefixHits++;
                    prefixHit = index;
                }
                if (name.length() >= 2 && key.startsWith(name)) {
                    containedHits++;
                    containedHit = index;
                }
            }
        }
        if (prefixHits == 1 && containedHits == 0) {
            return new ExtractionOrchestrator.EntityHit(prefixHit, "unique-prefix", EntityResolver.entityDisplayName(entityIndex, prefixHit, rawName));
        }
        if (containedHits == 1 && prefixHits == 0) {
            return new ExtractionOrchestrator.EntityHit(containedHit, "unique-contained", EntityResolver.entityDisplayName(entityIndex, containedHit, rawName));
        }
        return null; // 歧义（双向多命中 / 多命中互斥）⇒ 宁记归属失败
    }
}
