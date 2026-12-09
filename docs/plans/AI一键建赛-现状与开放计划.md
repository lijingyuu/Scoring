# AI 一键建赛——现状与开放计划

> 面向对象：用户本人 + 以后接手的 AI agent。
> 写作日期：2026-12-09（基于 feat/h5 分支 `3a4fb51` 时点的代码与发布台账）。
> 本文档只做事实陈述与路径规划，不含任何已执行的生产变更。

## 0. 用户决策（本文档的前提）

**暂不正式面向全体用户开发 / 推广 AI 一键建赛；至多对特定用户开放。**
本文档的目的：把现状、成本 / 风险、"对特定用户开放"的最小路径与上线前必做项记录清楚，供以后决策。在此之前，任何 agent 不应主动"启用"该功能。

## 1. 一句话结论

后端与网页端的 AI 秩序册导入链路（六端点 + 双模型抽取 + 草稿复核 + 提交建赛）已全部上线（后端 release `20261209-201437`、admin-web release `20261209-201717`），但生产 `prod-env.sh` 未配置任何 LLM key，导入入口按设计整体降级为 `LLM_NOT_CONFIGURED`，生产 `tournament_import_draft` 为空表——**功能在线上处于"已部署、未启用"状态**；"按账号资格开放"的现成实现（提交 `4e2f75b`，feat/ops-console）尚未合并进 feat/h5，其依赖的 V35 列 `app_user.ai_import_enabled` 反而已在生产库中。

## 2. 现状盘点表

