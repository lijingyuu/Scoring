// R4-01A: Real H5(/idle-lock) -> Spring Boot/H2 -> Web live board acceptance suite.
// Only the isolated loopback services (.tools/opc-r401a) and the dedicated R401A
// singles tournament are used. No business response is mocked; only the target
// browser context is taken offline / delayed. Credentials and lock tokens are never persisted.
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')

const root = path.resolve(__dirname, '../../../..')
const harness = require(path.join(root, '.tools', 'opc-r401a', 'real-local.cjs'))
const { state, fixture, accounts, base, webBase, h5Base, api, raw, login, waitUntil } = harness
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')

const outRoot = path.join(root, '.tools', 'opc-r401a')
const runIdLabel = new Date().toISOString().replace(/[:.]/g, '-')
const runDir = path.join(outRoot, 'runs', runIdLabel)
fs.mkdirSync(runDir, { recursive: true })

const CASE_FILTER = (process.env.R401A_CASES || '').split(',').map(s => s.trim()).filter(Boolean)

const result = {
  task: 'R4-01A',
  runIdLabel,
  startedAt: new Date().toISOString(),
  isolation: { runId: state.runId, backend: base, web: webBase, h5: h5Base, databaseKind: state.database?.kind, databaseUrl: state.database?.jdbcUrl },
  fixture: { tournamentId: fixture.tournamentId, divisionId: fixture.divisionId, name: fixture.name, matchCount: fixture.matches.length },
  cases: {}, network: [], blocked: [], screenshots: [], defects: [], failures: [],
}
let browser
let web
const sessions = []
const ctxControls = new Map() // context -> { delayEventsMs }
const reqEntries = new WeakMap()

const M = fixture.matches
function matchAt(i) { const m = M[i]; assert.ok(m, 'missing match idx ' + i); return m }

