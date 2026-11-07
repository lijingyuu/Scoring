# 排球状态机混沌测试与 Agent 接手指南

> **适用对象**：后续接手本仓库的 AI Agent（无论是夜间跑批、白天复现还是自动修复 PR 的模型）。  
> **核心目标**：使接手 Agent 无需翻找代码或浪费大量 Token 盲目猜测，在 1 分钟内建立精准上下文，直接执行排球比赛混沌模拟测试、解析异常报告、定位状态机 Bug 并出具修复代码。

---

## 1. 架构速览与避坑警示（必读）

1. **排球业务逻辑在前端，不在后端**：
    - 核心规则状态机实现于：[`frontend/src/pages/volleyball/composables/useScoreboard.js`](../../frontend/src/pages/volleyball/composables/useScoreboard.js) 与 [`frontend/src/pages/volleyball/match-state.js`](../../frontend/src/pages/volleyball/match-state.js)。
   - 包括：1~6 号位顺时针轮转、自由人自动原进原出（后排上/前排下）、替补换人名额、队长离场选举、决胜局 8 分换边镜像、40 步历史栈撤销回滚等。
   - **⚠️ 严禁去测后端 HTTP 接口或搞微信小程序 UI 自动化**：后端只负责将事件流水存入 MySQL，不校验站位规则；微信小程序 UI 极其脆弱缓慢。本项目已搭建纯无头（Headless）状态机仿真体系，本机实测约 25~40 秒/场（瓶颈在全量状态序列化与存取回环重入，非毫秒级；测试基建的内存/超时修复已落地，过程细节可从 git 历史找回）。

2. **核心工具与文件位置**：
   - **仿真核心库**：`frontend/src/pages/volleyball/scoreboard-fuzzer.js`
   - **环境垫片/Mock**：`frontend/src/pages/volleyball/fuzzer-env.js`
   - **Vitest 集成用例**：`frontend/src/pages/volleyball/scoreboard-fuzzer.test.js`
   - **阵容流程混沌用例**：`frontend/src/pages/volleyball/lineup-flow-fuzzer.test.js`（阵容流程混沌，走 fuzzer-env + useScoreboard onLoad）
   - **命令行执行脚本**：`frontend/scripts/run-fuzz.mjs`（单次）
   - **分块编排器**：`frontend/scripts/run-fuzz-batch.mjs`（百场级以上批量仿真必用，支持断点续跑）
   - **报告输出目录**：`outputs/fuzz-volleyball/`（包含 `fuzz-summary.json` 与 `fuzz-anomalies.json`，批量产物另见 `run-manifest.json` 与 `chunks/<baseSeed>/`）

---

## 2. 常用操作命令

所有命令均在项目根目录或 `frontend/` 目录下执行：

```powershell
# 1. 单场冒烟 / 指定 seed 复现（vitest 启动约 30 秒 + 仿真约 30 秒/场）
npm --prefix frontend run fuzz -- --matches 1 --seed 42

# 2. 少量冒烟（10 场以内可在单 vitest 进程内完成，约 0.5~5 分钟）
npm --prefix frontend run fuzz -- --matches 10

# 3. 大规模批量仿真：分块编排器（百场级以上必须用它，勿用 --matches 1000 单进程硬跑）
#    - 每块独立 vitest 进程（4GB 堆上限 / 块级超时默认 150 分钟，可用 --chunk-timeout 调整），块结束整体释放内存
#    - 支持 --concurrency N 并发执行分块（默认 1，即逐块串行）
#    - 断点续跑：中途中断后重复执行同一命令，已完成块自动跳过
#    - 产物按 baseSeed 归档：chunks/<baseSeed>/chunk-XXX-*.json + 合并视图 fuzz-summary.json / fuzz-anomalies.json
cd frontend
node scripts/run-fuzz-batch.mjs --total 600 --chunk 100 --base-seed 20260916 --concurrency 2
#    进度查看：outputs/fuzz-volleyball/run-manifest.json

# 4. 通过 Vitest 框架执行测试套件
npm --prefix frontend test -- src/pages/volleyball/scoreboard-fuzzer.test.js
```

