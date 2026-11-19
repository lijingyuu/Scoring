package com.scoring.backend.service.tournamentimport;

/**
 * 锚定文本访问接口：按 evidence 的 source/ref 取回对应解析文本，供 quote 归一化命中校验
 * （实施方案 §5#5 防幻觉主防线）。
 *
 * <p>source 取值："page"（PDF，ref=1 起始页码）/"sheet"（Excel 工作表名）/"row"（Excel 行号，1 起始）。
 * 返回 null 表示该页/表/行无解析文本，视同锚定未命中。</p>
 */
public interface AnchoringTextProvider {

    /**
     * 取回 source+ref 对应的解析文本。
     *
     * @param source evidence.source（page / sheet / row）
     * @param ref    evidence.ref（页码/sheet 名/行号，可能是 Integer 或 String）
     * @return 解析文本全文；无对应文本时返回 null
     */
    String lookup(String source, Object ref);

    /**
     * 按 Schema §3 规则 4 的键约定取文本：仅 source="row" 且 sheet 非空时用复合键 sheet+":"+ref，
     * 否则退化为纯 ref 键（page/sheet source 忽略 sheet 字段）。
     * 默认实现向后兼容只认纯 ref 键的旧实现。
     */
    default String lookup(String source, Object ref, String sheet) {
        return lookup(source, ref);
    }

    /**
     * 多文件锚定（Schema §3 规则 5）：fileIndex 非空时优先按文件精准键
     * file:{fileIndex}:{ref}（row 带 sheet 时为 file:{fileIndex}:{sheet}:{ref}）；
     * fileIndex 为空时退化为三参宽松查找（跨文件合并文本），保证旧 evidence 兼容。
     * 默认实现忽略 fileIndex，向后兼容旧实现。
     */
    default String lookup(String source, Object ref, String sheet, Integer fileIndex) {
        return lookup(source, ref, sheet);
    }
}