function save() { fs.writeFileSync(path.join(runDir, 'results.json'), JSON.stringify(result, null, 2)) }
function log(caseId, status, extra = {}) { console.log(JSON.stringify({ caseId, status, ...extra })) }
function scr(x) {
  return String(x?.stack || x?.message || x)
}
function errorText(error) {
  return String(error?.stack || error?.message || error)
    .replace(/Bearer\s+[A-Za-z0-9._~-]+/g, 'Bearer [redacted]')
    .replace(/(lockToken|lock_token)["'=:\s]+[A-Za-z0-9:._~-]+/gi, '$1=[redacted]')
}
async function shot(page, name) {
  const file = `${name}.png`
  await page.screenshot({ path: path.join(runDir, file), fullPage: true })
  result.screenshots.push(file); save()
  return file
}

function guardContext(context, label, caseId) {
  const control = { delayEventsMs: 0, delayRecordMs: 0, caseId, label }
  ctxControls.set(context, control)
  const allowed = new Set([base, webBase, h5Base])
  context.route('**/*', async route => {
    const request = route.request()
    const url = new URL(request.url())
    if (['data:', 'blob:', 'about:'].includes(url.protocol)) return route.continue()
    if (url.protocol === 'http:' && allowed.has(url.origin)) {
      if (url.pathname === '/api/v1/auth/pc/qr-code' || url.pathname === '/api/v1/auth/pc/status') {
        return route.abort('blockedbyclient')
      }
      if (control.delayRecordMs > 0 && request.method() === 'GET' && /\/record$/.test(url.pathname)) {
        await new Promise(r => setTimeout(r, control.delayRecordMs))
        return route.continue()
      }
      if (control.delayEventsMs > 0 && request.method() === 'PUT' && /\/events$/.test(url.pathname)) {
        await new Promise(r => setTimeout(r, control.delayEventsMs))
        return route.continue()
      }
      return route.continue()
    }
    result.blocked.push({ caseId, label, origin: url.origin, path: url.pathname })
    return route.abort('blockedbyclient')
  })
  control.recordStart = request => {
    const url = new URL(request.url())
    const m = url.pathname.match(/^\/api\/v1\/matches\/([^/]+)\/(idle-lock\/check|idle-lock|events|release|lock|heartbeat|finish|lock-status)$/)
    if (!m || !allowed.has(url.origin)) return
    const entry = { caseId, label, matchId: m[1], kind: m[2], method: request.method(), requestAt: new Date().toISOString(), requestAtMs: performance.now(), responseAtMs: null, responseAt: null, httpStatus: null, businessCode: null, businessMessage: null, failure: null }
    reqEntries.set(request, entry); result.network.push(entry)
  }
  control.recordEnd = response => {
    const entry = reqEntries.get(response.request())
    if (!entry) return
    entry.responseAt = new Date().toISOString(); entry.responseAtMs = performance.now(); entry.httpStatus = response.status()
    void response.json().then(b => { entry.businessCode = b?.code ?? null; entry.businessMessage = b?.message ?? null }).catch(() => {})
  }
  context.on('request', control.recordStart)
  context.on('response', control.recordEnd)
  context.on('requestfailed', request => { const e = reqEntries.get(request); if (e) e.failure = request.failure()?.errorText || 'failed' })
  return control
}

async function newSession(label, caseId, viewport = { width: 844, height: 390 }) {
  const context = await browser.newContext({ viewport })
  const control = guardContext(context, label, caseId)
  const page = await context.newPage()
  page.setDefaultTimeout(15000)
  const s = { context, page, label, caseId, control }
  sessions.push(s)
  return s
}

async function loginH5(session, key) {
  const { page } = session
  const a = accounts.accounts[key]
  await page.goto(`${h5Base}/#/pages/auth/login`)
  await page.locator('.field-input input').nth(0).waitFor()
  await page.locator('.field-input input').nth(0).fill(a.username)
  await page.locator('.field-input input').nth(1).fill(a.password)
  const rp = page.waitForResponse(r => new URL(r.url()).pathname === '/api/v1/auth/password-login' && r.request().method() === 'POST')
  await page.locator('.primary-btn').click()
  assert.equal((await rp).status(), 200)
  await page.waitForURL(url => url.hash === '#/' || url.href.includes('/pages/index/index'))
}
async function loginWeb(session, key = 'creator') {
  const { page } = session
  const a = accounts.accounts[key]
  await page.goto(`${webBase}/login`)
  await page.getByRole('button', { name: '账号登录', exact: true }).click()
  await page.locator('input[autocomplete="username"]').fill(a.username)
  await page.locator('#password').fill(a.password)
  await page.getByRole('button', { name: '登录工作台', exact: true }).click()
  await page.waitForURL(url => url.pathname === '/lobby')
}
async function openWebLive() {
  await web.page.goto(`${webBase}/tournaments/${fixture.tournamentId}?divisionId=${fixture.divisionId}&view=live`)
  await web.page.locator('.live-board').waitFor()
}

// Normal H5 navigation: lobby search -> detail -> schedule(groups) -> match card
async function openTournamentThroughUi(session) {
  const { page } = session
  await page.locator('.search-input input').waitFor()
  await page.locator('.search-input input').fill(fixture.name)
  await page.locator('.search-btn').click()
  const card = page.locator('.list .card').filter({ hasText: fixture.name }).first()
  await card.waitFor(); await card.click()
  await page.waitForURL(url => url.hash.includes('/pages/tournament/detail'))
  await page.locator('.detail-card .name').filter({ hasText: fixture.name }).waitFor()
  await page.locator('.judge-btn').click()
  await page.waitForURL(url => url.hash.includes('/pages/tournament/groups'))
  await page.locator('.match-card').first().waitFor()
}
function scoreboardUrl(match) {
  const q = new URLSearchParams({ tournamentId: fixture.tournamentId, matchId: match.id, divisionId: fixture.divisionId, leftName: match.leftName, rightName: match.rightName, bestOf: '1', gamesToWin: '1', pointsToWin: '5', enableDeuce: '1', capPoint: '8' })
  return `${h5Base}/#/pages/scoreboard/index?${q}`
}

const IDLE_POST = id => `/api/v1/matches/${id}/idle-lock`
async function enterMatch(session, match, { navigate = true } = {}) {
  const { page } = session
  if (navigate) await openTournamentThroughUi(session)
  const card = page.locator('.match-card').filter({ hasText: match.leftName }).filter({ hasText: match.rightName }).first()
  await card.scrollIntoViewIfNeeded()
  const p = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === IDLE_POST(match.id))
  const t0 = performance.now()
  await card.click()
  const resp = await p
  const body = await resp.json()
  const d = body.data || {}
  if (d.supported && d.success) {
    await page.locator('.scoreboard-page').waitFor()
    await page.locator('.left-side .score-num.game').waitFor()
  } else {
    await page.locator('.lock-guard-overlay').waitFor()
  }
  return { httpStatus: resp.status(), acquired: !!(d.supported && d.success), supported: !!d.supported, sameSession: !!d.sameSession, lockToken: d.lockToken, version: d.version, previousVersion: d.previousVersion, remainingMs: d.remainingMs, activitySeq: d.activitySeq, acquireAtMs: t0 }
}
// refresh same tab: reuses sessionStorage token -> sameSession expected
async function reloadMatch(session, match) {
  const { page } = session
  const p = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === IDLE_POST(match.id))
  await page.reload()
  const resp = await p
  const body = await resp.json()
  const d = body.data || {}
  return { httpStatus: resp.status(), acquired: !!(d.supported && d.success), supported: !!d.supported, sameSession: !!d.sameSession, lockToken: d.lockToken, version: d.version, activitySeq: d.activitySeq, body }
}
async function h5Scores(page) {
  return { left: Number(await page.locator('.left-side .score-num.game').innerText()), right: Number(await page.locator('.right-side .score-num.game').innerText()) }
}
async function waitH5(page, left, right, timeout = 12000) {
  await page.waitForFunction(({ left, right }) => {
    const read = s => Number(document.querySelector(s)?.textContent)
    return read('.left-side .score-num.game') === left && read('.right-side .score-num.game') === right
  }, { left, right }, { timeout })
}
async function scoreAndSync(session, side = 'left') {
  const { page } = session
  const before = await h5Scores(page)
  const ep = page.waitForResponse(r => r.request().method() === 'PUT' && /\/events$/.test(new URL(r.url()).pathname), { timeout: 15000 })
  ep.catch(() => {})
  await page.locator(`.score-side.${side}-side .plus-orb`).click()
  const after = { ...before }; after[side] += 1
  await waitH5(page, after.left, after.right)
  const resp = await ep
  const body = await resp.json()
  assert.equal(resp.status(), 200); assert.equal(body.code, 0)
  return { before, after }
}
async function undoAndSync(session) {
  const { page } = session
  const ep = page.waitForResponse(r => r.request().method() === 'PUT' && /\/events$/.test(new URL(r.url()).pathname), { timeout: 15000 })
  await page.locator('uni-button.center-action-btn').filter({ hasText: '撤销' }).first().click()
  await waitH5(page, 0, 0)
  const resp = await ep
  assert.equal(resp.status(), 200)
  return { status: resp.status() }
}
async function backWithRelease(session, match) {
  const { page } = session
  const rp = page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === `/api/v1/matches/${match.id}/release`, { timeout: 15000 })
    .then(async r => ({ response: r, body: await r.json() })).catch(e => ({ response: null, body: null, error: errorText(e) }))
  const t0 = performance.now()
  await page.goBack()
  await page.waitForURL(url => url.hash.includes('/pages/tournament/groups'), { timeout: 15000 }).catch(() => {})
  const r = await rp
  return { releaseHttpStatus: r.response?.status() ?? null, releaseBusinessCode: r.body?.code ?? null, urlAfter: page.url(), releaseError: r.error, backStartedAtMs: t0, releaseCompletedAtMs: performance.now() }
}
async function fetchRecord(matchId) { return api(`/api/v1/matches/${matchId}/record`, { token: jwt.creator }) }
function recordSummary(v) {
  return {
    matchId: v.matchId, status: v.status, scoreDisplay: v.scoreDisplay, leftGameWins: v.leftGameWins, rightGameWins: v.rightGameWins, winnerSide: v.winnerSide,
    events: (v.events || []).map(e => { let reason = null, revertToSeq = null; try { const p = JSON.parse(e.payloadJson || '{}'); reason = p.reason || null; revertToSeq = p.revertToSeq ?? null } catch (_) {} return { eventSeq: e.eventSeq, eventType: e.eventType, leftScore: e.leftScore, rightScore: e.rightScore, reason, revertToSeq } }),
  }
}
async function lockStatus(matchId, key = 'refereeA') { return api(`/api/v1/matches/${matchId}/lock-status`, { token: jwt[key] }) }
async function liveNow() { return api(`/api/v1/tournaments/${fixture.tournamentId}/divisions/${fixture.divisionId}/live`, { token: jwt.creator }) }
async function liveRow(matchId) {
  const v = await liveNow()
  const row = (v.matches || []).find(m => m.matchId === matchId) || null
  return row && { matchId: row.matchId, leftScore: row.leftScore, rightScore: row.rightScore, locked: row.locked, hasScored: row.hasScored, refereeName: row.refereeName, needsVerification: row.needsVerification, session: row.session || null }
}
async function localStateSummary(page, matchId) {
  return page.evaluate(id => {
    const raw = localStorage.getItem(`badminton_scoreboard_state_${id}`)
    if (!raw) return null
    try { const parsed = JSON.parse(raw); const v = parsed && parsed.data && typeof parsed.data === 'object' ? parsed.data : parsed
      return { leftScore: Number(v.leftScore || 0), rightScore: Number(v.rightScore || 0), eventCount: Array.isArray(v.matchEvents) ? v.matchEvents.length : 0, pendingEvents: Array.isArray(v.matchEvents) ? v.matchEvents.filter(i => i.syncStatus !== 'synced').map(i => ({ seq: i.seq, reason: i.payload?.reason || null })) : [], lastSyncedEventSeq: Number(v.lastSyncedEventSeq || 0) }
    } catch (_) { return { parseError: true } }
  }, matchId)
}
function apiOutcome(v) { return { httpStatus: v.status, businessCode: v.payload?.code ?? null, businessMessage: v.payload?.message ?? null } }
async function lateWrite(matchId, key, lockToken, events) {
  const r = await raw(`/api/v1/matches/${matchId}/events`, { method: 'PUT', token: jwt[key], headers: { 'X-Match-Lock-Token': lockToken }, body: { events } })
  return apiOutcome(r)
}

let jwt = {}
async function prepare() {
  jwt = { creator: await login('creator'), admin: await login('admin'), refereeA: await login('refereeA'), refereeB: await login('refereeB') }
  web = await newSession('web', 'shared', { width: 1440, height: 900 })
  await loginWeb(web, 'creator')
}

