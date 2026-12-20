#!/usr/bin/env node
/**
 * R4-01B 旧版执裁心跳协同释放 —— 可复现协议测试（忠实复现冻结版 mp/v2.4.4 的 /lock + /heartbeat 协议）。
 *
 * 只读调用隔离后端（默认 http://127.0.0.1:18280），真实计时等待，不修改任何业务阈值或数据库。
 * 本文件仅覆盖“旧版 /lock 协议”的核心心跳释放语义；完整矩阵（含并发/排球/交叉协议）
 * 见 .tools/opc-r401b/scripts/protocol-cases.mjs。
 *
 * ⚠️ 协议模拟：本脚本用 Node/HTTP 忠实复现冻结客户端请求，不等同于微信真机结论。
 *
 * 前置：隔离后端已用独立 H2 内存库与独立测试赛事启动；账号 r401b_admin / r401b_refA / r401b_refB 可用
 *       （或通过 --user/--pass 指定；脚本会自动 register-or-login）。
 *
 * 用法：
 *   node test-r4-legacy-heartbeat.cjs                 # 默认快速核心 B01,B02,B03,B04
 *   node test-r4-legacy-heartbeat.cjs --all           # 追加 B07,B08（真实 180s/75s 计时，耗时较长）
 *   node test-r4-legacy-heartbeat.cjs --cases=B02,B04
 *   BASE=http://127.0.0.1:18280 node test-r4-legacy-heartbeat.cjs
 */
const BASE = process.env.BASE || 'http://127.0.0.1:18280'
const PWD = process.env.R4_PASS || 'Pass#12345'
const REF_PWD = '20261219'
const argv = process.argv.slice(2)
const flag = k => argv.some(a => a === '--' + k)
const opt = (k, d) => { const a = argv.find(x => x.startsWith('--' + k + '=')); return a ? a.split('=')[1] : d }

const sleep = ms => new Promise(r => setTimeout(r, ms))
const now = () => Date.now()
const T0 = now()
async function req(method, path, { token, body, headers = {} } = {}) {
  const res = await fetch(BASE + path, { method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}), ...headers }, body: body ? JSON.stringify(body) : undefined })
  const txt = await res.text(); let data; try { data = JSON.parse(txt) } catch { data = txt }
  return { status: res.status, data }
}
const jwtUid = t => { try { return JSON.parse(Buffer.from(t.split('.')[1], 'base64url').toString()).userId } catch { return null } }
async function account(key) {
  const username = 'r401b_' + key
  let r = await req('POST', '/api/v1/auth/register', { body: { username, password: PWD, nickname: 'R401B-' + key } })
  let token = r.data?.data?.token
  if (!token) { r = await req('POST', '/api/v1/auth/password-login', { body: { username, password: PWD } }); token = r.data?.data?.token }
  if (!token) throw new Error('登录失败 ' + key + ' ' + JSON.stringify(r.data))
  return { token, userId: jwtUid(token), username }
}
async function createSingles(admin, tag) {
  const c = await req('POST', '/api/v1/tournaments', { token: admin.token, body: { name: 'R4-LEGACY-' + tag + '-' + Math.random().toString(36).slice(2, 6), location: '隔离馆', sportType: 0, participantType: 0, tournamentType: 0, playerCount: 1, refereePassword: REF_PWD, rule: { bestOf: 3, gamesToWin: 2, pointsToWin: 21, enableDeuce: true, capPoint: 30 }, players: [{ name: 'A' }, { name: 'B' }, { name: 'C' }, { name: 'D' }] } })
  const tid = c.data?.data?.tournamentId
  const det = await req('GET', '/api/v1/tournaments/' + tid, { token: admin.token })
  const did = (det.data?.data?.divisions || [])[0]?.divisionId
  const b = await req('GET', '/api/v1/tournaments/' + tid + '/bracket', { token: admin.token })
  const ms = (b.data?.data?.matches || []).filter(m => m.leftPlayerId && m.rightPlayerId && m.status === 0)
  return { tid, did, matches: ms }
}
const lock = (tok, mid, lt) => req('POST', '/api/v1/matches/' + mid + '/lock', { token: tok, body: { lockToken: lt } })
const hb = (tok, mid, lt) => req('POST', '/api/v1/matches/' + mid + '/heartbeat', { token: tok, body: { lockToken: lt } })
const status = (tok, mid, lt) => req('GET', '/api/v1/matches/' + mid + '/lock-status', { token: tok, headers: { 'X-Match-Lock-Token': lt } })
async function sessions(tok, tid, did) { const r = await req('GET', '/api/v1/tournaments/' + tid + '/divisions/' + did + '/referee-sessions', { token: tok }); return r.data?.data || [] }
async function sessionOf(tok, tid, did, mid) { return (await sessions(tok, tid, did)).find(s => s.matchId === mid) || null }
const forceRelease = (tok, tid, mid, version) => req('POST', '/api/v1/tournaments/' + tid + '/matches/' + mid + '/force-release', { token: tok, body: { version } })
async function score(tok, mid, lt, seq) { return req('PUT', '/api/v1/matches/' + mid + '/events', { token: tok, headers: { 'X-Match-Lock-Token': lt }, body: { events: [{ eventSeq: seq, eventType: 'score_snapshot', gameNo: 1, leftScore: 1, rightScore: 0, serveSide: 'left', payloadJson: JSON.stringify({ reason: 'score' }) }] } }) }

