package com.scoring.backend.service.tournamentimport;

import com.scoring.backend.domain.dto.CreateTournamentReq;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Draft → CreateTournamentReq 确定性转换器（《AI秩序册一键建赛-中间Schema-v1.0.md》§8）。
 *
 * <p>纯 Java：无 LLM / DB / Spring 依赖；只做结构展开与默认值归一，不做任何命名翻译（字段与
 * DTO/DivisionSpec 逐一同名）。转换前先跑 {@link DraftValidator}，存在 blocking ⇒
 * 抛 {@link ValidationBlockedException}（携带 ValidationResult）。本类不修改入参 draft
 * （rule / roundRules 一律深拷贝后再施加默认值与 forceFullGames 归一）。</p>
 *
 * <p>两形态互斥（Schema §1）：</p>
 * <ul>
 *   <li>形态 A（participantType=0，羽毛球个人赛）：req.divisions[] 展开；双打 members 原样透传；
 *       PlayerEntry 不含 captain/jerseyNumber/libero（DTO 无此字段）。</li>
 *   <li>形态 B（participantType=1，排球/羽毛球团体）：按旧扁平 payload 输出——顶层 teams +
 *       顶层 rule/roundRules/tournamentType/knockoutSlots/qualifiersPerGroup/roundRobinRounds/
 *       drawMode/groups，由创建工厂 legacyDivision（TournamentCreationFactory:268 附近）归一化为
 *       单个匿名"默认组别"。req.divisions 必须保持 null，否则工厂按"divisions 与顶层字段混用"拒绝。</li>
 * </ul>
 *
 * <p>drawMode/groups 双读（Schema §10.1）：规范位置（形态 A 组别级 / 形态 B 顶层）优先，
 * ruleMapping 内旧位置兜底；groups 仅在 drawMode="manual-groups" 时透传。</p>
 */
public class DraftConverter {

    public static final int SPORT_BADMINTON = 0;
    public static final int SPORT_VOLLEYBALL = 1;
    public static final int PARTICIPANT_INDIVIDUAL = 0;
    public static final int PARTICIPANT_TEAM = 1;

    /** 羽毛球团体模板（创建工厂 :397-411 口径）：1 苏迪曼（缺省）/ 2 接力（UNMAPPABLE，中止）/ 3 自定义多项 */
    public static final int TEAM_MATCH_TEMPLATE_SUDIRMAN_5 = 1;
    public static final int TEAM_MATCH_TEMPLATE_RELAY = 2;
    public static final int TEAM_MATCH_TEMPLATE_CUSTOM = 3;
    /** 排球路径固定 template=0（创建工厂 :724-732 ensureNoTeamMatchTemplate 语义：仅 0/null 可通过） */
    public static final int TEAM_MATCH_TEMPLATE_NONE = 0;

    private static final String MANUAL_GROUPS = "manual-groups";

    /** 复核页密码约束（创建工厂 :100/:1626-1631 同口径） */
    private static final Pattern PASSWORD_PATTERN = Pattern.compile("^\\d{8,}$");

    // §6.3 / 创建工厂:81-88 计分默认值
    private static final int DEFAULT_BEST_OF = 3;
    private static final int DEFAULT_GAMES_TO_WIN = 2;
    private static final int DEFAULT_POINTS_TO_WIN = 21;
    private static final boolean DEFAULT_ENABLE_DEUCE = true;
    private static final int DEFAULT_CAP_POINT = 30;
    private static final int DEFAULT_VOLLEYBALL_POINTS_TO_WIN = 25;
    private static final int DEFAULT_VOLLEYBALL_DECIDING_POINTS_TO_WIN = 15;
    private static final int DEFAULT_VOLLEYBALL_CAP_POINT = 99;

    private final DraftValidator validator;

    public DraftConverter(AnchoringTextProvider anchoring) {
        this(new DraftValidator(anchoring));
    }

