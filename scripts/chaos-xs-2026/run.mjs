/**
 * chaos-xs-2026 — 苏迪曼五项羽毛球团体赛（teamMatchTemplate=1）生产/本地 HTTP 混沌引擎。
 *
 * 靶区赛制 = 「2026南京大学羽毛球新生杯」同构：14队 manual-groups 4/4/3/3，
 * 小组 15分cap20 / 淘汰 21分cap30，3局2胜，8强+三四名，BADMINTON_TEAM_COMMON_1。
 * 执裁模型 = 单操作者：父锁唯一入口闸门，子场无独立 UI 入口；同账号可持父锁+多子锁。
 *
 * 安全红线（代码级）：
 *  - 写操作目标白名单：只允许本进程自建赛事（allowedTournaments），正式赛/测试版硬编码 DENYLIST；
 *  - 全局写令牌桶 ≤50/min（生产限流 60/min per IP），login ≤15/min；429 退避重试，禁伪造 XFF；
 *  - 错密码探针只打一次性组合（5次锁15分钟）；
 *  - 熔断：5xx 窗口 / 慢请求占比 / 正式赛金丝雀；
 *  - 清理 = 归档（生产无删赛 API）；账号保留。
 *
 * 用法见 README.md；设计见 docs/testing/新生杯团体赛-生产混沌测试方案.md。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const REPO_ROOT = path.resolve(__dirname, '../..')

// ---------------------------------------------------------------------------
// 配置
// ---------------------------------------------------------------------------
const DENYLIST = new Set(['2123424088301387778', '2121188794214793217']) // 正式赛 / 测试版：零写入
const REAL_TOURNAMENT = '2123424088301387778' // 金丝雀只读巡检对象
const NAME_PREFIX = '混沌实测_新生杯仿真_'

function parseArgs(argv) {
  const out = {}
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i]
    if (!a.startsWith('--')) continue
    const key = a.slice(2)
    const next = argv[i + 1]
    if (next && !next.startsWith('--')) { out[key] = next; i++ } else out[key] = true
  }
  return out
}
const args = parseArgs(process.argv.slice(2))
const PROFILE = args.profile === 'full' ? 'full' : 'smoke'
const cfg = {
  base: String(args.base || 'https://api.eunomia.cc').replace(/\/$/, ''),
  runId: String(args['run-id'] || `xs${new Date().toISOString().slice(5, 16).replace(/[-T:]/g, '')}`),
  profile: PROFILE,
  tournaments: Number(args.tournaments || (PROFILE === 'smoke' ? 1 : 6)),
  shape: args.shape || 'full14',
  durationMin: Number(args['duration-min'] || (PROFILE === 'smoke' ? 40 : 150)),
  seed: Number(args.seed || 20261120),
  writePerMin: Number(args['write-per-min'] || 50),
  loginPerMin: Number(args['login-per-min'] || 15),
  cleanup: args.cleanup === 'none' ? 'none' : 'archive',
  scenario: args.scenario ? String(args.scenario) : null,
  outDir: path.join(REPO_ROOT, 'outputs', 'chaos-xs-2026', String(args['run-id'] || `xs${new Date().toISOString().slice(5, 16).replace(/[-T:]/g, '')}`)),
}
const stopAt = Date.now() + cfg.durationMin * 60_000
const alive = () => Date.now() < stopAt && !aborted

// ---------------------------------------------------------------------------
// RNG / 统计 / 流水
// ---------------------------------------------------------------------------
function mulberry32(seed) {
  let a = seed >>> 0
  return function () {
    a |= 0; a = (a + 0x6D2B79F5) | 0
    let t = Math.imul(a ^ (a >>> 15), 1 | a)
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}
const rng = mulberry32(cfg.seed)
const rint = (n) => Math.floor(rng() * n)
const pick = (arr) => arr[rint(arr.length)]
const chance = (p) => rng() < p
const shuffle = (arr) => { const a = [...arr]; for (let i = a.length - 1; i > 0; i--) { const j = rint(i + 1);[a[i], a[j]] = [a[j], a[i]] } return a }

const stats = { actions: 0, byVerdict: {}, slow: 0, rateLimited: 0, probes: 0, scenarios: 0 }
const coverage = {}
const probeResults = []
const breaker = { windows: [], slowSince: 0, canaryFails: 0, events: [] }
let aborted = false
let abortReason = ''
let cleanupMode = false // 熔断/结束后清理阶段不受 alive() 限制

fs.mkdirSync(cfg.outDir, { recursive: true })
const actionsFile = path.join(cfg.outDir, 'actions.jsonl')
const consoleFile = path.join(cfg.outDir, 'console.log')
function log(msg) {
  const line = `[${new Date().toISOString()}] ${msg}`
  console.log(line)
  fs.appendFileSync(consoleFile, line + '\n')
}
function redact(obj) {
  if (!obj || typeof obj !== 'object') return obj
  const out = Array.isArray(obj) ? [] : {}
  for (const [k, v] of Object.entries(obj)) {
    if (/password|lockToken|token/i.test(k) && typeof v === 'string') out[k] = '***'
    else if (v && typeof v === 'object') out[k] = redact(v)
    else out[k] = v
  }
  return out
}
function record(entry) {
  stats.actions++
  stats.byVerdict[entry.verdict] = (stats.byVerdict[entry.verdict] || 0) + 1
  const key = entry.action || entry.path
  coverage[key] = (coverage[key] || 0) + 1
  if (entry.tier === 'probe') { stats.probes++; probeResults.push({ action: entry.action, verdict: entry.verdict, msg: entry.msg || '' }) }
  if (entry.tier === 'scenario') stats.scenarios++
  fs.appendFileSync(actionsFile, JSON.stringify(entry) + '\n')
}
function bumpBreaker(verdict, ms) {
  const now = Date.now()
  if (verdict === 'BUG_5XX') {
    breaker.windows.push(now)
    breaker.windows = breaker.windows.filter((t) => now - t < 90_000)
    const recent = breaker.windows.filter((t) => now - t < 30_000).length
    if (recent >= 5) triggerAbort(`30s 窗口内业务 5xx ≥5（${recent}）`)
  }
  if (ms > 3000) {
    stats.slow++
    if (!breaker.slowSince) breaker.slowSince = now
    else if (now - breaker.slowSince > 120_000 && stats.slow / Math.max(1, stats.actions) > 0.2) triggerAbort('慢请求占比 >20% 持续 2 分钟')
  } else breaker.slowSince = 0
}
function triggerAbort(reason) {
  if (aborted) return
  aborted = true; abortReason = reason
  breaker.events.push({ ts: new Date().toISOString(), reason })
  log(`🛑 熔断触发：${reason} —— 停止全部动作，保留现场`)
  writeSummary()
}

// ---------------------------------------------------------------------------
// 限流令牌桶（滚动窗口，全 worker 共享）
// ---------------------------------------------------------------------------
const writeStamps = []
const loginStamps = []
async function acquireBucket(stamps, limit) {
  for (;;) {
    const now = Date.now()
    while (stamps.length && now - stamps[0] > 60_000) stamps.shift()
    if (stamps.length < limit) { stamps.push(now); return }
    const wait = 60_000 - (now - stamps[0]) + 50 + rint(200)
    await sleep(Math.min(wait, 5000))
    if (!alive()) return
  }
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

// ---------------------------------------------------------------------------
// 目标白名单守卫
// ---------------------------------------------------------------------------
const allowedTournaments = new Set()
const matchTournament = new Map() // matchId -> tournamentId
function registerMatch(matchId, tournamentId) {
  if (matchId && tournamentId) matchTournament.set(String(matchId), String(tournamentId))
}
function registerMatchesFrom(obj, tournamentId) {
  if (!obj || typeof obj !== 'object') return
  if (Array.isArray(obj)) { for (const v of obj) registerMatchesFrom(v, tournamentId); return }
  if (obj.id && obj.tournamentId) registerMatch(obj.id, obj.tournamentId)
  if (obj.childMatchId && tournamentId) registerMatch(obj.childMatchId, tournamentId)
  for (const v of Object.values(obj)) if (v && typeof v === 'object') registerMatchesFrom(v, obj.tournamentId || tournamentId)
}
function guardWrite(method, p, body) {
  if (method === 'GET') return
  const tm = p.match(/\/tournaments\/([^/]+)/)
  if (tm) {
    const id = tm[1]
    if (DENYLIST.has(id)) fatal(`写请求命中 DENYLIST：${p}`)
    if (id !== 'mine' && !allowedTournaments.has(id) && !p.endsWith('/tournaments')) fatal(`写请求目标不在白名单：${p}`)
    return
  }
  const mm = p.match(/\/matches\/([^/]+)/)
  if (mm) {
    const id = mm[1]
    const tid = matchTournament.get(id)
    if (!tid) fatal(`写请求比赛未登记归属：${p}（先 GET 登记再写）`)
    if (DENYLIST.has(tid) || !allowedTournaments.has(tid)) fatal(`写请求比赛归属不在白名单：${p} → ${tid}`)
    return
  }
  if (p === '/api/v1/tournaments' && method === 'POST') return // 建赛
  if (p.startsWith('/api/v1/auth/')) return // 账号级
  fatal(`未识别的写路径：${method} ${p}`)
}
function fatal(msg) {
  log(`💀 FATAL: ${msg}`)
  writeSummary()
  process.exit(1)
}

// ---------------------------------------------------------------------------
// HTTP 核心 + 判定机
// ---------------------------------------------------------------------------
async function call(method, p, opts = {}) {
  const { body, user, lockToken, expect = { kind: 'ok' }, tier = 'chaos', action, noRetry } = opts
  const isWrite = method !== 'GET'
  guardWrite(method, p, body)
  if (isWrite) await acquireBucket(p.startsWith('/api/v1/auth/') ? loginStamps : writeStamps, p.startsWith('/api/v1/auth/') ? cfg.loginPerMin : cfg.writePerMin)
  if (!alive() && !cleanupMode && !opts.final) return { status: 0, verdict: 'ABORTED', data: null }
  const headers = { 'Content-Type': 'application/json' }
  if (user?.token) headers.Authorization = `Bearer ${user.token}`
  if (lockToken) headers['X-Match-Lock-Token'] = lockToken
  const t0 = Date.now()
  let status = 0, json = null, verdict = 'ERROR', errMsg = ''
  try {
    const res = await fetch(cfg.base + p, {
      method, headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
      signal: AbortSignal.timeout(20_000),
    })
    status = res.status
    const text = await res.text()
    try { json = JSON.parse(text) } catch { json = { raw: text.slice(0, 300) } }
    if (status === 429) {
      verdict = 'RATE_LIMITED'; stats.rateLimited++
      const retryAfter = Number(res.headers.get('retry-after')) || 0
      if (!noRetry && (opts.retry429 || 0) < 4) {
        const backoff = retryAfter > 0 ? retryAfter * 1000 : [5000, 10000, 20000, 30000][opts.retry429 || 0]
        record({ ts: new Date().toISOString(), tier, action: action || `${method} ${p}`, method, path: p, status, verdict, msg: json?.message || '', ms: Date.now() - t0, retry429: (opts.retry429 || 0) + 1 })
        await sleep(backoff + rint(1000))
        return call(method, p, { ...opts, retry429: (opts.retry429 || 0) + 1 })
      }
    } else if (status >= 500) {
      verdict = 'BUG_5XX'; errMsg = json?.message || `HTTP ${status}`
    } else if (expect.kind === 'observed') {
      verdict = 'OBSERVED'
    } else if (expect.kind === 'lock') {
      const d = json?.data || {}
      const okLock = status === 200 && json?.code === 0 && d.success === expect.success
        && (expect.kicked === undefined || d.kicked === expect.kicked)
      verdict = okLock ? 'PASS' : 'BUG'
      if (!okLock) errMsg = `lock 期望 success=${expect.success}${expect.kicked !== undefined ? ' kicked=' + expect.kicked : ''}，实际 ${JSON.stringify(d).slice(0, 200)}`
    } else if (expect.kind === 'ok') {
      const tolerateHit = (expect.tolerate || []).some((t) => (json?.message || '').includes(t))
      if (status === 200 && json?.code === 0) verdict = tolerateHit ? 'PASS_REJECT' : 'PASS'
      else if (tolerateHit) verdict = 'PASS_REJECT'
      else { verdict = 'BUG'; errMsg = json?.message || `HTTP ${status}` }
    } else if (expect.kind === 'reject') {
      const msg = json?.message || ''
      const statusOk = expect.status ? status === expect.status : status >= 400 && status < 500
      const msgOk = !expect.msg || msg.includes(expect.msg)
      if (status === 200 && json?.code === 0) { verdict = 'BUG'; errMsg = '预期拒绝却成功' }
      else if (statusOk && msgOk) verdict = 'PASS_REJECT'
      else { verdict = 'BUG'; errMsg = `期望 ${expect.status || '4xx'}${expect.msg ? ' «' + expect.msg + '»' : ''}，实际 ${status} «${msg}»` }
    }
  } catch (e) {
    verdict = 'ERROR'; errMsg = String(e?.message || e).slice(0, 200)
  }
  const ms = Date.now() - t0
  const entry = {
    ts: new Date().toISOString(), tier, action: action || `${method} ${p}`, method, path: p,
    status, code: json?.code, verdict, msg: (json?.message || errMsg || '').slice(0, 300), ms,
    userId: user?.username, expect: expect.kind === 'observed' ? { kind: 'observed' } : redact(expect),
  }
  if (expect.kind === 'reject' && verdict === 'BUG') entry.actualMsg = json?.message
  if (opts.summary) entry.summary = opts.summary
  record(entry)
  bumpBreaker(verdict, ms)
  return { status, verdict, data: json?.data, json, msg: json?.message || errMsg }
}
function check(cond, action, detail = '') {
  const verdict = cond ? 'PASS' : 'BUG'
  record({ ts: new Date().toISOString(), tier: 'probe', action, method: 'ASSERT', path: '-', status: cond ? 200 : 0, verdict, msg: detail.slice(0, 300), ms: 0 })
  if (!cond) log(`❌ 断言失败：${action} ${detail}`)
  return cond
}

// ---------------------------------------------------------------------------
// 账号
// ---------------------------------------------------------------------------
async function ensureUser(username, password, nickname) {
  // 首次注册前的探测性登录允许 400（账号尚不存在），不计 BUG
  let r = await call('POST', '/api/v1/auth/password-login', { body: { username, password }, action: 'auth.login', tier: 'setup', expect: { kind: 'observed' } })
  if (!(r.status === 200 && r.json?.code === 0)) {
    r = await call('POST', '/api/v1/auth/register', { body: { username, password, nickname }, action: 'auth.register', tier: 'setup' })
    if (r.verdict !== 'PASS') fatal(`账号 ${username} 登录/注册均失败：${r.msg}`)
  }
  const token = r.data?.token
  if (!token) fatal(`账号 ${username} 无 token`)
  const me = await call('GET', '/api/v1/users/me', { user: { token }, action: 'auth.me', tier: 'setup' })
  return { username, password, nickname, token, id: me.data?.id || me.data?.userId }
}
const REF_PASSWORD = 'ChaosRef#2026'
async function setupAccounts() {
  // 用户名后端校验 ^[a-z0-9_]{3,32}$：runId 里的连字符等必须剔除（cleanup.mjs 同口径）
  const creatorName = (`chaos_xs_cr_${cfg.runId}`).toLowerCase().replace(/[^a-z0-9_]/g, '').slice(0, 30)
  const creator = await ensureUser(creatorName, 'ChaosXs#2026', `混沌新生杯创建者${cfg.runId}`)
  const refs = []
  for (let i = 1; i <= 5; i++) {
    refs.push(await ensureUser(`chaos_ref_test_0${i}`, REF_PASSWORD, `混沌测试裁判0${i}`))
  }
  return { creator, refs } // refs[0]=ADMIN refs[1..3]=SCORER refs[4]=一次性探针
}

// ---------------------------------------------------------------------------
// 世界构建
// ---------------------------------------------------------------------------
const GROUP_RULE = { bestOf: 3, gamesToWin: 2, pointsToWin: 15, decidingPointsToWin: null, enableDeuce: true, capPoint: 20, forceFullGames: false }
const KO_RULE = { bestOf: 3, gamesToWin: 2, pointsToWin: 21, decidingPointsToWin: null, enableDeuce: true, capPoint: 30, forceFullGames: false }
const ITEM_DEFS = [
  { code: 'MS', name: '男单', n: 1 }, { code: 'WS', name: '女单', n: 1 },
  { code: 'MD', name: '男双', n: 2 }, { code: 'WD', name: '女双', n: 2 }, { code: 'XD', name: '混双', n: 2 },
]
const TEAM_STEMS = ['甲', '乙', '丙', '丁', '戊', '己', '庚', '辛', '壬', '癸']
function buildPayload(shape, seq) {
  const full = shape === 'full14'
  const teamCount = full ? 14 : 6
  const teams = []
  for (let i = 0; i < teamCount; i++) {
    const stem = TEAM_STEMS[Math.floor(i / 2)]
    const tname = `仿真${stem}${i % 2 === 0 ? '一' : '二'}队`
    const memberCount = 8 + rint(3)
    const members = []
    for (let j = 0; j < memberCount; j++) {
      members.push({ name: `${tname}队员${String(j + 1).padStart(2, '0')}`, jerseyNumber: null, libero: false, captain: j === 0 })
    }
    teams.push({ name: tname, members })
  }
  const groups = full ? [[6, 11, 3, 12], [4, 10, 9, 7], [2, 13, 1], [5, 0, 8]] : [[0, 1, 2], [3, 4, 5]]
  const koSlots = full ? 8 : 4
  const koRounds = Math.log2(koSlots)
  const roundRules = [{ stageType: 0, roundNum: 0, rule: GROUP_RULE }]
  for (let r = 1; r <= koRounds; r++) roundRules.push({ stageType: 1, roundNum: r, rule: KO_RULE })
  const scorerPwd = String(10000000 + rint(89999999))
  const adminPwd = String(100000000000 + rint(899999999999))
  return {
    payload: {
      name: `${NAME_PREFIX}${cfg.runId}_${seq}`,
      location: '混沌测试馆（仿真新生杯）',
      sportType: 0, participantType: 1, teamMatchTemplate: 1,
      tournamentType: 1, knockoutSlots: koSlots, qualifiersPerGroup: 2, roundRobinRounds: 1,
      drawMode: 'manual-groups', rankingTemplate: 'BADMINTON_TEAM_COMMON_1',
      rule: GROUP_RULE, roundRuleEnabled: true, roundRules,
      thirdPlaceEnabled: true, thirdPlaceRule: KO_RULE,
      teams, groups,
      refereePassword: scorerPwd, adminRefereePassword: adminPwd,
    },
    passwords: { scorer: scorerPwd, admin: adminPwd },
  }
}
async function createTournament(accounts, shape, seq) {
  const { payload, passwords } = buildPayload(shape, seq)
  const r = await call('POST', '/api/v1/tournaments', { body: payload, user: accounts.creator, action: 'tournament.create', tier: 'setup' })
  if (r.verdict !== 'PASS') fatal(`建赛失败：${r.msg}`)
  const id = String(r.data?.tournamentId || r.data?.id)
  if (!id || id === 'undefined') fatal(`建赛响应无 id：${JSON.stringify(r.data).slice(0, 200)}`)
  if (DENYLIST.has(id)) fatal(`建赛返回 DENYLIST id（不可能事件）`)
  allowedTournaments.add(id)
  const t = { id, shape, passwords, accounts, grants: new Map(), epoch: 0, seq }
  // 回读校验
  const d = await call('GET', `/api/v1/tournaments/${id}`, { action: 'tournament.verify', tier: 'setup' })
  check(d.data?.name === payload.name, 'create.name回读', d.data?.name)
  check(d.data?.teamMatchTemplate === 1 && d.data?.participantType === 1, 'create.团体模板回读')
  const rc = await call('GET', `/api/v1/tournaments/${id}/ranking-config`, { action: 'ranking.verify', tier: 'setup' })
  check(rc.data?.template === 'BADMINTON_TEAM_COMMON_1', 'create.排名模板非CUSTOM', rc.data?.template)
  const g = await call('GET', `/api/v1/tournaments/${id}/groups`, { action: 'groups.load', tier: 'setup' })
  registerMatchesFrom(g.data, id)
  t.groupsData = g.data
  t.divisionId = g.data?.divisionId || d.data?.divisions?.[0]?.divisionId
  const teamsR = await call('GET', `/api/v1/tournaments/${id}/teams`, { action: 'teams.load', tier: 'setup' })
  t.teams = (teamsR.data?.teams || []).map((x) => ({ id: String(x.id || x.participantId || x.playerId), name: x.name, members: x.members || [] }))
  check(t.teams.length === payload.teams.length, 'create.队数回读', String(t.teams.length))
  log(`✅ 赛事 #${seq} ${payload.name} id=${id} 分组=${JSON.stringify(payload.groups)}`)
  return t
}
async function ensureGrant(t, user, role) {
  const key = `${user.username}:${t.epoch}`
  if (t.grants.has(key)) return t.grants.get(key)
  const pwd = role === 'ADMIN' ? t.passwords.admin : t.passwords.scorer
  const r = await call('POST', `/api/v1/tournaments/${t.id}/referee-auth`, { body: { password: pwd }, user, action: `referee.auth.${role}`, tier: 'setup' })
  if (r.verdict !== 'PASS') fatal(`授权失败 ${user.username}/${role}: ${r.msg}`)
  const grant = { role: r.data?.grantRole || role }
  t.grants.set(key, grant)
  return grant
}

// ---------------------------------------------------------------------------
// 锁 / 布阵 / 子场驱动
// ---------------------------------------------------------------------------
const newToken = (u) => `xslock_${u.username}_${Date.now()}_${rint(1e6)}`
// 活跃锁心跳：深打一个父场可达数分钟，75s 租约必须续租（fast 模式 22s/父场从未暴露此问题）
const activeLocks = new Map() // matchId -> {user, token}
let heartbeatTimer = null
function startHeartbeatTicker() {
  if (heartbeatTimer) return
  heartbeatTimer = setInterval(async () => {
    if (!alive() && !cleanupMode) return
    for (const [mid, info] of [...activeLocks]) {
      const r = await call('POST', `/api/v1/matches/${mid}/heartbeat`, { body: { lockToken: info.token }, user: info.user, expect: { kind: 'observed' }, action: 'lock.heartbeat', tier: 'read', final: true })
      if (r.status !== 200 || r.data?.success === false) activeLocks.delete(mid) // 任何非200（403无权/409归档）或success=false → 立即摘锁（r4 教训：403 data为空，旧条件漏摘致空转）
    }
  }, 25_000)
}
async function lockMatch(t, user, matchId, expect = { kind: 'lock', success: true }, opts = {}) {
  const token = newToken(user)
  const r = await call('POST', `/api/v1/matches/${matchId}/lock`, { body: { lockToken: token }, user, expect, action: 'match.lock' })
  const ok = r.verdict === 'PASS' || r.verdict === 'PASS_REJECT'
  // 注册按服务端实际 success 判定，与 expect/verdict 解耦（observed 期望下 ok=false 但锁可能已拿到，如 S1 并发抢锁）
  if (r.data?.success === true && !opts.noHeartbeat) activeLocks.set(String(matchId), { user, token })
  return { token, ok, r }
}
async function releaseMatch(t, user, matchId, token) {
  activeLocks.delete(String(matchId))
  return call('POST', `/api/v1/matches/${matchId}/release`, { body: { lockToken: token }, user, action: 'match.release', expect: { kind: 'observed' } })
}
function teamById(t, id) { return t.teams.find((x) => x.id === String(id)) }
function buildLineup(t, leftId, rightId, opts = {}) {
  const L = teamById(t, leftId), R = teamById(t, rightId)
  const items = ITEM_DEFS.map((def) => {
    const lm = shuffle(L.members).slice(0, def.n).map((m) => m.id)
    const rm = shuffle(R.members).slice(0, def.n).map((m) => m.id)
    return { itemCode: def.code, leftMemberIds: lm, rightMemberIds: rm }
  })
  return { items }
}
async function saveLineup(t, user, parentId, token, lineup, expect = { kind: 'ok' }, action = 'team.lineup.save', tier = 'chaos') {
  return call('PUT', `/api/v1/matches/${parentId}/team-lineup`, { body: lineup, user, lockToken: token, expect, action, tier })
}
async function startItem(t, user, parentId, token, itemCode, expect = { kind: 'ok' }, tier = 'chaos') {
  const r = await call('PUT', `/api/v1/matches/${parentId}/team-items/${itemCode}/start`, { user, lockToken: token, expect, action: `team.item.start.${itemCode}`, tier })
  if (r.data?.childMatchId) registerMatch(r.data.childMatchId, t.id)
  return r
}
function buildFinish(rule, winner, style = 'normal') {
  const p = rule.pointsToWin
  const p2 = rule.gamesToWin
  if (style === 'retire') {
    const loser = winner === 'left' ? 'right' : 'left'
    const g1 = { gameNo: 1, leftScore: winner === 'left' ? p : 8 + rint(4), rightScore: winner === 'right' ? p : 8 + rint(4), winnerSide: winner }
    const g2 = { gameNo: 2, leftScore: winner === 'left' ? 11 : 7, rightScore: winner === 'right' ? 11 : 7, winnerSide: winner }
    return {
      winnerSide: winner, leftScore: winner === 'left' ? p2 : 0, rightScore: winner === 'right' ? p2 : 0,
      leftGameWins: winner === 'left' ? p2 : 0, rightGameWins: winner === 'right' ? p2 : 0,
      retiredSide: loser, gameScores: [g1, g2],
    }
  }
  const twoOne = style === 'three' || chance(0.3)
  const loseScore = () => 5 + rint(p - 7)
  const games = []
  if (twoOne) {
    const g1w = winner, g2w = winner === 'left' ? 'right' : 'left', g3w = winner
    games.push({ gameNo: 1, leftScore: g1w === 'left' ? p : loseScore(), rightScore: g1w === 'right' ? p : loseScore(), winnerSide: g1w })
    games.push({ gameNo: 2, leftScore: g2w === 'left' ? p : loseScore(), rightScore: g2w === 'right' ? p : loseScore(), winnerSide: g2w })
    games.push({ gameNo: 3, leftScore: g3w === 'left' ? p : loseScore(), rightScore: g3w === 'right' ? p : loseScore(), winnerSide: g3w })
    return { winnerSide: winner, leftScore: winner === 'left' ? 2 : 1, rightScore: winner === 'right' ? 2 : 1, leftGameWins: winner === 'left' ? 2 : 1, rightGameWins: winner === 'right' ? 2 : 1, gameScores: games }
  }
  games.push({ gameNo: 1, leftScore: winner === 'left' ? p : loseScore(), rightScore: winner === 'right' ? p : loseScore(), winnerSide: winner })
  games.push({ gameNo: 2, leftScore: winner === 'left' ? p : loseScore(), rightScore: winner === 'right' ? p : loseScore(), winnerSide: winner })
  return { winnerSide: winner, leftScore: winner === 'left' ? 2 : 0, rightScore: winner === 'right' ? 2 : 0, leftGameWins: winner === 'left' ? 2 : 0, rightGameWins: winner === 'right' ? 2 : 0, gameScores: games }
}
async function finishMatch(t, user, matchId, token, req, expect = { kind: 'ok' }, action = 'match.finish', tier = 'chaos') {
  return call('PUT', `/api/v1/matches/${matchId}/finish`, { body: req, user, lockToken: token, expect, action, tier, summary: { winnerSide: req.winnerSide, leftGameWins: req.leftGameWins, rightGameWins: req.rightGameWins, retiredSide: req.retiredSide || null, gameScores: req.gameScores } })
}
async function getRecord(matchId, user) {
  return call('GET', `/api/v1/matches/${matchId}/record`, { user, action: 'match.record', tier: 'read' })
}
function ruleForParent(parent) {
  return parent.stageType === 1 ? KO_RULE : GROUP_RULE
}
/** 驱动一个父场：小组=五项全打；淘汰=可 3 胜提前手动结算。返回 {leftWins,rightWins,early} */
async function driveParent(t, user, parent, opts = {}) {
  const rule = ruleForParent(parent)
  const earlyStop = parent.stageType === 1 && opts.earlyStop !== false
  const lk = await lockMatch(t, user, parent.id)
  if (!lk.ok) { log(`⚠️ 父场锁失败 ${parent.id}: ${lk.r.msg}`); return null }
  let token = lk.token
  const lineup = buildLineup(t, parent.leftPlayerId, parent.rightPlayerId)
  const sv = await saveLineup(t, user, parent.id, token, lineup)
  if (sv.verdict !== 'PASS') {
    if ((sv.msg || '').includes('单项已开始')) {
      // 已有子场开赛（前序场景/深打残留）→ 用既有布阵续打，不重新布阵
      const rec = await completeParent(t, user, parent, token)
      await releaseMatch(t, user, parent.id, token)
      return { leftWins: rec?.leftGameWins || 0, rightWins: rec?.rightGameWins || 0, early: false, settled: rec?.status === 2 }
    }
    await releaseMatch(t, user, parent.id, token); return null
  }
  let leftWins = 0, rightWins = 0, early = false
  for (const def of shuffle(ITEM_DEFS)) {
    if (earlyStop && (leftWins >= 3 || rightWins >= 3)) {
      const st = await call('PUT', `/api/v1/matches/${parent.id}/team-match/settle`, { user, lockToken: token, action: 'team.settle.early' })
      if (st.verdict === 'PASS') { early = true; token = null; activeLocks.delete(String(parent.id)) }
      break
    }
    const sr = await startItem(t, user, parent.id, token, def.code)
    if (sr.verdict !== 'PASS') continue
    const childId = sr.data.childMatchId
    // 子场规则断言：与父场阶段一致
    if (sr.data.pointsToWin !== rule.pointsToWin) check(false, 'child.ruleResolution', `${def.code} pointsToWin=${sr.data.pointsToWin} 期望 ${rule.pointsToWin}`)
    let winner = null
    if (!opts.forceWinner && cfg.deepRatio > 0 && chance(cfg.deepRatio)) {
      winner = await deepChild(t, user, parent, childId, def.n, rule)
    }
    if (!winner) {
      const cl = await lockMatch(t, user, childId)
      if (!cl.ok) continue
      winner = opts.forceWinner ? opts.forceWinner : (chance(0.5) ? 'left' : 'right')
      const style = opts.retireItem === def.code ? 'retire' : (chance(0.08) ? 'retire' : 'normal')
      const fr = await finishMatch(t, user, childId, cl.token, buildFinish(rule, winner, style))
      if (fr.verdict !== 'PASS') continue
    }
    if (winner === 'left') leftWins++; else rightWins++
  }
  const rec = await getRecord(parent.id, user)
  const settled = rec.data?.status === 2
  if (!settled && !early) {
    // 小组必须五项全完赛才自动结算；若未结算说明有子场失败
    check(false, 'parent.autoSettled', `parent=${parent.id} status=${rec.data?.status} wins=${leftWins}:${rightWins}`)
  } else if (settled) {
    check(rec.data?.winnerSide === (leftWins > rightWins ? 'left' : 'right'), 'parent.winnerConsistent', `winnerSide=${rec.data?.winnerSide} wins=${leftWins}:${rightWins} early=${early}`)
  }
  if (token) await releaseMatch(t, user, parent.id, token)
  if (cfg.oracle && parent.stageType === 0 && settled) await standingsOracle(t, user)
  return { leftWins, rightWins, early, settled }
}

