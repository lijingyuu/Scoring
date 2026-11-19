# AI 秩序册一键建赛 — 中间 Schema v1（草案）× CreateTournamentReq 匹配度审计（v1）

> 审计对象：`AI秩序册一键建赛-实施方案.md` §4「中间 Schema v1（草案）」
> 对照基准：`backend/src/main/java/com/scoring/backend/domain/dto/CreateTournamentReq.java`、`TournamentCreationFactory.java`（服务层校验）、`TournamentRankingService.java`、前端 `web/admin-web/src/utils/divisionForm.js` / `roundRules.js`
> 日期：2026-11-16 ｜ 只读审计，未改任何代码。

---

## 0. 结论摘要

1. 草案只覆盖了 RuleConfig / roundRules / 第三名 / 名册这几块，**缺了整组"赛制骨架"字段**：`tournamentType`、`knockoutSlots`、`knockoutRounds`、`qualifiersPerGroup`、`roundRobinRounds`，以及顶层 `sportType` / `participantType` / `teamMatchTemplate` / `customItems` / `roundRuleEnabled` / `rankingTemplate` / `thirdPlaceRule`。没有这些，确定性转换器根本拼不出 `DivisionSpec`。
2. **最大的结构性错误**：草案把名册写成 `divisions[].teams[]`，但后端**多组别仅限羽毛球个人赛**（TournamentCreationFactory.java:234），多组别路径只消费 `spec.players`（同 :311-313），且 `divisions` 与顶层 `teams` 混用直接抛错（:212-214）；团体赛（羽毛球/排球）固定单组别、队伍只放顶层 `req.teams`（:379、:720 注释）。草案的名册形状对"唯一允许多组别的场景"是错的。
3. 两处硬伤级细节：草案 roundRules 示例小组赛写成 `stageType:0, roundNum:1`，后端契约是 **(0,0)**（:931，前端 roundRules.js `buildRoundRuleScopes` 同口径），照抄必触发"分轮规则必须完整覆盖"失败（:904-907）；`evidence{page,quote}` 对 Excel（无页码）无解，须扩为 `{source: page|sheet|row}`。
4. 密码类字段不进 Schema 的方向正确：`refereePassword`/`adminRefereePassword` 应彻底排除在草稿 JSON 之外，由复核提交页独立输入（校验：≥8 位数字、双密码不得相同、admin 依赖 referee，:100、:1552-1575）。
5. 字段级噪声：`members[].jerseyNumber`/`libero` **仅排球有效**（羽毛球团体落库时强制置 null，:1175；排球强校验号 >0 且队内唯一，:1192-1199），草案应按 sportType 分支，避免羽毛球名册白抽一列。双打组合（个人赛 playerCount=2）无队长/号码概念，仅姓名+顺序（:1245-1255）。
6. `forceFullGames` 后端有两条隐藏规则：仅排球 bestOf=3 允许 true（:985-988）、**淘汰轮强制改写 false**（:1004-1008）——转换器必须前置对齐，防"草稿值≠落库值"。
7. 接力追分（teamMatchTemplate=2）下 RuleConfig 的 `capPoint` 语义被复用为"每队轮转人数 3~12"（:498-508），"RuleConfig 同形"假设在 relay 不成立——建议 P1 直接 UNMAPPABLE→人工。

---

## 1. 字段映射总表

归类口径：**AI抽取**=秩序册原文/表格可推，模型给值带 evidence，复核页确认；**用户复核页必填**=文档通常不写或误判代价极高，以人工输入/点选为主；**系统默认**=不进 Schema 或转换器/后端有确定默认值。

### 1.1 顶层字段（CreateTournamentReq.java）

