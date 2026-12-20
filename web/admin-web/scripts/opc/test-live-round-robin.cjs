// OPC-R3-001 回归：纯循环赛现场看板标签不应被 fixtures.stageType=1 误导为淘汰赛/半决赛/决赛。
// 完全拦截 API，不访问任何真实服务。构建目录由 DIST_DIR 指定，保证使用本轮独立构建。
// 运行：node scripts/opc/test-live-round-robin.cjs
// 环境：PLAYWRIGHT_PATH 指向本机 playwright；CHROMIUM_PATH 指向本机 chrome；DIST_DIR 指向构建产物；SCREENSHOT_DIR 可选。
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')

const distDir = process.env.DIST_DIR
  ? path.resolve(process.env.DIST_DIR)
  : path.resolve('dist')
const screenshotDir = process.env.SCREENSHOT_DIR ? path.resolve(process.env.SCREENSHOT_DIR) : ''
if (!fs.existsSync(path.join(distDir, 'index.html'))) {
  throw new Error(`构建目录不合法（缺少 index.html）：${distDir}`)
}

// ---- 纯循环赛 12 人 11 轮 66 场：忠实复现 live fixtures[].stageType=1 的既有契约 ----
const rrNames = Array.from({ length: 12 }, (_, i) => `循环选手${String(i + 1).padStart(2, '0')}`)
function rrPairs(n) {
  const pairs = []
  for (let r = 1; r <= n - 1; r += 1) {
    for (let i = 0; i < n / 2; i += 1) {
      pairs.push({ round: r, i, a: (i + r) % n, b: (n - 1 - i + r) % n })
    }
  }
  return pairs
}
const pairs = rrPairs(12)
const rrFixtures = pairs.map(p => ({
  matchId: `rr-r${p.round}-${p.i}`, stageType: 1, groupNo: null, roundNum: p.round, matchRole: 0,
  leftName: rrNames[p.a], rightName: rrNames[p.b], finished: false,
}))
const mkMatch = (matchId, leftScore, rightScore, refereeName) => ({
  matchId, hasScored: true, matchEnded: false, locked: true, refereeName,
  currentGameNo: 1, leftScore, rightScore, leftGameWins: 0, rightGameWins: 0,
  serveSide: 'left', lastEventAt: '2026-12-19T15:00:00',
})
const f1 = rrFixtures.find(f => f.matchId === 'rr-r1-0')
const f10 = rrFixtures.find(f => f.matchId === 'rr-r10-0')
const f11 = rrFixtures.find(f => f.matchId === 'rr-r11-0')

// 可变现场数据：按 divisionId 提供，测试内 mutate 后用 .sync 触发重取。
const rrLive = { serverTime: '2026-12-19T15:00:00', knockoutGenerated: false, fixtures: rrFixtures, matches: [
  mkMatch(f1.matchId, 6, 4, '循环裁判甲'),
  mkMatch(f10.matchId, 15, 13, '循环裁判乙'),
  mkMatch(f11.matchId, 18, 12, '循环裁判丙'),
] }

// 仅赛程展示模式的纯循环赛：groups 端点 + stageType=0（现场看板 scheduleFixtures 固定传 0）。
const rrPlayers = rrNames.map((name, i) => ({ id: `rrp${i}`, name }))
const rrSchedMatches = pairs.map(p => ({
  id: `sr-${p.round}-${p.i}`, leftPlayerId: `rrp${p.a}`, rightPlayerId: `rrp${p.b}`,
  status: 0, roundNum: p.round, matchRole: 0, leftGameWins: null, rightGameWins: null, winnerId: null,
}))
const rrschedGroups = { knockoutGenerated: false, groups: [{ groupNo: 1, players: rrPlayers, matches: rrSchedMatches }] }

// 纯淘汰赛（tournamentType=0）：半决赛、决赛、季军赛。
const koFixtures = [
  { matchId: 'ko-s1', stageType: 1, groupNo: null, roundNum: 1, matchRole: 0, leftName: '淘汰甲', rightName: '淘汰乙', finished: false },
  { matchId: 'ko-s2', stageType: 1, groupNo: null, roundNum: 1, matchRole: 0, leftName: '淘汰丙', rightName: '淘汰丁', finished: false },
  { matchId: 'ko-f', stageType: 1, groupNo: null, roundNum: 2, matchRole: 0, leftName: '淘汰甲', rightName: '淘汰丙', finished: false },
  { matchId: 'ko-t', stageType: 1, groupNo: null, roundNum: 2, matchRole: 1, leftName: '淘汰乙', rightName: '淘汰丁', finished: false },
]
const koLive = { serverTime: '2026-12-19T15:00:00', knockoutGenerated: true, fixtures: koFixtures, matches: [
  mkMatch('ko-s1', 11, 8, '淘汰裁判'),
] }