// ---------------------------------------------------------------------------
// 排名 / 出线 / 淘汰赛
// ---------------------------------------------------------------------------
function collectStandings(obj, groupNo = null, out = []) {
  if (!obj || typeof obj !== 'object') return out
  if (Array.isArray(obj)) { for (const v of obj) collectStandings(v, groupNo, out); return out }
  const gn = obj.groupNo ?? groupNo
  if (obj.playerId != null && obj.rank != null) out.push({ ...obj, groupNo: gn })
  for (const v of Object.values(obj)) if (v && typeof v === 'object') collectStandings(v, gn, out)
  return out
}
async function loadStandings(t, user) {
  const r = await call('GET', `/api/v1/tournaments/${t.id}/group-standings`, { user, action: 'standings.load', tier: 'read' })
  return collectStandings(r.data)
}
async function resolveTies(t, user, standings) {
  const byGroup = new Map()
  for (const s of standings) {
    if (!byGroup.has(s.groupNo)) byGroup.set(s.groupNo, [])
    byGroup.get(s.groupNo).push(s)
  }
  const overrides = []
  for (const [gn, list] of byGroup) {
    const tied = list.filter((s) => s.tieUnresolved)
    if (!tied.length) continue
    const fixedQualified = new Set(list.filter((s) => s.qualified && !s.tieUnresolved).map((s) => s.rank))
    const requiredSlots = []
    for (let slot = 1; slot <= 2; slot++) if (!fixedQualified.has(slot)) requiredSlots.push(slot)
    const candidates = tied.map((s) => s.playerId)
    for (let i = 0; i < requiredSlots.length && i < candidates.length; i++) {
      overrides.push({ groupNo: gn, rankSlot: requiredSlots[i], playerId: candidates[i] })
    }
  }
  if (!overrides.length) return true
  const r = await call('PUT', `/api/v1/tournaments/${t.id}/qualification-overrides`, { body: { overrides }, user, action: 'qualification.overrides' })
  if (r.verdict === 'PASS') check(true, 'qualification.resolveTies成功', `${overrides.length}条裁定`)
  return r.verdict === 'PASS'
}
async function generateKnockout(t, user, { manualSlots = true } = {}) {
  const standings = await loadStandings(t, user)
  let qualifiers = standings.filter((s) => s.qualified).map((s) => String(s.playerId))
  qualifiers = [...new Set(qualifiers)]
  const slotsN = t.shape === 'full14' ? 8 : 4
  if (qualifiers.length !== slotsN) {
    // 兜底：预览接口取默认晋级者
    const pv = await call('POST', `/api/v1/tournaments/${t.id}/knockout-preview`, { body: {}, user, action: 'knockout.preview' })
    log(`preview keys: ${JSON.stringify(Object.keys(pv.data || {}))}`)
    const pvSlots = pv.data?.slots || pv.data?.qualifiers || pv.data?.playerIds
    if (Array.isArray(pvSlots)) qualifiers = pvSlots.map(String)
  }
  check(qualifiers.length === slotsN, 'knockout.qualifierCount', String(qualifiers.length))
  if (manualSlots) {
    // 恶意探针：换人（集合不等）
    const nonQualifier = t.teams.map((x) => x.id).find((id) => !qualifiers.includes(id))
    if (nonQualifier) {
      const bad = [...qualifiers]; bad[0] = nonQualifier
      await call('POST', `/api/v1/tournaments/${t.id}/generate-knockout`, { body: { slots: bad }, user, expect: { kind: 'reject', status: 400 }, action: 'probe.knockout.slots换人', tier: 'probe' })
    }
    const r = await call('POST', `/api/v1/tournaments/${t.id}/generate-knockout`, { body: { slots: shuffle(qualifiers) }, user, action: 'knockout.generate.manual' })
    return r.verdict === 'PASS'
  }
  const r = await call('POST', `/api/v1/tournaments/${t.id}/generate-knockout`, { body: {}, user, action: 'knockout.generate.default' })
  return r.verdict === 'PASS'
}
async function loadBracket(t, user) {
  const r = await call('GET', `/api/v1/tournaments/${t.id}/bracket`, { user, action: 'bracket.load', tier: 'read' })
  registerMatchesFrom(r.data, t.id)
  return r.data?.matches || []
}
async function driveKnockout(t, user) {
  for (let pass = 0; pass < 12 && alive(); pass++) {
    const matches = await loadBracket(t, user)
    const ko = matches.filter((m) => m.stageType === 1)
    const ready = ko.filter((m) => m.status === 0 && m.leftPlayerId && m.rightPlayerId)
    if (!ready.length) break
    for (const m of ready) {
      if (!alive()) break
      await driveParent(t, user, m, { earlyStop: true })
    }
    const d = await call('GET', `/api/v1/tournaments/${t.id}`, { action: 'tournament.status', tier: 'read' })
    if (d.data?.status === 2) { log(`🏁 赛事 ${t.id} 全部完赛（status=2）`); return true }
  }
  const d = await call('GET', `/api/v1/tournaments/${t.id}`, { action: 'tournament.status', tier: 'read' })
  return d.data?.status === 2
}

