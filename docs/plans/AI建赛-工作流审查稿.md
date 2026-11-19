# AI 秩序册一键建赛 · 工作流审查稿（供外部 AI/Agent 评估）

> 本文件自包含：审查者无需访问本仓库代码即可理解系统全貌。内容密集、面向机器阅读，不追求人类可读性。
> 生成时间：2026-11-18 23:15（UTC+8）。状态快照截至此时。
> 用途：请外部模型评估工作流设计合理性、识别风险、提出调整/优化建议。文末附「审查引导问题」。
> 隐私：本文件不含任何真实人名（样本含未成年人姓名，已 gitignore，仅计数/结构描述）。

---

## 0. 项目背景与产品定位

- 仓库：`Scoring`（校园/社会俱乐部球类赛事计分与管理系统），Spring Boot 3.3.5 后端 + Vue3 admin-web 管理端 + uni-app 微信小程序裁判端。MySQL（Flyway 迁移）+ MyBatis-Plus。单实例部署（2GiB，无 Redis，锁落库）。
- 既有核心：赛事创建（`TournamentCreationFactory`）、羽毛球/排球计分板、规则引擎、结算、裁判权限、签表/积分榜。
- 本功能「AI 秩序册一键建赛」是新增导入轨道：把真实赛事的**秩序册（竞赛规程 PDF/DOCX）+ 报名名单（XLSX/PDF）**自动解析为结构化草稿，人工复核后一键提交，复用既有建赛 API。
- 产品意向：多校/俱乐部真实使用，非盈利。生态位=学校球类赛会/小俱乐部（专业平台太重、轻量计分器太浅）。
- 运动域：当前仅 **羽毛球（sportType=0）/ 排球（sportType=1）**。第三方运动（田径等）应正确拒绝。沙排（2人队）引擎不支持。
- 参赛形态：**A=个人赛（participantType=0，divisions[].players）**；**B=团体赛（participantType=1，teams[].members）**。

## 1. 功能定义：做什么

输入：1~3 个文件（秩序册 PDF/DOCX + 可选名单 XLSX/PDF）。
输出：一份「中间 Schema v1.0」草稿 JSON（赛事元信息 + 组别/队伍 + 名册 + 规则映射 + 字段级置信度 + 原文证据锚定）。
流程：上传 → 异步解析抽取 → 草稿落库 → 前端独立复核页（字段级展示/编辑/补录/低置信确认/分歧点选/默认值填充/队长收敛/组别排除）→ 提交（草稿经转换器映射为既有 `CreateTournamentReq` → 调 `createTournament`）。

**关键设计原则**：
1. **固定工作流（fixed workflow），不是自由 chat agent**。步骤可枚举（解析→勘探→规则映射→名册→交叉→合成），用编排器确定性串联，不上重 agent 框架。依据：Anthropic/Vercel 官方口径「可枚举步骤用 workflow 勿用自由 agent」。
2. **LLM 零写权限**。模型只产草稿 JSON；提交按钮走用户既有登录态 + 既有建赛 API。模型不直接写库/建赛。受限凭证顺延后续阶段。
3. **置信度不自报**（有论文证据 LLM 自报置信不可靠）。由「规则校验 + 原文逐字锚定 + （可选）双模型交叉」合成字段级 high/low/null。
4. **解析层与 LLM 分离**。Excel 直读（POI）、PDF 文本层抽文本（PDFBox）、DOCX（XWPF）；扫描页 P2 才用视觉模型。名册表格优先确定性解析，LLM 管规则文字与归属。
5. **人工复核是精度最大杠杆**。bbox/页码锚定 + 标黄 + null 分支 + 草稿可存续核。
6. **黄金评测集先行**。28 份真实秩序册标注 expected.json，离线评测驱动修复。

## 2. 流水线阶段（编排器确定性串联）

```
upload(multipart, consent=true)
  → ImportJobService.createJob  [鉴权 AuthGuard.requireUserId; 配额校验; 落 job 行 PENDING; 文件落 data/import/{jobId}_{i}{ext}]
  → 异步线程池（pool max 2）process:
     a. DocumentParseService.parse/parseMulti  [POI/PDFBox/XWPF → ParsedDocument(units, 每 unit 含 source/page/ref/lines); 配额上限页数/文件大小]
     b. ExtractionOrchestrator.extract(ParsedDocument):
        b1. recon 勘探  [docSummary 分片(≤8000字符/片,重叠~500) → LLM 产骨架(sportType/participantType/tournament/divisions或teams/name/location/drawMode/groups); 多片保序合并+重叠区去重]
        b2. ruleMapping 规则映射  [逐组别(A)/顶层(B) LLM 产 ruleMapping; 并行(复用roster旋钮)+下标保序归并; 任务级超时300s]
        b3. roster 名册分片  [按≤10数据行分片; 白名单=骨架实体名; 并行(roster-parallelism,默认1上限6,现4)+段序串行归并(并行==串行); 匿名唯一实体特判]
        b4. crosscheck 交叉  [可选; 现 none 关闭; 同prompt同schema第二模型, 逐字段归一化比对 → disagreements + 降low]
        b5. confidence synthesis 置信合成  [DraftValidator 校验 + 锚定provider复算; high/low/null; 缺证据宁null勿猜; 回填stats/extractionFailures]
        → ExtractionResult(draft JSON)
     c. 落 draft 行 + mapping_failure 行; job COMPLETED（或 FAILED error_code）
  → 前端复核页 GET draft → 编辑 → PUT draft（整份覆盖,不校验）
  → POST submit → ImportDraftService.submit → DraftValidator.validate（阻断清单）→ DraftConverter.convert(draft,SubmitOptions)→CreateTournamentReq → TournamentCreationFactory.createTournament → 回填 submitted_tournament_id
```

