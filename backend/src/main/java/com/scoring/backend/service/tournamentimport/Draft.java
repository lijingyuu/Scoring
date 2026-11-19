package com.scoring.backend.service.tournamentimport;

import com.scoring.backend.domain.dto.CreateTournamentReq;

import java.util.List;

/**
 * AI 秩序册导入中间草稿 —— 《AI秩序册一键建赛-中间Schema-v1.0.md》（v1.0 冻结）的完整 Java 映射。
 *
 * <p>字段名与 Schema 逐一同名；AI 抽取字段统一为包装对象 {@link Wrapped}{code <T>}（value + confidence + evidence），
 * confidence 取值 "high" / "low" / null（String）。系统默认块（meta / crossCheck / stats）与
 * ruleMapping.status / unmappableReasons 为普通字段。rule / roundRules 直接复用
 * {@link CreateTournamentReq.RuleConfig} / {@link CreateTournamentReq.RoundRuleConfig}，
 * 与"转换器不做任何改名翻译"的下游约定一致。</p>
 *
 * <p>两形态互斥（Schema §1）：形态 A（participantType=0，羽毛球个人赛）使用 {@code divisions[]}，
 * 顶层 teams/ruleMapping 必须为 null；形态 B（participantType=1，排球/羽毛球团体）使用顶层
 * {@code teams[]} + 顶层 {@code ruleMapping}，divisions 必须为 null。</p>
 */
public class Draft {

    /** Schema 版本号，当前恒为 1；校验器只接受 ≤1（Schema §4） */
    private Integer schemaVersion;

    /** 解析层生成的文档元信息（系统默认，不参与抽取） */
    private Meta meta;

    /** 运动类型：0 羽毛球 / 1 排球（缺失即阻断） */
    private Wrapped<Integer> sportType;

    /** 参赛类型：0 个人 / 1 团体（决定名册形态，缺失即阻断；排球强制团体） */
    private Wrapped<Integer> participantType;

    /** 赛事名称/地点 */
    private TournamentBlock tournament;

    /** 名册形态 A：组别列表（1~16 个）；形态 B 必须为 null */
    private List<DivisionDraft> divisions;

    /** 名册形态 B：队伍列表（≥2 队）；形态 A 必须为 null */
    private List<TeamDraft> teams;

    /** 形态 B 的顶层规则映射（打包为单个 DivisionSpec）；形态 A 时位于 divisions[].ruleMapping */
    private RuleMappingDraft ruleMapping;

    /** 形态 B 顶层的签表模式（缺省 auto）；形态 A 时位于组别内 */
    private Wrapped<String> drawMode;

    /** 形态 B 顶层的手写分组（drawMode=manual-groups 时有效，元素=下标 0 基，组内顺序=座次） */
    private Wrapped<List<List<Integer>>> groups;

    /** 双模型分歧记录（系统默认） */
    private CrossCheck crossCheck;

    /** 计数（系统默认） */
    private Stats stats;

    /**
     * 抽取失败清单（系统块，Schema §5.5，2026-11-17 增补）：两次重试仍解析失败的段，
     * 每条为面向复核页的中文提示（如"解析失败段转人工补录：&lt;段标签&gt;"）；
     * 由抽取编排器写入、随草稿持久化，复核页展示"该段转人工补录"。
     */
    private List<String> extractionFailures;

    public Integer getSchemaVersion() { return schemaVersion; }
    public void setSchemaVersion(Integer schemaVersion) { this.schemaVersion = schemaVersion; }

    public Meta getMeta() { return meta; }
    public void setMeta(Meta meta) { this.meta = meta; }

    public Wrapped<Integer> getSportType() { return sportType; }
    public void setSportType(Wrapped<Integer> sportType) { this.sportType = sportType; }

    public Wrapped<Integer> getParticipantType() { return participantType; }
    public void setParticipantType(Wrapped<Integer> participantType) { this.participantType = participantType; }

