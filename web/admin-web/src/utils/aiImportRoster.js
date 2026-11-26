// 名单工作台（RosterWorkbench）纯逻辑层：字段可见性、粘贴列解析、草稿行 diff → change 事件。
// 字段语义严格对齐 docs/plans/AI秩序册一键建赛-中间Schema-v1.0.md §2/§5.3：
//   形态A divisions[].players[]：name / seed / members（双打恰 2 人）；禁止 captain/jerseyNumber/libero。
//   形态B teams[].members[]  ：name / jerseyNumber（仅排球）/ libero（仅排球）/ captain（两种运动都必填，每队恰 1）。
// 真实 Schema 没有「单位」字段：org 不展示、不比较、不写进任何事件。
// 粘贴原则：只追加、不覆盖不合并；歧义不猜（人数不符、多个号码列、多余列一律标为需修改且默认不勾选）。

export const VOLLEYBALL = 1

/** 当前业务形态下可编辑的契约字段（决定列渲染、diff 范围与事件 values 的键集合） */
export function visibleFields({ teamMode, doubles, sport } = {}) {
  if (teamMode) {
    return Number(sport) === VOLLEYBALL ? ['name', 'number', 'libero', 'captain'] : ['name', 'captain']
  }
  return doubles ? ['name', 'members', 'seed'] : ['name', 'seed']
}

// 写出值用：只去首尾空白，保留姓名内部空格与展示名里的「 / 」分隔。
export function trimValue(value) {
  return String(value == null ? '' : value).trim()
}

export function normalizeName(value) {
  return String(value == null ? '' : value).trim().replace(/\s+/g, '')
}

/** 双打展示名：与 PlayerTable 的 members.join(' / ') 同口径 */
export function pairName(members) {
  return (Array.isArray(members) ? members : [])
    .map((m) => String(m == null ? '' : m).trim())
    .filter(Boolean)
    .join(' / ')
}

const NUMBERISH = /^\d+(?:\.\d+)?$/

/** 行 → 列：Tab 是硬列分隔（Excel/网页表格粘贴），无 Tab 时按空白与中文标点软拆。不做取舍。 */
export function splitColumns(line) {
  const raw = String(line || '').trim()
  if (raw.includes('\t')) return { cols: raw.split(/\t+/).map((c) => c.trim()).filter(Boolean), tabbed: true }
  return { cols: raw.split(/\s*[/、,，;；|]\s*|\s+/).map((c) => c.trim()).filter(Boolean), tabbed: false }
}

function isNumberish(col) {
  return NUMBERISH.test(normalizeName(col))
}

/**
 * 形态B 的姓名+号码判定。号码列必须纯数字、姓名列必须含非数字字符。
 * 多余列 / 两个号码列 / 都不像姓名 ⇒ 歧义，交用户改文本，不猜。
 * 「号码 <Tab> 姓名」与「姓名 <Tab> 号码」都支持（列序按内容判定，不按位置）。
 */
export function resolveNameNumber(cols) {
  if (cols.length > 2) return { reason: 'extraColumns', name: cols.join(' ') }
  if (cols.length === 1) {
    if (isNumberish(cols[0])) return { reason: 'noName', name: '' }
    return { reason: '', name: cols[0] }
  }
  const numericIdx = cols.map(isNumberish)
  const count = numericIdx.filter(Boolean).length
  if (count !== 1) return { reason: count ? 'multipleNumbers' : 'noName', name: cols.join(' ') }
  const numberAt = numericIdx.findIndex(Boolean)
  return { reason: '', name: cols[1 - numberAt], number: Number(cols[numberAt]) }
}

/**
 * 粘贴文本 → 预览行（不写入名单）。lineNo 供预览定位原文。
 * reason：'' 正常 | 'empty' | 'pairFew' | 'pairMany' | 'memberNumber' | 'extraColumns'
 *        | 'multipleNumbers' | 'noName' | 'noNumber' | 'dupe'
 */
export function parseRosterPaste(text, meta = {}) {
  return String(text || '')
    .split(/\r?\n/)
    .map((line, i) => buildPasteRow(line, i + 1, meta))
}