> ⚠️ **内存陷阱**：单 vitest 进程内每场仿真实测保留约 11MB+（历史遗留浮动垃圾），
> `--matches 1000` 单进程会堆内存超限崩溃。批量仿真请一律走 `run-fuzz-batch.mjs` 分块执行。

---

## 3. 异常产物结构解析

当测试器运行完毕后，会自动在 `outputs/fuzz-volleyball/` 生成两份关键文件：

### 1) `fuzz-summary.json`（总体统计与异常索引）
```json
{
  "baseSeed": 1001,
  "matchCount": 1000,
  "stats": {
    "totalRallies": 128400,
    "totalSubstitutions": 24300,
    "totalUndos": 18200,
    "criticalMatches": 12,
    "suspiciousMatches": 5,
    "cleanMatches": 983
  },
  "criticalSummary": [
    { "matchId": "match_fuzz_1_10974", "seed": 10974, "anomalies": [...] }
  ]
}
```

### 2) `fuzz-anomalies.json`（异常详单与复现动作时序）
包含了所有断言违规场的完整回放链路：
- `seed`: 随机种子（用于 100% 幂等复现）
- `rules`: 赛制参数（bestOf, pointsToWin, capPoint 等）
- `actionHistory`: **从第 1 球到报错球的全部动作流水时序**（如 `SCORE`, `SUBSTITUTION`, `UNDO`, `TIMEOUT`, `CONFIRM_SIDE_SWITCH` 及当时的入参与槽位）
- `anomalies`: 具体违反的业务不变式信息（如 `DUPLICATE_ON_COURT_PLAYER`, `LIBERO_IN_FRONT_ROW` 等）
- `stateSnapshot`: 报错时刻的状态快照（场上球员站位、自由人 runtime、比分、发球方等）

---

## 4. 接手 Agent 的标准作业程序 (SOP)

如果你是一个刚被唤醒接手此任务的 Agent，请严格按照以下 5 步工作流操作：

```
[第 1 步: 读取报告] ──> [第 2 步: 单场复现] ──> [第 3 步: 源码溯源] ──> [第 4 步: 补全单测] ──> [第 5 步: 修复与验证]
```

### 步骤 1：读取并归纳异常报告
- 读取 `outputs/fuzz-volleyball/fuzz-anomalies.json` 中的 `critical` 列表。
- 提取代表性异常类型（例如：重复球员、自由人位置违规、比分超上限等）。

### 步骤 2：使用 Seed 单场高保真复现
在终端运行单场指定 seed 命令，观察报错输出：
```powershell
npm --prefix frontend run fuzz -- --matches 1 --seed <ANOMALY_SEED>
```

### 步骤 3：查看 Action 时序，反查源码
- 查看 `actionHistory` 在出错前发生的操作。重点观察：是否有换人（`SUBSTITUTION`）、连续撤销（`UNDO`）、或决胜局换边（`CONFIRM_SIDE_SWITCH`）。
 - 结合 [`useScoreboard.js`](../../frontend/src/pages/volleyball/composables/useScoreboard.js) 中对应函数定位逻辑漏洞（例如 `selectBench`, `handleCourtSlot`, `rotateCourt`, `settleTeamLibero`, `undo`）。

### 步骤 4：编写最小单元复现测试
- 在 `frontend/src/pages/volleyball/` 下编写一个聚焦该问题的简单回归单测（参考 `match-state.test.js`），确保在未修复时该单测失败（Red）。

### 步骤 5：修改代码并通过验证
- 修改 `useScoreboard.js` 或 `match-state.js`。
- 重新运行回归单测及全量单测：
  ```powershell
  npm --prefix frontend test
  ```