| 字段（行号） | 草案现状 | 后端约束 | 归类 | 理由 |
|---|---|---|---|---|
| `name` (:11) | ✅ tournament.name | NotBlank ≤128（:152-158） | AI抽取 | 秩序册标题即赛事名；缺失走补录 |
| `location` (:14) | ✅ tournament.location | ≤255 选填（:15-16） | AI抽取 | 常在封面/规程页；缺失留空 |
| `sportType` (:21) | ❌ 缺 | 0羽毛球/1排球，默认0（:173-177）；排球强制团体（:181-184） | AI抽取 | 文档必写运动项目；但决定整个规则引擎（排球 25/15 分），null 必须阻断补录，不许默认 |
| `participantType` (:23) | ❌ 缺（被 divisions[].teams 隐含） | 0个人/1团体，默认0（:187-191） | AI抽取 | 可由运动+名单形态推导；显式化后才能决定名册二态形状 |
| `teamMatchTemplate` (:25) | ❌ 缺 | 羽毛球团体专用 1苏迪曼(默认)/2接力/3自定义（:403-411；CreateTournamentReq.java:27） | **用户复核页必填** | 秩序册几乎不写模板枚举名，误判直接错置 team_match_item 结构；AI 给候选、人拍板 |
| `customItems` (:29) | ❌ 缺 | 仅 template=3；项数∈{3,5,7}、类型 S/D/MS/WS/MD/WD/XD、displayOrder 连续（:413-441；DTO:29-30,468-473） | AI抽取 | 自定义赛项表是秩序册明列内容；抽取后复核确认数量与类型 |
| `tournamentType` (:33) | ❌ 缺（藏在 ruleMapping 里没写） | 0淘汰/1小组+淘汰/2循环，默认0（:1378-1382） | AI抽取 | 赛制是秩序册核心内容；决定容量参数组的合法组合 |
| `knockoutSlots` (:35) | ❌ 缺 | type1 默认8、须 2 的幂且 **≤参赛方数**（:1424-1434） | AI抽取 | 从分组表×出线数可推；注意与"人数向上取幂"方向相反（slots 不得超队数） |
| `knockoutRounds` (:37) | ❌ 缺 | type0 须 1~10 且人数落在 (2^(r-1),2^r]（:1472-1490）；type1 由 slots 推导（:1452） | AI抽取 | 纯淘汰按队伍数可推；转换器缺省=人数向上取幂（:1474-1476） |
| `qualifiersPerGroup` (:39) | ❌ 缺 | 仅 1/2/4、slots 须整除、>2 仅单组（:1428-1442） | AI抽取 | 分组表×每组出线前几名通常明写；默认 2（:1426） |
| `roundRobinRounds` (:41) | ❌ 缺 | 仅 1/2（单/双循环，:1446-1449），默认1 | AI抽取 | "双循环"二字即证据；缺省=1 |
| `drawMode` (:44) | ⚠️ 有但只列 auto/manual-groups | 三态 auto/manual/manual-groups（:586-598）；manual 仅 type0、manual-groups 仅 type1（:1384-1388） | 用户复核页必填 | 保留草案两态（P1 有意排除 manual 手写签表），但须注明排除是决策而非遗漏；缺省 auto |
| `knockoutSlotOrder` (:47) | ❌ 不设（正确） | 仅 manual 路径（:602-647） | 系统默认 | P1 不做手写签表导入，Schema 层面显式禁止 |
| `groups` (:50) | ✅ divisions[].groups | 仅 manual-groups 消费，其余组合抛错（:1390-1393）；下标=players/teams 数组下标（DTO:48-49） | AI抽取 | 秩序册分组表即证据；但下标指代须改口（见歧义 A4） |
| `rankingTemplate` (:52) | ❌ 缺 | 仅 type1/2 落库（:858-862）；空=按运动/模板 preset（TournamentRankingService.java:372-386） | 系统默认 | 后端兜底已按 sportType/participantType 选对模板；复核页高级项可改，AI 不抽 |
| `rankingPriorities` (:54) | ✅ ruleMapping 内 | 非空则转 CUSTOM 配置（TournamentRankingService.java:359-368） | AI抽取 | 秩序册"排名办法"文字；解析失败落 unmappableReasons |
| `rule` (:56) | ✅ ruleMapping.rule | 羽毛球默认 3局/21分/逐分/封顶30（:81-85）；排球默认 25/15/cap99、bestOf∈{3,5}（:86-88、:972-983） | AI抽取 | 规则文字→RuleConfig 正是 LLM 两处职责之一 |
| `roundRuleEnabled` (:58) | ❌ 缺 | 显式开关，循环赛/接力禁开（:505-514）；不开则 roundRules 整体忽略（:875-877） | 系统默认 | 可由"roundRules 非空⇒true"确定性推导，转换器生成，无需 LLM |
| `roundRules` (:60) | ✅（roundNum 有错） | 启用时**全有或全无**覆盖：小组赛(0,0)+淘汰 1..N（:894-926、:928-948）；与前端 roundRules.js `buildRoundRuleScopes` 同口径 | AI抽取 | 分轮差异化规则是 LLM 职责之一；示例须修正为 roundNum:0 |
| `thirdPlaceEnabled` (:62) | ✅（默认 null） | 循环赛禁开（:520-522）；淘汰阶段≥4 才可开（:523-530）；null 即 false（:521 Boolean.TRUE.equals） | AI抽取 | 秩序册常明写"季军赛/三四名决赛"；转换时 null→false |
| `thirdPlaceRule` (:64) | ❌ 缺 | 缺省=沿用主规则（:541-549） | 系统默认 | 后端已有合理缺省；秩序册单独给季军赛规则很少见，出现时走 ruleMapping.rule 同路抽取即可 |
| `divisions` (:66) | ⚠️ 形状错 | ≤16、仅羽毛球个人赛、名非空≤64 且赛事内唯一、禁与顶层字段混用（:201-247） | AI抽取 | 组别划分是秩序册明列结构；形状修正见修订 R2 |
| `refereePassword` (:68) | ❌ 不设（正确） | ≥8 位数字（:100、:1626-1633） | **用户复核页必填**（不进 Schema） | 口令不可能出现在秩序册；进 draft JSON=明文落库 7 天，安全红线；复核提交页独立输入 |
| `adminRefereePassword` (:71) | ❌ 不设（正确） | 须≥8 位、依赖 refereePassword、两者不得相同（:1558-1575） | **用户复核页必填**（不进 Schema） | 同上；且两约束须在提交页前置提示 |
| `playerCount`（顶层 :19 / DivisionSpec :391） | ⚠️ 有（divisions[].playerCount） | 仅羽毛球个人赛可为 2（双打），其余钳制为 1（:249-269） | AI抽取 | 单打/双打由秩序册赛项明写；非个人赛上下文由后端钳制，转换器不必特判 |

