// Complete the remaining D8 matches through real business APIs, then verify actual Web pages.
const path = require('node:path')
const crypto = require('node:crypto')
const assert = require('node:assert/strict')
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const { evidence, state, fixture, accounts, base, webBase, h5Base, api, login, writeJson, redact, waitUntil } = require('./real-local.cjs')
const tournamentId = fixture.tournamentId
const divisionId = fixture.divisionId
const core = require(path.join(evidence, 'core-result.json'))
assert.ok(['passed', 'passedWithDefects'].includes(core.status))
let creatorToken
let scorerToken
const summaries = []
const checks = {}
let browser

async function groups() { return api(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/groups`, { token: creatorToken }) }
async function bracket() { return api(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/bracket`, { token: creatorToken }) }
async function record(matchId) { return api(`/api/v1/matches/${matchId}/record`, { token: creatorToken }) }
async function settle(match, winnerSide, loserScore, label) {
  const existing = await record(match.id)
  if ([2, 3].includes(existing.status)) {
    assert.equal(existing.winnerSide, winnerSide, `${label}: persisted winner mismatch`)
    return { matchId: match.id, label, reused: true, winnerSide, status: existing.status }
  }
  assert.equal(existing.events.length, 0, `${label}: unfinished API match must not have pre-existing events`)
  const lockToken = crypto.randomUUID()
  const locked = await api(`/api/v1/matches/${match.id}/lock`, { method: 'POST', token: scorerToken, body: { lockToken } })
  assert.equal(locked.success, true)
  const loserSide = winnerSide === 'left' ? 'right' : 'left'
  let left = 0
  let right = 0
  const events = []
  const add = side => {
    if (side === 'left') left++
    else right++
    const runtime = { leftScore: left, rightScore: right, leftGameWins: 0, rightGameWins: 0, currentGameNo: 1, serveSide: side, matchEnded: false, sidesSwapped: false }
    events.push({ eventSeq: events.length + 1, eventType: 'score_snapshot', gameNo: 1, leftScore: left, rightScore: right, serveSide: side,
      payloadJson: JSON.stringify({ reason: 'score', scoringSide: side, prevRuntime: null, runtime }) })
  }
  for (let index = 0; index < loserScore; index++) add(loserSide)
  for (let index = 0; index < 5; index++) add(winnerSide)
  await api(`/api/v1/matches/${match.id}/events`, { method: 'PUT', token: scorerToken, headers: { 'X-Match-Lock-Token': lockToken }, body: { events } })
  const leftGameWins = winnerSide === 'left' ? 1 : 0
  const rightGameWins = winnerSide === 'right' ? 1 : 0
  await api(`/api/v1/matches/${match.id}/finish`, {
    method: 'PUT', token: scorerToken, headers: { 'X-Match-Lock-Token': lockToken },
    body: { winnerSide, leftScore: left, rightScore: right, leftGameWins, rightGameWins,
      gameScores: [{ gameNo: 1, leftScore: left, rightScore: right, winnerSide }] },
  })
  const settled = await record(match.id)
  assert.equal(settled.status, 2)
  assert.equal(settled.winnerSide, winnerSide)
  assert.equal(settled.leftGameWins, leftGameWins)
  assert.equal(settled.rightGameWins, rightGameWins)
  assert.equal(settled.events.length, events.length)
  assert.equal(settled.gameScores[0].leftScore, left)
  assert.equal(settled.gameScores[0].rightScore, right)
  const result = { matchId: match.id, label, winnerSide, leftScore: left, rightScore: right, eventCount: events.length, status: settled.status }
  summaries.push(result)
  return result
}
async function loginWeb(page) {
  const account = accounts.accounts.creator
  await page.goto(`${webBase}/login`)
  await page.getByRole('button', { name: '账号登录', exact: true }).click()
  await page.locator('input[autocomplete="username"]').fill(account.username)
  await page.locator('#password').fill(account.password)
  const response = page.waitForResponse(item => new URL(item.url()).pathname === '/api/v1/auth/password-login' && item.request().method() === 'POST')
  await page.getByRole('button', { name: '登录工作台', exact: true }).click()
  assert.equal((await response).status(), 200)
  await page.waitForURL(url => url.pathname === '/lobby')
}
async function setupWeb() {
  browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined, headless: true })
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } })
  const allowed = new Set([base, webBase, h5Base])
  const blocked = []
  await context.route('**/*', route => {
    const url = new URL(route.request().url())
    if (url.protocol === 'data:' || url.protocol === 'blob:') return route.continue()
    if (url.protocol === 'http:' && allowed.has(url.origin)) {
      if (url.pathname === '/api/v1/auth/pc/qr-code' || url.pathname === '/api/v1/auth/pc/status') return route.abort('blockedbyclient')
      return route.continue()
    }
    blocked.push({ origin: url.origin, path: url.pathname })
    return route.abort('blockedbyclient')
  })
  const page = await context.newPage()
  page.setDefaultTimeout(15000)
  await loginWeb(page)
  return { page, blocked }
}
async function openSchedule(page) {
  await page.goto(`${webBase}/tournaments/${tournamentId}/schedule?divisionId=${divisionId}`)
  await page.getByText('华为 OPC 羽毛球公开赛', { exact: true }).first().waitFor()
  await page.locator('.schedule-main-view').waitFor()
}
async function shot(page, name) { await page.screenshot({ path: path.join(evidence, name), fullPage: true }) }

