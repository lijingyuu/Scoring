package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.Draft;
import com.scoring.backend.service.tournamentimport.DraftValidator;
import com.scoring.backend.service.tournamentimport.parse.DocumentParseService;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 名册证据标注阶段（A3 自 {@link ExtractionOrchestrator} 原样抽离的纯静态辅助）：节级组别标题/单位行判定、
 * 骨架消歧名的组别后缀/单位前缀白名单集、匿名唯一实体判定，以及名册片段 evidence 的确定性后置纠正。
 * 全部方法无状态、模型无关。
 */
final class RosterEvidence {

    private RosterEvidence() {
    }

    /**
     * Ring3c：节级组别标题行判定（审查 r1 加固 + r2 尾锚）。
     *
     * <p>接受形态（按强度递减）：</p>
     * <ol>
     *   <li><b>全等</b>：归一化行与后缀全等，或「（X）」整行包裹剥除后全等（任意长度——全等即无歧义）。</li>
     *   <li><b>尾锚包含</b>：单行恰命中一个后缀、无括号注记、行 ≤{@value ExtractionOrchestrator#SECTION_TITLE_MAX_CHARS} 字、
     *       且后缀末端落在行尾 {@value ExtractionOrchestrator#SECTION_TITLE_TAIL_CHARS} 字窗口内——真实节标题把组别放行尾
     *       （「…锦标赛甲组女子组」「甲组男子组名单」）；日程/页眉行把组别放行头
     *       （「甲组女子 8:00 1号场」「甲组男子：9:00-11:00」）⇒ 行尾窗口外被拒。</li>
     * </ol>
     *
     * <p>歧义闸（宁缺勿错——错误注入会跨组错并同名校队，比不注入更糟）：</p>
     * <ul>
     *   <li><b>多后缀同现 ⇒ 不更新</b>：组别列举/页眉行（如「甲组男子 甲组女子 乙组男子」）归属歧义；
     *       交叠集（{甲组, 甲组男子}）内标题恒双命中 ⇒ 该文档功能自动关闭=现状。</li>
     *   <li><b>含括号 ⇒ 仅整行包裹形态视为标题</b>：消歧队名行「代表队（甲组女子）」一律排除
     *       （防队名行翻转状态）。</li>
     * </ul>
     *
     * <p>r2 复核反例驱动：纯 20 字长度闸会拒绝白名单内的真实长标题（「2020年广州市中学生排球锦标赛
     * 甲组女子组」21 字）⇒ 该节永不重同步、前节状态跨组注入——改为尾锚判定后此类标题命中，
     * 长规程行（组别在行头/行中）仍被拒。</p>
     */
    static String matchSectionTitle(String line, Set<String> suffixes) {
        if (line == null || suffixes == null || suffixes.isEmpty()) {
            return null;
        }
        String trimmed = line.strip();
        if (trimmed.isEmpty() || trimmed.length() > ExtractionOrchestrator.SECTION_TITLE_MAX_CHARS) {
            return null;
        }
        String normalized = ExtractionOrchestrator.normalize(trimmed);
        String hit = null;
        for (String suffix : suffixes) {
            if (suffix == null || suffix.isEmpty() || !normalized.contains(suffix)) {
                continue;
            }
            if (hit != null) {
                return null; // 多后缀同现：列举/页眉行，歧义不更新
            }
            hit = suffix;
        }
        if (hit == null) {
            return null;
        }
        // 含括号：仅「（X）」整行包裹且剥除后与命中后缀全等才视为标题（队名行一律排除）
        if (normalized.indexOf('(') >= 0) {
            String bare = normalized.length() >= 2 && normalized.charAt(0) == '('
                    && normalized.charAt(normalized.length() - 1) == ')'
                    ? normalized.substring(1, normalized.length() - 1) : normalized;
            return hit.equals(bare) ? hit : null;
        }
        // 全等（任意长度均无歧义）或尾锚包含（组别在行尾的真实标题形态，含 r1🟡1 数字/冒号闸）
        return hit.equals(normalized) || RosterSegmenter.suffixAnchorsTail(normalized, hit) ? hit : null;
    }