### 1.2 名册条目（PlayerEntry / TeamEntry / TeamMemberEntry）

| 字段 | 草案现状 | 后端约束 | 归类 | 理由 |
|---|---|---|---|---|
| PlayerEntry.name/seed（:263-265） | ❌ 缺（草案只有 teams） | 个人赛参赛方≥2（:1055-1057）；行首数字=种子（divisionForm.js `parseDivisionPlayers` 同口径） | AI抽取 | 名册表是确定性列解析优先的对象 |
| PlayerEntry.members（双打恰 2 人、组合内不同名、跨组合不重复，:1059-1110） | ❌ 缺 | 双打成员仅姓名+顺序落库（:1245-1255） | AI抽取 | 秩序册双打表两列姓名 |
| TeamEntry.name/seed（:297-299） | ✅ divisions[].teams | 队伍≥2（:341-343、:712-714） | AI抽取 | 同上，但仅团体赛路径 |
| TeamMemberEntry.jerseyNumber（:315） | ⚠️ 有 | **仅排球保留**且>0、队内唯一（:1192-1199）；羽毛球强制置 null（:1175） | AI抽取（排球限定） | 羽毛球不抽，减复核页噪声 |
| TeamMemberEntry.libero（:317） | ⚠️ 有 | 仅排球保留（:1176） | AI抽取（排球限定） | "自由人"标注是排球名册文字证据 |
| TeamMemberEntry.captain（:319） | ⚠️ 有 | **每队恰 1 名**，两路径都是提交期 blocking（排球 :1203-1205、羽毛球 :1216-1218） | AI抽取 + 校验层 blocking | 模型可标"C"列；0 名/多名必须复核页点选，禁止自动指定（实施方案 §5#2 已对齐，保持） |

### 1.3 草案自有字段

| 字段 | 结论 |
|---|---|
| `meta`{docType/fileName/fileHash/pageCount} | ✅ 保留，系统生成，无争议 |
| `ruleMapping.status`（OK/NEAR_MATCH/UNMAPPABLE）+ `unmappableReasons` | ✅ 保留，与决策 7 一致；建议补一条：relay 模板、瑞士制等直接 UNMAPPABLE |
| `crossCheck.disagreements[].path` | ⚠️ 示例路径用 `teams`，个人赛场景应随 roster 二态改 `players` |
| `stats` | ✅ 保留 |

---

## 2. 语义歧义