失败语义：job FAILED 带 error_code（BUSY/LLM_NOT_CONFIGURED/LLM_QUOTA/FILE_TOO_LARGE/TOO_MANY_PAGES/UNSUPPORTED_DOC/UNSUPPORTED_FORMAT/EMPTY_FILE/PARSE_FAILED/FAILED）。**段级失败**（某 recon 片/某规则映射/某名册片）记入 `extractionFailures[]` 转人工补录，不整单挂（部分骨架降级）。**注意当前缺陷**：recon 全失败仍产空壳草稿但 job 标 COMPLETED（是否应改 FAILED 待决策）。

## 3. 代码结构（backend/src/main/java/com/scoring/backend）

```
config/
  LlmProperties.java        # llm.* 配置绑定：primary/crosscheck 槽位 + providers 池(glm/qwen/deepseek) + timeout/retry/rate-limit/max-concurrent-calls/max-tokens/temperature + tasks.{rule-mapping,recon} + quota.{daily-parse-per-user,max-file-mb,max-pages} + max-calls-per-job + roster-parallelism + debug-dump
  LlmConfiguration.java     # LlmChatClient Bean 装配
  ImportProperties.java     # import.* 存储/清理
  ImportConfiguration.java
controller/
  TournamentImportController.java       # 6 端点（见 §4）
  TournamentImportExceptionHandler.java
domain/entity/  TournamentImportJob / TournamentImportDraft / TournamentImportMappingFailure
domain/vo/      TournamentImportJobVO / DraftSummaryVO / DraftDetailVO / MappingFailureVO
mapper/         3 个 MyBatis-Plus Mapper
service/tournamentimport/
  DraftConverter.java       # convert(Draft,SubmitOptions)→CreateTournamentReq；§6.3 默认值兜底+forceFullGames/decidingPointsToWin 归一；形态A不注入rankingTemplate；接力模板抛RelayUnmappableException
  DraftValidator.java       # validate(Draft)→ValidationResult（§8.5 阻断清单+置信配对+锚定warning）
  RelayUnmappableException.java
  extract/
    ExtractionOrchestrator.java   # 核心编排（~2700行）：extract(ParsedDocument)→ExtractionResult；recon分片mergeRecon；ruleMapping并行callRuleMappings；roster分片callRosterSegments+mergeRoster；normalizeSinglesMembers；warnZeroMemberDivisions；置信合成；配额AtomicInteger CAS+熔断
    PromptBuilder.java            # PROMPT_VERSION="v3"；RECON_SINGLE_PROMPT_VERSION="v2"（单片字节一致）；reconMessages/reconMessagesChunk/ruleMappingMessages/rosterMessages(formA,entityNames,entityCount,seg)；STAFF_ROW_RULE_FORM_B（职员过滤）；spotlighting（不可信文档隔离）+百炼JSON关键词硬约束
    SegmentJson.java              # LLM 响应结构校验：ReconResponse/RuleMapping/RosterFormA/B；validateRosterFormA/B(anonymousUnique重载)；validateReconChunk（分片放宽）
    parse/
      DocumentParseService.java   # parse(byte[],String[,ParseOptions])/parseMulti(List<InputFile>[,ParseOptions])；PDFBox/POI/XWPF；MAX_PDF_PAGES=60/MAX_FILE_BYTES=20MB常量（现可经ParseOptions覆盖）
      ParseOptions.java           # defaults()/unlimited()(评测旁路)/configured(maxPages,maxFileMb)；enforceCaps
      ParsedDocument / InputFile / ParseUnit
    llm/
      LlmChatClient.java          # completeJson/complete(provider,messages[,jsonMode][,LlmCallOptions])；RestClient；429→RateLimitedException独立退避(5/10/20s+抖动+Retry-After)；单例Semaphore全局并发闸(max-concurrent-calls)；stage INFO日志+usage tokens
      LlmCallOptions.java         # 任务级timeout/retry覆盖；NONE/RULE_MAPPING/TASK_RECON；优先级 任务>profile>全局
  job/
    ImportJobService.java         # createJob/getJob/process；parseOptionsOf(LlmProperties)；线程池；配额
    ImportDraftService.java       # listDrafts/getDraft/saveDraft(整份覆盖不校验)/submit(校验+转换+建赛)
    DefaultExtractionRunner.java  # extract 包装
resources/
  application.yml                 # 见 §6
  db/migration/V33__add_tournament_import.sql   # 3 表
  schema-h2.sql                   # H2 测试同步（不走Flyway）
test/.../eval/
  EvalRunnerTest.java             # 离线评测入口（mvn -o -B test -Dtest=EvalRunnerTest）；扫 samples/ 配对 expected+draft
  EvalScorer.java                 # 计分（不可改）：姓名/号码贪心名配对、组别/队伍下标配对、规则逐字段、静默错、低置信召回
  DraftExpectedLoader.java        # 黄金/草稿装载+§8.1默认值镜像（可改,镜像转换器归一）
  EvalFixtureTest / SampleParseDumpTool
```

