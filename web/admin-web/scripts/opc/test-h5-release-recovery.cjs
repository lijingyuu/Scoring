// R3-02B: real H5 navigation, active release, scoring recovery and handover checks.
// Only the isolated loopback services and a dedicated R302B tournament are used.
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const {
  root, state, fixture: oldFixture, accounts, base, webBase, h5Base,
  api, raw, login, waitUntil,
} = require('./real-local.cjs')

const outputRoot = path.join(root, '.tools', 'opc-r302b')
const fixturePath = path.join(outputRoot, 'fixture.json')
const allocationPath = path.join(outputRoot, 'allocations.json')
const testRunId = new Date().toISOString().replace(/[:.]/g, '-')
const runDir = path.join(outputRoot, 'runs', testRunId)
fs.mkdirSync(runDir, { recursive: true })

const result = {
  task: 'R3-02B',
  testRunId,
  startedAt: new Date().toISOString(),
  isolation: {
    runId: state.runId,
    backend: base,
    web: webBase,
    h5: h5Base,
    databaseKind: state.database?.kind,
    databaseUrl: state.database?.jdbcUrl,
  },
  fixture: null,
  cases: {},
  network: [],
  blocked: [],
  screenshots: [],
  failures: [],
}
let browser
let fixture
let jwt
let web
let allocation = { runId: state.runId, cursor: 0, cases: {} }
const contexts = []
const requestEntries = new WeakMap()

