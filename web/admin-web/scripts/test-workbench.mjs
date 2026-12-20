// node --test scripts/test-workbench.mjs
import { recentIds, rememberVisit } from '../src/utils/recentTournaments.js'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { choiceOrder, details, entryRoute, needsAttention, progressText, statusText, urgency } from '../src/utils/workbench.js'

test('ordinary lists and incomplete targets never imply an active match', () => {
  assert.deepEqual(entryRoute({ id: 't', status: 1 }), { path: '/tournaments/t' })
  assert.deepEqual(entryRoute({ id: 't', recommendedTarget: 'LIVE' }), { path: '/tournaments/t' })
  assert.equal(needsAttention({ status: 1 }), false)
  assert.equal(needsAttention({ state: 'CLAIMED' }), false)
  assert.equal(statusText({ status: 1 }), '赛程开放')
  assert.equal(progressText({}), '')
  assert.equal(details({ state: 'UNKNOWN', pointMode: false, generatedMatchCount: 3 }), '已生成赛程')
})

test('explicit division wins over the recommendation and a tie requires selection', () => {
  const item = { id: 'a/b', recommendedTarget: 'CHOOSE' }
  assert.equal(entryRoute(item), null)
  const path = '/tournaments/a%2Fb'
  const divisionId = 'A'
  for (const [recommendedTarget, expected] of [
    ['OVERVIEW', { path, query: { divisionId } }],
    ['LIVE', { path, query: { view: 'live', divisionId } }],
    ['RANKINGS', { path: path + '/schedule', query: { view: 'rankings', divisionId } }],
    ['BRACKET', { path: path + '/schedule', query: { divisionId } }],
  ]) {
    assert.deepEqual(entryRoute(item, { recommendedTarget, divisionId }), expected)
    assert.deepEqual(entryRoute({ ...item, recommendedTarget, recommendedDivisionId: divisionId }), expected)
  }
})

test('priority and progress distinguish urgent work from settled results', () => {
  const states = ['VERIFY', 'SETTLE', 'PROMOTE', 'SCORING', 'STARTED', 'READY']
  assert.deepEqual([...states].reverse().sort((a, b) => urgency({ state: a }) - urgency({ state: b })), states)
  assert.equal(details({ verificationCount: 1, pendingSettlementCount: 2 }), '1 场待核实 · 2 场待结算')
  assert.equal(progressText({ generatedMatchCount: 12, finishedMatchCount: 7 }), '已完成 7/12 场')
  assert.equal(statusText({ state: 'READY', divisions: [{ state: 'FINISHED' }, { state: 'READY' }] }), '部分组别已结束')
})