    public TournamentBlock getTournament() { return tournament; }
    public void setTournament(TournamentBlock tournament) { this.tournament = tournament; }

    public List<DivisionDraft> getDivisions() { return divisions; }
    public void setDivisions(List<DivisionDraft> divisions) { this.divisions = divisions; }

    public List<TeamDraft> getTeams() { return teams; }
    public void setTeams(List<TeamDraft> teams) { this.teams = teams; }

    public RuleMappingDraft getRuleMapping() { return ruleMapping; }
    public void setRuleMapping(RuleMappingDraft ruleMapping) { this.ruleMapping = ruleMapping; }

    public Wrapped<String> getDrawMode() { return drawMode; }
    public void setDrawMode(Wrapped<String> drawMode) { this.drawMode = drawMode; }

    public Wrapped<List<List<Integer>>> getGroups() { return groups; }
    public void setGroups(Wrapped<List<List<Integer>>> groups) { this.groups = groups; }

    public CrossCheck getCrossCheck() { return crossCheck; }
    public void setCrossCheck(CrossCheck crossCheck) { this.crossCheck = crossCheck; }

    public Stats getStats() { return stats; }
    public void setStats(Stats stats) { this.stats = stats; }

    public List<String> getExtractionFailures() { return extractionFailures; }
    public void setExtractionFailures(List<String> extractionFailures) { this.extractionFailures = extractionFailures; }

    /** AI 抽取字段包装对象：{ value, confidence, evidence }（Schema §2/§3） */
    public static class Wrapped<T> {

        /** 抽取值；confidence=null（未抽到）时必须为 null */
        private T value;

        /** "high" / "low" / null（未抽到）；由校验层合成，禁止模型自报 */
        private String confidence;

        /** 原文出处；confidence=high/low 时至少 1 条（ruleMapping 子字段可共用 ruleMapping 级 evidence） */
        private List<Evidence> evidence;

        public T getValue() { return value; }
        public void setValue(T value) { this.value = value; }

        public String getConfidence() { return confidence; }
        public void setConfidence(String confidence) { this.confidence = confidence; }

        public List<Evidence> getEvidence() { return evidence; }
        public void setEvidence(List<Evidence> evidence) { this.evidence = evidence; }
    }

    /** evidence 统一结构：{ source, ref, quote, sheet? }（Schema §3） */
    public static class Evidence {

        /** "page"（PDF，ref=1 起始页码）| "sheet"（Excel 表名）| "row"（Excel 行号，1 起始；DOCX 段落序号，含空段计数） */
        private String source;

        /** 页码（int）/ sheet 名（string）/ 行号或段落序号（int） */
        private Object ref;

        /** 原文逐字片段（建议 ≤100 字符），归一化后必须能在对应解析文本中命中 */
        private String quote;

        /**
         * 工作表名（可选，Schema §3 规则 4）：多 sheet Excel/DOCX 的 row evidence 应带 sheet 精准锚定；
         * 仅 source="row" 使用（非空 ⇒ 查找键 sheet+":"+ref），page/sheet source 忽略本字段；
         * 未带时按宽松语义查所有 sheet 同行号合并文本。
         */
        private String sheet;

        /**
         * 源文件下标（可选，Schema §3 规则 5，0 起；单文件时省略）：多文件上传时锚定键
         * file:{fileIndex}:{ref}（row 带 sheet 时为 file:{fileIndex}:{sheet}:{ref}）；
         * 省略时按跨文件合并文本宽松锚定。
         */
        private Integer file;

        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }

        public Object getRef() { return ref; }
        public void setRef(Object ref) { this.ref = ref; }

        public String getQuote() { return quote; }
        public void setQuote(String quote) { this.quote = quote; }

        public String getSheet() { return sheet; }
        public void setSheet(String sheet) { this.sheet = sheet; }

