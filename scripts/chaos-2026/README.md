# chaos-2026 脚本入口

排球赛事级 HTTP 混沌引擎。完整背景、探针矩阵、场景清单、部署与夜间 SOP 见
[`docs/testing/chaos-2026-排球引擎与夜间执行手册.md`](../../docs/testing/chaos-2026-排球引擎与夜间执行手册.md)。

## 文件

| 文件 | 作用 |
|---|---|
| `run.mjs` | 唯一执行入口：建世界 → 探针巡演 → 比赛/权限/场景混沌 → 汇总清理 |
| `audit.mjs` | 只读审查 `actions.jsonl`，产出 `report.md` / `findings.json` |
| `focus-probes.mjs` | 排球专项探针（打满三局、局间继承、换边、seq 冲突），独立于主引擎 |

## 常用命令

```bash
# 本地冒烟（需 8081 后端）
node scripts/chaos-2026/run.mjs --profile smoke --run-id smoke-<日期> \
  --base http://127.0.0.1:8081 --tournaments 3 --target-matches 80 --duration-min 10

# 单场景：非空自由人绑定跨局持久性（需活后端）
node scripts/chaos-2026/run.mjs --profile smoke --run-id scenario-<日期> \
  --scenario scenarioLineupLiberoPersistence --tournaments 1 --skip-coverage \
  --base http://127.0.0.1:8081

# 审查
node scripts/chaos-2026/audit.mjs --run <runId> --backend-log logs/chaos-backend-8081.log

# 专项探针
node scripts/chaos-2026/focus-probes.mjs --base http://127.0.0.1:18082 \
  --run-id focus-<日期> --out outputs/chaos-2026/focus-<日期>/focus.jsonl
```

可用 `--scenario <函数名>` 的名字见 `run.mjs` 的 `scenario` 映射；非法名称会列出全部场景并非零退出。不指定时按 `round % 8` 轮转。

## 产物

默认写入 `outputs/chaos-2026/<runId>/`：

- `actions.jsonl`：逐动作流水（request/response/耗时/判定）
- `summary.json`：参数、总量、赛事终态、探针统计
- `report.md` / `findings.json`：审查器产出
- `console.log`：心跳与异常
- `focus.jsonl` / `focus-summary.json`：专项探针产出（如使用）

## 安全边界

- `--base` 只允许本地后端或 SSH 隧道到隔离实例；**禁止指向生产** `:8080` / `https://api.eunomia.cc`。
- 赛事名统一 `CHAOS_<runId>_*`，账号前缀 `chaos26_<seed>_`；清理按前缀精确删除，禁止宽口径 `LIKE '%测试%'`。
- 隔离实例部署、隧道、systemd 与拆机步骤见手册附录 A；`RUNBOOK.md` 含密钥，不随仓库迁移。
