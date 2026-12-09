# chaos-xs-2026 — 苏迪曼五项羽毛球团体赛 HTTP 混沌引擎

> **靶区**：与「2026南京大学羽毛球新生杯」完全同赛制的仿真赛事（teamMatchTemplate=1 苏迪曼五项子场模式，**不是**接力追分）。
> **设计文档**：[`docs/testing/新生杯团体赛-生产混沌测试方案.md`](../../docs/archive/plans/新生杯团体赛-生产混沌测试方案.md)（赛制事实、护栏依据、18+1 场景语义、12 不变量、开放决策点）。
> **执行者**：本 README 面向接手跑批的 Agent / 工程师。先读设计文档 §1-§3 再动手。

## 0. 当前状态（2026-11-21 夜间战役收官）

- **夜间战役完成**（7 runs / 27,630 动作 / 13 赛事全归档 / 正式赛金丝雀全程 diff=空 / 0 个 5xx / 0 熔断 / 0 限流）。详见 `outputs/chaos-xs-2026/night-20261121/`（CAMPAIGN.md + FINAL_REVIEW.md + MAIN_SESSION_ADDENDUM.md）。
- **产品发现 2 条（均 P2，仓库已修+回归绿，未提交未部署）**：F1 slots 三条英文文案（TournamentControllerIntegrationTest 61 绿）；**F2 过期锁心跳复活**（heartbeatMatchLock 缺过期判定，破坏「提示没锁=一定抢得到」同源保证；MatchLockIntegrationTest 22 绿含新回归）。部署 F2 前需真机复核弱网/锁屏心跳交互。
- 引擎缺陷全部修复并活体收敛至 0 BUG（r5）；深打/心跳/oracle 门控+mini 表/grant 缓存/ticker 摘锁等修复史见 §9 与补遗。
- **下轮待办**：S13 构造性并列专项 + oracle mini 表活体验证（本轮无自然并列未触发）+ O9 槽位显式断言；决策点（O2 归档锁语义/S3b 父锁联动/write 预算）见补遗 §五。
- 接手跑批仍按 §2 命令 + §4 检查单；**跑前必须只读确认正式赛窗口**（截至 2026-11-21 04:34 仍零开赛零锁）。

## 1. 安全红线（违反即停批）

1. **正式赛 / 测试版零写入**：`2123424088301387778`、`2121188794214793217` 硬编码 DENYLIST；引擎每个写请求前断言目标 ∈ 本进程自建白名单，违者 fatal 退出。**不要改这段代码去"方便调试"。**
2. **只操作 `混沌实测_新生杯仿真_<runId>_*` 赛事**；账号只用 §11 固定混沌裁判号 `chaos_ref_test_01~05`（密码 `ChaosRef#2026`，不改昵称/密码）+ 每 run 自建创建者号 `chaos_xs_cr_<runId>`（密码 `ChaosXs#2026`）。
3. **写限流预算**：生产 60 写/分 per IP（POST/PUT/DELETE/PATCH 全口径）、login 20/分。引擎令牌桶默认 50/15，**不要调高**；429 自动退避 5→10→20→30s。**禁止伪造 X-Forwarded-For。**
4. **错密码探针隔离**：referee-auth 错 5 次锁 15 分钟 per (赛事,账号)。引擎只打 1 次错密码（一次性号 ref_05）；不要手工加错密码次数。
5. **服务器侧零部署**：引擎纯本机 Node → HTTPS。不向服务器传任何脚本/JVM（2GiB 夜测事故教训）。
6. **清理 = 归档**（生产无删赛 API）。硬删除需用户放行 + Workbench + 先备份，按 tournaments.json 精确 id，禁 LIKE 宽口径。
7. **熔断即停**：5xx 窗口 / 慢请求占比 / 正式赛金丝雀异常 → 引擎自动停批保留现场。人工介入前不要重启跑批。
8. 仿真名单全合成（`仿真X队队员NN`），**不写真实学生姓名**。

