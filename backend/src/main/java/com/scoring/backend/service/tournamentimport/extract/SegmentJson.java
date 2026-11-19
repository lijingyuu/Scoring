package com.scoring.backend.service.tournamentimport.extract;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scoring.backend.service.tournamentimport.Draft;

import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * LLM 响应 DTO 与结构校验（package-private）。
 *
 * <p>三类任务的输出形状与 {@link Draft} 内嵌类型共享（Wrapped / RuleMappingDraft /
 * TeamMemberDraft / PlayerDraft），保证"模型输出 → 草稿装配"零改名翻译。
 * 校验失败抛 {@link IllegalArgumentException}（带中文错误说明），由编排器捕获后
 * 携带"上次输出 + 错误说明"重试 1 次（实施方案 §6 结构化输出策略）。</p>
 */
final class SegmentJson {

    static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private static final Set<String> LEGAL_STATUS = Set.of("OK", "NEAR_MATCH", "UNMAPPABLE");

    private SegmentJson() {
    }

    /** 解析 + 校验；失败抛 IllegalArgumentException（消息进重试上下文） */
    static <T> T parse(String raw, Class<T> type, Function<T, String> validator) {
        T value;
        try {
            value = MAPPER.readValue(raw, type);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("输出不是合法 JSON：" + e.getOriginalMessage());
        }
        if (value == null) {
            throw new IllegalArgumentException("输出为空对象");
        }
        String error = validator.apply(value);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        return value;
    }

    // ---------- a. 勘探响应 ----------

    static class ReconResponse {
        public Draft.Wrapped<Integer> sportType;
        public Draft.Wrapped<Integer> participantType;
        public Draft.TournamentBlock tournament;
        public List<Draft.DivisionDraft> divisions;
        public List<Draft.TeamDraft> teams;
        /** 顶层签表模式（形态 B 规范位置；形态 A 位于组别骨架内） */
        public Draft.Wrapped<String> drawMode;
        public Draft.Wrapped<List<List<Integer>>> groups;
    }

    static String validateRecon(ReconResponse r) {
        if (r.sportType == null || r.sportType.getValue() == null
                || (r.sportType.getValue() != 0 && r.sportType.getValue() != 1)) {
            return "sportType 缺失或非法（必须是 0 羽毛球 / 1 排球）";
        }
        if (r.participantType == null || r.participantType.getValue() == null
                || (r.participantType.getValue() != 0 && r.participantType.getValue() != 1)) {
            return "participantType 缺失或非法（必须是 0 个人赛 / 1 团体赛）";
        }
        if (r.tournament == null) {
            return "tournament 缺失";
        }
        return null;
    }

    /**
     * 分片勘探校验（长文档）：本片可能只含名单页，<b>元信息允许缺失</b>（prompt 明确
     * 「本片未见则 null」），只校验出现过的枚举值合法；合并后再取各片首个非 null。
     */
    static String validateReconChunk(ReconResponse r) {
        if (r.sportType != null && r.sportType.getValue() != null
                && r.sportType.getValue() != 0 && r.sportType.getValue() != 1) {
            return "sportType 非法（必须是 0 羽毛球 / 1 排球）";
        }
        if (r.participantType != null && r.participantType.getValue() != null
                && r.participantType.getValue() != 0 && r.participantType.getValue() != 1) {
            return "participantType 非法（必须是 0 个人赛 / 1 团体赛）";
        }
        return null;
    }

    // ---------- b. 规则映射响应（直接解析为 Draft.RuleMappingDraft） ----------

    static String validateRuleMapping(Draft.RuleMappingDraft rm) {
        if (rm.getStatus() == null || !LEGAL_STATUS.contains(rm.getStatus())) {
            return "status 缺失或非法（必须是 OK / NEAR_MATCH / UNMAPPABLE）";
        }
        if ("OK".equals(rm.getStatus())
                && (rm.getTournamentType() == null || rm.getTournamentType().getValue() == null
                || rm.getTournamentType().getValue() < 0 || rm.getTournamentType().getValue() > 2)) {
            return "status=OK 时 tournamentType 缺失或非法（0 纯淘汰 / 1 小组赛+淘汰 / 2 循环赛）";
        }
        return null;
    }

