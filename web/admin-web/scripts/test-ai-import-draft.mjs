// Node 纯函数自测（假名假数据）：AI 一键建赛草稿工具的对齐口径回归。
// 覆盖 P1 对抗审查 Batch A 前端项 W2/W3/W5/W6/W7/W8。
import assert from 'node:assert/strict'
import {
  applyDisagreement,
  computeReview,
  fillRuleDefaults,
  getWrapper,
  isWrapper,
  unsetWrapped,
  wrappedValue,
} from '../src/utils/aiImportDraft.js'

const EV = [{ source: 'page', ref: 1, quote: '测试规程原文' }]

function w(value) {
  return { value, confidence: value == null ? null : 'high', evidence: EV }
}
function nw() {
  return { value: null, confidence: null, evidence: [] }
}

function baseRule(over = {}) {
  return {
    status: 'OK',
    evidence: EV,
    tournamentType: w(1),
    knockoutSlots: nw(),
    knockoutRounds: nw(),
    qualifiersPerGroup: nw(),
    roundRobinRounds: nw(),
    rule: { bestOf: 3, gamesToWin: 2, pointsToWin: 21, decidingPointsToWin: null, enableDeuce: true, capPoint: 30, forceFullGames: false },
    roundRules: [],
    rankingPriorities: nw(),
    thirdPlaceEnabled: nw(),
    drawMode: nw(),
    groups: nw(),
    ...over,
  }
}

function team(name, memberPrefix) {
  return {
    name: w(name),
    seed: nw(),
    members: [
      { name: w(`${memberPrefix}甲`), jerseyNumber: nw(), libero: nw(), captain: w(true) },
      { name: w(`${memberPrefix}乙`), jerseyNumber: nw(), libero: nw(), captain: w(false) },
    ],
  }
}

function formBDraft({ teams = 4, rm = baseRule() } = {}) {
  return {
    schemaVersion: 1,
    sportType: w(0),
    participantType: w(1),
    tournament: { name: w('测试团体赛'), location: nw() },
    divisions: null,
    teams: Array.from({ length: teams }, (_, i) => team(`第${i + 1}队`, `队${i + 1}`)),
    ruleMapping: rm,
    crossCheck: { disagreements: [] },
  }
}

function formADraft({ players = 2, rm = baseRule() } = {}) {
  return {
    schemaVersion: 1,
    sportType: w(0),
    participantType: w(0),
    tournament: { name: w('测试个人赛'), location: nw() },
    divisions: [{
      name: w('男子单打'),
      playerCount: w(1),
      players: Array.from({ length: players }, (_, i) => ({ name: w(`选手${i + 1}`), seed: nw() })),
      ruleMapping: rm,
    }],
    teams: null,
    ruleMapping: null,
    crossCheck: { disagreements: [] },
  }
}

function ruleBlockings(review, rmPath) {
  return review.ruleIssues[rmPath] || []
}

let passed = 0
const failures = []
function test(name, fn) {
  try {
    fn()
    passed += 1
    console.log(`  PASS ${name}`)
  } catch (error) {
    failures.push({ name, message: error.message })
    console.log(`  FAIL ${name}: ${error.message}`)
  }
}

// ---------------- W2a：type1 + slots null + 4 人 → 不阻断（降 warning） ----------------
test('W2a type1 slots=null 4 队不阻断', () => {
  const review = computeReview(formBDraft({ teams: 4 }), { teamMatchTemplate: 1 })
  const blocks = review.blockings.filter((b) => /未明确签位|按默认 8 签/.test(b.message))
  assert.equal(blocks.length, 0, 'slots==null 不应阻断（后端仅 slots!=null 校验）')
  assert.ok(review.warnings.some((message) => /未明确签位|按默认 8 签/.test(message)), '应降级为 warning 提示默认 8 签')
  assert.equal(review.blockings.length, 0, `不应有其他阻断：${JSON.stringify(review.blockings)}`)
})

