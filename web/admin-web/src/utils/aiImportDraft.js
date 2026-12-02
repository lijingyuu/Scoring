// AI 一键建赛（tournament-import）草稿工具：中间 Schema v1.0 的读取、补录/确认/分歧落值、
// 队长收敛、组别排除与 §8.5 阻断清单的本地即时预校验。
// 口径对齐 docs/API接口.md §11 与 docs/数据库.md §3.12（原 AI 导入中间 Schema 文档已归档，见 git 历史）§2/§5/§6.1/§8.4/§8.5；
// 服务端提交时会复算全部校验（前端结果仅用于即时反馈，提交后以服务端 blockings 为准）。
import { RANKING_CRITERION_VALUES } from './rankingOptions.js'

export const RANKING_TEMPLATES = [
  { value: '', label: '（留空，后端按运动兜底）' },
  { value: 'BADMINTON_COMMON_1', label: '羽毛球通用' },
  { value: 'BADMINTON_TEAM_COMMON_1', label: '羽毛球团体' },
  { value: 'BADMINTON_RELAY_COMMON_1', label: '羽毛球接力' },
  { value: 'VOLLEYBALL_COMMON_1', label: '排球' },
]

export const CUSTOM_ITEM_TYPES = [
  { value: 'MS', label: '男单' },
  { value: 'WS', label: '女单' },
  { value: 'MD', label: '男双' },
  { value: 'WD', label: '女双' },
  { value: 'XD', label: '混双' },
  { value: 'S', label: '单打（不限性别）' },
  { value: 'D', label: '双打（不限性别）' },
]

const FIELD_LABELS = {
  sportType: '运动项目',
  participantType: '参赛形态',
  name: '姓名',
  location: '地点',
  playerCount: '每方人数',
  seed: '种子',
  members: '双打成员',
  jerseyNumber: '球衣号码',
  libero: '自由人',
  captain: '队长',
  tournamentType: '赛制类型',
  knockoutSlots: '淘汰签位',
  knockoutRounds: '淘汰轮数',
  qualifiersPerGroup: '每组出线',
  roundRobinRounds: '循环轮数',
  rankingPriorities: '排名优先级',
  thirdPlaceEnabled: '季军赛',
  drawMode: '签表模式',
  groups: '手写分组',
}

const TYPE_LABELS = { 0: '纯淘汰', 1: '小组+淘汰', 2: '循环赛' }

export function isWrapper(x) {
  return !!x && typeof x === 'object' && 'value' in x && 'confidence' in x
}

export function wrappedValue(w) {
  return isWrapper(w) ? w.value : null
}

export function typeLabel(type) {
  return TYPE_LABELS[Number(type)] || `类型${type}`
}

/** 'divisions[0].players[2].seed' → ['divisions', 0, 'players', 2, 'seed'] */
export function parsePath(path) {
  const parts = []
  for (const seg of String(path || '').split('.')) {
    const match = seg.match(/^(\w+)((?:\[\d+\])*)$/)
    if (!match) continue
    parts.push(match[1])
    for (const bracket of match[2].match(/\[(\d+)\]/g) || []) {
      parts.push(Number(bracket.slice(1, -1)))
    }
  }
  return parts
}

function resolveParts(draft, parts) {
  let cur = draft
  for (const part of parts) {
    if (cur == null) return null
    cur = cur[part]
  }
  return cur
}

export function getWrapper(draft, path) {
  return resolveParts(draft, parsePath(path))
}

function setByPath(draft, path, node) {
  const parts = parsePath(path)
  const parent = resolveParts(draft, parts.slice(0, -1))
  if (parent && typeof parent === 'object') parent[parts[parts.length - 1]] = node
}

function clone(value) {
  return value == null ? value : JSON.parse(JSON.stringify(value))
}

function evidenceOfWrapper(w) {
  if (isWrapper(w) && Array.isArray(w.evidence) && w.evidence.length) return clone(w.evidence)
  return null
}

/**
 * evidence 继承（Schema §2 增补段）：补录字段无自有出处，借最近包裹实体的 evidence，
 * 满足校验器「confidence ∈ {high, low} ⇒ evidence 非空」的配对规则。
 */
export function contextEvidenceOf(draft, path) {
  const parts = parsePath(path)
  const field = parts[parts.length - 1]
  // 倒数第二个字符串段才是实体集合名（数字下标是数组索引，末段是字段名）
  const holderKey = [...parts.slice(0, -1)].reverse().find((part) => typeof part === 'string')
  const holder = () => resolveParts(draft, parts.slice(0, -1))
  if ((holderKey === 'players' || holderKey === 'members') && field !== 'name') {
    const ev = evidenceOfWrapper(holder()?.name)
    if (ev) return ev
  }
  if ((holderKey === 'teams' || holderKey === 'divisions' || holderKey === 'tournament') && field !== 'name') {
    const ev = evidenceOfWrapper(holder()?.name)
    if (ev) return ev
  }
  if (holderKey === 'ruleMapping') {
    const evidence = holder()?.evidence
    if (Array.isArray(evidence) && evidence.length) return clone(evidence)
  }
  return []
}

/** null 补录：填值 + 置 high + 无自有出处时继承上下文出处（配对规则友好） */
export function fillNullValue(draft, path, value) {
  const current = getWrapper(draft, path)
  const evidence = current && Array.isArray(current.evidence) && current.evidence.length
    ? clone(current.evidence)
    : contextEvidenceOf(draft, path)
  const node = { value, confidence: 'high', evidence }
  if (isWrapper(current)) Object.assign(current, node)
  else setByPath(draft, path, node)
}

/**
 * 清空 Wrapped 字段为「未识别」：value/confidence 置 null，**保留 evidence 原值**
 * （红线：出处可追溯；清值不等于抹出处）。无 wrapper 时无操作。
 */
export function unsetWrapped(draft, path) {
  const wrapper = getWrapper(draft, path)
  if (!isWrapper(wrapper)) return
  wrapper.value = null
  wrapper.confidence = null
}

// ---------------------------------------------------------------------------
// 裸值 rule.* 编辑通道（Schema §5.4：rule / roundRules[].rule 为裸值对象，
// 严禁写入 {value,confidence,evidence}，否则 PUT 持久化后的 Jackson 反序列化会失败）
// ---------------------------------------------------------------------------

export const RULE_FIELDS = ['bestOf', 'gamesToWin', 'pointsToWin', 'decidingPointsToWin',
  'enableDeuce', 'capPoint', 'forceFullGames']

