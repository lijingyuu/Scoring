# 🏐 羽球/排球赛事记分 — 微信小程序

为校园班赛、院系比赛及社会俱乐部量身定制的轻量级计分与赛程管理工具。支持**羽毛球**与**排球**双运动类型，覆盖"创建赛事 → 生成签表 → 实时记分 → 自动晋级 → 赛后归档"完整闭环；后台支持 **AI 秩序册一键建赛**（上传 Excel/PDF，模型抽取 + 人工复核）。

> **渠道状态（2026-12-08）**：微信小程序停在 **2.4.4**（tag `mp/v2.4.4`），不再提审与发版；`frontend/` 代码保留，改以 **H5** 形态继续演进（nginx 同源反代 `/api/`，不经微信审核）。
> 由此产生的硬约束：后端对 2.4.4 调用的接口**只做加法**——可加可选字段、可加新端点；不改名、不删除、不改语义、状态码与错误文案。网页端 `web/admin-web` 与 H5 专属能力可自由演进。

## 快速启动

| 端 | 目录 | 命令 |
|---|---|---|
| 后端 Spring Boot（H2 本地） | `backend/` | `powershell -ExecutionPolicy Bypass -File scripts/start-local-h2.ps1`（无需 MySQL；重启清空数据） |
| 后端 Spring Boot（MySQL） | `backend/` | `scripts/start-local.ps1`（需 MySQL 8.0 + `backend/local-env.ps1`） |
| 前端 uni-app 小程序 | `frontend/` | `cd frontend && npm install && npm run dev:mp-weixin:local`（自动写入局域网 API 地址；开发者工具导入 `frontend/dist/dev/mp-weixin/`） |
| H5 开发 | `frontend/` | `cd frontend && npm run dev:h5`（Vite 代理 `/api` → `127.0.0.1:8080`） |
| Web 后台 | `web/admin-web/` | `cd web/admin-web && npm install && npm run dev`（http://localhost:5173） |
| 产品介绍站 | `web/product-web/` | 纯静态，`deploy-product-web.ps1` 发布（`web/tech-web/` 技术导览站同类：`deploy-tech-web.ps1`） |

**环境要求**：Node ≥ 18 · JDK 17+ · Maven 3.9+（H2 脚本会使用本机缓存的 Maven）· 微信开发者工具；MySQL 8.0 仅完整验收时需要。

**后端本地启动（推荐 H2）**：运行 `powershell -ExecutionPolicy Bypass -File scripts/start-local-h2.ps1`。该模式使用 `dev` profile、H2 内存库和固定调试身份，不配置微信 AppID/Secret 也能登录；重启后数据清空。

**后端本地启动（MySQL）**：复制 `backend/local-env.example.ps1` → `backend/local-env.ps1` 并填 `DB_URL/DB_USERNAME/DB_PASSWORD/JWT_SECRET/WECHAT_APP_ID/WECHAT_APP_SECRET`，然后运行 `scripts/start-local.ps1`（`-ValidateOnly` 只校验配置）。

**前端不再提供 runtime mock / demo 构建**：所有页面使用真实接口；本地数据由真实后端创建。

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

## 文档

完整索引见 [docs/README.md](docs/README.md)。最常用：

| 文档 | 内容 |
|---|---|
| [架构.md](docs/架构.md) | 目录规范与分层、路由、数据流、部署拓扑 |
| [API接口.md](docs/API接口.md) | 全部接口契约（入参/出参/鉴权/锁） |
| [业务规则.md](docs/业务规则.md) | 状态机、赛制流转、排名/晋级算法 |
| [数据库.md](docs/数据库.md) | 24 张表字段字典、枚举、表关系 |
| [页面清单.md](docs/manuals/页面清单.md) | 小程序 26 个路由 ↔ 职责 |
| [测试策略.md](docs/testing/测试策略.md) | 跑测命令、测试架构、验收与已知问题 |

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