// ---------------------------------------------------------------------------
// 冒烟探针（少量、确定性）
// ---------------------------------------------------------------------------
async function smokeProbesEarly(t, accounts) {
  const { creator, refs } = accounts
  // 一次性探针号错密码（仅 1 次，远低于 5 次锁定阈值）
  await call('POST', `/api/v1/tournaments/${t.id}/referee-auth`, { body: { password: '00000000' }, user: refs[4], expect: { kind: 'reject', status: 400, msg: '裁判密码错误' }, action: 'probe.auth.wrongPassword', tier: 'probe' })
  // 未完赛归档
  await call('PUT', `/api/v1/tournaments/${t.id}/archive`, { user: creator, expect: { kind: 'reject', status: 400, msg: '赛事尚未全部完赛' }, action: 'probe.archive.tooEarly', tier: 'probe' })
  // 小组未完赛生成淘汰
  await call('POST', `/api/v1/tournaments/${t.id}/generate-knockout`, { body: {}, user: refs[0], expect: { kind: 'reject', status: 400, msg: '小组赛尚未全部完赛' }, action: 'probe.knockout.tooEarly', tier: 'probe' })
}
async function smokeProbesOnParent(t, user, parent) {
  const rule = GROUP_RULE
  const lk = await lockMatch(t, user, parent.id)
  if (!lk.ok) return
  const token = lk.token
  const L = teamById(t, parent.leftPlayerId), R = teamById(t, parent.rightPlayerId)
  // 未布阵先开子场
  await startItem(t, user, parent.id, token, 'MS', { kind: 'reject', status: 400, msg: '请先保存团体赛布阵' }, 'probe')
  const good = buildLineup(t, parent.leftPlayerId, parent.rightPlayerId)
  // 缺项
  await saveLineup(t, user, parent.id, token, { items: good.items.filter((i) => i.itemCode !== 'XD') }, { kind: 'reject', status: 400, msg: '布阵缺失' }, 'probe.lineup.missingItem', 'probe')
  // 人数不符
  const badCount = structuredClone(good); badCount.items[0].leftMemberIds = [L.members[0].id, L.members[1].id]
  await saveLineup(t, user, parent.id, token, badCount, { kind: 'reject', status: 400, msg: '需要 1 人' }, 'probe.lineup.wrongCount', 'probe')
  // 项内重复
  const badDup = structuredClone(good); badDup.items[2].leftMemberIds = [L.members[0].id, L.members[0].id]
  await saveLineup(t, user, parent.id, token, badDup, { kind: 'reject', status: 400, msg: '不能重复选人' }, 'probe.lineup.dupMember', 'probe')
  // 外队队员
  const badForeign = structuredClone(good); badForeign.items[0].leftMemberIds = [R.members[0].id]
  await saveLineup(t, user, parent.id, token, badForeign, { kind: 'reject', status: 400, msg: '不属于本队' }, 'probe.lineup.foreignMember', 'probe')
  // 合法布阵
  const sv = await saveLineup(t, user, parent.id, token, good)
  check(sv.verdict === 'PASS', 'probe.lineup.validAfterRejects', sv.msg)
  // 异账号抢父锁
  const other = t.accounts.refs[2]
  await lockMatch(t, other, parent.id, { kind: 'lock', success: false })
  // 同账号第二设备顶锁
  const lk2 = await lockMatch(t, user, parent.id, { kind: 'lock', success: true, kicked: true })
  const token2 = lk2.token
  check(lk2.ok, 'probe.lock.sameAccountKicked', JSON.stringify(lk2.r.data || {}).slice(0, 150))
  // 旧 token 写必 403（用旧 token 开子场）
  await startItem(t, user, parent.id, token, 'MS', { kind: 'reject', status: 403, msg: '执裁会话已失效' }, 'probe')
  // 正常开 MS 子场（新 token）
  const sr = await startItem(t, user, parent.id, token2, 'MS')
  const childId = sr.data?.childMatchId
  if (childId) {
    const cl = await lockMatch(t, user, childId)
    // 错 token 完赛 → 403
    await finishMatch(t, user, childId, 'bogus_token', buildFinish(rule, 'left'), { kind: 'reject', status: 403, msg: '执裁会话已失效' }, 'probe.finish.wrongToken', 'probe')
    const fr = await finishMatch(t, user, childId, cl.token, buildFinish(rule, 'left'))
    check(fr.verdict === 'PASS', 'probe.child.finishValid', fr.msg)
    // 重复完赛 → 400（先于锁校验）
    await finishMatch(t, user, childId, cl.token, buildFinish(rule, 'left'), { kind: 'reject', status: 400, msg: '比赛已结束' }, 'probe.finish.double', 'probe')
  }
  // 其余四项强制 left → 3:0 时小组提前结算探针
  let leftWins = 1
  for (const def of ITEM_DEFS.slice(1)) {
    const s = await startItem(t, user, parent.id, token2, def.code)
    if (s.verdict !== 'PASS') continue
    const cid = s.data.childMatchId
    const cl = await lockMatch(t, user, cid)
    if (!cl.ok) continue
    const fr = await finishMatch(t, user, cid, cl.token, buildFinish(rule, 'left'))
    if (fr.verdict === 'PASS') leftWins++
    if (leftWins === 3 && def.code === 'MD') {
      // 小组 3:0 仍须全部完赛
      await call('PUT', `/api/v1/matches/${parent.id}/team-match/settle`, { user, lockToken: token2, expect: { kind: 'reject', status: 400, msg: '团体赛需全部子项完赛后才能结算' }, action: 'probe.settle.groupEarlyRejected', tier: 'probe' })
    }
  }
  const rec = await getRecord(parent.id, user)
  check(rec.data?.status === 2, 'probe.parent.groupAutoSettle', `status=${rec.data?.status}`)
  check(rec.data?.scoreDisplay === '5:0', 'probe.parent.scoreDisplay', rec.data?.scoreDisplay)
  await releaseMatch(t, user, parent.id, token2)
}
/** S4：同账号并发最后两子场完赛 → 父场恰好结算一次（小组 allFinished 路径） */
async function scenarioConcurrentLastTwo(t, user, parent) {
  const rule = GROUP_RULE
  const lk = await lockMatch(t, user, parent.id)
  if (!lk.ok) return
  const token = lk.token
  await saveLineup(t, user, parent.id, token, buildLineup(t, parent.leftPlayerId, parent.rightPlayerId))
  for (const def of ITEM_DEFS.slice(0, 3)) {
    const s = await startItem(t, user, parent.id, token, def.code)
    if (s.verdict !== 'PASS') continue
    const cl = await lockMatch(t, user, s.data.childMatchId)
    if (cl.ok) await finishMatch(t, user, s.data.childMatchId, cl.token, buildFinish(rule, 'left'))
  }
  // 剩余 WD/XD：先都开出、都上锁（同账号两子锁），再并发完赛
  const children = []
  for (const def of ITEM_DEFS.slice(3)) {
    const s = await startItem(t, user, parent.id, token, def.code)
    if (s.verdict !== 'PASS') continue
    const cl = await lockMatch(t, user, s.data.childMatchId)
    if (cl.ok) children.push({ id: s.data.childMatchId, token: cl.token })
  }
  check(children.length === 2, 'S4.两子场就绪', String(children.length))
  const results = await Promise.all(children.map((c) =>
    finishMatch(t, user, c.id, c.token, buildFinish(rule, chance(0.5) ? 'left' : 'right'), { kind: 'ok', tolerate: ['比赛已结束'] }, 'S4.concurrentFinish')))
  const no5xx = results.every((r) => r.verdict !== 'BUG_5XX' && r.verdict !== 'ERROR')
  check(no5xx, 'S4.零5xx', results.map((r) => r.verdict).join(','))
  const rec = await getRecord(parent.id, user)
  check(rec.data?.status === 2, 'S4.父场恰好结算', `status=${rec.data?.status}`)
  const w = rec.data?.leftGameWins, l = rec.data?.rightGameWins
  check(w + l === 5, 'S4.五项计数守恒', `${w}:${l}`)
  await releaseMatch(t, user, parent.id, token)
}
/** S5：淘汰场 2:2 时手动 settle ⇄ 第5子场 finish 并发 */
async function scenarioSettleRace(t, user, parent) {
  const rule = KO_RULE
  const lk = await lockMatch(t, user, parent.id)
  if (!lk.ok) return
  const token = lk.token
  await saveLineup(t, user, parent.id, token, buildLineup(t, parent.leftPlayerId, parent.rightPlayerId))
  const winners = ['left', 'left', 'right', 'right']
  for (let i = 0; i < 4; i++) {
    const s = await startItem(t, user, parent.id, token, ITEM_DEFS[i].code)
    if (s.verdict !== 'PASS') continue
    const cl = await lockMatch(t, user, s.data.childMatchId)
    if (cl.ok) await finishMatch(t, user, s.data.childMatchId, cl.token, buildFinish(rule, winners[i]))
  }
  const s5 = await startItem(t, user, parent.id, token, 'XD')
  if (s5.verdict !== 'PASS') { await releaseMatch(t, user, parent.id, token); return }
  const cl5 = await lockMatch(t, user, s5.data.childMatchId)
  const tolerate = ['团体赛需全部子项完赛后才能结算', '比赛已结束', '团体赛已结束']
  const [settleR, finishR] = await Promise.all([
    call('PUT', `/api/v1/matches/${parent.id}/team-match/settle`, { user, lockToken: token, expect: { kind: 'ok', tolerate }, action: 'S5.settleRace.settle' }),
    finishMatch(t, user, s5.data.childMatchId, cl5.token, buildFinish(rule, 'left'), { kind: 'ok', tolerate }, 'S5.settleRace.finish'),
  ])
  check(settleR.verdict !== 'BUG_5XX' && finishR.verdict !== 'BUG_5XX', 'S5.零5xx', `${settleR.verdict}/${finishR.verdict}`)
  const rec = await getRecord(parent.id, user)
  check(rec.data?.status === 2, 'S5.父场终态唯一', `status=${rec.data?.status}`)
  check(rec.data?.scoreDisplay === '3:2', 'S5.比分3:2', rec.data?.scoreDisplay)
  await releaseMatch(t, user, parent.id, token) // OBS-5：自动结算不清父锁，显式释放防租约回收依赖
}