export const RULE_FIELD_LABELS = {
  bestOf: '局数 bestOf',
  gamesToWin: '胜局数 gamesToWin',
  pointsToWin: '获胜分 pointsToWin',
  decidingPointsToWin: '决胜分 decidingPointsToWin',
  enableDeuce: '追分 enableDeuce',
  capPoint: '封顶分 capPoint',
  forceFullGames: '打满三局 forceFullGames',
}

/** 按运动的计分默认值（来源 DraftConverter:50-58 / Factory:81-88，仅作预览与显式填充） */
export const SPORT_RULE_DEFAULTS = {
  0: { bestOf: 3, gamesToWin: 2, pointsToWin: 21, decidingPointsToWin: null, enableDeuce: true, capPoint: 30, forceFullGames: false },
  1: { bestOf: 3, gamesToWin: 2, pointsToWin: 25, decidingPointsToWin: 15, enableDeuce: true, capPoint: 99, forceFullGames: false },
}

export function ruleDefaultsForSport(sport) {
  return SPORT_RULE_DEFAULTS[Number(sport)] || SPORT_RULE_DEFAULTS[0]
}

/** 保证 rm.rule 是裸值对象（不套 wrapper） */
export function ensureRule(rm) {
  if (!rm || typeof rm !== 'object') return null
  if (!rm.rule || typeof rm.rule !== 'object' || isWrapper(rm.rule)) rm.rule = {}
  return rm.rule
}

/** 裸值 setter：直接赋 rm.rule[field]（roundRules 同理用 setRoundRuleField） */
export function setRuleField(rm, field, value) {
  if (!RULE_FIELDS.includes(field)) return false
  const rule = ensureRule(rm)
  if (!rule) return false
  rule[field] = value
  return true
}

/** 裸值 setter：rm.roundRules[index].rule[field] */
export function setRoundRuleField(rm, index, field, value) {
  if (!RULE_FIELDS.includes(field)) return false
  const entry = Array.isArray(rm?.roundRules) ? rm.roundRules[index] : null
  if (!entry || typeof entry !== 'object') return false
  if (!entry.rule || typeof entry.rule !== 'object' || isWrapper(entry.rule)) entry.rule = {}
  entry.rule[field] = value
  return true
}

export function setRoundRules(rm, list) {
  if (!rm || typeof rm !== 'object') return false
  rm.roundRules = Array.isArray(list) ? list : []
  return true
}

export function clearRoundRules(rm) {
  return setRoundRules(rm, [])
}

/** 大于等于 n 的最小 2 的幂的指数（type0 缺省轮数，与 DraftConverter:238-240 同口径） */
export function ceilLog2(n) {
  const count = Number(n)
  if (!Number.isFinite(count) || count < 2) return null
  let capacity = 1
  let rounds = 0
  while (capacity < count) {
    capacity *= 2
    rounds += 1
  }
  return rounds
}

/** 低置信「确认无误」：confidence low→high（经草稿保存持久化，Schema §2 复核语义） */
export function confirmLow(draft, path) {
  const w = getWrapper(draft, path)
  if (isWrapper(w) && w.confidence === 'low') w.confidence = 'high'
}

/**
 * 裸值 rule.* 分歧路径解析：
 *   'divisions[0].ruleMapping.rule.bestOf' → { rmPath: 'divisions[0].ruleMapping', field: 'bestOf', roundIndex: null }
 *   'ruleMapping.roundRules[1].rule.deuce' → { rmPath: 'ruleMapping', field: 'deuce', roundIndex: 1 }
 * @returns {{rmPath: string, field: string, roundIndex: number|null}|null}
 */
function parseRuleDisagreementPath(path) {
  const match = String(path).match(/^(.*)\.rule\.(\w+)$/)
  if (!match) return null
  const [, prefix, field] = match
  const roundMatch = prefix.match(/^(.*)\.roundRules\[(\d+)\]$/)
  if (roundMatch) {
    return { rmPath: roundMatch[1], roundIndex: Number(roundMatch[2]), field }
  }
  return { rmPath: prefix, roundIndex: null, field }
}

/** 双模型分歧点选：按 path 路由到裸值 setter / 纯赋值 / Wrapped 补录，并记录 resolution */
export function applyDisagreement(draft, disagreement, pick) {
  if (!disagreement || !disagreement.path) return
  const path = disagreement.path
  const value = pick === 'ds' ? disagreement.ds : disagreement.glm
  if (/(^|\.)status$/.test(path)) {
    // 后端 crossCheckRuleMapping 对 .status 生成裸字符串分歧（ExtractionOrchestrator:2478-2480）
    const rm = getWrapper(draft, path.replace(/\.status$/, ''))
    if (rm && typeof rm === 'object') rm.status = value
  } else {
    const rulePath = parseRuleDisagreementPath(path)
    if (rulePath) {
      // .rule.<field> / .roundRules[i].rule.<field> 为裸值对象，严禁 wrapper（Jackson 反序列化会失败）
      const rm = getWrapper(draft, rulePath.rmPath)
      if (rm && typeof rm === 'object') {
        if (rulePath.roundIndex == null) setRuleField(rm, rulePath.field, value)
        else setRoundRuleField(rm, rulePath.roundIndex, rulePath.field, value)
      }
    } else if (/\.(rule|roundRules|roundRules\[\d+\])$/.test(path)) {
      // 整体分歧（rule/roundRules/单条作用域）只有「有值 / 共N条 / 0:0」这类展示文案，
      // 无可落值语义；仅标记 resolution，不得把 wrapper 写进裸值对象或数组元素
    } else {
      fillNullValue(draft, path, value)
    }
  }
  disagreement.resolution = pick
}

/**
 * 手动确认/修正字段值后回填分歧 resolution（Schema：'manual'）。
 * 仅精确 path 匹配，不做父子 path 级联；数组级 path 不走此入口（无就地解决语义）。
 */
export function resolveDisagreementByPath(draft, path) {
  const list = draft?.crossCheck?.disagreements
  if (!path || !Array.isArray(list)) return
  for (const item of list) {
    if (item && item.path === path && !item.resolution) item.resolution = 'manual'
  }
}

/** 队长收敛/点选（§5.3：每队恰 1 名，0 名点选、多名收敛，不自动指定） */
export function setTeamCaptain(draft, teamIndex, memberIndex) {
  const team = draft?.teams?.[teamIndex]
  if (!team || !Array.isArray(team.members)) return
  team.members.forEach((member, mi) => {
    const current = member.captain
    const evidence = current && Array.isArray(current.evidence) && current.evidence.length
      ? clone(current.evidence)
      : (evidenceOfWrapper(member.name) || [])
    member.captain = { value: mi === memberIndex, confidence: 'high', evidence }
  })
}