function buildPasteRow(line, lineNo, meta) {
  const trimmed = String(line || '').trim()
  const row = { lineNo, line: trimmed, name: '', reason: '', checked: true }
  if (!trimmed) return { ...row, reason: 'empty', checked: false }
  const { cols } = splitColumns(trimmed)
  if (!cols.length) return { ...row, reason: 'noName', checked: false }

  if (meta.teamMode) {
    if (Number(meta.sport) === VOLLEYBALL) {
      const parsed = resolveNameNumber(cols)
      row.name = trimValue(parsed.name)
      if (parsed.number != null) row.number = parsed.number
      row.reason = parsed.reason || (parsed.number == null ? 'noNumber' : '')
      if (parsed.reason) row.checked = false
      return row
    }
    if (cols.length > 1) return { ...row, name: cols.join(' '), reason: 'extraColumns', checked: false }
    if (isNumberish(cols[0])) return { ...row, reason: 'noName', checked: false }
    row.name = trimValue(cols[0])
    return row
  }

  if (!meta.doubles) {
    if (cols.length > 1) return { ...row, name: cols.join(' '), reason: 'extraColumns', checked: false }
    if (isNumberish(cols[0])) return { ...row, reason: 'noName', checked: false }
    row.name = trimValue(cols[0])
    return row
  }

  if (cols.some(isNumberish)) return { ...row, name: cols.join(' '), members: cols, reason: 'memberNumber', checked: false }
  row.members = cols.map((c) => trimValue(c))
  row.name = pairName(cols)
  if (cols.length < 2) row.reason = 'pairFew'
  else if (cols.length > 2) row.reason = 'pairMany'
  if (row.reason) row.checked = false
  return row
}

/**
 * 疑似同名标注：与现有名单或本次粘贴内重复 ⇒ reason='dupe' 且默认不勾选（主动勾选才追加，不合并、不覆盖）。
 * 已有歧义的行保留原 reason——先改格式，再谈同名。
 */
export function markPasteDupes(rows, existingEntries) {
  const existing = new Set((existingEntries || []).map((e) => normalizeName(e && e.name)))
  const seen = new Set()
  ;(rows || []).forEach((row) => {
    if (!row || row.reason === 'empty') return
    const key = normalizeName(row.name)
    if (!key) return
    // 非阻断原因（含 noNumber）可升级为 dupe；阻断类保留原原因，那些行本来就要先改格式
    if (!isBlocking(row.reason) && (existing.has(key) || seen.has(key))) {
      row.reason = 'dupe'
      row.checked = false
    }
    seen.add(key)
    return row
  })
  return rows
}

const REASON_TEXT = {
  empty: '空行',
  pairFew: '双打只有 1 人，需补齐第 2 人',
  pairMany: '双打识别到 3 人及以上，不取前两人，请改成恰好 2 人',
  memberNumber: '双打行混入纯数字列，不猜它是号码还是人名，请删掉该列',
  extraColumns: '多于两列，不猜哪列是什么，请只留必需列',
  multipleNumbers: '识别到多个号码列，不确定用哪个，请只留一个',
  noName: '缺姓名，无法追加',
  noNumber: '未识别到号码，追加后号码留空',
  dupe: '疑似同名，勾选才会追加（不合并、不覆盖）',
}

export function reasonText(reason) {
  return REASON_TEXT[reason] || ''
}

/** 歧义类必须先改文本才能追加；同名类由用户勾选决定 */
export function isBlocking(reason) {
  return ['empty', 'pairFew', 'pairMany', 'memberNumber', 'extraColumns', 'multipleNumbers', 'noName'].includes(reason)
}

export function canAppend(row) {
  if (!row || isBlocking(row.reason)) return false
  return !!normalizeName(row.name)
}

/** 勾选且合法的预览行 → 粘贴载荷；所有字段显式携带（排球号码、双打成员都不会被丢） */
export function pasteRowsToPayload(rows, meta = {}) {
  const out = []
  ;(rows || []).forEach((row) => {
    if (!row || !row.checked || !canAppend(row)) return
    const item = { name: trimValue(row.name) }
    if (meta.doubles && !meta.teamMode) item.members = (row.members || []).map((m) => trimValue(m)).filter(Boolean)
    if (meta.teamMode && Number(meta.sport) === VOLLEYBALL) item.number = row.number == null ? null : Number(row.number)
    out.push(item)
  })
  return out
}

/** 粘贴载荷 → 草稿新增行：fromPaste 标记决定提交形态（rows 载荷），字段原样带上 */
export function draftRowFromPaste(item, tempId) {
  const row = { id: tempId, fromPaste: true, name: trimValue(item.name) }
  if (Array.isArray(item.members)) row.members = item.members.map((m) => trimValue(m)).filter(Boolean)
  if (item.number != null) row.number = Number(item.number)
  if (item.captain != null) row.captain = !!item.captain
  if (item.libero != null) row.libero = !!item.libero
  if (item.seed != null) row.seed = Number(item.seed)
  return row
}