// ---------------------------------------------------------------------------
// 深打模式（局内动作层：加分/撤销/换边/双打站位/局间继承/退赛/deuce-cap）
// + 排名逐字段 oracle（与 GroupStandingEngine 语义同构）
// ---------------------------------------------------------------------------
cfg.deepRatio = Number(args['deep-ratio'] ?? (PROFILE === 'full' ? 0.25 : 0))
cfg.oracle = args.oracle !== 'off' && PROFILE === 'full'
const oracleCache = new Map() // childId -> record（完赛后不可变，跨 oracle 复用）

function fmtRate(num, den) {
  if (den === 0) return num > 0 ? '999999.0000' : '0.0000'
  return (Math.round((num / den) * 10000) / 10000).toFixed(4)
}
/** 深打一个子场：逐拍事件+撤销+换边+双打站位(lineup_snapshot 锚点)+局间继承/换站位+退赛变体。返回胜方或 null */
async function deepChild(t, user, parent, childId, playerCount, rule) {
  const cl = await lockMatch(t, user, childId)
  if (!cl.ok) return null
  const token = cl.token
  const vo = await getTeamLineup(t, user, parent.id)
  const item = (vo?.items || []).find((i) => i.childMatchId === childId)
  const lm = (item?.leftMembers || []).map((m) => m.id)
  const rm = (item?.rightMembers || []).map((m) => m.id)
  const p = rule.pointsToWin, cap = rule.capPoint
  const doubles = playerCount === 2 && lm.length === 2 && rm.length === 2
  const games = []
  let seq = 0
  let batch = []
  let sidesSwapped = false
  let lAnchor = 0, rAnchor = 0
  // runtime 镜像前端 buildEventRuntime 关键字段（court=锚点模型，use-scoreboard-state.js:178-204）
  const runtime = (g, l, r) => ({
    leftScore: l, rightScore: r,
    leftGameWins: games.filter((x) => x.winnerSide === 'left').length,
    rightGameWins: games.filter((x) => x.winnerSide === 'right').length,
    currentGameNo: g, gameScores: games, serveSide: l >= r ? 'left' : 'right', sidesSwapped,
    retiredSide: '', matchEnded: false,
    ...(doubles ? { court: { leftAnchorIndex: lAnchor, rightAnchorIndex: rAnchor, leftMembers: lm, rightMembers: rm } } : {}),
  })
  const ev = (g, l, r, type, reason, extra = {}) => {
    seq++
    return { eventSeq: seq, eventType: type, gameNo: g, leftScore: l, rightScore: r, serveSide: l >= r ? 'left' : 'right', payloadJson: JSON.stringify({ reason, runtime: runtime(g, l, r), ...extra }) }
  }
  const flush = async (label = 'deep.events') => {
    if (!batch.length) return true
    const b = batch; batch = []
    const r = await sendEvents(t, user, childId, token, b, { kind: 'ok' }, label)
    return r.verdict === 'PASS'
  }
  // 双打开局站位（court_setup：锚点录入 + 交换场地变体）
  if (doubles) {
    lAnchor = rint(2); rAnchor = rint(2)
    if (chance(0.3)) sidesSwapped = !sidesSwapped
    batch.push(ev(1, 0, 0, 'lineup_snapshot', 'court_setup'))
    await flush('deep.placement.game1')
  }
  let matchWinner = null
  const wantRetire = chance(0.15)
  const deuceMode = chance(0.3)
  for (let g = 1; g <= 3 && !matchWinner; g++) {
    let l = 0, r = 0
    const history = []
    let retiredNow = false
    for (;;) {
      const over = ((l >= p || r >= p) && Math.abs(l - r) >= 2) || l === cap || r === cap
      if (over) break
      if (wantRetire && g === 2 && l + r >= 8 && l !== r) {
        const leader = l > r ? 'left' : 'right'
        if (!games.length || games[0].winnerSide === leader) { retiredNow = true; break }
      }
      let who
      if (deuceMode && l >= p - 1 && r < p - 1) who = 'left'
      else if (deuceMode && r >= p - 1 && l < p - 1) who = 'right'
      else who = chance(0.5) ? 'left' : 'right'
      history.push({ l, r })
      if (who === 'left') l++; else r++
      batch.push(ev(g, l, r, 'score_snapshot', 'score'))
      if (batch.length >= 5) await flush()
      // 撤销变体：单步/深撤销 1~3 拍（undo 事件 + revertToSeq）
      if (chance(0.08) && history.length > 1) {
        const depth = 1 + rint(Math.min(3, history.length - 1))
        let snap = null
        for (let k = 0; k < depth; k++) snap = history.pop()
        l = snap.l; r = snap.r
        batch.push(ev(g, l, r, 'score_snapshot', 'undo', { revertToSeq: Math.max(1, seq - depth) }))
        await flush('deep.undo')
      }
      // 局中换边：manual 随机演练 / 决胜局 8 分技术换边
      if (chance(0.04) || (g === 3 && l + r === 8)) {
        await flush()
        sidesSwapped = !sidesSwapped
        batch.push(ev(g, l, r, 'side_switch', g === 3 && l + r === 8 ? 'deciding_technical' : 'manual'))
        await flush('deep.sideSwitch')
      }
      // 双打站位纠错（court_swap：交换某侧锚点，比分有效）
      if (doubles && chance(0.03)) {
        await flush()
        if (chance(0.5)) lAnchor = 1 - lAnchor; else rAnchor = 1 - rAnchor
        batch.push(ev(g, l, r, 'lineup_snapshot', 'court_swap'))
        await flush('deep.courtSwap')
      }
    }
    await flush()
    const gw = l > r ? 'left' : 'right'
    games.push({ gameNo: g, leftScore: l, rightScore: r, winnerSide: gw })
    if (retiredNow) {
      const w = gw
      batch.push(ev(g, l, r, 'score_snapshot', 'retire', { retiredSide: w === 'left' ? 'right' : 'left' }))
      await flush('deep.retireEvent')
      const req = { winnerSide: w, leftScore: w === 'left' ? 2 : 0, rightScore: w === 'right' ? 2 : 0, leftGameWins: w === 'left' ? 2 : 0, rightGameWins: w === 'right' ? 2 : 0, retiredSide: w === 'left' ? 'right' : 'left', gameScores: games }
      const fr = await finishMatch(t, user, childId, token, req, { kind: 'ok' }, 'deep.finish.retire')
      if (fr.verdict !== 'PASS') { await releaseMatch(t, user, childId, token); return null }
      await verifyChildRecord(t, user, childId, req)
      return w
    }
    const wCount = games.filter((x) => x.winnerSide === 'left').length
    if (wCount === 2 || games.length - wCount === 2) matchWinner = wCount === 2 ? 'left' : 'right'
    else if (g < 3) {
      // 局间换边（between_games，换/不换变体）
      if (chance(0.6)) {
        sidesSwapped = !sidesSwapped
        batch.push(ev(g + 1, 0, 0, 'side_switch', 'between_games'))
        await flush('deep.betweenGamesSwitch')
      }
      // 双打次局站位（court_setup：继承锚点/换站位变体）
      if (doubles) {
        const inherit = chance(0.5)
        if (!inherit) { lAnchor = 1 - lAnchor; rAnchor = 1 - rAnchor }
        batch.push(ev(g + 1, 0, 0, 'lineup_snapshot', 'court_setup'))
        await flush(`deep.placement.game${g + 1}${inherit ? '.inherit' : '.swap'}`)
      }
    }
  }
  if (!matchWinner) { await releaseMatch(t, user, childId, token); return null }
  const lw = games.filter((x) => x.winnerSide === 'left').length
  const rw = games.length - lw
  const req = { winnerSide: matchWinner, leftScore: lw, rightScore: rw, leftGameWins: lw, rightGameWins: rw, gameScores: games }
  const fr = await finishMatch(t, user, childId, token, req, { kind: 'ok' }, 'deep.finish')
  if (fr.verdict !== 'PASS') { await releaseMatch(t, user, childId, token); return null }
  await verifyChildRecord(t, user, childId, req)
  // 完赛后写事件必拒（events 是锁校验先于状态校验 → 锁已清 → 403，与 finish 的 400 优先口径不同）
  await sendEvents(t, user, childId, token, [ev(1, 0, 0, 'score_snapshot', 'score')], { kind: 'reject', status: 403, msg: '执裁会话已失效' }, 'deep.postFinishEventRejected')
  return matchWinner
}
async function verifyChildRecord(t, user, childId, req) {
  const rec = await getRecord(childId, user)
  const d = rec.data
  check(d?.status === 2, 'deep.record.status2', `status=${d?.status}`)
  check(d?.winnerSide === req.winnerSide, 'deep.record.winnerSide', `got=${d?.winnerSide} want=${req.winnerSide}`)
  check(JSON.stringify(d?.gameScores || []) === JSON.stringify(req.gameScores), 'deep.record.gameScores回显一致', `got=${JSON.stringify(d?.gameScores || []).slice(0, 120)}`)
  if (req.retiredSide) check(d?.retiredSide === req.retiredSide, 'deep.record.retiredSide', `got=${d?.retiredSide}`)
}
/** 排名逐字段 oracle：独立重算 vs group-standings VO（enrich/DELETE_ALL/rate 口径同构 GroupStandingEngine） */
async function standingsOracle(t, user) {
  if (!cfg.oracle) return
  const g = await call('GET', `/api/v1/tournaments/${t.id}/groups`, { user, action: 'oracle.groups', tier: 'read' })
  const st = await call('GET', `/api/v1/tournaments/${t.id}/group-standings`, { user, action: 'oracle.standings', tier: 'read' })
  const voGroups = st.data?.groups || []
  for (const grp of g.data?.groups || []) {
    const parents = (grp.matches || []).filter((m) => m.stageType === 0)
    const players = grp.players || []
    const stats = new Map()
    for (const pl of players) stats.set(String(pl.id || pl.playerId), { matchWins: 0, matchLosses: 0, teamItemWins: 0, teamItemLosses: 0, gameWins: 0, gameLosses: 0, pointsFor: 0, pointsAgainst: 0 })
    const withdrawn = new Set()
    for (const m of parents) {
      if (m.retiredSide === 'left') withdrawn.add(String(m.leftPlayerId))
      else if (m.retiredSide === 'right') withdrawn.add(String(m.rightPlayerId))
    }
    const h2h = new Map()
    for (const m of parents) {
      if (!m.winnerId || (m.status !== 2 && m.status !== 3)) continue
      const lid = String(m.leftPlayerId), rid = String(m.rightPlayerId)
      if (withdrawn.has(lid) || withdrawn.has(rid)) continue
      const L = stats.get(lid), R = stats.get(rid)
      if (!L || !R) continue
      const leftWon = String(m.winnerId) === lid
      if (leftWon) { L.matchWins++; R.matchLosses++ } else { R.matchWins++; L.matchLosses++ }
      L.teamItemWins += m.leftGameWins || 0; L.teamItemLosses += m.rightGameWins || 0
      R.teamItemWins += m.rightGameWins || 0; R.teamItemLosses += m.leftGameWins || 0
      const vo = await getTeamLineup(t, user, m.id)
      for (const it of vo?.items || []) {
        if (!it.childMatchId) continue
        let rec = oracleCache.get(it.childMatchId)
        if (!rec) { const rr = await getRecord(it.childMatchId, user); rec = rr.data; if (rec) oracleCache.set(it.childMatchId, rec) }
        for (const gs of rec?.gameScores || []) {
          const ls = gs.leftScore || 0, rs = gs.rightScore || 0
          if (ls > rs) { L.gameWins++; R.gameLosses++ } else if (rs > ls) { R.gameWins++; L.gameLosses++ }
          L.pointsFor += ls; L.pointsAgainst += rs; R.pointsFor += rs; R.pointsAgainst += ls
        }
      }
      const key = [lid, rid].sort().join('|')
      const cur = h2h.get(key) || 0
      h2h.set(key, cur + (leftWon ? (lid < rid ? 1 : -1) : (lid < rid ? -1 : 1)))
    }
    const voGrp = voGroups.find((x) => x.groupNo === grp.groupNo)
    const standings = voGrp?.standings || []
    // 门控（deepval2 调查裁定）：引擎 markRanksAndTies 对 0 完赛组有意早退（GroupStandingEngine:556「未开打不裁定」），
    // 终态断言（并列块/出线数/tieUnresolved 边界）只在小组全部完赛时执行；字段统计核算始终执行（中间态也正确）。
    const finishedCount = parents.filter((m) => m.status === 2 || m.status === 3).length
    const groupComplete = parents.length > 0 && finishedCount === parents.length
    for (const w of withdrawn) check(!standings.some((s) => String(s.playerId) === w), 'oracle.DELETE_ALL队伍整体移除', w)
    for (const s of standings) {
      const pid = String(s.playerId)
      if (withdrawn.has(pid)) continue
      const e = stats.get(pid)
      if (!e) { check(false, 'oracle.排名表含未知选手', pid); continue }
      const want = {
        matchWins: e.matchWins, matchLosses: e.matchLosses,
        teamItemWins: e.teamItemWins, teamItemLosses: e.teamItemLosses, teamItemNetWins: e.teamItemWins - e.teamItemLosses,
        gameWins: e.gameWins, gameLosses: e.gameLosses, netGames: e.gameWins - e.gameLosses,
        pointsFor: e.pointsFor, pointsAgainst: e.pointsAgainst, netPoints: e.pointsFor - e.pointsAgainst,
        matchPoints: 0,
      }
      for (const [k, v] of Object.entries(want)) check(s[k] === v, `oracle.${k}`, `${s.playerName} got=${s[k]} want=${v}`)
      check(s.matchWinRate === fmtRate(e.matchWins, e.matchLosses), 'oracle.matchWinRate', `${s.playerName} got=${s.matchWinRate} want=${fmtRate(e.matchWins, e.matchLosses)}`)
      check(s.teamItemWinRate === fmtRate(e.teamItemWins, e.teamItemLosses), 'oracle.teamItemWinRate', `${s.playerName} got=${s.teamItemWinRate}`)
      check(s.gameWinRate === fmtRate(e.gameWins, e.gameLosses), 'oracle.gameWinRate', `${s.playerName} got=${s.gameWinRate}`)
      check(s.pointWinRate === fmtRate(e.pointsFor, e.pointsAgainst), 'oracle.pointWinRate', `${s.playerName} got=${s.pointWinRate}`)
    }
    // 排序一致性：matchWins 降序；同胜场块内按 (h2h 两人块) / itemNet→netGames→netPoints 链
    for (let i = 0; i + 1 < standings.length; i++) {
      check(standings[i].matchWins >= standings[i + 1].matchWins, 'oracle.排序主准则matchWins降序', `${standings[i].matchWins}<${standings[i + 1].matchWins}`)
    }
    const blocks = new Map()
    for (const s of standings) { const k = s.matchWins; if (!blocks.has(k)) blocks.set(k, []); blocks.get(k).push(s) }
    if (groupComplete) for (const [, block] of blocks) {
      if (block.length < 2) continue
      const keyOf = (s) => { const e = stats.get(String(s.playerId)) || {}; return [e.teamItemWins - e.teamItemLosses, e.gameWins - e.gameLosses, e.pointsFor - e.pointsAgainst] }
      const ids = block.map((s) => String(s.playerId))
      // ≥3 队块：复刻引擎 resolveMultiHeadToHead 块内小表（r2 审查 §d 修正；miniCriteria=[MATCH_WINS,ITEM_NET,NET_GAMES,POINT_WIN_RATE]）
      if (block.length >= 3) {
        const mini = new Map(ids.map((id) => [id, { mw: 0, itemW: 0, itemL: 0, gameW: 0, gameL: 0, pf: 0, pa: 0 }]))
        for (const m of parents) {
          if (!m.winnerId || (m.status !== 2 && m.status !== 3)) continue
          const lid = String(m.leftPlayerId), rid = String(m.rightPlayerId)
          if (!mini.has(lid) || !mini.has(rid)) continue
          const L = mini.get(lid), R = mini.get(rid)
          if (String(m.winnerId) === lid) L.mw++; else R.mw++
          L.itemW += m.leftGameWins || 0; L.itemL += m.rightGameWins || 0
          R.itemW += m.rightGameWins || 0; R.itemL += m.leftGameWins || 0
          const vo = await getTeamLineup(t, user, m.id)
          for (const it of vo?.items || []) {
            if (!it.childMatchId) continue
            let rec = oracleCache.get(it.childMatchId)
            if (!rec) { const rr = await getRecord(it.childMatchId, user); rec = rr.data; if (rec) oracleCache.set(it.childMatchId, rec) }
            for (const gs of rec?.gameScores || []) {
              const ls = gs.leftScore || 0, rs = gs.rightScore || 0
              if (ls > rs) { L.gameW++; R.gameL++ } else if (rs > ls) { R.gameW++; L.gameL++ }
              L.pf += ls; L.pa += rs; R.pf += rs; R.pa += ls
            }
          }
        }
        const criteria = [(x) => x.mw, (x) => x.itemW - x.itemL, (x) => x.gameW - x.gameL, (x) => parseFloat(fmtRate(x.pf, x.pa))]
        let sub = [ids]
        let split = false
        for (const cf of criteria) {
          const next = []
          for (const sb of sub) {
            if (sb.length === 1) { next.push(sb); continue }
            const sorted = [...sb].sort((a, b) => cf(mini.get(b)) - cf(mini.get(a)))
            let cur = [sorted[0]]
            for (let i = 1; i < sorted.length; i++) {
              if (cf(mini.get(sorted[i])) === cf(mini.get(sorted[i - 1]))) cur.push(sorted[i])
              else { next.push(cur); cur = [sorted[i]] }
            }
            next.push(cur)
          }
          if (next.length > sub.length) split = true
          sub = next
          if (sub.every((sb) => sb.length === 1)) break
        }
        if (split) {
          // 期望序：子块间按小表；未拆尽子块内部先 pair-H2H 再全局链（引擎 !splitOccurred 交还全局准则语义）
          const expected = []
          for (const sb of sub) {
            if (sb.length === 1) { expected.push(sb[0]); continue }
            if (sb.length === 2) {
              const pair = [...sb].sort()
              const bal = h2h.get(pair.join('|')) || 0
              if (bal !== 0) { expected.push(bal > 0 ? pair[0] : pair[1], bal > 0 ? pair[1] : pair[0]); continue }
            }
            const byKey = [...sb].sort((a, b) => { const ka = keyOf({ playerId: a }), kb = keyOf({ playerId: b }); return (kb[0] - ka[0]) || (kb[1] - ka[1]) || (kb[2] - ka[2]) })
            expected.push(...byKey)
          }
          check(JSON.stringify(expected) === JSON.stringify(ids), 'oracle.并列块H2H小表序', `expected=${JSON.stringify(expected)} actual=${JSON.stringify(ids)}`)
          continue
        }
        // 小表完全无拆分 → 引擎回退全局标量链，落下方 chainOk/allEqual 分支
      }
      if (block.length === 2) {
        const pair = [...ids].sort()
        const bal = h2h.get(pair.join('|')) || 0
        if (bal !== 0) {
          const expectFirst = bal > 0 ? pair[0] : pair[1]
          check(String(block[0].playerId) === expectFirst, 'oracle.两人并列H2H优先', `bal=${bal} first=${block[0].playerId}`)
          continue
        }
      }
      const keys = block.map(keyOf)
      const sorted = [...keys].sort((a, b) => (b[0] - a[0]) || (b[1] - a[1]) || (b[2] - a[2]))
      const chainOk = keys.every((k, i) => k[0] === sorted[i][0] && k[1] === sorted[i][1] && k[2] === sorted[i][2])
      const allEqual = keys.every((k) => k[0] === keys[0][0] && k[1] === keys[0][1] && k[2] === keys[0][2])
      check(chainOk || allEqual, 'oracle.并列块优先链排序', JSON.stringify(keys))
      if (allEqual) {
        const ranks = block.map((s) => s.rank)
        const crosses = ranks.some((r) => r <= 2) && ranks.some((r) => r > 2)
        if (crosses) check(block.every((s) => s.tieUnresolved), 'oracle.跨出线边界并列标tieUnresolved', JSON.stringify(ranks))
      }
    }
    if (groupComplete && !standings.some((s) => s.tieUnresolved)) {
      check(standings.filter((s) => s.qualified).length === 2, 'oracle.无并列时出线数=2', String(standings.filter((s) => s.qualified).length))
    }
  }
}

