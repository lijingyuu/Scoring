# 中间 Schema v1.0 — 冻结规范

> **v1.0 冻结（2026-11-16），变更须过黄金样本回归。**
> 上游：《AI秩序册一键建赛-实施方案.md》§4 草案 + 《AI秩序册一键建赛-Schema审计-v1.md》。
> 下游：① 导入校验器（Java，`tournament-import` 后端模块）② 评测 `expected.json` 标注。本文自足——实现者不需要再读后端源码；文中 `文件:行号` 仅供溯源与复核，均已逐条核实。
> 引用缩写：**DTO** = `backend/src/main/java/com/scoring/backend/domain/dto/CreateTournamentReq.java`；**创建工厂** = `.../service/tournament/TournamentCreationFactory.java`；**排名服务** = `.../service/tournament/TournamentRankingService.java`；**roundRules.js** = `web/admin-web/src/utils/roundRules.js`；**divisionForm.js** = `web/admin-web/src/utils/divisionForm.js`。

---

## 1. 总览与两形态判定

一份草稿 JSON（draft）描述"从秩序册抽出的赛事全貌"，提交时由确定性转换器生成 `CreateTournamentReq`。按 `participantType` 分为**互斥两形态**：

| 形态 | 条件 | 名册位置 | 对应后端路径 |
|---|---|---|---|
| **A 个人赛** | `participantType.value = 0`（且 `sportType.value = 0` 羽毛球） | `divisions[].players[]`（双打组合 `members` 恰 2 人） | `req.divisions[]`（多组别仅羽毛球个人赛，创建工厂:228-230；组别内只吃 players，创建工厂:312） |
| **B 团体赛** | `participantType.value = 1`（排球强制团体，创建工厂:181-184） | 顶层 `teams[].members[]` | `req.teams[]` + 单个匿名组别（创建工厂:268 固定名"默认组别"） |

形态判定规则（校验器 blocking）：
1. `sportType=1`（排球）⇒ `participantType` 必须为 1，draft 中出现 0 即阻断（创建工厂:181-184）。
2. 形态 A 禁止出现顶层 `teams`；形态 B 禁止出现 `divisions`。与后端"divisions 与顶层名单字段不可混用"一致（创建工厂:205-223）。
3. 形态 A 的 `divisions` 数量 1~16（创建工厂:91、:226-227），组别名非空、≤64 字、赛事内唯一（创建工厂:235-242）。

---

## 2. confidence 三态语义

每个 **AI 抽取字段**（见 §5 归类）都是包装对象 `{ value, confidence, evidence }`。confidence 由校验层合成，**禁止模型自报**（实施方案 §0 决策 6）。本文只定义判定语义：

| 值 | 判定语义 | 复核页表现 |
|---|---|---|
| `"high"` | 值已抽取且通过：规则校验 ∧ 双模型交叉一致 ∧ evidence 锚定命中 | 正常展示，提交不强制人工干预 |
| `"low"` | 值已抽取但未全部满足上述条件（锚定未命中 / 双模型分歧 / 约束校验未过） | **标黄**，提交前必须人工确认或修正 |
| `null` | 未抽到 / 文档未提及。此时 `value` 必须为 `null` 且 `evidence` 必须为空数组 | 走**补录**分支；对"缺失即阻断"字段（§8.5）不可提交 |

硬性配对规则：`confidence ∈ {high, low}` ⇒ `value != null` 且 `evidence.length ≥ 1`；`confidence = null` ⇒ `value = null` 且 `evidence = []`。low ≠ null：low 是"抽了但存疑"，null 是"压根没有"。
**evidence 继承（2026-11-16 裁决）**：无自有 evidence 的包装字段继承最近包裹实体的 evidence——ruleMapping 内包装子字段共用 ruleMapping.evidence（§3 规则 3 的推广）；队员的 jerseyNumber/libero/captain 借用该队员 name 的 evidence；seed 借用所属参赛方 name 的 evidence。锚定校验只在自有 evidence 上执行，继承不重复锚定。

---

## 3. evidence 统一结构

```jsonc
{ "source": "page" | "sheet" | "row", "ref": <页码|sheet名|行号>, "quote": "<原文片段>", "sheet": "<工作表名，可选>" }
```

| docType（meta） | 必用 source | ref 类型 | 说明 |
|---|---|---|---|
| `PDF_TEXT` / `PDF_SCAN` | `"page"` | int，1 起始页码 | quote 须能在该页文本层/视觉解析文本中找到 |
| `EXCEL` | `"row"`（表格单元格）或 `"sheet"`（表标题/散文） | row: int 1 起始行号；sheet: string 工作表名 | Excel 无页码，禁止使用 `"page"` |
| `DOCX` | `"row"`（段落序号）或 `"sheet"`（表格聚合区，T8 约定） | row: int 段落序号；sheet: string 固定区名 | 段落序号含空段计数（T8 实测约定） |

