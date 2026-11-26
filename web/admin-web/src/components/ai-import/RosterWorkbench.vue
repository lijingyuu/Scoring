<template>
  <section class="roster-workbench" :class="{ 'has-pending': unapplied }" @keydown.esc="resetChanges" @keydown.ctrl.enter.prevent="applyChanges">
    <header class="rw-head">
      <h3 class="rw-title">{{ title || (teamMode ? '队员名单' : '参赛名单') }}</h3>
      <span class="rw-form">{{ formLabel }}</span>
      <span class="rw-count">{{ liveRows.length }} 条</span>
    </header>
    <p class="rw-hint muted">{{ fieldHint }}</p>

    <div v-if="editable" class="rw-bar rw-tools">
      <button type="button" class="rw-disclosure" :aria-expanded="pasteOpen ? 'true' : 'false'" :aria-controls="pasteId" @click="pasteOpen = !pasteOpen">
        粘贴名单<span v-if="pasteHasText" class="rw-disclosure-tag">未追加 {{ pasteRows.length }} 行</span>
      </button>
    </div>

    <div v-if="editable && pasteOpen" class="rw-paste">
      <label class="rw-paste-label" :for="pasteId">粘贴名单：只追加到末尾，不覆盖也不合并既有行；歧义行不会写入</label>
      <textarea :id="pasteId" v-model="pasteText" class="rw-paste-input" rows="4" spellcheck="false" :placeholder="pastePlaceholder"></textarea>
      <div v-if="pasteRows.length" class="rw-paste-preview">
        <p class="rw-paste-sum">可追加 {{ appendableCount }} 行 · 需修改 {{ blockedCount }} 行 · 同名待定 {{ dupeCount }} 行</p>
        <ul class="rw-paste-list">
          <li v-for="row in pasteRows" :key="row.lineNo" class="rw-paste-item" :class="{ 'is-block': isBlocking(row.reason), 'is-optional': row.reason === 'dupe' }">
            <input :id="`${pasteId}-line-${row.lineNo}`" v-model="row.checked" type="checkbox" :disabled="isBlocking(row.reason)" />
            <label :for="`${pasteId}-line-${row.lineNo}`" class="rw-paste-line">
              <span class="rw-paste-no">第 {{ row.lineNo }} 行</span>
              <code class="rw-paste-raw">{{ row.line || '（空行）' }}</code>
              <span class="rw-parsed">{{ row.name || '—' }}</span>
              <span v-if="row.number != null" class="rw-parsed">号码 {{ row.number }}</span>
              <span v-if="row.reason" class="rw-paste-reason">{{ reasonText(row.reason) }}</span>
            </label>
          </li>
        </ul>
      </div>
      <p v-else-if="pasteHasText" class="rw-paste-sum">当前文本没解析出名单行，改完格式再追加。</p>
      <div class="rw-bar rw-paste-actions">
        <button type="button" class="rw-btn primary" :disabled="!appendableCount" @click="appendFromPaste">追加勾选的 {{ appendableCount }} 行</button>
        <button type="button" class="rw-btn ghost" @click="clearPaste">取消粘贴</button>
        <button type="button" class="rw-btn ghost" @click="pasteOpen = false">收起</button>
      </div>
    </div>
    <table class="rw-table">
      <caption class="rw-sr">{{ teamMode ? '队员名单编辑表' : doubles ? '双打组合名单编辑表' : '参赛名单编辑表' }}</caption>
      <thead>
        <tr>
          <th class="rw-num">#</th>
          <th>{{ teamMode ? '队员' : doubles ? '组合（恰 2 人）' : '姓名' }}</th>
          <th v-if="showNumber" class="rw-num">号码</th>
          <th v-if="showLibero" class="rw-check">自由人</th>
          <th v-if="showCaptain" class="rw-check">队长</th>
          <th v-if="showSeed" class="rw-num">种子</th>
          <th class="rw-ops">操作</th>
        </tr>
      </thead>
      <tbody>
        <template v-for="(row, index) in viewRows" :key="row.id">
          <tr :id="`roster-${row.id}`" class="rw-row" :class="{ 'is-pending': row.changed, 'is-removing': row.removed }" :tabindex="editable ? 0 : -1" @keydown.down.prevent="focusSibling(index, 1)" @keydown.up.prevent="focusSibling(index, -1)">
            <td class="rw-num">{{ index + 1 }}</td>
            <td class="rw-name" data-field="姓名">
              <template v-if="editable && !row.removed">
                <span v-if="showMembers" class="rw-pair">
                  <input v-for="(member, mi) in row.draft.members" :key="mi" v-model="row.draft.members[mi]" class="rw-input rw-input-member" :aria-label="`第 ${mi + 1} 名组合成员`" placeholder="成员姓名" />
                  <button type="button" class="rw-link" @click="addMemberSlot(row)">加一人</button>
                  <button v-if="row.draft.members.length > 2" type="button" class="rw-link danger" @click="removeMemberSlot(row)">减一人</button>
                </span>
                <input v-else v-model="row.draft.name" class="rw-input rw-input-name" aria-label="姓名" placeholder="姓名" />
              </template>
              <span v-else class="rw-static">{{ row.displayName || '—' }}</span>
              <p v-if="showMembers && row.memberCount !== 2" class="rw-warn">{{ row.memberCount > 2 ? `识别到 ${row.memberCount} 人，需改为恰好 2 人（不取前两人）` : '需补齐第 2 名成员' }}</p>
              <span v-if="row.changed && !row.removed" class="rw-badge pending">待应用</span>
              <span v-if="row.removed" class="rw-badge removing">待移除</span>
              <span v-if="row.movingLabel" class="rw-badge moving">移动到 {{ row.movingLabel }}</span>
              <span v-if="row.isNew" class="rw-badge new">新增</span>
              <span v-for="label in row.manualLabels" :key="label" class="rw-badge manual">手工·{{ label }}</span>
              <ul v-if="row.issues.length" class="rw-issues"><li v-for="issue in row.issues" :key="issue">{{ issue }}</li></ul>
              <p v-if="row.changed && row.error" class="rw-error">{{ row.error }}</p>
            </td>
            <td v-if="showNumber" class="rw-num" data-field="号码">
              <input v-if="editable && !row.removed" v-model="row.draft.number" class="rw-input rw-input-num" inputmode="numeric" aria-label="号码" placeholder="—" />
              <span v-else class="rw-static">{{ row.numberText }}</span>
            </td>
            <td v-if="showLibero" class="rw-check" data-field="自由人">
              <input v-if="editable && !row.removed" type="checkbox" :checked="!!row.draft.libero" aria-label="自由人" @change="setDeclaredField(row, 'libero', $event.target.checked)" />
              <span v-else class="rw-static">{{ row.liberoText }}</span>
            </td>
            <td v-if="showCaptain" class="rw-check" data-field="队长">
              <button v-if="editable && !row.removed" type="button" class="rw-captain" :class="{ 'is-on': !!row.draft.captain }" :aria-pressed="!!row.draft.captain" @click="setDeclaredField(row, 'captain', !row.draft.captain)">{{ row.draft.captain ? '队长' : '设为队长' }}</button>
              <span v-else class="rw-static">{{ row.captainText }}</span>
            </td>
            <td v-if="showSeed" class="rw-num" data-field="种子">
              <input v-if="editable && !row.removed" v-model="row.draft.seed" class="rw-input rw-input-num" inputmode="numeric" aria-label="种子" placeholder="—" />
              <span v-else class="rw-static">{{ row.seedText }}</span>
            </td>
            <td class="rw-ops" data-field="操作">
              <button v-if="editable && !row.removed" type="button" class="rw-link danger" @click="markRemove(row)">移除</button>
              <button v-else-if="editable" type="button" class="rw-link" @click="undoRemove(row)">取消移除</button>
              <span v-else class="muted">—</span>
            </td>
          </tr>
          <tr v-if="row.review" class="rw-review">
            <td :colspan="columnCount"><slot name="review" :entry="row.source" :fields="row.contractFields" /></td>
          </tr>
        </template>
        <tr v-if="!viewRows.length"><td :colspan="columnCount" class="muted">名单为空，可「新增队员」或粘贴追加。</td></tr>
      </tbody>
    </table>

    <div v-if="editable" class="rw-add">
      <button type="button" class="rw-btn" @click="addBlankRow">＋ 新增队员</button>
      <span v-if="newRowHint" class="muted">{{ newRowHint }}</span>
    </div>

    <p v-if="showCaptain && captainCount > 1" class="rw-warn">当前有 {{ captainCount }} 名队长，每队只能保留 1 名。</p>

    <footer class="rw-foot">
      <span class="muted" aria-live="polite">{{ footText }}</span>
      <div class="rw-bar">
        <button type="button" class="rw-btn ghost" :disabled="!unapplied" @click="resetChanges">取消变更</button>
        <button type="button" class="rw-btn primary" :disabled="!hasApplicable || !!invalidRow" @click="applyChanges">应用变更</button>
      </div>
    </footer>
  </section>