    /**
     * Ring3d（v7）：单位名行判定——裸行归一化全等，或<b>剥一层尾部装饰后全等</b>命中白名单单位前缀。
     *
     * <p>接受形态：「广州市」（裸行）、「广州市代表队」「广州市队」（装饰态单位抬头）。比组别标题保守：
     * 不做尾锚包含/任意装饰容忍——单位前缀互为子串常见（「广州市」vs「广州市青年」），包含匹配易误命中；
     * 仅<b>固定装饰集</b>（{@link ExtractionOrchestrator#UNIT_DECORATIONS}）剥一层后全等，「广州市青年队」剥「队」=广州市青年≠广州市 拒。
     * 行长度上限复用 {@value ExtractionOrchestrator#SECTION_TITLE_MAX_CHARS}。</p>
     *
     * <p>审查 r1🔴1 根因修复：装饰态单位抬头（「佛山市代表队」）若被纯全等闸漏掉，跨市切换时
     * state.unit 不更新 ⇒ 陈旧单位跨组注入错并同名校队。接受装饰态后跨市切换即更新单位；市内组别切换
     * （无新单位行）单位照常携带（gd2020 同市多组别同页形态收益保留）。残余：单位名嵌长行/非常规装饰
     * 仍漏 ⇒ 陈旧携带（accepted residual，靠 gd2020 重跑注入原文日志实证）。</p>
     */
    static String matchUnitLine(String line, Set<String> unitPrefixes) {
        if (line == null || unitPrefixes == null || unitPrefixes.isEmpty()) {
            return null;
        }
        String trimmed = line.strip();
        if (trimmed.isEmpty() || trimmed.length() > ExtractionOrchestrator.SECTION_TITLE_MAX_CHARS) {
            return null;
        }
        String normalized = ExtractionOrchestrator.normalize(trimmed);
        for (String prefix : unitPrefixes) {
            if (prefix == null || prefix.isEmpty()) {
                continue;
            }
            if (prefix.equals(normalized)) {
                return prefix;
            }
            for (String deco : ExtractionOrchestrator.UNIT_DECORATIONS) {
                if (normalized.equals(prefix + deco)) {
                    return prefix;
                }
            }
        }
        return null;
    }

    /**
     * Ring3c：合并骨架 teams 消歧名 {@code {单位}（{组别}）} 的组别后缀集（normalize 口径：
     * 全角括号已转半角、空白已剔除）。保守闸：纯 ASCII 字母数字（种子号 {@code （1）}/{@code （A）}
     * 形态）或单字符后缀不入集——既无组别语义，又极易在短行内误命中。
     */
    static Set<String> rosterGroupSuffixes(List<String> teamNames) {
        Set<String> out = new LinkedHashSet<>();
        if (teamNames == null) {
            return out;
        }
        for (String name : teamNames) {
            String normalized = ExtractionOrchestrator.normalize(name);
            int from = 0;
            while (true) {
                int open = normalized.indexOf('(', from);
                if (open < 0) {
                    break;
                }
                int close = normalized.indexOf(')', open + 1);
                if (close < 0) {
                    break;
                }
                String suffix = normalized.substring(open + 1, close);
                if (suffix.length() >= 2 && !suffix.matches("[0-9A-Za-z]+")) {
                    out.add(suffix);
                }
                from = close + 1;
            }
        }
        return out;
    }

    /**
     * Ring3d（v7）：合并骨架 teams 消歧名 {@code {单位}（{组别}）} 的单位前缀集（首个左括号前部分，
     * normalize 口径）。保守闸：长度 ≥2 且非纯 ASCII 字母数字（与后缀集同口径）；无括号名不入集。
     * 单位前缀用于 {@link #matchUnitLine} 裸行全等命中，传播续页缺失的单位名。
     */
    static Set<String> rosterUnitPrefixes(List<String> teamNames) {
        Set<String> out = new LinkedHashSet<>();
        if (teamNames == null) {
            return out;
        }
        for (String name : teamNames) {
            String normalized = ExtractionOrchestrator.normalize(name);
            int open = normalized.indexOf('(');
            if (open <= 0) {
                continue; // 无括号或括号在行首（无单位前缀）
            }
            String prefix = normalized.substring(0, open);
            if (prefix.length() >= 2 && !prefix.matches("[0-9A-Za-z]+")) {
                out.add(prefix);
            }
        }
        return out;
    }

    /**
     * 白名单为空且骨架恰有 1 个实体 ⇒「匿名唯一实体」模式（文档通篇未给实体名，job18）。
     * 与 {@link ExtractionOrchestrator#mergeRoster} 的匿名归并口径保持同一判定（那里从骨架实体直接看名称，不依赖白名单）。
     */
    static boolean isAnonymousUnique(List<String> entityNames, int entityCount) {
        return (entityNames == null || entityNames.isEmpty()) && entityCount == 1;
    }

    /** 单字段 evidence 后置纠正：file 覆写（仅多文件）+ row 源的 ref 纠正（job8 F2） */
    static void tagEvidenceField(Draft.Wrapped<?> wrapped, ExtractionOrchestrator.RosterSeg seg) {
        if (wrapped == null || wrapped.getEvidence() == null) {
            return;
        }
        if (seg.fileIndex() != null) {
            tagEvidence(wrapped, seg.fileIndex());
        }
        if (!DocumentParseService.SOURCE_ROW.equals(seg.source())) {
            return; // page / 表格区片段的锚定单元与组级 ref 同粒度，无需逐行纠正
        }
        for (Draft.Evidence e : wrapped.getEvidence()) {
            if (e == null || !DocumentParseService.SOURCE_ROW.equals(e.getSource())) {
                continue;
            }
            Object corrected = locateRowRef(seg, e.getQuote(), e.getRef());
            if (corrected != null) {
                e.setRef(corrected);
            }
        }
    }

