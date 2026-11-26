// 名单工作台（RosterWorkbench）纯逻辑自测：字段矩阵、粘贴列解析、草稿 diff、未应用状态。
// 全部用假名假数据，不依赖浏览器与真实名单。运行：node scripts/test-ai-import-roster.mjs
import assert from 'node:assert/strict'
import {
  addPayloadFromRow,
  applyChangeEvents,
  isPendingAdd,
  changedValues,
  diffRoster,
  draftRowBlank,

  draftRowFromEntry,
  draftRowFromPaste,
  isBlocking,
  markPasteDupes,
  needsReview,
  parseRosterPaste,
  pasteHasInput,
  pasteRowsToPayload,
  rosterPendingState,
  sanitizeValues,
  splitColumns,
  validateRow,
  visibleFields,
} from '../src/utils/aiImportRoster.js'

const VBALL = { teamMode: true, sport: 1 }
const BB_TEAM = { teamMode: true, sport: 0 }
const SINGLES = { teamMode: false, doubles: false }
const DOUBLES = { teamMode: false, doubles: true }
const NL = String.fromCharCode(10)
const TAB = String.fromCharCode(9)

function ok(label) {
  console.log(`ok - ${label}`)
}

// 1. 字段矩阵严格按 schema：org 永不可见，个人赛无号码/队长/自由人
assert.deepEqual(visibleFields(VBALL), ['name', 'number', 'libero', 'captain'])
assert.deepEqual(visibleFields(BB_TEAM), ['name', 'captain'])
assert.deepEqual(visibleFields(DOUBLES), ['name', 'members', 'seed'])
assert.deepEqual(visibleFields(SINGLES), ['name', 'seed'])
assert.equal(visibleFields({ teamMode: false, doubles: false, sport: 1 }).includes('captain'), false)
ok('visibleFields 按运动/形态收敛，个人赛不暴露队长与号码')

// 2. 列解析：Tab 为硬列，软分隔保留
assert.deepEqual(splitColumns(`3${TAB}队员甲`).cols, ['3', '队员甲'])
assert.deepEqual(splitColumns('队员甲 3').cols, ['队员甲', '3'])
assert.deepEqual(splitColumns('队员甲 3 4').cols, ['队员甲', '3', '4'])
ok('splitColumns 保留原始列，不做取舍')

// 3. 排球粘贴：号码在前/在后都识别，歧义不猜
const pasteV = parseRosterPaste(['7' + TAB + '队员甲', '队员乙 8', '队员丙', '队员丁 9 10', '9 10'].join(NL), VBALL)
assert.equal(pasteV[0].number, 7)
assert.equal(pasteV[0].name, '队员甲')
assert.equal(pasteV[1].number, 8)
assert.equal(pasteV[2].reason, 'noNumber')
assert.equal(pasteV[2].checked, true)
assert.equal(pasteV[3].reason, 'extraColumns')
assert.equal(pasteV[3].checked, false)
assert.equal(pasteV[4].reason, 'multipleNumbers')
assert.equal(pasteV[4].checked, false)
assert.equal(isBlocking(pasteV[3].reason), true)
assert.equal(isBlocking('noNumber'), false)
ok('排球粘贴支持两种列序，多号码列阻断，缺号码只提示')

// 4. 回归：粘贴带号码经确认到 change 事件，号码不丢（此前 fromPaste 分支只发 name）
const baseV = [{ id: 'p1', name: '队员丙', number: 3, captain: true, libero: false, org: '某单位' }]
const rowsV = [draftRowFromEntry(baseV[0], VBALL)]
pasteRowsToPayload(parseRosterPaste(['8' + TAB + '队员甲', '队员乙 9'].join(NL), VBALL), VBALL).forEach((item, i) =>
  rowsV.push(draftRowFromPaste(item, `new-${i + 1}`)),
)
const addedV = diffRoster(baseV, rowsV, VBALL).filter((e) => e.type === 'add')
assert.equal(addedV.length, 2)
assert.deepEqual(addedV[0].rows, [{ name: '队员甲', number: 8 }])
assert.deepEqual(addedV[1].rows, [{ name: '队员乙', number: 9 }])
assert.equal(addedV[0].rows[0].number, 8, '粘贴号码必须在 change 事件里保住')
ok('粘贴带号码 → add 事件保留 number')