function save() {
  fs.writeFileSync(path.join(runDir, 'results.json'), JSON.stringify(result, null, 2))
}
function log(caseId, status, extra = {}) {
  console.log(JSON.stringify({ caseId, status, ...extra }))
}
function errorText(error) {
  return String(error?.stack || error?.message || error)
    .replace(/Bearer\s+[A-Za-z0-9._~-]+/g, 'Bearer [redacted]')
    .replace(/lockToken["'=:\s]+[A-Za-z0-9._~-]+/gi, 'lockToken=[redacted]')
}
async function shot(page, name) {
  const file = `${name}.png`
  await page.screenshot({ path: path.join(runDir, file), fullPage: true })
  result.screenshots.push(file)
  save()
}

async function prepare() {
  jwt = {
    creator: await login('creator'),
    refereeA: await login('refereeA'),
    refereeB: await login('refereeB'),
  }
  if (fs.existsSync(fixturePath)) {
    const existing = JSON.parse(fs.readFileSync(fixturePath, 'utf8'))
    if (existing.runId === state.runId && existing.name?.includes('R302B')) {
      const detail = await api(`/api/v1/tournaments/${existing.tournamentId}`, { token: jwt.creator })
      assert.equal(detail.id, existing.tournamentId)
      assert.equal(detail.name, existing.name)
      fixture = existing
    }
  }
  if (!fixture) {
    const name = `R302B H5 释放恢复 ${new Date().toISOString().slice(0, 10)}`
    const playerNames = Array.from({ length: 6 }, (_, index) => `R302B 选手${index + 1}`)
    const scorerPassword = accounts.tournamentPasswords[oldFixture.tournamentId].scorerPassword
    const created = await api('/api/v1/tournaments', {
      method: 'POST', token: jwt.creator,
      body: {
        name,
        location: 'R302B 本地隔离馆',
        sportType: 0,
        participantType: 0,
        playerCount: 1,
        tournamentType: 2,
        roundRobinRounds: 1,
        players: playerNames.map(name => ({ name })),
        rule: { bestOf: 1, gamesToWin: 1, pointsToWin: 5, enableDeuce: true, capPoint: 8 },
        refereePassword: scorerPassword,
      },
    })
    const tournamentId = created.tournamentId || created.id
    assert.equal(typeof tournamentId, 'string')
    for (const key of ['refereeA', 'refereeB']) {
      const grant = await api(`/api/v1/tournaments/${tournamentId}/referee-auth`, {
        method: 'POST', token: jwt[key], body: { password: scorerPassword },
      })
      assert.equal(grant.granted, true)
      assert.equal(grant.grantRole, 'SCORER')
    }
    const divisions = await api(`/api/v1/tournaments/${tournamentId}/divisions`, { token: jwt.creator })
    assert.equal(divisions.length, 1)
    fixture = { runId: state.runId, name, tournamentId, divisionId: divisions[0].divisionId, playerNames }
    fs.writeFileSync(fixturePath, JSON.stringify(fixture, null, 2))
  }
  const groupData = await api(`/api/v1/tournaments/${fixture.tournamentId}/divisions/${fixture.divisionId}/groups`, { token: jwt.creator })
  assert.equal(groupData.groups.length, 1)
  const names = new Map(groupData.groups[0].players.map(player => [player.id, player.name]))
  fixture.matches = groupData.groups[0].matches.map(match => ({
    id: match.id,
    roundNum: match.roundNum,
    matchIndex: match.matchIndex,
    leftName: names.get(match.leftPlayerId),
    rightName: names.get(match.rightPlayerId),
  }))
  assert.equal(fixture.matches.length, 15)
  assert.ok(fixture.matches.every(match => match.leftName && match.rightName))
  if (fs.existsSync(allocationPath)) {
    const existing = JSON.parse(fs.readFileSync(allocationPath, 'utf8'))
    if (existing.runId === state.runId) allocation = existing
  }
  result.fixture = {
    name: fixture.name,
    tournamentId: fixture.tournamentId,
    divisionId: fixture.divisionId,
    playerNames: fixture.playerNames,
    matchCount: fixture.matches.length,
  }
  save()
}
function matchFor(caseId) {
  const reuseRun = process.env.R302B_REUSE_RUN
  const reuseKey = reuseRun ? `${reuseRun}:${caseId}` : null
  const selectedKey = reuseKey && allocation.cases[reuseKey] ? reuseKey : `${testRunId}:${caseId}`
  if (!allocation.cases[selectedKey]) {
    const match = fixture.matches[allocation.cursor]
    assert.ok(match, `No independent match remains for ${caseId}`)
    allocation.cursor += 1
    allocation.cases[selectedKey] = { matchId: match.id, matchIndex: allocation.cursor - 1 }
    fs.writeFileSync(allocationPath, JSON.stringify(allocation, null, 2))
  }
  const selected = fixture.matches[allocation.cases[selectedKey].matchIndex]
  assert.equal(selected.id, allocation.cases[selectedKey].matchId)
  return selected
}

async function guardContext(context, label, caseId) {
  const allowed = new Set([base, webBase, h5Base])
  await context.route('**/*', route => {
    const request = route.request()
    const url = new URL(request.url())
    if (['data:', 'blob:', 'about:'].includes(url.protocol)) return route.continue()
    if (url.protocol === 'http:' && allowed.has(url.origin)) {
      if (url.pathname === '/api/v1/auth/pc/qr-code' || url.pathname === '/api/v1/auth/pc/status') {
        return route.abort('blockedbyclient')
      }
      return route.continue()
    }
    result.blocked.push({ caseId, label, origin: url.origin, path: url.pathname })
    return route.abort('blockedbyclient')
  })
  context.on('request', request => {
    const url = new URL(request.url())
    const matched = url.pathname.match(/^\/api\/v1\/matches\/([^/]+)\/(events|release|lock|heartbeat|finish)$/)
    if (!matched || !allowed.has(url.origin)) return
    const entry = {
      caseId,
      label,
      matchId: matched[1],
      kind: matched[2],
      method: request.method(),
      requestAt: new Date().toISOString(),
      requestAtMs: performance.now(),
      responseAt: null,
      responseAtMs: null,
      httpStatus: null,
      businessCode: null,
      businessMessage: null,
      failure: null,
    }
    requestEntries.set(request, entry)
    result.network.push(entry)
  })
  context.on('response', response => {
    const entry = requestEntries.get(response.request())
    if (!entry) return
    entry.responseAt = new Date().toISOString()
    entry.responseAtMs = performance.now()
    entry.httpStatus = response.status()
    void response.json().then(body => {
      entry.businessCode = body?.code ?? null
      entry.businessMessage = body?.message ?? null
    }).catch(() => {})
  })
  context.on('requestfailed', request => {
    const entry = requestEntries.get(request)
    if (entry) entry.failure = request.failure()?.errorText || 'failed'
  })
}
async function newSession(label, caseId, viewport = { width: 844, height: 390 }) {
  const context = await browser.newContext({ viewport })
  contexts.push(context)
  await guardContext(context, label, caseId)
  const page = await context.newPage()
  page.setDefaultTimeout(15000)
  return { context, page, label, caseId }
}
async function loginH5(session, key) {
  const { page } = session
  const account = accounts.accounts[key]
  await page.goto(`${h5Base}/#/pages/auth/login`)
  await page.locator('.field-input input').nth(0).waitFor()
  await page.locator('.field-input input').nth(0).fill(account.username)
  await page.locator('.field-input input').nth(1).fill(account.password)
  const responsePromise = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/auth/password-login' && response.request().method() === 'POST')
  await page.locator('.primary-btn').click()
  const response = await responsePromise
  assert.equal(response.status(), 200)
  await page.waitForURL(url => url.hash === '#/' || url.href.includes('/pages/index/index'))
}
async function loginWeb(session) {
  const { page } = session
  const account = accounts.accounts.creator
  await page.goto(`${webBase}/login`)
  await page.getByRole('button', { name: '账号登录', exact: true }).click()
  await page.locator('input[autocomplete="username"]').fill(account.username)
  await page.locator('#password').fill(account.password)
  await page.getByRole('button', { name: '登录工作台', exact: true }).click()
  await page.waitForURL(url => url.pathname === '/lobby')
}
async function openWebLive() {
  await web.page.goto(`${webBase}/tournaments/${fixture.tournamentId}?divisionId=${fixture.divisionId}&view=live`)
  await web.page.locator('.live-board').waitFor()
}
async function openTournamentThroughUi(session) {
  const { page } = session
  await page.locator('.search-input input').fill(fixture.name)
  await page.locator('.search-btn').click()
  const card = page.locator('.list .card').filter({ hasText: fixture.name }).first()
  await card.waitFor()
  await card.click()
  await page.waitForURL(url => url.hash.includes('/pages/tournament/detail'))
  await page.locator('.detail-card .name').filter({ hasText: fixture.name }).waitFor()
  await page.locator('.judge-btn').click()
  await page.waitForURL(url => url.hash.includes('/pages/tournament/groups'))
  await page.locator('.match-card').first().waitFor()
}
async function pageStack(page) {
  return page.evaluate(() => {
    try {
      if (typeof getCurrentPages !== 'function') return null
      return getCurrentPages().map(item => item.route || item.$page?.route || null)
    } catch (_) { return null }
  })
}
async function enterMatch(session, match, { navigate = true } = {}) {
  const { page } = session
  if (navigate) await openTournamentThroughUi(session)
  const card = page.locator('.match-card').filter({ hasText: match.leftName }).filter({ hasText: match.rightName }).first()
  await card.scrollIntoViewIfNeeded()
  const lockPromise = page.waitForResponse(response => {
    const url = new URL(response.url())
    return response.request().method() === 'POST' && url.pathname === `/api/v1/matches/${match.id}/lock`
  })
  await card.click()
  const response = await lockPromise
  const body = await response.json()
  const lockToken = response.request().postDataJSON()?.lockToken
  assert.equal(response.status(), 200)
  assert.equal(body.code, 0)
  const stack = await pageStack(page)
  if (body.data?.success === true) {
    await page.locator('.scoreboard-page').waitFor()
    await page.locator('.left-side .score-num.game').waitFor()
  } else {
    await page.locator('.lock-guard-overlay').waitFor()
  }
  return { acquired: body.data?.success === true, sameSession: body.data?.sameSession === true, kicked: body.data?.kicked === true, lockToken, stack }
}
async function h5Scores(page) {
  return {
    left: Number(await page.locator('.left-side .score-num.game').innerText()),
    right: Number(await page.locator('.right-side .score-num.game').innerText()),
  }
}
async function waitH5(page, left, right) {
  await page.waitForFunction(({ left, right }) => {
    const read = selector => Number(document.querySelector(selector)?.textContent)
    return read('.left-side .score-num.game') === left && read('.right-side .score-num.game') === right
  }, { left, right }, { timeout: 10000 })
}
async function scoreAndSync(session, side = 'left') {
  const { page } = session
  const before = await h5Scores(page)
  const responsePromise = page.waitForResponse(response => response.request().method() === 'PUT' && /\/events$/.test(new URL(response.url()).pathname))
  responsePromise.catch(() => {})
  await page.locator(`.score-side.${side}-side .plus-orb`).click()
  const after = { ...before }
  after[side] += 1
  await waitH5(page, after.left, after.right)
  const response = await responsePromise
  const body = await response.json()
  assert.equal(response.status(), 200)
  assert.equal(body.code, 0)
  return { before, after, responseAt: new Date().toISOString() }
}
async function backWithRelease(session, match) {
  const { page } = session
  const beforeStack = await pageStack(page)
  const releasePromise = page.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === `/api/v1/matches/${match.id}/release`, { timeout: 15000 })
    .then(async response => ({ response, body: await response.json(), error: null }))
    .catch(error => ({ response: null, body: null, error: errorText(error) }))
  const startedAtMs = performance.now()
  await page.goBack()
  await page.waitForURL(url => url.hash.includes('/pages/tournament/groups'))
  const releaseResult = await releasePromise
  const afterStack = await pageStack(page)
  return {
    beforeStack,
    afterStack,
    pageStackApiAvailable: beforeStack !== null,
    urlAfter: page.url(),
    releaseHttpStatus: releaseResult.response?.status() ?? null,
    releaseBusinessCode: releaseResult.body?.code ?? null,
    releaseError: releaseResult.error,
    releaseCompletedAtMs: performance.now(),
    backStartedAtMs: startedAtMs,
  }
}
async function record(matchId) {
  return api(`/api/v1/matches/${matchId}/record`, { token: jwt.creator })
}
function recordSummary(value) {
  return {
    matchId: value.matchId,
    status: value.status,
    scoreDisplay: value.scoreDisplay,
    leftGameWins: value.leftGameWins,
    rightGameWins: value.rightGameWins,
    winnerSide: value.winnerSide,
    events: (value.events || []).map(event => {
      let reason = null
      let revertToSeq = null
      try {
        const payload = JSON.parse(event.payloadJson || '{}')
        reason = payload.reason || null
        revertToSeq = payload.revertToSeq ?? null
      } catch (_) {}
      return {
        eventSeq: event.eventSeq,
        eventType: event.eventType,
        leftScore: event.leftScore,
        rightScore: event.rightScore,
        reason,
        revertToSeq,
      }
    }),
  }
}
async function lockStatus(matchId, key = 'refereeA') {
  return api(`/api/v1/matches/${matchId}/lock-status`, { token: jwt[key] })
}
async function liveSummary(matchId) {
  const value = await api(`/api/v1/tournaments/${fixture.tournamentId}/divisions/${fixture.divisionId}/live`, { token: jwt.creator })
  const row = (value.matches || []).find(item => item.matchId === matchId) || null
  return row && {
    matchId: row.matchId,
    leftScore: row.leftScore,
    rightScore: row.rightScore,
    locked: row.locked,
    hasScored: row.hasScored,
    refereeName: row.refereeName,
    needsVerification: row.needsVerification,
  }
}
async function runCase(caseId, fn) {
  const startedAt = new Date().toISOString()
  result.cases[caseId] = { status: 'running', startedAt }
  save()
  try {
    const details = await fn()
    const passed = details?.verificationPassed !== false
    result.cases[caseId] = { status: passed ? 'passed' : 'failed', startedAt, completedAt: new Date().toISOString(), ...details }
    if (!passed) result.failures.push({ caseId, error: details.failureSummary || 'Verified behavior differs from the current stated rule' })
    log(caseId, passed ? 'passed' : 'failed', { matchId: details.matchId })
  } catch (error) {
    result.cases[caseId] = { status: 'failed', startedAt, completedAt: new Date().toISOString(), error: errorText(error) }
    result.failures.push({ caseId, error: errorText(error) })
    log(caseId, 'failed', { error: error?.message || String(error) })
  }
  save()
}

async function p001() {
  const caseId = 'P0-01'
  const match = matchFor(caseId)
  const a = await newSession('P001-A', caseId)
  const b = await newSession('P001-B', caseId)
  await loginH5(a, 'refereeA')
  const entered = await enterMatch(a, match)
  assert.equal(entered.acquired, true)
  // H5 does not expose getCurrentPages on window; the stack is established by real navigateTo UI steps.
  // Record that API limitation instead of treating it as a product failure.
  assert.deepEqual(await h5Scores(a.page), { left: 0, right: 0 })
  await shot(a.page, 'P0-01-A-zero-before-back')
  const navigation = await backWithRelease(a, match)
  assert.equal(navigation.releaseHttpStatus, 200)
  assert.equal(navigation.releaseBusinessCode, 0)
  await waitUntil(async () => (await lockStatus(match.id)).locked === false, { label: 'P0-01 active release' })
  const lockAfterRelease = await lockStatus(match.id)
  await web.page.bringToFront()
  await web.page.reload()
  await web.page.locator('.live-board').waitFor()
  await shot(web.page, 'P0-01-web-after-release')
  await loginH5(b, 'refereeB')
  const takenAt = new Date().toISOString()
  const takeover = await enterMatch(b, match)
  assert.equal(takeover.acquired, true)
  assert.deepEqual(await h5Scores(b.page), { left: 0, right: 0 })
  await shot(b.page, 'P0-01-B-takeover')
  const bExit = await backWithRelease(b, match)
  assert.equal(bExit.releaseHttpStatus, 200)
  return {
    matchId: match.id,
    role: '裁判甲零分返回，裁判乙接手后零分返回',
    beforeScore: '0:0', afterScore: '0:0',
    navigationPath: '登录→赛事大厅搜索→赛事详情→赛程表→对阵卡→记分页→浏览器返回',
    enteredStack: entered.stack,
    navigation,
    lockAfterRelease,
    takeover: { at: takenAt, acquired: takeover.acquired, score: '0:0' },
    releaseMode: 'Observed real POST release before B takeover; no lease-expiry wait used',
    webSummaryAfterRelease: await liveSummary(match.id),
    bExit,
  }
}

async function p002() {
  const caseId = 'P0-02'
  const match = matchFor(caseId)
  const a = await newSession('P002-A', caseId)
  await loginH5(a, 'refereeA')
  const entered = await enterMatch(a, match)
  assert.equal(entered.acquired, true)
  const scoring = await scoreAndSync(a, 'left')
  await shot(a.page, 'P0-02-score-synced-before-back')
  const urlBefore = a.page.url()
  const releasePromise = a.page.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === `/api/v1/matches/${match.id}/release`, { timeout: 15000 })
    .then(async response => ({ status: response.status(), body: await response.json(), error: null }))
    .catch(error => ({ status: null, body: null, error: errorText(error) }))
  await a.page.goBack()
  await a.page.waitForTimeout(800)
  const navigatedAway = a.page.url().includes('/pages/tournament/groups')
  let toastObserved = false
  let lockAfterAttempt
  let cleanup = null
  let release = null
  if (navigatedAway) {
    release = await releasePromise
    await waitUntil(async () => (await lockStatus(match.id)).locked === false, { label: 'P0-02 observed nonzero release' })
    lockAfterAttempt = await lockStatus(match.id)
    await shot(a.page, 'P0-02-nonzero-back-actually-returned')
  } else {
    const bodyText = await a.page.locator('body').innerText()
    toastObserved = bodyText.includes('比赛已开始，请先撤销到0:0再返回')
    assert.deepEqual(await h5Scores(a.page), { left: 1, right: 0 })
    lockAfterAttempt = await lockStatus(match.id)
    assert.equal(lockAfterAttempt.locked, true)
    await shot(a.page, 'P0-02-nonzero-return-blocked')
    const undoResponsePromise = a.page.waitForResponse(response => response.request().method() === 'PUT' && /\/events$/.test(new URL(response.url()).pathname))
    await a.page.locator('uni-button.center-action-btn').filter({ hasText: '撤销' }).first().click()
    await waitH5(a.page, 0, 0)
    const undoResponse = await undoResponsePromise
    assert.equal(undoResponse.status(), 200)
    cleanup = await backWithRelease(a, match)
    assert.equal(cleanup.releaseHttpStatus, 200)
  }
  const finalRecord = recordSummary(await record(match.id))
  await web.page.bringToFront()
  await web.page.reload()
  await web.page.locator('.live-board').waitFor()
  await shot(web.page, 'P0-02-web-after-attempt')
  const ruleCompliant = !navigatedAway && toastObserved && lockAfterAttempt.locked === true
  return {
    verificationPassed: ruleCompliant,
    failureSummary: ruleCompliant ? null : '正常页面栈下，已记分浏览器返回未执行源码声明的拦截规则',
    matchId: match.id,
    role: '裁判甲', beforeScore: scoring.before, afterScore: scoring.after,
    navigationPath: '正常页面栈进入→真实记分并上传→浏览器返回',
    currentSourceRule: '非零比分应提示先撤销到0:0并留在记分页',
    scoring,
    actualOutcome: navigatedAway ? 'returned-and-released-with-nonzero-score' : 'return-blocked',
    blocked: { urlUnchanged: !navigatedAway, toastObserved, expectedToast: '比赛已开始，请先撤销到0:0再返回' },
    release,
    lockAfterAttempt,
    finalRecord,
    webSummary: await liveSummary(match.id),
    cleanup,
  }
}