</template>


<script setup>
// 独立名单工作台：名单数据由父页面持有（props.entries），本组件只维护「未应用输入」草稿，
// 所有写操作都通过 change 事件交回父页面，应用成功后立即以基线重置草稿（不会重复发同一变更）。
// change 契约：
//   {type:'edit', id, values:{name?,number?,members?,captain?,libero?,seed?}}
//   {type:'add', values:{...}}            手工新增单行
//   {type:'add', rows:[{name,number?,members?}]}  粘贴追加（逐行一个事件，号码与双打成员原样携带）
//   {type:'remove', id} / {type:'move', id, targetId}
// evidence(entry)：来源交父页面渲染；行锚点 id = roster-<entry.id>。
// editing(boolean)：含未应用的表格改动与粘贴板里尚未提交的文本，供父页面切队/离页/提交前防丢失。
// 低置信与分歧控件不在本组件：needsReview(entry)（父页面已把 entry.checks 映射为 fieldMeta）命中的行
// 下方渲染 slot name="review"，作用域 { entry, fields }。
import { computed, nextTick, onBeforeUnmount, reactive, ref, watch } from 'vue'
import {
  VOLLEYBALL,
  diffRoster,
  draftRowBlank,
  draftRowFromEntry,
  draftRowFromPaste,
  isBlocking,
  manualFieldLabels,
  markPasteDupes,
  needsReview,
  normalizedNumber,
  pairName,
  parseRosterPaste,
  pasteHasInput,
  pasteRowsToPayload,
  reasonText,
  rosterPendingState,
  sanitizeValues,
  visibleFields,
} from '../../utils/aiImportRoster'

