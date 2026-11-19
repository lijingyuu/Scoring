package com.scoring.backend.service.tournamentimport.parse;

import com.scoring.backend.service.tournamentimport.MapAnchoringTextProvider;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * DocumentParseService 单元测试（TDD，先于实现编写）。
 *
 * <p>夹具全部在测试内生成（POI 造 xlsx/xls、PDFBox 造 PDF、XWPF 造 docx），只用规范假名
 * （张三/李四/甲队/东道主组等），严禁真实样本姓名。真实样本仅用于 assumption 守卫的
 * 中文抽取回归（samples/ 不入库，CI 缺失即跳过）。</p>
 */
class DocumentParseServiceTest {

    private final DocumentParseService service = new DocumentParseService();

    // ---------- Excel（xlsx）----------

    @Test
    void xlsxSheetsHeaderAreaRowsMergedCellsAndMeta() throws IOException {
        byte[] bytes = xlsxFixture();
        ParsedDocument doc = service.parse(bytes, "春季秩序册.xlsx");

        assertEquals(ParsedDocument.DocType.EXCEL, doc.getDocType());
        assertEquals(0, doc.getPageCount(), "Excel 无页码，pageCount=0");
        assertEquals("春季秩序册.xlsx", doc.getFileName(), "中文文件名原样保留（坑④回归）");
        assertEquals(sha256Hex(bytes), doc.getFileHash(), "fileHash = SHA-256 hex");
        assertEquals(64, doc.getFileHash().length());

        // sheet unit：纯散文 sheet（无空行、多数行单单元格）→ 全部行拼接
        ParsedDocument.Unit prose = unit(doc, "sheet", "规程");
        assertNotNull(prose);
        assertEquals("春季羽毛球赛规程\n单打三局两胜，21分每球得分\n双打一局定胜负", prose.getText());

        // sheet unit：标题行 + 空行 + 表格 → 表头区=首个空行之前的行
        ParsedDocument.Unit roster = unit(doc, "sheet", "名册");
        assertNotNull(roster);
        assertEquals("男子单打报名表", roster.getText());

        // row unit：行号 1 起始、含表头行；空行不产出 unit。row ref 是 sheet 内作用域，
        // 检查时先取 名册 sheet unit 之后的 units 片段，避免跨 sheet 撞号
        List<ParsedDocument.Unit> rosterScope = scopeAfter(doc, roster);
        assertEquals("男子单打报名表", unitIn(rosterScope, "row", 1).getText());
        assertNull(unitIn(rosterScope, "row", 2), "空行不产出 row unit");
        assertEquals("序号\t姓名\t性别", unitIn(rosterScope, "row", 3).getText());
        // 合并单元格原样输出：值在左上角 A4，A5 为空串占位（不做向下填充推断）
        assertEquals("东道主组\t张三\t男", unitIn(rosterScope, "row", 4).getText());
        assertEquals("\t李四\t女", unitIn(rosterScope, "row", 5).getText());
    }

    @Test
    void xlsLegacyBinaryFormat() throws IOException {
        byte[] bytes;
        try (org.apache.poi.hssf.usermodel.HSSFWorkbook wb = new org.apache.poi.hssf.usermodel.HSSFWorkbook();
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("名单");
            Row r = s.createRow(0);
            r.createCell(0).setCellValue(1); // 数值单元格 → DataFormatter 输出 "1"
            r.createCell(1).setCellValue("张三");
            wb.write(bos);
            bytes = bos.toByteArray();
        }
        ParsedDocument doc = service.parse(bytes, "校运会名单.xls");
        assertEquals(ParsedDocument.DocType.EXCEL, doc.getDocType());
        assertEquals("1\t张三", unit(doc, "row", 1).getText(), "数值单元格按显示值输出");
        assertNotNull(unit(doc, "sheet", "名单"), "单行小 sheet 作为散文块进 sheet unit");
    }

    // ---------- PDF ----------