    /**
     * 带人工录入白名单的构造：manualEvidenceBasis 键=人工字段 canonical path，值=该字段人工编辑前的
     * evidence（供未改的子字段继续借用作配对基准）。传 null / 空 map 等价于无人工字段。
     */
    public DraftConverter(AnchoringTextProvider anchoring,
                          java.util.Map<String, List<Draft.Evidence>> manualEvidenceBasis) {
        this(new DraftValidator(anchoring, manualEvidenceBasis));
    }

    public DraftConverter(DraftValidator validator) {
        this.validator = Objects.requireNonNull(validator, "validator");
    }

    /**
     * 转换入口：校验（blocking 即中止）→ 密码注入校验 → 按形态展开。
     * options 允许为 null（全部走缺省：template=1 苏迪曼、无密码、无 rankingTemplate）。
     */
    public CreateTournamentReq convert(Draft draft, SubmitOptions options) {
        ValidationResult result = validator.validate(draft);
        if (!result.isSubmittable()) {
            throw new ValidationBlockedException(result);
        }
        SubmitOptions opts = options == null ? new SubmitOptions() : options;
        validatePasswords(opts);

        CreateTournamentReq req = new CreateTournamentReq();
        req.setName(draft.getTournament().getName().getValue());
        req.setLocation(wrappedValue(draft.getTournament().getLocation()));
        req.setSportType(draft.getSportType().getValue());
        req.setParticipantType(draft.getParticipantType().getValue());

        if (draft.getParticipantType().getValue() == PARTICIPANT_TEAM) {
            convertFormB(draft, opts, req);
        } else {
            convertFormA(draft, opts, req);
        }

        // §8.4 提交时注入（绝不进 Draft）
        req.setRefereePassword(opts.refereePassword);
        req.setAdminRefereePassword(opts.adminRefereePassword);
        return req;
    }

    // ---------- 形态 A（§8.2：divisions[] 展开） ----------

    private void convertFormA(Draft draft, SubmitOptions opts, CreateTournamentReq req) {
        if (opts.teamMatchTemplate != null) {
            throw new IllegalArgumentException(
                    "teamMatchTemplate 仅适用于羽毛球团体赛（形态 B），个人赛不得传入：" + opts.teamMatchTemplate);
        }
        // §8.2：形态 A 组别的 rankingTemplate / thirdPlaceRule / knockoutSlotOrder 恒省略
        //（SubmitOptions.rankingTemplate 即便提供也不注入——top-level 载荷会触发工厂"不可混用"拒绝）
        List<CreateTournamentReq.DivisionSpec> specs = new ArrayList<>(draft.getDivisions().size());
        for (Draft.DivisionDraft div : draft.getDivisions()) {
            if (isExcluded(div)) {
                // Schema §5.2（2026-11-17 产品决策③）：excluded 组别不进 CreateTournamentReq；
                // 全部组别被排除的场景由校验器 all-divisions-excluded 前置阻断兜底，此处不可达
                continue;
            }
            specs.add(toDivisionSpec(div));
        }
        req.setDivisions(specs);
    }

    private CreateTournamentReq.DivisionSpec toDivisionSpec(Draft.DivisionDraft div) {
        CreateTournamentReq.DivisionSpec spec = new CreateTournamentReq.DivisionSpec();
        spec.setName(div.getName().getValue());
        Integer playerCount = valueOr(div.getPlayerCount(), 1); // §8.1 playerCount → 1
        spec.setPlayerCount(playerCount);
        boolean doubles = playerCount != null && playerCount == 2;

        List<CreateTournamentReq.PlayerEntry> players = new ArrayList<>();
        if (div.getPlayers() != null) {
            for (Draft.PlayerDraft p : div.getPlayers()) {
                CreateTournamentReq.PlayerEntry entry = new CreateTournamentReq.PlayerEntry();
                entry.setName(p.getName().getValue());
                entry.setSeed(wrappedValue(p.getSeed()));
                // 双打 members 原样透传（同一引用，后端再校验恰 2/不同名/不重复）；单打恒不带
                entry.setMembers(doubles ? p.getMembers() : null);
                players.add(entry);
            }
        }
        spec.setPlayers(players);
        applyRuleMapping(spec::setTournamentType, spec::setKnockoutSlots, spec::setKnockoutRounds,
                spec::setQualifiersPerGroup, spec::setRoundRobinRounds,
                spec::setDrawMode, spec::setGroups, spec::setRule, spec::setRoundRuleEnabled,
                spec::setRoundRules, spec::setThirdPlaceEnabled, spec::setRankingPriorities,
                div.getRuleMapping(), players.size(),
                wrappedValue(div.getDrawMode()), wrappedValue(div.getGroups()), false);
        return spec;
    }

