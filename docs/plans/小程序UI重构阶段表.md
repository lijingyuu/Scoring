# 小程序 UI 重构阶段表（EUNOMIA · SIDELINE）

> 本文是 UI 重构的**实施入口**，用于上下文压缩后快速续接。
> 规范与边界仍以 [`docs/UI-HANDOFF.md`](../UI-HANDOFF.md) 为准；视觉唯一依据是 `temp/prototype/`。
>
> - 基线提交：`4417d95 refactor(ui): 清理小程序旧 UI 并抽离无头业务`
> - 设计稿：`temp/prototype/`（静态 HTML + CSS，共 8 个页面 + 1 个评审总览）
> - 目标：26 个路由全部实现新 UI
> - 最后更新：2026-12-03

---

## 0. 一句话结论

26 个路由切成 10 段：**P0 设计系统底座 → P1 产品壳 → P2/P3 记分 → P4 战报与签名 → P5 建赛 → P6 管理归档 → P7 赛程团体 → P8 接力记分 → P9 登录确认/收尾**。
本轮**严格只用现有接口**：不改 `frontend/src/features/**`、不改 `backend/**`；设计稿中现有接口给不了的字段一律裁剪，不造数据。

> 2026-12-02：P7.1 已移除 runtime mock 与 demo 构建，全部页面改为真实后端。本文历史阶段中出现的“样张/demo”仅表示当时的实现记录。

---

## 1. 不可变约束

来自 `docs/UI-HANDOFF.md`，本轮继续有效：

1. 页面壳只做模板 + 调用控制器；业务全部在 `frontend/src/features/**/controller.js`。
2. 控制器不持有任何视觉状态：弹窗开关、Tab、滚动、手势、CSS、`rpx`、`--theme-*`、颜色值、视口测量都不允许。
3. 控制器暴露的 `pendingDecision` / `pendingConfirmation` **必须由新 UI 渲染**，否则流程不会推进。
4. `onShareAppMessage` / `onShareTimeline` 必须在页面 `<script setup>` 中直接注册。
5. 页面生命周期 `onLoad/onShow/onBackPress/onUnload` 由页面注册并转调控制器。
6. 不参考 git 历史、`docs/界面设计.md`、旧裁判说明书、`web/product-web` 截图还原旧 UI。
7. 本轮额外约束（已拍板）：**不改控制器、不改后端**；缺字段按第 4 节裁剪。
8. **强调色隔离**：每种强调色下，页面内容只允许出现当前强调色的色值；唯一例外是警告红（`--alert`）与主题选择器 `.theme-veil`（三色 swatch 是切换入口）。

---

## 2. 已拍板决策

| 决策 | 结论 |
|---|---|
| 强调色 | 保留 VOLT / FLARE / COBALT 三色**可运行时切换** |
| 明暗模式 | 默认跟随系统，支持手动覆盖，持久化 |
| 实施范围 | 全部 26 个路由 |
| 数据缺口 | **严格只用现有接口**；不改控制器/后端；缺字段删除或换真实字段 |
| 运行数据 | 已废除 runtime mock 与 demo 构建；所有页面走真实后端。本地开发用 H2 + dev 固定身份，完整验收用 MySQL |
| 字体 | 子集化内嵌：Barlow Condensed 数字/拉丁，Smiley Sans 固定 UI 文案；动态中文统一系统黑体 |
| 一级导航 | 单页双视图常驻：赛事/我的在同一页面 `v-show` 切换，底栏与背景不重建 |
| 硬投影 | 不使用 `filter`：用 `.lift` 纯色伪元素层 + `clip-path` 复刻切角硬阴影 |
| 战报签名页 | 从 P9 提前到 P4：战报内直接完成手写签名采集与回传，P9 只剩登录确认与收尾 |
| A4 战报导出 | 封存态底栏「生成表格」→ A4 预览 → 「保存为图片」；强制单张 1240×1754；不出现“封存”概念或红章；只导出已填数据 |
| 团体/接力样张 | 验收时开发者工具直开路由（`?auth=1` / `?signed=1` / `?sealed=1`），不加界面演示入口 |
| 深色底强调字 | 新增 `--accent-on-block`：VOLT/FLARE 保持原色，COBALT 提亮为浅蓝，避免深色叠深色 |
| 验收文档 | 允许更新 `docs/UI-HANDOFF.md` 第 5 节验收命令 |

---

## 3. 设计稿与路由映射

### 3.1 有直接设计稿的 10 个路由

| 设计稿 | 路由 | 控制器 |
|---|---|---|
| `hall.html` | `pages/index/index` | `features/lobby` |
| `detail.html` | `pages/tournament/detail` | `features/tournament-detail` |
| `me.html` | `pages/mine/index` | `features/profile` |
| `create.html` | `pkg-create/index` | `features/create-badminton` |
| `scoreboard.html` | `pages/scoreboard/index` | `features/badminton-scoreboard` |
| `scoreboard-volleyball.html` | `pages/volleyball/scoreboard` | `features/volleyball-scoreboard` |
| `report.html` | `pages/tournament/individual-record` | `features/tournament-individual-record` |
| `report.html` | `pages/tournament/team-record` | `features/tournament-team-record` |
| `report.html` | `pages/tournament/relay-record` | `features/tournament-relay-record` |
| `report.html` | `pages/volleyball/record` | `features/volleyball-record` |

`states.html` 不是路由，是**全局状态/弹层组件库**（加载、空、无结果、失败、离线、待同步、只读、无权限、执裁锁定、Toast、确认、密码、危险操作、资料补全），拆成共享组件后在需要的页面使用。

### 3.2 无设计稿、按同一语言外推的 16 个路由

| 路由 | 控制器 | 主要能力 |
|---|---|---|
| `pages/tournament/team-match` | `features/tournament-team-match` | 团体对阵、子项开赛、提前结算、续裁 |
| `pages/tournament/team-lineup` | `features/tournament-team-lineup` | 团体出场顺序、接力槽位、保存 |
| `pages/tournament/team-relay` | `features/tournament-team-relay` | 接力记分、分段、换边、结算 |
| `pages/tournament/bracket` | `features/tournament-bracket` | 淘汰赛签表、开赛/战报 |
| `pages/tournament/groups` | `features/tournament-groups` | 分组、积分榜、出线、排签、排名规则 |
| `pages/volleyball/lineup` | `features/volleyball-lineup` | 六人轮转阵容、自由人、队长 |
| `pkg-create/sport` | `features/create-sport` | 选择运动 |
| `pkg-create/volleyball` | `features/create-volleyball` | 创建排球赛事 |
| `pkg-create/custom-ranking` | `features/create-ranking` | 自定义排名优先级 |
| `pkg-manage/teams` | `features/manage-teams` | 队伍列表、选手改名 |
| `pkg-manage/team-members` | `features/manage-team-members` | 队伍成员 |
| `pkg-manage/team-edit` | `features/manage-team-edit` | 队伍/成员编辑 |
| `pkg-archive/mine-list` | `features/archive-list` | 我的收藏/创建 |
| `pkg-archive/archived` | `features/archive-detail` | 已归档列表、取消归档 |
| `pages/auth/pc-confirm` | `features/auth-pc-confirm` | PC 扫码登录确认 |
| `pages/signature/index` | `features/signature` | 签名画布 |

---

## 4. 严格模式数据裁剪表

**原则：设计稿里的虚构数字一律替换为真实字段或删除；不得为了版式造数据。**

| 页面/位置 | 设计稿元素 | 现有接口/控制器 | 落地方式 |
|---|---|---|---|
| 大厅首屏 | 默认展示“全部赛事” | `GET /tournaments` 空关键词返回 `[]`；`lobby` 空关键词清空列表 | 改为**搜索优先**：首屏搜索框 + 本地最近搜索 + 运动/状态快捷入口；有关键词才出结果 |
| 大厅统计 | 12 场进行中 / 08 即将开始 / 24 全部 | 无全量列表 | 仅在搜索结果上计算“进行中 / 即将开始 / 结果数” |
| 大厅卡片 | “32 人参赛 / 12 支队伍” | `TournamentListVO` 无人数 | 改展示 `divisionCount`、`bestOf/pointsToWin`、`location`、`favoriteCount` |
| 大厅 LIVE 滚动条 | 实时比分 `11:7` | 列表无比分 | 去掉比分；可滚动“进行中赛事名”，或整块隐藏 |
| 我的统计 | 收藏 12 / 创建 03 / 归档 08 / 执裁 02 | `/users/me` 只有昵称/头像/完善状态 | 改成真实状态条（登录状态 / 资料完善 / 当前身份）；不显示假数字 |
| 我的“最近执裁” | 最近一场执裁 | 无数据与入口 | 隐藏该行 |
| 详情指标 | 今日场次 06 | 详情 VO 无场次统计 | 删除；改为“组别数 / 参赛方合计 / 已生成签表组别数” |
| 详情组别进度 | 05 / 08 + 进度条 | `DivisionSummaryVO` 无完成场次 | 改为阶段徽标（`status` + `currentStage`）+ 规则 + 人数 |
| 详情“名单”按钮 | 参赛名单 | 只有 `goTeams`（团体赛队伍） | 仅 `isTeamTournament` 时显示；个人赛隐藏 |
| 战报指标 | 42 MIN / 18 拍 / 赛点 | `GET /matches/{id}/record` 无这些统计 | 删除；保留逐局比分、胜者、签名、封存、事件数 |
| 排球记分板 | 换人 4/6 | `useScoreboard` 只有暂停次数，无换人计数 | 只显示暂停点；换人托盘保留，但不显示次数 |
| 排球记分板 | 已同步 / 网络中断 | 控制器未暴露同步状态 | 隐藏同步徽标与离线横幅 |
| 羽毛球记分板 | 离线 / 待同步 | 事件管道内部状态未暴露 | 隐藏离线/待同步提示 |
| 建赛 | 四步向导 | 控制器没有 step 状态 | 步骤状态放页面本地；最终调用控制器校验与提交 |
| 裁判密码 | 输错 3 次锁定 60 秒 | 控制器/接口无锁定语义 | 只展示输入与错误信息，不写死锁定文案 |