const props = defineProps({
  entries: { type: Array, default: () => [] },
  teamMode: { type: Boolean, default: false },
  doubles: { type: Boolean, default: false },
  sport: { type: Number, default: null },
  title: { type: String, default: '' },
  editable: { type: Boolean, default: true },
  destinations: { type: Array, default: () => [] },
})

const emit = defineEmits(['change', 'evidence', 'editing'])

const meta = computed(() => ({ teamMode: props.teamMode, doubles: props.doubles, sport: props.sport }))
const fields = computed(() => visibleFields(meta.value))
const showNumber = computed(() => fields.value.includes('number'))
const showLibero = computed(() => fields.value.includes('libero'))
const showCaptain = computed(() => fields.value.includes('captain'))
const showSeed = computed(() => fields.value.includes('seed'))
const showMembers = computed(() => fields.value.includes('members'))
const isVolleyball = computed(() => Number(props.sport) === VOLLEYBALL)
const columnCount = computed(() => 3 + [showNumber, showLibero, showCaptain, showSeed].filter((f) => f.value).length)

const formLabel = computed(() => {
  const sportName = props.sport === null ? '' : isVolleyball.value ? '排球' : '羽毛球'
  const shape = props.teamMode ? '团体队员' : props.doubles ? '双打组合' : '单打'
  return [sportName, shape].filter(Boolean).join(' · ')
})

const fieldHint = computed(() => {
  if (props.teamMode) {
    return isVolleyball.value
      ? '排球名单可以填号码、自由人和队长；每队只能有一名队长。'
      : '羽毛球团体名单只填姓名与队长。'
  }
  return props.doubles
    ? '每个组合恰好两人，成员改动会同步更新展示名。'
    : '种子仅接受正整数，文档未标种子即留空。'
})