**A1. evidence 对 Excel 无页码。** 草案 `evidence:[{page,quote}]` 隐含 PDF 视角；锚定校验（§5#5）在 Excel 上无从执行。修订为 `{source:"page"|"sheet"|"row", page?, sheet?, row?, quote}`：PDF_SCAN/PDF_TEXT 用 page，EXCEL 用 sheet+row；quote 归一化后须能在对应解析文本（该页文本层/该 sheet 单元格拼接）中找到。

**A2. divisions 与团体赛的嵌套对应关系。** 后端事实：多组别仅羽毛球个人赛（:234）；团体赛恒单组别，teams 只在顶层（:212-214 禁混用、:341、:712）。草案的 `divisions[].teams[]` 把两种互斥形状缝在一起：对团体赛，外层 divisions 多于 1 个后端直接拒绝；对个人赛，后端要的是 `players` 而非 `teams`。修订：顶层 `participantType` 决定名册二态——individual：`divisions[].players[]`（双打=PlayerEntry.members 恰 2）；team：顶层 `teams[]` + 单个匿名组别（转换器固定 spec.name="默认组别"或取文档组别名）。

**A3. captain 恰 1 名的校验层级。** 后端是**提交期 blocking**（:1203-1205、:1216-1218），没有自动指定逻辑；导入管线应在**校验层同样 blocking**（0 名→复核页点选、多名→点选唯一），与 §5#2 一致。补充：双打组合（个人赛 playerCount=2）无 captain 概念，校验必须按 roster 二态分支，草案未区分——否则会对双打成员误报"缺队长"。

**A4. groups 下标指代。** 草案注释"teams 下标 (0-based)"：manual-groups 仅 type1（:1386-1388），而 P1 多组别=个人赛，下标实际指 `divisions[i].players`；且组内顺序=座次（divisionForm.js `syncDivisionGroups` 语义、后端同组回避编排依赖座次）。修订注释为"roster（players/teams）下标，组内顺序=座次"，并继承校验：组数=slots/qualifiers、每组≥max(2,qualifiers)、不重不漏（divisionForm.js `validateDivisionGroups` / :1444-1452）。

**A5. roundNum 的组赛段取值。** 示例 `"stageType":0, "roundNum":1` 与后端契约 (0,0)（:931）冲突，也和前端 `buildRoundRuleScopes`（roundRules.js：type1 → (0,0)+淘汰 1..log2(capacity)）冲突。照草案转换会触发"分轮规则必须完整覆盖"（:904-907）。修订示例为 `roundNum:0`，并注明淘汰轮从 1 计。

**A6. thirdPlaceEnabled 的 null 语义。** 草案默认 null；后端 `Boolean.TRUE.equals` 把 null 等同 false（:521），但循环赛传 true 会抛错（:520-522）、季军赛需≥4 个淘汰单位（:523-530）。修订：Schema 保持 null 表"文档未提及"，转换器 null→false；校验层前置这两条约束，避免提交期才炸。

**A7. jerseyNumber/libero/captain 的适用域。** 羽毛球团体成员号被强制丢弃（:1175），排球才有号码+自由人；双打组合三者皆无。草案把它们放在通用 members 上，暗示"总是抽"。修订：按 sportType/participantType 分支定义（见 R6），并把 §5#6"jerseyNumber 队内唯一"标注为排球专属校验。

**A8. 接力追分的 RuleConfig 同形假设不成立。** relay 下 `capPoint` 被复用为轮转人数（3~12，:498-508）、bestOf/gamesToWin 被固定 1/1、enableDeuce=false。"RuleConfig 同形"在 relay 语境字段含义全变，LLM 无法从秩序册文字可靠区分"21 分制接力"的 capPoint 该填什么。修订：P1 对 teamMatchTemplate=2 直接标 UNMAPPABLE（人工建赛或人工补全），Schema 不为它加分支。

---

## 3. Schema v1.0 修订清单

**改动**