    @Test
    void pdfTextLayerAllPagesHaveText() throws IOException {
        byte[] bytes = pdf(4, i -> LONG_LINE);
        ParsedDocument doc = service.parse(bytes, "regulation.pdf");

        assertEquals(ParsedDocument.DocType.PDF_TEXT, doc.getDocType());
        assertEquals(4, doc.getPageCount());
        for (int p = 1; p <= 4; p++) {
            ParsedDocument.Unit u = unit(doc, "page", p);
            assertNotNull(u, "每页一个 page unit，ref 从 1 起始");
            assertTrue(u.getText().contains("knockout"), "page unit 文本应含该页 ASCII 内容");
        }
        assertNull(unit(doc, "page", 5));
    }

    @Test
    void pdfShortTextPagesOver30PercentDetectedAsScan() throws IOException {
        // 4 页中 2 页无文本（50% > 30%）⇒ PDF_SCAN
        byte[] bytes = pdf(4, i -> i < 2 ? "" : LONG_LINE);
        ParsedDocument doc = service.parse(bytes, "scan.pdf");
        assertEquals(ParsedDocument.DocType.PDF_SCAN, doc.getDocType());
        assertEquals(4, doc.getPageCount());
        assertNotNull(unit(doc, "page", 1), "扫描页同样产出 page unit（空/短文本），供 P2 视觉通道复用");
    }

    @Test
    void pdfScanThresholdIsStrictlyGreaterThan30Percent() throws IOException {
        // 4 页中 1 页短文本（25% ≤ 30%，严格大于不成立）⇒ 仍为 PDF_TEXT
        byte[] bytes = pdf(4, i -> i == 0 ? "Page 1" : LONG_LINE);
        ParsedDocument doc = service.parse(bytes, "mostly-text.pdf");
        assertEquals(ParsedDocument.DocType.PDF_TEXT, doc.getDocType());
    }

    @Test
    void pdfOver60PagesRejected() throws IOException {
        ImportParseException ex = assertThrows(ImportParseException.class,
                () -> service.parse(pdf(61, i -> ""), "too-long.pdf"));
        assertEquals("TOO_MANY_PAGES", ex.getErrorCode());
    }

    @Test
    void pdf61PagesPassWithCapsBypassed() throws IOException {
        // 评测旁路：enforceCaps=false 时 61 页照常解析，产品上限不生效
        ParsedDocument doc = service.parse(pdf(61, i -> LONG_LINE), "eval-long.pdf",
                ParseOptions.unlimited());
        assertEquals(ParsedDocument.DocType.PDF_TEXT, doc.getDocType());
        assertEquals(61, doc.getPageCount());
        assertEquals(61, doc.getUnits().size(), "61 页应产出 61 个 page unit");
    }

    @Test
    void pdf61PagesStillRejectedWhenCapsEnforced() throws IOException {
        // 同一份 61 页文件，显式 enforceCaps=true（含 maxPages 覆写场景）仍拒绝
        ImportParseException ex = assertThrows(ImportParseException.class,
                () -> service.parse(pdf(61, i -> LONG_LINE), "eval-long.pdf",
                        new ParseOptions(true, 0)));
        assertEquals("TOO_MANY_PAGES", ex.getErrorCode());
        assertTrue(ex.getMessage().contains("60"), "默认上限提示仍为 60 页：" + ex.getMessage());
    }

    /**
     * job25/26 修复：页数上限可由配置传入（产品路径 {@code llm.quota.max-pages} → ParseOptions）。
     * 旧实现产品路径固定 {@link ParseOptions#defaults()}，设 LLM_QUOTA_MAXPAGES=300 仍被 238 页判
     * TOO_MANY_PAGES。
     */
    @Test
    void pdfPageLimitComesFromParseOptions() throws IOException {
        ParsedDocument doc = service.parse(pdf(61, i -> LONG_LINE), "long.pdf",
                ParseOptions.configured(100, 20));
        assertEquals(61, doc.getPageCount(), "上限 100 时 61 页应放行");
        assertEquals(61, doc.getUnits().size());

        ImportParseException ex = assertThrows(ImportParseException.class,
                () -> service.parse(pdf(101, i -> LONG_LINE), "longer.pdf", ParseOptions.configured(100, 20)));
        assertEquals("TOO_MANY_PAGES", ex.getErrorCode(), "超出覆写上限仍拦得住");
        assertTrue(ex.getMessage().contains("100"), "提示取生效上限：" + ex.getMessage());
    }

