// 构建后运行 node scripts/test-overview.cjs。全部接口与静态资源均由本地路由拦截。
// 可通过 PLAYWRIGHT_PATH 指定 playwright，通过 SCREENSHOT_DIR 保存脱敏截图。
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const assert = require('node:assert/strict')
const { mkdirSync } = require('node:fs')
const { join } = require('node:path')

const sampleNames = ['林一凡','许辰','周明','沈安','徐阳','韩松','宋远','方宇','陈越','唐琳','苏禾','叶清']
function makeDivisionData(prefix, size = 8) {
  const players = Array.from({ length: size }, (_, index) => ({
    id: `${prefix}p${index + 1}`,
    name: prefix === '公开' ? sampleNames[index] : `${prefix}组选手 ${index + 1}`,
  }))
  const groups = Array.from({ length: size / 4 }, (_, i) => i + 1).map((groupNo) => {
    const groupPlayers = players.slice((groupNo - 1) * 4, groupNo * 4)
    const roundPairs = [
      [[0, 1], [2, 3]],
      [[0, 2], [1, 3]],
      [[0, 3], [1, 2]],
    ]
    const matches = roundPairs.flatMap((pairs, roundIndex) => pairs.map(([left, right], matchIndex) => ({
      id: `${prefix}-g${groupNo}-m${roundIndex * 2 + matchIndex + 1}`,
      leftPlayerId: groupPlayers[left].id,
      rightPlayerId: groupPlayers[right].id,
      status: 0,
      roundNum: roundIndex + 1,
      matchIndex,
    })))
    return { groupNo, players: groupPlayers, matches }
  })
  return { players, groups }
}

const divisionData = {
  d1: makeDivisionData('公开'),
  d2: makeDivisionData('女子'),
}