/** 手工新增的空行：号码/种子/队长/自由人一律留空；双打预留 2 个成员位 */
export function draftRowBlank(tempId, meta = {}) {
  const row = { id: tempId, fromPaste: false, name: '' }
  if (meta.doubles && !meta.teamMode) row.members = ['', '']
  if (meta.teamMode) {
    row.captain = false
    if (Number(meta.sport) === VOLLEYBALL) {
      row.number = null
      row.libero = false
    }
  } else {
    row.seed = null
  }
  return row
}

/** 基线 entry → 草稿行（只带当前形态可见字段，其余字段不参与编辑与 diff） */
export function draftRowFromEntry(entry, meta = {}) {
  const row = { id: entry.id, fromPaste: false, name: trimValue(entry.name) }
  if (entry.__optimistic) row.__optimistic = true
  visibleFields(meta).forEach((field) => {
    if (field === 'name') return
    const value = entry[field]
    if (field === 'members') row.members = (Array.isArray(value) ? value : []).map((m) => String(m == null ? '' : m))
    else if (field === 'number' || field === 'seed') row[field] = value == null ? '' : String(value)
    else row[field] = !!value
  })
  if (row.members && row.members.length < 2) row.members = [...row.members, '', ''].slice(0, 2)
  return row
}

export function normalizedNumber(value) {
  const raw = String(value == null ? '' : value).trim()
  if (!raw) return null
  const num = Number(raw)
  return Number.isFinite(num) ? num : raw
}

/** 种子：文档未标种子 ⇒ null；仅正整数有效 */
export function normalizedSeed(value) {
  const raw = String(value == null ? '' : value).trim()
  if (!raw) return null
  const num = Number(raw)
  return Number.isInteger(num) && num > 0 ? num : null
}

/** 成员列表：去空白、去空 slot（补齐的空 slot 不算内容） */
export function memberList(value) {
  return (Array.isArray(value) ? value : []).map((m) => trimValue(m)).filter(Boolean)
}

/** 逐字段是否变更（按业务形态的等价口径比较；空 slot 不算改动） */
export function fieldChanged(field, before, after) {
  if (field === 'members') {
    const listA = memberList(before).map(normalizeName).join('|')
    const listB = memberList(after).map(normalizeName).join('|')
    return listA !== listB
  }
  if (field === 'number') return normalizedNumber(before) !== normalizedNumber(after)
  if (field === 'seed') return normalizedSeed(before) !== normalizedSeed(after)
  if (field === 'captain' || field === 'libero') return !!before !== !!after
  return normalizeName(before) !== normalizeName(after)
}

/** 行级归一 values：只收当前形态可见字段；改 members 时同步展示名 name */
export function sanitizeValues(values, meta = {}) {
  const src = values || {}
  const out = {}
  visibleFields(meta).forEach((field) => {
    if (field === 'members') {
      out.members = memberList(src.members)
      out.name = pairName(out.members)
    } else if (field === 'number') out.number = normalizedNumber(src.number)
    else if (field === 'seed') out.seed = normalizedSeed(src.seed)
    else if (field === 'captain' || field === 'libero') out[field] = !!src[field]
    else if (Object.prototype.hasOwnProperty.call(src, 'name') || field === 'name') out.name = trimValue(src.name)
  })
  return out
}

/** 变更字段（含归一后的值）；无变更返回空对象 */
export function changedValues(entry, row, meta = {}) {
  const out = {}
  const all = sanitizeValues(row, meta)
  visibleFields(meta).forEach((field) => {
    if (!fieldChanged(field, entry[field], row[field])) return
    if (field === 'members') {
      out.members = all.members
      out.name = all.name
    } else {
      out[field] = all[field]
    }
  })
  if (out.members && visibleFields(meta).includes('name') && out.name === undefined) out.name = all.name
  return out
}

// new- 是用户手工/粘贴新增的行；tmp- 是已提交但父页面还没回写的乐观条目，两者都按新增对待
export function isNewRowId(id) {
  return typeof id === 'string' && (id.startsWith('new-') || id.startsWith('tmp-'))
}

/**
 * 是否还是「用户新加但尚未提交」的行。已提交进入乐观基线的 tmp- 行（__optimistic）改按普通行比较，
 * 否则 reseed 之后它会被再次当成新增，父页面重复创建同一个人。
 */
export function isPendingAdd(row) {
  return !!row && isNewRowId(row.id) && !row.__optimistic
}