    // ---------- c. 名册响应 ----------

    /** 形态 B：队伍成员名单（成员为 TeamMemberDraft，含 jerseyNumber/libero/captain） */
    static class RosterFormB {
        public List<TeamEntry> teams;
    }

    static class TeamEntry {
        public String name;
        public List<Draft.TeamMemberDraft> members;
    }

    /** 形态 A：组别参赛方名单（参赛方为 PlayerDraft，含 seed 与双打 members） */
    static class RosterFormA {
        public List<DivisionEntry> divisions;
    }

    static class DivisionEntry {
        public String name;
        public List<Draft.PlayerDraft> players;
    }

    static String validateRosterFormA(RosterFormA r) {
        return validateRosterFormA(r, false);
    }

    /**
     * 名册响应结构校验（形态 A）。
     *
     * @param anonymousUnique <b>匿名唯一实体模式</b>（job18）：勘探骨架只有一个组别且文档通篇未给组别名，
     *                        名册 prompt 此时明确要求 {@code divisions[].name} 输出 null（不得编造名称），
     *                        故 null/空白实体名在该模式下<b>不是</b>结构错误（否则整段重试后转人工，
     *                        把「静默漏抽」换成「整段失败」）；空白名归一为 null，由 {@code mergeRoster}
     *                        按下标 0 落位。{@code false} ⇒ 命名路径，行为与本方法改造前逐字节一致。
     */
    static String validateRosterFormA(RosterFormA r, boolean anonymousUnique) {
        if (r.divisions == null) {
            r.divisions = List.of(); // 空片段（如规程散文）允许输出空名单
        }
        for (SegmentJson.DivisionEntry d : r.divisions) {
            if (d == null) {
                return "divisions[].name 缺失或为空（必须逐字照抄已知组别名）";
            }
            if (anonymousUnique) {
                if (d.name != null && d.name.isBlank()) {
                    d.name = null; // 匿名唯一：空白名与缺名同义，统一归 null
                }
            } else if (d.name == null || d.name.isBlank()) {
                return "divisions[].name 缺失或为空（必须逐字照抄已知组别名）";
            }
            if (d.players == null) {
                d.players = List.of();
            }
            for (Draft.PlayerDraft p : d.players) {
                if (p == null || p.getName() == null || p.getName().getValue() == null
                        || p.getName().getValue().isBlank()) {
                    return "players[].name 缺失或为空（参赛方姓名必须有值）";
                }
            }
        }
        return null;
    }

    static String validateRosterFormB(RosterFormB r) {
        return validateRosterFormB(r, false);
    }

    /**
     * 名册响应结构校验（形态 B）。{@code anonymousUnique} 语义同形态 A 的匿名唯一实体分支：
     * 仅在「骨架唯一实体且无名称」时放行 {@code teams[].name == null}（job18 单支匿名队伍），
     * 命名路径逐字节不变。
     */
    static String validateRosterFormB(RosterFormB r, boolean anonymousUnique) {
        if (r.teams == null) {
            r.teams = List.of(); // 空片段（如规程散文）允许输出空名单
        }
        for (SegmentJson.TeamEntry t : r.teams) {
            if (t == null) {
                return "teams[].name 缺失或为空（必须逐字照抄已知队名）";
            }
            if (anonymousUnique) {
                if (t.name != null && t.name.isBlank()) {
                    t.name = null; // 匿名唯一：空白队名与缺名同义，统一归 null
                }
            } else if (t.name == null || t.name.isBlank()) {
                return "teams[].name 缺失或为空（必须逐字照抄已知队名）";
            }
            if (t.members == null) {
                t.members = List.of();
            }
            for (Draft.TeamMemberDraft m : t.members) {
                if (m == null || m.getName() == null || m.getName().getValue() == null
                        || m.getName().getValue().isBlank()) {
                    return "members[].name 缺失或为空（队员姓名必须有值）";
                }
            }
        }
        return null;
    }
}
