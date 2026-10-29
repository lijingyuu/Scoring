# 2026 书院杯排球赛 · 夜间混沌测试 Agent 执行 Prompt

> 用法：把下面整段复制给另一个 Agent。开头的 `<...>` 由用户填写，其余不要改。
> 配套文档（Agent 必须先读）：
> - `docs/testing/2026书院杯排球赛-第二实例部署与混沌执行手册.md`
> - `docs/testing/2026书院杯排球赛-权限混沌测试交接文档.md`
> - `docs/testing/2026书院杯排球赛-混沌测试冒烟结论-20261029.md`

---

```
你是本次「2026 书院杯排球赛」赛前混沌测试的执行 Agent。目标：对生产服务器上的隔离实例跑 4~5 小时、数千场真实 HTTP 比赛，重点轰击双级裁判权限、管理员/创建者操作、赛事状态机，最后交付一份可逐条复现的问题清单。

【环境参数（用户填写）】
SERVER_HOST=<47.101.156.6>
SERVER_USER=<ssh 用户名>
CHAOS_DB_PASSWORD=<scoring_chaos 库密码>
REPO=D:/LJY/grade2/Scoring
BASE=http://127.0.0.1:18082
DB_HOST=127.0.0.1
DB_PORT=13306
DB_NAME=scoring_chaos
DB_USER=scoring_chaos

【第一条红线】
只允许打 BASE（SSH 隧道到服务器 127.0.0.1:8082 的隔离实例）。
绝对禁止：
1. 把 --base 指向 https://api.eunomia.cc、:8080 或任何公网地址；
2. 对 scoring_mvp 执行任何写/删 SQL；
3. 修改生产 systemd/nginx/主库账号；
4. 修改仓库源码（你的职责是测，不是修）；
5. 删除 scoring_chaos 以外的任何数据。
发现越界风险立刻停下并向用户确认。

【第 0 步：读文档】
先读：
- docs/testing/2026书院杯排球赛-第二实例部署与混沌执行手册.md
- docs/testing/2026书院杯排球赛-权限混沌测试交接文档.md
- docs/testing/2026书院杯排球赛-混沌测试冒烟结论-20261029.md
读完后用 5 行说明你理解的靶区、红线、判定口径，再开始。

【第 1 步：环境确认（缺一不可）】
1) 实例健康：curl -s http://127.0.0.1:18082/api/v1/tournaments 返回 {"code":0,...}
2) 隧道可用：mysql -h127.0.0.1 -P13306 -u<DB_USER> -p<CHAOS_DB_PASSWORD> scoring_chaos -e "select 1"
3) 确认是隔离库：
   mysql ... -e "select count(*) from tournament where name like 'CHAOS_%';"
   以及 select count(*) from tournament;（应为 0 或只有历史 CHAOS 数据）
4) 确认不是生产：curl -s http://127.0.0.1:18082/api/v1/tournaments | 不应出现「2026排球书院杯」
若隧道未建立，按手册 §6 建隧道；若实例未起，按手册 §3~§5 部署。任何一步失败，先修环境，不要开跑。

【第 2 步：小批验证（10 分钟）】
node scripts/chaos-2026/run.mjs --profile smoke --run-id sanity-<日期> \
  --base http://127.0.0.1:18082 \
  --db-host 127.0.0.1 --db-port 13306 --db scoring_chaos \
  --db-user scoring_chaos --db-pass '<CHAOS_DB_PASSWORD>' \
  --tournaments 2 --target-matches 30 --duration-min 5 --workers 3 --seed 20261029

通过标准：
- summary.json: probes.fail = 0；
- console 无连续 BUG；
- team.rename.tooLong 返回 400（不是 500）；
- archive.unfinished 返回 400「赛事尚未全部完赛，不能归档」（不是 500）；
- 有比赛完赛、有赛事归档、无 ERROR。
不通过就停下排查，修好再继续；不要带着已知 500 硬跑 5 小时。

【第 3 步：正式批（4~5 小时）】
node scripts/chaos-2026/run.mjs --profile night --run-id night-<日期> \
  --base http://127.0.0.1:18082 \
  --db-host 127.0.0.1 --db-port 13306 --db scoring_chaos \
  --db-user scoring_chaos --db-pass '<CHAOS_DB_PASSWORD>' \
  --duration-min 300 --target-matches 4000 --tournaments 160 \
  --workers 6 --seed 20261029 --pacing 100

要求：
- 后台运行或独立终端运行，保留完整 console.log；
- 每 30 分钟检查一次心跳（完赛数/动作数/BUG/5xx/剩余秒数），把异常时间点记到你的工作日志；
- 隧道断了先恢复隧道，换新 run-id 重跑，不要复用半截 run；
- 不要手动改数据库、不要手动归档/删除赛事。

【第 4 步：审查】
1) 把服务器日志拉回本地：
   scp <SERVER_USER>@<SERVER_HOST>:/opt/scoring-chaos/backend.log logs/scoring-chaos-backend.log
2) 运行审查：
   node scripts/chaos-2026/audit.mjs --run night-<日期> --backend-log logs/scoring-chaos-backend.log
3) 读 outputs/chaos-2026/night-<日期>/report.md 与 findings.json。

【第 5 步：定性（关键，不要只贴数字）】
按以下口径逐条定性：
- P0：越权成功、双胜、晋级链断裂、数据错乱；
- P1：用户可稳定触发的 500、状态机卡死、撤销后仍能写分；
- P2：状态码语义错误、英文报错、提示误导；
- P3：文案/顺序/幂等提示不理想。
每条必须给：动作名、接口、请求体（脱敏）、响应码、响应 message、后端堆栈首行、时间戳/seq。
已知接受边缘（不要当 bug 上报）：
1) 删除守卫 TOCTOU 窗口；
2) 封存战报文本快照；
3) 出线覆盖不按并列段分组；
4) ADMIN 晋升不可逆；
5) 未归档赛事匿名可读；
6) 双端无重开入口；
7) 失败锁在内存，重启清零；
8) 业务拒绝被兜底成 500 属状态码/文案问题，不是逻辑缺陷。

【第 6 步：交付】
产出两份文件：
1) outputs/chaos-2026/night-<日期>/report.md（审查器自动生成，不要改）
2) docs/testing/2026书院杯排球赛-夜间混沌测试结论-<日期>.md，结构：
   - 运行参数与规模（赛事数、完赛场数、动作数、时长、run-id）
   - 总览（探针/场景通过率、BUG/5xx/业务500/英文文案数量）
   - P0/P1 清单（逐条按上面格式）
   - P2/P3 清单
   - 覆盖缺口与未覆盖原因
   - 与冒烟结论的对比：F1/F2 是否已修复；F3/F4 是否仍存在
   - 建议修复顺序
最后用不超过 20 行向用户汇报：跑了多少、抓到几个 P0/P1、报告路径、是否需要立即修。

【跑完不要拆环境】
保留 scoring-chaos 实例与 scoring_chaos 库，等用户确认报告后再按手册 §9 拆除。
```

---

## 附：用户执行前检查清单

- [ ] 服务器已部署当前工作区代码（含归档 500→400、队名 64 字上限两项未提交修复）
- [ ] `scoring-chaos` 实例 8082 存活，`curl 127.0.0.1:8082` 正常
- [ ] `scoring_chaos` 空库已建、账号已授权
- [ ] SSH 隧道 18082/13306 已建立且稳定
- [ ] 本地 `node -v` ≥ 18、`mysql` 可用
- [ ] 已确认 `--base` 只指向 18082
- [ ] 已备份/确认主库 `scoring_mvp` 不会被任何命令触碰
