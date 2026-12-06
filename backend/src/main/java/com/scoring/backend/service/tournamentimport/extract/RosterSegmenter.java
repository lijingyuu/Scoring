package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.parse.DocumentParseService;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 名单分段阶段（A1 自 {@link ExtractionOrchestrator} 原样抽离的纯静态辅助）：名册片段位置标注、
 * Excel/DOCX 行路由判定、逐行 ref 回落与空白行切分。全部方法无状态、模型无关。
 * A4a 补全：名册分片路由与切片（rosterSegments / chunkLines）与名册响应解析器 rosterParser
 * 原样抽入；SectionState / RosterGroup 成为本类私有嵌套类；record RosterSeg 仍在编排器，
 * 按 {@code ExtractionOrchestrator.RosterSeg} 引用；ROSTER_SEGMENT_MAX_LINES /
 * ROSTER_CONTEXT_HEADER_LINES / SECTION_HEADER_PREFIX / SECTION_UNIT_PREFIX 常量与 log
 * 仍在编排器，按包级可见引用。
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

    /**
     * 名册响应解析器。{@code anonymousUnique} = 本次任务的「匿名唯一实体」模式（job18），
     * 只影响 {@code teams[].name} / {@code divisions[].name} 能否为 null（见 {@link SegmentJson}）；
     * 命名路径仍走旧校验、错误文案逐字不变。
     */
    static ExtractionOrchestrator.JsonParser<Object> rosterParser(boolean formA, boolean anonymousUnique) {
        return formA
                ? raw -> SegmentJson.parse(raw, SegmentJson.RosterFormA.class,
                r -> SegmentJson.validateRosterFormA(r, anonymousUnique))
                : raw -> SegmentJson.parse(raw, SegmentJson.RosterFormB.class,
                r -> SegmentJson.validateRosterFormB(r, anonymousUnique));
    }

    /**
     * 名册分片（确定性，模型无关）：<b>按解析单元自身来源路由</b>，不依赖顶层 docType（job6 A1 修复）。
     *
     * <p>路由规则（unit.source → 分片策略）：</p>
     * <ul>
     *   <li>{@code page}（PDF）→ 逐页文本按行 ≤10 行/段；<b>例外（job8 A 性能修复）</b>：文档内
     *       存在会入组的 Excel 名册行时，PDF 页分片整批跳过——规程/秩序册 PDF 页正文不含球员，
     *       旧行为为每一页白跑一次名册抽取，约占多文件 job 一半的名册调用；</li>
     *   <li>{@code row} 且属 Excel（带非空 sheet，或所属文件 docType=EXCEL）→ 按
     *       (fileIndex, sheet) 分组后 ≤10 行/段（组键/标签与既有 EXCEL 分支逐字一致）；</li>
     *   <li>{@code row} 且无 sheet（DOCX 段落）→ 按 fileIndex 聚合 ≤10 行/段；</li>
     *   <li>{@code sheet} 且所属文件 docType=DOCX（表格聚合区，伪 sheet）→ 逐单元按行 ≤10 行/段；
     *       Excel 的 sheet 头区不入名册分片（与既有 EXCEL 分支一致，也避免多耗 LLM 配额）。</li>
     * </ul>
     *
     * <p>顶层 docType 在多文件合并时只取第一个文件的类型（DocumentParseService.parseMulti），
     * 故 PDF+Excel 混传时旧实现只会走 PDF 分支、Excel 名册行整批丢失（job6「成员全空」主因）；
     * 改为按单元自身来源路由后两类单元都会被处理。</p>
     *
     * <p>回归红线：分组按「组内首个单元的出现顺序」定序，而解析层单元本身按文件顺序产出，
     * 故<b>单文件 EXCEL / 单文件 PDF / 单文件 DOCX 的分片序列与旧实现完全一致</b>
     * （组键、标签、ref、sheet、≤10 行/段语义均不变）——PDF 跳过只在「同一文档另有 Excel
     * 名册行」时生效，单文件 PDF 永远不命中该条件。</p>
     *
     * <p>已知边界（A 有意取舍）：若 PDF 本身也含名册页且同批又传了 Excel 名册，PDF 名册页
     * 不再入名册分片，那部分成员缺失由既有的「实体零成员」failures 兑底报人工核对；
     * 当前真实样本（安邦秩序册 PDF + 名单 XLSX）PDF 无球员，不命中此边界。</p>
     *
     * <p>解析层没有"队伍→行区间"的可靠映射，故以解析单元为分片原子、由 prompt 内给出已知
     * 队伍/组别名要求归属——等效实现"单请求 ≤10 行"的精度目标（实施方案 §6 拆分初衷）。</p>
     */
    static List<ExtractionOrchestrator.RosterSeg> rosterSegments(ParsedDocument doc) {
        return rosterSegments(doc, Set.of(), Set.of());
    }

    /** 兼容重载：无单位前缀集（Ring3d 单位注入关闭，仅组别传播，行为同 v6 段级入口态） */
    static List<ExtractionOrchestrator.RosterSeg> rosterSegments(ParsedDocument doc, Set<String> groupSuffixes) {
        return rosterSegments(doc, groupSuffixes, Set.of());
    }

    /**
     * ② Ring3c（v6）+ Ring3d（v7）：节级组别标题 + 单位名状态化传播（段级入口态）。
     *
     * <p>根因（job104 gd2020）：多组别秩序册的组别标题（「甲组男子」等）只出现在<b>节首页</b>；节内
     * 续页页首 3 行上下文=队名/球员行，无组别信息 ⇒ 模型按 Ring3b 指引「片段与上下文均无法确定
     * 组别时跳过」合规跳过（134/147 段空跳，members 28）。页级 F3 上下文治标不治本。</p>
     *
     * <p>Ring3d 证明件修正（job125）：gd2020 续页真正缺的是<b>单位名</b>（「深圳市」在上一页 p21，
     * 续页 p22 只有组别标题行在数据内）——模型构造消歧名 {@code {单位}（{组别}）} 缺单位 ⇒ 仍跳过
     * （members 72/427，空跳 133/139）。故同时传播单位名：白名单=骨架消歧名括号前单位前缀
     * （{@code rosterUnitPrefixes}），裸单位行归一化全等命中更新 {@code currentUnit}。</p>
     *
     * <p><b>段级入口态</b>（v7 细化，替代 v6 页级末次生效）：状态机随名册段切片逐段推进——每段注入
     * <b>该段起点处</b>的单位/组别状态（「当前单位：X」「当前组别：Y」，单位行在前），段内命中的
     * 标题/单位行更新状态供后续段携带（跨页连续）。<b>含命中的段不注入对应字段</b>（标题/单位行本就
     * 在该段数据行内，注入既冗余又可能与段内新标题矛盾）——纯续页段才注入，消除多组别同页的错注入。
     * 注入行随既有 PDF 禁抽块渲染，不占 ≤10 数据行预算。</p>
     *
     * <p><b>保守化闸</b>：① 组别后缀集为空（形态 A / 单组别无消歧名）⇒ 功能自动关闭，segments 与
     * 现状逐字节一致；② 只作用 PDF 页组（Excel/DOCX row 组 F3 上下文字节不动）；③ 注入行走上下文
     * 机制（不计数据行预算、不参与锚定）；④ <b>跨源文件重置</b>（fileIndex 变更即清空单位+组别状态）；
     * ⑤ 单位前缀集空 ⇒ 仅组别传播（单位注入关闭）；⑥ 标题歧义闸（多后缀同现/括号闸/尾锚）见
     * {@link #matchSectionTitle}，单位裸行全等或固定装饰剥一层全等命中（{@link #matchUnitLine}，宁缺勿错）。</p>
     *
     * @param groupSuffixes 骨架消歧名组别后缀集（normalize 后半角括号内容）；空集=功能关闭
     * @param unitPrefixes  骨架消歧名单位前缀集（normalize 后括号前部分）；空集=单位注入关闭
     */
    static List<ExtractionOrchestrator.RosterSeg> rosterSegments(ParsedDocument doc, Set<String> groupSuffixes, Set<String> unitPrefixes) {
        List<ExtractionOrchestrator.RosterSeg> out = new ArrayList<>();
        Map<String, RosterGroup> groups = new LinkedHashMap<>();
        int seq = 0;
        // job8 A（性能）：先扫一遍单元判定是否存在 Excel 名册行；有则 PDF 页分片整批不入组
        // （规程/秩序册 PDF 页无球员，旧行为逐页白跑一次名册抽取，约占多文件 job 一半调用）。
        boolean hasExcelRoster = RosterSegmenter.hasExcelRosterRow(doc);
        int skippedPdfPages = 0;
        // Ring3c/d：节级组别+单位状态（段级入口态，跨页传播）；fileIndex 变更即重置（跨文件不传播）
        boolean propagationOn = groupSuffixes != null && !groupSuffixes.isEmpty();
        SectionState state = propagationOn
                ? new SectionState(groupSuffixes, unitPrefixes == null ? Set.of() : unitPrefixes) : null;
        for (ParsedDocument.Unit u : doc.getUnits()) {
            if (u.getText() == null) {
                continue;
            }
            String source = u.getSource();
            String prefix = u.getFileIndex() == null ? "" : "文件" + u.getFileIndex() + "：";
            if (DocumentParseService.SOURCE_PAGE.equals(source)) {
                List<String> lines = RosterSegmenter.nonBlankLines(u.getText());
                if (lines.isEmpty()) {
                    continue;
                }
                if (hasExcelRoster) {
                    // 本来会成为一个 PDF 页分片（空页不算），计数后跳过
                    skippedPdfPages++;
                    continue;
                }
                groups.put("page#" + (seq++), new RosterGroup(prefix + "第" + u.getRef() + "页",
                        DocumentParseService.SOURCE_PAGE, u.getRef(), null,
                        u.getFileIndex(), u.getFileName(), lines));
            } else if (DocumentParseService.SOURCE_ROW.equals(source)) {
                if (u.getText().isBlank()) {
                    continue;
                }
                if (RosterSegmenter.isExcelRosterRow(doc, u)) {
                    String sheet = u.getSheet() == null ? "" : u.getSheet();
                    RosterGroup group = groups.computeIfAbsent("row|" + RosterSegmenter.groupKey(u.getFileIndex(), sheet), k ->
                            new RosterGroup(prefix + "sheet:" + (sheet.isBlank() ? "（默认）" : sheet),
                                    DocumentParseService.SOURCE_ROW, u.getRef(),
                                    sheet.isBlank() ? null : sheet, u.getFileIndex(), u.getFileName(), null));
                    group.addLine(u.getRef(), u.getText()); // F2：行文本与真实行号配对入组
                } else {
                    // DOCX 段落（无 sheet 概念）：按源文件聚合，单文件 fileIndex=null 时与既有单组一致
                    RosterGroup group = groups.computeIfAbsent("para#" + u.getFileIndex(), k ->
                            new RosterGroup(prefix + "段落", DocumentParseService.SOURCE_ROW, u.getRef(),
                                    null, u.getFileIndex(), u.getFileName(), null));
                    group.addLine(u.getRef(), u.getText()); // F2：行文本与真实段落序号配对入组
                }
            } else if (DocumentParseService.SOURCE_SHEET.equals(source)
                    && RosterSegmenter.docTypeOf(doc, u.getFileIndex()) == ParsedDocument.DocType.DOCX) {
                List<String> lines = RosterSegmenter.nonBlankLines(u.getText());
                if (lines.isEmpty()) {
                    continue;
                }
                groups.put("sheet#" + (seq++), new RosterGroup(prefix + "表格区",
                        DocumentParseService.SOURCE_SHEET, u.getRef(), null,
                        u.getFileIndex(), u.getFileName(), lines));
            }
        }
        for (RosterGroup group : groups.values()) {
            // Ring3c/d：仅 PDF 页组携带传播状态（row/sheet 组传 null ⇒ F3 渲染字节不动）
            SectionState segState = state != null && DocumentParseService.SOURCE_PAGE.equals(group.source)
                    ? state : null;
            chunkLines(group.label, group.source, group.ref, group.sheet, group.lines, group.refs,
                    group.fileIndex, group.fileName, segState, out);
        }
        if (skippedPdfPages > 0) {
            ExtractionOrchestrator.log.info("[名册分片] 同一文档含 Excel 名册行 ⇒ 跳过 {} 个 PDF 页分片（省等量名册抽取调用），"
                    + "保留分片 {} 段", skippedPdfPages, out.size());
        }
        if (propagationOn) {
            long injected = out.stream().filter(s -> DocumentParseService.SOURCE_PAGE.equals(s.source())
                    && s.contextLines().stream().anyMatch(l ->
                            l.startsWith(ExtractionOrchestrator.SECTION_HEADER_PREFIX) || l.startsWith(ExtractionOrchestrator.SECTION_UNIT_PREFIX))).count();
            // r1🟡2 实证加固：落注入原文（distinct 单位/组别），gd2020 重跑核对是否落在组别/单位词汇域
            Set<String> injectedUnits = new LinkedHashSet<>();
            Set<String> injectedHeaders = new LinkedHashSet<>();
            for (ExtractionOrchestrator.RosterSeg s : out) {
                if (!DocumentParseService.SOURCE_PAGE.equals(s.source())) {
                    continue;
                }
                for (String l : s.contextLines()) {
                    if (l.startsWith(ExtractionOrchestrator.SECTION_UNIT_PREFIX)) {
                        injectedUnits.add(l.substring(ExtractionOrchestrator.SECTION_UNIT_PREFIX.length()));
                    } else if (l.startsWith(ExtractionOrchestrator.SECTION_HEADER_PREFIX)) {
                        injectedHeaders.add(l.substring(ExtractionOrchestrator.SECTION_HEADER_PREFIX.length()));
                    }
                }
            }
            ExtractionOrchestrator.log.info("[名册分片] Ring3d 节级组别+单位传播：组别后缀 {} 个 / 单位前缀 {} 个，注入 {} / {} 个 PDF 页段"
                            + "；注入单位={} 注入组别={}",
                    groupSuffixes.size(), state.unitPrefixes.size(), injected,
                    out.stream().filter(s -> DocumentParseService.SOURCE_PAGE.equals(s.source())).count(),
                    injectedUnits, injectedHeaders);
        }
        return out;
    }

    /**
     * Ring3c/d：PDF 页名册段传播状态（段级入口态，跨页连续；fileIndex 变更重置）。
     * 白名单集随状态对象携带，供 {@link #chunkLines} 逐段命中扫描与注入判定复用。
     */
    private static final class SectionState {
        private final Set<String> groupSuffixes;
        private final Set<String> unitPrefixes;
        private String header;
        private String unit;
        private Integer fileIndex;
        private String fileName;

        private SectionState(Set<String> groupSuffixes, Set<String> unitPrefixes) {
            this.groupSuffixes = groupSuffixes;
            this.unitPrefixes = unitPrefixes;
        }
    }

    /** 名册分组累加器：同一分片组（Excel sheet / DOCX 段落文件组 / PDF 单页 / DOCX 表格区）的行集合与元信息 */
    private static final class RosterGroup {

        private final String label;
        private final String source;
        private final Object ref;
        private final String sheet;
        private final Integer fileIndex;
        private final String fileName;
        private final List<String> lines = new ArrayList<>();
        /** 与 {@link #lines} 一一对应的逐行真实解析 ref（job8 F2：Excel 行号 / DOCX 段落序号 / 页内各行沿用页 ref） */
        private final List<Object> refs = new ArrayList<>();

        private RosterGroup(String label, String source, Object ref, String sheet, Integer fileIndex,
                            String fileName, List<String> initialLines) {
            this.label = label;
            this.source = source;
            this.ref = ref;
            this.sheet = sheet;
            this.fileIndex = fileIndex;
            this.fileName = fileName;
            if (initialLines != null) {
                // PDF 页 / DOCX 表格区：锚定单元就是整页/整表区，单元内每个文本行都沿用该单元 ref
                for (String line : initialLines) {
                    addLine(ref, line);
                }
            }
        }

        /** 追加一行：文本与其真实 ref 必须同步增长，否则切片后的配对会错位 */
        private void addLine(Object ref, String text) {
            lines.add(text);
            refs.add(ref);
        }
    }

    private static void chunkLines(String label, String source, Object ref, String sheet,
                            List<String> lines, List<ExtractionOrchestrator.RosterSeg> out) {
        chunkLines(label, source, ref, sheet, lines, null, null, null, out);
    }

    /** 兼容重载：无节级传播（Ring3c/d 注入关闭，行为与 v5 时代逐字节一致） */
    private static void chunkLines(String label, String source, Object ref, String sheet, List<String> lines,
                            List<Object> refs, Integer fileIndex, String fileName, List<ExtractionOrchestrator.RosterSeg> out) {
        chunkLines(label, source, ref, sheet, lines, refs, fileIndex, fileName, null, out);
    }

    /**
     * 组 → 片段切片（≤{@link #ROSTER_SEGMENT_MAX_LINES} 行/段），行文本与真实 ref 同步切片。
     *
     * <p>job8 F2：片段级 ref 取<b>段内首行</b>的真实 ref（旧值为「整组首行」，第 2 段以后全部指到
     * 第一行）；单段组的取值与旧实现一致。每行的真实 ref 随片段带走（{@code lineRefs}），
     * 供 {@link #tagRosterEvidence} 做 quote→真实行 的确定性纠正。</p>
     *
     * <p>F3：<b>{@code source=row} 组（Excel sheet / DOCX 段落）</b>的第 2+ 段前置该组前
     * {@link #ROSTER_CONTEXT_HEADER_LINES} 行作为表头上下文（行文本与真实 ref 成对），不占数据行预算；
     * 第 1 段本就含这些行 ⇒ 不重复携带。② Ring3b（v4）：<b>PDF 页组（{@code source=page}）</b>
     * 第 2+ 段同样携带页首 {@value #ROSTER_CONTEXT_HEADER_LINES} 行上下文——多组别秩序册的组别标题
     * 通常在页首，缺上下文时名册模型无法构造消歧队名 ⇒ 整段静默跳过（job81）。
     * DOCX 表格区（{@code source=sheet}）行为不变。</p>
     *
     * <p>② Ring3c/d（v7）：{@code state} 非 null 时（仅 PDF 页组）按<b>段级入口态</b>注入——每段
     * 上下文首置该段起点处的「当前单位：X」（{@link #SECTION_UNIT_PREFIX}）/「当前组别：Y」
     * （{@link #SECTION_HEADER_PREFIX}，单位行在前）；<b>段内自身命中单位/标题行的字段不注入</b>
     * （行已在该段数据内，注入冗余且可能与段内新标题矛盾），纯续页段才注入。段发射后按行序扫描
     * 命中更新状态供后续段携带（跨页连续）；fileIndex 变更重置。注入行不占数据行预算、ref 取组级
     * 页 ref（page 上下文渲染不显示 ref）。row/sheet 组 {@code state} 恒 null ⇒ 渲染字节不动。</p>
     */
    private static void chunkLines(String label, String source, Object ref, String sheet, List<String> lines,
                            List<Object> refs, Integer fileIndex, String fileName, SectionState state,
                            List<ExtractionOrchestrator.RosterSeg> out) {
        boolean paired = refs != null && refs.size() == lines.size();
        boolean rowGroup = DocumentParseService.SOURCE_ROW.equals(source);
        boolean pageGroup = DocumentParseService.SOURCE_PAGE.equals(source);
        boolean propagate = state != null && pageGroup;
        // 文件边界重置（r1🟢2：fileIndex 或 fileName 任一变更即重置——防 fileIndex=null 异常路径静默跨文件传播）
        if (propagate && (!Objects.equals(fileIndex, state.fileIndex)
                || !Objects.equals(fileName, state.fileName))) {
            state.header = null; // 文件边界：上一文件的节组别/单位不得带进新文件
            state.unit = null;
            state.fileIndex = fileIndex;
            state.fileName = fileName;
        }
        for (int from = 0; from < lines.size(); from += ExtractionOrchestrator.ROSTER_SEGMENT_MAX_LINES) {
            int to = Math.min(from + ExtractionOrchestrator.ROSTER_SEGMENT_MAX_LINES, lines.size());
            List<String> part = lines.subList(from, to);
            List<Object> partRefs = paired ? new ArrayList<>(refs.subList(from, to)) : RosterSegmenter.repeatRef(ref, part.size());
            int first = from + 1;
            int last = from + part.size();
            String segLabel = label + " 第" + first + "-" + last + "行";
            Object segRef = partRefs.isEmpty() ? ref : partRefs.get(0);
            List<String> contextLines = null;
            List<Object> contextRefs = null;
            if ((rowGroup || pageGroup) && from > 0) {
                int contextTo = Math.min(ExtractionOrchestrator.ROSTER_CONTEXT_HEADER_LINES, lines.size());
                contextLines = new ArrayList<>(lines.subList(0, contextTo));
                contextRefs = paired
                        ? new ArrayList<>(refs.subList(0, contextTo))
                        : new ArrayList<>(RosterSegmenter.repeatRef(ref, contextTo));
            }
            if (propagate) {
                // 段级入口态注入：段内自身命中的字段不注入（行已在数据内，避免冗余/矛盾）
                boolean segHasUnitHit = false;
                boolean segHasGroupHit = false;
                for (String line : part) {
                    if (!segHasUnitHit && RosterEvidence.matchUnitLine(line, state.unitPrefixes) != null) {
                        segHasUnitHit = true;
                    }
                    if (!segHasGroupHit && RosterEvidence.matchSectionTitle(line, state.groupSuffixes) != null) {
                        segHasGroupHit = true;
                    }
                }
                List<String> inject = new ArrayList<>(2);
                if (!segHasUnitHit && state.unit != null) {
                    inject.add(ExtractionOrchestrator.SECTION_UNIT_PREFIX + state.unit);
                }
                if (!segHasGroupHit && state.header != null) {
                    inject.add(ExtractionOrchestrator.SECTION_HEADER_PREFIX + state.header);
                }
                for (int i = inject.size() - 1; i >= 0; i--) {
                    if (contextLines == null) {
                        contextLines = new ArrayList<>();
                        contextRefs = new ArrayList<>();
                    }
                    contextLines.add(0, inject.get(i));
                    contextRefs.add(0, ref);
                }
            }
            out.add(new ExtractionOrchestrator.RosterSeg(segLabel, source, segRef, sheet, new ArrayList<>(part), fileIndex, fileName,
                    partRefs, contextLines, contextRefs));
            if (propagate) {
                // 段发射后按行序更新状态：段内标题/单位行供后续段（含跨页）携带
                for (String line : part) {
                    String unitHit = RosterEvidence.matchUnitLine(line, state.unitPrefixes);
                    if (unitHit != null) {
                        state.unit = unitHit;
                    }
                    String titleHit = RosterEvidence.matchSectionTitle(line, state.groupSuffixes);
                    if (titleHit != null) {
                        state.header = titleHit;
                    }
                }
            }
        }
    }
}