const pastePlaceholder = computed(() => {
  if (props.teamMode) {
    return isVolleyball.value
      ? '每行一名队员：姓名 号码 / 号码 姓名 / 号码<Tab>姓名（表格粘贴原样即可）。多余列或多个号码列会标为需修改，不做猜测。'
      : '每行一名队员姓名。不自动设队长。'
  }
  return props.doubles
    ? '每行一个组合，两名成员用空格或 / 分隔。三人及以上标为需修改，不取前两人。'
    : '每行一名姓名。'
})

const pasteId = `rw-paste-${Math.random().toString(36).slice(2, 8)}`
const pasteText = ref('')
const pasteRows = ref([])
// 默认突出名单本身：已有行时粘贴区折叠；空队（或名单被清空）默认展开，省去每组先跨四行输入框。
const pasteOpen = ref(props.entries.length === 0)
watch(
  () => props.entries.length,
  (count) => {
    if (count === 0) pasteOpen.value = true
  },
)
const pasteHasText = computed(() => pasteHasInput(pasteText.value))
const rows = reactive([])
let addSeq = 0

// 组件认可的名单基线：起初等于父页面传入的 entries，应用变更后先乐观推进，
// 等父页面的 :entries 真正回写（可能隔一个 tick 或等接口）再以父页面为权威吸收。
const syncedBase = ref(props.entries.map((entry) => ({ ...entry })))
let tmpSeq = 0

function reseed() {
  rows.splice(0, rows.length, ...syncedBase.value.map((entry) => draftRowFromEntry(entry, meta.value)))
}
reseed()

watch(
  () => props.entries,
  () => {
    // 先看用户手上有没有未提交的输入，再替换基线：有输入时绝不能整表重置
    const dirty = unapplied.value
    syncedBase.value = props.entries.map((entry) => ({ ...entry }))
    if (!dirty) {
      reseed()
      return
    }
    const known = new Set(rows.map((row) => row.id))
    syncedBase.value.forEach((entry) => {
      if (!known.has(entry.id)) rows.push(draftRowFromEntry(entry, meta.value))
    })
  },
  { deep: true },
)

function refreshPastePreview() {
  pasteRows.value = markPasteDupes(parseRosterPaste(pasteText.value, meta.value), syncedBase.value)
}
watch(pasteText, refreshPastePreview)

// 行级差异与校验独立于 change 事件：add 事件不带 id，靠事件反推会漏判未填完的新行。
const pendingState = computed(() => rosterPendingState(syncedBase.value, rows, meta.value, pasteText.value))
const pendingEvents = computed(() => diffRoster(syncedBase.value, rows, meta.value))
const hasApplicable = computed(() => pendingState.value.eventCount > 0)
const unapplied = computed(() => pendingState.value.unapplied)
const changedIds = computed(() => pendingState.value.changedIds)
const invalidRow = computed(() => {
  const map = pendingState.value.invalidIds
  if (!map.size) return null
  const row = rows.find((item) => map.has(item.id))
  return row ? { id: row.id, error: map.get(row.id) } : null
})
const appendableCount = computed(() => pasteRows.value.filter((row) => row.checked && !isBlocking(row.reason)).length)
const blockedCount = computed(() => pasteRows.value.filter((row) => isBlocking(row.reason)).length)
const dupeCount = computed(() => pasteRows.value.filter((row) => row.reason === 'dupe').length)
const liveRows = computed(() => viewRows.value.filter((row) => !row.removed))
const captainCount = computed(() => liveRows.value.filter((row) => !!row.draft.captain).length)
const newRowHint = computed(() => {
  if (!props.teamMode) return ''
  return isVolleyball.value ? '新行的号码、队长、自由人都留空，不自动指定队长。' : '新行的队长留空，不自动指定。'
})