## 2. 命令

```bash
# 冒烟（必须先跑，≈12-15 分钟，1 个 full14 全生命周期 + ~30 探针 + S4/S5 竞态）
node scripts/chaos-xs-2026/run.mjs --profile smoke --run-id xs-smoke-<日期> \
  --base https://api.eunomia.cc

# 冒烟审查
node scripts/chaos-xs-2026/audit.mjs --run xs-smoke-<日期>

# 全量（冒烟 0 BUG 后；6 赛事 × 3 场景轮转 + 完赛驱动 + 归档竞态收尾，≈90-120 分钟）
node scripts/chaos-xs-2026/run.mjs --profile full --run-id xs-full-<日期> \
  --base https://api.eunomia.cc --duration-min 150

# 单场景（调试/复现；赛事形态可选 full14|mini6）
node scripts/chaos-xs-2026/run.mjs --profile full --scenario scenarioEventSeqConflict \
  --tournaments 1 --run-id xs-s8-<日期> --base https://api.eunomia.cc

# 强杀/熔断后人工收尾（--dry 只读报告）
node scripts/chaos-xs-2026/cleanup.mjs --run <runId> --dry
node scripts/chaos-xs-2026/cleanup.mjs --run <runId>

# 本地彩排（可选，需本地后端；限流/熔断同口径）
node scripts/chaos-xs-2026/run.mjs --profile smoke --base http://127.0.0.1:8081 --run-id xs-local-<日期>
```

非法 `--scenario` 名会列出全部场景并非零退出。场景名见 §5。

### 参数

| 参数 | 默认 | 说明 |
|---|---|---|
| `--profile` | smoke | smoke=1 赛事确定性冒烟；full=多赛事场景轮转 |
| `--run-id` | xs+时间戳 | 产物目录名/赛事名/创建者号后缀；**复跑同 runId 会覆盖 tournaments.json，清理依据丢失——复跑换新 id** |
| `--base` | https://api.eunomia.cc | 生产或本地后端 |
| `--tournaments` | smoke 1 / full 6 | full 形态轮换 full14×2+mini6×1 |
| `--shape` | full14 | 单赛事形态（mini6=6队2组×3，4强淘汰） |
| `--duration-min` | smoke 40 / full 150 | 时间预算，到点停批走清理 |
| `--seed` | 20261120 | mulberry32 可复现；缺陷复现用同 seed |
| `--write-per-min` | 50 | 写令牌桶，**勿超 50** |
| `--cleanup` | archive | archive=结束归档全部自建赛事；none=保留现场（调试用，事后必须 cleanup.mjs） |
| `--scenario` | 无 | 单场景模式（full 剖面） |

## 3. 冒烟流程（run.mjs runSmoke，确定性）

1. 金丝雀基线（只读正式赛）→ 账号登录（6 个）→ 建 full14 仿真赛事 → 回读校验（名称/模板/排名非 CUSTOM/队数）→ 铺 ADMIN×1 + SCORER×3。
2. 早期探针：错密码 400 / 未完赛归档 400 / 小组未完赛生成淘汰 400。
3. 第 1 场父场探针密集场：未布阵开赛 400、缺项/人数/重复/外队布阵 400×4、合法布阵、异账号抢父锁拒、同账号顶锁 kicked、旧 token 403、子场错 token 完赛 403、正常完赛、重复完赛 400、小组 3:0 提前结算 400、五项全完赛 5:0 自动结算。
4. 第 2 场父场 **S4**：同账号并发最后两子场完赛 → 父场恰好结算一次、五项计数守恒、零 5xx。
5. 其余 16 场小组驱动完赛 → 排名回读 → 有未决并列则裁定（含覆盖不全 400 探针）→ 手动排签生成淘汰（含 slots 换人 400 探针）。
6. draw-slots 探针：重排成功 → 锁首场淘汰赛 → 再重排必 400（**痕迹含 lock_***）→ 释锁。
7. 首场 QF **S5**：2:2 时手动 settle ⇄ 第 5 子场 finish 并发 → 父场终态唯一 3:2、零 5xx。
8. 驱动全部淘汰（3 胜提前手动结算）+ 三四名 → 赛事 status=2 → 归档 → 归档后写 409 探针。
9. 清理复核 + 金丝雀终检（正式赛 status/archived/knockoutGenerated 与基线一致）。