---

## 5. 技术方案

### 5.1 目录

```
frontend/src/
  styles/
    tokens.css        # 颜色/字体/切角/阴影/间距；三强调色 + .is-dark
    base.css          # page/.app 壳、排版、网格背景、tabbar/dock、toast、安全区
    components.css    # btn/chip/tag/status/card/search/metrics/segments/avatar/field/modal/stamp
  components/
    layout/  AppShell.vue AppTopbar.vue AppTabbar.vue AppDock.vue ScoreShell.vue
    ui/      UiButton.vue UiChip.vue UiTag.vue UiStatus.vue UiCard.vue UiSearch.vue
             UiMetrics.vue UiSegments.vue UiAvatar.vue UiField.vue UiInput.vue
             UiModal.vue UiStamp.vue UiIcon.vue UiToast.vue UiSkeleton.vue
             UiEmpty.vue UiError.vue UiOffline.vue UiStateBlock.vue
    report/  ReportHero.vue GameScoreList.vue SignatureList.vue SealBadge.vue
    theme/   ThemeSheet.vue
  store/theme.js
  utils/display.js
  static/fonts/
```

### 5.2 样式

- 以 `temp/prototype/assets/css/{tokens,base,components}.css` 为基准移植。
- `:root` → `.app`；`body/html` → `page/.app`；元素选择器（`h1/h2/p/button/input`）全部改成类选择器。
- 保留 `clip-path`、`filter: drop-shadow`，但提供退化：无切角仍是直角，无投影仍可读。
- 尺寸保持 **px + 百分比/`vh` 流体**，页面版心 `max-width: 430px`；**不转 rpx**。
- 记分板用 `100vw/100vh + clamp()`，设计稿本身就是流体布局，不做 JS 缩放。
- 触屏用 `:active` / `hover-class` 替代 `:hover`。

### 5.3 主题

`frontend/src/store/theme.js`：

```js
state = {
  accent: 'volt' | 'flare' | 'cobalt',   // 默认 volt
  mode: 'system' | 'light' | 'dark',     // 默认 system
}
setAccent / setMode / resolvedMode
```

- 持久化到本地。
- `AppShell` 根节点挂 `accent-volt` / `accent-flare` / `accent-cobalt` 与 `is-dark`。
- 监听 `uni.onThemeChange`；切换时同步 `uni.setBackgroundColor`。
- `ThemeSheet` 由所有顶栏与记分板复用：三色 swatch + 白天/夜间/跟随系统。
- `accentLabel` 暴露当前强调色名称，页面不得再写死 `VOLT / FLARE / COBALT`。
- **强调色隔离**：页面内容只用 `var(--accent*)`；不要在页面/组件里写死其他强调色。警告红 `--alert` 与主题选择器是唯一例外。

### 5.4 字体

- Barlow Condensed：数字、拉丁字母、常用标点，4 个字形（500/700 正常、600/700 斜体）。
- Smiley Sans：固定 UI 文案用字（页面标题、按钮、标签）。
- 赛事名等动态中文回退系统黑体。
- 实现：`frontend/scripts/subset-fonts.py` 用 `pyftsubset` 生成子集，并把 woff2 转成 **base64 `@font-face`** 写入 `frontend/src/styles/fonts.css`；H5 / 小程序共用同一份，避免本地字体路径在 WXSS 不可靠。
- 当前体积：Smiley ≈ 182KB、Barlow ≈ 38KB，`fonts.css` ≈ 295KB；生成中间文件在 `frontend/.fonts-build/`（不入库）。
- 子集工具装在 `frontend/.venv`，不污染全局 Python。

### 5.5 图标

- 小程序 WXML 不支持内联 `<svg>`。
- `UiIcon.vue`：SVG path 注册表 → base64 data URI → `view` 的 `background-image`，颜色内嵌到 SVG。
- 加号、箭头、圆点、品牌菱形用纯 CSS 伪元素。

### 5.6 页面配置（`frontend/src/pages.json`）

- `globalStyle.navigationStyle: "custom"`。
- 移除原生 `tabBar`，用共享 `<AppTabbar>`；首页/我的在同一宿主页用 `v-show` 切换（见 P1 三次返修）。
- 记分页 + `team-relay`：`pageOrientation: "landscape"`、`disableScroll: true`。
- `manifest.json` 的 `mp-weixin.darkmode: true`：只有开启后 `getSystemInfoSync().theme` 才会返回真实系统主题、`onThemeChange` 才会触发，“跟随系统”在真机才生效。
- 列表页开启 `enablePullDownRefresh`。
- `manifest.json` 保持 `transformPx: false`；主题用类切换，不依赖平台 darkmode 配置。
- **P1 起**：`pages/index/index` 是首屏；`pages/dev/ui-kit` 移到 pages 末尾作为组件回归入口，P9 前删除。

### 5.7 导航

- `utils/back-navigation.js` 不改；`navigateHome` 的 `switchTab → reLaunch` 兜底继续可用。
- tabbar：赛事 → `reLaunch('/pages/index/index')`；创建 → `navigateTo('/pkg-create/sport')`；我的 → `reLaunch('/pages/mine/index')`。

### 5.8 状态组件

`states.html` 拆成：`UiSkeleton`、`UiEmpty`、`UiError`、`UiOffline`、`UiStateBlock`、`UiModal`、`UiToast`、`UiField`（密码块）。只在控制器真实暴露对应状态时使用。

### 5.9 文案红线（禁止回归）

- 禁止任何面向开发/验收/流程解释的页面文案。
- 禁止出现：`样张`、`演示`、`开发`、`验收`、`下一轮`、`补齐`、`占位`、`一套流程建完`、`创建后...`、`可以先...再...`、`按球队建赛`、`现场就能...`、`继续补充`、`自动配置`、`点下方指标...`、`怎么用`、`保存在本机`、`同步生效` 等。
- 页面只保留：名称、状态、字段、单位、数量、必要约束、错误、空态和操作按钮。
- 完整规范见 `docs/plans/界面文案规范.md`。
- `frontend/src/copy-guard.test.js` 扫描 `.vue` 模板，命中黑名单直接失败。

---

## 6. 阶段总览

| 阶段 | 名称 | 路由数 | 规模 | 依赖 | 核心出口 |
|---|---|---|---|---|---|
| **P0** | 设计系统底座 | 0 | 中 | — | token/组件/主题/字体/图标/壳可用，构建绿 |
| **P1** | 产品壳 | 3 | 中 | P0 | 搜索→详情→收藏/归档/分享全链路可点 |
| **P2** | 羽毛球记分板 | 1 | 大 | P0 | 横屏记分 + 全部决策弹层 + 执裁锁 |
| **P3** | 排球记分板 + 阵容 | 2 | 很大 | P0 | 轮转/换人/暂停/结算/阵容保存 |
| **P4** | 战报 + 签名 | 5 | 中 | P0 | 一套版式复用到 4 个控制器，签名链路闭环 |
| **P5** | 建赛流程 | 4 | 大 | P0 | 四步向导可提交，校验完整 |
| **P6** | 队伍管理 + 归档 | 5 | 中 | P0、P1 | 增删改查 + 取消归档确认 |
| **P7** | 赛程与团体 | 4 | 很大 | P0、P2、P3、P4 | 签表/分组/对阵/名单全链路 |
| **P8** | 接力记分 | 1 | 中 | P0、P2 | 分段记分 + 换边决策 + 结算 |
| **P9** | 登录确认 + 收尾 | 1 | 小 | 全部 | 26 页无空壳，验收命令更新，包体达标 |

