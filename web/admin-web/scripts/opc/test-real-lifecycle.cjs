// Real browser H5 -> Spring Boot/H2 -> Web verification. No business response is mocked.
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const {
  evidence, state, fixture, accounts, base, webBase, h5Base,
  api, raw, login, writeJson, redact, waitUntil,
} = require('./real-local.cjs')

const match = fixture.groups.groups[0].matches[0]
const matchId = match.id
const tournamentId = fixture.tournamentId
const divisionId = fixture.divisionId
const leftName = fixture.playerNames[0]
const rightName = fixture.playerNames[3]
const samples = []
const steps = {}
const defects = []
const network = { web: [], h5A: [], h5B: [], blocked: [], safetyAborts: [] }
let activeSample = null
let creatorToken
let refereeAToken
let webPage
let h5A
let h5B
const browsers = []

const screenshot = async (page, name) => {
  await page.screenshot({ path: path.join(evidence, name), fullPage: true })
}
function saveSamples(final = false) {
  const valid = samples.filter(sample => sample.success && Number.isFinite(sample.endToEndMs))
  const values = valid.map(sample => sample.endToEndMs).sort((a, b) => a - b)
  const stats = values.length ? {
    attempts: samples.length,
    validSamples: valid.length,
    failedOrTimedOut: samples.length - valid.length,
    minMs: values[0],
    maxMs: values[values.length - 1],
    averageMs: values.reduce((sum, value) => sum + value, 0) / values.length,
    medianMs: values.length % 2 ? values[(values.length - 1) / 2] : (values[values.length / 2 - 1] + values[values.length / 2]) / 2,
    p95Ms: values[Math.max(0, Math.ceil(values.length * 0.95) - 1)],
    p95Method: 'Nearest-rank: sorted[ceil(0.95*N)-1]; small-sample estimate, not a production SLO',
    within5Seconds: valid.filter(sample => sample.endToEndMs <= 5000).length,
    within5SecondsRatio: valid.filter(sample => sample.endToEndMs <= 5000).length / valid.length,
  } : { attempts: samples.length, validSamples: 0, failedOrTimedOut: samples.length }
  writeJson('sync-samples.json', {
    runId: state.runId,
    clock: 'Single Node.js process performance.now(); all durations use the same monotonic clock',
    unmeasured: 'null / NOT_MEASURED; no timestamps are inferred',
    polling: 'Existing Web automatic 3000ms polling; no manual refresh and no interval changes',
    complete: final,
    stats,
    samples,
  })
  const columns = ['sampleId','matchId','scoringSide','beforeScore','afterScore','t0','t1','t2','t3','t4','uploadTriggerMs','backendResponseMs','webWaitMs','webRenderMs','endToEndMs','over5Seconds','success','error']
  const rows = samples.map(sample => columns.map(column => {
    const value = sample[column]
    if (value === null || value === undefined) return 'NOT_MEASURED'
    return JSON.stringify(value)
  }).join(','))
  fs.writeFileSync(path.join(evidence, 'sync-samples.csv'), [columns.join(','), ...rows].join('\n'))
  return stats
}
function saveProgress() { writeJson('core-progress.json', { runId: state.runId, matchId, steps, performance: saveSamples(false) }) }

