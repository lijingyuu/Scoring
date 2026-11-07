# chaos-2026 排球引擎与夜间执行手册

> 适用对象：夜间跑批 Agent、白天复现/修复者、后续维护者。
> 目标：用数小时、数千场真实 HTTP 比赛，把「双级裁判权限 + 管理员/创建者操作 + 赛事状态机」轰一遍，并产出可逐条复现的问题清单。
> 本手册由原「权限混沌测试交接」「第二实例部署与混沌执行」「夜间混沌测试 Agent 执行 Prompt」三份文档合并而成（2026-11-07）；历史原文见 git 历史。
> 对应代码：`scripts/chaos-2026/run.mjs`、`scripts/chaos-2026/audit.mjs`。配套：
> - 排球前端状态机：[`排球状态机混沌测试与Agent接手指南.md`](排球状态机混沌测试与Agent接手指南.md)
> - 通用测试规则：[`测试策略.md`](测试策略.md) §10
> - 引擎入口速查：[`scripts/chaos-2026/README.md`](../../scripts/chaos-2026/README.md)

---

## 0. 一句话上手

```bash
# 终端 A：起本地后端（独立 8081，关限流，连本地 MySQL）
cd D:/LJY/grade2/Scoring/backend
DB_URL="jdbc:mysql://127.0.0.1:3306/scoring_mvp?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&connectionCollation=utf8mb4_general_ci" \
DB_USERNAME=scoring_app DB_PASSWORD=lijingyu \
JWT_SECRET="chaos-local-2026-secret-abcdefghijklmnop" \
SERVER_PORT=8081 APP_RATE_LIMIT_ENABLED=false \
mvn -q spring-boot:run > ../logs/chaos-backend-8081.log 2>&1

# 终端 B：跑夜间批（示例 5 小时 / 目标 4000 场 / 160 个赛事 / 6 并发）
cd D:/LJY/grade2/Scoring
node scripts/chaos-2026/run.mjs --profile night --run-id night-1029 \
  --duration-min 300 --target-matches 4000 --tournaments 160 --workers 6 --seed 20261029

# 终端 C：跑完审查
node scripts/chaos-2026/audit.mjs --run night-1029 --backend-log logs/chaos-backend-8081.log
```

产物在 `outputs/chaos-2026/<runId>/`：`actions.jsonl`（逐动作流水）、`summary.json`、`coverage.json`、`tournaments.json`、`console.log`、`report.md`、`findings.json`。

---

## 1. 为什么这么测

### 1.1 范本赛事

线上「2026排球书院杯」（ID `2115676078700122114`）的真实形态：

- 排球团体赛（`sportType=1, participantType=1`），小组赛 + 淘汰赛（`tournamentType=1`）
- 6 队单循环，`knockoutSlots=4`、`qualifiersPerGroup=4`、小组前 4 出线
- 小组 `bestOf=3 / 25 分 / 决胜局 15 / 封顶 99 / forceFullGames=true`（打满三局）
- 淘汰赛 `bestOf=5`，带季军赛

混沌引擎以此为 `s6` 形态，并扩展出 `m8`（2 组 × 4 队）、`l16`（4 组 × 4 队）、`x16`（2 组 × 8 队）、`ko16`（16 队纯淘汰）四种变体，覆盖不同签表规模与轮次规则。

### 1.2 重点靶区（来自 2026-10-29 双级裁判改造）

| 靶区 | 具体内容 |
|---|---|
| 双级口令 | 执裁密码 → SCORER；编排密码 → ADMIN；先编排后执裁；ADMIN 不降级；SCORER→ADMIN 不可逆 |
| 名单分级 | 创建者见全量（且不含自己）；ADMIN 仅见 SCORER；SCORER/路人拒绝 |
| 撤销即时性 | 改哪级密码吊销哪级授权并清该级活跃执裁锁；移除裁判同步清锁 |
| 队伍编辑 | 创建者/ADMIN；开赛/完赛后仍可改、归档拒绝；原子合并（删+改+增同请求）；球衣号唯一；恒 1 队长；至少留 1 人；删除守卫（阵容/子场/事件快照） |
| 排名锁定 | 锁定判据 = `division.knockoutGenerated`；`force=true` 仅后端通道；改规则清空出线人工裁定 |
| 出线/淘汰赛 | 创建者或 ADMIN；未全部完赛拒绝；已生成淘汰赛拒绝覆盖；预览两段式 |
| 归档 | 仅创建者；赛事 `status=2`；归档后所有写 409、读仅创建者 |
| 重开 | 未完赛任意授权+锁；已完赛仅创建者/ADMIN；淘汰赛已生成的小组赛/轮空/已封存战报拒绝 |