/**
 * 新增行载荷：与 edit 的 values 用同一套形状（当前形态全部可见字段），
 * 未解析到的号码/种子显式 null、队长/自由人显式 false，父页面不必再猜默认值。
 * 双打同时带 members 与展示名 name；个人赛不出现 number/captain/libero，排球团体才出现 number/libero。
 */
export function addPayloadFromRow(row, meta = {}) {
  const values = sanitizeValues(row, meta)
  const list = visibleFields(meta)
  const out = { name: values.name }
  if (list.includes('members')) out.members = values.members
  if (list.includes('seed')) out.seed = values.seed
  if (list.includes('number')) out.number = values.number
  // captain/libero 属于人工声明：用户没点过就不发，父层保留自己的默认，组件不冒充「已确认不是队长」
  const set = Array.isArray(row.__set) ? row.__set : []
  if (list.includes('captain') && set.includes('captain')) out.captain = !!row.captain
  if (list.includes('libero') && set.includes('libero')) out.libero = !!row.libero
  return out
}

/**
 * 基线 entries 与草稿行 → change 事件序列。
 * 顺序：remove → edit → move → add，父级按序应用即可，同一行不会重复出 edit。
 * 粘贴新增发 {type:'add', rows:[item]}；手工新增发 {type:'add', values}。
 */
export function diffRoster(base, rows, meta = {}) {
  const baseList = Array.isArray(base) ? base : []
  const draftList = Array.isArray(rows) ? rows : []
  const baseById = new Map(baseList.map((e) => [e && e.id, e]))
  const removes = []
  const edits = []
  const moves = []
  const additions = []

  // remove 只来自显式的行删除标记：基线里多出来的行是父页面自己追加的，不代表用户要删它

  draftList.forEach((row) => {
    if (!row || row.id == null) return
    if (isPendingAdd(row)) {
      if (row.__removed) return
      if (validateRow(row, meta)) return
      const payload = addPayloadFromRow(row, meta)
      additions.push(row.fromPaste ? { type: 'add', rows: [payload] } : { type: 'add', values: payload })
      return
    }
    if (row.__removed) {
      if (!baseById.has(row.id)) return
      removes.push({ type: 'remove', id: row.id })
      return
    }
    const entry = baseById.get(row.id)
    if (!entry) return
    // 与新增行同一门槛：填错的行不发 edit（避免把空名、非法号码/种子、人数不符的组合写进业务数据）。
    // move 不携带字段值，仍照常发出，父页面只改归属。
    const values = changedValues(entry, row, meta)
    const keys = Object.keys(values)
    if (keys.length && validateRow(row, meta, keys)) return
    if (Object.keys(values).length) edits.push({ type: 'edit', id: row.id, values })
    if (row.__moveTo) moves.push({ type: 'move', id: row.id, targetId: row.__moveTo })
  })

  // 固定 remove → edit → move → add，父页面按序应用即可，不必自己排依赖
  return [...removes, ...edits, ...moves, ...additions]
}

/** 粘贴板是否有未提交输入：非空文本即算（父页面据此防丢失） */
export function pasteHasInput(text) {
  return String(text || '').trim() !== ''
}

/** 是否存在未应用输入：diff 事件或粘贴板残留文本 */
export function hasUnappliedInput(base, rows, meta, pasteText) {
  return diffRoster(base, rows, meta).length > 0 || pasteHasInput(pasteText)
}

/**
 * 按字段校验：only 传本次真正改动过的字段（新增行传全部可见字段）。
 * 只拦「这次改坏的值」，不拦历史脏数据 —— 例如导入结果里人数不足的组合，
 * 用户可以先只改种子，不必被迫一次修完所有缺陷。
 */
export function validateRow(row, meta = {}, only) {
  const list = Array.isArray(only) && only.length ? only : visibleFields(meta)
  const values = sanitizeValues(row, meta)
  if (list.includes('members')) {
    if (values.members.length !== 2) return '双打组合需恰好 2 人，请补齐或删掉多余成员'
    if (normalizeName(values.members[0]) === normalizeName(values.members[1])) return '组合内两人不能同名'
  }
  if (list.includes('name') && !list.includes('members') && !values.name) return '姓名/队名不能为空'
  if (list.includes('seed') && row.seed != null && String(row.seed).trim() !== '' && values.seed == null) {
    return '种子须为正整数'
  }
  if (list.includes('number') && row.number != null && String(row.number).trim() !== '') {
    const num = Number(String(row.number).trim())
    if (!Number.isInteger(num) || num <= 0) return '号码须为正整数'
  }
  return ''
}