// R6-06 专项回归：组别选择弹窗排序（choiceOrder 不改动 urgency 业务语义）
test('dialog ranks tied top-priority divisions before finished results', () => {
  const jia = { divisionId: 'jia', name: '甲组', state: 'FINISHED', recommendedTarget: 'BRACKET' }
  const yi = { divisionId: 'yi', name: '乙组', state: 'READY', recommendedTarget: 'OVERVIEW' }
  const bing = { divisionId: 'bing', name: '丙组', state: 'READY', recommendedTarget: 'OVERVIEW' }
  // C20：乙、丙（与赛事 state 相同）置顶，已结束的甲组靠后
  assert.deepEqual(choiceOrder([jia, yi, bing], 'READY').map(d => d.name), ['乙组', '丙组', '甲组'])
  // C21：并列 CLAIMED 同样置顶
  const claimedYi = { ...yi, state: 'CLAIMED' }
  const claimedBing = { ...bing, state: 'CLAIMED' }
  assert.deepEqual(choiceOrder([jia, claimedYi, claimedBing], 'CLAIMED').map(d => d.name), ['乙组', '丙组', '甲组'])
  // C28：全部 READY 保持原始稳定顺序
  const readyJia = { ...jia, state: 'READY', recommendedTarget: 'OVERVIEW' }
  assert.deepEqual(choiceOrder([readyJia, yi, bing], 'READY').map(d => d.name), ['甲组', '乙组', '丙组'])
  // 全部 FINISHED 同样保持原始顺序
  const finishedYi = { ...yi, state: 'FINISHED', recommendedTarget: 'BRACKET' }
  const finishedBing = { ...bing, state: 'FINISHED', recommendedTarget: 'BRACKET' }
  assert.deepEqual(choiceOrder([jia, finishedYi, finishedBing], 'FINISHED').map(d => d.name), ['甲组', '乙组', '丙组'])
  // 与赛事 state 相同的 UNKNOWN 置顶，其余按完整九级优先级排列：VERIFY > SCORING > FINISHED
  const verify = { divisionId: 'v', state: 'VERIFY', recommendedTarget: 'LIVE' }
  const scoring = { divisionId: 's', state: 'SCORING', recommendedTarget: 'LIVE' }
  const unknown = { divisionId: 'u', state: 'UNKNOWN', recommendedTarget: 'OVERVIEW' }
  assert.deepEqual(choiceOrder([jia, unknown, scoring, verify], 'UNKNOWN').map(d => d.state),
    ['UNKNOWN', 'VERIFY', 'SCORING', 'FINISHED'])
  // 与赛事 state 相同的未知状态组别同样置顶，其余保持优先级顺序
  const alien = { divisionId: 'x', state: 'SOMETHING_NEW' }
  assert.deepEqual(choiceOrder([jia, alien], 'SOMETHING_NEW').map(d => d.divisionId), ['x', 'jia'])
})

// R6-06-03 导航边界：CHOOSE 不得成为真实路由；指定组别仍按其自身目标跳转
test('choose never becomes a route and division entries keep their own targets', () => {
  const item = { id: 't1', recommendedTarget: 'CHOOSE', recommendedDivisionId: null }
  assert.equal(entryRoute(item), null)
  assert.equal(entryRoute(item, { recommendedTarget: 'CHOOSE', divisionId: 'd1' }), null)
  // 乙组 READY → 概览；甲组 FINISHED 循环赛 → 排名；淘汰赛 → 赛果
  assert.deepEqual(entryRoute(item, { recommendedTarget: 'OVERVIEW', divisionId: 'yi' }),
    { path: '/tournaments/t1', query: { divisionId: 'yi' } })
  assert.deepEqual(entryRoute(item, { recommendedTarget: 'RANKINGS', divisionId: 'jia' }),
    { path: '/tournaments/t1/schedule', query: { view: 'rankings', divisionId: 'jia' } })
  assert.deepEqual(entryRoute(item, { recommendedTarget: 'BRACKET', divisionId: 'jia' }),
    { path: '/tournaments/t1/schedule', query: { divisionId: 'jia' } })
  assert.deepEqual(entryRoute(item, { recommendedTarget: 'LIVE', divisionId: 'bing' }),
    { path: '/tournaments/t1', query: { view: 'live', divisionId: 'bing' } })
  // 无推荐组别 ID 的 LIVE 不得伪装成现场入口（保持原有兜底为概览地址）
  assert.deepEqual(entryRoute({ id: 't1', recommendedTarget: 'LIVE' }), { path: '/tournaments/t1' })
})

test('recent visits are distinct, scoped to the account and limited to five', () => {
  const store = new Map([['eunomia.last.a', '1234567890123456789']])
  const original = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
  Object.defineProperty(globalThis, 'localStorage', { configurable: true, value: {
    getItem: key => store.get(key), setItem: (key, value) => store.set(key, value),
  } })
  try {
    assert.deepEqual(recentIds('a'), ['1234567890123456789'])
    for (const id of ['1', '2', '3', '4', '5', '2']) rememberVisit('a', { id })
    rememberVisit('a', { id: '6', archived: true })
    assert.deepEqual(recentIds('a'), ['2', '5', '4', '3', '1'])
    assert.deepEqual(recentIds('b'), [])
  } finally {
    if (original) Object.defineProperty(globalThis, 'localStorage', original)
    else delete globalThis.localStorage
  }
})