规则：
1. **凡 AI 抽取字段必须有 evidence**；系统默认字段与复核页必填字段无 evidence（它们不在 draft 中，或由系统生成，见 §5）。
2. `quote` 为秩序册原文逐字片段（建议 ≤100 字符）。归一化（去空白、全半角统一）后必须能在对应解析文本中找到；找不到 ⇒ 该字段 confidence 强制降 `low` + warning（实施方案 §5#5，防幻觉主防线）。
3. `ruleMapping.rule` / `roundRules[].rule` 整块共用 ruleMapping 级 `evidence` 数组（规则文字通常成段出现，不逐子项锚定）。
4. **可选 `sheet` 字段（2026-11-16 随 T8 裁决增补，兼容原则内的可选新增）**：多 sheet Excel 的 `source="row"` evidence **应带** `sheet`（精准锚定）；单 sheet 或未带时按宽松语义查"所有 sheet 同行号文本合并"。锚定查找键约定：`sheet` 为空 ⇒ `String(ref)`；非空 ⇒ `sheet + ":" + ref`（仅 row source 使用，page/sheet source 忽略本字段）。解析层须同时产出两种键（合并键 + sheet 前缀键）。
5. **可选 `file` 字段（2026-11-17 多文件上传增补，兼容原则内的可选新增）**：一次上传 1–3 个文件时，evidence **可带** `"file": <int>`（0 起始，对应 `meta.files` 下标）精准锚定来源文件；单文件草稿不产生该字段。锚定查找键约定：多文件解析层额外产出 `file:{index}:{ref}` 与 `file:{index}:{sheet}:{ref}`；带 `file` 时优先精确命中，未带时按既有宽松语义查全文件合并文本（向后兼容）。`meta.files` 为可选文件明细数组（`fileName/docType/pageCount/fileHash`），首个文件为主文件（docType 取其值，pageCount 取各文件之和）。

---

## 4. schemaVersion 语义与兼容原则

- `schemaVersion` 为整数，当前恒为 `1`；转换器与校验器只接受 `schemaVersion ≤ 1`，更大值拒绝并提示升级。
- **兼容原则**：后续版本只允许**新增可选字段**；不得改变已有字段的名称、类型、取值域或语义。任何删除/改名/改义都必须升 major 版本并新开校验器分支。
- 草稿落库时 `tournament_import_draft.schema_version` 记录产生时的版本号（实施方案 §7 V33），续核/提交按该版本解释。
- `expected.json` 评测标注文件同样携带 `schemaVersion: 1`。

---

## 5. 字段总表

**归类口径**：**AI抽取** = 包装对象 `{value, confidence, evidence}`，模型给值；**复核页必填** = 不进 draft，提交时由用户在复核页输入注入（§8.4）；**系统默认** = 不进 draft，由转换器/后端确定。

### 5.1 顶层

| 字段 | 类型 | confidence | 归类 | 映射到 CreateTournamentReq | 备注 |
|---|---|---|---|---|---|
| `schemaVersion` | int | — | 系统默认 | — | 恒 1（§4） |
| `meta` | object | — | 系统默认 | — | `{docType, fileName, fileHash, pageCount}`，解析层生成 |
| `sportType` | extracted int `0\|1` | 有 | AI抽取 | `req.sportType` | 0 羽毛球 / 1 排球；null 阻断（创建工厂:173-177）；排球 ⇒ 团体（:181-184） |
| `participantType` | extracted int `0\|1` | 有 | AI抽取 | `req.participantType` | 0 个人 / 1 团体；决定名册形态（§1）；null 阻断 |
| `tournament.name` | extracted string | 有 | AI抽取 | `req.name` | 非空 ≤128 字（创建工厂:152-158）；null 阻断 |
| `tournament.location` | extracted string | 有 | AI抽取 | `req.location` | ≤255 字，选填，可 null |
| `divisions` | array（仅形态 A） | — | AI抽取 | `req.divisions[]` | 1~16 个（创建工厂:91、:226）；形状见 §5.3 |
| `teams` | array（仅形态 B） | — | AI抽取 | `req.teams[]` | ≥2 队（创建工厂:342-343、:709-710）；形状见 §5.4 |
| `ruleMapping` | object（仅形态 B） | — | AI抽取 | 打包进单个 DivisionSpec | 形状见 §5.5；形态 A 时位于 `divisions[].ruleMapping` |
| `drawMode` / `groups` | extracted（仅形态 B） | 有 | AI抽取 | 顶层 `drawMode` / `groups` → DivisionSpec | 同 §5.5 内对应行；形态 A 时位于组别内 |
| `crossCheck` / `stats` | object | — | 系统默认 | — | 双模型分歧与计数，形状沿用实施方案 §4 草案 |

**复核页必填（不进 draft，见 §8.4）**：`teamMatchTemplate`、`refereePassword`、`adminRefereePassword`、`rankingTemplate`（高级项，可不填）。
**P1 排除（Schema 不含）**：`knockoutSlotOrder`（手写签表）、`drawMode="manual"`、`thirdPlaceRule`。

### 5.2 名册形态 A：`divisions[]`（羽毛球个人赛）