    // ---------- 形态 B（§8.3：旧扁平 payload，工厂归一化为单匿名组别） ----------

    private void convertFormB(Draft draft, SubmitOptions opts, CreateTournamentReq req) {
        boolean volleyball = draft.getSportType().getValue() == SPORT_VOLLEYBALL;

        List<CreateTournamentReq.TeamEntry> teams = new ArrayList<>();
        if (draft.getTeams() != null) {
            for (Draft.TeamDraft t : draft.getTeams()) {
                teams.add(toTeamEntry(t, volleyball));
            }
        }
        req.setTeams(teams);

        // 赛制字段全部落在顶层，req.divisions 保持 null ⇒ 工厂走 legacyDivision 归一化单匿名组别
        applyRuleMapping(req::setTournamentType, req::setKnockoutSlots, req::setKnockoutRounds,
                req::setQualifiersPerGroup, req::setRoundRobinRounds,
                req::setDrawMode, req::setGroups, req::setRule, req::setRoundRuleEnabled,
                req::setRoundRules, req::setThirdPlaceEnabled, req::setRankingPriorities,
                draft.getRuleMapping(), teams.size(),
                wrappedValue(draft.getDrawMode()), wrappedValue(draft.getGroups()), volleyball);
        req.setRankingTemplate(opts.rankingTemplate); // 形态 B 允许注入（legacyDivision 打包进默认组别）

        if (volleyball) {
            req.setTeamMatchTemplate(TEAM_MATCH_TEMPLATE_NONE); // 排球恒 0，转换器固定
        } else {
            applyBadmintonTeamTemplate(opts, req);
        }
    }

    private CreateTournamentReq.TeamEntry toTeamEntry(Draft.TeamDraft t, boolean volleyball) {
        CreateTournamentReq.TeamEntry entry = new CreateTournamentReq.TeamEntry();
        entry.setName(t.getName().getValue());
        entry.setSeed(wrappedValue(t.getSeed()));
        List<CreateTournamentReq.TeamMemberEntry> members = new ArrayList<>();
        if (t.getMembers() != null) {
            for (Draft.TeamMemberDraft m : t.getMembers()) {
                CreateTournamentReq.TeamMemberEntry me = new CreateTournamentReq.TeamMemberEntry();
                me.setName(m.getName().getValue());
                // §8.3：号码/自由人仅排球；羽毛球形态恒省略（后端亦强制丢弃）
                me.setJerseyNumber(volleyball ? wrappedValue(m.getJerseyNumber()) : null);
                me.setLibero(volleyball ? Boolean.valueOf(Boolean.TRUE.equals(wrappedValue(m.getLibero()))) : null);
                me.setCaptain(Boolean.valueOf(Boolean.TRUE.equals(wrappedValue(m.getCaptain()))));
                members.add(me);
            }
        }
        entry.setMembers(members);
        return entry;
    }