| # | 改动 | 理由 |
|---|---|---|
| R1 | `evidence` → `{source:"page"|"sheet"|"row", page?, sheet?, row?, quote}`，锚定校验按 source 分支 | Excel 无页码，A1 |
| R2 | 名册二态：individual → `divisions[].players[{name,seed,members?}]`；team → 顶层 `teams[{name,seed,members[{name,jerseyNumber?,libero?,captain}]}]`，删除 `divisions[].teams[]` | 后端多组别仅个人赛且吃 players；A2 |
| R3 | roundRules 示例小组赛改为 `{stageType:0, roundNum:0, ...}` | 对齐 :931 与 roundRules.js 契约，A5 |
| R4 | `ruleMapping` 升级为完整 `DivisionSpec` 同形块：补 `tournamentType / knockoutSlots / knockoutRounds / qualifiersPerGroup / roundRobinRounds / roundRuleEnabled / thirdPlaceRule / rankingTemplate`，字段名与 DTO 逐一同名 | 转换器 1:1 映射，消灭第二套语义（实施方案 §4 要点原话） |
| R5 | `groups` 注释改为"roster 下标（players/teams），组内顺序=座次"；`crossCheck.path` 示例同步改 players 路径 | A4 |
| R6 | members 字段标注适用域：jerseyNumber/libero 仅排球；captain 仅团体赛（双打组合无） | A7，减抽取噪声与误报 |
| R7 | `thirdPlaceEnabled` 语义注明：null=文档未提及，转换器置 false | A6 |
| R8 | `ruleMapping.rule` 增加说明：`forceFullGames` 仅排球 bestOf=3 且仅小组赛生效，淘汰轮被后端强制 false（:985-988、:1004-1008），转换器前置归零 | 防"草稿值≠落库值"静默差异 |

**新增**

| # | 新增 | 理由 |
|---|---|---|
| N1 | 顶层 `sportType` / `participantType`（confidence+evidence 三件套，null=阻断补录） | 决定规则引擎与名册形状，不允许隐式默认 |
| N2 | 顶层 `teamMatchTemplate` + `customItems[]`（仅羽毛球团体必填，AI 给候选、复核必改） | 现草案完全无法表达自定义多项团体赛 |
| N3 | 校验清单补两条：① type1 下 `knockoutSlots ≤ 参赛方数`（:1432-1434，方向与直觉相反）；② roundRules 淘汰段 `forceFullGames` 归零校验 | 后端强校验前移到导入校验层，减少提交期失败 |
| N4 | 转换器约定文档节：`refereePassword`/`adminRefereePassword` 不进 Schema，由复核提交页独立采集（≥8 位数字；admin 依赖 referee 且不得相同，:100、:1558-1575）；`rankingTemplate` 留空走后端 preset（TournamentRankingService.java:372-386） | 密码安全红线 + 默认值已有确定性兜底 |
| N5 | `ruleMapping.unmappableReasons` 增加预置触发项：relay 模板（A8）、瑞士制/附加赛（决策 7 已列） | 诚实失败路径优先级提前，避免 P1 试点时才发现 |

**删除**

| # | 删除 | 理由 |
|---|---|---|
| D1 | 删除 `divisions[].teams[]` 通用形状（由 R2 二态取代） | A2 结构性错误 |
| D2 | 删除草案中"RuleConfig 同形"的无条件表述，限定"羽毛球/排球常规规则同形；relay 除外" | A8 |
| D3 | 删除双打组合条目上的 captain/libero/jerseyNumber 表达（双打成员仅姓名+顺序，:1245-1255） | 概念不存在，抽了必错 |

---

## 附：核对过的关键代码位置

- DTO 结构：CreateTournamentReq.java:11-71（顶层）、:261/:295/:311（Player/Team/MemberEntry）、:331/:364（RuleConfig/RoundRuleConfig）、:381（DivisionSpec）、:465（CustomItemSpec）
- 主流程与归一化：TournamentCreationFactory.java:146-170（createTournament）、:200-247（normalizeDivisions）、:249-269（playerCount 钳制）
- 三条创建路径：:291-335（羽毛球个人）、:336-380（羽毛球团体）、:707-745（排球）
- 校验：:413-445（customItems）、:505-514（roundRule 开关）、:517-549（季军赛）、:586-647（drawMode/手写签表）、:894-948（分轮覆盖）、:1035-1110（个人名单）、:1166-1223（团体成员/队长/号码）、:1376-1490（赛制参数）
- 密码：:1552-1577（双级口令）、:1626-1633（格式）
- 排名：TournamentRankingService.java:354-407（模板解析与按运动兜底）
- 前端口径：divisionForm.js（分组数/每组下限/手写分组校验）、roundRules.js（作用域 (0,0)+1..N、全有或全无）