async function p003() {
  const caseId = 'P0-03'
  const match = matchFor(caseId)
  const a = await newSession('P003-A', caseId)
  const b = await newSession('P003-B', caseId)
  await loginH5(a, 'refereeA')
  const entered = await enterMatch(a, match)
  assert.equal(entered.acquired, true)
  const scoring = await scoreAndSync(a, 'left')
  const eventCountBeforeUndo = result.network.filter(item => item.caseId === caseId && item.kind === 'events').length
  const undoResponsePromise = a.page.waitForResponse(response => response.request().method() === 'PUT' && /\/events$/.test(new URL(response.url()).pathname), { timeout: 15000 })
    .then(async response => ({ status: response.status(), body: await response.json(), error: null }))
    .catch(error => ({ status: null, body: null, error: errorText(error) }))
  await a.page.locator('uni-button.center-action-btn').filter({ hasText: '撤销' }).first().click()
  await waitH5(a.page, 0, 0)
  await shot(a.page, 'P0-03-undo-zero-immediate-before-back')
  const navigation = await backWithRelease(a, match)
  const undoResponse = await undoResponsePromise
  assert.equal(navigation.releaseHttpStatus, 200)
  const undoEntry = result.network.filter(item => item.caseId === caseId && item.kind === 'events').slice(eventCountBeforeUndo)[0] || null
  const releaseEntry = result.network.find(item => item.caseId === caseId && item.kind === 'release' && item.httpStatus === 200)
  const ordering = {
    undoRequestAtMs: undoEntry?.requestAtMs ?? null,
    undoResponseAtMs: undoEntry?.responseAtMs ?? null,
    releaseRequestAtMs: releaseEntry?.requestAtMs ?? null,
    releaseResponseAtMs: releaseEntry?.responseAtMs ?? null,
    undoCompletedBeforeReleaseStarted: undoEntry?.responseAtMs != null && releaseEntry?.requestAtMs != null
      ? undoEntry.responseAtMs <= releaseEntry.requestAtMs
      : null,
    releaseRequestMinusUndoResponseMs: undoEntry?.responseAtMs != null && releaseEntry?.requestAtMs != null
      ? releaseEntry.requestAtMs - undoEntry.responseAtMs
      : null,
    pendingBranchArtificiallyForced: false,
    pendingAtUnload: 'Real undo to 0:0 followed immediately by browser back within the normal debounce window',
  }
  await waitUntil(async () => (await lockStatus(match.id)).locked === false, { label: 'P0-03 release visible' })
  const finalRecord = recordSummary(await record(match.id))
  await web.page.bringToFront()
  await web.page.reload()
  await web.page.locator('.live-board').waitFor()
  await shot(web.page, 'P0-03-web-after-immediate-back')
  await loginH5(b, 'refereeB')
  const takeover = await enterMatch(b, match)
  assert.equal(takeover.acquired, true)
  const recoveredScore = await h5Scores(b.page)
  await shot(b.page, 'P0-03-B-recovered-score')
  const bExit = await backWithRelease(b, match)
  assert.equal(bExit.releaseHttpStatus, 200)
  const undoSucceeded = undoResponse.status === 200 && undoResponse.body?.code === 0
  const zeroPreserved = finalRecord.events.length === 2
    && finalRecord.events[0]?.reason === 'score'
    && finalRecord.events[1]?.reason === 'undo'
    && finalRecord.events[1]?.leftScore === 0
    && finalRecord.events[1]?.rightScore === 0
  const verificationPassed = undoSucceeded && ordering.undoCompletedBeforeReleaseStarted === true
    && zeroPreserved && recoveredScore.left === 0 && recoveredScore.right === 0
  return {
    verificationPassed,
    failureSummary: verificationPassed ? null : '撤销至零后立即返回发生旧比分保留/恢复，或未满足先上传撤销后释放',
    matchId: match.id,
    role: '裁判甲记分并撤销后立即返回，裁判乙接手',
    beforeScore: scoring.before, scoreBeforeUndo: scoring.after, localScoreAfterUndo: '0:0',
    navigationPath: '正常页面栈进入→记分上传→撤销→立即浏览器返回→裁判乙正常导航接手',
    scoring,
    navigation,
    undoResponse,
    ordering,
    undo403Observed: undoResponse.status === 403,
    finalRecord,
    webSummaryAfterRelease: await liveSummary(match.id),
    takeover: { acquired: takeover.acquired, recoveredScore, eventCountPreserved: finalRecord.events.length },
    bExit,
  }
}

