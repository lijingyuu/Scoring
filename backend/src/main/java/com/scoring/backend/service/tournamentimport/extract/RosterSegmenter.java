package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.parse.DocumentParseService;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;

import java.util.ArrayList;
import java.util.List;

/**
 * 名单分段阶段（A1 自 {@link ExtractionOrchestrator} 原样抽离的纯静态辅助）：名册片段位置标注、
 * Excel/DOCX 行路由判定、逐行 ref 回落与空白行切分。全部方法无状态、模型无关。
 */
final class RosterSegmenter {

    private RosterSegmenter() {
    }

    /** 续段表头上下文的行标注：保留 source/ref（真实行号）但<b>不写 sheet</b>，避免与数据行指纹混淆 */
    static String contextLocPrefix(String source, Object ref, Integer fileIndex) {
        StringBuilder sb = new StringBuilder("[");
        if (fileIndex != null) {
            sb.append("file=").append(fileIndex).append(',');
        }
        sb.append("source=").append(source).append(",ref=").append(ref).append(",context=header]");
        return sb.toString();
    }

    static String locPrefix(String source, Object ref, String sheet) {
        return locPrefix(source, ref, sheet, null);
    }

    static String locPrefix(String source, Object ref, String sheet, Integer fileIndex) {
        StringBuilder sb = new StringBuilder("[");
        if (fileIndex != null) {
            sb.append("file=").append(fileIndex).append(',');
        }
        sb.append("source=").append(source).append(",ref=").append(ref);
        if (sheet != null && !sheet.isBlank()) {
            sb.append(",sheet=").append(sheet);
        }
        return sb.append(']').toString();
    }

    /**
     * 后缀末端落在行尾 {@value #SECTION_TITLE_TAIL_CHARS} 字窗口内（装饰后缀「组/名单/赛」容忍度）。
     * 审查 r1🟡1 廉价闸：全行含冒号 ⇒ label/value 行（「胜者:甲组男子」「甲组男子:9:00」）拒；
     * 后缀末端之后的尾部窗口含 ASCII 数字 ⇒ 页脚/序号注记（「甲组男子第12页」）拒。
     * 真实标题「…锦标赛甲组女子组」「甲组男子组名单」无冒号/尾部数字 ⇒ 不受影响。
     */
    static boolean suffixAnchorsTail(String normalized, String suffix) {
        if (normalized.indexOf(':') >= 0) {
            return false;
        }
        int end = normalized.lastIndexOf(suffix) + suffix.length();
        if (end < normalized.length() - ExtractionOrchestrator.SECTION_TITLE_TAIL_CHARS) {
            return false;
        }
        for (int i = end; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (c >= '0' && c <= '9') {
                return false;
            }
        }
        return true;
    }

    /**
     * 文档内是否存在「会入名册分片」的 Excel 名册行（job8 A 的 PDF 跳过开关）。
     *
     * <p>判定与主循环的 Excel 行入组条件逐字对齐：{@code source=row} 且文本非空白且
     * {@link #isExcelRosterRow}；只有空行 Excel（入不了组）不会误触跳过，保证 PDF 名册行为不缩水。
     * 单文件 PDF/DOCX（无 Excel 行）恒为 false ⇒ 分片序列与旧实现逐字节一致。</p>
     */
    static boolean hasExcelRosterRow(ParsedDocument doc) {
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (DocumentParseService.SOURCE_ROW.equals(u.getSource())
                    && u.getText() != null && !u.getText().isBlank()
                    && isExcelRosterRow(doc, u)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 单元所属源文件的 docType：多文件合并取 {@code files[fileIndex]}（parseMulti 逐文件明细），
     * 单文件（fileIndex=null 或无 files 明细）取顶层 docType ⇒ 单文件行为与旧实现一致。
     */
    static ParsedDocument.DocType docTypeOf(ParsedDocument doc, Integer fileIndex) {
        if (fileIndex != null && doc.getFiles() != null
                && fileIndex >= 0 && fileIndex < doc.getFiles().size()) {
            ParsedDocument.DocType type = doc.getFiles().get(fileIndex).getDocType();
            if (type != null) {
                return type;
            }
        }
        return doc.getDocType();
    }

    /** Excel 名册行判定：row 单元带非空 sheet，或所属文件 docType=EXCEL（分片路由与规则映射输入裁剪共用） */
    static boolean isExcelRosterRow(ParsedDocument doc, ParsedDocument.Unit u) {
        return (u.getSheet() != null && !u.getSheet().isBlank())
                || docTypeOf(doc, u.getFileIndex()) == ParsedDocument.DocType.EXCEL;
    }

    /** Excel 分组键：fileIndex 前缀 + sheet（单文件 fileIndex=null 时纯 sheet） */
    static String groupKey(Integer fileIndex, String sheet) {
        return (fileIndex == null ? "" : fileIndex + "\u0001") + sheet;
    }

    /** 逐行 ref 回落：全部取片段级 ref（= F2 前的组级粒度） */
    static List<Object> repeatRef(Object ref, int size) {
        List<Object> refs = new ArrayList<>(Math.max(0, size));
        for (int i = 0; i < size; i++) {
            refs.add(ref);
        }
        return refs;
    }

    static List<String> nonBlankLines(String text) {
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\r?\n")) {
            if (!line.isBlank()) {
                lines.add(line.trim());
            }
        }
        return lines;
    }
}