/**
 * 一键设队长（默认名单第一位）：仅由用户主动点击触发，非加载时静默自动（§5.3 不自动指定）。
 * 逐队将第一位成员置 captain=true、其余 false（形态同 setTeamCaptain），并回填 captain 分歧。
 * 空队、excluded 队伍跳过；形态 A 的 players 无 captain 字段，不涉及。
 * @returns {number} 实际设置的队数
 */
export function setAllCaptainsDefault(draft) {
  const teams = Array.isArray(draft?.teams) ? draft.teams : []
  let count = 0
  teams.forEach((team, k) => {
    const members = Array.isArray(team?.members) ? team.members : []
    if (!members.length || team?.excluded === true) return
    setTeamCaptain(draft, k, 0)
    members.forEach((member, mi) => {
      resolveDisagreementByPath(draft, `teams[${k}].members[${mi}].captain`)
    })
    count += 1
  })
  return count
}

/** 「该组别暂不导入」：置 excluded=true（用户操作字段，excluded 组别不参与阻断计数） */
export function setDivisionExcluded(draft, divisionIndex, excluded) {
  const division = draft?.divisions?.[divisionIndex]
  if (division) division.excluded = !!excluded
}

export function isDivisionExcluded(draft, divisionIndex) {
  return !!(draft?.divisions?.[divisionIndex] && draft.divisions[divisionIndex].excluded)
}

export function divisionDisplayName(draft, index) {
  const division = draft?.divisions?.[index]
  return (division && wrappedValue(division.name)) || `组别${index + 1}`
}

/** NEAR_MATCH「我已确认取舍」：人工确认修改后映射被接受，按 §6.1 解除阻断 */
export function acceptNearMatch(draft, pathOfRuleMapping) {
  const rm = getWrapper(draft, pathOfRuleMapping)
  if (rm && typeof rm === 'object' && rm.status === 'NEAR_MATCH') rm.status = 'OK'
}

/** crossCheck.disagreements → Map<path, disagreement>（含已定值，供格子展示「已定值」角标） */
export function disagreementMap(draft) {
  const map = new Map()
  const list = draft?.crossCheck?.disagreements
  if (Array.isArray(list)) {
    for (const item of list) {
      if (item && item.path) map.set(item.path, item)
    }
  }
  return map
}

/** 遍历全部 AI 抽取包装字段：{ path, field, wrapper, label, divisionIndex, teamIndex, required } */
export function walkWrappers(draft, options = {}) {
  const entries = []
  if (!draft || typeof draft !== 'object') return entries
  const push = (path, field, wrapper, label, extra = {}) => {
    entries.push({ path, field, wrapper, label, required: false, ...extra })
  }
  const ruleFields = ['tournamentType', 'knockoutSlots', 'knockoutRounds', 'qualifiersPerGroup',
    'roundRobinRounds', 'rankingPriorities', 'thirdPlaceEnabled', 'drawMode', 'groups']

  push('sportType', 'sportType', draft.sportType, '运动项目', { required: true })
  push('participantType', 'participantType', draft.participantType, '参赛形态', { required: true })
  push('tournament.name', 'name', draft.tournament?.name, '赛事名称', { required: true })
  push('tournament.location', 'location', draft.tournament?.location, '地点')

  const walkRuleMapping = (rm, labelPrefix, pathPrefix, divisionIndex) => {
    if (!rm || typeof rm !== 'object') return
    for (const field of ruleFields) {
      push(`${pathPrefix}.${field}`, field, rm[field], `${labelPrefix} · ${FIELD_LABELS[field]}`,
        { required: field === 'tournamentType', divisionIndex })
    }
  }

  ;(Array.isArray(draft.divisions) ? draft.divisions : []).forEach((division, i) => {
    const divName = wrappedValue(division?.name) || `组别${i + 1}`
    push(`divisions[${i}].name`, 'name', division?.name, `${divName} · 组别名`, { required: true, divisionIndex: i })
    push(`divisions[${i}].playerCount`, 'playerCount', division?.playerCount, `${divName} · 每方人数`, { divisionIndex: i })
    ;(Array.isArray(division?.players) ? division.players : []).forEach((player, j) => {
      const playerName = wrappedValue(player?.name) || `第${j + 1}位`
      push(`divisions[${i}].players[${j}].name`, 'name', player?.name, `${divName} · ${playerName} · 姓名`,
        { required: true, divisionIndex: i })
      push(`divisions[${i}].players[${j}].seed`, 'seed', player?.seed, `${divName} · ${playerName} · 种子`,
        { divisionIndex: i })
    })
    walkRuleMapping(division?.ruleMapping, divName, `divisions[${i}].ruleMapping`, i)
  })

  ;(Array.isArray(draft.teams) ? draft.teams : []).forEach((team, k) => {
    const teamName = wrappedValue(team?.name) || `队伍${k + 1}`
    push(`teams[${k}].name`, 'name', team?.name, `${teamName} · 队伍名`, { required: true, teamIndex: k })
    push(`teams[${k}].seed`, 'seed', team?.seed, `${teamName} · 种子`, { teamIndex: k })
    ;(Array.isArray(team?.members) ? team.members : []).forEach((member, m) => {
      const memberName = wrappedValue(member?.name) || `队员${m + 1}`
      push(`teams[${k}].members[${m}].name`, 'name', member?.name, `${teamName} · ${memberName} · 姓名`,
        { required: true, teamIndex: k })
      push(`teams[${k}].members[${m}].jerseyNumber`, 'jerseyNumber', member?.jerseyNumber,
        `${teamName} · ${memberName} · 球衣号码`, { teamIndex: k }) // 排球必填阻断由队伍级校验给更友好文案
      push(`teams[${k}].members[${m}].libero`, 'libero', member?.libero,
        `${teamName} · ${memberName} · 自由人`, { teamIndex: k })
      push(`teams[${k}].members[${m}].captain`, 'captain', member?.captain,
        `${teamName} · ${memberName} · 队长`, { teamIndex: k })
    })
  })

  walkRuleMapping(draft.ruleMapping, '整赛规则映射', 'ruleMapping')
  return entries
}

// ---------------------------------------------------------------------------
// 规则块（ruleMapping）纯函数：作用域推导、覆盖校验、默认填充、值域预校验
// ---------------------------------------------------------------------------

