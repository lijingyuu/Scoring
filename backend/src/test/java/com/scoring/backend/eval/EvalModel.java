package com.scoring.backend.eval;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 评测用的 draft / expected 统一中间模型。
 *
 * <p>两侧加载为同一形状（{@link Side}），差异只在 Slot 的 confidence 来源：
 * <ul>
 *   <li>expected 侧：Schema §9 同形投影，AI 抽取字段只留 .value，confidence 恒 "high"；</li>
 *   <li>draft 侧：包装对象 {value, confidence, evidence}，取 .value 与 .confidence。</li>
 * </ul>
 * 加载后两侧都会经 §8.1 默认值补齐（见 {@code DraftExpectedLoader#applyDefaults}），
 * 使比较语义等价于"最终转换产物 vs 人工期望"。
 *
 * <p>仅用 Jackson JsonNode 遍历实现，不依赖主代码——主代码暂无 tournamentimport 模型包
 * （将来若出现可直接替换本模型，接口保持 draft/expected → Side 即可）。
 */
public final class EvalModel {

    private EvalModel() {
    }

    /**
     * 抽取字段槽位。value=null 表示未抽到/未标注（§2 三态中的 null 态）。
     * draft 侧 confidence ∈ {"high","low",null}；expected 侧恒 "high"（评分只消费 draft 侧 confidence）。
     */
    public record Slot(JsonNode value, String confidence) {
        public static Slot of(JsonNode value, String confidence) {
            return new Slot(value, confidence);
        }

        /** 是否 high 置信（null/low 均视为"已被标记存疑"）。 */
        public boolean high() {
            return "high".equals(confidence);
        }
    }

    /** 一侧（expected 或 draft）的赛事全貌。 */
    public static final class Side {
        public Slot sportType;
        public Slot participantType;
        public Slot tournamentName;
        public Slot tournamentLocation;
        /** 形态 A：组别列表（按下标与另一侧配对）。 */
        public final List<DivisionSpec> divisions = new ArrayList<>();
        /** 形态 B：顶层队伍列表。 */
        public final List<TeamSpec> teams = new ArrayList<>();
        /** 形态 B：顶层 ruleMapping（打包为单个 DivisionSpec 的来源）。 */
        public RuleMappingSpec topRuleMapping;
        /** 形态 B：drawMode / groups（Schema 示例中位于顶层 ruleMapping 内，缺落时回退顶层字段）。 */
        public Slot topDrawMode;
        public Slot topGroups;
    }

    /** 形态 A 组别（§5.2）。 */
    public static final class DivisionSpec {
        public Slot name;
        public Slot playerCount;
        public Slot drawMode;
        public final List<PlayerSpec> players = new ArrayList<>();
        public RuleMappingSpec ruleMapping;
    }

    /** 个人赛参赛方（单打或双打组合；members 为原始字符串数组，不逐名包装，§5.2）。 */
    public static final class PlayerSpec {
        public Slot name;
        public Slot seed;
        /** 仅 playerCount=2 时存在；confidence 随组别批次（取 name 包装的 confidence）。 */
        public JsonNode members;
    }

    /** 形态 B 队伍（§5.3）。 */
    public static final class TeamSpec {
        public Slot name;
        public Slot seed;
        public final List<MemberSpec> members = new ArrayList<>();
    }

    /** 形态 B 队员（§5.3）。 */
    public static final class MemberSpec {
        public Slot name;
        public Slot jerseyNumber;
        public Slot libero;
        public Slot captain;
    }

    /** ruleMapping（§5.4/§6，形态 A 在组别内 / 形态 B 在顶层，结构相同）。 */
    public static final class RuleMappingSpec {
        public Slot tournamentType;
        public Slot knockoutSlots;
        public Slot knockoutRounds;
        public Slot qualifiersPerGroup;
        public Slot roundRobinRounds;
        public Slot rankingPriorities;
        public Slot thirdPlaceEnabled;
        public Slot drawMode;
        public Slot groups;
        /** 分轮规则整块，JSON 相等比较（confidence 共用 ruleMapping 级 evidence，无独立包装）。 */
        public JsonNode roundRules;
        /** RuleConfig 同形 7 子字段（§6.3）。 */
        public final Map<String, Slot> rule = new LinkedHashMap<>();
    }
}
