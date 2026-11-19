package com.scoring.backend.service.tournamentimport.parse;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 解析层产物：文档元信息 + 页/表/行级文本单元。
 *
 * <p>units 的 source/ref 语义与《AI秩序册一键建赛-中间Schema-v1.0.md》§3 evidence 结构逐一同名：
 * "page"（PDF，ref=Integer 1 起始页码）/ "sheet"（Excel 工作表名 / DOCX 表格区伪 sheet 名，
 * ref=String）/ "row"（Excel 行号、DOCX 段落序号，ref=Integer 1 起始）。
 * 抽取层给出的 evidence{source, ref, quote} 须能在对应 unit 文本（归一化后）中命中。</p>
 */
public class ParsedDocument {

    /**
     * 文档类型。PDF_TEXT / PDF_SCAN / EXCEL 为 Schema §3 已冻结三值；
     * DOCX 为本实现新增值（Draft.Meta.docType 为 String、V33 doc_type 为 VARCHAR(16)，均可容纳，
     * 无需改表——见实施方案 Phase 1 决策记录）。
     */
    public enum DocType { EXCEL, PDF_TEXT, PDF_SCAN, DOCX }

    private final DocType docType;
    private final int pageCount;
    private final String fileName;
    private final String fileHash;
    private final List<Unit> units;
    private final List<FileInfo> files;

    public ParsedDocument(DocType docType, int pageCount, String fileName, String fileHash, List<Unit> units) {
        this(docType, pageCount, fileName, fileHash, units, null);
    }

    public ParsedDocument(DocType docType, int pageCount, String fileName, String fileHash,
                          List<Unit> units, List<FileInfo> files) {
        this.docType = docType;
        this.pageCount = pageCount;
        this.fileName = fileName;
        this.fileHash = fileHash;
        this.units = Collections.unmodifiableList(new ArrayList<>(units));
        this.files = files == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(files));
    }

    public DocType getDocType() { return docType; }
    public int getPageCount() { return pageCount; }
    public String getFileName() { return fileName; }
    public String getFileHash() { return fileHash; }
    public List<Unit> getUnits() { return units; }
    /** 多文件解析时逐文件元信息（单文件为空列表；Schema meta.files，可选新增） */
    public List<FileInfo> getFiles() { return files; }

    /** 单个源文件元信息（多文件合并时写入 meta.files） */
    public static class FileInfo {

        private final String fileName;
        private final DocType docType;
        private final int pageCount;
        private final String fileHash;

        public FileInfo(String fileName, DocType docType, int pageCount, String fileHash) {
            this.fileName = fileName;
            this.docType = docType;
            this.pageCount = pageCount;
            this.fileHash = fileHash;
        }

        public String getFileName() { return fileName; }
        public DocType getDocType() { return docType; }
        public int getPageCount() { return pageCount; }
        public String getFileHash() { return fileHash; }
    }

    /** 一个可被 evidence{source, ref, quote} 锚定的解析文本单元 */
    public static class Unit {

        private final String source; // "page" | "sheet" | "row"
        private final Object ref;    // Integer（页码/行号，1 起始）或 String（sheet 名）
        private final String text;

        /**
         * row unit 的归属 sheet 名（Schema §3 规则 4：锚定复合键 sheet:ref 需要它）；
         * page / sheet unit 及 DOCX row unit（无 sheet 概念）为 null。
         */
        private final String sheet;

        /** 多文件合并时的源文件下标（0 起）；单文件解析为 null（Schema evidence.file 可选新增） */
        private final Integer fileIndex;

        /** 多文件合并时的源文件名；单文件解析为 null */
        private final String fileName;

        public Unit(String source, Object ref, String text) {
            this(source, ref, text, null);
        }

        public Unit(String source, Object ref, String text, String sheet) {
            this(source, ref, text, sheet, null, null);
        }

        public Unit(String source, Object ref, String text, String sheet, Integer fileIndex, String fileName) {
            this.source = source;
            this.ref = ref;
            this.text = text;
            this.sheet = sheet;
            this.fileIndex = fileIndex;
            this.fileName = fileName;
        }

        public String getSource() { return source; }
        public Object getRef() { return ref; }
        public String getText() { return text; }
        public String getSheet() { return sheet; }
        public Integer getFileIndex() { return fileIndex; }
        public String getFileName() { return fileName; }
    }
}