// ---------------- W2b：type0 + qualifiers=3 → 任意 type 都查合法性 ----------------
test('W2b type0 qualifiers=3 阻断', () => {
  const rm = baseRule({ tournamentType: w(0), qualifiersPerGroup: w(3) })
  const review = computeReview(formBDraft({ teams: 4, rm }), { teamMatchTemplate: 1 })
  const messages = ruleBlockings(review, 'ruleMapping')
  assert.ok(messages.some((message) => /每组出线数只能为 1\/2\/4/.test(message)),
    `type0 也应校验 qualifiers 合法性：${JSON.stringify(messages)}`)
})

// ---------------- W3a：rule.* 分歧 → 裸值 setter，不套 wrapper ----------------
test('W3a rule.bestOf 分歧点选写裸值', () => {
  const draft = formBDraft()
  applyDisagreement(draft, { path: 'ruleMapping.rule.bestOf', glm: 3, ds: 5 }, 'ds')
  assert.equal(draft.ruleMapping.rule.bestOf, 5, '应直接写裸值 5')
  assert.equal(isWrapper(draft.ruleMapping.rule.bestOf), false, '不得写入 {value,confidence,evidence}')
})

// ---------------- W3b：.status 分歧 → 纯字符串赋值 ----------------
test('W3b status 分歧写字符串', () => {
  const draft = formBDraft()
  applyDisagreement(draft, { path: 'ruleMapping.status', glm: 'OK', ds: 'UNMAPPABLE' }, 'ds')
  assert.equal(draft.ruleMapping.status, 'UNMAPPABLE', 'status 应保持裸字符串')
  assert.equal(isWrapper(draft.ruleMapping.status), false, 'status 不得被包装')
})

// ---------------- W3c：roundRules[i].rule.* 分歧 → 裸值 setter ----------------
test('W3c roundRules.rule 分歧点选写裸值', () => {
  const rm = baseRule({
    roundRules: [
      { stageType: 0, roundNum: 0, rule: { bestOf: 3, gamesToWin: 2, pointsToWin: 21 } },
      { stageType: 1, roundNum: 1, rule: { bestOf: 3, gamesToWin: 2, pointsToWin: 21 } },
    ],
  })
  const draft = formADraft({ rm })
  applyDisagreement(draft, {
    path: 'divisions[0].ruleMapping.roundRules[1].rule.pointsToWin', glm: 15, ds: 21,
  }, 'glm')
  assert.equal(draft.divisions[0].ruleMapping.roundRules[1].rule.pointsToWin, 15)
  assert.equal(isWrapper(draft.divisions[0].ruleMapping.roundRules[1].rule.pointsToWin), false)
})

// ---------------- W3d：普通 Wrapped 路径仍走 fillNullValue（回归） ----------------
test('W3d 普通 Wrapped 分歧仍写 wrapper', () => {
  const draft = formADraft()
  draft.divisions[0].name = nw()
  applyDisagreement(draft, { path: 'divisions[0].name', glm: null, ds: '女子单打' }, 'ds')
  const node = draft.divisions[0].name
  assert.ok(isWrapper(node) && node.value === '女子单打' && node.confidence === 'high', '应写 Wrapped 值')
})

// ---------------- W3e：roundRules 整体/单条作用域分歧 → 只记 resolution，不污染裸值结构 ----------------
test('W3e roundRules 整体分歧不污染结构', () => {
  const rm = baseRule({ roundRules: [{ stageType: 0, roundNum: 0, rule: { bestOf: 3 } }] })
  const draft = formADraft({ rm })
  applyDisagreement(draft, { path: 'divisions[0].ruleMapping.roundRules', glm: '共1条', ds: '共2条' }, 'ds')
  applyDisagreement(draft, { path: 'divisions[0].ruleMapping.roundRules[0]', glm: '0:0', ds: '1:1' }, 'ds')
  assert.equal(draft.divisions[0].ruleMapping.roundRules.length, 1, 'roundRules 不应被替换成 wrapper 对象')
  assert.equal(draft.divisions[0].ruleMapping.roundRules[0].stageType, 0, '单条作用域保持原对象')
  assert.equal(isWrapper(draft.divisions[0].ruleMapping.roundRules), false)
})

