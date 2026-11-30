package com.scoring.backend.service.tournamentimport;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 复核页人工录入字段（manualFields）的白名单、值一致性校验、生效草稿改写与持久化结构。
 *
 * <p>落库位置：草稿表 manual_fields_json 单独一列（V34）。draft_json 存的仍是"生效草稿"
 * （一份合法的中间 Schema，人工值已写入），所以 submit / 详情 / eval 等既有读取点零改动。
 * 元数据结构：{ "&lt;canonical path&gt;": { "value": 生效值, "original": 首次人工编辑前的整份 wrapper 或裸数组 } }。</p>
 *
 * <p>canonical path 与 crossCheck.disagreements[].path 同形（divisions[0].players[2].name、
 * teams[1].members[3].jerseyNumber）。行被删除或移动后由复核页负责同步路径，服务端只认草稿里真实
 * 存在的路径：越权路径、越界下标、类型不符、值与草稿不一致、original 验真不过，一律 400。</p>
 *
 * <p>人工字段一律不携带原文证据：{@link #applyAndMerge} 把生效 wrapper 统一改写成
 * {value, confidence: value==null?null:'high', evidence: []}，客户端塞进来的 evidence 直接丢弃。
 * value=null 表示人工清除（业务校验照旧，缺必填仍阻断）。original 只用于留档展示，以及把该字段
 * 编辑前的出处继续借给未改动的子字段，绝不参与值校验与转换。</p>
 */
public final class ManualFields {

    /** 白名单字段 value 的类型口径（与草稿中该路径 value 的实际类型一致） */
    public enum ValueKind {

        STRING("字符串"),
        INTEGER("整数"),
        BOOLEAN("布尔"),
        STRING_ARRAY("字符串数组");

        private final String label;

        ValueKind(String label) {
            this.label = label;
        }

        String label() {
            return label;
        }
    }

    /**
     * 一条人工记录。
     *
     * @param value            生效值（必须与草稿同值）
     * @param original         首次人工编辑前的整份 wrapper / 裸数组，null = 无快照
     * @param originalProvided 请求条目里是否显式出现 original 键：显式 null = 声明"新条目、无快照"，
     *                         缺省 = 要求服务端按旧路径推定。两者语义不同（删/移后下标复用时靠它区分）
     */
    public record Entry(JsonNode value, JsonNode original, boolean originalProvided) {
    }

    /** 容器路径中的一步：字段名 + 是否为集合层（集合层带一个具体下标） */
    public record Step(String field, boolean collection) {
    }

    /** 白名单路径解析出的落点：容器步骤序列 + 末级字段（不含下标，下标在 indexes 里按集合层顺序给出） */
    public record Target(List<Step> steps, List<Integer> indexes, String leafField,
                         boolean wrapped, ValueKind kind) {
    }

    private record Rule(Pattern pattern, List<Step> steps, String leafField, boolean wrapped, ValueKind kind) {
    }

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private static final List<Step> TOURNAMENT = List.of(field("tournament"));
    private static final List<Step> PLAYERS = List.of(collection("divisions"), collection("players"));
    private static final List<Step> TEAM = List.of(collection("teams"));
    private static final List<Step> TEAM_MEMBERS = List.of(collection("teams"), collection("members"));

    /** 人工录入白名单（唯一放开入口；新增字段须产品确认后在此登记） */
    private static final List<Rule> RULES = List.of(
            new Rule(Pattern.compile("tournament\\.name"), TOURNAMENT, "name", true, ValueKind.STRING),
            new Rule(Pattern.compile("tournament\\.location"), TOURNAMENT, "location", true, ValueKind.STRING),
            new Rule(Pattern.compile("divisions\\[(\\d+)]\\.players\\[(\\d+)]\\.name"),
                    PLAYERS, "name", true, ValueKind.STRING),
            new Rule(Pattern.compile("divisions\\[(\\d+)]\\.players\\[(\\d+)]\\.seed"),
                    PLAYERS, "seed", true, ValueKind.INTEGER),
            new Rule(Pattern.compile("divisions\\[(\\d+)]\\.players\\[(\\d+)]\\.members"),
                    PLAYERS, "members", false, ValueKind.STRING_ARRAY),
            new Rule(Pattern.compile("teams\\[(\\d+)]\\.name"), TEAM, "name", true, ValueKind.STRING),
            new Rule(Pattern.compile("teams\\[(\\d+)]\\.seed"), TEAM, "seed", true, ValueKind.INTEGER),
            new Rule(Pattern.compile("teams\\[(\\d+)]\\.members\\[(\\d+)]\\.name"),
                    TEAM_MEMBERS, "name", true, ValueKind.STRING),
            new Rule(Pattern.compile("teams\\[(\\d+)]\\.members\\[(\\d+)]\\.jerseyNumber"),
                    TEAM_MEMBERS, "jerseyNumber", true, ValueKind.INTEGER),
            new Rule(Pattern.compile("teams\\[(\\d+)]\\.members\\[(\\d+)]\\.captain"),
                    TEAM_MEMBERS, "captain", true, ValueKind.BOOLEAN),
            new Rule(Pattern.compile("teams\\[(\\d+)]\\.members\\[(\\d+)]\\.libero"),
                    TEAM_MEMBERS, "libero", true, ValueKind.BOOLEAN));

    private static Step field(String name) {
        return new Step(name, false);
    }

    private static Step collection(String name) {
        return new Step(name, true);
    }

    private ManualFields() {
    }

    /** 白名单路径 → 落点；不在白名单内返回 empty */
    public static Optional<Target> target(String path) {
        if (path == null) {
            return Optional.empty();
        }
        for (Rule rule : RULES) {
            Matcher matcher = rule.pattern().matcher(path);
            if (!matcher.matches()) {
                continue;
            }
            List<Integer> indexes = new ArrayList<>(matcher.groupCount());
            for (int i = 1; i <= matcher.groupCount(); i++) {
                indexes.add(Integer.parseInt(matcher.group(i)));
            }
            return Optional.of(new Target(rule.steps(), indexes, rule.leafField(),
                    rule.wrapped(), rule.kind()));
        }
        return Optional.empty();
    }

    /**
     * 解析并校验人工字段声明：键必须是白名单路径；条目只允许 value / original 两个键
     * （多余键即伪造出处，直接拒绝）；value 键必须存在且类型与该路径一致。
     *
     * @return 保序可变 map；入参 null / 缺省时返回空 map
     */
    public static Map<String, Entry> parse(JsonNode manualFieldsNode) {
        if (manualFieldsNode == null || manualFieldsNode.isNull()) {
            return new LinkedHashMap<>();
        }
        if (!manualFieldsNode.isObject()) {
            throw new IllegalArgumentException("manualFields 必须是 JSON 对象");
        }
        Map<String, Entry> entries = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> fields = manualFieldsNode.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            String path = field.getKey();
            Target target = target(path).orElseThrow(() -> new IllegalArgumentException(
                    "manualFields 路径不在人工录入白名单内：" + path));
            JsonNode entry = field.getValue();
            if (entry == null || !entry.isObject()) {
                throw new IllegalArgumentException("manualFields." + path + " 必须是 { value, original? } 对象");
            }
            Set<String> unknownKeys = new LinkedHashSet<>();
            entry.fieldNames().forEachRemaining(unknownKeys::add);
            unknownKeys.remove("value");
            unknownKeys.remove("original");
            if (!unknownKeys.isEmpty()) {
                throw new IllegalArgumentException("manualFields." + path
                        + " 含未知键（仅支持 value/original，人工字段不得携带原文证据）：" + unknownKeys);
            }
            if (!entry.has("value")) {
                throw new IllegalArgumentException("manualFields." + path + " 缺少 value 键（清空请显式传 value:null）");
            }
            JsonNode value = entry.get("value");
            checkValueKind(path, target.kind(), value);
            // 显式 null 与缺键语义不同：JSON null 归一成"无快照"，缺键由 originalProvided 表达
            JsonNode original = entry.get("original");
            entries.put(path, new Entry(value, original == null || original.isNull() ? null : original,
                    entry.has("original")));
        }
        return entries;
    }

    /**
     * 生效草稿改写 + 元数据合并（envelope 保存入口）。
     *
     * <p>逐条先比对 incoming.value 与草稿同路径的值（不一致即 400，杜绝"声明人工却往草稿里塞另一个值"），
     * 再把该路径改写成规范人工 wrapper / 裸数组。</p>
     *
     * <p>original 归属（防删/移后下标复用串到别的行）：</p>
     * <ol>
     *   <li>显式带 original：null 即按新条目登记（清空快照）；非 null 必须能在服务端历史里验真
     *       —— 与上次人工元数据的某条 original 相同，或与上次草稿中同类型字段（同容器路径、任意下标）
     *       的末级节点相同，否则 400，绝不采信客户端凭空写的引文。唯一的容许偏差是 confidence
     *       （复核页点选确认会就地改它），此时留档取服务端历史那份，把置信度还原成抽取时的值。</li>
     *   <li>未带 original 且该路径已登记：值未变即沿用锁定的首次快照；值变了说明"人工又改一次"与
     *       "上游行被删/移、下标被复用"不可区分，一律 400 要求前端显式重述 original。</li>
     *   <li>未带 original 且是新路径：按该路径从上次持久化草稿推定（服务端自己的数据，可信）。</li>
     * </ol>
     *
     * @param draftRoot       本次提交的草稿，就地改写人工路径
     * @param incoming        本次声明的人工字段（声明集合即最终集合：未列出的路径视为不再人工）
     * @param stored          上次持久化的人工字段元数据
     * @param storedDraftRoot 上次持久化的草稿 JSON（新路径推定 + original 验真依据），可为 null
     * @return 合并后的元数据（保序，随本次保存落库）
     */
    public static Map<String, Entry> applyAndMerge(ObjectNode draftRoot, Map<String, Entry> incoming,
                                                   Map<String, Entry> stored, JsonNode storedDraftRoot) {
        List<JsonNode> storedOriginals = new ArrayList<>();
        for (Entry entry : stored.values()) {
            if (entry.original() != null) {
                storedOriginals.add(entry.original());
            }
        }
        Map<String, Entry> merged = new LinkedHashMap<>();
        for (Map.Entry<String, Entry> field : incoming.entrySet()) {
            String path = field.getKey();
            Target target = target(path).orElseThrow(() -> new IllegalArgumentException(
                    "manualFields 路径不在人工录入白名单内：" + path));
            Entry entry = field.getValue();
            checkValueKind(path, target.kind(), entry.value());
            // 先做存在性 + 值一致校验并改写生效草稿，再定 original 归属
            applyLeaf(draftRoot, target, path, entry.value());
            merged.put(path, new Entry(entry.value(),
                    resolveOriginal(target, path, entry, stored.get(path), storedDraftRoot, storedOriginals), true));
        }
        return merged;
    }

    /**
     * 只比对不改写：旧契约（整份 raw Draft PUT）保存时，已登记的人工字段必须仍与草稿同值，
     * 否则说明调用方绕开 manualFields 改了人工值，一律 400。
     */
    public static void assertConsistent(JsonNode draftRoot, Map<String, Entry> entries) {
        for (Map.Entry<String, Entry> field : entries.entrySet()) {
            String path = field.getKey();
            Target target = target(path).orElseThrow(() -> new IllegalArgumentException(
                    "manualFields 路径不在人工录入白名单内：" + path));
            ObjectNode parent = requireParent(draftRoot, target, path);
            JsonNode current = parent.get(target.leafField());
            JsonNode currentValue = target.wrapped() ? (current == null ? null : current.get("value")) : current;
            requireSameValue(path, field.getValue().value(), currentValue);
        }
    }

    /** 元数据 → 落库 JSON（value / original 两键恒定输出，前端可直接渲染） */
    public static ObjectNode toJson(Map<String, Entry> entries) {
        ObjectNode root = NODES.objectNode();
        for (Map.Entry<String, Entry> field : entries.entrySet()) {
            ObjectNode entry = root.putObject(field.getKey());
            entry.set("value", nullSafe(field.getValue().value()).deepCopy());
            entry.set("original", nullSafe(field.getValue().original()).deepCopy());
        }
        return root;
    }

    // ---------- 生效草稿改写 ----------

    /** 把草稿该路径改写成规范人工形态（调用前必须已确认值一致） */
    private static void applyLeaf(ObjectNode draftRoot, Target target, String path, JsonNode value) {
        ObjectNode parent = requireParent(draftRoot, target, path);
        JsonNode current = parent.get(target.leafField());
        JsonNode currentValue = target.wrapped()
                ? (current == null || current.isNull() ? null : current.get("value"))
                : current;
        requireSameValue(path, value, currentValue);

        if (!target.wrapped()) {
            // 双打 members 是裸数组（Schema §5.2），不套 wrapper
            parent.set(target.leafField(), nullSafe(value).deepCopy());
            return;
        }
        ObjectNode wrapper = NODES.objectNode();
        wrapper.set("value", nullSafe(value).deepCopy());
        wrapper.put("confidence", value == null || value.isNull() ? null : "high");
        wrapper.putArray("evidence");
        parent.set(target.leafField(), wrapper);
    }

    /** 首次编辑前快照归属判定（规则见 {@link #applyAndMerge}） */
    private static JsonNode resolveOriginal(Target target, String path, Entry incoming, Entry storedEntry,
                                            JsonNode storedDraftRoot, List<JsonNode> storedOriginals) {
        if (incoming.originalProvided()) {
            JsonNode provided = incoming.original();
            if (provided == null) {
                return null;
            }
            if (storedEntry != null && sameNode(storedEntry.original(), provided)) {
                return provided;
            }
            JsonNode known = attestedOriginal(provided, target, storedDraftRoot, storedOriginals);
            if (known != null) {
                return known;
            }
            throw new IllegalArgumentException("manualFields." + path
                    + " 的 original 与上次草稿的同类字段、上次人工登记都不一致（值与出处必须原样，只容许 confidence "
                    + "因复核页点选确认而变化），不予采信：" + describe(provided));
        }
        if (storedEntry != null) {
            if (!sameNode(storedEntry.value(), incoming.value())) {
                throw new IllegalArgumentException("manualFields." + path
                        + " 的值已变更但未提交 original：若该行是删除/移动后复用了下标，"
                        + "请显式带上该行的 original（新增行请显式 original:null）");
            }
            return storedEntry.original();
        }
        return leafNode(storedDraftRoot, target);
    }

    /**
     * 验真：候选范围是上次人工登记的任一 original 与上次草稿中同类型字段的任意下标节点。
     *
     * <p>整份相同直接采信。只允许一处偏差：复核页"点选确认"会把包装字段的 confidence 就地由 low
     * 改成 high（值与 evidence 逐字不动），而此时自动保存还没落库，前端手上的 original 就会带
     * 一个"更新过的 confidence"。这种偏差可以采信，但**留档一律取服务端历史那份**，把 confidence
     * 还原成抽取时的真实值，避免确认动作伪装成原始记录。value / evidence / 其他任何键有差异都不采信。</p>
     *
     * @return 采信的历史节点（可能不是 provided 本身）；不采信返回 null
     */
    private static JsonNode attestedOriginal(JsonNode provided, Target target,
                                             JsonNode storedDraftRoot, List<JsonNode> storedOriginals) {
        List<JsonNode> candidates = new ArrayList<>(storedOriginals);
        if (storedDraftRoot != null && storedDraftRoot.isObject()) {
            candidates.addAll(sameKindLeaves(storedDraftRoot, target));
        }
        for (JsonNode known : candidates) {
            if (sameNode(known, provided)) {
                return provided;
            }
        }
        for (JsonNode known : candidates) {
            if (sameExceptConfidence(provided, known)) {
                return known.deepCopy();
            }
        }
        return null;
    }

    /** 除 confidence 外逐字相同（含缺少 confidence 键的情形）；裸数组等非对象节点不适用 */
    private static boolean sameExceptConfidence(JsonNode provided, JsonNode known) {
        if (provided == null || known == null || !provided.isObject() || !known.isObject()) {
            return false;
        }
        return withoutConfidence(provided).equals(withoutConfidence(known));
    }

    private static JsonNode withoutConfidence(JsonNode node) {
        ObjectNode copy = node.deepCopy();
        copy.remove("confidence");
        return copy;
    }

    /** 同一容器路径下所有下标组合的末级节点（original 验真范围，不跨字段类型） */
    private static List<JsonNode> sameKindLeaves(JsonNode root, Target target) {
        List<JsonNode> leaves = new ArrayList<>();
        collectLeaves(root, target.steps(), 0, target.leafField(), leaves);
        return leaves;
    }

    private static void collectLeaves(JsonNode node, List<Step> steps, int level,
                                      String leafField, List<JsonNode> out) {
        if (node == null) {
            return;
        }
        if (level == steps.size()) {
            if (node.isObject()) {
                JsonNode leaf = node.get(leafField);
                if (leaf != null && !leaf.isNull()) {
                    out.add(leaf);
                }
            }
            return;
        }
        if (!node.isObject()) {
            return;
        }
        Step step = steps.get(level);
        JsonNode child = node.get(step.field());
        if (child == null) {
            return;
        }
        if (!step.collection()) {
            collectLeaves(child, steps, level + 1, leafField, out);
            return;
        }
        if (!child.isArray()) {
            return;
        }
        for (JsonNode element : child) {
            collectLeaves(element, steps, level + 1, leafField, out);
        }
    }

    // ---------- 路径遍历与值比对 ----------

    private static ObjectNode requireParent(JsonNode draftRoot, Target target, String path) {
        JsonNode parent = findParent(draftRoot, target);
        if (parent == null) {
            throw new IllegalArgumentException("manualFields 路径在草稿中不存在：" + path
                    + "（删除或移动行后请先同步路径）");
        }
        return (ObjectNode) parent;
    }

    private static JsonNode findParent(JsonNode root, Target target) {
        JsonNode current = root;
        int indexCursor = 0;
        for (Step step : target.steps()) {
            if (current == null || !current.isObject()) {
                return null;
            }
            current = current.get(step.field());
            if (current == null) {
                return null;
            }
            if (step.collection()) {
                if (!current.isArray() || indexCursor >= target.indexes().size()) {
                    return null;
                }
                current = current.get(target.indexes().get(indexCursor++));
                if (current == null) {
                    return null;
                }
            }
        }
        return current != null && current.isObject() ? current : null;
    }

    /** 取末级节点原样（包装字段返回整份 wrapper，裸数组字段返回数组节点）；不存在返回 null */
    private static JsonNode leafNode(JsonNode draftRoot, Target target) {
        JsonNode parent = findParent(draftRoot, target);
        if (parent == null) {
            return null;
        }
        JsonNode leaf = parent.get(target.leafField());
        return leaf == null || leaf.isNull() ? null : leaf;
    }

    private static void requireSameValue(String path, JsonNode manual, JsonNode draftValue) {
        if (!sameNode(manual, draftValue)) {
            throw new IllegalArgumentException("manualFields." + path
                    + " 的 value 与草稿取值不一致（人工声明必须与草稿同值）："
                    + describe(nullSafe(manual)) + " vs 草稿 " + describe(nullSafe(draftValue)));
        }
    }

    private static void checkValueKind(String path, ValueKind kind, JsonNode value) {
        if (value == null || value.isNull()) {
            return;
        }
        boolean matched = switch (kind) {
            case STRING -> value.isTextual();
            case INTEGER -> value.isIntegralNumber();
            case BOOLEAN -> value.isBoolean();
            case STRING_ARRAY -> value.isArray() && containsOnlyText(value);
        };
        if (!matched) {
            throw new IllegalArgumentException("manualFields." + path + " 的 value 必须是" + kind.label()
                    + "或 null，当前为 " + describe(value));
        }
    }

    private static boolean containsOnlyText(JsonNode array) {
        for (JsonNode item : array) {
            if (item == null || !item.isTextual()) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameNode(JsonNode left, JsonNode right) {
        return nullSafe(left).equals(nullSafe(right));
    }

    private static JsonNode nullSafe(JsonNode node) {
        return node == null ? NullNode.instance : node;
    }

    /** 报错信息里的值摘要：超长截断，避免把整份名册回显 */
    private static String describe(JsonNode node) {
        String text = nullSafe(node).toString();
        if (text.length() > 40) {
            text = text.substring(0, 40) + "...";
        }
        return text;
    }
}
