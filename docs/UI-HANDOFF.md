# UI 重构交接说明

> 本文件是 UI 重构期间 AI 的唯一入口。
> 旧 UI 已从工作区清理；不要参考 git 历史、`docs/界面设计.md`、旧裁判操作说明书或 `web/product-web` 截图来还原视觉与交互。
>
> 实施分段、已拍板决策、严格模式数据裁剪与进度见
> [`docs/plans/小程序UI重构阶段表.md`](plans/小程序UI重构阶段表.md)。

## 1. 这次重构的边界

`frontend/` 被拆成三层：

| 层 | 目录 | 职责 |
|---|---|---|
| 页面壳 | `frontend/src/pages/`、`pkg-create/`、`pkg-manage/`、`pkg-archive/` | 只保留路由和空壳，等待新设计稿实现 |
| 无头业务 | `frontend/src/features/` | 页面级状态、接口调用、校验、状态机、锁、恢复、结算 |
| 基础设施 | `frontend/src/store/`、`utils/`、`static/audio_xiaoxiao/` | 登录、请求、导航、分享、锁、领域工具、比分语音 |

**唯一视觉依据是新 UI 设计稿。** 设计稿未到位前，不要根据旧代码猜配色、字号、间距、组件形态或交互方式。

## 2. 无头控制器约定

每个页面对应一个控制器：

```js
// frontend/src/features/<feature>/controller.js
export function useXxxController() {
  return {
    state,          // 语义状态
    actions,        // 加载、提交、确认、重试
    onLoad,         // 解析路由参数
    onShow,
    onBackPress,
  }
}
```

允许保留：

- `loading` / `error` / `empty`
- 需要用户决策的语义状态，例如 `pendingDecision: 'confirm-retire'`
- 表单字段、校验错误、当前步骤
- 权限、锁定、只读原因
- 接口原始数据与领域状态

必须删除：

- 弹窗/抽屉/Tab/滚动/手势的开关状态
- CSS class、内联样式、`rpx`、`--theme-*`、颜色值
- `uni.createSelectorQuery`、视口/布局测量
- 仅用于模板显示的格式化字符串
- 组件 props/events、`showXxx`、`xxxVisible`、`activeTab`

页面壳保持空白：

```vue
<template>
  <view />
</template>
```

新 UI 接入时：

- 在页面 `<script setup>` 中调用对应控制器的 `useXxxController()`，并注册 `onLoad/onShow/onBackPress/onUnload`。
- `onShareAppMessage/onShareTimeline` 必须在页面脚本中直接注册，不能放在控制器里。
- 控制器返回的 `pendingDecision` / `pendingConfirmation` 必须由新 UI 渲染确认界面并调用确认/取消动作，否则流程不会推进。

## 3. 路由与控制器映射

| 路由 | 页面用途 | 控制器 |
|---|---|---|
| `pages/index/index` | 赛事大厅 | `features/lobby` |
| `pages/mine/index` | 我的 | `features/profile` |
| `pages/tournament/detail` | 赛事详情 | `features/tournament-detail` |
| `pages/tournament/team-match` | 团体赛对阵 | `features/tournament-team-match` |
| `pages/tournament/team-record` | 团体赛记录 | `features/tournament-team-record` |
| `pages/tournament/relay-record` | 接力赛记录 | `features/tournament-relay-record` |
| `pages/tournament/individual-record` | 个人赛记录 | `features/tournament-individual-record` |
| `pages/tournament/team-lineup` | 团体赛阵容 | `features/tournament-team-lineup` |
| `pages/tournament/team-relay` | 团体接力记分 | `features/tournament-team-relay` |
| `pages/scoreboard/index` | 羽毛球记分板 | `features/badminton-scoreboard` |
| `pages/volleyball/lineup` | 排球阵容 | `features/volleyball-lineup` |
| `pages/volleyball/scoreboard` | 排球记分板 | `features/volleyball-scoreboard` |
| `pages/volleyball/record` | 排球记录 | `features/volleyball-record` |
| `pages/tournament/bracket` | 淘汰赛签表 | `features/tournament-bracket` |
| `pages/tournament/groups` | 分组与排名 | `features/tournament-groups` |
| `pages/auth/pc-confirm` | PC 登录确认 | `features/auth-pc-confirm` |
| `pages/signature/index` | 签名 | `features/signature` |
| `pkg-create/sport` | 选择运动 | `features/create-sport` |
| `pkg-create/index` | 创建羽毛球赛事 | `features/create-badminton` |
| `pkg-create/volleyball` | 创建排球赛事 | `features/create-volleyball` |
| `pkg-create/custom-ranking` | 自定义排名 | `features/create-ranking` |
| `pkg-manage/teams` | 队伍列表 | `features/manage-teams` |
| `pkg-manage/team-members` | 队伍成员 | `features/manage-team-members` |
| `pkg-manage/team-edit` | 编辑队伍 | `features/manage-team-edit` |
| `pkg-archive/mine-list` | 我的归档 | `features/archive-list` |
| `pkg-archive/archived` | 归档详情 | `features/archive-detail` |