/** 参赛方数量：形态 A 取 divisions[i].players.length，形态 B 取 teams.length */
export function participantsForRuleMapping(draft, rmPath) {
  const parts = parsePath(rmPath)
  if (parts[0] === 'divisions' && typeof parts[1] === 'number') {
    return Array.isArray(draft?.divisions?.[parts[1]]?.players) ? draft.divisions[parts[1]].players.length : 0
  }
  return Array.isArray(draft?.teams) ? draft.teams.length : 0
}

function roundScopeLabel(capacity, round) {
  const from = capacity / (2 ** (round - 1))
  const to = from / 2
  return to === 1 ? '决赛' : `${from}进${to}`
}

/**
 * 期望分轮作用域（镜像 DraftValidator:684-714）：
 * type1 = (0,0) ∪ (1..log2(slots))，slots 缺省 8；type0 = (1..rounds)，rounds 缺省按人数向上取幂。
 * @returns {{scopes: Array<{stageType:number,roundNum:number,key:string,label:string}>, error: string}}
 */
export function expectedRoundRuleScopes(type, slots, rounds, participants) {
  const scopes = []
  const value = Number(type)
  if (value === 1) {
    const capacity = slots == null ? 8 : Number(slots)
    if (!Number.isInteger(capacity) || capacity < 2 || (capacity & (capacity - 1)) !== 0) {
      return { scopes: [], error: `淘汰签位非法（${slots}），无法推定期望的分轮覆盖` }
    }
    scopes.push({ stageType: 0, roundNum: 0, key: '0:0', label: '小组赛' })
    for (let round = 1; round <= Math.log2(capacity); round += 1) {
      scopes.push({ stageType: 1, roundNum: round, key: `1:${round}`, label: roundScopeLabel(capacity, round) })
    }
    return { scopes, error: '' }
  }
  if (value === 0) {
    let count = rounds == null ? ceilLog2(participants) : Number(rounds)
    if (count == null) {
      return { scopes: [], error: '纯淘汰赛缺少 knockoutRounds 且无法按人数推定覆盖范围' }
    }
    for (let round = 1; round <= count; round += 1) {
      scopes.push({ stageType: 1, roundNum: round, key: `1:${round}`, label: roundScopeLabel(2 ** count, round) })
    }
    return { scopes, error: '' }
  }
  return { scopes: [], error: value === 2 ? '循环赛（type=2）不支持分轮规则' : `非法赛制类型：${type}` }
}

/**
 * 覆盖校验（镜像 DraftValidator:716-756）：不重不漏、小组赛恒 (0,0)、淘汰轮从 1 起、rule 必填。
 * @returns {string[]} 错误文案（空数组 = 通过）
 */
export function validateRoundRuleCoverage(roundRules, expectedScopes) {
  const errors = []
  const expected = new Set((expectedScopes || []).map((scope) => scope.key))
  const seen = new Set()
  ;(Array.isArray(roundRules) ? roundRules : []).forEach((entry, index) => {
    const prefix = `分轮规则 #${index + 1}`
    if (!entry || entry.stageType == null) {
      errors.push(`${prefix}：缺少 stageType`)
      return
    }
    const stageType = Number(entry.stageType)
    const roundNum = entry.roundNum == null ? null : Number(entry.roundNum)
    if (stageType === 0 && roundNum !== 0) {
      errors.push(`${prefix}：小组赛作用域必须为 (stageType=0, roundNum=0)`)
      return
    }
    if (stageType === 1 && (roundNum == null || roundNum < 1)) {
      errors.push(`${prefix}：淘汰轮 roundNum 必须从 1 开始`)
      return
    }
    if (stageType !== 0 && stageType !== 1) {
      errors.push(`${prefix}：非法 stageType ${entry.stageType}`)
      return
    }
    if (!entry.rule || typeof entry.rule !== 'object') {
      errors.push(`${prefix}：缺少 rule 计分配置`)
      return
    }
    const key = `${stageType}:${roundNum}`
    if (seen.has(key)) errors.push(`${prefix}：分轮作用域重复 ${key}`)
    else seen.add(key)
  })
  expected.forEach((key) => {
    if (!seen.has(key)) errors.push(`分轮作用域缺失：${key}`)
  })
  seen.forEach((key) => {
    if (!expected.has(key)) errors.push(`多余的分轮作用域：${key}`)
  })
  return errors
}

/** 结构字段的有效 wrapper：规范位置（组别级/顶层）优先，ruleMapping 内为兜底 */
function effectiveWrapper(draft, rmPath, field, canonicalPath) {
  const canonical = canonicalPath ? getWrapper(draft, canonicalPath) : null
  // 规范位置只要存在 wrapper 即为有效（value 为 null 也要写规范位置，不能回退旧位）
  if (isWrapper(canonical)) {
    return { wrapper: canonical, path: canonicalPath }
  }
  return { wrapper: getWrapper(draft, `${rmPath}.${field}`), path: `${rmPath}.${field}` }
}

/**
 * 「全部填入默认值」：只填 null/缺省，不覆盖已有值、不改 status、不伪造 evidence。
 * rm.evidence 为空时所有 wrapper 项跳过（写 high 会触发 confidence-pairing），裸值 rule.* 照填。
 * @returns {{filled: string[], skippedNoEvidence: string[]}}
 */
export function fillRuleDefaults(draft, rmPath, sport, options = {}) {
  const result = { filled: [], skippedNoEvidence: [] }
  const rm = getWrapper(draft, rmPath)
  if (!rm || typeof rm !== 'object') return result

  const type = wrappedValue(rm.tournamentType)
  const participants = participantsForRuleMapping(draft, rmPath)
  const hasEvidence = Array.isArray(rm.evidence) && rm.evidence.length > 0

  const fillWrapped = (field, value, canonicalPath) => {
    const label = FIELD_LABELS[field] || field
    const effective = effectiveWrapper(draft, rmPath, field, canonicalPath)
    if (isWrapper(effective.wrapper) && effective.wrapper.value != null) return
    if (!hasEvidence) {
      result.skippedNoEvidence.push(label)
      return
    }
    fillNullValue(draft, effective.path, value)
    result.filled.push(label)
  }

  // 结构默认（按赛制；tournamentType 无安全缺省，不猜）
  if (type === 1) {
    fillWrapped('knockoutSlots', 8)
    fillWrapped('qualifiersPerGroup', 2)
  } else if (type === 2) {
    fillWrapped('roundRobinRounds', 1)
  } else if (type === 0) {
    const rounds = ceilLog2(participants)
    if (rounds != null) fillWrapped('knockoutRounds', rounds, options.knockoutRoundsPath)
  }
  fillWrapped('drawMode', 'auto', options.drawModePath)
  fillWrapped('thirdPlaceEnabled', false)

  // 裸值 rule.*：无出处限制，直接赋值；默认值为 null 的字段（羽毛球决胜分）不填
  const defaults = ruleDefaultsForSport(sport)
  const rule = ensureRule(rm)
  if (rule) {
    for (const field of RULE_FIELDS) {
      const value = defaults[field]
      if (value == null) continue
      if (rule[field] != null) continue
      rule[field] = value
      result.filled.push(RULE_FIELD_LABELS[field])
    }
  }
  return result
}