前端（web/admin-web/src）：
```
views/AiImportView.vue           # 上传向导
views/AiImportReviewView.vue     # 复核页
components/ai-import/
  ReviewBoard.vue                # 复核主板（形态A组别tabs/形态B队伍；deep watch 800ms自动保存PUT；computeReview阻断chips；全部组别默认值按钮）
  RuleCard.vue                   # 规则卡（1003行,字段级展示+编辑；9 wrapper走fillNullValue；裸值rule.*走setRuleField；roundRules作用域表；rankingPriorities有序编辑；默认值按钮；NEAR/UNMAPPABLE/excluded）
  RuleFieldsEditor.vue           # rule 7子项裸值编辑+null默认预览
  TeamTable.vue / PlayerTable.vue / SubmitSettings.vue / EvidenceDrawer.vue / UploadStep.vue / ProgressStep.vue / DraftListPanel.vue
utils/aiImportDraft.js           # 中间Schema读取/补录/确认/分歧落值/队长收敛/排除/computeReview本地预校验/setAllCaptainsDefault/fillRuleDefaults/expectedRoundRuleScopes/validateRoundRuleCoverage/裸值setter
utils/rankingOptions.js          # 排名优先级20枚举中文文案
utils/roundRules.js              # 建赛页分轮工具（ai-import未直接复用）
```

## 4. 关键接口

### 4.1 REST（base `/api/v1/tournament-import`，鉴权 AuthGuard.requireUserId()，未登录401）
| 方法 | 路径 | 入参 | 出参 | 说明 |
|---|---|---|---|---|
| POST | `/jobs` | multipart `files`(1~3,优先)或`file`(兼容) + `consent`(必须true) | `TournamentImportJobVO` | 创建解析任务 |
| GET | `/jobs/{id}` | path id | `TournamentImportJobVO` | 状态轮询（PENDING/EXTRACTING/COMPLETED/FAILED+error_code） |
| GET | `/drafts` | — | `List<DraftSummaryVO>` | 我的草稿列表 |
| GET | `/drafts/{id}` | path id | `DraftDetailVO` | 草稿详情（中间Schema JSON + mapping_failure） |
| PUT | `/drafts/{id}` | body JsonNode（整份Schema） | void | 复核增量保存（**整份覆盖,服务端不校验**） |
| POST | `/drafts/{id}/submit` | body `DraftConverter.SubmitOptions`(可选) | Map（submitted_tournament_id等） | 提交建赛 |

`SubmitOptions`：形态B羽毛球团体注入 `teamMatchTemplate`(1=五场制/2=接力追分[UNMAPPABLE]/3=三场制)/`customItems`/`rankingTemplate`（BADMINTON_COMMON_1/BADMINTON_TEAM_COMMON_1/BADMINTON_RELAY_COMMON_1/VOLLEYBALL_COMMON_1，空=按运动兜底）。形态A恒不注入rankingTemplate。

### 4.2 Java 核心签名
```java
// 解析
ParsedDocument DocumentParseService.parse(byte[] content, String fileName)               // =defaults()
ParsedDocument DocumentParseService.parse(byte[] content, String fileName, ParseOptions) // 产品路径,可配上限
ParsedDocument DocumentParseService.parseMulti(List<InputFile> files[, ParseOptions])
ParseOptions ParseOptions.configured(int maxPages, int maxFileMb)  // <=0逐项回落60/20MB
// 抽取
ExtractionResult ExtractionOrchestrator.extract(ParsedDocument doc)
// LLM
String LlmChatClient.completeJson(String providerName, List<ChatMessage> messages[, LlmCallOptions options])
LlmResponse LlmChatClient.complete(String providerName, List<ChatMessage> messages[, boolean jsonMode][, LlmCallOptions options])
// 校验/转换/提交
ValidationResult DraftValidator.validate(Draft draft)
CreateTournamentReq DraftConverter.convert(Draft draft, SubmitOptions options)
void ImportDraftService.saveDraft(String userId, long draftId, JsonNode body)
Map<String,Object> ImportDraftService.submit(String userId, long draftId, SubmitOptions options)
```

## 5. 中间 Schema v1.0（冻结，只增可选字段+黄金回归）

顶层：`schemaVersion=1, meta{docType,fileName,fileHash,pageCount,files}, sportType, participantType, tournament{name,location}, divisions[], teams[], ruleMapping, drawMode, groups, crossCheck{disagreements[]}, stats{lowConfidenceCount,nullCount,disagreementCount}, extractionFailures[]`。