const shared = { refreshMatch: null, p102: null }

async function undoAndSync(session) {
  const { page } = session
  const responsePromise = page.waitForResponse(response => response.request().method() === 'PUT' && /\/events$/.test(new URL(response.url()).pathname))
  await page.locator('uni-button.center-action-btn').filter({ hasText: '撤销' }).first().click()
  await waitH5(page, 0, 0)
  const response = await responsePromise
  const body = await response.json()
  assert.equal(response.status(), 200)
  assert.equal(body.code, 0)
}
async function clickMatchCard(session, match, navigate = true) {
  const { page } = session
  if (navigate) await openTournamentThroughUi(session)
  const card = page.locator('.match-card').filter({ hasText: match.leftName }).filter({ hasText: match.rightName }).first()
  await card.scrollIntoViewIfNeeded()
  await card.click()
}
async function localStateSummary(page, matchId) {
  return page.evaluate(id => {
    const raw = localStorage.getItem(`badminton_scoreboard_state_${id}`)
    if (!raw) return null
    try {
      const parsed = JSON.parse(raw)
      const value = parsed && parsed.data && typeof parsed.data === 'object' ? parsed.data : parsed
      return {
        leftScore: Number(value.leftScore || 0),
        rightScore: Number(value.rightScore || 0),
        eventCount: Array.isArray(value.matchEvents) ? value.matchEvents.length : 0,
        pendingEvents: Array.isArray(value.matchEvents)
          ? value.matchEvents.filter(item => item.syncStatus !== 'synced').map(item => ({ seq: item.seq, reason: item.payload?.reason || null }))
          : [],
        lastSyncedEventSeq: Number(value.lastSyncedEventSeq || 0),
      }
    } catch (_) { return { parseError: true } }
  }, matchId)
}
function apiOutcome(value) {
  return { httpStatus: value.status, businessCode: value.payload?.code ?? null, businessMessage: value.payload?.message ?? null }
}
async function oldSessionWrite(matchId, key, lockToken, eventSeq = 90) {
  const response = await raw(`/api/v1/matches/${matchId}/events`, {
    method: 'PUT', token: jwt[key], headers: { 'X-Match-Lock-Token': lockToken },
    body: { events: [{ eventSeq, eventType: 'score_snapshot', gameNo: 1, leftScore: 9, rightScore: 0, serveSide: 'left', payloadJson: '{}' }] },
  })
  return apiOutcome(response)
}