const footText = computed(() => {
  if (invalidRow.value) return `该行未填对：${invalidRow.value.error}；填好或移除该行之后才能应用`
  if (!unapplied.value) return '没有未应用的改动'
  const parts = []
  if (hasApplicable.value) parts.push(`${pendingEvents.value.length} 处名单变更`)
  const waiting = pendingState.value.changedIds.size - pendingEvents.value.length
  if (waiting > 0) parts.push(`${waiting} 行待填写或移除`)
  if (pendingState.value.removedIds.size) parts.push(`${pendingState.value.removedIds.size} 行待移除`)
  if (pasteHasInput(pasteText.value)) parts.push('粘贴板里还有未追加的文本')
  return `${parts.join(' + ')} 未应用（Ctrl+Enter 应用，Esc 取消）`
})

watch(
  () => unapplied.value,
  (active) => emit('editing', active),
  { immediate: true },
)

const baseById = computed(() => new Map(syncedBase.value.map((entry) => [entry.id, entry])))

function viewRow(row) {
  const isNew = typeof row.id === 'string' && row.id.startsWith('new-')
  const entry = isNew ? null : baseById.value.get(row.id) || {}
  const values = sanitizeValues(row, meta.value)
  const source = isNew
    ? { id: row.id, name: values.name, number: values.number ?? null, seed: values.seed ?? null, members: values.members || undefined, captain: !!row.captain, libero: !!row.libero, evidence: [], issues: [] }
    : entry
  const removed = !!row.__removed
  return {
    id: row.id,
    draft: row,
    source,
    contractFields: values,
    memberCount: (row.members || []).filter((m) => String(m || '').trim()).length,
    displayName: showMembers.value ? pairName(row.members) : String(row.name || '').trim(),
    changed: !removed && changedIds.value.has(row.id),
    removed,
    isNew,
    movingTo: row.__moveTo || '',
    movingLabel: row.__moveTo ? labelOf(row.__moveTo) : '',
    manualLabels: manualFieldLabels(source.manualFields),
    issues: Array.isArray(source.issues) ? source.issues : [],
    evidenceCount: Array.isArray(source.evidence) ? source.evidence.length : 0,
    review: !isNew && needsReview(source),
    error: pendingState.value.invalidIds.get(row.id) || String(),
    numberText: formatNumber(source.number),
    seedText: source.seed == null ? '—' : String(source.seed),
    captainText: source.captain ? '队长' : '—',
    liberoText: source.libero ? '是' : '—',
  }
}
const viewRows = computed(() => rows.map(viewRow))

function labelOf(destId) {
  const dest = props.destinations.find((d) => d && String(d.id) === String(destId))
  return dest ? dest.label : String(destId)
}

function formatNumber(value) {
  const num = normalizedNumber(value)
  return num == null ? '—' : String(num)
}

// 只记录用户明确填过的布尔声明：未点过的队长/自由人不会出现在 add 载荷里
function setDeclaredField(row, field, value) {
  row.draft[field] = value
  const list = row.draft.__set || []
  if (!list.includes(field)) row.draft.__set = [...list, field]
}

function addBlankRow() {
  rows.push(draftRowBlank(`new-${++addSeq}`, meta.value))
  focusRow(rows[rows.length - 1].id, true)
}

function appendFromPaste() {
  pasteRowsToPayload(pasteRows.value, meta.value).forEach((item) => rows.push(draftRowFromPaste(item, `new-${++addSeq}`)))
  clearPaste()
}

function clearPaste() {
  pasteText.value = ''
  pasteRows.value = []
  if (syncedBase.value.length) pasteOpen.value = false
}

function addMemberSlot(row) {
  if (!Array.isArray(row.members)) row.members = []
  row.members.push('')
}

function removeMemberSlot(row) {
  if (!Array.isArray(row.members) || row.members.length <= 1) return
  row.members.splice(row.members.length - 1, 1)
}

function setMove(row, targetId) {
  if (targetId) row.__moveTo = targetId
  else delete row.__moveTo
}

function markRemove(row) {
  if (typeof row.id === 'string' && row.id.startsWith('new-')) {
    const index = rows.findIndex((item) => item.id === row.id)
    if (index >= 0) rows.splice(index, 1)
    return
  }
  row.__removed = true
}

function undoRemove(row) {
  delete row.__removed
}