**Wrapped<T> 包装**：`{value:T, confidence:"high"|"low"|null, evidence:[{source:"page"|"sheet", ref, quote, sheet, file}]}`。confidence∈{high,low}⇒evidence非空（配对规则,否则blocking）。null=未抽取/文档未提及。

- `sportType` Wrapped int：0羽/1排。`participantType` Wrapped int：0个人A/1团体B。
- `tournament.name/location` Wrapped string。
- **形态A** `divisions[]`：`{name:Wrapped, playerCount:Wrapped(1单/2双), players:[{name:Wrapped, seed:Wrapped, members:[姓名,姓名](双打恰2)}], ruleMapping, excluded:bool(用户操作), drawMode:Wrapped(规范位置组别级), groups:Wrapped}`。
- **形态B** `teams[]`：`{name:Wrapped, seed:Wrapped, members:[{name:Wrapped, jerseyNumber:Wrapped, libero:Wrapped, captain:Wrapped}]}`。drawMode/groups规范位置顶层。
- `ruleMapping`：`{status:"OK"|"NEAR_MATCH"|"UNMAPPABLE", unmappableReasons:[{rawText,field,nearestSuggestion}], evidence[], tournamentType:Wrapped(0纯淘汰/1小组+淘汰/2循环), knockoutSlots:Wrapped, knockoutRounds:Wrapped, qualifiersPerGroup:Wrapped, roundRobinRounds:Wrapped, rule:{bestOf,gamesToWin,pointsToWin,decidingPointsToWin,enableDeuce,capPoint,forceFullGames}(裸值), roundRules:[{stageType(0小组/1淘汰),roundNum,rule:{...}}](裸值), rankingPriorities:Wrapped(string[]), thirdPlaceEnabled:Wrapped, drawMode:Wrapped(兜底位), groups:Wrapped(兜底位)}`。
- **drawMode/groups 双读**：规范位置（A组别级/B顶层）优先，ruleMapping内嵌兜底（Schema §10勘误）。
- `crossCheck.disagreements[]`：`{path, glm:值, ds:值, resolution:"glm"|"ds"|"manual"|null}`。
- `extractionFailures[]`：string，段级失败转人工提示。

**规则值域/约束**（DraftValidator + TournamentCreationFactory）：
- tournamentType必填0/1/2。type1需knockoutSlots(2的幂≥2≤参赛方,默认8)+qualifiersPerGroup(∈{1,2,4},整除slots,组数×q≤slots,q>2仅单组,默认2)。type0需knockoutRounds(1..10,人数∈(2^(r-1),2^r])。type2 roundRobinRounds∈{1,2}默认1。
- rule：bestOf羽∈{1,3,5}/排∈{3,5}默认3；gamesToWin=bestOf/2+1默认2；pointsToWin 1..99羽21排25；decidingPointsToWin羽强制null/排1..pointsToWin默认15；enableDeuce默认true；capPoint羽30排99（deuce开:pointsToWin<cap≤99；deuce关:0或≥pointsToWin）；forceFullGames羽恒false/排仅bestOf=3∧小组赛作用域可true，淘汰轮强制false。
- roundRules：启用即全覆盖不重不漏（type1期望{0:0}∪{1..log2slots}；type0{1..rounds}；type2禁）；stageType0恒roundNum0。
- rankingPriorities：20枚举（RankingConfig.Criterion），非空⇒强制CUSTOM覆盖模板，后端自动补末尾得失分比项；空数组合法=走模板兜底；非法/重复/空串⇒400。个人羽留空兜底=BWF_BADMINTON（非COMMON_1）。
- thirdPlaceEnabled：type2禁；开启需淘汰阶段≥4单位。
- drawMode∈auto/manual/manual-groups；manual仅type0；manual-groups仅type1。groups仅manual-groups∧type1，0基不重不漏全覆盖。
- 名册：形态B每队恰1名队长（0名阻断点选/多名收敛，不自动指定）；排球jerseyNumber必填>0队内唯一+每队≥6人；羽毛球每队≥2/3（按模板）；形态A双打members恰2。
- status≠OK⇒blocking（NEAR_MATCH前端确认翻OK；UNMAPPABLE形态A可excluded/形态B退出）。excluded组别跳过一切校验。

## 6. LLM 配置与韧性（application.yml `llm.*`）

