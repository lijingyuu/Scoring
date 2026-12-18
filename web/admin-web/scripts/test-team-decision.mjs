import assert from 'node:assert/strict'
import test from 'node:test'
import { summarizeDecision, loadDecisionRecords } from '../src/utils/teamDecision.js'

function item(id, winnerSide, left, right) {
  return { itemCode: id, childMatchId: id, winnerSide, childLeftGameWins: left, childRightGameWins: right }
}

function record(...scores) {
  return { gameScores: scores.map(([leftScore, rightScore]) => ({ leftScore, rightScore })) }
}

const items = [
  item('MS', 'left', 2, 0),
  item('WS', 'right', 1, 2),
  item('XD', 'void', 1, 0),
]

test('打平时仅请求有效子项，按两队全部有效局的总得分计算比值', async () => {
  const records = {
    MS: record([21, 12], [21, 17]),
    WS: record([16, 21], [21, 15], [19, 21]),
    XD: record([21, 0]),
  }
  const calls = []
  const loaded = await loadDecisionRecords(items, async id => {
    calls.push(id)
    return records[id]
  })
  assert.deepEqual(calls, ['MS', 'WS'])
  const stats = summarizeDecision(items, loaded)
  assert.deepEqual(stats.matches, [1, 1])
  assert.deepEqual(stats.games, [3, 2])
  assert.deepEqual(stats.points, [98, 86])
  assert.deepEqual(stats.ratios, ['1.1395', '0.8776'])
  assert.equal(stats.details[1].scores, '16:21、21:15、19:21')
  assert.equal(stats.details[2].scores, '双方退赛')
  assert.equal(stats.excluded, 1)
  assert.equal(stats.incomplete, false)
})

test('单方弃权保留该场胜负，只算真实结束的局，不算补足局', () => {
  const data = new Map([
    ['MS', { ...record([21, 12]), retiredSide: 'right' }],
    ['WS', { ...record(), retiredSide: 'left' }],
  ])
  const stats = summarizeDecision(items, data)
  assert.deepEqual(stats.matches, [1, 1])
  assert.deepEqual(stats.games, [1, 0])
  assert.deepEqual(stats.points, [21, 12])
  assert.equal(stats.incomplete, false)
  assert.equal(stats.hasRetirement, true)
})

test('五项制 2:2，按排名引擎的 HALF_UP 规则将 177/160 舍入到 1.1063', () => {
  const stats = summarizeDecision([...items, item('MD', 'left', 2, 0), item('WD', 'right', 0, 2)], new Map([
    ['MS', record([21, 12], [21, 17])],
    ['WS', record([16, 21], [21, 15], [19, 21])],
    ['MD', record([21, 15], [21, 17])],
    ['WD', record([18, 21], [19, 21])],
  ]))
  assert.deepEqual(stats.matches, [2, 2])
  assert.deepEqual(stats.games, [5, 4])
  assert.deepEqual(stats.points, [177, 160])
  assert.deepEqual(stats.ratios, ['1.1063', '0.9040'])
})

test('拉取失败不隐瞒缺失，不把部分得分显示为总分', async () => {
  const data = await loadDecisionRecords(items, async id => {
    if (id === 'WS') throw new Error('网络错误')
    return record([21, 12], [21, 18])
  })
  const stats = summarizeDecision(items, data)
  assert.deepEqual(stats.matches, [1, 1])
  assert.deepEqual(stats.games, [3, 2])
  assert.equal(stats.points, null)
  assert.equal(stats.ratios, null)
  assert.equal(stats.incomplete, true)
  assert.match(stats.details[1].scores, /未能读取/)
})

test('缺少逐局记录、缺分、胜局矛盾均不能按零分补算', () => {
  for (const report of [
    record(), record([21, 12]), record([21, null], [21, 18]),
    record([21, 15], [14, 21]), record([21, 21], [21, 0]),
  ]) {
    const stats = summarizeDecision(items, new Map([
      ['MS', report], ['WS', record([16, 21], [21, 15], [19, 21])],
    ]))
    assert.equal(stats.incomplete, true)
    assert.equal(stats.points, null)
    assert.equal(stats.ratios, null)
  }
})

test('全部作废不产生虚构比分，子场缺失不发起空 ID 请求', async () => {
  let count = 0
  const missing = item(null, 'left', null, null)
  const data = await loadDecisionRecords([items[2], missing], async () => { count++ })
  assert.equal(count, 0)
  const stats = summarizeDecision([items[2]], data)
  assert.deepEqual(stats.matches, [0, 0])
  assert.equal(stats.ratios, null)
  assert.equal(stats.incomplete, false)
  assert.equal(summarizeDecision([missing], data).games, null)
})

test('对方零得分时展示无穷大，双方同分时比值都为 1', () => {
  const stats = summarizeDecision([item('A', 'left', 1, 0)], new Map([['A', record([21, 0])]]))
  assert.deepEqual(stats.ratios, ['∞', '0.0000'])
  const equal = summarizeDecision([item('A', 'left', 1, 0), item('B', 'right', 0, 1)], new Map([
    ['A', record([21, 16])], ['B', record([16, 21])],
  ]))
  assert.deepEqual(equal.ratios, ['1.0000', '1.0000'])
})