| 能力 | 代码位置 | 生产状态 | 来源 |
|---|---|---|---|
| AI 导入六端点 `POST /api/v1/tournament-import/jobs`、`GET /jobs/{id}`、`GET /drafts`、`GET /drafts/{id}`、`PUT /drafts/{id}`、`POST /drafts/{id}/submit` | `backend/.../controller/TournamentImportController.java` L30/L49/L66/L73/L80/L87/L95 | 已上线（随 release `20261209-201437`） | `docs/API接口.md` §10.7（L2199）、§11（L2213）；RELEASES §3.2 |
| manualFields 人工复核（V34：`draft.manualFields` 读写、复核快照保存） | `ImportDraftService`、`ManualFields.java`；admin-web `web/admin-web/src/views/AiImportReviewView.vue` + `components/ai-import/ReviewBoard.vue`（1762 行） | 已上线（admin-web release `20261209-201717`，台账注明"含 manualFields 复核台"） | `docs/API接口.md` §10.7；RELEASES §3.3（`web-20261209-admin` 行） |
| 抽取编排器（已拆 10 个阶段类） | `backend/.../service/tournamentimport/extract/`：`RosterSegmenter` / `ReconMerger` / `DocText` / `RuleMappingSupport` / `RosterEvidence` / `RosterMerger` / `RosterDedup` / `EntityResolver` / `CrossChecker` / `DraftSynthesizer`，另有 `ExtractionOrchestrator` / `PromptBuilder` / `SegmentJson` / `ExtractionResult` / `ExtractionAbortException` | 已上线（release `20261209-201437` 内容含"编排器拆分"） | feat/h5 目录树；RELEASES §3.2 备注列 |
| LLM 双槽位 + 厂家预设池 | `config/LlmProperties.java`：`primary`（默认 `glm`）/`crosscheck`（默认 `deepseek`，`=none` 跳过交叉），`providers` 池 glm/qwen/deepseek；key 只走环境变量 | 已部署未启用（key 未配置） | `LlmProperties.java` 类注释与字段；`application.yml` L56–L73 |
| 三层配额 | 每任务调用上限 `maxCallsPerJob=100`；每用户每日 5 次 `quota.dailyParsePerUser`；全局每日 100 任务 `quota.dailyGlobalJobs`（env `LLM_DAILY_GLOBAL_JOBS`）；另有单文件 20MB / 合计 40MB / PDF ≤120 页 | 全局 100 已生效（`e02b694` 随 `20261209-201437` 上线；`prod-env.example.sh` L34 即 `100`） | `LlmProperties.java`（`Quota` 内部类、`maxCallsPerJob` Javadoc）；`ImportJobService.java` L173–L174、L398；RELEASES §4.4"同日其余" |
| LLM key 配置位 | env：`GLM_API_KEY` / `QWEN_API_KEY` / `DS_API_KEY`（`application.yml` L65/L69/L73 空占位）、`LLM_PRIMARY` / `LLM_CROSSCHECK`（L60 附近，有默认值） | **生产 `prod-env.sh` 未配置任何 LLM 变量**（4 个变量 0 个；2026-12-09 发版核实时确认，属服务器侧事实，仓库无法直接核验） | 任务背景核实记录；仓库佐证：`application.yml` 全为 `${...:}` 空占位、`scripts/deploy/prod-env.example.sh` 不含任何 key 行 |
| 生产导入数据 | `tournament_import_job` / `tournament_import_draft` / `tournament_import_mapping_failure`（V33 三表） | **`tournament_import_draft` 为空表**（任务背景核实信息；旁证：唯一入口在 admin-web `/ai-import`，而 admin-web 复核台 12-09 才上线、生产又无 key，不可能成功产出草稿） | 任务背景核实记录；frontend/ 全树 grep `tournament-import` 0 处 |
| 失败分层 | `PARSE_FAILED` / `LLM_NOT_CONFIGURED` / `LLM_QUOTA` / 其余 `FAILED` / `BUSY`；key 未配置时任务创建成功、解析后置 `FAILED(LLM_NOT_CONFIGURED)` | `LLM_NOT_CONFIGURED` 即当前生产实际行为 | `docs/架构.md` §2.4；`ImportJobService.java` L54、L277–L279、L411–L418 |
| 资格门控（V35 `app_user.ai_import_enabled`） | `feat/ops-console` 提交 `4e2f75b`（`AiImportAccessService` 等 18 文件 +394/−15） | **列已在生产库，代码未合并**：2026-12-09 发版因 target 残留 V35/V36 提前应用（生产 Flyway=V36），feat/h5 代码不读该列，用户行为无变化 | RELEASES §4.5（L112–L117）；`docs/数据库.md` L13；`git show --stat 4e2f75b` |
| ops 后台 `/ops`（用户列表 / 资格开关 / 审计） | `feat/ops-console` 提交 `b974e87` + `50a3e3b`（`views/ops/` 12 个页面、独立 JWT、`ops_admin`/`ops_audit_log`/`ops_delete_snapshot` 三表） | 未合并；V36 三表已在生产（同 §4.5 事故），表为空、代码未上线 | `git diff 4e2f75b feat/ops-console --stat`（586 文件 +11132）；RELEASES §4.5 |
| 评测基建（eval） | `backend/src/test/java/com/scoring/backend/eval/`：入口 `EvalRunnerTest`（`@Tag("eval")`，**离线打分器**：读 `samples/*/expected.json` 与 `draft.json` 逐字段 diff，不调 LLM），配套 `EvalScorer`/`DraftExpectedLoader`/`EvalModel`/`EvalReportWriter`/`EvalFixtureTest` 与 `tools/SampleParseDumpTool`（仅解析 dump，无 LLM） | 本地可用（`samples/` gitignored、含真实姓名）；最近一次真实跑分数据为 2026-11-23（见 §6） | `EvalRunnerTest.java` 类注释与主流程；`docs/testing/测试策略.md`"真实样本评测（eval）"一节；`samples/_eval/` 文件比对 |
| 小程序 / H5 入口 | 无：`frontend/src` 全树无 `tournament-import` 引用 | `/tournament-import/*` 不在小程序 2.4.4 契约面内（`docs/testing/小程序2.4.4契约面.md` 0 处），属网页端专属，可自由改动 | frontend grep；契约面文档；RELEASES §4.4（"后端对其调用的约 28 个接口只做加法"） |

## 3. 一次导入的 LLM 调用与成本模型

调用编排（`ExtractionOrchestrator` 类 Javadoc L36–L64，实现即 10 个阶段类）：

