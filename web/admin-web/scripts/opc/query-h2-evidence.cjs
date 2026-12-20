// Read-only H2 console query evidence for formal D8 match_record rows.
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const { evidence, state, fixture, base } = require('./real-local.cjs')
;(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined, headless: true })
  try {
    const context = await browser.newContext({ viewport: { width: 1440, height: 900 } })
    await context.route('**/*', route => {
      const url = new URL(route.request().url())
      if (url.origin === base || ['data:', 'blob:'].includes(url.protocol)) return route.continue()
      return route.abort('blockedbyclient')
    })
    const page = await context.newPage()
    await page.goto(`${base}/opc-h2/`)
    await page.locator('input[name="url"]').fill(state.database.jdbcUrl)
    await page.locator('input[name="user"]').fill('sa')
    await page.locator('input[name="password"]').fill('')
    await Promise.all([
      page.waitForNavigation({ waitUntil: 'load' }),
      page.locator('input[type="submit"], button[type="submit"]').click(),
    ])
    const frame = page.frame({ name: 'h2query' })
    assert.ok(frame, 'H2 query frame must be available')
    const sql = `SELECT stage_type, COUNT(*) AS match_count, SUM(CASE WHEN status IN (2,3) THEN 1 ELSE 0 END) AS finished_count FROM match_record WHERE tournament_id = '${fixture.tournamentId}' GROUP BY stage_type ORDER BY stage_type`
    await frame.locator('textarea[name="sql"]:visible').fill(sql)
    await frame.locator('input[value="Run"]:visible, button:has-text("Run")').first().click()
    await frame.locator('table').last().waitFor()
    const body = await frame.locator('body').innerText()
    const compact = body.replace(/\s+/g, ' ')
    assert.match(compact, /0\s+12\s+12/)
    assert.match(compact, /1\s+3\s+3/)
    await page.screenshot({ path: path.join(evidence, '19-H2正式赛果查询.png'), fullPage: true })
    fs.writeFileSync(path.join(evidence, 'h2-formal-query.json'), JSON.stringify({
      runId: state.runId,
      datasource: state.database.jdbcUrl,
      access: 'Read-only SELECT through the same local H2 console; no database mutation',
      sql,
      resultText: body,
      verified: { groupMatches: 12, groupFinished: 12, knockoutMatches: 3, knockoutFinished: 3 },
    }, null, 2))
    console.log('done: H2 formal match_record query 12/12 + 3/3')
  } finally { await browser.close() }
})().catch(error => { console.error(error); process.exitCode = 1 })