    /**
     * 在本片段的行集合里按「归一化包含」唯一定位 quote 的真实 ref（job8 F2，确定性、非猜测）。
     *
     * <p>包含方向与 {@code DraftValidator.anchorEvidence} 一致（行文本包含 quote 即命中），
     * 因此本方法返回的 ref 必然能使该条 evidence 在对应锚定键（row:真实行号）下命中；
     * 反之 0 命中说明 quote 不来自本段（编造/跳段），多行歧义说明无法唯一定位 —— 两种情况都
     * 返回 null 保留模型原值，使错 ref 如实转为 anchor-miss。</p>
     *
     * @param currentRef 模型原值；定位结果与原值相同 ⇒ 返回 null（无需改写，不碰对象）
     * @return 需要覆写的新真实 ref；quote 为空 / 0 命中 / 多行不同 ref 歧义 / 已是真实行 ⇒ null（调用方保留原值）
     */
    static Object locateRowRef(ExtractionOrchestrator.RosterSeg seg, String quote, Object currentRef) {
        if (seg == null || quote == null) {
            return null;
        }
        String needle = DraftValidator.normalize(quote);
        if (needle.isEmpty()) {
            return null; // 空 quote 对任何行都「包含」，不具备定位信息
        }
        List<String> lines = seg.lines();
        List<Object> refs = seg.lineRefs();
        if (lines == null || refs == null || refs.size() != lines.size()) {
            return null;
        }
        int hits = 0;
        Object found = null;
        // F3：续段表头上下文也是模型实际看到的行，必须一起参与唯一定位；
        // 上下文只含标题/队标签/表头（与球员名 quote 不冲突），若与数据行同时命中按 F2 歧义规则保留原值。
        List<String> contextLines = seg.contextLines();
        List<Object> contextRefs = seg.contextRefs();
        if (contextLines != null && contextRefs != null && contextRefs.size() == contextLines.size()) {
            for (int i = 0; i < contextLines.size(); i++) {
                if (DraftValidator.normalize(contextLines.get(i)).indexOf(needle) < 0) {
                    continue;
                }
                Object ref = contextRefs.get(i);
                if (ref == null) {
                    return null;
                }
                if (hits > 0 && !String.valueOf(found).equals(String.valueOf(ref))) {
                    return null; // 上下文与数据行同时命中且 ref 不同 ⇒ 歧义，不猜
                }
                hits++;
                found = ref;
            }
        }
        for (int i = 0; i < lines.size(); i++) {
            if (DraftValidator.normalize(lines.get(i)).indexOf(needle) < 0) {
                continue;
            }
            Object ref = refs.get(i);
            if (ref == null) {
                return null; // 解析层无 ref ⇒ 无法确定性覆写
            }
            if (hits > 0 && !String.valueOf(found).equals(String.valueOf(ref))) {
                return null; // 多行歧义：不猜
            }
            hits++;
            found = ref;
        }
        if (hits == 0) {
            return null; // 0 命中：quote 不来自本段（编造/跳段）⇒ 不猜，保留原值让锚定 miss 报警
        }
        return String.valueOf(found).equals(String.valueOf(currentRef))
                ? null   // 模型本来就填对了行号 ⇒ 无需改写
                : found;
    }