;(async () => {
  creatorToken = await login('creator')
  scorerToken = await login('refereeA')
  let groupData = await groups()
  const positions = new Map()
  for (const group of groupData.groups) for (const player of group.players) positions.set(player.id, player.groupPosition)
  for (const group of groupData.groups) {
    for (const match of group.matches) {
      if ([2, 3].includes(match.status)) continue
      const winnerSide = positions.get(match.leftPlayerId) < positions.get(match.rightPlayerId) ? 'left' : 'right'
      const loserScore = (group.groupNo + match.roundNum + match.matchIndex) % 4
      await settle(match, winnerSide, loserScore, `G${group.groupNo} R${match.roundNum} M${match.matchIndex + 1}`)
    }
  }
  groupData = await groups()
  const actualGroupMatches = groupData.groups.flatMap(group => group.matches)
  assert.equal(actualGroupMatches.length, 12)
  assert.equal(actualGroupMatches.every(match => match.status === 2), true)
  const standings = await api(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/group-standings`, { token: creatorToken })
  assert.equal(standings.allGroupMatchesFinished, true)
  assert.equal(standings.hasUnresolvedTie, false)
  assert.equal(standings.groups.length, 2)
  const expectedWins = [3, 2, 1, 0]
  const rankOneIds = []
  for (const group of standings.groups) {
    assert.deepEqual(group.standings.map(row => row.matchWins), expectedWins)
    assert.deepEqual(group.standings.map(row => row.matchLosses), [0, 1, 2, 3])
    assert.deepEqual(group.standings.map(row => row.qualified), [true, true, false, false])
    rankOneIds.push(group.standings[0].playerId)
  }
  checks.groupStandings = standings.groups.map(group => ({ groupNo: group.groupNo, rows: group.standings.map(row => ({ rank: row.rank, playerName: row.playerName, wins: row.matchWins, losses: row.matchLosses, qualified: row.qualified })) }))
  const alreadyGenerated = groupData.knockoutGenerated === true
  const web = await setupWeb()
  if (!alreadyGenerated) {
    await openSchedule(web.page)
    const groupPageText = await web.page.locator('.schedule-content').innerText()
    for (const group of standings.groups) for (const row of group.standings) assert.ok(groupPageText.includes(row.playerName))
    await shot(web.page, '12-小组排名.png')
  }

  if (!alreadyGenerated) {
    const beforePreview = await bracket()
    assert.equal(beforePreview.matches.length, 0)
    const preview = await api(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/knockout-preview`, { method: 'POST', token: creatorToken })
    assert.equal(preview.allGroupMatchesFinished, true)
    assert.equal(preview.hasUnresolvedTie, false)
    assert.equal(preview.matches.length, 2)
    assert.equal((await bracket()).matches.length, 0, 'Preview must not persist bracket matches')
    assert.equal((await groups()).knockoutGenerated, false)
    await api(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/generate-knockout`, { method: 'POST', token: creatorToken, body: {} })
  }
  let bracketData = await bracket()
  assert.equal(bracketData.matches.length, 3)
  assert.equal(bracketData.matches.filter(match => match.roundNum === 1).length, 2)
  assert.equal(bracketData.matches.filter(match => match.roundNum === 2).length, 1)
  assert.equal(bracketData.matches.filter(match => match.roundNum === 1).every(match => match.leftPlayerId && match.rightPlayerId), true)
  if (!alreadyGenerated) {
    assert.equal(bracketData.matches.find(match => match.roundNum === 2).leftPlayerId, null)
    await openSchedule(web.page)
    await web.page.getByText('淘汰赛晋级对阵图', { exact: true }).waitFor()
    await shot(web.page, '13-淘汰赛对阵.png')
    checks.initialBracket = bracketData.matches.map(match => ({ matchId: match.id, roundNum: match.roundNum, leftPlayerId: match.leftPlayerId, rightPlayerId: match.rightPlayerId, status: match.status }))
  }

  const rankByPlayer = new Map()
  for (const group of standings.groups) for (const row of group.standings) rankByPlayer.set(row.playerId, row.rank)
  for (const semi of bracketData.matches.filter(match => match.roundNum === 1)) {
    if ([2, 3].includes(semi.status)) continue
    const leftRank = rankByPlayer.get(semi.leftPlayerId)
    const rightRank = rankByPlayer.get(semi.rightPlayerId)
    assert.ok((leftRank === 1) !== (rightRank === 1), 'Each semi should contain exactly one group winner')
    await settle(semi, leftRank === 1 ? 'left' : 'right', 1, `Semi ${semi.matchIndex + 1}`)
  }
  bracketData = await bracket()
  const final = bracketData.matches.find(match => match.roundNum === 2)
  assert.ok(final.leftPlayerId && final.rightPlayerId)
  assert.equal(new Set([final.leftPlayerId, final.rightPlayerId]).size, 2)
  assert.deepEqual([final.leftPlayerId, final.rightPlayerId].sort(), [...rankOneIds].sort())
  const championId = groupData.groups[0].players[0].id
  const championSide = final.leftPlayerId === championId ? 'left' : 'right'
  if (![2, 3].includes(final.status)) await settle(final, championSide, 2, 'Final')

  bracketData = await bracket()
  assert.equal(bracketData.matches.length, 3)
  assert.equal(bracketData.matches.every(match => match.status === 2), true)
  const finalRecord = await record(final.id)
  assert.equal(finalRecord.leftGameWins + finalRecord.rightGameWins, 1)
  const champion = finalRecord.winnerSide === 'left' ? finalRecord.left : finalRecord.right
  const runnerUp = finalRecord.winnerSide === 'left' ? finalRecord.right : finalRecord.left
  assert.equal(champion.id, championId)
  assert.equal(champion.name, fixture.playerNames[0])
  const detail = await api(`/api/v1/tournaments/${tournamentId}`, { token: creatorToken })
  assert.equal(detail.status, 2)
  const live = await api(`/api/v1/tournaments/${tournamentId}/divisions/${divisionId}/live`, { token: creatorToken })
  assert.equal(live.fixtures.length, 15)
  assert.equal(live.fixtures.filter(item => item.finished).length, 15)
  assert.equal(live.matches.length, 0)
  assert.equal(live.knockoutGenerated, true)
  checks.champion = champion.name
  checks.runnerUp = runnerUp.name
  checks.actualMatches = 15
  checks.groupMatches = 12
  checks.knockoutMatches = 3
  checks.final = { leftGameWins: finalRecord.leftGameWins, rightGameWins: finalRecord.rightGameWins, gameScores: finalRecord.gameScores }
  checks.allMatchesRemovedFromLiveRuntime = true

  await openSchedule(web.page)
  await web.page.getByText('已结束', { exact: true }).first().waitFor()
  await web.page.locator('.bracket-panel').getByText(champion.name, { exact: true }).first().waitFor()
  await web.page.reload()
  await web.page.locator('.bracket-panel').getByText(champion.name, { exact: true }).first().waitFor()
  await shot(web.page, '14-赛事最终结果.png')
  assert.deepEqual(web.blocked, [])
  writeJson('full-lifecycle.json', { status: 'passed', tournamentId, divisionId, verificationLevels: { coreMatch: 'Real H5/Web', remainingMatches: 'Real business API with lock, ordered score events, finish and persisted record reads', resultPages: 'Real Web with automatic initial loads and explicit post-completion reload' }, checks, apiMatchSummaries: summaries, redactedStandingSource: redact(checks.groupStandings) })
  console.log(JSON.stringify({ status: 'passed', actualMatches: 15, champion: champion.name, runnerUp: runnerUp.name, groups: checks.groupStandings }))
})().catch(error => {
  writeJson('full-lifecycle.json', { status: 'failed', tournamentId, divisionId, checks, apiMatchSummaries: summaries, error: error.message })
  console.error(error.stack || error.message)
  process.exitCode = 1
}).finally(async () => { if (browser) await browser.close().catch(() => {}) })