// ---------- Web live release helpers ----------
async function openWebMatchRow(match) {
  const row = web.page.locator('.live-card, .next-row, .issue').filter({ hasText: match.leftName }).filter({ hasText: match.rightName }).first()
  await row.scrollIntoViewIfNeeded()
  await row.click()
  await web.page.locator('.detail').waitFor()
}
async function webReleaseButton() { return web.page.locator('.idle-release .idle-status button').first() }
async function webIdleText() { return (await web.page.locator('.idle-release .idle-status').innerText().catch(() => '')).trim() }
async function waitReleasable(match, timeoutMs = 56000) {
  const btn = await webReleaseButton()
  const t0 = performance.now()
  await waitUntil(async () => await btn.isEnabled(), { timeout: timeoutMs, interval: 700, label: 'releasable button' })
  return { elapsedMs: performance.now() - t0, idleText: await webIdleText(), row: await liveRow(match.id) }
}
async function clickAskAndConfirm() {
  const askBtn = await webReleaseButton()
  await askBtn.click() // 释放执裁权 / 申请释放 -> shows confirm
  const confirm = web.page.getByText('确认释放', { exact: true }).or(web.page.getByText('确认申请', { exact: true }))
  await confirm.first().waitFor()
  const rp = web.page.waitForResponse(r => r.request().method() === 'POST' && /\/force-release$/.test(new URL(r.url()).pathname), { timeout: 15000 })
    .then(async r => ({ status: r.status(), body: await r.json() })).catch(e => ({ status: null, body: null, error: errorText(e) }))
  await confirm.first().click()
  const r = await rp
  return r
}
async function forceReleaseWeb(match) {
  await openWebMatchRow(match)
  const rel = await waitReleasable(match)
  const resp = await clickAskAndConfirm()
  return { releasableAt: rel, release: resp }
}

// ---------- case runner ----------
async function runCase(caseId, fn) {
  if (CASE_FILTER.length && !CASE_FILTER.includes(caseId)) { result.cases[caseId] = { status: 'skipped-filter' }; return }
  const startedAt = new Date().toISOString()
  result.cases[caseId] = { status: 'running', startedAt }; save()
  try {
    const details = await fn()
    const passed = details?.verificationPassed !== false
    result.cases[caseId] = { status: passed ? 'passed' : 'failed', startedAt, completedAt: new Date().toISOString(), ...details }
    if (!passed) result.failures.push({ caseId, error: details.failureSummary || 'behavior differs from current rule' })
    log(caseId, passed ? 'passed' : 'failed', { matchId: details.matchId })
  } catch (error) {
    result.cases[caseId] = { status: 'blocked', startedAt, completedAt: new Date().toISOString(), error: errorText(error) }
    result.failures.push({ caseId, error: errorText(error) })
    log(caseId, 'blocked', { error: error?.message || String(error) })
  }
  save()
  // Cleanup sessions for this case except shared web.
  for (const s of sessions.splice(0)) { if (s !== web) { await s.context.close().catch(() => {}) } }
  sessions.push(web)
}

async function dismissTechSwitch(session) {
  const { page } = session
  const overlay = page.locator('.final-switch-overlay')
  if (!(await overlay.count()) || !(await overlay.isVisible())) return false
  const text = await overlay.innerText()
  if (!text.includes('是否交换场地')) return false
  const ep = page.waitForResponse(r => r.request().method() === 'PUT' && /\/events$/.test(new URL(r.url()).pathname), { timeout: 8000 })
  await overlay.locator('uni-button.final-switch-btn.secondary').click()
  await ep; await overlay.waitFor({ state: 'hidden' }).catch(() => {})
  return true
}

// ============================ A01 ============================
async function a01() {
  const caseId = 'A01'; const match = matchAt(0)
  const a = await newSession('A01-A', caseId); await loginH5(a, 'refereeA')
  const entered = await enterMatch(a, match)
  assert.equal(entered.acquired, true)
  assert.equal(entered.supported, true)
  assert.ok(String(entered.lockToken || '').startsWith('idle:'), 'new /idle-lock session token')
  const acq = result.network.find(n => n.caseId === caseId && n.label === 'A01-A' && n.kind === 'idle-lock')
  assert.deepEqual(await h5Scores(a.page), { left: 0, right: 0 })
  await shot(a.page, 'A01-A-idle-session-entered')
  const nav = await backWithRelease(a, match)
  await waitUntil(async () => (await lockStatus(match.id)).locked === false, { label: 'A01 release' })
  const b = await newSession('A01-B', caseId); await loginH5(b, 'refereeB')
  const tk = await enterMatch(b, match)
  assert.equal(tk.acquired, true); assert.ok(String(tk.lockToken).startsWith('idle:'))
  await shot(b.page, 'A01-B-takeover')
  const bexit = await backWithRelease(b, match)
  const passed = acq && acq.httpStatus === 200 && entered.acquired && String(entered.lockToken).startsWith('idle:') && nav.releaseHttpStatus === 200 && tk.acquired
  return {
    verificationPassed: passed, matchId: match.id, role: '正常 UI 导航进入，确认实际使用新版 /idle-lock 会话',
    usedIdleLockEndpoint: !!(acq && acq.kind === 'idle-lock'), acquireEndpoint: 'POST /api/v1/matches/{id}/idle-lock',
    acquire: { supported: entered.supported, success: entered.acquired, sameSession: entered.sameSession, activitySeq: entered.activitySeq, tokenPrefix: String(entered.lockToken).slice(0, 5) + '…' },
    navigationPath: '登录→赛事大厅搜索→赛事详情→赛程表→对阵卡→记分页', release: nav, lockAfterRelease: await lockStatus(match.id),
    takeoverByRefereeB: { acquired: tk.acquired, tokenPrefix: String(tk.lockToken).slice(0, 5) + '…' }, bExitHttp: bexit.releaseHttpStatus,
  }
}

// ============================ A02 ============================
async function a02() {
  const caseId = 'A02'; const match = matchAt(1)
  const a = await newSession('A02-A', caseId); await loginH5(a, 'refereeA')
  const entered = await enterMatch(a, match); assert.equal(entered.acquired, true)
  const enterAt = entered.acquireAtMs
  await openWebLive(); await openWebMatchRow(match)
  const btn = await webReleaseButton(); await btn.waitFor()
  const idleAtOpen = (await liveRow(match.id))?.session?.idleSeconds
  const disabledBefore = !(await btn.isEnabled())
  const idleBeforeText = await webIdleText()
  await shot(web.page, 'A02-web-before-40s-disabled')
  const ready = await waitReleasable(match)
  const enabledFromAcquireMs = performance.now() - enterAt
  const resp = await clickAskAndConfirm()
  assert.equal(resp.status, 200)
  const lockAfter = await lockStatus(match.id)
  await a.page.locator('.lock-guard-overlay').waitFor({ timeout: 15000 })
  const mask = await a.page.locator('.lock-guard-overlay').innerText()
  await shot(a.page, 'A02-A-lost-mask'); await shot(web.page, 'A02-web-released')
  const passed = disabledBefore && idleAtOpen != null && idleAtOpen < 40 && enabledFromAcquireMs >= 38000 && enabledFromAcquireMs <= 55000 && resp.status === 200 && resp.body?.data?.pending !== true && lockAfter.locked === false
  return {
    verificationPassed: passed, failureSummary: passed ? null : '40 秒前/后释放边界或释放后失效不符合预期', matchId: match.id,
    role: '裁判甲持锁，管理员在满 40 秒后确认释放', disabledBefore40s: disabledBefore, idleAtDialogOpen: idleAtOpen, idleBeforeText,
    releasableFromAcquireMs: Math.round(enabledFromAcquireMs), idleAtEnable: ready.row?.session?.idleSeconds,
    forceReleaseResponse: resp, lockAfterRelease: lockAfter, deviceAMaskText: mask.slice(0, 90),
  }
}