// 5. 缺号码的粘贴行显式写 null，不猜号码
const rowNoNum = draftRowFromPaste(pasteRowsToPayload(parseRosterPaste('队员丁', VBALL), VBALL)[0], 'new-9')
assert.deepEqual(addPayloadFromRow(rowNoNum, VBALL), { name: '队员丁', number: null })
assert.equal(Object.prototype.hasOwnProperty.call(addPayloadFromRow(rowNoNum, VBALL), 'number'), true)
ok('粘贴未带号码时显式 number:null')

// 6. 双打：三人不取前两人，混数字列不猜，两人同时带 members 与展示名
const pasteD = parseRosterPaste(['甲一 甲二', '甲一 甲二 甲三', '甲一', `甲一${TAB}3`].join(NL), DOUBLES)
assert.equal(pasteD[0].reason, '')
assert.deepEqual(pasteD[0].members, ['甲一', '甲二'])
assert.equal(pasteD[1].reason, 'pairMany')
assert.equal(pasteD[1].checked, false)
assert.equal(pasteD[2].reason, 'pairFew')
assert.equal(pasteD[3].reason, 'memberNumber')
const dPayload = pasteRowsToPayload(pasteD, DOUBLES)
assert.deepEqual(dPayload.map((r) => r.name), ['甲一 / 甲二'], '只写入合法行，三人/缺人/混号码行被排除')
const okD = pasteD.slice(0, 1)
assert.deepEqual(pasteRowsToPayload(okD, DOUBLES), [{ name: '甲一 / 甲二', members: ['甲一', '甲二'] }])
const pairBase = [{ id: 'd1', name: '乙一 / 乙二', members: ['乙一', '乙二'], seed: null, org: '某单位' }]
const pairRows = [draftRowFromEntry(pairBase[0], DOUBLES)]
pasteRowsToPayload(okD, DOUBLES).forEach((item, i) => pairRows.push(draftRowFromPaste(item, `new-${i + 1}`)))
const addDEvents = diffRoster(pairBase, pairRows, DOUBLES)
const addD = addDEvents.find((e) => e.type === 'add')
// 父页面收到的粘贴新增形状是 rows（不是 values），成员与展示名同时携带
assert.deepEqual(addD.rows, [{ name: '甲一 / 甲二', members: ['甲一', '甲二'], seed: null }])
assert.equal(addD.values, undefined, '粘贴路径不重复给 values')
assert.equal('number' in addD.rows[0], false, '双打不写号码')
assert.equal('captain' in addD.rows[0], false, '双打不写队长')
assert.equal('org' in addD.rows[0], false, 'org 不写回')
// 手工新增双打走 values，父页面按单行新增处理
const manualPair = [draftRowFromEntry(pairBase[0], DOUBLES), draftRowBlank('new-7', DOUBLES)]
manualPair[1].name = '丙一 / 丙二'
manualPair[1].members = ['丙一', '丙二']
manualPair[1].seed = ''
const manualAdd = diffRoster(pairBase, manualPair, DOUBLES).find((e) => e.type === 'add')
assert.deepEqual(manualAdd.values, { name: '丙一 / 丙二', members: ['丙一', '丙二'], seed: null })
assert.equal(manualAdd.rows, undefined, '手工路径不重复给 rows')
ok('双打歧义行不写入；粘贴走 rows、手工走 values，成员与展示名都不丢')

// 7. 手工新增单打：字段按形态齐全，无默认号码/队长
const blankSingle = draftRowBlank('new-1', SINGLES)
assert.deepEqual(Object.keys(blankSingle).filter((k) => k !== 'id' && k !== 'fromPaste'), ['name', 'seed'])
const blankPair = draftRowBlank('new-1', DOUBLES)
assert.deepEqual(blankPair.members, ['', ''])
const blankV = draftRowBlank('new-1', VBALL)
assert.equal(blankV.number, null)
assert.equal(blankV.captain, false)
assert.equal(blankV.libero, false)
assert.deepEqual(sanitizeValues(blankV, VBALL), { name: '', number: null, libero: false, captain: false })
ok('新增行的号码/种子/队长/自由人一律留空，字段集合不越形态')

// 8. 空 slot 不算差异：只补了第 2 个空输入框不应产生 edit
const pairBase2 = [{ id: 'd1', name: '甲一', members: ['甲一'], seed: 2 }]
const pairRows2 = [draftRowFromEntry(pairBase2[0], DOUBLES)]
assert.equal(pairRows2[0].members.length, 2)
assert.deepEqual(changedValues(pairBase2[0], pairRows2[0], DOUBLES), {})
assert.deepEqual(diffRoster(pairBase2, pairRows2, DOUBLES), [])
pairRows2[0].seed = '5'
const seedEdit = diffRoster(pairBase2, pairRows2, DOUBLES)
assert.equal(seedEdit.length, 1)
assert.deepEqual(seedEdit[0], { type: 'edit', id: 'd1', values: { seed: 5 } })
ok('补齐的空成员位不算改动；只改种子时不带上 members/name')

