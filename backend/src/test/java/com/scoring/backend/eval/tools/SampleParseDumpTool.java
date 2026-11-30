package com.scoring.backend.eval.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.scoring.backend.service.tournamentimport.parse.DocumentParseService;
import com.scoring.backend.service.tournamentimport.parse.ImportParseException;
import com.scoring.backend.service.tournamentimport.parse.ParseOptions;
import com.scoring.backend.service.tournamentimport.parse.ParsedDocument;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 真实样本解析 dump 工具（expected.json 标注的前置物料）：把 samples/ 下每个样本目录里的样本文件
 * 逐一喂给 T8 {@link DocumentParseService}，产物 JSON 与汇总报告全部落在
 * {@code samples/_parsed/}（真实姓名只允许存在于 gitignored 的 samples/ 树内，严禁复制进 src/）。
 *
 * <p>样本文件识别规则：优先 {@code original.<ext>}；缺失时退化为「目录内唯一被支持的扩展名文件」
 * （pdf/xlsx/xls/docx，含中文名）。整目录只有 .doc 老格式 ⇒ 记 {@code UNSUPPORTED_DOC}（设计内）；
 * 多个候选文件 ⇒ 记 {@code AMBIGUOUS}，不猜。</p>
 *
 * <p>评测旁路：使用 {@link ParseOptions#unlimited()}（不限页数，像 88/168/238 页秩序册这类样本才能进
 * 评测集），但文件大小仍由本工具自己限 200MB 防呆（超限记 {@code FILE_TOO_LARGE}，不读入内存）。</p>
 *
 * <p>产出：</p>
 * <ul>
 *   <li>{@code samples/_parsed/{样本目录名}.json} — ParsedDocument 全量序列化；</li>
 *   <li>{@code samples/_parsed/_summary.md} — 每样本一行（文件名/docType/页数/units 数/字符量/成败与原因）
 *       + 尾部统计（成功/失败数、docType 分布、失败原因分布）。</li>
 * </ul>
 *
 * <p>单文件失败（含预期内的 .doc → UNSUPPORTED_DOC）只记入失败清单，不中断全量。
 * 本地手动运行：{@code mvn test -Dtest=SampleParseDumpTool}；CI 无 samples/ 时自动 skip（绿色）。
 * 另：会顺带清理 _parsed/ 下已不在本次样本集内的陈旧 .json，防止标注 agent 读到过期产物。</p>
 */
@Tag("dump")
class SampleParseDumpTool {

    /** 评测旁路的文件大小防呆上限（产品 20MB 上限在旁路下放开，但绝不允许把巨型文件读进堆） */
    static final long EVAL_MAX_FILE_BYTES = 200L * 1024 * 1024;

    /** 解析层支持的扩展名（.doc 老格式不在内：设计内 UNSUPPORTED_DOC） */
    static final Set<String> SUPPORTED_EXTENSIONS = Set.of("pdf", "xlsx", "xls", "docx");

    @Test
    void dumpAllSampleParses() throws IOException {
        Path samples = locateSamplesDir();
        assumeTrue(samples != null && Files.isDirectory(samples),
                "未找到 samples/ 目录（真实数据仅本地存在），dump 跳过");

        Path outDir = samples.resolve("_parsed");
        Files.createDirectories(outDir);

        ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

        List<Path> sampleDirs = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(samples)) {
            for (Path p : ds) {
                String name = p.getFileName().toString();
                if (Files.isDirectory(p) && !name.startsWith("_")) {
                    sampleDirs.add(p);
                }
            }
        }
        Collections.sort(sampleDirs);

        List<Row> rows = new ArrayList<>();
        List<Path> written = new ArrayList<>();
        for (Path dir : sampleDirs) {
            String sample = dir.getFileName().toString();
            Pick pick = pickSampleFile(dir);
            if (pick.file == null) {
                rows.add(new Row(sample, null, null, pick.errorCode, pick.detail));
                continue;
            }
            String fileName = pick.file.getFileName().toString();
            long size = Files.size(pick.file);
            if (size > EVAL_MAX_FILE_BYTES) {
                rows.add(new Row(sample, fileName, null, "FILE_TOO_LARGE",
                        "评测旁路仍限 200MB 防呆（实际 " + (size / (1024 * 1024)) + "MB）"));
                continue;
            }
            try {
                ParsedDocument doc = new DocumentParseService()
                        .parse(Files.readAllBytes(pick.file), fileName, ParseOptions.unlimited());
                Path json = outDir.resolve(sample + ".json");
                Files.writeString(json, mapper.writeValueAsString(doc));
                written.add(json);
                rows.add(new Row(sample, fileName, doc, null, null));
            } catch (ImportParseException e) {
                rows.add(new Row(sample, fileName, null, e.getErrorCode(), e.getMessage()));
            } catch (Exception e) {
                // 非预期异常（IO 等）：同样只记录，不中断全量
                rows.add(new Row(sample, fileName, null,
                        "UNEXPECTED", e.getClass().getSimpleName() + ": " + e.getMessage()));
            }
        }

        cleanupStaleJson(outDir, written);

        Path summary = outDir.resolve("_summary.md");
        Files.writeString(summary, renderSummary(rows, LocalDateTime.now()));
        assertTrue(Files.exists(summary), "汇总应写入 samples/_parsed/_summary.md");
        System.out.println("[dump] 成功 " + countSuccess(rows) + " / 失败 " + countFail(rows)
                + "；输出目录 " + outDir);
    }

    // ---------- 数据行 ----------

    /** 一份样本的 dump 结果（success 与 errorCode 互斥） */
    private static final class Row {
        final String sample;
        final String fileName;        // 实际喂给解析器的文件名（失败且无候选时为 null）
        final ParsedDocument doc;     // 成功时非 null
        final String errorCode;       // 失败时非 null
        final String failReason;

        Row(String sample, String fileName, ParsedDocument doc, String errorCode, String failReason) {
            this.sample = sample;
            this.fileName = fileName;
            this.doc = doc;
            this.errorCode = errorCode;
            this.failReason = failReason;
        }

        boolean success() {
            return doc != null;
        }
    }

    // ---------- 汇总渲染 ----------

    private static String renderSummary(List<Row> rows, LocalDateTime now) {
        StringBuilder sb = new StringBuilder();
        sb.append("# 样本解析 dump 汇总\n\n");
        sb.append("- 生成时间：").append(now).append('\n');
        sb.append("- 解析器：DocumentParseService（T8，确定性解析层），评测旁路 ParseOptions.unlimited()\n");
        sb.append("- 旁路说明：不限页数（>60 页秩序册纳入评测集），文件大小仍限 200MB\n\n");
        sb.append("| 样本目录 | 样本文件 | docType | 页数 | units | 字符量 | 结果 |\n");
        sb.append("|---|---|---|---:|---:|---:|---|\n");
        for (Row row : rows) {
            sb.append("| ").append(row.sample).append(" | ")
                    .append(row.fileName == null ? "—" : row.fileName).append(" | ");
            if (row.success()) {
                sb.append(row.doc.getDocType()).append(" | ")
                        .append(row.doc.getPageCount()).append(" | ")
                        .append(row.doc.getUnits().size()).append(" | ")
                        .append(totalChars(row.doc)).append(" | ✅ |\n");
            } else {
                sb.append("— | — | — | — | ❌ ")
                        .append(row.errorCode).append(": ").append(row.failReason).append(" |\n");
            }
        }
        sb.append("\n## 统计\n\n");
        sb.append("- 样本总数：").append(rows.size()).append('\n');
        sb.append("- 成功：").append(countSuccess(rows)).append('\n');
        sb.append("- 失败：").append(countFail(rows)).append('\n');

        sb.append("- docType 分布：");
        Map<String, Integer> docTypes = new TreeMap<>();
        for (Row row : rows) {
            if (row.success()) {
                docTypes.merge(String.valueOf(row.doc.getDocType()), 1, Integer::sum);
            }
        }
        sb.append(docTypes.isEmpty() ? "（无）" : joinCounts(docTypes));
        sb.append('\n');

        sb.append("- 失败原因分布：");
        Map<String, Integer> errors = new TreeMap<>();
        for (Row row : rows) {
            if (!row.success()) {
                errors.merge(row.errorCode, 1, Integer::sum);
            }
        }
        sb.append(errors.isEmpty() ? "（无）" : joinCounts(errors));
        sb.append("\n\n> 评测旁路：页数上限已放开，文件大小仍限 200MB。\n");
        sb.append("> .doc 老格式 → UNSUPPORTED_DOC 为预期内失败（解析层按扩展名拒绝），非缺陷；\n");
        sb.append("> 非 original.* 命名的目录按「唯一被支持扩展名文件」识别，多候选记 AMBIGUOUS。\n");
        return sb.toString();
    }

    private static int totalChars(ParsedDocument doc) {
        int total = 0;
        for (ParsedDocument.Unit unit : doc.getUnits()) {
            String text = unit.getText();
            if (text != null) {
                total += text.length();
            }
        }
        return total;
    }

    private static int countSuccess(List<Row> rows) {
        return (int) rows.stream().filter(Row::success).count();
    }

    private static int countFail(List<Row> rows) {
        return rows.size() - countSuccess(rows);
    }

    private static String joinCounts(Map<String, Integer> counts) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            parts.add(e.getKey() + "=" + e.getValue());
        }
        return String.join("、", parts);
    }

    // ---------- 文件定位 ----------

    /** 样本文件定位结果：file 非 null 即命中；file 为 null 时 errorCode/detail 说明原因 */
    private static final class Pick {
        final Path file;
        final String errorCode;
        final String detail;

        private Pick(Path file, String errorCode, String detail) {
            this.file = file;
            this.errorCode = errorCode;
            this.detail = detail;
        }

        static Pick found(Path file) {
            return new Pick(file, null, null);
        }

        static Pick failed(String errorCode, String detail) {
            return new Pick(null, errorCode, detail);
        }
    }

    /**
     * 优先 original.*；缺失时取「目录内唯一被支持的扩展名文件」（含中文名）。
     * 0 个候选但存在 .doc ⇒ UNSUPPORTED_DOC（设计内）；多个候选 ⇒ AMBIGUOUS（不猜）。
     */
    private static Pick pickSampleFile(Path dir) throws IOException {
        List<Path> originals = new ArrayList<>();
        List<Path> supported = new ArrayList<>();
        List<String> legacyDocs = new ArrayList<>();
        List<String> ignored = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                if (!Files.isRegularFile(p)) {
                    continue;
                }
                String name = p.getFileName().toString();
                String ext = extension(name);
                if (name.startsWith("original.")) {
                    originals.add(p);
                } else if (SUPPORTED_EXTENSIONS.contains(ext)) {
                    supported.add(p);
                } else if ("doc".equals(ext)) {
                    legacyDocs.add(name);
                } else if (!"json".equals(ext) && !"md".equals(ext)) {
                    ignored.add(name);
                }
            }
        }
        if (!originals.isEmpty()) {
            originals.sort(Path::compareTo);
            return Pick.found(originals.get(0));
        }
        Collections.sort(supported);
        if (supported.size() == 1) {
            return Pick.found(supported.get(0));
        }
        if (supported.size() > 1) {
            List<String> names = new ArrayList<>();
            for (Path p : supported) {
                names.add(p.getFileName().toString());
            }
            return Pick.failed("AMBIGUOUS", "目录内多个候选文件（" + String.join("、", names)
                    + "），请按 original.<ext> 规范命名其一");
        }
        if (!legacyDocs.isEmpty()) {
            legacyDocs.sort(String::compareTo);
            return Pick.failed("UNSUPPORTED_DOC", "目录内仅含 .doc 老格式（"
                    + String.join("、", legacyDocs) + "），解析层按扩展名拒绝（设计内）");
        }
        String detail = ignored.isEmpty()
                ? "目录下无 original.<ext> 也无 pdf/xlsx/xls/docx 文件"
                : "目录下无被支持的文件（忽略：" + String.join("、", ignored) + "）";
        return Pick.failed("NO_ORIGINAL", detail);
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 || dot == name.length() - 1 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** 清理 _parsed/ 下不在本次写入集合内的陈旧 {样本}.json（_summary.md 不动） */
    private static void cleanupStaleJson(Path outDir, List<Path> written) throws IOException {
        Map<Path, Boolean> keep = new LinkedHashMap<>();
        for (Path w : written) {
            keep.put(w.toAbsolutePath(), Boolean.TRUE);
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(outDir, "*.json")) {
            for (Path p : ds) {
                if (!keep.containsKey(p.toAbsolutePath())) {
                    Files.deleteIfExists(p);
                }
            }
        }
    }

    /** 从工作目录向上查找 samples/（surefire 工作目录为 backend/，故需上溯仓库根） */
    private static Path locateSamplesDir() {
        Path cur = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 6 && cur != null; i++, cur = cur.getParent()) {
            Path s = cur.resolve("samples");
            if (Files.isDirectory(s)) {
                return s;
            }
        }
        return null;
    }
}