| 字段 | 类型 | confidence | 归类 | 映射到 DivisionSpec | 备注 |
|---|---|---|---|---|---|
| `name` | extracted string | 有 | AI抽取 | `name` | 非空 ≤64 字、赛事内唯一（创建工厂:235-242）；null 阻断 |
| `playerCount` | extracted int `1\|2` | 有 | AI抽取 | `playerCount` | 1 单打 / 2 双打；缺省 1；2 仅本形态合法，其余上下文被后端钳制为 1（创建工厂:249-269） |
| `players[]` | array | — | AI抽取 | `players[]`（PlayerEntry，DTO:261-293） | ≥2 名参赛方（创建工厂:1068） |
| `players[].name` | extracted string | 有 | AI抽取 | `PlayerEntry.name` | 非空 ≤64 字；双打时后端以 `成员A/成员B` 兜底（DTO:277） |
| `players[].seed` | extracted int\|null | 有 | AI抽取 | `PlayerEntry.seed` | 种子号；文档未标种子 ⇒ confidence=null；行首数字=种子与 divisionForm.js `parseDivisionPlayers` 同口径 |
| `players[].members` | string[2]（仅 playerCount=2） | 随组别批次 | AI抽取 | `PlayerEntry.members` | **恰 2 名**（创建工厂:1047）、组合内不同名（:1051）、同组别内一人不得出现在多个组合（:1077）；仅姓名+顺序，无队长/号码概念（:1276-1290 落库仅 name）；原始字符串数组，不逐名包装，锚定逐名执行 |
| `ruleMapping` | object | — | AI抽取 | 见 §5.5 | — |
| `drawMode` | extracted `"auto"\|"manual-groups"` | 有 | AI抽取 | `drawMode` | 缺省 auto；`"manual"` 不在 Schema（P1 排除手写签表）；非法值后端直接报错（创建工厂:597） |
| `groups` | extracted int[][] | 有 | AI抽取 | `groups` | 仅 `drawMode="manual-groups"` 且 `tournamentType=1` 时有效（创建工厂:1386、:1389）；元素 = players 数组下标（0 基），**组内顺序=座次**；校验：组数=slots÷qualifiers（整除）、每组 ≥max(2,qualifiers)、不重不漏全覆盖（divisionForm.js `divisionGroupCount`/`validateDivisionGroups`；创建工厂:1435、:1445-1452） |
| `excluded` | bool，缺省 false | — | **用户操作字段**（无 confidence 包装，不属 AI 抽取） | 转换时跳过该组别 | 2026-11-17 产品决策③：UNMAPPABLE 或不需要的组别，复核页勾选「该组别暂不导入」后置 true；excluded 组别不参与阻断计数；形态 B（单组别顶层）不适用——UNMAPPABLE 即整单退出走人工建赛 |

### 5.3 名册形态 B：顶层 `teams[]`（排球 / 羽毛球团体）

| 字段 | 类型 | confidence | 归类 | 映射到 TeamEntry | 备注 |
|---|---|---|---|---|---|
| `name` | extracted string | 有 | AI抽取 | `TeamEntry.name` | 非空 ≤64 字；null 阻断；≥2 队（创建工厂:342、:709） |
| `seed` | extracted int\|null | 有 | AI抽取 | `TeamEntry.seed` | 同 players.seed |
| `members[]` | array | — | AI抽取 | `TeamEntry.members[]`（TeamMemberEntry，DTO:311-329） | 排球每队 ≥6 人（创建工厂:1181）；羽毛球每队 ≥2 人（:1209）；自定义多项(template=3)每队 ≥3 人（:351） |
| `members[].name` | extracted string | 有 | AI抽取 | `name` | 非空 ≤64 字 |
| `members[].jerseyNumber` | extracted int\|null | 有 | AI抽取（**仅排球**） | `jerseyNumber` | 排球：>0 且队内唯一（创建工厂:1193、:1196），null 阻断；**羽毛球形态必须为 null**（后端强制丢弃，:1171），抽了即校验器 warning |
| `members[].libero` | extracted bool | 有 | AI抽取（**仅排球**） | `libero` | "自由人"标注；羽毛球形态必须省略/false（:1172） |
| `members[].captain` | extracted bool | 有 | AI抽取 | `captain` | **两种运动都必填**；每队恰 1 名（排球 创建工厂:1203-1205、羽毛球 :1217-1219）；0 名 ⇒ 复核页点选（不自动指定），多名 ⇒ 复核页收敛为 1；null 视同 false 但会触发"缺队长"阻断 |

### 5.4 ruleMapping（形态 A 在组别内 / 形态 B 在顶层，结构相同）

| 字段 | 类型 | confidence | 归类 | 映射到 DivisionSpec | 备注 |
|---|---|---|---|---|---|
| `status` | `"OK"\|"NEAR_MATCH"\|"UNMAPPABLE"` | — | 系统默认 | — | 语义见 §6.1；≠OK 时整组别阻断（实施方案 §5#9） |
| `unmappableReasons[]` | `{rawText, field, nearestSuggestion}` | — | 系统默认 | — | status≠OK 时必填 |
| `evidence[]` | evidence[] | — | AI抽取 | — | 规则文字出处，rule 块共用（§3 规则 3） |
| `tournamentType` | extracted int `0\|1\|2` | 有 | AI抽取 | `tournamentType` | 0 纯淘汰 / 1 小组+淘汰 / 2 循环；缺省 0（创建工厂:1380-1382）；null 阻断 |
| `knockoutSlots` | extracted int\|null | 有 | AI抽取 | `knockoutSlots` | 仅 type1；2 的幂 ≥2（:1426）且 **≤ 参赛方数**（:1429）；缺省 8 |
| `knockoutRounds` | extracted int\|null | 有 | AI抽取 | `knockoutRounds` | 仅 type0 显式：1~10 且人数 ∈ (2^(r-1), 2^r]（:1466-1476）；null ⇒ 人数向上取幂（:1474-1476）；type1 由 slots 推导（:1452），draft 中应省略 |
| `qualifiersPerGroup` | extracted int\|null | 有 | AI抽取 | `qualifiersPerGroup` | 仅 type1；∈{1,2,4}（:1432）、slots 整除（:1435）、>2 仅单组（:1443）；缺省 2 |
| `roundRobinRounds` | extracted int\|null | 有 | AI抽取 | `roundRobinRounds` | 仅 type2；∈{1,2} 单/双循环（:1411）；缺省 1 |
| `rule` | raw object（RuleConfig 同形，DTO:331-362） | 共用 | AI抽取 | `rule` | 字段：`bestOf/gamesToWin/pointsToWin/decidingPointsToWin/enableDeuce/capPoint/forceFullGames`；默认值与特殊规则见 §6.3 |
| `roundRules[]` | `[{stageType, roundNum, rule}]` | — | AI抽取 | `roundRules[]`（DTO:364-379） | 作用域契约见 §6.4；启用时全覆盖（创建工厂:899） |
| `rankingPriorities` | extracted string[]\|null | 有 | AI抽取 | `rankingPriorities` | 排名指标优先级；非空 ⇒ 后端转 CUSTOM 配置（排名服务:359-368）；仅 type1/2 落库（创建工厂:859-863） |
| `thirdPlaceEnabled` | extracted bool\|null | 有 | AI抽取 | `thirdPlaceEnabled` | 语义：null = 文档未提及 ⇒ 转换器置 false；type2 禁开（:520）；开启需 ≥4 个淘汰阶段参赛单位（:527）；季军赛规则缺省沿用主规则（:543），故 `thirdPlaceRule` 不进 draft |