    /** 羽毛球团体模板：缺省 1 苏迪曼；2 接力 ⇒ 中止（§6.2 UNMAPPABLE）；3 自定义多项带 customItems */
    private void applyBadmintonTeamTemplate(SubmitOptions opts, CreateTournamentReq req) {
        int template = opts.teamMatchTemplate == null ? TEAM_MATCH_TEMPLATE_SUDIRMAN_5 : opts.teamMatchTemplate;
        if (template == TEAM_MATCH_TEMPLATE_RELAY) {
            throw new RelayUnmappableException();
        }
        if (template != TEAM_MATCH_TEMPLATE_SUDIRMAN_5 && template != TEAM_MATCH_TEMPLATE_CUSTOM) {
            throw new IllegalArgumentException(
                    "teamMatchTemplate 仅支持 1（苏迪曼）/3（自定义多项），接力（2）已预置阻断：" + template);
        }
        req.setTeamMatchTemplate(template);
        if (template == TEAM_MATCH_TEMPLATE_CUSTOM) {
            req.setCustomItems(opts.customItems);
        }
    }

    // ---------- 规则映射公共展开（§5.4/§8.1，形态 A 落 DivisionSpec / 形态 B 落顶层） ----------

    private void applyRuleMapping(java.util.function.IntConsumer tournamentTypeSetter,
                                  java.util.function.Consumer<Integer> knockoutSlotsSetter,
                                  java.util.function.Consumer<Integer> knockoutRoundsSetter,
                                  java.util.function.Consumer<Integer> qualifiersSetter,
                                  java.util.function.Consumer<Integer> roundRobinRoundsSetter,
                                  java.util.function.Consumer<String> drawModeSetter,
                                  java.util.function.Consumer<List<List<Integer>>> groupsSetter,
                                  java.util.function.Consumer<CreateTournamentReq.RuleConfig> ruleSetter,
                                  java.util.function.Consumer<Boolean> roundRuleEnabledSetter,
                                  java.util.function.Consumer<List<CreateTournamentReq.RoundRuleConfig>> roundRulesSetter,
                                  java.util.function.Consumer<Boolean> thirdPlaceSetter,
                                  java.util.function.Consumer<List<String>> rankingPrioritiesSetter,
                                  Draft.RuleMappingDraft rm, int participants,
                                  String canonicalDrawMode, List<List<Integer>> canonicalGroups,
                                  boolean volleyball) {
        int type = effectiveTournamentType(rm);
        tournamentTypeSetter.accept(type);
        if (type == 1) {
            knockoutSlotsSetter.accept(valueOr(rm.getKnockoutSlots(), 8));       // §8.1 缺省 8
            qualifiersSetter.accept(valueOr(rm.getQualifiersPerGroup(), 2));     // §8.1 缺省 2
        } else if (type == 0) {
            Integer rounds = wrappedValue(rm.getKnockoutRounds());
            if (rounds == null && participants >= 2) {
                rounds = ceilLog2(participants); // §8.1：人数向上取 2 的幂（创建工厂:1474-1476 同口径）
            }
            knockoutRoundsSetter.accept(rounds);
        } else {
            roundRobinRoundsSetter.accept(valueOr(rm.getRoundRobinRounds(), 1)); // §8.1 缺省 1
        }

        // §10.1 双读：规范位置优先，ruleMapping 兜底
        String drawMode = canonicalDrawMode != null ? canonicalDrawMode
                : rm.getDrawMode() != null && rm.getDrawMode().getValue() != null
                ? rm.getDrawMode().getValue() : "auto"; // §8.1 缺省 auto
        drawModeSetter.accept(drawMode);
        if (MANUAL_GROUPS.equals(drawMode)) {
            List<List<Integer>> groups = canonicalGroups != null ? canonicalGroups
                    : rm.getGroups() != null ? rm.getGroups().getValue() : null;
            groupsSetter.accept(groups); // 仅 manual-groups 透传
        }

        ruleSetter.accept(normalizeRule(rm.getRule(), volleyball, true));
        List<CreateTournamentReq.RoundRuleConfig> roundRules = rm.getRoundRules();
        roundRuleEnabledSetter.accept(roundRules != null && !roundRules.isEmpty()); // §8.1 推导
        roundRulesSetter.accept(normalizeRoundRules(roundRules, volleyball));
        thirdPlaceSetter.accept(Boolean.TRUE.equals(wrappedValue(rm.getThirdPlaceEnabled()))); // null ⇒ false
        rankingPrioritiesSetter.accept(wrappedValue(rm.getRankingPriorities()));
    }