**冒烟通过标准**：`audit.mjs` 报告 0 BUG / 0 BUG_5XX、必跑探针全覆盖、总账闭合、熔断零触发、金丝雀 diff=空、赛事已归档。

## 4. 跑批前检查单（每次）

- [ ] 只读确认正式赛窗口：`GET https://api.eunomia.cc/api/v1/tournaments/2123424088301387778` → 仍零开赛（groups 18 场 status=0、零锁）则窗口开放；**若已开打 → 停，问用户改期或降载**。
- [ ] 避开正式赛比赛日；full 白天跑（不夜跑）。
- [ ] 上一 run 残留：GET 赛事列表搜「混沌实测」前缀，未归档的先 cleanup.mjs。
- [ ] 冒烟已 0 BUG（full 的前置）。
- [ ] 用户可开 Workbench 时：跑前跑后各看一次 `free -m`（2GiB 服务器，人工巡检）。

## 5. 场景清单（full 轮转池 + 收尾）

| 场景函数名 | 核心断言 |
|---|---|
| scenarioConcurrentLock (S1) | 5 账号并发抢父锁恰 1 成功；持锁者可布阵 |
| scenarioTakeoverRecovery (S2) | 子场同账号顶锁 kicked；旧 token 403；新 token 续裁完赛 |
| scenarioParentChildDualLock (S3) | 同裁判父锁+双子锁并存；异账号抢任一被拒 |
| scenarioCrossAccountChildProbe (S3b) | **OBSERVED 对抗**：异账号 API 直连未上锁子场（UI 路径外）记录现状；父场结算不变量完好 |
| scenarioConcurrentLastTwo (S4) | 同账号并发最后两子场 → 父场恰好结算一次 |
| scenarioSettleRace (S5) | 淘汰 2:2 时 settle ⇄ finish 竞态 → 终态唯一 3:2 |
| scenarioGroupEarlySettle (S6) | 小组 3:0 提前结算 400；五项全完赛才结算 |
| scenarioPasswordRevocation (S7) | 执裁中改密 → 旧锁 403 → 新口令重授权接管 |
| scenarioEventSeqConflict (S8) | 同 seq 同 payload 幂等；异 payload 409；并发同 seq 至多一 409 零 5xx |
| scenarioRestartWhileChildLocked (S9) | 子场被执裁拒重开「正在被执裁」；释锁后重开五项全重置 |
| scenarioLineupStartRace (S10) | 布阵编辑 ⇄ start 行锁串行化；名单整版一致（旧或新） |
| scenarioConcurrentGenerate (S11) | 并发生成淘汰恰 1 成功；首轮集合=晋级者集合 |
| scenarioDrawSlotsRace (S12) | draw-slots ⇄ 锁首场 TOCTOU；锁成功则重排必拒 |
| scenarioOverridesGenerateRace (S13) | 裁定 ⇄ 生成竞态零 5xx；最终收敛（有自然并列才跑） |
| scenarioTeamEditChaos (S14) | 6 并发混改恒 1 队长；删已在阵容队员 400 |
| scenarioArchiveRace (S15) | 完赛后归档 ⇄ 重开/锁对撞零 500；取消归档恢复可写（每赛事收尾） |
| scenarioConcurrentAuth (S16) | 12 并发认证授权恰 1 行 |
| scenarioRemoveRefereeClearsLock (S17) | ADMIN 移除 SCORER 清锁；移除创建者/ADMIN 越权拒 |
| scenarioLockExpiry (S18) | 停心跳 76s 过期接管；旧心跳拒（每 run 一次） |