合计：3+1+2+5+4+5+4+1+1 = **26 个路由**。

---

## 7. 各阶段明细

### P0 · 设计系统底座

**目标**：所有页面共用的视觉与交互零件一次做完。

**交付物**

- `styles/tokens.css`、`base.css`、`components.css`、`states.css`。
- `AppShell`、`AppTopbar`、`AppTabbar`、`AppDock`、`ScoreShell`。
- `UiButton`、`UiChip`、`UiTag`、`UiStatus`、`UiCard`、`UiSearch`、`UiMetrics`、`UiSegments`、`UiAvatar`、`UiField`、`UiInput`、`UiModal`、`UiStamp`、`UiIcon`、`UiToast`、`UiSkeleton`、`UiEmpty`、`UiError`、`UiOffline`、`UiStateBlock`。
- `store/theme.js` + `ThemeSheet` + `composables/useUiToast.js`。
- 字体子集脚本 `frontend/scripts/subset-fonts.py` + 生成物 `styles/fonts.css`（base64 `@font-face`）。
- `utils/display.js`：运动、赛制、状态、局分、日期等展示格式化（纯 UI 层，不放控制器）。
- `pages.json` 基础配置。
- **临时验收入口**：`pages/dev/ui-kit.vue`（组件验收页，P9 前删除）。

**出口验收**

- `npm run build:h5`、`npm run build:mp-weixin` 通过。
- `npm test` 目标全绿；本机 P0 记录：578/579 通过，排球 fuzzer 单测超时（313s > 默认 230s），与 UI 改动无关，待单独复跑确认。
- 三强调色 × 明暗切换正常。
- 按钮/状态/弹层/字体/图标在验收页可见。

**P0 微信开发者工具验收步骤**

1. `cd frontend && npm run build:mp-weixin`。
2. 微信开发者工具导入 `frontend/dist/build/mp-weixin`。
3. 首屏即 `pages/dev/ui-kit`，向下滚动查看 11 个分区。
4. 点右上角外观按钮：切换 VOLT / FLARE / COBALT 与白天 / 夜间 / 跟随。
5. 点“打开确认弹窗”“显示 Toast”“打开外观面板”，确认弹层与反馈可用。
6. 重点检查：切角、硬投影、球场网格、Barlow 数字、Smiley 标题、图标是否显示。

**P0 已做的本地视觉验证**

- H5 构建在 430px 视口下截图检查：浅色 VOLT、深色 FLARE、浅色 COBALT 三组均正常。
- `document.fonts.check` 确认 Smiley Sans 与 Barlow Condensed 均加载。
- 图标（base64 SVG + `background-image`）在浅色/深色下颜色正确。
- **强调色隔离复验**：三色 × 明暗逐元素扫描计算样式，除 `.theme-veil` 与警告红外零串色。

**强调色隔离检查**

```bash
rg "#d6ff3f|#b9e42c|#edffc0|#2f4bff|#1c33d6|#d9e0ff|#e33a0e|#ffd7ca" frontend/src --glob '!styles/tokens.css' --glob '!store/theme.js'
```

命中应为空；警告红 `#ff4a1c` / `#ff5a2a` 与主题选择器不在此检查内。

**风险**：字体包体、`clip-path`/`drop-shadow` 低端 Android 退化、WXSS 对 base64 `@font-face` 的支持差异（若不生效会自动回退系统字）。

---

### P1 · 产品壳（3 个路由）

**路由**：`pages/index/index`、`pages/mine/index`、`pages/tournament/detail`。

#### P1-1 赛事大厅

- 控制器：`features/lobby`。
- 关键状态：`state.keyword/tournaments/loading/error`、`hasKeyword`。
- 动作：`setKeyword`、`fetchTournaments`、`refresh`、`openDetail`、`goCreate`、`toggleFavorite`。
- 生命周期：`onShow`、`onPullDownRefresh`；分享用 `share.appMessage/timeline`。
- 页面结构：Hero（品牌/外观/标题）+ 搜索框 + 运动/状态 chip + 排序；有结果时统计、赛事卡、空/无结果/错误态；无关键词时最近搜索（本地）+ 引导；tabbar。
- 数据裁剪：默认不展示全量列表；卡片不显示参赛人数；不显示实时比分滚动。

#### P1-2 我的

- 控制器：`features/profile`。
- 关键状态：`state.actionLoading/error/supportEmail`、`isLoggedIn/profile/profileCompleted/primaryAction`。
- 动作：`openFavorites`、`openCreated`、`openArchived`、`runPrimaryAction`。
- 页面结构：Hero（头像/昵称/身份标签/资料完整状态）+ 赛事入口（收藏/创建/归档）+ 工具（创建/反馈/关于）+ 身份说明卡；tabbar。
- 数据裁剪：不做四宫格假统计；隐藏“最近执裁”。

#### P1-3 赛事详情

- 控制器：`features/tournament-detail`。
- 关键状态：`state.detail/loading/error/favoriteSaving/refereeAuthLoading/referees/refereesLoading/removingUserId/passwordSaving/archiveSaving`；派生 `isVolleyball/isMultiDivision/isTeamTournament/isRelayTournament/isArchived/isCreator/canManageRefereeList/canArchive`。
- 动作：`loadDetail`、`refresh`、`goBack`、`goTeams`、`goSchedule`、`goDivision`、`toggleFavorite`、`startRefereeAuth`、`verifyReferee`、`loadReferees`、`removeReferee`、`validateRefereePasswords`、`updateRefereePasswords`、`archiveTournament`。
- 页面结构：Hero（运动/状态/角色/名称/地点/赛制/收藏数）+ 指标（组别数/参赛方合计/已生成签表组别数）+ 组别卡（状态/阶段/规则/人数）+ 身份卡（收藏/分享/裁判验证/归档）+ 裁判名单管理 + 只读态 + dock。
- 数据裁剪：不做“今日场次”；组别进度改阶段徽标；个人赛隐藏“名单”。

**P1 出口**：从大厅搜索进入详情，收藏、裁判验证、归档确认、分享全链路可点；三色 × 明暗正常。

**P1 已实现（2026-12-01）**

- 胶囊安全区：`AppShell` 读取 `uni.getMenuButtonBoundingClientRect()`，注入 `--capsule-safe-right` / `--nav-bar-height`；`AppTopbar` 右侧操作整体左移，主题按钮不再被胶囊遮挡。
- 全局资料补全弹层 `ProfileEditor`：头像选择（MP `chooseAvatar` / H5 `chooseImage`）、昵称、保存/取消，接到现有 `submitProfile` / `closeProfilePopup`。
- 赛事大厅：样张构建默认预填 `2026`，首次进入直接出 6 场结果；清空搜索回到搜索首屏（最近搜索 + 使用说明）；搜索结果有真实统计、运动/状态筛选、排序、赛事卡、空/错/骨架；tabbar、分享、下拉刷新。
- 我的：登录/访客双态、真实状态条、工具、账号信息、身份卡、资料编辑；不做假统计。
- 赛事详情：Hero、真实指标、组别卡（M/W/MD 代码 + 规则 + 人数 + 真实阶段状态）、身份卡、裁判验证、归档确认、裁判名单/密码、只读态、分享；无排期/队伍入口时不渲染 dock，避免空按钮和底部空白。
- 样张：`utils/demo.js` 读取 `VITE_USE_MOCK`；`build:mp-weixin:demo` 使用 `.env.demo` 打开样张，普通 build 走真实接口；界面不出现任何“样张/演示”标记。
- 未实现的 P5/P6/P7 入口先不渲染，P1 页面上每个可见按钮都是真实可用的；对应阶段再接回。

**P1 微信开发者工具验收**

1. 演示构建：`cd frontend && npm run build:mp-weixin:demo`（读取 `.env.demo` 的 `VITE_USE_MOCK=true`）。
2. 导入 `frontend/dist/build/mp-weixin`，首屏应为赛事大厅；页面不出现“样张/演示/P5”等字样。
3. 检查右上角主题按钮完整露出，胶囊与按钮之间有可见间距。
4. 大厅：首次进入直接看到 6 场结果，关键词预填 `2026`；可搜索、筛选、排序、收藏；点“清空搜索”回到搜索首屏。
5. 我的：完整态 + 账号信息 + 身份卡；加 `?mock=0` 看访客态，确认“访客”两个字字体一致。
6. 详情：从大厅卡片进入，或直接打开 `pages/tournament/detail`；检查无 dock、无空按钮、无底部大空白，组别卡字体清晰。
7. 错误态：加 `?mock=0` 且后端未启动时，搜索只显示“赛事数据没有拿到 / 网络连接失败”，不出现 URL、HTTP 状态码、`request:fail`。
8. 切换底栏：底栏保持不动，内容 1 帧内互换；切回大厅时搜索词、筛选、滚动位置仍在，不重新加载。点击赛事卡：原生滑入详情，只有超过 120ms 才在顶部出现 2px 强调色进度条。
9. 三色 × 明暗各看一次；强调色隔离仍成立。

