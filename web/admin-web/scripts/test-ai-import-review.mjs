import assert from 'node:assert/strict'
import { test } from 'node:test'
import {
  appendRow,
  createDraftSaver,
  editRow,
  relocateRow,
  safeReviewNotice,
  writeManual,
} from '../src/utils/aiImportReview.js'

const wrap = (value, evidence = []) => ({ value, confidence: 'high', evidence })
test('修改和跨队移动保留首次识别出处，原队后一行不会继承标记', () => {
  const evidence = [{ source: 'row', ref: 2, quote: '合成记录' }]
  const from = 'teams[0].members',
    to = 'teams[1].members'
  const draft = {
    teams: [{ members: [{ name: wrap('甲', evidence) }, { name: wrap('乙', evidence) }] }, { members: [] }],
    crossCheck: { disagreements: [{ path: from + '[0].name' }, { path: from + '[1].name' }] },
  }
  const fields = {}
  editRow(draft, fields, from, 0, { name: '甲修订', captain: true })
  editRow(draft, fields, from, 0, { name: '甲再修订' })
  editRow(draft, fields, from, 1, { number: 8 })
  assert.deepEqual(draft.teams[0].members[0].name.evidence, [])
  relocateRow(draft, fields, from, 0, to)
  assert.deepEqual(fields[to + '[0].name'].original, wrap('甲', evidence))
  assert.equal(fields[from + '[0].jerseyNumber'].value, 8)
  assert.deepEqual(
    draft.crossCheck.disagreements.map((d) => d.path),
    [to + '[0].name', from + '[0].name'],
  )
  relocateRow(draft, fields, to, 0)
  assert.deepEqual(Object.keys(fields), [from + '[0].jerseyNumber'])
})
test('删除参赛方会同步手写分组索引，不把席位给另一个人', () => {
  const draft = {
    divisions: [
      {
        groups: wrap([
          [0, 2],
          [1, 3],
        ]),
        players: [{}, {}, {}, {}],
      },
    ],
  }
  relocateRow(draft, {}, 'divisions[0].players', 1)
  assert.deepEqual(draft.divisions[0].groups.value, [[0, 1], [2]])
})
test('新队员没有虚构出处，只有办赛人指定队长才接替原队长', () => {
  const draft = { teams: [{ members: [{ captain: wrap(true) }, {}] }] },
    fields = {}
  editRow(draft, fields, 'teams[0].members', 1, { name: '新增队员' })
  assert.deepEqual(fields['teams[0].members[1].name'], { value: '新增队员', original: null })
  assert.equal(draft.teams[0].members[1].jerseyNumber, undefined)
  assert.equal(draft.teams[0].members[0].captain.value, true)
  editRow(draft, fields, 'teams[0].members', 1, { captain: true })
  assert.equal(draft.teams[0].members[0].captain.value, false)
  writeManual(draft, fields, 'teams[0].members[1].name', null)
  assert.deepEqual(draft.teams[0].members[1].name, { value: null, confidence: null, evidence: [] })
})
test('提交等待在途保存和随后发生的编辑；写失败仍为脏状态，允许重试', async () => {
  const releases = [],
    requests = [],
    states = []
  let version = 1
  const saver = createDraftSaver(
    () => version,
    (s) =>
      new Promise((resolve, reject) => {
        requests.push(s)
        releases.push({ resolve, reject })
      }),
    (s) => states.push(s),
  )
  saver.mark()
  const initial = saver.flush()
  version = 2
  saver.mark()
  const atSubmit = saver.flush()
  assert.equal(atSubmit, initial)
  assert.deepEqual(requests, [1])
  releases[0].resolve()
  await Promise.resolve()
  assert.deepEqual(requests, [1, 2])
  releases[1].reject(new Error('offline'))
  assert.equal(await atSubmit, false)
  assert.equal(saver.dirty(), true)
  const retry = saver.flush()
  releases[2].resolve()
  assert.equal(await retry, true)
  assert.equal(saver.dirty(), false)
  assert.equal(states.at(-1), 'saved')
})

test('批量添加排球队员只记录明确输入的号码和姓名', () => {
  const draft = { teams: [{ members: [] }] },
    manual = {}
  appendRow(draft, manual, 'teams[0].members', { name: '合成队员', number: 8, captain: false, libero: false })
  assert.deepEqual(Object.keys(draft.teams[0].members[0]).sort(), ['jerseyNumber', 'name'])
  assert.deepEqual(Object.keys(manual).sort(), [
    'teams[0].members[0].jerseyNumber',
    'teams[0].members[0].name',
  ])
})

test('识别提醒只显示安全归纳，不透传文件或参赛人名字',()=>{
 for(const raw of ['同名实体歧义：合成甲需人工核对','某队两次识别不一致：主力 8 / 交叉 9','字段 evidence 缺失：合成乙','未知内部提示：合成丙']) {
  const notice=safeReviewNotice(raw)
  assert.ok(notice)
  assert.doesNotMatch(notice,/合成甲|合成乙|合成丙/)
 }
})
