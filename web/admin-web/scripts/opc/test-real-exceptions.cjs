// P0/P1 exception verification on an independent 12-player tournament.
const fs = require('node:fs')
const path = require('node:path')
const crypto = require('node:crypto')
const assert = require('node:assert/strict')
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const { runtime, evidence, state, fixture, accounts, base, webBase, h5Base, api, raw, login, writeJson, waitUntil } = require('./real-local.cjs')
const d12Path = path.join(runtime, 'd12-fixture.json')
const checks = {}
const failures = []
const browsers = []
let creatorToken
let scorerA
let scorerB
let d12
let livePath
const held = []
const blocked = []

async function prepare() {
  creatorToken = await login('creator')
  scorerA = await login('refereeA')
  scorerB = await login('refereeB')
  if (fs.existsSync(d12Path)) {
    const value = JSON.parse(fs.readFileSync(d12Path, 'utf8'))
    if (value.runId === state.runId) return value
  }
  const names = Array.from({ length: 12 }, (_, index) => `C${String(index + 1).padStart(2, '0')} 并发选手${String(index + 1).padStart(2, '0')}`)
  const scorerPassword = accounts.tournamentPasswords[fixture.tournamentId].scorerPassword
  const created = await api('/api/v1/tournaments', { method: 'POST', token: creatorToken, body: {
    name: 'OPC 十二人六场并发测试', location: '本地隔离并发馆', sportType: 0, participantType: 0, playerCount: 1,
    tournamentType: 2, roundRobinRounds: 1, players: names.map(name => ({ name })),
    rule: { bestOf: 1, gamesToWin: 1, pointsToWin: 5, enableDeuce: true, capPoint: 8 }, refereePassword: scorerPassword,
  } })
  const tournamentId = created.tournamentId || created.id
  for (const token of [scorerA, scorerB]) {
    const grant = await api(`/api/v1/tournaments/${tournamentId}/referee-auth`, { method: 'POST', token, body: { password: scorerPassword } })
    assert.equal(grant.granted, true)
  }
  const divisions = await api(`/api/v1/tournaments/${tournamentId}/divisions`, { token: creatorToken })
  const divisionId = divisions[0].divisionId
  const groupData = await api(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/groups`, { token: creatorToken })
  const value = { runId: state.runId, tournamentId, divisionId, names, groups: groupData }
  fs.writeFileSync(d12Path, JSON.stringify(value, null, 2))
  return value
}
async function groups() { return api(`/api/v1/tournaments/${d12.tournamentId}/divisions/${d12.divisionId}/groups`, { token: creatorToken }) }
async function live() { return api(livePath, { token: creatorToken }) }
async function release(matchId, token, jwt) { return raw(`/api/v1/matches/${matchId}/release`, { method: 'POST', token: jwt, body: { lockToken: token } }) }
async function scoreEvent(matchId, jwt, lockToken, seq, left, right) {
  return api(`/api/v1/matches/${matchId}/events`, { method: 'PUT', token: jwt, headers: { 'X-Match-Lock-Token': lockToken }, body: { events: [{
    eventSeq: seq, eventType: 'score_snapshot', gameNo: 1, leftScore: left, rightScore: right, serveSide: left > right ? 'left' : 'right',
    payloadJson: JSON.stringify({ reason: 'score', scoringSide: left > right ? 'left' : 'right', runtime: { leftScore: left, rightScore: right, leftGameWins: 0, rightGameWins: 0, currentGameNo: 1, serveSide: left > right ? 'left' : 'right', matchEnded: false, sidesSwapped: false } }),
  }] } })
}
async function launch(viewport, label) {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined, headless: true })
  browsers.push(browser)
  const context = await browser.newContext({ viewport })
  const allowed = new Set([base, webBase, h5Base])
  await context.route('**/*', route => {
    const url = new URL(route.request().url())
    if (url.protocol === 'data:' || url.protocol === 'blob:') return route.continue()
    if (url.protocol === 'http:' && allowed.has(url.origin)) {
      if (url.pathname === '/api/v1/auth/pc/qr-code' || url.pathname === '/api/v1/auth/pc/status') return route.abort('blockedbyclient')
      return route.continue()
    }
    blocked.push({ label, origin: url.origin, path: url.pathname })
    return route.abort('blockedbyclient')
  })
  const page = await context.newPage()
  page.setDefaultTimeout(15000)
  return page
}
async function loginWeb(page) {
  const account = accounts.accounts.creator
  await page.goto(`${webBase}/login`)
  await page.getByRole('button', { name: '账号登录', exact: true }).click()
  await page.locator('input[autocomplete="username"]').fill(account.username)
  await page.locator('#password').fill(account.password)
  await page.getByRole('button', { name: '登录工作台', exact: true }).click()
  await page.waitForURL(url => url.pathname === '/lobby')
}
async function openWebLive(page) {
  await page.goto(`${webBase}/tournaments/${d12.tournamentId}?divisionId=${d12.divisionId}&view=live`)
  await page.locator('.live-board .board-strip').waitFor()
}
async function loginH5(page, key) {
  const account = accounts.accounts[key]
  await page.goto(`${h5Base}/#/pages/auth/login`)
  await page.locator('.field-input input').nth(0).fill(account.username)
  await page.locator('.field-input input').nth(1).fill(account.password)
  const response = page.waitForResponse(item => new URL(item.url()).pathname === '/api/v1/auth/password-login' && item.request().method() === 'POST')
  await page.locator('.primary-btn').click()
  assert.equal((await response).status(), 200)
  await page.waitForURL(url => url.hash === '#/' || url.href.includes('/pages/index/index'))
}
function scoreboardUrl(match, leftName, rightName) {
  const query = new URLSearchParams({ tournamentId: d12.tournamentId, divisionId: d12.divisionId, matchId: match.id, leftName, rightName, bestOf: '1', gamesToWin: '1', pointsToWin: '5', enableDeuce: '1', capPoint: '8' })
  return `${h5Base}/#/pages/scoreboard/index?${query}`
}
async function openScoreboard(page, match, leftName, rightName) {
  const lockPromise = page.waitForResponse(response => new URL(response.url()).pathname === `/api/v1/matches/${match.id}/lock` && response.request().method() === 'POST')
  await page.goto(scoreboardUrl(match, leftName, rightName))
  const response = await lockPromise
  const body = await response.json()
  assert.equal(body.data.success, true)
  await page.locator('.scoreboard-page').waitFor()
  return response.request().postDataJSON().lockToken
}
async function waitH5(page, left, right) {
  await page.waitForFunction(({ left, right }) => Number(document.querySelector('.left-side .score-num.game')?.textContent) === left && Number(document.querySelector('.right-side .score-num.game')?.textContent) === right, { left, right })
}
async function clickScore(page, side) {
  const responsePromise = page.waitForResponse(response => response.request().method() === 'PUT' && /\/events$/.test(new URL(response.url()).pathname), { timeout: 15000 })
  await page.locator(`.score-side.${side}-side .plus-orb`).click()
  const response = await responsePromise
  assert.equal(response.status(), 200)
}
async function waitLiveScore(matchId, left, right, locked) {
  return waitUntil(async () => {
    const data = await live()
    const row = data.matches.find(item => item.matchId === matchId)
    return row && row.leftScore === left && row.rightScore === right && (locked === undefined || row.locked === locked) ? row : null
  }, { label: `D12 ${matchId} ${left}:${right}` })
}
async function waitWebPair(page, leftName, rightName, left, right) {
  await page.waitForFunction(({ leftName, rightName, left, right }) => {
    const compact = value => String(value || '').replace(/\s+/g, '')
    return [...document.querySelectorAll('.live-card,.issue')].some(card => {
      const text = compact(card.textContent)
      return text.includes(compact(leftName)) && text.includes(compact(rightName)) && text.includes(`${left}:${right}`)
    })
  }, { leftName, rightName, left, right }, { timeout: 15000 })
}
async function shot(page, name) { await page.screenshot({ path: path.join(evidence, name), fullPage: true }) }

;(async () => {
  d12 = await prepare()
  livePath = `/api/v1/tournaments/${d12.tournamentId}/divisions/${d12.divisionId}/live`
  const groupData = await groups()
  assert.equal(groupData.groups.length, 1)
  assert.equal(groupData.groups[0].players.length, 12)
  const firstRound = groupData.groups[0].matches.filter(match => match.roundNum === 1)
  assert.equal(firstRound.length, 6)
  const participants = firstRound.flatMap(match => [match.leftPlayerId, match.rightPlayerId])
  assert.equal(new Set(participants).size, 12)
  const names = new Map(groupData.groups[0].players.map(player => [player.id, player.name]))
  checks.uniqueConcurrentParticipants = 12
  checks.firstRoundMatches = 6

  const web = await launch({ width: 1440, height: 900 }, 'web')
  await loginWeb(web)
  await openWebLive(web)
  const sessions = []
  for (let index = 0; index < firstRound.length; index++) {
    const match = firstRound[index]
    const jwt = index % 2 ? scorerB : scorerA
    const lockToken = crypto.randomUUID()
    const acquired = await api(`/api/v1/matches/${match.id}/lock`, { method: 'POST', token: jwt, body: { lockToken } })
    assert.equal(acquired.success, true)
    sessions.push({ match, jwt, lockToken })
    held.push(sessions[sessions.length - 1])
  }
  await Promise.all(sessions.map(session => scoreEvent(session.match.id, session.jwt, session.lockToken, 1, 1, 0)))
  await waitUntil(async () => (await live()).matches.filter(row => row.locked && row.hasScored).length === 6, { label: 'six independent live matches' })
  await web.waitForFunction(() => document.querySelectorAll('.live-card').length === 6, undefined, { timeout: 15000 })
  const liveSix = await live()
  for (const session of sessions) {
    const row = liveSix.matches.find(item => item.matchId === session.match.id)
    assert.equal(row.leftScore, 1)
    assert.equal(row.rightScore, 0)
    assert.equal(row.refereeName, sessions.indexOf(session) % 2 ? 'OPC 裁判乙' : 'OPC 裁判甲')
  }
  checks.sixConcurrentApiAndWeb = 'passed'
  await shot(web, '15-六场真实并发.png')

  let failNext = false
  await web.context().route(`**${livePath}`, route => {
    if (failNext) { failNext = false; return route.abort('failed') }
    return route.continue()
  })
  failNext = true
  await web.locator('.sync-error').waitFor({ timeout: 10000 })
  assert.equal(await web.locator('.live-card').count(), 6)
  assert.equal(await web.locator('.issue').count(), 0)
  checks.webSyncFailureRetainsSnapshot = 'passed'
  await web.locator('.sync-error').waitFor({ state: 'hidden', timeout: 16000 })
  await web.reload()
  await web.waitForFunction(() => document.querySelectorAll('.live-card').length === 6, undefined, { timeout: 15000 })
  checks.webRefreshRecovery = 'passed'
  await web.setViewportSize({ width: 390, height: 844 })
  assert.ok(await web.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1))
  await shot(web, '16-六场窄屏.png')
  await web.setViewportSize({ width: 1440, height: 900 })

  await Promise.all(sessions.map(session => release(session.match.id, session.lockToken, session.jwt)))
  held.length = 0
  await waitUntil(async () => (await live()).matches.filter(row => !row.locked && row.hasScored).length === 6, { label: 'six released scored matches' })

  const raceMatch = firstRound[2]
  const raceA = crypto.randomUUID()
  const raceB = crypto.randomUUID()
  const raceResults = await Promise.all([
    raw(`/api/v1/matches/${raceMatch.id}/lock`, { method: 'POST', token: scorerA, body: { lockToken: raceA } }),
    raw(`/api/v1/matches/${raceMatch.id}/lock`, { method: 'POST', token: scorerB, body: { lockToken: raceB } }),
  ])
  assert.equal(raceResults.every(result => result.status === 200), true)
  const successes = raceResults.map((result, index) => ({ result, index })).filter(item => item.result.payload.data.success === true)
  assert.equal(successes.length, 1)
  const loserIndex = successes[0].index === 0 ? 1 : 0
  const loserToken = loserIndex === 0 ? raceA : raceB
  const loserJwt = loserIndex === 0 ? scorerA : scorerB
  const rejected = await raw(`/api/v1/matches/${raceMatch.id}/events`, { method: 'PUT', token: loserJwt, headers: { 'X-Match-Lock-Token': loserToken }, body: { events: [{ eventSeq: 2, eventType: 'score_snapshot', gameNo: 1, leftScore: 2, rightScore: 0, serveSide: 'left', payloadJson: '{}' }] } })
  assert.equal(rejected.status, 403)
  const winnerIndex = successes[0].index
  await release(raceMatch.id, winnerIndex === 0 ? raceA : raceB, winnerIndex === 0 ? scorerA : scorerB)
  checks.sameMatchTwoRefereeRace = 'exactly one success; losing session write rejected 403'

  const pageA = await launch({ width: 390, height: 844 }, 'h5A')
  const pageB = await launch({ width: 390, height: 844 }, 'h5B')
  await Promise.all([loginH5(pageA, 'refereeA'), loginH5(pageB, 'refereeB')])
  const matchA = firstRound[0]
  const matchB = firstRound[1]
  const nameAL = names.get(matchA.leftPlayerId)
  const nameAR = names.get(matchA.rightPlayerId)
  const nameBL = names.get(matchB.leftPlayerId)
  const nameBR = names.get(matchB.rightPlayerId)
  const [tokenA, tokenB] = await Promise.all([
    openScoreboard(pageA, matchA, nameAL, nameAR),
    openScoreboard(pageB, matchB, nameBL, nameBR),
  ])
  held.push({ match: matchA, jwt: scorerA, lockToken: tokenA }, { match: matchB, jwt: scorerB, lockToken: tokenB })
  await Promise.all([waitH5(pageA, 1, 0), waitH5(pageB, 1, 0)])
  await Promise.all([clickScore(pageA, 'left'), clickScore(pageB, 'right')])
  await Promise.all([waitLiveScore(matchA.id, 2, 0, true), waitLiveScore(matchB.id, 1, 1, true)])
  await Promise.all([waitWebPair(web, nameAL, nameAR, 2, 0), waitWebPair(web, nameBL, nameBR, 1, 1)])
  const independent = await live()
  assert.equal(independent.matches.find(row => row.matchId === matchA.id).refereeName, 'OPC 裁判甲')
  assert.equal(independent.matches.find(row => row.matchId === matchB.id).refereeName, 'OPC 裁判乙')
  checks.twoRefereesDifferentMatches = 'passed with independent real H5 sessions and Web scores'
  await shot(web, '17-双裁判独立记分.png')

  const refreshLock = pageA.waitForResponse(response => new URL(response.url()).pathname === `/api/v1/matches/${matchA.id}/lock` && response.request().method() === 'POST', { timeout: 20000 })
  await pageA.reload()
  const refreshed = await refreshLock
  assert.equal((await refreshed.json()).data.success, true)
  await waitH5(pageA, 2, 0)
  checks.h5RefreshRecovery = 'passed at 2:0'

  await pageA.context().setOffline(true)
  await pageA.locator('.score-side.left-side .plus-orb').click()
  await waitH5(pageA, 3, 0)
  await pageA.waitForTimeout(1300)
  assert.equal((await live()).matches.find(row => row.matchId === matchA.id).leftScore, 2)
  await pageA.context().setOffline(false)
  const recoveredEvents = pageA.waitForResponse(response => response.request().method() === 'PUT' && new URL(response.url()).pathname === `/api/v1/matches/${matchA.id}/events`, { timeout: 20000 })
  const recoveredLock = pageA.waitForResponse(response => response.request().method() === 'POST' && new URL(response.url()).pathname === `/api/v1/matches/${matchA.id}/lock`, { timeout: 20000 })
  await pageA.reload()
  await recoveredEvents
  await recoveredLock
  await waitH5(pageA, 3, 0)
  await waitLiveScore(matchA.id, 3, 0, true)
  checks.h5ContextOfflinePendingRecovery = 'passed: only H5 context offline; 2:0 server remained, then 3:0 recovered'
  await shot(web, '18-断网恢复后看板.png')

  await Promise.all([release(matchA.id, tokenA, scorerA), release(matchB.id, tokenB, scorerB)])
  held.length = 0
  await Promise.all([waitLiveScore(matchA.id, 3, 0, false), waitLiveScore(matchB.id, 1, 1, false)])
  checks.releaseAfterRealScore = 'passed; both nonzero-score matches become needs-verification without referee names'
  assert.equal((await raw(livePath, { token: scorerA })).status, 400)
  assert.equal((await raw(livePath, { token: await login('guest') })).status, 400)
  checks.unauthorizedLiveRead = 'SCORER and guest rejected without live data'
  assert.equal(blocked.filter(item => item.origin !== 'https://cdn.dcloud.net.cn').length, 0)
  writeJson('exception-results.json', { status: 'passed', tournamentId: d12.tournamentId, divisionId: d12.divisionId, verificationLevels: { sixConcurrent: 'Real API scoring and locks + real Web', twoH5: 'Two independent real H5 browser sessions + real Web', offline: 'Only H5 browser context setOffline; no machine network changes' }, checks, failures, blocked })
  console.log(JSON.stringify({ status: 'passed', checks, blocked }))
})().catch(error => {
  failures.push(error.message)
  writeJson('exception-results.json', { status: 'failed', tournamentId: d12?.tournamentId, checks, failures, blocked })
  console.error(error.stack || error.message)
  process.exitCode = 1
}).finally(async () => {
  for (const session of held) await release(session.match.id, session.lockToken, session.jwt).catch(() => {})
  await Promise.all(browsers.map(browser => browser.close().catch(() => {})))
})