    /** 产品默认口径红线：60 页 / 20MB 不变；非法值（<=0）回落默认；旁路 unlimited 不变 */
    @Test
    void productDefaultCapsRemainSixtyPagesAndTwentyMegabytes() {
        assertEquals(20 * 1024 * 1024, DocumentParseService.MAX_FILE_BYTES);
        assertEquals(60, DocumentParseService.MAX_PDF_PAGES);

        assertTrue(ParseOptions.defaults().isEnforceCaps());
        assertEquals(60, ParseOptions.defaults().effectivePageLimit());
        assertEquals(20L * 1024 * 1024, ParseOptions.defaults().effectiveMaxFileBytes());

        // 配置缺省/非法值逐项回落默认口径（与接线前逐字一致）
        assertEquals(60, ParseOptions.configured(0, 0).effectivePageLimit());
        assertEquals(20L * 1024 * 1024, ParseOptions.configured(-1, -1).effectiveMaxFileBytes());
        assertTrue(ParseOptions.configured(300, 50).isEnforceCaps(), "configured 始终启用配额");
        assertEquals(300, ParseOptions.configured(300, 50).effectivePageLimit());
        assertEquals(50L * 1024 * 1024, ParseOptions.configured(300, 50).effectiveMaxFileBytes());

        // 旁路语义不变：unlimited 既不拦页数也不拦大小
        assertFalse(ParseOptions.unlimited().isEnforceCaps());
        assertEquals(0, ParseOptions.unlimited().getMaxPages());
        assertEquals(0, ParseOptions.unlimited().getMaxFileMb());
    }

    // ---------- DOCX ----------

    @Test
    void docxParagraphsAsRowUnitsAndTablesAsSheetUnit() throws IOException {
        byte[] bytes;
        try (XWPFDocument d = new XWPFDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            XWPFParagraph p1 = d.createParagraph();
            p1.createRun().setText("春季羽毛球赛竞赛规程");
            d.createParagraph(); // 空段落：不产出 unit，但计段落序号
            XWPFParagraph p3 = d.createParagraph();
            p3.createRun().setText("男子单打三局两胜");
            var table = d.createTable(2, 2);
            table.getRow(0).getCell(0).setText("组别");
            table.getRow(0).getCell(1).setText("报名人数");
            table.getRow(1).getCell(0).setText("男子单打");
            table.getRow(1).getCell(1).setText("张三");
            d.write(bos);
            bytes = bos.toByteArray();
        }
        ParsedDocument doc = service.parse(bytes, "规程.docx");

        assertEquals(ParsedDocument.DocType.DOCX, doc.getDocType(), "DOCX 为新增 docType 枚举值");
        assertEquals(0, doc.getPageCount());
        assertEquals("规程.docx", doc.getFileName());

        assertEquals("春季羽毛球赛竞赛规程", unit(doc, "row", 1).getText(), "行号=段落序号（含空段落计数）");
        assertNull(unit(doc, "row", 2), "空段落不产出 unit");
        assertEquals("男子单打三局两胜", unit(doc, "row", 3).getText());

        ParsedDocument.Unit tableUnit = unit(doc, "sheet", "表格");
        assertNotNull(tableUnit, "表格区聚合为单个 sheet unit，ref=伪 sheet 名");
        assertEquals("组别\t报名人数\n男子单打\t张三", tableUnit.getText());
    }

    // ---------- 拒绝路径与上限 ----------