1. **勘探**（主力模型）：先做 1 次全文档摘要勘探；长文档再按片勘探（分片重叠约 500 字符完整行，单片输入约 9926 字符），每个分片 1 次主力调用。
2. **规则映射**（主力模型）：形态 A 每组别 1 次、形态 B 顶层 1 次；接力/追分关键词在羽毛球团体语境下确定性短路为 UNMAPPABLE，不调模型。
3. **名册抽取**（主力模型）：按解析单元切 ≤10 行/段，每段 1 次；xlsx 每个 sheet 都是一次名册分片调用（`LlmProperties.maxCallsPerJob` Javadoc：14 队合法导入即可吃掉 40+ 次调用）。
4. **交叉校验**（交叉模型）：仅 `PDF_TEXT`/`EXCEL`/`DOCX`（`PDF_SCAN` 跳过；`crosscheck=none` 跳过全部交叉）；与抽取同 prompt 同 schema 发交叉槽位，逐字段归一化比对，不一致记入 `crossCheck.disagreements` 且该字段降 low。
5. **结构化输出重试**：schema 校验失败带"上次输出+错误说明"重试 1 次，两次失败该段转人工补录（记入 `extractionFailures`），不猜值。

计数与熔断：编排器按"主力+交叉+抽取级重试"计数，默认上限 **100 次/任务**（`llm.max-calls-per-job`），超限抛 `ExtractionAbortException("LLM_QUOTA")` → 任务 `FAILED(LLM_QUOTA)`。HTTP 传输层重试发生在 `LlmChatClient` 内部、不占该计数：5xx/超时重试 2 次、429 专享 3 次（退避 5s→10s→20s）、空内容重试 2 次；进程级全局并发由 `llm.max-concurrent-calls=4`（Semaphore）夹住。（来源：`LlmProperties.java` 各字段 Javadoc；`ExtractionOrchestrator` Javadoc。）

配额三层（`ImportJobService.createJob` 同步校验，顺序**每用户 → 全局**）：

| 层 | 限制 | 超限行为 | 来源 |
|---|---|---|---|
| 每任务 | LLM 调用 ≤100 | `FAILED(LLM_QUOTA)` | `LlmProperties.maxCallsPerJob`；`ExtractionOrchestrator` |
| 每用户 | 每日 5 次解析（按当日创建的任务数计，含失败任务） | 创建时 429"今日解析次数已用完（每日 5 次）" | `ImportJobService.java` L173、L387–L392；`docs/API接口.md` §11 导语 |
| 全局 | 每日 100 任务（全体用户合计） | 创建时 429"今日 AI 解析总量已达上限（每日 100 次）" | `ImportJobService.java` L174、L398–L410；`e02b694` 提交说明 |

未配置 key 时的降级：`llmConfigured()`（`ImportJobService.java` L411–L418）要求主槽位 `isConfigured()`，非扫描类还要求交叉槽位配置（`crosscheck=none` 除外）；不满足则在解析完成后 `fail(job, "LLM_NOT_CONFIGURED")`（L277–L279）。注意该路径**已消耗当日配额**（配额按当日创建数计），用户会看到任务 `FAILED(LLM_NOT_CONFIGURED)`。

成本测算方法（当前无精确单价记录，不编数字）：`EvalRunnerTest` 是离线打分器，**没有 token 统计**，不能直接用它测算成本。可行办法：配置 key 后跑一次真实导入，从 `LlmChatClient` 的每次调用 INFO 日志读取 profile/model/attempt/输入输出字符/**usage prompt+completion tokens**/HTTP 耗时（`LlmChatClient.java` L338–L339 明确该日志格式），或开 `llm.debug-dump=true` 把截断后的 prompt/response 与 `promptTokens`/`completionTokens` 落盘 `target/llm-debug`（`LlmChatClient.java` L404–L405）；再按所选厂家/中转端点单价换算，并把"每份样本调用次数 × token 数"记入本节。

## 4. 开放给特定用户的最小路径（推荐方案）

### 4.1 移植资格门控：cherry-pick `4e2f75b`