**正式交付**

- 确保 `VITE_API_BASE_URL` 指向正式后端。
- 运行 `cd frontend && npm run build:mp-weixin`（不读 `.env.demo`，`MOCK_ENABLED=false`）。
- 交付构建里 `?mock=1` 不生效，不会把样张带到线上。

**P1 返修（验收反馈 2026-12-01）**

- 演示构建：不再硬编码默认 mock；`build:mp-weixin:demo` 读 `.env.demo` 的 `VITE_USE_MOCK=true`，普通 `build:mp-weixin` 不加载该文件，走真实接口。
- 错误清洗：新增 `utils/user-message.js`；`request.js` 不再把 `errMsg` / `HTTP 5xx` / 相对 URL 直接抛给页面；全局包装 `uni.showToast` / `uni.showModal`；`UiError` 去掉默认 `503`。
- 字体：重新生成 `fonts.css`，当前子集已包含“访”U+8BBF；子集脚本新增 cmap 覆盖检查；赛事名、详情标题、组别名、昵称/“访客”改用 `display-dynamic` 系统黑体，避免逐字回退。
- 过渡：tabbar 从 `reLaunch` 改为 `redirectTo`，切换前 `applyPageBackground()`；大厅/我的/详情补逐页 `backgroundColor`；H5 补 `body` / `#app` 背景。

**P1 二次返修（验收反馈 2026-12-01）**

- 去开发化：删除“样张/演示/P5/P6/P7/组件验收”等所有可见文案；删除 `pages/dev/ui-kit`；未实现的创建/我的赛事/赛程/队伍入口先不渲染，不再用 P5/P6/P7 Toast 占位。
- 导航反馈：新增 `NavigationVeil` + `useNavigationFeedback`；点击赛事卡、切换 tabbar、详情返回时立即显示页面底色 + 强调色加载标记，最短展示 160ms，新页面 `onShow` 关闭；同时补卡片/tab 按压态。
- 详情空行：顶栏补“详情”标题；hero 让位从 58px 收紧到 44px、指标面板上移；移除详情 dock 和 104px 底部让位；组别卡删除“查看对阵”后用真实“签表已生成/赛程未生成/小组赛进行中”填充；我的页补“账号信息”区块减少尾部空白。
- 字体发糊（当日判断不完整，真正根因见三次返修）：先按“live 状态点脉冲动画 + filter 卡内重绘”处理，详情/大厅状态点改静态，`display-dynamic` 从 800 降到 700，并固定 CJK 系统字体栈。
- 验证：575 个非 fuzzer 用例通过；`build:mp-weixin:demo` 的 `demo.js` 为 true，普通 build 为 false；H5 截图确认无“样张”、详情无 dock/空行、三张组别卡字体一致；导航过渡层在点击后 40ms 可见。

**P1 三次返修（验收反馈 2026-12-01）**

- 发糊根因：不是字体，也不是状态点动画，而是 `filter: drop-shadow`。带 filter 的元素会把整棵子树先栅格化成离屏纹理，微信 WebView 在滚动、输入框聚焦、键盘顶起页面时重新采样这张纹理，导致整层文字一起发糊——所以搜索框聚焦时，框内的“搜索”“羽毛球”“当前显示 0 场赛事”会同时糊；深底浅字的“进行中”卡片最明显；`filter: none` 的已结束卡片正常。
- 修复：删除全部 `filter`，改用 `.lift`（伪元素纯色层 + 同形状 `clip-path` + `transform` 偏移）重做硬投影。覆盖 `.hall-search`、`.event-card`、`.me-row`、`.group-card`、`.tabbar-inner`、`.toast`、`.modal`、`.theme-sheet`、`.card--shadow*`；`UiCard` 增加影子层包裹。
- 切页架构：`pages/index/index` 与 `pages/mine/index` 改为同一宿主页的两种入口，`HallView` / `MineView` 常驻在同一页面里，切 Tab 只切 `v-show`。底栏、页面背景、主题、字体、全局弹层只有一份实例，切换不再销毁页面、不再重新请求；两个 Tab 分别记住滚动位置。
- 数据刷新：大厅从详情返回不再重新拉列表；首次进入拉一次，之后靠下拉刷新和主动搜索。我的页同理，只在挂载时加载一次。
- 详情跳转：删除全屏 `NavigationVeil` 与 `useNavigationFeedback`；`navigateTo` 原生滑入本身即时可见，只有超过 120ms 才显示顶部 2px 强调色进度条（`NavigationProgress` + `useRouteProgress`）。
- 验证：三页 × 三色，计算样式 `filter !== 'none'` 的元素数为 0；切换 Tab 主线程开销约 1ms，页面标记与滚动位置均保留；详情页组别卡、搜索框、卡片、底栏、弹层全部走影子层。
- 黑夜模式：`manifest.json` 开启 `mp-weixin.darkmode`，真机“跟随系统”才生效；已结束赛事标题由 `--block-2` 改为 `--muted`，修复深色卡片上黑字不可读；用对比度扫描复核大厅/详情/我的/主题弹层/裁判弹窗/记分板，无低于 3.2 的文本。

**P1 已做的本地验证**

- H5 430px / DPR 2 截图检查：大厅默认结果（无样张标记）、我的完整态/账号信息、详情（无 dock/空行）、主题弹层、Toast。
- 计算样式扫描：大厅、我的、详情、Toast、主题弹层，`filter !== 'none'` 元素数均为 0。
- 切页：点底栏后 60ms 检测到 `.mine-view` 显示、`.hall-view` 隐藏，`window` 标记仍在、无全屏遮罩；切回大厅滚动位置 600 → 0 → 600 保留；切换主线程开销约 1.1ms。
- 胶囊模拟：`--capsule-safe-right: 96px` 下主题/收藏/分享按钮均在胶囊左侧。
- 强调色隔离：大厅、我的、详情 × 三色共 12 次 DOM 扫描，除 `.theme-veil` 与警告红外零串色。
- `npx vitest run --exclude "**/scoreboard-fuzzer.test.js"`：36 个测试文件、575 个用例全部通过。
- `build:mp-weixin:demo` 的 `demo.js` 为 `true`；普通 `build:mp-weixin` 为 `false`；两种构建均通过。
- 已知：`volleyball/scoreboard-fuzzer` 批量用例在本机仍超时（328s > 230s），与 UI 改动无关。

---

### P2 · 羽毛球记分板（1 个路由）

**路由**：`pages/scoreboard/index`，横屏。

- 控制器：`features/badminton-scoreboard`。
- 关键状态：`lockStatus/lockReason/entryDenied/sameSession/readOnlyReason/canJudge/retryDisabled/retrying/audioMuted`；`leftTeam/rightTeam/leftScore/rightScore/leftGameWins/rightGameWins/currentGameNo/gameScores/serveSide/historyStack/retiredSide/matchEnded/matchDuration/winnerName/sidesSwapped/matchRules/matchEvents`；`isReadOnly/isLocked/rulesLocked/hasPointStarted/canLeaveWithoutResult/isDoublesCourt/courtMode/courtPlaced/leftCourtMembers/rightCourtMembers/leftAnchorIndex/rightAnchorIndex/finalGameSideSwitchThreshold`；`pendingDecision/pendingConfirmation/pendingRetireSide`；`rulesDraft/rulesLockReason`；`courtPlacementDraft/canConfirmCourtPlacement/canSwapCourt`；`settlement/isSyncingSettlement`。
- 动作：`scorePoint`、`undo`、`switchSides`、`retire`、`requestRetire`、`requestReset`、`cancelPendingConfirmation`、`confirmPendingConfirmation`、规则动作、站位动作、`resolveFinalGameSideSwitch`、`resolveGameEnd`、`retryLock`、`backFromLock`、`syncAndBack`、`leaveToRecord`、`toggleMuted`、`handleBack`。
- 必须渲染的语义状态：
  - `pendingDecision`: `game-end` / `final-game-side-switch` / `court-placement` / `next-game-court-placement`
  - `pendingConfirmation`: `retire` / `reset`
- 页面结构：赛事/局号/本机执裁；双方局分、发球、大比分；+1；撤销/暂停/更多；规则编辑；结算；执裁锁；横屏提示。
- 数据裁剪：不显示离线/待同步。

**出口**：所有决策都能走完；退赛/重置/结算闭环。

**P2 已实现（2026-12-01）**