### 5.5 系统生成块（不参与抽取）

`meta`（§5.1）、`crossCheck.disagreements[]`（`{path, glm, ds, resolution}`，path 用 §5.2/§5.3 的字段路径，个人赛用 `divisions[i].players[j]...`）、`stats`（`{lowConfidenceCount, nullCount, disagreementCount}`）、`extractionFailures[]`（string 清单：两次重试仍解析失败的段，复核页展示"该段转人工补录"；由编排器写入、随草稿持久化——2026-11-17 增补）。

**复核语义（2026-11-17 产品决策①②）**：低置信字段「确认无误」⇒ 该字段 confidence low→high（经正常草稿保存持久化；机器置信与人工确认后的信任状态同用 confidence 表达，机器原始置信看 job 日志）；多形态文档选定一种后，其余形态提示"分次上传"，不做多草稿。

---

## 6. ruleMapping 专项语义

### 6.1 status 三态

| status | 语义 | 后果 |
|---|---|---|
| `OK` | 秩序册赛制可完整映射到既有引擎（type0/1/2 × 参数全部合法） | 转换器可直接生成 |
| `NEAR_MATCH` | 最近似赛制可表达，但存在需人工确认的取舍（决策 7 半自动） | 阻断提交，直至复核页人工确认修改 |
| `UNMAPPABLE` | 引擎表达不了 | 阻断；`unmappableReasons` 必填；失败样本落 `mapping_failure` 表 |

### 6.2 预置 UNMAPPABLE 触发项（P1）

1. **接力追分赛（羽毛球团体 teamMatchTemplate=2）一律 UNMAPPABLE**：该模板下 RuleConfig 的 `capPoint` 被复用为"每队轮转人数"并钳制 3~12（创建工厂:493-502），bestOf/gamesToWin 被固定 1/1、deuce=false——字段语义整体漂移，模型不可靠。用户侧提示：走人工建赛。
2. 瑞士制、附加赛、跨组别混合赛制等引擎外赛制（实施方案 §0 决策 7）。
3. 手写签表（`drawMode="manual"`）不在 P1 Schema，秩序册若带预排签表 ⇒ UNMAPPABLE 并提示用既有手写签表功能。

### 6.3 rule 取值域与默认值

| 字段 | 羽毛球默认 | 排球默认 | 约束 |
|---|---|---|---|
| `bestOf` | 3 | 3 | 排球 ∈{3,5}，否则后端拒绝（创建工厂:976） |
| `gamesToWin` | 2 | 2 | — |
| `pointsToWin` | 21 | 25 | 常规值；转换器透传 |
| `decidingPointsToWin` | null | 15 | — |
| `enableDeuce` | true | true | — |
| `capPoint` | 30 | 99 | **relay 语义漂移 ⇒ UNMAPPABLE（§6.2）** |
| `forceFullGames` | — | — | **羽毛球恒强制 false**（:1004-1005 非排球忽略入参恒 false）；**排球仅 bestOf=3 允许 true**（:986）；**淘汰轮 scope 一律强制 false**（:959-963）。转换器前置归一：非(排球∧bestOf=3∧小组赛 scope) 一律写 false，防"草稿值≠落库值" |

（默认值常量：创建工厂:81-88。）

### 6.4 roundRules 作用域契约

- 作用域 = `(stageType, roundNum)`；**小组赛恒为 `(0, 0)`**（创建工厂:914，roundRules.js `buildRoundRuleScopes` 同口径——草案示例的 `roundNum:1` 是错的，v1.0 修正）。
- 淘汰轮 = `(1, N)`，N 从 1（第一轮，"X进X/2"）到 log2(容量)（决赛）。容量：type1 = `knockoutSlots`（创建工厂:916-918）；type0 = `1 << knockoutRounds`（:920-929）。
- **全覆盖、不重不漏**：启用时提交的作用域集合必须恰好等于期望集合，缺、多、重都拒绝（创建工厂:888、:892、:899）。
- type2（循环赛）不支持分轮规则（创建工厂:508、:933）；relay 同（:511）。
- `roundRuleEnabled` **不进 draft**：转换器按"`roundRules` 非空 ⇒ true，否则 false"推导（创建工厂:505-514 显式开关 + :877-880 不启用则忽略）。

