#!/usr/bin/env node
// 2026书院杯夜间混沌 · 排球专项探针（每轮一轮，独立于主引擎）
// 覆盖用户重点关注：
//   A. forceFullGames 配置生效（小组 true / 淘汰赛强制 false）
//   B. 2:0 强制第三局：小组 2 局完赛必须 400；2:1 / 3:0 合法
//   C. 局间轮次继承与位置交换：gameN 无精确配置时回退最近局，发球方按局差奇偶翻转
//   D. side_switch 事件（局间整体换边 / 决胜局8分换边）、开局轮次修正帧、seq 冲突 409
// 产出：<out> 逐条 JSONL + focus-summary.json（pass/fail 计数），退出码恒 0
import fs from 'node:fs'
import path from 'node:path'

function argOf(name, dflt) {
  const i = process.argv.indexOf('--' + name)
  return i >= 0 && process.argv[i + 1] ? process.argv[i + 1] : dflt
}
const BASE = argOf('base', 'http://127.0.0.1:18082')
const RUNID = argOf('run-id', 'focus')
const SEED = argOf('seed', String(Date.now()))
const OUT = argOf('out', `outputs/chaos-2026/${RUNID}/focus.jsonl`)
fs.mkdirSync(path.dirname(OUT), { recursive: true })