- `primary=${LLM_PRIMARY:glm}`，`crosscheck=${LLM_CROSSCHECK:deepseek}`（**现网 env crosscheck=none 关闭交叉**）。
- `providers`池：glm（智谱 open.bigmodel.cn/api/paas/v4/，glm-5.3-flash）/qwen（阿里百炼，qwen3.8-flash）/deepseek（deepseek-flash）。key全env注入不入库。**GLM官方主力固定（用户决策），qwen留开发用**。
- `timeout-millis=180000`（全局），`retry-attempts=2`，`retry-backoff-millis=1000`。
- `tasks.rule-mapping{timeout-millis=300000,retry-attempts=1}`；`tasks.recon{timeout-millis=360000,retry-attempts=2}`（任务>profile>全局）。
- `rate-limit-retry-attempts=3`，`rate-limit-backoff-millis=5000`（429独立退避5/10/20s+≤25%抖动+Retry-After）。
- `max-concurrent-calls=4`（跨job全局Semaphore闸，≤0不限）。
- `max-tokens=16384`（**GLM思考模型completion_tokens含推理token，旧8192被推理吃满致JSON截断**）。`temperature=0.1`。
- `quota.daily-parse-per-user=5`（本地env=0不限），`max-file-mb=${LLM_QUOTA_MAXFILEMB:20}`，`max-pages=${LLM_QUOTA_MAXPAGES:60}`（本地测试env=300）。
- `max-calls-per-job=200`（本地测试env=600；熔断防runaway，超限整单FAILED LLM_QUOTA）。
- `roster-parallelism`（env=4，默认1上限6；现govern名册+规则映射两阶段并行）。
- `debug-dump=false`（开启落target/llm-debug截断prompt/response）。
- **重要绑定坑**：本Boot 3.3.5裸env名绑不到三层嵌套键`llm.quota.max-pages`（须yml占位符`${LLM_QUOTA_MAXPAGES:60}`）；两层键`LLM_MAXCALLSPERJOB→llm.max-calls-per-job`可直接relaxed bind。
- multipart上限20MB/21MB（>20MB需同步放开spring.servlet.multipart）。

## 7. 各阶段技术细节

### 7.1 解析层
PDFBox 3.0.8抽PDF文本层（逐页unit，source=page,ref=页号）；POI 5.5.1读XLSX/XLS（sheet unit，含mergeCells还原）；XWPF读DOCX（段落+表格unit）。docType=PDF_TEXT/PDF_SCAN/XLSX/DOCX等。锚定双键（ref/sheet:ref/file:{i}:ref）。**已知解析缺陷台账**：隐藏文本逐字污染/Big5乱码/表格网格列优先输出(视觉行优先)/竖排单元格拆单字/自定义字体乱码/整页无文本层静默丢名单/页码归属漂移。

### 7.2 勘探 recon
docSummary按页累积非空行；≤8000单片（prompt与v2逐字节一致,RECON_SINGLE_PROMPT_VERSION=v2）；>8000分片（≤8000/片,重叠~500按完整行回溯,多片prompt增「本片为文档一部分」,PROMPT_VERSION=v3）。mergeRecon保序拼接divisions/teams，元信息取各片首个非null，**去重仅限重叠窗口**（实体锚点落片首overlapLines内同名→静默去重；非重叠区同名→保留两者+warning,防误并真实同名）。坏片降级部分骨架不整单挂。recon任务级360s超时。

### 7.3 规则映射 ruleMapping
逐组别(A)/顶层(B)调LLM；输入剔除名册行（减~27.7%）；并行（复用roster旋钮,定长池min(并行度,组数),按下标提交/取回,局部容器主线程保序归并,并行==串行）；任务级300s。prompt要求「文档未提及的参数value输出null,rule内未提及子字段也null」（不诱导填默认）。

### 7.4 名册分片 roster
≤10数据行/片；白名单=骨架实体名（entityDisplayNames过滤null/blank）；prompt「只能归入这些队伍/组别,无法归属一律跳过,不编造」。**匿名唯一实体特判**（entityNames空∧entityCount==1）：改「全部归入该唯一实体,name=null不得编造」+SegmentJson anonymousUnique校验放行name=null+mergeRoster按下标0归并（确定性）。多匿名（count>1）保留跳过+warning宁缺勿乱归。空骨架（count==0）WARN。并行（AtomicInteger配额CAS+段局部缓冲+段序串行归并,并行==串行）。**STAFF_ROW_RULE_FORM_B**：形态B含职称列时members只收选手行,职员(领队/教练/队医/防护员/裁判)不计入;jerseyNumber取选手编号列,编号段不混用。normalizeSinglesMembers：单打组别(playerCount≠2)players[].members空数组[]→null（非空保留暴露真错,双打[]不动）。

### 7.5 交叉 crosscheck（现none）
同prompt同schema第二模型；逐字段归一化比对（数字/去空白/全半角）→disagreements{path,glm,ds}+降low。**匿名模式下空转**（entityIndex空,比对键需改下标,待修）。

### 7.6 置信合成
DraftValidator校验+锚定provider复算（quote归一化唯一定位确定性覆写ref）；high/low/null；锚定未命中/交叉分歧/校验未过⇒low；缺证据宁null勿猜置空记failures；回填stats。

### 7.7 转换/提交
DraftConverter.convert：深拷贝rule/roundRules+§6.3默认值兜底+forceFullGames前置归一+羽decidingPointsToWin强制null+captain/libero null⇒false（toTeamEntry:200）；形态A不注入rankingTemplate；接力模板2抛RelayUnmappableException。DraftValidator.validate产§8.5阻断清单（提交期复算,前端computeReview仅即时反馈）。**PUT draft不校验**（非法值可持久化,仅submit拦截;工厂裸值错误仅400文本无blockings）。