§4 的「已知接受边缘」不是 bug，见本文件 §8，跑批时不要当缺陷上报。

---

## 2. 环境与隔离

### 2.1 为什么打本地而不是生产

- 权限/并发/撤销依赖真实 MySQL 事务与行锁，H2 语义不一致；
- 5 小时数千场会污染生产数据、触发线上限流，且不可回滚；
- 本地 `scoring_mvp` 是开发库，混沌只创建 `CHAOS_` 前缀赛事与 `chaos26_` 前缀账号，结束后可精确清理。

**不要**把 `--base` 指向 `https://api.eunomia.cc`。

### 2.2 后端启动参数

| 环境变量 | 值 | 作用 |
|---|---|---|
| `DB_URL` | `jdbc:mysql://127.0.0.1:3306/scoring_mvp?...` | 本地 MySQL（`backend/local-env.ps1` 里有同款连接串） |
| `DB_USERNAME` / `DB_PASSWORD` | `scoring_app` / `lijingyu` | 开发库账号 |
| `JWT_SECRET` | 任意 ≥32 字符 | 本地 token 签名 |
| `SERVER_PORT` | `8081` | 避开 8080 上可能存在的实例 |
| `APP_RATE_LIMIT_ENABLED` | `false` | 否则并发批会被 429 打断（生产默认开） |

启动成功标志：日志出现 `Tomcat started on port 8081`，`curl http://127.0.0.1:8081/api/v1/tournaments` 返回 `{"code":0,...}`。

MySQL 若未启动：`net start mysql`（或服务名以本机为准）。

### 2.3 账号

引擎自动注册/复用 22 个账号：

- 3 个创建者 `chaos26_20261029_c1..c3`
- 6 个编排管理员 `chaos26_20261029_a1..a6`
- 12 个执裁 `chaos26_20261029_s1..s12`
- 1 个路人 `chaos26_20261029_x1`

统一密码 `Chaos2026#vol`。这些账号只用于本地混沌，不要用于正式比赛。

> `seed` 变了会换用户名前缀（`chaos26_<seed>_`），旧账号会残留，清理时按前缀一起删。

---

## 3. 引擎结构

### 3.1 四个阶段

```
setup（建账号/建赛事/铺授权）
  → 探针巡演（实测 87 条 probe、146 个唯一 action，每条都有明确预期）
  → 混沌阶段（比赛驱动 + 随机权限动作 + 确定性并发场景 + 周期不变量审计）
  → 汇总/清理
```

探针巡演是**确定性**的：顺序固定、状态可控，用来证明「每条规则在正确状态下返回正确结果」。混沌阶段是**随机 + 并发**的：用来找状态交叉、竞态、撤销窗口。两者缺一不可。

### 3.2 文件与职责

| 文件 | 职责 |
|---|---|
| `run.mjs` | 全部引擎逻辑：HTTP、用户/赛事世界、比赛驱动、探针、场景、混沌动作、不变量、日志 |
| `audit.mjs` | 只读审查：分类 BUG / 5xx / 业务 500 / 英文文案 / 慢请求 / 覆盖缺口，生成 `report.md` |
| `outputs/chaos-2026/<runId>/actions.jsonl` | 每个 HTTP 动作一行（含 request/response/耗时/判定/脱敏 body） |
| `outputs/chaos-2026/<runId>/summary.json` | 运行参数、总量、赛事终态、探针统计 |
| `outputs/chaos-2026/<runId>/report.md` | 人读报告（审查器产出） |

### 3.3 判定口径

| verdict | 含义 | 是否算缺陷 |
|---|---|---|
| `PASS` | 预期成功且成功 | 否 |
| `PASS_REJECT` | 预期拒绝且拒绝（含竞态容忍） | 否 |
| `OBSERVED` | 状态相关、无绝对预期，仅记录 | 需人工复盘 |
| `BUG` | 预期与实返不符（该成功却拒绝/该拒绝却成功/消息不符） | 是 |
| `BUG_5XX` | 非预期 5xx | 是 |
| `REJECT_500` | 业务拒绝被兜底成 500「系统异常」 | 体验问题，不是逻辑缺陷 |
| `ERROR` | 网络/超时/连接失败 | 视情况 |

`audit.mjs` 另外把「4xx 但消息是英文」列为体验问题；正式比赛现场裁判看不懂英文报错。

---

