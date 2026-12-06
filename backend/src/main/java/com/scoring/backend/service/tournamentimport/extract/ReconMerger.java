package com.scoring.backend.service.tournamentimport.extract;

import com.scoring.backend.service.tournamentimport.Draft;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * 重建分块（recon）合并阶段（A2 自 {@link ExtractionOrchestrator} 原样抽离的纯静态辅助）：
 * 摘要分片切分、分片勘探结果的确定性合并、元信息冲突留痕与骨架裁剪。全部方法无状态、模型无关。
 * record ReconChunk / ReconPart / ReconCall 留在编排器（冻结测试直接引用），按
 * {@code ExtractionOrchestrator.ReconPart} 之类引用；normalize / wrappedValue / RECON_* 常量
 * 等归一化原语仍在编排器，按包级可见引用。
 */
final class ReconMerger {

    private ReconMerger() {
    }

    /**
     * 摘要全文 → 勘探分片（确定性，模型无关）。
     *
     * <ul>
     *   <li>≤ {@link ExtractionOrchestrator#RECON_SUMMARY_MAX_CHARS} ⇒ 单片、原文返回（与 v2 docSummary 逐字节一致）；</li>
     *   <li>超预算 ⇒ 按行贪心切分，每片 ≤8000 字符；相邻片共享上一片尾部约
     *       {@link ExtractionOrchestrator#RECON_CHUNK_OVERLAP_CHARS} 字符的完整行（防组别标题被切断）；</li>
     *   <li>单行超预算的极端情况按字符硬切（保证每片 ≤8000）。</li>
     * </ul>
     */
    static List<ExtractionOrchestrator.ReconChunk> chunkSummary(String fullSummary) {
        if (fullSummary.length() <= ExtractionOrchestrator.RECON_SUMMARY_MAX_CHARS) {
            return List.of(new ExtractionOrchestrator.ReconChunk(fullSummary, 0, splitSummaryLines(fullSummary)));
        }
        List<String> lines = splitSummaryLines(fullSummary);
        int n = lines.size();
        List<ExtractionOrchestrator.ReconChunk> chunks = new ArrayList<>();
        int start = 0;
        int prevEnd = -1;
        while (start < n) {
            int overlap = prevEnd > start ? prevEnd - start : 0;
            int end = start + overlap;
            int len = 0;
            for (int k = start; k < end; k++) {
                len += lineLength(lines.get(k));
            }
            while (end < n && len + lineLength(lines.get(end)) <= ExtractionOrchestrator.RECON_SUMMARY_MAX_CHARS) {
                len += lineLength(lines.get(end));
                end++;
            }
            if (end == start) {
                // 单行超过整片预算：按字符硬切，保证每片不超过上限
                String line = lines.get(start);
                for (int off = 0; off < line.length(); off += ExtractionOrchestrator.RECON_SUMMARY_MAX_CHARS) {
                    String piece = line.substring(off, Math.min(line.length(), off + ExtractionOrchestrator.RECON_SUMMARY_MAX_CHARS));
                    chunks.add(new ExtractionOrchestrator.ReconChunk(piece, 0, List.of(piece)));
                }
                start++;
                prevEnd = start;
                continue;
            }
            List<String> part = new ArrayList<>(lines.subList(start, end));
            chunks.add(new ExtractionOrchestrator.ReconChunk(joinLines(part), overlap, part));
            if (end >= n) {
                break;
            }
            // 回退出上一片尾部 ≤500 字符的完整行作为本片开头（至少 1 行，避免边界切断）
            int nextStart = end;
            int overlapLen = 0;
            while (nextStart > start && overlapLen + lineLength(lines.get(nextStart - 1)) <= ExtractionOrchestrator.RECON_CHUNK_OVERLAP_CHARS) {
                overlapLen += lineLength(lines.get(nextStart - 1));
                nextStart--;
            }
            if (nextStart >= end) {
                nextStart = end - 1;
            }
            if (nextStart <= start) {
                nextStart = end; // 本片全部可容纳于重叠窗口：不重复整片，顺序前进
            }
            prevEnd = end;
            start = nextStart;
        }
        return chunks;
    }

