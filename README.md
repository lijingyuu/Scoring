# 🏐 羽球/排球赛事记分 — 微信小程序

为校园班赛、院系比赛及社会俱乐部量身定制的轻量级计分与赛程管理工具。支持**羽毛球**与**排球**双运动类型，覆盖"创建赛事 → 生成签表 → 实时记分 → 自动晋级 → 赛后归档"完整闭环；后台支持 **AI 秩序册一键建赛**（上传 Excel/PDF，模型抽取 + 人工复核）。

> **渠道状态（2026-12-08）**：微信小程序停在 **2.4.4**（tag `mp/v2.4.4`），不再提审与发版；`frontend/` 代码保留，改以 **H5** 形态继续演进（nginx 同源反代 `/api/`，不经微信审核）。
> 由此产生的硬约束：后端对 2.4.4 调用的接口**只做加法**——可加可选字段、可加新端点；不改名、不删除、不改语义、状态码与错误文案。网页端 `web/admin-web` 与 H5 专属能力可自由演进。

## 快速启动

| 端 | 目录 | 命令 |
|---|---|---|
| 后端 Spring Boot | `backend/` | `scripts/start-local.ps1`（或 `cd backend && mvn spring-boot:run`，需 MySQL 8.0 + `backend/local-env.ps1`，见下） |
| 前端 uni-app 小程序 | `frontend/` | `cd frontend && npm install && npm run dev:mp-weixin`（微信开发者工具导入 `frontend/dist/dev/mp-weixin/`） |
| H5 开发 | `frontend/` | `cd frontend && npm run dev:h5`（Vite 代理 `/api` → `127.0.0.1:8080`） |
| Web 后台 | `web/admin-web/` | `cd web/admin-web && npm install && npm run dev`（http://localhost:5173） |
| 产品介绍站 | `web/product-web/` | 纯静态，`deploy-product-web.ps1` 发布（`web/tech-web/` 技术导览站同类：`deploy-tech-web.ps1`） |

**环境要求**：Node ≥ 18 · JDK 17 · MySQL 8.0 · Maven 3.9+（系统安装，`mvn` 在 PATH）· 微信开发者工具

**后端本地启动**：复制 `backend/local-env.example.ps1` → `backend/local-env.ps1` 并填 `DB_URL/DB_USERNAME/DB_PASSWORD/JWT_SECRET/WECHAT_APP_ID/WECHAT_APP_SECRET`，然后运行 `scripts/start-local.ps1`（`-MockWechat` 走 mock 登录，`-ValidateOnly` 只校验配置）。

**前端环境变量**：复制 `frontend/.env.example` → `frontend/.env.local` 按需修改（Vite 只读取 `frontend/` 下的 `.env*`）。

**AI 建赛（可选）**：后端需配置 `LLM_PRIMARY`（默认 `glm`）、`LLM_CROSSCHECK`（默认 `deepseek`）及对应厂家 key（`GLM_API_KEY` / `QWEN_API_KEY` / `DS_API_KEY`）；未配置时导入入口整体降级。

## CI

GitHub Actions（`.github/workflows/ci.yml`）：推送到 GitHub 远端的 `dev`/`main`（含指向这两分支的 PR）时自动运行，四个 job：

| Job | 内容 |
|---|---|
| 后端测试 | Java 17 + H2 内存库跑 `mvn test` |
| 前端测试 + H5 构建 | Node 20：vitest 单测（含混沌 fuzzer）+ `npm run build:h5` 捕获模板/引用级错误 |
| 后台管理构建 | Node 20：`web/admin-web` 的 `check:sfc` + `vite build` |
| gitleaks | 密钥扫描（仅当前代码，不扫历史） |

> 本仓库另有微信工蜂远端：工蜂侧无 CI，推送两侧时以 GitHub 结果为准。

## 仓库结构