## 4. 必须保留的领域模块

- 登录与权限：`store/auth.js`
- 请求、导航、分享、签名：`utils/request.js`、`back-navigation.js`、`share.js`、`signature-capture.js`
- 执裁锁与结算：`utils/match-lock.js`、`match-guard.js`、`settlement-winner.js`
- 排名与队伍：`utils/ranking-options.js`、`volleyball-team.js`、`pkg-create/team-paste.js`、`pkg-manage/utils/team-edit.js`
- 羽毛球：`pages/scoreboard/use-scoreboard-state.js`、`match-events.js`、`badminton-recovery.js`、`court-position.js`
- 排球：`pages/volleyball/match-state.js`、`score-recovery.js`、核心会话状态
- 赛程：`pages/tournament/groups-data.js`、`relay-scoring.js`、`relay-recovery.js`、`tournament-navigation.js`
- 比分语音：`composables/useScoreAnnouncer.js`、`static/audio_xiaoxiao/`

## 5. 验收命令

> 根目录 `README.md` 本次刻意未改动；其中仍可能指向已删除的旧 UI 文档（如 `docs/界面设计.md`、旧裁判操作说明书、`docs/modules/排球计分板.md`），待人工统一清理。

```bash
cd frontend
npm test
npm run build:h5
npm run build:mp-weixin
```

另外检查（P8/P9 新口径）：

```bash
rg "--theme-|show[A-Z]|Visible|activeTab" frontend/src
rg "#d6ff3f|#b9e42c|#edffc0|#2f4bff|#1c33d6|#d9e0ff|#e33a0e|#ffd7ca" frontend/src --glob "!styles/tokens.css" --glob "!store/theme.js"
```

- 第一条命中应仅为页面本地 UI 开关（如 `lockVisible`）或领域数据，不得出现在 `features/**` 控制器与共享 store 里。
- 第二条命中应为空：三强调色只在 `styles/tokens.css` 与 `store/theme.js` 维护。

P8/P9 手动检查：

- `pages/tournament/team-relay`：横屏三栏、段轨、`+1`、撤销、段末换边、结算、已结算终态；H5 竖屏出现横屏提示。
- `pages/auth/pc-confirm`：PC 出码后扫码进入；loading/confirm/success/error 四态；失效票据只留回首页；确认成功后 PC 轮询拿到一次 token。

### 5.1 两条硬约束

1. **不要使用 `filter`（包括 `drop-shadow` / `blur`）。**
   带 filter 的元素会把整棵子树栅格化成离屏纹理，微信 WebView 在滚动、输入框聚焦时会重新采样，导致整层文字发糊。
   硬偏移阴影统一用 `.lift`：外层普通 `view` + `::before` 纯色伪元素（同形状 `clip-path` + `translate` 偏移），文字永远在无 filter 的层里。
   自检：源文件里 `filter:` 只允许出现 `filter: none`。
2. **一级导航不换页。**
   `pages/index/index` 与 `pages/mine/index` 都是宿主页，`HallView` / `MineView` 用 `v-show` 常驻，切 Tab 不销毁页面、不重新请求。
   新增页面级一级导航时沿用 `useTabHostPage`，不要再用 `redirectTo` / `reLaunch` 切 Tab。
3. **WXSS 不支持通配选择器 `*`，组件内也不支持标签选择器。**
   不要写 `.lift > *`；影子层在下、内容在上由每张卡片自己的 `position: relative; z-index: 1` 保证。
   改完 WXSS 后用开发者工具自带的 `wcsc -lc` 过一遍（`resources/app.asar.unpacked/node_modules/wcc-exec/wcsc.exe`），`*` 会直接报 `error at token '*'`。
4. **页面只使用真实后端。**
   `frontend/src/pages/dev` 与 `VITE_USE_MOCK` / demo 构建已移除；所有页面直接使用 `features/**` 控制器和 `utils/request`。不要重新引入运行时 mock、默认样张或 `?mock=1` 分支。本地开发用 `scripts/start-local-h2.ps1` 启动真实 H2 后端。
