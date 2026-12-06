package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.Draft;
import com.scoring.backend.service.tournamentimport.DraftValidator;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 实体对齐阶段（A1 自 {@link ExtractionOrchestrator} 原样抽离的纯静态辅助）：骨架实体名归一化索引、
 * 命中实体展示名与交叉比对归一化。归一化原语 normalize / wrappedValue / SEPARATOR_CHARS 仍在编排器，
 * 按包级可见引用。归属判定 resolveEntity/aliasIndexOf 留在编排器（冻结测试直接引用）。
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
}