// 9. 成员真改动才带展示名；种子/号码等价写法不重复发事件
const mBase = [{ id: 'd1', name: '甲一 / 甲二', members: ['甲一', '甲二'], seed: null }]
const mRows = [draftRowFromEntry(mBase[0], DOUBLES)]
mRows[0].members = ['甲一', '甲三']
assert.deepEqual(diffRoster(mBase, mRows, DOUBLES), [
  { type: 'edit', id: 'd1', values: { members: ['甲一', '甲三'], name: '甲一 / 甲三' } },
])
const nBase = [{ id: 'p1', name: '队员甲', number: 7, captain: false, libero: false }]
const nRows = [draftRowFromEntry(nBase[0], VBALL)]
nRows[0].number = '7'
assert.deepEqual(diffRoster(nBase, nRows, VBALL), [], '7 与 "7" 同值，不发多余 edit')
nRows[0].number = ''
assert.deepEqual(diffRoster(nBase, nRows, VBALL), [{ type: 'edit', id: 'p1', values: { number: null } }])
ok('成员改动同步展示名；同值写法不重复 emit')

// 10. 队长与自由人只发本行 boolean；org 永不进事件
const cBase = [
  { id: 'p1', name: '队员甲', number: 1, captain: true, libero: false, org: '某单位' },
  { id: 'p2', name: '队员乙', number: 2, captain: false, libero: false, org: '某单位' },
]
const cRows = cBase.map((e) => draftRowFromEntry(e, VBALL))
cRows[0].captain = false
cRows[1].captain = true
cRows[1].libero = true
cRows[1].org = '改了单位也不该出现'
const capEvents = diffRoster(cBase, cRows, VBALL)
assert.deepEqual(capEvents, [
  { type: 'edit', id: 'p1', values: { captain: false } },
  { type: 'edit', id: 'p2', values: { captain: true, libero: true } },
])
assert.equal(JSON.stringify(capEvents).includes('org'), false)
assert.equal(JSON.stringify(diffRoster(cBase, cRows.map((r) => ({ ...r })), VBALL)).includes('单位'), false)
ok('队长/自由人按行提交；org 不进入任何事件')

// 11. 事件顺序 remove → edit → move → add，且同一行只有一个 edit
const oBase = [
  { id: 'a1', name: '队员甲', number: 1, captain: false, libero: false },
  { id: 'a2', name: '队员乙', number: 2, captain: false, libero: false },
  { id: 'a3', name: '队员丙', number: 3, captain: false, libero: false },
]
const oRows = oBase.map((e) => draftRowFromEntry(e, VBALL))
oRows.push(draftRowFromPaste({ name: '队员丁', number: 4 }, 'new-1'))
oRows[2].__removed = true
oRows[0].name = '队员甲改'
oRows[1].__moveTo = 'other-team'
const ord = diffRoster(oBase, oRows, VBALL).map((e) => `${e.type}:${e.id || 'add'}`)
assert.deepEqual(ord, ['remove:a3', 'edit:a1', 'move:a2', 'add:add'])
assert.equal(ord.filter((s) => s.startsWith('edit:a1')).length, 1, '同一行不重复 edit')
ok('事件顺序与去重正确')

// 12. 未填完的新行：不产生事件，但计入待处理，不能应用也不会被判定为「无改动」
const gBase = [{ id: 'p1', name: '队员甲', number: 1, captain: false, libero: false }]
const gRows = [draftRowFromEntry(gBase[0], VBALL), draftRowBlank('new-1', VBALL)]
assert.deepEqual(diffRoster(gBase, gRows, VBALL), [], '空白新行不发 add 事件')
const gState = rosterPendingState(gBase, gRows, VBALL, '')
assert.equal(gState.eventCount, 0)
assert.equal(gState.changedIds.has('new-1'), true)
assert.equal(gState.invalidIds.get('new-1'), '姓名/队名不能为空')
assert.equal(gState.unapplied, true)
ok('空白新增行拦住应用并保持 editing')