```
├─ frontend/      # uni-app 小程序（独立项目，npm 命令在 frontend/ 下执行）
│                 #   运行时代码在 src/；混沌/页面挂载测试基建在 tests/
├─ web/
│  ├─ admin-web/  # 后台管理（Vue 3 + Vite，www.eunomia.cc，nginx 反代 /api/ 复用后端接口）
│  ├─ product-web/# 产品介绍静态站（纯 HTML，product.eunomia.cc，不调 API）
│  └─ tech-web/   # 「技术导览」静态讲解页（纯 HTML，tech.eunomia.cc，不调 API）
├─ backend/       # Spring Boot + MyBatis-Plus + Flyway（api.eunomia.cc）
│                 #   Service 门面 + 协作者分包：service/match、service/tournament（见 docs/架构.md）
├─ docs/          # 项目文档（详见下）
├─ scripts/
│  ├─ dev-local.cmd / start-local.ps1   # 本地开发入口（后端 + 小程序 watch）
│  ├─ deploy/     # 发布/回滚 runbook（7 个 .ps1 + 服务器端 4 个 .sh：deploy-prod/start-prod/rollback-prod/backup-db + 环境模板 prod-env.example.sh + nginx/systemd）
│  ├─ run-night-chaos.mjs      # 千场无头混沌仿真入口
│  ├─ test-live-badminton-chaos.mjs  # 线上羽毛球混沌实测（新增）
│  └─ tools/      # 音频生成工具
└─ frontend/.env.example   # 前端环境变量模板（后端见 backend/local-env.example.ps1）
```

## 文档索引

