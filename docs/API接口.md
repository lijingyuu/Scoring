# 羽球/排球赛事记分系统 — 接口文档

> 版本：v3 | 更新时间：2026-11-30（补充 V33 AI 导入链路） | 后端：Spring Boot 3.3.5 | 前端：uni-app (Vue 3)

---

## 目录

- [1. 概述](#1-概述)
- [2. 认证机制](#2-认证机制)
- [3. 通用约定](#3-通用约定)
- [4. 认证接口](#4-认证接口)
- [5. 赛事接口](#5-赛事接口)
- [6. 比赛接口](#6-比赛接口)
- [7. 枚举字典](#7-枚举字典)
- [8. 数据模型速查](#8-数据模型速查)
- [9. 组别接口（V23 新增）](#9-组别接口v23-新增)
- [10. 补充接口说明](#10-补充接口说明)
- [11. AI 秩序册导入（V33 新增）](#11-ai-秩序册导入v33-新增)
- [附录 A：接口总览](#附录-a接口总览)

---

## 1. 概述

| 项目 | 说明 |
|------|------|
| 基础路径 | `/api/v1` |
| 协议 | HTTP/1.1 |
| 数据格式 | JSON |
| 编码 | UTF-8 |
| 鉴权方式 | Bearer Token (JWT) |
| 开发环境端口 | `8080` |
| 微信小程序 | 直连 `VITE_API_BASE_URL` |
| H5/Web 开发 | Vite 代理 `/api` → `http://127.0.0.1:8080` |

---

## 2. 认证机制

### 2.1 获取 Token

微信小程序通过 `wx.login()` 获取临时 code，调用 [POST /auth/wechat-login](#41-微信登录) 换取 JWT。Web/H5 可使用 [POST /auth/register](#44-账号注册) 或 [POST /auth/password-login](#45-密码登录) 获取 JWT；PC 网页（admin-web）主推微信扫码登录（[4.6~4.9](#46-生成扫码登录小程序码pc-网页)），账号密码作为兼容保留。

开发环境仍有 `DevMockAuthFilter` 自动注入模拟 token，用于本地联调。

### 2.2 使用 Token

所有需认证的请求携带 Header：

```
Authorization: Bearer <token>
```

Token 有效期 **30 天**，前端存储在 `uni.getStorageSync('scoring_token')`。

### 2.3 权限标识

| 标识 | 含义 |
|------|------|
| 🔓 | 无需登录 |
| 🔒 | 需要登录（携带有效 Token） |

### 2.4 执裁会话锁（比赛独占）

比赛进行中的写操作要求调用方持有**该场比赛的执裁锁**。前端进入执裁页面（记分板 / 阵容填写 / 团体赛控制台）时调用 `POST /api/v1/matches/{id}/lock` 抢锁，成功后每 15s 调用 `POST /api/v1/matches/{id}/heartbeat` 续期；锁有效期 **75 秒**，超时未续期则其他设备可接管。锁由「当前用户 + 会话 token」共同标识：

```
X-Match-Lock-Token: <lockToken>
```

以下写接口除 `Authorization` 外还必须携带 `X-Match-Lock-Token`，且与服务器持有的 `match_record.lock_token`、当前用户三者一致、未过期，否则返回 `code=403`（`ForbiddenException`）：

`PUT /api/v1/matches/{id}/finish`、`PUT /api/v1/matches/{id}/restart`、`PUT /api/v1/matches/{id}/events`、`PUT /api/v1/matches/{id}/lineup-config`、`PUT /api/v1/matches/{id}/team-lineup`、`PUT /api/v1/matches/{id}/team-items/{itemCode}/start`、`PUT /api/v1/matches/{id}/team-match/settle`。（原 `PUT /api/v1/matches/{id}/score` 已于 2026-09-22 下线，见 [6.4](#64-更新比赛分数)。）

`report-meta`、`report-seal` 不强制执裁锁。锁的获取/续期/释放见 [6.15 执裁会话锁](#615-执裁会话锁比赛独占)。

---

## 3. 通用约定

### 3.1 统一响应格式

所有接口返回以下结构：

```json
{
  "code": 0,
  "message": "success",
  "data": <具体数据>
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `code` | int | `0` = 成功，非零 = 业务错误 |
| `message` | string | 提示信息 |
| `data` | any | 响应数据（`null` 表示无返回体） |

> 前端 `request.js` 自动校验 `code === 0`，成功时直接 resolve `data` 字段。

### 3.2 错误处理

业务错误（如未登录、参数校验失败）返回非零 `code` 和对应 `message`，且 **HTTP 状态码与业务 code 数值一致**（不再一律 200）。前端统一 toast 提示（可通过 `options.silent` 静默）。

**错误码表**（`GlobalExceptionHandler` 映射）：

| HTTP | code | 触发 | 示例 message |
|------|------|------|--------------|
| 400 | 400 | 参数校验失败 / 业务规则不满足 | 昵称不能为空、组别数量最多为16 |
| 401 | 401 | 未登录 / token 无效或过期 | 请先登录 |
| 403 | 403 | 执裁锁失效、无裁判授权等禁止操作 | 执裁会话已失效，请重新进入比赛、无权执裁该比赛，请确认仍在执裁名单中 |
| 409 | 409 | 并发/状态冲突 | 事件序号与已有记录冲突，请刷新后重试（服务端最大序号 N）、赛事已归档，不可再操作 |
| 429 | 429 | 限流（见 3.4） | 操作过于频繁，请稍后再试 |
| 500 | 500 | 服务器异常 | 系统异常，请稍后再试（固定文案，不外泄细节） |

### 3.3 ID 格式

实体 ID 默认为 **雪花算法 (Snowflake)** 生成的 19 位整数，以字符串形式传输；两类例外：
① 赛程引擎生成的 `match_record.id` 为 **32 位去横杠 UUID**（`IdUtil.simpleUUID()`；团体赛子场比赛不设 id，仍走雪花）；
② `web_login_session.id` 为 BIGINT 自增（见 [4.6 生成扫码登录小程序码](#46-生成扫码登录小程序码pc-网页)）。

### 3.4 限流（按 IP）

| 桶 | 适用 | 代码默认 | 生产配置 |
|----|------|---------|---------|
| login | `POST /auth/wechat-login`、`/auth/register`、`/auth/password-login`、`/auth/pc/qr-code` | 30 次/分钟 | 20 次/分钟 |
| write | 所有 `/api/**` 的 POST/PUT/DELETE/PATCH | 120 次/分钟 | 60 次/分钟 |
| pcstatus-ticket | `GET /auth/pc/status`（按 ticket 维度；前端 1.5s 轮询 = 40 次/分钟） | 60 次/分钟 | 60 次/分钟 |
| pcstatus-ip | `GET /auth/pc/status`（按 IP 维度；兼容校园网 NAT 多人同时扫码） | 240 次/分钟 | 240 次/分钟 |

超限返回 HTTP 429 + `code=429`，message 为「登录过于频繁，请稍后再试」/「操作过于频繁，请稍后再试」/「轮询过于频繁，请稍后再试」。可用环境变量 `RATE_LIMIT_ENABLED`、`LOGIN_LIMIT_PER_MINUTE`、`WRITE_LIMIT_PER_MINUTE`、`PC_STATUS_TICKET_LIMIT_PER_MINUTE`、`PC_STATUS_IP_LIMIT_PER_MINUTE` 调整。各桶独立计数；OPTIONS 预检不计。

计数状态由 Caffeine 托管（内存上界 10k key、空闲自动过期），key 喷射攻击不会造成无界膨胀。
登录失败锁定按「username+clientIp」复合维度（5 次失败锁 15 分钟），不会锁死账号本身；生产需 `TRUST_PROXY_HEADERS='true'`（nginx 已覆盖 X-Real-IP）才能拿到真实客户端 IP。

---

## 4. 认证接口

### 4.1 微信登录

```
POST /api/v1/auth/wechat-login  🔓
```

**请求体**

```json
{
  "code": "string (微信 wx.login() 返回的临时 code)"
}
```

**响应**

```json
{
  "token": "eyJhbG...",
  "profileCompleted": false
}
```

| 字段 | 说明 |
|------|------|
| `token` | JWT，后续请求放入 Authorization Header |
| `profileCompleted` | 是否已完善个人信息（昵称+头像） |

---

### 4.2 完善个人信息

```
POST /api/v1/auth/profile  🔒
```

**请求体**

```json
{
  "nickname": "string (必填，用户昵称)",
  "avatarUrl": "string (必填，头像 URL)"
}
```

**响应**

```json
{
  "id": "329847230984723",
  "nickname": "小明",
  "avatarUrl": "https://...",
  "profileCompleted": true
}
```

---

### 4.3 获取当前用户信息

```
GET /api/v1/users/me  🔒
```

**响应** — 同上 [完善个人信息](#42-完善个人信息) 的响应结构。

---

### 4.4 账号注册

```
POST /api/v1/auth/register  🔓
```

**请求体**

```json
{
  "username": "string",
  "password": "string",
  "nickname": "string (选填)"
}
```

**响应** — 同 [微信登录](#41-微信登录)，返回 JWT 和资料完善状态。

---

### 4.5 密码登录

```
POST /api/v1/auth/password-login  🔓
```

**请求体**

```json
{
  "username": "string",
  "password": "string"
}
```

**响应** — 同 [微信登录](#41-微信登录)，返回 JWT 和资料完善状态。

---

### 4.6 生成扫码登录小程序码（PC 网页）

```
POST /api/v1/auth/pc/qr-code  🔓
```

PC 网页（admin-web）发起微信扫码登录时调用。后端生成 32 位 hex 票据落库
（`web_login_session`，3 分钟有效期），并调微信 `getwxacodeunlimit`
（scene=ticket，page=`pages/auth/pc-confirm`）返回小程序码图片。

**响应**

```json
{
  "ticket": "a1b2c3d4...32位十六进制",
  "qrImage": "data:image/png;base64,...",
  "expireSeconds": 180
}
```

| 字段 | 说明 |
|------|------|
| `ticket` | 轮询凭证，同时是小程序码 scene |
| `qrImage` | 小程序码图片，可直接放入 `<img src>` |
| `expireSeconds` | 票据有效期（秒） |

> 限流：与登录接口同桶（见 3.4，生产 20 次/分钟/IP）。
> 前置条件：生产环境需在小程序后台「API IP 白名单」加入服务器出口 IP（否则报 40164）；
> `qr-check-path=true`（默认，正式模式）时要求 `pages/auth/pc-confirm` 已随正式版发布，否则报 41030。
> 临时灰度可在服务器环境加 `WECHAT_QR_CHECK_PATH=false` + `WECHAT_QR_ENV_VERSION=trial` 改出体验版码（需重启后端），详见后台管理文档。

---

### 4.7 轮询扫码状态（PC 网页）

```
GET /api/v1/auth/pc/status?ticket=xxx  🔓
```

**响应**

```json
{
  "status": "CREATED",
  "nickname": "创建者小明",
  "avatarUrl": "https://...",
  "token": "eyJhbG...",
  "profileCompleted": true
}
```

| `status` | 说明 |
|------|------|
| `CREATED` | 已出码，等待扫码 |
| `SCANNED` | 已扫码待确认，返回扫码人昵称/头像供 PC 核对 |
| `CONFIRMED` | 已确认授权，**本次一次性返回 token**（票据同时转 CONSUMED，防重放） |
| `CONSUMED` | token 已被取走，不再下发 |
| `EXPIRED` | 票据过期/无效，PC 端展示「点击刷新」 |

> 前端建议 1.5s 轮询；拿到 `token` 后与密码登录同样处理（存 token → `GET /users/me` → 进后台）。

---

### 4.8 上报扫码（小程序端）

```
POST /api/v1/auth/pc/scan  🔒
```

小程序落地页 `pages/auth/pc-confirm` 在 `onLoad` 解析 scene 后上报，驱动 PC 端展示
「已扫码，请在手机上确认」。幂等：重复上报或票据已推进时静默成功。

**请求体**

```json
{ "ticket": "string (32位hex)" }
```

---

### 4.9 确认授权（小程序端）

```
POST /api/v1/auth/pc/confirm  🔒
```

用户在手机上点击「确认授权」后调用，以当前小程序登录态为该票据点亮绿灯。
**确认人必须是上报扫码的本人**（防共享屏幕场景他人从同一张码进入替确认，导致 PC 以他人身份登录）；
仅当票据仍是 CREATED 且无人扫过时允许确认人直转（scan 上报完全丢失的容错，此时确认人即第一接触人）。

**请求体**

```json
{ "ticket": "string (32位hex)" }
```

**错误**（400）：`二维码无效` / `二维码已过期，请在电脑上刷新后重新扫码` / `二维码已被使用，请在电脑上重新发起登录` / `请使用扫码的微信号确认授权`

---

### 4.10 上传头像图片

```
POST /api/v1/files/avatars  🔒
```

**请求** — `multipart/form-data`，字段名 `file`；仅支持 JPG / PNG / WEBP：先按 `Content-Type` 白名单判定扩展名，再按文件头魔数复核真实格式（防伪造 Content-Type），单文件上限 **5MB**。

**响应** — `FileUploadVO`（统一响应结构见 [3.1](#31-统一响应格式)）

```json
{
  "url": "https://.../uploads/avatars/2f1e9c....jpg"
}
```

| 字段 | 说明 |
|------|------|
| `url` | 可公开访问的头像地址，回填到 [4.2 完善个人信息](#42-完善个人信息) 的 `avatarUrl` |

> 非 JPG/PNG/WEBP 抛 400（`头像仅支持 JPG、PNG 或 WEBP 图片`），空文件抛 400；超过 5MB 由 Spring multipart 上限直接拒绝。

---

## 5. 赛事接口

### 5.1 赛事列表

```
GET /api/v1/tournaments  🔓
```

**查询参数**

| 参数 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `keyword` | string | 否 | 搜索词，模糊匹配赛事名称和地点 |

**响应** — `TournamentListVO[]`（轻量摘要）

```json
[
  {
    "id": "329847230984723",
    "name": "2026 春季羽毛球赛",
    "location": "体育馆 A 馆",
    "status": 1,
    "sportType": 0,
    "participantType": 0,
    "teamMatchTemplate": 0,
    "tournamentType": 0,
    "knockoutSlots": 8,
    "roundRobinRounds": 1,
    "bestOf": 3,
    "pointsToWin": 21,
    "favoriteCount": 12,
    "favorite": true,
    "creator": false,
    "createTime": "2026-06-10T08:00:00",
    "divisionCount": 1
  }
]
```

> `favorite` 和 `creator` 为当前登录用户的瞬态标记（未登录均为 `false`）。新增字段说明见 [7.3](#73-参赛者类型-participanttype) 和 [7.4](#74-团体赛模板-teammatchtemplate)。
> `createTime` 为 **ISO-8601 格式**（如 `2026-06-10T08:00:00`），无时区后缀。
> 完整规则参数（gamesToWin/decidingPointsToWin/enableDeuce/capPoint/roundRuleEnabled/archived 等）**不在列表接口返回**，只在赛事详情（5.3）、对阵表（5.8）等接口给出；`divisionCount` 为赛事下组别数（V23）。

---

### 5.2 创建赛事

```
POST /api/v1/tournaments  🔒
```

#### 5.2.1 羽毛球个人赛

```json
{
  "name": "string (必填)",
  "location": "string (选填)",
  "sportType": 0,
  "participantType": 0,
  "playerCount": 1,
  "tournamentType": 0,
  "knockoutSlots": 8,
  "knockoutRounds": 3,
  "qualifiersPerGroup": 2,
  "players": [
    { "name": "张三", "seed": 1 },
    { "name": "李四", "seed": 2 }
  ],
  "rule": {
    "bestOf": 3,
    "gamesToWin": 2,
    "pointsToWin": 21,
    "decidingPointsToWin": null,
    "enableDeuce": true,
    "capPoint": 30,
    "forceFullGames": false
  }
}
```

> `forceFullGames`（V32 新增，可选）：打满三局开关，仅**排球**创建接口接受且仅 `bestOf=3` 允许 `true`（否则 400；`decidingPointsToWin` 为排球字段同理）。开启后该组别小组赛每场打满三局，终局比分只能 3:0 / 2:1，排名积分按 3:0=3/负 0、2:1=2/负 1 计（配合含 MATCH_POINTS 的模板，默认 FIVB 标准规则已满足）；分轮规则 `roundRules[].rule` 同名字段按 stageType 独立存值，淘汰赛/季军赛规则忽略该字段恒 `false`。羽毛球等非排球运动传入也被忽略。

> **个人赛双打（V31 新增）**：顶层可选字段 `playerCount`（1=单打，默认；2=双打），多组别模式改传 `divisions[].playerCount`（语义相同，各组别可独立单/双打）。`playerCount=2` 时 `players[]` 条目为参赛**组合**：新增可选 `members`（字符串数组，**必须恰好 2 人**），`name` 缺省时后端以两位成员名 `/` 拼接的组合显示名落库（如「张三/李四」）；单打恒不带 `members`（带了也忽略）。参赛方仍为 `player` 表一行（组合显示名），签表/分组/排名引擎零改动，成员明细存 `tournament_team_member`（无球衣号/自由人/队长概念）。注意与组别摘要响应里的 `playerCount` 字段（=参赛方数量）区分。
>
> 双打校验补充：同一组合内两人不得同名；**同一组别内同一名选手不得出现在多个组合**（跨组别报名不受限）；`name` 已填写时不校验其与 `members` 的一致性，以 `name` 为准落库（组合显示名与成员名单解耦，允许自定义组合名）。

#### 5.2.2 羽毛球团体赛（苏迪曼杯 5 项）

```json
{
  "name": "string (必填)",
  "location": "string (选填)",
  "sportType": 0,
  "participantType": 1,
  "teamMatchTemplate": 1,
  "tournamentType": 0,
  "knockoutSlots": 4,
  "knockoutRounds": 2,
  "teams": [
    {
      "name": "火箭队",
      "seed": 1,
      "members": [
        { "name": "队员A", "jerseyNumber": 1, "captain": true },
        { "name": "队员B", "jerseyNumber": 2 }
      ]
    }
  ],
  "rule": {
    "bestOf": 3,
    "gamesToWin": 2,
    "pointsToWin": 21,
    "decidingPointsToWin": null,
    "enableDeuce": true,
    "capPoint": 30
  }
}
```

> 团体赛模板(`teamMatchTemplate`)：
> - `1` = 苏迪曼杯 5 项 (MS/WS/MD/WD/XD)，五项独立记分，先赢 3 项者胜。
> - `2` = 接力追分赛（全双打流转，单场通过 `capPoint` 控制接力人数）。
> - `3` = 自定义多项团体赛（V24 新增）：支持 3 项 / 5 项 / 7 项（$\lceil N/2 \rceil$ 胜判定）；创建时通过 `customItems` 指定每项子项类型（`S/D/MS/WS/MD/WD/XD`）；每队报名至少 3 人。
>
> 队伍 `seed`（选填）：与个人赛选手 `seed` 规则一致 —— 刻意设置种子的队伍按种子序蛇形保位（互不同组）；未设置种子的队伍随机抽签分堆。

```json
// teamMatchTemplate = 3（自定义多项团体赛）创建示例片段：
{
  "name": "自定义 3 项羽毛球团体赛",
  "sportType": 0,
  "participantType": 1,
  "teamMatchTemplate": 3,
  "tournamentType": 0,
  "knockoutSlots": 2,
  "customItems": [
    {"displayOrder": 1, "itemType": "MS"},
    {"displayOrder": 2, "itemType": "WS"},
    {"displayOrder": 3, "itemType": "XD"}
  ],
  "teams": [
    {"name": "A队", "members": [{"name": "A1", "captain": true}, {"name": "A2", "captain": false}, {"name": "A3", "captain": false}]},
    {"name": "B队", "members": [{"name": "B1", "captain": true}, {"name": "B2", "captain": false}, {"name": "B3", "captain": false}]}
  ],
  "rule": {"bestOf": 3, "gamesToWin": 2, "pointsToWin": 21, "enableDeuce": true, "capPoint": 30}
}
```

#### 5.2.3 排球赛事

```json
{
  "name": "string (必填)",
  "location": "string (选填)",
  "sportType": 1,
  "tournamentType": 0,
  "knockoutSlots": 4,
  "knockoutRounds": 2,
  "teams": [
    {
      "name": "火箭队",
      "seed": 1,
      "members": [
        { "name": "队员A", "jerseyNumber": 1, "captain": true, "libero": false },
        { "name": "队员B", "jerseyNumber": 2, "captain": false, "libero": true }
      ]
    }
  ],
  "rule": {
    "bestOf": 5,
    "gamesToWin": 3,
    "pointsToWin": 25,
    "decidingPointsToWin": 15,
    "enableDeuce": true,
    "capPoint": 30
  }
}
```

#### 5.2.4 赛段规则与裁判密码（可选）

```json
{
  "roundRuleEnabled": true,
  "roundRules": [
    {
      "stageType": 0,
      "roundNum": 0,
      "rule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21, "decidingPointsToWin": null, "enableDeuce": true, "capPoint": 30 }
    },
    {
      "stageType": 1,
      "roundNum": 3,
      "rule": { "bestOf": 5, "gamesToWin": 3, "pointsToWin": 21, "decidingPointsToWin": null, "enableDeuce": true, "capPoint": 30 }
    }
  ],
  "refereePassword": "12345678",
  "adminRefereePassword": "87654321"
}
```

| 字段 | 说明 |
|------|------|
| `knockoutRounds` | 淘汰赛轮数，和参赛数量、淘汰名额共同决定赛程规模 |
| `rule.decidingPointsToWin` | 决胜局目标分，排球默认 15 |
| `roundRuleEnabled` | 是否启用赛段级别规则 |
| `roundRules[].stageType` | `0`=小组赛，`1`=淘汰赛 |
| `roundRules[].roundNum` | 小组赛固定 `0`；淘汰赛使用轮次号 |
| `refereePassword` | 可选，创建赛事时初始化现场执裁裁判密码（不少于8位数字） |
| `adminRefereePassword` | 可选，创建赛事时初始化赛务编排管理密码（不少于8位数字；设置时必须同时设置 `refereePassword`，且两者不得相同） |

**响应**

```json
{
  "tournamentId": "329847230984723"
}
```

#### 5.2.5 季军赛与排名模板（可选，顶层与 divisions[] 均可传）

```json
{
  "thirdPlaceEnabled": true,
  "thirdPlaceRule": { "bestOf": 3, "gamesToWin": 2, "pointsToWin": 21, "enableDeuce": true, "capPoint": 30 },
  "rankingTemplate": "FIVB_VOLLEYBALL",
  "rankingPriorities": null
}
```

| 字段 | 说明 |
|------|------|
| `thirdPlaceEnabled` | 是否生成季军赛（三四名决赛），淘汰阶段 ≥4 方可选 |
| `thirdPlaceRule` | 季军赛独立规则（RuleConfig），缺省沿用主规则 |
| `rankingTemplate` / `rankingPriorities` | 创建期预设小组排名模板，语义同 [5.16](#516-保存小组排名模板配置)；缺省 legacyDefault |

---

### 5.3 赛事详情

```
GET /api/v1/tournaments/{id}  🔓
```

**响应** — `TournamentDetailVO`。

字段集与 [赛事列表](#51-赛事列表) **不同**：详情额外含 `divisionId` / `divisionName` / `divisions`（组别摘要）、`teamMatchItems`（团体赛子项）、`roundRules`（赛段规则）、`thirdPlace*`（三四名规则）、`refereeGranted` / `canOperateMatches` / `canManageReferees` / `refereeRole` / `canManageKnockout`（当前用户权限态）。

> **当前用户权限态字段说明**（详情/小组赛/签表均返回）：
> - `refereeGranted`（boolean）：当前用户是否已获得裁判授权（ADMIN 或 SCORER 均返回 `true`）。
> - `refereeRole`（string / null）：当前用户裁判角色（`null`=未授权，`"ADMIN"`=赛务编排管理员，`"SCORER"`=现场执裁裁判）。
> - `canOperateMatches`（boolean）：当前用户是否可操作比赛计分（创建者、ADMIN、SCORER 且未归档时为 `true`）。
> - `canManageReferees`（boolean）：当前用户是否可管理裁判密码与授权（仅创建者为 `true`）。
> - `canManageKnockout`（boolean）：当前用户是否可进行出线覆盖与排签管理（创建者或 ADMIN 赛务编排管理员，且未归档时为 `true`）。

> `createTime` 为 **`"yyyy-MM-dd HH:mm:ss"` 字符串**（服务端 `DateTimeFormatter` 格式化），与列表的 ISO 格式不同。

---

### 5.4 收藏赛事

```
POST /api/v1/tournaments/{id}/favorite  🔒
```

**响应** — 无返回体 (`null`)

---

### 5.5 取消收藏

```
DELETE /api/v1/tournaments/{id}/favorite  🔒
```

**响应** — 无返回体 (`null`)

---

### 5.6 我的收藏

```
GET /api/v1/tournaments/mine/favorites  🔒
```

**响应** — `Tournament[]`，结构同 [赛事列表](#51-赛事列表)。

---

### 5.7 我创建的

```
GET /api/v1/tournaments/mine/created  🔒
```

**响应** — `Tournament[]`，结构同 [赛事列表](#51-赛事列表)。

---

#### 5.7.1 我的赛事工作台（R6，2026-12-20 新增）

`GET /api/v1/tournaments/mine/workbench` 需登录，无请求参数。未登录返回 401。服务端仅返回当前账号创建或被授予 ADMIN 的未归档赛事，身份重合时只列一次，优先显示创建者。无可管理赛事时返回空数组。SCORER 和收藏关系不授予管理能力。归档仍走创建者的 `mine/archived`。

标准响应的 `data` 包含 `serverTime` 和 `items[]`。每项包含 `id, name, location, role (CREATOR/ADMIN), sportType, participantType, teamMatchTemplate, tournamentType, status, favoriteCount, favorite, createTime, divisionCount, state, recommendedTarget, recommendedDivisionId, divisions[]`。原始 `status=1` 不能证明有过得分，多组别赛制按各组数据展示。

每个组别返回 `divisionId, name, tournamentType, phase (GROUP/KNOCKOUT/ROUND_ROBIN/UNKNOWN), pointMode, generatedMatchCount, finishedMatchCount, scoringCount, claimedCount, verificationCount, pendingSettlementCount, awaitingPromotion, state, recommendedTarget`。排除自动轮空和团体子场，保留已生成的后续赛程位置。对手未定不计异常。仅羽毛球个人单打统计逐分状态，其他赛制或证据不足时相应计数为 null。

- 正式赛果优先。最新可信终局未结算为 SETTLE。得分后即使撤销回零，仍按有效锁区分 SCORING 和 VERIFY。仅接场为 CLAIMED。重开按清理后的事件重新判断。
- 小组完成待生成淘汰赛为 PROMOTE。进度优先级依次为 VERIFY、SETTLE、PROMOTE、SCORING、STARTED、CLAIMED、READY、UNKNOWN、FINISHED。全部组别完赛后才标记整项 FINISHED。
- 默认进入目标为 OVERVIEW、LIVE、RANKINGS（循环赛完赛）或 BRACKET（淘汰赛完赛）。多个最高优先级组别并列时统一返回 CHOOSE，包括概览、现场和结果目标；唯一最高优先级组别直接返回目标及组别 ID。未指定组别时 `recommendedDivisionId` 为空。仅管理列表默认进入时应用，明确导航始终优先。

只读快照在进入和刷新时取得，不请求或续期执裁锁，不返回令牌、人员身份及事件正文。旧四个列表接口和小程序 2.4.4 契约保持不变。

---

### 5.8 淘汰赛对阵表

```
GET /api/v1/tournaments/{id}/bracket  🔓
```

**响应** — `TournamentBracketVO`

```json
{
  "id": "329847230984723",
  "name": "2026 春季赛",
  "status": 1,
  "sportType": 0,
  "tournamentType": 0,
  "knockoutSlots": 8,
  "currentStage": 2,
  "knockoutGenerated": true,
  "bestOf": 3,
  "gamesToWin": 2,
  "pointsToWin": 21,
  "enableDeuce": true,
  "capPoint": 30,
  "players": [
    {
      "id": "p1",
      "name": "张三",
      "seed": 1,
      "members": [{ "id": "m1", "name": "队员A", "jerseyNumber": 1, "captain": true, "libero": false }]
    }
  ],
  "matches": [
    {
      "id": "m1",
      "roundNum": 1,
      "matchIndex": 0,
      "status": 2,
      "leftPlayerId": "p1",
      "rightPlayerId": "p2",
      "winnerSide": "left",
      "scoreDisplay": "21:15,21:18",
      "nextMatchId": "m5"
    }
  ]
}
```

> `players` 为个人赛选手或排球队伍（含 `members`）；`matches` 通过 `nextMatchId` 串联淘汰树。响应同样包含 `refereeGranted`、`refereeRole`、`canOperateMatches`、`canManageKnockout` 等当前用户权限态字段。

---

### 5.9 小组赛数据

```
GET /api/v1/tournaments/{id}/groups  🔓
```

**响应** — `TournamentGroupsVO`

```json
{
  "id": "329847230984723",
  "knockoutSlots": 8,
  "qualifiersPerGroup": 2,
  "groups": [
    {
      "groupNo": 1,
      "players": [ ... ],
      "matches": [
        { "id": "m1", "leftPlayerId": "p1", "rightPlayerId": "p2", "status": 2, "winnerSide": "left", "scoreDisplay": "21:15,21:18" }
      ]
    }
  ]
}
```

> 响应同样包含 `refereeGranted`、`refereeRole`、`canOperateMatches`、`canManageKnockout` 等当前用户权限态字段。

---

### 5.10 小组赛积分榜

```
GET /api/v1/tournaments/{id}/group-standings  🔓
```

**响应** — `GroupStandingsVO`

```json
{
  "id": "329847230984723",
  "knockoutSlots": 8,
  "qualifiersPerGroup": 2,
  "allGroupMatchesFinished": true,
  "hasUnresolvedTie": false,
  "groups": [
    {
      "groupNo": 1,
      "standings": [
        {
          "playerId": "p1",
          "playerName": "张三",
          "seedRank": 1,
          "rank": 1,
          "displayRankText": "1",
          "qualified": true,
          "manualQualified": false,
          "tieUnresolved": false,
          "matchWins": 3,
          "matchLosses": 0,
          "matchWinRate": "1.000",
          "matchPoints": 9,
          "gameWins": 6,
          "gameLosses": 0,
          "gameWinRate": "1.000",
          "netGames": 6,
          "pointsFor": 126,
          "pointsAgainst": 80,
          "netPoints": 46,
          "pointWinRate": "1.575",
          "teamItemWins": 0,
          "teamItemLosses": 0,
          "teamItemNetWins": 0,
          "teamItemWinRate": null
        }
      ]
    }
  ]
}
```

> `matchPoints` 仅 FIVB 积分制有值；`teamItem*` 四字段仅团体赛（以大分排名）有值；`manualQualified=true` 表示该出线名次来自 [5.17](#517-保存晋级资格覆盖) 的人工覆盖；`displayRankText` 为并列名次的展示文本。

**排名规则**：胜场数 → 净胜局 → 净胜分 → 直接胜负 → 名字序

---

### 5.11 生成淘汰赛

```
POST /api/v1/tournaments/{id}/generate-knockout  🔒
```

> 仅创建者或赛务管理员（ADMIN 授权）可调；普通执裁裁判（SCORER）返回 400。仅用于「小组赛+淘汰赛」赛制。小组赛全部结束后，根据积分榜晋级者生成淘汰赛对阵。

**请求体**（可选）

```json
{
  "slots": ["<playerId 或占位>", "<playerId 或占位>", "..."],
  "generationMode": "<string>"
}
```

> `slots` 为淘汰赛槽位顺序，必须与晋级者集合完全一致（元素个数、去重后集合均须匹配，否则 400）；不传或为空时后端按积分榜自动取晋级者。
> `generationMode` 为**保留字段：当前后端不消费**（`GenerateKnockoutReq` 只有 getter/setter，无读取点），传任意值都不影响生成结果。

**响应** — 无返回体 (`null`)

---

### 5.12 归档赛事

```
PUT /api/v1/tournaments/{id}/archive  🔒
```

> 仅创建者可操作。归档后赛事从主列表隐藏，移至「我的 → 归档」。

**响应** — 无返回体 (`null`)

---

### 5.13 取消归档

```
PUT /api/v1/tournaments/{id}/unarchive  🔒
```

> 仅创建者可操作。

**响应** — 无返回体 (`null`)

---

### 5.14 我的归档

```
GET /api/v1/tournaments/mine/archived  🔒
```

**响应** — `Tournament[]`，结构同 [赛事列表](#51-赛事列表)。

---

### 5.15 获取小组排名模板配置

```
GET /api/v1/tournaments/{id}/ranking-config  🔓
```

> 仅「小组赛+淘汰赛」(`tournamentType=1`) 与「纯循环赛」(`tournamentType=2`) 支持。归档赛事对创建者仍可读。返回当前生效的排名模板；若从未配置过，返回 `legacyDefault`（自定义模板，含系统兜底）。

**响应** — `TournamentRankingConfigVO`

```json
{
  "tournamentId": "329847230984723",
  "divisionId": "329847230984723D01",
  "configVersion": 1,
  "template": "CUSTOM",
  "priorities": ["MATCH_WINS", "NET_GAMES", "NET_POINTS", "HEAD_TO_HEAD"],
  "systemFallbackCriterion": "POINT_WIN_RATE",
  "pointsSystemEnabled": false,
  "mathType": "DIFFERENCE",
  "twoWayTieH2HFirst": false,
  "withdrawPolicy": "NONE",
  "locked": false,
  "lockedAt": null,
  "creator": true
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `template` | string | 排名模板名，见 [7.7 排名模板](#77-排名模板) |
| `priorities` | string[] | 排名优先级序列（`Criterion` 枚举名，见 7.7） |
| `systemFallbackCriterion` | string\|null | 系统自动补的兜底判据（自定义模板缺小分判据时） |
| `pointsSystemEnabled` | boolean | 是否启用比赛积分制（仅 FIVB 排球） |
| `mathType` | string | `DIFFERENCE`（差值）或 `RATIO`（比率） |
| `twoWayTieH2HFirst` | boolean | 两人同分时是否优先比较直接胜负 |
| `withdrawPolicy` | string | 退赛处理策略，见 7.7 |
| `locked` | boolean | 是否已锁定（已有比赛结束后或手动锁定后） |
| `creator` | boolean | 当前用户是否为赛事创建者 |

---

### 5.16 保存小组排名模板配置

```
PUT /api/v1/tournaments/{id}/ranking-config  🔒
```

> 仅创建者可操作；仅「小组赛+淘汰赛」与「纯循环赛」支持。保存后**清空该赛事的晋级资格覆盖**（见 5.17）。一旦已有一场排名相关比赛结束，配置即锁定不可再改，除非显式传 `force=true`（人工纠错通道）。

**请求体** — `UpdateTournamentRankingConfigReq`

```json
{
  "template": "FIVB_VOLLEYBALL",
  "priorities": null,
  "force": false
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `template` | string | 预设模板名；为空或省略时按 `priorities` 自定义 |
| `priorities` | string[] | 自定义判据序列；传 `template` 时可为 `null`（沿用该预设） |
| `force` | boolean | 人工纠错逃生通道，默认 false。已有完赛排名相关比赛时配置锁定；显式传 `true` 可强制修改（同时写入 locked_at 留痕） |

> 规则：`template` 与 `priorities` 至少提供一个。给了 `template` 且 `priorities` 为空 → 直接用该预设；给了 `priorities` → 强制落为 `CUSTOM`，其余属性（`mathType`/`twoWayTieH2HFirst`/`withdrawPolicy`/`pointsSystem`）继承自 `template` 对应的预设（未给 template 时继承 `legacyDefault`）。

**响应** — `TournamentRankingConfigVO`，结构同 [5.15](#515-获取小组排名模板配置)。

---

### 5.17 保存晋级资格覆盖

```
PUT /api/v1/tournaments/{id}/qualification-overrides  🔒
```

> 仅创建者或赛务管理员（ADMIN 授权）可调；普通执裁裁判（SCORER）返回 400。仅「小组赛+淘汰赛」(`tournamentType=1`) 支持；淘汰赛生成后不可再改。用于在小组赛结束、但出线名次存在无法用规则自动裁决的并列（`tieUnresolved`）时，由人工指定出线选手。

**请求体** — `UpdateQualificationOverridesReq`

```json
{
  "overrides": [
    { "groupNo": 1, "rankSlot": 2, "playerId": "p42" },
    { "groupNo": 3, "rankSlot": 1, "playerId": "p17" }
  ]
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `overrides` | Item[] | 覆盖列表；传空数组或 `null` 表示清空全部覆盖 |
| `overrides[].groupNo` | int | 小组号 |
| `overrides[].rankSlot` | int | 出线名次（1..`qualifiersPerGroup`），仅限未决名次 |
| `overrides[].playerId` | string | 指定该名次的选手（必须属于该小组且处于未决并列） |

> 校验：必须覆盖**每个**存在未决并列的小组的**全部**未决名次，数量不能多也不能少；同一 (groupNo, rankSlot) 与同一 player 均不可重复。

**响应** — 无返回体 (`null`)

---

### 5.18 生成淘汰赛预览

```
POST /api/v1/tournaments/{id}/knockout-preview  🔒
```

> 仅创建者或赛务管理员（ADMIN 授权）可调；普通执裁裁判（SCORER）返回 400。仅「小组赛+淘汰赛」支持；淘汰赛生成后不可预览。用于在正式 `generate-knockout` 前预览首轮对阵（不含三四名赛）。

**响应** — `KnockoutPreviewVO`

```json
{
  "id": "329847230984723",
  "knockoutSlots": 8,
  "qualifiersPerGroup": 2,
  "allGroupMatchesFinished": true,
  "hasUnresolvedTie": false,
  "matches": [
    {
      "slotIndex": 0,
      "leftPlayer": { "playerId": "p1", "playerName": "张三", "groupNo": 1, "groupRank": 1, "seedRank": 1 },
      "rightPlayer": { "playerId": "p2", "playerName": "李四", "groupNo": 4, "groupRank": 2, "seedRank": null }
    }
  ]
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `matches` | MatchVO[] | 首轮对阵（蛇形排法，两两配对） |
| `matches[].slotIndex` | int | 槽位序号 |
| `matches[].leftPlayer/rightPlayer` | ParticipantVO | 参赛方；轮空位为 `null` |
| `ParticipantVO.groupRank` | int | 小组名次 |
| `ParticipantVO.seedRank` | int\|null | 种子排名 |

---

 ### 5.19 编辑队伍 / 选手改名（创建者）
 
 ```
 PUT /api/v1/tournaments/{id}/teams/{participantId}  🔒
 ```
 
 > 仅创建者可操作；归档赛事只读。团体赛（排球/羽毛球团体）支持改队名/追加队员/改成员；
> **个人赛（2026-10 起）支持改选手姓名**：仅未开赛（无任何记分/执裁锁/退赛/完赛痕迹）时放行，
> 且请求体只能是 `{ "name": ... }` 纯改名——携带 `addMembers`/`updateMembers` 返回 400「个人赛仅支持修改选手姓名」；
> 已开赛或已完赛返回 400「个人赛仅未开赛时支持修改选手姓名」。改名按 `playerId` 实时生效于签表/赛程/战报，种子序号不支持后改。
 > 有意不支持：新增/删除队伍、删除队员。团体赛校验与创建时一致：排球球衣号码必填且全队唯一、自由人必须带号码、全队恰好 1 名队长。
 > **完赛闸门（团体赛）**：赛事已结束（status=2）时仅允许修改队名，携带 `addMembers`/`updateMembers` 将返回 400「赛事已完赛，仅允许修改队名」；三项全部为空也返回 400「没有需要保存的修改」。

**请求体**

```json
{
  "name": "雷暴（选填，传则改队名）",
  "addMembers": [
    { "name": "新队员", "jerseyNumber": 7, "libero": false, "captain": false }
  ],
  "updateMembers": [
    { "memberId": "m3", "name": "新姓名（选填）", "jerseyNumber": 9 }
  ]
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `name` | string\|null | 新队名；`null`/缺省表示不修改 |
| `addMembers` | TeamMemberEntry[]\|null | 追加队员；排球需 `jerseyNumber`，羽毛球忽略号码字段 |
| `updateMembers` | MemberUpdateEntry[]\|null | 修改已有队员的姓名/球衣号码；`memberId` 必填，其余 `null` 表示不修改；号码修改仅排球生效 |

**响应** — 空数据 `ApiResponse<Void>`；错误时 `message` 说明原因（如"球衣号码 7 已被使用"、"全队必须有且仅有1名队长"）。

**关联行为**：`GET /tournaments/{id}/teams` 响应新增 `creator` 布尔字段（当前用户是否创建者），前端据此显示/隐藏编辑入口；队名修改会实时反映到赛程与对阵（名称均从 `Player` 动态解析，无冗余副本）。`teams[].seedRank` 返回队伍种子序号（创建时填写，int\|null），与个人赛 `seedRank` 语义一致。

---

## 6. 比赛接口

> 进行中的比赛写接口（`score / finish / restart / events / lineup-config / team-lineup / team-items/{itemCode}/start / team-match/settle`）除 `Authorization` 外还要求请求头 `X-Match-Lock-Token`，详见 [2.4 执裁会话锁](#24-执裁会话锁比赛独占) 与 [6.15](#615-执裁会话锁比赛独占)。

### 6.1 校验比赛操作权限

```
GET /api/v1/matches/{id}/can-operate  🔒
```

校验当前用户是否有权操作该场比赛。权限条件：用户为赛事创建者，或已被授权为该赛事裁判，且赛事未归档。

**响应**

```json
true
```

| 值 | 说明 |
|---|---|
| `true` | 当前用户可以操作该比赛 |
| `false` | 当前用户无操作权限（非创建者、非授权裁判、赛事已归档，或未登录） |

> 前端在计分板、阵容填写、团体赛控制台等页面 onLoad 时调用此接口，无权限时返回上一页并提示用户先录入裁判身份。


### 6.2 结束比赛

```
PUT /api/v1/matches/{id}/finish  🔒
```

**请求体**

```json
{
  "winnerSide": "left",
  "leftScore": 2,
  "rightScore": 0,
  "retiredSide": null,
  "gameScores": [
    { "gameNo": 1, "leftScore": 21, "rightScore": 15, "winnerSide": "left" },
    { "gameNo": 2, "leftScore": 21, "rightScore": 18, "winnerSide": "left" }
  ]
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `winnerSide` | string | **是** | `"left"` 或 `"right"` |
| `leftScore` | int | **是** | 左侧赢得局数，接力赛填左队最终累计分 |
| `rightScore` | int | **是** | 右侧赢得局数，接力赛填右队最终累计分 |
| `retiredSide` | string | 否 | 弃权方 `"left"` / `"right"` |
 | `leftGameWins` | int | 标准完赛必传 | 左侧（参与方视角）已胜局数。**非遗留字段**：后端落库并与 `winnerSide`、`gamesToWin`、`gameScores` 局数三重交叉校验，排名引擎直接消费；换边场景前端须先还原为参与方视角再传 |
 | `rightGameWins` | int | 标准完赛必传 | 右侧（参与方视角）已胜局数，校验与消费同上 |
| `gameScores` | array | **非弃权时必填** | 每局详细比分（`retiredSide` 为空时不得为空） |
| `relaySegmentScores` | array | 接力赛必填 | 分段累计比分，元素结构同 `gameScores`，`gameNo` 从 1 按顺序覆盖全部配置段数。接力结算成功后写入 `game_scores`。其他赛制使用 `gameScores` |

接力赛正常完赛时，`gameScores` 传唯一一局，`gameNo=1`，比分、胜方与末段及顶层字段一致。胜队胜局数为 1，负队为 0。比分按参赛双方原始位置填写。每段两队累计分均不得下降，领先方达到该段目标分。提交前同步全部计分事件。接力正常结算不接受 `retiredSide`。

接力比分或分段阵容不合法时返回 400。事件未同步齐全、末分未到达或服务端分段记录与请求不符时返回 409。本次拒绝保留有效执裁会话和已有记录，确认原设备已补传后可重新提交。已完赛重复提交仍返回 400。

接力结算前，服务端要求本场 `eventSeq` 从 1 连续到末条，并核对末条事件的比分及有效分段。缺号或末分未到时提示「比分未同步，请联网后重试」。分段记录与请求不一致时提示「分段记录不一致，请核对比分」。已标为同步但实际缺失的事件，不能仅靠重提结算补齐。

> **打满三局校验（V32）**：当比赛生效规则中 `forceFullGames=true`（仅排球 BO3，创建时开启）时，胜方局数接受区间从「恰好等于 gamesToWin」放宽为「[gamesToWin, bestOf]」，且非弃权场总局数必须填满 bestOf（BO3 即终局只能 3:0 / 2:1，2:0 被拒绝）；弃权/退赛场次维持原契约（胜方局数补满 gamesToWin，`gameScores` 只保留已打完的局）。开关关闭时校验行为与历史完全一致。

**响应** — 无返回体 (`null`)

> 淘汰赛中，胜者会自动推进到 `nextMatchId` 对应的下一场比赛。

---

### 6.3 重新开始比赛

```
PUT /api/v1/matches/{id}/restart  🔒
```

**响应** — 无返回体 (`null`)

> **权限规则**：
> - 未完赛（`status < 2`）：创建者/赛务管理员/执裁裁判均可；
> - 已完赛（`status = 2` 或 `3`）：仅创建者或赛务管理员，错误文案『已完赛的比赛仅赛务管理员或创建者可重开』。
>
> 重置比赛为初始状态，清除所有比分，并删除该场的事件流水（`match_event`）、阵容配置（`lineup-config`）、战报元数据（`report-meta`）。
> 如果胜者已晋级到下一场，同时清除下一场的晋级者。

---

### 6.4 更新比赛分数

```
PUT /api/v1/matches/{id}/score  🔒
```

> ❌ **已于 2026-09-22 下线**（原旁路完赛通道，能力由 [6.2 结束比赛](#62-结束比赛) 覆盖）：该端点只写 `scoreDisplay`/`winnerId`/`status` 就置完赛，不写局分、不校验 `gamesToWin`，脚本调用会产出 `0:0` 完赛记录污染净胜局判据；`MatchController` 方法与 `MatchSettlementService.updateMatchResult*` 一并删除，调用将返回 404。

**（下线前）请求体**

```json
{
  "scoreDisplay": "21:15,21:18",
  "winnerId": "p1"
}
```

**（下线前）响应** — 无返回体 (`null`)

---

### 6.5 获取阵容配置

```
GET /api/v1/matches/{id}/lineup-config  🔓
```

**查询参数**

| 参数 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `gameNo` | int | **是** | 局号 |

**响应** — `MatchLineupConfigVO`

```json
{
  "gameNo": 1,
  "exists": true,
  "effectiveFromGameNo": 1,
  "config": {
    "serveSide": "left",
    "left": {
      "court": ["p1", "p2", "p3", "p4", "p5", "p6"],
      "middlePairIndexes": [2, 3],
      "libero1Id": "m5",
      "libero2Id": null
    },
    "right": {
      "court": ["p7", "p8", "p9", "p10", "p11", "p12"],
      "middlePairIndexes": [1, 2],
      "libero1Id": "m16",
      "libero2Id": null
    }
  },
  "reportMeta": {
    "matchTimeText": "2026-06-10 08:00:00",
    "chiefRefereeName": "张三",
    "assistantRefereeName": ""
  }
}
```

> 如果 `gameNo` 对应的局没有配置，自动回退到最近一局的配置。
> `reportMeta` 为战报头部预填信息（比赛时间文本 / 主裁 / 副裁），取自 `match_report_meta`；无记录时三个字段均为空字符串。

---

### 6.6 保存阵容配置

```
PUT /api/v1/matches/{id}/lineup-config  🔒
```

**请求体** — 结构同 [6.5 获取阵容配置](#65-获取阵容配置) 中的 `config`，外加 `gameNo` 和 `serveSide`：

```json
{
  "gameNo": 1,
  "serveSide": "left",
  "left": { "court": [...], "middlePairIndexes": [...], "libero1Id": "...", "libero2Id": "..." },
  "right": { "court": [...], "middlePairIndexes": [...], "libero1Id": "...", "libero2Id": "..." }
}
```

**响应** — 无返回体 (`null`)

---

### 6.7 获取比赛记录

```
GET /api/v1/matches/{id}/record  🔓
```

**响应** — `MatchRecordDetailVO`

> V23 起含 `divisionId` / `divisionName`（比赛所属组别，单组别赛事为"默认组别"）；返回赛程页时据此定位组别。新增 `canRestartMatch`（boolean，当前用户可否重开该场：未完赛=创建者/ADMIN/SCORER，已完赛=仅创建者/ADMIN）。
>
> V31 起新增 `playerCountPerParticipant`（int，每参赛方人数）：团体赛子项（stage_type=2）取该子项选定的出场人数（单打 1 / 双打 2 / 接力人数），其余比赛取组别 `entry_player_count`（羽毛球个人赛双打=2；排球团体赛整场亦走组别值=1），默认 1。记分牌四半区站位沙盘据此布局；`left`/`right` 参赛方自带 `members`（个人赛双打即两位组合成员）。
>
> 羽毛球个人赛/团体子项（2026-10 起）：记录页展示不受影响；执裁页进入时用本接口做「分数交接」——
> 取最新事件的 `payload.runtime` 重放当前状态（比分/局分/发球方/规则/退赛态），并用 `prevRuntime`
> 重建撤销栈。服务端接口本身无运动区分（`requireMatchReadable`，不需执裁锁）。

```json
{
  "matchId": "m1",
  "tournamentId": "329847230984723",
  "tournamentName": "2026 春季赛",
  "divisionId": "329847230984723D01",
  "divisionName": "男单组",
  "roundNum": 2,
  "matchIndex": 1,
  "status": 2,
  "canRestartMatch": true,
  "bestOf": 5,
  "gamesToWin": 3,
  "pointsToWin": 25,
  "enableDeuce": true,
  "capPoint": 30,
  "forceFullGames": false,
  "playerCountPerParticipant": 1,
  "scoreDisplay": "3:1",
  "leftGameWins": 3,
  "rightGameWins": 1,
  "winnerSide": "left",
  "retiredSide": null,
  "left": {
    "id": "p1",
    "name": "火箭队",
    "members": [ ... ]
  },
  "right": {
    "id": "p2",
    "name": "星火队",
    "members": [ ... ]
  },
  "gameScores": [
    { "gameNo": 1, "leftScore": 25, "rightScore": 20, "winnerSide": "left" }
  ],
  "rosterSnapshot": {
    "leftMembers": [ ... ],
    "rightMembers": [ ... ]
  },
  "lineupSnapshots": [
    {
      "gameNo": 1,
      "serveSide": "left",
      "left": { "court": [ ... ] },
      "right": { "court": [ ... ] }
    }
  ],
  "events": [
    {
      "eventSeq": 1,
      "eventType": "substitution",
      "eventTypeLabel": "换人",
      "gameNo": 1,
      "leftScore": 12,
      "rightScore": 10,
      "serveSide": "left",
      "summary": "左队 #5 换下 #3",
      "detailLines": ["...", "..."],
      "createTime": "2026-06-15T10:30:00"
    }
  ]
}
```

> **undo 补偿（`revertToSeq`）**：前端撤销只补写一条 `score_snapshot`（`payload.reason = "undo"`），
> 已入库的换人/暂停/队长变更/换边本身不会删除。新版本客户端会在该 payload 里带上
> `revertToSeq = R`（撤销生效后应保留的最后一条事件序号）；读模型按 `eventSeq` 升序扫描，
> 把 `seq > R` 且位于该 undo 快照之前的 `substitution` / `timeout` / `captain_change` / `side_switch`
> 视为已撤销，**从 `events` 事件流与 `reportRender`（轮次表替补号、暂停行）中剔除**，undo 之后的新事件照常渲染。
> `score_snapshot` 自身分组渲染不变；不带 `revertToSeq` 的旧数据（旧版本客户端）不做补偿，维持原状。

---

### 6.8 批量保存比赛事件

```
PUT /api/v1/matches/{id}/events  🔒
```

**请求体**

```json
{
  "events": [
    {
      "eventSeq": 1,
      "eventType": "substitution",
      "gameNo": 1,
      "leftScore": 12,
      "rightScore": 10,
      "serveSide": "left",
      "payloadJson": "{\"inPlayerId\":\"m5\",\"outPlayerId\":\"m3\",\"side\":\"left\"}"
    }
  ]
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `eventSeq` | int | 是 | 全局事件序号（>0） |
| `eventType` | string | 是 | 事件类型（见 [7.4 事件类型](#74-match_event-事件类型)） |
| `gameNo` | int | 是 | 局号 |
| `leftScore` | int | 是 | 事件发生时左侧得分 |
| `rightScore` | int | 是 | 事件发生时右侧得分 |
| `serveSide` | string | 是 | 发球方 `"left"` / `"right"` |
| `payloadJson` | string | 是 | 事件负载，JSON 字符串 |

**响应** — 无返回体 (`null`)

> 采用批量 upsert（按 `match_id + event_seq` 去重），前端 800ms 防抖后批量提交。

**幂等与冲突（409）**

按 `match_id + event_seq` 去重：

- 同 `eventSeq` 且 payload 等值 → **幂等跳过**（重复提交/重试，返回 200）；
- 同 `eventSeq` 但 payload 不等 → **整批拒绝**，返回 `HTTP 409` + `code=409`，事务回滚一条都不写；
  `message` 形如 `事件序号与已有记录冲突，请刷新后重试（服务端最大序号 N）`，其中 `N` 为服务端当前最大
  `event_seq`。

> 冲突场景：双设备同时执裁，或清缓存/换设备后本地 `eventSeq` 从 1 重来，与库中已有序号全部撞号。
> 若继续按旧语义静默跳过，整段事件会被无条件丢弃（比分正确但记录页事件流缺失）。
> 前端（`pages/volleyball/composables/useScoreboard.js`）收到 409 后：从 `message` 解析 `N`（解析不到则
> `GET /matches/{id}/record` 兜底取最大 `eventSeq`）→ 把本地未同步事件重排到 `N+1` 起 → **立即重试一次**；
> 重试仍失败则回到既有退避重试路径（只重排一次，不做无限重排）。
>
> 羽毛球个人赛与团体赛子项（2026-10 起，`pages/scoreboard/match-events.js`）复用本接口，语义差异只在
> `payloadJson.reason` 与 `runtime/prevRuntime` 快照，见 [7.6.1 羽毛球执裁事件](#761-羽毛球执裁事件2026-10-起)。
> 接力赛（2026-11 起，`pages/tournament/team-relay.vue`）同样复用本接口，见
> [7.6.2 接力赛执裁事件](#762-接力赛执裁事件2026-11-起)。

---

### 6.9 获取团体赛阵容

```
GET /api/v1/matches/{id}/team-lineup  🔓
```

**响应** — `TeamMatchLineupVO`

```json
{
  "matchId": "m1",
  "tournamentId": "t1",
  "tournamentType": 0,
  "teamMatchTemplate": 1,
  "matchStatus": 1,
  "canRestartMatch": true,
  "stageType": 1,
  "relayBaseScore": 0,
  "relayMemberCount": 6,
  "relayTargetScore": 21,
  "scoreDisplay": "1:0",
  "winnerSide": null,
  "leftTeam": { "id": "p1", "name": "火箭队", "members": [{ "id": "m1", "name": "张三", "captain": true }] },
  "rightTeam": { "id": "p2", "name": "星火队", "members": [{ "id": "m7", "name": "李四", "captain": false }] },
  "items": [
    {
      "id": "item1",
      "displayOrder": 1,
      "itemCode": "MS",
      "itemName": "男单",
      "playerCount": 1,
      "status": 1,
      "winnerSide": null,
      "childMatchId": "child1",
      "childScoreDisplay": "21:15,21:18",
      "childLeftGameWins": 2,
      "childRightGameWins": 1,
      "leftMembers": [{ "id": "m1", "name": "张三", "captain": true }],
      "rightMembers": [{ "id": "m7", "name": "李四", "captain": false }]
    }
  ],
  "reportSignatures": { "leftParticipant": "", "rightParticipant": "", "leftCaptain": "", "rightCaptain": "", "referee": "", "matchDateText": "" },
  "reportState": { "status": "draft", "sealedAt": null, "sealedBy": null }
}
```

> 响应中**没有** `tournamentName`、`leftMemberIds/rightMemberIds`、`savedLineupIds` 字段；已保存的出场名单 ID 通过 `items[].leftMembers/rightMembers` 的 `id` 获取（`leftMemberIds/rightMemberIds` 仅用于 [6.10](#610-保存团体赛阵容) 的请求体）。`reportSignatures`/`reportState` 为战报草稿状态（见 [6.14](#614-战报签章)）。新增 `canRestartMatch`（boolean，当前用户可否重开该场：未完赛=创建者/ADMIN/SCORER，已完赛=仅创建者/ADMIN）。

---

### 6.10 保存团体赛阵容

```
PUT /api/v1/matches/{id}/team-lineup  🔒
```

**请求体**

```json
{
  "items": [
    {
      "itemCode": "MS",
      "leftMemberIds": ["m1"],
      "rightMemberIds": ["m7"]
    },
    {
      "itemCode": "WS",
      "leftMemberIds": ["m2"],
      "rightMemberIds": ["m8"]
    }
  ]
}
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `items[].itemCode` | string | 是 | 项目编码（苏杯：MS/WS/MD/WD/XD；接力：R1..RN） |
| `items[].leftMemberIds` | string[] | 是 | 左侧出场队员 ID 列表 |
| `items[].rightMemberIds` | string[] | 是 | 右侧出场队员 ID 列表 |

**响应** — `TeamMatchLineupVO`，结构同 [6.9](#69-获取团体赛阵容)。

---

### 6.11 开始团体赛子比赛

```
PUT /api/v1/matches/{id}/team-items/{itemCode}/start  🔒
```

> 为团体赛的某一单项（如男单 MS）创建或获取子比赛记录，返回导航到记分板所需的参数。

**响应** — `TeamMatchChildMatchVO`

```json
{
  "parentMatchId": "m1",
  "childMatchId": "child1",
  "itemCode": "MS",
  "itemName": "男单",
  "leftName": "张三",
  "rightName": "李四",
  "bestOf": 3,
  "gamesToWin": 2,
  "pointsToWin": 21,
  "decidingPointsToWin": null,
  "enableDeuce": true,
  "capPoint": 30
}
```

> `decidingPointsToWin` 仅排球子场有值（默认 15），羽毛球为 `null`。

---

### 6.12 结算团体赛

```
PUT /api/v1/matches/{id}/team-match/settle  🔒
```

> 多项团体淘汰赛（非单循环）在子场 `finish` 后胜项过半即自动结算（3/5/7 项需 2/3/4 胜），父场 status → 2 并晋级。剩余子场无论比分或持锁情况均停止执裁，原事件保留。完赛父场下对子场取锁返回 success=false，迟到的有效格式记分、完赛、阵容配置或单独重开请求在通过身份校验后返回 400「团体赛已结束，请先重开父场」。
>
> 保留本接口兼容旧客户端。仍须有效父场锁，已结算时不重复晋级。早于 `app.team-knockout-auto-from` 创建的赛事仍可手动提前结算或打满。小组赛、单循环赛仍须全部处理。

**响应** — 无返回体 (`null`)

---

### 6.13 主题配置接口（已废弃）

后端 `GET/PUT /api/v1/matches/{id}/theme-config` 已在 `MatchController` 中注释，不再注册为有效 API。当前记分板配色以本地设备存储和前端默认主题为准。

相关历史表和 DTO 暂时保留，不能据此推断接口可用。

---

### 6.14 战报签章

```
PUT /api/v1/matches/{id}/report-seal  🔒
```

> 仅创建者或已认证裁判可操作。用于将已填写完整的战报**封存**：封存后战报不可再修改，比赛不可再重启。幂等：已封存时重复调用直接返回成功。

**前置校验**（任一不满足抛错）：

1. 比赛状态必须为「已结束」(`status=2`/`3`)；
2. 战报元数据必须已通过 `PUT /api/v1/matches/{id}/report-meta`（见附录 A #38）填写完整——签名区须满足下列之一：
   - 双方队长签名 + 裁判签名 + 比赛日期；或
   - 双方队长签名 + 主裁签名 + 副裁签名 + 比赛日期。

**请求体** — 无

**响应** — 无返回体 (`null`)

**副作用**：在 `match_report_meta.meta_json` 的 `reportState` 中写入 `status="sealed"`、`sealedAt`、`sealedBy`。

> 战报元数据 (`meta_json`) 结构速览：`reportState`（draft/sealed + 封存时间/人）、`matchTypeLabel`、`matchTimeText`、`chiefRefereeName`/`assistantRefereeName`、`notes`、`initialCoinToss`（首局挑边）、`decidingSetCoinToss`（决胜局挑边）、`signatures`（标签）、`reportSignatures`（双方/裁判/主裁/副裁签名 + 日期）。

---

### 6.15 执裁会话锁（比赛独占）

> 同一场比赛同一时间仅允许一个执裁会话持有写锁。锁为每场比赛（`match_record`）一把；不同场次可由不同设备同时执裁。`lockToken` 由前端进入执裁页面时生成（优先 `crypto.randomUUID()`，兜底随机串）。

> ⚠️ 2026-10 权限失败改 403：本节四个锁接口（lock / heartbeat / release / lock-status）在用户**无该赛事执裁操作权**（如被移出裁判名单，`MatchAccessGuard.requireMatchOperator` 守卫链拦截）时返回 `code=403`，message「无权执裁该比赛，请确认仍在执裁名单中」（原先为 400，**仅锁接口**改为 403；restart / events / lineup-config / finish 等其它接口的权限失败仍为 400）。前端 `use-lock-guard` 收到该 403 后展示「你已不在该比赛的执裁名单，请联系赛事创建者或管理员」并禁用遮罩上的重试按钮（重试无意义，避免无限循环）。与写守卫 403（`X-Match-Lock-Token` 失效 →「执裁会话已失效，请重新进入比赛」，见 [2.4](#24-执裁会话锁比赛独占)）是两种并存的 403 语义。

#### 6.15.1 获取执裁锁

```
POST /api/v1/matches/{id}/lock  🔒
```

**请求体** — `MatchLockReq`

```json
{ "lockToken": "uuid-xxx" }
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `lockToken` | string | **是** | 本次执裁会话 token（不可为空） |

**响应** — `MatchLockVO`

```json
{
  "success": true,
  "editable": true,
  "lockedByUserId": "u1",
  "lockExpireTime": "2026-08-29 12:00:00"
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
 | `success` | boolean | 是否抢锁成功。**判活唯一权威字段**（2026-10 契约清理：前端全线只判 `success`，不再双字段判活） |
 | `editable` | boolean | 历史兼容别名，后端与 `success` 恒等赋值（`MatchLockService` 同源），仅保留兼容旧客户端 |
| `sameSession` | boolean | 是否同一执裁会话：token 与 userId 双重匹配才为 `true`；跨设备/换会话重取锁成功时为 `false`，前端据此走"新会话"恢复路径 |
| `kicked` | boolean | 本次抢锁顶掉了同账号另一设备的仍有效旧锁时为 `true`（首次加锁/接管过期锁为 `false`），前端据此提示「已接管另一设备」 |
 | `lockedByUserId` | string | 仅 `success=true` 时返回本人用户 ID；失败时为 `null`（不下发持有者，避免跨账号泄露，口径同 [6.15.4](#6154-探测执裁锁状态只读不抢锁) 的 `sameAccount` 设计） |
| `lockExpireTime` | string | 锁过期时间（`yyyy-MM-dd HH:mm:ss`） |

抢锁成功条件（满足其一）：锁空闲或已过期；**当前用户与锁持有者是同一用户**（同 token 为同会话幂等重进，`sameSession=true`；换设备/新会话则重置 token，`sameSession=false`）。成功后写入 `locked_by_user_id=当前用户`、`lock_token=本次会话 token`、`lock_expire_time = now + 75s`。抢锁失败时 `success=false`，`lockedByUserId` 为 `null`（不下发持有者），`lockExpireTime` 仍返回当前持有者的锁到期时间。

前端对抢锁失败的处理分两类（排球与羽毛球一致，2026-10 对齐）：

- **首次进入**抢锁失败 → **拒绝进入**：排球 `pages/volleyball/scoreboard.vue`、羽毛球 `pages/scoreboard/index.vue` 均渲染「当前比赛正由其他设备执裁，请稍后再试」并提供「重试获取 / 返回」两个出口，不加载比分、不上报事件；
- **比赛中途**心跳失败（锁被接管或租约过期）→ **弹全屏锁遮罩**（LockMask 组件，2026-10 起彻底取代「降级只读」横幅）：按 `lock-status` 探测结果提示「被接管 / 他账号持锁 / 过期」三种文案之一，遮罩提供「重新获取执裁权」重试入口（探测 → 同账号顶替确认 → 抢锁 → 全量恢复），遮罩期间停止事件上报与结算，避免把正在记分的裁判直接踢出页面。

> ⚠️ 2026-09 互斥锁修复：**创建者不再能无条件接管他人持有的锁**——持有期间任何其他用户（含创建者）都无法抢锁，避免裁判端记分互相覆盖。锁 token 由前端持久化（`scoring_match_lock_token_<matchId>`），同设备重进可拿 `sameSession=true` 以本地续裁优先。

#### 6.15.2 续期（心跳）

```
POST /api/v1/matches/{id}/heartbeat  🔒
```

**请求体**同 [6.15.1](#6151-获取执裁锁)，**响应**同 [6.15.1](#6151-获取执裁锁)。仅当 `lockedByUserId==当前用户` 且 `lockToken` 与锁一致时，把过期时间顺延 75s；否则返回 `success=false`（锁已被他人接管或已过期）。

#### 6.15.3 释放执裁锁

```
POST /api/v1/matches/{id}/release  🔒
```

**请求体**同 [6.15.1](#6151-获取执裁锁)，**响应** — 无返回体 (`null`)。仅当 `lockToken` 与当前锁一致**且锁持有者是当前用户**时清空三个锁字段；否则静默返回成功。页面卸载时前端自动调用——先冲刷未同步事件再调 release（先冲刷后释锁：释锁后 PUT /events 必 403，未同步事件必须赶在释锁前上云）。

#### 6.15.4 探测执裁锁状态（只读，不抢锁）

```
GET /api/v1/matches/{id}/lock-status  🔒
```

**鉴权**：登录态 + 执裁权限（与 [6.15.1](#6151-获取执裁锁) 同一条 `MatchAccessGuard.requireMatchOperator` 守卫链）。

**用途**：前端「抢锁前先确认」——`POST /{id}/lock` 一调用就会顶掉同账号旧锁（`kicked` 语义），无法用于探测；本接口只读、不加行锁、不写库，用于在显示遮罩与顶替确认弹窗时判断锁当前是否被占用、是否为本账号持有、是否由本设备当前会话持有（`sameToken`），并据此决定遮罩文案与确认原因。

**请求参数**：无请求体。可选请求头 `X-Match-Lock-Token`：传本次执裁会话将要 acquire 的 token（前端探测时带上），供服务端计算 `sameToken`；可不带，不带时 `sameToken` 恒为 `false`。

**响应** — `MatchLockStatusVO`

```json
{
  "locked": true,
  "sameAccount": false,
  "sameToken": false,
  "lockExpireTime": "2026-10-23 12:00:00"
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `locked` | boolean | 锁当前有效（持锁人与 `lock_expire_time` 均有效且未过期）。判活口径与抢锁/写接口校验同源（`MatchLockService#isLockActive`），据此判断「`locked=false` 时一定可以抢锁成功」 |
| `sameAccount` | boolean | `locked && 持锁人 == 当前登录用户`。**刻意不下发持锁人 userId**，避免跨账号信息泄露；前端据此区分「自己另一台设备」与「他人执裁」 |
| `sameToken` | boolean | `locked && 库内 lockToken == 请求头 X-Match-Lock-Token`，即「锁由本设备当前会话持有」（redirect 转交锁、同 token 幂等重进为 `true`；请求头缺失/不匹配/被换设备顶替后为 `false`）。前端据此权威判定顶替确认可否跳过，取代旧的 URL 带 `lockToken` 约定（2026-10） |
| `lockExpireTime` | string | 锁过期时间，格式 `yyyy-MM-dd HH:mm:ss`（与 [6.15.1](#6151-获取执裁锁) 的 `lockExpireTime` 同源同格式）；`locked=false` 时为 `null` |

**典型用法**：`locked=false` → 直接抢锁；`locked=true && sameAccount=false` → 遮罩并提示「当前比赛正由其他设备执裁」；`locked=true && sameAccount=true && sameToken=false` → 另一台同账号设备持锁，提示「另一台设备正在执裁，是否接管」（顶替确认）；`locked=true && sameToken=true` → 锁由本设备当前会话持有（redirect 转交锁 / 幂等重进），直接重取锁、不弹确认。旧后端（无 `sameToken` 字段）降级：同账号持锁一律弹确认（安全默认）。

---

### 6.16 作废团体赛子项（双方退赛）

```
PUT /api/v1/matches/{id}/void  🔒
```

> `{id}` 为**团体赛子场**（`team_match_item.child_match_id`）的 `match_record.id`。语义：某子项双方退赛 = 该子项**作废（void）**——谁都不得分，但算「已处理」，父场照常结算。
>
> 副作用：子场置 `status=2, winner_id=null, left/right_game_wins=0, game_scores=null, score_display="双方退赛", retired_side="both"`；对应 `team_match_item` 置 `status=2, winner_side="void"`（小程序 2.4.4 读 `winnerSide` 非空即隐藏状态胶囊、`childScoreDisplay` 直显「双方退赛」，无需发版）。随后父场照常走结算：若作废导致全部子项已处理且胜项数打平（x:y），父场**不再自动结算也不报错**，保持未完赛挂起（响应 `tie=true`），等管理员用 [6.17](#617-指定父场胜方后台) 指定胜方。
>
> 锁序与 finish 一致（父场行锁 → 子场行锁）；父场或子场存在**他人活动执裁锁**时 409。权限：未完赛子场创建者/ADMIN/SCORER 可作废，弃权完赛子场仅创建者/ADMIN（同 restart 双级口令模型，无权限返回 **403**）。

**请求体** — `VoidTeamMatchItemReq`

```json
{ "reason": "双方均弃权退赛" }
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `reason` | string | **是** | 作废原因，≤200 字 |

**响应** — `VoidResult`

```json
{
  "parentMatchId": "p123",
  "parentSettled": false,
  "tie": true,
  "scoreDisplay": null
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `parentMatchId` | string | 所属父场 id |
| `parentSettled` | boolean | 本次作废后父场是否已结算（如 3:1 时第 5 项作废 → `true`，`scoreDisplay="3:1"`） |
| `tie` | boolean | 全部子项已处理但胜项数打平、父场挂起待后台指定胜方 |
| `scoreDisplay` | string\|null | 父场已结算时的比分文本（如 `"3:1"`）；未结算/挂起为 `null` |

**错误码**

| 状态码 | 场景 | 文案示例 |
|--------|------|----------|
| 400 | 非团体赛子场 | 「该比赛不是团体赛子场，无法作废」 |
| 400 | 子场已正常完赛（有局分） | 「该子场已正常完赛，不能作废」 |
| 400 | 原因缺失 / 超 200 字 | 「作废原因不能为空」 |
| 403 | 非创建者且无对应角色授权 | 「仅创建者或裁判可以修改该场比赛」 |
| 409 | 父场已完赛 | 「父场已完赛，请先重开父场」 |
| 409 | 子场战报已封存 | 「该子场战报已封存，无法作废」 |
| 409 | 他人执裁中 | 「比赛 {id} 正在被他人执裁，无法操作」 |

---

### 6.17 指定父场胜方（后台）

```
PUT /api/v1/matches/{id}/team-match/decide  🔒
```

> `{id}` 为**团体赛父场** id。前置条件：父场未完赛、**全部子项已处理**（含作废）且胜项数打平（x:y）。写父场 `status=2, winner_id, left/right_game_wins=x:y, score_display="x:y（后台判定）"`，并走既有晋级传播链（淘汰赛胜者填入下一场槽位、组别/赛事完赛判定）。

**请求体** — `DecideTeamMatchWinnerReq`

```json
{ "winnerSide": "left", "reason": "评审裁定 left 队晋级" }
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `winnerSide` | string | **是** | `left` 或 `right` |
| `reason` | string | **是** | 判定原因，≤200 字 |

**响应** — `DecideResult`

```json
{
  "winnerId": "participant-id-xxx",
  "scoreDisplay": "2:2（后台判定）"
}
```

**错误码**

| 状态码 | 场景 | 文案示例 |
|--------|------|----------|
| 400 | winnerSide 非法 / 原因缺失 / 非团体赛父场 | 「获胜方参数不合法，只能为 left 或 right」 |
| 403 | 非创建者且无对应角色授权 | 「仅创建者或裁判可以修改该场比赛」 |
| 409 | 并非打平（无需判定） | 「无需判定：当前 3:1」 |
| 409 | 子项未全部处理 | 「仍有未处理子项，无法指定父场胜方」 |
| 409 | 父场已完赛 | 「父场已完赛，无需再指定胜方」 |
| 409 | 他人执裁中 | 「比赛 {id} 正在被他人执裁，无法操作」 |

---

### 6.18 作废团体赛子项（子项级入口，未开始亦可作废）

```
PUT /api/v1/matches/{id}/team-items/{itemCode}/void  🔒
```

> `{id}` 为**团体赛父场** id，`{itemCode}` 为子项编码（如苏迪曼杯模板的 `MS/WS/MD/WD/XD`，同 [6.11](#611-开始团体赛子比赛)）。语义与 [6.16](#616-作废团体赛子项双方退赛) 一致（该子项作废：谁都不得分但算「已处理」，父场照常结算），但按**父场 + 子项编码**定位，专为「子项尚未开始、子场不存在」的场景设计——双方在开赛前即双双退赛时，子场级入口（6.16）因 `child_match_id` 为空无法使用。
>
> 副作用分两支：**子场已存在**（子项已开始）走与 6.16 完全同一套校验与作废写入；**子场不存在**（子项未开始）由后端按「开始子比赛」（6.11）同一套逻辑创建子场（`stage_type=STAGE_TEAM_CHILD`、继承父场组别、left/right=两队参赛单位），再直接写成作废态 `status=2, winner_id=null, left/right_game_wins=0, game_scores=null, score_display="双方退赛", retired_side="both"`，子项置 `status=2, winner_side="void", child_match_id=新子场`。
>
> 之后父场照常结算：作废导致全部子项已处理且打平时父场挂起（响应 `tie=true`），等管理员用 [6.17](#617-指定父场胜方后台) 指定胜方。锁序与 finish 一致（父场行锁 → 子场/子项）；父场或子场存在**他人活动执裁锁**时 409。权限：父场未完赛时创建者/ADMIN/SCORER 可作废（无权限 403），与 6.16 一致。

**请求体** — `VoidTeamMatchItemReq`（与 6.16 同形，复用同一 DTO）

```json
{ "reason": "双方均弃权退赛" }
```

| 字段 | 类型 | 必填 | 说明 |
|------|------|------|------|
| `reason` | string | **是** | 作废原因，≤200 字 |

**响应** — `VoidResult`（与 6.16 同形）

```json
{
  "parentMatchId": "p123",
  "parentSettled": true,
  "tie": false,
  "scoreDisplay": "3:1"
}
```

| 字段 | 类型 | 说明 |
|------|------|------|
| `parentMatchId` | string | 父场 id |
| `parentSettled` | boolean | 本次作废后父场是否已结算（如 3:1 时第 5 项作废 → `true`，`scoreDisplay="3:1"`） |
| `tie` | boolean | 全部子项已处理但胜项数打平、父场挂起待后台指定胜方 |
| `scoreDisplay` | string\|null | 父场已结算时的比分文本（如 `"3:1"`）；未结算/挂起为 `null` |

**错误码**

| 状态码 | 场景 | 文案示例 |
|--------|------|----------|
| 400 | 非团体赛父场 | 「该比赛不是团体赛父场，无法作废」 |
| 400 | 子项不存在 | 「子项不存在: {itemCode}」 |
| 400 | 子项已有结果（winner_side 为 left/right/void，含重复作废） | 「该子项已有结果，无法作废」 |
| 400 | 子场已正常完赛（有局分） | 「该子场已正常完赛，不能作废」 |
| 400 | 原因缺失 / 超 200 字 | 「作废原因不能为空」 |
| 403 | 非创建者且无对应角色授权 | 「仅创建者或裁判可以修改该场比赛」 |
| 409 | 父场已完赛 | 「父场已完赛，请先重开父场」 |
| 409 | 子场战报已封存 | 「该子场战报已封存，无法作废」 |
| 409 | 他人执裁中 | 「比赛 {id} 正在被他人执裁，无法操作」 |

---

## 7. 枚举字典

### 7.1 运动类型 (`sportType`)

| 值 | 含义 |
|----|------|
| `0` | 羽毛球 |
| `1` | 排球 |

### 7.2 赛制类型 (`tournamentType`)

| 值 | 含义 |
|----|------|
| `0` | 纯淘汰赛 |
| `1` | 小组赛 + 淘汰赛 |
| `2` | 纯循环赛（双循环由 `roundRobinRounds` 控制） |

### 7.3 参赛者类型 (`participantType`)

| 值 | 含义 |
|----|------|
| `0` | 个人赛（羽毛球单打） |
| `1` | 团体赛（排球/羽毛球团体） |

### 7.4 团体赛模板 (`teamMatchTemplate`)

| 值 | 含义 |
|----|------|
| `0` | 无（非团体赛） |
| `1` | 苏迪曼杯式 5 项（MS/WS/MD/WD/XD） |
| `2` | 接力追分赛 |
| `3` | 自定义多项团体赛（3/5/7 项，任意单双打组合，见 V24） |

### 7.5 赛事 / 比赛状态 (`status`)

| 值 | 含义 |
|----|------|
| `0` | 未开始 |
| `1` | 进行中 |
| `2` | 已结束 |

> 补充：`3`=判定结束（守卫侧兼容值，`MatchAccessGuard` 判完赛时 2/3 等价；当前后端结算路径仅写 2）。[6.3](#63-重新开始比赛) 权限规则中的 `status = 3` 引用即指该兼容值。

### 7.6 `match_event` 事件类型

| `eventType` | 含义 | 说明 |
|-------------|------|------|
| `substitution` | 换人 | 排球自由人或普通换人 |
| `timeout` | 暂停 | 技术暂停或教练暂停 |
| `captain_change` | 队长更换 | 场上队长变更 |
| `side_switch` | 换边 | 双方交换场地 |
| `roster_snapshot` | 名单快照 | 记录当前双方在册队员 |
| `lineup_snapshot` | 阵容快照 | 记录当前场上站位（羽毛球双打四半区站位也复用此类型，见 [7.6.1](#761-羽毛球执裁事件2026-10-起)） |
| `score_snapshot` | 比分快照 | 撤销(undo)等场景落点快照：`{reason, scoringSide, serviceOver}`，undo 路径 `{reason:"undo", leftScore, rightScore}` |

#### 7.6.1 羽毛球执裁事件（2026-10 起）

羽毛球个人赛与团体赛子项（前端 `pages/scoreboard/index.vue`）复用同一 events/record 通道，
`eventType` 用 `score_snapshot`、`side_switch` 与 `lineup_snapshot`，语义靠 `payloadJson.reason` 区分
（双打四半区站位的开局录入与交换无独立端点，同样走 events 批量通道）：

| reason | `eventType` | 触发动作 | 关键 payload |
|--------|-------------|----------|--------------|
| `init` | `score_snapshot` | 可选基线快照（保留能力；页面自 2026-10 审查后**不再自动写入**，规则与名称随首个真实动作的 `runtime` 上云，避免 0:0 开页即触发签表开赛守卫） | `runtime`（含规则与双方名称） |
| `score` | `score_snapshot` | 每得一分 | `scoringSide`、`runtime`、`prevRuntime` |
| `undo` | `score_snapshot` | 撤销 | `revertToSeq`（=被撤销动作之前最近一条事件的 seq，即保留水位；后端 undo 补偿据此过滤）、`runtime`（`prevRuntime` 恒为 `null`——撤销栈由前端按事件重放弹栈重建，不靠该字段） |
| `retire` | `score_snapshot` | 退赛 | `retiredSide`、`runtime`、`prevRuntime` |
| `between_games` | `side_switch` | 局末「换边继续」 | `runtime`、`prevRuntime`（同时表达局边界） |
| `manual` | `side_switch` | 手动换边 | 同上，计入撤销栈 |
| `deciding_technical` | `side_switch` | 决胜局技术换边（含选择不换边，是否真换边以 runtime 快照为准） | 同上，不计入撤销栈 |
| `court_setup` | `lineup_snapshot` | 双打开局站位录入（2026-10 双打沙盘；无独立端点，走 events 批量通道） | `runtime.court`（四半区站位明细） |
| `court_swap` | `lineup_snapshot` | 双打站位交换（纠错/局间重排） | `runtime.court`、`courtSide` |

> 坐标约定：事件顶层 `leftScore/rightScore/serveSide` 与 `payload.runtime` 一律为**参赛方原始坐标**
> （左右以赛前对阵为准），换边状态由 `runtime.sidesSwapped` 单独表达，避免换边后语义漂移。
>
> 恢复约定：`GET /record` 返回事件列表，前端取**最新事件的 `runtime`** 作为当前状态权威来源；
> `prevRuntime` 用于重建撤销栈（遇 `undo` 弹栈），因此换设备接管后撤销仍可用。
> 局中服务端 `scoreDisplay` 仍为空（只在 `finish` 落库），与排球一致。
>
> 并发冲突：两个执裁请求同时插入同一 `eventSeq` 会撞唯一键 `uk_match_event_seq`，
> 后端捕获后与 payload 不一致的冲突同样返回 `HTTP 409` +「服务端最大序号 N」，前端重排后重试一次。

#### 7.6.2 接力赛执裁事件（2026-11 起）

接力赛（前端 `pages/tournament/team-relay.vue`，按「段」记分）复用同一 events/record 通道，
`eventType` **只用 `score_snapshot`**，语义靠 `payloadJson.reason` 区分：

| reason | 触发动作 | 关键 payload |
|--------|----------|--------------|
| `score` | 每得一分（含触发段截止/比赛结束的那一分，段比分随 `runtime.segmentScores` 上云） | `scoringSide`、`runtime`、`prevRuntime` |
| `undo` | 撤销 | `revertToSeq`（=被撤销加分之前最近一条事件的 seq）、`runtime`（`prevRuntime` 恒为 `null`） |
| `side_switch` | 初始换边确认 / 段间「交换场地」继续 | `runtime`、`prevRuntime`（**不计入撤销栈**） |
| `segment_continue` | 段间「不交换场地」继续（解除段截止弹窗） | `runtime`、`prevRuntime`（不计入撤销栈） |

> 刻意不用 `side_switch` 事件类型：后端 undo 补偿会把 `seq>revertToSeq` 的 `side_switch`
> 事件从 record 剔除，而接力赛换边不进撤销栈，被连带剔除会丢换边记录；`score_snapshot`
> 永不被剔除，故全部动作（含换边）统一走 `score_snapshot`。
>
> 字段语义映射：`gameNo` = 该分所属段号（普通加分即当前段号；段截止那一分为加分前捕获的段号，
> 因其先记段比分再构造快照，`currentSegmentNo` 已前移）；`serveSide` = 最近得分方
> `lastScoredSide`（接力赛无发球权，借用该字段满足 `left/right` 校验）。
> `runtime/prevRuntime` 为参赛方原始坐标的全量比分快照（累计比分 + 每段比分 +
> 换边/段截止状态），恢复时直接作为页面状态权威来源，约定与 [7.6.1](#761-羽毛球执裁事件2026-10-起) 一致。

### 7.7 排名模板与判据 (`RankingConfig`)

**模板 (`template`)**

| 值 | 适用 |
|----|------|
| `CUSTOM` | 自定义判据序列 |
| `BWF_BADMINTON` | 羽毛球个人赛（BWF 规则） |
| `BADMINTON_COMMON_1` | 羽毛球个人赛常用模板一 |
| `BADMINTON_TEAM_COMMON_1` | 羽毛球团体赛（苏杯五项）常用模板一 |
| `BADMINTON_RELAY_COMMON_1` | 羽毛球团体赛（接力追分）常用模板一 |
| `CAMPUS_VOLLEYBALL` | 校园排球常用模板 |
| `VOLLEYBALL_COMMON_1` | 排球常用模板一 |
| `FIVB_VOLLEYBALL` | FIVB 排球（含 3-1-0 积分制） |

**判据 (`priorities` 取值，`Criterion` 枚举)**

| 值 | 含义 |
|----|------|
| `MATCH_WINS` | 胜场数 |
| `MATCH_WIN_DIFF` | 胜场差 |
| `MATCH_WIN_RATE` | 胜场率 |
| `MATCH_POINTS` | 比赛积分（FIVB 3-1-0） |
| `GAME_WINS` | 胜局数 |
| `NET_GAMES` | 净胜局 |
| `GAME_WIN_RATE` | 胜局率 |
| `NET_POINTS` | 净胜分 |
| `POINT_WIN_RATE` | 得失分率 |
| `HEAD_TO_HEAD` | 直接胜负（两人） |
| `TWO_WAY_HEAD_TO_HEAD` | 两人直接胜负 |
| `MULTI_HEAD_TO_HEAD` | 多人直接胜负（循环比较） |
| `TEAM_ITEM_WINS` / `TEAM_ITEM_NET_WINS` / `TEAM_ITEM_WIN_RATE` | 团体赛场内大分（子项胜场/净胜/率） |
| `TEAM_CHILD_GAME_WINS` / `TEAM_CHILD_NET_GAMES` / `TEAM_CHILD_GAME_WIN_RATE` | 团体赛场内局（子比赛局数汇总） |
| `TEAM_CHILD_NET_POINTS` / `TEAM_CHILD_POINT_WIN_RATE` | 团体赛局内小分 |

**差值/比率 (`mathType`)**

| 值 | 含义 |
|----|------|
| `DIFFERENCE` | 差值比较（净胜） |
| `RATIO` | 比率比较（得失比） |

**退赛策略 (`withdrawPolicy`)**

| 值 | 含义 |
|----|------|
| `NONE` | 不特殊处理 |
| `DELETE_ALL` | 删除退赛者及其全部比赛（羽毛球默认） |
| `FORFEIT_SINGLE` | 退赛场判负但保留其余（排球默认） |

---

## 8. 数据模型速查

### 8.1 数据库表

| 表名 | 实体 | 说明 |
|------|------|------|
| `app_user` | User | 用户（微信 openid 或 Web username、密码哈希、昵称、头像） |
| `tournament` | Tournament | 赛事（名称、赛制、规则参数、赛段规则开关、参赛类型、团体赛模板） |
| `tournament_favorite` | TournamentFavorite | 用户收藏关联 |
| `player` | Player | 参赛选手/队伍 |
| `tournament_team_member` | TournamentTeamMember | 队员详情（球衣号、队长、自由人） |
| `match_record` | MatchRecord | 比赛记录（局分、胜者、淘汰树链接） |
| `team_match_item` | TeamMatchItem | 团体赛子项目（出场名单、子比赛关联） |
| `match_event` | MatchEvent | 排球比赛事件（换人、暂停等） |
| `match_lineup_config` | MatchLineupConfig | 排球每局阵容 + 自由人绑定 |
| `match_report_meta` | MatchReportMeta | 比赛报告元数据（裁判、时间） |
| `tournament_referee_config` | TournamentRefereeConfig | 裁判密码配置 |
| `tournament_referee_grant` | TournamentRefereeGrant | 裁判授权记录 |
| `tournament_round_rule` | TournamentRoundRule | 赛段级别规则（小组赛/淘汰赛轮次） |
| `tournament_ranking_config` | TournamentRankingConfig | 小组排名模板配置（模板 + 优先级 + 锁定） |
| `tournament_qualification_override` | TournamentQualificationOverride | 晋级资格覆盖（人工指定出线名次） |
| `web_login_session` | WebLoginSession | PC 扫码登录票据会话（CREATED/SCANNED/CONFIRMED/CONSUMED） |
| `tournament_division` | TournamentDivision | 赛事组别（V23，赛制与规则参数下沉载体，含 draw_mode） |
| `tournament_custom_item` | TournamentCustomItem | 自定义多项团体赛的子项定义（V24） |
| `match_theme_config` | MatchThemeConfig | 历史配色主题表（接口已废弃） |
| `global_theme_config` | 无 | 全局配色主题表，仅 schema 保留 |
| `match_runtime_state` | 无 | 运行时状态检查点（V21，预留未接线，零代码引用） |

> `global_theme_config` 表存在于 schema 中，但当前没有实体、Mapper 和有效 API。

### 8.2 前端调用入口速查

| 页面 / 模块 | 调用的接口 |
|---|---|
| `store/auth.js` | `POST /auth/wechat-login`, `POST /auth/register`, `POST /auth/password-login`, `POST /auth/profile`, `POST /files/avatars`, `GET /users/me` |
| `pages/index/index.vue` | `GET /tournaments`, `POST/DELETE /tournaments/{id}/favorite` |
| `pages/mine/index.vue` | `GET /tournaments/mine/favorites`, `GET /tournaments/mine/created`, `POST/DELETE favorite` |
| `pkg-archive/mine-list.vue` | `GET /tournaments/mine/favorites` 或 `GET /tournaments/mine/created` |
| `pkg-archive/archived.vue` | `GET /tournaments/mine/archived`, `PUT /tournaments/{id}/unarchive` |
| `pkg-create/index.vue` | `POST /tournaments` |
| `pkg-create/volleyball.vue` | `POST /tournaments` |
| `pages/tournament/detail.vue` | `GET /tournaments/{id}`, `POST/DELETE favorite`, `PUT archive/unarchive` |
| `pkg-manage/teams.vue` | `GET /tournaments/{id}/teams` |
| `pkg-manage/team-members.vue` | `GET /tournaments/{id}/teams` |
| `pkg-manage/team-edit.vue` | `GET /tournaments/{id}/teams`, `PUT /tournaments/{id}/teams/{participantId}` |
| `pages/tournament/bracket.vue` | `GET /tournaments/{id}/bracket` |
| `pages/tournament/groups.vue` | `GET .../groups`, `GET .../group-standings`, `GET .../bracket`, `POST .../generate-knockout` |
| `pages/tournament/team-match.vue` | `GET /matches/{id}/team-lineup`, `PUT /matches/{id}/team-match/settle` |
| `pages/tournament/team-lineup.vue` | `GET/PUT /matches/{id}/team-lineup` |
| `pages/tournament/team-relay.vue` | `GET /matches/{id}/team-lineup`, `PUT /matches/{id}/finish` |
| `pages/tournament/team-record.vue` | `GET /matches/{id}/team-lineup` |
| `pages/scoreboard/index.vue` | `PUT /matches/{id}/finish` |
| `pages/volleyball/lineup.vue` | `GET/PUT /matches/{id}/lineup-config`, `GET .../bracket` |
| `pages/volleyball/record.vue` | `GET /matches/{id}/record` |
| `pages/volleyball/composables/useScoreboard.js` | `PUT events`, `PUT restart`, `PUT finish`, `GET bracket` |
| `web/admin-web/`（www.eunomia.cc 后台） | `POST /auth/pc/qr-code`, `GET /auth/pc/status?ticket=`, `POST /auth/register`, `POST /auth/password-login`, `GET /users/me`, `GET /tournaments?keyword=`, `GET /tournaments/mine/created`, `GET /tournaments/mine/favorites`, `POST /tournaments`, `GET /tournaments/{id}`, `GET /tournaments/{id}/bracket`, `GET /tournaments/{id}/groups`, `GET /tournaments/{id}/group-standings`, `POST /tournaments/{id}/generate-knockout`, `GET /tournaments/{id}/divisions`, `GET /tournaments/{id}/divisions/{did}/bracket`, `GET /tournaments/{id}/divisions/{did}/groups`, `GET /tournaments/{id}/divisions/{did}/group-standings`, `POST /tournaments/{id}/divisions/{did}/generate-knockout`, `PUT /tournaments/{id}/divisions/{did}/draw-slots`, `PUT /tournaments/{id}/divisions/{did}/group-assignments`, `GET /matches/{id}/record` |

---

## 附录 A：接口总览

| # | 方法 | 路径 | 认证 | 说明 |
|---|------|------|------|------|
| 1 | `POST` | `/api/v1/auth/wechat-login` | 🔓 | 微信登录 |
| 2 | `POST` | `/api/v1/auth/register` | 🔓 | 账号注册 |
| 3 | `POST` | `/api/v1/auth/password-login` | 🔓 | 密码登录 |
| 4 | `POST` | `/api/v1/auth/profile` | 🔒 | 完善个人信息 |
| 5 | `GET` | `/api/v1/users/me` | 🔒 | 获取当前用户 |
| 6 | `POST` | `/api/v1/auth/pc/qr-code` | 🔓 | 生成扫码登录小程序码 |
| 7 | `GET` | `/api/v1/auth/pc/status` | 🔓 | 轮询扫码状态 |
| 8 | `POST` | `/api/v1/auth/pc/scan` | 🔒 | 上报扫码（小程序） |
| 9 | `POST` | `/api/v1/auth/pc/confirm` | 🔒 | 确认授权（小程序） |
| 10 | `GET` | `/api/v1/tournaments` | 🔓 | 赛事列表（支持 keyword 搜索） |
| 11 | `POST` | `/api/v1/tournaments` | 🔒 | 创建赛事 |
| 12 | `GET` | `/api/v1/tournaments/{id}` | 🔓 | 赛事详情 |
| 13 | `PUT` | `/api/v1/tournaments/{id}/archive` | 🔒 | 归档赛事 |
| 14 | `PUT` | `/api/v1/tournaments/{id}/unarchive` | 🔒 | 取消归档 |
| 15 | `POST` | `/api/v1/tournaments/{id}/favorite` | 🔒 | 收藏赛事 |
| 16 | `DELETE` | `/api/v1/tournaments/{id}/favorite` | 🔒 | 取消收藏 |
| 17 | `GET` | `/api/v1/tournaments/{id}/bracket` | 🔓 | 淘汰赛对阵表 |
| 18 | `GET` | `/api/v1/tournaments/{id}/groups` | 🔓 | 小组赛数据 |
| 19 | `GET` | `/api/v1/tournaments/{id}/group-standings` | 🔓 | 小组赛积分榜 |
| 20 | `GET` | `/api/v1/tournaments/{id}/teams` | 🔓 | 队伍/队员数据（个人赛返回选手名单） |
| 21 | `POST` | `/api/v1/tournaments/{id}/generate-knockout` | 🔒 | 生成淘汰赛（仅创建者或赛务管理员） |
| 22 | `POST` | `/api/v1/tournaments/{id}/referee-auth` | 🔒 | 裁判密码授权 |
| 23 | `GET` | `/api/v1/tournaments/{id}/referees` | 🔒 | 裁判授权列表（仅创建者或赛务管理员） |
| 24 | `DELETE` | `/api/v1/tournaments/{id}/referees/{userId}` | 🔒 | 移除裁判授权 |
| 25 | `POST` | `/api/v1/tournaments/{id}/referee-password` | 🔒 | 设置/更新裁判密码 |
| 26 | `GET` | `/api/v1/tournaments/mine/favorites` | 🔒 | 我的收藏 |
| 27 | `GET` | `/api/v1/tournaments/mine/created` | 🔒 | 我创建的赛事 |
| 28 | `GET` | `/api/v1/tournaments/mine/archived` | 🔒 | 我的归档 |
| 29 | `PUT` | `/api/v1/matches/{id}/score` | 🔒 | **已下线（2026-09-22）** 更新比赛分数——原旁路完赛通道，能力由 `finish` 覆盖，端点已删除（调用 404） |
| 30 | `GET` | `/api/v1/matches/{id}/can-operate` | 🔒 | 校验比赛操作权限 |
| 31 | `GET` | `/api/v1/matches/{id}/lineup-config?gameNo=<n>` | 🔓 | 获取阵容配置 |
| 32 | `GET` | `/api/v1/matches/{id}/record` | 🔓 | 获取比赛记录 |
| 33 | `GET` | `/api/v1/matches/{id}/team-lineup` | 🔓 | 获取团体赛阵容 |
| 34 | `PUT` | `/api/v1/matches/{id}/team-lineup` | 🔒 | 保存团体赛阵容 |
| 35 | `PUT` | `/api/v1/matches/{id}/team-items/{itemCode}/start` | 🔒 | 开始团体赛子比赛 |
| 36 | `PUT` | `/api/v1/matches/{id}/team-match/settle` | 🔒 | 结算团体赛 |
| 37 | `PUT` | `/api/v1/matches/{id}/lineup-config` | 🔒 | 保存阵容配置 |
| 38 | `PUT` | `/api/v1/matches/{id}/report-meta` | 🔒 | 保存比赛报告元数据 |
| 39 | `PUT` | `/api/v1/matches/{id}/events` | 🔒 | 批量保存比赛事件 |
| 40 | `PUT` | `/api/v1/matches/{id}/finish` | 🔒 | 结束比赛。接力赛核对阵容、分段与已同步事件，未同步齐全时可重试 |
| 41 | `PUT` | `/api/v1/matches/{id}/restart` | 🔒 | 重新开始比赛 |
| 42 | `GET` | `/api/v1/tournaments/{id}/ranking-config` | 🔓 | 获取小组排名模板配置 |
| 43 | `PUT` | `/api/v1/tournaments/{id}/ranking-config` | 🔒 | 保存小组排名模板配置 |
| 44 | `PUT` | `/api/v1/tournaments/{id}/qualification-overrides` | 🔒 | 保存晋级资格覆盖（仅创建者或赛务管理员） |
| 45 | `POST` | `/api/v1/tournaments/{id}/knockout-preview` | 🔒 | 生成淘汰赛预览（仅创建者或赛务管理员） |
| 46 | `PUT` | `/api/v1/matches/{id}/report-seal` | 🔒 | 战报签章 |
| 47 | `POST` | `/api/v1/matches/{id}/lock` | 🔒 | 获取比赛执裁锁 |
| 48 | `POST` | `/api/v1/matches/{id}/heartbeat` | 🔒 | 执裁锁心跳续期 |
| 49 | `POST` | `/api/v1/matches/{id}/release` | 🔒 | 释放比赛执裁锁 |
| 50 | `PUT` | `/api/v1/tournaments/{id}/teams/{participantId}` | 🔒 | 创建者编辑队伍（改队名/追加队员）；个人赛未开赛改名 |
| 51 | `POST` | `/api/v1/files/avatars` | 🔒 | 上传头像图片（multipart，字段名 `file`） |
| 52 | `GET` | `/api/v1/matches/{id}/lock-status` | 🔒 | 只读探测执裁锁持有状态（不抢锁，供前端遮罩/顶替确认） |
| 53 | `POST` | `/api/v1/tournament-import/jobs` | 🔒 | 上传秩序册（1~3 文件）创建 AI 解析任务（`consent=true`） |
| 54 | `GET` | `/api/v1/tournament-import/jobs/{id}` | 🔒 | 轮询导入任务状态（完成时带 `draftId`） |
| 55 | `GET` | `/api/v1/tournament-import/drafts` | 🔒 | 我的 AI 导入草稿列表 |
| 56 | `GET` | `/api/v1/tournament-import/drafts/{id}` | 🔒 | 草稿详情（中间 Schema + 映射失败项） |
| 57 | `PUT` | `/api/v1/tournament-import/drafts/{id}` | 🔒 | 复核页增量保存（整份中间 Schema 覆盖） |
| 58 | `POST` | `/api/v1/tournament-import/drafts/{id}/submit` | 🔒 | 校验通过后提交建赛 |
| 59 | `PUT` | `/api/v1/matches/{id}/void` | 🔒 | 作废团体赛子项（双方退赛），见 6.16 |
| 60 | `PUT` | `/api/v1/matches/{id}/team-match/decide` | 🔒 | 团体赛父场打平挂起后指定胜方（后台），见 6.17 |
| 61 | `PUT` | `/api/v1/matches/{id}/team-items/{itemCode}/void` | 🔒 | 作废团体赛子项（子项级入口，未开始亦可作废），见 6.18 |
| 62 | `GET` | `/api/v1/tournaments/mine/workbench` | 🔒 | 个人赛事工作台，见 5.7.1 |

---

## 9. 组别接口（V23 新增）

> 组别（division）= 赛事下的子赛事（如"南京大学羽毛球新生杯"下的男单组/女单组/男双组）。每个赛事必有 ≥1 个组别。
> **创建**：`POST /api/v1/tournaments` 的 body 新增可选 `divisions` 数组（每项含 name/players/tournamentType/rule/roundRules/thirdPlace*/ranking* 等，即原扁平字段的组别版）；**不传 `divisions` = 旧扁平 payload**，后端自动归一化为单个"默认组别"，老客户端零改动。多组别仅支持羽毛球个人赛（400 拦截），组别上限 16、赛事内不可重名、创建后不可增删。
> **兼容层**：旧的 `/{id}/bracket`、`/groups`、`/group-standings`、`ranking-config`、`qualification-overrides`、`knockout-preview`、`generate-knockout` 在多组别赛事上作用于**第 1 个组别**（sort_order 最小）。其中 `bracket`、`groups`、`ranking-config` 的响应带 `divisionId/divisionName` 标识；`group-standings` 与 `knockout-preview` 的响应体**暂不含**组别标识，多组别赛事前端需自行记录所查组别。`GET /{id}` 详情响应新增 `divisions` 摘要数组与 `divisionId/divisionName`（默认组别）。
> 鉴权同赛事级接口（创建者/已认证裁判/归档只读规则一致）。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/v1/tournaments/{id}/divisions` | 组别摘要列表（id/name/sortOrder/status/tournamentType/playerCount/entryPlayerCount/进度；playerCount 为参赛方数，entryPlayerCount 为每参赛方人数） |
| GET | `/api/v1/tournaments/{id}/divisions/{divisionId}/referee-sessions` | 创建者或 ADMIN 查看本组有效心跳执裁会话，含羽毛球接力追分赛 |
| POST | `/api/v1/tournaments/{id}/matches/{matchId}/force-release` | 创建者或 ADMIN 确认后立即释放空闲满 40 秒的当前会话，主后端写入 |
| PUT | `/api/v1/tournaments/{id}/matches/{matchId}/court` | 创建者或 ADMIN 安排、修改或清空单场场地号，主后端写入 |
| GET | `/api/v1/tournaments/{id}/divisions/{divisionId}/live` | 羽毛球个人单打现场只读摘要（创建者或 ADMIN），含 serverTime、knockoutGenerated、fixtures 和 matches |
| GET | `/api/v1/tournaments/{id}/divisions/{divisionId}/display` | 赛事投影白名单（仅未归档赛事的创建者或 ADMIN），当前阶段赛程、比分、正式赛果和进度 |
| GET | `/api/v1/tournaments/{id}/divisions/{divisionId}` | 组别详情（赛制+规则+选手+进度，≈ 赛事详情的组别版） |
| GET | `/api/v1/tournaments/{id}/divisions/{divisionId}/bracket` | 该组别的淘汰赛对阵 |
| GET | `/api/v1/tournaments/{id}/divisions/{divisionId}/groups` | 该组别的小组/循环赛程 |
| GET | `/api/v1/tournaments/{id}/divisions/{divisionId}/group-standings` | 该组别的小组积分榜 |
| GET/PUT | `/api/v1/tournaments/{id}/divisions/{divisionId}/ranking-config` | 该组别的排名规则（每组别独立锁定） |
| PUT | `/api/v1/tournaments/{id}/divisions/{divisionId}/qualification-overrides` | 该组别的手动出线覆盖（仅创建者或赛务管理员） |
| POST | `/api/v1/tournaments/{id}/divisions/{divisionId}/knockout-preview` | 该组别的淘汰赛预览（仅创建者或赛务管理员，可选 versioned） |
| POST | `/api/v1/tournaments/{id}/divisions/{divisionId}/generate-knockout` | 为该组别生成淘汰赛（仅创建者或赛务管理员，可选 previewVersion） |
| PUT | `/api/v1/tournaments/{id}/divisions/{divisionId}/draw-slots` | 调整淘汰赛签位：type0 手写签表开赛前 / type1 淘汰赛生成后首场开赛前（仅创建者） |
| PUT | `/api/v1/tournaments/{id}/divisions/{divisionId}/group-assignments` | 手写分组重抽（type1 首场小组赛开赛前，仅创建者） |

**赛事大屏（R7，本地实现）**

`GET /api/v1/tournaments/{id}/divisions/{divisionId}/display` 仅供已登录创建者和该赛事 ADMIN 使用。每次读取重新校验身份、组别归属和归档状态。匿名或登录失效返回 401，无权限、赛事不存在、组别不存在或错配返回 403，归档返回 409。成功响应为标准信封，禁止缓存。接口不申请执裁权，不续期，不写入事件。

- `data` 只含 `tournamentName, divisionName, tournamentType, pointMode, stage, serverTime, progress, matches, standings`。已确认的羽毛球个人单打使用逐分模式（3 秒），其他组别只同步赛程与正式赛果（30 秒）。
- `stage` 为 GROUP、KNOCKOUT 或 LEAGUE。进度 `progress.finished / total` 仅统计当前阶段已生成的有效场次，排除轮空和团体子场。纯循环赛按赛制识别。
- `matches[]` 只含展示序号 `displayKey`、`groupNo, roundNum, roundLabel, courtNo, leftName, rightName, state, currentGameNo, leftScore, rightScore, leftGameWins, rightGameWins, serveSide, winnerSide, games`。缺失字段可省略，不推算零分。左右按初始参赛方，发球和胜方只用 left / right，正式每局分数 `games[]` 仅含 left、right。
- `state` 为 UPCOMING、READY、LIVE、BREAK、PENDING、FINISHED 或 RETIRED，分别表示未开始、准备中、记分中、间歇、赛果待确认、已完赛和退赛。仅正式结果计入完赛数。小组赛或循环赛完赛且无待裁定同分时提供 `standings[]`（groupNo、name、rank、qualified）。
- 断网保留最后成功的快照和时间。权限丢失、归档或组别失效时立即清屏。后续发布需将 www 对应的 GET 路由指向具备该接口的后端，保留鉴权并禁用缓存。

**接力追分执裁会话**

羽毛球团体接力（`teamMatchTemplate=2`）沿用 2.4.4 的 `/lock`、`/heartbeat` 和 `/release`，请求、响应及错误文案不变。新取锁后，首次提交或实际修改阵容、按事件序号新增的 `score_snapshot`（`score`、`undo`、`side_switch`、`segment_continue`）刷新业务空闲时间。重复提交不刷新。首次阵容未提交或最新比分的 `runtime.segmentSwitchPending=true` 且未结束时，会话列表的 `session.lineupProtected=true`，暂停 180 秒自动释放。管理员仍可在空闲满 40 秒后确认释放。断联后 75 秒租约仍生效。

**管理员释放执裁权**

`POST /api/v1/tournaments/{id}/matches/{matchId}/force-release` 提交 `{"version":"…"}`，原样使用现场摘要或执裁会话列表中的版本。成功返回 `data.pending=false`，所有受支持协议立即清锁。旧设备下一次心跳返回 `success=false`。未授权管理或跨赛事返回 403，空闲不足 40 秒、执裁状态变化、过期或已完赛返回 409。刷新后重新确认，禁止自动重试旧版本。旧协议 180 秒自动释放仍等待有效心跳。

**场地号与晋级确认（R5）**

`PUT /api/v1/tournaments/{id}/matches/{matchId}/court` 需登录，提交 `{"courtNo":3}` 或 `{"courtNo":null}`。成功返回标准空数据响应。缺字段、非整数、超出 1～999 或场次归属错误返回 400，未登录 401，非创建者且无 ADMIN 授权 403，已归档、轮空、团体子场、已记分、终局或已结算返回 409。允许重复使用同一场地。接场无得分可改，撤销到零不可改。团体赛只为父场安排，子场得分或完赛后锁定。正式重开保留同一赛程位置的场地并重新核验，重排受影响的签位清空，重建场次不继承。修改不刷新执裁会话或空闲时间。

`groups`、`bracket` 的场次、`GET /api/v1/matches/{id}/record` 和 `live.fixtures[]` 增加可选 `courtNo`，无值时为空或省略。管理用户的分组、签表场次可含 `courtLocked:true`，用于提示未正式结算但已有得分或终局记录，写接口始终重新核验。

默认及分组版 `POST .../knockout-preview?versioned=true` 额外返回 `previewVersion` 和 `thirdPlaceEnabled`。Web 在人工确认后向对应 `POST .../generate-knockout` 提交 `{"previewVersion":"预览返回值"}`。后端在赛事、组别行锁内重新检查赛制、成绩和裁定，已生成或版本变化返回 409，须重新预览。小组未完赛或同分未决仍按原接口拒绝。未请求版本的旧预览响应和旧生成请求保持兼容，预览不会生成场次。

**现场只读摘要（OPC 竞赛分支）**

> **生产范围（2026-12-19）**　下述现场摘要仅在 `www.eunomia.cc` 分流到只读实例。组别列表从该实例取得 `entryPlayerCount`。原赛事详情的内嵌组别和其他域名仍可能缺少该字段。管理后台遇到缺失值时显示赛况总览。双打、团体与排球使用既有 groups 和 bracket 查询，不调用单打现场接口。详见[部署说明](架构.md#opc-现场看板部署)。

组别摘要中的 `playerCount` 表示参赛方数量。新增的 `entryPlayerCount` 表示每参赛方人数，个人赛 1 为单打、2 为双打，历史空值默认 1。旧服务端缺少该字段时客户端沿用“参赛方”。

`GET /api/v1/tournaments/{id}/divisions/{divisionId}/live` 需要登录，限未归档羽毛球个人单打的创建者或赛务管理员。复用赛事权限检查，普通裁判或旁观者、组别不匹配、赛制不支持返回 400，归档返回 409。读取不会抢锁或续期。标准响应的 `data` 包含以下字段。

| 字段 | 含义 |
|---|---|
| `serverTime`、`knockoutGenerated` | 本次读取的服务器时间、该组是否已生成淘汰赛 |
| `fixtures[]` | 当前赛程，含 `matchId, stageType, groupNo, roundNum, matchRole, leftName, rightName, finished, courtNo`。排除自动轮空，保留待晋级的空位。完成数只统计正式结算的对局 |
| `matches[]` | 双方已确定且未结算，有有效执裁锁、真实记分历史或终局状态的场次。通过 `matchId` 关联赛程 |
| `matches[].locked, refereeName` | 有效执裁会话及持锁人昵称。失锁后不返回姓名。响应不含内部账号 ID、锁令牌和原始事件载荷 |
| `matches[].hasScored, matchEnded` | 曾发生得分动作、最新运行态是否终局。撤销到零仍记为曾得分，零分退赛也可待结算 |
| `matches[].currentGameNo, leftScore, rightScore, leftGameWins, rightGameWins, serveSide, lastEventAt` | 局号、当前分、局分、发球方及最近事件时间。左右对应原始对阵，刚接场时比分和事件时间可为空 |

小程序 2.4.4 兼容性保持不变。现场看板使用新增接口，既有记分、心跳和结算端点的请求与响应不变。

**手写签表（V27，仅纯淘汰赛 `tournamentType=0`）**

- 创建扩展：`POST /api/v1/tournaments` 的组别入参（顶层扁平 payload 或 `divisions[]` 均可）新增可选字段
  `drawMode`（`"auto"`=默认现状 / `"manual"`=手写签表）与 `knockoutSlotOrder`（签位顺序数组，长度 =
  框架容量「≥名册数的最小 2 的幂，上限 64」，元素 = 该组别 `players[]`/`teams[]` 的 **0-based 下标**
  （按**去除空名项后**的名册编号，admin-web 与后端同口径），
  `null` = 轮空）。校验：每人恰好一位、无重复无遗漏、同一场比赛的两个签位不得同时为轮空；
  `manual` 时忽略 `seed`。详见 [[手写签表改造方案]]。
- `PUT .../draw-slots` 请求体 `{ "knockoutSlotOrder": ["<playerId>|null", ...] }`——注意编辑接口元素是
  **playerId 字符串**（非下标），`null` = 轮空。语义为全量替换：零开赛（无记分/事件/阵容/子项/执裁痕迹）
  时原地更新首轮两侧并重放轮空坍缩，match id 与晋级链不变，幂等。已开赛、非手写签表赛事、非创建者
  均 400，已归档 409。组别摘要与 bracket 响应新增 `drawMode` 字段。

**手写分组（V28，仅小组赛+淘汰赛 `tournamentType=1`）**

- 创建扩展：`drawMode` 新增取值 `"manual-groups"`（此时不允许 `tournamentType=0`；反之 `manual`
  不允许 type1），配套可选字段 `groups`（二维数组，外层长度 = `knockoutSlots/qualifiersPerGroup`，
  内层元素 = 该组别 `players[]`/`teams[]` 的 **0-based 下标**（按**去除空名项后**的名册编号），
  组内顺序即 `groupPosition` 组内座次）。
  校验：每组 ≥ max(2, qualifiersPerGroup)、允许组间不均、每人恰属一组；`seed` 不参与分组；
  `drawMode` 非 `manual-groups` 时携带 `groups` 直接 400。详见 [[手写签表改造方案]] §14。
- `PUT .../group-assignments` 请求体 `{ "groups": [["<playerId>", ...], ...] }`——元素是 **playerId 字符串**
  （与创建的下标契约不同）。语义为全量替换：首场小组赛开赛前（只查 `stage_type=0` 的记分/事件/阵容/子项痕迹）
  重写 `player.group_no/group_position` 并**全删全建**小组赛赛程（match id 会变）；内容未变时幂等返回。
  战报草稿不算开赛痕迹，但会随旧赛程一并删除作废。淘汰赛已生成、auto 赛事、非创建者、已开赛均 400，
  已归档 409。组别摘要含 `groupStageStarted`（type1 小组赛是否已有开赛痕迹，前端提前禁编辑用）。
  仅 admin-web 暴露入口，小程序零改动。
- `draw-slots` 的 type1 扩展：淘汰赛已生成且零场淘汰赛开赛时，可全量重排首轮签位（原地 UPDATE，
  match id 与晋级链不变，幂等）。请求体同上但元素**不允许 null**（type1 淘汰赛无轮空），签位集合必须与
  当前首轮参赛者（=出线者）完全一致；生成方式（auto/manual-groups）不限。未生成淘汰赛时 400。
  手动重排**不校验同组回避**（自动生成路径已强制同组回避、无法满足时显式报错，仅单组出线者允许同组前二内战；
  手动路径有意放开，见 [[业务规则]] §3.2）。
- `drawMode` 响应字段为整数：`0`=自动、`1`=手写签表（type0）、`2`=手写分组（type1）。

**规则解析链**（每场比赛生效规则）：季军赛规则（组别 third_place_*）→ 轮次规则（tournament_round_rule，组别维度）→ 组别默认规则。比赛记录/记分板响应中的规则字段来自该链。

**状态语义**：任一组别开赛 → 赛事进行中；**全部**组别完赛 → 赛事已结束。

---

## 10. 补充接口说明

> 以下端点在附录 A 有一行总览，此处补充请求/响应结构。

### 10.1 获取团体赛队伍列表

```
GET /api/v1/tournaments/{id}/teams  🔓
```

**响应** — `TournamentTeamsVO`

```json
{
  "tournamentId": "t1",
  "sportType": 0,
  "participantType": 1,
  "teamMatchTemplate": 1,
  "creator": true,
  "tournamentStatus": 1,
  "started": false,
  "teams": [
    {
      "id": "p1",
      "name": "火箭队",
      "seedRank": 1,
      "memberCount": 6,
      "captainName": "张三",
      "members": [
        { "id": "m1", "name": "张三", "jerseyNumber": 1, "captain": true, "libero": false }
      ]
    }
  ]
}
```

> `creator` 为当前登录用户是否创建者（未登录 false），前端据此显示/隐藏编辑入口；`seedRank` 为队伍种子序号（int|null）。
> **个人赛（2026-10 起）同样返回**：`teams[]` 即选手名单（`members` 为空、`memberCount=0`），
> `tournamentStatus` 为赛事聚合状态（0/1/2），`started` 表示是否已有任何开赛痕迹（记分/执裁锁/退赛/完赛）——
> 前端据 `creator && !started` 显示个人赛「改名」入口（详见 5.19）。

### 10.2 裁判密码授权

```
POST /api/v1/tournaments/{id}/referee-auth  🔒
```

**请求体** — `TournamentRefereeAuthReq`

```json
{ "password": "12345678" }
```

> 前置：需已完善个人资料、赛事未归档；密码错误抛 400（连续失败有登录锁定）。请求体不变（单一 password 输入框，后端自动识别两级密码）。

**响应** — `TournamentRefereeAccessVO`

```json
{
  "granted": true,
  "grantRole": "ADMIN",
  "referees": [ { "userId": "u2", "nickname": "李裁判", "avatarUrl": "https://...", "grantRole": "ADMIN", "grantedAt": "2026-10-01T09:00:00" } ]
}
```

> `grantRole` 取值：`"ADMIN"`（赛务编排管理员）/ `"SCORER"`（现场执裁裁判）；已是 ADMIN 再输执裁密码不降级仍返回 ADMIN。`referees[]` 元素也新增 `grantRole` 字段。

### 10.3 裁判授权列表

```
GET /api/v1/tournaments/{id}/referees  🔒
```

> 仅创建者或赛务管理员（ADMIN）可调。**响应** — `TournamentRefereeVO[]`（同 10.2 的 `referees` 元素，含 `userId`、`nickname`、`avatarUrl`、`grantRole`、`grantedAt`）。

### 10.4 移除裁判授权

```
DELETE /api/v1/tournaments/{id}/referees/{userId}  🔒
```

> 仅创建者可操作；已归档赛事不可操作。**响应** — 无返回体 (`null`)。

### 10.5 设置裁判密码

```
POST /api/v1/tournaments/{id}/referee-password  🔒
```

**请求体** — `UpdateTournamentRefereePasswordReq`

```json
{
  "password": "...",
  "adminPassword": "..."
}
```

> 仅创建者可操作；两者均可选但至少传一个（`password` 为现场执裁密码，`adminPassword` 为赛务编排密码，均不少于 8 位数字）。
>
> **业务规则**：
> - 同请求内两者相同时报错；
> - 仅修改其一时，若与库中另一套密码明文相同报错「两级密码不可相同」；
> - 修改哪一级密码仅吊销对应级别的已授权裁判（修改 `password` 仅吊销 SCORER，修改 `adminPassword` 仅吊销 ADMIN），并同时清理被撤权人在该赛事的活跃执裁锁。
>
> **响应** — 无返回体 (`null`)。
### 10.6 保存战报元数据

```
PUT /api/v1/matches/{id}/report-meta  🔒
```

 > **不要求执裁锁**（区别于其他比赛写接口；后端有回归测试 `MatchLockIntegrationTest.reportMeta_shouldNotRequireMatchLock` 固化）。战报草稿可重复保存；封存走 [6.14](#614-战报签章)。
 > **现役两种调用形态（2026-10 契约盘点）**：`volleyball/lineup` 顺手带上 `X-Match-Lock-Token`（多余但被忽略，无副作用）；其余 4 个战报页（team/relay/individual-record、volleyball/record）不带。后端若未来收紧锁校验需同时改造两处形态。

**请求体** — `SaveMatchReportMetaReq`（约 26 个可选字段，文本类 ≤200、备注 ≤2000、签名 base64 ≤200000）：

| 字段组 | 字段 |
|--------|------|
| 标签 | `matchTypeLabel`、`aCaptainLabel`、`bCaptainLabel`、`chiefRefereeLabel`、`assistantRefereeLabel` |
| 文本 | `matchTimeText`、`chiefRefereeName`、`assistantRefereeName`、`notes`、`teamMatchDateText`、`reportMatchDateText` |
| 挑边（扁平字段） | `initialCoinTossServeTeam`、`initialCoinTossChooseSideTeam`、`decidingSetCoinTossEnabled`、`decidingSetCoinTossServeTeam`、`decidingSetCoinTossChooseSideTeam` |
| 比赛签名（5 枚） | `teamLeftCaptainSignature`、`teamRightCaptainSignature`、`teamRefereeSignature`、`teamChiefRefereeSignature`、`teamAssistantRefereeSignature` |
| 战报签名（5 枚） | `reportLeftParticipantSignature`、`reportRightParticipantSignature`、`reportRefereeSignature`、`reportChiefRefereeSignature`、`reportAssistantRefereeSignature` |

**响应** — 无返回体 (`null`)。

---

### 10.7 AI 建赛草稿复核

以下接口均需登录，草稿仅归属人可读写。`GET /api/v1/tournament-import/drafts` 返回本人的草稿列表，`displayName` 优先使用赛事名称，其次文件名，未取得时为 `null`。`GET /api/v1/tournament-import/drafts/{id}` 在 `data.draft` 返回当前草稿，在 `data.manualFields` 单独返回按字段路径索引的人工录入记录；无人工记录时为 `{}`。抽取使用的中间 Schema 仍为 v1。

`PUT /api/v1/tournament-import/drafts/{id}` 保存整份复核快照，新客户端同时提交 `draft` 和 `manualFields`，旧客户端仍可提交裸草稿。人工记录格式示例：

```json
{"teams[0].members[2].jerseyNumber":{"value":8,"original":null}}
```

`value` 必须和草稿同位置的有效值一致；`original` 是修改前的识别字段（含已有出处），人工新增时为 `null`。可人工修改赛事名称、地点、队名与种子、队员姓名／号码／队长／自由人，以及个人参赛方的姓名／种子／双打成员。删行或移动时应同步这些字段路径。人工输入不需要原文引文，人数、号码、队长等建赛约束仍有效。只能保存编辑中的草稿。

`POST /api/v1/tournament-import/drafts/{id}/submit` 根据**服务端最后保存成功**的草稿创建赛事；密码及适用的模板由提交请求传入。客户端须等待最新保存成功后再提交。成功响应含 `tournamentId`；如返回校验明细，可用 `data.blockings[].path` 定位要修改的字段。

## 11. AI 秩序册导入（V33 新增）

> 链路：上传秩序册 → 解析（POI / PDFBox）→ LLM 多模型抽取 → 中间 Schema 草稿 → 复核页人工校正/补录 → 提交建赛。
> 所有端点需登录（未登录 401），且只能访问本人的 job/draft。
> 上传约束：`consent=true`（数据使用同意）；1~3 个文件；单文件 ≤20MB、合计 ≤40MB；页数上限 120；每用户每日 5 次解析（超限 429）；另有全局每日任务上限（默认 100，`LLM_DAILY_GLOBAL_JOBS`，≤0 不限制），全体用户当日任务数达上限时创建返回 429。
> LLM 未配置时创建任务直接失败（`LLM_NOT_CONFIGURED`）；扫描版 PDF 需要主/交叉双模型。
> 中间 Schema 版本 v1，`draft_json` 整份存取；保存不做业务校验，提交时才跑 `DraftValidator` 阻断。

### 11.1 创建解析任务

```
POST /api/v1/tournament-import/jobs  🔒
```

`multipart/form-data`：

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `files` | file[] | 与 `file` 二选一 | 1~3 个秩序册文件；`files` 非空时优先 |
| `file` | file | 兼容旧单文件 | |
| `consent` | boolean | 是 | 必须为 `true`，否则 400 |

**响应** — `TournamentImportJobVO`

```json
{
  "id": 12,
  "status": "PENDING",
  "docType": "PDF",
  "fileName": "秩序册.pdf",
  "pageCount": 36,
  "errorCode": null,
  "draftId": null,
  "createdAt": "2026-11-30T10:00:00",
  "updatedAt": "2026-11-30T10:00:00"
}
```

状态：`PENDING` 排队 → `PARSING` 解析 → `EXTRACTING` LLM 抽取 → `COMPLETED`（`draftId` 非空）/ `FAILED`（`errorCode`）。

### 11.2 轮询任务

```
GET /api/v1/tournament-import/jobs/{id}  🔒
```

响应同上；前端 1~3 秒轮询，`COMPLETED` 后带 `draftId` 跳复核页。

### 11.3 我的草稿列表

```
GET /api/v1/tournament-import/drafts  🔒
```

**响应** — `TournamentImportDraftSummaryVO[]`：`id`/`jobId`/`schemaVersion`/`status`/`submittedTournamentId`/`expiresAt`/`updatedAt`。  
`status`：`EDITING` / `SUBMITTED` / `EXPIRED`（草稿 7 天过期，同时删除原文件）。

### 11.4 草稿详情

```
GET /api/v1/tournament-import/drafts/{id}  🔒
```

**响应** — `TournamentImportDraftDetailVO`：摘要字段 + `draft`（中间 Schema JSON）+ `mappingFailures[]`（`id`/`divisionName`/`rawRuleText`/`nearestSuggestion`/`resolution`）。  
`resolution`：`PENDING` / `MAPPED` / `MANUAL` / `REJECTED`；存在 `PENDING` 时提交会被拒绝。

### 11.5 保存草稿

```
PUT /api/v1/tournament-import/drafts/{id}  🔒
```

请求体：中间 Schema JSON 全量（整份覆盖）。保存阶段只做归属/状态校验，**不做业务校验**。

**响应** — 无返回体 (`null`)。

### 11.6 提交建赛

```
POST /api/v1/tournament-import/drafts/{id}/submit  🔒
```

**请求体**（可选）— `DraftConverter.SubmitOptions`

```json
{
  "refereePassword": "12345678",
  "adminRefereePassword": "87654321",
  "teamMatchTemplate": 1,
  "customItems": [],
  "rankingTemplate": "badminton"
}
```

> 提交时执行 `DraftValidator`：校验不通过返回 400，`data` 为阻断清单（`ValidationResult.blockings`）；通过后调用既有 `createTournament` 并回填 `submitted_tournament_id`。并发/重复提交 400；接力模板无法映射（`RelayUnmappableException`）400。

**响应**

```json
{ "draftId": 34, "tournamentId": "1844", "status": "SUBMITTED" }
```

### 11.7 中间 Schema v1 顶层结构（draft_json）

> 仅列契约；字段级校验以 `DraftValidator` / `TournamentCreationFactory` 为准。AI 抽取值统一为 `{ value, confidence, evidence }`，`confidence ∈ high|low|null`（null=文档未提及）。

| 字段 | 说明 |
|---|---|
| `schemaVersion` | 恒 1 |
| `meta` | `{docType, fileName, fileHash, pageCount}`，解析层生成 |
| `sportType` / `participantType` | 0 羽毛球 / 1 排球；0 个人 / 1 团体 |
| `tournament` | `{name, location}` |
| `divisions[]` | 形态 A（羽毛球个人赛）：1~16 个组别 |
| `teams[]` | 形态 B（排球/羽毛球团体）：≥2 队 |
| `ruleMapping` | 形态 B 在顶层；形态 A 在 `divisions[]` 内 |
| `crossCheck` / `stats` / `extractionFailures` | 系统生成：分歧、低置信计数、抽取失败段 |

**形态 A 组别**：`name`、`playerCount`(1/2)、`players[{name, seed, members[2]}]`、`ruleMapping`、`drawMode`(`auto`/`manual-groups`)、`groups`(int[][])、`excluded`(用户操作，不参与抽取)。

**形态 B 队伍**：`name`、`seed`、`members[{name, jerseyNumber, libero, captain}]`；排球球衣号>0 且队内唯一，队长每队恰 1，羽毛球形态忽略球衣号/自由人。

**ruleMapping**：`status`(`OK`/`NEAR_MATCH`/`UNMAPPABLE`)、`unmappableReasons[]`、`evidence[]`、`tournamentType`(0/1/2)、`knockoutSlots`、`knockoutRounds`、`qualifiersPerGroup`、`roundRobinRounds`、`rule{bestOf,gamesToWin,pointsToWin,decidingPointsToWin,enableDeuce,capPoint,forceFullGames}`、`roundRules[{stageType,roundNum,rule}]`、`rankingPriorities`、`thirdPlaceEnabled`。

**复核页注入（不进 draft）**：`teamMatchTemplate`、`refereePassword`、`adminRefereePassword`、`rankingTemplate`。

---