## 4. 探针矩阵（实测 87 条 probe / 146 个唯一 action）

以下是巡演覆盖的动作分组，完整清单见 `run.mjs` 中 `probeTour()`，审查器会核对缺口（`report.md` §5）。

### 4.1 创建参数

| 动作 | 预期 |
|---|---|
| 空名称 / 129 字名称 | 400，`赛事名称不能为空` / 长度校验 |
| 只给编排密码不给执裁密码 | 400 |
| 两级密码相同 | 400，`赛务编排密码不可与裁判密码相同` |
| 执裁密码 7 位 / 含字母 | 400，`裁判密码必须不少于8位数字` |
| 无密码赛事首次只配编排密码 | 400，`必须提供现场执裁密码` |

### 4.2 裁判认证与名单

| 动作 | 预期 |
|---|---|
| 匿名认证 | 401 |
| 错误密码 | 400，`裁判密码错误` |
| 执裁密码 | 200，`grantRole=SCORER`，`referees=[]` |
| 编排密码 | 200，`grantRole=ADMIN`，名单只含 SCORER（不含创建者） |
| SCORER 再输编排密码 | 原地晋升 ADMIN |
| ADMIN 再输执裁密码 | 仍 ADMIN（不降级） |
| 名单：创建者 / ADMIN / SCORER / 路人 / 匿名 | 全量（不含自己）/ 仅 SCORER / 400 / 400 / 401 |
| ADMIN 移除 ADMIN | 400，`赛务管理员仅可移除现场执裁裁判` |
| 移除创建者 | 400，`不能移除赛事创建者` |
| ADMIN 移除 SCORER | 200，被移除者再抢锁 403 |
| 改密权限：ADMIN / 创建者 | 400 `只有创建者...` / 200 |
| 只改执裁密码 | 仅吊销 SCORER，ADMIN 保留 |
| 只改编排密码 | 仅吊销 ADMIN，SCORER 保留 |
| 新密码与另一级相同 | 400，`两级密码不可相同` |

### 4.3 队伍名单

| 动作 | 预期 |
|---|---|
| 空白队名 / 超长队名 | 400 / 400（**当前超长会 500，见冒烟结论 F1**） |
| 重复球衣号 / 0 号 | 400，`已被使用` / `有效球衣号码` |
| 同请求两个 captain:true | 400，`同一请求只能将一名队员设为队长` |
| 单独取消队长 | 400，`全队必须有且仅有1名队长` |
| 删光全队 | 400，`队伍至少保留1名队员` |
| 删不存在的队员 | 400，`队员不存在` |
| 删队长 + 同请求设新队长 | 200（原子合并） |
| SCORER 改队 | 400 |
| 删除已进阵容的队员 | 400，`该队员已出现在比赛记录...不可删除`（场景覆盖） |

### 4.4 排名 / 出线 / 淘汰赛

| 动作 | 预期 |
|---|---|
| 匿名读排名配置 | 200 |
| SCORER 改排名 | 400 |
| 空优先级 | 当前 200（回退默认，见 OBSERVED） |
| 重复 / 未知指标 | 400（英文文案） |
| 小组未全部完赛时覆盖出线 | 400，`小组赛尚未全部完赛` |
| 小组未完成时预览 / 生成 | 400，`小组赛尚未全部完赛，暂不能预览/生成淘汰赛` |
| SCORER 预览 / 生成 | 400 |
| 生成后重复生成 | 409，`淘汰赛已生成，无需重复操作` |
| 生成后改排名 | 400，`淘汰赛已生成，排名规则已锁定` |
| `force=true` 改排名（ADMIN） | 200，VO `locked=true` |
| 生成后覆盖出线 | 409，`淘汰赛已生成，出线名单不再生效` |

### 4.5 比赛 / 锁 / 战报

| 动作 | 预期 |
|---|---|
| 匿名抢锁 / 路人抢锁 | 401 / 403 |
| 同场第二人抢锁 | 200 但 `success=false` |
| 同账号换设备抢锁 | 200，`kicked=true` |
| 心跳错误 token | 200 但 `success=false` |
| 无锁 token 完赛 | 403，`执裁会话已失效` |
| winnerSide 非法 / 单局平局 | 400（英文文案） |
| 正常完赛 | 200 |
| 重复完赛 | 403（会话失效）；语义上更希望提示「已完成」 |
| SCORER 重开已完赛 | 400，`已完赛的比赛仅赛务管理员或创建者可重开` |
| ADMIN 重开（先抢锁） | 200 |
| 未结束封存战报 | 400，`战报只能在比赛结束后封存` |
| 填签名后封存 | 200 |
| 封存后重开 | 400，`战报已封存，不能重启比赛` |
| 淘汰赛胜者晋级 | 下一场 slot 出现 winnerId |
| 重开半决赛 | 下一场对应 slot 清空，复赛后恢复 |