async function p004() {
  const caseId = 'P0-04'
  const match = matchFor(caseId)
  shared.refreshMatch = match
  const a = await newSession('P004-A', caseId)
  const b = await newSession('P004-B', caseId)
  await Promise.all([loginH5(a, 'refereeA'), loginH5(b, 'refereeB')])
  const enteredA = await enterMatch(a, match)
  assert.equal(enteredA.acquired, true)
  const deniedB = await enterMatch(b, match)
  assert.equal(deniedB.acquired, false)
  const deniedText = await b.page.locator('.lock-guard-overlay').innerText()
  const lockWhileA = await lockStatus(match.id, 'refereeB')
  assert.equal(lockWhileA.locked, true)
  assert.equal(lockWhileA.sameAccount, false)
  await shot(b.page, 'P0-04-B-denied-while-A-active')
  await b.page.locator('uni-button.lock-guard-btn.secondary').click()
  await b.page.waitForURL(url => url.hash.includes('/pages/tournament/groups'))
  const aRelease = await backWithRelease(a, match)
  assert.equal(aRelease.releaseHttpStatus, 200)
  await waitUntil(async () => (await lockStatus(match.id, 'refereeB')).locked === false, { label: 'P0-04 A release' })
  const enteredB = await enterMatch(b, match, { navigate: false })
  assert.equal(enteredB.acquired, true)
  const oldWrite = await oldSessionWrite(match.id, 'refereeA', enteredA.lockToken)
  assert.equal(oldWrite.httpStatus, 403)
  const scoring = await scoreAndSync(b, 'right')
  const liveWhileB = await liveSummary(match.id)
  assert.equal(liveWhileB.leftScore, 0)
  assert.equal(liveWhileB.rightScore, 1)
  assert.equal(liveWhileB.locked, true)
  assert.equal(liveWhileB.refereeName, accounts.accounts.refereeB.nickname)
  await web.page.bringToFront()
  await web.page.reload()
  await web.page.locator('.live-board').waitFor()
  await web.page.waitForFunction(({ leftName, rightName }) => {
    const compact = value => String(value || '').replace(/\s+/g, '')
    return [...document.querySelectorAll('.live-card,.issue')].some(card => {
      const text = compact(card.textContent)
      return text.includes(compact(leftName)) && text.includes(compact(rightName)) && text.includes('0:1')
    })
  }, { leftName: match.leftName, rightName: match.rightName })
  await shot(web.page, 'P0-04-web-B-active-old-A-rejected')
  await shot(b.page, 'P0-04-B-score-after-handover')
  await undoAndSync(b)
  const cleanup = await backWithRelease(b, match)
  assert.equal(cleanup.releaseHttpStatus, 200)
  return {
    verificationPassed: true,
    matchId: match.id,
    role: '甲持锁→乙被拒绝→甲正常释放→乙接手→甲旧会话写→乙记分',
    beforeScore: '0:0', afterScore: '0:1（清理前）',
    navigationPath: '甲乙均从正常 H5 赛事入口进入同一对阵',
    deniedB: { acquired: false, text: deniedText, lockWhileA },
    aRelease,
    takeoverB: { acquired: enteredB.acquired, at: new Date().toISOString() },
    oldSessionApi: { separatedFromRealUi: true, ...oldWrite },
    scoring,
    liveWhileB,
    finalRecordAfterCleanup: recordSummary(await record(match.id)),
    cleanup,
  }
}

