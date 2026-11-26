// AI 一键建赛（tournament-import）草稿工具：中间 Schema v1.0 的读取、补录/确认/分歧落值、
// 队长收敛、组别排除与 §8.5 阻断清单的本地即时预校验。
// 口径对齐 docs/plans/AI秩序册一键建赛-中间Schema-v1.0.md §2/§5/§6.1/§8.4/§8.5；
// 服务端提交时会复算全部校验（前端结果仅用于即时反馈，提交后以服务端 blockings 为准）。
import { getCriterionLabel, RANKING_CRITERION_VALUES } from './rankingOptions.js'

export const RANKING_TEMPLATES = [
  { value: '', label: '按项目默认' },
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
  { value: 'S', label: '单打' },
  { value: 'D', label: '双打' },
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
  qualifiersPerGroup: '每组出线数',
  roundRobinRounds: '循环轮数',
  rankingPriorities: '排名优先级',
  thirdPlaceEnabled: '季军赛',
  drawMode: '签表方式',
  groups: '分组名单',
}

const TYPE_LABELS = { 0: '纯淘汰', 1: '小组+淘汰', 2: '循环赛' }

export function isWrapper(x) {
  return !!x && typeof x === 'object' && 'value' in x && 'confidence' in x
}

export function wrappedValue(w) {
  return isWrapper(w) ? w.value : null
}

export function typeLabel(type) {
  return TYPE_LABELS[Number(type)] || '赛制待确认'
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
  bestOf: '每场局数',
  gamesToWin: '获胜局数',
  pointsToWin: '每局获胜分',
  decidingPointsToWin: '决胜局分数',
  enableDeuce: '平分需净胜',
  capPoint: '封顶分',
  forceFullGames: '打满三局',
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

  walkRuleMapping(draft.ruleMapping, '赛事规则', 'ruleMapping')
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
      return { scopes: [], error: `淘汰签位 ${slots} 不是逐轮翻倍的数量，无法推算每轮要配的比分` }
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
      return { scopes: [], error: '还没填淘汰轮数，也无法按人数推算，暂时核对不了分轮比分' }
    }
    for (let round = 1; round <= count; round += 1) {
      scopes.push({ stageType: 1, roundNum: round, key: `1:${round}`, label: roundScopeLabel(2 ** count, round) })
    }
    return { scopes, error: '' }
  }
  return { scopes: [], error: value === 2 ? '循环赛不需要按轮设置比分' : '赛制类型识别有误，暂时核对不了分轮比分' }
}

/** 分轮作用域键（0:0 / 1:3）的中文说法，与 expectedRoundRuleScopes 同口径 */
function roundScopeText(key) {
  if (String(key) === '0:0') return '小组赛'
  const round = Number(String(key).split(':')[1])
  return Number.isFinite(round) ? `淘汰赛第 ${round} 轮` : `淘汰赛某一轮`
}

/**
 * 覆盖校验（镜像 DraftValidator:716-756）：不重不漏、小组赛一条、淘汰轮从第一轮起、每条都要有比分。
 * @returns {Array<{field: string, message: string}>} field 供拼出可定位路径（如 roundRules[2]）
 */