### 4.6 归档

| 动作 | 预期 |
|---|---|
| 未完赛归档 | 500「系统异常」（**状态码问题，见 F2**） |
| ADMIN 归档 | 400，`only creator can operate this tournament`（英文，F3） |
| 创建者归档（全部完赛） | 200 |
| 归档后路人读 / 创建者读 | 400 `赛事已归档，仅创建者可见` / 200 |
| 归档后改排名 / 认证 / 改队 | 409 `赛事已归档，不可再操作` |
| ADMIN 取消归档 / 创建者取消归档 | 400 / 200 |

---

## 5. 并发场景（确定性，反复循环）

| 场景 | 断言 |
|---|---|
| 12 并发认证同一用户 | 全部成功/幂等，授权表仍只有 1 行，角色唯一 |
| 6 人并发抢同一场锁 | 恰好 1 个 `success=true`；持锁者能完赛 |
| 3 并发完赛同一场 | 恰好 1 个成功，0 个 5xx |
| 执裁中改执裁密码 | 旧 token 写事件被 4xx 拒绝；DB 中该场锁已清 |
| 队长并发混改 | 最终每队恒 1 队长、球衣号不重复 |
| 删除已进阵容的队员 | 必 400 拒绝 |
| 5 次错误密码后再输正确密码 | 仍被「尝试次数过多，请15分钟后再试」拦截 |
| 归档 ⇄ 重开并发 | 两边都不允许 500 |
| 非空自由人绑定跨局持久性 | 第 1/2 局保存绑定 + 第 3 局回退继承；`scenarioLineupLiberoPersistence`，可 `--scenario` 单跑 |

---

## 6. 参数

| 参数 | 默认（smoke / night） | 说明 |
|---|---|---|
| `--profile` | `smoke` / `night` | 预设 |
| `--base` | `http://127.0.0.1:8081` | 后端地址，禁止指向生产 |
| `--run-id` | 自动时间戳 | 产物目录名，建议显式指定 |
| `--duration-min` | 10 / 300 | 总时长；到点停止所有 worker |
| `--target-matches` | 80 / 3000 | 完赛场数目标；达到后比赛 worker 退出，权限/场景 worker 继续到时长结束 |
| `--tournaments` | 5 / 120 | 赛事数量；形态按权重随机（s6/m8/l16/x16/ko16） |
| `--workers` | 3 / 6 | 总并发 |
| `--match-workers` | 2 / 4 | 其中比赛驱动 worker 数 |
| `--seed` | 20261029 | 随机种子；同种子 + 同数据状态可复现动作序列 |
| `--pacing` | 20 / 150 | 每动作后随机停顿上限（ms），控制日志体积与压力 |
| `--cleanup` | `keep` / `keep` | `delete` 会在结束时按 tournament_id 精确删除本次创建的赛事 |
| `--skip-coverage` | false | 跳过探针巡演（只压比赛，一般不用） |
| `--skip-scenarios` | false | 跳过确定性场景（不建议） |
| `--scenario` | 不启用 | 只运行指定场景函数，名称即函数名（见 6.1）；非法名称会列出可用场景并以非零码退出；不指定时仍按 `round % 8` 轮转 |

#### 6.1 单场景筛选

```bash
node scripts/chaos-2026/run.mjs --profile smoke --run-id scenario-<日期> \
  --scenario scenarioLineupLiberoPersistence --tournaments 1 --skip-coverage
```

可用场景名：`scenarioConcurrentAuth`、`scenarioConcurrentLock`、`scenarioConcurrentFinish`、
`scenarioRevocationWhileLocked`、`scenarioTeamCaptainChaos`、`scenarioDeleteMemberInLineup`、
`scenarioFiveFailures`、`scenarioLineupLiberoPersistence`、`scenarioArchivedConcurrentWrite`。
指定后 `scenarioWorker` 的每一轮都只执行该场景，其它确定性场景零执行；默认行为不变。

吞吐实测：4 worker、5 个赛事、150 场约 75 秒；2 分钟可跑 104 场。单轮 3000 场约 40~60 分钟，5 小时足够跑多轮或加量。

---

## 7. 夜间执行 SOP

### 7.1 跑前