`git show --stat 4e2f75b`（2026-12-01，"AI 一键建赛按账号资格开放，默认全员无资格"）共 18 文件 +394/−15：

| 文件 | 改动 | 说明 |
|---|---|---|
| `service/tournamentimport/AiImportAccessService.java` | 新增 49 行 | `isEnabled`/`requireEnabled`；拒绝文案「当前账号暂未开通 AI 一键建赛资格」刻意避开 admin-web 鉴权失效正则（`/401|登录态已失效|请先登录|无效token/`）。**取 4e2f75b 版本**（V35 口径）；ops 线现版 54 行多了 V36 到期判定，最小路径不取 |
| `service/tournamentimport/job/ImportJobService.java` | +8 | `createJob(List)` 首行 `requireEnabled(userId)`——先于同意书/文件校验，不落 job、不进 LLM、不计当日配额；草稿查看/保存/提交不受限 |
| `domain/entity/User.java` | +6 | `aiImportEnabled` 字段 |
| `domain/vo/UserProfileVO.java` + `service/impl/UserServiceImpl.java` | +11 / +1 | `/users/me` 与 `/auth/profile` 回传 `aiImportEnabled`（`UserServiceImpl.toVO` L59 处加一行） |
| `security/DevMockAuthFilter.java` | +23 | dev 模拟账号默认开通（`DEV_AI_IMPORT_ENABLED`） |
| `db/migration/V35__add_user_ai_import_enabled.sql` + `schema-h2.sql` | 新增 8 行 / +1 | V35 文件与生产已应用版本逐字节一致（RELEASES §4.5 核实），带入 feat/h5 无副作用且让下次发版 jar 与生产 `flyway_schema_history` 对齐 |
| 测试 5 个文件 | 新增 2 / 修改 3 | `AiImportAccessServiceTest`（77 行）、`AiImportTestUsers`（35 行）等 |
| `web/admin-web/src/views/AiImportView.vue` / `LobbyView.vue` | +26 / +23 | 大厅入口卡与 `/ai-import` 上传区按 `aiImportEnabled` 锁定，**默认拒绝**（未回传 true 即锁定） |
| `docs/API接口.md` | +46 | §10.8、`/users/me` 字段、403 说明、附录 A 端点行 |

与 feat/h5 的冲突点（依据 `git diff 4e2f75b^ feat/h5` 实测）：

- **`ImportJobService.java`（唯一实质冲突）**：feat/h5 在 `4e2f75b` 之后加了全局日配额（`e02b694`，+18 行：L173–L174 调用点、L398 方法）。cherry-pick 时构造器与 `createJob` 开头上下文相邻，需手工对齐；语义保持 `requireEnabled` 在最前，全局配额调用保持在每用户配额之后。
- **`DevMockAuthFilter.java`**：ops 线后续把 else-if 改成了 dirty-flag 重构（diff 23 行）；feat/h5 现版是简单结构（L57–L79）。**按 feat/h5 现版处理**：只加 `DEV_AI_IMPORT_ENABLED` 常量与列赋值，不引入 ops 线的重构。
- **`docs/API接口.md`**：feat/h5 该文件 12 月大改（§10.7 manualFields、57 端点契约快照），+46 行需手工移植到现版 §10.7/§11/附录 A。
- 其余涉及文件（`User.java`、`UserProfileVO.java`、`UserServiceImpl.java`、`schema-h2.sql`、`AiImportView.vue`、`LobbyView.vue`、测试目录）自 `4e2f75b` 父提交以来 feat/h5 未改动，可干净套用。

### 4.2 生产配置 LLM key（不写值，只列变量名）

在服务器 `/opt/scoring/backend/deploy/prod-env.sh` 增加（模板 `scripts/deploy/prod-env.example.sh` 当前仅含 `LLM_DAILY_GLOBAL_JOBS='100'`，无 key 行）：