// 小组循环后淘汰赛（tournamentType=1）。
const mixLive = { serverTime: '2026-12-19T15:00:00', knockoutGenerated: false, fixtures: [
  { matchId: 'mix-a1', stageType: 0, groupNo: 1, roundNum: 1, matchRole: 0, leftName: 'A甲', rightName: 'A乙', finished: false },
  { matchId: 'mix-b1', stageType: 0, groupNo: 2, roundNum: 1, matchRole: 0, leftName: 'B甲', rightName: 'B乙', finished: false },
], matches: [ mkMatch('mix-a1', 5, 2, '混裁甲') ] }
function mixKnockoutData() {
  mixLive.knockoutGenerated = true
  mixLive.fixtures = [
    { matchId: 'mix-a1', stageType: 0, groupNo: 1, roundNum: 1, matchRole: 0, leftName: 'A甲', rightName: 'A乙', finished: true },
    { matchId: 'mix-b1', stageType: 0, groupNo: 2, roundNum: 1, matchRole: 0, leftName: 'B甲', rightName: 'B乙', finished: true },
    { matchId: 'mix-s1', stageType: 1, groupNo: null, roundNum: 1, matchRole: 0, leftName: 'A甲', rightName: 'B甲', finished: true },
    { matchId: 'mix-s2', stageType: 1, groupNo: null, roundNum: 1, matchRole: 0, leftName: 'A乙', rightName: 'B乙', finished: true },
    { matchId: 'mix-f', stageType: 1, groupNo: null, roundNum: 2, matchRole: 0, leftName: 'A甲', rightName: 'A乙', finished: false },
  ]
  mixLive.matches = [ mkMatch('mix-f', 9, 7, '混裁乙') ]
}

const liveData = { rr: rrLive, ko: koLive, mix: mixLive }

const divisions = [
  { divisionId: 'rr', name: '循环赛', tournamentType: 2, participantType: 0, entryPlayerCount: 1, status: 1, playerCount: 12 },
  { divisionId: 'rrsched', name: '循环赛程', tournamentType: 2, participantType: 0, entryPlayerCount: 2, status: 1, playerCount: 12 },
  { divisionId: 'ko', name: '淘汰赛', tournamentType: 0, participantType: 0, entryPlayerCount: 1, status: 1, playerCount: 4 },
  { divisionId: 'mix', name: '小组淘汰', tournamentType: 1, participantType: 0, entryPlayerCount: 1, status: 1, playerCount: 8 },
]
const tournamentDetail = {
  id: 'game', name: 'OPC 回归测试赛事', location: '体育馆', sportType: 0, participantType: 0,
  status: 1, creator: true, canManageReferees: true, refereeRole: 'ADMIN', archived: false,
  divisions,
}