// 13. 非法号码：不发静默归零的 add，改为报错
const badRows = [draftRowFromEntry(gBase[0], VBALL), { id: 'new-2', fromPaste: false, name: '队员乙', number: 'abc', captain: false, libero: false }]
assert.deepEqual(diffRoster(gBase, badRows, VBALL), [])
const badState = rosterPendingState(gBase, badRows, VBALL, '')
assert.equal(badState.invalidIds.get('new-2'), '号码须为正整数')
assert.equal(badState.unapplied, true)
ok('非法号码不产生静默丢值的 add，改由校验拦住')

// 14. 已有行填错号码同样拦住
const editBad = [draftRowFromEntry(gBase[0], VBALL)]
editBad[0].number = '0'
const editBadState = rosterPendingState(gBase, editBad, VBALL, '')
assert.equal(editBadState.changedIds.has('p1'), true)
assert.equal(editBadState.invalidIds.get('p1'), '号码须为正整数')
ok('既有行填非法号码时进入 invalid，应用被禁用')

// 15. 双打人数校验 + 组合内同名
const pairBad = [{ id: 'd1', name: '甲一 / 甲二', members: ['甲一', '甲二'], seed: null }]
const pairBadRows = [draftRowFromEntry(pairBad[0], DOUBLES)]
pairBadRows[0].members = ['甲一', '甲一']
assert.equal(validateRow(pairBadRows[0], DOUBLES), '组合内两人不能同名')
pairBadRows[0].members = ['甲一', '']
assert.equal(validateRow(pairBadRows[0], DOUBLES), '双打组合需恰好 2 人，请补齐或删掉多余成员')
assert.equal(diffRoster(pairBad, pairBadRows, DOUBLES).length, 0)
assert.equal(rosterPendingState(pairBad, pairBadRows, DOUBLES, '').unapplied, true)
ok('双打人数与同名校验生效，非法改动不会应用')

// 16. 疑似同名：默认不勾选，主动勾选才追加，不覆盖既有行
const dupeBase = [{ id: 'p1', name: '队员甲', number: 1, captain: false, libero: false }]
const dupeRows = markPasteDupes(parseRosterPaste(['队员甲', '队员乙'].join(NL), VBALL), dupeBase)
assert.equal(dupeRows[0].reason, 'dupe')
assert.equal(dupeRows[0].checked, false)
assert.equal(dupeRows[1].checked, true)
assert.deepEqual(pasteRowsToPayload(dupeRows, VBALL).map((r) => r.name), ['队员乙'])
dupeRows[0].checked = true
assert.deepEqual(pasteRowsToPayload(dupeRows, VBALL).map((r) => r.name), ['队员甲', '队员乙'])
assert.equal(dupeRows[0].number, undefined, '同名行不继承既有行的号码')
ok('同名行默认不勾选，主动勾选才追加且不带默认号码')

// 17. 粘贴板未提交文本算未应用输入（切队/提交前防丢失）
assert.equal(pasteHasInput(''), false)
assert.equal(pasteHasInput('   ' + NL), false)
assert.equal(pasteHasInput('队员甲'), true)
const pState = rosterPendingState(dupeBase, [draftRowFromEntry(dupeBase[0], VBALL)], VBALL, '队员丁' + NL + '队员戊')
assert.equal(pState.eventCount, 0)
assert.equal(pState.unapplied, true)
const applied = rosterPendingState(dupeBase, [draftRowFromEntry(dupeBase[0], VBALL)], VBALL, '')
assert.equal(applied.unapplied, false)
ok('粘贴板有文本时 editing 为 true，清空后回到无未应用')

// 18. needsReview 走 fieldMeta（父页面已把 entry.checks 映射过来）
assert.equal(needsReview({ id: 'x', name: '队员甲', fieldMeta: { number: { low: true } } }), true)
assert.equal(needsReview({ id: 'x', name: '队员甲', fieldMeta: { number: { options: [1, 2] } } }), true)
assert.equal(needsReview({ id: 'x', name: '队员甲', fieldMeta: { number: { low: true, resolved: true } } }), false)
assert.equal(needsReview({ id: 'x', name: '队员甲', fieldMeta: { org: { low: true } } }), false, 'org 不触发复核')
assert.equal(needsReview({ id: 'x', name: '队员甲', issues: ['号码重复'] }), true)
assert.equal(needsReview({ id: 'x', name: '队员甲' }), false)
ok('needsReview 由 fieldMeta/issues 驱动，org 字段忽略')