async function p005() {
  const caseId = 'P0-05'
  shared.refreshMatch ||= matchFor('P0-04')
  const match = shared.refreshMatch
  const zero = await newSession('P005-refresh', caseId)
  await loginH5(zero, 'refereeA')
  const zeroEntry = await enterMatch(zero, match)
  assert.equal(zeroEntry.acquired, true)
  assert.deepEqual(await h5Scores(zero.page), { left: 0, right: 0 })
  const zeroEventsBefore = (await record(match.id)).events.length
  const zeroLockPromise = zero.page.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === `/api/v1/matches/${match.id}/lock`)
  await zero.page.reload()
  const zeroLockResponse = await zeroLockPromise
  assert.equal((await zeroLockResponse.json()).data.success, true)
  await waitH5(zero.page, 0, 0)
  await zero.page.waitForTimeout(500)
  const zeroLockAfter = await lockStatus(match.id)
  const zeroRecordAfter = recordSummary(await record(match.id))
  assert.equal(zeroRecordAfter.events.length, zeroEventsBefore)
  await shot(zero.page, 'P0-05-zero-refresh')

  let reacquiredBeforeScoring = false
  if (!zeroLockAfter.locked) {
    await zero.page.goBack()
    await zero.page.waitForURL(url => url.hash.includes('/pages/tournament/groups'))
    const reentered = await enterMatch(zero, match, { navigate: false })
    assert.equal(reentered.acquired, true)
    reacquiredBeforeScoring = true
  }
  const scored = await scoreAndSync(zero, 'left')
  const scoredEventCount = (await record(match.id)).events.length
  const scoredLockPromise = zero.page.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === `/api/v1/matches/${match.id}/lock`)
  await zero.page.reload()
  const scoredLockResponse = await scoredLockPromise
  assert.equal((await scoredLockResponse.json()).data.success, true)
  await waitH5(zero.page, 1, 0)
  await zero.page.waitForTimeout(500)
  const scoredLockAfter = await lockStatus(match.id)
  const scoredRecordAfter = recordSummary(await record(match.id))
  assert.equal(scoredRecordAfter.events.length, scoredEventCount)
  await shot(zero.page, 'P0-05-scored-refresh')
  let scoredCleanup = null
  if (scoredLockAfter.locked) {
    await undoAndSync(zero)
    scoredCleanup = await backWithRelease(zero, match)
  } else {
    await zero.page.goBack()
    await zero.page.waitForURL(url => url.hash.includes('/pages/tournament/groups'))
  }

  const pendingMatch = matchFor('P0-05-pending-and-P1-02-return')
  const pending = await newSession('P005-pending', caseId)
  await loginH5(pending, 'refereeA')
  const pendingEntry = await enterMatch(pending, pendingMatch)
  assert.equal(pendingEntry.acquired, true)
  const pendingStartScore = await h5Scores(pending.page)
  const pendingExpectedScore = { left: pendingStartScore.left + 1, right: pendingStartScore.right }
  const serverEventsBeforePending = (await record(pendingMatch.id)).events.length
  await pending.context.setOffline(true)
  await pending.page.locator('.score-side.left-side .plus-orb').click()
  await waitH5(pending.page, pendingExpectedScore.left, pendingExpectedScore.right)
  await pending.page.waitForTimeout(1200)
  const pendingBeforeRefresh = await localStateSummary(pending.page, pendingMatch.id)
  assert.equal(pendingBeforeRefresh.pendingEvents.length, 1)
  assert.equal((await record(pendingMatch.id)).events.length, serverEventsBeforePending)
  const pendingUploadPromise = pending.page.waitForResponse(response => response.request().method() === 'PUT' && new URL(response.url()).pathname === `/api/v1/matches/${pendingMatch.id}/events`, { timeout: 20000 })
  const pendingLockPromise = pending.page.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === `/api/v1/matches/${pendingMatch.id}/lock`, { timeout: 20000 })
  await pending.context.setOffline(false)
  await pending.page.reload()
  const pendingUpload = await pendingUploadPromise
  assert.equal(pendingUpload.status(), 200)
  const pendingLockResponse = await pendingLockPromise
  assert.equal((await pendingLockResponse.json()).data.success, true)
  await waitH5(pending.page, pendingExpectedScore.left, pendingExpectedScore.right)
  const pendingRefreshRecord = recordSummary(await record(pendingMatch.id))
  assert.equal(pendingRefreshRecord.events.length, serverEventsBeforePending + 1)
  await shot(pending.page, 'P0-05-pending-refresh-recovered')

  const offlineExitStartScore = await h5Scores(pending.page)
  await pending.context.setOffline(true)
  await pending.page.locator('.score-side.left-side .plus-orb').click()
  await waitH5(pending.page, offlineExitStartScore.left + 1, offlineExitStartScore.right)
  await pending.page.waitForTimeout(1200)
  await pending.page.locator('uni-button.center-action-btn').filter({ hasText: '撤销' }).first().click()
  await waitH5(pending.page, offlineExitStartScore.left, offlineExitStartScore.right)
  const pendingBeforeOfflineExit = await localStateSummary(pending.page, pendingMatch.id)
  assert.equal(pendingBeforeOfflineExit.pendingEvents.length, 2)
  await pending.page.goBack()
  await pending.page.waitForURL(url => url.hash.includes('/pages/tournament/groups'))
  await pending.page.waitForTimeout(500)
  const cacheAfterOfflineExit = await localStateSummary(pending.page, pendingMatch.id)
  assert.equal(cacheAfterOfflineExit.pendingEvents.length, 2)
  assert.equal((await record(pendingMatch.id)).events.length, pendingRefreshRecord.events.length)
  await shot(pending.page, 'P1-02-offline-undo-exit-pending-retained')
  await pending.context.setOffline(false)
  const reconnectUploadPromise = pending.page.waitForResponse(response => response.request().method() === 'PUT' && new URL(response.url()).pathname === `/api/v1/matches/${pendingMatch.id}/events`, { timeout: 20000 })
  const reenteredPending = await enterMatch(pending, pendingMatch, { navigate: false })
  assert.equal(reenteredPending.acquired, true)
  const reconnectUpload = await reconnectUploadPromise
  assert.equal(reconnectUpload.status(), 200)
  await waitH5(pending.page, offlineExitStartScore.left, offlineExitStartScore.right)
  const reconnectRecord = recordSummary(await record(pendingMatch.id))
  assert.equal(reconnectRecord.events.length, pendingRefreshRecord.events.length + 2)
  assert.deepEqual(reconnectRecord.events.slice(-2).map(event => event.reason), ['score', 'undo'])
  const pendingCleanup = await backWithRelease(pending, pendingMatch)

  const takeoverMatch = matchFor('P0-05-old-page-and-P1-02-takeover')
  const old = await newSession('P005-old', caseId)
  const next = await newSession('P005-next', caseId)
  await Promise.all([loginH5(old, 'refereeA'), loginH5(next, 'refereeB')])
  const oldEntry = await enterMatch(old, takeoverMatch)
  assert.equal(oldEntry.acquired, true)
  await scoreAndSync(old, 'left')
  await openTournamentThroughUi(next)
  await old.context.setOffline(true)
  await old.page.locator('.score-side.left-side .plus-orb').click()
  await waitH5(old.page, 2, 0)
  await old.page.waitForTimeout(1200)
  const oldPending = await localStateSummary(old.page, takeoverMatch.id)
  assert.equal(oldPending.pendingEvents.length, 1)
  const offlineStartedAt = new Date().toISOString()
  const expiredAt = await waitUntil(async () => {
    const status = await lockStatus(takeoverMatch.id, 'refereeB')
    return status.locked === false ? new Date().toISOString() : null
  }, { timeout: 90000, interval: 1000, label: 'P0-05 natural 75-second lease expiry' })
  const nextEntry = await enterMatch(next, takeoverMatch, { navigate: false })
  assert.equal(nextEntry.acquired, true)
  assert.deepEqual(await h5Scores(next.page), { left: 1, right: 0 })
  await scoreAndSync(next, 'right')
  const nextLockAtMs = result.network.find(item => item.caseId === caseId && item.label === 'P005-next' && item.kind === 'lock')?.responseAtMs
  await old.context.setOffline(false)
  await old.page.bringToFront()
  await old.page.locator('.lock-guard-overlay').waitFor({ timeout: 22000 })
  const oldMaskText = await old.page.locator('.lock-guard-overlay').innerText()
  await old.page.waitForTimeout(800)
  const oldCacheAfterReconnect = await localStateSummary(old.page, takeoverMatch.id)
  const oldLockRequests = result.network.filter(item => item.caseId === caseId && item.label === 'P005-old' && item.kind === 'lock')
  const oldLateEvents = result.network.filter(item => item.caseId === caseId && item.label === 'P005-old' && item.kind === 'events' && item.requestAtMs > nextLockAtMs)
  const noOldWriteAccepted = oldLateEvents.every(item => item.httpStatus !== 200)
  const takeoverRecord = recordSummary(await record(takeoverMatch.id))
  const finalLive = await liveSummary(takeoverMatch.id)
  assert.equal(takeoverRecord.events.length, 2)
  assert.equal(takeoverRecord.events.at(-1).leftScore, 1)
  assert.equal(takeoverRecord.events.at(-1).rightScore, 1)
  assert.equal(noOldWriteAccepted, true)
  assert.equal(oldLockRequests.length, 1)
  assert.equal(oldCacheAfterReconnect.pendingEvents.length, 1)
  await shot(old.page, 'P0-05-old-page-after-other-referee-takeover')
  await shot(next.page, 'P1-02-new-referee-score-not-overwritten')

  const zeroPassed = zeroLockAfter.locked && zeroRecordAfter.events.length === zeroEventsBefore
  const scoredPassed = scoredLockAfter.locked && scoredRecordAfter.events.length === scoredEventCount
  shared.p102 = {
    verificationPassed: reconnectRecord.events.length === pendingRefreshRecord.events.length + 2 && reconnectRecord.events.at(-1)?.reason === 'undo' && noOldWriteAccepted && oldCacheAfterReconnect.pendingEvents.length === 1,
    matchIds: [pendingMatch.id, takeoverMatch.id],
    offlineExitAndReconnect: {
      pendingBeforeOfflineExit,
      cacheAfterOfflineExit,
      reacquired: reenteredPending.acquired,
      sameSession: reenteredPending.sameSession,
      uploadHttpStatus: reconnectUpload.status(),
      finalRecord: reconnectRecord,
      cleanup: pendingCleanup,
    },
    offlineOtherRefereeTakeover: {
      matchId: takeoverMatch.id,
      offlineStartedAt,
      expiredAt,
      naturalLeaseWait: true,
      oldPending,
      nextRecoveredScore: '1:0',
      nextFinalScore: '1:1',
      oldMaskText,
      oldCacheAfterReconnect,
      oldLateEvents,
      noOldWriteAccepted,
      oldLockRequestCount: oldLockRequests.length,
      finalRecord: takeoverRecord,
      finalLive,
    },
  }
  return {
    verificationPassed: zeroPassed && scoredPassed && shared.p102.verificationPassed,
    failureSummary: zeroPassed && scoredPassed ? null : '刷新后页面虽重新申请成功，但最终锁状态未保持有效',
    matchIds: [match.id, pendingMatch.id, takeoverMatch.id],
    zeroRefresh: { matchId: match.id, beforeScore: '0:0', afterScore: '0:0', relockSuccess: true, lockAfter: zeroLockAfter, eventCountBefore: zeroEventsBefore, eventCountAfter: zeroRecordAfter.events.length, duplicateEvents: 0, reacquiredBeforeScoring },
    scoredRefresh: { matchId: match.id, beforeScore: '1:0', afterScore: '1:0', scoring: scored, relockSuccess: true, lockAfter: scoredLockAfter, eventCountBefore: scoredEventCount, eventCountAfter: scoredRecordAfter.events.length, duplicateEvents: 0, cleanup: scoredCleanup },
    pendingRefresh: { matchId: pendingMatch.id, pendingBeforeRefresh, uploadHttpStatus: pendingUpload.status(), finalRecord: pendingRefreshRecord, duplicateEvents: 0 },
    oldPageAfterOtherTakeover: shared.p102.offlineOtherRefereeTakeover,
    offlineExitAndReconnect: shared.p102.offlineExitAndReconnect,
  }
}