1. `curl -s http://127.0.0.1:8081/api/v1/tournaments` 确认后端活着；
2. 确认 MySQL 可写：`mysql -h127.0.0.1 -uscoring_app -plijingyu scoring_mvp -e "select 1"`；
3. 磁盘留 ≥2GB（`actions.jsonl` 约 20~60MB/轮，取决于 pacing）；
4. 清掉上一轮残留（可选，见 §9）。

### 7.2 跑中监控

```bash
tail -f outputs/chaos-2026/<runId>/console.log
# 每 30s 一行心跳：完赛场数 / 动作数 / BUG / 5xx / 剩余秒数
```

异常信号：

- `BUG_5XX` 持续增长 → 立刻看 `actions.jsonl` 最后几条 + 后端日志；
- `ERROR` 大量出现（连接失败/超时）→ 后端挂了或连接池耗尽，检查 8081 是否还活着；
- 连续 `403 无权执裁` → 可能是改密场景生效，属正常；若持续不恢复，看 `referee.auth` 是否被锁。

### 7.3 跑后

```bash
node scripts/chaos-2026/audit.mjs --run <runId> --backend-log logs/chaos-backend-8081.log
```

先看 `report.md` 的 §1 摘要，再看 §2 真实缺陷，最后逐条读 §3 体验问题。

### 7.4 中断与续跑

- `Ctrl-C` 会丢当前 batch 的收尾（summary 可能不完整），但 `actions.jsonl` 是逐行 append，已写的不丢；
- 重跑换一个 `--run-id` 即可，不需要「续跑」；赛事数据已部分存在不影响新 run（新 run 只碰自己创建的赛事）。

---

## 8. 已知接受边缘（不要当 bug 上报）

以下行为在 2026-10-29 改造总结中已明确接受：

1. **删除守卫 TOCTOU**：守卫是快照读，tournament 行锁只串行化队伍编辑，不阻塞并发比赛写入；裁判正在填阵容瞬间删队员理论上可穿透。
2. **封存战报文本快照**：封存后改名/改名单不影响战报签名区。
3. **出线覆盖不按并列段分组**：同组两段并列时可跨段填槽（裁定暂缓项）。
4. **晋升不可逆**：被晋升 ADMIN 只有创建者能摘。
5. **未归档赛事匿名可读**：设计特性，分享场景。
6. **双端无重开入口**：用户明确决策不加 UI，后端保留能力。
7. **失败锁在内存**：进程重启即清零（`FailureLockTracker` 内存实现），这是已知实现口径。
8. **业务异常被兜底成 500**：`IllegalStateException` 统一映射 500「系统异常」，属状态码体验问题，不算逻辑缺陷（但要在报告里列）。

---

## 9. 清理

本轮所有赛事名为 `CHAOS_<runId>_<序号>_<shape>`，账号前缀 `chaos26_<seed>_`。

按 run 精确清理（脚本内置）：

```bash
node scripts/chaos-2026/run.mjs --profile smoke --run-id <runId> --skip-coverage --skip-scenarios \
  --duration-min 0 --target-matches 0 --tournaments 0 --cleanup delete
```

> 这条命令会创建 0 个赛事但把 `tournaments.json` 里记录的上一轮赛事删掉——注意 `run.mjs` 每次启动会覆盖 `tournaments.json`。更稳妥的做法是用 SQL 按前缀清理：

```sql
-- 先确认范围
SELECT COUNT(*) FROM tournament WHERE name LIKE 'CHAOS_%';

-- 按前缀清理（子表 → 父表）
SET @ids := (SELECT GROUP_CONCAT(CONCAT('''', id, '''')) FROM tournament WHERE name LIKE 'CHAOS_%');
-- 若 @ids 为 NULL 则不执行
DELETE FROM match_event WHERE match_id IN (SELECT id FROM match_record WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%'));
DELETE FROM match_lineup_config WHERE match_id IN (SELECT id FROM match_record WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%'));
DELETE FROM match_report_meta WHERE match_id IN (SELECT id FROM match_record WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%'));
DELETE FROM match_runtime_state WHERE match_id IN (SELECT id FROM match_record WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%'));
DELETE FROM match_theme_config WHERE match_id IN (SELECT id FROM match_record WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%'));
DELETE FROM match_record WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%');
DELETE FROM team_match_item WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%');
DELETE FROM tournament_qualification_override WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%');
DELETE FROM tournament_ranking_config WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%');
DELETE FROM tournament_referee_config WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%');
DELETE FROM tournament_referee_grant WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%');
DELETE FROM tournament_round_rule WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%');
DELETE FROM tournament_custom_item WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%');
DELETE FROM tournament_team_member WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%');
DELETE FROM player WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%');
DELETE FROM tournament_division WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%');
DELETE FROM tournament_favorite WHERE tournament_id IN (SELECT id FROM tournament WHERE name LIKE 'CHAOS_%');
DELETE FROM tournament WHERE name LIKE 'CHAOS_%';
```