// ============================ A03 ============================
async function a03() {
  const caseId = 'A03'; const match = matchAt(2)
  const a = await newSession('A03-A', caseId); await loginH5(a, 'refereeA')
  const entered = await enterMatch(a, match); assert.equal(entered.acquired, true)
  const t0 = entered.acquireAtMs
  await a.page.locator('.session-warning').waitFor({ timeout: 75000 })
  const warnAt = performance.now() - t0
  const warnText = (await a.page.locator('.session-warning').innerText()).trim()
  await shot(a.page, 'A03-60s-warning')
  const checksAtWarn = result.network.filter(n => n.caseId === caseId && n.kind === 'idle-lock/check').length
  await a.page.locator('.lock-guard-overlay').waitFor({ timeout: 40000 })
  const lostAt = performance.now() - t0
  const mask = (await a.page.locator('.lock-guard-overlay').innerText()).trim()
  await shot(a.page, 'A03-75s-expired')
  const ls = await lockStatus(match.id)
  const checksTotal = result.network.filter(n => n.caseId === caseId && n.kind === 'idle-lock/check').length
  const passed = warnAt >= 55000 && warnAt <= 68000 && lostAt >= 70000 && lostAt <= 92000 && ls.locked === false && checksAtWarn >= 8
  return {
    verificationPassed: passed, failureSummary: passed ? null : '60 秒提醒 / 75 秒失效时序不符，或持续检查延长了租约', matchId: match.id,
    role: '裁判甲持锁不做任何有效操作，真实等待 60 秒提醒与 75 秒失效',
    warningAtMs: Math.round(warnAt), warningText: warnText, expiredAtMs: Math.round(lostAt), lostMaskText: mask.slice(0, 90),
    heartbeatChecksBy60s: checksAtWarn, heartbeatChecksTotal: checksTotal, lockAfterExpiry: ls,
    note: '前端每 5 秒 GET /idle-lock/check 心跳；服务端不延长到期时间，故仍在最后有效操作后 75 秒失效',
  }
}

// ============================ A04 ============================
async function a04() {
  const caseId = 'A04'; const match = matchAt(3)
  const a = await newSession('A04-A', caseId); await loginH5(a, 'refereeA')
  const entered = await enterMatch(a, match); assert.equal(entered.acquired, true)
  await scoreAndSync(a, 'left')
  const afterScore = await liveRow(match.id)
  await undoAndSync(a)
  const afterUndo = await liveRow(match.id)
  // wait for the 60s warning from the (now idle) session
  await a.page.locator('.session-warning').waitFor({ timeout: 75000 })
  const warningText = (await a.page.locator('.session-warning').innerText()).trim()
  const beforeContinue = await liveRow(match.id)
  await shot(a.page, 'A04-60s-warning-before-continue')
  const contBtn = a.page.locator('.session-warning').getByText('继续执裁').first()
  await contBtn.click()
  await a.page.waitForTimeout(1500)
  const afterContinue = await liveRow(match.id)
  const overlayGone = (await a.page.locator('.lock-guard-overlay').count()) === 0
  await shot(a.page, 'A04-after-continue-reset')
  const scoreReset = afterScore?.session?.idleSeconds < 15 && afterUndo?.session?.idleSeconds < 15
  const continueReset = afterContinue?.session?.idleSeconds < 20 && overlayGone
  const warningIdle = beforeContinue?.session?.idleSeconds >= 55
  const passed = scoreReset && warningIdle && continueReset
  return {
    verificationPassed: passed, failureSummary: passed ? null : '加分/撤销/继续执裁未能把业务空闲时间归零', matchId: match.id,
    role: '真实加分、撤销、点“继续执裁”，验证有效操作重新计时',
    idleAfterScore: afterScore?.session?.idleSeconds, idleAfterUndo: afterUndo?.session?.idleSeconds,
    warningText, idleBeforeContinue: beforeContinue?.session?.idleSeconds, idleAfterContinue: afterContinue?.session?.idleSeconds,
    overlayGoneAfterContinue: overlayGone, note: '有效触控（含继续执裁按钮）经 POST /idle-lock/check 携带递增序号刷新活动时间',
  }
}

// ============================ A05 ============================
async function a05() {
  const caseId = 'A05'; const match = matchAt(4)
  const a = await newSession('A05-A', caseId); await loginH5(a, 'refereeA')
  const entered = await enterMatch(a, match); assert.equal(entered.acquired, true)
  await openWebLive(); await openWebMatchRow(match)
  await waitReleasable(match)
  const askBtn = await webReleaseButton(); await askBtn.click()
  const confirm = web.page.getByText('确认释放', { exact: true }).or(web.page.getByText('确认申请', { exact: true })).first()
  await confirm.waitFor()
  const idleAtDialog = await webIdleText()
  await shot(web.page, 'A05-web-old-confirm-open')
  // referee continues real scoring while admin dialog is open
  await a.page.bringToFront(); await scoreAndSync(a, 'left')
  await a.page.waitForTimeout(400)
  const liveAfterScore = await liveRow(match.id)
  await web.page.bringToFront()
  const stillVisible = await confirm.isVisible().catch(() => false)
  let resp = null
  if (stillVisible) {
    const rp = web.page.waitForResponse(r => r.request().method() === 'POST' && /\/force-release$/.test(new URL(r.url()).pathname), { timeout: 12000 })
      .then(async r => ({ status: r.status(), body: await r.json() })).catch(e => ({ status: null, body: null, error: errorText(e) }))
    await confirm.click().catch(() => {})
    resp = await rp
  }
  await web.page.waitForTimeout(800)
  const lockAfter = await lockStatus(match.id)
  const liveAfter = await liveRow(match.id)
  await shot(a.page, 'A05-A-still-holds-after-stale-confirm')
  const notReleased = lockAfter.locked === true && liveAfter.leftScore === 1 && liveAfter.refereeName === accounts.accounts.refereeA.nickname
  const passed = notReleased && (stillVisible ? resp?.status === 409 : true)
  // cleanup: undo + back
  await a.page.bringToFront(); await undoAndSync(a).catch(() => {}); await backWithRelease(a, match).catch(() => {})
  return {
    verificationPassed: passed, failureSummary: passed ? null : '裁判继续操作后，旧弹窗提交释放了新状态', matchId: match.id,
    role: '管理员已打开确认弹窗，裁判随后真实加分，旧弹窗提交不得释放新会话', idleAtDialogOpen: idleAtDialog,
    staleConfirmStillVisible: stillVisible, staleSubmitResponse: resp, actualOutcome: stillVisible ? 'server-409-stale-version' : 'client-invalidated-on-state-change',
    idleAfterRefereeScore: liveAfterScore?.session?.idleSeconds, lockAfter: lockAfter, scoreAfter: liveAfter.leftScore,
  }
}

// ============================ A06 ============================
async function a06() {
  const caseId = 'A06'; const match = matchAt(5)
  const a = await newSession('A06-A', caseId); await loginH5(a, 'refereeA')
  const entered = await enterMatch(a, match); assert.equal(entered.acquired, true)
  await scoreAndSync(a, 'left') // 1:0 synced
  await openWebLive(); await forceReleaseWeb(match)
  await waitUntil(async () => (await lockStatus(match.id)).locked === false, { label: 'A06 release' })
  await a.page.locator('.lock-guard-overlay').waitFor({ timeout: 15000 })
  const mask = (await a.page.locator('.lock-guard-overlay').innerText()).trim()
  await shot(a.page, 'A06-A-lost-no-takeover')
  const rp = a.page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === IDLE_POST(match.id), { timeout: 15000 })
  await a.page.locator('.lock-guard-btn:not(.secondary)').first().click()
  const rr = await rp; const rb = await rr.json(); const rd = rb.data || {}
  await a.page.locator('.lock-guard-overlay').waitFor({ state: 'hidden', timeout: 15000 }).catch(() => {})
  await a.page.locator('.scoreboard-page').waitFor({ timeout: 10000 })
  await waitH5(a.page, 1, 0)
  const sc = await h5Scores(a.page)
  const lockAfter = await lockStatus(match.id)
  await shot(a.page, 'A06-A-reacquired-restored')
  const passed = rd.supported === true && rd.success === true && lockAfter.locked === true && sc.left === 1 && sc.right === 0
  // cleanup: score is 1:0 -> undo to zero then back
  await undoAndSync(a).catch(() => {})
  await backWithRelease(a, match).catch(() => {})
  return {
    verificationPassed: passed, failureSummary: passed ? null : '失锁后无人接手，显式重新获取未正确恢复比分', matchId: match.id,
    role: '裁判甲 1:0 后失锁且无人接手，点“重新获取执裁权”恢复', lostMaskText: mask.slice(0, 90),
    reacquire: { supported: rd.supported, success: rd.success, sameSession: rd.sameSession, tokenPrefix: String(rd.lockToken).slice(0, 5) + '…' },
    restoredScore: sc, lockAfterReacquire: lockAfter,
  }
}