export function validateRoundRuleCoverage(roundRules, expectedScopes) {
  const issues = []
  const scopes = Array.isArray(expectedScopes) ? expectedScopes : []
  const labelByKey = new Map(scopes.map((scope) => [scope.key, scope.label || roundScopeText(scope.key)]))
  const expected = new Set(scopes.map((scope) => scope.key))
  const firstIndex = new Map()
  ;(Array.isArray(roundRules) ? roundRules : []).forEach((entry, index) => {
    const field = `roundRules[${index}]`
    const at = (message) => issues.push({ field, message })
    if (!entry || entry.stageType == null) {
      at(`第 ${index + 1} 条没有写明适用的阶段`)
      return
    }
    const stageType = Number(entry.stageType)
    const roundNum = entry.roundNum == null ? null : Number(entry.roundNum)
    const name = labelByKey.get(`${stageType}:${roundNum}`) || roundScopeText(`${stageType}:${roundNum}`)
    if (stageType === 0 && roundNum !== 0) {
      at('小组赛只需要一条比分，不用再指定轮次')
      return
    }
    if (stageType === 1 && (roundNum == null || roundNum < 1)) {
      at(`第 ${index + 1} 条要写明是淘汰赛第几轮（从 1 开始）`)
      return
    }
    if (stageType !== 0 && stageType !== 1) {
      at(`第 ${index + 1} 条的适用阶段无法识别`)
      return
    }
    if (!entry.rule || typeof entry.rule !== 'object') {
      at(`第 ${index + 1} 条还没有填写比分`)
      return
    }
    const key = `${stageType}:${roundNum}`
    if (firstIndex.has(key)) {
      at(`${name}已经配过一条（第 ${firstIndex.get(key) + 1} 条），这一条是重复的`)
    } else {
      firstIndex.set(key, index)
    }
  })
  expected.forEach((key) => {
    if (!firstIndex.has(key)) {
      issues.push({ field: 'roundRules', message: `缺少「${labelByKey.get(key) || roundScopeText(key)}」的比分` })
    }
  })
  firstIndex.forEach((index, key) => {
    if (!expected.has(key)) {
      issues.push({ field: `roundRules[${index}]`, message: `赛程里没有「${roundScopeText(key)}」，这条比分需要删除` })
    }
  })
  return issues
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
 * 单个比分设置的值域校验（对齐 Factory:1359-1374 / :969-1005 / :1305-1322）。
 * groupScope=true 视作小组赛/整赛基础作用域（打满三局仅排球三局两胜的小组作用域可开）。
 * @returns {{errors: Array<{field: string, message: string}>, warnings: string[]}}
 */
export function validateRuleValues(rule, sport, groupScope = true) {
  const errors = []
  const warnings = []
  const at = (field, message) => errors.push({ field, message })
  if (!rule || typeof rule !== 'object') return { errors, warnings }
  const volleyball = Number(sport) === 1
  const defaults = ruleDefaultsForSport(sport)
  const bestOf = rule.bestOf == null ? defaults.bestOf : Number(rule.bestOf)
  const allowed = volleyball ? [3, 5] : [1, 3, 5]
  if (!allowed.includes(bestOf)) {
    at('bestOf', `每场局数只能选 ${allowed.join(' 或 ')} 局（当前 ${rule.bestOf}）`)
  }
  if (rule.gamesToWin != null) {
    const expected = Math.floor(bestOf / 2) + 1
    if (Number(rule.gamesToWin) !== expected) {
      at('gamesToWin', `${bestOf} 局制要赢满 ${expected} 局才算这场取胜（当前填 ${rule.gamesToWin} 局）`)
    }
  }
  const pointsToWin = rule.pointsToWin == null ? defaults.pointsToWin : Number(rule.pointsToWin)
  if (rule.pointsToWin != null && (!Number.isInteger(pointsToWin) || pointsToWin < 1 || pointsToWin > 99)) {
    at('pointsToWin', '每局获胜分只能填 1 到 99 的整数')
  }
  const enableDeuce = rule.enableDeuce == null ? defaults.enableDeuce : Boolean(rule.enableDeuce)
  if (rule.capPoint != null) {
    const capPoint = Number(rule.capPoint)
    if (enableDeuce) {
      if (!(capPoint > pointsToWin && capPoint <= 99)) {
        at('capPoint', `封顶分要高于每局获胜分 ${pointsToWin}、且不超过 99（当前 ${rule.capPoint}）`)
      }
    } else if (capPoint > 0 && capPoint < pointsToWin) {
      at('capPoint', `不要求平分净胜时，封顶分不能低于每局获胜分（${capPoint} 低于 ${pointsToWin}）`)
    }
  }
  if (volleyball) {
    if (rule.decidingPointsToWin != null) {
      const deciding = Number(rule.decidingPointsToWin)
      if (!Number.isInteger(deciding) || deciding < 1 || deciding > pointsToWin) {
        at('decidingPointsToWin', `决胜局分数只能填 1 到 ${pointsToWin} 的整数`)
      }
    }
    if (rule.forceFullGames === true) {
      if (!groupScope) warnings.push('淘汰赛这一条的「打满三局」不生效，提交时会自动关闭')
      else if (bestOf !== 3) at('forceFullGames', '「打满三局」只适用于三局两胜')
    }
  } else {
    if (rule.decidingPointsToWin != null) warnings.push('羽毛球没有决胜局分数，提交时会自动忽略这一项')
    if (rule.forceFullGames === true) warnings.push('羽毛球不支持打满三局，提交时会自动关闭')
  }
  return { errors, warnings }
}

/** 判断某字段 wrapper 的出处是否可继承（自有或规则块级） */
function hasEvidenceFor(rm, wrapper) {
  if (isWrapper(wrapper) && Array.isArray(wrapper.evidence) && wrapper.evidence.length) return true
  return Array.isArray(rm?.evidence) && rm.evidence.length > 0
}

function validateGroupsCoverage(groups, participants, addIssue) {
  if (!Array.isArray(groups) || !groups.length) {
    addIssue('groups', '选了手写分组，但分组名单还是空的')
    return
  }
  const seen = new Set()
  groups.forEach((group, gi) => {
    if (!Array.isArray(group) || !group.length) {
      addIssue('groups', `第 ${gi + 1} 组还没有填人`)
      return
    }
    group.forEach((member) => {
      if (member == null || !Number.isInteger(Number(member))) addIssue('groups', `第 ${gi + 1} 组里有看不懂的编号，请重填`)
      else if (Number(member) < 0 || Number(member) >= participants) addIssue('groups', `第 ${gi + 1} 组填的 ${Number(member) + 1} 号不在名单里（名单只有 1 ~ ${participants} 号）`)
      else if (seen.has(Number(member))) addIssue('groups', `${Number(member) + 1} 号被重复分进了几个组`)
      else seen.add(Number(member))
    })
  })
  if (seen.size < participants) addIssue('groups', `还有参赛方没分到组（已分 ${seen.size} 位 / 共 ${participants} 位）`)
}

/**
 * 规则块预校验（PUT draft 不校验，工厂的裸值错误只有 400 文本，故前端必须拦）。
 * addIssue(field, message)：field 为规则块内可定位的子字段（'knockoutSlots' /
 * 'roundRules[1].rule.bestOf'，空串表示整块），由调用方拼成阻断 path；文案面向办赛人。
 * addWarning(message)。excluded 组别由调用方跳过。
 */
function validateRuleBlock(rm, participants, sport, canonical, addIssue, addWarning) {
  const type = wrappedValue(rm.tournamentType)
  if (type == null) return // 必填缺失已由 walkWrappers 阻断
  const t = Number(type)
  if (![0, 1, 2].includes(t)) {
    addIssue('tournamentType', '赛制类型识别有误，请重新选择')
    return
  }

  // 结构字段填了值却没有任何出处：服务端会按配对规则拦下
  for (const field of ['tournamentType', 'knockoutSlots', 'knockoutRounds', 'qualifiersPerGroup',
    'roundRobinRounds', 'rankingPriorities', 'thirdPlaceEnabled', 'drawMode', 'groups']) {
    const wrapper = rm[field]
    if (!isWrapper(wrapper) || wrapper.confidence == null) continue
    if (wrapper.value != null && !hasEvidenceFor(rm, wrapper)) {
      addIssue(field, `「${FIELD_LABELS[field] || field}」填了值却在规程里找不到出处，请补出处，或清空后手工重填`)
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
        addIssue('knockoutSlots', `淘汰签位只能填 2、4、8、16 这样逐轮翻倍的数量（当前 ${slots}）`)
      } else if (participants >= 2 && value > participants) {
        addIssue('knockoutSlots', `淘汰签位比参赛方还多（${value} > ${participants}），请改小`)
      }
    } else if (participants >= 2 && effectiveSlots > participants) {
      // 与后端 DraftValidator:637 对齐：slots==null 不阻断（后端缺省 8 由工厂兜底），仅提示
      addWarning('未明确签位，提交时按默认 8 签处理，请核对参赛方数')
    }
  } else if (t === 0) {
    if (rounds != null) {
      const value = Number(rounds)
      if (!Number.isInteger(value) || value < 1 || value > 10) {
        addIssue('knockoutRounds', `淘汰轮数只能填 1 到 10（当前 ${rounds}）`)
      } else if (participants >= 2) {
        const minExclusive = value === 1 ? 1 : 2 ** (value - 1)
        const maxInclusive = 2 ** value
        if (!(participants > minExclusive && participants <= maxInclusive)) {
          addIssue('knockoutRounds', `淘汰 ${value} 轮需要 ${minExclusive + 1} ~ ${maxInclusive} 个参赛方，当前 ${participants} 个，请调整`)
        }
      }
    }
  } else if (rrRounds != null && ![1, 2].includes(Number(rrRounds))) {
    addIssue('roundRobinRounds', '循环赛场次只能选单循环或双循环')
  }

  // 出线数合法性对任意 type 都查（镜像后端 DraftValidator:647 合法性查），
  // 整除/组数/单组约束仍仅 type1（后端 :651-658 同口径）。
  if (qualifiers != null) {
    const value = Number(qualifiers)
    if (![1, 2, 4].includes(value)) {
      addIssue('qualifiersPerGroup', `每组出线数只能为 1/2/4（当前 ${qualifiers}）`)
    } else if (t === 1) {
      if (effectiveSlots % value !== 0) {
        addIssue('qualifiersPerGroup', `淘汰签位要能被每组出线数整除（${effectiveSlots} 除不尽 ${value}）`)
      } else if (Array.isArray(groups) && groups.length && groups.length * value > effectiveSlots) {
        addIssue('qualifiersPerGroup', `组数 × 每组出线数不能超过签位（${groups.length} × ${value} > ${effectiveSlots}）`)
      } else if (value > 2 && effectiveSlots / value !== 1) {
        // 工厂 TournamentCreationFactory:1442 强制单组，保留前端守卫
        addIssue('qualifiersPerGroup', '每组出线超过 2 名时，只能是不再分组的赛制')
      }
    }
  }

  // drawMode / groups
  if (!['auto', 'manual', 'manual-groups'].includes(drawMode)) {
    addIssue('drawMode', '签表方式识别有误，请重新选择')
  } else if (drawMode === 'manual' && t !== 0) {
    addIssue('drawMode', '手写签表只适用于纯淘汰赛')
  } else if (drawMode === 'manual-groups' && t !== 1) {
    addIssue('drawMode', '手写分组只适用于小组赛 + 淘汰赛')
  }
  const hasGroups = Array.isArray(groups) && groups.length > 0
  if (hasGroups && drawMode !== 'manual-groups') {
    addIssue('groups', '分组名单只在「手写分组」方式下有效，请先改签表方式或清空分组')
  }
  if (drawMode === 'manual-groups') validateGroupsCoverage(groups, participants, addIssue)

  // 分轮比分
  if (Array.isArray(rm.roundRules) && rm.roundRules.length) {
    if (t === 2) {
      addIssue('roundRules', '循环赛不需要按轮设置比分，请删除这些分轮规则')
    } else {
      const expected = expectedRoundRuleScopes(t, slots, rounds, participants)
      if (expected.error) {
        addIssue('roundRules', expected.error)
      } else {
        validateRoundRuleCoverage(rm.roundRules, expected.scopes).forEach((item) => addIssue(item.field, item.message))
      }
      rm.roundRules.forEach((entry, index) => {
        const groupScope = Number(entry?.stageType) === 0 && Number(entry?.roundNum) === 0
        const checked = validateRuleValues(entry?.rule, sport, groupScope)
        checked.errors.forEach((item) => addIssue(`roundRules[${index}].rule.${item.field}`, `第 ${index + 1} 条分轮比分：${item.message}`))
        checked.warnings.forEach((item) => addWarning(`第 ${index + 1} 条分轮比分：${item}`))
      })
    }
  }

  // 季军赛
  if (wrappedValue(rm.thirdPlaceEnabled) === true) {
    if (t === 2) {
      addIssue('thirdPlaceEnabled', '循环赛没有季军赛，请关闭季军赛')
    } else {
      const knockoutSize = t === 1 ? effectiveSlots : participants
      if (knockoutSize < 4) addIssue('thirdPlaceEnabled', `季军赛至少需要 4 个进入淘汰赛的参赛方（当前 ${knockoutSize}）`)
    }
  }

  // 排名规则（空数组合法 = 按项目默认顺序，不算阻断）
  const priorities = wrappedValue(rm.rankingPriorities)
  if (Array.isArray(priorities) && priorities.length) {
    const seen = new Set()
    priorities.forEach((item) => {
      if (typeof item !== 'string' || !item) addIssue('rankingPriorities', '排名规则里有一项是空的，请重新选择')
      else if (!RANKING_CRITERION_VALUES.has(item)) addIssue('rankingPriorities', `排名规则里有系统不认识的项：${item}`)
      else if (seen.has(item)) addIssue('rankingPriorities', `「${getCriterionLabel(item)}」重复选了，请删掉一项`)
      else seen.add(item)
    })
  }

  // 本组别统一比分
  const checked = validateRuleValues(rm.rule, sport, true)
  checked.errors.forEach((item) => addIssue(`rule.${item.field}`, item.message))
  checked.warnings.forEach((item) => addWarning(item))
}