async function p005Takeover() {
  const caseId = 'P0-05D'
  const match = matchFor('P0-05D-other-referee-old-page')
  const old = await newSession('P005D-old', caseId)
  const next = await newSession('P005D-next', caseId)
  await Promise.all([loginH5(old, 'refereeA'), loginH5(next, 'refereeB')])
  const oldEntry = await enterMatch(old, match)
  assert.equal(oldEntry.acquired, true)
  await scoreAndSync(old, 'left')
  await openTournamentThroughUi(next)
  await old.context.setOffline(true)
  await old.page.locator('.score-side.left-side .plus-orb').click()
  await waitH5(old.page, 2, 0)
  await old.page.waitForTimeout(1200)
  const oldPending = await localStateSummary(old.page, match.id)
  assert.equal(oldPending.pendingEvents.length, 1)
  const offlineStartedAt = new Date().toISOString()
  const expiredAt = await waitUntil(async () => {
    const status = await lockStatus(match.id, 'refereeB')
    return status.locked === false ? new Date().toISOString() : null
  }, { timeout: 90000, interval: 1000, label: 'P0-05D natural 75-second lease expiry' })
  const nextEntry = await enterMatch(next, match, { navigate: false })
  assert.equal(nextEntry.acquired, true)
  assert.deepEqual(await h5Scores(next.page), { left: 1, right: 0 })
  await scoreAndSync(next, 'right')
  const nextLockAtMs = result.network.find(item => item.caseId === caseId && item.label === 'P005D-next' && item.kind === 'lock')?.responseAtMs
  await old.context.setOffline(false)
  await old.page.bringToFront()
  await old.page.locator('.lock-guard-overlay').waitFor({ timeout: 22000 })
  const oldMaskText = await old.page.locator('.lock-guard-overlay').innerText()
  await old.page.waitForTimeout(800)
  const oldCacheAfterReconnect = await localStateSummary(old.page, match.id)
  const oldLockRequests = result.network.filter(item => item.caseId === caseId && item.label === 'P005D-old' && item.kind === 'lock')
  const oldLateEvents = result.network.filter(item => item.caseId === caseId && item.label === 'P005D-old' && item.kind === 'events' && item.requestAtMs > nextLockAtMs)
  const noOldWriteAccepted = oldLateEvents.every(item => item.httpStatus !== 200)
  const finalRecord = recordSummary(await record(match.id))
  const finalLive = await liveSummary(match.id)
  assert.equal(finalRecord.events.length, 2)
  assert.equal(finalRecord.events.at(-1).leftScore, 1)
  assert.equal(finalRecord.events.at(-1).rightScore, 1)
  assert.equal(noOldWriteAccepted, true)
  assert.equal(oldLockRequests.length, 1)
  assert.equal(oldCacheAfterReconnect.pendingEvents.length, 1)
  await shot(old.page, 'P0-05D-old-page-after-other-referee-takeover')
  await shot(next.page, 'P0-05D-new-referee-score-not-overwritten')
  return {
    verificationPassed: true,
    matchId: match.id,
    role: '甲断网持 pending→真实租约自然过期→乙接手记分→甲重连显示旧页面',
    offlineStartedAt,
    expiredAt,
    naturalLeaseWait: true,
    oldPending,
    nextRecoveredScore: '1:0',
    nextFinalScore: '1:1',
    oldMaskText,
    oldCacheAfterReconnect,
    oldLateEvents,
    noOldWriteAccepted,
    oldLockRequestCount: oldLockRequests.length,
    finalRecord,
    finalLive,
  }
}

async function p101() {
  const caseId = 'P1-01'
  const match = matchFor(caseId)
  const a = await newSession('P101-A', caseId)
  const b = await newSession('P101-B-same-account', caseId)
  await Promise.all([loginH5(a, 'refereeA'), loginH5(b, 'refereeA')])
  const enteredA = await enterMatch(a, match)
  assert.equal(enteredA.acquired, true)
  await clickMatchCard(b, match)
  await b.page.locator('.uni-modal').waitFor()
  const replacePrompt = await b.page.locator('.uni-modal').innerText()
  await shot(b.page, 'P1-01-same-account-replace-confirm')
  await b.page.locator('.uni-modal').getByText('取消', { exact: true }).click()
  await b.page.locator('.lock-guard-overlay').waitFor()
  const canceledText = await b.page.locator('.lock-guard-overlay').innerText()
  const bLocksAfterCancel = result.network.filter(item => item.caseId === caseId && item.label === b.label && item.kind === 'lock').length
  assert.equal(bLocksAfterCancel, 0)
  const canceledLockStatus = await lockStatus(match.id)
  assert.equal(canceledLockStatus.locked, true)
  assert.equal(canceledLockStatus.sameAccount, true)
  await b.page.locator('uni-button.lock-guard-btn.secondary').click()
  await b.page.waitForURL(url => url.hash.includes('/pages/tournament/groups'))
  await b.page.waitForTimeout(700)

  await clickMatchCard(b, match, false)
  await b.page.locator('.uni-modal').waitFor()
  const heartbeatPromise = a.page.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === `/api/v1/matches/${match.id}/heartbeat`, { timeout: 25000 })
  const lockPromise = b.page.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === `/api/v1/matches/${match.id}/lock`)
  await b.page.locator('.uni-modal').getByText('顶替执裁', { exact: true }).click()
  const lockResponse = await lockPromise
  const lockBody = await lockResponse.json()
  assert.equal(lockBody.data.success, true)
  assert.equal(lockBody.data.kicked, true)
  await waitH5(b.page, 0, 0)
  const heartbeatResponse = await heartbeatPromise
  const heartbeatBody = await heartbeatResponse.json()
  assert.equal(heartbeatBody.data.success, false)
  await a.page.locator('.lock-guard-overlay').waitFor()
  const oldMaskText = await a.page.locator('.lock-guard-overlay').innerText()
  const oldWrite = await oldSessionWrite(match.id, 'refereeA', enteredA.lockToken)
  assert.equal(oldWrite.httpStatus, 403)
  const scoring = await scoreAndSync(b, 'left')
  const activeRecord = recordSummary(await record(match.id))
  assert.equal(activeRecord.events.length, 1)
  assert.equal(activeRecord.events[0].leftScore, 1)
  await shot(a.page, 'P1-01-original-device-kicked')
  await shot(b.page, 'P1-01-second-device-scores')
  await undoAndSync(b)
  const cleanup = await backWithRelease(b, match)
  await a.page.waitForTimeout(800)
  const aLocksTotal = result.network.filter(item => item.caseId === caseId && item.label === a.label && item.kind === 'lock').length
  assert.equal(aLocksTotal, 1)
  assert.equal(await a.page.locator('.lock-guard-overlay').count(), 1)
  return {
    verificationPassed: true,
    matchId: match.id,
    role: '两个独立上下文登录同一裁判甲账号',
    beforeScore: '0:0', afterScore: '1:0（清理前）',
    replacePrompt,
    canceled: { text: canceledText, lockRequestCount: bLocksAfterCancel, originalLockRemained: true },
    replacement: { explicitConfirm: true, success: lockBody.data.success, kicked: lockBody.data.kicked },
    originalDevice: { heartbeatSuccess: heartbeatBody.data.success, maskText: oldMaskText, oldSessionApiSeparatedFromUi: oldWrite, lockRequestCount: aLocksTotal },
    secondDeviceScoring: scoring,
    activeRecord,
    noRepeatedLockTugOfWar: aLocksTotal === 1,
    cleanup,
  }
}