- 必填：`GLM_API_KEY`（主槽位默认 glm）、`DS_API_KEY`（交叉槽位默认 deepseek）；如换厂家/中转端点，另配对应 profile 的 api-key/base-url/model（`application.yml` L60–L73 的占位结构）。
- 可选：`LLM_PRIMARY` / `LLM_CROSSCHECK`（切槽位；`LLM_CROSSCHECK=none` 可先单模型试运行）、`LLM_DAILY_GLOBAL_JOBS`（建议开放初期调低，如 100→10）、`LLM_TASKS_RECON_*` / `LLM_TASKS_RULE_MAPPING_*`（传输参数覆盖）、`LLM_ROSTER_PARALLELISM`（默认串行，≤6）。
- 顺手必查：`IMPORT_PURGE_ENABLED`（`application.yml` L150，**默认 false**，prod 模板未设——不开则 `ImportPurgeScheduler` 不注册，7 天过期清理实际不会跑；架构 §2.4 描述的"删文件并置 EXPIRED"以该开关为前提）。

### 4.3 重启后端

属 `eunomia-release` 发布流程（`scripts/deploy/deploy-backend.ps1`）：必须 `mvn clean package`（RELEASES §4.5 处置条款 + `d619be1` 门禁），部署后按台账 §2 规则记录 release 行。

### 4.4 在哪里给特定用户开资格（二选一）

**推荐：ops 后台（feat/ops-console 的 /ops 子系统）。** 理由：

1. feat/h5 的 admin-web **没有任何用户管理页**（`web/admin-web/src/views/` 仅 8 个视图，无 Users），新建"用户页"等于从零写列表/搜索/详情/开关；
2. ops-console 已实现用户列表（keyword/资格过滤/openid 打码）、详情、资格开关（缺省不改、显式 null 清空）、批量开关与审计（动作 `user.ai_import.set`），鉴权独立（`ops_admin` 表 + 独立 JWT + `OPS_INIT_*` 引导首管理员），不与 app_user 登录链路互相干扰；
3. 生产库 V36 三表与 `ai_import_granted_at/expires_at/note` 元数据列已就位，迁移文件与生产逐字节一致，合并后"开资格"是点开关并留审计痕，而非手工 SQL。

代价与注意：ops 线 `4e2f75b..feat/ops-console` 仅 3 个功能提交（`b974e87` 骨架+V36、`50a3e3b` 全量落地、`cc18034` 方案文档），但 `50a3e3b` 对共享文件有侵入（`MatchSettlementService.java` 重构 139 行、`ProductionStartupChecker.java`、`application.yml`、admin-web `main.js`/`package.json`、API接口.md §10.9），整线合并需解这些冲突，估 2~3 人日；若走此路，建议按提交摘取 /ops 子系统而非整分支 merge，并保持 `restartMatch` 用户侧行为与文案零改动（该提交自述"10 个既有测试类回归全绿"）。

**过渡方案（ops 线未合并前）**：首例开通用一次性受控 SQL `UPDATE app_user SET ai_import_enabled=1 WHERE id = ...`（V35 列已在生产、feat/h5 合并 4e2f75b 后即可生效），无审计无界面，仅作过渡；正式开放前应落 ops 界面。

### 4.5 复核台入口按资格显示/隐藏

`4e2f75b` 已包含：admin-web 大厅入口卡与 `/ai-import` 上传区按 `/users/me` 回传的 `aiImportEnabled` 锁定（默认拒绝），草稿复核页（`AiImportReviewView`/`ReviewBoard`）**不设资格门槛**——资格被取消后用户仍能查看/保存/提交已产出的草稿，不丢数据（`AiImportAccessService` Javadoc）。`/users/me` 新增可选字段属于 2.4.4 契约"只做加法"允许范围（RELEASES §4.4），冻结的小程序客户端不读该字段、无影响。

### 4.6 工作量估算

| 事项 | 估算 |
|---|---|
| cherry-pick `4e2f75b` + 冲突处理 + 本地全量 `mvn test` 回归 | 0.5 人日 |
| 生产配 key（含账号/中转端点选择、预算复核、`prod-env.sh` 修改、`IMPORT_PURGE_ENABLED` 决策） | 0.5 人日 |
| `eunomia-release` 发版 + 冒烟（含 LLM_NOT_CONFIGURED → 成功态的端到端验证） | 0.5 人日 |
| 首例开资格（过渡 SQL） | 分钟级 |
| （可选）合并 /ops 子系统获得界面化开资格 + 审计 | 2~3 人日 |