- 路由与方向：`pages/scoreboard/index`，`pages.json` 配 `pageOrientation: "landscape"`、`disableScroll: true`、深色底——微信小程序进入页面会自动转横屏；“请横屏使用记分板”只在无法强制旋转的环境（H5/浏览器）出现，并延迟 0.5s 显示，避免自动旋转瞬间闪一下。
- 页面壳：`ScoreShell` 深色横屏，顶部返回 / 赛事标识 / 第 N 局 / 执裁状态 / 外观 / 静音；`ScoreShell` 现在也会跟随强调色，并自带 `ThemeSheet` 与 `UiToast`。
- 横屏安全区：顶栏右侧预留 `120px + env(safe-area-inset-right)`，微信胶囊不再压住外观/静音按钮。
- 比分区：左右队名（双打显示搭档名单）、本局大比分、局分条、发球标记、当前局与赛制标签、已结束局比分条。
- 操作区：左右 `+1`、撤销（`canJudge && historyStack.length`）、换边、更多菜单（临场规则 / 双方退赛 / 交换站位 / 重置比赛）。
- 决策弹层：局末（`game-end`）、决胜局技术换边（`final-game-side-switch`）、双打开局站位（`court-placement`）、局间站位（`next-game-court-placement`）、退赛/重置确认、结算、执裁锁、只读条。
- 站位弹层复用 `pages/scoreboard/court-position.js` 的 `deriveCourtView`，与状态机同源；先发球方、锚点交换、交换场地、确认全部走控制器动作。
- 结算：`settlement` 摘要展示胜方/比分/用时；`syncAndBack` 由按钮触发，自动结算仍由控制器 10s 定时器托管，页面不重复实现。
- 返回：页面先处理本地弹层，再走 `controller.onBackPress()`；`onUnload` 与 `onUnmounted` 分别接控制器的冲刷释锁与定时器清理。
- 样张通道：demo 构建（`VITE_USE_MOCK=true`）下页面使用 `pages/dev/mock-scoreboard.js` 的本地控制器，复刻同一套 `state`/`actions` 语义（站位、局末、决胜局换边、退赛、重置、规则、结算），不连后端、不抢锁；普通构建 `MOCK_ENABLED=false`，走真实控制器。页面默认双打开局，便于验收站位弹层。样张控制器也接同一个 `useScoreAnnouncer`：`+1` 会播报“比分 / 换发球 / 局点 / 赛点”，静音偏好沿用同一存储键。
- 验收入口：demo 构建里，样张赛事详情的组别卡右侧显示“进入记分 →”，点击直接进记分板（单打组走单打流程，双打组走双打站位流程），不需要真实比赛；普通构建不显示该入口。

**P2 微信开发者工具验收**

1. `cd frontend && npm run build:mp-weixin:demo`，导入 `frontend/dist/build/mp-weixin`。
2. 从大厅搜索进入样张赛事详情，点任一“进入记分 →”的组别卡。
3. 双打组先完成开局站位：选先发球方 → 交换站位 / 交换场地 → 确认站位。
4. 加分、撤销、换边；连续加到 21 分看局末弹层，确认后看局间站位。
5. 更多 → 临场规则（1/3/5 局、每局分数、追分、封顶）→ 保存后顶部赛制文案变化。
6. 更多 → 退赛 → 确认 → 结算；更多 → 重置 → 确认 → 回到开局站位。
7. 顶部外观、静音可用；真机进入页面应自动横屏，右上角胶囊与按钮之间应有明显间距。
- 验证：`build:mp-weixin:demo` 通过；`wcsc -lc` 编译全部 wxss 0 失败；`wcc` 编译全部 wxml 0 失败；H5 844×390 走通“开局站位 → 加分 → 撤销 → 21 分触发局末 → 局间站位 → 退赛确认 → 结算”“规则改成 1 局 5 分 → 保存生效”“重置 → 回到开局站位”三条链路。

---

### P3 · 排球记分板 + 阵容（2 个路由）

#### P3-1 排球记分板

- 路由：`pages/volleyball/scoreboard`，横屏。
- 控制器：`features/volleyball-scoreboard` → `useScoreboard`。
- 关键状态：`leftTeam/rightTeam/leftScore/rightScore/leftGameWins/rightGameWins/currentGameNo/gameScores/serveSide/leftTimeouts/rightTimeouts/leftCourt/rightCourt/leftLiberoRuntime/rightLiberoRuntime/leftCaptainMemberId/rightCaptainMemberId/captainPromptQueue/selectedBench/pendingDecision/pendingRetireSide/lineupReady/finalGameSideSwitchPending/isFinalGameSideSwitchPromptActive/isTransitioningToNextGame/transitionSyncError/canAdjustStartingRotation/canResetMatch/resetMatchCountdown/matchEnded/retiredSide/winnerName/settlement*`。
- 动作：`loadMatch`、`addScore`、`undo`、`requestTimeout`、`requestRetire`、`confirmRetire`、`cancelDecision`、`selectBench`、`handleCourtSlot`、`confirmCaptainSelection`、`keepCurrentDisplaySide`、`confirmDisplaySideSwitch`、`rotateStartingLineup`、`rotateCourt`、`resetMatch`、`syncAndBack`、`retryNextLineup`、`toggleScoreMuted`。
- `pendingDecision`：`choose-timeout-side` / `confirm-retire`。
- 页面结构：左右队/局分/暂停点/发球、六人轮转网格、换人托盘、菜单（规则/声音/结算/退赛）、队长提示、决胜局换边、执裁锁、横屏提示。
- 数据裁剪：不显示换人次数；不显示同步状态。

#### P3-2 排球阵容

- 路由：`pages/volleyball/lineup`，竖屏。
- 控制器：`features/volleyball-lineup`。
- 关键状态：`loading/isError/errorText/info/leftTeam/rightTeam/currentGameNo/draftLeftCourt/draftRightCourt/draftLeftLiberoSetup/draftRightLiberoSetup/draftServeSide/setupPage/editorMode/pendingMiddlePairIndexes/activeLiberoKey/pendingDecision/isReadOnly/lockDenied/lockDeniedMessage/lockGuard/confirmLineupLocked/currentEditorCourt/currentEditorLiberoSetup/currentEditorBenchMembers/canEditCurrentLineup/canPickRosterMember/canRotateCurrentLineup/canSwapStartingSides/shouldCollectReportMeta/canEditReportMeta/currentEditorRosterMembers/currentEditorMiddleBlockers`。
- 动作：`loadMatch`、`setDraftServeSide`、`openLineupEditor`、`backToSetupHome`、`rotateCurrentEditorCourt`、`selectDraftSlot`、`assignRosterMember`、`isMiddlePairSlot`、`activateLiberoSlot`、`startLiberoSetup`、`confirmMiddlePair`、`resetCurrentEditorLiberoSetup`、`swapStartingSides`、`confirmLineup`、`verifyRefereePassword`、`confirmContinueDecision`、`cancelDecision`、`goToScoreboard`、`handlePageBack`。
- `pendingDecision`：`continue-progress`。
- 页面结构：两队六宫格、替补席、自由人、队长、轮转调整、保存、执裁锁、恢复提示。

**P3 出口**：阵容保存 → 记分板加分自动轮转 → 换人/暂停/结算闭环。

**P3 已实现（2026-12-02）**

- 记分板：`pages/volleyball/scoreboard` 横屏，`ScoreShell` 三栏（左队 / 六人轮转沙盘 / 右队），底部 `+1`、撤销、暂停、更多；胶囊安全区、H5 横屏提示、深色/三色跟随。
- 轮转与换人：槽位按控制器 `dataIndex` 映射（左 `[3,0,4,1,5,2]`，右 `[2,5,1,4,0,3]`），显示球衣号、姓名、队长/自由人、发球高亮；点槽位开替补托盘，选中替补后调 `handleCourtSlot`。
- 决策：暂停选边（本地 30 秒视觉倒计时）、退赛确认、决胜局换边（本地 5 秒“保持”倒计时）、队长选择、调整首发、结算、执裁锁、只读、跨局重试。
- 阵容：`pages/volleyball/lineup` 竖屏；主页面（发球方 / 换边 / 两队 6 人 / 开始比赛 / 比赛信息 / 裁判验证 / 恢复确认），编辑页（六宫格、替补席、旋转、自由人绑定）。
- 样张：新增排球样张详情（`mock-2`），大厅排球卡 → 详情“进入阵容 →” → 阵容 → 开始比赛 → 记分板；两个本地样张控制器，普通构建自动剔除。
- 验证：demo / 普通构建通过；`wcsc`/`wcc` 0 失败；H5 走通详情→阵容→记分板、加分轮转、暂停倒计时、换人、编辑站位/旋转/自由人绑定；普通构建页面 JS 不含样张数据。

**P3 微信开发者工具验收**