/**
 * 阻断三元组。path 供复核面板定位到具体录入处，粒度到：
 * 成员字段（teams[0].members[2].jerseyNumber）/ 所属队或组（divisions[1].players）/
 * 规则子字段（divisions[1].ruleMapping.roundRules[0].rule.bestOf）/
 * 提交设置（settings.teamMatchTemplate、settings.refereePassword）/ 顶层 teams·divisions。
 */
function blk(path, label, message) {
  return { path, label, message }
}

function ruleStatusOf(rm) {
  return rm && typeof rm === 'object' ? rm.status : null
}

/** 规则块内非 wrapper 字段的中文归属名 */
const RULE_SLOT_LABELS = {
  status: '规则匹配结果',
  rule: '比分设置',
  roundRules: '分轮比分',
}

/** path 末段字段的中文名（组件写提示语时复用同一份口径）；识别不了返回空串 */
export function fieldCnLabel(field) {
  if (!field) return ''
  const round = /^roundRules\[(\d+)\](?:\.rule\.(\w+))?$/.exec(field)
  if (round) {
    const base = `分轮比分第 ${Number(round[1]) + 1} 条`
    return round[2] ? `${base} · ${RULE_FIELD_LABELS[round[2]] || '比分'}` : base
  }
  const rule = /^rule\.(\w+)$/.exec(field)
  if (rule) return RULE_FIELD_LABELS[rule[1]] || '比分设置'
  if (RULE_FIELD_LABELS[field]) return RULE_FIELD_LABELS[field]
  if (FIELD_LABELS[field]) return FIELD_LABELS[field]
  return RULE_SLOT_LABELS[field] || ''
}