- 确认全绿（Green），生成清晰的 commit 说明。

---

## 5. 经典实战案例参考（双副攻克隆漏洞）

在测试器初次运行中曾抓获一个典型案例，可作为 Agent 排查思维的范本：

* **现象**：第 48 步得分时，报 `DUPLICATE_ON_COURT_PLAYER`，左队场上出现了 2 个 `A_5` 球员。
* **动作轨迹溯源**：
  1. 首发阵容中，副攻 `A_5` 绑定了自由人 `A_8`，自由人自动替换 `A_5` 上场，`A_5` 在场下待命。
  2. 第 41 步执行换人：裁判点击替补席把 `A_5` 换到了 1 号槽位（3号位）。因为 `selectBench` 仅判断了 `!isOnCourt(memberId)`，由于 `A_5` 此时未在场上，系统误认为他是普通可用替补。
  3. 第 48 步执行得分换发球：轮转触发，自由人顺时针转到了前排 4 号位，触发自由人“原进原出”，系统又自动把绑定的 `A_5` 放回了原副攻槽位！
* **修复要点**：在替补名单或 `selectBench` 中，不仅要排除当前在场球员，还必须排除**“当前正被自由人替代在场下的副攻球员”**（该队员正处于自由人激活链路中，不能作为常规替补换上其他位置）。

### 5.1 案例二：换边 + 撤销导致花名册错位（2026-09-17 批次）

* **现象**：600 场批次前 200 场出现 14 场 CRITICAL，全部发生在决胜局换边（`CONFIRM_SIDE_SWITCH`）之后，表现为场上重复球员（自由人克隆）或自由人被换入前排。
* **溯源要点**：`swapSides()` 会原地交换 `leftTeam`/`rightTeam` 花名册引用，但花名册不在历史快照内 → `undo()` 跨越换边边界后名册与球场错位；且 `getPlayerState` 对名册外球员兜底放行为 `BENCH_FREE`，异队/自由人 ID 可被当作普通替补换入。
* **修复**：`undo()` 检测屏侧翻转时同步换回花名册（`useScoreboard.js`）；名册外球员不可选；fuzzer 换人选择器与审计器按 `screenLeftParticipantSide` 解析名册。
* **回归单测**：`side-switch-undo.test.js`（现有 11 用例，含红绿验证）；问题溯源的过程记录已归档至 git 历史。

---

## 6. 用户快捷派发 Prompt 模板（可直接复制使用）

### 场景 A：让新 Agent 自动跑测试并分析报告
 > “请阅读 `docs/testing/排球状态机混沌测试与Agent接手指南.md`。使用 `npm --prefix frontend run fuzz -- --matches 500` 运行 500 场排球状态机混沌测试，分析 `outputs/fuzz-volleyball/fuzz-anomalies.json` 中报告的所有异常，指出最严重的 1~2 个状态机漏洞的原因。”
 
 ### 场景 B：针对昨晚跑出的异常直接出修复代码
 > “请阅读 `docs/testing/排球状态机混沌测试与Agent接手指南.md`。昨晚已经跑完了 1000 场混沌仿真，请读取 `outputs/fuzz-volleyball/fuzz-anomalies.json` 中的异常轨迹，分析为什么会出现断言失败，并在 `frontend/src/pages/volleyball/composables/useScoreboard.js` 中实施修复，最后运行测试验证修复效果。”

---

## 7. 页面级 SFC 挂载测试能力（已实施）

> **状态：共享基建已落地。**
> `frontend/src/pages/volleyball/test-utils/lineup-mount.js` 导出 `mountLineup({ matchId, tournamentId, lockToken })`；`test-utils/volleyball-page-mocks.js` 集中注册 uni/请求/锁/权限/播报等 mock 栈。`lineup-mount-force-full-inherit.test.js` 已改用该 helper，覆盖非空绑定、首局/决胜局换边、第二局屏侧交换继承与「幽灵自由人」对照。
> 触发背景：2026-10-30「决胜局换边丢失自由人」事故（[[排球自由人绑定丢失事故复盘-20261102.md]]）。该缺陷是页面内引用时序问题，记分牌 fuzzer、后端混沌引擎都无法命中。

