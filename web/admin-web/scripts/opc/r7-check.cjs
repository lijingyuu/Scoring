const assert = require('node:assert/strict')
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const { api, seed, advance, claim, score, finish, parallel, accounts, web, out, save } = require('./r7-demo.cjs')

function whitelist(data) {
  const keys = (obj, names) => Object.keys(obj).forEach(k => assert(names.split(' ').includes(k), 'Unexpected key: ' + k))
  keys(data, 'tournamentName divisionName tournamentType pointMode stage serverTime progress matches standings')
  keys(data.progress, 'finished total')
  data.standings.forEach(s => keys(s, 'name rank groupNo qualified'))
  for (const m of data.matches) {
    keys(m, 'displayKey groupNo roundNum roundLabel courtNo leftName rightName state currentGameNo leftScore rightScore leftGameWins rightGameWins serveSide winnerSide games')
    m.games?.forEach(g => keys(g, 'left right'))
  }
  assert(!JSON.stringify(data).includes('测试scorer'))
}

async function verify() {
  const { a,b } = await seed()
  const get = async f => {
    const data = await api(f.display)
    whitelist(data)
    return data
  }
  await api(a.display, null, 'GET', undefined, null, 401)
  await api(a.display, 'guest', 'GET', undefined, null, 403)
  await api(a.base + '/favorite', 'guest','POST')
  for (const role of ['guest','scorer']) await api(a.display, role,'GET',undefined,null,403)
  for (const invalid of [a.base+'/divisions/'+b.divisionId+'/display', b.base+'/divisions/'+a.divisionId+'/display', a.base+'/divisions/unknown/display']) {
    await api(invalid, 'owner','GET',undefined,null,403)
  }
  assert.equal((await api(a.display,'admin')).progress.total,12)
  assert.equal((await get(a)).progress.total,12)
  assert.equal((await get(b)).stage,'LEAGUE')
  console.log('Authorization / initial counts OK')
  const browser = await chromium.launch({executablePath:process.env.CHROMIUM_PATH,args:['--disable-lcd-text']})
  try {
    const context = await browser.newContext({viewport:{width:1920,height:1080}})
    await context.route('**/*', r => new URL(r.request().url()).origin === web ? r.continue() : r.abort())
    const board = await context.newPage()
    context.setDefaultTimeout(9000)
    await board.goto(a.url)
    await board.getByText('展示已停止').waitFor()
    assert.equal(await board.locator('canvas').count(),0)
    await board.evaluate(token=>localStorage.setItem('scoring_admin_token',token),accounts.owner.token)
    await board.goto(a.board)
    const [page] = await Promise.all([board.waitForEvent('popup'), board.getByText('赛事大屏',{exact:false}).click()])
    await page.locator('h1').waitFor()
    assert.equal(page.url(),a.url)
    const errors = []
    page.on('pageerror',e=>errors.push(e.message))
    page.on('request',req=>{
      if(req.url().includes('/api/') && (req.method()!=='GET' || !req.url().endsWith('/display'))) errors.push(req.method() + ' ' + req.url())
    })
    const results = []
    async function shot(label, all=false) {
      await page.locator('nav.shown').waitFor({state:'hidden'})
      for (const [width,height] of (all ? [[1280,720],[1366,768],[2560,1440],[1920,1080]] : [[1920,1080]])) {
        await page.setViewportSize({width,height})
        await page.waitForTimeout(200)
        const issues = await page.evaluate(() => {
          const bad = []
          const rect = node=>node.getBoundingClientRect()
          const overlap = (a,b)=>a.left<b.right-1 && a.right>b.left+1 && a.top<b.bottom-1 && a.bottom>b.top+1
          if(document.documentElement.scrollWidth>innerWidth || document.documentElement.scrollHeight>innerHeight) bad.push('scroll')
          for(const el of document.querySelectorAll('.score,.name b,.wins,.legend,.stage article,.summary')) {
            const box = rect(el)
            if(box.left<0 || box.right>innerWidth+1 || box.bottom>innerHeight+1 || el.scrollWidth>el.clientWidth+2) bad.push(el.className + ' overflow ' + el.innerText)
          }
          for (const side of document.querySelectorAll('.side')) {
            const parts = [...side.children].map(rect)
            if(parts.some((p,i)=>parts.slice(i+1).some(b=>overlap(p,b)))) bad.push('overlap')
          }
          return bad
        })
        assert.deepEqual(issues,[])
        await page.screenshot({path:out+'/screenshots/'+label+'-'+width+'.png'})
        results.push({label,width,height})
      }
      console.log('Captured',label)
    }
    const count = n => page.waitForFunction(n => document.querySelectorAll('.match').length===n,n)
    await shot('00-pregame',true)
    await page.mouse.move(100,200)
    await page.getByText('进入全屏').click()
    await page.waitForFunction(()=>!!document.fullscreenElement)
    await page.mouse.move(110,210)
    await page.getByText('退出全屏').click()
    await page.waitForFunction(()=>!document.fullscreenElement)
    await page.getByText('返回现场').click()
    await page.waitForURL(url=>url.searchParams.get('view')==='live')
    assert.equal(new URL(page.url()).searchParams.get('divisionId'),a.divisionId)
    await page.goto(a.url)
    await page.reload()
    await page.locator('h1').waitFor()
    errors.length=0 // navigation to the regular board intentionally used management requests
    await page.waitForFunction(()=>document.querySelectorAll('.group').length===2)
    const session = await advance(a, async state => {
      const data = await get(a)
      if(state==='groups') {
        await page.locator('h1').filter({hasText:'小组赛结束'}).waitFor()
        assert.equal(await page.getByText('晋级', {exact:true}).count(),4)
        await shot('groups')
      } else {
        assert.equal(data.stage,'KNOCKOUT')
        await count(state==='semis'?2:1)
        await shot(state==='semis'?'02-semis':'01-final',true)
      }
    })
    const oldTime = await page.locator('footer span').last().innerText()
    await context.setOffline(true)
    await page.locator('header .stale').waitFor()
    assert((await page.locator('footer').innerText()).includes(oldTime.slice(-8)))
    assert.equal(await page.locator('.score').first().innerText(),'18')
    await shot('offline')
    await context.setOffline(false)
    await page.locator('header .stale').waitFor({state:'hidden'})
    await score(session,21,16,2,1,'left',true)
    assert.equal((await get(a)).progress.finished,2)
    await page.locator('h1').filter({hasText:'赛果待确认'}).waitFor()
    await shot('pending')
    await finish(session,true,true)
    const done = await get(a)
    assert.equal(done.progress.finished,3)
    assert.deepEqual(done.matches.find(m=>m.roundLabel==='决赛').games.at(-1),{left:21,right:16})
    await page.locator('.summary').filter({hasText:'胜'}).waitFor()
    await shot('result')
    await api(a.base+'/archive','owner','PUT')
    for(const role of ['owner','admin']) await api(a.display,role,'GET',undefined,null,409)
    await page.getByText('展示已停止').waitFor()
    assert(!(await page.locator('body').innerText()).includes('林知远'))
    await shot('stopped')
    await page.goto(b.url)
    await page.locator('h1').waitFor()
    await parallel(b,7,async n=>{
      const data = await get(b)
      assert.equal(data.matches.filter(m=>m.state==='LIVE').length,n)
      assert(data.matches.every(m=>!m.roundLabel.includes('决赛')))
      await count(Math.min(n,6))
      if (n===4 || n===6) await shot('0'+n+'-live',true)
      if (n===7) {
        await page.locator('footer').filter({hasText:'1 / 2 页'}).waitFor()
        await shot('page1')
        await page.locator('footer').filter({hasText:'2 / 2 页'}).waitFor({timeout:15000})
        await count(1)
        await shot('page2')
      }
    })
    await board.evaluate(t=>localStorage.setItem('scoring_admin_token',t), accounts.guest.token)
    await page.getByText('展示已停止').waitFor()
    await board.evaluate(t=>localStorage.setItem('scoring_admin_token',t), accounts.owner.token)
    await count(6)
    await board.evaluate(t=>localStorage.setItem('scoring_admin_token',t), 'invalid-local-token')
    await page.getByText('展示已停止').waitFor()
    assert.equal(page.url(),b.url)
    await board.evaluate(()=>localStorage.removeItem('scoring_admin_token'))
    await page.getByText('展示已停止').waitFor()
    assert.equal(await page.locator('.score').count(),0)
    assert.deepEqual(errors,[])
    save('evidence/browser',{results,errors})
    console.log('R7 browser suite passed')
  } finally { await browser.close() }
}
verify().catch(e=>{console.error(e);process.exitCode=1})