/** 分歧或阻断所属的对象名（组别 / 队伍 / 队伍 · 队员），用于把提示写成话 */
function ownerNameOf(draft, path) {
  const parts = parsePath(path)
  if (parts[0] === 'divisions' && typeof parts[1] === 'number') {
    const division = draft?.divisions?.[parts[1]]
    const divisionName = wrappedValue(division?.name) || `组别${parts[1] + 1}`
    if (parts[2] === 'players' && typeof parts[3] === 'number') {
      return `${divisionName} · ${wrappedValue(division?.players?.[parts[3]]?.name) || `第${parts[3] + 1}位`}`
    }
    return divisionName
  }
  if (parts[0] === 'teams' && typeof parts[1] === 'number') {
    const team = draft?.teams?.[parts[1]]
    const teamName = wrappedValue(team?.name) || `队伍${parts[1] + 1}`
    if (parts[2] === 'members' && typeof parts[3] === 'number') {
      return `${teamName} · ${wrappedValue(team?.members?.[parts[3]]?.name) || `第${parts[3] + 1}人`}`
    }
    return teamName
  }
  return ''
}

/** 阻断归属标签：优先 walkWrappers 已算好的标签，其次按 path 现推，最后退回 path */
export function locateLabel(draft, path, labelByPath) {
  if (labelByPath.has(path)) return labelByPath.get(path)
  const parts = parsePath(path)
  const name = fieldCnLabel(parts[parts.length - 1])
  const owner = ownerNameOf(draft, path)
  if (owner && name) return `${owner} · ${name}`
  return owner || name || path
}