## 8. 评测体系

- 评测集`samples/`28目录（gitignore,含真实姓名含未成年人），各含original.*+expected.json(黄金)+notes.md(标注裁决/解析怪点)。`docs/秩序册样本/`原件。
- 入口`mvn -o -B test -Dtest=EvalRunnerTest`（纯离线,扫samples配对expected+draft,报告samples/_eval/report-latest.md）。
- **EvalScorer语义（不可改）**：status/unmappableReasons不计分；drawMode双读兼容；组别/队伍按出现顺序下标配对；members贪心名配对；roundRules/groups整块JSON相等；静默错=high置信但值错（目标恒0）；低置信召回=错误中被标low/null比例（≥0.95达标）。
- **方法论红线**：不改EvalScorer计分逻辑/不改既有黄金。DraftExpectedLoader可改（镜像转换器归一,G2b先例）。
- **F1虚高陷阱**：形态A欠抽取时F1虚高——Scorer下标配对只评已配对组别内姓名,缺失组别球员不计fn（只记组别缺失错误条数）。报告必须并列真实召回=抽取人数/黄金总人数,用结构核对补盲。
- 样本分类：normal8/roster-only10/partial3/defect3/excluded3/negative1。

## 9. 开发计划与过程

### 9.1 计划阶段
- P0：Schema v1.0冻结+校验器+评测骨架+转换器+V33三表（2026-11-16收口,645测试绿）。
- P1：解析层T8+LlmClient T9+编排器T10+多厂家池T15+六端点T11+前端T12b+多文件T16+黄金标注25/25。退出标准：姓名F1≥0.98/低置信召回≥0.95/静默错=0。
- P2：扫描件视觉解析+解析层缺陷修复（隐藏文本/Big5/图片页/网格列序）。
- P3：受限凭证/ops API（想法一,缓行）。

### 9.2 首测事故与12项修复（2026-11-17晚→18晨,job4~12）
1. 60s read timeout（yml显式60000覆盖Java默认180000,Spring yml优先）→改yml180000。教训：改默认值必grep yml覆盖。
2. A名册源路由（多文件顶层docType=首文件类型,rosterSegments switch只走PDF分支→Excel球员永不进分片）→按单元来源路由+队名别名/sheet-composite回退。
3. 合成层噪声（一侧缺席+空roster误登记分歧,分片循环重复append）→空侧过滤+path去重（21噪声消）。
4. 前端死锁（数组级分歧无点选UI却阻断）→数组级降warning+resolveDisagreementByPath手动回填manual。
5. B规则映射可靠性（输入剔名册行-27.7%+任务级LlmCallOptions 300s/retry1）。
6. C可观测性（extract/llm补Logger stage INFO+重试WARN+debug-dump）。
7. D熔断40→100可配（max-calls-per-job）。
8. E maxTokens 8192→16384（GLM思考模型推理token吃满致JSON截断0字符）。
9. F2锚定ref粒度（名册组ref=整组首行,模型照抄错ref→锚定必MISS→成员全low）→逐行真实ref+quote归一化唯一定位确定性覆写。
10. F3续段上下文（≤10行分片把标题/表头算进去→续段无队标签→prompt无法归属即跳过丢尾部13人）→续段前置组前3行表头上下文。
11. b名册并行（默认关,AtomicInteger配额CAS+段局部缓冲段序串行归并,并行==串行压测无抖动）。
12. G1羽毛球号码抑制（sportType=0 jerseyNumber置null）+G2规则默认兜底（转换器+loader羽deciding=null/forceFullGames归一）。
- 端点终局：qwen中转不稳（job5/6/7全超时）→GLM官方主力+交叉暂关none（用户拍板）。PROMPT_VERSION v2（recon补drawMode/groups索要）。
- **job12满分**（121人F1.000/规则17/17/静默0/召回1.000/零错误）+用户手动提交走通。全量762绿/0败/7skip。

### 9.3 第二轮（2026-11-18,复核体验增强+泛化）
- 板块A规则区重做✅（RuleCard1003行+ReviewBoard,build/49/49/SSR17/17）。板块B队长一键✅。
- 板块C泛化第一批发现+修复：
  - **job14羽个人519人欠抽取**（真实召回32.8%,F1虚高）：docSummary 8000截断→骨架6/29→白名单跳过23组349人静默漏。修=勘探分片v3+规则映射并行+max-calls200+loader镜像。复跑job20/22→29组519人F1.000规则493/493满分。
  - **job15/16 429空壳**：2job并发×并行4打穿账号限额,recon传输失败→全null仍COMPLETED。修=429退避+全局闸4。三job并发实测零429。
  - **job17校运会负样本**：田径第三方运动,模型诚实拒填sportType→校验拒→全null阻断=设计预期✅（黄金故意全null）。
  - **job18排球匿名队全漏**：单队无名→entityDisplayNames过滤null→白名单空→跳过规则全漏members0/14。修=anonymousUnique校验+prompt唯一实体+mergeRoster下标0。复跑→14人。
  - **精度精化**：job20单打members[]形状差10静默→normalizeSinglesMembers归一+loader镜像→0。job21职员混入4静默+号码9/14→STAFF_ROW_RULE_FORM_B prompt→复跑job23→14人14号静默0。captain null⇒false转换器既有行为→loader镜像（14假错消）。
  - **批量阻断修复**：①页数上限没接线（ParseOptions.defaults硬编码60,env无效）+Boot裸env绑不到三层键→ParseOptions.configured+ImportJobService传参+yml占位符,默认60/20MB不变。②GLM慢时段recon~287s>180s超时级联→TASK_RECON 360s/retry2。143测试绿。