/** 排名优先级留空时的兜底预览序列（口径：TournamentRankingService:380-390） */
export function ruleFallbackPriorities(sport, participantType) {
  if (Number(sport) === 1) {
    return ['MATCH_WINS', 'MATCH_POINTS', 'GAME_WIN_RATE', 'POINT_WIN_RATE', 'HEAD_TO_HEAD']
  }
  if (Number(participantType) === 0) {
    // 个人羽毛球留空兜底 = BWF_BADMINTON（不是 BADMINTON_COMMON_1）
    return ['MATCH_WINS', 'NET_GAMES', 'NET_POINTS', 'HEAD_TO_HEAD']
  }
  // 团体羽毛球：默认 TEAM 模板；若提交设置选接力则改走 RELAY 序列
  return ['MATCH_WINS', 'HEAD_TO_HEAD', 'TEAM_ITEM_NET_WINS', 'TEAM_CHILD_NET_GAMES', 'TEAM_CHILD_NET_POINTS']
}

/**
 * 单个 RuleConfig 的值域校验（对齐 Factory:1359-1374 / :969-1005 / :1305-1322）。
 * groupScope=true 视作小组赛/整赛基础作用域（forceFullGames 仅在排球 BO3 小组作用域可开）。
 */
export function validateRuleValues(rule, sport, groupScope = true) {
  const errors = []
  const warnings = []
  if (!rule || typeof rule !== 'object') return { errors, warnings }
  const volleyball = Number(sport) === 1
  const defaults = ruleDefaultsForSport(sport)
  const bestOf = rule.bestOf == null ? defaults.bestOf : Number(rule.bestOf)
  const allowed = volleyball ? [3, 5] : [1, 3, 5]
  if (!allowed.includes(bestOf)) {
    errors.push(`bestOf 只能为 ${allowed.join('/')}（当前 ${rule.bestOf}）`)
  }
  if (rule.gamesToWin != null) {
    const expected = Math.floor(bestOf / 2) + 1
    if (Number(rule.gamesToWin) !== expected) {
      errors.push(`gamesToWin 必须等于 bestOf/2+1（${bestOf} 局应为 ${expected} 胜）`)
    }
  }
  const pointsToWin = rule.pointsToWin == null ? defaults.pointsToWin : Number(rule.pointsToWin)
  if (rule.pointsToWin != null && (!Number.isInteger(pointsToWin) || pointsToWin < 1 || pointsToWin > 99)) {
    errors.push('pointsToWin 须在 1..99')
  }
  const enableDeuce = rule.enableDeuce == null ? defaults.enableDeuce : Boolean(rule.enableDeuce)
  if (rule.capPoint != null) {
    const capPoint = Number(rule.capPoint)
    if (enableDeuce) {
      if (!(capPoint > pointsToWin && capPoint <= 99)) {
        errors.push(`开启追分时封顶分须满足 ${pointsToWin} < capPoint ≤ 99（当前 ${rule.capPoint}）`)
      }
    } else if (capPoint > 0 && capPoint < pointsToWin) {
      errors.push(`关闭追分时封顶分不能低于获胜分（${capPoint} < ${pointsToWin}）`)
    }
  }
  if (volleyball) {
    if (rule.decidingPointsToWin != null) {
      const deciding = Number(rule.decidingPointsToWin)
      if (!Number.isInteger(deciding) || deciding < 1 || deciding > pointsToWin) {
        errors.push(`decidingPointsToWin 须在 1..pointsToWin（1..${pointsToWin}）`)
      }
    }
    if (rule.forceFullGames === true) {
      if (!groupScope) warnings.push('淘汰轮分轮规则的「打满三局」会被系统强制关闭')
      else if (bestOf !== 3) errors.push('打满三局仅支持三局两胜（bestOf=3）')
    }
  } else {
    if (rule.decidingPointsToWin != null) warnings.push('羽毛球不适用决胜分，系统将归一为 null')
    if (rule.forceFullGames === true) warnings.push('羽毛球不支持打满三局，系统将强制关闭')
  }
  return { errors, warnings }
}

/** 判断某字段 wrapper 的 evidence 是否可继承（自有或 ruleMapping 级） */
function hasEvidenceFor(rm, wrapper) {
  if (isWrapper(wrapper) && Array.isArray(wrapper.evidence) && wrapper.evidence.length) return true
  return Array.isArray(rm?.evidence) && rm.evidence.length > 0
}

function validateGroupsCoverage(groups, participants, addIssue) {
  if (!Array.isArray(groups) || !groups.length) {
    addIssue('手写分组（manual-groups）缺少 groups 数据')
    return
  }
  const seen = new Set()
  groups.forEach((group, gi) => {
    if (!Array.isArray(group) || !group.length) {
      addIssue(`分组 #${gi + 1} 为空`)
      return
    }
    group.forEach((member) => {
      if (member == null || !Number.isInteger(Number(member))) addIssue(`分组 #${gi + 1} 含非法下标`)
      else if (Number(member) < 0 || Number(member) >= participants) addIssue(`分组下标越界：${member}（参赛方数 ${participants}）`)
      else if (seen.has(Number(member))) addIssue(`分组下标重复：${member}`)
      else seen.add(Number(member))
    })
  })
  if (seen.size < participants) addIssue(`手写分组未全覆盖：${seen.size}/${participants}`)
}

/**
 * 规则块预校验（PUT draft 不校验，工厂裸值错误仅 400 文本，故前端必须拦）。
 * 通过 addIssue 汇入 computeReview；excluded 组别由调用方跳过。
 */