        public Integer getFile() { return file; }
        public void setFile(Integer file) { this.file = file; }
    }

    /** 文档元信息 { docType, fileName, fileHash, pageCount }（系统默认） */
    public static class Meta {

        /** PDF_TEXT / PDF_SCAN / EXCEL / DOCX（DOCX：row=段落序号且含空段计数，sheet=表格聚合区固定区名，T8 实测约定） */
        private String docType;

        private String fileName;

        private String fileHash;

        /** PDF 页数；Excel 为 0；多文件为各文件页数之和 */
        private Integer pageCount;

        /**
         * 多文件明细（可选，Schema §3/§5.1 规则 5，2026-11-17 增补）：
         * [{fileName, docType, pageCount, fileHash}]；单文件时省略。
         */
        private List<FileMeta> files;

        public String getDocType() { return docType; }
        public void setDocType(String docType) { this.docType = docType; }

        public String getFileName() { return fileName; }
        public void setFileName(String fileName) { this.fileName = fileName; }

        public String getFileHash() { return fileHash; }
        public void setFileHash(String fileHash) { this.fileHash = fileHash; }

        public Integer getPageCount() { return pageCount; }
        public void setPageCount(Integer pageCount) { this.pageCount = pageCount; }

        public List<FileMeta> getFiles() { return files; }
        public void setFiles(List<FileMeta> files) { this.files = files; }
    }

    /** meta.files 单文件明细（系统默认，不参与抽取） */
    public static class FileMeta {

        private String fileName;

        private String docType;

        private Integer pageCount;

        private String fileHash;

        public String getFileName() { return fileName; }
        public void setFileName(String fileName) { this.fileName = fileName; }

        public String getDocType() { return docType; }
        public void setDocType(String docType) { this.docType = docType; }

        public Integer getPageCount() { return pageCount; }
        public void setPageCount(Integer pageCount) { this.pageCount = pageCount; }

        public String getFileHash() { return fileHash; }
        public void setFileHash(String fileHash) { this.fileHash = fileHash; }
    }

    /** tournament 块：{ name, location } */
    public static class TournamentBlock {

        /** 赛事名称，非空 ≤128 字；null 阻断 */
        private Wrapped<String> name;

        /** 比赛地点，≤255 字，选填 */
        private Wrapped<String> location;

        public Wrapped<String> getName() { return name; }
        public void setName(Wrapped<String> name) { this.name = name; }

        public Wrapped<String> getLocation() { return location; }
        public void setLocation(Wrapped<String> location) { this.location = location; }
    }

    /** 名册形态 A：组别（Schema §5.2） */
    public static class DivisionDraft {

        /** 组别名，非空 ≤64 字、赛事内唯一；null 阻断 */
        private Wrapped<String> name;

        /** 每参赛方人数：1 单打（缺省）/ 2 双打 */
        private Wrapped<Integer> playerCount;

        /** 参赛方列表，≥2 个；双打时 members 恰 2 人 */
        private List<PlayerDraft> players;

        /** 组别级规则映射 */
        private RuleMappingDraft ruleMapping;

        /** 签表模式：auto（缺省）/ manual-groups（Schema §5.2；§7 示例中亦嵌于 ruleMapping 内） */
        private Wrapped<String> drawMode;

        /** 手写分组（元素=players 下标 0 基，组内顺序=座次） */
        private Wrapped<List<List<Integer>>> groups;

        /**
         * 用户操作字段（Schema §5.2，2026-11-17 产品决策③）：复核页勾选「该组别暂不导入」后置 true。
         * 缺省 null/false；无 confidence 包装，不属 AI 抽取。excluded=true 的组别不参与阻断计数
         * （其自身 UNMAPPABLE/名单缺陷被排除动作覆盖），转换时跳过（不进 CreateTournamentReq）；
         * 全部组别被排除 ⇒ 校验器阻断（至少导入一个组别）。形态 B（单组别顶层）不适用。
         */
        private Boolean excluded;

        public Wrapped<String> getName() { return name; }
        public void setName(Wrapped<String> name) { this.name = name; }

        public Wrapped<Integer> getPlayerCount() { return playerCount; }
        public void setPlayerCount(Wrapped<Integer> playerCount) { this.playerCount = playerCount; }

        public List<PlayerDraft> getPlayers() { return players; }
        public void setPlayers(List<PlayerDraft> players) { this.players = players; }

        public RuleMappingDraft getRuleMapping() { return ruleMapping; }
        public void setRuleMapping(RuleMappingDraft ruleMapping) { this.ruleMapping = ruleMapping; }

        public Wrapped<String> getDrawMode() { return drawMode; }
        public void setDrawMode(Wrapped<String> drawMode) { this.drawMode = drawMode; }

        public Wrapped<List<List<Integer>>> getGroups() { return groups; }
        public void setGroups(Wrapped<List<List<Integer>>> groups) { this.groups = groups; }

        public Boolean getExcluded() { return excluded; }
        public void setExcluded(Boolean excluded) { this.excluded = excluded; }
    }

    /** 形态 A 参赛方（Schema §5.2 PlayerEntry 投影） */
    public static class PlayerDraft {

        /** 姓名，非空 ≤64 字；双打时后端以 成员A/成员B 兜底 */
        private Wrapped<String> name;

        /** 种子号；文档未标种子 ⇒ confidence=null；null 不阻断 */
        private Wrapped<Integer> seed;

        /** 双打组合成员（仅 playerCount=2），恰 2 名、原始字符串数组、锚定逐名执行 */
        private List<String> members;

        public Wrapped<String> getName() { return name; }
        public void setName(Wrapped<String> name) { this.name = name; }

        public Wrapped<Integer> getSeed() { return seed; }
        public void setSeed(Wrapped<Integer> seed) { this.seed = seed; }

        public List<String> getMembers() { return members; }
        public void setMembers(List<String> members) { this.members = members; }
    }

    /** 名册形态 B：队伍（Schema §5.3） */
    public static class TeamDraft {

        /** 队名，非空 ≤64 字；null 阻断 */
        private Wrapped<String> name;

        /** 种子号；文档未标 ⇒ confidence=null */
        private Wrapped<Integer> seed;

        /** 队员列表；排球每队 ≥6 人，羽毛球每队 ≥2 人 */
        private List<TeamMemberDraft> members;

        public Wrapped<String> getName() { return name; }
        public void setName(Wrapped<String> name) { this.name = name; }

        public Wrapped<Integer> getSeed() { return seed; }
        public void setSeed(Wrapped<Integer> seed) { this.seed = seed; }

        public List<TeamMemberDraft> getMembers() { return members; }
        public void setMembers(List<TeamMemberDraft> members) { this.members = members; }
    }

    /** 形态 B 队员（Schema §5.3 TeamMemberEntry 投影） */
    public static class TeamMemberDraft {

        /** 姓名，非空 ≤64 字 */
        private Wrapped<String> name;

        /** 号码：仅排球（>0 且队内唯一，null 阻断）；羽毛球形态必须为 null（抽了即 warning） */
        private Wrapped<Integer> jerseyNumber;

        /** 自由人标注：仅排球；羽毛球形态必须省略/false */
        private Wrapped<Boolean> libero;

        /** 队长：两种运动都必填，每队恰 1 名；null 视同 false 但触发"缺队长"阻断 */
        private Wrapped<Boolean> captain;

        public Wrapped<String> getName() { return name; }
        public void setName(Wrapped<String> name) { this.name = name; }

        public Wrapped<Integer> getJerseyNumber() { return jerseyNumber; }
        public void setJerseyNumber(Wrapped<Integer> jerseyNumber) { this.jerseyNumber = jerseyNumber; }

        public Wrapped<Boolean> getLibero() { return libero; }
        public void setLibero(Wrapped<Boolean> libero) { this.libero = libero; }

        public Wrapped<Boolean> getCaptain() { return captain; }
        public void setCaptain(Wrapped<Boolean> captain) { this.captain = captain; }
    }

    /** 规则映射（形态 A 在组别内 / 形态 B 在顶层，结构相同；Schema §5.4/§6） */
    public static class RuleMappingDraft {

        /** "OK" / "NEAR_MATCH" / "UNMAPPABLE"；≠OK 整组别阻断（系统默认，非包装） */
        private String status;

        /** status≠OK 时必填：{ rawText, field, nearestSuggestion } */
        private List<UnmappableReason> unmappableReasons;

        /** 规则文字出处；tournamentType 等 ruleMapping 子字段整块共用本数组（Schema §3 规则 3） */
        private List<Evidence> evidence;

        /** 0 纯淘汰（缺省）/ 1 小组+淘汰 / 2 循环；null 阻断 */
        private Wrapped<Integer> tournamentType;

        /** 仅 type1：2 的幂 ≥2 且 ≤ 参赛方数；缺省 8 */
        private Wrapped<Integer> knockoutSlots;

        /** 仅 type0 显式：1~10；null ⇒ 人数向上取幂；type1 应省略 */
        private Wrapped<Integer> knockoutRounds;

        /** 仅 type1：∈{1,2,4} 且 slots 整除；缺省 2 */
        private Wrapped<Integer> qualifiersPerGroup;

        /** 仅 type2：∈{1,2} 单/双循环；缺省 1 */
        private Wrapped<Integer> roundRobinRounds;

        /** 计分规则（RuleConfig 同形）；取值域/默认值见 Schema §6.3 */
        private CreateTournamentReq.RuleConfig rule;

        /** 分轮规则 [{stageType, roundNum, rule}]；作用域契约见 Schema §6.4，启用时全覆盖、不重不漏 */
        private List<CreateTournamentReq.RoundRuleConfig> roundRules;

        /** 排名指标优先级；非空 ⇒ 后端转 CUSTOM 配置 */
        private Wrapped<List<String>> rankingPriorities;

        /** 季军赛开关；null = 文档未提及 ⇒ 转换器置 false */
        private Wrapped<Boolean> thirdPlaceEnabled;

        /** §7 示例将 drawMode/groups 嵌于 ruleMapping 内，与 §5.2 表的组别级位置并存，校验时按"组别级优先、规则块兜底"取值 */
        private Wrapped<String> drawMode;

        private Wrapped<List<List<Integer>>> groups;

        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }

        public List<UnmappableReason> getUnmappableReasons() { return unmappableReasons; }
        public void setUnmappableReasons(List<UnmappableReason> unmappableReasons) { this.unmappableReasons = unmappableReasons; }

        public List<Evidence> getEvidence() { return evidence; }
        public void setEvidence(List<Evidence> evidence) { this.evidence = evidence; }

        public Wrapped<Integer> getTournamentType() { return tournamentType; }
        public void setTournamentType(Wrapped<Integer> tournamentType) { this.tournamentType = tournamentType; }

        public Wrapped<Integer> getKnockoutSlots() { return knockoutSlots; }
        public void setKnockoutSlots(Wrapped<Integer> knockoutSlots) { this.knockoutSlots = knockoutSlots; }

        public Wrapped<Integer> getKnockoutRounds() { return knockoutRounds; }
        public void setKnockoutRounds(Wrapped<Integer> knockoutRounds) { this.knockoutRounds = knockoutRounds; }

        public Wrapped<Integer> getQualifiersPerGroup() { return qualifiersPerGroup; }
        public void setQualifiersPerGroup(Wrapped<Integer> qualifiersPerGroup) { this.qualifiersPerGroup = qualifiersPerGroup; }

        public Wrapped<Integer> getRoundRobinRounds() { return roundRobinRounds; }
        public void setRoundRobinRounds(Wrapped<Integer> roundRobinRounds) { this.roundRobinRounds = roundRobinRounds; }

        public CreateTournamentReq.RuleConfig getRule() { return rule; }
        public void setRule(CreateTournamentReq.RuleConfig rule) { this.rule = rule; }

        public List<CreateTournamentReq.RoundRuleConfig> getRoundRules() { return roundRules; }
        public void setRoundRules(List<CreateTournamentReq.RoundRuleConfig> roundRules) { this.roundRules = roundRules; }

        public Wrapped<List<String>> getRankingPriorities() { return rankingPriorities; }
        public void setRankingPriorities(Wrapped<List<String>> rankingPriorities) { this.rankingPriorities = rankingPriorities; }

        public Wrapped<Boolean> getThirdPlaceEnabled() { return thirdPlaceEnabled; }
        public void setThirdPlaceEnabled(Wrapped<Boolean> thirdPlaceEnabled) { this.thirdPlaceEnabled = thirdPlaceEnabled; }

        public Wrapped<String> getDrawMode() { return drawMode; }
        public void setDrawMode(Wrapped<String> drawMode) { this.drawMode = drawMode; }

        public Wrapped<List<List<Integer>>> getGroups() { return groups; }
        public void setGroups(Wrapped<List<List<Integer>>> groups) { this.groups = groups; }
    }

    /** UNMAPPABLE 原因：{ rawText, field, nearestSuggestion } */
    public static class UnmappableReason {

        private String rawText;

        private String field;

        private String nearestSuggestion;

        public String getRawText() { return rawText; }
        public void setRawText(String rawText) { this.rawText = rawText; }

        public String getField() { return field; }
        public void setField(String field) { this.field = field; }

        public String getNearestSuggestion() { return nearestSuggestion; }
        public void setNearestSuggestion(String nearestSuggestion) { this.nearestSuggestion = nearestSuggestion; }
    }

    /** 双模型分歧块：disagreements[] { path, glm, ds, resolution }（系统默认）。
     *  键名 glm/ds 为历史命名不改（admin-web 复核页点选依赖）：glm=主力模型值、ds=交叉模型值（2026-11-18 多厂家重构后不再绑定厂商）。 */
    public static class CrossCheck {

        private List<Disagreement> disagreements;

        public List<Disagreement> getDisagreements() { return disagreements; }
        public void setDisagreements(List<Disagreement> disagreements) { this.disagreements = disagreements; }
    }

    public static class Disagreement {

        /** 字段路径，如 divisions[0].players[2].name */
        private String path;

        /** 主力模型侧值（历史键名，Schema v1 不改） */
        private String glm;

        /** 交叉模型侧值（历史键名，Schema v1 不改） */
        private String ds;

        private String resolution;

        public String getPath() { return path; }
        public void setPath(String path) { this.path = path; }

        public String getGlm() { return glm; }
        public void setGlm(String glm) { this.glm = glm; }

        public String getDs() { return ds; }
        public void setDs(String ds) { this.ds = ds; }

        public String getResolution() { return resolution; }
        public void setResolution(String resolution) { this.resolution = resolution; }
    }

    /** 计数块：{ lowConfidenceCount, nullCount, disagreementCount }（系统默认） */
    public static class Stats {

        private Integer lowConfidenceCount;

        private Integer nullCount;

        private Integer disagreementCount;

        public Integer getLowConfidenceCount() { return lowConfidenceCount; }
        public void setLowConfidenceCount(Integer lowConfidenceCount) { this.lowConfidenceCount = lowConfidenceCount; }

        public Integer getNullCount() { return nullCount; }
        public void setNullCount(Integer nullCount) { this.nullCount = nullCount; }

        public Integer getDisagreementCount() { return disagreementCount; }
        public void setDisagreementCount(Integer disagreementCount) { this.disagreementCount = disagreementCount; }
    }
}