清理账号（可选，长期复用可保留）：

```sql
DELETE FROM app_user WHERE username LIKE 'chaos26_%';
```

**不要**用 `LIKE '%测试%'` 这类宽口径删除，会误伤真实数据。

---

## 10. 缺陷分级口径

| 级别 | 判据 | 例子 |
|---|---|---|
| P0 | 数据错乱/越权成功/晋级链断裂/并发写出双胜 | 冒烟未发现 |
| P1 | 用户可稳定触发的 500、状态机卡死、撤销后仍能写分 | 队伍改名超长 500（F1） |
| P2 | 状态码语义错误、英文报错、提示误导 | 未完赛归档 500（F2）、英文文案（F3） |
| P3 | 文案/顺序/幂等提示不理想 | 重复完赛返回「会话失效」（F4） |

上报时给出：`action` 名、`seq`/`ts`、`request.path`、`request.body`、`status`、`message`、后端堆栈首行。

---

## 11. 交接清单

- [x] 引擎可在 8081 本地后端跑通，探针组 21/21（87 条 probe）、场景全绿
- [x] 覆盖 87 条 probe / 146 个唯一 action + 9 类并发场景（含 `scenarioLineupLiberoPersistence`）
- [x] 审查器能产出 `report.md` / `findings.json`
- [x] 已知接受边缘已列（§8）
- [x] 2026-10-30 夜间批已执行（13 轮 / 136,284 动作 / 2,756 场）
- [x] 审查报告已逐条定性（见 [`2026书院杯排球赛-夜间混沌测试结论-20261030.md`](2026书院杯排球赛-夜间混沌测试结论-20261030.md)）
- [ ] 清理 `CHAOS_%` 赛事与 `chaos26_%` 账号（隔离实例随拆机销毁；本地按 §9）

---

## 附录 A：隔离实例部署（生产服务器上的第二实例）

> 来源：原第二实例手册 §1-§6/§9。目的：在**已部署的生产服务器**上，起一份与生产同代码、同运行环境的隔离实例（8082 + 独立库 `scoring_chaos`），夜间对它跑混沌。
> 主库 `scoring_mvp`、主服务 `scoring-backend`、线上真实赛事**一律不碰**。

### A.1 目标架构

```
本地开发机                         生产服务器 <SERVER_HOST>
┌────────────────────┐            ┌─────────────────────────────────┐
│ chaos/run.mjs      │            │ scoring-backend      :8080  ← 生产，不动
│ chaos/audit.mjs    │            │ scoring-chaos        :8082  ← 新起，只绑 127.0.0.1
│ mysql CLI          │            │ MySQL scoring_mvp    ← 生产库，不动
└─────────┬──────────┘            │ MySQL scoring_chaos  ← 空库，随便造
          │ SSH 隧道                └─────────────────────────────────┘
          │ 18082 → 127.0.0.1:8082
          │ 13306 → 127.0.0.1:3306
          └──────────────────────────────────────────────────────────
```

- 第二实例**不暴露公网**（`SERVER_ADDRESS=127.0.0.1`），只能通过 SSH 隧道访问。
- 独立库跑完直接 `DROP DATABASE`，主库零污染。
- 同机同 jar 同 JVM 参数，功能行为与生产一致；不覆盖 nginx/TLS 层（本轮不测代理层）。

### A.2 前置检查

服务器：

```bash
ssh <user>@<SERVER_HOST>
free -m                 # 至少 1GB 空闲内存
df -h /                 # 至少 2GB 磁盘
ss -lntp | grep 8082 || echo "8082 free"
mysql -uroot -p -e "select version();"
java -version           # Java 17+
```

本地：

```bash
node -v          # 需 18+（用到 fetch / AbortSignal.timeout）
mysql --version  # 审查器与删人守卫场景要用
```

### A.3 构建与上传

> 不要只按 git HEAD 构建；以当前工作区代码为准（但不要为混沌测试临时改源码）。

```bash
cd D:/LJY/grade2/Scoring/backend
mvn -q -DskipTests package
ls -lh target/backend-0.0.1-SNAPSHOT.jar
```

上传：