async function applyChanges() {
  if (invalidRow.value) {
    focusRow(invalidRow.value.id, true)
    return
  }
  const events = pendingEvents.value
  if (!events.length) return
  events.forEach((event) => emit('change', event))
  // 父级修改草稿后，Vue 会在下一轮渲染中传入更新后的 entries。
  await nextTick()
  reseed()
  // 粘贴板里尚未追加的文本保持原样：应用表格变更不等于丢弃用户输入。
}

function resetChanges() {
  reseed()
  clearPaste()
}

function focusRow(id, focusInput) {
  const el = document.getElementById(`roster-${id}`)
  if (!el) return
  el.focus()
  if (!focusInput) return
  const input = el.querySelector('input:not([type="checkbox"]), select')
  if (input) input.focus()
}

function focusSibling(index, delta) {
  const target = viewRows.value[index + delta]
  if (target) focusRow(target.id, false)
}

onBeforeUnmount(() => {
  if (unapplied.value) emit('editing', false)
})
</script>





<style scoped>
/* 组件本身不再套一层边框和暗底：父页面已有 panel，避免两层框叠在一起 */
.roster-workbench {
  font-size: 14px;
  color: inherit;
}
.rw-head {
  display: flex;
  gap: 12px;
  align-items: baseline;
  flex-wrap: wrap;
}
.rw-title {
  margin: 0;
  font-size: 16px;
  line-height: 1.3;
}
.rw-form,
.rw-count,
.rw-hint {
  color: var(--muted);
  font-size: 13px;
}
.rw-hint {
  margin: 2px 0 8px;
}
.rw-bar {
  display: flex;
  gap: 10px 14px;
  align-items: center;
  flex-wrap: wrap;
}
.rw-tools {
  margin-bottom: 8px;
}
.rw-add {
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
  margin-top: 8px;
  font-size: 12.5px;
}
.rw-btn,
.rw-disclosure {
  border: 1px solid var(--line);
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 13px;
  padding: 7px 12px;
  min-height: 34px;
  cursor: pointer;
}
.rw-disclosure-tag {
  color: var(--accent);
  margin-left: 8px;
}
.rw-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.rw-btn.primary,
.rw-disclosure[aria-expanded="true"] {
  border-color: var(--accent);
}
.rw-paste {
  margin: 0 0 14px;
}
.rw-paste-label {
  display: block;
  font-size: 13px;
  margin-bottom: 6px;
  color: var(--muted);
}
.rw-paste-input {
  width: 100%;
  max-width: 46rem;
  font-family: Consolas, 'Courier New', monospace;
  font-size: 13px;
  color: inherit;
  border: 1px solid var(--line);
  background: transparent;
  padding: 8px;
  resize: vertical;
}
.rw-paste-preview,
.rw-paste-actions {
  margin-top: 10px;
}
.rw-paste-sum {
  margin: 10px 0 6px;
  font-size: 13px;
  color: var(--muted);
}
.rw-paste-list {
  list-style: none;
  margin: 0;
  padding: 0;
  max-height: 220px;
  overflow: auto;
}
.rw-paste-item {
  border-bottom: 1px solid var(--line);
  padding: 7px 0;
  display: flex;
  gap: 10px;
  align-items: flex-start;
}
.rw-paste-item input[type="checkbox"] {
  width: 18px;
  height: 18px;
  margin-top: 2px;
}
.rw-paste-line {
  display: inline-flex;
  gap: 10px;
  align-items: baseline;
  flex-wrap: wrap;
}
.rw-paste-no {
  color: var(--muted);
  font-family: Consolas, 'Courier New', monospace;
  font-size: 12.5px;
  min-width: 3.6rem;
}
.rw-paste-raw {
  font-family: Consolas, 'Courier New', monospace;
  font-size: 12.5px;
  border: 1px solid var(--line);
  padding: 1px 5px;
}
.rw-parsed {
  font-weight: 600;
}
.rw-paste-reason {
  font-size: 12.5px;
  color: var(--warn-ink);
}
.rw-paste-item.is-block .rw-paste-reason {
  color: var(--danger);
}
.rw-paste-item.is-optional .rw-paste-reason {
  color: var(--accent);
}
.rw-table {
  border-collapse: collapse;
  font-size: 13.5px;
  width: auto;
  min-width: 0;
}
.rw-table th,
.rw-table td {
  border: 1px solid var(--line);
  padding: 3px 8px;
  text-align: left;
  vertical-align: middle;
}
.rw-table th {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--muted);
}
.rw-num {
  width: 3.2rem;
}
.rw-check {
  width: 4.4rem;
}
.rw-ops {
  width: 5.6rem;
  white-space: nowrap;
}
.rw-row:focus-visible {
  outline: 2px solid rgb(var(--focus-rgb, 96, 165, 250));
  outline-offset: -2px;
}
.rw-row.is-pending td {
  background: rgba(var(--focus-rgb, 96, 165, 250), 0.08);
}
.rw-row.is-removing td {
  opacity: 0.55;
}
.rw-name {
  width: auto;
}
.rw-badge {
  display: inline-block;
  font-size: 11.5px;
  line-height: 17px;
  padding: 0 6px;
  border: 1px solid currentColor;
  margin-left: 8px;
  vertical-align: 2px;
}
.rw-badge.pending,
.rw-badge.moving {
  color: var(--accent);
}
.rw-badge.new {
  color: var(--success);
}
.rw-badge.removing {
  color: var(--danger);
}
.rw-badge.manual {
  color: var(--muted);
}
.rw-issues {
  margin: 3px 0 0;
  padding-left: 16px;
  color: var(--warn-ink);
  font-size: 12.5px;
}
.rw-error,
.rw-warn {
  color: var(--danger);
  font-size: 12.5px;
  margin: 4px 0 0;
}
.rw-input {
  font: inherit;
  padding: 3px 6px;
  min-height: 28px;
  border: 1px solid var(--line);
  background: transparent;
  color: inherit;
}
.rw-input-name {
  display: block;
  width: 6.5em;
  max-width: 100%;
}
.rw-input-member {
  width: 6.5em;
  max-width: 100%;
}
.rw-input-num {
  width: 100%;
  max-width: 4rem;
}
.rw-table td input[type="checkbox"] {
  width: 16px;
  height: 16px;
  margin: 3px 0;
}
.rw-pair {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  align-items: center;
}
.rw-static {
  font-weight: 600;
}
.rw-captain {
  border: 1px solid var(--line);
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 12.5px;
  padding: 2px 8px;
  min-height: 26px;
  white-space: nowrap;
  cursor: pointer;
}
.rw-captain.is-on {
  border-color: var(--accent);
  color: var(--accent);
}
.rw-link {
  border: 1px solid var(--line);
  background: transparent;
  color: var(--accent);
  font: inherit;
  font-size: 12.5px;
  padding: 2px 8px;
  min-height: 26px;
  cursor: pointer;
}
.rw-link:hover:not(:disabled) {
  border-color: currentColor;
}
.rw-link.danger {
  color: var(--danger);
}
.rw-select {
  font: inherit;
  font-size: 13px;
  background: transparent;
  color: inherit;
  border: 1px solid var(--line);
  padding: 6px 6px;
  min-height: 34px;
  max-width: 11rem;
}
.rw-review td {
  border-top: 0;
  padding: 5px 8px;
}
.rw-foot {
  display: flex;
  gap: 12px 16px;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  margin-top: 14px;
  font-size: 13px;
}
.rw-sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
}
@media (max-width: 760px) {
  .rw-table thead {
    display: none;
  }
  .rw-table,
  .rw-table tbody,
  .rw-table tr,
  .rw-table td {
    display: block;
    width: 100%;
  }
  .rw-table tr {
    border: 1px solid var(--line);
    margin-bottom: 10px;
    padding: 6px;
  }
  .rw-table td {
    border: 0;
    padding: 4px;
  }
  .rw-table td.rw-ops {
    display: flex;
  }
  .rw-table td[data-field]::before {
    content: attr(data-field);
    display: block;
    color: var(--muted);
    font-size: 12px;
  }
  .rw-input-name,
  .rw-input-member,
  .rw-input-num,
  .rw-paste-input {
    max-width: 100%;
    width: 100%;
  }
}
</style>


