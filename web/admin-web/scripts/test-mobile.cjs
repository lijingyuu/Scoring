// 在 web/admin-web 构建后运行 node scripts/test-mobile.cjs。需要 Playwright 和 Chromium。
// 可通过 PLAYWRIGHT_PATH 指向已安装的 playwright 模块。请求全部由本地测试拦截。
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const assert = require('node:assert/strict')
;(async () => {
  const b = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined })
  try {
    const p = await b.newPage({
      viewport: { width: 390, height: 844 },
      hasTouch: true,
    })
    p.setDefaultTimeout(5000)
    const errors = []
    p.on('pageerror', (e) => {
      errors.push(e.message)
      console.log('ERROR', e.message)
    })
    p.on('dialog', (d) => d.accept())
    let uid = 'u1',
      type = 1,
      submitted = null
    const players = ['南方学院', '北方学院', '东区大学', '西区大学'].map(
      (name, i) => ({
        name,
        id: String(i + 1),
        playerId: String(i + 1),
        playerName: name,
        rank: i + 1,
        groupNo: i < 2 ? 1 : 2,
        matchWins: 1,
        matchLosses: 0,
        qualified: i === 0,
      }),
    )
    const matches = [
      {
        id: 'm1',
        leftPlayerId: '1',
        rightPlayerId: '2',
        status: 0,
        matchRole: 0,
        roundNum: 1,
        matchIndex: 0,
      },
      {
        id: 'm2',
        leftPlayerId: '3',
        rightPlayerId: '4',
        status: 0,
        matchRole: 0,
        roundNum: 1,
        matchIndex: 1,
      },
    ]
    const groups = [1, 2].map((groupNo, i) => ({
      groupNo,
      players: players.slice(i * 2, i * 2 + 2),
      standings: players.slice(i * 2, i * 2 + 2),
      matches: [matches[i]],
    }))
    await p.route('**/*', (r) => {
      const path = new URL(r.request().url()).pathname
      if (path.startsWith('/api/')) {
        const event = {
          id: 'game',
          name: '春季高校羽毛球团体赛',
          location: '中心体育馆',
          participantType: 1,
          sportType: 0,
          status: 1,
          tournamentType: type,
          teamMatchTemplate: 1,
          isCreator: true,
          creatorId: uid,
          qualifiersPerGroup: 1,
        }
        const div = {
          ...event,
          divisionId: 'd',
          divisionName: '公开组',
          drawMode: type + 1,
          knockoutSlots: 2,
          status: 0,
          groupCount: 2,
        }
        const leaf = path.split('/').pop()
        let data =
          {
            me: { id: uid, nickname: '林老师', profileCompleted: true },
            created: [event],
            archived: [],
            favorites: [],
            game: event,
            divisions: [div],
            bracket: { players, matches },
            groups: { groups },
            'group-standings': { groups, qualifiersPerGroup: 1 },
            record: {
              matchId: 'm1',
              left: { name: players[0].name },
              right: { name: players[1].name },
              status: 1,
              gameScores: [{ leftScore: 21, rightScore: 17 }],
            },
            'team-lineup': {
              teamMatchTemplate: 1,
              items: ['left', 'right', 'void'].map((winnerSide, i) => ({
                winnerSide,
                itemCode: 'x' + i,
                itemName: ['男单', '女单', '混双'][i],
                childMatchId: 'x' + i,
                status: 2,
              })),
            },
            'password-login': { token: 'demo' },
            tournaments: { tournamentId: 'new' },
          }[leaf] || []
        if (leaf === 'tournaments') submitted = r.request().postDataJSON()
        return r.fulfill({ json: { code: 0, data } })
      }
      return r.fulfill({
        path: 'dist' + (path.includes('.') ? path : '/index.html'),
      })
    })
    const go = async (path) => {
      await p.goto('http://localhost/' + path)
      await p.waitForTimeout(150)
    }
    const shot = async (name) =>
      process.env.SCREENSHOT_DIR &&
      p.screenshot({
        path: '' + process.env.SCREENSHOT_DIR + '/phone-' + name + '.png',
      })

    const click = async (s) => p.locator(s).first().click()
    const next = () => click('.mobile-actions .primary-action')
    const eventPage = 'tournaments/game/'
    for (const width of [320, 360, 390, 430, 768, 844, 1366, 1920]) {
      await p.setViewportSize({ width, height: width === 844 ? 390 : 844 })
      await go('login')
      await p.locator('.auth-shell').waitFor()
      assert.equal(
        await p.evaluate(() => document.documentElement.scrollWidth),
        width,
      )
    }
    await p.setViewportSize({ width: 390, height: 844 })
    await go('login')
    await p.locator('[autocomplete=username]').fill('test')
    await p.locator('#password').fill('abc123')
    await click('form .primary-action')
    await p.waitForURL('**/lobby')
    await p.locator('tbody tr').first().waitFor()
    await shot('home')
    await click('.phone-tabs a')
    await p.locator('.tournament-basic-grid input').first().fill('示例建赛')
    await click('.access-options summary')
    await p.locator('input[placeholder="8–12 位数字"]').fill('98765432')
    await next()

    await next()

    await p
      .locator('[aria-label=粘贴选手名单]')
      .fill('甲\n乙\n丙\n丁\n戊\n己\n庚\n辛')
    await p.getByText('生成选手列表', { exact: true }).click()
    await next()

    await shot('confirm')
    await p.waitForTimeout(500)
    const key = 'eunomia.create.v1:u1'
    const draft = await p.evaluate((k) => localStorage.getItem(k), key)
    assert.ok(draft && !draft.includes('98765432'))
    uid = 'u2'
    await go('create')
    assert.equal(await p.locator('.draft-bar').count(), 0)
    uid = 'u1'
    await go('create')
    await click('.draft-bar button')
    await next()
    await next()
    await next()
    await next()
    assert.ok(submitted && !submitted.refereePassword)
    await p.waitForTimeout(850)
    assert.equal(await p.evaluate((k) => localStorage.getItem(k), key), null)
    await go('lobby')
    await click('.table-tournament-link')
    await p.waitForURL('**/tournaments/game')
    await p.locator('.overview-content').waitFor()
    await p.locator('.format-hero').waitFor()
    await shot('overview')
    await p.locator('.tournament-nav a').filter({ hasText: '赛程与排名' }).click()
    await p.waitForURL(/\/tournaments\/game\/schedule\?divisionId=d$/)
    await p.locator('.schedule-content').waitFor()
    await p.waitForTimeout(400)
    await shot('schedule')
    await p.getByText('排名', { exact: true }).first().click()
    await shot('rank')
    await p.getByText('完整榜', { exact: true }).first().click()
    await p.getByText('小组赛', { exact: true }).first().click()
    await click('.group-match-cards > *')
    await p.getByText('指定父场胜方', { exact: true }).click()
    await p.waitForTimeout(320)
    await shot('decision')
    await go('lobby')
    await p.locator('.collections button').filter({ hasText: '最近访问' }).click()
    assert.equal(await p.locator('tbody tr').filter({ hasText: '春季高校羽毛球团体赛' }).count(), 1)
    await p.locator('tbody tr .sport').first().click()
    await p.waitForURL('**/tournaments/game')
    await p.locator('.overview-content').waitFor()
    await go('lobby')
    await p.locator('.actions .text-action').first().click()
    await p.waitForURL(/\/tournaments\/game\/schedule$/)
    await p.locator('.schedule-content').waitFor()
    type = 0
    await go(eventPage + 'schedule')

    await p.getByText('查看完整对阵图').click()
    await p.getByText('全屏浏览').first().click()
    await p.getByText('退出全屏').first().click()
    await go(eventPage + 'draw-slots')
    await click('.draw-slot-btn')
    await shot('draw')
    await p.mouse.click(150, 150)
    assert.equal(await p.locator('.picking').count(), 0)
    await click('.draw-slot-btn')
    await p.locator('.palette-tile').filter({ hasText: '北方学院' }).click()
    assert.match(
      await p.locator('.draw-slot-btn').first().innerText(),
      /北方学院/,
    )
    type = 1
    await go(eventPage + 'group-assignments')
    await click('.group-member-name')
    await p
      .locator('[aria-label="交换选手"]')
      .first()
      .selectOption({ label: '东区大学' })
    assert.match(
      await p.locator('.group-member-name').first().innerText(),
      /东区大学/,
    )
    await go(eventPage + 'schedule')
    await p.route('**/groups', (r) => r.abort())
    await p.evaluate(() =>
      document.dispatchEvent(new Event('visibilitychange')),
    )
    await p.locator('.schedule-error').waitFor()
    assert.ok(await p.locator('.group-match-cards').first().isVisible())
    await p.unroute('**/groups')
    await click('.schedule-error button')
    await p.locator('.schedule-error').waitFor({ state: 'hidden' })
    await p.context().setOffline(true)
    await p.locator('.offline-alert').waitFor()
    await p.context().setOffline(false)
    type = 2
    await go(eventPage + 'schedule')
    await p.getByText('排名', { exact: true }).first().click()
    await p.getByText('完整榜', { exact: true }).first().click()
    await go('create')
    await p.locator('.tournament-basic-grid input').first().fill('分组测试')
    await p.locator('input[type=checkbox]').first().check({ force: true })
    await next()
    assert.equal(
      await p.locator('.division-players-label:visible').count(),
      Number(await p.locator('.create-layout').getAttribute('data-step')) === 3
        ? 1
        : 0,
    )
    await next()
    assert.equal(
      await p.locator('.division-players-label:visible').count(),
      Number(await p.locator('.create-layout').getAttribute('data-step')) === 3
        ? 1
        : 0,
    )
    for (const w of [320, 360, 390, 430, 768, 844, 1366, 1920]) {
      await p.setViewportSize({ width: w, height: w === 844 ? 390 : 800 })
      for (const [path, t] of [
        ['lobby', 1],
        ['create', 1],
        [eventPage + 'schedule', 1],
        [eventPage + 'schedule', 0],
        [eventPage + 'draw-slots', 0],
        [eventPage + 'group-assignments', 1],
      ]) {
        type = t
        await p.goto('http://localhost/' + path)
        await p.locator('main').waitFor()
        await p.waitForTimeout(150)
        const width = await p.evaluate(
          () => document.documentElement.scrollWidth,
        )
        if (width > w || !(await p.locator('body').innerText()).length)
          assert.fail([w, width, path, t].join(' '))
        if (
          t === 0 &&
          w >= 600 &&
          path.endsWith('schedule') &&
          !(await p.locator('.bracket-viewport').first().isVisible())
        )
          assert.fail('no bracket ' + w)
      }
      console.log(w)
    }
    assert.deepEqual(errors, [])
    console.log('done', errors)
  } finally {
    await b.close()
  }
})().catch((e) => {
  console.error(e)
  process.exitCode = 1
})