```bash
ssh <user>@<SERVER_HOST> "mkdir -p /opt/scoring-chaos"
scp backend/target/backend-0.0.1-SNAPSHOT.jar <user>@<SERVER_HOST>:/opt/scoring-chaos/backend.jar
```

### A.4 建独立库与账号

```bash
mysql -uroot -p <<'SQL'
CREATE DATABASE IF NOT EXISTS scoring_chaos
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;

CREATE USER IF NOT EXISTS 'scoring_chaos'@'localhost' IDENTIFIED BY '<CHAOS_DB_PASSWORD>';
GRANT ALL PRIVILEGES ON scoring_chaos.* TO 'scoring_chaos'@'localhost';
FLUSH PRIVILEGES;
SQL
```

> 密码自己定，≥16 位；只授予 `scoring_chaos.*`，不要给主库权限。Flyway 会在首次启动时自动建表。

### A.5 systemd 单元

`/etc/systemd/system/scoring-chaos.service`：

```ini
[Unit]
Description=Scoring Backend (chaos instance)
After=network.target mysql.service

[Service]
Type=simple
User=<user>
WorkingDirectory=/opt/scoring-chaos
Environment=DB_URL=jdbc:mysql://127.0.0.1:3306/scoring_chaos?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&connectionCollation=utf8mb4_general_ci
Environment=DB_USERNAME=scoring_chaos
Environment=DB_PASSWORD=<CHAOS_DB_PASSWORD>
Environment=JWT_SECRET=<至少32位随机串，与生产不同>
Environment=SERVER_PORT=8082
Environment=SERVER_ADDRESS=127.0.0.1
Environment=APP_RATE_LIMIT_ENABLED=false
Environment=WECHAT_APP_ID=
Environment=WECHAT_APP_SECRET=
ExecStart=/usr/bin/java -Xms256m -Xmx1024m -jar /opt/scoring-chaos/backend.jar
Restart=on-failure
RestartSec=5
StandardOutput=append:/opt/scoring-chaos/backend.log
StandardError=append:/opt/scoring-chaos/backend.log

[Install]
WantedBy=multi-user.target
```

启动：

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now scoring-chaos
sudo systemctl status scoring-chaos --no-pager
curl -s http://127.0.0.1:8082/api/v1/tournaments
# 期望 {"code":0,"message":"success","data":[]}
```

日志：`tail -f /opt/scoring-chaos/backend.log`。

### A.6 本地 SSH 隧道

```bash
ssh -N \
  -o ServerAliveInterval=30 -o ServerAliveCountMax=3 \
  -L 18082:127.0.0.1:8082 \
  -L 13306:127.0.0.1:3306 \
  <user>@<SERVER_HOST>
```

验证：

```bash
curl -s http://127.0.0.1:18082/api/v1/tournaments
mysql -h127.0.0.1 -P13306 -uscoring_chaos -p scoring_chaos -e "select 1"
```

> 隧道断了混沌会立刻大量 `ERROR`。建议用 `autossh`，或至少保持一个独立终端窗口不要关。

### A.7 小批验证（必须先跑）

```bash
cd D:/LJY/grade2/Scoring

node scripts/chaos-2026/run.mjs \
  --profile smoke --run-id sanity-<日期> \
  --base http://127.0.0.1:18082 \
  --db-host 127.0.0.1 --db-port 13306 --db scoring_chaos \
  --db-user scoring_chaos --db-pass '<CHAOS_DB_PASSWORD>' \
  --tournaments 2 --target-matches 30 --duration-min 5 --workers 3 --seed 20261029
```

验收：`summary.json` 的 `probes.fail = 0`；`BUG` 为 0；`team.rename.tooLong` 返回 400；`archive.unfinished` 返回 400；有完赛、有归档、无 `ERROR`。不通过先停下排查。

### A.8 正式批

```bash
node scripts/chaos-2026/run.mjs \
  --profile night --run-id night-<日期> \
  --base http://127.0.0.1:18082 \
  --db-host 127.0.0.1 --db-port 13306 --db scoring_chaos \
  --db-user scoring_chaos --db-pass '<CHAOS_DB_PASSWORD>' \
  --duration-min 300 --target-matches 4000 --tournaments 160 \
  --workers 6 --seed 20261029 --pacing 100