    private static List<String> splitSummaryLines(String text) {
        List<String> out = new ArrayList<>();
        int from = 0;
        while (from < text.length()) {
            int nl = text.indexOf('\n', from);
            if (nl < 0) {
                out.add(text.substring(from));
                break;
            }
            out.add(text.substring(from, nl));
            from = nl + 1;
        }
        return out;
    }

    private static int lineLength(String line) {
        return line.length() + 1;
    }

    private static String joinLines(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    /**
     * 分片勘探结果合并（确定性，按分片/文档顺序）：
     *
     * <ol>
     *   <li>元信息（sportType / participantType / tournament.name / location / drawMode / groups）
     *       取各片<b>首个非 null</b>；</li>
     *   <li>divisions / teams 按分片顺序拼接；去重键 = <b>消歧后全名</b>（normalize，含组别括号）；
     *       重叠窗口内的同名静默去重，非重叠区同名也全局合并但记 warning（防误并，不做模糊归一）；</li>
     *   <li>重叠区命中同名时<b>字段级补齐</b>（Batch B W1）：合并后片非 null 字段而非整条丢弃，
     *       同名字段值冲突则保留先出现值并记 failure。</li>
     * </ol>
     */
    static SegmentJson.ReconResponse mergeRecon(List<ExtractionOrchestrator.ReconPart> parts, List<String> failures) {
        return mergeRecon(parts, failures, new HashSet<>());
    }

    /**
     * 审查 W3：{@code dedupSuppressed} 收集「非重叠区同名全局合并」实体的归一名——
     * 这类合并可能是两支真实队伍（分片缺组别标题致消歧名碰撞），名册阶段对其禁用去重，
     * 防止 (姓名+号码/种子) 判重把两个真实参赛方静默删成一个（宁留重复勿删真人）。
     */
    static SegmentJson.ReconResponse mergeRecon(List<ExtractionOrchestrator.ReconPart> parts, List<String> failures,
                                                Set<String> dedupSuppressed) {
        SegmentJson.ReconResponse merged = new SegmentJson.ReconResponse();
        List<Draft.DivisionDraft> divisions = new ArrayList<>();
        List<Draft.TeamDraft> teams = new ArrayList<>();
        Map<String, Integer> divisionIndex = new LinkedHashMap<>();
        Map<String, Integer> teamIndex = new LinkedHashMap<>();
        int groupsGiven = 0;
        boolean groupsAligned = false;
        for (ExtractionOrchestrator.ReconPart part : parts) {
            SegmentJson.ReconResponse r = part.response();
            if (r == null) {
                continue;
            }
            // 审查 B1：本片 teams 是否构成全局 teams 前缀（本片之前无队伍）⇒ 片内 groups 下标才可全局对齐
            boolean prefixAligned = teams.isEmpty();
            // 审查 W6：recon 契约=骨架（组别 name/playerCount/drawMode/groups；队伍 name/seed）。
            // 名册/规则/用户操作字段非 recon 产物，模型越权输出时统一裁剪，防混入骨架或被合并静默丢弃。
            if (r.divisions != null) {
                for (Draft.DivisionDraft d : r.divisions) {
                    if (d != null) {
                        d.setPlayers(null);
                        d.setRuleMapping(null);
                        d.setExcluded(null);
                    }
                }
            }
            if (r.teams != null) {
                for (Draft.TeamDraft t : r.teams) {
                    if (t != null) {
                        t.setMembers(null);
                    }
                }
            }
            if (merged.sportType == null && r.sportType != null && r.sportType.getValue() != null) {
                merged.sportType = r.sportType;
            }
            if (merged.participantType == null && r.participantType != null && r.participantType.getValue() != null) {
                merged.participantType = r.participantType;
            }
            if (merged.tournament == null) {
                merged.tournament = new Draft.TournamentBlock();
            }
            if (merged.tournament.getName() == null && r.tournament != null
                    && r.tournament.getName() != null && r.tournament.getName().getValue() != null) {
                merged.tournament.setName(r.tournament.getName());
            }
            if (merged.tournament.getLocation() == null && r.tournament != null
                    && r.tournament.getLocation() != null && r.tournament.getLocation().getValue() != null) {
                merged.tournament.setLocation(r.tournament.getLocation());
            }
            if (r.divisions != null) {
                for (Draft.DivisionDraft d : r.divisions) {
                    mergeDivision(part, d, divisions, divisionIndex, failures, dedupSuppressed);
                }
            }
            if (r.teams != null) {
                for (Draft.TeamDraft t : r.teams) {
                    mergeTeam(part, t, teams, teamIndex, failures, dedupSuppressed);
                }
            }
            if (merged.drawMode == null && r.drawMode != null && r.drawMode.getValue() != null) {
                merged.drawMode = r.drawMode;
            }
            // 审查 W1：空 groups（value=[]）不算「给出」，防多片空值触发误清空+噪声 failure
            if (r.groups != null && r.groups.getValue() != null && !r.groups.getValue().isEmpty()) {
                groupsGiven++;
                if (merged.groups == null) {
                    merged.groups = r.groups;
                    groupsAligned = prefixAligned && !teams.isEmpty();
                }
            }
        }
        if (merged.tournament != null && merged.tournament.getName() == null
                && merged.tournament.getLocation() == null) {
            merged.tournament = null;
        }
        merged.divisions = divisions.isEmpty() ? null : divisions;
        merged.teams = teams.isEmpty() ? null : teams;
        // Batch B W10（审查 B1 补全）：多片各自给 groups，或仅非前缀片给 groups 时，
        // 片内下标无法全局对齐（下标只在该片 teams 内成立）⇒ 不能取任一片值（会静默错排），清空并要求人工重排。
        if (groupsGiven > 1 || (groupsGiven == 1 && !groupsAligned)) {
            merged.groups = null;
            failures.add("勘探分片分组明细片内下标无法全局对齐（多片各自给出或仅非首片给出），已清空 groups，请人工重排分组");
        }
        logMetadataConflicts(parts, divisions.size(), teams.size(), failures);
        return merged;
    }

    /**
     * 分片间元信息冲突留痕：既记日志，也把「必须告知用户」的形态冲突持久化入 failures。
     *
     * <p>根因①最小诚实步（Spec 实施方案 line238）：participantType 多值 ⇒ 落
     * {@code extractionFailures} 且 participantType 置信降 low（由 {@link ExtractionOrchestrator#reconDowngrades} 接续），
     * 把静默错变可见错；其余元信息仍只 WARN（首个非 null 胜出是既定口径）。</p>
     */
    private static void logMetadataConflicts(List<ExtractionOrchestrator.ReconPart> parts, int divisionCount, int teamCount,
                                             List<String> failures) {
        Set<String> sportTypes = new HashSet<>();
        // TreeSet：participantTypes 会拼进持久化 failure 文案，HashSet 迭代序不确定 ⇒ 落盘字符串抖动（审查 W7）
        Set<String> participantTypes = new TreeSet<>();
        Set<String> names = new HashSet<>();
        Set<String> locations = new HashSet<>();
        Set<String> drawModes = new HashSet<>();
        int groupsGiven = 0;
        for (ExtractionOrchestrator.ReconPart part : parts) {
            SegmentJson.ReconResponse r = part.response();
            if (r == null) {
                continue;
            }
            addIfPresent(sportTypes, ExtractionOrchestrator.wrappedValue(r.sportType));
            addIfPresent(participantTypes, ExtractionOrchestrator.wrappedValue(r.participantType));
            if (r.tournament != null) {
                addIfPresent(names, ExtractionOrchestrator.wrappedValue(r.tournament.getName()));
                addIfPresent(locations, ExtractionOrchestrator.wrappedValue(r.tournament.getLocation()));
            }
            addIfPresent(drawModes, ExtractionOrchestrator.wrappedValue(r.drawMode));
            if (r.groups != null && ExtractionOrchestrator.wrappedValue(r.groups) != null && !ExtractionOrchestrator.wrappedValue(r.groups).isEmpty()) {
                groupsGiven++;
            }
        }
        if (sportTypes.size() > 1) {
            ExtractionOrchestrator.log.warn("勘探分片对 sportType 给出不同值 {}，已按首个非 null 生效，请人工确认", sportTypes);
        }
        if (participantTypes.size() > 1) {
            ExtractionOrchestrator.log.warn("勘探分片对 participantType 给出不同值 {}，已按首个非 null 生效，participantType 置信降 low，请人工确认",
                    participantTypes);
            if (failures != null) {
                failures.add(ExtractionOrchestrator.PARTICIPANT_TYPE_CONFLICT_PREFIX + " " + participantTypes
                        + "，已按首个非 null 生效，participantType 置信降 low，请人工确认参赛类型");
            }
        }
        if (names.size() > 1) {
            ExtractionOrchestrator.log.warn("勘探分片对赛事名称给出不同值 {}，已按首个非 null 生效", names);
        }
        if (locations.size() > 1) {
            ExtractionOrchestrator.log.warn("勘探分片对比赛地点给出不同值 {}，已按首个非 null 生效", locations);
        }
        if (drawModes.size() > 1) {
            ExtractionOrchestrator.log.warn("勘探分片对 drawMode 给出不同值 {}，已按首个非 null 生效，请人工确认分组口径", drawModes);
        }
        if (groupsGiven > 1 && teamCount > 0) {
            ExtractionOrchestrator.log.warn("多个勘探分片各自给出 groups（下标仅在本片 teams 内成立），已清空并要求人工重排；"
                    + "全局队伍数={}，请核对分组是否需人工调整", teamCount);
        }
    }

    /** 由 recon failures 推导需降级的路径集合（当前只有形态冲突 ⇒ participantType 降 low） */
    static Set<String> reconDowngrades(List<String> failures) {
        Set<String> out = new HashSet<>();
        if (failures != null) {
            for (String f : failures) {
                if (f != null && f.startsWith(ExtractionOrchestrator.PARTICIPANT_TYPE_CONFLICT_PREFIX)) {
                    out.add("participantType");
                    break;
                }
            }
        }
        return out;
    }

    private static void addIfPresent(Set<String> sink, Object value) {
        if (value != null) {
            sink.add(String.valueOf(value));
        }
    }

    /** 审查 W6/N3：裁剪 recon 产物中的非骨架字段（名册/规则/用户操作字段非 recon 契约，防越权输出混入 draft） */
    static void stripNonSkeletonFields(SegmentJson.ReconResponse recon) {
        if (recon == null) {
            return;
        }
        if (recon.divisions != null) {
            for (Draft.DivisionDraft d : recon.divisions) {
                if (d != null) {
                    d.setPlayers(null);
                    d.setRuleMapping(null);
                    d.setExcluded(null);
                }
            }
        }
        if (recon.teams != null) {
            for (Draft.TeamDraft t : recon.teams) {
                if (t != null) {
                    t.setMembers(null);
                }
            }
        }
    }

    private static void mergeDivision(ExtractionOrchestrator.ReconPart part, Draft.DivisionDraft d,
                                      List<Draft.DivisionDraft> out, Map<String, Integer> index,
                                      List<String> failures, Set<String> dedupSuppressed) {
        if (d == null) {
            return;
        }
        String name = ExtractionOrchestrator.wrappedValue(d.getName());
        String normalized = ExtractionOrchestrator.normalize(name == null ? "" : name);
        if (!normalized.isEmpty()) {
            Integer existing = index.get(normalized);
            if (existing != null) {
                Draft.DivisionDraft prev = out.get(existing);
                mergeDivisionFields(prev, d, name, failures);
                if (!inOverlapWindow(part, ExtractionOrchestrator.evidenceQuote(d.getName(), name))) {
                    failures.add("勘探分片同名组别「" + name + "」出现在非重叠区，已按消歧全名合并，请核对");
                    dedupSuppressed.add(normalized);
                }
                return;
            }
            index.put(normalized, out.size());
        }
        out.add(d);
    }

    private static void mergeTeam(ExtractionOrchestrator.ReconPart part, Draft.TeamDraft t,
                                  List<Draft.TeamDraft> out, Map<String, Integer> index,
                                  List<String> failures, Set<String> dedupSuppressed) {
        if (t == null) {
            return;
        }
        String name = ExtractionOrchestrator.wrappedValue(t.getName());
        String normalized = ExtractionOrchestrator.normalize(name == null ? "" : name);
        if (!normalized.isEmpty()) {
            Integer existing = index.get(normalized);
            if (existing != null) {
                Draft.TeamDraft prev = out.get(existing);
                mergeTeamFields(prev, t, name, failures);
                if (!inOverlapWindow(part, ExtractionOrchestrator.evidenceQuote(t.getName(), name))) {
                    failures.add("勘探分片同名队伍「" + name + "」出现在非重叠区，已按消歧全名合并，请核对");
                    dedupSuppressed.add(normalized);
                }
                return;
            }
            index.put(normalized, out.size());
        }
        out.add(t);
    }

    /** Batch B W1：重叠区命中同名的组别，合并后片非 null 字段（不整条丢弃） */
    private static void mergeDivisionFields(Draft.DivisionDraft prev, Draft.DivisionDraft later,
                                            String name, List<String> failures) {
        mergeWrappedField("组别", name, "name", prev.getName(), later.getName(), prev::setName, failures);
        mergeWrappedField("组别", name, "playerCount", prev.getPlayerCount(), later.getPlayerCount(), prev::setPlayerCount, failures);
        mergeWrappedField("组别", name, "drawMode", prev.getDrawMode(), later.getDrawMode(), prev::setDrawMode, failures);
        mergeWrappedField("组别", name, "groups", prev.getGroups(), later.getGroups(), prev::setGroups, failures);
    }

    /** Batch B W1：重叠区命中同名的队伍，合并后片非 null 字段（不整条丢弃） */
    private static void mergeTeamFields(Draft.TeamDraft prev, Draft.TeamDraft later,
                                        String name, List<String> failures) {
        mergeWrappedField("队伍", name, "name", prev.getName(), later.getName(), prev::setName, failures);
        mergeWrappedField("队伍", name, "seed", prev.getSeed(), later.getSeed(), prev::setSeed, failures);
    }

    /**
     * 字段级补齐：后片非 null 且先片为 null（含整个 Wrapped 缺失）⇒ 补入（含 evidence）；
     * 两侧均非 null 且不等 ⇒ 保留先出现值并记 failure（同名字段冲突需人工核对）。
     */
    private static <T> void mergeWrappedField(String kind, String entityName, String field,
                                              Draft.Wrapped<T> prev, Draft.Wrapped<T> later,
                                              Consumer<Draft.Wrapped<T>> setter,
                                              List<String> failures) {
        if (later == null || later.getValue() == null) {
            return;
        }
        if (prev == null) {
            setter.accept(later);
            return;
        }
        if (prev.getValue() == null) {
            prev.setValue(later.getValue());
            if (prev.getEvidence() == null || prev.getEvidence().isEmpty()) {
                prev.setEvidence(later.getEvidence());
            }
            return;
        }
        // 审查 W2：去重键已经 normalize 相等 ⇒ name 的 raw 差异（空白/全半角）不构成冲突，跳过防假阳性
        if (!"name".equals(field) && !EntityResolver.sameValue(prev.getValue(), later.getValue())) {
            failures.add("重叠区同名" + kind + "「" + entityName + "」字段 " + field
                    + " 不一致（保留先出现的值），请核对");
        }
    }

    /** 实体锚点是否落在本片与上一片重叠的开头行窗口内（用于判定「重叠重复」而非真实同名） */
    private static boolean inOverlapWindow(ExtractionOrchestrator.ReconPart part, String probe) {
        int overlap = part.chunk().overlapLines();
        if (overlap <= 0) {
            return false;
        }
        String p = ExtractionOrchestrator.normalize(probe == null ? "" : probe);
        if (p.isEmpty()) {
            return false;
        }
        List<String> lines = part.chunk().lines();
        int limit = Math.min(overlap, lines.size());
        for (int i = 0; i < limit; i++) {
            if (ExtractionOrchestrator.normalize(lines.get(i)).contains(p)) {
                return true;
            }
        }
        return false;
    }

    /** 骨架各组 playerCount 的观测串（仅日志；组名不是个人信息） */
    static String divisionPlayerCounts(List<Draft.DivisionDraft> divisions) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < divisions.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            Draft.DivisionDraft d = divisions.get(i);
            sb.append(i).append(':').append(EntityResolver.displayName(d.getName())).append('=');
            Integer pc = ExtractionOrchestrator.wrappedValue(d.getPlayerCount());
            sb.append(pc == null ? "null" : pc);
        }
        return sb.append(']').toString();
    }
}