async function p102() {
  assert.ok(shared.p102, 'P1-02 shares the real offline sequences executed with P0-05')
  return {
    ...shared.p102,
    role: '仅测试浏览器上下文离线；同会话退出恢复与其他裁判自然过期后接手分别验证',
    navigationPath: '离线记分/撤销→浏览器返回→同会话重进恢复；另一场离线 pending→真实租约过期→乙接手→甲重连',
    machineNetworkChanged: false,
  }
}

async function dismissTechnicalSwitch(session) {
  const { page } = session
  const overlay = page.locator('.final-switch-overlay')
  if (!(await overlay.count()) || !(await overlay.isVisible())) return false
  const text = await overlay.innerText()
  if (!text.includes('是否交换场地')) return false
  const responsePromise = page.waitForResponse(response => response.request().method() === 'PUT' && /\/events$/.test(new URL(response.url()).pathname))
  await overlay.locator('uni-button.final-switch-btn.secondary').click()
  const response = await responsePromise
  assert.equal(response.status(), 200)
  await overlay.waitFor({ state: 'hidden' })
  return true
}

async function p103() {
  const caseId = 'P1-03'
  const match = matchFor(caseId)
  const a = await newSession('P103-A', caseId)
  await loginH5(a, 'refereeA')
  const entered = await enterMatch(a, match)
  assert.equal(entered.acquired, true)
  while ((await h5Scores(a.page)).left < 5) {
    await dismissTechnicalSwitch(a)
    try {
      await scoreAndSync(a, 'left')
      await dismissTechnicalSwitch(a)
    } catch (error) {
      await shot(a.page, 'P1-03-score-interruption')
      throw error
    }
  }
  await a.page.locator('.settlement-card').waitFor()
  await shot(a.page, 'P1-03-before-real-settlement')
  const finishPromise = a.page.waitForResponse(response => response.request().method() === 'PUT' && new URL(response.url()).pathname === `/api/v1/matches/${match.id}/finish`)
  await a.page.locator('uni-button.sync-btn').click()
  const finishResponse = await finishPromise
  assert.equal(finishResponse.status(), 200)
  await a.page.waitForURL(url => url.hash.includes('/pages/tournament/individual-record'))
  await a.page.locator('.paper').waitFor()
  const settledRecord = recordSummary(await record(match.id))
  const settledLock = await lockStatus(match.id)
  assert.equal(settledRecord.status, 2)
  assert.equal(settledRecord.scoreDisplay, '5:0')
  assert.equal(settledRecord.winnerSide, 'left')
  assert.equal(settledLock.locked, false)
  await shot(a.page, 'P1-03-settled-record')
  await a.page.locator('.top-actions .back-btn').click()
  await a.page.waitForURL(url => url.hash.includes('/pages/tournament/groups'))
  const locksBeforeReopen = result.network.filter(item => item.caseId === caseId && item.kind === 'lock').length
  await clickMatchCard(a, match, false)
  await a.page.waitForURL(url => url.hash.includes('/pages/tournament/individual-record'))
  await a.page.locator('.paper').waitFor()
  const locksAfterReopen = result.network.filter(item => item.caseId === caseId && item.kind === 'lock').length
  assert.equal(locksAfterReopen, locksBeforeReopen)
  assert.equal(await a.page.locator('.scoreboard-page').count(), 0)
  const reopenedText = await a.page.locator('.paper').innerText()
  assert.ok(reopenedText.includes('5:0'))
  await shot(a.page, 'P1-03-reopened-read-only-record')
  const oldWrite = await oldSessionWrite(match.id, 'refereeA', entered.lockToken)
  assert.notEqual(oldWrite.httpStatus, 200)
  const finalRecord = recordSummary(await record(match.id))
  assert.equal(finalRecord.scoreDisplay, '5:0')
  assert.equal(finalRecord.events.filter(event => event.reason === 'score').length, 5)
  assert.ok(finalRecord.events.length >= 5)
  await web.page.bringToFront()
  await web.page.reload()
  await web.page.locator('.live-board').waitFor()
  await shot(web.page, 'P1-03-web-after-settlement')
  return {
    verificationPassed: true,
    matchId: match.id,
    role: '裁判甲真实 H5 打完 5:0、同步结算、从赛程重新打开',
    beforeScore: '0:0', afterScore: '5:0，局分1:0',
    navigationPath: '正常入口记分→终局→同步结算→个人赛战报→返回赛程→点击已结算对阵→个人赛战报',
    finishHttpStatus: finishResponse.status(),
    settledRecord,
    settledLock,
    reopened: { destination: 'individual-record', newLockRequests: locksAfterReopen - locksBeforeReopen, scoreboardPresent: false, officialScoreVisible: true },
    oldSessionApiSeparatedFromUi: oldWrite,
    finalRecord,
  }
}

;(async () => {
  browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined, headless: true })
  await prepare()
  web = await newSession('web', 'shared', { width: 1440, height: 900 })
  await loginWeb(web)
  await openWebLive()
  const requested = new Set((process.env.R302B_ONLY || 'P0-01,P0-02,P0-03').split(',').map(item => item.trim()).filter(Boolean))
  const cases = { 'P0-01': p001, 'P0-02': p002, 'P0-03': p003, 'P0-04': p004, 'P0-05': p005, 'P0-05D': p005Takeover, 'P1-01': p101, 'P1-02': p102, 'P1-03': p103 }
  for (const [caseId, fn] of Object.entries(cases)) {
    if (requested.has(caseId)) await runCase(caseId, fn)
  }
  result.status = result.failures.length ? 'failed' : 'passed'
  result.completedAt = new Date().toISOString()
  if (result.failures.length) process.exitCode = 1
  save()
})().catch(error => {
  result.status = 'failed'
  result.failures.push({ caseId: 'harness', error: errorText(error) })
  result.completedAt = new Date().toISOString()
  save()
  console.error(errorText(error))
  process.exitCode = 1
}).finally(async () => {
  save()
  await browser?.close().catch(() => {})
})