function validateRuleBlock(rm, path, label, participants, sport, canonical, addIssue, addWarning) {
  const type = wrappedValue(rm.tournamentType)
  if (type == null) return // 必填缺失已由 walkWrappers 阻断
  const t = Number(type)
  if (![0, 1, 2].includes(t)) {
    addIssue(`非法赛制类型 tournamentType=${type}`)
    return
  }

  // confidence-pairing：结构 wrapper 有值但无任何可继承出处 ⇒ 阻断
  for (const field of ['tournamentType', 'knockoutSlots', 'knockoutRounds', 'qualifiersPerGroup',
    'roundRobinRounds', 'rankingPriorities', 'thirdPlaceEnabled', 'drawMode', 'groups']) {
    const wrapper = rm[field]
    if (!isWrapper(wrapper) || wrapper.confidence == null) continue
    if (wrapper.value != null && !hasEvidenceFor(rm, wrapper)) {
      addIssue(`「${FIELD_LABELS[field] || field}」有值但缺少出处（confidence-pairing）`)
    }
  }

  const slots = wrappedValue(rm.knockoutSlots)
  const qualifiers = wrappedValue(rm.qualifiersPerGroup)
  const rounds = wrappedValue(rm.knockoutRounds)
  const rrRounds = wrappedValue(rm.roundRobinRounds)
  const effectiveSlots = t === 1 ? (slots == null ? 8 : Number(slots)) : null
  const drawMode = canonical.drawMode == null ? 'auto' : String(canonical.drawMode)
  const groups = canonical.groups

  if (t === 1) {
    if (slots != null) {
      const value = Number(slots)
      if (!Number.isInteger(value) || value < 2 || (value & (value - 1)) !== 0) {
        addIssue(`淘汰签位必须是 2 的幂且 ≥2（当前 ${slots}）`)
      } else if (participants >= 2 && value > participants) {
        addIssue(`淘汰签位不能超过参赛方数（${value} > ${participants}）`)
      }
    } else if (participants >= 2 && effectiveSlots > participants) {
      // 与后端 DraftValidator:637 对齐：slots==null 不阻断（后端缺省 8 由工厂兜底），仅提示
      addWarning('未明确签位，提交时按默认 8 签落库，请核对参赛方数')
    }
  } else if (t === 0) {
    if (rounds != null) {
      const value = Number(rounds)
      if (!Number.isInteger(value) || value < 1 || value > 10) {
        addIssue(`淘汰轮数须在 1..10（当前 ${rounds}）`)
      } else if (participants >= 2) {
        const minExclusive = value === 1 ? 1 : 2 ** (value - 1)
        const maxInclusive = 2 ** value
        if (!(participants > minExclusive && participants <= maxInclusive)) {
          addIssue(`淘汰轮数与参赛方数不匹配：${participants} 个参赛方对应 ${value} 轮时应满足 >${minExclusive} 且 ≤${maxInclusive}`)
        }
      }
    }
  } else if (rrRounds != null && ![1, 2].includes(Number(rrRounds))) {
    addIssue(`循环轮数只能为 1 或 2（当前 ${rrRounds}）`)
  }

  // 出线数合法性对任意 type 都查（镜像后端 DraftValidator:647合法性查），
  // 整除/组数/单组约束仍仅 type1（后端 :651-658 同口径）。
  if (qualifiers != null) {
    const value = Number(qualifiers)
    if (![1, 2, 4].includes(value)) {
      addIssue(`每组出线数只能为 1/2/4（当前 ${qualifiers}）`)
    } else if (t === 1) {
      if (effectiveSlots % value !== 0) {
        addIssue(`签位数必须被出线数整除（${effectiveSlots} % ${value} ≠ 0）`)
      } else if (Array.isArray(groups) && groups.length && groups.length * value > effectiveSlots) {
        addIssue(`出线数×组数不能超过签位数（${value}×${groups.length} > ${effectiveSlots}）`)
      } else if (value > 2 && effectiveSlots / value !== 1) {
        // 工厂 TournamentCreationFactory:1442 强制单组，保留前端守卫
        addIssue('每组出线超过 2 名仅支持单组（大循环）赛制')
      }
    }
  }

  // drawMode / groups
  if (!['auto', 'manual', 'manual-groups'].includes(drawMode)) {
    addIssue(`签表模式非法：${drawMode}`)
  } else if (drawMode === 'manual' && t !== 0) {
    addIssue('手写签表仅支持纯淘汰赛（type=0）')
  } else if (drawMode === 'manual-groups' && t !== 1) {
    addIssue('手写分组仅支持小组+淘汰赛（type=1）')
  }
  const hasGroups = Array.isArray(groups) && groups.length > 0
  if (hasGroups && drawMode !== 'manual-groups') {
    addIssue('仅手写分组（drawMode=manual-groups）支持 groups，当前组合会被后端拒绝')
  }
  if (drawMode === 'manual-groups') validateGroupsCoverage(groups, participants, addIssue)

  // roundRules
  if (Array.isArray(rm.roundRules) && rm.roundRules.length) {
    if (t === 2) {
      addIssue('循环赛（type=2）不支持分轮规则')
    } else {
      const expected = expectedRoundRuleScopes(t, slots, rounds, participants)
      if (expected.error) {
        addIssue(expected.error)
      } else {
        validateRoundRuleCoverage(rm.roundRules, expected.scopes).forEach(addIssue)
      }
      rm.roundRules.forEach((entry, index) => {
        const groupScope = Number(entry?.stageType) === 0 && Number(entry?.roundNum) === 0
        const checked = validateRuleValues(entry?.rule, sport, groupScope)
        checked.errors.forEach((message) => addIssue(`分轮规则 #${index + 1}：${message}`))
        checked.warnings.forEach((message) => addWarning(`分轮规则 #${index + 1}：${message}`))
      })
    }
  }

  // 季军赛
  if (wrappedValue(rm.thirdPlaceEnabled) === true) {
    if (t === 2) {
      addIssue('循环赛不支持季军赛')
    } else {
      const knockoutSize = t === 1 ? effectiveSlots : participants
      if (knockoutSize < 4) addIssue(`季军赛至少需要 4 个淘汰阶段参赛单位（当前 ${knockoutSize}）`)
    }
  }

  // 排名优先级（空数组合法 = 走模板兜底，不算阻断）
  const priorities = wrappedValue(rm.rankingPriorities)
  if (Array.isArray(priorities) && priorities.length) {
    const seen = new Set()
    priorities.forEach((item) => {
      if (typeof item !== 'string' || !item) addIssue('排名优先级不能含空值')
      else if (!RANKING_CRITERION_VALUES.has(item)) addIssue(`排名优先级枚举非法：${item}`)
      else if (seen.has(item)) addIssue(`排名优先级重复：${item}`)
      else seen.add(item)
    })
  }

  // 主 rule 值域
  const checked = validateRuleValues(rm.rule, sport, true)
  checked.errors.forEach(addIssue)
  checked.warnings.forEach(addWarning)
}

function blk(label, message) {
  return { label, message }
}