| 文档 | 内容 | 何时读 |
|---|---|---|
| [`docs/README.md`](docs/README.md) | 文档总入口（主文档/手册/测试/方案/归档分类） | 第一次看文档 |
| [`docs/架构.md`](docs/架构.md) | 目录规范与分层、路由、数据流、部署拓扑 | 写代码前 / 了解整体 |
| [`docs/数据库.md`](docs/数据库.md) | 24 张表字段字典 + 枚举 + 表关系 | 写 SQL / 条件渲染 |
| [`docs/业务规则.md`](docs/业务规则.md) | 状态机、赛制流转、排名/晋级算法 | 写计分/排表逻辑 |
| [`docs/类图.md`](docs/类图.md) | 类依赖与模块结构 | 改接口/找调用链 |
| [`docs/用例.md`](docs/用例.md) | 参与者画像、验收核对点、需求风险点 | 对齐需求/验收 |
| [`docs/API接口.md`](docs/API接口.md) | 全部接口契约（入参/出参/鉴权/锁） | 写前后端对接 |
| [`docs/界面设计.md`](docs/界面设计.md) | 设计系统与交互规范 | 写前端 UI |
 | [`docs/技术栈.md`](docs/技术栈.md) | 技术点在项目里怎么落地 | 复盘/掌握技术 |
 | [`docs/manuals/后台管理.md`](docs/manuals/后台管理.md) | admin-web 定位、功能、接口复用、路线 | 改 web/admin-web |
 | [`docs/manuals/页面清单.md`](docs/manuals/页面清单.md) | 小程序页面路由 ↔ 中文说明 | 找页面/改分享链接 |
 | [`docs/manuals/羽毛球裁判操作说明书.md`](docs/manuals/羽毛球裁判操作说明书.md) | 羽毛球执裁全流程操作手册 | 裁判培训/验收 UI |
 | [`docs/manuals/排球裁判操作说明书.md`](docs/manuals/排球裁判操作说明书.md) | 排球执裁全流程操作手册 | 裁判培训/验收 UI |
 | [`docs/modules/排球计分板.md`](docs/modules/排球计分板.md) | 排球记分板模块：架构、数据流、自由人/换人/换边规则、接口依赖 | 改排球记分板/状态机 |
 | [`docs/testing/测试策略.md`](docs/testing/测试策略.md) | 跑测命令、测试架构、已知问题、手动验收、线上混沌账号 | 写测试/验收 |
 | [`docs/testing/羽毛球状态机与赛制全生命周期混沌测试指南.md`](docs/testing/羽毛球状态机与赛制全生命周期混沌测试指南.md) | 羽毛球混沌仿真与回放 | 改引擎/状态机后回归 |
 | [`docs/testing/排球状态机混沌测试与Agent接手指南.md`](docs/testing/排球状态机混沌测试与Agent接手指南.md) | 排球混沌仿真与回放 | 改排球状态机后回归 |
 | [`docs/testing/chaos-2026-排球引擎与夜间执行手册.md`](docs/testing/chaos-2026-排球引擎与夜间执行手册.md) | 排球 HTTP 混沌引擎：探针/场景/隔离实例/夜间 SOP | 跑 chaos-2026 / 部署第二实例 |
 | [`docs/testing/2026书院杯排球赛-夜间混沌测试结论-20261030.md`](docs/testing/2026书院杯排球赛-夜间混沌测试结论-20261030.md) | 夜间千场混沌实测结论、缺陷账与产物清单 | 复盘线上测试 |
 | [`docs/testing/排球自由人绑定丢失事故复盘-20261102.md`](docs/testing/排球自由人绑定丢失事故复盘-20261102.md) | 生产事故根因、修复与回归用例 | 改排球自由人/跨设备恢复时读 |
 | [`docs/plans/手写签表改造方案.md`](docs/plans/手写签表改造方案.md) | 手写签表/手写分组（drawMode）契约与落地 | 改抽签/签表链路 |
 | [`docs/plans/组别层级改造方案.md`](docs/plans/组别层级改造方案.md) | 多组别层级（division）设计与兼容层 | 改创建/组别链路 |
 | [`docs/plans/裁判权限模型与收窄方案探讨.md`](docs/plans/裁判权限模型与收窄方案探讨.md) | 裁判权限现状、越权争议（§9-4）与 4 种演进方案 | 改裁判权限/赛制推进时读 |
 | [`docs/plans/羽毛球双打拆分与四半区沙盘-可行性报告-20261025.md`](docs/plans/羽毛球双打拆分与四半区沙盘-可行性报告-20261025.md) | 双打选手拆分存储 + 四半区实时沙盘可行性（结论：可行） | 改双打创建/记分牌站位时读 |
 | [`docs/plans/执裁锁遮罩-待处理清单-20261024.md`](docs/plans/执裁锁遮罩-待处理清单-20261024.md) | 执裁锁全屏遮罩改造待处理清单（逐条附 文件:行 证据） | 改执裁锁/遮罩交互时读 |
 | [`docs/plans/羽毛球执裁链路对齐排球-事件上云与服务端恢复方案.md`](docs/plans/羽毛球执裁链路对齐排球-事件上云与服务端恢复方案.md) | 羽毛球事件上云与服务端恢复对齐排球（已落地 + 两轮对抗审查闭环） | 改羽毛球事件同步/恢复时读 |
 | [`docs/plans/README.md`](docs/plans/README.md) | 方案文档索引（活跃方案 + 归档路径） | 查方案 / 新写方案前 |
 | [`docs/archive/审查与修复记录.md`](docs/archive/审查与修复记录.md) | 两轮全链路审查归档：结论、业务拍板、遗留 backlog | 查历史决策/待办清单 |
 | [`docs/archive/全项目诊断报告-20261026.md`](docs/archive/全项目诊断报告-20261026.md) | 六维度全项目诊断快照（2026-10-26，含六维度优化方案的事实源） | 查历史诊断/评级 |

## 部署

四个域名 + 微信小程序，全部发布资产集中在 `scripts/deploy/`：

| 端 | 域名 | 服务器落地 | 发布脚本 |
|---|---|---|---|
| 后端 | `api.eunomia.cc` | `/opt/scoring/app/releases` + `current` 软链（systemd `scoring-backend`） | `deploy-backend.ps1` |
| admin-web | `www.eunomia.cc` | `/opt/scoring/web/admin/releases` + `current` | `deploy-web.ps1` |
| product-web | `product.eunomia.cc` | `/opt/scoring/web/product/releases` + `current` | `deploy-product-web.ps1` |
| tech-web | `tech.eunomia.cc` | `/opt/scoring/web/tech/releases` + `current` | `deploy-tech-web.ps1` |
| 小程序 | —（微信平台） | 无服务器，`build:mp-weixin` 后经微信开发者工具上传审核 | `prepare-release.ps1` 校验产物 |

生产服务器：`47.101.156.6`（Ubuntu 22.04，无 Docker，jar 直部署）。详见 [`docs/架构.md`](docs/架构.md) 部署一节。