---

## 7. 完整示例（假名，非真实样本）

### 7.1 形态 A：羽毛球个人赛，两组别（男单=小组+淘汰；男双=纯淘汰，双打组合）

```jsonc
{
  "schemaVersion": 1,
  "meta": { "docType": "PDF_TEXT", "fileName": "示例-春季羽毛球赛秩序册.pdf", "fileHash": "sha256:fake", "pageCount": 8 },
  "sportType":       { "value": 0, "confidence": "high", "evidence": [{ "source": "page", "ref": 1, "quote": "2026 年春季教职工羽毛球赛竞赛规程" }] },
  "participantType": { "value": 0, "confidence": "high", "evidence": [{ "source": "page", "ref": 1, "quote": "设男子单打、男子双打两个组别" }] },
  "tournament": {
    "name":     { "value": "2026 年春季教职工羽毛球赛", "confidence": "high", "evidence": [{ "source": "page", "ref": 1, "quote": "2026 年春季教职工羽毛球赛" }] },
    "location": { "value": "学校体育馆", "confidence": "low", "evidence": [{ "source": "page", "ref": 2, "quote": "比赛地点：学校体育馆" }] }
  },
  "divisions": [
    {
      "name":        { "value": "男子单打", "confidence": "high", "evidence": [{ "source": "page", "ref": 3, "quote": "第一组别：男子单打" }] },
      "playerCount": { "value": 1, "confidence": "high", "evidence": [{ "source": "page", "ref": 3, "quote": "男子单打" }] },
      "players": [
        { "name": { "value": "张三", "confidence": "high", "evidence": [{ "source": "page", "ref": 3, "quote": "1  张三" }] },
          "seed": { "value": 1, "confidence": "high", "evidence": [{ "source": "page", "ref": 3, "quote": "1  张三" }] } },
        { "name": { "value": "李四", "confidence": "high", "evidence": [{ "source": "page", "ref": 3, "quote": "2  李四" }] },
          "seed": { "value": null, "confidence": null, "evidence": [] } },
        { "name": { "value": "王五", "confidence": "high", "evidence": [{ "source": "page", "ref": 3, "quote": "3  王五" }] },
          "seed": { "value": null, "confidence": null, "evidence": [] } },
        { "name": { "value": "赵六", "confidence": "low", "evidence": [{ "source": "page", "ref": 3, "quote": "4  赵六（疑似）" }] },
          "seed": { "value": null, "confidence": null, "evidence": [] } }
      ],
      "ruleMapping": {
        "status": "OK",
        "evidence": [{ "source": "page", "ref": 2, "quote": "单打采用 21 分每球得分，三局两胜，20 平后净胜 2 分，30 分封顶；小组单循环后取前两名进行淘汰赛，决赛前进行三轮淘汰" }],
        "tournamentType":     { "value": 1, "confidence": "high" },
        "knockoutSlots":      { "value": 4, "confidence": "high" },
        "knockoutRounds":     { "value": null, "confidence": null },   // type1 由 slots 推导，省略
        "qualifiersPerGroup": { "value": 2, "confidence": "high" },
        "roundRobinRounds":   { "value": null, "confidence": null },
        "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21, "decidingPointsToWin": null, "enableDeuce": true, "capPoint": 30, "forceFullGames": false },
        "roundRules": [
          { "stageType": 0, "roundNum": 0, "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21, "decidingPointsToWin": null, "enableDeuce": true, "capPoint": 30, "forceFullGames": false } },
          { "stageType": 1, "roundNum": 1, "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 15, "decidingPointsToWin": null, "enableDeuce": false, "capPoint": 21, "forceFullGames": false } },
          { "stageType": 1, "roundNum": 2, "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21, "decidingPointsToWin": null, "enableDeuce": true, "capPoint": 30, "forceFullGames": false } }
        ],
        "rankingPriorities":  { "value": null, "confidence": null },
        "thirdPlaceEnabled":  { "value": null, "confidence": null },  // 文档未提及 ⇒ 转换器置 false
        "drawMode": { "value": "auto", "confidence": "high" },
        "groups":   { "value": null, "confidence": null }
      }
    },
    {
      "name":        { "value": "男子双打", "confidence": "high", "evidence": [{ "source": "page", "ref": 4, "quote": "第二组别：男子双打" }] },
      "playerCount": { "value": 2, "confidence": "high", "evidence": [{ "source": "page", "ref": 4, "quote": "双打比赛，每对两名队员" }] },
      "players": [
        { "name": { "value": "张三/李四", "confidence": "high", "evidence": [{ "source": "page", "ref": 4, "quote": "张三 / 李四" }] },
          "seed": { "value": null, "confidence": null, "evidence": [] },
          "members": ["张三", "李四"] },
        { "name": { "value": "王五/赵六", "confidence": "high", "evidence": [{ "source": "page", "ref": 4, "quote": "王五 / 赵六" }] },
          "seed": { "value": null, "confidence": null, "evidence": [] },
          "members": ["王五", "赵六"] },
        { "name": { "value": "孙七/周八", "confidence": "high", "evidence": [{ "source": "page", "ref": 4, "quote": "孙七 / 周八" }] },
          "seed": { "value": null, "confidence": null, "evidence": [] },
          "members": ["孙七", "周八"] }
      ],
      "ruleMapping": {
        "status": "OK",
        "evidence": [{ "source": "page", "ref": 2, "quote": "双打采用单淘汰制，一局 21 分定胜负" }],
        "tournamentType":     { "value": 0, "confidence": "high" },
        "knockoutSlots":      { "value": null, "confidence": null },   // type0 不用
        "knockoutRounds":     { "value": 2, "confidence": "high" },    // 3 队 ⇒ 4 签位 2 轮
        "qualifiersPerGroup": { "value": null, "confidence": null },
        "roundRobinRounds":   { "value": null, "confidence": null },
        "rule": { "bestOf": 1, "gamesToWin": 1, "pointsToWin": 21, "decidingPointsToWin": null, "enableDeuce": true, "capPoint": 30, "forceFullGames": false },
        "roundRules": [],
        "rankingPriorities":  { "value": null, "confidence": null },
        "thirdPlaceEnabled":  { "value": false, "confidence": "high" },
        "drawMode": { "value": "auto", "confidence": "high" },
        "groups":   { "value": null, "confidence": null }
      }
    }
  ],
  "teams": null,
  "ruleMapping": null,
  "crossCheck": { "disagreements": [] },
  "stats": { "lowConfidenceCount": 2, "nullCount": 9, "disagreementCount": 0 }
}
```