1. `npm run build:mp-weixin:demo`，导入 `frontend/dist/build/mp-weixin`。
2. 大厅点排球卡（2026 院系排球联赛）→ 详情 → “进入阵容 →”。
3. 阵容：确认发球方 → 编辑站位（换人 / 旋转 / 自由人）→ 完成 → 开始比赛。
4. 记分板：加分看轮转与发球高亮；暂停选边看 30 秒倒计时；点场上队员换人；更多里看赛制 / 声音 / 退赛。
5. 决胜局 8 分换边、结算、退赛链路。

---

### P4 · 战报 + 签名（5 个路由）

**路由**：`pages/tournament/individual-record`、`team-record`、`relay-record`、`pages/volleyball/record`、`pages/signature/index`。

**共享组件**（`frontend/src/components/report/`）：`ReportHero`、`GameScoreList`、`TeamItemList`、`SignatureList`、`ReportOverlays`。全局样式在 `frontend/src/styles/report.css`。

- 个人战报：`state.record/gameScores/leftGameWins/rightGameWins/winnerSide/isDoublesRecord/rule/reportState/reportSignatures/reportComplete/reportEditAllowed/isReportSealed/pendingDecision/notice`；动作 `loadRecord`、`openRefereeAuth`、`doRefereeAuth`、`openSignature`、`saveSignatureDataUrl`、`promptSealReport`、`confirmSealReport`、`sealReport`、`goBack`。
- 团体战报：按 `record.items` 渲染项目卡；总比分为子项胜场；签名 `leftCaptain/rightCaptain/referee`；控制器没有 `header/roster/renderGames`，不要套个人赛结构。
- 接力战报：额外 `segmentScore/segmentTarget/segmentWinnerSide/segmentDelta`；`relayScoresBySegment` 为空时整段显示“待填写”，不逐段伪造。
- 排球战报：`header/roster/renderGames/signatures/coinTossBlocks/fixedScores`；四类签名（左右队长/主裁/副裁），无签名日期；控制器已自注册生命周期与分享，页面不要重复注册。
- 页面结构：Hero（赛事/组别/阶段/时间、双方与总比分、胜者横幅）+ 逐局/分段/局分 + 局内轮转与暂停 + 签名区 + 封存/修改权限 + 分享 + 返回赛程。
- 签名页：canvas 采点 → `controller.confirm(exportSignature)` → 按笔画包围盒裁剪导出 DataURL → `uni.$emit` 回传；`onUnload` 兜底取消。
- 底部状态条使用 `AppDock solid`：深色/浅色下都不与签名行叠字。
- 数据裁剪：删除用时/最长回合/赛点等不存在的指标。

**样张**：`pages/dev/mock-record.js` 提供四页本地控制器，字段与真实控制器同名；支持 `?auth=1`（未获权限）、`?signed=1`（签齐触发封存提示）、`?sealed=1`（只读）。团体/接力不加界面入口，验收时直开路由；个人/排球样张记分板结算同步后直接进入对应战报。

**出口**：4 个入口都能打开对应战报；签名、日期、封存、裁判验证、只读状态真实；签名页可独立完成采集与回传。

---

### P4.1 · A4 战报表格导出

**入口**：仅封存态，四张战报底栏统一为「生成表格 / 分享 / 返回」。

**流程**：点「生成表格」→ 隐藏 Canvas 生成 1240×1754 PNG → 预览弹层 → 「保存为图片」写相册（H5 降级下载）。未封存不出现入口。

**版式**

- 纯白底、黑字、宋体/衬线、细线表格；不使用小程序 UI 强调色
- 单张 A4，内容超高时整体等比缩放并居中，不删行、不截断
- 章节：比赛信息、比赛结果、明细表（逐局/项目/分段/局分+名单+局内记录）、签名确认、页码
- 不出现“封存 / 已封存 / 封存时间 / 封存人”，不加红色封存章
- 只导出当前 state 里真实存在的数据；空字段省略，不写“待填写”

**内容与去重**

- 个人：阶段/日期/地点/赛制、双方与局分、逐局比分、三方签名
- 团体：阶段/日期/地点/团体赛制、双方与子项胜场、项目出场与小局比分、三方签名
- 接力：阶段/日期/地点/接力规则、最终累计比分、分段目标/累计/净得分/出场、三方签名
- 排球：比赛类型/时间/地点/局制、双方与局分、局分表、上场名单、轮转/暂停/猜边、四方签名
- 日期/地点/阶段/赛制只出现一次；签名区不再重复日期；排球不重复 `scoreSummaryText`，标题去掉与比赛类型重复的组别

**代码**

- `utils/report-export/model.js`：四类战报 → 统一文档模型
- `utils/report-export/layout.js`：A4 常量、文字换行、表格测量、单页缩放、Canvas 绘制
- `utils/report-export/export.js`：签名 DataURL → 临时文件、`canvasToTempFilePath`、相册保存/H5 下载
- `composables/useReportExport.js`：生成/预览/保存状态
- `components/report/ReportExportPreview.vue`：A4 预览、保存为图片
- 四页仅接入入口与隐藏 Canvas；不改 `features/**`、不改 `backend/**`、不加新路由

**出口**：四类封存战报都能生成 1240×1754 A4 表格，预览确认后可保存；文本、表格、签名图完整且无重复。

---

### P5 · 建赛流程（4 个路由）

| 路由 | 控制器 | 结构 |
|---|---|---|
| `pkg-create/sport` | `features/create-sport` | 两张运动大卡 + 建赛说明；`onLoad` 已做资料门槛 |
| `pkg-create/index` | `features/create-badminton` | 四步向导：基础 → 赛制 → 名单 → 裁判 |
| `pkg-create/volleyball` | `features/create-volleyball` | 四步向导：基础 → 赛制 → 球队/队员 → 裁判与汇总 |
| `pkg-create/custom-ranking` | `features/create-ranking` | 优先级勾选、草稿恢复、保存 |

- 羽毛球关键状态：`state.form`（name/location/players/entryType/participantType/teamMatchTemplate/relayMemberCount/tournamentType/knockoutSlots/qualifiersPerGroup/roundRobinRounds/ranking*/thirdPlaceEnabled/refereePassword/adminRefereePassword/teams/rule/groupRule/knockoutRule）、`divisionsEnabled/divisionDrafts/activeDivisionId/customItemCount/customItemTypes/teamDraft/submitting/formError/pendingDecision`。
- 排球关键状态：`state.form`（name/location/tournamentType/knockoutSlots/qualifiersPerGroup/roundRobinRounds/ranking*/thirdPlaceEnabled/refereePassword/adminRefereePassword/teams/rule/groupRule/knockoutRule）、`teamDraft`、`submitting/formError`。
- 动作：各自的 `set*`、`addDivision`、`requestRemoveDivision`、`confirmPendingDecision`、`beginCreateTeam`、`beginEditTeam`、`addDraftMember`、`applyQuickPaste`、`setCaptain`、`saveTeam`、`removeTeam`、`openCustomRanking`、`createTournament`。
- 步骤状态放页面本地；最终调用控制器校验与提交。
- 数据裁剪：不写死“输错 3 次锁定”等接口没有的规则。

**出口**：个人赛/团体赛/排球/多组别各创建成功一次；错误校验可读。

---

### P6 · 队伍管理 + 归档（5 个路由）

| 路由 | 控制器 | 结构 |
|---|---|---|
| `pkg-manage/teams` | `features/manage-teams` | 队伍卡（人数/队长/种子）+ 新增/编辑；选手改名 |
| `pkg-manage/team-members` | `features/manage-team-members` | 成员列表（号码/队长/自由人） |
| `pkg-manage/team-edit` | `features/manage-team-edit` | 队名、成员增删改、队长、删除确认 |
| `pkg-archive/mine-list` | `features/archive-list` | 收藏/创建双列表 + 收藏切换 + 空/游客态 |
| `pkg-archive/archived` | `features/archive-detail` | 归档列表 + 取消归档二次确认 + 游客态 |

- 归档 `pendingDecision`：`unarchive`。
- 队伍编辑 `pendingDecision`：`remove-member`。
- 页面：`ManageHero` 统一返回/主题/标题区；`teams` 按 `participantType` 显示「队伍」或「选手」，个人赛仅在未开赛且 `canEdit` 时改名；`team-members` 只读；`team-edit` 行内改名/改号/换队长/删除；归档两页共用 `TournamentRow`。
- 入口：`MineView` 增加「我的收藏 / 我的创建 / 已归档比赛」；赛事详情身份卡增加「队伍名单 / 选手名单」。
- 样张：`pkg-manage/mock-manage.js`（4 支队伍、完整成员、本地增删改/换队长）与 `pkg-archive/mock-archive.js`（收藏/创建/归档、本地取消归档）。
- 状态：加载骨架、错误重试、空态、游客态、只读态；不新增后端没有的字段或队伍。

**出口**：队伍改名、成员增删、队长切换、取消归档全部闭环。

---

### P7 · 赛程与团体（4 个路由）