    /** §8.1：tournamentType 缺省 0（该字段 null 被校验器 §8.5.4 阻断，此处为防御兜底） */
    static int effectiveTournamentType(Draft.RuleMappingDraft rm) {
        Integer v = rm == null ? null : wrappedValue(rm.getTournamentType());
        return v == null ? 0 : v;
    }

    // ---------- rule 归一（§6.3 默认值 + §6.3 forceFullGames 前置归一） ----------

    /**
     * 深拷贝并施加运动默认值；forceFullGames 前置归一：
     * 仅（排球 ∧ bestOf=3 ∧ 小组赛作用域）保留 true，其余一律写 false——
     * 对应创建工厂 :1004-1008（非排球恒 false）、:986（排球仅 bestOf=3 允许 true）、:959-963（淘汰轮强制 false）。
     * 主规则视作基础（小组/整赛）作用域：groupScope=true。
     */
    private CreateTournamentReq.RuleConfig normalizeRule(CreateTournamentReq.RuleConfig src,
                                                         boolean volleyball, boolean groupScope) {
        CreateTournamentReq.RuleConfig out = new CreateTournamentReq.RuleConfig();
        out.setBestOf(src == null || src.getBestOf() == null ? DEFAULT_BEST_OF : src.getBestOf());
        out.setGamesToWin(src == null || src.getGamesToWin() == null ? DEFAULT_GAMES_TO_WIN : src.getGamesToWin());
        out.setPointsToWin(src == null || src.getPointsToWin() == null
                ? (volleyball ? DEFAULT_VOLLEYBALL_POINTS_TO_WIN : DEFAULT_POINTS_TO_WIN)
                : src.getPointsToWin());
        // 羽毛球不适用决定分（§6.3 羽毛球默认 null；创建工厂:1005 非排球忽略入参恒 null）：
        // 前置归一为 null，避免模型把 gamesToWin 误塞进该字段造成「草稿值≠落库值」
        Integer deciding;
        if (volleyball) {
            deciding = src == null || src.getDecidingPointsToWin() == null
                    ? DEFAULT_VOLLEYBALL_DECIDING_POINTS_TO_WIN : src.getDecidingPointsToWin();
        } else {
            deciding = null;
        }
        out.setDecidingPointsToWin(deciding);
        out.setEnableDeuce(src == null || src.getEnableDeuce() == null ? DEFAULT_ENABLE_DEUCE : src.getEnableDeuce());
        out.setCapPoint(src == null || src.getCapPoint() == null
                ? (volleyball ? DEFAULT_VOLLEYBALL_CAP_POINT : DEFAULT_CAP_POINT)
                : src.getCapPoint());
        boolean keepForceFullGames = volleyball
                && Integer.valueOf(DEFAULT_BEST_OF).equals(out.getBestOf())
                && groupScope
                && Boolean.TRUE.equals(src == null ? null : src.getForceFullGames());
        out.setForceFullGames(keepForceFullGames);
        return out;
    }

    /** roundRules 逐 scope 归一：作用域 (0,0) 才视为小组赛，淘汰轮 (1,N) 一律强制 false */
    private List<CreateTournamentReq.RoundRuleConfig> normalizeRoundRules(
            List<CreateTournamentReq.RoundRuleConfig> roundRules, boolean volleyball) {
        List<CreateTournamentReq.RoundRuleConfig> out = new ArrayList<>();
        if (roundRules == null) {
            return out;
        }
        for (CreateTournamentReq.RoundRuleConfig rr : roundRules) {
            CreateTournamentReq.RoundRuleConfig copy = new CreateTournamentReq.RoundRuleConfig();
            copy.setStageType(rr.getStageType());
            copy.setRoundNum(rr.getRoundNum());
            boolean groupScope = Integer.valueOf(0).equals(rr.getStageType())
                    && Integer.valueOf(0).equals(rr.getRoundNum());
            copy.setRule(normalizeRule(rr.getRule(), volleyball, groupScope));
            out.add(copy);
        }
        return out;
    }