注：形态 A 中顶层 `teams`/`ruleMapping` 必须为 null（§1 规则 2）。`roundRules: []` + `tournamentType=0` ⇒ roundRuleEnabled 推导为 false；type0 的淘汰轮覆盖校验只在启用时执行。

### 7.2 形态 B：排球团体赛，单组别，顶层 teams

```jsonc
{
  "schemaVersion": 1,
  "meta": { "docType": "EXCEL", "fileName": "示例-排球联赛名册.xlsx", "fileHash": "sha256:fake", "pageCount": 0 },
  "sportType":       { "value": 1, "confidence": "high", "evidence": [{ "source": "sheet", "ref": "规程", "quote": "排球联赛采用五局三胜、每局 25 分" }] },
  "participantType": { "value": 1, "confidence": "high", "evidence": [{ "source": "sheet", "ref": "名册", "quote": "各队报名名单" }] },
  "tournament": {
    "name":     { "value": "2026 排球联赛", "confidence": "high", "evidence": [{ "source": "sheet", "ref": "规程", "quote": "2026 排球联赛" }] },
    "location": { "value": null, "confidence": null, "evidence": [] }
  },
  "divisions": null,
  "teams": [
    {
      "name": { "value": "甲队", "confidence": "high", "evidence": [{ "source": "row", "ref": 2, "quote": "甲队" }] },
      "seed": { "value": null, "confidence": null, "evidence": [] },
      "members": [
        { "name": { "value": "张三", "confidence": "high", "evidence": [{ "source": "row", "ref": 2, "quote": "1  张三  主攻  队长" }] },
          "jerseyNumber": { "value": 1,  "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": true,  "confidence": "high" } },
        { "name": { "value": "李四", "confidence": "high", "evidence": [{ "source": "row", "ref": 2, "quote": "7  李四  自由人" }] },
          "jerseyNumber": { "value": 7,  "confidence": "high" }, "libero": { "value": true,  "confidence": "high" }, "captain": { "value": false, "confidence": "high" } }
        // … 排球每队至少 6 人，此处省略 4 行
      ]
    },
    {
      "name": { "value": "乙队", "confidence": "high", "evidence": [{ "source": "row", "ref": 3, "quote": "乙队" }] },
      "seed": { "value": null, "confidence": null, "evidence": [] },
      "members": [
        { "name": { "value": "王五", "confidence": "high", "evidence": [{ "source": "row", "ref": 3, "quote": "2  王五  副攻  队长" }] },
          "jerseyNumber": { "value": 2,  "confidence": "high" }, "libero": { "value": false, "confidence": "high" }, "captain": { "value": true,  "confidence": "high" } }
        // … 省略
      ]
    }
  ],
  "ruleMapping": {
    "status": "OK",
    "evidence": [{ "source": "sheet", "ref": "规程", "quote": "采用单循环积分制；五局三胜，前四局 25 分、决胜局 15 分" }],
    "tournamentType":     { "value": 2, "confidence": "high" },
    "knockoutSlots":      { "value": null, "confidence": null },
    "knockoutRounds":     { "value": null, "confidence": null },
    "qualifiersPerGroup": { "value": null, "confidence": null },
    "roundRobinRounds":   { "value": 1, "confidence": "high" },
    "rule": { "bestOf": 5, "gamesToWin": 3, "pointsToWin": 25, "decidingPointsToWin": 15, "enableDeuce": true, "capPoint": 99, "forceFullGames": false },
    "roundRules": [],                                   // type2 不支持分轮
    "rankingPriorities":  { "value": null, "confidence": null },
    "thirdPlaceEnabled":  { "value": null, "confidence": null },
    "drawMode": { "value": "auto", "confidence": "high" },
    "groups":   { "value": null, "confidence": null }
  },
  "crossCheck": { "disagreements": [] },
  "stats": { "lowConfidenceCount": 0, "nullCount": 7, "disagreementCount": 0 }
}
```