// ---------------- W5a：形态 A 出现 teams → 阻断 ----------------
test('W5a 形态A teams 非空阻断', () => {
  const draft = formADraft()
  draft.teams = [team('混入队', '混')]
  const review = computeReview(draft, { teamMatchTemplate: 1 })
  const hit = review.blockings.find((b) => b.path === 'teams')
  assert.ok(hit && /个人赛里出现了队伍名单/.test(hit.message), '形态 A 应镜像后端 form-conflict，且定位到顶层 teams')
})

// ---------------- W5b：形态 B 出现 divisions → 阻断 ----------------
test('W5b 形态B divisions 非空阻断', () => {
  const draft = formBDraft()
  draft.divisions = [{ name: w('混入组'), players: [] }]
  const review = computeReview(draft, { teamMatchTemplate: 1 })
  const hit = review.blockings.find((b) => b.path === 'divisions')
  assert.ok(hit && /团体赛里出现了组别名单/.test(hit.message), '形态 B 应镜像后端 form-conflict，且定位到顶层 divisions')
})

// ---------------- W7a：canonical 存在但 value=null → 默认值写 canonical ----------------
test('W7a knockoutRounds 默认值写 canonical', () => {
  const draft = formADraft({ players: 3, rm: baseRule({ tournamentType: w(0) }) })
  draft.divisions[0].knockoutRounds = nw()
  fillRuleDefaults(draft, 'divisions[0].ruleMapping', 0, {
    knockoutRoundsPath: 'divisions[0].knockoutRounds',
  })
  assert.equal(wrappedValue(draft.divisions[0].knockoutRounds), 2, 'canonical 应写入默认 2 轮')
  assert.equal(wrappedValue(draft.divisions[0].ruleMapping.knockoutRounds), null, '旧位不应被写')
})

// ---------------- W7b：drawMode canonical value=null → 默认值写 canonical ----------------
test('W7b drawMode 默认值写 canonical', () => {
  const draft = formADraft()
  draft.divisions[0].drawMode = nw()
  fillRuleDefaults(draft, 'divisions[0].ruleMapping', 0, {
    drawModePath: 'divisions[0].drawMode',
  })
  assert.equal(wrappedValue(draft.divisions[0].drawMode), 'auto', 'canonical drawMode 应写 auto')
  assert.equal(wrappedValue(draft.divisions[0].ruleMapping.drawMode), null, '旧位不应被写')
})

// ---------------- W6：unsetWrapped 保留 evidence ----------------
test('W6 unsetWrapped 保留 evidence', () => {
  const draft = formBDraft()
  draft.ruleMapping.rankingPriorities = w(['MATCH_WINS'])
  const before = draft.ruleMapping.rankingPriorities.evidence
  assert.ok(Array.isArray(before) && before.length, '前置：wrapper 应带 evidence')
  unsetWrapped(draft, 'ruleMapping.rankingPriorities')
  const wrapper = getWrapper(draft, 'ruleMapping.rankingPriorities')
  assert.equal(wrapper.value, null, 'value 置 null')
  assert.equal(wrapper.confidence, null, 'confidence 置 null')
  assert.deepEqual(wrapper.evidence, before, 'evidence 必须原样保留')
})

// ---------------- W8：结构整数清空 → null 且保留 evidence ----------------
test('W8 结构整数清空为 null 保留 evidence', () => {
  const draft = formADraft({ rm: baseRule({ tournamentType: w(0), knockoutRounds: w(2) }) })
  unsetWrapped(draft, 'divisions[0].ruleMapping.knockoutRounds')
  const wrapper = draft.divisions[0].ruleMapping.knockoutRounds
  assert.equal(wrapper.value, null)
  assert.equal(wrapper.confidence, null)
  assert.deepEqual(wrapper.evidence, EV, 'evidence 保留')
})

console.log(`\nAI import draft self-test: ${passed} PASS / ${failures.length} FAIL`)
if (failures.length) {
  for (const failure of failures) console.log(`  - ${failure.name}: ${failure.message}`)
  process.exitCode = 1
}