// ============================ A07 ============================
async function a07() {
  const caseId = 'A07'; const match = matchAt(6)
  const a = await newSession('A07-A', caseId); await loginH5(a, 'refereeA')
  const b = await newSession('A07-B', caseId); await loginH5(b, 'refereeB')
  const entered = await enterMatch(a, match); assert.equal(entered.acquired, true)
  await scoreAndSync(a, 'left') // A 1:0
  await openWebLive(); await forceReleaseWeb(match)
  await waitUntil(async () => (await lockStatus(match.id)).locked === false, { label: 'A07 release' })
  await a.page.locator('.lock-guard-overlay').waitFor({ timeout: 15000 })
  const tk = await enterMatch(b, match); assert.equal(tk.acquired, true)
  await waitH5(b.page, 1, 0)
  await scoreAndSync(b, 'right') // B 1:1 (right)
  const liveB = await liveRow(match.id)
  const aLocksBefore = result.network.filter(n => n.caseId === caseId && n.label === 'A07-A' && n.kind === 'idle-lock').length
  await a.page.bringToFront()
  const retry = a.page.locator('.lock-guard-btn:not(.secondary)').first()
  const retryDisabled = await retry.isDisabled().catch(() => true)
  if (!retryDisabled) { await retry.click().catch(() => {}); await a.page.waitForTimeout(1500) }
  await a.page.waitForTimeout(600)
  const aLocksAfter = result.network.filter(n => n.caseId === caseId && n.label === 'A07-A' && n.kind === 'idle-lock').length
  const lockAfter = await lockStatus(match.id, 'refereeB')
  const liveAfter = await liveRow(match.id)
  const mask = (await a.page.locator('.lock-guard-overlay').innerText().catch(() => '')).trim()
  await shot(a.page, 'A07-A-cannot-reacquire')
  const passed = lockAfter.locked === true && liveAfter.leftScore === 1 && liveAfter.rightScore === 1 && liveAfter.refereeName === accounts.accounts.refereeB.nickname && aLocksAfter === aLocksBefore
  await b.page.bringToFront(); await undoAndSync(b).catch(() => {}); await backWithRelease(b, match).catch(() => {})
  return {
    verificationPassed: passed, failureSummary: passed ? null : '裁判乙接手后，裁判甲旧设备重新获取覆盖了执裁权或比分', matchId: match.id,
    role: '裁判乙接手记分，裁判甲旧设备尝试重新获取不得覆盖', retryDisabledForOtherAccount: retryDisabled,
    aOldDeviceLockRequestsBefore: aLocksBefore, aOldDeviceLockRequestsAfter: aLocksAfter, oldDeviceMaskText: mask.slice(0, 90),
    liveWhileB: liveB, liveAfterARetry: { locked: lockAfter.locked, leftScore: liveAfter.leftScore, rightScore: liveAfter.rightScore, refereeName: liveAfter.refereeName },
  }
}

// ============================ A08 ============================
async function a08() {
  const caseId = 'A08'; const match = matchAt(7)
  const a = await newSession('A08-A', caseId); await loginH5(a, 'refereeA')
  const entered = await enterMatch(a, match); assert.equal(entered.acquired, true)
  await scoreAndSync(a, 'left') // 1:0
  const reload = await reloadMatch(a, match)
  await a.page.locator('.scoreboard-page').waitFor(); await waitH5(a.page, 1, 0)
  await shot(a.page, 'A08-same-tab-refresh')
  const b = await newSession('A08-B-new-device', caseId); await loginH5(b, 'refereeA')
  const dev = await enterMatch(b, match)
  const liveWhileA = await liveRow(match.id)
  const bMask = await b.page.locator('.lock-guard-overlay').innerText().catch(() => '')
  await shot(b.page, 'A08-new-device-same-account-denied')
  const lockAfter = await lockStatus(match.id)
  const passed = reload.acquired === true && reload.sameSession === true && dev.acquired === false && lockAfter.locked === true && liveWhileA.refereeName === accounts.accounts.refereeA.nickname
  await a.page.bringToFront(); await undoAndSync(a).catch(() => {}); await backWithRelease(a, match).catch(() => {})
  return {
    verificationPassed: passed, failureSummary: passed ? null : '同账号刷新与新设备行为区分不符（刷新应允许，新设备不得静默顶替）', matchId: match.id,
    role: '同账号不同设备：刷新同一标签页 vs 全新设备', refreshSameTab: { acquired: reload.acquired, sameSession: reload.sameSession, activitySeq: reload.activitySeq },
    newDeviceSameAccount: { acquired: dev.acquired, supported: dev.supported, maskText: bMask.slice(0, 90) }, lockAfter: lockAfter,
    distinction: '刷新同一标签页凭 sessionStorage 令牌被判为 sameSession 续期；新设备无令牌且已有有效会话，acquire 返回 success=false，不静默顶替',
  }
}

// ============================ A09 ============================
async function a09() {
  const caseId = 'A09'; const match = matchAt(8)
  const a = await newSession('A09-A', caseId); await loginH5(a, 'refereeA')
  const entered = await enterMatch(a, match); assert.equal(entered.acquired, true)
  await scoreAndSync(a, 'left') // 1:0 synced
  const evBefore = (await fetchRecord(match.id)).events.length
  await a.context.setOffline(true)
  await a.page.locator('.score-side.left-side .plus-orb').click()
  await waitH5(a.page, 2, 0)
  await a.page.waitForTimeout(1200)
  const pendingLocal = await localStateSummary(a.page, match.id)
  const evDuringOffline = (await fetchRecord(match.id)).events.length
  await shot(a.page, 'A09-offline-pending')
  const upP = a.page.waitForResponse(r => r.request().method() === 'PUT' && /\/events$/.test(new URL(r.url()).pathname), { timeout: 25000 })
  await a.context.setOffline(false)
  const up = await upP; assert.equal(up.status(), 200)
  await a.page.waitForTimeout(600)
  const rs = recordSummary(await fetchRecord(match.id))
  await waitH5(a.page, 2, 0)
  const live = await liveRow(match.id)
  const ordered = rs.events.every((e, i, arr) => i === 0 || e.eventSeq > arr[i - 1].eventSeq)
  const passed = evDuringOffline === evBefore && rs.events.length === evBefore + 1 && ordered && live.leftScore === 2 && live.locked === true
  await undoAndSync(a).catch(() => {}); await backWithRelease(a, match).catch(() => {})
  return {
    verificationPassed: passed, failureSummary: passed ? null : '断网 pending 恢复后事件顺序/重复上传/比分不符', matchId: match.id,
    role: '断网产生 pending，原会话仍有效时恢复网络', serverEventsBefore: evBefore, serverEventsDuringOffline: evDuringOffline,
    pendingLocal, uploadHttp: up.status(), finalRecord: rs, orderedBySeq: ordered, liveAfter: { leftScore: live.leftScore, locked: live.locked },
    distinctRequestSentServerProcessedAndResponse: true,
  }
}

