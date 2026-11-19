package com.scoring.backend.eval;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 评测报告（Markdown）渲染器：总表 + 每样本一节。
 * 报告写入 samples/_eval/report-latest.md（samples/ 为 gitignored 真实数据目录，报告含真实姓名不外流）。
 */
public final class EvalReportWriter {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private EvalReportWriter() {
    }

    public static String render(List<EvalScorer.SampleScore> scores, List<String> skippedSamples,
                                LocalDateTime generatedAt) {
        StringBuilder sb = new StringBuilder();
        sb.append("# AI 秩序册导入评测报告（report-latest）\n\n");
        sb.append("- 生成时间：").append(generatedAt.format(TS)).append('\n');
        sb.append("- 参评样本：").append(scores.size())
                .append("；跳过（缺 expected.json / draft.json）：").append(skippedSamples.size()).append('\n');
        sb.append("- 口径：expected = Schema §9 同形投影，draft 侧经 §8.1 默认值兜底后逐字段 diff；")
                .append("静默错 = high 置信但值错（目标恒 0）；低置信召回 = 错误中被标 low/null 的比例（≥0.95 达标）\n");
        sb.append("- 局限：组别/队伍按出现顺序下标配对；roundRules/groups 整块 JSON 相等比较\n");

        sb.append("\n## 总表\n\n");
        sb.append("| 样本 | 姓名F1 | 号码F1 | 组别归属 | 规则映射 | 静默错 | 低置信召回 | 错误数 |\n");
        sb.append("|---|---:|---:|---:|---:|---:|---:|---:|\n");
        for (EvalScorer.SampleScore s : scores) {
            sb.append('|').append(s.sampleName())
                    .append('|').append(fmt(s.nameStat().f1()))
                    .append('|').append(s.jerseyStat().empty() ? "n/a" : fmt(s.jerseyStat().f1()))
                    .append('|').append(s.assignCorrect()).append('/').append(s.assignTotal())
                    .append('|').append(s.ruleCorrect()).append('/').append(s.ruleTotal())
                    .append('|').append(s.silentErrorCount() == 0 ? "0" : "**" + s.silentErrorCount() + " ⚠**")
                    .append('|').append(fmt(s.lowConfidenceRecall()))
                    .append('|').append(s.errorCount())
                    .append("|\n");
        }
        if (!skippedSamples.isEmpty()) {
            sb.append("\n跳过样本：");
            sb.append(String.join("、", skippedSamples)).append('\n');
        }

        for (EvalScorer.SampleScore s : scores) {
            renderSample(sb, s);
        }
        return sb.toString();
    }

    private static void renderSample(StringBuilder sb, EvalScorer.SampleScore s) {
        sb.append("\n---\n\n## 样本：").append(s.sampleName()).append("\n\n");
        EvalScorer.RosterFieldStat n = s.nameStat();
        sb.append("- 姓名字段：tp=").append(n.tp()).append(" fp=").append(n.fp()).append(" fn=").append(n.fn())
                .append(" → P=").append(fmt(n.precision())).append(" R=").append(fmt(n.recall()))
                .append(" F1=").append(fmt(n.f1())).append('\n');
        EvalScorer.RosterFieldStat j = s.jerseyStat();
        sb.append("- 号码字段：").append(j.empty() ? "n/a（样本无号码字段）" : ("tp=" + j.tp() + " fp=" + j.fp()
                + " fn=" + j.fn() + " → F1=" + fmt(j.f1()))).append('\n');
        sb.append("- 组别归属准确率：").append(s.assignCorrect()).append('/').append(s.assignTotal())
                .append(" = ").append(s.assignTotal() == 0 ? "n/a" : fmt((double) s.assignCorrect() / s.assignTotal()))
                .append('\n');
        sb.append("- 规则映射全对率：").append(s.ruleCorrect()).append('/').append(s.ruleTotal())
                .append(" = ").append(s.ruleTotal() == 0 ? "n/a" : fmt((double) s.ruleCorrect() / s.ruleTotal()))
                .append('\n');
        sb.append("- 静默错数：**").append(s.silentErrorCount())
                .append("**（目标恒 0）；低置信召回：").append(fmt(s.lowConfidenceRecall()))
                .append("（flagged ").append(s.flaggedErrorCount()).append('/').append(s.errorCount()).append("）\n");

        // 非全对的 ruleMapping 子字段逐条列出（全对则省略明细）
        if (s.ruleTotal() > 0) {
            boolean allCorrect = s.ruleFieldStats().values().stream().noneMatch(st -> st.accuracy() < 1.0);
            if (allCorrect) {
                sb.append("- ruleMapping 各子字段全部正确\n");
            } else {
                sb.append("- ruleMapping 错误子字段：\n");
                for (var en : s.ruleFieldStats().entrySet()) {
                    if (en.getValue().accuracy() < 1.0) {
                        sb.append("  - `").append(en.getKey()).append("`：")
                                .append(en.getValue().correct()).append('/').append(en.getValue().total()).append('\n');
                    }
                }
            }
        }

        if (!s.diffs().isEmpty()) {
            sb.append("\n### ⚠ 静默错（confidence=high 但与 expected 不符，目标恒 0）\n\n");
            int idx = 1;
            boolean anySilent = false;
            for (EvalScorer.FieldDiff d : s.diffs()) {
                if (d.silent()) {
                    anySilent = true;
                    sb.append(idx++).append(". `").append(d.path()).append("`：expected=`")
                            .append(d.expected()).append("`，draft=`").append(d.draft()).append("`\n");
                }
            }
            if (!anySilent) {
                sb.append("（无）\n");
            }

            sb.append("\n### 全部字段 diff\n\n");
            sb.append("| 字段 | expected | draft | draft confidence | 静默 |\n");
            sb.append("|---|---|---|---|---|\n");
            for (EvalScorer.FieldDiff d : s.diffs()) {
                sb.append('|').append(d.path())
                        .append('|').append(d.expected())
                        .append('|').append(d.draft())
                        .append('|').append(d.draftConfidence() == null ? "(缺失)" : d.draftConfidence())
                        .append('|').append(d.silent() ? "⚠ 是" : "否")
                        .append("|\n");
            }
        } else {
            sb.append("\n（无字段 diff，全对）\n");
        }
    }

    private static String fmt(double v) {
        return String.format("%.3f", v);
    }
}