/** 规范位置（组别级/顶层）已填值时返回它，让阻断指向真正生效的那一处；否则空串 = 用 ruleMapping 内的位 */
function filledCanonicalPath(draft, canonicalPath) {
  const wrapper = getWrapper(draft, canonicalPath)
  return isWrapper(wrapper) && wrapper.value != null ? canonicalPath : ''
}

/** 规则匹配状态的办赛人话术（不再抛 status 枚举原文） */
function statusHint(status, isDivision) {
  if (status === 'NEAR_MATCH') return '赛制只能按最接近的方式配置，请核对规则后勾选接受'
  if (status === 'UNMAPPABLE') {
    return isDivision ? '这套赛制暂时无法自动配置，请选「该组别暂不导入」或改走人工建赛' : '这套赛制暂时无法自动配置，建议整单改走人工建赛'
  }
  return isDivision ? '本组别的规则还没核对完，请先处理规则区' : '比赛规则还没核对完，请先处理规则区'
}

/**
 * 提交设置里双密码的阻断（密码不进草稿、提交时才注入，故与草稿校验分开导出）。
 * 返回项与 computeReview().blockings 同结构，path 指向 settings.*。
 */
export function passwordBlockings(settings = {}) {
  const list = []
  const referee = String(settings.refereePassword || '').trim()
  const organizer = String(settings.adminRefereePassword || '').trim()
  if (referee && !/^\d{8,}$/.test(referee)) {
    list.push(blk('settings.refereePassword', '裁判密码', '需为至少 8 位数字'))
  }
  if (organizer && !referee) {
    list.push(blk('settings.refereePassword', '编排密码', '要先填裁判密码，才能设编排密码'))
  }
  if (organizer && !/^\d{8,}$/.test(organizer)) {
    list.push(blk('settings.adminRefereePassword', '编排密码', '需为至少 8 位数字'))
  }
  if (referee && organizer && referee === organizer) {
    list.push(blk('settings.adminRefereePassword', '两个密码', '裁判密码与编排密码不能相同'))
  }
  return list
}

/**
 * §8.5 阻断清单本地预校验 + 置信摘要统计。excluded 组别不参与任何阻断项（含落在它上面的
 * 分歧，对齐后端 DraftValidator.belongsToExcludedDivision）；全部组别被排除 ⇒ 阻断（§8.5.7）。
 * 每条阻断都带可定位 path（见 blk 注释）。返回：
 * { blockings[{path,label,message}], warnings[], lows[], nullRequired[], nullOptional[],
 *   unresolved[], labelByPath, ruleIssues }
 */