// 19. 羽毛球团体不暴露号码/自由人；个人赛不暴露 captain
const bbRows = [{ id: 'p1', name: '队员甲', number: 5, captain: false }].map((e) => draftRowFromEntry(e, BB_TEAM))
bbRows[0].captain = true
assert.deepEqual(diffRoster([{ id: 'p1', name: '队员甲', number: 5, captain: false }], bbRows, BB_TEAM), [
  { type: 'edit', id: 'p1', values: { captain: true } },
])
assert.deepEqual(sanitizeValues({ name: '甲', number: 5, libero: true, captain: true }, BB_TEAM), { name: '甲', captain: true })
const singleRows = [draftRowFromEntry({ id: 's1', name: '选手甲', seed: null, number: 9, captain: true }, SINGLES)]
singleRows[0].name = '选手甲'
singleRows[0].seed = '3'
assert.deepEqual(diffRoster([{ id: 's1', name: '选手甲', seed: null, number: 9, captain: true }], singleRows, SINGLES), [
  { type: 'edit', id: 's1', values: { seed: 3 } },
])
assert.equal(sanitizeValues({ name: '选手甲', captain: true, number: 9, seed: 2 }, SINGLES).captain, undefined)
ok('形态隔离：羽毛球团体不写号码，个人赛不写队长/号码')

// 20. 字段级校验：导入得到的脏数据（人数不足的组合）不阻塞无关修改
const dirtyPair = [{ id: 'd1', name: '甲一', members: ['甲一'], seed: null, org: '某单位' }]
const dirtyRows = [draftRowFromEntry(dirtyPair[0], DOUBLES)]
dirtyRows[0].seed = '4'
assert.deepEqual(diffRoster(dirtyPair, dirtyRows, DOUBLES), [{ type: 'edit', id: 'd1', values: { seed: 4 } }])
assert.equal(rosterPendingState(dirtyPair, dirtyRows, DOUBLES, '').invalidIds.size, 0, '只改种子时不该报双打人数错')
ok('脏数据行只改种子可正常提交，不被无关缺陷阻塞')

// 21. 同一行一旦改到 members，人数与同名校验立刻生效
const dirtyRows2 = [draftRowFromEntry(dirtyPair[0], DOUBLES)]
dirtyRows2[0].members = ['甲一', '甲二']
assert.deepEqual(diffRoster(dirtyPair, dirtyRows2, DOUBLES), [
  { type: 'edit', id: 'd1', values: { members: ['甲一', '甲二'], name: '甲一 / 甲二' } },
])
dirtyRows2[0].members = ['甲一', '甲一']
assert.deepEqual(diffRoster(dirtyPair, dirtyRows2, DOUBLES), [], '改成员时同名被拦')
assert.equal(rosterPendingState(dirtyPair, dirtyRows2, DOUBLES, '').invalidIds.get('d1'), '组合内两人不能同名')
ok('改动 members 时人数与同名校验生效')

// 22. 非法种子拦住、清除合法；新增双打空行拦住
const seedBase = [{ id: 's1', name: '选手甲', seed: 1 }]
const seedRows = [draftRowFromEntry(seedBase[0], SINGLES)]
seedRows[0].seed = 'abc'
assert.deepEqual(diffRoster(seedBase, seedRows, SINGLES), [])
assert.equal(rosterPendingState(seedBase, seedRows, SINGLES, '').invalidIds.get('s1'), '种子须为正整数')
seedRows[0].seed = ''
assert.deepEqual(diffRoster(seedBase, seedRows, SINGLES), [{ type: 'edit', id: 's1', values: { seed: null } }], '清除种子合法')
assert.equal(validateRow(draftRowBlank('new-8', DOUBLES), DOUBLES), '双打组合需恰好 2 人，请补齐或删掉多余成员')
ok('非法种子拦住、清除合法；新增双打空行拦住')

// 23. remove 只来自用户的显式删除：父页面往基线里加行不会被误判为待删除
const extBase = [
  { id: 'p1', name: '队员甲', number: 1, captain: false, libero: false },
  { id: 'p2', name: '队员乙', number: 2, captain: false, libero: false },
]
const extRows = [draftRowFromEntry(extBase[0], VBALL)]
assert.deepEqual(diffRoster(extBase, extRows, VBALL), [], '基线缺失的行不生成 remove 事件')
assert.equal(rosterPendingState(extBase, extRows, VBALL, '').removedIds.size, 0, '外部新增行不算待删除')
extRows[0].__removed = true
assert.deepEqual(diffRoster(extBase, extRows, VBALL), [{ type: 'remove', id: 'p1' }])
const removedState = rosterPendingState(extBase, extRows, VBALL, '')
assert.equal(removedState.removedIds.has('p1'), true)
assert.equal(removedState.eventCount, 1)
ok('remove 语义收敛为显式删除，父页面追加行不误报')

