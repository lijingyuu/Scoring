package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.parse.DocumentParseService;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 文档摘要与全文拼接阶段（A4a 自 {@link ExtractionOrchestrator} 原样抽离的纯静态辅助）：
 * 勘探摘要（v2 单片语义）、勘探摘要逐单元文本块、规则映射全文档文本与裁剪输入。
 * 全部方法无状态、模型无关；RECON_SUMMARY_MAX_CHARS / FULL_TEXT_MAX_CHARS 常量与 log
 * 仍在编排器，按包级可见引用。
 */
final class DocText {

    private DocText() {
    }

    /**
     * 勘探摘要（v2 单片语义，<b>字节级不变</b>）：各 sheet/表头区全量 + 每 sheet 前 3 行 +
     * PDF 各页全部非空行，带位置标注；超 8000 字符按单元块截断。
     *
     * <p>长文档不再依赖本方法的截断产物：{@link #reconChunks} 用未截断的 {@link #docSummaryBlocks}
     * 切分全文。小文档（≤8000）两路径产物逐字节一致。</p>
     */
    static String docSummary(ParsedDocument doc) {
        StringBuilder sb = new StringBuilder();
        for (String block : docSummaryBlocks(doc)) {
            sb.append(block);
            if (sb.length() > ExtractionOrchestrator.RECON_SUMMARY_MAX_CHARS) {
                sb.append("…（摘要截断）");
                break;
            }
        }
        return sb.toString();
    }

    /**
     * 勘探摘要的完整逐单元文本块（未截断，每块以 {@code \n} 结尾、可含多行）。
     *
     * <p>顺序与 {@link #docSummary} 旧实现逐字一致：① 全部 {@code sheet} 单元 →
     * ② 按 unit 顺序的每 sheet 前 3 行 / PDF 各页全行（含多文件分节标题）。</p>
     */
    static List<String> docSummaryBlocks(ParsedDocument doc) {
        List<String> blocks = new ArrayList<>();
        // ① sheet 头区全量（与旧 appendUnits 完全同构）
        Integer lastFile = null;
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (DocumentParseService.SOURCE_SHEET.equals(u.getSource())
                    && u.getText() != null && !u.getText().isBlank()) {
                StringBuilder b = new StringBuilder();
                appendFileHeader(b, u, lastFile);
                lastFile = u.getFileIndex();
                appendUnit(b, u);
                blocks.add(b.toString());
            }
        }
        // ② 每 sheet 前 3 行 + PDF 各页全部非空行
        Map<String, Integer> rowCount = new HashMap<>();
        lastFile = null;
        for (ParsedDocument.Unit u : doc.getUnits()) {
            StringBuilder b = new StringBuilder();
            appendFileHeader(b, u, lastFile);
            lastFile = u.getFileIndex();
            if (DocumentParseService.SOURCE_ROW.equals(u.getSource()) && u.getText() != null && !u.getText().isBlank()) {
                String sheet = (u.getFileIndex() == null ? "" : u.getFileIndex() + "\u0001")
                        + (u.getSheet() == null ? "" : u.getSheet());
                int seen = rowCount.merge(sheet, 1, Integer::sum);
                if (seen <= 3) {
                    appendUnit(b, u);
                }
            } else if (DocumentParseService.SOURCE_PAGE.equals(u.getSource()) && u.getText() != null) {
                for (String line : RosterSegmenter.nonBlankLines(u.getText())) {
                    b.append(RosterSegmenter.locPrefix("page", u.getRef(), null, u.getFileIndex()))
                      .append(' ').append(line).append('\n');
                }
            }
            if (b.length() > 0) {
                blocks.add(b.toString());
            }
        }
        return blocks;
    }

    /** 规则映射输入：全文档文本（带位置标注 + 多文件分节），超长截断 */
    static String fullDocText(ParsedDocument doc) {
        StringBuilder sb = new StringBuilder();
        Integer lastFile = null;
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (u.getText() == null || u.getText().isBlank()) {
                continue;
            }
            appendFileHeader(sb, u, lastFile);
            lastFile = u.getFileIndex();
            appendUnit(sb, u);
            if (sb.length() > ExtractionOrchestrator.FULL_TEXT_MAX_CHARS) {
                sb.append("…（文档截断）");
                break;
            }
        }
        return sb.toString();
    }

    /**
     * 规则映射输入（job6 B1）：与 {@link #fullDocText} 同构，但<b>剔除 Excel 名册行</b>
     * （{@code source=row} 且带 sheet / 所属文件 docType=EXCEL）——88 行球员名单与赛制规则无关，
     * 却占了规则映射 prompt 的 27.7% 字符（实测 3304/11932），拉高非流式长生成的超时风险。
     *
     * <p>保留：PDF page 文本、<b>Excel sheet 头区单元</b>（规则常写在 sheet 头部）、DOCX 段落
     * （row 且无 sheet）。只影响规则映射任务，<b>不改勘探 docSummary / 名册 rosterSegments 的输入</b>；
     * 单文件 PDF/DOCX 的输出与 {@link #fullDocText} 逐字节一致。</p>
     */
    static String ruleMappingText(ParsedDocument doc) {
        StringBuilder sb = new StringBuilder();
        Integer lastFile = null;
        int skipped = 0;
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (u.getText() == null || u.getText().isBlank()) {
                continue;
            }
            if (DocumentParseService.SOURCE_ROW.equals(u.getSource()) && RosterSegmenter.isExcelRosterRow(doc, u)) {
                skipped++;
                continue;
            }
            appendFileHeader(sb, u, lastFile);
            lastFile = u.getFileIndex();
            appendUnit(sb, u);
            if (sb.length() > ExtractionOrchestrator.FULL_TEXT_MAX_CHARS) {
                sb.append("…（文档截断）");
                break;
            }
        }
        ExtractionOrchestrator.log.debug("规则映射输入裁剪：跳过 Excel 名册行 {} 条，输出 {} 字符", skipped, sb.length());
        return sb.toString();
    }

    private static void appendUnits(StringBuilder sb, ParsedDocument doc, java.util.function.Predicate<ParsedDocument.Unit> filter) {
        Integer lastFile = null;
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (filter.test(u) && u.getText() != null && !u.getText().isBlank()) {
                appendFileHeader(sb, u, lastFile);
                lastFile = u.getFileIndex();
                appendUnit(sb, u);
            }
        }
    }

    /** 多文件分节标注：[文件0: 规程.pdf]（单文件 fileIndex=null 时不输出，行为不变） */
    private static void appendFileHeader(StringBuilder sb, ParsedDocument.Unit u, Integer lastFile) {
        if (u.getFileIndex() != null && !u.getFileIndex().equals(lastFile)) {
            sb.append("[文件").append(u.getFileIndex()).append(": ")
              .append(u.getFileName()).append("]\n");
        }
    }

    private static void appendUnit(StringBuilder sb, ParsedDocument.Unit u) {
        if (DocumentParseService.SOURCE_PAGE.equals(u.getSource())) {
            for (String line : RosterSegmenter.nonBlankLines(u.getText())) {
                sb.append(RosterSegmenter.locPrefix("page", u.getRef(), null, u.getFileIndex())).append(' ').append(line).append('\n');
            }
        } else {
            sb.append(RosterSegmenter.locPrefix(u.getSource(), u.getRef(), u.getSheet(), u.getFileIndex())).append(' ')
              .append(u.getText().trim()).append('\n');
        }
    }
}