注：形态 B 的 `ruleMapping`/`drawMode`/`groups` 在**顶层**；转换器将其打包为单个 DivisionSpec，组别名固定"默认组别"（创建工厂:99、:268）。羽毛球团体（sportType=0, participantType=1）同结构，但 `jerseyNumber`/`libero` 必须 null/省略（§5.3）。

---

## 8. draft → CreateTournamentReq 转换规则

### 8.1 默认值表（转换器施加，均与后端缺省一致）

| draft 字段为 null/缺省时 | 转换结果 | 溯源 |
|---|---|---|
| `playerCount` | 1 | 创建工厂:1030-1033 |
| `tournamentType` | 0 | :1380-1382 |
| `knockoutSlots`（type1） | 8 | :1422-1424 |
| `knockoutRounds`（type0） | 人数向上取 2 的幂 | :1474-1476 |
| `qualifiersPerGroup`（type1） | 2 | :1427-1428 |
| `roundRobinRounds`（type2） | 1 | :1410-1412 |
| `drawMode` | "auto" | :586-589 |
| `thirdPlaceEnabled` null | false | :519（Boolean.TRUE.equals） |
| `thirdPlaceRule` | 省略 ⇒ 后端沿用主规则 | :543 |
| `rankingTemplate` | 省略 ⇒ 后端按运动/模板兜底（排球 FIVB / 羽毛球团体 TEAM 域 / 其余 BWF） | 排名服务:354-390 |
| `rule` 各子字段 null | 按运动默认（§6.3 表） | 创建工厂:81-88、:966-996 |
| `roundRuleEnabled` | roundRules 非空 ⇒ true，否则 false | :505-514、:877-880 |

### 8.2 形态 A 展开（participantType=0）

`req.sportType = sportType.value`；`req.participantType = 0`；`req.divisions[i] = {`
`name: name.value, playerCount: playerCount.value ?? 1,`
`players[]: { name: name.value, seed: seed.value, members: members(仅 playerCount=2) }`，**双打成员数组原样透传**（后端再校验恰 2/不同名/不重复，创建工厂:1042-1077）；**禁止**给 PlayerEntry 附加 captain/jerseyNumber/libero（DTO:261-293 无此字段，双打成员落库仅姓名顺序 :1276-1290）。
`rule/rule/roundRules/…` 按 §5.4 各行从 `ruleMapping` 取 `.value` 展开；`groups` 仅在 `drawMode="manual-groups"` 时透传；`knockoutSlotOrder`、`thirdPlaceRule`、`rankingTemplate` 恒省略 `}`。

### 8.3 形态 B 展开（participantType=1）

`req.teams[] = { name, seed, members[]: { name, jerseyNumber(仅排球，羽毛球恒省略), libero(仅排球), captain } }`；`req.rule/ruleMapping 各字段` 按 §5.4 展开进**一个** DivisionSpec（name="默认组别"，创建工厂:268）；`req.sportType/participantType` 取顶层值（排球 participantType 恒 1，:181-184）。羽毛球团体时 `teamMatchTemplate` 为复核页注入（§8.4）；排球恒 teamMatchTemplate=0（转换器固定，创建工厂:724-732 路径语义）。

### 8.4 提交时注入（复核页必填，**不进 draft**）

| 字段 | 时机 | 约束 | 溯源 |
|---|---|---|---|
| `refereePassword` | 用户在复核/提交页输入，选填 | ≥8 位数字（正则 `^\d{8,}$`，创建工厂:100、:1626-1631） | 明文禁止落 draft 库：draft MEDIUMTEXT 存 7 天且含未成年人姓名，密码同存即扩大泄露面 |
| `adminRefereePassword` | 同上，选填 | ≥8 位数字；**必须同时设置 refereePassword**（:1572）；**两密码不得相同**（:1575） | 同上 |
| `teamMatchTemplate` | 羽毛球团体（sportType=0 ∧ participantType=1）时用户选择 1/2/3 | 选 2（接力）⇒ **转换中止**（§6.2 UNMAPPABLE）；缺省 1 苏迪曼（:397-411）；template=3 时 `customItems` 亦为用户输入（项数∈{3,5,7}，:431；类型 S/D/MS/WS/MD/WD/XD；displayOrder 从 1 连续，DTO:465-473） | 秩序册极少写模板枚举，误判代价高，故人工拍板 |
| `rankingTemplate` | 高级项，可空 | 空 ⇒ 后端兜底 preset（排名服务:354-390）；合法值：BADMINTON_COMMON_1 / BADMINTON_TEAM_COMMON_1 / BADMINTON_RELAY_COMMON_1 / VOLLEYBALL_COMMON_1（:393-404） | 系统默认已正确，人工仅覆盖特例 |

注入方式：`POST /api/v1/tournament-import/drafts/{id}/submit` 请求体携带上述字段，服务端与 draft 合成 `CreateTournamentReq` 后直调建赛（实施方案 §7）。

### 8.5 阻断清单（null 不许提交 / 不许转换）