;(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined, headless: true })
  if (screenshotDir) fs.mkdirSync(screenshotDir, { recursive: true })
  try {
    const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
    page.setDefaultTimeout(7000)
    const pageErrors = []
    const consoleErrors = []
    page.on('pageerror', e => pageErrors.push(e.message))
    page.on('console', m => { if (m.type() === 'error') consoleErrors.push(m.text()) })
    await page.context().addInitScript(() => {
      localStorage.setItem('scoring_admin_token', 'opc-rr-regression')
      localStorage.setItem('scoring_admin_theme', 'court')
    })

    await page.route('**/*', async route => {
      const url = new URL(route.request().url())
      const p = url.pathname
      const fulfill = (data, status = 200) => route.fulfill({
        status, contentType: 'application/json',
        body: JSON.stringify(status === 200 ? { code: 0, data } : { code: status, message: String(data) }),
      })
      if (p === '/api/v1/users/me') return fulfill({ id: 'creator', nickname: '回归管理员', profileCompleted: true })
      if (p === '/api/v1/tournaments/game') return fulfill(tournamentDetail)
      if (p === '/api/v1/tournaments/game/divisions') return fulfill(divisions)
      const ep = p.match(/^\/api\/v1\/tournaments\/game\/divisions\/([^/]+)\/(live|groups|bracket|group-standings)$/)
      if (ep) {
        const id = decodeURIComponent(ep[1])
        const resource = ep[2]
        if (resource === 'live') return liveData[id] ? fulfill(liveData[id]) : fulfill('未知组别', 404)
        if (resource === 'groups') {
          if (id === 'rrsched') return fulfill(rrschedGroups)
          return fulfill({ knockoutGenerated: false, groups: [] })
        }
        if (resource === 'group-standings') return fulfill({ groups: [] })
        if (resource === 'bracket') return fulfill({ players: [], matches: [], knockoutGenerated: false })
      }
      if (p === '/api/v1/tournaments/game/divisions/rrsched/referee-sessions') return fulfill([])
      if (p === '/api/v1/tournaments/game/referees') return fulfill([{ id: 'r1' }])
      if (p.startsWith('/api/')) return fulfill('未配置的模拟接口', 404)
      // 静态资源：命中的真实文件（含哈希资源）直接返回，其余回退 index.html 支持 SPA 路由。
      const decoded = decodeURIComponent(p === '/' ? '/index.html' : p)
      const abs = path.join(distDir, decoded)
      if (fs.existsSync(abs) && fs.statSync(abs).isFile()) return route.fulfill({ path: abs })
      return route.fulfill({ path: path.join(distDir, 'index.html') })
    })

    const openLive = async (divisionId) => {
      await page.goto(`http://localhost/tournaments/game?divisionId=${divisionId}&view=live`)
      await page.locator('.board-strip').waitFor()
      await page.waitForTimeout(100)
    }
    const boardText = () => page.locator('.live-board').innerText()
    const screenshot = async (name) => { if (screenshotDir) await page.screenshot({ path: path.join(screenshotDir, name + '.png'), fullPage: true }) }
    const assertNoOverflow = async (width) => {
      const scrollWidth = await page.evaluate(() => document.documentElement.scrollWidth)
      const innerWidth = await page.evaluate(() => window.innerWidth)
      assert.ok(scrollWidth <= innerWidth + 1, `390px 横向溢出：scrollWidth=${scrollWidth}, innerWidth=${innerWidth}`)
    }

    // ===== RR-01/02/03：纯循环赛首轮/倒数第二轮/末轮（实时记分模式，fixtures.stageType=1）=====
    await openLive('rr')
    const cards = page.locator('.live-card')
    assert.equal(await cards.count(), 3, '纯循环赛应有 3 张记分卡')
    const labels = await cards.locator('.card-head span:first-child').allInnerTexts()
    const rrText = await boardText()
    assert.ok(labels.includes('循环赛 · 第 1 轮'), 'RR-01 首轮应为“循环赛 · 第 1 轮”，实际：' + JSON.stringify(labels))
    assert.ok(labels.includes('循环赛 · 第 10 轮'), 'RR-02 倒数第二轮应为“循环赛 · 第 10 轮”，实际：' + JSON.stringify(labels))
    assert.ok(labels.includes('循环赛 · 第 11 轮'), 'RR-03 末轮应为“循环赛 · 第 11 轮”，实际：' + JSON.stringify(labels))
    assert.doesNotMatch(rrText, /淘汰赛/, 'RR-01 纯循环赛不应出现“淘汰赛”')
    assert.doesNotMatch(rrText, /半决赛/, 'RR-02 倒数第二轮不应出现“半决赛”')
    assert.doesNotMatch(rrText, /决赛/, 'RR-03 末轮不应出现“决赛”')
    // 比分未交换 + 裁判姓名未丢失（末轮卡：left=rrNames[11]，right=rrNames[10]，18:12）
    const card11 = cards.nth(2)
    const names11 = await card11.locator('.name').allInnerTexts()
    assert.equal(names11[0].trim(), f11.leftName, '左方选手顺序被交换')
    assert.equal(names11[1].trim(), f11.rightName, '右方选手顺序被交换')
    assert.equal((await card11.locator('.points').innerText()).replace(/\s/g, ''), '18:12', '比分显示被交换')
    assert.match(await card11.locator('.card-foot').innerText(), /循环裁判丙/, '裁判姓名丢失')
    await screenshot('rr-desktop-1440')

    // R5：已记分场次只读，剩余 63 场均可访问。主动刷新也不能覆盖用户草稿。
    await card11.click()
    await page.getByText('比赛已记分或结束，场地只读').waitFor()
    assert.equal(await page.locator('.court-edit').count(), 0)
    await page.keyboard.press('Escape')
    await page.getByText('安排场地', { exact: true }).click()
    await page.locator('.court-row').last().waitFor()
    assert.equal(await page.locator('.court-row').count(), rrFixtures.length - rrLive.matches.length)
    await page.locator('.court-row').last().click()
    const input = page.locator('.court-edit input')
    await input.fill('137')
    await page.locator('.sync').evaluate(el => el.click())
    await page.waitForFunction(() => !document.querySelector('.sync').disabled)
    assert.equal(await input.inputValue(), '137')
    assert.ok(await input.evaluate(el => document.activeElement === el))
    await page.keyboard.press('Escape')
    await page.keyboard.press('Escape')
    await page.locator('dialog[open]').waitFor({ state: 'hidden' })

    // 390px 窄屏无横向溢出
    await page.setViewportSize({ width: 390, height: 844 })
    await assertNoOverflow(390)
    await screenshot('rr-mobile-390')
    await page.setViewportSize({ width: 1440, height: 900 })

    // ===== RR-04（实时模式全部完赛）：进度与完赛数量正确，且无淘汰赛语义 =====
    rrLive.fixtures.forEach(f => { f.finished = true })
    rrLive.matches = []
    await page.locator('.sync').click()
    await page.waitForFunction(() => /66\s*\/\s*66/.test(document.querySelector('.overall')?.innerText || ''), null, { timeout: 7000 })
    assert.match(await page.locator('.overall').innerText(), /已完赛\s*66\s*\/\s*66/, 'RR-04 实时模式完赛数量错误')
    assert.match(await page.locator('.breakdown').innerText(), /循环赛[\s\S]*66\s*\/\s*66/, 'RR-04 进度统计错误')
    assert.match(await page.locator('.no-games').innerText(), /循环赛已全部完赛/, 'RR-04 全部完赛提示应保持循环赛语义')
    assert.doesNotMatch(await boardText(), /淘汰赛|半决赛|决赛/, 'RR-04 全部完赛后不应出现淘汰赛语义')

    // ===== RR-05：纯循环赛仅赛程展示模式（stageType=0）保持正常 =====
    await openLive('rrsched')
    const schedText = await boardText()
    assert.match(schedText, /循环赛/, 'RR-05 仅赛程模式应显示循环赛')
    const schedLabels = await page.locator('.live-card .card-head span:first-child').allInnerTexts()
    assert.ok(schedLabels.some(t => /循环赛 · 第 1 轮/.test(t)), 'RR-05 仅赛程模式首轮标签应正常：' + JSON.stringify(schedLabels))
    assert.doesNotMatch(schedText, /淘汰赛|半决赛|决赛/, 'RR-05 仅赛程模式不应出现淘汰赛语义')
    assert.match(await page.locator('.breakdown').innerText(), /循环赛[\s\S]*0\s*\/\s*66/, 'RR-05 未完赛进度应为 0 / 66')

    // ===== RR-04（仅赛程模式全部完赛）：结果与详情正确 =====
    rrSchedMatches.forEach(m => { m.status = 2; m.leftGameWins = 2; m.rightGameWins = 0; m.winnerId = m.leftPlayerId })
    await page.locator('.sync').click()
    await page.waitForFunction(() => /66\s*\/\s*66/.test(document.querySelector('.overall')?.innerText || ''), null, { timeout: 7000 })
    assert.match(await page.locator('.overall').innerText(), /已完赛\s*66\s*\/\s*66/, 'RR-04 仅赛程模式完赛数量错误')
    assert.match(await page.locator('.breakdown').innerText(), /循环赛[\s\S]*66\s*\/\s*66/, 'RR-04 仅赛程模式进度错误')
    const resultLabels = await page.locator('.live-card .card-head span:first-child').allInnerTexts()
    assert.ok(resultLabels.some(t => /循环赛 · 第 11 轮/.test(t)), 'RR-04 结果卡应为循环赛末轮：' + JSON.stringify(resultLabels))
    assert.doesNotMatch(await boardText(), /淘汰赛|半决赛|决赛/, 'RR-04 结果区不应出现淘汰赛语义')
    await page.locator('.live-card').first().click()
    await page.locator('dialog[open]').waitFor()
    const detailText = await page.locator('dialog').innerText()
    assert.match(detailText, /循环赛 · 第 11 轮/, 'RR-04 详情轮次应为循环赛末轮')
    assert.doesNotMatch(detailText, /决赛/, 'RR-04 详情不应出现决赛')
    await page.keyboard.press('Escape')
    await screenshot('rr-result-desktop-1440')

    // ===== KO-01/KO-02：纯淘汰赛半决赛、决赛、季军赛保持原有命名 =====
    await openLive('ko')
    const koText = await boardText()
    assert.match(koText, /淘汰赛/, 'KO-01 纯淘汰赛应显示“淘汰赛”阶段')
    assert.match(koText, /半决赛/, 'KO-01 应显示“半决赛”')
    assert.match(koText, /决赛/, 'KO-01 应显示“决赛”')
    assert.match(koText, /季军赛/, 'KO-02 含季军赛时应显示“季军赛”')
    assert.doesNotMatch(koText, /循环赛|小组赛/, 'KO 不应出现循环赛/小组赛语义')
    const koCard = page.locator('.live-card').first()
    assert.match(await koCard.locator('.card-head span:first-child').innerText(), /半决赛/, 'KO 半决赛卡标签错误')
    const koNames = await koCard.locator('.name').allInnerTexts()
    assert.equal(koNames[0].trim(), '淘汰甲'); assert.equal(koNames[1].trim(), '淘汰乙')
    assert.equal((await koCard.locator('.points').innerText()).replace(/\s/g, ''), '11:8', 'KO 比分被交换')
    assert.match(await koCard.locator('.card-foot').innerText(), /淘汰裁判/, 'KO 裁判姓名丢失')
    await screenshot('ko-desktop-1440')

    // ===== MIX-01：小组循环尚未晋级时展示小组 =====
    await openLive('mix')
    const mixText = await boardText()
    assert.match(mixText, /小组赛/, 'MIX-01 应显示“小组赛”阶段')
    assert.match(mixText, /A组/, 'MIX-01 应展示小组 A')
    assert.doesNotMatch(mixText, /淘汰赛/, 'MIX-01 尚未晋级不应出现淘汰赛')
    const mixLabels = await page.locator('.live-card .card-head span:first-child').allInnerTexts()
    assert.ok(mixLabels.some(t => /A组 · 第 1 轮/.test(t)), 'MIX-01 小组轮次标签错误：' + JSON.stringify(mixLabels))

    // ===== MIX-02：生成淘汰赛后正确展示淘汰赛阶段及进度 =====
    mixKnockoutData()
    await page.locator('.sync').click()
    await page.waitForFunction(() => /淘汰赛/.test(document.querySelector('.overall')?.innerText || ''), null, { timeout: 7000 })
    assert.match(await page.locator('.overall').innerText(), /淘汰赛/, 'MIX-02 应进入淘汰赛阶段')
    assert.match(await page.locator('.overall').innerText(), /2\s*\/\s*3/, 'MIX-02 淘汰赛完赛进度应为 2 / 3')
    assert.match(await page.locator('.live-card').first().locator('.card-head span:first-child').innerText(), /决赛/, 'MIX-02 决赛卡标签错误')
    const mixBreakdown = await page.locator('.breakdown').innerText()
    assert.match(mixBreakdown, /淘汰赛/, 'MIX-02 进度应包含淘汰赛')
    assert.match(mixBreakdown, /2\s*\/\s*3/, 'MIX-02 淘汰赛进度错误')
    await screenshot('mix-desktop-1440')

    assert.deepEqual(consoleErrors, [], '出现控制台错误：' + JSON.stringify(consoleErrors))
    assert.deepEqual(pageErrors, [], '存在未处理脚本错误：' + JSON.stringify(pageErrors))
    console.log('PASS: RR-01~05 / KO-01~02 / MIX-01~02 全部通过；pageErrors=0；consoleErrors=' + consoleErrors.length)
  } finally {
    await browser.close()
  }
})().catch(error => {
  console.error('FAIL:', error.message)
  process.exitCode = 1
})
