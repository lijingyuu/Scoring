package com.scoring.backend.eval;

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
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 真实样本评测跑分（实施方案 §8：换模型 / 改 prompt 必跑）。
 *
 * <p>{@code samples/} 为 gitignored 真实数据（含真实姓名），布局：
 * {@code samples/{样本名}/original.(xlsx|pdf) + expected.json + draft.json}。
 * 两者都存在才参评，缺失则经 JUnit assumption 跳过并在报告中计数。
 * 报告写入 {@code samples/_eval/report-latest.md}（真实姓名只落在 samples/ 下，严禁复制进 src/）。
 *
 * <p>本地手动运行：{@code mvn test -Dtest=EvalRunnerTest}；CI 无样本目录时自动 skip（绿色）。
 */
@Tag("eval")
class EvalRunnerTest {

    @Test
    void runEvaluationOverSamples() throws IOException {
        Path samples = locateSamplesDir();
        assumeTrue(samples != null && Files.isDirectory(samples),
                "未找到 samples/ 目录（真实数据仅本地存在），评测跳过");

        List<Path> ready = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(samples)) {
            for (Path p : ds) {
                if (!Files.isDirectory(p)) {
                    continue;
                }
                String name = p.getFileName().toString();
                if (name.startsWith("_")) { // _eval / _audit 等工具目录
                    continue;
                }
                boolean hasExpected = Files.exists(p.resolve("expected.json"));
                boolean hasDraft = Files.exists(p.resolve("draft.json"));
                if (hasExpected && hasDraft) {
                    ready.add(p);
                } else {
                    skipped.add(name + (hasExpected || hasDraft ? "（缺 " + (hasExpected ? "draft" : "expected") + ".json）" : "（无 expected/draft）"));
                }
            }
        }
        assumeTrue(!ready.isEmpty(), "samples/ 下暂无同时具备 expected.json+draft.json 的样本，评测跳过（已发现 "
                + skipped.size() + " 个未就绪样本）");

        Collections.sort(ready);
        List<EvalScorer.SampleScore> scores = new ArrayList<>();
        for (Path p : ready) {
            scores.add(EvalScorer.score(
                    p.getFileName().toString(),
                    DraftExpectedLoader.loadExpected(p.resolve("expected.json")),
                    DraftExpectedLoader.loadDraft(p.resolve("draft.json"))));
        }

        Path outDir = samples.resolve("_eval");
        Files.createDirectories(outDir);
        Path report = outDir.resolve("report-latest.md");
        Files.writeString(report, EvalReportWriter.render(scores, skipped, LocalDateTime.now()));
        assertTrue(Files.exists(report), "报告应写入 samples/_eval/report-latest.md");
        System.out.println("[eval] 参评 " + scores.size() + " / 跳过 " + skipped.size()
                + "；报告已写入 " + report);
    }

    /** 从工作目录向上查找 samples/（surefire 工作目录为 backend/，故需上溯仓库根）。 */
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