const results = []
const assert = (c, m) => { if (!c) throw new Error('ASSERT: ' + m) }
async function run(id, fn, A) {
  const s = now()
  try { const detail = await fn(A); results.push({ id, pass: true, ms: now() - s, detail }); console.log(`PASS ${id} (${now() - s}ms)`) }
  catch (e) { results.push({ id, pass: false, ms: now() - s, error: String(e.message) }); console.log(`FAIL ${id} (${now() - s}ms): ${e.message}`) }
}
async function setup(A, tag) { const t = await createSingles(A.admin, tag); await req('POST', '/api/v1/tournaments/' + t.tid + '/referee-auth', { token: A.refA.token, body: { password: REF_PWD } }); return t }

// B01 心跳只续租不重置业务空闲
async function B01(A) { const t = await setup(A, 'B01'); const mid = t.matches[0].id, lt = 'B01'; await lock(A.refA.token, mid, lt); const idles = []; for (let i = 0; i < 3; i++) { await sleep(15000); const H = await hb(A.refA.token, mid, lt); const s = await sessionOf(A.admin.token, t.tid, t.did, mid); idles.push(s.session.idleSeconds); assert(H.data.data.success === true, '心跳成功') } assert(idles[1] > idles[0] && idles[2] > idles[1], '空闲递增未被重置 ' + idles); return { idles } }
// B02 40s 前拒绝 / 40s 后申请 / 申请后锁仍有效
async function B02(A) { const t = await setup(A, 'B02'); const mid = t.matches[0].id, lt = 'B02'; await lock(A.refA.token, mid, lt); await sleep(38000); let s = await sessionOf(A.admin.token, t.tid, t.did, mid); assert(s.session.idleSeconds < 40, '40 前'); const early = await forceRelease(A.admin.token, t.tid, mid, s.session.version); assert(early.status === 409, '40 前应 409, got ' + early.status); await sleep(5000); s = await sessionOf(A.admin.token, t.tid, t.did, mid); const ok = await forceRelease(A.admin.token, t.tid, mid, s.session.version); assert(ok.status === 200 && ok.data.data.pending === true, '40 后 pending'); const st = await status(A.refA.token, mid, lt); assert(st.data.data.locked === true, '申请后锁仍有效'); return { early: early.status, pending: ok.data.data.pending, locked: st.data.data.locked } }
// B03 申请后下一次合法心跳 success=false、锁清空、下一位接手（协议层）
async function B03(A) { const t = await setup(A, 'B03'); await req('POST', '/api/v1/tournaments/' + t.tid + '/referee-auth', { token: A.refB.token, body: { password: REF_PWD } }); const mid = t.matches[0].id, lt = 'B03'; await lock(A.refA.token, mid, lt); await sleep(41000); const s = await sessionOf(A.admin.token, t.tid, t.did, mid); const fr = await forceRelease(A.admin.token, t.tid, mid, s.session.version); assert(fr.data.data.pending === true, 'pending'); const H = await hb(A.refA.token, mid, lt); assert(H.status === 200 && H.data.data.success === false, '心跳 success=false'); const st = await status(A.refA.token, mid, lt); assert(st.data.data.locked === false, '锁清空'); const take = await lock(A.refB.token, mid, 'B03-NEXT'); assert(take.data.data.success === true, '下一位接手'); return { pending: fr.data.data.pending, hbSuccess: H.data.data.success, locked: st.data.data.locked, next: take.data.data.success } }
// B04 申请后心跳前先记分 -> 取消申请、比分保存、空闲重计时
async function B04(A) { const t = await setup(A, 'B04'); const mid = t.matches[0].id, lt = 'B04'; await lock(A.refA.token, mid, lt); await sleep(41000); let s = await sessionOf(A.admin.token, t.tid, t.did, mid); await forceRelease(A.admin.token, t.tid, mid, s.session.version); const ev = await score(A.refA.token, mid, lt, 1); assert(ev.status === 200, '记分成功'); s = await sessionOf(A.admin.token, t.tid, t.did, mid); assert(s.session.pending === false, '申请取消'); assert(s.session.idleSeconds <= 3, '空闲重计时'); return { pending: s.session.pending, idle: s.session.idleSeconds } }
// B07 持续心跳 >180s：未达阈值不释放，达到后首次合法心跳释放
async function B07(A) { const t = await setup(A, 'B07'); const mid = t.matches[0].id, lt = 'B07'; await lock(A.refA.token, mid, lt); const lockAt = now(); let releasedAt = null; let lastBefore = null; for (let i = 0; i < 16; i++) { await sleep(15000); const H = await hb(A.refA.token, mid, lt); const el = Math.round((now() - lockAt) / 1000); if (H.data.data.success === true) { assert(el < 178, '未达 180 不应中断'); lastBefore = el } else { releasedAt = el; break } } assert(releasedAt && releasedAt >= 180, '达到 180s 后释放, got ' + releasedAt); return { releasedAtSec: releasedAt, lastSuccessBefore: lastBefore } }
// B08 停止心跳 75s：租约失效、旧心跳不能复活、他人接手
async function B08(A) { const t = await setup(A, 'B08'); await req('POST', '/api/v1/tournaments/' + t.tid + '/referee-auth', { token: A.refB.token, body: { password: REF_PWD } }); const mid = t.matches[0].id, lt = 'B08'; await lock(A.refA.token, mid, lt); await sleep(76000); const revive = await hb(A.refA.token, mid, lt); assert(revive.data.data.success === false, '旧心跳不能复活'); const st = await status(A.refA.token, mid, lt); assert(st.data.data.locked === false, '租约失效'); const take = await lock(A.refB.token, mid, 'B08-NEXT'); assert(take.data.data.success === true, '他人接手'); return { revive: revive.data.data.success, locked: st.data.data.locked, other: take.data.data.success } }

;(async () => {
  const A = { admin: await account('admin'), refA: await account('refA'), refB: await account('refB') }
  let ids = opt('cases', flag('all') ? 'B01,B02,B03,B04,B07,B08' : 'B01,B02,B03,B04').split(',').filter(Boolean)
  const map = { B01, B02, B03, B04, B07, B08 }
  await Promise.all(ids.filter(id => map[id]).map(id => run(id, map[id], A)))
  console.log('\n===== SUMMARY =====')
  for (const r of results) console.log(`${r.pass ? 'PASS' : 'FAIL'}  ${r.id}  ${r.pass ? '' : r.error}`)
  if (results.some(r => !r.pass)) process.exitCode = 2
})().catch(e => { console.error('FATAL', e); process.exit(1) })