    // ---------- 提交注入校验（§8.4） ----------

    private static void validatePasswords(SubmitOptions opts) {
        String referee = opts.refereePassword;
        String admin = opts.adminRefereePassword;
        if (referee != null && !PASSWORD_PATTERN.matcher(referee).matches()) {
            throw new IllegalArgumentException("refereePassword 必须为至少 8 位数字");
        }
        if (admin != null) {
            if (!PASSWORD_PATTERN.matcher(admin).matches()) {
                throw new IllegalArgumentException("adminRefereePassword 必须为至少 8 位数字");
            }
            if (referee == null) {
                throw new IllegalArgumentException("设置 adminRefereePassword 时必须同时设置 refereePassword");
            }
            if (admin.equals(referee)) {
                throw new IllegalArgumentException("adminRefereePassword 与 refereePassword 不得相同");
            }
        }
    }

    // ---------- 辅助 ----------

    /** Schema §5.2（2026-11-17 产品决策③）：用户勾选「该组别暂不导入」后的排除标记（缺省 null/false） */
    private static boolean isExcluded(Draft.DivisionDraft div) {
        return div != null && Boolean.TRUE.equals(div.getExcluded());
    }

    private static <T> T wrappedValue(Draft.Wrapped<T> w) {
        return w == null ? null : w.getValue();
    }

    private static <T> T valueOr(Draft.Wrapped<T> w, T defaultValue) {
        T v = wrappedValue(w);
        return v == null ? defaultValue : v;
    }

    /** 最小 r 使 2^r >= n（与 DraftValidator#ceilLog2 / 创建工厂容量推定同口径） */
    private static int ceilLog2(int n) {
        int r = 0;
        while ((1 << r) < n) {
            r++;
        }
        return r;
    }

    /**
     * 提交时注入的复核页字段（§8.4）——绝不进 Draft：密码明文不落 draft 库（MEDIUMTEXT 存 7 天），
     * teamMatchTemplate / customItems / rankingTemplate 由用户在复核页拍板。
     */
    public static class SubmitOptions {

        /** 执裁密码，选填；≥8 位数字 */
        private String refereePassword;

        /** 赛务编排密码，选填；必须同时设置 refereePassword 且两者不同 */
        private String adminRefereePassword;

        /** 羽毛球团体模板 1/2/3；2=接力 ⇒ 转换中止；缺省 1 苏迪曼；排球形态忽略（恒 0） */
        private Integer teamMatchTemplate;

        /** template=3 时的自定义多项子项（项数 3/5/7、类型 S/D/MS/WS/MD/WD/XD 由后端复验） */
        private List<CreateTournamentReq.CustomItemSpec> customItems;

        /** 排名模板，高级项可空；空 ⇒ 后端按运动/模板兜底 preset */
        private String rankingTemplate;

        public String getRefereePassword() { return refereePassword; }
        public void setRefereePassword(String refereePassword) { this.refereePassword = refereePassword; }

        public String getAdminRefereePassword() { return adminRefereePassword; }
        public void setAdminRefereePassword(String adminRefereePassword) { this.adminRefereePassword = adminRefereePassword; }

        public Integer getTeamMatchTemplate() { return teamMatchTemplate; }
        public void setTeamMatchTemplate(Integer teamMatchTemplate) { this.teamMatchTemplate = teamMatchTemplate; }

        public List<CreateTournamentReq.CustomItemSpec> getCustomItems() { return customItems; }
        public void setCustomItems(List<CreateTournamentReq.CustomItemSpec> customItems) { this.customItems = customItems; }

        public String getRankingTemplate() { return rankingTemplate; }
        public void setRankingTemplate(String rankingTemplate) { this.rankingTemplate = rankingTemplate; }
    }
}