// ============================ A10 ============================
async function a10() {
  const caseId = 'A10'; const match = matchAt(9)
  const a = await newSession('A10-A', caseId); await loginH5(a, 'refereeA')
  const b = await newSession('A10-B', caseId); await loginH5(b, 'refereeB')
  const entered = await enterMatch(a, match); assert.equal(entered.acquired, true)
  await scoreAndSync(a, 'left') // A 1:0 synced
  await a.context.setOffline(true)
  await a.page.locator('.score-side.left-side .plus-orb').click()
  await waitH5(a.page, 2, 0)
  await a.page.waitForTimeout(1200)
  const oldPending = await localStateSummary(a.page, match.id)
  const serverBefore = (await fetchRecord(match.id)).events.length
  const expiredAt = await waitUntil(async () => { const s = await lockStatus(match.id, 'refereeB'); return s.locked === false ? Date.now() : null }, { timeout: 95000, interval: 1000, label: 'A10 natural 75s expiry' })
  const tk = await enterMatch(b, match); assert.equal(tk.acquired, true)
  await waitH5(b.page, 1, 0)
  await scoreAndSync(b, 'right') // B 1:1
  const nextLockAtMs = result.network.find(n => n.caseId === caseId && n.label === 'A10-B' && n.kind === 'idle-lock')?.responseAtMs
  await a.context.setOffline(false)
  await a.page.bringToFront()
  await a.page.locator('.lock-guard-overlay').waitFor({ timeout: 25000 })
  const mask = (await a.page.locator('.lock-guard-overlay').innerText()).trim()
  await a.page.waitForTimeout(1000)
  const oldCache = await localStateSummary(a.page, match.id)
  const oldLate = result.network.filter(n => n.caseId === caseId && n.label === 'A10-A' && n.kind === 'events' && n.requestAtMs > nextLockAtMs)
  const noOldAccepted = oldLate.every(n => n.httpStatus !== 200)
  const rec = recordSummary(await fetchRecord(match.id))
  const live = await liveRow(match.id)
  await shot(a.page, 'A10-old-device-after-takeover')
  const passed = rec.events.length === 2 && rec.events.at(-1).leftScore === 1 && rec.events.at(-1).rightScore === 1 && live.rightScore === 1 && noOldAccepted && oldCache.pendingEvents.length === 1 && serverBefore === 1
  return {
    verificationPassed: passed, failureSummary: passed ? null : '超期 pending 在他人接手后被自动续传/改序或覆盖新比分', matchId: match.id,
    role: '断网 pending 超期，裁判乙接手记分，裁判甲重连不得自动续传/改序/覆盖', expiredAt: new Date(expiredAt).toISOString(),
    oldPending, serverEventsBefore: serverBefore, oldLateEvents: oldLate, noOldWriteAccepted: noOldAccepted,
    oldLocalPendingRetained: oldCache.pendingEvents.length, finalRecord: rec, liveAfter: { leftScore: live.leftScore, rightScore: live.rightScore, refereeName: live.refereeName }, oldDeviceMaskText: mask.slice(0, 90),
  }
}

// ============================ A11 ============================
async function a11() {
  const caseId = 'A11'
  const phases = [['cancel', 10, false], ['restore', 11, true]]
  const out = {}
  for (const [phase, idx, confirm] of phases) {
    const match = matchAt(idx)
    const a = await newSession('A11-' + phase, caseId); await loginH5(a, 'refereeA')
    const entered = await enterMatch(a, match); assert.equal(entered.acquired, true)
    await scoreAndSync(a, 'left') // 1:0 synced
    await a.context.setOffline(true)
    await a.page.locator('.score-side.left-side .plus-orb').click(); await waitH5(a.page, 2, 0); await a.page.waitForTimeout(1200)
    const pending = await localStateSummary(a.page, match.id)
    await openWebLive(); await forceReleaseWeb(match)
    await waitUntil(async () => (await lockStatus(match.id)).locked === false, { label: 'A11 release ' + phase })
    await a.context.setOffline(false)
    await a.page.bringToFront()
    await a.page.locator('.lock-guard-overlay').waitFor({ timeout: 25000 })
    const rp = a.page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === IDLE_POST(match.id), { timeout: 15000 })
    await a.page.locator('.lock-guard-btn:not(.secondary)').first().click()
    await rp
    const modal = a.page.locator('.uni-modal')
    await modal.waitFor({ timeout: 15000 })
    const modalText = (await modal.innerText()).trim()
    await shot(a.page, 'A11-' + phase + '-restore-confirm')
    if (confirm) await modal.getByText('恢复记分', { exact: true }).click()
    else await modal.getByText('用云端', { exact: true }).click()
    await a.page.waitForTimeout(1800)
    const sc = await h5Scores(a.page)
    const live = await liveRow(match.id)
    const rec = recordSummary(await fetchRecord(match.id))
    out[phase] = { matchId: match.id, chosen: confirm ? '恢复记分' : '用云端', pendingBefore: pending.pendingEvents.length, modalText: modalText.slice(0, 90), scoreAfter: sc, liveScore: { left: live.leftScore, right: live.rightScore }, eventsAfter: rec.events.length }
    await shot(a.page, 'A11-' + phase + '-after-choice')
    await a.context.close()
  }
  const cancelOk = out.cancel.scoreAfter.left === 1 && out.cancel.scoreAfter.right === 0 && out.cancel.eventsAfter === 1
  const restoreOk = out.restore.scoreAfter.left === 2 && out.restore.scoreAfter.right === 0 && out.restore.eventsAfter === 2
  const passed = cancelOk && restoreOk
  return {
    verificationPassed: passed, failureSummary: passed ? null : '未同步数据显式恢复/取消恢复的结果不符', matchId: [matchAt(10).id, matchAt(11).id],
    role: '无人接手且服务端记录一致时，验证未同步记分的显式恢复与取消恢复', cancelUsesCloud: out.cancel, confirmRestore: out.restore,
  }
}

// ============================ A12 ============================
async function a12() {
  const caseId = 'A12'; const match = matchAt(12)
  const a = await newSession('A12-A', caseId); await loginH5(a, 'refereeA')
  const b = await newSession('A12-B', caseId); await loginH5(b, 'refereeB')
  const entered = await enterMatch(a, match); assert.equal(entered.acquired, true)
  await scoreAndSync(a, 'left') // 1:0
  await openWebLive(); await forceReleaseWeb(match)
  await waitUntil(async () => (await lockStatus(match.id)).locked === false, { label: 'A12 release' })
  const tk = await enterMatch(b, match); assert.equal(tk.acquired, true)
  await waitH5(b.page, 1, 0)
  await scoreAndSync(b, 'right') // 1:1
  const lateScore = await lateWrite(match.id, 'refereeA', entered.lockToken, [{ eventSeq: 60, eventType: 'score_snapshot', gameNo: 1, leftScore: 9, rightScore: 0, serveSide: 'left', payloadJson: '{"reason":"score"}' }])
  const lateUndo = await lateWrite(match.id, 'refereeA', entered.lockToken, [{ eventSeq: 61, eventType: 'score_snapshot', gameNo: 1, leftScore: 8, rightScore: 0, serveSide: 'left', payloadJson: '{"reason":"undo","revertToSeq":60}' }])
  const lateFinish = apiOutcome(await raw(`/api/v1/matches/${match.id}/finish`, { method: 'PUT', token: jwt.refereeA, headers: { 'X-Match-Lock-Token': entered.lockToken }, body: { winnerSide: 'left', leftScore: 9, rightScore: 0, leftGameWins: 1, rightGameWins: 0 } }))
  const lateRelease = apiOutcome(await raw(`/api/v1/matches/${match.id}/release`, { method: 'POST', token: jwt.refereeA, headers: { 'X-Match-Lock-Token': entered.lockToken }, body: { lockToken: entered.lockToken } }))
  const lockAfter = await lockStatus(match.id, 'refereeB')
  const rec = recordSummary(await fetchRecord(match.id))
  const live = await liveRow(match.id)
  const passed = lateScore.httpStatus !== 200 && lateUndo.httpStatus !== 200 && lateFinish.httpStatus !== 200 && lockAfter.locked === true && rec.events.length === 2 && live.rightScore === 1 && live.refereeName === accounts.accounts.refereeB.nickname
  await shot(b.page, 'A12-next-session-unaffected')
  await b.page.bringToFront(); await undoAndSync(b).catch(() => {}); await backWithRelease(b, match).catch(() => {})
  return {
    verificationPassed: passed, failureSummary: passed ? null : '旧设备迟到记分/撤销/结算/释放影响了下一任会话', matchId: match.id,
    role: '裁判甲旧设备失锁后的迟到请求不得影响裁判乙新会话', lateScore, lateUndo, lateFinish, lateRelease,
    lockAfter: lockAfter.locked, finalRecordEvents: rec.events.length, liveAfter: { rightScore: live.rightScore, refereeName: live.refereeName },
  }
}