- **环境阻断**：GLM endpoint 17点时段性变慢（15-16点稳定满分）；harness安全分类器GLM flash路由17:55–23:06限流~5h挡所有active操作。23:06恢复,23:13带修复重启重跑批1（job29-33在途）。

### 9.4 子agent派发协议（Paseo MCP）
主agent判断/决策/调度，探查/编码派子agent。opencode/deepseek-v4.1-flash-free（额度按日波动,已两次耗尽）→轮换pi/cc-switch-qianwenai-token-plan/qwen3.8-flash（settings仅thinkingOptionId:high,Pi无modeId）→备选pi/zai-coding-cn/glm-5.3-flash。并发≤4。即做即存报告+只读/可写边界+禁mvn全量/触网/密钥/git。**编码红线**：写中文文件禁Set-Content/Out-File默认编码（PS5.1 ANSI/GBK损坏UTF-8,曾写坏yml）,用Edit/Write或WriteAllText+UTF8Encoding($false)。

## 10. 当前状态快照（23:15）

### 10.1 已评测7样本
| 样本 | 姓名F1 | 号码F1 | 规则 | 静默错 | 低置信召回 | 错误数 | 状态 |
|---|---|---|---|---|---|---|---|
| 未来之星羽个人(29组519人) | 1.000 | n/a | 493/493 | 0 | 1.000 | 0 | ✅满分 |
| 亚洲东区排球(1队14人) | 1.000 | 1.000 | 17/17 | 0 | 1.000 | 0 | ✅满分 |
| 新生杯双文件(14队121人) | 1.000 | n/a | 17/17 | 0 | 1.000 | 0 | ✅满分(v3回归锚) |
| 南大校运会(田径负样本) | 1.000 | n/a | 0/0 | 0 | 1.000 | 0 | ✅正确拒绝 |
| 北京传统校羽★(应10组278) | 1.000* | n/a | 0/0 | 2 | 0.833 | 12 | 🔴仅1组1人(recon超时) |
| 2020广东排(应36队427) | 0.000 | 0.000 | 14/17 | 80 | 0.697 | 264 | 🔴10队64 |
| 2019广东排(应30队350) | 0.000 | 0.000 | 15/17 | 21 | 0.913 | 241 | 🔴18队0人 |
*F1虚高（仅1人配对成功,真实召回1/278）。3受损样本根因=GLM慢时段recon超时级联,修复已落盘正在重跑(job29-33)。2页数挡样本(陕西21/广东省青羽)接线修复待重跑。

### 10.2 待跑
normal重2（北京传统校排80队909/气排球44队436,列优先/竖排/网格怪点）+roster-only8（辽宁xls/港公开/东南无锡xlsx/2023全学青/港协杯/YONEX1408/全港3551最大/陕西45OCR931）+partial3（院系杯21队空/2026秩序册校本7队空/市长杯规程NEAR_MATCH）。defect3暂缓（浙江隐藏文本/葛玛兰Big5/北京冠军赛p68图片页,需P2解析层修复）。excluded3（沙排2人队/重庆.doc/番禺未标注）。

### 10.3 测试基线
P1提交前全量762绿/0败/7skip。第二轮targeted累计143+178+86+25绿。**全量基线尚未在第二轮全部修复后重跑**（入库前需）。

## 11. 已知问题与优化方向（供审查者重点评估）