// ---------------------------------------------------------------------------
// 清理 / 汇总 / 金丝雀
// ---------------------------------------------------------------------------
async function archiveTournament(t, user) {
  const d = await call('GET', `/api/v1/tournaments/${t.id}`, { user, action: 'tournament.status', tier: 'read' })
  if (d.data?.archived) return true
  if (d.data?.status !== 2) {
    // 未完赛：把剩余父场用退赛快速完赛后再归档
    log(`⚠️ 赛事 ${t.id} 未完赛（status=${d.data?.status}），清理前驱动退赛完赛`)
    await forceFinishRemaining(t, user)
  }
  const r = await call('PUT', `/api/v1/tournaments/${t.id}/archive`, { user, action: 'tournament.archive' })
  return r.verdict === 'PASS'
}
async function retireDriveParent(t, user, p) {
  // 清理期可能撞上运行期残留活跃锁（ticker 已停）：等 80s 租约过期重试一次；observed 期望避免噪音 BUG
  let lk = await lockMatch(t, user, p.id, { kind: 'observed' })
  if (lk.r.data?.success !== true) {
    log(`清理锁失败 ${p.id}，等 80s 租约过期重试`)
    await sleep(80_000)
    lk = await lockMatch(t, user, p.id, { kind: 'observed' })
  }
  if (lk.r.data?.success !== true) return
  await saveLineup(t, user, p.id, lk.token, buildLineup(t, p.leftPlayerId, p.rightPlayerId), { kind: 'ok', tolerate: ['单项已开始'] })
  const rule = ruleForParent(p)
  for (const def of ITEM_DEFS) {
    const s = await startItem(t, user, p.id, lk.token, def.code, { kind: 'ok', tolerate: ['团体赛已结束'] })
    if (s.verdict !== 'PASS' || !s.data?.childMatchId) continue
    const cl = await lockMatch(t, user, s.data.childMatchId)
    if (!cl.ok) continue
    await finishMatch(t, user, s.data.childMatchId, cl.token, buildFinish(rule, 'left', 'retire'), { kind: 'ok', tolerate: ['比赛已结束'] })
  }
  await call('PUT', `/api/v1/matches/${p.id}/team-match/settle`, { user, lockToken: lk.token, expect: { kind: 'ok', tolerate: ['比赛已结束', '团体赛已结束'] }, action: 'cleanup.settle' })
  activeLocks.delete(String(p.id))
  await releaseMatch(t, user, p.id, lk.token)
}
async function forceFinishRemaining(t, user) {
  const g = await call('GET', `/api/v1/tournaments/${t.id}/groups`, { user, action: 'groups.load', tier: 'read' })
  registerMatchesFrom(g.data, t.id)
  const parents = []
  const walk = (o) => {
    if (!o || typeof o !== 'object') return
    if (Array.isArray(o)) { o.forEach(walk); return }
    if (o.id && o.stageType !== undefined && o.stageType !== 2 && o.status !== undefined) parents.push(o)
    Object.values(o).forEach((v) => v && typeof v === 'object' && walk(v))
  }
  walk(g.data)
  const b = await loadBracket(t, user).catch(() => [])
  for (const m of b) if (m.stageType === 1) parents.push(m)
  for (const p of parents) {
    if (p.status === 2 || p.status === 3) continue
    if (!p.leftPlayerId || !p.rightPlayerId) continue
    await retireDriveParent(t, user, p)
  }
  // 熔断可能发生在淘汰生成之前：补「裁定并列→生成→退赛驱动淘汰（含三四名）」链，保证可归档
  const d = await call('GET', `/api/v1/tournaments/${t.id}`, { user, action: 'tournament.status', tier: 'read' })
  if (d.data?.status !== 2 && !d.data?.divisions?.[0]?.knockoutGenerated) {
    const standings = await loadStandings(t, user)
    if (standings.some((s) => s.tieUnresolved)) await resolveTies(t, user, standings)
    await call('POST', `/api/v1/tournaments/${t.id}/generate-knockout`, { body: {}, user, expect: { kind: 'ok', tolerate: ['小组赛尚未全部完赛', '淘汰赛已生成'] }, action: 'cleanup.generate' })
    for (let pass = 0; pass < 6; pass++) {
      const b2 = await loadBracket(t, user).catch(() => [])
      const ready = b2.filter((m) => m.stageType === 1 && m.status === 0 && m.leftPlayerId && m.rightPlayerId)
      if (!ready.length) break
      for (const p of ready) await retireDriveParent(t, user, p)
    }
  }
}
let canaryBaseline = null
async function canary(first = false) {
  try {
    const res = await fetch(`${cfg.base}/api/v1/tournaments/${REAL_TOURNAMENT}`, { signal: AbortSignal.timeout(15_000) })
    const j = await res.json()
    const d = j?.data
    const snap = { status: d?.status, archived: d?.archived, ko: d?.divisions?.[0]?.knockoutGenerated }
    if (first) { canaryBaseline = snap; log(`🐤 金丝雀基线：${JSON.stringify(snap)}`); return true }
    const same = JSON.stringify(snap) === JSON.stringify(canaryBaseline)
    if (!same) { breaker.canaryFails++; log(`🐤 金丝雀变化：${JSON.stringify(canaryBaseline)} → ${JSON.stringify(snap)}`); if (breaker.canaryFails >= 2) triggerAbort('正式赛金丝雀连续变化/异常') }
    else breaker.canaryFails = 0
    return true
  } catch (e) {
    breaker.canaryFails++
    log(`🐤 金丝雀异常：${e.message}`)
    if (breaker.canaryFails >= 2) triggerAbort('正式赛金丝雀连续 2 次超时/异常')
    return false
  }
}
function writeSummary() {
  const summary = {
    runId: cfg.runId, profile: cfg.profile, base: cfg.base, seed: cfg.seed,
    startedAt: summaryStarted, finishedAt: new Date().toISOString(),
    durationSec: Math.round((Date.now() - summaryStartedMs) / 1000),
    params: cfg, stats, breaker: { events: breaker.events, canaryFails: breaker.canaryFails },
    aborted, abortReason,
    tournaments: world.map((t) => ({ id: t.id, shape: t.shape, seq: t.seq })),
    probeResults,
  }
  fs.writeFileSync(path.join(cfg.outDir, 'summary.json'), JSON.stringify(summary, null, 2))
  fs.writeFileSync(path.join(cfg.outDir, 'coverage.json'), JSON.stringify(coverage, null, 2))
  fs.writeFileSync(path.join(cfg.outDir, 'tournaments.json'), JSON.stringify(world.map((t) => ({ id: t.id, name: `${NAME_PREFIX}${cfg.runId}_${t.seq}`, shape: t.shape })), null, 2))
}
const summaryStarted = new Date().toISOString()
const summaryStartedMs = Date.now()

