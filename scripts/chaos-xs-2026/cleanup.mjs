/**
 * chaos-xs-2026 独立清理器：进程被强杀/熔断后的人工收尾。
 * 读 outputs/chaos-xs-2026/<runId>/tournaments.json，登录该 run 的创建者号，
 * 对每个自建赛事：未完赛先退赛驱动完赛，再归档。只操作清单内精确 id，绝不宽口径。
 *
 * 用法：node scripts/chaos-xs-2026/cleanup.mjs --run <runId> [--base https://api.eunomia.cc] [--dry]
 * --dry 只报告状态不写。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const REPO_ROOT = path.resolve(__dirname, '../..')
const args = {}
for (let i = 2; i < process.argv.length; i++) {
  const a = process.argv[i]
  if (a.startsWith('--')) { args[a.slice(2)] = process.argv[i + 1] && !process.argv[i + 1].startsWith('--') ? process.argv[++i] : true }
}
const runId = args.run
if (!runId) { console.error('用法：node cleanup.mjs --run <runId> [--dry]'); process.exit(1) }
const BASE = String(args.base || 'https://api.eunomia.cc').replace(/\/$/, '')
const DRY = !!args.dry
const DENYLIST = new Set(['2123424088301387778', '2121188794214793217'])
const dir = path.join(REPO_ROOT, 'outputs', 'chaos-xs-2026', String(runId))
const list = JSON.parse(fs.readFileSync(path.join(dir, 'tournaments.json'), 'utf-8'))
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

async function req(method, p, { body, token, lockToken } = {}) {
  for (let attempt = 0; attempt < 5; attempt++) {
    const headers = { 'Content-Type': 'application/json' }
    if (token) headers.Authorization = `Bearer ${token}`
    if (lockToken) headers['X-Match-Lock-Token'] = lockToken
    const res = await fetch(BASE + p, { method, headers, body: body ? JSON.stringify(body) : undefined, signal: AbortSignal.timeout(20000) })
    if (res.status === 429) { await sleep(6000 * (attempt + 1)); continue }
    const j = await res.json().catch(() => ({}))
    return { status: res.status, code: j.code, data: j.data, msg: j.message }
  }
  return { status: 429, msg: '限流重试耗尽' }
}
const writeStamps = []
async function pace() {
  for (;;) {
    const now = Date.now()
    while (writeStamps.length && now - writeStamps[0] > 60000) writeStamps.shift()
    if (writeStamps.length < 45) { writeStamps.push(now); return }
    await sleep(2000)
  }
}
async function wreq(method, p, opts) { await pace(); return req(method, p, opts) }
// 锁失败诊断+租约重试（创建者属 isOperator 可锁场，MatchAccessGuard:126-128；失败多为他人活跃锁，等 75s 租约过期）
async function lockMatchCleanup(matchId) {
  for (let attempt = 0; attempt < 2; attempt++) {
    const lt = newToken()
    const lk = await wreq('POST', `/api/v1/matches/${matchId}/lock`, { body: { lockToken: lt }, token })
    if (lk.data?.success === true) return lt
    console.log(`  ⚠️ 锁失败 ${matchId} (第${attempt + 1}次): ${lk.msg || JSON.stringify(lk.data)}`)
    if (attempt === 0) { console.log('  …等 80s 锁租约过期后重试'); await sleep(80000) }
  }
  return null
}

const creatorName = (`chaos_xs_cr_${runId}`).toLowerCase().replace(/[^a-z0-9_]/g, '').slice(0, 30) // 与 run.mjs 同口径：^[a-z0-9_]{3,32}$
let login = await req('POST', '/api/v1/auth/password-login', { body: { username: creatorName, password: 'ChaosXs#2026' } })
if (login.code !== 0) { console.error(`创建者 ${creatorName} 登录失败：${login.msg}`); process.exit(1) }
const token = login.data.token
console.log(`清理 run=${runId}，赛事 ${list.length} 个${DRY ? '（DRY 只读）' : ''}`)

const ITEMS = [['MS', 1], ['WS', 1], ['MD', 2], ['WD', 2], ['XD', 2]]
for (const t of list) {
  if (DENYLIST.has(t.id)) { console.error(`💀 清单含 DENYLIST id ${t.id}，拒绝操作`); process.exit(1) }
  const d = await req('GET', `/api/v1/tournaments/${t.id}`, { token })
  if (d.data?.archived) { console.log(`✅ ${t.id} 已归档`); continue }
  console.log(`▶ ${t.id} ${t.name} status=${d.data?.status}`)
  if (DRY) continue
  if (d.data?.status !== 2) {
    // 退赛驱动完赛：小组+淘汰全部父场
    const g = await req('GET', `/api/v1/tournaments/${t.id}/groups`, { token })
    const parents = (g.data?.groups || []).flatMap((x) => x.matches || [])
    const b = await req('GET', `/api/v1/tournaments/${t.id}/bracket`, { token })
    for (const m of b.data?.matches || []) if (m.stageType === 1) parents.push(m)
    const teamsR = await req('GET', `/api/v1/tournaments/${t.id}/teams`, { token })
    const teams = (teamsR.data?.teams || []).map((x) => ({ id: String(x.id || x.participantId), members: x.members || [] }))
    const byId = (id) => teams.find((x) => x.id === String(id))
    for (const p of parents) {
      if (p.status === 2 || p.status === 3 || !p.leftPlayerId || !p.rightPlayerId) continue
      const lt = await lockMatchCleanup(p.id)
      if (!lt) continue
      const L = byId(p.leftPlayerId), R = byId(p.rightPlayerId)
      const items = ITEMS.map(([code, n]) => ({ itemCode: code, leftMemberIds: L.members.slice(0, n).map((m) => m.id), rightMemberIds: R.members.slice(0, n).map((m) => m.id) }))
      await wreq('PUT', `/api/v1/matches/${p.id}/team-lineup`, { body: { items }, token, lockToken: lt })
      const rule = p.stageType === 1 ? { p: 21 } : { p: 15 }
      for (const [code] of ITEMS) {
        const s = await wreq('PUT', `/api/v1/matches/${p.id}/team-items/${code}/start`, { token, lockToken: lt })
        if (s.code !== 0 || !s.data?.childMatchId) continue
        const cid = s.data.childMatchId
        const ct = newToken(); const cl = await wreq('POST', `/api/v1/matches/${cid}/lock`, { body: { lockToken: ct }, token })
        if (cl.data?.success !== true) continue
        await wreq('PUT', `/api/v1/matches/${cid}/finish`, {
          body: { winnerSide: 'left', leftScore: 2, rightScore: 0, leftGameWins: 2, rightGameWins: 0, retiredSide: 'right', gameScores: [{ gameNo: 1, leftScore: rule.p, rightScore: 8, winnerSide: 'left' }, { gameNo: 2, leftScore: 11, rightScore: 7, winnerSide: 'left' }] },
          token, lockToken: ct,
        })
      }
      await wreq('PUT', `/api/v1/matches/${p.id}/team-match/settle`, { token, lockToken: lt })
      await wreq('POST', `/api/v1/matches/${p.id}/release`, { body: { lockToken: lt }, token })
    }
    // 并列裁定 + 生成淘汰（若需要）
    const st = await req('GET', `/api/v1/tournaments/${t.id}/group-standings`, { token })
    const standings = collect(st.data)
    if (standings.some((s) => s.tieUnresolved)) {
      const byGroup = new Map()
      for (const s of standings) { if (!byGroup.has(s.groupNo)) byGroup.set(s.groupNo, []); byGroup.get(s.groupNo).push(s) }
      const overrides = []
      for (const [gn, l] of byGroup) {
        const tied = l.filter((s) => s.tieUnresolved); if (!tied.length) continue
        const fixed = new Set(l.filter((s) => s.qualified && !s.tieUnresolved).map((s) => s.rank))
        const slots = []; for (let k = 1; k <= 2; k++) if (!fixed.has(k)) slots.push(k)
        tied.slice(0, slots.length).forEach((s, i) => overrides.push({ groupNo: gn, rankSlot: slots[i], playerId: s.playerId }))
      }
      await wreq('PUT', `/api/v1/tournaments/${t.id}/qualification-overrides`, { body: { overrides }, token })
    }
    const d2 = await req('GET', `/api/v1/tournaments/${t.id}`, { token })
    if (!d2.data?.divisions?.[0]?.knockoutGenerated) await wreq('POST', `/api/v1/tournaments/${t.id}/generate-knockout`, { body: {}, token })
    // 淘汰赛多遍驱动：QF 完赛晋级填充后半决赛才就绪，单遍必漏（2026-11-21 r2 赛事2 教训）
    for (let pass = 0; pass < 6; pass++) {
      const b2 = await req('GET', `/api/v1/tournaments/${t.id}/bracket`, { token })
      const ready = (b2.data?.matches || []).filter((p) => p.stageType === 1 && p.status !== 2 && p.status !== 3 && p.leftPlayerId && p.rightPlayerId)
      if (!ready.length) break
      for (const p of ready) {
        const lt = await lockMatchCleanup(p.id)
        if (!lt) continue
        const L = byId(p.leftPlayerId), R = byId(p.rightPlayerId)
        const items = ITEMS.map(([code, n]) => ({ itemCode: code, leftMemberIds: L.members.slice(0, n).map((m) => m.id), rightMemberIds: R.members.slice(0, n).map((m) => m.id) }))
        await wreq('PUT', `/api/v1/matches/${p.id}/team-lineup`, { body: { items }, token, lockToken: lt })
        for (const [code] of ITEMS) {
          const s = await wreq('PUT', `/api/v1/matches/${p.id}/team-items/${code}/start`, { token, lockToken: lt })
          if (s.code !== 0 || !s.data?.childMatchId) continue
          const ct = newToken(); const cl = await wreq('POST', `/api/v1/matches/${s.data.childMatchId}/lock`, { body: { lockToken: ct }, token })
          if (cl.data?.success !== true) continue
          await wreq('PUT', `/api/v1/matches/${s.data.childMatchId}/finish`, { body: { winnerSide: 'left', leftScore: 2, rightScore: 0, leftGameWins: 2, rightGameWins: 0, retiredSide: 'right', gameScores: [{ gameNo: 1, leftScore: 21, rightScore: 8, winnerSide: 'left' }, { gameNo: 2, leftScore: 11, rightScore: 7, winnerSide: 'left' }] }, token, lockToken: ct })
        }
        await wreq('PUT', `/api/v1/matches/${p.id}/team-match/settle`, { token, lockToken: lt })
        await wreq('POST', `/api/v1/matches/${p.id}/release`, { body: { lockToken: lt }, token })
      }
    }
  }
  const ar = await wreq('PUT', `/api/v1/tournaments/${t.id}/archive`, { token })
  if (ar.code === 0) console.log(`  ✅ 已归档 ${t.id}`)
  else {
    console.log(`  ❌ 归档失败 ${t.id}: ${ar.msg}`)
    const d2 = await req('GET', `/api/v1/tournaments/${t.id}`, { token })
    console.log(`  残留：status=${d2.data?.status} archived=${d2.data?.archived} ko=${d2.data?.divisions?.[0]?.knockoutGenerated}（人工核查 groups/bracket 未完成场次）`)
  }
}
function newToken() { return `xscleanup_${Date.now()}_${Math.floor(Math.random() * 1e6)}` }
function collect(obj, gn = null, out = []) {
  if (!obj || typeof obj !== 'object') return out
  if (Array.isArray(obj)) { for (const v of obj) collect(v, gn, out); return out }
  const g = obj.groupNo ?? gn
  if (obj.playerId != null && obj.rank != null) out.push({ ...obj, groupNo: g })
  for (const v of Object.values(obj)) if (v && typeof v === 'object') collect(v, g, out)
  return out
}
console.log('清理完成')