| 路由 | 控制器 | 结构 |
|---|---|---|
| `pages/tournament/bracket` | `features/tournament-bracket` | 轮次列 + 对阵卡 + 横向滚动 + 开赛/战报 + 冠军区 + 分享 |
| `pages/tournament/groups` | `features/tournament-groups` | 组别切换 + 积分榜 + 赛程 + 出线/排签/排名规则 + 分享 |
| `pages/tournament/team-match` | `features/tournament-team-match` | 双方 + 子项列表 + 每项状态/比分 + 开赛/记分/战报/提前结算/名单 |
| `pages/tournament/team-lineup` | `features/tournament-team-lineup` | 出场顺序槽位 + 队员选择 + 重复校验 + 保存 + 续裁 |

- `team-match` 的 `pendingDecision`：`confirm-resume` / `confirm-early-settlement`。
- `team-lineup` 的 `pendingDecision`：`confirm-resume`。
- `groups` 是最复杂的无稿页面：优先做“组别切换 + 积分榜 + 赛程”，再补出线/排签/排名规则弹层。
- 页面：`bracket` 轮次列 + 冠军区 + 第三名；`groups` 积分榜/赛程/编排三页签；`team-match` 子项开赛/继续/战报 + 提前结算；`team-lineup` 双方槽位/接力顺序 + 行内选人。
- 共享：`ManageHero`、`DivisionTabs`、`LockOverlay`、`styles/tournament.css`；组别与轮次不换行，签表区域是唯一横向滚动区。
- 入口：详情组别卡进入 `bracket` 或 `groups`；赛程比赛进入记分/团体对阵；团体赛结算进入 `team-record`。
- 本地联调：真实 H2 后端 + dev 固定身份；签表、分组、团体对阵和名单均通过真实接口读取。
- 边界：接力记分 `team-relay` 由 P8 实现；接力名单保存后直接进入 `team-relay`。

**出口**：详情 → 赛程 → 开赛 → 记分 → 战报整条链走通。

---

### P7.1 · 去除 runtime mock 与 demo 构建

- 删除 `frontend/src/pages/dev/**`、`pkg-create/mock-create.js`、`pkg-manage/mock-manage.js` 与全部 mock 测试。
- 删除 `utils/demo.js`、`VITE_USE_MOCK`、`.env.demo`、`*:demo` npm scripts。
- 页面移除 `MOCK_ENABLED` / `resolveDemoMode` / `?mock=1` / `?step=editor` 分支，统一走真实控制器。
- 本地后端新增 `scripts/start-local-h2.ps1`：H2 内存库、关闭 Flyway、`schema-h2.sql` 初始化。
- dev profile 未配置微信凭据时固定落到 `dev_mock_web_debug` 用户，避免每次 wx.login 新建用户；生产 profile 不受影响。
- 真实后端已验证：微信登录、用户资料、创建赛事、详情、签表、个人记分、分组赛程、团体对阵、团体名单。
- 边界：H2 重启清空数据；P8/P9 已在后续阶段实现。

---

### P8 · 接力记分（1 个路由）

**路由**：`pages/tournament/team-relay`，横屏，沿用羽毛球记分板骨架。

- 控制器：`features/tournament-team-relay`。
- 关键动作：`fetchDetail`、`addScore`、`advanceSegment`、`undo`、`syncResult`、`acknowledgeResume`、`confirmInitialSideSwap`、`editLineup`、`openRelayRecord`、`toggleMuted`、`goBack`、`retryLock`、`backFromLock`。
- 页面结构：大比分、分段轨、+1、撤销、换段/换边决策、结算、执裁锁。
- 数据裁剪：不显示未暴露的同步状态。

**出口**：分段切换、换边、结算不卡流程。

**P8 已实现（2026-12-03）**

- 路由：`pages/tournament/team-relay` 横屏、`disableScroll`、深色底；H5 竖屏提示。
- 版式：`ScoreShell` + 三栏（左队累计分/距目标/＋1、中段轨 + 当前段双方出场队员、右队）；换边后队名与比分整体对调，`+1` 仍按视觉侧传给控制器。
- 段轨：已完成段显示段末累计比分，当前段 LIVE，未开始段 —；第 N 段目标 = `min(基础分 × N, 总分)`。
- 决策：续裁确认（返回/继续）、开局换边（返回/保持/交换）、段末换边（返回/保持/交换）；系统返回可离页，未完成决策不会丢比分（本地缓存 + 服务端事件）。
- 终态：达标未结算显示「比赛结束 · 待结算」；结算确认后跳接力战报；重新进入已结算比赛显示 FINAL 终态与「战报」入口。
- 其他：名单不完整门槛（直接填名单）、加载/错误、执裁锁遮罩、只读横幅、比分语音、外观切换。
- 代码：`pages/tournament/relay-display.js` 纯展示计算 + `relay-display.test.js`；`npm test` 627 通过；H5 844×390 走通加分/撤销/段末换边/结算截图；小程序构建与 `wcsc`/`wcc` 通过。
- 边界：不实现「退赛」，提前结束走结算；段轨「本段」按累计差计算。

---

### P9 · 登录确认 + 收尾（1 个路由）

| 路由 | 控制器 | 结构 |
|---|---|---|
| `pages/auth/pc-confirm` | `features/auth-pc-confirm` | 票据加载/有效/过期/已用/确认成功；`state.phase/confirming/error/ticketDead`；动作 `init/confirmLogin/goHome` |

> 签名页已在 P4 实现（`pages/signature/index`），P9 不再重复。

**P9 已实现（2026-12-03）**

- 页面：`pages/auth/pc-confirm` 居中确认卡；loading / confirm / success / error 四态；昵称身份、确认/取消、2 秒自动回首页；失效页只保留「回首页」。
- 重试门槛：仅「有票据且非过期/已用/无效」显示「重新读取」；票据类错误不提供无意义重试。
- 修复：`uni.switchTab` 在已移除原生 tabBar 后必失败，改为 `navigateHome()`（switchTab + reLaunch 兜底）；确认请求改为 `silent`，错误只在页面内联/失效页显示，不叠全局 toast。
- 联调：PC `/auth/pc/qr-code` 取真实 ticket → 小程序确认 → PC `/auth/pc/status` 首次返回 CONFIRMED + token，第二次 CONSUMED；无效 ticket 走失效页且无重试。
- 收尾：26 路由无空壳；`docs/UI-HANDOFF.md` 第 5 节验收命令更新为新口径；主包体积/字体/安全区/横屏回归待人工复核。
- 边界：本地 dev 未配置微信凭据时出码为占位图，扫码需配置 `WECHAT_APP_ID` / `WECHAT_APP_SECRET` 或使用真机预览；页面本身不依赖 mock。

**收尾**

- 26 个页面无空壳。
- 更新 `docs/UI-HANDOFF.md` 第 5 节验收命令。
- 主包体积、字体、低端 Android、安全区、横屏回归。

**出口**：三条验收命令全绿，rg 新口径通过。

---

## 8. 每阶段固定动作

1. 读该页控制器，列出 `state` / `actions` / `pendingDecision` / `pendingConfirmation`。
2. 模板只用共享组件 + 页面专属布局。
3. 三套强调色 × 明暗各过一遍。
4. 补齐空/加载/错误/只读/无权限/执裁锁状态。
5. `onShareAppMessage` / `onShareTimeline` 留在页面脚本。
6. 不改 `features/*`、不改 `backend/**`；缺字段按第 4 节裁剪。
7. 段末跑三条验收命令 + 微信开发者工具真机预览。
8. 更新本文第 10 节进度表。

---

## 9. 验收命令

```bash
cd frontend
npm test
npm run build:h5
npm run build:mp-weixin
```

**新的 rg 口径**（P9 更新到 `docs/UI-HANDOFF.md`）：

```bash
rg "--theme-|show[A-Z]|Visible|activeTab" frontend/src
```

- 命中项应仅为领域数据或必要注释。
- `<style>`、`rpx` 不再作为违规项（UI 实现必然使用样式；若使用 rpx 需说明理由）。

**人工检查**

- 微信开发者工具：3 强调色 × 明暗、iPhone 安全区、Android 低端机切角/投影退化。
- 两个横屏记分页旋转正常，竖屏出现提示。
- tabbar 切换不叠栈。
- 分享卡片标题/路径正确。
- 主包 < 2MB。

---

## 10. 进度记录

> 每完成一个阶段更新此表；提交信息建议 `feat(ui): Pn ...`。

