package com.scoring.backend.service.tournamentimport;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * P0 默认实现：基于 Map 的锚定文本仓库。
 * ref 统一按字符串匹配（String.valueOf），兼容 Integer 页码/行号与 String sheet 名两种键。
 */
public class MapAnchoringTextProvider implements AnchoringTextProvider {

    private final Map<String, Map<String, String>> texts = new LinkedHashMap<>();

    public MapAnchoringTextProvider() {
    }

    public MapAnchoringTextProvider(Map<String, Map<String, String>> texts) {
        if (texts != null) {
            texts.forEach((source, byRef) ->
                    this.texts.put(source, new LinkedHashMap<>(byRef)));
        }
    }

    /**
     * 登记一段解析文本。
     *
     * @param source page / sheet / row
     * @param ref    页码（int）或 sheet 名/行号
     * @param text   该页/表/行的完整解析文本
     * @return this（链式）
     */
    public MapAnchoringTextProvider put(String source, Object ref, String text) {
        if (source == null || ref == null) {
            return this;
        }
        texts.computeIfAbsent(source, k -> new LinkedHashMap<>()).put(String.valueOf(ref), text);
        return this;
    }

    @Override
    public String lookup(String source, Object ref) {
        if (source == null || ref == null) {
            return null;
        }
        Map<String, String> byRef = texts.get(source);
        return byRef == null ? null : byRef.get(String.valueOf(ref));
    }

    /**
     * Schema §3 规则 4：仅 source="row" 且 sheet 非空时用复合键 sheet+":"+ref；否则纯 ref 键。
     * 解析层须同时产出两种键（合并键 + sheet 前缀键），本实现对既有纯 ref 键 Map 完全向后兼容。
     */
    @Override
    public String lookup(String source, Object ref, String sheet) {
        if (source == null || ref == null) {
            return null;
        }
        Map<String, String> byRef = texts.get(source);
        if (byRef == null) {
            return null;
        }
        boolean useSheetKey = "row".equals(source) && sheet != null && !sheet.trim().isEmpty();
        if (useSheetKey) {
            return byRef.get(sheet + ":" + ref);
        }
        return byRef.get(String.valueOf(ref));
    }

    /**
     * 多文件（Schema §3 规则 5）：fileIndex 非空 ⇒ 精准键 file:{fileIndex}:{ref}
     * （row 带 sheet ⇒ file:{fileIndex}:{sheet}:{ref}）；未命中或 fileIndex 为空 ⇒
     * 退化为三参宽松查找（跨文件合并文本）。
     */
    @Override
    public String lookup(String source, Object ref, String sheet, Integer fileIndex) {
        if (fileIndex == null) {
            return lookup(source, ref, sheet);
        }
        if (source == null || ref == null) {
            return null;
        }
        Map<String, String> byRef = texts.get(source);
        if (byRef == null) {
            return null;
        }
        boolean useSheetKey = "row".equals(source) && sheet != null && !sheet.trim().isEmpty();
        String key = useSheetKey
                ? "file:" + fileIndex + ":" + sheet + ":" + ref
                : "file:" + fileIndex + ":" + ref;
        String text = byRef.get(key);
        return text != null ? text : lookup(source, ref, sheet);
    }
}