    /** 名册片段 evidence 确定性后置纠正（Schema §3 规则 5 + job8 F2）——A4a 自编排器原样抽入。
     *
     * <ol>
     *   <li><b>file</b>：多文件片段 ⇒ 覆写 evidence.file = 片段源文件下标（模型已填也以实际片段来源为准）；
     *       单文件（fileIndex=null）不触碰 file，既有锚定键完全不变；</li>
     *   <li><b>ref</b>（job8 F2）：仅对 {@code source="row"} 的 evidence，在<b>本片段的行集合</b>里按归一化
     *       包含唯一定位 quote 的真实行 ⇒ 确定性覆写 ref 为该行的真实 ref；0 命中或多行歧义
     *       ⇒ <b>保留原值</b>，让锚定 miss 如实报警（绝不猜）。</li>
     * </ol>
     *
     * <p>纠正范围严格限于模型实际看到的这一段（≤{@value ExtractionOrchestrator#ROSTER_SEGMENT_MAX_LINES} 行）：quote 只能出自
     * 本段，段外命中一律视为歧义。PDF {@code page} / DOCX 表格区 {@code sheet} 源的 evidence 不改：
     * 它们的锚定单元（整页/整表区）与组级 ref 天然同粒度，逐行改写反而会把锚定键改歪。</p>
     *
     * <p>单文件（fileIndex=null）旧实现在此直接 return，现在仍执行 ref 纠正（单文件 Excel 名册同样有
     * 组级 ref 粒度问题）；file 不触碰 ⇒ 行为差异只在 ref。</p>
     */
    static void tagRosterEvidence(Object roster, ExtractionOrchestrator.RosterSeg seg) {
        if (roster == null || seg == null) {
            return;
        }
        if (roster instanceof SegmentJson.RosterFormA formA && formA.divisions != null) {
            for (SegmentJson.DivisionEntry d : formA.divisions) {
                if (d == null || d.players == null) {
                    continue;
                }
                for (Draft.PlayerDraft p : d.players) {
                    if (p == null) {
                        continue;
                    }
                    RosterEvidence.tagEvidenceField(p.getName(), seg);
                    RosterEvidence.tagEvidenceField(p.getSeed(), seg);
                }
            }
        } else if (roster instanceof SegmentJson.RosterFormB formB && formB.teams != null) {
            for (SegmentJson.TeamEntry t : formB.teams) {
                if (t == null || t.members == null) {
                    continue;
                }
                for (Draft.TeamMemberDraft m : t.members) {
                    if (m == null) {
                        continue;
                    }
                    RosterEvidence.tagEvidenceField(m.getName(), seg);
                    RosterEvidence.tagEvidenceField(m.getJerseyNumber(), seg);
                    RosterEvidence.tagEvidenceField(m.getLibero(), seg);
                    RosterEvidence.tagEvidenceField(m.getCaptain(), seg);
                }
            }
        }
    }

    private static void tagEvidence(Draft.Wrapped<?> wrapped, Integer fileIndex) {
        if (wrapped == null || wrapped.getEvidence() == null) {
            return;
        }
        for (Draft.Evidence e : wrapped.getEvidence()) {
            if (e != null) {
                e.setFile(fileIndex);
            }
        }
    }

    /** 记录本段名册响应中实际出现的骨架实体下标（含别名回退命中），供零成员告警区分「静默缺席」与「显式空名单」 */
    static void collectMentionedEntities(boolean formA, Object roster, String segSheet,
                                         Map<String, List<Integer>> entityIndex,
                                         Map<String, List<Integer>> aliasIndex, Set<Integer> mentioned) {
        if (formA && roster instanceof SegmentJson.RosterFormA fa && fa.divisions != null) {
            for (SegmentJson.DivisionEntry entry : fa.divisions) {
                if (entry == null) {
                    continue;
                }
                ExtractionOrchestrator.EntityHit hit = EntityResolver.resolveEntity(entry.name, segSheet, entityIndex, aliasIndex);
                if (hit != null) {
                    mentioned.add(hit.index());
                }
            }
        } else if (!formA && roster instanceof SegmentJson.RosterFormB fb && fb.teams != null) {
            for (SegmentJson.TeamEntry entry : fb.teams) {
                if (entry == null) {
                    continue;
                }
                ExtractionOrchestrator.EntityHit hit = EntityResolver.resolveEntity(entry.name, segSheet, entityIndex, aliasIndex);
                if (hit != null) {
                    mentioned.add(hit.index());
                }
            }
        }
    }

    /**
     * 骨架组别零成员告警（C 板 job14 欠抽取的可观测性兜底，复用既有 extractionFailures 字段，
     * 不新增 Schema、不阻断）：组别最终 0 成员且<b>整轮名册从未返回该组</b> ⇒ 追加
     * 「组别{名}未抽到成员，请核对」。
     *
     * <p>「名册返回过该组但显式空名单」只记日志、不告警：名册已明确看见该组且返回 0 人，
     * 与 job14 那种「白名单缺组 ⇒ 模型完全跳过」的静默漏抽不同，避免噪声。</p>
     */
    static void warnZeroMemberDivisions(boolean formA, List<Draft.DivisionDraft> divisions,
                                        Set<Integer> mentioned, List<String> failures) {
        if (!formA || divisions == null) {
            return;
        }
        for (int i = 0; i < divisions.size(); i++) {
            Draft.DivisionDraft d = divisions.get(i);
            if (d == null || d.getPlayers() == null || !d.getPlayers().isEmpty()) {
                continue;
            }
            String name = ExtractionOrchestrator.wrappedValue(d.getName());
            if (name == null || name.isBlank()) {
                continue;
            }
            if (mentioned.contains(i)) {
                ExtractionOrchestrator.log.info("骨架组别[{}]名册返回显式空名单（非静默漏抽，不记告警）", name);
                continue;
            }
            failures.add("组别" + name + "未抽到成员，请核对");
        }
    }
}