| 阶段 | 状态 | 提交 | 完成日期 | 备注 |
|---|---|---|---|---|
| P0 设计系统底座 | 已完成 | f24e8ee / 5abb0d6 / dbf6549 / 1d32416 | 2026-12-01 | 验收通过；三色条/硬编码 VOLT 已修复，三色扫描零串色 |
| P1 产品壳 | 已完成 | 328de11 / f357305 / 2334849 / 15a117a / c13e59e / 315508c / de37d15 / a7aa0b2 / 95f790c / 2a62307 / a3daa8a | 2026-12-01 | 大厅/我的/详情；env 驱动样张；去开发化；无 filter 硬投影（修整层发糊）；切页改单页双视图常驻；575 tests；三色隔离通过 |
| P2 羽毛球记分板 | 已完成 | a64fb56 / 52be94a / cb9fb64 | 2026-12-01 | 横屏记分板；全部决策弹层；站位沙盘复用 court-position；结算/执裁锁/只读；demo 构建走本地样张控制器，无需后端；wxss+wxml 编译校验通过 |
| P3 排球记分板 + 阵容 | 已完成 | 20c9e24 | 2026-12-02 | 横屏三栏记分板；六人轮转/换人/暂停倒计时/决胜局换边/结算/执裁锁；竖屏阵容主页面+编辑页+自由人；样张入口与本地控制器 |
| P4 战报 + 签名 | 已完成 | 8c9593a / 77208fe / 54b1bf9 / 83cddc6 | 2026-12-02 | 四张战报共用 ReportHero/GameScoreList/TeamItemList/SignatureList/ReportOverlays；个人/团体/接力/排球字段映射；签名画布按笔画包围盒裁剪导出并回传；封存/裁判验证/只读/登录引导；`--accent-on-block` 修复 COBALT 深底对比度；`AppDock solid` 防叠字；样张结算后进入战报；修复样张局间换边、排球局间换边、中途退出确认（不再要求撤销到 0:0）、排球换人网格斜线/号码位置与字号、排球不显示日期行、底部留白；589 tests；H5 明暗×三色与小程序样张截图通过 |
| P4.1 A4 表格导出 | 已完成 | 6b84697 | 2026-12-02 | 封存态底栏「生成表格」→ A4 预览 → 保存为图片；单张 1240×1754；四类内容映射与去重；不出现封存概念/红章；594 tests；H5 四页 A4 图与小程序预览通过 |
| P5 建赛流程 | 已完成 | ec77846 / 5315a92 / 5eac2a8 / 228d0bd / 1356302 / c19736a / f81a859 | 2026-12-02 | 四步建赛、多组别、平均换行、内联自定义排名、样张跳过资料门槛；文案红线与 copy-guard；601 tests；胶囊安全区缓存修复 |
| P6 队伍管理 + 归档 | 已完成 | 484f6a9 / c294139 / 8f8a66d / 7137383 / a5304bb / 56035df | 2026-12-02 | 队伍/选手名单、成员页、队伍编辑、收藏/创建/归档列表；我的与详情入口；样张本地增删改与取消归档；615 tests；H5/小程序明暗与截图通过 |
| P7 赛程与团体 | 已完成 | 56035df / 555dc27 / 14d8dde / 148c626 | 2026-12-03 | 用户已验收；签表、分组积分/赛程/编排、团体对阵、出场名单；详情组别入口；接力名单保存后进入 P8 |
| P7.1 去除 mock | 已完成 | 636f29e / 722e4aa / fc6e414 | 2026-12-02 | 删除前端 runtime mock/demo 构建；H2 本地启动脚本；dev 固定身份；真实后端已验证登录、建赛、详情、签表、记分、分组、团体对阵、名单；613 tests |
| P8 接力记分 | 待验收 | e56d2ee | 2026-12-03 | 横屏三栏 + 段轨 + 续裁/换边/段末决策 + 结算/终态 + 名单门槛 + 执裁锁；`relay-display` 单测；627 tests；H5 截图与小程序编译通过 |
| P9 登录确认 + 收尾 | 待验收 | e56d2ee | 2026-12-03 | 四态确认页 + 失效重试门槛；`navigateHome` 修复；PC 票据确认/轮询通过；26 路由无空壳；签名页已在 P4 完成 |

状态取值：`待开始` / `进行中` / `待验收` / `已完成` / `阻塞`。

---

## 11. 续接说明（给未来会话）

新会话按以下顺序读：

1. 本文（阶段、决策、裁剪、进度）。
2. `docs/UI-HANDOFF.md`（架构边界与路由映射）。
3. 目标页面的 `frontend/src/features/<feature>/controller.js`。
4. `temp/prototype/` 对应 HTML + `assets/css/{tokens,base,components,pages,volleyball,create,me,states}.css`。

续接规则：

- 先看第 10 节，找到第一个非“已完成”的阶段。
- 只做当前阶段，不要顺手改控制器或后端。
- 设计稿数字与接口冲突时，以第 4 节裁剪表为准。
- 若必须改控制器/后端，先停手并记录到本文“阻塞”备注，等确认。
- 不要重新引入旧 UI 文档或旧截图。

---

## 附录 A · 设计 token 速查

```css
--page: #f2f2ec;      --page-2: #e9e8df;    --card: #ffffff;
--text: #0b0b0c;      --block: #0b0b0c;     --block-2: #242621;  --block-3: #3a3c35;
--on-block: #f7f7ef;  --on-block-muted: #a9aba1;
--muted: #70736a;     --muted-2: #96998e;
--fill: #e6e4d8;      --fill-2: #d7d5c6;
--alert: #ff4a1c;

--accent(volt): #d6ff3f;   --accent-deep(volt): #b9e42c;   --accent-tint(volt): #edffc0;
--accent(flare): #ff4a1c;  --accent-deep(flare): #e33a0e;  --accent-tint(flare): #ffd7ca;
--accent(cobalt): #2f4bff; --accent-deep(cobalt): #1c33d6; --accent-tint(cobalt): #d9e0ff;

--cut: 14px; --cut-lg: 22px; --cut-sm: 8px;
--shadow-card: 7px 7px 0 rgba(11,11,12,.14);
--gutter: 20px; --topbar-h: 44px;
```

字体：

- `--font-display`: Smiley Sans → 系统黑体回退
- `--font-num`: Barlow Condensed → Bahnschrift/DIN/Impact 回退
- `--font-body`: HarmonyOS Sans SC / PingFang SC / Microsoft YaHei

暗色：`--page:#0b0c0a`、`--card:#161710`、`--text:#f4f4ec`、`--block:#141510`、`--fill:#25261f`、`--line:rgba(244,244,236,.08)`。

---

## 附录 B · 原型文件清单

| 文件 | 用途 |
|---|---|
| `temp/prototype/index.html` | 设计评审总览（不是页面） |
| `temp/prototype/hall.html` | 赛事大厅 |
| `temp/prototype/detail.html` | 赛事详情 |
| `temp/prototype/me.html` | 我的 |
| `temp/prototype/create.html` | 创建赛事 |
| `temp/prototype/report.html` | 赛后战报（4 个记录页共用） |
| `temp/prototype/scoreboard.html` | 羽毛球横屏记分板 |
| `temp/prototype/scoreboard-volleyball.html` | 排球横屏记分板 |
| `temp/prototype/states.html` | 全局状态/弹层组件库 |
| `temp/prototype/assets/css/tokens.css` | 设计 token |
| `temp/prototype/assets/css/base.css` | 页面壳/排版/tabbar/toast |
| `temp/prototype/assets/css/components.css` | 通用组件 |
| `temp/prototype/assets/css/pages.css` | 大厅/详情/战报/羽毛球记分板 |
| `temp/prototype/assets/css/volleyball.css` | 排球记分板 |
| `temp/prototype/assets/css/create.css` | 创建赛事 |
| `temp/prototype/assets/css/me.css` | 我的 |
| `temp/prototype/assets/css/states.css` | 全局状态 |
| `temp/prototype/assets/fonts/` | Smiley Sans + Barlow Condensed（需子集化） |

---

## 附录 C · 路由全量清单

主包（17）：

1. `pages/index/index` — P1
2. `pages/mine/index` — P1
3. `pages/tournament/detail` — P1
4. `pages/tournament/team-match` — P7
5. `pages/tournament/team-record` — P4
6. `pages/tournament/relay-record` — P4
7. `pages/tournament/individual-record` — P4
8. `pages/signature/index` — P4
9. `pages/tournament/team-lineup` — P7
10. `pages/tournament/team-relay` — P8
11. `pages/scoreboard/index` — P2
12. `pages/volleyball/lineup` — P3
13. `pages/volleyball/scoreboard` — P3
14. `pages/volleyball/record` — P4
15. `pages/tournament/bracket` — P7
16. `pages/tournament/groups` — P7
17. `pages/auth/pc-confirm` — P9

分包（9）：

18. `pkg-create/sport` — P5
19. `pkg-create/index` — P5
20. `pkg-create/volleyball` — P5
21. `pkg-create/custom-ranking` — P5
22. `pkg-manage/teams` — P6
23. `pkg-manage/team-members` — P6
24. `pkg-manage/team-edit` — P6
25. `pkg-archive/mine-list` — P6
26. `pkg-archive/archived` — P6