**最小路径合计约 1.5 人日**（不含 ops 界面；含则约 4~5 人日）。

## 5. 上线前必做清单

1. **eval 跑分留档**：在就绪样本（20 份，见 §6）上重新生成 `draft.json`（真实导入）并跑 `cd backend && mvn test -Dtest=EvalRunnerTest`，记录每份准确率（姓名/号码 F1、组别归属、规则映射全对率）、**静默错数（目标恒 0）**、低置信召回（≥0.95 达标）、单份耗时与 token（从 `LlmChatClient` INFO 日志或 `llm.debug-dump` 汇总）。注意：`EvalRunnerTest` 只对已有 `draft.json` 离线打分，换 prompt/模型后必须先重新生成草稿再打分。
2. **预算复核**：按 §3 的调用模型估算单份成本（复杂文档 40+ 调用 × 双模型 × thinking token），确认 `LLM_DAILY_GLOBAL_JOBS` 封顶值与账号月预算；如有中转端点，确认其 429/超时率（`llm.roster-parallelism` 开启前必须实测，`LlmProperties` Javadoc 建议先以 4 观察）。
3. **隐私与数据同意**：上传强制 `consent=true`（否则 400）；真实姓名属个人敏感信息，样本与草稿只落 `import.storage-directory`（默认 `./data/import`，gitignored）、不落库不进 git；确认 `IMPORT_PURGE_ENABLED=true` 使 7 天过期清理生效；真实姓名只允许存在于 `samples/` 树内（eval 约定，`docs/testing/测试策略.md`）。
4. **失败与支持路径**：向被开放用户写明各失败码的含义——`LLM_NOT_CONFIGURED`（服务端未配 key）、`LLM_QUOTA`（单任务调用超 100）、429 两种文案（每用户 5 次/日、全局 100 次/日）、`PARSE_FAILED`（解析失败）、存在 `PENDING` mappingFailure 时提交被拒；并指定问题反馈渠道（用户本人）。
5. **回退方式**：清空 `prod-env.sh` 中的 LLM key 并重启即整体降级（新任务全部 `LLM_NOT_CONFIGURED`）；把资格列清 0 即对该用户关闭（已产草稿仍可处理）；两者均不涉迁移回滚（V35/V36 均为加法、代码不读也不影响）。

## 6. 评测基建现状（实测数据）

- **就绪样本数：20 / 28**（实测：`samples/` 下 28 个样本目录中，20 个同时具备 `expected.json` 与 `draft.json`；与 `report-latest.md` 头部"参评样本：20；跳过：8"一致）。
- **最新报告**：`samples/_eval/report-latest.md`，生成时间 2026-12-09 20:06:32；正文与 `report-round5-final-v7.md`（2026-11-23 13:52:58）**逐字节一致（仅时间戳不同）**，即最近一次真实跑分数据产生于 2026-11-23，12-09 只是重渲染。报告无独立结论段，结论从总表归纳：20 份中 **13 份姓名字段 F1=1.000**（南大校本/双文件 3 份与多数中小型报名/名单类全对）；**6 份官网来源样本严重失败**（姓名 F1 0.000~0.820，静默错 76~898，集中在排球秩序册与大型名单）；**11/20 份静默错非零**（high 置信但值错，目标恒 0）；**6/20 份低置信召回低于 0.95 达标线**（最低 0.534）。
- 推论：对"特定用户"开放前，至少要明确其真实秩序册接近哪一类样本——校本/中小名单类表现接近满分，官网排版复杂样本（尤其排球）当前质量不可接受，会以 high 置信产出错误草稿。

## 7. 备选方案与不做的事