function ruleStatusOf(rm) {
  return rm && typeof rm === 'object' ? rm.status : null
}

/**
 * §8.5 阻断清单本地预校验 + 置信摘要统计。excluded 组别不参与任何阻断项；
 * 全部组别被排除 ⇒ 阻断（§8.5.7）。返回：
 * { blockings[], warnings[], lows[], nullRequired[], nullOptional[], unresolved[], labelByPath }
 */
export function computeReview(draft, settings = {}) {
  const blockings = []
  const warnings = []
  const lows = []
  const nullRequired = []
  const nullOptional = []
  const unresolved = []
  const ruleIssues = {} // rmPath → 规则块内联预校验文案（阻断）

  const addRuleIssue = (rmPath, label, message) => {
    blockings.push(blk(label, message))
    if (!ruleIssues[rmPath]) ruleIssues[rmPath] = []
    ruleIssues[rmPath].push(message)
  }
  const addRuleWarning = (label, message) => warnings.push(`${label}：${message}`)

  const sport = wrappedValue(draft?.sportType)
  const participant = wrappedValue(draft?.participantType)
  const isFormA = participant === 0
  const isFormB = participant === 1
  const isVolleyball = sport === 1
  const isBadmintonTeam = sport === 0 && participant === 1

  const walkEntries = walkWrappers(draft, { volleyball: isVolleyball })
  const labelByPath = new Map(walkEntries.map((e) => [e.path, e.label]))

  // ---- §8.5.1 根字段 ----
  if (sport == null) blockings.push(blk('运动项目', 'sportType 未抽取到，无法自动建赛'))
  if (participant == null) blockings.push(blk('参赛形态', 'participantType 未抽取到，无法自动建赛'))
  if (!wrappedValue(draft?.tournament?.name)) blockings.push(blk('赛事名称', '赛事名称缺失，需补录'))

  // ---- 双模型分歧（未点选 ⇒ 阻断；数组级降级为提示；按 path 去重）----
  const disList = Array.isArray(draft?.crossCheck?.disagreements) ? draft.crossCheck.disagreements : []
  const seenDisPaths = new Set()
  for (const item of disList) {
    if (!item?.path || item.resolution || seenDisPaths.has(item.path)) continue
    seenDisPaths.add(item.path)
    // 名单/成员集合整体分歧（divisions[i].players / players[j].members / teams[i].members）：
    // 没有就地解决入口，降级为提示，避免永久阻断死锁。
    if (/\.(members|players)$/.test(item.path)) {
      const scope = /\.players$/.test(item.path) ? '参赛方数量' : '成员数量'
      warnings.push(`${scope}双模型不一致（${item.path}：主力 ${item.glm ?? '—'} / 交叉 ${item.ds ?? '—'}）：已按主力模型结果展示，请核对名单后手动修正`)
      continue
    }
    unresolved.push(item)
    blockings.push(blk(labelByPath.get(item.path) || item.path, '双模型分歧待点选'))
  }

  // ---- 包装字段：低置信未确认 / 必填缺失 ----
  for (const entry of walkEntries) {
    if (entry.divisionIndex != null && isDivisionExcluded(draft, entry.divisionIndex)) continue
    const confidence = isWrapper(entry.wrapper) ? entry.wrapper.confidence : null
    if (confidence === 'low') {
      lows.push({ path: entry.path, label: entry.label, wrapper: entry.wrapper })
      blockings.push(blk(entry.label, '低置信待确认：请「确认无误」或修正'))
    } else if (confidence == null) {
      const filled = isWrapper(entry.wrapper) && entry.wrapper.value != null
      if (entry.required && !filled) {
        nullRequired.push({ path: entry.path, label: entry.label })
        blockings.push(blk(entry.label, '缺失（null）需补录'))
      } else if (!filled) {
        nullOptional.push({ path: entry.path, label: entry.label })
      }
    }
  }

  const divisions = Array.isArray(draft?.divisions) ? draft.divisions : []
  const teams = Array.isArray(draft?.teams) ? draft.teams : []

  // ---- 形态 A（§8.5.2）----
  if (isFormA) {
    // 形态互斥（Schema §1 规则 2，镜像 DraftValidator:244）：个人赛不得出现顶层 teams 名单
    if (Array.isArray(draft?.teams) && draft.teams.length) {
      blockings.push(blk('参赛形态', '个人赛（participantType=0）不允许出现顶层 teams 名单'))
    }
    if (!divisions.length) blockings.push(blk('组别', '个人赛缺少组别（divisions 为空）'))
    const activeIndexes = divisions.map((_, i) => i).filter((i) => !isDivisionExcluded(draft, i))
    if (divisions.length && !activeIndexes.length) {
      blockings.push(blk('组别', '全部组别均已排除：至少保留一个参与导入的组别'))
    }
    for (const i of activeIndexes) {
      const division = divisions[i]
      const divName = wrappedValue(division?.name) || `组别${i + 1}`
      const players = Array.isArray(division?.players) ? division.players : []
      if (players.length < 2) blockings.push(blk(divName, `参赛方不足：至少 2 名（当前 ${players.length}）`))
      if (wrappedValue(division?.playerCount) === 2) {
        players.forEach((player, j) => {
          const size = Array.isArray(player?.members) ? player.members.length : 0
          if (size !== 2) {
            blockings.push(blk(divName, `双打组合「${wrappedValue(player?.name) || j + 1}」成员须恰 2 人（当前 ${size}）`))
          }
        })
      }
      const status = ruleStatusOf(division?.ruleMapping)
      if (!division?.ruleMapping) blockings.push(blk(divName, '缺少规则映射（ruleMapping）'))
      else {
        if (status && status !== 'OK') {
          blockings.push(blk(divName, `规则映射状态 ${status}：需确认取舍或转人工建赛`))
        }
        const rmPath = `divisions[${i}].ruleMapping`
        validateRuleBlock(
          division.ruleMapping,
          rmPath,
          divName,
          players.length,
          sport,
          {
            drawMode: wrappedValue(division.drawMode) ?? wrappedValue(division.ruleMapping.drawMode),
            groups: wrappedValue(division.groups) ?? wrappedValue(division.ruleMapping.groups),
          },
          (message) => addRuleIssue(rmPath, divName, message),
          (message) => addRuleWarning(divName, message),
        )
      }
    }
  }

  // ---- 形态 B（§8.5.3）----
  if (isFormB) {
    // 形态互斥（Schema §1 规则 2，镜像 DraftValidator:471）：团体赛不得出现 divisions 组别
    if (Array.isArray(draft?.divisions) && draft.divisions.length) {
      blockings.push(blk('参赛形态', '团体赛（participantType=1）不允许出现 divisions 组别'))
    }
    if (teams.length < 2) blockings.push(blk('队伍数量', `团体赛至少 2 支队伍（当前 ${teams.length}）`))
    const status = ruleStatusOf(draft?.ruleMapping)
    if (!draft?.ruleMapping) blockings.push(blk('整赛规则映射', '缺少规则映射（ruleMapping）'))
    else {
      if (status && status !== 'OK') blockings.push(blk('整赛规则映射', `规则映射状态 ${status}：需人工处理`))
      validateRuleBlock(
        draft.ruleMapping,
        'ruleMapping',
        '整赛规则映射',
        teams.length,
        sport,
        {
          drawMode: wrappedValue(draft.drawMode) ?? wrappedValue(draft.ruleMapping.drawMode),
          groups: wrappedValue(draft.groups) ?? wrappedValue(draft.ruleMapping.groups),
        },
        (message) => addRuleIssue('ruleMapping', '整赛规则映射', message),
        (message) => addRuleWarning('整赛规则映射', message),
      )
    }

    teams.forEach((team, k) => {
      const teamName = wrappedValue(team?.name) || `队伍${k + 1}`
      const members = Array.isArray(team?.members) ? team.members : []
      const captainCount = members.filter((m) => wrappedValue(m?.captain) === true).length
      if (captainCount === 0) blockings.push(blk(teamName, '缺少队长：请在名单中点选 1 名队长'))
      if (captainCount > 1) blockings.push(blk(teamName, `队长多于 1 名（${captainCount}）：请收敛为 1 名`))
      if (isVolleyball) {
        const seen = new Map()
        members.forEach((member, m) => {
          const num = wrappedValue(member?.jerseyNumber)
          const memberName = wrappedValue(member?.name) || `队员${m + 1}`
          if (num == null) blockings.push(blk(teamName, `「${memberName}」球衣号码缺失，需补录`))
          else if (!(Number(num) > 0)) blockings.push(blk(teamName, `「${memberName}」球衣号码须大于 0`))
          else if (seen.has(Number(num))) blockings.push(blk(teamName, `球衣号码 ${num} 重复（${seen.get(Number(num))} / ${memberName}）`))
          else seen.set(Number(num), memberName)
        })
        if (members.length < 6) blockings.push(blk(teamName, `排球每队至少 6 人（当前 ${members.length}）`))
        const ghost = members.filter((m) => wrappedValue(m?.jerseyNumber) != null || wrappedValue(m?.libero) != null)
        if (ghost.length) warnings.push(`${teamName}：羽毛球/排球形态外的号码与自由人字段将被后端按形态丢弃`)
      } else {
        const minSize = Number(settings.teamMatchTemplate) === 3 ? 3 : 2
        if (members.length < minSize) blockings.push(blk(teamName, `羽毛球每队至少 ${minSize} 人（当前 ${members.length}）`))
      }
    })

    // 接力追分 ⇒ UNMAPPABLE（§6.2 P1 预置项）
    if (isBadmintonTeam && Number(settings.teamMatchTemplate) === 2) {
      blockings.push(blk('团体模板', '接力追分赛暂不支持一键导入，请改选模板或走人工建赛'))
    }
  }

  return { blockings, warnings, lows, nullRequired, nullOptional, unresolved, labelByPath, ruleIssues }
}