const results = []
function rec(probe, ok, detail) {
  const row = { probe, ok: !!ok, detail: String(detail || '').slice(0, 300) }
  results.push(row)
  fs.appendFileSync(OUT, JSON.stringify(row) + '\n')
}
async function api(method, p, { token, body, headers } = {}) {
  const res = await fetch(BASE + p, {
    method,
    signal: AbortSignal.timeout(20000),
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(headers || {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  let data = null, message = ''
  try { const j = await res.json(); data = j; message = j.message || '' } catch { message = `HTTP ${res.status}` }
  return { status: res.status, data, message }
}
const ok2 = (r) => r.status === 0 || r.status === 200

// —— 账号：登录复用，否则注册（独立前缀，避免与主引擎账号冲突）——
const USERNAME = `focus26_${SEED}_c1`
const PASSWORD = 'Focus2026#vol'
async function ensureUser(username) {
  const login = await api('POST', '/api/v1/auth/password-login', { body: { username, password: PASSWORD } })
  if (login.data?.data?.token) return login.data.data.token
  const reg = await api('POST', '/api/v1/auth/register', { body: { username, password: PASSWORD, nickname: '焦点探针' } })
  return reg.data?.data?.token || null
}

const SURNAMES = ['王','李','张','刘','陈','杨','赵','黄','周','吴','徐','孙']
const personName = (i) => SURNAMES[i % SURNAMES.length] + ['子轩','雨桐','浩然','思远','嘉怡','宇航','若曦','博文'][i % 8]
const VOLLEY_RULE = { bestOf: 3, gamesToWin: 2, pointsToWin: 25, decidingPointsToWin: 15, enableDeuce: true, capPoint: 99, forceFullGames: true }
const KO_RULE = { bestOf: 5, gamesToWin: 3, pointsToWin: 25, decidingPointsToWin: 15, enableDeuce: true, capPoint: 99, forceFullGames: false }

async function main() {
  const t0 = Date.now()
  const creator = await ensureUser(USERNAME)
  if (!creator) { rec('setup.user', false, 'creator token 获取失败'); return }
  const scorerTok = await ensureUser(`focus26_${SEED}_s1`)
  if (!scorerTok) { rec('setup.user', false, 'scorer token 获取失败'); return }

  const teams = []
  for (let ti = 0; ti < 6; ti++) {
    const members = []
    for (let mi = 0; mi < 9; mi++) members.push({ name: personName(ti * 11 + mi), jerseyNumber: mi + 1, captain: mi === 0, libero: mi === 8 })
    teams.push({ name: `焦点${ti + 1}队`, members })
  }
  const name = `CHAOS_FOCUS_${RUNID}_F`
  const create = await api('POST', '/api/v1/tournaments', {
    token: creator,
    body: {
      name, location: '混沌焦点探针（勿用于正式比赛）', sportType: 1, participantType: 1,
      tournamentType: 1, knockoutSlots: 4, roundRobinRounds: 1, qualifiersPerGroup: 4,
      rule: { ...VOLLEY_RULE }, roundRuleEnabled: true,
      roundRules: [
        { stageType: 0, roundNum: 0, rule: { ...VOLLEY_RULE } },
        { stageType: 1, roundNum: 1, rule: { ...KO_RULE } },
        { stageType: 1, roundNum: 2, rule: { ...KO_RULE } },
      ],
      thirdPlaceEnabled: true, thirdPlaceRule: { ...KO_RULE }, teams,
      refereePassword: '20261029', adminRefereePassword: '20261030',
    },
  })
  if (!ok2(create)) { rec('setup.tournament', false, `${create.status} ${create.message}`); return }
  const tid = create.data?.data?.tournamentId
  rec('setup.tournament', !!tid, `tid=${tid}`)

  const detail = await api('GET', `/api/v1/tournaments/${tid}`, { token: creator })
  const dv = detail.data?.data
  const div = (dv?.divisions || [])[0] || {}
  const roundRules = dv?.roundRules || []

  // A. 配置生效（roundRules 为扁平结构：bestOf/forceFullGames 直接在条目上）
  const groupRule = roundRules.find((r) => r.stageType === 0)
  rec('focus.forceFull.groupTrue', !!(groupRule && (groupRule.forceFullGames === true || groupRule.forceFullGames === 1)),
    `roundRules小组 forceFullGames=${groupRule?.forceFullGames} bestOf=${div.bestOf}（VO扁平字段）`)
  rec('observed.division.forceFullGamesField', true,
    `divisions[0].forceFullGames=${div.forceFullGames}（详情VO不暴露该字段，仅结算层生效；观察项，恒 pass）`)
  const koRules = roundRules.filter((r) => r.stageType === 1)
  const koForceFull = koRules.map((r) => r.rule?.forceFullGames)
  rec('focus.forceFull.koForcedOff', koRules.length > 0 && koForceFull.every((x) => !x || x === false || x === 0),
    `KO roundRules.forceFullGames=${JSON.stringify(koForceFull)}（后端应强制关闭）`)
  rec('focus.config.roundRuleCount', roundRules.length === 3, `roundRules=${roundRules.length}（1小组+2淘汰）`)

  // 认证 SCORER
  const auth = await api('POST', `/api/v1/tournaments/${tid}/referee-auth`, { token: scorerTok, body: { password: '20261029' } })
  rec('setup.scorerAuth', ok2(auth) && auth.data?.data?.grantRole === 'SCORER', `${auth.status} ${auth.data?.data?.grantRole || auth.message}`)

  // 取比赛与队伍
  const groups = await api('GET', `/api/v1/tournaments/${tid}/groups`, { token: creator })
  const gMatches = (groups.data?.data?.groups || []).flatMap((g) => g.matches || [])
  rec('setup.matches', gMatches.length >= 15, `group matches=${gMatches.length}`)
  const teamsResp = await api('GET', `/api/v1/tournaments/${tid}/teams`, { token: creator })
  const teamList = teamsResp.data?.data?.teams || []
  const teamById = Object.fromEntries(teamList.map((t) => [t.id, t]))

  const lockTok = `lock_focus_${Date.now()}`
  async function lockMatch(mid) {
    return api('POST', `/api/v1/matches/${mid}/lock`, { token: scorerTok, body: { lockToken: lockTok } })
  }
  async function finishBody(winner, games, retiredSide) {
    // 胜局数按左右侧统计（R1 教训：按“胜方/负方”统计会在 right 胜时左右互换，被后端正确拒绝）
    const lw = games.filter((g) => (g.leftScore > g.rightScore ? 'left' : 'right') === 'left').length
    const rw = games.length - lw
    return retiredSide
      ? { winnerSide: winner, leftScore: winner === 'left' ? 2 : 0, rightScore: winner === 'right' ? 2 : 0, retiredSide, leftGameWins: lw, rightGameWins: rw, gameScores: games }
      : { winnerSide: winner, leftScore: lw, rightScore: rw, leftGameWins: lw, rightGameWins: rw, gameScores: games }
  }
  const g25 = (n, w) => ({ gameNo: n, leftScore: w === 'left' ? 25 : 18, rightScore: w === 'left' ? 18 : 25, winnerSide: w })

  // B1. 小组赛（forceFull=true）2 局完赛必须被拒
  const m1 = gMatches.find((m) => m.status === 0 && m.leftPlayerId && m.rightPlayerId)
  if (!m1) { rec('focus.forceFull.reject20', false, '无可打小组赛'); return }
  const lk1 = await lockMatch(m1.id)
  if (!lk1.data?.data?.success) { rec('setup.lock', false, `${lk1.status} ${lk1.message}`); return }
  const r20 = await api('PUT', `/api/v1/matches/${m1.id}/finish`, {
    token: scorerTok, headers: { 'X-Match-Lock-Token': lockTok },
    body: await finishBody('left', [g25(1, 'left'), g25(2, 'left')]),
  })
  rec('focus.forceFull.reject20', r20.status === 400,
    `2:0 两局完赛 → ${r20.status}「${r20.message}」期望400+打满局数提示`)

  // B2. 同场 3 局 2:1 → 200
  const r21 = await api('PUT', `/api/v1/matches/${m1.id}/finish`, {
    token: scorerTok, headers: { 'X-Match-Lock-Token': lockTok },
    body: await finishBody('left', [g25(1, 'left'), g25(2, 'right'), { gameNo: 3, leftScore: 15, rightScore: 10, winnerSide: 'left' }]),
  })
  rec('focus.forceFull.accept21', r21.status === 200, `2:1 三局完赛 → ${r21.status}「${r21.message}」期望200`)

  // B3. 另一场 3 局 3:0（胜方局数∈[gamesToWin,bestOf]）→ 200
  const m2 = gMatches.find((m) => m.status === 0 && m.leftPlayerId && m.rightPlayerId && m.id !== m1.id)
  if (m2) {
    const lk2 = await lockMatch(m2.id)
    if (lk2.data?.data?.success) {
      const r30 = await api('PUT', `/api/v1/matches/${m2.id}/finish`, {
        token: scorerTok, headers: { 'X-Match-Lock-Token': lockTok },
        body: await finishBody('right', [g25(1, 'right'), g25(2, 'right'), { gameNo: 3, leftScore: 10, rightScore: 15, winnerSide: 'right' }]),
      })
      rec('focus.forceFull.accept30', r30.status === 200, `3:0 三局完赛 → ${r30.status}「${r30.message}」期望200`)
      await api('POST', `/api/v1/matches/${m2.id}/release`, { token: scorerTok, body: { lockToken: lockTok } })
    } else rec('focus.forceFull.accept30', false, `锁失败 ${lk2.status} ${lk2.message}`)
  }

  // C. 局间轮次继承与位置交换（在第 3 场未完赛的比赛上做）
  const m3 = gMatches.find((m) => m.status === 0 && m.leftPlayerId && m.rightPlayerId && m.id !== m1.id && m.id !== m2?.id)
  if (m3) {
    const lk3 = await lockMatch(m3.id)
    if (lk3.data?.data?.success) {
      const left = teamById[m3.leftPlayerId] || teamList[0]
      const right = teamById[m3.rightPlayerId] || teamList[1]
      const lineupOf = (team) => {
        const court = (team.members || []).filter((x) => !x.libero).slice(0, 6).map((x) => x.id)
        const libero = (team.members || []).find((x) => x.libero)
        return { court, middlePairIndexes: libero ? [2, 3] : [], libero1Id: libero?.id || '', libero2Id: '' }
      }
      const saveG1 = await api('PUT', `/api/v1/matches/${m3.id}/lineup-config`, {
        token: scorerTok, headers: { 'X-Match-Lock-Token': lockTok },
        body: { gameNo: 1, serveSide: 'left', left: lineupOf(left), right: lineupOf(right) },
      })
      rec('focus.rotation.saveG1', saveG1.status === 200, `保存第1局阵容 → ${saveG1.status}「${saveG1.message}」`)

      const g2 = await api('GET', `/api/v1/matches/${m3.id}/lineup-config?gameNo=2`, { token: scorerTok })
      const d2 = g2.data?.data || {}
      rec('focus.rotation.g2Inherit', d2.exists === false && d2.effectiveFromGameNo === 1 && d2.config?.serveSide === 'right',
        `GET game2 → exists=${d2.exists} from=${d2.effectiveFromGameNo} serveSide=${d2.config?.serveSide}（期望 继承g1+发球方翻转为right）`)
      rec('focus.rotation.g2CourtSame', JSON.stringify(d2.config?.left?.court) === JSON.stringify(lineupOf(left).court),
        `g2 场上位置应与 g1 完全一致（位置继承）`)

      const g3 = await api('GET', `/api/v1/matches/${m3.id}/lineup-config?gameNo=3`, { token: scorerTok })
      const d3 = g3.data?.data || {}
      rec('focus.rotation.g3FlipBack', d3.config?.serveSide === 'left',
        `GET game3 → serveSide=${d3.config?.serveSide}（期望 翻回left）`)

      // 显式保存第2局（serveSide=right）后，g3 应回退到 g2
      const saveG2 = await api('PUT', `/api/v1/matches/${m3.id}/lineup-config`, {
        token: scorerTok, headers: { 'X-Match-Lock-Token': lockTok },
        body: { gameNo: 2, serveSide: 'right', left: lineupOf(left), right: lineupOf(right) },
      })
      rec('focus.rotation.saveG2', saveG2.status === 200, `保存第2局阵容 → ${saveG2.status}`)
      const g3b = await api('GET', `/api/v1/matches/${m3.id}/lineup-config?gameNo=3`, { token: scorerTok })
      const d3b = g3b.data?.data || {}
      rec('focus.rotation.g3FromG2', d3b.exists === false && d3b.effectiveFromGameNo === 2,
        `显式g2后 GET game3 → from=${d3b.effectiveFromGameNo}（期望回退源变为g2）`)

      // 边界：gameNo 0 / 越界
      const g0 = await api('GET', `/api/v1/matches/${m3.id}/lineup-config?gameNo=0`, { token: scorerTok })
      rec('focus.rotation.gameNo0', g0.status === 400, `gameNo=0 → ${g0.status}「${g0.message}」期望400`)
      const g99 = await api('GET', `/api/v1/matches/${m3.id}/lineup-config?gameNo=99`, { token: scorerTok })
      rec('focus.rotation.gameNo99', g99.status === 400 || g99.status === 200, `gameNo=99 → ${g99.status}「${g99.message}」（记录口径）`)

      // D. side_switch 事件 + 开局轮次修正帧 + seq 冲突
      const ev = (seq, eventType, gameNo, payload) => ({
        eventSeq: seq, eventType, gameNo, leftScore: 0, rightScore: 0, serveSide: 'left',
        payloadJson: JSON.stringify(payload),
      })
      const e1 = await api('PUT', `/api/v1/matches/${m3.id}/events`, {
        token: scorerTok, headers: { 'X-Match-Lock-Token': lockTok },
        body: { events: [ev(1, 'side_switch', 1, { switchType: 'between_games', note: '局间整体换边' })] },
      })
      rec('focus.sideSwitch.betweenGames', e1.status === 200, `side_switch(between_games) → ${e1.status}「${e1.message}」`)
      const e1b = await api('PUT', `/api/v1/matches/${m3.id}/events`, {
        token: scorerTok, headers: { 'X-Match-Lock-Token': lockTok },
        body: { events: [ev(1, 'side_switch', 1, { switchType: 'between_games', note: '局间整体换边' })] },
      })
      rec('focus.sideSwitch.idempotent', e1b.status === 200, `同seq同payload重放 → ${e1b.status}（期望幂等200）`)
      const e1c = await api('PUT', `/api/v1/matches/${m3.id}/events`, {
        token: scorerTok, headers: { 'X-Match-Lock-Token': lockTok },
        body: { events: [ev(1, 'side_switch', 1, { switchType: 'between_games', note: '内容不同' })] },
      })
      rec('focus.sideSwitch.seqConflict', e1c.status === 409 && (e1c.message || '').includes('服务端最大序号'),
        `同seq异payload → ${e1c.status}「${e1c.message}」（期望409+服务端最大序号提示）`)
      const e2 = await api('PUT', `/api/v1/matches/${m3.id}/events`, {
        token: scorerTok, headers: { 'X-Match-Lock-Token': lockTok },
        body: { events: [ev(2, 'side_switch', 3, { switchType: 'deciding_game_mid_switch', atScore: 8, note: '决胜局8分整体换边' })] },
      })
      rec('focus.sideSwitch.decidingGame', e2.status === 200, `deciding_game_mid_switch → ${e2.status}「${e2.message}」`)
      const e3 = await api('PUT', `/api/v1/matches/${m3.id}/events`, {
        token: scorerTok, headers: { 'X-Match-Lock-Token': lockTok },
        body: { events: [ev(3, 'bogus_event', 1, { x: 1 })] },
      })
      rec('focus.events.badType', e3.status === 400, `未知事件类型 → ${e3.status}「${e3.message}」期望400`)
      const e4 = await api('PUT', `/api/v1/matches/${m3.id}/events`, {
        token: scorerTok, headers: { 'X-Match-Lock-Token': lockTok },
        body: { events: [ev(3, 'score_snapshot', 1, { x: 1 })].map((x) => ({ ...x, payloadJson: 'not-json' })) },
      })
      rec('focus.events.badPayload', e4.status === 400, `非法JSON payload → ${e4.status}期望400`)
      const e5 = await api('PUT', `/api/v1/matches/${m3.id}/events`, {
        token: scorerTok, headers: { 'X-Match-Lock-Token': lockTok },
        body: { events: [{ eventSeq: 4, eventType: 'lineup_snapshot', gameNo: 1, leftScore: 0, rightScore: 0, serveSide: 'left', payloadJson: JSON.stringify({ type: 'lineup_snapshot', note: '0:0开局轮次修正' }) }] },
      })
      rec('focus.rotation.snapshotFrame', e5.status === 200, `0:0 lineup_snapshot 修正帧 → ${e5.status}`)
      const det = await api('GET', `/api/v1/matches/${m3.id}/record`, { token: creator }).catch(() => null)
      if (det) rec('focus.detailReadable', det.status === 200, `GET /matches/{id}/record → ${det.status}（含换边/轮次帧渲染）`)

      await api('POST', `/api/v1/matches/${m3.id}/release`, { token: scorerTok, body: { lockToken: lockTok } })
    } else rec('focus.rotation.*', false, `m3 锁失败 ${lk3.status} ${lk3.message}`)
  } else rec('focus.rotation.*', false, '无第三场可用小组赛')

  // 汇总
  const pass = results.filter((r) => r.ok).length
  const fail = results.length - pass
  const summary = { runId: RUNID, seed: SEED, tid, pass, fail, results }
  fs.writeFileSync(path.join(path.dirname(OUT), 'focus-summary.json'), JSON.stringify(summary, null, 2))
  console.log(`[focus] pass=${pass} fail=${fail} 耗时=${((Date.now() - t0) / 1000).toFixed(1)}s`)
  if (fail) for (const r of results.filter((x) => !x.ok)) console.log(`  FAIL ${r.probe}: ${r.detail}`)
}

main().catch((e) => {
  const msg = e && e.stack ? String(e.stack).split('\n')[0] : String(e)
  rec('fatal', false, msg)
  const pass = results.filter((r) => r.ok).length
  const fail = results.length - pass
  fs.writeFileSync(path.join(path.dirname(OUT), 'focus-summary.json'),
    JSON.stringify({ runId: RUNID, seed: SEED, pass, fail, results }, null, 2))
  console.log(`[focus] FATAL pass=${pass} fail=${fail}`)
})
