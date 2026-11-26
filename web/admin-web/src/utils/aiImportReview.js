import { getWrapper, parsePath, resolveDisagreementByPath, wrappedValue } from './aiImportDraft.js'

const copy = (value) => (value == null ? null : JSON.parse(JSON.stringify(value)))
export const rosterLabels = {
  name: '姓名',
  jerseyNumber: '号码',
  seed: '种子',
  captain: '队长',
  libero: '自由人',
  members: '双打成员',
}

// 原始识别值只在第一次人工编辑时留存。新值不携带旧引文，也不借用队名作为人名出处。
export function writeManual(draft, manual, path, value) {
  const key = path.slice(path.lastIndexOf('.') + 1)
  const owner = getWrapper(draft, path.slice(0, path.lastIndexOf('.')))
  if (!owner) return
  const old = owner[key]
  if (
    JSON.stringify(key === 'members' ? old : wrappedValue(old)) === JSON.stringify(value) &&
    old?.confidence !== 'low'
  )
    return
  const original = manual[path] ? manual[path].original : copy(old)
  manual[path] = { value: copy(value), original }
  owner[key] =
    key === 'members' ? copy(value) : { value, confidence: value == null ? null : 'high', evidence: [] }
  resolveDisagreementByPath(draft, path)
}

// 名单通过数组下标引用。删行/移动要同步迁移人工标记与分歧，否则后一位会继承前一位的历史。
export function relocateRow(draft, manual, listPath, index, destPath = null) {
  const list = getWrapper(draft, listPath)
  const dest = destPath && getWrapper(draft, destPath)
  if (!list?.[index] || (destPath && (!Array.isArray(dest) || dest === list))) return false
  const destination = dest ? `${destPath}[${dest.length}]` : null
  const mapPath = (path) => {
    if (!path.startsWith(`${listPath}[`)) return path
    const match = /^\[(\d+)\](.*)$/.exec(path.slice(listPath.length))
    if (!match) return path
    const i = Number(match[1])
    if (i === index) return destination && destination + match[2]
    return i > index ? `${listPath}[${i - 1}]${match[2]}` : path
  }
  const fields = Object.entries(manual)
  for (const [key] of fields) delete manual[key]
  for (const [key, record] of fields) {
    const next = mapPath(key)
    if (next) manual[next] = record
  }
  if (draft.crossCheck?.disagreements) {
    draft.crossCheck.disagreements = draft.crossCheck.disagreements.flatMap((item) => {
      const path = item?.path && mapPath(item.path)
      return path ? [{ ...item, path }] : []
    })
  }
  const [row] = list.splice(index, 1)
  if (dest) dest.push(row)
  // 手写分组同样引用参赛方下标；不猜新成员属于哪一组，未分配时由规则校验提示。
  const owner =
    listPath === 'teams'
      ? draft
      : listPath.endsWith('.players')
        ? getWrapper(draft, listPath.slice(0, -8))
        : null
  for (const groupField of [owner?.groups, owner?.ruleMapping?.groups]) {
    if (Array.isArray(groupField?.value))
      groupField.value = groupField.value
        .map((group) => group.filter((i) => i !== index).map((i) => (i > index ? i - 1 : i)))
        .filter((group) => group.length)
  }
  return true
}

export function editRow(draft, manual, listPath, index, values) {
  const team = listPath.startsWith('teams')
  for (const [field, value] of Object.entries(values || {})) {
    if (!(team ? ['name', 'number', 'captain', 'libero'] : ['name', 'members', 'seed']).includes(field))
      continue
    const key = field === 'number' ? 'jerseyNumber' : field
    writeManual(draft, manual, `${listPath}[${index}].${key}`, value)
    if (key === 'captain' && value === true) {
      getWrapper(draft, listPath).forEach((other, i) => {
        if (i !== index && wrappedValue(other?.captain) === true)
          writeManual(draft, manual, `${listPath}[${i}].captain`, false)
      })
    }
  }
}

// 新增时未设置的身份保持未知，既不声明为“非队长”，也不计入人工字段。
export function appendRow(draft, manual, listPath, values) {
  const list = getWrapper(draft, listPath)
  const fields = { ...values }
  for (const key of ['captain', 'libero']) if (fields[key] !== true) delete fields[key]
  list.push({})
  editRow(draft, manual, listPath, list.length - 1, fields)
}

export function scopeAt(path = '') {
  const [kind, scope, collection, row] = parsePath(path)
  return {
    kind,
    scope: typeof scope === 'number' ? scope : null,
    row: ['players', 'members'].includes(collection) && typeof row === 'number' ? row : null,
  }
}

// 一次只发一个快照；若等待期间又有修改，必须再保存一次才能离页/提交。
export function createDraftSaver(snapshot, persist, state) {
  let revision = 0,
    saved = 0,
    running = null
  function flush() {
    if (running) return running
    if (saved === revision) return Promise.resolve(true)
    running = (async () => {
      try {
        while (saved < revision) {
          const target = revision
          state('saving')
          await persist(snapshot())
          saved = target
        }
        state('saved')
        return true
      } catch (error) {
        state('error', error)
        return false
      }
    })().finally(() => {
      running = null
    })
    return running
  }
  return {
    mark() {
      revision++
      state('pending')
    },
    flush,
    dirty: () => revision !== saved,
  }
}

export function safeReviewNotice(message) {
  const text = String(message || '')
  if (/证据|evidence|anchor|锚定/.test(text)) return '部分字段没有对应的原文出处，请对照文件确认或补录。'
  if (/分组明细|清空 groups|座次|groups/.test(text)) return '分组或座次未能完整识别，请对照原文件核对。'
  if (/drawMode|手写签表/.test(text)) return '检测到预先安排的签表，请核对赛制与编排方式。'
  if (/双模型|两次识别不一致/.test(text)) return '部分名单数量的识别结果不一致，请对照原文件核对人数。'
  if (/归属失败|未命名实体|同名实体|合并|分片|LLM|解析失败|结构未识别|未抽到成员/.test(text)) return '部分名单或规则内容未能准确归类，请重点核对各组名单和赛制。'
  if (/号码和自由人|不生效|自动关闭|忽略|支持/.test(text)) return '有些赛制设置不适用于当前项目，请展开规则查看。'
  return '系统发现一项待复核内容，请对照原文件检查名单和赛制。'
}

