// 使用现有 dist 与完全拦截接口，验证现场看板跨组竞态；本轮不重新构建。
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const assert = require('node:assert/strict')

const divisions = [
  { divisionId: 'd1', name: '公开组', tournamentType: 1, participantType: 0, entryPlayerCount: 1, status: 1 },
  { divisionId: 'd2', name: '女子组', tournamentType: 1, participantType: 0, entryPlayerCount: 1, status: 1 },
]
const liveData = {
  d1: {
    serverTime: '2026-12-19T15:00:00', knockoutGenerated: false,
    fixtures: [{ matchId: 'm-d1', stageType: 0, groupNo: 1, roundNum: 1, matchRole: 0,
      leftName: '公开选手甲', rightName: '公开选手乙', finished: false }],
    matches: [{ matchId: 'm-d1', hasScored: true, matchEnded: false, locked: true, refereeName: '公开裁判',
      currentGameNo: 1, leftScore: 9, rightScore: 4, leftGameWins: 0, rightGameWins: 0,
      serveSide: 'left', lastEventAt: '2026-12-19T14:59:58' }],
  },
  d2: {
    serverTime: '2026-12-19T15:00:01', knockoutGenerated: false,
    fixtures: [{ matchId: 'm-d2', stageType: 0, groupNo: 1, roundNum: 1, matchRole: 0,
      leftName: '女子选手甲', rightName: '女子选手乙', finished: false }],
    matches: [{ matchId: 'm-d2', hasScored: true, matchEnded: false, locked: true, refereeName: '女子裁判',
      currentGameNo: 1, leftScore: 12, rightScore: 7, leftGameWins: 0, rightGameWins: 0,
      serveSide: 'right', lastEventAt: '2026-12-19T14:59:59' }],
  },
}

;(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined })
  try {
    const page = await browser.newPage({ viewport: { width: 1366, height: 768 } })
    page.setDefaultTimeout(6000)
    const pageErrors = []
    const apiCalls = []
    page.on('pageerror', error => pageErrors.push(error.message))
    await page.context().addInitScript(() => {
      localStorage.setItem('scoring_admin_token', 'opc-division-race-test')
      localStorage.setItem('scoring_admin_theme', 'court')
    })

    let delayedDivision = ''
    let failureStatus = 0
    await page.route('**/*', async route => {
      const path = new URL(route.request().url()).pathname
      const fulfill = (data, status = 200) => route.fulfill({
        status, contentType: 'application/json',
        body: JSON.stringify(status === 200 ? { code: 0, data } : { code: status, message: '模拟现场读取失败' }),
      })
      if (path.startsWith('/api/')) apiCalls.push(path)
      if (path === '/api/v1/users/me') return fulfill({ id: 'creator', nickname: '测试管理员', profileCompleted: true })
      if (path === '/api/v1/tournaments/game') {
        return fulfill({ id: 'game', name: 'OPC 跨组竞态测试', sportType: 0, participantType: 0,
          creator: true, canManageReferees: true, refereeRole: 'ADMIN', archived: false, divisions })
      }
      if (path === '/api/v1/tournaments/game/divisions') return fulfill(divisions)
      const live = path.match(/^\/api\/v1\/tournaments\/game\/divisions\/(d1|d2)\/live$/)
      if (live) {
        const id = live[1]
        if (delayedDivision === id) await new Promise(resolve => setTimeout(resolve, 350))
        return failureStatus ? fulfill(null, failureStatus) : fulfill(liveData[id])
      }
      if (path.startsWith('/api/')) return fulfill('未配置的模拟接口', 404)
      return route.fulfill({ path: 'dist' + (path.includes('.') ? path : '/index.html') })
    })

    const clickDivision = async name => {
      await page.locator('.overview-division-button').filter({ hasText: name }).click()
    }
    const assertOnlyDivision = async (id, visibleText, absentText) => {
      assert.match(page.url(), new RegExp(`divisionId=${id}.*view=live|view=live.*divisionId=${id}`))
      const board = await page.locator('.live-board').innerText()
      assert.match(board, visibleText)
      assert.doesNotMatch(board, absentText)
      assert.equal(await page.locator('.overview-division-button[aria-pressed="true"]').innerText(),
        id === 'd1' ? '公开组' : '女子组')
    }

    // 首次 D1 尚未返回即切到 D2：旧 D1 响应即使随后到达，也不能覆盖当前组。
    delayedDivision = 'd1'
    await page.goto('http://localhost/tournaments/game?divisionId=d1&view=live')
    await page.locator('.overview-division-button').filter({ hasText: '女子组' }).waitFor()
    await clickDivision('女子组')
    await page.locator('.live-card').waitFor()
    await assertOnlyDivision('d2', /女子选手甲/, /公开选手甲/)
    await page.waitForTimeout(450)
    await assertOnlyDivision('d2', /女子选手甲/, /公开选手甲/)

    // 已显示 D2 后，再让 D1 慢于第二次 D2 返回，覆盖“已有快照 + 快速来回切组”。
    await clickDivision('公开组')
    await page.locator('.live-card').waitFor()
    await clickDivision('女子组')
    await page.locator('.live-card').waitFor()
    await assertOnlyDivision('d2', /女子选手甲/, /公开选手甲/)
    await page.waitForTimeout(450)
    await assertOnlyDivision('d2', /女子选手甲/, /公开选手甲/)
    delayedDivision = ''

    // 网络/服务端失败只表示同步失败，保留最后成功快照，不得改写成无人执裁。
    failureStatus = 500
    await page.locator('.sync').click()
    await page.locator('.sync-error').waitFor()
    assert.match(await page.locator('.sync-error').innerText(), /模拟现场读取失败/)
    await assertOnlyDivision('d2', /女子选手甲/, /公开选手甲/)
    assert.equal(await page.locator('.live-card').count(), 1)
    assert.equal(await page.locator('.issue').count(), 0)
    assert.equal(await page.getByText('暂无有效执裁会话', { exact: true }).count(), 0)

    assert.equal(apiCalls.some(path => /\/(groups|bracket|referees)$/.test(path)), false,
      '现场直达不应请求旧分组、签表或裁判列表')
    assert.deepEqual(pageErrors, [])
    console.log('done: live division race and sync failure isolation')
  } finally {
    await browser.close()
  }
})().catch(error => {
  console.error(error)
  process.exitCode = 1
})
