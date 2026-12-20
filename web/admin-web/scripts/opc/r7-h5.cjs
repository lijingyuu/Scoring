const assert = require('node:assert/strict')
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const { seed, accounts, h5, web, save, out } = require('./r7-demo.cjs')

;(async () => {
  const { a } = await seed()
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH })
  try {
    const phone = await browser.newPage({ viewport: {width:390,height:844}, isMobile:true, hasTouch:true })
    const screen = await browser.newPage({ viewport:{width:1366,height:768} })
    for (const page of [phone, screen]) {
      page.setDefaultTimeout(11000)
      await page.route('**/*', route => [h5, web].includes(new URL(route.request().url()).origin) ? route.continue() : route.abort())
    }
    await screen.addInitScript(t => localStorage.setItem('scoring_admin_token',t), accounts.owner.token)
    await screen.goto(a.url)
    await screen.getByText('首轮对阵').waitFor()
    await phone.goto(h5 + '/#/pages/auth/login')
    const inputs = phone.locator('.field-input input')
    await inputs.nth(0).fill(accounts.scorer.username)
    await inputs.nth(1).fill(accounts.scorer.password)
    await phone.locator('.primary-btn').click()
    await phone.waitForURL(url => url.hash === '#/' || url.href.includes('/pages/index/index'))
    const m = a.first[0]
    const name = id => a.groups[0].players.find(p => p.id === id).name
    const params = new URLSearchParams({ tournamentId:a.id, divisionId:a.divisionId, matchId:m.id,
      leftName:name(m.leftPlayerId), rightName:name(m.rightPlayerId), bestOf:'3',gamesToWin:'2',pointsToWin:'21',enableDeuce:'1',capPoint:'30' })
    const acquired = phone.waitForResponse(r => r.request().method() === 'POST' && r.url().endsWith('/idle-lock'))
    await phone.goto(h5 + '/#/pages/scoreboard/index?' + params)
    assert((await (await acquired).json()).data.success)
    await screen.locator('header').getByText('准备中').waitFor()
    assert.equal(await screen.locator('.score').count(),0)
    const times = []
    const visible = (l,r) => screen.waitForFunction(([l,r]) => [...document.querySelectorAll('.score')].map(el=>el.innerText).join('/') === l+'/'+r, [l,r])
    async function action(label,l,r) {
      const event = phone.waitForResponse(resp => resp.url().endsWith('/events') && resp.request().method()==='PUT')
      const button = phone.locator('.top-center-actions .action-btn').filter({hasText:label})
      const start = Date.now()
      if (label==='left' || label==='right') await phone.locator('.score-side.' + label + '-side .plus-orb').tap()
      else await button.tap()
      assert.equal((await (await event).json()).code,0)
      await visible(l,r)
      if (label==='left' || label==='right') times.push(Date.now()-start)
      console.log(label,l,r,Date.now()-start)
    }
    await action('left',1,0)
    await action('撤销',0,0)
    await action('left',1,0)
    await action('换边',1,0)
    for(let n=2; n<=9; n++) await action('right',n,0)
    assert.equal(times.length,10)
    await phone.screenshot({path:out+'/screenshots/h5.png'})
    await screen.screenshot({path:out+'/screenshots/h5-display.png'})
    for(let n=10; n<=21; n++) {
      await phone.locator('.score-side.right-side .plus-orb').tap()
      await phone.waitForFunction(n => Number(document.querySelector('.right-side .score-num.game')?.textContent)===n,n)
    }
    await phone.getByText('换边继续',{exact:true}).tap()
    await screen.locator('.game').filter({hasText:'第 2 局'}).waitFor()
    await visible(0,0)
    assert.deepEqual(await screen.locator('.summary b').allTextContents(),['1','0'])
    console.log('Between games 1:0, game 2 0:0 OK')
    await screen.screenshot({path:out+'/screenshots/h5-game2.png'})
    save('evidence/latency', { client:'Chromium mobile H5, no physical device',ms:times,max:Math.max(...times) })
  } finally { await browser.close() }
})().catch(e=>{console.error(e);process.exitCode=1})