// ---------------------------------------------------------------------------
// 主流程
// ---------------------------------------------------------------------------
const world = []
async function main() {
  log(`🏸 chaos-xs-2026 启动 profile=${cfg.profile} base=${cfg.base} runId=${cfg.runId} seed=${cfg.seed}`)
  log(`输出目录：${cfg.outDir}`)
  if (cfg.base.includes('api.eunomia.cc')) log('⚠️ 生产环境：写令牌桶 ' + cfg.writePerMin + '/min，熔断+金丝雀已启用')
  await canary(true)
  const accounts = await setupAccounts()
  startHeartbeatTicker()
  const heartbeat = setInterval(() => {
    log(`💓 actions=${stats.actions} verdicts=${JSON.stringify(stats.byVerdict)} probes=${stats.probes} 剩余=${Math.max(0, Math.round((stopAt - Date.now()) / 60000))}min`)
    writeSummary()
  }, 30_000)
  const canaryTimer = setInterval(() => { canary() }, 60_000)
  try {
    if (cfg.profile === 'smoke') await runSmoke(accounts)
    else await runFull(accounts)
  } catch (e) {
    log(`💥 主流程异常：${e.stack || e}`)
    triggerAbort(`主流程异常：${e.message}`)
  } finally {
    clearInterval(heartbeat); clearInterval(canaryTimer)
    if (heartbeatTimer) { clearInterval(heartbeatTimer); heartbeatTimer = null }
    cleanupMode = true
    if (cfg.cleanup !== 'none') {
      for (const t of world) {
        try { await archiveTournament(t, accounts.creator) } catch (e) { log(`清理异常 ${t.id}: ${e.message}`) }
      }
    }
    await canary()
    writeSummary()
    log(`🏁 结束：actions=${stats.actions} verdicts=${JSON.stringify(stats.byVerdict)} aborted=${aborted} ${abortReason}`)
    log(`产物：${cfg.outDir}`)
  }
}
async function runSmoke(accounts) {
  const { creator, refs } = accounts
  const t = await createTournament(accounts, 'full14', 1)
  world.push(t)
  await ensureGrant(t, refs[0], 'ADMIN')
  await ensureGrant(t, refs[1], 'SCORER')
  await ensureGrant(t, refs[2], 'SCORER')
  await ensureGrant(t, refs[3], 'SCORER')
  const scorer = refs[1]
  await smokeProbesEarly(t, accounts)
  // 第一场父场：探针密集场（布阵探针/锁探针/子场探针/小组提前结算拒绝）
  const groups = t.groupsData?.groups || []
  const allParents = groups.flatMap((g) => g.matches || [])
  check(allParents.length === 18, 'smoke.小组18场', String(allParents.length))
  await smokeProbesOnParent(t, scorer, allParents[0])
  // S4 并发恰好一次结算（第二场）
  await scenarioConcurrentLastTwo(t, scorer, allParents[1])
  // 其余小组场
  for (const p of allParents.slice(2)) {
    if (!alive()) break
    await driveParent(t, scorer, p, {})
  }
  // 排名 / 并列裁定
  let standings = await loadStandings(t, creator)
  const hasTie = standings.some((s) => s.tieUnresolved)
  log(`小组排名：${standings.length} 行，未决并列=${hasTie}`)
  if (hasTie) {
    // 探针：覆盖不全的裁定（只交一条）
    const tied = standings.find((s) => s.tieUnresolved)
    await call('PUT', `/api/v1/tournaments/${t.id}/qualification-overrides`, { body: { overrides: [{ groupNo: tied.groupNo, rankSlot: 1, playerId: tied.playerId }] }, user: creator, expect: { kind: 'reject', status: 400 }, action: 'probe.overrides.incomplete', tier: 'probe' })
    const ok = await resolveTies(t, creator, standings)
    check(ok, 'smoke.并列裁定成功')
    standings = await loadStandings(t, creator)
  }
  // 生成淘汰（手动排签 + 换人探针）
  const gen = await generateKnockout(t, refs[0], { manualSlots: true })
  check(gen, 'smoke.手动排签生成淘汰')
  // draw-slots 重排探针：重排→锁首场→再重排必拒（痕迹含 lock_*）
  const bracket0 = await loadBracket(t, creator)
  const r1 = bracket0.filter((m) => m.stageType === 1 && m.roundNum === 1).sort((a, b) => a.matchIndex - b.matchIndex)
  const slotOrder = r1.flatMap((m) => [m.leftPlayerId, m.rightPlayerId])
  if (slotOrder.length === 8) {
    const swapped = [...slotOrder];[swapped[0], swapped[2]] = [swapped[2], swapped[0]]
    const dr = await call('PUT', `/api/v1/tournaments/${t.id}/divisions/${t.divisionId}/draw-slots`, { body: { knockoutSlotOrder: swapped }, user: creator, action: 'probe.drawSlots.reorder' })
    check(dr.verdict === 'PASS', 'probe.drawSlots.reorderOk', dr.msg)
    const lk = await lockMatch(t, scorer, r1[0].id)
    if (lk.ok) {
      await call('PUT', `/api/v1/tournaments/${t.id}/divisions/${t.divisionId}/draw-slots`, { body: { knockoutSlotOrder: slotOrder }, user: creator, expect: { kind: 'reject', status: 400 }, action: 'probe.drawSlots.afterLockTrace', tier: 'probe' })
      await releaseMatch(t, scorer, r1[0].id, lk.token)
    }
  }
  // 淘汰赛驱动（含 S5 settle 竞态场：第一场 QF）
  const bracket1 = await loadBracket(t, scorer)
  const qf = bracket1.filter((m) => m.stageType === 1 && m.roundNum === 1 && m.status === 0 && m.leftPlayerId && m.rightPlayerId)
  if (qf.length) await scenarioSettleRace(t, scorer, qf[0])
  const finished = await driveKnockout(t, scorer)
  check(finished, 'smoke.赛事全完赛status2')
  // 归档后写探针
  const arch = await call('PUT', `/api/v1/tournaments/${t.id}/archive`, { user: creator, action: 'tournament.archive' })
  check(arch.verdict === 'PASS', 'smoke.归档成功', arch.msg)
  const anyMatch = allParents[0].id
  await call('POST', `/api/v1/matches/${anyMatch}/lock`, { body: { lockToken: newToken(scorer) }, user: scorer, expect: { kind: 'reject', status: 409 }, action: 'probe.archive.writeRejected', tier: 'probe' })
}
async function runFull(accounts) {
  log('full 剖面：世界构建 + 场景轮转（每赛事 3 场景 + 完赛驱动 + 归档竞态收尾）')
  const shapes = []
  for (let i = 0; i < cfg.tournaments; i++) shapes.push(args.shape ? cfg.shape : (i % 3 === 2 ? 'mini6' : 'full14'))
  for (let i = 0; i < shapes.length; i++) {
    if (!alive()) break
    const t = await createTournament(accounts, shapes[i], i + 1)
    world.push(t)
    await ensureGrant(t, accounts.refs[0], 'ADMIN')
    await ensureGrant(t, accounts.refs[1], 'SCORER')
    await ensureGrant(t, accounts.refs[2], 'SCORER')
    await ensureGrant(t, accounts.refs[3], 'SCORER')
  }
  const pool = Object.keys(SCENARIOS).filter((n) => n !== 'scenarioArchiveRace')
  if (cfg.scenario && !SCENARIOS[cfg.scenario]) {
    log(`未知场景 ${cfg.scenario}，可用：${Object.keys(SCENARIOS).join(', ')}`)
    process.exit(1)
  }
  let round = Number(args['scenario-offset'] || 0) // 跨轮场景偏移：避免每轮都从 pool[0] 重复覆盖前几个场景
  for (const t of world) {
    if (!alive()) break
    const names = cfg.scenario ? [cfg.scenario] : [pool[round % pool.length], pool[(round + 1) % pool.length], pool[(round + 2) % pool.length]]
    round += 3
    for (const name of names) {
      if (!alive()) break
      log(`▶ 场景 ${name} @ 赛事 ${t.id}`)
      try { await SCENARIOS[name](t, accounts) } catch (e) { log(`场景异常 ${name}: ${e.stack || e}`) }
    }
    if (!alive()) break
    if (!cfg.scenario || cfg.scenario === 'scenarioArchiveRace') {
      await driveTournamentToFinish(t, accounts)
      log(`▶ 场景 scenarioArchiveRace @ 赛事 ${t.id}`)
      try { await SCENARIOS.scenarioArchiveRace(t, accounts) } catch (e) { log(`场景异常 archiveRace: ${e.stack || e}`) }
    }
  }
}
async function driveTournamentToFinish(t, accounts) {
  const scorer = accounts.refs[1]
  const g = await call('GET', `/api/v1/tournaments/${t.id}/groups`, { action: 'groups.load', tier: 'read' })
  registerMatchesFrom(g.data, t.id)
  const parents = (g.data?.groups || []).flatMap((x) => x.matches || [])
  for (const p of parents) {
    if (!alive()) break
    if (p.status === 2 || p.status === 3) continue
    await driveParent(t, scorer, p, {})
  }
  let standings = await loadStandings(t, accounts.creator)
  if (standings.some((s) => s.tieUnresolved)) await resolveTies(t, accounts.creator, standings)
  const d = await call('GET', `/api/v1/tournaments/${t.id}`, { action: 'tournament.status', tier: 'read' })
  if (!d.data?.divisions?.[0]?.knockoutGenerated) await generateKnockout(t, accounts.refs[0], { manualSlots: false })
  await driveKnockout(t, scorer)
}

// ---------------------------------------------------------------------------
// 场景辅助
// ---------------------------------------------------------------------------
async function getTeamLineup(t, user, parentId) {
  const r = await call('GET', `/api/v1/matches/${parentId}/team-lineup`, { user, action: 'team.lineup.load', tier: 'read' })
  return r.data
}
/** 用已保存布阵把父场剩余子项打完（不重新布阵）；淘汰可 3 胜提前 settle */
async function completeParent(t, user, parent, token, opts = {}) {
  const vo = await getTeamLineup(t, user, parent.id)
  const items = vo?.items || []
  const rule = ruleForParent(parent)
  let lw = 0, rw = 0
  for (const it of shuffle(items)) {
    if (it.status === 2) { if (it.winnerSide === 'left') lw++; else if (it.winnerSide === 'right') rw++; continue }
    let childId = it.childMatchId
    if (!childId) {
      const s = await startItem(t, user, parent.id, token, it.itemCode, { kind: 'ok', tolerate: ['团体赛已结束'] })
      if (s.verdict !== 'PASS' || !s.data?.childMatchId) continue
      childId = s.data.childMatchId
    }
    let winner = null
    if (!opts.forceWinner && cfg.deepRatio > 0 && chance(cfg.deepRatio)) {
      winner = await deepChild(t, user, parent, childId, it.playerCount || 1, rule)
    }
    if (!winner) {
      const cl = await lockMatch(t, user, childId)
      if (!cl.ok) continue
      winner = opts.forceWinner || (chance(0.5) ? 'left' : 'right')
      const fr = await finishMatch(t, user, childId, cl.token, buildFinish(rule, winner), { kind: 'ok', tolerate: ['比赛已结束'] })
      if (fr.verdict !== 'PASS') continue
    }
    if (winner === 'left') lw++; else rw++
    if (parent.stageType === 1 && opts.earlyStop !== false && (lw >= 3 || rw >= 3)) {
      const st = await call('PUT', `/api/v1/matches/${parent.id}/team-match/settle`, { user, lockToken: token, expect: { kind: 'ok', tolerate: ['团体赛已结束', '比赛已结束'] }, action: 'team.settle.early' })
      if (st.verdict === 'PASS') activeLocks.delete(String(parent.id))
      break
    }
  }
  const rec = await getRecord(parent.id, user)
  return rec.data
}
async function freshGroupParent(t) {
  const g = await call('GET', `/api/v1/tournaments/${t.id}/groups`, { action: 'groups.load', tier: 'read' })
  registerMatchesFrom(g.data, t.id)
  return (g.data?.groups || []).flatMap((x) => x.matches || []).find((m) => m.status === 0 && m.leftPlayerId && m.rightPlayerId) || null
}
async function lockStatus(t, user, matchId, token) {
  return call('GET', `/api/v1/matches/${matchId}/lock-status`, { user, lockToken: token, action: 'match.lockStatus', tier: 'read' })
}
async function restartMatch(t, user, matchId, token, expect = { kind: 'ok' }, action = 'match.restart') {
  return call('PUT', `/api/v1/matches/${matchId}/restart`, { user, lockToken: token, expect, action })
}
async function sendEvents(t, user, matchId, token, events, expect = { kind: 'ok' }, action = 'match.events') {
  const last = events[events.length - 1] || {}
  const summary = { n: events.length, seqFirst: events[0]?.eventSeq, seqLast: last.eventSeq, reasons: events.map((e) => { try { return JSON.parse(e.payloadJson).reason } catch { return '?' } }), lastScores: [last.leftScore, last.rightScore] }
  return call('PUT', `/api/v1/matches/${matchId}/events`, { body: { events }, user, lockToken: token, expect, action, summary })
}
const scoreEvent = (seq, l, r, reason = 'score') => ({
  eventSeq: seq, eventType: 'score_snapshot', gameNo: 1, leftScore: l, rightScore: r,
  serveSide: l >= r ? 'left' : 'right',
  payloadJson: JSON.stringify({ reason, runtime: { leftScore: l, rightScore: r } }),
})
async function getReferees(t, user) {
  const r = await call('GET', `/api/v1/tournaments/${t.id}/referees`, { user, action: 'referees.load', tier: 'read' })
  const d = r.data
  return Array.isArray(d) ? d : (d?.referees || d?.list || [])
}
async function ensureGroupsDone(t, accounts, opts = {}) {
  const g = await call('GET', `/api/v1/tournaments/${t.id}/groups`, { action: 'groups.load', tier: 'read' })
  registerMatchesFrom(g.data, t.id)
  const parents = (g.data?.groups || []).flatMap((x) => x.matches || [])
  for (const p of parents) { if (p.status === 0) await driveParent(t, accounts.refs[1], p, {}) }
  if (cfg.oracle) await standingsOracle(t, accounts.creator)
  if (opts.resolveTies === false) return
  const standings = await loadStandings(t, accounts.creator)
  if (standings.some((s) => s.tieUnresolved)) await resolveTies(t, accounts.creator, standings)
}
async function ensureKnockout(t, accounts) {
  await ensureGroupsDone(t, accounts)
  const d = await call('GET', `/api/v1/tournaments/${t.id}`, { action: 'tournament.status', tier: 'read' })
  if (!d.data?.divisions?.[0]?.knockoutGenerated) await generateKnockout(t, accounts.refs[0], { manualSlots: false })
}
let expiryScenarioDone = false

