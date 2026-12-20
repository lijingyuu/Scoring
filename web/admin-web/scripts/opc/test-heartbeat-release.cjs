// 本地构建产物 + 拦截全部网络请求，覆盖管理端释放交互。
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const assert = require('node:assert/strict')
const path = require('node:path')
const root = path.resolve(process.env.WEB_DIST || 'dist')

async function scenario(browser, mode) {
  const singles = mode === 'single' || mode === 'h5'
  const volleyball = mode === 'volleyball'
  const page = await browser.newPage({ viewport: { width: singles ? 1366 : 390, height: 850 } })
  page.setDefaultTimeout(9000)
  const errors = []
  page.on('pageerror', e => errors.push(e.message))
  await page.addInitScript(() => localStorage.setItem('scoring_admin_token', 'test-local'))
  const divisions = [{ divisionId: 'd', name: '公开组', tournamentType: 2, participantType: volleyball ? 1 : 0,
    entryPlayerCount: singles ? 1 : volleyball ? 6 : 2, status: 1 }]
  const fixture = { matchId: 'm', stageType: 1, groupNo: 1, roundNum: 1, leftName: '甲', rightName: '乙', finished: false }
  const session = { version: 'abc@1', idleSeconds: 50, releasable: true, heartbeat: mode !== 'h5',
    pending: false, lineupProtected: volleyball }
  const live = { matchId: 'm', hasScored: true, locked: true, refereeName: '裁判甲', session }
  let writes = 0
  let fail = false
  await page.route('**/*', async route => {
    const url = new URL(route.request().url())
    const p = url.pathname
    if (url.hostname !== 'localhost') return route.abort()
    const ok = data => route.fulfill({ json: { code: 0, data } })
    if (p.endsWith('/users/me')) return ok({ id: 'creator', nickname: '甲', profileCompleted: true })
    if (p === '/api/v1/tournaments/game') return ok({ id: 'game', name: '执裁测试', sportType: volleyball ? 1 : 0,
      participantType: volleyball ? 1 : 0, creator: true, refereeRole: 'ADMIN', archived: false, divisions })
    if (p.endsWith('/divisions')) return ok(divisions)
    if (p.endsWith('/live')) return ok({ fixtures: [fixture], matches: [live] })
    if (p.endsWith('/groups')) return ok({ groups: [{ groupNo: 1, players: [{ id: 'a', name: '甲' }, { id: 'b', name: '乙' }],
      matches: [{ id: 'm', leftPlayerId: 'a', rightPlayerId: 'b', status: 1, roundNum: 1 }] }] })
    if (p.endsWith('/referee-sessions')) return fail ? route.fulfill({ status: 503, json: { code: 503 } }) : ok([live])
    if (p.endsWith('/matches/m/force-release')) {
      assert.equal(route.request().method(), 'POST')
      assert.deepEqual(route.request().postDataJSON(), { version: 'abc@1' })
      writes++
      session.releasable = false
      session.pending = session.heartbeat
      if (!session.heartbeat) live.locked = false
      return ok({ pending: session.pending })
    }
    if (p.startsWith('/api/')) return route.fulfill({ status: 404 })
    return route.fulfill({ path: path.join(root, p.includes('.') ? p : 'index.html') })
  })
  try {
    await page.goto('http://localhost/tournaments/game?divisionId=d&view=live')
    if (singles) await page.locator('.live-card').first().click()
    const panel = page.locator('.idle-release')
    await panel.waitFor()
    if (volleyball) assert.match(await panel.innerText(), /已暂停自动释放/)
    if (!singles) assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true)
    const action = panel.getByRole('button', { name: session.heartbeat ? '申请释放' : '释放执裁权' })
    if (mode === 'double') {
      fail = true
      await page.getByText(/执裁状态同步失败/).waitFor()
      assert.ok(await action.isDisabled())
      fail = false
      await page.locator('.sessions button').first().click()
    }
    await action.click()
    assert.equal(await page.evaluate(() => document.activeElement.textContent.trim()), '取消')
    await panel.locator('.danger').click()
    if (session.heartbeat) {
      await panel.getByText(/等待心跳释放/).waitFor()
      assert.doesNotMatch(await panel.innerText(), /已释放执裁权/)
      Object.assign(session, { version: 'abc@2', idleSeconds: 1, pending: false })
      await panel.getByText(/释放申请已取消/).waitFor()
      assert.ok(await action.isDisabled())
    } else {
      await panel.waitFor({ state: 'hidden' })
    }
    assert.equal(writes, 1)
    assert.deepEqual(errors, [])
    console.log(mode, 'OK')
  } catch (e) {
    console.error(mode, (await page.locator('body').innerText()).slice(0, 500))
    throw e
  } finally {
    await page.close()
  }
}

;(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined })
  try {
    const results = await Promise.allSettled(['single', 'double', 'volleyball', 'h5'].map(mode => scenario(browser, mode)))
    for (const r of results) if (r.status === 'rejected') throw r.reason
  } finally { await browser.close() }
})().catch(e => { console.error(e); process.exitCode = 1 })