export function computeReview(draft, settings = {}) {
  const blockings = []
  const warnings = []
  const lows = []
  const nullRequired = []
  const nullOptional = []
  const unresolved = []
  const ruleIssues = {} // rmPath → 规则块内联预校验文案（阻断，卡片内展示）

  /** 规则块阻断出口：field 拼进 path，label 带上中文字段名，ruleIssues 仍按 rmPath 收文案 */
  const ruleSink = (rmPath, ownerLabel, canonicalPaths = {}) => {
    const pathOf = (field) => (!field ? rmPath : canonicalPaths[field] || `${rmPath}.${field}`)
    const issue = (field, message) => {
      const label = field ? `${ownerLabel} · ${fieldCnLabel(field) || field}` : ownerLabel
      blockings.push(blk(pathOf(field), label, message))
      if (!ruleIssues[rmPath]) ruleIssues[rmPath] = []
      ruleIssues[rmPath].push(message)
    }
    return { issue, warn: (message) => warnings.push(`${ownerLabel}：${message}`) }
  }

  const sport = wrappedValue(draft?.sportType)
  const participant = wrappedValue(draft?.participantType)
  const isFormA = participant === 0
  const isFormB = participant === 1
  const isVolleyball = sport === 1
  const isBadmintonTeam = sport === 0 && participant === 1

  const walkEntries = walkWrappers(draft, { volleyball: isVolleyball })
  const labelByPath = new Map(walkEntries.map((e) => [e.path, e.label]))
  const divisions = Array.isArray(draft?.divisions) ? draft.divisions : []
  const teams = Array.isArray(draft?.teams) ? draft.teams : []

  // ---- §8.5.1 根字段 ----
  if (sport == null) blockings.push(blk('sportType', '运动项目', '未识别到比赛项目，请重新上传或使用普通建赛'))
  if (participant == null) blockings.push(blk('participantType', '参赛形态', '参赛形式未识别，请重新上传或使用普通建赛'))
  if (!wrappedValue(draft?.tournament?.name)) blockings.push(blk('tournament.name', '赛事名称', '赛事名称缺失，请补录'))

  // ---- 双模型分歧（未点选 ⇒ 阻断；名单整体分歧降级为提示；按 path 去重）----
  const disList = Array.isArray(draft?.crossCheck?.disagreements) ? draft.crossCheck.disagreements : []
  const seenDisPaths = new Set()
  for (const item of disList) {
    if (!item?.path || item.resolution || seenDisPaths.has(item.path)) continue
    // 后端同口径：落在被排除组别内的分歧不再计入阻断
    const parts = parsePath(item.path)
    if (parts[0] === 'divisions' && typeof parts[1] === 'number' && isDivisionExcluded(draft, parts[1])) continue
    seenDisPaths.add(item.path)
    // 名单/成员集合整体分歧（divisions[i].players / players[j].members / teams[i].members）：
    // 没有就地解决入口，降级为提示，避免永久阻断死锁。
    if (/\.(members|players)$/.test(item.path)) {
      const owner = ownerNameOf(draft, item.path) || '名单'
      const scope = /\.players$/.test(item.path) ? '参赛方人数' : '队内人数'
      warnings.push(`${owner}的${scope}两次识别不一致（${item.glm ?? '—'} / ${item.ds ?? '—'}），页面已按系统首选结果展示，请核对名单后手动修正`)
      continue
    }
    unresolved.push(item)
    blockings.push(blk(item.path, locateLabel(draft, item.path, labelByPath), '两处识别结果不一致，请点选采纳哪一个'))
  }

  // ---- 包装字段：低置信未确认 / 必填缺失 ----
  for (const entry of walkEntries) {
    if (entry.divisionIndex != null && isDivisionExcluded(draft, entry.divisionIndex)) continue
    const confidence = isWrapper(entry.wrapper) ? entry.wrapper.confidence : null
    if (confidence === 'low') {
      lows.push({ path: entry.path, label: entry.label, wrapper: entry.wrapper })
      blockings.push(blk(entry.path, entry.label, '识别把握较低，请核对后点「确认无误」或直接改正'))
    } else if (confidence == null) {
      const filled = isWrapper(entry.wrapper) && entry.wrapper.value != null
      if (entry.required && !filled) {
        nullRequired.push({ path: entry.path, label: entry.label })
        blockings.push(blk(entry.path, entry.label, '没有识别到，必须补录'))
      } else if (!filled) {
        nullOptional.push({ path: entry.path, label: entry.label })
      }
    }
  }

  // ---- 形态 A（§8.5.2）----
  if (isFormA) {
    // 形态互斥（Schema §1 规则 2，镜像 DraftValidator:244）：个人赛不得出现顶层 teams 名单
    if (Array.isArray(draft?.teams) && draft.teams.length) {
      blockings.push(blk('teams', '队伍名单', '个人赛里出现了队伍名单，请删除队伍，或改选团体赛'))
    }
    if (!divisions.length) blockings.push(blk('divisions', '组别', '个人赛还没有组别，请先补上'))
    const activeIndexes = divisions.map((_, i) => i).filter((i) => !isDivisionExcluded(draft, i))
    if (divisions.length && !activeIndexes.length) {
      blockings.push(blk('divisions', '组别', '所有组别都选了暂不导入，至少恢复一个组别'))
    }
    for (const i of activeIndexes) {
      const division = divisions[i]
      const divName = wrappedValue(division?.name) || `组别${i + 1}`
      const players = Array.isArray(division?.players) ? division.players : []
      if (players.length < 2) {
        blockings.push(blk(`divisions[${i}].players`, divName, `参赛方不足，至少 2 位（当前 ${players.length} 位）`))
      }
      if (wrappedValue(division?.playerCount) === 2) {
        players.forEach((player, j) => {
          const size = Array.isArray(player?.members) ? player.members.length : 0
          if (size !== 2) {
            const who = wrappedValue(player?.name) || `第${j + 1}位`
            blockings.push(blk(`divisions[${i}].players[${j}].members`, `${divName} · ${who}`, `双打必须正好 2 人（当前 ${size} 人）`))
          }
        })
      }
      const status = ruleStatusOf(division?.ruleMapping)
      if (!division?.ruleMapping) {
        blockings.push(blk(`divisions[${i}].ruleMapping`, divName, '这个组别还没配上比赛规则，无法建赛'))
      } else {
        const rmPath = `divisions[${i}].ruleMapping`
        if (status && status !== 'OK') {
          blockings.push(blk(`${rmPath}.status`, `${divName} · 规则匹配结果`, statusHint(status, true)))
        }
        const sink = ruleSink(rmPath, divName, {
          drawMode: filledCanonicalPath(draft, `divisions[${i}].drawMode`),
          groups: filledCanonicalPath(draft, `divisions[${i}].groups`),
        })
        validateRuleBlock(
          division.ruleMapping,
          players.length,
          sport,
          {
            drawMode: wrappedValue(division.drawMode) ?? wrappedValue(division.ruleMapping.drawMode),
            groups: wrappedValue(division.groups) ?? wrappedValue(division.ruleMapping.groups),
          },
          sink.issue,
          sink.warn,
        )
      }
    }
  }

  // ---- 形态 B（§8.5.3）----
  if (isFormB) {
    // 形态互斥（Schema §1 规则 2，镜像 DraftValidator:471）：团体赛不得出现 divisions 组别
    if (Array.isArray(draft?.divisions) && draft.divisions.length) {
      blockings.push(blk('divisions', '组别', '团体赛里出现了组别名单，请删除组别，或改选个人赛'))
    }
    if (teams.length < 2) blockings.push(blk('teams', '队伍数量', `团体赛至少 2 支队伍（当前 ${teams.length} 支）`))
    const status = ruleStatusOf(draft?.ruleMapping)
    if (!draft?.ruleMapping) {
      blockings.push(blk('ruleMapping', '比赛规则', '还没配上比赛规则，无法建赛'))
    } else {
      if (status && status !== 'OK') blockings.push(blk('ruleMapping.status', '比赛规则 · 规则匹配结果', statusHint(status, false)))
      const sink = ruleSink('ruleMapping', '比赛规则', {
        drawMode: filledCanonicalPath(draft, 'drawMode'),
        groups: filledCanonicalPath(draft, 'groups'),
      })
      validateRuleBlock(
        draft.ruleMapping,
        teams.length,
        sport,
        {
          drawMode: wrappedValue(draft.drawMode) ?? wrappedValue(draft.ruleMapping.drawMode),
          groups: wrappedValue(draft.groups) ?? wrappedValue(draft.ruleMapping.groups),
        },
        sink.issue,
        sink.warn,
      )
    }

    teams.forEach((team, k) => {
      const teamName = wrappedValue(team?.name) || `队伍${k + 1}`
      const members = Array.isArray(team?.members) ? team.members : []
      const captainCount = members.filter((m) => wrappedValue(m?.captain) === true).length
      if (captainCount === 0) blockings.push(blk(`teams[${k}].members`, teamName, '还没有队长，请在名单里点选 1 名'))
      if (captainCount > 1) blockings.push(blk(`teams[${k}].members`, teamName, `队长有 ${captainCount} 名，请只保留 1 名`))
      if (isVolleyball) {
        const seen = new Map()
        members.forEach((member, m) => {
          const num = wrappedValue(member?.jerseyNumber)
          const memberName = wrappedValue(member?.name) || `队员${m + 1}`
          const fieldPath = `teams[${k}].members[${m}].jerseyNumber`
          if (num == null) blockings.push(blk(fieldPath, `${teamName} · ${memberName}`, '球衣号码没识别到，请补录'))
          else if (!(Number(num) > 0)) blockings.push(blk(fieldPath, `${teamName} · ${memberName}`, '球衣号码要填大于 0 的数字'))
          else if (seen.has(Number(num))) blockings.push(blk(fieldPath, `${teamName} · ${memberName}`, `球衣号码 ${num} 与「${seen.get(Number(num))}」重复`))
          else seen.set(Number(num), memberName)
        })
        if (members.length < 6) blockings.push(blk(`teams[${k}].members`, teamName, `排球每队至少 6 人（当前 ${members.length} 人）`))
        const ghost = members.filter((m) => wrappedValue(m?.jerseyNumber) != null || wrappedValue(m?.libero) != null)
        if (ghost.length) warnings.push(`${teamName}：号码和自由人标记要与所选项目匹配，项目对不上时提交会被忽略`)
      } else {
        const minSize = Number(settings.teamMatchTemplate) === 3 ? 3 : 2
        if (members.length < minSize) blockings.push(blk(`teams[${k}].members`, teamName, `羽毛球团体每队至少 ${minSize} 人（当前 ${members.length} 人）`))
      }
    })

    // 接力追分 ⇒ UNMAPPABLE（§6.2 P1 预置项）
    if (isBadmintonTeam && Number(settings.teamMatchTemplate) === 2) {
      blockings.push(blk('settings.teamMatchTemplate', '团体对阵形式', '接力追分这种赛制暂时不能自动建赛，请改选其他形式或走人工建赛'))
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

/** 规则块一句话摘要（卡片头部展示）：只说办赛人看得懂的赛制与比分，不出现字段名与枚举值 */
export function ruleSummary(rm) {
  if (!rm || typeof rm !== 'object') return ''
  const type = wrappedValue(rm.tournamentType)
  const bits = []
  bits.push(type == null ? '赛制待确认' : typeLabel(type))
  if (Number(type) === 1) {
    const slots = wrappedValue(rm.knockoutSlots)
    const qualifiers = wrappedValue(rm.qualifiersPerGroup)
    if (slots != null) bits.push(`${slots} 个签位`)
    if (qualifiers != null) bits.push(`每组前 ${qualifiers} 名出线`)
  }
  if (Number(type) === 2) {
    bits.push(wrappedValue(rm.roundRobinRounds) === 2 ? '双循环' : '单循环')
  }
  if (Number(type) === 0) {
    const rounds = wrappedValue(rm.knockoutRounds)
    if (rounds != null) bits.push(`淘汰 ${rounds} 轮`)
  }
  const rule = rm.rule || {}
  const ruleBits = []
  if (rule.bestOf != null) {
    ruleBits.push(rule.gamesToWin != null ? `${rule.bestOf} 局 ${rule.gamesToWin} 胜` : `${rule.bestOf} 局制`)
  } else if (rule.gamesToWin != null) {
    ruleBits.push(`赢 ${rule.gamesToWin} 局`)
  }
  if (rule.pointsToWin != null) ruleBits.push(`${rule.pointsToWin} 分`)
  if (rule.decidingPointsToWin != null) ruleBits.push(`决胜局 ${rule.decidingPointsToWin} 分`)
  if (rule.enableDeuce != null) ruleBits.push(rule.enableDeuce ? '平分需净胜 2 分' : '平分即结束')
  if (rule.capPoint != null) ruleBits.push(`最高 ${rule.capPoint} 分`)
  if (ruleBits.length) bits.push(ruleBits.join(' / '))
  if (Array.isArray(rm.roundRules) && rm.roundRules.length) bits.push(`${rm.roundRules.length} 个轮次单独设比分`)
  if (wrappedValue(rm.thirdPlaceEnabled) === true) bits.push('设季军赛')
  const priorities = wrappedValue(rm.rankingPriorities)
  if (Array.isArray(priorities) && priorities.length) bits.push(`排名依次看${priorities.map((item) => getCriterionLabel(item)).join('、')}`)
  if (wrappedValue(rm.drawMode) === 'manual-groups') bits.push('分组手写')
  return bits.join(' · ')
}

/** evidence 抽屉条目的出处头：把 source/ref/sheet 写成「第 3 页」「表格 X 表第 12 行」 */
export function evidenceHead(ev) {
  if (!ev) return ''
  if (ev.source === 'page') return ev.ref == null ? '原文出处待补' : `第 ${ev.ref} 页`
  if (ev.source === 'row') {
    if (ev.ref == null) return '原文出处待补'
    return ev.sheet ? `表格「${ev.sheet}」第 ${ev.ref} 行` : `第 ${ev.ref} 行`
  }
  if (ev.source === 'sheet') return ev.ref ? `表格「${ev.ref}」` : '原文出处待补'
  return ev.ref == null ? '原文出处待补' : `出处 ${ev.ref}`
}