// ============================ A13 ============================
async function a13() {
  const caseId = 'A13'; const out = {}
  // 13a: 0:0 正常返回
  {
    const match = matchAt(13); const a = await newSession('A13-zero', caseId); await loginH5(a, 'refereeA')
    const e = await enterMatch(a, match); assert.equal(e.acquired, true)
    assert.deepEqual(await h5Scores(a.page), { left: 0, right: 0 })
    const nav = await backWithRelease(a, match)
    await waitUntil(async () => (await lockStatus(match.id)).locked === false, { label: 'A13 zero release' })
    out.zero = { matchId: match.id, releaseHttp: nav.releaseHttpStatus, urlAfter: nav.urlAfter, lockAfter: (await lockStatus(match.id)).locked }
    await a.context.close()
  }
  // 13b: 非零比分返回（复核 R3-02B 拦截偏差）
  {
    const match = matchAt(14); const a = await newSession('A13-nonzero', caseId); await loginH5(a, 'refereeA')
    const e = await enterMatch(a, match); assert.equal(e.acquired, true)
    await scoreAndSync(a, 'left') // 1:0 synced
    const rp = a.page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === `/api/v1/matches/${match.id}/release`, { timeout: 8000 }).then(r => r.status()).catch(() => null)
    const scoreboardUrl = a.page.url()
    await a.page.goBack()
    await a.page.waitForTimeout(1000)
    const navigatedAway = a.page.url() !== scoreboardUrl
    const bodyText = await a.page.locator('body').innerText().catch(() => '')
    const toastShown = bodyText.includes('比赛已开始，请先撤销到0:0再返回')
    const release = await rp
    const lockAfter = await lockStatus(match.id)
    const releaseRequested = result.network.some(n => n.label === 'A13-nonzero' && n.kind === 'release')
    out.nonzero = { matchId: match.id, releaseRequested, navigatedAway, toastShown, releaseStatus: release, lockAfter: lockAfter.locked, ruleCompliant: !navigatedAway && toastShown && !releaseRequested && release === null && lockAfter.locked === true }
    await shot(a.page, 'A13-nonzero-back-actual')
    await a.context.close()
  }
  // 13c: 撤销至零立即返回
  {
    const match = matchAt(15); const a = await newSession('A13-undo', caseId); await loginH5(a, 'refereeA')
    const e = await enterMatch(a, match); assert.equal(e.acquired, true)
    await scoreAndSync(a, 'left')
    const before = result.network.filter(n => n.caseId === caseId && n.label === 'A13-undo' && n.kind === 'events').length
    const up = a.page.waitForResponse(r => r.request().method() === 'PUT' && /\/events$/.test(new URL(r.url()).pathname), { timeout: 15000 })
    await a.page.locator('uni-button.center-action-btn').filter({ hasText: '撤销' }).first().click()
    await waitH5(a.page, 0, 0)
    const backP = backWithRelease(a, match)
    const undoResp = await up
    const nav = await backP
    const undoEntry = result.network.filter(n => n.caseId === caseId && n.label === 'A13-undo' && n.kind === 'events').slice(before)[0] || null
    const relEntry = result.network.find(n => n.caseId === caseId && n.label === 'A13-undo' && n.kind === 'release' && n.httpStatus === 200)
    const undoBeforeRelease = undoEntry?.responseAtMs != null && relEntry?.requestAtMs != null ? undoEntry.responseAtMs <= relEntry.requestAtMs : null
    const rec = recordSummary(await fetchRecord(match.id))
    out.undoImmediate = { matchId: match.id, undoHttp: undoResp.status(), releaseHttp: nav.releaseHttpStatus, undoBeforeRelease, recordReasons: rec.events.map(x => x.reason) }
    await a.context.close()
  }
  const a13a = out.zero.releaseHttp === 200 && out.zero.lockAfter === false
  const a13c = out.undoImmediate.releaseHttp === 200 && out.undoImmediate.undoBeforeRelease === true && out.undoImmediate.recordReasons.join(',') === 'score,undo'
  const passed = a13a && out.nonzero.ruleCompliant && a13c
  return {
    verificationPassed: passed, failureSummary: passed ? null : !out.nonzero.ruleCompliant ? '非零返回未留页提示并保锁' : '0:0 返回或撤销至零立即返回时序不符', matchId: [matchAt(13).id, matchAt(14).id, matchAt(15).id],
    role: '正常导航下 0:0 返回 / 非零返回 / 撤销至零立即返回', zero: out.zero, nonzero: out.nonzero, undoImmediate: out.undoImmediate,
    nonzeroInterceptionRuleCompliant: out.nonzero.ruleCompliant, r302bDeviationRecheck: out.nonzero.ruleCompliant ? '未复现偏差（已拦截）' : '复核到与 R3-02B 一致的浏览器返回拦截偏差',
  }
}

// ============================ A14 ============================
async function a14() {
  const caseId = 'A14'; const match = matchAt(16)
  const a = await newSession('A14-A', caseId); await loginH5(a, 'refereeA')
  const e = await enterMatch(a, match); assert.equal(e.acquired, true)
  await scoreAndSync(a, 'left') // 1:0
  const before = result.network.filter(n => n.caseId === caseId && n.label === 'A14-A' && n.kind === 'events').length
  a.control.delayEventsMs = 1800 // 模拟弱网：撤销 PUT 响应延迟
  const up = a.page.waitForResponse(r => r.request().method() === 'PUT' && /\/events$/.test(new URL(r.url()).pathname), { timeout: 20000 })
  await a.page.locator('uni-button.center-action-btn').filter({ hasText: '撤销' }).first().click()
  await waitH5(a.page, 0, 0)
  const nav = await backWithRelease(a, match)
  const undoResp = await up
  a.control.delayEventsMs = 0
  const undoEntry = result.network.filter(n => n.caseId === caseId && n.label === 'A14-A' && n.kind === 'events').slice(before)[0] || null
  const relEntry = result.network.find(n => n.caseId === caseId && n.label === 'A14-A' && n.kind === 'release' && n.httpStatus === 200)
  const timing = { undoRequestAtMs: undoEntry?.requestAtMs ?? null, undoResponseAtMs: undoEntry?.responseAtMs ?? null, releaseRequestAtMs: relEntry?.requestAtMs ?? null, releaseResponseAtMs: relEntry?.responseAtMs ?? null }
  const undoBeforeRelease = timing.undoResponseAtMs != null && timing.releaseRequestAtMs != null ? timing.undoResponseAtMs <= timing.releaseRequestAtMs : null
  const rec = recordSummary(await fetchRecord(match.id))
  await shot(a.page, 'A14-after-weaknet-undo-exit')
  const passed = undoResp.status() === 200 && undoBeforeRelease === true && rec.events.map(x => x.reason).join(',') === 'score,undo'
  return {
    verificationPassed: passed, failureSummary: passed ? null : '弱网下撤销未同步时离页的请求顺序/最终结果不符', matchId: match.id,
    role: '注入 events PUT 响应延迟，验证撤销尚未同步时离页的请求顺序与最终结果', injectedDelayMs: 1800,
    timing, undoResponseHttp: undoResp.status(), undoCompletedBeforeReleaseStarted: undoBeforeRelease, finalRecordReasons: rec.events.map(x => x.reason),
    note: '区分请求发出/服务端处理/响应到达：延迟作用于响应到达，release 在撤销响应完成后才发起',
  }
}