    @Test
    void legacyDocRejectedEvenWithRealOle2Bytes() throws IOException {
        // OLE2 魔数与 .xls 相同：按扩展名甄别，.doc 一律拒绝
        byte[] ole2Bytes;
        try (org.apache.poi.hssf.usermodel.HSSFWorkbook wb = new org.apache.poi.hssf.usermodel.HSSFWorkbook();
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            wb.write(bos);
            ole2Bytes = bos.toByteArray();
        }
        ImportParseException ex = assertThrows(ImportParseException.class,
                () -> service.parse(ole2Bytes, "老秩序册.doc"));
        assertEquals("UNSUPPORTED_DOC", ex.getErrorCode());
        assertTrue(ex.getMessage().contains("另存为 .docx"), "错误消息应给出可操作指引");
    }

    @Test
    void oversizeFileRejectedBeforeFormatDispatch() {
        byte[] oversized = new byte[20 * 1024 * 1024 + 1];
        ImportParseException ex = assertThrows(ImportParseException.class,
                () -> service.parse(oversized, "huge.pdf"));
        assertEquals("FILE_TOO_LARGE", ex.getErrorCode());
        assertTrue(ex.getMessage().contains("20MB"), "默认提示仍为 20MB：" + ex.getMessage());
    }

    /** 文件大小上限同样可配（llm.quota.max-file-mb）：放宽后不再撞 FILE_TOO_LARGE */
    @Test
    void fileSizeLimitComesFromParseOptions() {
        byte[] oversized = new byte[20 * 1024 * 1024 + 1];
        ImportParseException ex = assertThrows(ImportParseException.class,
                () -> service.parse(oversized, "huge.txt", ParseOptions.configured(60, 21)));
        assertEquals("UNSUPPORTED_FORMAT", ex.getErrorCode(),
                "上限放宽至 21MB 后同一文件不再被 FILE_TOO_LARGE 拦下：" + ex.getMessage());

        // 收紧至 1MB 时小于 20MB 的文件也会被拦（证明上限真的来自选项而非常量）
        ImportParseException tighter = assertThrows(ImportParseException.class,
                () -> service.parse(new byte[2 * 1024 * 1024], "mid.txt", ParseOptions.configured(60, 1)));
        assertEquals("FILE_TOO_LARGE", tighter.getErrorCode());
        assertTrue(tighter.getMessage().contains("1MB"), tighter.getMessage());
    }

    @Test
    void unknownFormatRejected() {
        ImportParseException ex = assertThrows(ImportParseException.class,
                () -> service.parse("这不是一个文档".getBytes(), "成绩单.txt"));
        assertEquals("UNSUPPORTED_FORMAT", ex.getErrorCode());
    }

    @Test
    void emptyFileRejected() {
        ImportParseException ex = assertThrows(ImportParseException.class,
                () -> service.parse(new byte[0], "空文件.xlsx"));
        assertEquals("EMPTY_FILE", ex.getErrorCode());
    }

    // ---------- toAnchoringMap：与 MapAnchoringTextProvider（T4）的 key 约定对齐 ----------

    @Test
    void toAnchoringMapMatchesProviderKeyConvention() {
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.PDF_TEXT, 2, "规程.pdf", "ab12",
                List.of(new ParsedDocument.Unit("page", 1, "第一页文本 张三"),
                        new ParsedDocument.Unit("page", 2, "第二页文本 李四"),
                        new ParsedDocument.Unit("row", 3, "3  张三  主攻")));

        Map<String, Map<String, String>> map = DocumentParseService.toAnchoringMap(doc);
        assertEquals(Set.of("page", "row"), map.keySet(), "外层 key = source");
        assertEquals("第一页文本 张三", map.get("page").get("1"), "内层 key = String.valueOf(ref)，兼容 Integer/String 双键");
        assertEquals("3  张三  主攻", map.get("row").get("3"));