```

说明：第二实例限流已关，可放心并发；目标 4000 场，达到后比赛 worker 退出，权限/场景 worker 继续到 300 分钟；隧道 RTT 高时吞吐下降属正常。

### A.9 监控与异常处置

```bash
tail -f outputs/chaos-2026/night-<日期>/console.log
# [心跳] 完赛 1832/4000 · 动作 48210 · BUG 3 / 5xx 1 · 剩余 7200s
```

| 现象 | 处理 |
|---|---|
| 大量 `ERROR` + 连接拒绝 | 隧道断了或实例挂了；恢复隧道/实例后换新 `run-id` 重跑 |
| `BUG_5XX` 快速增长 | 记下时间窗，继续跑（不要中断），跑完优先审查 |
| 全部 `403 无权执裁` | 可能密码被场景改掉且未恢复；属正常波动，持续 10 分钟以上再看 |
| 磁盘/内存告警 | 停批，保留产物，先救服务器 |

### A.10 审查

```bash
scp <user>@<SERVER_HOST>:/opt/scoring-chaos/backend.log logs/scoring-chaos-backend.log
node scripts/chaos-2026/audit.mjs \
  --run night-<日期> \
  --backend-log logs/scoring-chaos-backend.log
```

报告：`outputs/chaos-2026/night-<日期>/report.md`。

### A.11 拆除（跑完必做，先经用户确认）

```bash
# 1) 停实例
sudo systemctl disable --now scoring-chaos

# 2) 删库删账号（只删 scoring_chaos）
mysql -uroot -p <<'SQL'
DROP DATABASE IF EXISTS scoring_chaos;
DROP USER IF EXISTS 'scoring_chaos'@'localhost';
SQL

# 3) 删程序与日志（产物已 scp 回本地）
sudo rm -rf /opt/scoring-chaos /etc/systemd/system/scoring-chaos.service
sudo systemctl daemon-reload

# 4) 确认主库未被触碰
mysql -uroot -p -e "select count(*) from scoring_mvp.tournament where name like 'CHAOS_%';"
# 期望 0
```

### A.12 红线

1. **绝不**把 `--base` 指向 `https://api.eunomia.cc` 或 `:8080`；
2. **绝不**对 `scoring_mvp` 执行任何写/删 SQL；
3. **绝不**改生产 systemd 单元、nginx 配置、主库账号；
4. 第二实例只绑 `127.0.0.1`，不要开放公网端口；
5. 混沌创建的账号/赛事只存在于 `scoring_chaos`，随库一起销毁；
6. 部署包必须包含当前工作区需要验证的修复，否则已知问题会复现。

---

## 附录 B：执行 Agent 启动模板与交付格式

> 来源：原「夜间混沌测试 Agent 执行 Prompt」中未被本手册正文覆盖的启动约束/交付格式。P0~P3 口径见 §10，不再重复。

### B.1 环境参数（由用户填写）

```text
SERVER_HOST=<服务器地址>
SERVER_USER=<ssh 用户名>
CHAOS_DB_PASSWORD=<scoring_chaos 库密码>
REPO=D:/LJY/grade2/Scoring
BASE=http://127.0.0.1:18082
DB_HOST=127.0.0.1
DB_PORT=13306
DB_NAME=scoring_chaos
DB_USER=scoring_chaos
```

### B.2 启动约束

- 先读本手册与 [`测试策略.md`](测试策略.md) §10，用 5 行说明靶区、红线、判定口径后再开跑。
- 只允许打 `BASE`（SSH 隧道到隔离实例 8082）；发现越界风险立刻停下并向用户确认。
- 职责是测，不是修：**不要修改仓库源码**，不要手动改数据库、不要手动归档/删除赛事。
- 先跑 §A.7 小批验证，通过后再跑 §A.8 正式批；隧道断开换新 `run-id`，不要复用半截 run。
- **跑完不要拆环境**，保留实例与库，等用户确认报告后再按 §A.11 拆除。

### B.3 交付物

1. `outputs/chaos-2026/<runId>/report.md`（审查器自动生成，不要改）；
2. `docs/testing/2026书院杯排球赛-夜间混沌测试结论-<日期>.md`，结构：
   - 运行参数与规模（赛事数、完赛场数、动作数、时长、run-id）
   - 总览（探针/场景通过率、BUG/5xx/业务 500/英文文案数量）
   - P0/P1 清单（动作名、接口、脱敏请求体、响应码/message、堆栈首行、时间戳/seq）
   - P2/P3 清单
   - 覆盖缺口与未覆盖原因
   - 与历史结论的对比（F1/F2 是否已修复；F3/F4 是否仍存在）
   - 建议修复顺序
3. 最后用不超过 20 行向用户汇报：跑了多少、抓到几个 P0/P1、报告路径、是否需要立即修。