- **全员开放：不建议。** 理由：① 抽取质量在官网来源复杂样本上未达标（§6：6/20 失败、静默错数百），静默错意味着用户复核时也难以察觉，直接建出错赛进入生产库（当前 242 用户 / 85 赛事 / 3,809 场比赛的真实数据）；② 成本敞口：网页端开放注册（`REGISTRATION_ENABLED` prod 默认 true），虽有全局 100 任务/日 + 每任务 100 调用封顶，但全员使用时日成本上限可观且事先无实测单价；③ 运维面：失败申诉、配额争议、隐私问询都还没有支持流程。
- **自然语言建赛 Agent（tool calling）：暂缓。** 当前产品形态是"秩序册文件 → 草稿 → 人工复核 → 提交"，仓库内没有任何对话式建赛的代码、prompt 或迁移；且 thinking token 成本高、不可控，与 §0 决策相悖。
- **不新增迁移。** V35 `app_user.ai_import_enabled` 已在生产；资格元数据列（granted_at/expires_at/note）已随 V36 在生产；两者对应代码分别来自 `4e2f75b` 与 ops 线，合并即可，不需要新迁移。若将来确需新迁移，**从 V37 起编号**，且 V35/V36 两个文件不得改动（`docs/数据库.md` L13；RELEASES §4.5）。

## 8. 决策清单（给用户勾选）

- [ ] 是否开放：□ 本期不开放（维持现状） □ 对特定用户开放（走 §4 最小路径）
- [ ] 开放给谁（名单）：＿＿＿＿；有效期（V35 列无到期语义，若需到期须合并 ops 元数据列代码）：□ 长期 □ 至 ＿＿＿＿
- [ ] 预算上限：`LLM_DAILY_GLOBAL_JOBS` 调低为 ＿＿；账号月预算 ＿＿；模型档位（默认 glm+deepseek 双槽位 / 先 `LLM_CROSSCHECK=none` 单模型）
- [ ] 是否先跑 eval（建议必跑）：□ 是，按 §5-1 记录后再开放 □ 否（仅限校本类样本场景）
- [ ] 谁来开资格：□ 用户本人（过渡 SQL） □ ops 后台（需先合并 /ops 子系统）
- [ ] `IMPORT_PURGE_ENABLED` 是否置 true：□ 是 □ 否（需说明替代清理方案）
- [ ] 回退预案确认：清 key 重启整体降级 / 资格列清 0 单用户关闭（已知晓）

## 9. 给以后 agent 的注意事项

1. **不要为了"启用"去改 2.4.4 契约面**：`/tournament-import/*` 六端点不在契约面内（`docs/testing/小程序2.4.4契约面.md` 0 处），属网页端专属，可改；`/users/me` 等被冻结小程序调用的端点只做加法（加可选字段如 `aiImportEnabled` 允许，改名/删字段/改语义/状态码/文案不允许）。
2. **改 prompt / 换模型后必须跑 eval**（`docs/testing/测试策略.md`"换模型 / 改 prompt 必跑"），且记住 `EvalRunnerTest` 是离线打分器——先重新生成各样本 `draft.json`，再打分；报告写 `samples/_eval/report-latest.md`。
3. **所有 LLM 调用必须经 `LlmChatClient`**：全局并发 Semaphore（默认 4）、5xx/超时/429/空内容分层重试与退避、usage token 日志、debug-dump 都在该客户端内实现；不要另起 HTTP 客户端绕过它们。
4. 新迁移从 **V37** 起编号；`V35__add_user_ai_import_enabled.sql` / `V36__add_ops_console.sql` 两文件不得改动（生产已应用，校验和须与 feat/ops-console 版本逐字节一致）。
5. 构建一律 `mvn clean package`（`d619be1` 门禁会拦截 target 残留迁移；V35/V36 事故见 RELEASES §4.5）。
6. 小程序渠道已冻结（2.4.4，不再提审），AI 导入的入口与 UI 只做在 admin-web / H5；拒绝文案不得命中 admin-web 鉴权失效正则（`/401|登录态已失效|请先登录|无效token/`），否则 403 会被前端当登录过期清 token。
7. 在 §0 决策变更（正式开放）之前，不要主动配置生产 key、不要合并不相关分支、不要"顺手"打开任何被本方案列为"待拍板"的开关。