        MapAnchoringTextProvider provider = DocumentParseService.toAnchoringProvider(doc);
        assertEquals("第二页文本 李四", provider.lookup("page", 2), "Integer ref 命中");
        assertEquals("第二页文本 李四", provider.lookup("page", "2"), "String ref 同样命中（T4 消费方式）");
        assertNull(provider.lookup("sheet", "规程"));
        for (ParsedDocument.Unit u : doc.getUnits()) {
            assertEquals(u.getText(), provider.lookup(u.getSource(), u.getRef()), "每个 unit 均可经 provider 取回");
        }
    }

    @Test
    void excelAndDocxAnchorMapsNeverUsePageSource() throws IOException {
        ParsedDocument excelDoc = service.parse(xlsxFixture(), "春季秩序册.xlsx");
        Map<String, Map<String, String>> excelMap = DocumentParseService.toAnchoringMap(excelDoc);
        assertTrue(excelMap.containsKey("row") && excelMap.containsKey("sheet"));
        assertNotNull(excelMap.get("sheet").get("规程"));
        assertNull(excelMap.get("page"), "Schema §3：Excel 禁止使用 page 来源");

        // 多 sheet 行号撞键时合并（换行拼接）而非覆盖：任一 sheet 的 quote 都能命中
        String row1 = excelMap.get("row").get("1");
        assertTrue(row1.contains("春季羽毛球赛规程") && row1.contains("男子单打报名表"),
                "撞键应合并：" + row1);
    }

    @Test
    void dualSheetRowCollisionProducesBothPureAndCompositeKeys() throws IOException {
        // 双 sheet 同行号（都有 row 2、内容不同）：纯键合并（宽松语义）+ 复合键各命中各的（精准语义）
        ParsedDocument doc = new ParsedDocument(ParsedDocument.DocType.EXCEL, 0, "双表.xlsx", "cc",
                List.of(new ParsedDocument.Unit("sheet", "规程", "规程散文"),
                        new ParsedDocument.Unit("row", 2, "规程第二行内容", "规程"),
                        new ParsedDocument.Unit("sheet", "名册", "名册标题"),
                        new ParsedDocument.Unit("row", 2, "名册第二行内容", "名册")));
        Map<String, Map<String, String>> map = DocumentParseService.toAnchoringMap(doc);
        Map<String, String> rows = map.get("row");
        assertEquals("规程第二行内容\n名册第二行内容", rows.get("2"), "纯行号键：撞键合并");
        assertEquals("规程第二行内容", rows.get("规程:2"), "复合键：规程独立");
        assertEquals("名册第二行内容", rows.get("名册:2"), "复合键：名册独立");

        // 真实 xlsx 夹具同样双写：合并单元格行经复合键精准取出
        Map<String, Map<String, String>> excelMap = DocumentParseService.toAnchoringMap(
                service.parse(xlsxFixture(), "春季秩序册.xlsx"));
        assertEquals("东道主组\t张三\t男", excelMap.get("row").get("名册:4"));
        assertEquals("\t李四\t女", excelMap.get("row").get("名册:5"));
    }

    @Test
    void providerThreeArgLookupPreciseAndLenient() throws IOException {
        MapAnchoringTextProvider provider = DocumentParseService.toAnchoringProvider(
                service.parse(xlsxFixture(), "春季秩序册.xlsx"));
        // 三参带 sheet：精准语义，各表各命中（T4 复合键 sheet:ref）
        assertEquals("春季羽毛球赛规程", provider.lookup("row", 1, "规程"));
        assertEquals("男子单打报名表", provider.lookup("row", 1, "名册"));
        assertEquals("序号\t姓名\t性别", provider.lookup("row", 3, "名册"));
        // 不带 sheet / sheet 为空：宽松语义，退化为纯键合并文本
        String merged = "春季羽毛球赛规程\n男子单打报名表";
        assertEquals(merged, provider.lookup("row", 1));
        assertEquals(merged, provider.lookup("row", 1, null));
        assertEquals(merged, provider.lookup("row", 1, "   "));
        // page/sheet source：三参 sheet 字段被忽略（规则 4 仅作用于 row）
        assertEquals("春季羽毛球赛规程\n单打三局两胜，21分每球得分\n双打一局定胜负", provider.lookup("sheet", "规程", "任意"));
        assertNull(provider.lookup("page", 1, "任意"), "Excel 文档无 page 键");
    }

    // ---------- 多文件解析合并 / 锚定键（Schema §3 规则 5）----------

    @Test
    void parseMultiMergesUnitsWithFileIndexAndKeepsFirstDocType() throws IOException {
        byte[] regulation = pdf(2, i -> "Regulation page " + (i + 1) + " text knockout bracket");
        byte[] roster = xlsxFixture();

        ParsedDocument doc = service.parseMulti(List.of(
                new DocumentParseService.InputFile(regulation, "规程.pdf"),
                new DocumentParseService.InputFile(roster, "名单.xlsx")));

        assertEquals(ParsedDocument.DocType.PDF_TEXT, doc.getDocType(), "docType 取主文件（第一个）");
        assertEquals(2, doc.getPageCount(), "pageCount = 各文件之和（PDF 2 + Excel 0）");
        assertEquals("规程.pdf,名单.xlsx", doc.getFileName(), "兼容字段：文件名拼接");
        assertEquals(2, doc.getFiles().size());
        assertEquals("规程.pdf", doc.getFiles().get(0).getFileName());
        assertEquals(ParsedDocument.DocType.PDF_TEXT, doc.getFiles().get(0).getDocType());
        assertEquals("名单.xlsx", doc.getFiles().get(1).getFileName());
        assertEquals(ParsedDocument.DocType.EXCEL, doc.getFiles().get(1).getDocType());

        List<ParsedDocument.Unit> units = doc.getUnits();
        assertTrue(units.stream().anyMatch(u -> Integer.valueOf(0).equals(u.getFileIndex())
                && "规程.pdf".equals(u.getFileName()) && "page".equals(u.getSource())));
        assertTrue(units.stream().anyMatch(u -> Integer.valueOf(1).equals(u.getFileIndex())
                && "名单.xlsx".equals(u.getFileName()) && "row".equals(u.getSource())));
        assertFalse(unitsOfFile(units, 0).isEmpty());
        assertFalse(unitsOfFile(units, 1).isEmpty());
    }

    @Test
    void parseMultiSingleFileKeepsLegacyShape() throws IOException {
        byte[] bytes = xlsxFixture();
        ParsedDocument doc = service.parseMulti(List.of(
                new DocumentParseService.InputFile(bytes, "春季秩序册.xlsx")));

        assertTrue(doc.getFiles().isEmpty(), "单文件不产 files 明细");
        assertTrue(doc.getUnits().stream().allMatch(u -> u.getFileIndex() == null),
                "单文件 Unit.fileIndex 为 null（与既有行为完全一致）");
        assertEquals(service.parse(bytes, "春季秩序册.xlsx").getUnits().size(), doc.getUnits().size());
    }

    /** 多文件入口同样吃配置上限（产品路径多文件走 parseMulti(files, options)） */
    @Test
    void parseMultiHonoursConfiguredPageLimit() throws IOException {
        byte[] p61 = pdf(61, i -> LONG_LINE);
        ImportParseException ex = assertThrows(ImportParseException.class,
                () -> service.parseMulti(List.of(new DocumentParseService.InputFile(p61, "长册.pdf")),
                        ParseOptions.configured(60, 20)));
        assertEquals("TOO_MANY_PAGES", ex.getErrorCode(), "产品默认 60 页仍拦得住");

        ParsedDocument doc = service.parseMulti(List.of(new DocumentParseService.InputFile(p61, "长册.pdf")),
                ParseOptions.configured(300, 20));
        assertEquals(61, doc.getPageCount(), "llm.quota.max-pages=300 时 61 页放行");
        assertTrue(doc.getFiles().isEmpty(), "单文件依旧不产 files 明细");
    }

    @Test
    void multiFileAnchorKeysArePreciseAndBackwardCompatible() throws IOException {
        byte[] first = pdf(1, i -> "alpha regulation text");
        byte[] second = pdf(1, i -> "beta roster text");
        ParsedDocument doc = service.parseMulti(List.of(
                new DocumentParseService.InputFile(first, "规程.pdf"),
                new DocumentParseService.InputFile(second, "名单.pdf")));
        MapAnchoringTextProvider provider = DocumentParseService.toAnchoringProvider(doc);

        String loose = provider.lookup("page", 1);
        assertTrue(loose.contains("alpha") && loose.contains("beta"), "无 file 时宽松查找合并各文件文本");
        assertTrue(provider.lookup("page", 1, null, 0).contains("alpha"), "file=0 精准命中首个文件");
        assertFalse(provider.lookup("page", 1, null, 0).contains("beta"));
        assertTrue(provider.lookup("page", 1, null, 1).contains("beta"), "file=1 精准命中第二个文件");
        assertFalse(provider.lookup("page", 1, null, 1).contains("alpha"));
        assertEquals(loose, provider.lookup("page", 1, null, null), "file 为空退化为宽松查找");
    }

    private static List<ParsedDocument.Unit> unitsOfFile(List<ParsedDocument.Unit> units, int fileIndex) {
        return units.stream().filter(u -> Integer.valueOf(fileIndex).equals(u.getFileIndex())).toList();
    }

    // ---------- 真实样本回归（本地 samples/ 存在才参评，CI 自动跳过）----------

    @Test
    void realSampleTextPdfExtractsChinese() throws IOException {
        Path samples = locateSamplesDir();
        assumeTrue(samples != null && Files.isDirectory(samples), "samples/ 目录不存在，真实样本回归跳过");

        ParsedDocument hit = null;
        List<Path> dirs = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(samples, Files::isDirectory)) {
            ds.forEach(dirs::add);
        }
        dirs.sort((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString()));
        for (Path dir : dirs) {
            Path pdf = dir.resolve("original.pdf");
            if (!Files.isRegularFile(pdf)) continue;
            try {
                ParsedDocument doc = service.parse(Files.readAllBytes(pdf), pdf.getFileName().toString());
                if (doc.getDocType() == ParsedDocument.DocType.PDF_TEXT) {
                    hit = doc;
                    break;
                }
            } catch (Exception e) {
                // 个别超限/加密/损坏样本：跳过继续扫描
            }
        }
        assumeTrue(hit != null, "samples/ 下暂无可解析的 PDF_TEXT 样本，跳过");
        assertTrue(hit.getUnits().stream().anyMatch(u -> "page".equals(u.getSource()) && containsCjk(u.getText())),
                "PDF_TEXT 样本应能抽出中文文本（PDFBox 中文文本层回归）");
    }

    @Test
    void realSampleExcelFilesParseAsExcel() throws IOException {
        Path samples = locateSamplesDir();
        assumeTrue(samples != null && Files.isDirectory(samples), "samples/ 目录不存在，真实样本回归跳过");

        List<Path> candidates = List.of(
                samples.resolve("2020辽宁省羽毛球锦标赛_参赛运动员公示_官网").resolve("attach2.xls"),
                samples.resolve("2025东南大学无锡校区新生杯羽毛球_参赛名单_官网").resolve("original.xlsx"),
                samples.resolve("2026广州番禺区羽毛球代表队选拔赛_官网").resolve("运动员注册名单.xls"));
        List<Path> existing = candidates.stream().filter(Files::isRegularFile).toList();
        assumeTrue(!existing.isEmpty(), "samples/ 下暂无 Excel 样本，跳过");

        for (Path file : existing) {
            ParsedDocument doc = service.parse(Files.readAllBytes(file), file.getFileName().toString());
            assertEquals(ParsedDocument.DocType.EXCEL, doc.getDocType(), file::toString);
            assertTrue(doc.getUnits().stream().anyMatch(u -> "row".equals(u.getSource())), file::toString);
            assertTrue(doc.getUnits().stream().anyMatch(u -> containsCjk(u.getText())),
                    file + " 应能抽出中文（真实 xls/xlsx 中文回归）");
        }
    }

    // ---------- 夹具与工具 ----------

    /** 一段足够长（>30 字符）的 ASCII 文本：标准 14 字体不含中文，生成夹具只能用 ASCII */
    private static final String LONG_LINE =
            "Group stage best of three games to twenty one points capped at thirty, knockout single elimination draw seeded by ranking.";

    /**
     * xlsx 夹具（假名）：规程=纯散文 sheet（无空行、单单元格）；名册=标题行+空行+表头+数据行，
     * A4:A5 合并单元格（值只在左上角，验证"原样输出、不做向下填充"）。
     */
    private static byte[] xlsxFixture() throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            Sheet prose = wb.createSheet("规程");
            prose.createRow(0).createCell(0).setCellValue("春季羽毛球赛规程");
            prose.createRow(1).createCell(0).setCellValue("单打三局两胜，21分每球得分");
            prose.createRow(2).createCell(0).setCellValue("双打一局定胜负");

            Sheet roster = wb.createSheet("名册");
            roster.createRow(0).createCell(0).setCellValue("男子单打报名表");
            Row header = roster.createRow(2);
            header.createCell(0).setCellValue("序号");
            header.createCell(1).setCellValue("姓名");
            header.createCell(2).setCellValue("性别");
            Row r3 = roster.createRow(3);
            r3.createCell(0).setCellValue("东道主组");
            r3.createCell(1).setCellValue("张三");
            r3.createCell(2).setCellValue("男");
            Row r4 = roster.createRow(4);
            r4.createCell(1).setCellValue("李四");
            r4.createCell(2).setCellValue("女");
            roster.addMergedRegion(new CellRangeAddress(3, 4, 0, 0)); // A4:A5

            wb.write(bos);
            return bos.toByteArray();
        }
    }

    /** PDFBox 生成夹具：textFor 返回某页文本（\n 分行），空串=该页无文本（模拟扫描页） */
    private static byte[] pdf(int pages, IntFunction<String> textFor) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                String text = textFor.apply(i);
                if (text.isEmpty()) continue;
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                    cs.newLineAtOffset(50, 750);
                    cs.setLeading(14);
                    for (String line : text.split("\n", -1)) {
                        cs.showText(line);
                        cs.newLine();
                    }
                    cs.endText();
                }
            }
            doc.save(bos);
            return bos.toByteArray();
        }
    }

    private static ParsedDocument.Unit unit(ParsedDocument doc, String source, Object ref) {
        return unitIn(doc.getUnits(), source, ref);
    }

    /** 取 first unit（含）之后的 units 片段：用于把 row ref 检查限定在所属 sheet 作用域内 */
    private static List<ParsedDocument.Unit> scopeAfter(ParsedDocument doc, ParsedDocument.Unit first) {
        List<ParsedDocument.Unit> all = doc.getUnits();
        return all.subList(all.indexOf(first), all.size());
    }

    private static ParsedDocument.Unit unitIn(List<ParsedDocument.Unit> units, String source, Object ref) {
        String refKey = String.valueOf(ref);
        return units.stream()
                .filter(u -> source.equals(u.getSource()) && refKey.equals(String.valueOf(u.getRef())))
                .findFirst().orElse(null);
    }

    private static boolean containsCjk(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) return true;
        }
        return false;
    }

    private static String sha256Hex(byte[] content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 与 EvalRunnerTest 同口径：向上查找仓库根的 samples/（不入库，仅本地） */
    private static Path locateSamplesDir() {
        Path cur = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 6 && cur != null; i++, cur = cur.getParent()) {
            Path s = cur.resolve("samples");
            if (Files.isDirectory(s)) return s;
        }
        return null;
    }
}