### 7.1 为什么现有无头体系不够

| 层 | 已覆盖 | 漏掉的 |
|---|---|---|
| `scoreboard-fuzzer.js` | 记分牌加分/撤销/换人/暂停/决胜局换边/重进 | 首发页 `lineup.vue` 的草稿组合顺序 |
| `lineup-flow-fuzzer.test.js` | 跨局决策链、发球交替、绑定继承（走 `swapMatchStateSides`） | 页面按钮点击；`swapStartingSides` 的「先 apply 后换队」时序 |
| `lineup-mount-force-full-inherit.test.js` + `test-utils/` | 页面挂载：非空绑定、G1/G3 换边、G2 屏侧交换继承、幽灵绑定对照；共享 `mountLineup` 与 mock 栈 | 未覆盖首发页其他按钮；绑定/重置动作未点击 |
| `scripts/chaos-2026/run.mjs` | 后端 HTTP 比赛与权限；已补非空绑定跨局持久性场景 | 纯页面交互（0 HTTP） |

结论：页面内组合动作需要**组件挂载级**覆盖，不能靠状态层或 HTTP 层替代。

### 7.2 已落地的最小能力

- 技术栈：`vitest` + `jsdom` + `@vue/test-utils`。
- Mock 边界：`test-utils/volleyball-page-mocks.js` 集中注册 `@dcloudio/uni-app`（onLoad/redirectTo/showToast）、`@/utils/request`、`@/utils/match-lock`、`@/store/auth`、`@/utils/match-guard`、`use-lock-guard`、播报与导航替身。
- 入口：`mountLineup` 按真实页面参数挂载 `lineup.vue` 并触发 onLoad，让 `loadMatch()` 走 mock 的 `GET /record` 与 `GET /lineup-config`。
- 断言：现有用例使用 `wrapper.vm` 快照；长期建议优先黑盒——点击按钮后继续「确认上场」，检查 `request` mock 收到的 `PUT /lineup-config` 请求体，减少对 `<script setup>` 内部命名的耦合。

当前用例形状：

```js
import { mountLineup } from './test-utils/lineup-mount'

const wrapper = await mountLineup({ matchId: 'm_swap_g1' })
const vm = wrapper.vm
vm.swapStartingSides()
await flushPromises()
expect(vm.draftLeftLiberoSetup.libero1Id).toBe('B7')
```

后续扩展仍需补 `data-testid`（或稳定的组件选择器），不要把断言绑在「换边」文案上；改文案不应让测试失效。

### 7.3 运行约束

- 单独跑：`cd frontend && npx vitest run src/pages/volleyball/lineup-mount-force-full-inherit.test.js`。
- **不要与其他 vitest 任务并发跑全量**：页面挂载会共享 jsdom/全局垫片，且并行 agent 跑测试时会互相干扰。
- 挂载用例默认使用**非空自由人绑定** fixture；空绑定只能作为显式对照格（见 [[测试策略.md]] §10.4）。

---

## 8. 换边动作与不变量（已实施）

### 8.1 新增动作 id

| 动作 id | 前置 | 后置断言 | 现状 |
|---|---|---|---|
| `PAGE_SWAP_STARTING_SIDES` / `SWAP_STARTING_SIDES` | 已在首发页；两侧站位完整；绑定非空（默认 fixture） | `screenLeftParticipantSide` 翻转；左右球场镜像；左右花名册引用同步交换；`libero1Id/libero2Id` 随队存活；`pairIndexes` 不漂移 | ✅ 页面挂载 `mountLineup` + `lineup-flow-fuzzer` 每轮强制覆盖一次 |
| `ROTATE_STARTING_LINEUP` | 记分牌 0:0 且未结束/未过渡 | `pairIndexes` 按方向旋转；`libero1Id/libero2Id` 随队存活；入口在出现比分后消失 | ✅ `scoreboard-fuzzer` 每场至少一次；`starting-rotation-adjust.test.js` |

