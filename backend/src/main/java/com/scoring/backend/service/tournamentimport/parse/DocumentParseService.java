package com.scoring.backend.service.tournamentimport.parse;

import com.scoring.backend.service.tournamentimport.AnchoringTextProvider;
import com.scoring.backend.service.tournamentimport.MapAnchoringTextProvider;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 解析层（确定性，无 LLM / DB）：Excel / PDF / DOCX → 页/表/行级文本，供锚定与抽取使用
 * （实施方案 §1 架构图"解析层"，Phase 1 范围）。
 *
 * <p>分发规则（扩展名优先，魔数兜底）：xlsx/xls → POI WorkbookFactory（HSSF/XSSF 自动识别）；
 * pdf → PDFBox 逐页文本层；docx → XWPF 段落 + 表格；.doc 老格式（OLE2 魔数与 .xls 相同，
 * 只能按扩展名甄别）一律 {@link ImportParseException}("UNSUPPORTED_DOC")。</p>
 *
 * <p>产出约定（Schema §3 evidence 语义）：</p>
 * <ul>
 *   <li>PDF：每页一个 page unit（ref=1 起始页码）。docType 判定：去空白后文本字符数 &lt; 30
 *       的页占比 <b>严格大于</b> 30% ⇒ PDF_SCAN，否则 PDF_TEXT（整数运算 shortPages*10 &gt; pages*3，
 *       避免浮点边界抖动）。扫描页同样产出（空/短文本）page unit，P2 视觉通道据此逐页补文本。</li>
 *   <li>Excel：每 sheet 一个 sheet unit（表头区）+ 每个非空行一个 row unit（行号 1 起始含表头行，
 *       单元格 tab 连接、去前后空格）。<b>表头区定义（解析层唯一解释性约定）</b>：
 *       (a) 存在空行 ⇒ 首个空行之前的所有非空行；
 *       (b) 无空行且多数非空行含 ≥2 个非空单元格（表格型）⇒ 仅首行（标题行）；
 *       (c) 无空行且不满足 (b)（纯散文 sheet，如"规程"页）⇒ 全部行。
 *       合并单元格原样输出（值在左上角、其余为空串占位），不做向下填充等业务推断（留给抽取层）。</li>
 *   <li>DOCX：正文段落按顺序产出 row unit（行号=段落序号，空段落计数但不产出 unit）+
 *       一个 sheet unit 聚合全部表格区文本（ref=伪 sheet 名"表格"）。docType=DOCX（新增枚举值，
 *       Draft.Meta.docType 为 String 可容纳）。</li>
 * </ul>
 *
 * <p>上限（实施方案 §1①）：文件 &gt; 20MB ⇒ FILE_TOO_LARGE；PDF &gt; 60 页 ⇒ TOO_MANY_PAGES。
 * 两项默认值即 {@link ParseOptions#defaults()} 的口径，常量 {@link #MAX_FILE_BYTES} /
 * {@link #MAX_PDF_PAGES} 仅作配置缺省时的兜底：产品路径（{@code ImportJobService}）改用三参
 * {@link #parse(byte[], String, ParseOptions)}，上限来自 {@code llm.quota.max-file-mb / max-pages}
 * （yml/env 可配，job25/26 238 页秩序册被硬编码 60 页判 TOO_MANY_PAGES 的根因）。
 * 两参重载保留为「未配置 = 60 页 / 20MB」的兜底入口；产品代码不得传 {@link ParseOptions#unlimited()}。</p>
 *
 * <p>下游适配：{@link #toAnchoringMap} / {@link #toAnchoringProvider} 生成与 T4
 * {@link MapAnchoringTextProvider} 同构的仓库（外层 key=source，内层 key=String.valueOf(ref)），
 * 直接喂 {@code DraftValidator}/{@code AnchoringTextProvider.lookup}。</p>
 */
public class DocumentParseService {

    public static final int MAX_FILE_BYTES = 20 * 1024 * 1024;
    public static final int MAX_PDF_PAGES = 60;

    public static final String SOURCE_PAGE = "page";
    public static final String SOURCE_SHEET = "sheet";
    public static final String SOURCE_ROW = "row";

    /** DOCX 表格区聚合成单个 sheet unit 时使用的伪 sheet 名（Schema §3：sheet ref 为 string） */
    public static final String DOCX_TABLE_SHEET_REF = "表格";

    /** 扫描页判定：去空白后文本字符数 < 30 的页视为短文本页 */
    static final int SCAN_PAGE_MIN_CHARS = 30;
    /** 短文本页占比阈值 3/10（严格大于），整数运算等价于 > 30% */
    static final int SCAN_PAGE_RATIO_NUM = 3;
    static final int SCAN_PAGE_RATIO_DEN = 10;

    private static final byte[] PDF_MAGIC = {'%', 'P', 'D', 'F'};
    private static final byte[] OLE2_MAGIC = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
            (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};
    private static final byte[] ZIP_MAGIC = {'P', 'K', 0x03, 0x04};

    private final DataFormatter cellFormatter = new DataFormatter();

    /**
     * 解析上传文件（配额固定为兜底口径 20MB / 60 页；产品路径请走三参重载并传
     * {@link ParseOptions#configured(int, int)}，使 {@code llm.quota.*} 生效）。
     *
     * @param content  文件原始字节
     * @param fileName 原始文件名（含扩展名；扩展名参与格式分发）
     * @return 解析产物（units 不可变）
     * @throws ImportParseException FILE_TOO_LARGE / TOO_MANY_PAGES / UNSUPPORTED_DOC /
     *                              UNSUPPORTED_FORMAT / EMPTY_FILE / PARSE_FAILED
     */
    public ParsedDocument parse(byte[] content, String fileName) {
        return parse(content, fileName, ParseOptions.defaults());
    }

    /**
     * 多文件解析（1~3 个）：逐文件独立解析后合并。首文件为主文件（docType 取首文件），
     * pageCount 为各文件之和；units 保持各文件解析顺序拼接，并写入 fileIndex（0 起）/fileName。
     *
     * <p>单文件委托 {@link #parse(byte[], String)} 原路径，产出与既有单文件完全一致
     * （Unit.fileIndex 为 null，不新增 file 前缀锚定键）。配额取 {@link ParseOptions#defaults()}。</p>
     *
     * @param files 文件内容 + 原始文件名（非空）
     * @return 合并产物；meta 兼容字段取拼接值，逐文件明细见 {@link ParsedDocument#getFiles()}
     * @throws ImportParseException 任一文件解析失败（错误码沿用单文件解析层）
     */
    public ParsedDocument parseMulti(List<InputFile> files) {
        return parseMulti(files, ParseOptions.defaults());
    }

    /**
     * 同上 + 配额选项（产品路径：{@link ParseOptions#configured(int, int)} 承载 {@code llm.quota.*}）。
     * 每个文件按同一上限独立校验；{@code files.size()==1} 时产出与 {@link #parse(byte[], String, ParseOptions)}
     * 逐字节一致。
     */
    public ParsedDocument parseMulti(List<InputFile> files, ParseOptions options) {
        if (files == null || files.isEmpty()) {
            throw new ImportParseException("EMPTY_FILE", "文件内容为空，请重新上传");
        }
        ParseOptions opts = options == null ? ParseOptions.defaults() : options;
        if (files.size() == 1) {
            InputFile only = files.get(0);
            return parse(only.content(), only.fileName(), opts);
        }
        List<ParsedDocument.Unit> units = new ArrayList<>();
        List<ParsedDocument.FileInfo> fileInfos = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<String> hashes = new ArrayList<>();
        int pageCount = 0;
        for (int i = 0; i < files.size(); i++) {
            InputFile input = files.get(i);
            ParsedDocument parsed = parse(input.content(), input.fileName(), opts);
            String name = input.fileName();
            for (ParsedDocument.Unit u : parsed.getUnits()) {
                units.add(new ParsedDocument.Unit(u.getSource(), u.getRef(), u.getText(), u.getSheet(), i, name));
            }
            fileInfos.add(new ParsedDocument.FileInfo(name, parsed.getDocType(),
                    parsed.getPageCount(), parsed.getFileHash()));
            names.add(name);
            hashes.add(parsed.getFileHash());
            pageCount += parsed.getPageCount();
        }
        return new ParsedDocument(fileInfos.get(0).getDocType(), pageCount,
                String.join(",", names), String.join(",", hashes), units, fileInfos);
    }

    /** 多文件解析入参（byte[] + 原始文件名） */
    public record InputFile(byte[] content, String fileName) {
    }

    /**
     * 带配额选项的解析入口：产品路径传 {@link ParseOptions#configured(int, int)}（上限来自
     * {@code llm.quota.*}），评测工具传 {@link ParseOptions#unlimited()} 放开页数/文件大小上限。
     *
     * @param options 配额选项；null 视为 {@link ParseOptions#defaults()}
     */
    public ParsedDocument parse(byte[] content, String fileName, ParseOptions options) {
        ParseOptions opts = options == null ? ParseOptions.defaults() : options;
        if (content == null || content.length == 0) {
            throw new ImportParseException("EMPTY_FILE", "文件内容为空，请重新上传");
        }
        long fileLimit = opts.effectiveMaxFileBytes();
        if (opts.isEnforceCaps() && content.length > fileLimit) {
            throw new ImportParseException("FILE_TOO_LARGE",
                    "文件超过 " + (fileLimit / (1024 * 1024)) + "MB 上限（实际 " + content.length
                            + " 字节），请压缩后重新上传");
        }
        String hash = sha256Hex(content);
        String ext = extension(fileName);
        // .doc 老格式（OLE2）与 .xls 魔数相同，只能按扩展名甄别；必须在魔数兜底分发之前拒绝
        if ("doc".equals(ext)) {
            throw new ImportParseException("UNSUPPORTED_DOC", "暂不支持 .doc 老格式，请另存为 .docx 后上传");
        }
        switch (ext) {
            case "xls":
            case "xlsx":
                return parseExcel(content, fileName, hash);
            case "pdf":
                return parsePdf(content, fileName, hash, opts);
            case "docx":
                return parseDocx(content, fileName, hash);
            default:
                // 无扩展名/未知扩展名：按魔数兜底（ZIP 既可能是 xlsx 也可能是 docx，按更常见的 xlsx 处理）
                if (startsWith(content, PDF_MAGIC)) {
                    return parsePdf(content, fileName, hash, opts);
                }
                if (startsWith(content, OLE2_MAGIC) || startsWith(content, ZIP_MAGIC)) {
                    return parseExcel(content, fileName, hash);
                }
                throw new ImportParseException("UNSUPPORTED_FORMAT", "不支持的文件格式，仅支持 xlsx / xls / pdf / docx");
        }
    }

    // ---------- PDF（PDFBox 3.x）----------

    private ParsedDocument parsePdf(byte[] content, String fileName, String hash, ParseOptions options) {
        try (PDDocument pdf = Loader.loadPDF(content)) {
            int pages = pdf.getNumberOfPages();
            int pageLimit = options.effectivePageLimit();
            if (options.isEnforceCaps() && pages > pageLimit) {
                throw new ImportParseException("TOO_MANY_PAGES",
                        "PDF 超过 " + pageLimit + " 页上限（实际 " + pages + " 页）");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            List<ParsedDocument.Unit> units = new ArrayList<>();
            int shortPages = 0;
            for (int p = 1; p <= pages; p++) {
                stripper.setStartPage(p);
                stripper.setEndPage(p);
                String text = stripper.getText(pdf);
                if (text == null) {
                    text = "";
                }
                if (text.replaceAll("\\s+", "").length() < SCAN_PAGE_MIN_CHARS) {
                    shortPages++;
                }
                units.add(new ParsedDocument.Unit(SOURCE_PAGE, p, text));
            }
            boolean scan = pages > 0 && shortPages * SCAN_PAGE_RATIO_DEN > pages * SCAN_PAGE_RATIO_NUM;
            return new ParsedDocument(scan ? ParsedDocument.DocType.PDF_SCAN : ParsedDocument.DocType.PDF_TEXT,
                    pages, fileName, hash, units);
        } catch (ImportParseException e) {
            throw e;
        } catch (Exception e) {
            throw new ImportParseException("PARSE_FAILED", "PDF 解析失败：" + e.getMessage(), e);
        }
    }

    // ---------- Excel（POI，HSSF/XSSF 统一经 WorkbookFactory）----------

    private ParsedDocument parseExcel(byte[] content, String fileName, String hash) {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(content))) {
            FormulaEvaluator evaluator = wb.getCreationHelper().createFormulaEvaluator();
            List<ParsedDocument.Unit> units = new ArrayList<>();
            for (Sheet sheet : wb) {
                units.addAll(parseSheet(sheet, evaluator));
            }
            return new ParsedDocument(ParsedDocument.DocType.EXCEL, 0, fileName, hash, units);
        } catch (ImportParseException e) {
            throw e;
        } catch (Exception e) {
            throw new ImportParseException("PARSE_FAILED", "Excel 解析失败：" + e.getMessage(), e);
        }
    }

    private List<ParsedDocument.Unit> parseSheet(Sheet sheet, FormulaEvaluator evaluator) {
        int last = sheet.getLastRowNum(); // 空 sheet 为 -1
        List<String> lines = new ArrayList<>();
        List<Integer> lineRows = new ArrayList<>();
        List<Integer> lineCellCounts = new ArrayList<>();
        int firstBlank = -1;

        for (int r = 0; r <= last; r++) {
            Row row = sheet.getRow(r);
            List<String> cells = new ArrayList<>();
            if (row != null) {
                int cellCount = row.getLastCellNum(); // 1-based 数；空行返回 -1
                for (int c = 0; c < cellCount; c++) {
                    cells.add(cellText(row.getCell(c), evaluator));
                }
            }
            String line = joinTabRstrip(cells);
            if (line.isEmpty()) {
                if (firstBlank < 0) {
                    firstBlank = r;
                }
                continue;
            }
            int nonEmptyCells = 0;
            for (String cell : cells) {
                if (!cell.isEmpty()) {
                    nonEmptyCells++;
                }
            }
            lines.add(line);
            lineRows.add(r);
            lineCellCounts.add(nonEmptyCells);
        }

        List<ParsedDocument.Unit> units = new ArrayList<>();
        String sheetText = headerAreaText(lines, lineRows, lineCellCounts, firstBlank);
        String sheetName = sheet.getSheetName();
        if (!sheetText.isEmpty()) {
            units.add(new ParsedDocument.Unit(SOURCE_SHEET, sheetName, sheetText));
        }
        for (int i = 0; i < lines.size(); i++) {
            // row unit 携带归属 sheet 名，供 toAnchoringMap 产出 Schema §3 规则 4 的复合键 sheet:ref
            units.add(new ParsedDocument.Unit(SOURCE_ROW, lineRows.get(i) + 1, lines.get(i), sheetName));
        }
        return units;
    }

    /** 表头区判定，规则见类注释（(a) 空行截断 / (b) 表格型取首行 / (c) 散文型取全部行） */
    private String headerAreaText(List<String> lines, List<Integer> lineRows,
                                  List<Integer> lineCellCounts, int firstBlank) {
        if (lines.isEmpty()) {
            return "";
        }
        if (firstBlank < 0) {
            int nonEmpty = lines.size();
            int multiCell = 0;
            for (int count : lineCellCounts) {
                if (count >= 2) {
                    multiCell++;
                }
            }
            boolean tabular = nonEmpty > 1 && multiCell * 2 > nonEmpty;
            return tabular ? lines.get(0) : String.join("\n", lines);
        }
        List<String> header = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (lineRows.get(i) >= firstBlank) {
                break;
            }
            header.add(lines.get(i));
        }
        return String.join("\n", header);
    }

    private String cellText(Cell cell, FormulaEvaluator evaluator) {
        if (cell == null) {
            return "";
        }
        try {
            return cellFormatter.formatCellValue(cell, evaluator).strip();
        } catch (Exception e) {
            // 个别怪公式（未实现函数等）：退回缓存值/字面值，再不行按空处理
            try {
                return cellFormatter.formatCellValue(cell).strip();
            } catch (Exception e2) {
                return "";
            }
        }
    }

    // ---------- DOCX（XWPF）----------

    private ParsedDocument parseDocx(byte[] content, String fileName, String hash) {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(content))) {
            List<ParsedDocument.Unit> units = new ArrayList<>();
            List<String> tableLines = new ArrayList<>();
            int paragraphNo = 0;
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    paragraphNo++;
                    String text = paragraph.getText();
                    if (text != null && !text.strip().isEmpty()) {
                        units.add(new ParsedDocument.Unit(SOURCE_ROW, paragraphNo, text.strip()));
                    }
                } else if (element instanceof XWPFTable table) {
                    for (XWPFTableRow row : table.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            String text = cell.getText();
                            cells.add(text == null ? "" : text.strip());
                        }
                        String line = joinTabRstrip(cells);
                        if (!line.isEmpty()) {
                            tableLines.add(line);
                        }
                    }
                }
            }
            if (!tableLines.isEmpty()) {
                units.add(new ParsedDocument.Unit(SOURCE_SHEET, DOCX_TABLE_SHEET_REF,
                        String.join("\n", tableLines)));
            }
            return new ParsedDocument(ParsedDocument.DocType.DOCX, 0, fileName, hash, units);
        } catch (ImportParseException e) {
            throw e;
        } catch (Exception e) {
            // 扩展名 docx 但实际是 OLE2（.doc 改名）：给 UNSUPPORTED_DOC 的可操作提示
            if (startsWith(content, OLE2_MAGIC)) {
                throw new ImportParseException("UNSUPPORTED_DOC", "暂不支持 .doc 老格式，请另存为 .docx 后上传", e);
            }
            throw new ImportParseException("PARSE_FAILED", "DOCX 解析失败：" + e.getMessage(), e);
        }
    }

    // ---------- 下游适配（T4 MapAnchoringTextProvider）----------

    /**
     * 生成与 {@link MapAnchoringTextProvider} 构造器同构的 Map：外层 key = source（page/sheet/row），
     * 内层 key = String.valueOf(ref)（兼容 Integer 页码/行号与 String sheet 名两种消费方式）。
     * key 约定以 T4 实现为准，勿单方面更改。
     *
     * <p>row 键双写（Schema §3 规则 4 配套，T4 三参 lookup 消费）：</p>
     * <ul>
     *   <li><b>纯行号键</b>（宽松语义）：撞键（多 sheet 同行号）时换行合并而非覆盖，
     *       两参 lookup(source, ref) 或三参 sheet 为空时命中——保证任一 sheet 的 quote 都能锚定；</li>
     *   <li><b>复合键</b>（精准语义）：row unit 携带归属 sheet 名时额外产出
     *       {@code sheet + ":" + ref}，每 sheet 独立、互不覆盖；单 sheet 文档两键值相同。</li>
     * </ul>
     * page / sheet source 不变（各产纯 ref 键）。
     */
    public static Map<String, Map<String, String>> toAnchoringMap(ParsedDocument document) {
        Map<String, Map<String, String>> map = new LinkedHashMap<>();
        for (ParsedDocument.Unit unit : document.getUnits()) {
            if (unit.getSource() == null || unit.getRef() == null) {
                continue;
            }
            String refKey = String.valueOf(unit.getRef());
            Map<String, String> byRef = map.computeIfAbsent(unit.getSource(), k -> new LinkedHashMap<>());
            // 纯 ref 键：撞键合并（宽松语义，向后兼容两参 lookup）
            byRef.merge(refKey, unit.getText(), (a, b) -> a + "\n" + b);
            // row 复合键：sheet:ref（精准语义，每 sheet 独立；跨文件同名 sheet 合并而非覆盖）
            if (SOURCE_ROW.equals(unit.getSource()) && unit.getSheet() != null && !unit.getSheet().trim().isEmpty()) {
                byRef.merge(unit.getSheet() + ":" + refKey, unit.getText(), (a, b) -> a + "\n" + b);
            }
            // 多文件精准键：file:{fileIndex}:{ref} / file:{fileIndex}:{sheet}:{ref}
            // （Schema §3 规则 5；单文件 unit.fileIndex=null 时不产前缀键，既有键完全不变）
            if (unit.getFileIndex() != null) {
                String fileRefKey = "file:" + unit.getFileIndex() + ":" + refKey;
                byRef.merge(fileRefKey, unit.getText(), (a, b) -> a + "\n" + b);
                if (SOURCE_ROW.equals(unit.getSource()) && unit.getSheet() != null
                        && !unit.getSheet().trim().isEmpty()) {
                    byRef.put("file:" + unit.getFileIndex() + ":" + unit.getSheet() + ":" + refKey, unit.getText());
                }
            }
        }
        return map;
    }

    /** 便捷封装：直接产出可注入抽取/校验层的 {@link AnchoringTextProvider}。 */
    public static MapAnchoringTextProvider toAnchoringProvider(ParsedDocument document) {
        return new MapAnchoringTextProvider(toAnchoringMap(document));
    }

    // ---------- 工具 ----------

    private static String joinTabRstrip(List<String> cells) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                sb.append('\t');
            }
            sb.append(cells.get(i));
        }
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) == '\t') {
            end--;
        }
        return sb.substring(0, end);
    }

    private static String sha256Hex(byte[] content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256 实现", e);
        }
    }

    private static String extension(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static boolean startsWith(byte[] content, byte[] magic) {
        if (content.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (content[i] != magic[i]) {
                return false;
            }
        }
        return true;
    }
}