/** 置信摘要 chips（实时联动） */
export function reviewChips(review) {
  return {
    low: review.lows.length,
    nullCount: review.nullRequired.length + review.nullOptional.length,
    disagreement: review.unresolved.length,
    blocking: review.blockings.length,
  }
}

/** 分轮规则作用域摘要（展示用，口径同 roundRules.js buildRoundRuleScopes：小组赛恒 (0,0)） */
export function ruleSummary(rm) {
  if (!rm || typeof rm !== 'object') return ''
  const type = wrappedValue(rm.tournamentType)
  const bits = []
  bits.push(type == null ? '赛制类型未抽取' : typeLabel(type))
  if (Number(type) === 1) {
    const slots = wrappedValue(rm.knockoutSlots)
    const qualifiers = wrappedValue(rm.qualifiersPerGroup)
    if (slots != null) bits.push(`${slots} 签`)
    if (qualifiers != null) bits.push(`每组出线 ${qualifiers}`)
  }
  if (Number(type) === 2) {
    const rounds = wrappedValue(rm.roundRobinRounds)
    bits.push(rounds === 2 ? '双循环' : '单循环')
  }
  if (Number(type) === 0) {
    const rounds = wrappedValue(rm.knockoutRounds)
    if (rounds != null) bits.push(`${rounds} 轮淘汰`)
  }
  const rule = rm.rule || {}
  const ruleBits = []
  if (rule.bestOf != null) {
    ruleBits.push(rule.gamesToWin != null ? `${rule.bestOf} 局 ${rule.gamesToWin} 胜` : `bestOf ${rule.bestOf}`)
  } else if (rule.gamesToWin != null) {
    ruleBits.push(`${rule.gamesToWin} 胜`)
  }
  if (rule.pointsToWin != null) ruleBits.push(`${rule.pointsToWin} 分`)
  if (rule.decidingPointsToWin != null) ruleBits.push(`决胜 ${rule.decidingPointsToWin}`)
  if (rule.capPoint != null) ruleBits.push(`封顶 ${rule.capPoint}`)
  if (rule.enableDeuce != null) ruleBits.push(rule.enableDeuce ? 'deuce 开' : 'deuce 关')
  if (ruleBits.length) bits.push(ruleBits.join(' / '))
  if (Array.isArray(rm.roundRules) && rm.roundRules.length) bits.push(`分轮规则 ${rm.roundRules.length} 条`)
  const third = wrappedValue(rm.thirdPlaceEnabled)
  if (third === true) bits.push('季军赛开')
  const priorities = wrappedValue(rm.rankingPriorities)
  if (Array.isArray(priorities) && priorities.length) bits.push(`排名 ${priorities.join('→')}`)
  const drawMode = wrappedValue(rm.drawMode)
  if (drawMode === 'manual-groups') bits.push('手写分组')
  return bits.join(' · ')
}

/** evidence 抽屉条目的人类可读出处头：source+ref（+sheet） */
export function evidenceHead(ev) {
  if (!ev) return ''
  const ref = ev.source === 'sheet' ? ev.ref : `#${ev.ref}`
  const sheet = ev.sheet ? ` · ${ev.sheet}` : ''
  return `${ev.source || '?'} ${ref}${sheet}`
}