// 24. 提交后基线乐观推进：父页面 :entries 还没回写时也不会把刚应用的编辑回滚
const syncBase = [
  { id: 'p1', name: '队员甲', number: 1, captain: false, libero: false },
  { id: 'p2', name: '队员乙', number: 2, captain: false, libero: false },
  { id: 'p3', name: '队员丙', number: 3, captain: false, libero: false },
]
const syncRows = syncBase.map((e) => draftRowFromEntry(e, VBALL))
syncRows[0].name = '队员甲改'
syncRows[1].__removed = true
syncRows.push(draftRowFromPaste({ name: '队员丁', number: 4 }, 'new-5'))
const syncEvents = diffRoster(syncBase, syncRows, VBALL)
assert.equal(syncEvents.length, 3)
const advanced = applyChangeEvents(syncBase, syncEvents, 0)
assert.equal(advanced.base.length, 3, '删除一行、新增一行，总数不变')
assert.equal(advanced.base.find((e) => e.id === 'p1').name, '队员甲改', '已提交的姓名留在基线里')
assert.equal(advanced.base.some((e) => e.id === 'p2'), false)
const newTmp = advanced.base.find((e) => String(e.id).startsWith('tmp-'))
assert.equal(newTmp.name, '队员丁')
assert.equal(newTmp.number, 4, '乐观条目也要保住号码')
assert.equal(newTmp.__optimistic, true, '已提交的临时行要标记为已确认')
assert.equal(isPendingAdd(newTmp), false)
assert.equal(isPendingAdd({ id: 'new-3' }), true)
// 用推进后的基线重建草稿（组件 reseed 的做法），不应再有任何差异，也不会把旧姓名重新提交
const reborn = advanced.base.map((e) => draftRowFromEntry(e, VBALL))
assert.deepEqual(diffRoster(advanced.base, reborn, VBALL), [], '提交后重复 diff 必须为空')
assert.equal(rosterPendingState(advanced.base, reborn, VBALL, '').unapplied, false)
// 用户在这期间又改了草稿：改动留在草稿上，粘贴/提交都用新值做基线
reborn[0].name = '队员甲改二次'
const second = diffRoster(advanced.base, reborn, VBALL)
assert.deepEqual(second, [{ type: 'edit', id: 'p1', values: { name: '队员甲改二次' } }])
assert.equal(JSON.stringify(second).includes('队员甲改二次'), true, '基线已是提交结果，不会滚回原始姓名')
// 临时行被再次编辑时按 edit 提交（不是重复 add），等父页面回写真实 id 后自然接管
const tmpRow = reborn.find((r) => String(r.id).startsWith('tmp-'))
tmpRow.name = '队员丁改名'
assert.deepEqual(diffRoster(advanced.base, reborn, VBALL).filter((e) => String(e.id).startsWith('tmp-')), [
  { type: 'edit', id: 'tmp-1', values: { name: '队员丁改名' } },
])
ok('提交后乐观推进基线，不回滚、不重复 add')

// 25. 未点过的队长/自由人不写进 add（不冒充人工确认），点过才声明
const blankV2 = draftRowBlank('new-1', VBALL)
assert.equal('captain' in addPayloadFromRow(blankV2, VBALL), false)
assert.equal('libero' in addPayloadFromRow(blankV2, VBALL), false)
blankV2.name = '队员戊'
blankV2.number = '12'
blankV2.captain = true
blankV2.__set = ['captain']
assert.deepEqual(addPayloadFromRow(blankV2, VBALL), { name: '队员戊', number: 12, captain: true })
// edit 仍只带真实变更字段：勾自由人不会顺带声明队长
const editBase = [{ id: 'p1', name: '队员甲', number: 1, captain: false, libero: false }]
const editRows = [draftRowFromEntry(editBase[0], VBALL)]
editRows[0].libero = true
assert.deepEqual(diffRoster(editBase, editRows, VBALL), [{ type: 'edit', id: 'p1', values: { libero: true } }])
ok('队长/自由人只在用户明确声明时出现在 add，edit 只带真实变更')

console.log('')
console.log('共 25 组断言全部通过')