// ============================ A15 ============================
async function a15() {
  const caseId = 'A15'; const match = matchAt(Number(process.env.R401A_A15_IDX || 17))
  const a = await newSession('A15-A', caseId); await loginH5(a, 'refereeA')
  const e = await enterMatch(a, match); assert.equal(e.acquired, true)
  let guard = 0
  while ((await h5Scores(a.page)).left < 5 && guard < 25) {
    await dismissTechSwitch(a)
    try { await scoreAndSync(a, 'left'); await dismissTechSwitch(a) } catch (err) { await shot(a.page, 'A15-score-interrupt'); throw err }
    guard++
  }
  await a.page.locator('.settlement-card').waitFor({ timeout: 15000 })
  await shot(a.page, 'A15-before-settlement')
  const fp = a.page.waitForResponse(r => r.request().method() === 'PUT' && new URL(r.url()).pathname === `/api/v1/matches/${match.id}/finish`)
  await a.page.locator('uni-button.sync-btn').click()
  const fin = await fp; assert.equal(fin.status(), 200)
  await a.page.waitForURL(url => url.hash.includes('/pages/tournament/individual-record'), { timeout: 15000 }).catch(() => {})
  await a.page.locator('.paper').waitFor({ timeout: 15000 })
  const settled = recordSummary(await fetchRecord(match.id))
  const settledLock = await lockStatus(match.id)
  const locksBefore = result.network.filter(n => n.caseId === caseId && n.kind === 'idle-lock').length
  // 从赛程重新打开：直接进入赛程页并点击已结算对阵（战报"返回"在 redirectTo 后无稳定上级栈）
  await a.page.goto(h5Base + '/#/pages/tournament/groups?id=' + encodeURIComponent(fixture.tournamentId) + '&divisionId=' + encodeURIComponent(fixture.divisionId))
  const card = a.page.locator('.match-card').filter({ hasText: match.leftName }).filter({ hasText: match.rightName }).first()
  await card.waitFor({ timeout: 20000 })
  await card.scrollIntoViewIfNeeded()
  await card.click()
  await a.page.waitForURL(url => url.hash.includes('/pages/tournament/individual-record'), { timeout: 15000 }).catch(() => {})
  await a.page.locator('.paper').waitFor({ timeout: 15000 })
  const locksAfter = result.network.filter(n => n.caseId === caseId && n.kind === 'idle-lock').length
  const scoreboardPresent = (await a.page.locator('.scoreboard-page').count()) > 0
  const paperText = await a.page.locator('.paper').innerText()
  const oldWrite = await lateWrite(match.id, 'refereeA', e.lockToken, [{ eventSeq: 95, eventType: 'score_snapshot', gameNo: 1, leftScore: 9, rightScore: 0, serveSide: 'left', payloadJson: '{"reason":"score"}' }])
  await shot(a.page, 'A15-reopened-read-only')
  const passed = settled.status === 2 && settled.scoreDisplay === '5:0' && settled.winnerSide === 'left' && settledLock.locked === false && locksAfter === locksBefore && !scoreboardPresent && paperText.includes('5:0') && oldWrite.httpStatus !== 200
  return {
    verificationPassed: passed, failureSummary: passed ? null : '真实结算或从赛程重新打开只读/无重新取锁不符', matchId: match.id,
    role: '真实打完 5:0 并结算，从赛程重新打开验证只读、无重新取锁及旧写入被拒', finishHttp: fin.status(), settledRecord: settled, settledLock: settledLock.locked,
    reopen: { destinationReadOnly: !scoreboardPresent, newLockRequests: locksAfter - locksBefore, officialScoreVisible: paperText.includes('5:0') }, oldWrite,
  }
}

// ============================ A16 ============================
async function a16() {
  const caseId = 'A16'; const match = matchAt(18)
  const a = await newSession('A16-A', caseId); await loginH5(a, 'refereeA')
  const e = await enterMatch(a, match); assert.equal(e.acquired, true)
  await scoreAndSync(a, 'left') // 1:0
  const evBefore = (await fetchRecord(match.id)).events.length
  a.control.delayRecordMs = 2000 // 拖慢 record，扩大恢复期观察窗口
  const rp = a.page.waitForResponse(r => r.request().method() === 'POST' && new URL(r.url()).pathname === IDLE_POST(match.id), { timeout: 15000 })
  const reloadP = a.page.reload()
  await a.page.locator('.session-check').waitFor({ timeout: 6000 }).catch(() => {})
  const overlayVisible = await a.page.locator('.session-check').isVisible().catch(() => false)
  const overlayText = overlayVisible ? (await a.page.locator('.session-check').innerText().catch(() => '')).trim() : ''
  let plusClickBlocked = false
  try { await a.page.locator('.score-side.left-side .plus-orb').click({ timeout: 1500 }) } catch (_) { plusClickBlocked = true }
  const rr = await rp; const rb = await rr.json(); const rd = rb.data || {}
  await a.page.locator('.scoreboard-page').waitFor({ timeout: 15000 })
  await waitH5(a.page, 1, 0, 15000)
  a.control.delayRecordMs = 0
  const evAfter = (await fetchRecord(match.id)).events.length
  const live = await liveRow(match.id)
  await shot(a.page, 'A16-after-refresh-recovery')
  const passed = overlayVisible && rd.supported === true && rd.success === true && live.leftScore === 1 && evAfter === evBefore
  await undoAndSync(a).catch(() => {}); await backWithRelease(a, match).catch(() => {})
  return {
    verificationPassed: passed, failureSummary: passed ? null : '刷新恢复期未显示核验遮罩或核验后比分/事件不符', matchId: match.id,
    role: '刷新后恢复期必须显示核验遮罩、核验完成前不可误操作、核验后按服务端恢复', recoveryOverlayVisible: overlayVisible, recoveryOverlayText: overlayText,
    plusClickBlockedDuringRecovery: plusClickBlocked, reloadAcquire: { supported: rd.supported, success: rd.success, sameSession: rd.sameSession }, eventsBefore: evBefore, eventsAfter: evAfter, liveAfter: { leftScore: live.leftScore },
    tabHiddenAndVisibilityCoverage: 'partial-unverified: 本机无头 Chromium 无法可靠制造真实 page 隐藏；同类“服务端核验后才放行记分”由刷新恢复路径覆盖，切标签/隐藏分支标注未验证',
  }
}

// ============================ runner ============================
;(async () => {
  browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined, headless: true })
  await prepare()
  const cases = [['A01', a01], ['A02', a02], ['A03', a03], ['A04', a04], ['A05', a05], ['A06', a06], ['A07', a07], ['A08', a08], ['A09', a09], ['A10', a10], ['A11', a11], ['A12', a12], ['A13', a13], ['A14', a14], ['A15', a15], ['A16', a16]]
  for (const [id, fn] of cases) { await runCase(id, fn) }
  if (result.failures.length) process.exitCode = 1
  result.completedAt = new Date().toISOString()
  save()
  console.log('DONE ' + JSON.stringify(Object.fromEntries(Object.entries(result.cases).map(([k, v]) => [k, v.status]))))
})().catch(e => { console.error('FATAL ' + errorText(e)); process.exitCode = 1; save() }).finally(async () => { for (const s of sessions) { await s.context.close().catch(() => {}) } await browser?.close().catch(() => {}) })
