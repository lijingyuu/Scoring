#!/usr/bin/env node
/**
 * 2026 书院杯排球赛 · 赛事级混沌测试引擎
 *
 * 设计目标（与 docs/testing/chaos-2026-排球引擎与夜间执行手册.md 配套）：
 *   1. 规模：以「2026排球书院杯」为范本（排球团体 / 小组+淘汰 / 6 队 19 场），
 *      叠加多种赛制形态，夜间批可驱动数千场真实 HTTP 比赛；
 *   2. 靶区：双级裁判权限（创建者 / ADMIN / SCORER）、管理员与创建者操作、
 *      排名锁定、出线覆盖、淘汰赛生成、归档冻结、队伍名单原子合并；
 *   3. 方法：先跑一遍「探针巡演」逐条遍历边界动作（每条都有明确预期），
 *      再进入随机 + 并发 + 确定性场景混合的混沌阶段；
 *   4. 产物：actions.jsonl（逐动作流水）、summary.json、coverage.json、tournaments.json，
 *      由 audit.mjs 审查生成 report.md。
 *
 * 用法：
 *   node scripts/chaos-2026/run.mjs --profile smoke
 *   node scripts/chaos-2026/run.mjs --profile night --duration-min 300 --target-matches 3000
 */

import fs from 'node:fs'
import path from 'node:path'
import process from 'node:process'
import { execFileSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const ROOT = path.resolve(HERE, '..', '..')

// ============================== 配置 ==============================

function parseArgs(argv) {
  const out = {}
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i]
    if (!a.startsWith('--')) continue
    const key = a.slice(2)
    const next = argv[i + 1]
    if (next && !next.startsWith('--')) {
      out[key] = next
      i++
    } else {
      out[key] = true
    }
  }
  return out
}

const args = parseArgs(process.argv.slice(2))
const profile = String(args.profile || 'smoke')
const isNight = profile === 'night'

function num(v, d) {
  const n = Number(v)
  return Number.isFinite(n) ? n : d
}

