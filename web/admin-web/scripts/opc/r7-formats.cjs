// Local real fixtures for schedule-only modes and browser refresh behaviour.
const assert = require('node:assert/strict')
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const { api, accounts, seed, web, save } = require('./r7-demo.cjs')
const rule = { bestOf:3, gamesToWin:2, pointsToWin:21, enableDeuce:true, capPoint:30 }
const teams = sport => ['甲','乙'].map((prefix,i) => ({
  name:prefix+'队', seed:i+1,
  members:Array.from({length:sport?6:2},(_,j)=>({
    name:prefix+(j+1), captain:!j, ...(sport?{jerseyNumber:j+1,libero:false}:{})
  })),
}))
;(async () => {
  const {a} = await seed()
  const report = []
  for (const spec of [
    { name:'团体循环', sportType:0,participantType:1,teamMatchTemplate:1,teams:teams(0), tournamentType:2 },
    { name:'排球', sportType:1,participantType:1,teamMatchTemplate:0,teams:teams(1),
      rule:{...rule,bestOf:5,gamesToWin:3,pointsToWin:25,decidingPointsToWin:15} },
    { name:'双打',sportType:0,participantType:0,playerCount:2,
      players:['甲','乙'].map(p=>({name:p+'组合', members:[p+'一',p+'二']})) },
  ]) {
    const created = await api('/tournaments','owner','POST',{ tournamentType:0,rule,location:'本地',...spec })
    const base = '/tournaments/'+(created.tournamentId || created.id)
    const [{divisionId}] = await api(base+'/divisions')
    const display = base+'/divisions/'+divisionId+'/display'
    const data = await api(display)
    assert.equal(data.pointMode,false)
    assert.equal(data.progress.total,1)
    assert.equal(data.matches[0].state,'UPCOMING')
    assert.equal(data.matches[0].leftScore,undefined)
    report.push(spec.name)
    if (spec.name==='双打') {
      const browser = await chromium.launch({executablePath:process.env.CHROMIUM_PATH})
      try {
        const page = await browser.newPage()
        await page.addInitScript(t=>localStorage.setItem('scoring_admin_token',t),accounts.owner.token)
        const times = []
        page.on('request',r=>{if (r.url().endsWith('/display') && r.resourceType()==='fetch') times.push(Date.now())})
        await page.goto(web+base+'/display?divisionId='+divisionId)
        await page.locator('h1').waitFor()
        const time = page.waitForResponse(r=>r.url().endsWith(display),{timeout:34000})
        await time
        assert.equal(times.length,2)
        const interval = times[1]-times[0]
        assert(interval>=29900 && interval<33000)
        report.push({interval})
        await page.goto(a.url)
        await page.locator('h1').waitFor()
        const hidden = value=>page.evaluate(hidden=>{
          Object.defineProperty(document,'hidden',{configurable:true,value:hidden})
          document.dispatchEvent(new Event('visibilitychange'))
        },value)
        await hidden(true)
        const before = times.length
        await page.waitForTimeout(3600)
        assert.equal(times.length,before)
        const visible = page.waitForResponse(r=>r.url().endsWith(a.display),{timeout:1500})
        await hidden(false)
        await visible
        assert.equal(times.length,before+1)
        report.push('simulated visibility pause/resume OK')
      } finally {await browser.close()}
    }
    console.log(spec.name,'OK')
  }
  save('evidence/formats',report)
})().catch(e=>{console.error(e);process.exitCode=1})