1. **recon全失败仍COMPLETED空壳**：应否改FAILED（可重试语义）？当前空壳可复核但无意义。
2. **mergeRecon非重叠区同名保留**：目录/页眉重复组别名→误保留两者（job24见warning,job14无此问题）。需区分TOC/running-header vs真实同名组别,有误并风险。可能需更大重叠窗或组别感知分片或prompt指示「目录/页眉组别名不计入骨架」。
3. **GLM endpoint时段性慢敏感**：recon 360s×3≈单片最坏18min,慢时段整单耗时大增。recon分片是否应并行（现串行）？换端点/提并行度权衡。
4. **解析层缺陷（P2）**：隐藏文本污染/Big5乱码/整页图片无文本层/表格网格列优先/竖排拆单字/自定义字体乱码。defect3样本因此失真。需坐标直抽/视觉模型/列序重建。
5. **crosscheck关闭**：现none已满分,但置信合成少了交叉维度。重开需提预算（名册×2+规则×2会超200）+修匿名模式比对键（entityIndex空→改下标）。
6. **形态B跨片groups下标**：多片各自给分组明细时内层下标只在该片teams内成立（现取首片+WARN）。跨片manual-groups未真正支持。
7. **libero镜像不对称**：captain已镜像null⇒false,libero未镜像（当前样本无影响,已知口径缺口）。
8. **超大文档调用预算**：全港3551人~400调用,需max-calls>200（测试600）+时间~50min。产品上限/费用/体验权衡。
9. **职员过滤靠模型语义判断**：prompt措辞提高命中率但不保证。若仍混入,下档应让勘探/名册把职称列显式建模（列名识别→只保留值==選手行）,或DraftValidator加「成员含职称关键词⇒warning」。
10. **号码列错位**：job21前5选手行没给号,疑列错位而非不想抽。需「按列对齐」抽取能力（行内多列切分）,prompt只能提命中率。
11. **name消歧**：新生杯/书院杯一名两称,3/4跑对（draft11抽书院杯错）。prompt可加固（非阻塞）。
12. **单匿名组别0成员无告警**：warnZeroMemberDivisions对name空组别continue,匿名唯一组别整轮0成员仍静默。
13. **PUT draft不校验**：非法值可持久化,仅submit拦截,工厂裸值错误仅400文本无blockings。前端computeReview镜像预校验代偿。是否应服务端PUT也校验？
14. **页数上限产品默认**：60页挡多数真实秩序册（常100+页）。本地测试env300,产品默认放宽待决策。
15. **rulesConfirmed提交硬阻断**：默认值是否应要求用户显式确认才提交（更严产品决策,待定）。当前默认值在转换器静默施加（草稿恒null,复核页预览+一键填充）。
16. **沙排2人队/接力追分**：引擎不支持（UNMAPPABLE预置）。是否扩展引擎？
17. **黄金口径**：job21黄金0队长与§5.3每队恰1名提交阻断冲突,该样本只能验字段抽取不能验端到端建赛。

## 12. 红线与约束（审查者须知,不可违反）

- Schema v1.0冻结（只增可选字段+黄金回归）。
- 不改EvalScorer计分逻辑/不改既有黄金expected.json。DraftExpectedLoader镜像归一可改。
- 隐私：samples/与docs/秩序册样本gitignore（真实姓名含未成年人,PIPL未满14敏感个人信息需监护人同意）；报告/聊天/提交绝不复制真实人名；测试用假名。
- 密钥文件backend/config/application.yml、backend/local-env.ps1 gitignore,不读内容/不提交/不发聊天。
- 全量mvn test永不触网（smoke/live默认禁用-Dllm.smoke/-Dllm.live）。H2新表同步schema-h2.sql。
- 工作树全未提交,用户验收后才入库,提交前走对抗审查（adversarial-review）。
- LLM零写权限。提示词模板改动升PROMPT_VERSION并跑黄金回归（v3=本轮未发布开发版,涵盖分片+匿名+职员过滤,提交前一次回归）。
- 编码红线：写中文文件禁Set-Content/Out-File默认编码。

## 13. 审查引导问题（建议外部模型聚焦）

A. 工作流设计：固定workflow+LLM零写+置信不自报+人工复核杠杆，这套架构对「秩序册→建赛」任务是否合理？有无更优范式（如约束解码/结构化输出schema、function calling、两遍抽取）？
B. 置信合成：锚定+校验+（可选）交叉合成high/low/null，是否足够可靠？静默错恒0目标在LLM波动下如何稳健达成？低置信召回≥0.95是否合理阈值？
C. 分片策略：recon≤8000/片重叠500保序合并+重叠区去重，对长文档/目录重复/跨片groups的鲁棒性如何？是否应组别感知分片或并行recon？
D. 名册归属：白名单+跳过+匿名特判+职员过滤，对真实名单（无队名/职称列/编号段/列错位/繁简/重名）的覆盖是否充分？确定性解析vs LLM判断边界？
E. 评测方法论：下标配对+贪心名配对+F1虚高陷阱+静默错/低置信召回指标，是否科学？如何更准确度量泛化（尤其欠抽取）？
F. 韧性：429退避+全局闸+任务级超时+段级降级，对endpoint波动的鲁棒性？recon全失败COMPLETED空壳语义？
G. 解析层：PDFBox/POI确定性解析的缺陷台账（隐藏文本/Big5/图片页/网格列序），P2视觉模型/坐标直抽的优先级与方案？
H. 产品化：60页上限/调用预算/费用/耗时/复核UX/默认值显式确认/引擎不支持赛制，多校自服务的瓶颈与取舍？
I. 安全合规：PIPL未成年人/LLM数据不留存条款/注入防护（spotlighting）/零写权限，是否充分？
J. 工程质量：Schema冻结/测试基线/对抗审查/子agent派发/编码红线，流程是否健全？技术债与重构优先级？

---
（完。本文件供外部AI评估,不含真实人名,可安全分享。如需特定文件/接口/样本细节,可针对性补充。）