1. `sportType`、`participantType`、`tournament.name` 为 null（创建工厂:152-158、:173-191）。
2. 形态 A：任一 `divisions[].name` null；`players.length < 2`（:1068）；`playerCount=2` 时 members 非 2 人（:1047）。
3. 形态 B：`teams.length < 2`（:342、:709）；任一队 captain 非"恰 1 名"（:1203、:1217）；排球队员 jerseyNumber null/≤0/重复（:1193、:1196）或人数 <6（:1181）。
4. 任一 `ruleMapping.tournamentType` null；`status ≠ "OK"`；evidence 锚定未命中的 low 字段未经人工确认。
5. 形态约束冲突（§1 规则 1-3）、relay（§6.2）。
6. 置信配对规则违反（§2，含 evidence 继承后仍不满足者），规则标识 `confidence-pairing`（2026-11-16 裁决补入）。
7. 形态 A 中 `excluded=true` 的组别不参与本清单任何阻断项（其自身 UNMAPPABLE/名单缺陷被排除动作覆盖）；全部组别被排除 ⇒ 阻断（至少导入一个组别）（2026-11-17 产品决策③）。

---

## 10. v1.0 勘误与裁决（2026-11-16，随 T4/T5 实现冻结）

1. **drawMode/groups 位置**：规范位置 = 组别级（形态 A）/ 顶层（形态 B），与 §5.1/§5.2 字段表一致；§7 示例中嵌于 ruleMapping 内属排版失误。实现层兼容双读（优先级：**组别/顶层优先，ruleMapping 兜底**）；**expected.json 标注与 LLM 输出一律使用规范位置**；两处同时出现且值不一致 ⇒ warning，转换器按规范位置取值。
2. **置信配对违反为 blocking**（§8.5 第 6 条），规则标识 `confidence-pairing`。
3. **evidence 继承规则**见 §2 增补段。
4. **形态 A 恒不注入 rankingTemplate**（§8.2，2026-11-16 随 T6 裁决）：SubmitOptions 携带该值时转换器忽略（不报错）；复核页在形态 A 隐藏该字段。teamMatchTemplate 误传形态 A ⇒ IllegalArgumentException。
5. **§7.2 黄金样例省略行提醒**：示例中"…省略 N 行"注释在复制为测试/标注输入时必须补足至排球每队 ≥6 人（§8.5.3），否则触发阻断；§8.1 的 `tournamentType null→0` 默认被 §8.5.4 前置阻断、端到端不可达，保留作转换器内部兜底（dead-default，勿删除）。
6. **名册分片语义**（随 T10 裁决）：解析层无"队伍→行区间"确定性映射，分片按解析单元切 ≤10 行/段、prompt 内按勘探骨架归属，等效达成"单请求 ≤10 行"的精度目标。
7. **relay 短路语境限定**（随 T10 裁决）：仅羽毛球团体（sportType=0 ∧ participantType=1，relay 模板唯一存在的语境）下「接力/追分」类关键词确定性短路 UNMAPPABLE；**「轮转」不作短路词**（排球"轮转发球"为常规术语，全量命中会误杀正常排球秩序册）；其余语境交规则映射 LLM 调用按原文判断。
8. **stats 口径与合成时序**（随 T10 裁决）：`nullCount` 按草稿结构中实际存在的 wrapper 计（结构未出现的字段不计）；confidence 合成为两轮——先合成以消除 pairing 噪音、再跑校验。
9. **多文件上传（2026-11-17 裁决）**：支持 1–3 个文件（xlsx/xls/pdf/docx，单文件 ≤20MB、总量 ≤40MB）。解析层按文件顺序拼接 units 并标记 `fileIndex/fileName`；首个文件为主文件（`meta.docType` 取其值，`pageCount` 取和），`meta.files` 可选列出逐文件明细；evidence 可选 `file`（0 起始），锚定键为 `file:{index}:{ref}` / `file:{index}:{sheet}:{ref}`。**单文件路径保持原行为**（不产 `files`、不带 `file`、不加 `file:` 前缀键、提示词不分节）——既有草稿与评测标注无需迁移。

---

## 9. 下游引用约定

- **校验器（Java）**：blocking/warning 分级与实施方案 §5 清单一致；本文 §8.5 为其 blocking 子集的事实来源；全部校验在后端复算，前端只做即时反馈。
- **评测 `expected.json`**：结构 = 本 Schema 同形投影；每个 AI 抽取字段只保留 `.value`（confidence 恒 `"high"`、evidence 可省略）；系统默认字段按 §8.1 默认值填入（如 `playerCount:1`、`roundRuleEnabled` 推导值）；`meta`/`crossCheck`/`stats` 不出现在 expected.json 中。跑分对比即"草稿抽取值 × expected 值"的字段级 diff（实施方案 §8）。
- 字段名与 DTO/DivisionSpec 逐一同名（§5 各表"映射到"列），转换器不做任何改名翻译。

**评测语义补充（2026-11-16 随 T5 跑分骨架落地，标注与跑分均按此执行）：**
1. §8.1 默认值兜底在 draft 与 expected **两侧幂等执行**——diff 语义 =「转换产物 vs 期望值」，"draft 未抽到但转换器会兜默认"不计为错误。
2. 名册实体**先配对再计错**：expected↔draft 按精确名贪心匹配，剩余按位置结对，每个错实体只计一条（防"漏抽+多抽"双重计数稀释"错必被标"召回口径）。
3. 组别/队伍按**出现顺序**下标配对；expected 标注必须保持与原文出现顺序一致，乱序会级联误报（骨架已知局限）。
4. `ruleMapping.rule` 与 `roundRules[].rule` 为 raw object（§5.4），无独立 confidence——其子字段错误计 flagged（低置信召回分子），**不参与静默错统计**（静默错仅定义在有 confidence 包装的字段上）。
