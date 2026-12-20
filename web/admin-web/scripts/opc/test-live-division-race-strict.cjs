// Strict, isolated mock-browser regression for the exact pending-old-request switch timing.
// This is S3 only and is deliberately separate from real cross-end statistics.
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const { writeJson } = require('./real-local.cjs')
const divisions = [
  { divisionId: 'd1', name: '公开组', tournamentType: 1, participantType: 0, entryPlayerCount: 1, status: 1 },
  { divisionId: 'd2', name: '女子组', tournamentType: 1, participantType: 0, entryPlayerCount: 1, status: 1 },
]
const live = id => ({
  serverTime: '2026-12-19T16:00:00', knockoutGenerated: false,
  fixtures: [{ matchId: `m-${id}`, stageType: 0, groupNo: 1, roundNum: 1, matchRole: 0, leftName: id === 'd1' ? '公开旧选手' : '女子新选手', rightName: '对手', finished: false }],
  matches: [{ matchId: `m-${id}`, hasScored: true, matchEnded: false, locked: true, refereeName: '测试裁判', currentGameNo: 1, leftScore: id === 'd1' ? 4 : 8, rightScore: 2, leftGameWins: 0, rightGameWins: 0, serveSide: 'left', lastEventAt: '2026-12-19T15:59:59' }],
})
;(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined })
  try {
    const page = await browser.newPage({ viewport: { width: 1366, height: 768 } })
    const errors = []
    page.on('pageerror', error => errors.push(error.message))
    await page.addInitScript(() => localStorage.setItem('scoring_admin_token', 'strict-race-mock-token'))
    let deferD1 = false
    let slowRequest
    let notifySlowStarted
    let releaseSlow
    const slowStarted = new Promise(resolve => { notifySlowStarted = resolve })
    let slowFinished = false
    let requestFailed = false
    let fulfillResult = 'not-released'
    page.on('requestfailed', request => {
      if (request === slowRequest) requestFailed = true
    })
    await page.route('**/*', async route => {
      const request = route.request()
      const url = new URL(request.url())
      const fulfill = (data, status = 200) => route.fulfill({ status, contentType: 'application/json', body: JSON.stringify({ code: status === 200 ? 0 : status, data: status === 200 ? data : null }) })
      if (url.pathname === '/api/v1/users/me') return fulfill({ id: 'creator', nickname: '模拟创建者', profileCompleted: true })
      if (url.pathname === '/api/v1/tournaments/game') return fulfill({ id: 'game', name: '严格切组时序模拟', sportType: 0, participantType: 0, creator: true, refereeRole: 'ADMIN', archived: false, divisions })
      if (url.pathname === '/api/v1/tournaments/game/divisions') return fulfill(divisions)
      const match = url.pathname.match(/^\/api\/v1\/tournaments\/game\/divisions\/(d1|d2)\/live$/)
      if (match) {
        const id = match[1]
        if (id === 'd1' && deferD1) {
          deferD1 = false
          slowRequest = request
          notifySlowStarted()
          await new Promise(resolve => { releaseSlow = resolve })
          if (slowFinished) return
          slowFinished = true
          try {
            await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ code: 0, data: live('d1') }) })
            fulfillResult = 'late-response-fulfilled'
          } catch (error) {
            fulfillResult = `fulfill-rejected-after-cancellation: ${error.message}`
          }
          return
        }
        return fulfill(live(id))
      }
      if (url.pathname.startsWith('/api/')) return fulfill(null, 404)
      const localPath = 'dist' + (url.pathname.includes('.') ? url.pathname : '/index.html')
      return route.fulfill({ path: localPath })
    })
    await page.goto('http://localhost/tournaments/game?divisionId=d1&view=live')
    await page.locator('.live-card').filter({ hasText: '公开旧选手' }).waitFor()
    deferD1 = true
    await page.locator('.sync').click()
    await slowStarted
    assert.equal(slowFinished, false, 'Old D1 request must still be pending before switching')
    assert.equal(slowRequest !== undefined, true)
    await page.locator('.overview-division-button').filter({ hasText: '女子组' }).click()
    await page.locator('.live-card').filter({ hasText: '女子新选手' }).waitFor()
    assert.equal(await page.locator('.overview-division-button[aria-pressed="true"]').innerText(), '女子组')
    assert.equal(slowFinished, false, 'Old request remains uncompleted until after D2 is visible')
    releaseSlow()
    await page.waitForTimeout(500)
    const board = await page.locator('.live-board').innerText()
    assert.match(board, /女子新选手/)
    assert.doesNotMatch(board, /公开旧选手/)
    assert.match(page.url(), /divisionId=d2/)
    assert.deepEqual(errors, [])
    const outcome = requestFailed ? 'cancelled' : fulfillResult === 'late-response-fulfilled' ? 'late-response-ignored' : 'undetermined'
    assert.notEqual(outcome, 'undetermined')
    writeJson('division-race-strict.json', {
      layer: 'S3 simulated browser only; excluded from real cross-end statistics',
      sequence: ['D1 initial visible', 'D1 refresh request sent and pending', 'Switch to D2 before D1 completion', 'D2 visible', 'Release old D1 route', 'D2 remains visible'],
      outcome,
      requestFailed,
      fulfillResult,
      passed: true,
    })
    console.log(`done: strict pending-old-request division race (${outcome})`)
  } finally { await browser.close() }
})().catch(error => { console.error(error); process.exitCode = 1 })