;(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined })
  const screenshotDir = process.env.SCREENSHOT_DIR
  if (screenshotDir) mkdirSync(screenshotDir, { recursive: true })
  try {
    const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
    page.setDefaultTimeout(6000)
    const errors = []
    page.on('pageerror', (error) => {
      errors.push(error.message)
      console.log('ERROR', error.message)
    })
    await page.context().addInitScript(() => {
      localStorage.setItem('scoring_admin_token', 'overview-isolated-test')
      localStorage.setItem('scoring_admin_theme', 'court')
    })

    let multiDivision = false
    let thirdPlace = false
    let canManage = true
    let isAdminOnly = false
    let archived = false
    let failGroups = false
    let failReferees = false
    let delayedDivision = ''
    let longNames = false
    let refereeRequests = 0
    let failDivisions = false
    let failBracket = false
    let unknownDivision = false
    let knockout = false
    let entrySize = 1
    let participantType = 0
    let sportType = 0
    const live = { matches: [], finishedMatchIds: [], knockoutFixtures: [] }
    function livePayload(id) {
      const fixtures = divisionData[id].groups.flatMap(group => {
        const names = new Map(group.players.map(player => [player.id, player.name]))
        return group.matches.map(m => ({
          matchId: m.id, stageType: 0, groupNo: group.groupNo, roundNum: m.roundNum, matchRole: 0,
          leftName: names.get(m.leftPlayerId), rightName: names.get(m.rightPlayerId),
          finished: live.finishedMatchIds.includes(m.id),
        }))
      })
      return {
        serverTime: '2026-12-19 14:32:10', matches: live.matches,
        fixtures: fixtures.concat(live.knockoutFixtures), knockoutGenerated: !!live.knockoutFixtures.length,
      }
    }
    let liveError = 0
    const paths = []
    const divisions = () => multiDivision
      ? [divisionFor('d1', '公开组'), divisionFor('d2', '女子组')]
      : [divisionFor('d1', '公开组')]

    const detailFor = () => ({
      id: 'game',
      name: sportType === 1 ? '春季排球联赛' : '春季羽毛球公开赛',
      location: '大学体育馆',
      participantType,
      sportType,
      divisions: unknownDivision ? [] : divisions(),
      status: 1,
      tournamentType: 1,
      knockoutSlots: 4,
      qualifiersPerGroup: 2,
      groupCount: 2,
      bestOf: 3,
      gamesToWin: 2,
      pointsToWin: 21,
      enableDeuce: true,
      capPoint: 30,
      thirdPlaceEnabled: thirdPlace,
      knockoutGenerated: false,
      creator: canManage && !isAdminOnly,
      canManageReferees: canManage,
      refereeRole: canManage ? 'ADMIN' : null,
      archived,
    })
    const divisionFor = (id, name) => ({
      tournamentType: knockout ? 0 : 1,
      knockoutGenerated: knockout || failBracket,
      knockoutSlots: 4, qualifiersPerGroup: 2, status: 1,
      thirdPlaceEnabled: id === 'd2' || thirdPlace,
      entryPlayerCount: entrySize,
      bestOf: 3, gamesToWin: 2, pointsToWin: 21, enableDeuce: true, capPoint: 30,
      divisionId: id,
      name,
      playerCount: divisionData[id].players.length,
    })
    const groupPayload = (id) => {
      const source = divisionData[id]
      const players = longNames
        ? source.players.map((player, index) => index === 0 ? { ...player, name: '用于验证窄屏长姓名自动换行的模拟参赛选手甲乙丙丁戊己' } : player)
        : source.players
      const ids = new Map(players.map((player) => [player.id, player]))
      const groups = source.groups.map((group) => ({
        ...group,
        players: group.players.map((player) => ids.get(player.id)),
        matches: group.matches.map((match) => ({ ...match })),
      }))
      const extra = id === 'd2' ? {
        roundRuleEnabled: true,
        roundRules: [
          { stageType: 0, roundNum: 0, bestOf: 1, gamesToWin: 1, pointsToWin: 15 },
          { stageType: 1, roundNum: 1, bestOf: 3, gamesToWin: 2, pointsToWin: 21 },
          { stageType: 1, roundNum: 2, bestOf: 3, gamesToWin: 2, pointsToWin: 21 },
        ],
        thirdPlaceEnabled: true, thirdPlaceBestOf: 1, thirdPlaceGamesToWin: 1, thirdPlacePointsToWin: 11,
      } : {}
      return { knockoutSlots: 4, qualifiersPerGroup: 2, ...extra, groups }
    }
    const standingsPayload = (id) => ({
      qualifiersPerGroup: 2,
      allGroupMatchesFinished: false,
      hasUnresolvedTie: false,
      groups: divisionData[id].groups.map((group) => ({
        groupNo: group.groupNo,
        standings: group.players.map((player, index) => ({
          playerId: player.id,
          playerName: player.name,
          rank: index + 1,
          matchWins: 0,
          matchLosses: 0,
        })),
      })),
    })

    await page.route('**/*', async (route) => {
      const request = route.request()
      const url = new URL(request.url())
      const path = url.pathname
      paths.push(path)
      const fulfill = (data, status = 200) => route.fulfill({
        status,
        contentType: 'application/json',
        body: JSON.stringify(status === 200 ? { code: 0, data } : { code: status, message: String(data) }),
      })

      if (path === '/api/v1/users/me') {
        return fulfill({ id: 'demo-user', nickname: '测试管理员', profileCompleted: true })
      }
      if (path === '/api/v1/tournaments/game') return fulfill(detailFor())
      if (path === '/api/v1/tournaments/game/divisions') {
        return failDivisions ? fulfill('组别列表加载失败', 500) : fulfill(divisions())
      }
      const divisionEndpoint = path.match(/^\/api\/v1\/tournaments\/game\/divisions\/([^/]+)\/(groups|group-standings|bracket|live)$/)
      if (divisionEndpoint) {
        const id = decodeURIComponent(divisionEndpoint[1])
        const resource = divisionEndpoint[2]
        if (!divisionData[id]) return fulfill('未知模拟组别', 404)
        if (resource === 'live') return liveError ? fulfill('现场接口异常', liveError) : fulfill(livePayload(id))
        if (resource === 'groups') {
          if (delayedDivision === id) await new Promise((resolve) => setTimeout(resolve, 280))
          if (failGroups) return fulfill('模拟分组加载失败', 500)
          return fulfill(groupPayload(id))
        }
        if (resource === 'group-standings') return fulfill(standingsPayload(id))
        if (failBracket) return fulfill('淘汰赛加载失败', 500)
        if (knockout) {
          const players = divisionData[id].players.slice(0, 3)
          const [a, b, c] = players.map(p => p.id)
          return fulfill({ players, matches: [
            { id: 'bye', leftPlayerId: a, rightPlayerId: null, winnerId: a, status: 2, roundNum: 1 },
            { id: 'play', leftPlayerId: b, rightPlayerId: c, status: 0, roundNum: 1 },
            { id: 'final', leftPlayerId: a, rightPlayerId: null, status: 0, roundNum: 2 },
          ] })
        }
        return fulfill({ players: divisionData[id].players, matches: [], knockoutSlots: 4, knockoutGenerated: false })
      }
      if (path === '/api/v1/tournaments/game/groups') {
        if (failGroups) return fulfill('模拟分组加载失败', 500)
        return fulfill(groupPayload('d1'))
      }
      if (path === '/api/v1/tournaments/game/group-standings') return fulfill(standingsPayload('d1'))
      if (path === '/api/v1/tournaments/game/bracket') {
        return fulfill({ players: divisionData.d1.players, matches: [], knockoutSlots: 4, knockoutGenerated: false })
      }
      if (path === '/api/v1/tournaments/game/referees') {
        refereeRequests += 1
        if (failReferees) return fulfill('模拟裁判授权加载失败', 500)
        return fulfill([{ id: 'r1' }, { id: 'r2' }, { id: 'r3' }])
      }
      if (path === '/api/v1/tournaments/game/divisions/d1/ranking-config' || path === '/api/v1/tournaments/game/ranking-config') {
        return fulfill({ template: 'BWF_BADMINTON', priorities: [], locked: false, canUpdate: false })
      }
      if (path.startsWith('/api/')) return fulfill('未配置的模拟接口', 404)
      return route.fulfill({ path: 'dist' + (path.includes('.') ? path : '/index.html') })
    })

    const go = async (path) => {
      await page.goto('http://localhost/' + path)
      await page.locator('.overview-content').waitFor()
      await page.locator('.format-hero').waitFor()
      await page.waitForFunction(() => !document.querySelector('.group-loading'))
      await page.waitForTimeout(60)
    }
    const clickDivision = async (name) => {
      await page.locator('.overview-division-button').filter({ hasText: name }).click()
    }
    const assertNoOverflow = async (width) => {
      const actual = await page.evaluate(() => document.documentElement.scrollWidth)
      assert.ok(actual <= width, `横向溢出：viewport=${width}, scrollWidth=${actual}`)
      for (const selector of ['.account-area', '.overview-meta', '.tournament-nav', '.format-hero', '.overview-side', '.overview-primary-action']) {
        const box = await page.locator(selector).first().boundingBox()
        if (!box) continue
        assert.ok(box.x >= -1 && box.x + box.width <= width + 1, `元素超出视口：${selector} @ ${width}`)
      }
    }
    const screenshot = async (name) => {
      if (screenshotDir) await page.screenshot({ path: join(screenshotDir, name + '.png'), fullPage: name !== 'live-detail' })
    }
    const assertCoreOverview = async () => {
      const hero = await page.locator('.format-hero').innerText()
      assert.match(hero, /2\s*组\s*×\s*4\s*人/)
      assert.match(hero, /每组前\s*2\s*名/)
      assert.match(hero, /预计\s*4\s*人晋级/)
      assert.match(hero, /预计\s*3\s*场/)
      assert.equal(await page.locator('.overview-group-card').count(), 2)
      assert.equal(await page.locator('.overview-match-row').count(), 4)
      assert.equal(await page.locator('.overview-divisions').count(), 0)
      const checks = await page.locator('.check-list').innerText()
      assert.match(checks, /8\s*人/)
      assert.match(checks, /12\s*场/)
      assert.match(checks, /3\s*人/)
      assert.match(await page.locator('.completion-summary').innerText(), /已完赛\s*0\s*场/)
      assert.equal(await page.getByText('进入现场看板', { exact: true }).count(), 0)
      assert.equal(await page.locator('.court-net').getAttribute('x1'), '160')
      assert.equal(await page.locator('.court-net').getAttribute('x2'), '160')
      assert.match(await page.locator('.rule-list').innerText(), /三局两胜/)
      assert.match(await page.locator('.rule-list').innerText(), /21\s*分制/)
      assert.ok(await page.locator('.overview-primary-action').isVisible())
    }

    for (const [width, height] of [[1920, 1080], [1440, 900], [1366, 768], [390, 844], [360, 844]]) {
      await page.setViewportSize({ width, height })
      await go('tournaments/game')
      await assertCoreOverview()
      await assertNoOverflow(width)
      const heroBox = await page.locator('.format-hero').boundingBox()
      if (width > 780) assert.ok(heroBox.height >= 100 && heroBox.height <= 130, `桌面赛制条高度异常：${width}×${height}，${heroBox.height}`)
      const actionBox = await page.locator('.overview-primary-action').boundingBox()
      assert.ok(actionBox.y >= 0 && actionBox.y + actionBox.height <= height, `主操作不在首屏：${width}×${height}，${JSON.stringify(actionBox)}`)
      await screenshot(`overview-${width}x${height}`)
      console.log('overview', width, height)
    }

    thirdPlace = true
    await page.setViewportSize({ width: 1440, height: 900 })
    await go('tournaments/game')
    assert.match(await page.locator('.format-hero').innerText(), /预计\s*4\s*场/)
    assert.match(await page.locator('.format-hero').innerText(), /季军赛/)
    thirdPlace = false

    multiDivision = true
    await go('tournaments/game?divisionId=d2')
    assert.equal(await page.locator('.overview-division-button').count(), 2)
    assert.match(await page.locator('.overview-groups').innerText(), /女子组选手 1/)
    assert.equal(await page.locator('.overview-division-button[aria-pressed="true"]').innerText(), '女子组')

    delayedDivision = 'd1'
    await clickDivision('公开组')
    await page.waitForURL('**/tournaments/game?divisionId=d1')
    await clickDivision('女子组')
    await page.waitForURL('**/tournaments/game?divisionId=d2')
    await page.waitForFunction(() => !document.querySelector('.group-loading'))
    await page.waitForTimeout(360)
    assert.match(await page.locator('.overview-groups').innerText(), /女子组选手 1/)
    assert.doesNotMatch(await page.locator('.overview-groups').innerText(), /林一凡/)
    assert.equal(await page.locator('.overview-division-button[aria-pressed="true"]').innerText(), '女子组')
    delayedDivision = ''

    await go('tournaments/game?divisionId=missing')
    assert.equal(await page.locator('.overview-division-button[aria-pressed="true"]').innerText(), '公开组')
    assert.match(await page.locator('.overview-groups').innerText(), /林一凡/)

    canManage = false
    multiDivision = false
    const requestsBeforeDenied = refereeRequests
    await go('tournaments/game')
    assert.equal(await page.locator('.referee-check').count(), 0)
    assert.equal(refereeRequests, requestsBeforeDenied, '无裁判管理权限时不应请求授权名单')
    assert.match(await page.locator('.overview-meta').innerText(), /赛事访客/)

    await page.locator('.tournament-nav a').filter({ hasText: '赛程与排名' }).click()
    await page.waitForURL('**/tournaments/game/schedule?divisionId=d1')
    await page.locator('.schedule-content').waitFor()
    await page.locator('.tournament-nav a').filter({ hasText: '赛事管理' }).click()
    await page.locator('.manage-panel').waitFor()
    assert.match(page.url(), /view=manage/)
    await page.locator('.tournament-nav a').filter({ hasText: '赛程与排名' }).click()
    await page.locator('.manage-panel').waitFor({ state: 'hidden' })
    await page.goBack()
    await page.locator('.manage-panel').waitFor()
    await page.goBack()
    await page.locator('.manage-panel').waitFor({ state: 'hidden' })
    await page.goto('http://localhost/tournaments/game/schedule?view=manage&divisionId=d1')
    await page.locator('.manage-panel').waitFor()
    await page.locator('.back-btn').click()
    await page.locator('.overview-content').waitFor()
    assert.match(page.url(), /\/tournaments\/game\?divisionId=d1$/)

    failGroups = true
    await go('tournaments/game')
    const groupFailure = page.locator('.overview-error').filter({ hasText: '模拟分组加载失败' })
    await groupFailure.waitFor()
    assert.match(await page.locator('.schedule-check').innerText(), /暂未加载/)
    assert.doesNotMatch(await page.locator('.schedule-check').innerText(), /0\s*场/)
    failGroups = false
    await groupFailure.getByRole('button', { name: '重试' }).click()
    await page.locator('.overview-group-card').first().waitFor()
    assert.match(await page.locator('.schedule-check').innerText(), /12\s*场/)

    canManage = true
    failReferees = true
    await go('tournaments/game')
    await page.locator('.referee-check .check-retry').waitFor()
    assert.doesNotMatch(await page.locator('.referee-check').innerText(), /0\s*人/)
    failReferees = false
    await page.locator('.referee-check .check-retry').click()
    await page.waitForFunction(() => document.querySelector('.referee-check')?.innerText.includes('3 人'))

    archived = true
    const requestsBeforeArchived = refereeRequests
    await go('tournaments/game')
    await page.locator('.archived-banner').waitFor()
    assert.equal(await page.locator('.referee-check').count(), 0)
    assert.equal(refereeRequests, requestsBeforeArchived, '归档赛事不应请求裁判授权名单')
    archived = false

    longNames = true
    await page.setViewportSize({ width: 360, height: 844 })
    await go('tournaments/game')
    await assertNoOverflow(360)
    await screenshot('overview-360-long-name')
    longNames = false

    await page.setViewportSize({ width: 1440, height: 900 })
    multiDivision = failDivisions = true
    await go('tournaments/game?divisionId=d2')
    assert.match(await page.locator('.overview-groups').innerText(), /女子组选手/)
    assert.match(await page.locator('.overview-primary-action').getAttribute('href'), /divisionId=d2/)
    const rules = await page.locator('.rule-list').innerText()
    assert.match(rules, /小组赛\s*一局定胜负 · 15 分制/)
    assert.match(rules, /季军赛\s*一局定胜负 · 11 分制/)
    assert.match(rules, /三局两胜 · 21 分制/)
    await screenshot('rules')
    await page.locator('.overview-primary-action').click()
    await page.locator('.division-pill.active').waitFor()
    assert.match(await page.locator('.division-pill.active').innerText(), /女子组/)
    assert.ok(paths.includes('/api/v1/tournaments/game/divisions/d2/group-standings'))
    unknownDivision = true
    paths.length = 0
    await page.goto('http://localhost/tournaments/game?divisionId=d2')
    await page.locator('.overview-error').waitFor()
    assert.equal(paths.some(path => path.endsWith('/groups')), false)
    assert.equal(await page.locator('.format-hero').count(), 0)
    await page.goto('http://localhost/tournaments/game/schedule?divisionId=d2&view=manage')
    await page.locator('.schedule-error').waitFor()
    assert.equal(await page.locator('.manage-panel').count(), 0)
    assert.equal(paths.some(path => /\/(groups|group-standings|bracket)$/.test(path)), false)
    unknownDivision = false
    await page.locator('.schedule-error button').click()
    await page.locator('.division-pill.active').filter({ hasText:'女子组' }).waitFor()
    await page.goto('http://localhost/tournaments/game/schedule?divisionId=invalid')
    await page.waitForURL('**/tournaments/game/schedule?divisionId=d1')
    await page.waitForFunction(() => !document.querySelector('.schedule-error') && !document.querySelector('.topbar-right button')?.disabled)
    assert.ok(paths.includes('/api/v1/tournaments/game/divisions/d1/groups'))
    unknownDivision = multiDivision = failDivisions = false
    entrySize = 2
    await go('tournaments/game')
    assert.match(await page.locator('.overview-meta').innerText(), /羽毛球双打\s*8 对/)
    entrySize = null
    await go('tournaments/game')
    assert.doesNotMatch(await page.locator('.overview-meta').innerText(), /单打|双打/)
    entrySize = 1
    knockout = true
    await go('tournaments/game')
    assert.equal(await page.locator('.overview-match-row').count(), 1)
    assert.match(await page.locator('.bye-list').innerText(), /林一凡/)
    assert.match(await page.locator('.completion-summary').innerText(), /已完赛 0 场\s*共 2 场/)
    await screenshot('bye')
    failBracket = true
    await go('tournaments/game')
    assert.doesNotMatch(await page.locator('.format-hero').innerText(), /已完赛 0|预计 3/)
    knockout = false
    await go('tournaments/game')
    assert.doesNotMatch(await page.locator('.format-hero').innerText(), /预计 3 场/)
    assert.equal(await page.locator('.completion-summary').count(), 0)
    failBracket = false

    const match = (index, leftScore, rightScore, refereeName, extra = {}) => ({
      matchId: divisionData.d1.groups[Math.floor(index / 6)].matches[index % 6].id,
      currentGameNo: 1, leftGameWins: 0, rightGameWins: 0,
      hasScored: true, locked: true, matchEnded: false, serveSide: index % 2 ? 'right' : 'left',
      leftScore, rightScore, refereeName, lastEventAt: '2026-12-19T14:32:08', ...extra,
    })
    const showBoard = async () => {
      await page.goto('http://localhost/tournaments/game?divisionId=d1&view=live')
      await page.locator('.board-strip').waitFor()
    }
    live.matches = [
      match(2, 18, 16, '陈晨', { currentGameNo: 2, leftGameWins: 1 }),
      match(8, 12, 14, '李可', { serveSide: 'right' }),
      match(3, 9, 7, null, { locked: false }),
      match(9, null, null, '王悦', { hasScored: false, serveSide: null }),
    ]
    live.finishedMatchIds = [0, 1, 6, 7].map(i => match(i).matchId)
    paths.length = 0
    await showBoard()
    assert.equal(paths.some(path => /\/(groups|bracket|referees)$/.test(path)), false)
    assert.equal(await page.locator('.live-card').count(), 2)
    assert.equal(await page.locator('.issue').count(), 1)
    assert.equal(await page.locator('.claimed').count(), 1)
    assert.match(await page.locator('.overall').innerText(), /4\s*\/ 12/)
    await screenshot('live-two')
    await page.locator('.live-card').first().click()
    await page.locator('dialog[open]').waitFor()
    assert.match(await page.locator('dialog').innerText(), /陈晨/)
    await screenshot('live-detail')
    await page.keyboard.press('Escape')
    live.matches[0].leftScore = 19
    await page.waitForFunction(() => document.querySelector('.points b').textContent === '19')
    Object.assign(live.matches[0], { leftScore: 0, rightScore: 0 })
    Object.assign(live.matches[2], { matchEnded: true })
    await page.locator('.sync').click()
    await page.getByText('比赛待结算').waitFor()
    assert.match(await page.locator('.points').first().innerText(), /0\s*:\s*0/)
    liveError = 500
    await page.locator('.sync').click()
    await page.locator('.sync-error').waitFor()
    assert.equal(await page.locator('.live-card').count(), 2)
    liveError = 403
    await page.locator('.sync-error button').click()
    await page.locator('.live-card').first().waitFor({ state:'detached' })
    liveError = 0
    divisionData.d1 = makeDivisionData('公开', 12)
    live.finishedMatchIds = []
    live.matches = [0,1,6,7,12,13].map((index,i) => match(index, [18,12,9,16,20,8][i],
      [16,14,7,18,19,11][i], ['陈晨','李可','何平','赵安','王悦','李凡'][i]))
    await showBoard()
    for (const [width,height] of [[1920,1080],[1440,900],[1366,768],[390,844],[360,844]]) {
      await page.setViewportSize({ width, height })
      assert.equal(await page.locator('.live-card').count(), 6)
      assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
      const cards = await page.locator('.live-card').evaluateAll(els => els.map(el => el.getBoundingClientRect()))
      if (width >= 1366) assert.ok(cards[5].bottom <= height)
      await screenshot('live-six-' + width)
    }
    const longPlayer = '羽毛球协会公开组第一号长姓名测试选手'
    const firstPlayer = divisionData.d1.players[0]
    firstPlayer.name = longPlayer
    await page.locator('.sync').click()
    await page.locator('.live-card .name').filter({ hasText:longPlayer }).waitFor()
    const regions = await page.locator('.live-card').first().locator('.score-line > *')
      .evaluateAll(els => els.map(el => el.getBoundingClientRect()))
    assert.ok(regions[0].right <= regions[1].left && regions[1].right <= regions[2].left)
    await page.locator('.live-card').first().click()
    assert.ok((await page.locator('dialog').innerText()).includes(longPlayer))
    await page.keyboard.press('Escape')
    firstPlayer.name = sampleNames[0]
    live.matches = []
    live.finishedMatchIds = [match(0).matchId]
    await page.locator('.sync').click()
    await page.locator('.no-games').waitFor()
    assert.match(await page.locator('.overall').innerText(), /1\s*\/ 18/)
    await page.setViewportSize({ width:1440, height:900 })
    divisionData.d1 = makeDivisionData('公开')
    live.finishedMatchIds = Array.from({ length:12 }, (_, i) => match(i).matchId)
    await showBoard()
    await page.getByText('等待生成淘汰赛对阵').waitFor()
    live.knockoutFixtures = [
      { matchId:'semi1', stageType:1, roundNum:1, leftName:'林一凡', rightName:'宋远', finished:true },
      { matchId:'semi2', stageType:1, roundNum:1, leftName:'周明', rightName:'徐阳', finished:true },
      { matchId:'final', stageType:1, roundNum:2, leftName:'林一凡', rightName:'徐阳', finished:false },
    ]
    live.matches = [{ ...match(0, 5, 3, '陈晨'), matchId:'final' }]
    await page.locator('.sync').click()
    await page.locator('.live-card').waitFor()
    assert.match(await page.locator('.overall').innerText(), /淘汰赛[\s\S]*2\s*\/ 3/)
    assert.match(await page.locator('.live-card').innerText(), /林一凡[\s\S]*徐阳/)
    await screenshot('live-final')
    paths.length = 0
    participantType = 1
    isAdminOnly = true
    const teams = ['青松队','明远队','南风队','星海队','飞羽队','白鹭队','长风队','紫金队']
    divisionData.d1.players.forEach((player,i) => { player.name = teams[i] })
    Object.assign(divisionData.d1.groups[0].matches[0], { status:2, leftGameWins:3, rightGameWins:1, scoreDisplay:'3:1', winnerId:divisionData.d1.players[0].id })
    await go('tournaments/game')
    await page.getByRole('link', {name:'现场看板'}).click()
    await page.locator('.mode-note').waitFor()
    assert.match(await page.locator('.overview-meta').innerText(), /赛务管理员/)
    assert.match(await page.locator('.overall').innerText(), /1\s*\/ 12/)
    assert.match(await page.locator('.live-card').innerText(), /青松队[\s\S]*3 : 1[\s\S]*明远队/)
    assert.equal(await page.locator('.attention').count(), 0)
    await screenshot('live-team')
    await page.locator('.live-card').click()
    await page.locator('dialog[open]').waitFor()
    assert.match(await page.locator('dialog').innerText(), /胜方[\s\S]*青松队/)
    await page.keyboard.press('Escape')
    await page.getByRole('link', {name:'赛程与排名', exact:true}).click()
    await page.locator('.schedule-content').waitFor()
    await page.getByRole('link', {name:'现场看板'}).click()
    await page.locator('.mode-note').waitFor()
    sportType = 1
    await page.setViewportSize({width:360,height:844})
    await showBoard()
    assert.match(await page.locator('.mode-note').innerText(), /排球/)
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth))
    await screenshot('live-volleyball')
    sportType = participantType = 0
    entrySize = 2
    await showBoard()
    assert.match(await page.locator('.mode-note').innerText(), /双打/)
    assert.equal(paths.some(path => path.endsWith('/live')), false)
    entrySize = 1
    isAdminOnly = false
    canManage = false
    paths.length = 0
    await page.goto('http://localhost/tournaments/game?view=live')
    await page.locator('.live-access').waitFor()
    assert.match(await page.locator('.live-access').innerText(), /口令/)
    assert.match(await page.locator('.live-access .primary-action').getAttribute('href'), /view=manage/)
    assert.equal(await page.locator('.live-board').count(), 0)
    assert.equal(paths.some(path => path.endsWith('/live')), false)
    assert.deepEqual(errors, [])
    console.log('done', errors)
  } finally {
    await browser.close()
  }
})().catch((error) => {
  console.error(error)
  process.exitCode = 1
})