## 6. 判定口径（actions.jsonl verdict）

| verdict | 含义 | 处置 |
|---|---|---|
| PASS | 预期成功且成功 | — |
| PASS_REJECT | 预期拒绝且拒绝（文案 contains 匹配）或竞态容忍文案命中 | — |
| **BUG** | 预期成功却失败 / 预期拒绝却成功 / 状态码或文案不符 / 断言失败 | 缺陷，走 §8 SOP |
| **BUG_5XX** | 任何 5xx | P1 缺陷 + 计入熔断 |
| ERROR | 网络/超时 | 环境归因，复核后端日志 |
| RATE_LIMITED | 429 限流 | 环境预期，自动退避；持续 >5min 计入熔断 |
| OBSERVED | 对抗探针/清理动作，只记录不判缺陷 | S3b 现状记录 |
| ABORTED | 熔断/超时后未发出的动作 | — |

- 意外「尝试次数过多」（主账号被锁 15 分钟）会以 BUG 浮现——这是信号不是噪声，查谁多打了错密码。
- **文案同步坑**：后端改错误文案必须同步 run.mjs 的 expect.msg/tolerate 与 audit.mjs 期望清单，否则预期拒绝被记 BUG 或真缺陷被吞（测试策略 §10.1.2 同款）。
- 4xx 英文文案会被 audit 单列（应全中文，F2b 口径）。

## 7. 产物

```
outputs/chaos-xs-2026/<runId>/
  tournaments.json   # 自建赛事精确 id 清单（清理唯一依据，勿手改）
  actions.jsonl      # 逐动作流水（口令/token 已脱敏）
  summary.json       # 参数/判定分布/熔断记录/探针结果/赛事清单（心跳 30s 刷写）
  coverage.json      # 动作×次数覆盖
  console.log        # 心跳/场景日志/金丝雀
  report.md / findings.json  # audit.mjs 产出
```

## 8. 缺陷处置 SOP

1. 读 `report.md` 缺陷聚类 → 取 `findings.json` 的 action/path/expect/actualMsg。
2. 同 seed 单场景复现：`--scenario <名> --seed <原seed> --tournaments 1`。
3. 源码溯源（设计文档 §6 端点表有 file:line 索引）。
4. 最小单测先红 → 修复绿 → 全量回归（后端 `mvn test` / 前端 `npm test`）。
5. 修复必须映射设计文档 §8 不变量编号（I1~I12）；合取覆盖按测试策略 §10.2（根因×入口交叉格+对照格）。
6. 提交规范 `type(scope): 一句话结论`；改文案同步探针（§6）。

## 9. 已知设计观察项与台账（不是缺陷，勿当 BUG 修）