/** 字段是否有低置信/分歧等待复核元信息（父页面已把 entry.checks 映射进 fieldMeta） */
export function needsReview(entry) {
  if (!entry) return false
  if (Array.isArray(entry.issues) && entry.issues.length) return true
  const meta = entry.fieldMeta
  if (!meta || typeof meta !== 'object') return false
  return Object.keys(meta).some((key) => {
    if (key === 'org') return false
    const item = meta[key]
    if (!item || typeof item !== 'object') return !!item
    if (item.resolved) return false
    return item.low === true || item.confidence === 'low' || (Array.isArray(item.options) && item.options.length > 1)
  })
}

export function manualFieldLabels(fields) {
  const LABEL = { name: '姓名', number: '号码', members: '组合', captain: '队长', libero: '自由人', seed: '种子' }
  return (Array.isArray(fields) ? fields : []).map((f) => LABEL[f] || f)
}



/**
 * 行级未应用状态：changed/invalid 按真实草稿差异算，不从 change 事件反推
 * （add 事件不带 id，反推会漏判未填完或填错的新行）。
 * 返回 { changedIds, invalidIds:Map(id->error), removedIds, eventCount, unapplied }
 * unapplied 覆盖三类：改过的既有行、待处理的新行（哪怕还没填完）、粘贴板里未追加的文本。
 */
export function rosterPendingState(base, rows, meta, pasteText) {
  const baseList = Array.isArray(base) ? base : []
  const draftList = Array.isArray(rows) ? rows : []
  const baseById = new Map(baseList.map((e) => [e && e.id, e]))
  const changedIds = new Set()
  const invalidIds = new Map()
  const removedIds = new Set()

  draftList.forEach((row) => {
    if (!row || row.id == null) return
    if (row.__removed) {
      if (!isNewRowId(row.id)) removedIds.add(row.id)
      return
    }
    let changedKeys = null
    if (isPendingAdd(row)) {
      changedIds.add(row.id)
      changedKeys = visibleFields(meta)
    } else {
      const entry = baseById.get(row.id)
      if (!entry) return
      changedKeys = Object.keys(changedValues(entry, row, meta))
      if (!row.__moveTo && !changedKeys.length) return
      changedIds.add(row.id)
    }
    // 校验同样只看本次真正改动的字段：历史脏数据不阻塞无关修改，改坏的值一律拦住
    const error = validateRow(row, meta, changedKeys)
    if (error) invalidIds.set(row.id, error)
  })

  // 同上：基线里新增的行不计入待删除

  const eventCount = diffRoster(baseList, draftList, meta).length
  const unapplied = changedIds.size > 0 || removedIds.size > 0 || eventCount > 0 || pasteHasInput(pasteText)
  return { changedIds, invalidIds, removedIds, eventCount, unapplied }
}













/**
 * 把已发出的 change 事件应用到组件认可的基线（乐观推进）。
 * 用途：emit 之后父页面的 :entries 可能还要下一个 tick 或接口回来才更新，
 * 此时若用旧基线重置草稿，刚应用的编辑会被回滚，下一次粘贴会把旧姓名再提交一遍。
 * 组件当前用 await nextTick() + reseed() 覆盖同 tick 回写的常见路径；
 * 若某个父页面回写跨更多 tick（例如等接口），在 emit 后调本函数推进 syncedBase 即可兜住。
 * add 条目用 tmp- 前缀的本地 id，父页面回写后被真 id 取代。
 */
export function applyChangeEvents(base, events, tempSeq = 0) {
  let list = (Array.isArray(base) ? base : []).map((entry) => ({ ...entry }))
  const extras = []
  let seq = Number(tempSeq) || 0
  ;(events || []).forEach((event) => {
    if (!event || !event.type) return
    if (event.type === 'remove') {
      list = list.filter((entry) => entry.id !== event.id)
      return
    }
    if (event.type === 'edit') {
      const at = list.findIndex((entry) => entry.id === event.id)
      if (at >= 0) list[at] = { ...list[at], ...(event.values || {}) }
      return
    }
    if (event.type === 'move') return
    if (event.type !== 'add') return
    const payload = event.values || (event.rows && event.rows[0])
    if (!payload) return
    extras.push({
      id: `tmp-${++seq}`, __optimistic: true,
      name: payload.name,
      number: payload.number,
      seed: payload.seed,
      members: payload.members,
      captain: payload.captain,
      libero: payload.libero,
    })
  })
  return { base: list.concat(extras), tempSeq: seq }
}

