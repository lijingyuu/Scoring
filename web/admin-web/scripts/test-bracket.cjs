// npm run build 后执行。复用 test-mobile.cjs 的 Playwright 安装方式，所有请求都由本地拦截。
const { chromium } = require(process.env.PLAYWRIGHT_PATH || 'playwright')
const assert = require('node:assert/strict')
const players=['陈一帆','许明远','叶子扬','林知远','周启航','何景行','沈嘉文','顾宇航'].map((name,i)=>({name,id:String(i+1)}))
const matches=[
  [1,2,2,0,'21:14,21:17'],[3,4,1,2,'16:21,21:18,17:21'],[5,6],[7,8,2,1,'21:16,17:21,21:18'],
  [1,4],[null,7],[],[]
].map(([a,b,l,r,scoreDisplay],i)=>({
  id:'m'+i,matchIndex:i<4?i:i<6?i-4:0,stageType:1,roundNum:i<4?1:i<6?2:3,matchRole:i===7?1:0,
  leftPlayerId:a?String(a):null,rightPlayerId:b?String(b):null,status:l!=null?2:0,leftGameWins:l,rightGameWins:r,
  scoreDisplay,winnerId:l!=null?String(l>r?a:b):null,nextMatchId:i<6?'m'+(4+Math.floor(i/2)):null,
  nextMatchSlot:i<6?(i%2?'right':'left'):null,loserNextMatchId:[4,5].includes(i)?'m7':null,loserNextMatchSlot:i==4?'left':'right',
}))
const fixtures=matches.map(m=>({...m,matchId:m.id,finished:m.status===2,courtNo:m.id==='m2'?2:m.id==='m4'?1:null,
  leftName:players[+m.leftPlayerId-1]?.name,rightName:players[+m.rightPlayerId-1]?.name}))
const live=[{matchId:'m2',locked:true,hasScored:true,refereeName:'王青',currentGameNo:3,leftScore:14,rightScore:16,leftGameWins:1,rightGameWins:1},
  {matchId:'m4',locked:true,hasScored:true,refereeName:'张宁',currentGameNo:2,leftScore:18,rightScore:15,leftGameWins:1,rightGameWins:0}]

;(async()=>{
  const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH||undefined})
  try {
    const page=await browser.newPage({viewport:{width:1366,height:768}})
    page.setDefaultTimeout(4000)
    const errors=[]
    page.on('pageerror',e=>{errors.push(e.message); console.error(e)})
    let count=0, allowed=true
    const event={id:'game',creator:true,status:1,sportType:0,participantType:0,tournamentType:0,name:'城市羽毛球公开赛'}
    const div={...event,divisionId:'d',entryPlayerCount:1,name:'男子单打',playerCount:8,knockoutGenerated:true}
    await page.route('**/*',r=>{
      const path=new URL(r.request().url()).pathname
      if(!path.startsWith('/api/'))return r.fulfill({path:'dist'+(path.includes('.')?path:'/index.html')})
      const key=path.split('/').pop()
      if(key==='live'){
        count++
        if(!allowed)return r.fulfill({status:403,json:{code:403,message:'无权限'}})
      }
      const data={me:{id:'demo',nickname:'赛务管理员'},game:event,divisions:[div],bracket:{players,matches},
        live:{fixtures,matches:live,knockoutGenerated:true,serverTime:'14:20:00'}}[key]||[]
      return r.fulfill({json:{code:0,data}})
    })
    const shot=async name=>process.env.SCREENSHOT_DIR&&page.screenshot({path:process.env.SCREENSHOT_DIR+'/'+name+'.png'})
    await page.addInitScript(()=>localStorage.setItem('scoring_admin_token','test'))
    const go=()=>page.goto('http://localhost/tournaments/game/schedule?divisionId=d&view=bracket')
    const checkScale=async(expected,percent=100)=>{
      const rect=await page.locator('.ko-card').first().boundingBox()
      assert.ok(Math.abs(rect.width-310*expected)<.1,JSON.stringify(rect))
      assert.equal(await page.locator('.ko-tools output').innerText(),percent+'%')
    }
    const checkPath=async()=>{
      const diffs=await page.evaluate(()=>Array.from(document.querySelectorAll('.links path'),path=>{
        const center=(id,index)=>{
          const r=document.querySelectorAll('[data-match="'+id+'"] .person')[index].getBoundingClientRect()
          return r.y+r.height/2
        }
        const end=path.getPointAtLength(path.getTotalLength()).matrixTransform(path.getScreenCTM())
        const start=path.getPointAtLength(0).matrixTransform(path.getScreenCTM())
        const source=path.dataset.from
        return [Math.abs(end.y-center(path.dataset.to,Number(source[1])%2)),
          path.classList.contains('advanced')?Math.abs(start.y-center(source,source==='m1'?1:0)):0]
      }))
      assert.equal(diffs.length,6)
      assert.ok(diffs.flat().every(d=>d<.1),JSON.stringify(diffs))
    }
    const click=text=>page.getByRole('button',{name:text,exact:true}).click()
    await go()
    await page.locator('.actions .follow').waitFor()
    await page.waitForTimeout(300)
    await checkScale(.58)
    await checkPath()
    await shot('normal')
    await page.mouse.move(530,405)
    await page.mouse.wheel(0,150)
    await page.waitForTimeout(150)
    await shot('focus')
    await checkScale(.72)
    await checkPath()
    await page.locator('.actions .follow').click()
    await checkScale(.72)
    await click('定位决赛')
    await checkScale(.72)
    await click('缩小')
    await page.locator('.actions .follow').click()
    await checkScale(.72*.9,90)
    await click('放大')
    await click('放大')
    await checkScale(.72*1.1,110)
    await page.keyboard.press('Escape')
    await checkScale(.58)
    await click('关闭详情')
    await page.locator('[data-match="m4"]').click()
    await page.waitForTimeout(150)
    await shot('details')
    await checkScale(.58)
    const transform=()=>page.locator('.tree').evaluate(el=>el.style.transform)
    const before=await transform()
    live[1].leftScore=19
    await page.locator('[data-match="m4"] strong').first().getByText('19').waitFor()
    assert.equal(await transform(),before)
    assert.ok(count>=2)
    await click('现场看板')
    await page.getByRole('link',{name:'对阵晋级图'}).click()
    await page.locator('.actions .follow').waitFor()
    assert.match(page.url(),/divisionId=d/)
    allowed=false
    await page.locator('.ko-stage .warning').waitFor()
    assert.ok(!(await page.locator('.ko-stage').innerText()).includes('张宁'))
    assert.deepEqual(errors,[])
    console.log('Bracket interaction checks passed')
  } finally {await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