### 8.2 合取矩阵（与 [[测试策略.md]] §10.2 对齐）

| 格 | 构造 | 修复前 | 修复后 |
|---|---|---|---|
| A × B | 非空绑定 + 点换边 | 绑定被清空（红） | 绑定存活（绿） |
| A × ¬B | 非空绑定 + 不点换边 | 绿 | 绿 |
| ¬A × B | 空绑定 + 点换边 | 绿（无信号） | 绿 |
| ¬A × ¬B | 空绑定 + 不点换边 | 绿 | 绿 |

只补 A × B 一格不算完成；至少保留一个对照格证明用例有区分度。

### 8.3 新增不变量（已落地）

`scoreboard-fuzzer.js` 导出 `auditLiberoBindingSurvival(previousState, nextState, scenario, context)`：

- 类型：`LIBERO_BINDING_LOST`
- 级别：`CRITICAL`
- 条件：对一个**非显式编辑**动作（换边、改发球、进入下一局、恢复缓存）前后的同一**参赛方**做比较——动作前绑定合法（id 在名册内、不在场上、`pairIndexes` 完整），动作后 id 变化或为空 → 违规。
- `context.allowPairIndexChange`：仅 `ROTATE_STARTING_LINEUP` 等显式轮次修正使用，仍校验 id 存活。
- `context.allowBindingChange`：仅 `UNDO` 等历史回滚使用。
- `auditStateInvariants(state, scenario, { previousState, ... })` 会自动调用该函数；`lineup-flow-fuzzer` 与 `scoreboard-fuzzer` 已逐步传入前后快照。
- 名册外/在场上/对角不完整的旧绑定被 sanitize 清空属于合法修正，不误报。

同一规则也适用于通用「禁止静默改写」（[[测试策略.md]] §10.3 第 15 条）；目前只覆盖绑定，其他输入类型仍需逐类补断言。

---

## 9. fuzzer 动作空间维护规则

1. **一个按钮，一个动作**：新增用户可见按钮/交互，必须同步 ① 前端 fuzzer 动作词典 ② 后端混沌探针/场景 ③ [[测试策略.md]] §10.1 清单。三者缺一即为覆盖缺口。
2. **改文案的连带责任**：修改后端错误文案时，同步 `scripts/chaos-2026/run.mjs` 的 `expect.msg` / `tolerate` 与 `audit.mjs` 的 `EXPECTED_PROBES`、分类口径；否则会把「预期拒绝」误判为 BUG，或把真缺陷吞进 `PASS_REJECT`。改前端按钮文案时同步页面测试选择器（优先 `data-testid`）。
3. **可见条件也要测**：按钮何时出现（如 `currentGameNo === 1 || currentGameNo === bestOf`）必须作为用例前置断言；只测点击会漏掉入口条件缺陷。
4. **新动作先证明可达**：动作加入 fuzzer 前，先用最小用例证明它能触发目标状态；否则只是「点了一下」。
5. **发布前检查**：换边/继承/恢复类用例是否用非空绑定？新增按钮是否登记？修复用例是否在未修复版本上红过？相关不变量是否同时进入审计器与页面测试？

> 完整规则、当前动作空间盘点与不变量现状见 [[测试策略.md]] §10；后端可达部分的非空绑定跨局持久性场景见 `scripts/chaos-2026/run.mjs` 的 `scenarioLineupLiberoPersistence`（可用 `--scenario scenarioLineupLiberoPersistence` 单跑；需活后端，MySQL CLI 仅部分场景/审计依赖）。