const stamp = (() => {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}-${p(d.getHours())}${p(d.getMinutes())}`
})()

const cfg = {
  base: String(args.base || 'http://127.0.0.1:8081'),
  runId: String(args['run-id'] || `chaos-${profile}-${stamp}`),
  outDir: path.resolve(ROOT, String(args.out || `outputs/chaos-2026/${args['run-id'] || `chaos-${profile}-${stamp}`}`)),
  durationMin: num(args['duration-min'], isNight ? 300 : 10),
  targetMatches: num(args['target-matches'], isNight ? 3000 : 80),
  tournamentCount: num(args.tournaments, isNight ? 120 : 5),
  workers: num(args.workers, isNight ? 6 : 3),
  matchWorkers: num(args['match-workers'], isNight ? 4 : 2),
  seed: num(args.seed, 20261029),
  cleanup: String(args.cleanup || 'keep'),
  skipCoverage: Boolean(args['skip-coverage']),
  skipScenarios: Boolean(args['skip-scenarios']),
  scenario: args.scenario ? String(args.scenario) : null,
  pacingMs: num(args.pacing, isNight ? 150 : 20),
  db: String(args.db || 'scoring_mvp'),
  dbUser: String(args['db-user'] || 'scoring_app'),
  dbPass: String(args['db-pass'] || 'lijingyu'),
  dbHost: String(args['db-host'] || '127.0.0.1'),
  dbPort: String(args['db-port'] || '3306'),
  stopAt: 0,
}

cfg.stopAt = Date.now() + cfg.durationMin * 60 * 1000
fs.mkdirSync(cfg.outDir, { recursive: true })

const ACTIONS_FILE = path.join(cfg.outDir, 'actions.jsonl')
const SUMMARY_FILE = path.join(cfg.outDir, 'summary.json')
const COVERAGE_FILE = path.join(cfg.outDir, 'coverage.json')
const TOURNAMENTS_FILE = path.join(cfg.outDir, 'tournaments.json')
const CONSOLE_FILE = path.join(cfg.outDir, 'console.log')

function consoleLog(line) {
  const text = `[${new Date().toISOString()}] ${line}`
  console.log(text)
  fs.appendFileSync(CONSOLE_FILE, text + '\n', 'utf8')
}

// ============================== 随机数 ==============================

function mulberry32(a) {
  return function rand() {
    a |= 0
    a = (a + 0x6D2B79F5) | 0
    let t = Math.imul(a ^ (a >>> 15), 1 | a)
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}

const lockedOut = new Set()
// 阵容持久性场景每个 match 只跑一次，避免重复改写同一 match 的跨局阵容配置
const lineupScenarioDone = new Set()

const rng = mulberry32(cfg.seed)
const rint = (n) => Math.floor(rng() * n)
const pick = (arr) => arr[rint(arr.length)]
const chance = (p) => rng() < p

// ============================== 日志与统计 ==============================

const stats = {
  startedAt: new Date().toISOString(),
  endedAt: null,
  actions: 0,
  verdicts: { PASS: 0, PASS_REJECT: 0, OBSERVED: 0, BUG: 0, BUG_5XX: 0, REJECT_500: 0, ERROR: 0 },
  matchesFinished: 0,
  matchesAttempted: 0,
  tournamentsCreated: 0,
  tournamentsArchived: 0,
  invariants: { pass: 0, fail: 0 },
  byAction: {},
  slowSamples: [],
}

const coverage = {}

function bump(action, verdict, ms) {
  const c = coverage[action] || (coverage[action] = {
    action, n: 0, PASS: 0, PASS_REJECT: 0, OBSERVED: 0, BUG: 0, BUG_5XX: 0, ERROR: 0, maxMs: 0, sumMs: 0,
  })
  c.n++
  c[verdict] = (c[verdict] || 0) + 1
  c.sumMs += ms || 0
  c.maxMs = Math.max(c.maxMs, ms || 0)
}

function redact(body) {
  if (!body || typeof body !== 'object') return body
  const copy = JSON.parse(JSON.stringify(body))
  for (const k of ['password', 'refereePassword', 'adminRefereePassword', 'newPassword', 'adminPassword']) {
    if (k in copy) copy[k] = '***'
  }
  return copy
}

function writeLog(entry) {
  fs.appendFileSync(ACTIONS_FILE, JSON.stringify(entry) + '\n', 'utf8')
}

const ASCII_RE = /^[\x00-\x7F]*$/
function isEnglishOnly(msg) {
  return typeof msg === 'string' && msg.length > 6 && ASCII_RE.test(msg) && /[A-Za-z]{3,}/.test(msg)
}

// ============================== HTTP ==============================

let seq = 0

async function call(spec) {
  const t0 = performance.now()
  const method = spec.method || 'GET'
  const url = cfg.base + spec.path
  const headers = { 'Content-Type': 'application/json', ...(spec.headers || {}) }
  if (spec.token) headers.Authorization = `Bearer ${spec.token}`
  const bodyText = spec.body === undefined ? undefined : JSON.stringify(spec.body)

  let status = 0
  let data = null
  let raw = ''
  let netError = null
  try {
    const res = await fetch(url, {
      method,
      headers,
      body: bodyText,
      signal: AbortSignal.timeout(spec.timeoutMs || 20000),
    })
    status = res.status
    raw = await res.text()
    try { data = raw ? JSON.parse(raw) : null } catch { data = raw }
  } catch (e) {
    netError = e?.name === 'TimeoutError' ? 'TIMEOUT' : (e?.message || String(e))
  }

  const ms = Math.round(performance.now() - t0)
  const message = typeof data === 'object' && data ? data.message : undefined
  const code = typeof data === 'object' && data ? data.code : undefined
  const expect = spec.expect || { kind: 'any' }

  let verdict = 'PASS'
  let note = ''

  if (netError) {
    verdict = 'ERROR'
    note = netError
  } else if (status >= 500) {
    if (expect.kind === 'reject' && expect.business500) {
      verdict = 'REJECT_500'
      note = '业务拒绝被兜底映射为 500'
    } else {
      verdict = 'BUG_5XX'
      note = 'server 5xx'
    }
  } else if (expect.kind === 'ok') {
    if (status !== 200 || code !== 0) {
      const tolerated = Array.isArray(spec.tolerate) && spec.tolerate.some((m) => String(message || '').includes(m))
      if (tolerated) {
        verdict = 'PASS_REJECT'
        note = 'race tolerated'
      } else {
        verdict = 'BUG'
        note = `expected success, got HTTP ${status} code ${code}`
      }
    }
  } else if (expect.kind === 'reject') {
    const statuses = Array.isArray(expect.status) ? expect.status : [expect.status || 400]
    if (status === 200 && code === 0) {
      verdict = 'BUG'
      note = 'expected rejection, request succeeded'
    } else if (!statuses.includes(status)) {
      verdict = 'BUG'
      note = `expected HTTP ${statuses.join('/')}, got ${status}`
    } else if (expect.msg && !String(message || '').includes(expect.msg)) {
      const tolerated = Array.isArray(spec.tolerate) && spec.tolerate.some((m) => String(message || '').includes(m))
      if (tolerated) {
        verdict = 'PASS_REJECT'
        note = 'race tolerated'
      } else {
        verdict = 'BUG'
        note = `message mismatch, expected to include "${expect.msg}"`
      }
    }
  } else if (expect.kind === 'observed') {
    verdict = status === 200 && code === 0 ? 'PASS' : 'OBSERVED'
  }

  // 语义标记：英文错误消息 / 中文兜底异常 —— 不改变判定，交给 audit 统一复盘
  if (verdict === 'PASS' && status === 200 && code !== 0) verdict = 'BUG'
  const english = isEnglishOnly(String(message || ''))

  const entry = {
    ts: new Date().toISOString(),
    seq: ++seq,
    worker: spec.worker || 'main',
    tier: spec.tier || 'chaos',
    action: spec.action,
    target: spec.target || null,
    request: { method, path: spec.path, body: spec.bodyPreview === false ? undefined : redact(spec.body) },
    status,
    code,
    message: message === undefined ? undefined : String(message).slice(0, 500),
    englishMessage: english || undefined,
    ms,
    verdict,
    note: note || undefined,
    response: spec.capture === false ? undefined : preview(data),
  }

  stats.actions++
  stats.verdicts[verdict] = (stats.verdicts[verdict] || 0) + 1
  bump(spec.action, verdict, ms)
  if (ms > 1500) {
    stats.slowSamples.push({ action: spec.action, ms, status, at: entry.ts })
    if (stats.slowSamples.length > 200) stats.slowSamples.shift()
  }
  writeLog(entry)

  if (verdict === 'BUG' || verdict === 'BUG_5XX') {
    consoleLog(`  ! ${spec.action} -> ${status} ${message || note} (${ms}ms)`)
  }

  return { ok: status === 200 && code === 0, status, code, message, data, ms, verdict, netError }
}

function preview(data) {
  if (data === null || data === undefined) return undefined
  if (typeof data === 'string') return data.slice(0, 400)
  const text = JSON.stringify(data)
  return text.length > 600 ? text.slice(0, 600) + '…' : data
}

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms))
}

function jitter() {
  if (!cfg.pacingMs) return
  return sleep(rint(cfg.pacingMs + 1))
}

// ============================== 用户与赛事 ==============================

class User {
  constructor(key, username, nickname) {
    this.key = key
    this.username = username
    this.nickname = nickname
    this.password = 'Chaos2026#vol'
    this.token = null
    this.id = null
  }
}

const users = {
  creators: [],
  admins: [],
  scorers: [],
  strangers: [],
}

async function ensureUser(user, worker) {
  const login = await call({
    action: 'auth.login',
    tier: 'setup',
    worker,
    method: 'POST',
    path: '/api/v1/auth/password-login',
    body: { username: user.username, password: user.password },
    expect: { kind: 'any' },
    capture: false,
  })
  if (login.ok) {
    user.token = login.data.data.token
    await fillUserId(user, worker)
    return user
  }
  const reg = await call({
    action: 'auth.register',
    tier: 'setup',
    worker,
    method: 'POST',
    path: '/api/v1/auth/register',
    body: { username: user.username, password: user.password, nickname: user.nickname },
    expect: { kind: 'ok' },
    capture: false,
  })
  if (!reg.ok) throw new Error(`注册失败: ${user.username} ${reg.status} ${reg.message}`)
  user.token = reg.data.data.token
  await fillUserId(user, worker)
  return user
}

async function fillUserId(user, worker) {
  const me = await call({
    action: 'auth.me',
    tier: 'setup',
    worker,
    path: '/api/v1/users/me',
    token: user.token,
    expect: { kind: 'ok' },
    capture: false,
  })
  if (me.ok) user.id = me.data.data.id
}

async function ensureUsers() {
  const prefix = `chaos26_${cfg.seed}_`
  users.creators = Array.from({ length: 3 }, (_, i) => new User(`c${i + 1}`, `${prefix}c${i + 1}`, `混沌创建者${i + 1}`))
  users.admins = Array.from({ length: 6 }, (_, i) => new User(`a${i + 1}`, `${prefix}a${i + 1}`, `混沌编排${i + 1}`))
  users.scorers = Array.from({ length: 12 }, (_, i) => new User(`s${i + 1}`, `${prefix}s${i + 1}`, `混沌执裁${i + 1}`))
  users.strangers = [new User('x1', `${prefix}x1`, '混沌路人甲')]

  const all = [...users.creators, ...users.admins, ...users.scorers, ...users.strangers]
  for (const u of all) await ensureUser(u, 'setup')
  consoleLog(`用户就绪: ${all.length} 个（创建者 ${users.creators.length} / 编排 ${users.admins.length} / 执裁 ${users.scorers.length} / 路人 ${users.strangers.length}）`)
  return all
}

const RANKING_METRICS = ['MATCH_WIN_RATE', 'NET_POINTS', 'GAME_WIN_RATE', 'POINT_WIN_RATE', 'NET_GAMES', 'MATCH_WINS', 'MATCH_WIN_DIFF']

const SHAPES = {
  s6: { key: 's6', teams: 6, slots: 4, qualifiers: 4, rr: 1, members: 9, tournamentType: 1 },
  m8: { key: 'm8', teams: 8, slots: 4, qualifiers: 2, rr: 1, members: 8, tournamentType: 1 },
  l16: { key: 'l16', teams: 16, slots: 8, qualifiers: 2, rr: 1, members: 8, tournamentType: 1 },
  x16: { key: 'x16', teams: 16, slots: 4, qualifiers: 2, rr: 1, members: 8, tournamentType: 1 },
  ko16: { key: 'ko16', teams: 16, slots: 16, qualifiers: 0, rr: 0, members: 7, tournamentType: 0 },
}

const SURNAMES = ['王', '李', '张', '刘', '陈', '杨', '赵', '黄', '周', '吴', '徐', '孙', '马', '朱', '胡', '郭', '何', '林', '高', '罗']
const GIVEN = ['子轩', '雨桐', '浩然', '思远', '嘉怡', '宇航', '若曦', '博文', '欣怡', '天佑', '明轩', '静怡', '俊杰', '诗涵']
function personName(i) {
  return SURNAMES[i % SURNAMES.length] + GIVEN[(i * 7) % GIVEN.length]
}

const VOLLEY_RULE = {
  bestOf: 3, gamesToWin: 2, pointsToWin: 25, decidingPointsToWin: 15,
  enableDeuce: true, capPoint: 99, forceFullGames: true,
}
const KO_RULE = {
  bestOf: 5, gamesToWin: 3, pointsToWin: 25, decidingPointsToWin: 15,
  enableDeuce: true, capPoint: 99, forceFullGames: false,
}

function buildCreatePayload(shape, name, withPasswords = true) {
  const teams = []
  for (let ti = 0; ti < shape.teams; ti++) {
    const members = []
    for (let mi = 0; mi < shape.members; mi++) {
      members.push({
        name: `${personName(ti * 11 + mi)}`,
        jerseyNumber: mi + 1,
        captain: mi === 0,
        libero: mi === shape.members - 1,
      })
    }
    teams.push({ name: `${name}-队${ti + 1}`, members })
  }

  const koRounds = Math.max(1, Math.round(Math.log2(shape.slots)))
  const koRules = Array.from({ length: koRounds }, (_, i) => ({
    stageType: 1, roundNum: i + 1, rule: { ...KO_RULE },
  }))
  const payload = {
    name,
    location: '混沌测试场地（自动创建，勿用于正式比赛）',
    sportType: 1,
    participantType: 1,
    tournamentType: shape.tournamentType,
    knockoutSlots: shape.slots,
    roundRobinRounds: shape.rr || 1,
    rule: { ...VOLLEY_RULE },
    roundRuleEnabled: true,
    roundRules: shape.tournamentType === 1
      ? [{ stageType: 0, roundNum: 0, rule: { ...VOLLEY_RULE } }, ...koRules]
      : koRules,
    thirdPlaceEnabled: shape.slots >= 4,
    thirdPlaceRule: { ...KO_RULE },
    teams,
  }
  if (shape.tournamentType === 1) payload.qualifiersPerGroup = shape.qualifiers
  if (withPasswords) {
    payload.refereePassword = '20261029'
    payload.adminRefereePassword = '20261030'
  }
  return payload
}

class Tournament {
  constructor(id, name, owner, shape) {
    this.id = id
    this.name = name
    this.owner = owner
    this.shape = shape
    this.divisionId = null
    this.rule = { ...VOLLEY_RULE }
    this.thirdPlaceRule = { ...KO_RULE }
    this.roundRules = []
    this.status = 0
    this.archived = false
    this.knockoutGenerated = false
    this.passwords = { scorer: '20261029', admin: '20261030' }
    this.epoch = 1
    this.grants = new Map()
    this.teams = null
    this.teamsAt = 0
    this.matchesFinished = 0
    this.matchesAttempted = 0
    this.phase = 'new'
    this.lastUsed = 0
    this.notes = []
  }

  async refreshMeta(worker) {
    const r = await call({
      action: 'tournament.detail',
      tier: 'support',
      worker,
      path: `/api/v1/tournaments/${this.id}`,
      token: this.owner.token,
      expect: { kind: 'ok' },
      capture: false,
    })
    if (r.ok) {
      const d = r.data.data
      this.status = d.status
      this.archived = Boolean(d.archived)
      this.knockoutGenerated = Boolean(d.knockoutGenerated)
      const div = (d.divisions || [])[0]
      if (div) {
        this.divisionId = div.divisionId
        this.knockoutGenerated = Boolean(div.knockoutGenerated)
        this.rule = {
          bestOf: div.bestOf, gamesToWin: div.gamesToWin, pointsToWin: div.pointsToWin,
          decidingPointsToWin: div.decidingPointsToWin, enableDeuce: div.enableDeuce,
          capPoint: div.capPoint, forceFullGames: Boolean(div.forceFullGames),
        }
      }
      if (Array.isArray(d.roundRules)) {
        this.roundRules = d.roundRules
        const g = d.roundRules.find((x) => x.stageType === 0)
        if (g) this.rule = ruleFromRow(g) || this.rule
        const ko = d.roundRules.find((x) => x.stageType === 1 && x.roundNum === 1)
        if (ko) this.koRule = ruleFromRow(ko)
      }
      if (this.status === 2) this.phase = this.archived ? 'archived' : 'finished'
      else if (this.knockoutGenerated) this.phase = 'knockout'
    }
    return r
  }

  async loadTeams(worker, force = false) {
    if (this.teams && !force && Date.now() - this.teamsAt < 30000) return this.teams
    const r = await call({
      action: 'teams.get',
      tier: 'support',
      worker,
      path: `/api/v1/tournaments/${this.id}/teams`,
      token: this.owner.token,
      expect: { kind: 'ok' },
      capture: false,
    })
    if (r.ok) {
      this.teams = r.data.data.teams || []
      this.teamsAt = Date.now()
    }
    return this.teams || []
  }

  teamOf(participantId) {
    return (this.teams || []).find((t) => t.id === participantId) || null
  }

  async ensureGrant(user, role, worker) {
    const cached = this.grants.get(user.id)
    if (cached && cached.epoch === this.epoch) return cached.role
    const password = role === 'ADMIN' ? this.passwords.admin : this.passwords.scorer
    const r = await call({
      action: 'referee.auth',
      tier: 'support',
      worker,
      method: 'POST',
      path: `/api/v1/tournaments/${this.id}/referee-auth`,
      token: user.token,
      body: { password },
      expect: { kind: 'observed' },
      capture: false,
    })
    if (!r.ok) {
      if (String(r.message || '').includes('尝试次数过多') || String(r.message || '').includes('锁定')) {
        lockedOut.add(user.id)
      }
      return null
    }
    const granted = r.data.data.grantRole
    this.grants.set(user.id, { role: granted, epoch: this.epoch })
    return granted
  }
}

async function createTournament(owner, shape, index, opts = {}) {
  const name = `CHAOS_${cfg.runId}_${String(index).padStart(3, '0')}_${shape.key}`
  const payload = buildCreatePayload(shape, name, opts.withPasswords !== false)
  const r = await call({
    action: 'tournament.create',
    tier: 'setup',
    method: 'POST',
    path: '/api/v1/tournaments',
    token: owner.token,
    body: payload,
    bodyPreview: false,
    expect: { kind: 'ok' },
    capture: false,
  })
  if (!r.ok) throw new Error(`创建赛事失败: ${name} ${r.status} ${r.message}`)
  const t = new Tournament(r.data.data.tournamentId, name, owner, shape)
  stats.tournamentsCreated++
  await t.refreshMeta('setup')
  return t
}

// ============================== 比赛模型 ==============================

function ruleFromRow(row) {
  if (!row) return null
  return {
    bestOf: row.bestOf, gamesToWin: row.gamesToWin, pointsToWin: row.pointsToWin,
    decidingPointsToWin: row.decidingPointsToWin, enableDeuce: row.enableDeuce,
    capPoint: row.capPoint, forceFullGames: Boolean(row.forceFullGames),
  }
}

function effectiveRule(t, m) {
  if (m.matchRole === 1 && t.thirdPlaceRule) return t.thirdPlaceRule
  if (m.stageType === 0) return t.rule
  const hit = (t.roundRules || []).find((x) => x.stageType === 1 && x.roundNum === m.roundNum)
  return hit ? (ruleFromRow(hit) || t.koRule || t.rule) : (t.koRule || t.rule)
}

function buildFinish(t, m, opts = {}) {
  const rule = effectiveRule(t, m) || t.rule
  const bestOf = rule.bestOf || 3
  const need = rule.gamesToWin || Math.floor(bestOf / 2) + 1
  const winner = opts.winner || (chance(0.5) ? 'left' : 'right')
  const forceFull = Boolean(rule.forceFullGames) && bestOf === 3 && !opts.retired
  const games = []

  const score = (isDecider) => {
    const target = isDecider ? (rule.decidingPointsToWin || 15) : (rule.pointsToWin || 25)
    const style = rint(4)
    if (style === 0 && rule.enableDeuce) return [target + 2, target]
    if (style === 1) return [target, Math.max(0, target - 9)]
    if (style === 2) return [target, Math.max(0, target - 5)]
    return [target, Math.max(0, target - 2)]
  }

  const pushGame = (gameWinner, isDecider) => {
    const [ws, ls] = score(isDecider)
    const leftIsWinner = gameWinner === 'left'
    games.push({
      gameNo: games.length + 1,
      leftScore: leftIsWinner ? ws : ls,
      rightScore: leftIsWinner ? ls : ws,
      winnerSide: gameWinner,
    })
  }

  if (forceFull) {
    // 打满三局：胜方 2:1（第 1、3 局胜）
    for (let i = 1; i <= 3; i++) {
      const gameWinner = (i === 2 ? (winner === 'left' ? 'right' : 'left') : winner)
      pushGame(gameWinner, i === 3)
    }
  } else {
    // 常规：胜方连下 need 局，之后负方追回 0~2 局（bestOf 允许范围内）
    for (let i = 1; i <= need; i++) pushGame(winner, false)
    const extra = Math.min(bestOf - need, opts.extraGames ?? 0)
    for (let i = 0; i < extra; i++) pushGame(winner === 'left' ? 'right' : 'left', false)
  }

  const leftWins = games.filter((g) => g.winnerSide === 'left').length
  const rightWins = games.length - leftWins
  return {
    winnerSide: winner,
    leftScore: leftWins,
    rightScore: rightWins,
    leftGameWins: leftWins,
    rightGameWins: rightWins,
    gameScores: games,
  }
}

function buildRetiredFinish(t, m) {
  const rule = effectiveRule(t, m) || t.rule
  const need = rule.gamesToWin || 2
  const winner = chance(0.5) ? 'left' : 'right'
  return {
    winnerSide: winner,
    leftScore: winner === 'left' ? need : 0,
    rightScore: winner === 'right' ? need : 0,
    retiredSide: winner === 'left' ? 'right' : 'left',
    leftGameWins: winner === 'left' ? need : 0,
    rightGameWins: winner === 'right' ? need : 0,
    gameScores: [
      { gameNo: 1, leftScore: 25, rightScore: 18, winnerSide: 'left' },
      { gameNo: 2, leftScore: 11, rightScore: 7, winnerSide: 'left' },
    ],
  }
}

async function fetchMatches(t, worker, token) {
  const out = []
  if (t.shape.tournamentType !== 0) {
    const g = await call({
      action: 'groups.get',
      tier: 'support',
      worker,
      path: `/api/v1/tournaments/${t.id}/groups`,
      token: token || t.owner.token,
      expect: { kind: 'any' },
      capture: false,
    })
    if (g.ok && g.data?.data?.groups) {
      for (const grp of g.data.data.groups) {
        for (const m of grp.matches || []) out.push({ ...m, _src: 'group', _groupNo: grp.groupNo })
      }
      t.groupSize = g.data.data.groupSize
    }
  }
  const b = await call({
    action: 'bracket.get',
    tier: 'support',
    worker,
    path: `/api/v1/tournaments/${t.id}/bracket`,
    token: token || t.owner.token,
    expect: { kind: 'any' },
    capture: false,
  })
  if (b.ok && b.data?.data?.matches) {
    for (const m of b.data.data.matches) {
      if (!out.some((x) => x.id === m.id)) out.push({ ...m, _src: 'knockout' })
    }
    t.knockoutGenerated = Boolean(b.data.data.knockoutGenerated)
  }
  return out
}

function readyMatches(matches) {
  return matches.filter((m) => m.status === 0 && m.leftPlayerId && m.rightPlayerId)
}

function allFinished(matches) {
  return matches.length > 0 && matches.every((m) => m.status === 2 || m.status === 3)
}

// ============================== 播放一场比赛 ==============================

async function playMatch(t, m, user, opts = {}) {
  const worker = opts.worker || 'match'
  const role = opts.role || 'SCORER'
  await t.ensureGrant(user, role, worker)
  await t.loadTeams(worker)
  t.matchesAttempted++
  stats.matchesAttempted++

  const token = `lock_${user.key}_${Date.now()}_${rint(1e6)}`
  const lock = await call({
    action: 'match.lock',
    tier: 'match',
    worker,
    method: 'POST',
    path: `/api/v1/matches/${m.id}/lock`,
    token: user.token,
    body: { lockToken: token },
    expect: { kind: 'observed' },
    capture: false,
  })
  if (!lock.ok || !lock.data?.data?.success) return false

  if (opts.lineup !== false && t.shape.tournamentType === 1 && chance(0.5)) {
    await saveValidLineup(t, m, user, token, worker)
  }

  if (opts.events !== false && chance(0.35)) {
    await call({
      action: 'match.events.save',
      tier: 'match',
      worker,
      method: 'PUT',
      path: `/api/v1/matches/${m.id}/events`,
      token: user.token,
      headers: { 'X-Match-Lock-Token': token },
      body: {
        events: [1, 2, 3].map((n) => ({
          eventSeq: n, eventType: 'score_snapshot', gameNo: 1,
          leftScore: n, rightScore: n - 1, serveSide: 'left',
          payloadJson: JSON.stringify({ type: 'score_snapshot', seq: n }),
        })),
      },
      expect: { kind: 'observed' },
      capture: false,
    })
  }

  const body = opts.retired ? buildRetiredFinish(t, m) : buildFinish(t, m, opts)
  const finish = await call({
    action: 'match.finish',
    tier: 'match',
    worker,
    method: 'PUT',
    path: `/api/v1/matches/${m.id}/finish`,
    token: user.token,
    headers: { 'X-Match-Lock-Token': token },
    body,
    expect: { kind: 'ok' },
    tolerate: ['比赛已结束', '执裁会话已失效'],
    capture: false,
  })

  if (finish.ok) {
    t.matchesFinished++
    stats.matchesFinished++
    if (!opts.skipRelease) {
      await call({
        action: 'match.release',
        tier: 'match',
        worker,
        method: 'POST',
        path: `/api/v1/matches/${m.id}/release`,
        token: user.token,
        body: { lockToken: token },
        expect: { kind: 'any' },
        capture: false,
      })
    }
  }
  return finish.ok
}

async function saveValidLineup(t, m, user, lockToken, worker) {
  const left = t.teamOf(m.leftPlayerId)
  const right = t.teamOf(m.rightPlayerId)
  if (!left || !right || (left.members || []).length < 6 || (right.members || []).length < 6) return
  const courtOf = (team) => (team.members || []).filter((x) => !x.libero).slice(0, 6).map((x) => x.id)
  const lineupOf = (team) => {
    const court = courtOf(team)
    const libero = (team.members || []).find((x) => x.libero)
    return {
      court,
      // 自由人绑定必须同时给出合法对位搭档（2/3 号位互为对位）
      middlePairIndexes: libero ? [2, 3] : [],
      libero1Id: libero?.id || '',
      libero2Id: '',
    }
  }
  await call({
    action: 'match.lineup.save',
    tier: 'match',
    worker,
    method: 'PUT',
    path: `/api/v1/matches/${m.id}/lineup-config`,
    token: user.token,
    headers: { 'X-Match-Lock-Token': lockToken },
    body: { gameNo: 1, serveSide: 'left', left: lineupOf(left), right: lineupOf(right) },
    expect: { kind: 'observed' },
    capture: false,
  })
}

// ============================== 驱动整届赛事 ==============================

async function playOneRound(t, worker, limit = 2) {
  const scorer = pick(liveScorers())
  const admin = pick(users.admins)
  const matches = await fetchMatches(t, worker, t.owner.token)
  const ready = readyMatches(matches)
  if (ready.length) {
    const slice = ready.slice(0, limit)
    const results = await Promise.all(slice.map((m) => playMatch(t, m, scorer, { worker })))
    return { played: results.filter(Boolean).length, total: matches.length, ready: ready.length }
  }

  const groupMatches = matches.filter((m) => m.stageType === 0)
  const groupDone = groupMatches.length > 0 && groupMatches.every((m) => m.status === 2 || m.status === 3)
  if (groupDone && !t.knockoutGenerated) {
    const gen = await generateKnockout(t, admin, worker)
    return { played: 0, total: matches.length, ready: 0, generated: gen }
  }

  if (allFinished(matches)) return { played: 0, total: matches.length, ready: 0, done: true }
  return { played: 0, total: matches.length, ready: 0, stalled: true }
}

async function generateKnockout(t, admin, worker) {
  const r = await call({
    action: 'knockout.generate',
    tier: 'support',
    worker,
    method: 'POST',
    path: `/api/v1/tournaments/${t.id}/generate-knockout`,
    token: admin.token,
    body: {},
    expect: { kind: 'observed' },
    capture: false,
  })
  if (r.ok) {
    t.knockoutGenerated = true
    t.phase = 'knockout'
    return true
  }
  if (String(r.message || '').includes('同分')) {
    return fillOverridesAndGenerate(t, admin, worker)
  }
  return false
}

async function fillOverridesAndGenerate(t, admin, worker) {
  const s = await call({
    action: 'standings.get',
    tier: 'support',
    worker,
    path: `/api/v1/tournaments/${t.id}/group-standings`,
    token: admin.token,
    expect: { kind: 'ok' },
    capture: false,
  })
  if (!s.ok) return false
  const overrides = []
  for (const g of s.data.data.groups || []) {
    for (const row of g.standings || []) {
      // 只提交出线线内的待裁定槽位：后端要求恰好覆盖 requiredSlots，全量提交 tieUnresolved 会超交线外 rank 被 400 拒绝（夜测 R9×24 根因）
      if (row.tieUnresolved && row.rank <= t.shape.qualifiers) overrides.push({ groupNo: g.groupNo, rankSlot: row.rank, playerId: row.playerId })
    }
  }
  if (!overrides.length) return false
  const put = await call({
    action: 'qualification.overrides.put',
    tier: 'support',
    worker,
    method: 'PUT',
    path: `/api/v1/tournaments/${t.id}/qualification-overrides`,
    token: admin.token,
    body: { overrides },
    expect: { kind: 'ok' },
    capture: false,
  })
  if (!put.ok) return false
  const gen = await call({
    action: 'knockout.generate',
    tier: 'support',
    worker,
    method: 'POST',
    path: `/api/v1/tournaments/${t.id}/generate-knockout`,
    token: admin.token,
    body: {},
    expect: { kind: 'ok' },
    capture: false,
  })
  if (gen.ok) t.knockoutGenerated = true
  return gen.ok
}

async function driveTournament(t, worker, maxMatches = 8) {
  let played = 0
  for (let i = 0; i < maxMatches; i++) {
    const r = await playOneRound(t, worker, 2)
    played += r.played
    if (r.done || r.stalled) break
    if (!r.played && !r.generated) break
    await jitter()
  }
  if (played) t.lastUsed = Date.now()
  return played
}

// ============================== 探针巡演 ==============================

async function probeTour() {
  consoleLog('===== 探针巡演开始：逐条遍历边界动作 =====')
  const creator = users.creators[0]
  const admin = users.admins[0]
  const scorer = users.scorers[0]
  const scorer2 = users.scorers[1]
  const stranger = users.strangers[0]

  // -------- 创建参数边界 --------
  const base = buildCreatePayload(SHAPES.s6, `CHAOS_${cfg.runId}_PROBE_INVALID`)
  await call({
    action: 'create.probe.emptyName', tier: 'probe', method: 'POST', path: '/api/v1/tournaments',
    token: creator.token, body: { ...base, name: '' }, expect: { kind: 'reject', status: 400, msg: '赛事名称不能为空' }, capture: false,
  })
  await call({
    action: 'create.probe.longName', tier: 'probe', method: 'POST', path: '/api/v1/tournaments',
    token: creator.token, body: { ...base, name: 'x'.repeat(129) }, expect: { kind: 'reject', status: 400 }, capture: false,
  })
  await call({
    action: 'create.probe.adminOnly', tier: 'probe', method: 'POST', path: '/api/v1/tournaments',
    token: creator.token, body: { ...base, name: `CHAOS_${cfg.runId}_P_ADMINONLY`, refereePassword: null }, expect: { kind: 'reject', status: 400 }, capture: false,
  })
  await call({
    action: 'create.probe.samePasswords', tier: 'probe', method: 'POST', path: '/api/v1/tournaments',
    token: creator.token, body: { ...base, name: `CHAOS_${cfg.runId}_P_SAME`, refereePassword: '20261029', adminRefereePassword: '20261029' },
    expect: { kind: 'reject', status: 400, msg: '赛务编排密码不可与裁判密码相同' }, capture: false,
  })
  await call({
    action: 'create.probe.shortPassword', tier: 'probe', method: 'POST', path: '/api/v1/tournaments',
    token: creator.token, body: { ...base, name: `CHAOS_${cfg.runId}_P_SHORT`, refereePassword: '1234567' },
    expect: { kind: 'reject', status: 400, msg: '裁判密码必须不少于8位数字' }, capture: false,
  })
  await call({
    action: 'create.probe.letterPassword', tier: 'probe', method: 'POST', path: '/api/v1/tournaments',
    token: creator.token, body: { ...base, name: `CHAOS_${cfg.runId}_P_LETTER`, refereePassword: 'abcdefgh1' },
    expect: { kind: 'reject', status: 400 }, capture: false,
  })

  // -------- 主探针赛事 --------
  const t = await createTournament(creator, SHAPES.s6, 900)
  fixtures.push(t)
  const tid = t.id
  await t.loadTeams('probe', true)

  // 无密码赛事：首次配置必须给执裁密码
  const noPw = await createTournament(creator, SHAPES.s6, 901, { withPasswords: false })
  fixtures.push(noPw)
  await call({
    action: 'referee.password.firstWithoutScorer', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${noPw.id}/referee-password`,
    token: creator.token, body: { adminPassword: '20261030' }, expect: { kind: 'reject', status: 400, msg: '必须提供现场执裁密码' }, capture: false,
  })

  // -------- 裁判认证与名单分级 --------
  await call({
    action: 'referee.auth.anonymous', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/referee-auth`,
    body: { password: '20261029' }, expect: { kind: 'reject', status: 401 }, capture: false,
  })
  await call({
    action: 'referee.auth.wrong', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/referee-auth`,
    token: scorer.token, body: { password: '00000000' }, expect: { kind: 'reject', status: 400, msg: '裁判密码错误' }, capture: false,
  })
  const authScorer = await call({
    action: 'referee.auth.scorer', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/referee-auth`,
    token: scorer.token, body: { password: t.passwords.scorer }, expect: { kind: 'ok' }, capture: false,
  })
  if (authScorer.ok) {
    const d = authScorer.data.data
    recordProbe('referee.auth.scorer.scope', d.grantRole === 'SCORER' && Array.isArray(d.referees) && d.referees.length === 0,
      `grantRole=${d.grantRole} referees=${(d.referees || []).length}`)
  }
  const authAdmin = await call({
    action: 'referee.auth.admin', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/referee-auth`,
    token: admin.token, body: { password: t.passwords.admin }, expect: { kind: 'ok' }, capture: false,
  })
  if (authAdmin.ok) {
    const d = authAdmin.data.data
    const names = (d.referees || []).map((x) => x.userId)
    recordProbe('referee.auth.admin.scope', d.grantRole === 'ADMIN' && names.includes(scorer.id) && !names.includes(creator.id),
      `grantRole=${d.grantRole} refereeIds=${names.join(',')}`)
  }
  const promote = await call({
    action: 'referee.auth.promote', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/referee-auth`,
    token: scorer2.token, body: { password: t.passwords.scorer }, expect: { kind: 'ok' }, capture: false,
  })
  const promoteAdmin = await call({
    action: 'referee.auth.promoteToAdmin', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/referee-auth`,
    token: scorer2.token, body: { password: t.passwords.admin }, expect: { kind: 'ok' }, capture: false,
  })
  recordProbe('referee.auth.promote', promote.ok && promoteAdmin.ok && promoteAdmin.data.data.grantRole === 'ADMIN',
    `before=${promote.data?.data?.grantRole} after=${promoteAdmin.data?.data?.grantRole}`)
  const noDowngrade = await call({
    action: 'referee.auth.noDowngrade', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/referee-auth`,
    token: scorer2.token, body: { password: t.passwords.scorer }, expect: { kind: 'ok' }, capture: false,
  })
  recordProbe('referee.auth.noDowngrade', noDowngrade.ok && noDowngrade.data.data.grantRole === 'ADMIN',
    `role=${noDowngrade.data?.data?.grantRole}`)

  await call({
    action: 'referee.list.anonymous', tier: 'probe', path: `/api/v1/tournaments/${tid}/referees`,
    expect: { kind: 'reject', status: 401 }, capture: false,
  })
  const listCreator = await call({
    action: 'referee.list.creator', tier: 'probe', path: `/api/v1/tournaments/${tid}/referees`,
    token: creator.token, expect: { kind: 'ok' }, capture: false,
  })
  if (listCreator.ok) {
    const ids = (listCreator.data.data || []).map((x) => x.userId)
    recordProbe('referee.list.creatorScope', !ids.includes(creator.id), `ids=${ids.join(',')}`)
  }
  const listAdmin = await call({
    action: 'referee.list.admin', tier: 'probe', path: `/api/v1/tournaments/${tid}/referees`,
    token: admin.token, expect: { kind: 'ok' }, capture: false,
  })
  if (listAdmin.ok) {
    const roles = (listAdmin.data.data || []).map((x) => x.grantRole)
    recordProbe('referee.list.adminOnlyScorer', roles.every((r) => r === 'SCORER'), `roles=${roles.join(',')}`)
  }
  await call({
    action: 'referee.list.scorer', tier: 'probe', path: `/api/v1/tournaments/${tid}/referees`,
    token: scorer.token, expect: { kind: 'reject', status: 400, msg: '仅创建者或赛务管理员可查看' }, capture: false,
  })
  await call({
    action: 'referee.list.stranger', tier: 'probe', path: `/api/v1/tournaments/${tid}/referees`,
    token: stranger.token, expect: { kind: 'reject', status: 400 }, capture: false,
  })

  // 移除分级
  await call({
    action: 'referee.remove.adminRemovesAdmin', tier: 'probe', method: 'DELETE', path: `/api/v1/tournaments/${tid}/referees/${scorer2.id}`,
    token: admin.token, expect: { kind: 'reject', status: 400, msg: '赛务管理员仅可移除现场执裁裁判' }, capture: false,
  })
  await call({
    action: 'referee.remove.removeCreator', tier: 'probe', method: 'DELETE', path: `/api/v1/tournaments/${tid}/referees/${creator.id}`,
    token: creator.token, expect: { kind: 'reject', status: 400, msg: '不能移除赛事创建者' }, capture: false,
  })
  await call({
    action: 'referee.remove.adminRemovesScorer', tier: 'probe', method: 'DELETE', path: `/api/v1/tournaments/${tid}/referees/${scorer.id}`,
    token: admin.token, expect: { kind: 'ok' }, capture: false,
  })
  t.grants.delete(scorer.id)

  // 被移除者不能执裁
  const m0 = (await fetchMatches(t, 'probe'))[0]
  if (m0) {
    const denied = await call({
      action: 'match.lock.afterRevoke', tier: 'probe', method: 'POST', path: `/api/v1/matches/${m0.id}/lock`,
      token: scorer.token, body: { lockToken: 'probe_revoked' }, expect: { kind: 'reject', status: 403 }, capture: false,
    })
    recordProbe('revoke.blocksLock', !denied.ok, `status=${denied.status} msg=${denied.message}`)
  }

  // 改密权限与精准吊销
  await call({
    action: 'referee.password.adminCannot', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/referee-password`,
    token: admin.token, body: { password: '20269999' }, expect: { kind: 'reject', status: 400, msg: '只有创建者可以修改裁判密码' }, capture: false,
  })
  await call({
    action: 'referee.password.sameAsOther', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/referee-password`,
    token: creator.token, body: { password: '20261030' }, expect: { kind: 'reject', status: 400, msg: '两级密码不可相同' }, capture: false,
  })
  const changeScorer = await call({
    action: 'referee.password.changeScorer', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/referee-password`,
    token: creator.token, body: { password: '20269991' }, expect: { kind: 'ok' }, capture: false,
  })
  if (changeScorer.ok) {
    t.passwords.scorer = '20269991'
    t.epoch++
    t.grants.clear()
    const listAfter = await call({
      action: 'referee.list.afterScorerPwChange', tier: 'probe', path: `/api/v1/tournaments/${tid}/referees`,
      token: creator.token, expect: { kind: 'ok' }, capture: false,
    })
    if (listAfter.ok) {
      const roles = (listAfter.data.data || []).map((x) => x.grantRole)
      recordProbe('revoke.scopedToScorerOnly', roles.length > 0 && roles.every((r) => r === 'ADMIN'), `roles=${roles.join(',')}`)
    }
  }
  const changeAdmin = await call({
    action: 'referee.password.changeAdmin', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/referee-password`,
    token: creator.token, body: { adminPassword: '20269992' }, expect: { kind: 'ok' }, capture: false,
  })
  if (changeAdmin.ok) {
    t.passwords.admin = '20269992'
    t.epoch++
    t.grants.clear()
  }

  // -------- 队伍名单边界 --------
  const team = (t.teams || [])[0]
  if (team) {
    await call({
      action: 'teams.get.anonymous', tier: 'probe', path: `/api/v1/tournaments/${tid}/teams`,
      expect: { kind: 'ok' }, capture: false,
    })
    await call({
      action: 'team.rename.blank', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/teams/${team.id}`,
      token: creator.token, body: { name: '  ' }, expect: { kind: 'reject', status: 400, msg: '队名不能为空' }, capture: false,
    })
    await call({
      action: 'team.rename.tooLong', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/teams/${team.id}`,
      token: creator.token, body: { name: '超长队名'.repeat(30) },
      expect: { kind: 'reject', status: 400, msg: '队名不能超过' }, capture: false,
    })
    const members = team.members || []
    if (members.length >= 2) {
      await call({
        action: 'team.add.duplicateJersey', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/teams/${team.id}`,
        token: creator.token, body: { addMembers: [{ name: '撞号者', jerseyNumber: members[1].jerseyNumber }] },
        expect: { kind: 'reject', status: 400, msg: '已被使用' }, capture: false,
      })
      await call({
        action: 'team.add.zeroJersey', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/teams/${team.id}`,
        token: creator.token, body: { addMembers: [{ name: '零号', jerseyNumber: 0 }] },
        expect: { kind: 'reject', status: 400, msg: '有效球衣号码' }, capture: false,
      })
      await call({
        action: 'team.update.twoCaptains', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/teams/${team.id}`,
        token: creator.token, body: { updateMembers: members.slice(0, 2).map((x) => ({ memberId: x.id, captain: true })) },
        expect: { kind: 'reject', status: 400, msg: '同一请求只能将一名队员设为队长' }, capture: false,
      })
      await call({
        action: 'team.update.unsetCaptainOnly', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/teams/${team.id}`,
        token: creator.token, body: { updateMembers: [{ memberId: members[0].id, captain: false }] },
        expect: { kind: 'reject', status: 400, msg: '全队必须有且仅有1名队长' }, capture: false,
      })
      await call({
        action: 'team.delete.allMembers', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/teams/${team.id}`,
        token: creator.token, body: { removeMemberIds: members.map((x) => x.id) },
        expect: { kind: 'reject', status: 400, msg: '队伍至少保留1名队员' }, capture: false,
      })
      await call({
        action: 'team.delete.unknownMember', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/teams/${team.id}`,
        token: creator.token, body: { removeMemberIds: ['not-exist-member'] },
        expect: { kind: 'reject', status: 400, msg: '队员不存在' }, capture: false,
      })
      const atomic = await call({
        action: 'team.update.captainSwapAtomic', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/teams/${team.id}`,
        token: creator.token,
        body: { removeMemberIds: [members[0].id], updateMembers: [{ memberId: members[1].id, captain: true }] },
        expect: { kind: 'ok' }, capture: false,
      })
      recordProbe('team.captainSwapAtomic', atomic.ok, `status=${atomic.status} msg=${atomic.message || ''}`)
      await call({
        action: 'team.update.byScorer', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/teams/${team.id}`,
        token: scorer.token, body: { name: '无权改名' }, expect: { kind: 'reject', status: 400 }, capture: false,
      })
    }
  }

  // -------- 排名配置边界 --------
  await call({
    action: 'ranking.get.anonymous', tier: 'probe', path: `/api/v1/tournaments/${tid}/ranking-config`,
    expect: { kind: 'ok' }, capture: false,
  })
  await call({
    action: 'ranking.put.byScorer', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/ranking-config`,
    token: scorer.token, body: { template: 'CUSTOM', priorities: ['MATCH_WIN_RATE'] }, expect: { kind: 'reject', status: 400 }, capture: false,
  })
  await call({
    action: 'ranking.put.emptyPriorities', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/ranking-config`,
    token: creator.token, body: { template: 'CUSTOM', priorities: [] }, expect: { kind: 'observed' }, capture: false,
  })
  await call({
    action: 'ranking.put.duplicatePriority', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/ranking-config`,
    token: creator.token, body: { template: 'CUSTOM', priorities: ['MATCH_WIN_RATE', 'MATCH_WIN_RATE'] }, expect: { kind: 'reject', status: 400 }, capture: false,
  })
  await call({
    action: 'ranking.put.unknownPriority', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/ranking-config`,
    token: creator.token, body: { template: 'CUSTOM', priorities: ['notARealMetric'] }, expect: { kind: 'reject', status: 400 }, capture: false,
  })
  await call({
    action: 'ranking.put.valid', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/ranking-config`,
    token: creator.token, body: { template: 'CUSTOM', priorities: ['MATCH_WIN_RATE', 'NET_POINTS'] }, expect: { kind: 'ok' }, capture: false,
  })
  await call({
    action: 'qualification.overrides.beforeGroupDone', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/qualification-overrides`,
    token: creator.token, body: { overrides: [{ groupNo: 1, rankSlot: 1, playerId: (t.teams || [])[0]?.id }] },
    expect: { kind: 'reject', status: 400, msg: '小组赛尚未全部完赛' }, capture: false,
  })
  await call({
    action: 'knockout.preview.byScorer', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/knockout-preview`,
    token: scorer.token, expect: { kind: 'reject', status: 400 }, capture: false,
  })
  await call({
    action: 'knockout.preview.beforeGroupDone', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/knockout-preview`,
    token: creator.token, expect: { kind: 'reject', status: 400, msg: '小组赛尚未全部完赛' }, capture: false,
  })
  await call({
    action: 'knockout.generate.byScorer', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/generate-knockout`,
    token: scorer.token, body: {}, expect: { kind: 'reject', status: 400 }, capture: false,
  })

  // -------- 比赛与锁边界（用第一场小组赛） --------
  const firstMatch = (await fetchMatches(t, 'probe'))[0]
  if (firstMatch) {
    // 前面的改密已吊销全部授权，先重新认证，保证后续锁/写探针测的是「有权限的裁判」
    await t.ensureGrant(scorer2, 'SCORER', 'probe')
    const thirdScorer = users.scorers[2]
    await t.ensureGrant(thirdScorer, 'SCORER', 'probe')
    await call({
      action: 'match.lock.anonymous', tier: 'probe', method: 'POST', path: `/api/v1/matches/${firstMatch.id}/lock`,
      body: { lockToken: 'anon' }, expect: { kind: 'reject', status: 401 }, capture: false,
    })
    await call({
      action: 'match.lock.stranger', tier: 'probe', method: 'POST', path: `/api/v1/matches/${firstMatch.id}/lock`,
      token: stranger.token, body: { lockToken: 'stranger' }, expect: { kind: 'reject', status: 403 }, capture: false,
    })
    const lock1 = await call({
      action: 'match.lock.scorer', tier: 'probe', method: 'POST', path: `/api/v1/matches/${firstMatch.id}/lock`,
      token: scorer2.token, body: { lockToken: 'probe_l1' }, expect: { kind: 'ok' }, capture: false,
    })
    recordProbe('match.lock.first', lock1.ok && lock1.data.data.success === true, `success=${lock1.data?.data?.success}`)
    const lock2 = await call({
      action: 'match.lock.conflict', tier: 'probe', method: 'POST', path: `/api/v1/matches/${firstMatch.id}/lock`,
      token: thirdScorer.token, body: { lockToken: 'probe_l2' }, expect: { kind: 'ok' }, capture: false,
    })
    recordProbe('match.lock.mutex', lock2.ok && lock2.data.data.success === false, `success=${lock2.data?.data?.success}`)
    const preempt = await call({
      action: 'match.lock.sameUserPreempt', tier: 'probe', method: 'POST', path: `/api/v1/matches/${firstMatch.id}/lock`,
      token: scorer2.token, body: { lockToken: 'probe_l3' }, expect: { kind: 'ok' }, capture: false,
    })
    recordProbe('match.lock.kicked', preempt.ok && preempt.data.data.kicked === true, `kicked=${preempt.data?.data?.kicked}`)
    await call({
      action: 'match.heartbeat.wrongToken', tier: 'probe', method: 'POST', path: `/api/v1/matches/${firstMatch.id}/heartbeat`,
      token: scorer2.token, body: { lockToken: 'wrong' }, expect: { kind: 'ok' }, capture: false,
    })
    await call({
      action: 'match.finish.noLockToken', tier: 'probe', method: 'PUT', path: `/api/v1/matches/${firstMatch.id}/finish`,
      token: scorer2.token, body: buildFinish(t, firstMatch), expect: { kind: 'reject', status: 403 }, capture: false,
    })
    await call({
      action: 'match.finish.wrongWinner', tier: 'probe', method: 'PUT', path: `/api/v1/matches/${firstMatch.id}/finish`,
      token: scorer2.token, headers: { 'X-Match-Lock-Token': 'probe_l3' },
      body: { ...buildFinish(t, firstMatch), winnerSide: 'up' }, expect: { kind: 'reject', status: 400 }, capture: false,
    })
    await call({
      action: 'match.finish.tieGame', tier: 'probe', method: 'PUT', path: `/api/v1/matches/${firstMatch.id}/finish`,
      token: scorer2.token, headers: { 'X-Match-Lock-Token': 'probe_l3' },
      body: { winnerSide: 'left', leftScore: 2, rightScore: 1, leftGameWins: 2, rightGameWins: 1, gameScores: [
        { gameNo: 1, leftScore: 21, rightScore: 21, winnerSide: 'left' },
        { gameNo: 2, leftScore: 21, rightScore: 10, winnerSide: 'left' },
        { gameNo: 3, leftScore: 15, rightScore: 9, winnerSide: 'left' },
      ] }, expect: { kind: 'reject', status: 400 }, capture: false,
    })
    const finishOk = await call({
      action: 'match.finish.valid', tier: 'probe', method: 'PUT', path: `/api/v1/matches/${firstMatch.id}/finish`,
      token: scorer2.token, headers: { 'X-Match-Lock-Token': 'probe_l3' }, body: buildFinish(t, firstMatch),
      expect: { kind: 'ok' }, capture: false,
    })
    recordProbe('match.finish.first', finishOk.ok, `status=${finishOk.status} msg=${finishOk.message || ''}`)
    await call({
      action: 'match.finish.duplicate', tier: 'probe', method: 'PUT', path: `/api/v1/matches/${firstMatch.id}/finish`,
      token: scorer2.token, headers: { 'X-Match-Lock-Token': 'probe_l3' }, body: buildFinish(t, firstMatch),
      expect: { kind: 'reject', status: [400, 403] }, capture: false,
    })
    await call({
      action: 'match.restart.byScorerFinished', tier: 'probe', method: 'PUT', path: `/api/v1/matches/${firstMatch.id}/restart`,
      token: scorer2.token, headers: { 'X-Match-Lock-Token': 'probe_l3' },
      expect: { kind: 'reject', status: 400, msg: '已完赛的比赛仅赛务管理员或创建者可重开' }, capture: false,
    })
    await t.ensureGrant(admin, 'ADMIN', 'probe')
    const restartToken = 'probe_restart'
    const restartLock = await call({
      action: 'match.restart.lock', tier: 'probe', method: 'POST', path: `/api/v1/matches/${firstMatch.id}/lock`,
      token: admin.token, body: { lockToken: restartToken }, expect: { kind: 'observed' }, capture: false,
    })
    await call({
      action: 'match.restart.byAdmin', tier: 'probe', method: 'PUT', path: `/api/v1/matches/${firstMatch.id}/restart`,
      token: admin.token, headers: { 'X-Match-Lock-Token': restartToken },
      expect: restartLock.ok && restartLock.data?.data?.success ? { kind: 'ok' } : { kind: 'observed' }, capture: false,
    })
    await call({
      action: 'match.report.sealBeforeFinish', tier: 'probe', method: 'PUT', path: `/api/v1/matches/${firstMatch.id}/report-seal`,
      token: scorer2.token, expect: { kind: 'observed' }, capture: false,
    })
  }

  // -------- 打完小组赛：锁定 / 出线 / 生成 --------
  consoleLog('  探针赛事：驱动小组赛完赛…')
  for (let i = 0; i < 20; i++) {
    const ms = await fetchMatches(t, 'probe')
    const gm = ms.filter((m) => m.stageType === 0)
    if (gm.length && gm.every((m) => m.status === 2 || m.status === 3)) break
    const ready = readyMatches(gm).slice(0, 4)
    if (!ready.length) break
    await Promise.all(ready.map((m) => playMatch(t, m, pick(liveScorers()), { worker: 'probe' })))
  }
  await t.refreshMeta('probe')
  await call({
    action: 'ranking.put.afterGroupDone', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/ranking-config`,
    token: creator.token, body: { template: 'CUSTOM', priorities: ['MATCH_WIN_RATE'] }, expect: { kind: 'ok' }, capture: false,
  })
  await call({
    action: 'knockout.preview.afterGroupDone', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/knockout-preview`,
    token: creator.token, expect: { kind: 'ok' }, capture: false,
  })
  const gen = await generateKnockout(t, admin, 'probe')
  recordProbe('knockout.generate.afterGroup', gen, `generated=${t.knockoutGenerated}`)
  await call({
    action: 'knockout.generate.duplicate', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/generate-knockout`,
    token: admin.token, body: {}, expect: { kind: 'reject', status: [400, 409] }, capture: false,
  })
  await call({
    action: 'ranking.put.afterKnockoutLocked', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/ranking-config`,
    token: creator.token, body: { template: 'CUSTOM', priorities: ['MATCH_WIN_RATE'] },
    expect: { kind: 'reject', status: 400, msg: '淘汰赛已生成，排名规则已锁定' }, capture: false,
  })
  const force = await call({
    action: 'ranking.put.force', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/ranking-config`,
    token: admin.token, body: { template: 'CUSTOM', priorities: ['NET_POINTS'], force: true }, expect: { kind: 'ok' }, capture: false,
  })
  if (force.ok) recordProbe('ranking.force.lockedFlag', force.data.data.locked === true, `locked=${force.data.data.locked}`)
  await call({
    action: 'qualification.overrides.afterKnockout', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/qualification-overrides`,
    token: admin.token, body: { overrides: [{ groupNo: 1, rankSlot: 1, playerId: (t.teams || [])[0]?.id }] },
    expect: { kind: 'reject', status: 409 }, capture: false,
  })

  // -------- 淘汰赛边界（确定性：半决赛1 → 重开回滚 → 复赛 → 半决赛2 → 决赛，留季军赛） --------
  const koMatches = (await fetchMatches(t, 'probe')).filter((m) => m.stageType === 1)
  const semis = koMatches
    .filter((m) => m.roundNum === 1 && m.matchRole !== 1)
    .sort((a, b) => (a.matchIndex || 0) - (b.matchIndex || 0))
  const semi1 = semis[0]
  const semi2 = semis[1]

  if (semi1) {
    const semiPlayed = await playMatch(t, semi1, scorer2, { worker: 'probe' })
    recordProbe('knockout.semiFinish', semiPlayed, '')
    const after = await fetchMatches(t, 'probe')
    const semiAfter = after.find((m) => m.id === semi1.id) || semi1
    const next = after.find((m) => m.id === semi1.nextMatchId)
    const winnerId = semiAfter.winnerId
    recordProbe('knockout.winnerPropagated', Boolean(next && (next.leftPlayerId === winnerId || next.rightPlayerId === winnerId)),
      `winner=${winnerId} next=${next ? `${next.leftPlayerId}/${next.rightPlayerId}` : 'none'}`)

    const rollbackToken = 'probe_rollback'
    const rollbackLock = await call({
      action: 'match.restart.rollbackLock', tier: 'probe', method: 'POST', path: `/api/v1/matches/${semi1.id}/lock`,
      token: admin.token, body: { lockToken: rollbackToken }, expect: { kind: 'observed' }, capture: false,
    })
    const restart = await call({
      action: 'match.restart.propagationRollback', tier: 'probe', method: 'PUT', path: `/api/v1/matches/${semi1.id}/restart`,
      token: admin.token, headers: { 'X-Match-Lock-Token': rollbackToken },
      expect: rollbackLock.ok && rollbackLock.data?.data?.success ? { kind: 'ok' } : { kind: 'observed' }, capture: false,
    })
    if (restart.ok) {
      const afterRestart = await fetchMatches(t, 'probe')
      const next2 = afterRestart.find((m) => m.id === semi1.nextMatchId)
      recordProbe('knockout.restartClearsSlot', Boolean(next2 && (next2.leftPlayerId == null || next2.rightPlayerId == null) || next2?.status === 0),
        `next=${next2 ? `${next2.leftPlayerId}/${next2.rightPlayerId}` : 'none'}`)
      await playMatch(t, semi1, scorer2, { worker: 'probe' })
    }
  }

  if (semi2 && semi2.leftPlayerId && semi2.rightPlayerId) {
    await playMatch(t, semi2, scorer2, { worker: 'probe' })
  }

  const koNow = (await fetchMatches(t, 'probe')).filter((m) => m.stageType === 1)
  const maxRound = Math.max(...koNow.map((m) => m.roundNum || 1))
  const finalM = koNow.find((m) => m.roundNum === maxRound && m.matchRole !== 1)
  if (finalM && finalM.leftPlayerId && finalM.rightPlayerId && finalM.status === 0) {
    await playMatch(t, finalM, scorer2, { worker: 'probe' })
  }

  // 封存战报后不可重开（§3 不变量）
  if (finalM) {
    await call({
      action: 'report.meta.save', tier: 'probe', method: 'PUT', path: `/api/v1/matches/${finalM.id}/report-meta`,
      token: creator.token,
      body: {
        reportLeftParticipantSignature: 'sig-left',
        reportRightParticipantSignature: 'sig-right',
        reportRefereeSignature: 'sig-ref',
        reportMatchDateText: '2026-10-29',
        chiefRefereeName: '混沌裁判长',
      },
      expect: { kind: 'observed' }, capture: false,
    })
    const seal = await call({
      action: 'report.seal.final', tier: 'probe', method: 'PUT', path: `/api/v1/matches/${finalM.id}/report-seal`,
      token: creator.token, expect: { kind: 'observed' }, capture: false,
    })
    if (seal.ok) {
      const sealLockToken = 'probe_seal_lock'
      await call({
        action: 'report.seal.restartLock', tier: 'probe', method: 'POST', path: `/api/v1/matches/${finalM.id}/lock`,
        token: admin.token, body: { lockToken: sealLockToken }, expect: { kind: 'observed' }, capture: false,
      })
      const sealedRestart = await call({
        action: 'report.seal.restartRejected', tier: 'probe', method: 'PUT', path: `/api/v1/matches/${finalM.id}/restart`,
        token: admin.token, headers: { 'X-Match-Lock-Token': sealLockToken }, expect: { kind: 'reject', status: [400, 403] }, capture: false,
      })
      recordProbe('report.sealedBlocksRestart', !sealedRestart.ok, `status=${sealedRestart.status} msg=${sealedRestart.message || ''}`)
    }
  }

  await t.refreshMeta('probe')
  let thirdLeft = (await fetchMatches(t, 'probe')).filter((m) => m.matchRole === 1 && m.status === 0)
  recordProbe('archive.precondition.status',
    thirdLeft.length > 0 ? t.status === 1 : t.status === 2,
    `status=${t.status} thirdPlaceOpen=${thirdLeft.length}`)

  await call({
    action: 'archive.byAdmin', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/archive`,
    token: admin.token, expect: { kind: 'reject', status: 400 }, capture: false,
  })

  let arch = { ok: false }
  if (t.status === 2) {
    arch = await call({
      action: 'archive.byCreatorWithOpenThirdPlace', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/archive`,
      token: creator.token, expect: { kind: 'observed' }, capture: false,
    })
  }
  if (!arch.ok && thirdLeft.length) {
    for (const m of thirdLeft) {
      if (m.leftPlayerId && m.rightPlayerId) await playMatch(t, m, scorer2, { worker: 'probe' })
    }
    await t.refreshMeta('probe')
    thirdLeft = (await fetchMatches(t, 'probe')).filter((m) => m.matchRole === 1 && m.status === 0)
  }
  if (!arch.ok && t.status === 2) {
    arch = await call({
      action: 'archive.byCreator', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/archive`,
      token: creator.token, expect: { kind: 'ok' }, capture: false,
    })
  }
  if (arch.ok) {
    recordProbe('archive.openMatchPolicy', thirdLeft.length === 0,
      `archived=true openThirdPlace=${thirdLeft.length} status=${t.status}`)
    t.archived = true
    t.phase = 'archived'
    stats.tournamentsArchived++
    await call({
      action: 'archive.read.stranger', tier: 'probe', path: `/api/v1/tournaments/${tid}`,
      token: stranger.token, expect: { kind: 'reject', status: 400, msg: '赛事已归档' }, capture: false,
    })
    await call({
      action: 'archive.read.creator', tier: 'probe', path: `/api/v1/tournaments/${tid}`,
      token: creator.token, expect: { kind: 'ok' }, capture: false,
    })
    await call({
      action: 'archive.write.ranking', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/ranking-config`,
      token: creator.token, body: { template: 'CUSTOM', priorities: ['MATCH_WIN_RATE'] }, expect: { kind: 'reject', status: 409 }, capture: false,
    })
    await call({
      action: 'archive.write.refereeAuth', tier: 'probe', method: 'POST', path: `/api/v1/tournaments/${tid}/referee-auth`,
      token: pick(liveScorers()).token, body: { password: t.passwords.scorer }, expect: { kind: 'reject', status: 409 }, capture: false,
    })
    await call({
      action: 'archive.write.teams', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/teams/${(t.teams || [])[0]?.id}`,
      token: creator.token, body: { name: '归档后改名' }, expect: { kind: 'reject', status: 409 }, capture: false,
    })
    await call({
      action: 'archive.unarchive.byAdmin', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/unarchive`,
      token: admin.token, expect: { kind: 'reject', status: 400 }, capture: false,
    })
    await call({
      action: 'archive.unarchive.byCreator', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${tid}/unarchive`,
      token: creator.token, expect: { kind: 'ok' }, capture: false,
    })
    t.archived = false
    t.phase = 'finished'
  }

  // 未完赛归档（另建小赛事，避免影响上面状态）
  const fresh = await createTournament(creator, SHAPES.s6, 902)
  fixtures.push(fresh)
  await call({
    action: 'archive.unfinished', tier: 'probe', method: 'PUT', path: `/api/v1/tournaments/${fresh.id}/archive`,
    token: creator.token, expect: { kind: 'reject', status: 400, msg: '赛事尚未全部完赛' }, capture: false,
  })

  consoleLog('===== 探针巡演结束 =====')
}

const probeResults = []
function recordProbe(name, pass, detail) {
  probeResults.push({ name, pass: Boolean(pass), detail })
  const verdict = pass ? 'PASS' : 'BUG'
  stats.invariants[pass ? 'pass' : 'fail']++
  bump(`probe:${name}`, verdict, 0)
  writeLog({
    ts: new Date().toISOString(), seq: ++seq,
    worker: name.startsWith('scenario.') ? 'sc' : 'probe',
    tier: name.startsWith('scenario.') ? 'scenario' : 'probe',
    action: `probe:${name}`, status: pass ? 200 : 500, verdict, note: detail,
  })
  if (!pass) consoleLog(`  ! 不变式失败 ${name}: ${detail}`)
}

// ============================== 并发场景 ==============================

async function scenarioConcurrentAuth(t, worker) {
  if (t.archived) return
  const user = pick(liveScorers())
  const results = await Promise.all(Array.from({ length: 12 }, () => call({
    action: 'scenario.concurrentAuth', tier: 'scenario', worker, method: 'POST',
    path: `/api/v1/tournaments/${t.id}/referee-auth`, token: user.token,
    body: { password: t.passwords.scorer }, expect: { kind: 'any' }, capture: false,
  })))
  const okCount = results.filter((r) => r.ok).length
  const roles = new Set(results.filter((r) => r.ok).map((r) => r.data?.data?.grantRole))
  const list = await call({
    action: 'scenario.concurrentAuth.list', tier: 'scenario', worker,
    path: `/api/v1/tournaments/${t.id}/referees`, token: t.owner.token, expect: { kind: 'ok' }, capture: false,
  })
  const dup = list.ok ? (list.data.data || []).filter((x) => x.userId === user.id).length : -1
  recordProbe('scenario.concurrentAuthSingleGrant', okCount >= 1 && dup === 1 && roles.size === 1,
    `ok=${okCount}/12 grantRows=${dup} roles=${[...roles].join(',')}`)
}

async function scenarioConcurrentLock(t, worker) {
  const matches = await fetchMatches(t, worker)
  const m = readyMatches(matches)[0]
  if (!m) return
  const contenders = liveScorers().slice(0, 6)
  for (const u of contenders) await t.ensureGrant(u, 'SCORER', worker)
  const pre = await call({
    action: 'scenario.concurrentLock.pre', tier: 'scenario', worker,
    path: `/api/v1/matches/${m.id}/lock-status`, token: contenders[0].token,
    expect: { kind: 'any' }, capture: false,
  })
  if (pre.ok && pre.data?.data?.locked) return
  const nonce = Date.now()
  const tokens = contenders.map((_, i) => `conc_${i}_${nonce}`)
  const results = await Promise.all(contenders.map((u, i) => call({
    action: 'scenario.concurrentLock', tier: 'scenario', worker, method: 'POST',
    path: `/api/v1/matches/${m.id}/lock`, token: u.token,
    body: { lockToken: tokens[i] }, expect: { kind: 'ok' }, capture: false,
  })))
  const winners = results.filter((r) => r.ok && r.data?.data?.success)
  if (winners.length > 0) recordProbe('scenario.concurrentLockSingleWinner', winners.length === 1, `winners=${winners.length}/6`)
  if (winners.length >= 1) {
    const idx = results.findIndex((r) => r.ok && r.data?.data?.success)
    const u = contenders[idx]
    // 用返回的持锁者继续完赛，验证锁一致性
    const fr = await call({
      action: 'scenario.concurrentLock.finish', tier: 'scenario', worker, method: 'PUT',
      path: `/api/v1/matches/${m.id}/finish`, token: u.token,
      headers: { 'X-Match-Lock-Token': tokens[idx] }, body: buildFinish(t, m), expect: { kind: 'any' }, capture: false,
    })
    if (fr.ok) recordProbe('scenario.lockHolderCanFinish', true, `status=${fr.status}`)
    else if (!String(fr.message || '').includes('比赛已结束')) recordProbe('scenario.lockHolderCanFinish', false, `status=${fr.status} msg=${fr.message || ''}`)
  }
}

async function scenarioConcurrentFinish(t, worker) {
  const matches = await fetchMatches(t, worker)
  const m = readyMatches(matches)[0]
  if (!m) return
  const user = users.scorers[0]
  await t.ensureGrant(user, 'SCORER', worker)
  const token = `cf_${Date.now()}`
  const cfLock = await call({
    action: 'scenario.concurrentFinish.lock', tier: 'scenario', worker, method: 'POST',
    path: `/api/v1/matches/${m.id}/lock`, token: user.token, body: { lockToken: token }, expect: { kind: 'any' }, capture: false,
  })
  if (!cfLock.ok || cfLock.data?.data?.success !== true) return
  const results = await Promise.all([0, 1, 2].map(() => call({
    action: 'scenario.concurrentFinish', tier: 'scenario', worker, method: 'PUT',
    path: `/api/v1/matches/${m.id}/finish`, token: user.token,
    headers: { 'X-Match-Lock-Token': token }, body: buildFinish(t, m), expect: { kind: 'any' }, capture: false,
  })))
  const ok = results.filter((r) => r.ok).length
  const fiveHundred = results.filter((r) => r.status >= 500).length
  const already = results.filter((r) => String(r.message || '').includes('比赛已结束')).length
  if (already === 0) {
    recordProbe('scenario.concurrentFinishSingleSuccess', ok === 1 && fiveHundred === 0,
      `success=${ok}/3 5xx=${fiveHundred}`)
  }
}

async function scenarioRevocationWhileLocked(t, worker) {
  const matches = await fetchMatches(t, worker)
  const m = readyMatches(matches)[0]
  if (!m) return
  const victim = pick(liveScorers())
  if (!victim) return
  // 先摘掉可能残留的 ADMIN 授权，确保改执裁密码一定吊销此人
  await call({
    action: 'scenario.revoke.resetGrant', tier: 'scenario', worker, method: 'DELETE',
    path: `/api/v1/tournaments/${t.id}/referees/${victim.id}`, token: t.owner.token,
    expect: { kind: 'any' }, capture: false,
  })
  t.grants.delete(victim.id)
  const granted = await t.ensureGrant(victim, 'SCORER', worker)
  if (!granted) return
  const token = `rev_${Date.now()}`
  const lock = await call({
    action: 'scenario.revoke.lock', tier: 'scenario', worker, method: 'POST',
    path: `/api/v1/matches/${m.id}/lock`, token: victim.token, body: { lockToken: token }, expect: { kind: 'ok' }, capture: false,
  })
  if (!lock.ok || !lock.data?.data?.success) return
  const newPw = String(20260000 + rint(9999))
  const chg = await call({
    action: 'scenario.revoke.changePassword', tier: 'scenario', worker, method: 'POST',
    path: `/api/v1/tournaments/${t.id}/referee-password`, token: t.owner.token,
    body: { password: newPw }, expect: { kind: 'ok' }, capture: false,
  })
  if (!chg.ok) return
  t.passwords.scorer = newPw
  t.epoch++
  t.grants.clear()
  const write = await call({
    action: 'scenario.revoke.writeAfterRevoke', tier: 'scenario', worker, method: 'PUT',
    path: `/api/v1/matches/${m.id}/events`, token: victim.token,
    headers: { 'X-Match-Lock-Token': token },
    body: { events: [{ eventSeq: 1, eventType: 'score_snapshot', gameNo: 1, leftScore: 1, rightScore: 0, serveSide: 'left', payloadJson: '{"t":1}' }] },
    expect: { kind: 'any' }, capture: false,
  })
  recordProbe('scenario.revokeImmediateWriteBlock', !write.ok && write.status >= 400 && write.status < 500,
    `status=${write.status} msg=${write.message || ''}`)
  const lockRow = dbQuery(`SELECT COUNT(*) FROM match_record WHERE id='${m.id}' AND locked_by_user_id IS NOT NULL;`)
  recordProbe('scenario.revokeLockCleared', lockRow === '0', `dbLockedRows=${lockRow}`)
}

async function scenarioTeamCaptainChaos(t, worker) {
  const teams = await t.loadTeams(worker, true)
  const team = teams[0]
  if (!team || (team.members || []).length < 3) return
  const members = team.members
  const requests = []
  for (let i = 0; i < 6; i++) {
    const a = pick(members)
    const b = pick(members)
    requests.push(call({
      action: 'scenario.captainChaos', tier: 'scenario', worker, method: 'PUT',
      path: `/api/v1/tournaments/${t.id}/teams/${team.id}`, token: t.owner.token,
      body: { updateMembers: [{ memberId: a.id, captain: true }, { memberId: b.id, captain: false }] },
      expect: { kind: 'any' }, capture: false,
    }))
  }
  await Promise.all(requests)
  const after = await t.loadTeams(worker, true)
  const target = (after || []).find((x) => x.id === team.id)
  const captains = (target?.members || []).filter((x) => x.captain).length
  const jerseys = (target?.members || []).map((x) => x.jerseyNumber)
  const dupJersey = jerseys.length !== new Set(jerseys).size
  recordProbe('scenario.captainInvariant', captains === 1, `captains=${captains}`)
  recordProbe('scenario.jerseyInvariant', !dupJersey, `jerseys=${jerseys.join(',')}`)
}

async function scenarioDeleteMemberInLineup(t, worker) {
  // 直接从库中取一条已保存的排球阵容，删除其首发应被守卫拒绝
  const row = dbQuery(`
    SELECT c.left_court_json FROM match_lineup_config c
    JOIN match_record m ON m.id = c.match_id
    WHERE m.tournament_id = '${t.id}' AND c.left_court_json IS NOT NULL AND c.left_court_json <> ''
    LIMIT 1;
  `)
  if (!row) return
  let court = []
  try { court = JSON.parse(row) } catch { return }
  const memberId = Array.isArray(court) ? court[0] : null
  if (!memberId) return
  const participantId = dbQuery(`SELECT participant_id FROM tournament_team_member WHERE id='${memberId}' LIMIT 1;`)
  if (!participantId) return
  const del = await call({
    action: 'scenario.deleteGuard.remove', tier: 'scenario', worker, method: 'PUT',
    path: `/api/v1/tournaments/${t.id}/teams/${participantId}`, token: t.owner.token,
    body: { removeMemberIds: [memberId] }, expect: { kind: 'any' }, capture: false,
  })
  recordProbe('scenario.deleteMemberInLineupRejected', !del.ok && del.status === 400,
    `status=${del.status} msg=${del.message || ''}`)
}

// 非空自由人绑定 × 跨局阵容持久性（2026-11-02 事故后的后端可达断言）。
// 背景：决胜局换边丢失自由人的根因在 lineup.vue 的 swapStartingSides 页面内时序，
// 该动作不调专属 API，HTTP 引擎无法复现；本场景只守住后端持久化与跨局回退继承：
// 保存第 1 局（非空绑定）→ 精确读取 →（可保存第 2 局）→ 读取未保存的第 3 局，
// 绑定不得被静默清空。页面级换边回归见 docs/testing/测试策略.md §10（第二阶段）。
// 运行：需活后端 + mysql CLI（recordProbe/ensureGrant 依赖）。
//   node scripts/chaos-2026/run.mjs --profile smoke --run-id <runId>
function lineupConfigOf(resp) {
  const d = resp?.data?.data
  if (!d) return null
  return {
    exists: d.exists === true,
    effectiveFromGameNo: d.effectiveFromGameNo == null ? null : Number(d.effectiveFromGameNo),
    leftLibero1Id: d.config?.left?.libero1Id || '',
    rightLibero1Id: d.config?.right?.libero1Id || '',
    leftPair: Array.isArray(d.config?.left?.middlePairIndexes) ? d.config.left.middlePairIndexes : [],
    leftCourt: Array.isArray(d.config?.left?.court) ? d.config.left.court : [],
    rightCourt: Array.isArray(d.config?.right?.court) ? d.config.right.court : [],
  }
}

function lineupBindingKept(cfg, leftLiberoId, rightLiberoId) {
  return Boolean(cfg)
    && cfg.leftLibero1Id === leftLiberoId
    && cfg.rightLibero1Id === rightLiberoId
    && cfg.leftCourt.length === 6 && cfg.leftCourt.every(Boolean)
    && cfg.rightCourt.length === 6 && cfg.rightCourt.every(Boolean)
}

async function scenarioLineupLiberoPersistence(t, worker) {
  if (t.shape.tournamentType !== 1 || t.archived || t.status === 2) return
  const matches = await fetchMatches(t, worker)
  const candidates = readyMatches(matches).filter((m) => m.stageType === 0 && !lineupScenarioDone.has(m.id))
  if (!candidates.length) return

  const m = pick(candidates)
  await t.loadTeams(worker)
  const left = t.teamOf(m.leftPlayerId)
  const right = t.teamOf(m.rightPlayerId)
  if (!left || !right) return
  const courtOf = (team) => (team.members || []).filter((x) => !x.libero).slice(0, 6).map((x) => x.id)
  const liberoOf = (team) => (team.members || []).find((x) => x.libero)
  const leftCourt = courtOf(left)
  const rightCourt = courtOf(right)
  const leftLibero = liberoOf(left)
  const rightLibero = liberoOf(right)
  if (leftCourt.length !== 6 || rightCourt.length !== 6 || !leftLibero || !rightLibero) return

  const user = pick(liveScorers())
  await t.ensureGrant(user, 'SCORER', worker)
  const lockToken = `lp_${Date.now()}_${rint(1e6)}`
  const lock = await call({
    action: 'scenario.lineupPersist.lock', tier: 'scenario', worker, method: 'POST',
    path: `/api/v1/matches/${m.id}/lock`, token: user.token,
    body: { lockToken }, expect: { kind: 'any' }, capture: false,
  })
  if (!lock.ok || !lock.data?.data?.success) return
  lineupScenarioDone.add(m.id)

  const release = () => call({
    action: 'scenario.lineupPersist.release', tier: 'scenario', worker, method: 'POST',
    path: `/api/v1/matches/${m.id}/release`, token: user.token,
    body: { lockToken }, expect: { kind: 'any' }, capture: false,
  })
  const save = (gameNo) => call({
    action: `scenario.lineupPersist.saveGame${gameNo}`, tier: 'scenario', worker, method: 'PUT',
    path: `/api/v1/matches/${m.id}/lineup-config`, token: user.token,
    headers: { 'X-Match-Lock-Token': lockToken },
    body: {
      gameNo, serveSide: 'left',
      left: { court: leftCourt, middlePairIndexes: [2, 3], libero1Id: leftLibero.id, libero2Id: '' },
      right: { court: rightCourt, middlePairIndexes: [2, 3], libero1Id: rightLibero.id, libero2Id: '' },
    },
    expect: { kind: 'ok' },
    tolerate: ['该局比赛已结束并锁定', '该局阵容已被后续局的阵容配置锁定', '比赛已结束', '执裁会话已失效'],
    capture: false,
  })
  const read = (gameNo) => call({
    action: `scenario.lineupPersist.readGame${gameNo}`, tier: 'scenario', worker,
    path: `/api/v1/matches/${m.id}/lineup-config?gameNo=${gameNo}`, token: user.token,
    expect: { kind: 'ok' }, capture: false,
  })

  const save1 = await save(1)
  if (!save1.ok) {
    await release()
    return
  }

  const read1 = await read(1)
  const cfg1 = lineupConfigOf(read1)
  recordProbe('scenario.lineupPersist.game1BindingKept',
    read1.ok && cfg1?.exists === true && lineupBindingKept(cfg1, leftLibero.id, rightLibero.id),
    `exists=${cfg1?.exists} left=${cfg1?.leftLibero1Id} right=${cfg1?.rightLibero1Id} pair=${JSON.stringify(cfg1?.leftPair)}`)

  let effectiveFrom = 1
  const save2 = await save(2)
  if (save2.ok) {
    effectiveFrom = 2
    const read2 = await read(2)
    const cfg2 = lineupConfigOf(read2)
    recordProbe('scenario.lineupPersist.game2BindingKept',
      read2.ok && cfg2?.exists === true && lineupBindingKept(cfg2, leftLibero.id, rightLibero.id),
      `exists=${cfg2?.exists} left=${cfg2?.leftLibero1Id} right=${cfg2?.rightLibero1Id}`)
  } else {
    // 超时/竞态下后端可能已落库；以读取结果为准，避免把「已保存但响应丢失」判成回退错误
    const read2 = await read(2)
    const cfg2 = lineupConfigOf(read2)
    if (read2.ok && cfg2?.exists === true) {
      effectiveFrom = 2
      recordProbe('scenario.lineupPersist.game2BindingKept',
        lineupBindingKept(cfg2, leftLibero.id, rightLibero.id),
        `saveRejectedButPersisted left=${cfg2?.leftLibero1Id} right=${cfg2?.rightLibero1Id}`)
    }
  }

  // 第 3 局未显式保存：后端应按“最近局回退”返回第 1/2 局配置，绑定必须随队继承
  const read3 = await read(3)
  const cfg3 = lineupConfigOf(read3)
  recordProbe('scenario.lineupPersist.carryForwardKeepsBinding',
    read3.ok && cfg3?.exists === false
      && cfg3.effectiveFromGameNo === effectiveFrom
      && lineupBindingKept(cfg3, leftLibero.id, rightLibero.id),
    `exists=${cfg3?.exists} from=${cfg3?.effectiveFromGameNo} expectFrom=${effectiveFrom} ` +
    `left=${cfg3?.leftLibero1Id} right=${cfg3?.rightLibero1Id}`)

  await release()
}

async function scenarioFiveFailures(t, worker) {
  const victim = users.scorers[11]
  const tasks = []
  for (let i = 0; i < 6; i++) {
    tasks.push(call({
      action: 'scenario.lockout.wrong', tier: 'scenario', worker, method: 'POST',
      path: `/api/v1/tournaments/${t.id}/referee-auth`, token: victim.token,
      body: { password: '00000000' }, expect: { kind: 'any' }, capture: false,
    }))
  }
  const rs = await Promise.all(tasks)
  const correct = await call({
    action: 'scenario.lockout.correctAfterFailures', tier: 'scenario', worker, method: 'POST',
    path: `/api/v1/tournaments/${t.id}/referee-auth`, token: victim.token,
    body: { password: t.passwords.scorer }, expect: { kind: 'any' }, capture: false,
  })
  lockedOut.add(victim.id)
  const lockedMessages = rs.filter((r) => String(r.message || '').includes('锁定') || String(r.message || '').includes('稍后')).length
  recordProbe('scenario.failureLockout', (lockedMessages > 0 || !correct.ok),
    `lockedMsgs=${lockedMessages} correctStatus=${correct.status} correctMsg=${correct.message || ''}`)
}

async function scenarioArchivedConcurrentWrite(t, worker) {
  const arch = world.tournaments.find((x) => !x.archived && !x.archiveRaceDone && x.status === 2)
  if (!arch) return
  arch.archiveRaceDone = true
  await arch.refreshMeta(worker)
  if (arch.status !== 2 || arch.archived) return
  const matches = await fetchMatches(arch, worker)
  const m = matches.find((x) => x.status === 2)
  if (!m) return
  const user = pick(users.scorers)
  await arch.ensureGrant(user, 'SCORER', worker)
  const token = `aw_${Date.now()}`
  const [a, b] = await Promise.all([
    call({
      action: 'scenario.archiveConcurrent.archive', tier: 'scenario', worker, method: 'PUT',
      path: `/api/v1/tournaments/${arch.id}/archive`, token: arch.owner.token, expect: { kind: 'any' }, capture: false,
    }),
    call({
      action: 'scenario.archiveConcurrent.restart', tier: 'scenario', worker, method: 'PUT',
      path: `/api/v1/matches/${m.id}/restart`, token: user.token,
      headers: { 'X-Match-Lock-Token': token }, expect: { kind: 'any' }, capture: false,
    }),
  ])
  // 归档与写并发：要么写成功后被冻结，要么 409；不允许 500
  recordProbe('scenario.archiveRaceNo500', a.status < 500 && b.status < 500,
    `archive=${a.status} restart=${b.status} msg=${b.message || ''}`)
  if (a.ok) { arch.archived = true; arch.phase = 'archived'; stats.tournamentsArchived++ }
}

// ============================== 随机混沌动作 ==============================

const chaosActions = [
  {
    name: 'chaos.refereeAuthRandom',
    weight: 8,
    run: async (t, w) => {
      const u = pick([...users.scorers.slice(0, 10), ...users.admins])
      await call({
        action: 'chaos.refereeAuth', tier: 'chaos', worker: w, method: 'POST',
        path: `/api/v1/tournaments/${t.id}/referee-auth`, token: u.token,
        body: { password: chance(0.75) ? (chance(0.5) ? t.passwords.scorer : t.passwords.admin) : '00000000' },
        expect: { kind: 'observed' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.listReferees',
    weight: 5,
    run: async (t, w) => {
      const u = pick([t.owner, ...users.admins, ...users.scorers, ...users.strangers])
      await call({
        action: 'chaos.listReferees', tier: 'chaos', worker: w,
        path: `/api/v1/tournaments/${t.id}/referees`, token: u.token, expect: { kind: 'any' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.getTeams',
    weight: 4,
    run: async (t, w) => {
      if (t.archived) {
        await call({
          action: 'chaos.getTeamsArchived', tier: 'chaos', worker: w,
          path: `/api/v1/tournaments/${t.id}/teams`, token: pick(users.strangers).token,
          expect: { kind: 'reject', status: 400, msg: '赛事已归档' }, capture: false,
        })
        return
      }
      await call({
        action: 'chaos.getTeams', tier: 'chaos', worker: w,
        path: `/api/v1/tournaments/${t.id}/teams`, token: chance(0.5) ? t.owner.token : null,
        expect: { kind: 'ok' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.renameTeam',
    weight: 4,
    run: async (t, w) => {
      const teams = await t.loadTeams(w)
      const team = pick(teams)
      if (!team) return
      const u = chance(0.7) ? t.owner : pick(users.admins)
      if (u !== t.owner) await t.ensureGrant(u, 'ADMIN', w)
      const baseName = String(team.name || '队伍').replace(/_\d+$/, '').slice(0, 20)
      await call({
        action: 'chaos.renameTeam', tier: 'chaos', worker: w, method: 'PUT',
        path: `/api/v1/tournaments/${t.id}/teams/${team.id}`, token: u.token,
        body: { name: `${baseName}_${rint(99)}` }, expect: { kind: 'observed' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.addMember',
    weight: 3,
    run: async (t, w) => {
      const teams = await t.loadTeams(w, true)
      const team = pick(teams)
      if (!team) return
      const used = new Set((team.members || []).map((x) => x.jerseyNumber))
      let jersey = 1
      while (used.has(jersey) && jersey < 99) jersey++
      await call({
        action: 'chaos.addMember', tier: 'chaos', worker: w, method: 'PUT',
        path: `/api/v1/tournaments/${t.id}/teams/${team.id}`, token: t.owner.token,
        body: { addMembers: [{ name: `混沌替补${rint(99)}`, jerseyNumber: jersey, captain: false }] },
        expect: { kind: 'observed' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.updateMember',
    weight: 3,
    run: async (t, w) => {
      const teams = await t.loadTeams(w, true)
      const team = pick(teams)
      const member = pick(team?.members || [])
      if (!member) return
      await call({
        action: 'chaos.updateMember', tier: 'chaos', worker: w, method: 'PUT',
        path: `/api/v1/tournaments/${t.id}/teams/${team.id}`, token: t.owner.token,
        body: { updateMembers: [{ memberId: member.id, name: `${member.name}${rint(9)}` }] },
        expect: { kind: 'observed' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.deleteMember',
    weight: 3,
    run: async (t, w) => {
      const teams = await t.loadTeams(w, true)
      const team = pick(teams)
      const members = team?.members || []
      if (members.length < 2) return
      const victim = pick(members.filter((x) => !x.captain)) || members[1]
      await call({
        action: 'chaos.deleteMember', tier: 'chaos', worker: w, method: 'PUT',
        path: `/api/v1/tournaments/${t.id}/teams/${team.id}`, token: t.owner.token,
        body: { removeMemberIds: [victim.id] }, expect: { kind: 'observed' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.rankingPut',
    weight: 3,
    run: async (t, w) => {
      const metrics = ['MATCH_WIN_RATE', 'NET_POINTS', 'GAME_WIN_RATE', 'POINT_WIN_RATE', 'NET_GAMES']
      const priorities = []
      for (let i = 0; i < 1 + rint(3); i++) {
        const m = pick(metrics)
        if (!priorities.includes(m)) priorities.push(m)
      }
      const u = chance(0.6) ? t.owner : pick(users.admins)
      if (u !== t.owner) await t.ensureGrant(u, 'ADMIN', w)
      await call({
        action: 'chaos.rankingPut', tier: 'chaos', worker: w, method: 'PUT',
        path: `/api/v1/tournaments/${t.id}/ranking-config`, token: u.token,
        body: { template: 'CUSTOM', priorities, force: chance(0.15) },
        expect: { kind: 'observed' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.knockoutPreview',
    weight: 2,
    run: async (t, w) => {
      await call({
        action: 'chaos.knockoutPreview', tier: 'chaos', worker: w, method: 'POST',
        path: `/api/v1/tournaments/${t.id}/knockout-preview`, token: t.owner.token,
        expect: { kind: 'any' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.generateKnockout',
    weight: 2,
    run: async (t, w) => {
      const u = chance(0.5) ? t.owner : pick(users.admins)
      if (u !== t.owner) await t.ensureGrant(u, 'ADMIN', w)
      await call({
        action: 'chaos.generateKnockout', tier: 'chaos', worker: w, method: 'POST',
        path: `/api/v1/tournaments/${t.id}/generate-knockout`, token: u.token, body: {},
        expect: { kind: 'observed' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.qualificationOverrides',
    weight: 2,
    run: async (t, w) => {
      const teams = await t.loadTeams(w)
      const team = pick(teams)
      if (!team) return
      await call({
        action: 'chaos.qualificationOverrides', tier: 'chaos', worker: w, method: 'PUT',
        path: `/api/v1/tournaments/${t.id}/qualification-overrides`, token: t.owner.token,
        body: { overrides: [{ groupNo: 1, rankSlot: 1 + rint(2), playerId: team.id }] },
        expect: { kind: 'observed' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.archiveAttempt',
    weight: 2,
    run: async (t, w) => {
      if (t.archivedAttempted) return
      t.archivedAttempted = true
      await t.refreshMeta(w)
      if (t.status === 2) return
      await call({
        action: 'chaos.archiveUnfinished', tier: 'chaos', worker: w, method: 'PUT',
        path: `/api/v1/tournaments/${t.id}/archive`, token: t.owner.token,
        expect: { kind: 'reject', status: 400, msg: '赛事尚未全部完赛' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.matchLockRace',
    weight: 5,
    run: async (t, w) => {
      const matches = await fetchMatches(t, w)
      const m = pick(readyMatches(matches))
      if (!m) return
      const contenders = users.scorers.slice(0, 3)
      await Promise.all(contenders.map((u, i) => call({
        action: 'chaos.matchLockRace', tier: 'chaos', worker: w, method: 'POST',
        path: `/api/v1/matches/${m.id}/lock`, token: u.token, body: { lockToken: `race_${i}_${Date.now()}` },
        expect: { kind: 'observed' }, capture: false,
      })))
    },
  },
  {
    name: 'chaos.lockStatus',
    weight: 3,
    run: async (t, w) => {
      const matches = await fetchMatches(t, w)
      const m = pick(matches)
      if (!m) return
      await call({
        action: 'chaos.lockStatus', tier: 'chaos', worker: w,
        path: `/api/v1/matches/${m.id}/lock-status`, token: pick(users.scorers).token,
        expect: { kind: 'any' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.restartFinished',
    weight: 2,
    run: async (t, w) => {
      const matches = await fetchMatches(t, w)
      const m = pick(matches.filter((x) => x.status === 2))
      if (!m) return
      const u = chance(0.5) ? pick(users.admins) : pick(users.scorers)
      if (u !== t.owner) await t.ensureGrant(u, chance(0.5) ? 'ADMIN' : 'SCORER', w)
      await call({
        action: 'chaos.restartFinished', tier: 'chaos', worker: w, method: 'PUT',
        path: `/api/v1/matches/${m.id}/restart`, token: u.token, expect: { kind: 'observed' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.reportSeal',
    weight: 1,
    run: async (t, w) => {
      const matches = await fetchMatches(t, w)
      const m = pick(matches.filter((x) => x.status === 2))
      if (!m) return
      await call({
        action: 'chaos.reportSeal', tier: 'chaos', worker: w, method: 'PUT',
        path: `/api/v1/matches/${m.id}/report-seal`, token: t.owner.token, expect: { kind: 'observed' }, capture: false,
      })
    },
  },
  {
    name: 'chaos.lineupInvalid',
    weight: 2,
    run: async (t, w) => {
      const matches = await fetchMatches(t, w)
      const m = pick(readyMatches(matches))
      if (!m) return
      const team = t.teamOf(m.leftPlayerId)
      const members = (team?.members || []).slice(0, 5).map((x) => x.id)
      if (members.length < 5) return
      const u = pick(users.scorers)
      await t.ensureGrant(u, 'SCORER', w)
      const lockToken = `li_${Date.now()}`
      const lock = await call({
        action: 'chaos.lineupInvalid.lock', tier: 'chaos', worker: w, method: 'POST',
        path: `/api/v1/matches/${m.id}/lock`, token: u.token, body: { lockToken }, expect: { kind: 'observed' }, capture: false,
      })
      if (!lock.ok || !lock.data?.data?.success) return
      await call({
        action: 'chaos.lineupInvalid.fivePlayers', tier: 'chaos', worker: w, method: 'PUT',
        path: `/api/v1/matches/${m.id}/lineup-config`, token: u.token,
        headers: { 'X-Match-Lock-Token': lockToken },
        body: { gameNo: 1, serveSide: 'left', left: { court: members }, right: { court: members } },
        expect: { kind: 'reject', status: 400, msg: '每队场上必须恰好 6 名队员' }, tolerate: ['比赛已结束'], capture: false,
      })
    },
  },
  {
    name: 'chaos.crossTournamentGrant',
    weight: 2,
    run: async (t, w) => {
      if (t.archived) return
      // 用另一赛事的授权访问本赛事：应被拒绝
      const other = pick(world.tournaments.filter((x) => x.id !== t.id && x.phase !== 'archived'))
      if (!other) return
      const u = users.strangers[0]
      await other.ensureGrant(u, 'SCORER', w)
      await call({
        action: 'chaos.crossTournamentGrant', tier: 'chaos', worker: w,
        path: `/api/v1/tournaments/${t.id}/referees`, token: u.token,
        expect: { kind: 'reject', status: 400 }, capture: false,
      })
    },
  },
  {
    name: 'chaos.anonymousWrites',
    weight: 2,
    run: async (t, w) => {
      await call({
        action: 'chaos.anonymousWrites', tier: 'chaos', worker: w, method: 'PUT',
        path: `/api/v1/tournaments/${t.id}/teams/${pick(await t.loadTeams(w))?.id || 'none'}`,
        body: { name: '匿名改名' }, expect: { kind: 'reject', status: 401 }, capture: false,
      })
    },
  },
]

const chaosTotalWeight = chaosActions.reduce((s, a) => s + a.weight, 0)
const liveScorers = () => {
  const list = users.scorers.filter((u) => !lockedOut.has(u.id))
  return list.length ? list : users.scorers
}

function pickChaosAction() {
  let r = rng() * chaosTotalWeight
  for (const a of chaosActions) {
    r -= a.weight
    if (r <= 0) return a
  }
  return chaosActions[0]
}

// ============================== 不变量审计 ==============================

function dbQuery(sql) {
  try {
    const out = execFileSync('mysql', [
      `-h${cfg.dbHost}`, `-P${cfg.dbPort}`, `-u${cfg.dbUser}`, `-p${cfg.dbPass}`, '-N', '-B', cfg.db, '-e', sql,
    ], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'], timeout: 15000 })
    return out.trim()
  } catch (e) {
    return null
  }
}

async function auditInvariants(t, worker) {
  if (!t.id) return
  const res = dbQuery(`
    SELECT p.id, p.name, COUNT(m.id) AS total, COALESCE(SUM(m.captain=1),0) AS captains,
           COUNT(DISTINCT m.jersey_number) AS jerseys
    FROM player p LEFT JOIN tournament_team_member m ON m.participant_id=p.id
    WHERE p.tournament_id='${t.id}' GROUP BY p.id, p.name;
  `)
  if (res == null) return
  const rows = res.split('\n').filter(Boolean).map((line) => line.split('\t'))
  let capFail = 0
  let jerseyFail = 0
  for (const [pid, name, total, captains, jerseys] of rows) {
    const n = Number(total)
    if (n > 0 && Number(captains) !== 1) { capFail++; recordProbe('audit.captainExactlyOne', false, `${t.name}/${name} captains=${captains} total=${n}`) }
    if (n > 0 && Number(jerseys) !== n) { jerseyFail++; recordProbe('audit.jerseyUnique', false, `${t.name}/${name} jerseys=${jerseys} total=${n}`) }
  }
  if (!capFail && rows.length) recordProbe('audit.captainExactlyOne', true, `${t.name} teams=${rows.length}`)
  if (!jerseyFail && rows.length) recordProbe('audit.jerseyUnique', true, `${t.name} teams=${rows.length}`)

  // 授权行唯一性
  const dup = dbQuery(`
    SELECT tournament_id, user_id, COUNT(*) c FROM tournament_referee_grant
    WHERE tournament_id='${t.id}' GROUP BY tournament_id, user_id HAVING c > 1 LIMIT 1;
  `)
  if (dup === '') recordProbe('audit.grantUnique', true, t.name)
  else if (dup) recordProbe('audit.grantUnique', false, `${t.name} duplicate grant: ${dup}`)

  // 创建者不应出现在授权表
  const creatorGrant = dbQuery(`
    SELECT COUNT(*) FROM tournament_referee_grant g JOIN tournament t ON t.id=g.tournament_id
    WHERE g.tournament_id='${t.id}' AND g.user_id=t.creator_user_id;
  `)
  if (creatorGrant !== null) recordProbe('audit.creatorNotGranted', Number(creatorGrant) === 0, `${t.name} count=${creatorGrant}`)

  // 归档一致性
  const arch = dbQuery(`
    SELECT t.archived, (SELECT COUNT(*) FROM match_record m WHERE m.tournament_id=t.id AND m.status IN (0,1)) AS open_matches
    FROM tournament t WHERE t.id='${t.id}';
  `)
  if (arch) {
    const [archived, open] = arch.split('\t')
    if (Number(archived) === 1 && Number(open) > 0) {
      recordProbe('audit.archivedNoOpenMatches', false, `${t.name} archived with ${open} open matches`)
    } else {
      recordProbe('audit.archivedNoOpenMatches', true, `${t.name} archived=${archived} open=${open}`)
    }
  }
}

// ============================== 主流程 ==============================

const world = { tournaments: [] }
const fixtures = []

function alive() {
  return Date.now() < cfg.stopAt
}

async function setupWorld() {
  consoleLog(`混沌引擎启动: runId=${cfg.runId} base=${cfg.base} profile=${profile}`)
  consoleLog(`预算: ${cfg.durationMin} 分钟 / 目标 ${cfg.targetMatches} 场 / 赛事 ${cfg.tournamentCount} 个 / 并发 ${cfg.workers}`)
  await ensureUsers()

  const shapePlan = []
  for (let i = 0; i < cfg.tournamentCount; i++) {
    const r = rng()
    if (r < 0.3) shapePlan.push(SHAPES.s6)
    else if (r < 0.6) shapePlan.push(SHAPES.m8)
    else if (r < 0.8) shapePlan.push(SHAPES.l16)
    else if (r < 0.92) shapePlan.push(SHAPES.x16)
    else shapePlan.push(SHAPES.ko16)
  }
  if (isNight && cfg.tournamentCount >= 10) shapePlan[0] = SHAPES.s6

  for (let i = 0; i < shapePlan.length; i++) {
    const owner = users.creators[i % users.creators.length]
    const t = await createTournament(owner, shapePlan[i], i)
    world.tournaments.push(t)
    if (i % 10 === 9) consoleLog(`  已创建 ${i + 1}/${shapePlan.length} 个赛事`)
  }
  // 给每个赛事铺一层授权：ADMIN 1 人 + SCORER 2 人
  for (let i = 0; i < world.tournaments.length; i++) {
    const t = world.tournaments[i]
    const admin = users.admins[i % users.admins.length]
    const s1 = users.scorers[(i * 2) % users.scorers.length]
    const s2 = users.scorers[(i * 2 + 1) % users.scorers.length]
    await t.ensureGrant(admin, 'ADMIN', 'setup')
    await t.ensureGrant(s1, 'SCORER', 'setup')
    await t.ensureGrant(s2, 'SCORER', 'setup')
  }
  fs.writeFileSync(TOURNAMENTS_FILE, JSON.stringify(world.tournaments.map((t) => ({
    id: t.id, name: t.name, shape: t.shape.key, owner: t.owner.username,
    teams: t.shape.teams, createdAt: new Date().toISOString(),
  })), null, 2), 'utf8')
  consoleLog(`世界初始化完成: ${world.tournaments.length} 个赛事`)
}

async function matchWorker(id) {
  const worker = `m${id}`
  const pool = world.tournaments
  while (alive() && stats.matchesFinished < cfg.targetMatches) {
    const candidates = pool.filter((t) => t.phase !== 'archived' && t.status !== 2)
    if (!candidates.length) break
    candidates.sort((a, b) => a.lastUsed - b.lastUsed)
    const t = candidates[0]
    t.lastUsed = Date.now()
    const played = await driveTournament(t, worker, 12)
    if (!played) {
      // 无比赛可打：尝试推进/生成淘汰赛，或标记完成
      const r = await playOneRound(t, worker, 1)
      if (r.done) {
        t.status = 2
        t.phase = 'finished'
        if (chance(0.15)) {
          const a = await call({
            action: 'archive.auto', tier: 'chaos', worker, method: 'PUT',
            path: `/api/v1/tournaments/${t.id}/archive`, token: t.owner.token,
            expect: { kind: 'any' }, capture: false,
          })
          if (a.ok) { t.archived = true; t.phase = 'archived'; stats.tournamentsArchived++ }
        }
      } else if (r.generated) {
        continue
      } else {
        await sleep(800)
      }
    }
    await jitter()
  }
  consoleLog(`[${worker}] 结束: 已完赛 ${stats.matchesFinished}/${cfg.targetMatches}`)
}

async function chaosWorker(id) {
  const worker = `p${id}`
  while (alive()) {
    const pool = world.tournaments.filter((t) => t.phase !== 'archived' || chance(0.2))
    if (!pool.length) { await sleep(500); continue }
    const t = pick(pool)
    if (t.status === 2) {
      // 完赛赛事也能做只读/权限探针；写类动作由 expected 分支自然拒绝
    }
    const action = pickChaosAction()
    try {
      await action.run(t, worker)
    } catch (e) {
      writeLog({ ts: new Date().toISOString(), seq: ++seq, worker, tier: 'chaos', action: action.name, verdict: 'ERROR', note: String(e).slice(0, 300) })
    }
    await jitter()
  }
  consoleLog(`[${worker}] 结束`)
}

// 确定性场景注册表：场景函数名即 --scenario 的稳定标识。
// SCENARIO_ORDER 保持历史 round % 8 的顺序，默认行为不变。
const SCENARIO_ORDER = [
  scenarioConcurrentAuth,
  scenarioConcurrentLock,
  scenarioConcurrentFinish,
  scenarioRevocationWhileLocked,
  scenarioTeamCaptainChaos,
  scenarioDeleteMemberInLineup,
  scenarioFiveFailures,
  scenarioLineupLiberoPersistence,
]
const SCENARIOS = Object.fromEntries(
  [...SCENARIO_ORDER, scenarioArchivedConcurrentWrite].map((fn) => [fn.name, fn]),
)

async function scenarioWorker() {
  const worker = 'sc'
  let round = 0
  while (alive()) {
    const active = world.tournaments.filter((t) => t.phase !== 'archived' && t.status !== 2)
    const finished = world.tournaments.filter((t) => t.status === 2)
    const t = active.length ? pick(active) : (finished.length ? pick(finished) : null)
    if (!t || t.archived) { await sleep(1000); continue }
    try {
      if (cfg.scenario) {
        consoleLog(`[${worker}] 执行筛选场景 ${cfg.scenario}`)
        await SCENARIOS[cfg.scenario](t, worker)
      } else {
        const n = round++ % SCENARIO_ORDER.length
        await SCENARIO_ORDER[n](t, worker)
        if (!t.archived) await scenarioArchivedConcurrentWrite(t, worker)
      }
    } catch (e) {
      writeLog({ ts: new Date().toISOString(), seq: ++seq, worker, tier: 'scenario', action: 'scenario.error', verdict: 'ERROR', note: String(e).slice(0, 300) })
    }
    await sleep(1500)
  }
  consoleLog(`[${worker}] 结束`)
}

async function auditWorker() {
  let i = 0
  while (alive()) {
    const t = world.tournaments[i % world.tournaments.length]
    if (t) {
      try { await auditInvariants(t, 'au') } catch (e) { /* ignore */ }
    }
    i++
    await sleep(20000)
  }
}

function writeSummary(extra = {}) {
  stats.endedAt = new Date().toISOString()
  stats.probes = probeResults.length ? {
    total: probeResults.length,
    pass: probeResults.filter((p) => p.pass).length,
    fail: probeResults.filter((p) => !p.pass).length,
  } : undefined
  stats.tournaments = world.tournaments.map((t) => ({
    id: t.id, name: t.name, shape: t.shape.key, phase: t.phase, status: t.status,
    archived: t.archived, matchesFinished: t.matchesFinished,
  }))
  fs.writeFileSync(SUMMARY_FILE, JSON.stringify({ config: cfg, stats, ...extra }, null, 2), 'utf8')
  fs.writeFileSync(COVERAGE_FILE, JSON.stringify(coverage, null, 2), 'utf8')
}

async function cleanup() {
  if (cfg.cleanup !== 'delete') return
  const ids = [...world.tournaments, ...fixtures].map((t) => t.id).filter(Boolean)
  if (!ids.length) return
  consoleLog(`清理 ${ids.length} 个混沌赛事（按 tournament_id 精确删除）…`)
  const list = ids.map((x) => `'${x}'`).join(',')
  const matchSub = `SELECT id FROM match_record WHERE tournament_id IN (${list})`
  const sql = `
    DELETE FROM match_event WHERE match_id IN (${matchSub});
    DELETE FROM match_lineup_config WHERE match_id IN (${matchSub});
    DELETE FROM match_report_meta WHERE match_id IN (${matchSub});
    DELETE FROM match_runtime_state WHERE match_id IN (${matchSub});
    DELETE FROM match_theme_config WHERE match_id IN (${matchSub});
    DELETE FROM match_record WHERE tournament_id IN (${list});
    DELETE FROM team_match_item WHERE tournament_id IN (${list});
    DELETE FROM tournament_qualification_override WHERE tournament_id IN (${list});
    DELETE FROM tournament_ranking_config WHERE tournament_id IN (${list});
    DELETE FROM tournament_referee_config WHERE tournament_id IN (${list});
    DELETE FROM tournament_referee_grant WHERE tournament_id IN (${list});
    DELETE FROM tournament_round_rule WHERE tournament_id IN (${list});
    DELETE FROM tournament_custom_item WHERE tournament_id IN (${list});
    DELETE FROM tournament_team_member WHERE tournament_id IN (${list});
    DELETE FROM player WHERE tournament_id IN (${list});
    DELETE FROM tournament_division WHERE tournament_id IN (${list});
    DELETE FROM tournament_favorite WHERE tournament_id IN (${list});
    DELETE FROM tournament WHERE id IN (${list});
  `
  const out = dbQuery(sql)
  consoleLog(out === null ? '清理失败（mysql 不可用，产物已保留）' : '清理完成')
}

async function main() {
  const t0 = Date.now()
  if (cfg.scenario && !SCENARIOS[cfg.scenario]) {
    console.error(`未知场景: ${cfg.scenario}`)
    console.error('可用场景:')
    for (const name of Object.keys(SCENARIOS)) console.error(`  - ${name}`)
    process.exit(1)
  }
  await setupWorld()
  if (cfg.scenario) consoleLog(`单场景筛选: ${cfg.scenario}（scenarioWorker 只执行该场景）`)

  if (!cfg.skipCoverage) {
    await probeTour()
  }

  consoleLog('===== 混沌阶段开始 =====')
  const workers = []
  for (let i = 0; i < cfg.matchWorkers; i++) workers.push(matchWorker(i + 1))
  for (let i = 0; i < Math.max(1, cfg.workers - cfg.matchWorkers - 1); i++) workers.push(chaosWorker(i + 1))
  if (!cfg.skipScenarios) workers.push(scenarioWorker())
  workers.push(auditWorker())

  const heartbeat = setInterval(() => {
    const left = Math.max(0, Math.round((cfg.stopAt - Date.now()) / 1000))
    consoleLog(`[心跳] 完赛 ${stats.matchesFinished}/${cfg.targetMatches} · 动作 ${stats.actions} · BUG ${stats.verdicts.BUG} / 5xx ${stats.verdicts.BUG_5XX} · 剩余 ${left}s`)
    writeSummary()
  }, 30000)

  await Promise.all(workers)
  clearInterval(heartbeat)
  writeSummary({ elapsedMs: Date.now() - t0 })
  await cleanup()
  if (cfg.scenario) {
    const total = probeResults.length
    const failed = probeResults.filter((p) => !p.pass).length
    consoleLog(total
      ? `[单场景] ${cfg.scenario}: 断言 ${total} 条，失败 ${failed} 条`
      : `[单场景] 警告: ${cfg.scenario} 未产生断言（前置条件未满足）`)
  }
  consoleLog(`===== 结束: 完赛 ${stats.matchesFinished} 场 / 动作 ${stats.actions} 条 / BUG ${stats.verdicts.BUG} + 5xx ${stats.verdicts.BUG_5XX} =====`)
  consoleLog(`产物目录: ${cfg.outDir}`)
  consoleLog(`下一步: node scripts/chaos-2026/audit.mjs --run ${cfg.runId}`)
}

main().catch((e) => {
  console.error(e)
  try { writeSummary({ fatal: String(e && e.stack || e) }) } catch { /* ignore */ }
  process.exit(1)
})