// ---------------------------------------------------------------------------
// 场景注册表（S1~S18 + S3b；S4/S5 见上方冒烟段实现）
// ---------------------------------------------------------------------------
const SCENARIOS = {
  // S1 并发抢父锁：5 个不同账号 Promise.all，恰 1 成功
  scenarioConcurrentLock: async (t, accounts) => {
    const p = await freshGroupParent(t); if (!p) return
    const users = [accounts.creator, accounts.refs[0], accounts.refs[1], accounts.refs[2], accounts.refs[3]]
    const results = await Promise.all(users.map((u) => lockMatch(t, u, p.id, { kind: 'observed' })))
    const winners = results.filter((r) => r.r.data?.success === true)
    check(winners.length === 1, 'S1.恰一成功', String(winners.length))
    const no5xx = results.every((r) => r.r.verdict !== 'BUG_5XX')
    check(no5xx, 'S1.零5xx')
    const w = winners[0]
    if (w) {
      const holder = users[results.indexOf(w)]
      const sv = await saveLineup(t, holder, p.id, w.token, buildLineup(t, p.leftPlayerId, p.rightPlayerId))
      check(sv.verdict === 'PASS', 'S1.持锁者可布阵', sv.msg)
      await completeParent(t, holder, p, w.token)
      await releaseMatch(t, holder, p.id, w.token)
    }
  },
  // S2 同账号顶锁接管子场 + 旧 token 失效 + 新 token 续裁完赛
  scenarioTakeoverRecovery: async (t, accounts) => {
    const p = await freshGroupParent(t); if (!p) return
    const u = accounts.refs[1]
    const lk = await lockMatch(t, u, p.id); if (!lk.ok) return
    await saveLineup(t, u, p.id, lk.token, buildLineup(t, p.leftPlayerId, p.rightPlayerId))
    const s = await startItem(t, u, p.id, lk.token, 'MS'); if (s.verdict !== 'PASS') return
    const childId = s.data.childMatchId
    const cl1 = await lockMatch(t, u, childId); if (!cl1.ok) return
    const cl2 = await lockMatch(t, u, childId, { kind: 'lock', success: true, kicked: true })
    check(cl2.ok, 'S2.子场同账号顶锁kicked', JSON.stringify(cl2.r.data || {}).slice(0, 150))
    await finishMatch(t, u, childId, cl1.token, buildFinish(GROUP_RULE, 'left'), { kind: 'reject', status: 403, msg: '执裁会话已失效' }, 'S2.旧token写403')
    const rec = await getRecord(childId, u)
    check(rec.verdict === 'PASS', 'S2.新会话可读record恢复')
    const fr = await finishMatch(t, u, childId, cl2.token, buildFinish(GROUP_RULE, 'left'))
    check(fr.verdict === 'PASS', 'S2.新token完赛', fr.msg)
    await completeParent(t, u, p, lk.token)
    await releaseMatch(t, u, p.id, lk.token)
  },
  // S3 同裁判父锁+双子锁并存；异账号抢任一已上锁场被拒
  scenarioParentChildDualLock: async (t, accounts) => {
    const p = await freshGroupParent(t); if (!p) return
    const u = accounts.refs[1], other = accounts.refs[2]
    const lk = await lockMatch(t, u, p.id); if (!lk.ok) return
    await saveLineup(t, u, p.id, lk.token, buildLineup(t, p.leftPlayerId, p.rightPlayerId))
    const children = []
    for (const code of ['MS', 'WD']) {
      const s = await startItem(t, u, p.id, lk.token, code)
      if (s.verdict !== 'PASS') continue
      const cl = await lockMatch(t, u, s.data.childMatchId)
      if (cl.ok) children.push({ id: s.data.childMatchId, token: cl.token })
    }
    const ps = await lockStatus(t, u, p.id, lk.token)
    check(ps.data?.locked === true && ps.data?.sameToken === true, 'S3.父锁存活探测')
    for (const c of children) {
      const cs = await lockStatus(t, u, c.id, c.token)
      check(cs.data?.locked === true && cs.data?.sameAccount === true, 'S3.子锁存活探测', c.id)
      const 抢 = await lockMatch(t, other, c.id, { kind: 'observed' })
      check(抢.r.data?.success === false, 'S3.异账号抢子锁被拒', c.id)
    }
    const 抢父 = await lockMatch(t, other, p.id, { kind: 'observed' })
    check(抢父.r.data?.success === false, 'S3.异账号抢父锁被拒')
    await completeParent(t, u, p, lk.token)
    await releaseMatch(t, u, p.id, lk.token)
  },
  // S3b 对抗（OBSERVED）：异账号 API 直连未上锁子场（UI 路径外）——记录现状，断言零5xx+父场不变量
  scenarioCrossAccountChildProbe: async (t, accounts) => {
    const p = await freshGroupParent(t); if (!p) return
    const u = accounts.refs[1], other = accounts.refs[2]
    const lk = await lockMatch(t, u, p.id); if (!lk.ok) return
    await saveLineup(t, u, p.id, lk.token, buildLineup(t, p.leftPlayerId, p.rightPlayerId))
    const s = await startItem(t, u, p.id, lk.token, 'MS'); if (s.verdict !== 'PASS') return
    const childId = s.data.childMatchId
    const clOther = await lockMatch(t, other, childId, { kind: 'observed' })
    log(`🔎 S3b 异账号直连未上锁子场：success=${clOther.r.data?.success}（设计观察项§12-⑥，UI 路径外）`)
    if (clOther.r.data?.success === true) {
      const fr = await finishMatch(t, other, childId, clOther.token, buildFinish(GROUP_RULE, 'left'), { kind: 'observed' }, 'S3b.异账号子场完赛')
      log(`🔎 S3b 异账号完赛：${fr.verdict} HTTP ${fr.status}`)
    }
    const rec = await completeParent(t, u, p, lk.token)
    check(rec?.status === 2, 'S3b.父场结算不变量完好', `status=${rec?.status}`)
    await releaseMatch(t, u, p.id, lk.token)
  },
  // S4 并发最后两子场（同账号）→ 父场恰好结算一次
  scenarioConcurrentLastTwo: async (t, accounts) => {
    const p = await freshGroupParent(t); if (!p) return
    await scenarioConcurrentLastTwo(t, accounts.refs[1], p)
  },
  // S5 淘汰场 settle ⇄ 第5子场 finish 竞态
  scenarioSettleRace: async (t, accounts) => {
    await ensureKnockout(t, accounts)
    const b = await loadBracket(t, accounts.refs[1])
    const qf = b.find((m) => m.stageType === 1 && m.roundNum === 1 && m.status === 0 && m.leftPlayerId && m.rightPlayerId)
    if (qf) await scenarioSettleRace(t, accounts.refs[1], qf)
  },
  // S6 小组 3:0 提前结算拒绝（对照淘汰可提前）
  scenarioGroupEarlySettle: async (t, accounts) => {
    const p = await freshGroupParent(t); if (!p) return
    const u = accounts.refs[1]
    const lk = await lockMatch(t, u, p.id); if (!lk.ok) return
    await saveLineup(t, u, p.id, lk.token, buildLineup(t, p.leftPlayerId, p.rightPlayerId))
    for (const def of ITEM_DEFS.slice(0, 3)) {
      const s = await startItem(t, u, p.id, lk.token, def.code); if (s.verdict !== 'PASS') continue
      const cl = await lockMatch(t, u, s.data.childMatchId); if (!cl.ok) continue
      await finishMatch(t, u, s.data.childMatchId, cl.token, buildFinish(GROUP_RULE, 'left'))
    }
    await call('PUT', `/api/v1/matches/${p.id}/team-match/settle`, { user: u, lockToken: lk.token, expect: { kind: 'reject', status: 400, msg: '团体赛需全部子项完赛后才能结算' }, action: 'S6.小组提前结算拒绝', tier: 'scenario' })
    await completeParent(t, u, p, lk.token, { forceWinner: 'left' })
    const rec = await getRecord(p.id, u)
    check(rec.data?.status === 2 && rec.data?.scoreDisplay === '5:0', 'S6.五项全完赛才结算', rec.data?.scoreDisplay)
    await releaseMatch(t, u, p.id, lk.token)
  },
  // S7 执裁中改密 → 旧锁吊销 → 新口令重授权接管
  scenarioPasswordRevocation: async (t, accounts) => {
    const p = await freshGroupParent(t); if (!p) return
    const u = accounts.refs[1]
    const lk = await lockMatch(t, u, p.id); if (!lk.ok) return
    await saveLineup(t, u, p.id, lk.token, buildLineup(t, p.leftPlayerId, p.rightPlayerId))
    const s = await startItem(t, u, p.id, lk.token, 'MS'); if (s.verdict !== 'PASS') return
    const cl = await lockMatch(t, u, s.data.childMatchId); if (!cl.ok) return
    const newScorer = String(10000000 + rint(89999999))
    const newAdmin = String(100000000000 + rint(899999999999))
    const cp = await call('POST', `/api/v1/tournaments/${t.id}/referee-password`, { body: { password: newScorer, adminPassword: newAdmin }, user: accounts.creator, action: 'S7.改密' })
    check(cp.verdict === 'PASS', 'S7.创建者改密成功', cp.msg)
    t.passwords = { scorer: newScorer, admin: newAdmin }; t.epoch++; t.grants.clear()
    // 改密吊销 grant 先于锁校验生效：旧会话写被权限守卫（仅创建者或裁判…）或锁守卫（执裁会话已失效）拦截均正确，接受任意 4xx
    await finishMatch(t, u, s.data.childMatchId, cl.token, buildFinish(GROUP_RULE, 'left'), { kind: 'reject' }, 'S7.旧锁写403')
    for (const r of [accounts.refs[0], accounts.refs[1], accounts.refs[2], accounts.refs[3]]) {
      await ensureGrant(t, r, r === accounts.refs[0] ? 'ADMIN' : 'SCORER')
    }
    const cl2 = await lockMatch(t, u, s.data.childMatchId)
    if (cl2.ok) await finishMatch(t, u, s.data.childMatchId, cl2.token, buildFinish(GROUP_RULE, 'left'))
    const lk2 = await lockMatch(t, u, p.id)
    if (lk2.ok) { await completeParent(t, u, p, lk2.token); await releaseMatch(t, u, p.id, lk2.token) }
  },
  // S8 事件 seq：幂等 / 异 payload 409 / 并发同 seq 恰一 409
  scenarioEventSeqConflict: async (t, accounts) => {
    const p = await freshGroupParent(t); if (!p) return
    const u = accounts.refs[1]
    const lk = await lockMatch(t, u, p.id); if (!lk.ok) return
    await saveLineup(t, u, p.id, lk.token, buildLineup(t, p.leftPlayerId, p.rightPlayerId))
    const s = await startItem(t, u, p.id, lk.token, 'MS'); if (s.verdict !== 'PASS') return
    const childId = s.data.childMatchId
    const cl = await lockMatch(t, u, childId); if (!cl.ok) return
    const e1 = scoreEvent(1, 1, 0)
    const r1 = await sendEvents(t, u, childId, cl.token, [e1], { kind: 'ok' }, 'S8.首报seq1')
    check(r1.verdict === 'PASS', 'S8.事件首报', r1.msg)
    const r2 = await sendEvents(t, u, childId, cl.token, [e1], { kind: 'ok' }, 'S8.同seq同payload幂等')
    check(r2.verdict === 'PASS', 'S8.幂等重放', r2.msg)
    await sendEvents(t, u, childId, cl.token, [scoreEvent(1, 2, 0)], { kind: 'reject', status: 409, msg: '事件序号与已有记录冲突' }, 'S8.同seq异payload409')
    const [a, b] = await Promise.all([
      sendEvents(t, u, childId, cl.token, [scoreEvent(2, 2, 0)], { kind: 'ok', tolerate: ['事件序号与已有记录冲突'] }, 'S8.并发seq2.A'),
      sendEvents(t, u, childId, cl.token, [scoreEvent(2, 3, 0)], { kind: 'ok', tolerate: ['事件序号与已有记录冲突'] }, 'S8.并发seq2.B'),
    ])
    const conflict = [a, b].filter((r) => r.status === 409).length
    check(conflict <= 1 && a.verdict !== 'BUG_5XX' && b.verdict !== 'BUG_5XX', 'S8.并发seq至多一409零5xx', `${a.status}/${b.status}`)
    await finishMatch(t, u, childId, cl.token, buildFinish(GROUP_RULE, 'left'))
    await completeParent(t, u, p, lk.token)
    await releaseMatch(t, u, p.id, lk.token)
  },
  // S9 子场被执裁时父场重开拒绝 → 释锁后重开成功（五项重置）
  scenarioRestartWhileChildLocked: async (t, accounts) => {
    const p = await freshGroupParent(t); if (!p) return
    const u = accounts.refs[1]
    const lk = await lockMatch(t, u, p.id); if (!lk.ok) return
    await saveLineup(t, u, p.id, lk.token, buildLineup(t, p.leftPlayerId, p.rightPlayerId))
    const s = await startItem(t, u, p.id, lk.token, 'MS'); if (s.verdict !== 'PASS') return
    const cl = await lockMatch(t, u, s.data.childMatchId); if (!cl.ok) return
    await restartMatch(t, u, p.id, lk.token, { kind: 'reject', status: 400, msg: '正在被执裁' }, 'S9.下游执裁拒重开')
    await releaseMatch(t, u, s.data.childMatchId, cl.token)
    const rr = await restartMatch(t, u, p.id, lk.token, { kind: 'ok' }, 'S9.释锁后重开')
    check(rr.verdict === 'PASS', 'S9.重开成功', rr.msg)
    const vo = await getTeamLineup(t, u, p.id)
    const reset = (vo?.items || []).every((i) => i.status === 0 && !i.winnerSide)
    check(reset, 'S9.五项全重置', JSON.stringify((vo?.items || []).map((i) => i.status)))
    // 重开后旧布阵仍在（child_match_id 保留），直接续打
    const lk2 = await lockMatch(t, u, p.id)
    if (lk2.ok) { await completeParent(t, u, p, lk2.token); await releaseMatch(t, u, p.id, lk2.token) }
  },
  // S10 布阵编辑 ⇄ start 竞态：行锁串行化，名单不得半截
  scenarioLineupStartRace: async (t, accounts) => {
    const p = await freshGroupParent(t); if (!p) return
    const u = accounts.refs[1]
    const lk = await lockMatch(t, u, p.id); if (!lk.ok) return
    const v1 = buildLineup(t, p.leftPlayerId, p.rightPlayerId)
    await saveLineup(t, u, p.id, lk.token, v1)
    const v2 = structuredClone(v1)
    const L = teamById(t, p.leftPlayerId)
    v2.items[0].leftMemberIds = [L.members[1].id] // MS 换人
    const [sv, st] = await Promise.all([
      saveLineup(t, u, p.id, lk.token, v2, { kind: 'ok' }, 'S10.并发改布阵'),
      startItem(t, u, p.id, lk.token, 'MS', { kind: 'ok' }),
    ])
    check(sv.verdict !== 'BUG_5XX' && st.verdict !== 'BUG_5XX', 'S10.零5xx', `${sv.verdict}/${st.verdict}`)
    const vo = await getTeamLineup(t, u, p.id)
    const ms = (vo?.items || []).find((i) => i.itemCode === 'MS')
    const ids = (ms?.leftMembers || []).map((m) => m.id)
    const consistent = JSON.stringify(ids) === JSON.stringify(v1.items[0].leftMemberIds) || JSON.stringify(ids) === JSON.stringify(v2.items[0].leftMemberIds)
    check(consistent, 'S10.名单整版一致（旧或新）', JSON.stringify(ids))
    await completeParent(t, u, p, lk.token)
    await releaseMatch(t, u, p.id, lk.token)
  },
  // S11 并发生成淘汰赛：恰 1 成功
  scenarioConcurrentGenerate: async (t, accounts) => {
    await ensureGroupsDone(t, accounts)
    const standings = await loadStandings(t, accounts.creator)
    const qualifiers = [...new Set(standings.filter((s) => s.qualified).map((s) => String(s.playerId)))]
    const [a, b] = await Promise.all([
      call('POST', `/api/v1/tournaments/${t.id}/generate-knockout`, { body: {}, user: accounts.creator, expect: { kind: 'ok', tolerate: ['淘汰赛已生成'] }, action: 'S11.并发生成A' }),
      call('POST', `/api/v1/tournaments/${t.id}/generate-knockout`, { body: { slots: shuffle(qualifiers) }, user: accounts.refs[0], expect: { kind: 'ok', tolerate: ['淘汰赛已生成'] }, action: 'S11.并发生成B' }),
    ])
    const okCount = [a, b].filter((r) => r.verdict === 'PASS').length
    check(okCount === 1, 'S11.恰一成功', `${a.verdict}/${b.verdict}`)
    check(a.verdict !== 'BUG_5XX' && b.verdict !== 'BUG_5XX', 'S11.零5xx')
    const br = await loadBracket(t, accounts.creator)
    const r1 = br.filter((m) => m.stageType === 1 && m.roundNum === 1)
    const set = new Set(r1.flatMap((m) => [m.leftPlayerId, m.rightPlayerId]).filter(Boolean))
    check(set.size === qualifiers.length && qualifiers.every((q) => set.has(q)), 'S11.首轮集合=晋级者集合', `${set.size}/${qualifiers.length}`)
  },
  // S12 draw-slots ⇄ 锁首场 TOCTOU：痕迹含 lock_*
  scenarioDrawSlotsRace: async (t, accounts) => {
    await ensureKnockout(t, accounts)
    const br = await loadBracket(t, accounts.creator)
    const r1 = br.filter((m) => m.stageType === 1 && m.roundNum === 1).sort((a, b) => a.matchIndex - b.matchIndex)
    const order = r1.flatMap((m) => [m.leftPlayerId, m.rightPlayerId])
    if (order.length < 2) return
    const swapped = [...order];[swapped[0], swapped[1]] = [swapped[1], swapped[0]]
    const [dr, lk] = await Promise.all([
      call('PUT', `/api/v1/tournaments/${t.id}/divisions/${t.divisionId}/draw-slots`, { body: { knockoutSlotOrder: swapped }, user: accounts.creator, expect: { kind: 'observed' }, action: 'S12.并发重排' }),
      lockMatch(t, accounts.refs[1], r1[0].id, { kind: 'observed' }),
    ])
    check(dr.verdict !== 'BUG_5XX' && lk.r.verdict !== 'BUG_5XX', 'S12.零5xx', `${dr.verdict}/${lk.r.verdict}`)
    const drOk = dr.status === 200 && dr.json?.code === 0
    if (drOk) {
      const br2 = await loadBracket(t, accounts.creator)
      const r1b = br2.filter((m) => m.stageType === 1 && m.roundNum === 1).sort((a, b) => a.matchIndex - b.matchIndex)
      const order2 = r1b.flatMap((m) => [m.leftPlayerId, m.rightPlayerId])
      check(JSON.stringify(order2) === JSON.stringify(swapped), 'S12.重排生效对阵更新', JSON.stringify(order2))
    } else {
      check(lk.r.data?.success === true, 'S12.锁成功则重排必拒')
    }
    if (lk.r.data?.success === true) await releaseMatch(t, accounts.refs[1], r1[0].id, lk.token)
  },
  // S13 overrides ⇄ generate 竞态（有未决并列时）
  scenarioOverridesGenerateRace: async (t, accounts) => {
    await ensureGroupsDone(t, accounts, { resolveTies: false }) // 刻意不裁定，保留未决并列给竞态
    const standings = await loadStandings(t, accounts.creator)
    if (!standings.some((s) => s.tieUnresolved)) { log('S13 跳过：当前无未决并列'); return }
    const byGroup = new Map()
    for (const s of standings) { if (!byGroup.has(s.groupNo)) byGroup.set(s.groupNo, []); byGroup.get(s.groupNo).push(s) }
    const overrides = []
    for (const [gn, list] of byGroup) {
      const tied = list.filter((s) => s.tieUnresolved); if (!tied.length) continue
      const fixed = new Set(list.filter((s) => s.qualified && !s.tieUnresolved).map((s) => s.rank))
      const slots = []; for (let k = 1; k <= 2; k++) if (!fixed.has(k)) slots.push(k)
      tied.slice(0, slots.length).forEach((s, i) => overrides.push({ groupNo: gn, rankSlot: slots[i], playerId: s.playerId }))
    }
    const [ov, gen] = await Promise.all([
      call('PUT', `/api/v1/tournaments/${t.id}/qualification-overrides`, { body: { overrides }, user: accounts.creator, expect: { kind: 'ok', tolerate: ['淘汰赛已生成'] }, action: 'S13.并发裁定' }),
      call('POST', `/api/v1/tournaments/${t.id}/generate-knockout`, { body: {}, user: accounts.refs[0], expect: { kind: 'ok', tolerate: ['并列', '小组赛尚未全部完赛'] }, action: 'S13.并发生成' }),
    ])
    check(ov.verdict !== 'BUG_5XX' && gen.verdict !== 'BUG_5XX', 'S13.零5xx', `${ov.verdict}/${gen.verdict}`)
    const d = await call('GET', `/api/v1/tournaments/${t.id}`, { action: 'tournament.status', tier: 'read' })
    if (!d.data?.divisions?.[0]?.knockoutGenerated) {
      const s2 = await loadStandings(t, accounts.creator)
      if (s2.some((s) => s.tieUnresolved)) await resolveTies(t, accounts.creator, s2)
      const g2 = await call('POST', `/api/v1/tournaments/${t.id}/generate-knockout`, { body: {}, user: accounts.refs[0], action: 'S13.补生成' })
      check(g2.verdict === 'PASS', 'S13.裁定后生成收敛', g2.msg)
    }
  },
  // S14 并发名单混改：恒 1 队长；删已在阵容队员必拒
  scenarioTeamEditChaos: async (t, accounts) => {
    const team = t.teams[0]
    const m = team.members
    const edits = []
    for (let i = 0; i < 6; i++) {
      const u = i % 2 === 0 ? accounts.creator : accounts.refs[0]
      const body = i % 3 === 0
        ? { name: `${team.name}改${i}` }
        : { updateMembers: [{ memberId: m[i % m.length].id, name: `${team.name}队员改${i}` }, { memberId: m[(i + 1) % m.length].id, captain: true }] }
      edits.push(call('PUT', `/api/v1/tournaments/${t.id}/teams/${team.id}`, { body, user: u, expect: { kind: 'ok' }, action: `S14.混改${i}` }))
    }
    const results = await Promise.all(edits)
    check(results.every((r) => r.verdict !== 'BUG_5XX'), 'S14.零5xx', results.map((r) => r.verdict).join(','))
    const tr = await call('GET', `/api/v1/tournaments/${t.id}/teams`, { action: 'teams.load', tier: 'read' })
    const tt = (tr.data?.teams || []).find((x) => String(x.id || x.participantId) === team.id)
    const captains = (tt?.members || []).filter((x) => x.captain).length
    check(captains === 1, 'S14.恒恰1队长', String(captains))
    t.teams = (tr.data?.teams || []).map((x) => ({ id: String(x.id || x.participantId || x.playerId), name: x.name, members: x.members || [] }))
    // 删已在子场阵容的队员：先布阵一场
    const p = await freshGroupParent(t); if (!p) return
    const u = accounts.refs[1]
    const lk = await lockMatch(t, u, p.id); if (!lk.ok) return
    const lineup = buildLineup(t, p.leftPlayerId, p.rightPlayerId)
    await saveLineup(t, u, p.id, lk.token, lineup)
    const usedId = lineup.items[0].leftMemberIds[0]
    const usedTeam = t.teams.find((x) => x.id === String(p.leftPlayerId))
    if (usedTeam) {
      await call('PUT', `/api/v1/tournaments/${t.id}/teams/${usedTeam.id}`, { body: { removeMemberIds: [usedId] }, user: accounts.creator, expect: { kind: 'reject', status: 400 }, action: 'S14.删阵容队员拒', tier: 'scenario' })
    }
    await completeParent(t, u, p, lk.token)
    await releaseMatch(t, u, p.id, lk.token)
  },
  // S15 归档 ⇄ 写对撞（需赛事已完赛，runFull 收尾调用）
  scenarioArchiveRace: async (t, accounts) => {
    const d = await call('GET', `/api/v1/tournaments/${t.id}`, { action: 'tournament.status', tier: 'read' })
    if (d.data?.status !== 2) { log('S15 跳过：赛事未完赛'); return }
    const b = await loadBracket(t, accounts.creator)
    const koFinished = b.filter((m) => m.stageType === 1 && m.status === 2)
    const final = koFinished.sort((x, y) => (y.roundNum - x.roundNum) || ((x.matchRole || 0) - (y.matchRole || 0)))[0] // OBS-6：取决赛而非首场QF
    const [ar, rs, lk] = await Promise.all([
      call('PUT', `/api/v1/tournaments/${t.id}/archive`, { user: accounts.creator, expect: { kind: 'ok' }, action: 'S15.并发归档' }),
      final ? restartMatch(t, accounts.refs[0], final.id, null, { kind: 'ok', tolerate: ['赛事已归档', '执裁会话已失效'] }, 'S15.并发重开') : Promise.resolve({ verdict: 'OBSERVED' }),
      final ? lockMatch(t, accounts.refs[1], final.id, { kind: 'observed' }) : Promise.resolve({ r: { verdict: 'OBSERVED' }, token: null }),
    ])
    check(ar.verdict === 'PASS', 'S15.归档成功', ar.msg)
    check([ar, rs, lk.r || lk].every((r) => r.verdict !== 'BUG_5XX'), 'S15.零5xx')
    const un = await call('PUT', `/api/v1/tournaments/${t.id}/unarchive`, { user: accounts.creator, action: 'S15.取消归档' })
    check(un.verdict === 'PASS', 'S15.取消归档', un.msg)
    const re = await call('PUT', `/api/v1/tournaments/${t.id}/archive`, { user: accounts.creator, action: 'S15.再归档' })
    check(re.verdict === 'PASS', 'S15.再归档', re.msg)
  },
  // S16 并发 referee-auth：授权表恰 1 行
  scenarioConcurrentAuth: async (t, accounts) => {
    const u = accounts.refs[3]
    const reqs = []
    for (let i = 0; i < 12; i++) {
      reqs.push(call('POST', `/api/v1/tournaments/${t.id}/referee-auth`, { body: { password: t.passwords.scorer }, user: u, expect: { kind: 'ok' }, action: `S16.并发认证${i}` }))
    }
    const results = await Promise.all(reqs)
    check(results.every((r) => r.verdict === 'PASS'), 'S16.12并发全成功', results.map((r) => r.verdict).join(','))
    const refs = await getReferees(t, accounts.creator)
    const mine = refs.filter((r) => String(r.userId || r.id) === String(u.id))
    check(mine.length === 1, 'S16.授权恰1行', String(mine.length))
  },
  // S17 移除裁判清锁 + 权限矩阵
  scenarioRemoveRefereeClearsLock: async (t, accounts) => {
    const p = await freshGroupParent(t); if (!p) return
    const holder = accounts.refs[2], admin = accounts.refs[0]
    const lk = await lockMatch(t, holder, p.id); if (!lk.ok) return
    await saveLineup(t, holder, p.id, lk.token, buildLineup(t, p.leftPlayerId, p.rightPlayerId))
    const s = await startItem(t, holder, p.id, lk.token, 'MS'); if (s.verdict !== 'PASS') return
    const cl = await lockMatch(t, holder, s.data.childMatchId); if (!cl.ok) return
    const rm = await call('DELETE', `/api/v1/tournaments/${t.id}/referees/${holder.id}`, { user: admin, action: 'S17.ADMIN移除SCORER' })
    check(rm.verdict === 'PASS', 'S17.移除成功', rm.msg)
    await finishMatch(t, holder, s.data.childMatchId, cl.token, buildFinish(GROUP_RULE, 'left'), { kind: 'reject' }, 'S17.被移除者写403') // 权限守卫先于锁守卫，任意4xx均正确（同S7校准）
    const cs = await lockStatus(t, admin, s.data.childMatchId, cl.token)
    check(cs.data?.locked === false, 'S17.移除清锁', JSON.stringify(cs.data || {}))
    await call('DELETE', `/api/v1/tournaments/${t.id}/referees/${accounts.creator.id}`, { user: admin, expect: { kind: 'reject', status: 400, msg: '不能移除赛事创建者' }, action: 'S17.移除创建者拒', tier: 'scenario' })
    await call('DELETE', `/api/v1/tournaments/${t.id}/referees/${admin.id}`, { user: admin, expect: { kind: 'reject', status: 400 }, action: 'S17.ADMIN移除ADMIN拒', tier: 'scenario' })
    t.epoch++; t.grants.clear() // 移除吊销服务端grant：必须失效缓存强制重认证（r4教训：缓存命中→无grant→S18接管403连锁）
    await ensureGrant(t, holder, 'SCORER')
    const lk2 = await lockMatch(t, holder, p.id)
    if (lk2.ok) { await completeParent(t, holder, p, lk2.token); await releaseMatch(t, holder, p.id, lk2.token) }
  },
  // S18 锁租约 75s 过期接管（每 run 一次）
  scenarioLockExpiry: async (t, accounts) => {
    if (expiryScenarioDone) { log('S18 跳过：本 run 已跑过'); return }
    expiryScenarioDone = true
    const p = await freshGroupParent(t); if (!p) return
    const u = accounts.refs[1], other = accounts.refs[2]
    const lk = await lockMatch(t, u, p.id, { kind: 'lock', success: true }, { noHeartbeat: true }) // S18 刻意停心跳验证过期接管
    if (!lk.ok) return
    log('S18 等待 76s 锁租约过期…')
    await sleep(76_000)
    const take = await lockMatch(t, other, p.id, { kind: 'lock', success: true })
    check(take.ok, 'S18.过期接管成功', JSON.stringify(take.r.data || {}).slice(0, 150))
    const hb = await call('POST', `/api/v1/matches/${p.id}/heartbeat`, { body: { lockToken: lk.token }, user: u, expect: { kind: 'lock', success: false }, action: 'S18.旧token心跳失败' })
    check(hb.verdict === 'PASS', 'S18.旧心跳拒')
    await saveLineup(t, other, p.id, take.token, buildLineup(t, p.leftPlayerId, p.rightPlayerId))
    await completeParent(t, other, p, take.token)
    await releaseMatch(t, other, p.id, take.token)
  },
}

main().catch((e) => { console.error(e); process.exit(1) })