async function guard(context, label) {
  const allowed = new Set([base, webBase, h5Base])
  await context.route('**/*', route => {
    const request = route.request()
    const url = new URL(request.url())
    if (url.protocol === 'data:' || url.protocol === 'blob:' || url.protocol === 'about:') return route.continue()
    if (url.protocol === 'http:' && allowed.has(url.origin)) {
      if (url.pathname === '/api/v1/auth/pc/qr-code' || url.pathname === '/api/v1/auth/pc/status') {
        network.safetyAborts.push({ label, path: url.pathname })
        return route.abort('blockedbyclient')
      }
      return route.continue()
    }
    network.blocked.push({ label, origin: url.origin, path: url.pathname })
    return route.abort('blockedbyclient')
  })
  context.on('request', request => {
    const url = new URL(request.url())
    if (url.origin === base || url.pathname.startsWith('/api/')) {
      network[label].push({ at: Date.now(), method: request.method(), path: url.pathname })
    }
  })
}
async function launch(viewport, label) {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined, headless: true })
  browsers.push(browser)
  const context = await browser.newContext({ viewport })
  await guard(context, label)
  const page = await context.newPage()
  page.setDefaultTimeout(12000)
  return page
}
async function loginWeb(page, key) {
  const account = accounts.accounts[key]
  await page.goto(`${webBase}/login`)
  await page.getByRole('button', { name: '账号登录', exact: true }).click()
  await page.locator('input[autocomplete="username"]').fill(account.username)
  await page.locator('#password').fill(account.password)
  const responsePromise = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/auth/password-login' && response.request().method() === 'POST')
  await page.getByRole('button', { name: '登录工作台', exact: true }).click()
  const response = await responsePromise
  assert.equal(response.status(), 200)
  await page.waitForURL(url => url.pathname === '/lobby')
}
async function loginH5(page, key) {
  const account = accounts.accounts[key]
  await page.goto(`${h5Base}/#/pages/auth/login`)
  await page.locator('.field-input input').nth(0).waitFor()
  await page.locator('.field-input input').nth(0).fill(account.username)
  await page.locator('.field-input input').nth(1).fill(account.password)
  const responsePromise = page.waitForResponse(response => new URL(response.url()).pathname === '/api/v1/auth/password-login' && response.request().method() === 'POST')
  responsePromise.catch(() => {})
  await page.locator('.primary-btn').click()
  const response = await responsePromise
  assert.equal(response.status(), 200)
  await page.waitForURL(url => url.hash === '#/' || url.href.includes('/pages/index/index'))
}
function scoreboardUrl() {
  const query = new URLSearchParams({
    tournamentId, matchId, divisionId, leftName, rightName,
    bestOf: '1', gamesToWin: '1', pointsToWin: '5', enableDeuce: '1', capPoint: '8',
  })
  return `${h5Base}/#/pages/scoreboard/index?${query}`
}
async function openScoreboard(page) {
  const lockPromise = page.waitForResponse(response => {
    const url = new URL(response.url())
    return url.pathname === `/api/v1/matches/${matchId}/lock` && response.request().method() === 'POST'
  }, { timeout: 20000 })
  await page.goto(scoreboardUrl())
  const response = await lockPromise
  const body = await response.json()
  assert.equal(response.status(), 200)
  assert.equal(body.code, 0)
  assert.equal(body.data.success, true, 'H5 must acquire a real match lock')
  await page.locator('.scoreboard-page').waitFor()
  await page.locator('.score-side.left-side .score-num.game').waitFor()
  await waitUntil(async () => (await page.locator('.lock-guard-overlay').count()) === 0, { label: 'no lock denial mask' })
  const lockToken = response.request().postDataJSON()?.lockToken
  assert.equal(typeof lockToken, 'string')
  return lockToken
}
async function h5Scores(page) {
  return {
    left: Number(await page.locator('.score-side.left-side .score-num.game').innerText()),
    right: Number(await page.locator('.score-side.right-side .score-num.game').innerText()),
  }
}
async function waitH5(page, left, right) {
  await page.waitForFunction(({ left, right }) => {
    const read = selector => Number(document.querySelector(selector)?.textContent)
    return read('.score-side.left-side .score-num.game') === left && read('.score-side.right-side .score-num.game') === right
  }, { left, right }, { timeout: 8000 })
}
async function liveNow() {
  return api(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/live`, { token: creatorToken })
}
async function waitLiveMatch(predicate, label) {
  return waitUntil(async () => {
    const live = await liveNow()
    const row = live.matches.find(item => item.matchId === matchId)
    return row && predicate(row, live) ? { row, live } : null
  }, { label })
}
function webScoreVisible(left, right) {
  const compact = value => String(value || '').replace(/\s+/g, '')
  const names = [compact(leftName), compact(rightName)]
  return [...document.querySelectorAll('.live-card,.issue')].some(element => {
    const text = compact(element.textContent)
    return names.every(name => text.includes(name)) && text.includes(`${left}:${right}`)
  })
}
async function waitWebScore(left, right, timeout = 15000) {
  await webPage.waitForFunction(({ leftName, rightName, left, right }) => {
    const compact = value => String(value || '').replace(/\s+/g, '')
    return [...document.querySelectorAll('.live-card,.issue')].some(element => {
      const text = compact(element.textContent)
      return text.includes(compact(leftName)) && text.includes(compact(rightName)) && text.includes(`${left}:${right}`)
    })
  }, { leftName, rightName, left, right }, { timeout })
}
async function sideForPlayer(page, playerName) {
  const left = await page.locator('.court-zone.left').innerText()
  const right = await page.locator('.court-zone.right').innerText()
  if (left.includes(playerName)) return 'left'
  if (right.includes(playerName)) return 'right'
  throw new Error(`Cannot locate ${playerName} on H5 court`)
}
function installTimingListeners() {
  h5A.on('request', request => {
    const url = new URL(request.url())
    if (activeSample && !activeSample.t1 && request.method() === 'PUT' && url.pathname === `/api/v1/matches/${matchId}/events`) activeSample.t1 = performance.now()
  })
  h5B.on('request', request => {
    const url = new URL(request.url())
    if (activeSample && !activeSample.t1 && request.method() === 'PUT' && url.pathname === `/api/v1/matches/${matchId}/events`) activeSample.t1 = performance.now()
  })
  for (const page of [h5A, h5B]) page.on('response', response => {
    const observed = activeSample
    const url = new URL(response.url())
    if (!observed || observed.t2 || response.request().method() !== 'PUT' || url.pathname !== `/api/v1/matches/${matchId}/events`) return
    void response.json().then(body => {
      if (response.status() === 200 && body.code === 0) observed.t2 = performance.now()
      else observed.error = `Event upload HTTP ${response.status()} code ${body.code}`
    }).catch(error => { observed.error = error.message })
  })
  webPage.on('response', response => {
    const observed = activeSample
    const url = new URL(response.url())
    if (!observed || observed.t3 || url.pathname !== `/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/live`) return
    void response.json().then(body => {
      const row = body.data?.matches?.find(item => item.matchId === matchId)
      if (row && row.leftScore === observed.after.left && row.rightScore === observed.after.right) observed.t3 = performance.now()
    }).catch(() => {})
  })
}
async function measureScore(page, side, after, h5After, scoringSide) {
  const rawBefore = { ...after }
  rawBefore[scoringSide]--
  const sample = {
    sampleId: samples.length + 1,
    matchId,
    scoringSide,
    beforeScore: `${rawBefore.left}:${rawBefore.right} (original fixture coordinates)`,
    afterScore: `${after.left}:${after.right} (original fixture coordinates)`,
    h5BeforeScore: `${h5After.before.left}:${h5After.before.right} (H5 display coordinates)`,
    before: rawBefore,
    after,
    t0: null, t1: null, t2: null, t3: null, t4: null,
    success: false, error: '',
  }
  samples.push(sample)
  activeSample = sample
  await webPage.bringToFront()
  assert.equal(await webPage.evaluate(() => document.visibilityState), 'visible')
  const domPromise = webPage.waitForFunction(({ leftName, rightName, left, right }) => {
    const compact = value => String(value || '').replace(/\s+/g, '')
    return [...document.querySelectorAll('.live-card,.issue')].some(element => {
      const text = compact(element.textContent)
      return text.includes(compact(leftName)) && text.includes(compact(rightName)) && text.includes(`${left}:${right}`)
    })
  }, { leftName, rightName, left: after.left, right: after.right }, { timeout: 15000 })
  domPromise.catch(() => {})
  try {
    sample.t0 = performance.now()
    await page.locator(`.score-side.${side}-side .plus-orb`).click()
    await waitH5(page, h5After.left, h5After.right)
    await waitUntil(() => sample.t1 && sample.t2, { label: `sample ${sample.sampleId} event upload` })
    await domPromise
    sample.t4 = performance.now()
    await waitUntil(() => sample.t3, { timeout: 2000, label: `sample ${sample.sampleId} Web live receipt` })
    sample.uploadTriggerMs = sample.t1 - sample.t0
    sample.backendResponseMs = sample.t2 - sample.t1
    sample.webWaitMs = sample.t3 - sample.t2
    const renderDelta = sample.t4 - sample.t3
    sample.webRenderMs = renderDelta >= 0 ? renderDelta : null
    if (renderDelta < 0) sample.timingNote = 'T3 response observer completed after the DOM update; render delta is unmeasured, while T4-T0 remains valid.'
    sample.endToEndMs = sample.t4 - sample.t0
    sample.over5Seconds = sample.endToEndMs > 5000
    sample.success = true
    saveSamples(false)
  } catch (error) {
    sample.error = error.message
    saveSamples(false)
    throw error
  } finally {
    activeSample = null
  }
  await dismissTechnicalSwitch(page)
}
async function dismissTechnicalSwitch(page) {
  const overlay = page.locator('.final-switch-overlay')
  if (await overlay.count() && (await overlay.innerText()).includes('是否交换场地？')) {
    await overlay.locator('.final-switch-btn.secondary').click()
    await overlay.waitFor({ state: 'hidden' })
  }
}
async function nonScoreAction(page, buttonName) {
  const responsePromise = page.waitForResponse(response => new URL(response.url()).pathname === `/api/v1/matches/${matchId}/events` && response.request().method() === 'PUT', { timeout: 12000 })
  responsePromise.catch(() => {})
  await page.locator('.top-center-actions .action-btn').filter({ hasText: buttonName }).click()
  const response = await responsePromise
  assert.equal(response.status(), 200)
  const body = await response.json()
  assert.equal(body.code, 0)
}
function assertLiveWhitelist(live) {
  assert.deepEqual(Object.keys(live).sort(), ['fixtures','knockoutGenerated','matches','serverTime'].sort())
  const forbidden = /lockToken|lockedByUserId|payloadJson|runtime|events|avatar|userId/i
  function walk(value) {
    if (Array.isArray(value)) return value.forEach(walk)
    if (value && typeof value === 'object') for (const [key, item] of Object.entries(value)) {
      assert.equal(forbidden.test(key), false, `Forbidden live field ${key}`)
      walk(item)
    }
  }
  walk(live)
}

;(async () => {
  creatorToken = await login('creator')
  refereeAToken = await login('refereeA')
  const adminToken = await login('admin')
  const guestToken = await login('guest')
  const groups = await api(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/groups`, { token: creatorToken })
  assert.equal(groups.groups.length, 2)
  assert.equal(groups.groups.every(group => group.players.length === 4 && group.matches.length === 6), true)
  assert.equal(groups.groups.flatMap(group => group.matches).length, 12)
  assert.equal(groups.groups.flatMap(group => group.matches).filter(item => item.roundNum === 1).length, 4)
  let live = await liveNow()
  assert.equal(live.knockoutGenerated, false)
  assert.equal(live.fixtures.length, 12)
  assert.equal(live.matches.length, 0)
  assertLiveWhitelist(live)
  assert.equal((await raw(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/live`, { token: adminToken })).status, 200)
  assert.equal((await raw(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/live`, { token: refereeAToken })).status, 400)
  assert.equal((await raw(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/live`, { token: guestToken })).status, 400)
  const noHeader = await raw(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/live`)
  assert.equal(noHeader.status, 400)
  assert.equal(noHeader.payload.data, null)
  assert.equal((await raw(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/live`, { headers: { Authorization: 'Bearer opc-invalid-local-token' } })).status, 401)
  writeJson('dev-profile-auth-note.json', {
    type: 'Test environment difference, not an observed production authorization bypass',
    cause: 'DevMockAuthFilter injects a synthetic local dev user when Authorization is absent',
    noHeaderStatus: noHeader.status,
    noHeaderData: noHeader.payload.data,
    invalidTokenStatus: 401,
    productionAnonymousWithoutDevFilterVerified: false,
  })
  steps.preflightAndPermissions = 'passed with documented dev-profile no-header difference'
  saveProgress()

  webPage = await launch({ width: 1440, height: 900 }, 'web')
  await loginWeb(webPage, 'creator')
  await webPage.goto(`${webBase}/tournaments/${tournamentId}?divisionId=${divisionId}`)
  await webPage.locator('h1').filter({ hasText: '华为 OPC 羽毛球公开赛' }).waitFor()
  await webPage.locator('.format-hero').waitFor()
  const overviewText = await webPage.locator('.overview-content').innerText()
  assert.match(overviewText, /2 组 × 4 人/)
  assert.match(overviewText, /12 场循环对阵/)
  assert.match(overviewText, /每组前 2 名/)
  assert.match(overviewText, /预计 3 场/)
  await screenshot(webPage, '01-赛事概览.png')
  await webPage.goto(`${webBase}/tournaments/${tournamentId}/schedule?divisionId=${divisionId}`)
  await webPage.getByText('华为 OPC 羽毛球公开赛', { exact: true }).first().waitFor()
  await webPage.getByText(leftName, { exact: true }).first().waitFor()
  await screenshot(webPage, '02-赛程生成.png')
  await webPage.goto(`${webBase}/tournaments/${tournamentId}?divisionId=${divisionId}&view=live`)
  await webPage.locator('.live-board .board-strip').waitFor()
  await webPage.getByText('暂无正在记分的比赛', { exact: true }).waitFor()
  await screenshot(webPage, '03-现场看板初始状态.png')
  steps.webPreflight = 'passed'
  saveProgress()

  h5A = await launch({ width: 390, height: 844 }, 'h5A')
  await loginH5(h5A, 'refereeA')
  const oldLockToken = await openScoreboard(h5A)
  await waitH5(h5A, 0, 0)
  await screenshot(h5A, '04-H5裁判接场.png')
  const acquired = await waitLiveMatch(row => row.locked && !row.hasScored, 'accepted but not scored')
  assert.equal(acquired.row.refereeName, 'OPC 裁判甲')
  assertLiveWhitelist(acquired.live)
  await webPage.waitForFunction(({ leftName, rightName }) => {
    const rows = [...document.querySelectorAll('.next-row')]
    return rows.some(row => row.textContent.includes(leftName) && row.textContent.includes(rightName) && row.textContent.includes('OPC 裁判甲 已接场'))
  }, { leftName, rightName }, { timeout: 15000 })
  await screenshot(webPage, '05-Web已接场.png')
  steps.acquireWithoutScore = 'passed'
  saveProgress()

  h5B = await launch({ width: 390, height: 844 }, 'h5B')
  // Keep B's independent browser allocated but do not log in until the handover step.
  installTimingListeners()
  await measureScore(h5A, 'left', { left: 1, right: 0 }, { before: { left: 0, right: 0 }, left: 1, right: 0 }, 'left')
  await measureScore(h5A, 'right', { left: 1, right: 1 }, { before: { left: 1, right: 0 }, left: 1, right: 1 }, 'right')
  await measureScore(h5A, 'left', { left: 2, right: 1 }, { before: { left: 1, right: 1 }, left: 2, right: 1 }, 'left')
  await screenshot(h5A, '06-H5实际记分.png')
  const scoring = await waitLiveMatch(row => row.leftScore === 2 && row.rightScore === 1 && row.hasScored && row.locked, '2:1 live runtime')
  assert.equal(scoring.row.currentGameNo, 1)
  assert.equal(scoring.row.serveSide, 'left')
  assert.equal(scoring.row.refereeName, 'OPC 裁判甲')
  await screenshot(webPage, '07-Web实时比分.png')
  steps.firstAndConsecutiveScores = 'passed'

  await nonScoreAction(h5A, '换边')
  await waitH5(h5A, 1, 2)
  await measureScore(h5A, 'right', { left: 3, right: 1 }, { before: { left: 1, right: 2 }, left: 1, right: 3 }, 'left')
  await screenshot(h5A, '08-换边后比分.png')
  await screenshot(webPage, '08b-Web换边后原始坐标.png')
  for (let index = 0; index < 8; index++) {
    await dismissTechnicalSwitch(h5A)
    const current = await h5Scores(h5A)
    if (current.left === 0 && current.right === 0) break
    await nonScoreAction(h5A, '撤销')
  }
  await waitH5(h5A, 0, 0)
  const zero = await waitLiveMatch(row => row.leftScore === 0 && row.rightScore === 0 && row.hasScored && row.locked, 'undo to zero retains score history')
  assertLiveWhitelist(zero.live)
  await waitWebScore(0, 0)
  await screenshot(webPage, '09-撤销后状态.png')
  steps.sideSwitchAndUndo = 'passed'
  saveProgress()

  const defect = {
    id: 'R3-H5-UNLOAD-RELEASE', priority: 'P1', classification: 'E. Evidence insufficient to classify as a product defect',
    expected: 'A real H5 navigation should unload scoreboard and send release after pending flush',
    attempts: [
      'page.goBack(): no release request observed before timeout',
      'window.uni.switchTab: unavailable in the built page global (TypeError)',
    ],
    handling: 'Stopped further H5 release-trigger attempts. Used the same real old lock with POST release only to continue independent checks.',
  }
  defects.push(defect)
  writeJson('defect-h5-unload-release.json', defect)
  steps.h5NormalRelease = 'blocked after two documented automation attempts; no product-defect conclusion'
  const fallback = await raw(`/api/v1/matches/${matchId}/release`, { method: 'POST', token: refereeAToken, body: { lockToken: oldLockToken } })
  assert.equal(fallback.status, 200)
  const released = await waitLiveMatch(row => !row.locked && row.hasScored && row.leftScore === 0 && row.rightScore === 0, 'released match needs verification')
  assert.equal(released.row.refereeName == null, true)
  await webPage.getByText('已有记分，暂无有效执裁会话', { exact: true }).waitFor({ timeout: 15000 })
  await screenshot(webPage, '10-失锁待核实.png')
  steps.releaseAndNeedsVerification = 'passed'
  saveProgress()

  await loginH5(h5B, 'refereeB')
  await openScoreboard(h5B)
  await waitH5(h5B, 0, 0)
  await waitLiveMatch(row => row.locked && row.refereeName === 'OPC 裁判乙' && row.hasScored, 'referee B restored existing match')
  const recordBeforeRejectedWrite = await api(`/api/v1/matches/${matchId}/record`, { token: creatorToken })
  const nextSeq = Math.max(0, ...recordBeforeRejectedWrite.events.map(event => event.eventSeq)) + 1
  const rejected = await raw(`/api/v1/matches/${matchId}/events`, {
    method: 'PUT', token: refereeAToken, headers: { 'X-Match-Lock-Token': oldLockToken },
    body: { events: [{ eventSeq: nextSeq, eventType: 'score_snapshot', gameNo: 1, leftScore: 1, rightScore: 0, serveSide: 'left', payloadJson: JSON.stringify({ reason: 'score', scoringSide: 'left', runtime: { leftScore: 1, rightScore: 0, leftGameWins: 0, rightGameWins: 0, currentGameNo: 1, serveSide: 'left', matchEnded: false, sidesSwapped: false } }) }] },
  })
  assert.equal(rejected.status, 403)
  const afterRejected = await liveNow()
  assert.equal(afterRejected.matches.find(row => row.matchId === matchId).leftScore, 0)
  assert.equal(afterRejected.matches.find(row => row.matchId === matchId).rightScore, 0)
  steps.handoverAndOldLockRejected = 'passed'
  saveProgress()

  let rawScore = { left: 0, right: 0 }
  for (const player of [leftName, leftName, rightName, leftName, rightName, leftName, leftName]) {
    const side = await sideForPlayer(h5B, player)
    const before = await h5Scores(h5B)
    if (player === leftName) rawScore.left++
    else rawScore.right++
    const h5After = { left: before.left, right: before.right }
    h5After[side]++
    await measureScore(h5B, side, { ...rawScore }, { before, ...h5After }, player === leftName ? 'left' : 'right')
  }
  assert.deepEqual(rawScore, { left: 5, right: 2 })
  const pending = await waitLiveMatch(row => row.matchEnded && row.leftScore === 5 && row.rightScore === 2, 'terminal runtime before formal settlement')
  const pendingFixture = pending.live.fixtures.find(item => item.matchId === matchId)
  assert.equal(pendingFixture.finished, false)
  await webPage.getByText('比赛待结算', { exact: true }).waitFor({ timeout: 8000 })
  await screenshot(webPage, '11a-终局待结算.png')

  const finishPromise = h5B.waitForResponse(response => new URL(response.url()).pathname === `/api/v1/matches/${matchId}/finish` && response.request().method() === 'PUT', { timeout: 15000 })
  finishPromise.catch(() => {})
  await h5B.locator('.new-match-btn.sync-btn').click()
  const finish = await finishPromise
  assert.equal(finish.status(), 200)
  assert.equal((await finish.json()).code, 0)
  const record = await waitUntil(async () => {
    const value = await api(`/api/v1/matches/${matchId}/record`, { token: creatorToken })
    return [2, 3].includes(value.status) ? value : null
  }, { label: 'formal settled match record' })
  assert.equal(record.winnerSide, 'left')
  assert.equal(record.left.id, match.leftPlayerId)
  assert.equal(record.leftGameWins, 1)
  assert.equal(record.rightGameWins, 0)
  assert.deepEqual(record.gameScores.map(game => ({ gameNo: game.gameNo, leftScore: game.leftScore, rightScore: game.rightScore, winnerSide: game.winnerSide })), [{ gameNo: 1, leftScore: 5, rightScore: 2, winnerSide: 'left' }])
  const settledLive = await waitUntil(async () => {
    const value = await liveNow()
    return value.fixtures.find(item => item.matchId === matchId)?.finished && !value.matches.some(item => item.matchId === matchId) ? value : null
  }, { label: 'settled match removed from live matches' })
  assertLiveWhitelist(settledLive)
  await webPage.waitForFunction(() => document.querySelector('.overall')?.textContent.includes('已完赛 1 / 12'), undefined, { timeout: 15000 })
  await screenshot(webPage, '11-比赛正式结算.png')
  steps.terminalAndFormalSettlement = 'passed'
  writeJson('core-settled-record.json', redact({ matchId, status: record.status, winnerSide: record.winnerSide, left: record.left, right: record.right, leftGameWins: record.leftGameWins, rightGameWins: record.rightGameWins, gameScores: record.gameScores, eventCount: record.events.length }))
  saveProgress()
  const stats = saveSamples(true)
  assert.ok(stats.validSamples >= 10, `Expected at least 10 valid samples, got ${stats.validSamples}`)
  assert.equal(network.blocked.filter(item => item.origin !== 'https://cdn.dcloud.net.cn').length, 0, `Unexpected non-local browser requests: ${JSON.stringify(network.blocked)}`)
  writeJson('core-result.json', { status: defects.length ? 'passedWithDefects' : 'passed', matchId, steps, defects, performance: stats, blockedRequests: network.blocked, safetyAborts: network.safetyAborts })
  writeJson('network-paths.json', network)
  console.log(JSON.stringify({ status: defects.length ? 'passedWithDefects' : 'passed', matchId, steps, defects, performance: stats }))
})().catch(error => {
  saveSamples(false)
  writeJson('core-result.json', { status: 'failed', matchId, steps, defects, error: error.message, blockedRequests: network.blocked })
  console.error(error.stack || error.message)
  process.exitCode = 1
}).finally(async () => {
  await Promise.all(browsers.map(browser => browser.close().catch(() => {})))
})