- **F1（已修待部署）**：generate-knockout 手动排签三条拒绝文案原英文（TournamentServiceImpl:750/753/758），已中文化（「手动签位数量与淘汰赛签位数不一致」/「手动签位存在重复选手」/「手动签位必须与晋级者集合一致，只能调整位置不能换人」），回归 `TournamentControllerIntegrationTest#generateKnockout_withInvalidSlots_shouldRejectWithChineseMessages`。**生产部署前** audit 英文文案节仍会报 1 条 `probe.knockout.slots换人`，属预期；部署后可把该探针 expect.msg 收紧为中文文案。
- **runId 用户名清洗**：创建者号 = `chaos_xs_cr_<runId>` 小写化并剔除 `[^a-z0-9_]`（后端 `^[a-z0-9_]{3,32}$`），run-id 可含连字符；cleanup.mjs 同口径。首轮 `xs-smoke-20261120a` 因此 FATAL 的现场保留在产物目录（2 条 auth BUG，0 赛事）。
- **record VO 字段口径**：`GET /matches/{id}/record` 返回 MatchRecordDetailVO，**只有 winnerSide 没有 winnerId**；groups/bracket 的 match 对象是实体序列化（含 winnerId）。断言胜方一致性用 winnerSide（run.mjs driveParent 已按此）。
- **羽毛球站位 ≠ lineup-config**（2026-11-21 deepval 教训）：`PUT /matches/{id}/lineup-config` 是**排球专属**（守卫「每队场上必须恰好 6 名队员」+自由人对位）。羽毛球双打站位走 **`lineup_snapshot` 事件**（reason `court_setup`/`court_swap`，站位详情在 `payload.runtime.court`，锚点模型 leftAnchorIndex/rightAnchorIndex∈{0,1}）。深打模式已按此实现；勿再对羽毛球子场调 lineup-config。
- **锁租约与心跳**（同日教训）：75s 租约，深打一个父场（5 子场逐拍事件）可达数分钟——**必须续租**。引擎现有全局 activeLocks ticker（25s 心跳，锁注册/释放注销/失效自摘）；S18 过期接管场景用 noHeartbeat 豁免。fast 模式 22s/父场不会暴露此问题。手工写驱动脚本时同理。
- **events 与 finish 的校验顺序不同**：finish 是状态校验先于锁校验（重复完赛 400「比赛已结束」）；events 是锁校验先于状态校验（完赛后锁已清 → 写事件 403「执裁会话已失效」）。探针断言按此区分。
- **oracle 按组完赛态门控**（2026-11-21 deepval2 调查裁定）：引擎 `markRanksAndTies` 对 **0 完赛小组有意早退**（GroupStandingEngine:556「未开打不裁定」），qualified/tieUnresolved 终态断言只在小组全部完赛时执行；字段统计核算始终执行。串行驱动多组时，组 1 完赛触发 oracle 之际其余组必然 0~1 场完赛——不门控会结构性复发伪 BUG。
- **深打轮预算**：mini6 全深打（deep-ratio 1）实测 ~30min+，duration-min 20 会耗尽→call() ABORTED stub→getRecord 空→伪断言。全深打轮给 ≥40min；混合轮 deep-ratio 0.25 + 50min 充裕。
- **lockMatch 心跳注册与 verdict 解耦**：注册按服务端 `data.success===true` 判定，不看 expect/verdict（observed 期望下 verdict=OBSERVED 但锁可能已拿到，如 S1 并发抢锁；绑 verdict 会漏注册→深打父锁过期连锁）。
- **改密吊销的守卫链顺序**（r3 S7 校准）：write 守卫链 = 权限（requireMatchOperator）→ 状态 → 锁。改密先吊销 grant，旧会话写被**权限守卫**拦（「仅创建者或裁判可以修改该场比赛」）而非锁守卫（「执裁会话已失效」）。S7 探针接受任意 4xx；断言文案时勿假设锁层先触发。
- **S3b**：子场写操作 API 层不校验父锁持有者（UI 路径外可直连未上锁子场）。现状 OBSERVED 记录；是否收紧属用户决策（设计文档 §12-⑥）。
- **finish 不校验 pointsToWin/cap**：后端 validateFinishReq 只校验胜局数/局分一致/非平/退赛契约，单局比分上限由前端状态机保证。HTTP 直送超 cap 比分不会被拒——不要为此加后端断言探针，除非用户决定收紧。
- 跨项兼项允许（后端只校验项内人数/重复/归属）。
- 生产无删赛 API；归档后读仅创建者、写 409。

## 10. 文件

| 文件 | 作用 |
|---|---|
| run.mjs | 唯一执行入口（smoke/full/单场景） |
| audit.mjs | 只读审查 actions.jsonl → report.md/findings.json |
| cleanup.mjs | 独立清理器（强杀/熔断后收尾，--dry 只读） |