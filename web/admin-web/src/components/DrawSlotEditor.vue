<template>
  <div class="draw-slot-editor">
    <div class="draw-slot-toolbar">
      <div aria-live="polite">
        <strong>已安排 {{ placedCount }} / {{ roster.length }}</strong>
        <span class="muted"> · {{ slotCount }} 个签位 · {{ matches.length }} 场<span v-if="allowBye"> · {{ byeCount }} 个轮空</span></span>
      </div>
      <div v-if="!disabled" class="draw-slot-toolbar-actions">
        <button
          v-if="placedCount || byeCount"
          class="ghost-action small"
          :class="{ 'is-armed': clearArmed }"
          type="button"
          @click="onClearClick"
        >{{ clearArmed ? '再次点击确认清空' : '清空签位' }}</button>
        <button v-if="placedCount < roster.length || validation.hasEmpty" class="ghost-action small" type="button" @click="fillRandom">剩余随机填入</button>
      </div>
    </div>
    <p v-if="!disabled && roster.length" class="slot-guide">
      点击签位后从名单填入。<span v-if="placedCount > 0">在名单中选择已有签位的选手可直接交换。</span>
    </p>
    <div class="draw-board" :class="{ 'has-roster': !disabled && roster.length }">
      <div class="draw-match-grid">
        <template v-for="item in gridItems" :key="item.type === 'divider' ? item.key : item.match.index">
          <div v-if="item.type === 'divider'" class="draw-grid-divider" :class="item.kind"></div>
          <div
            v-else
            :ref="(el) => setMatchRef(el, item.match.index)"
            class="draw-match"
            :class="{ 'has-bye-conflict': bothByeIndexes.includes(item.match.index) }"
          >
            <div class="draw-match-heading">
              <strong>第 {{ item.match.number }} 场</strong>
              <span v-if="bothByeIndexes.includes(item.match.index)" class="conflict">双方不能同时轮空</span>
              <span v-else-if="isIncomplete(item.match.index)" class="muted">待安排</span>
            </div>
            <template v-for="index in [item.match.index * 2, item.match.index * 2 + 1]" :key="index">
              <span v-if="index % 2" class="draw-slot-vs">VS</span>
              <button
                type="button"
                class="draw-slot-btn"
                :class="slotClass(index)"
                :disabled="disabled"
                :aria-pressed="activeSlot === index"
                :title="slotText(index)"
                @click="onSlotClick(index)"
              >
                <span class="draw-slot-num">{{ index + 1 }} 号</span>
                <span class="draw-slot-name">{{ slotText(index) }}</span>
              </button>
            </template>
          </div>
        </template>
      </div>

      <p v-if="!disabled && !roster.length" class="muted">请先录入参赛名单，再安排签位。</p>
      <div v-if="picking && !disabled && roster.length" class="palette-shade" aria-hidden="true" @click="picking = false"></div>
      <div @keydown.esc="picking = false" v-if="!disabled && roster.length" class="draw-palette" :class="{ picking }">
        <button type="button" class="close-palette" @click="picking = false">完成</button>
        <button type="button" class="clear-slot" @click="clearSlot">清空当前签位</button>
        <div class="draw-palette-head">
          <strong aria-live="polite">调整 {{ activeSlotLabel }}</strong>
          <button class="ghost-action small" type="button" :aria-expanded="!paletteCollapsed" @click="paletteCollapsed = !paletteCollapsed">
            {{ paletteCollapsed ? '展开名单' : '收起名单' }}
          </button>
        </div>
        <template v-if="!paletteCollapsed">
          <div class="draw-palette-tools">
            <input v-if="roster.length > 8" v-model="search" type="search" aria-label="搜索参赛名单" placeholder="搜索姓名或队名" />
            <button v-if="allowBye" type="button" class="palette-tile palette-tile-bye" @click="assignBye">设为轮空</button>
            <span v-if="!allowBye" class="muted">出线签位不可轮空</span>
          </div>
          <div class="draw-palette-grid">
            <button
              v-for="item in paletteItems"
              :key="item.key"
              type="button"
              class="palette-tile"
              :class="{ 'is-used': usedKeys.has(String(item.key)) }"
              :disabled="positionOf(item.key) === activeSlot"
              :title="item.label"
              @click="assign(item.key)"
            >
              <span>{{ item.label }}</span>
              <small v-if="positionOf(item.key) === activeSlot">当前签位</small>
              <small v-else-if="usedKeys.has(String(item.key))">换 {{ positionOf(item.key) + 1 }} 号</small>
            </button>
            <p v-if="!paletteItems.length" class="muted">没有匹配的选手</p>
          </div>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onUnmounted, ref, watch } from 'vue'
import { DRAW_SLOT_BYE, DRAW_SLOT_EMPTY, fillUnplacedSlotsRandomly, validateDrawSlots } from '../utils/drawSlots'

const props = defineProps({
  // 签位数组：'' = 未选择，null = 轮空，其它 = roster 里的 key
  modelValue: { type: Array, default: () => [] },
  // 可选项：[{ key, label }]
  roster: { type: Array, default: () => [] },
  disabled: { type: Boolean, default: false },
  // 是否允许「轮空位」（null 签位）：小组+淘汰赛(type1)的淘汰签表无轮空，置 false
  allowBye: { type: Boolean, default: true },
  // 外部定位：flashNonce 每次自增触发一次滚动+高亮，定位到 flashMatch 指定的场次（0-based）
  flashMatch: { type: Number, default: -1 },
  flashNonce: { type: Number, default: 0 },
})

const emit = defineEmits(['update:modelValue'])

const slotCount = computed(() => props.modelValue.length)
const matches = computed(() => Array.from({ length: Math.floor(slotCount.value / 2) }, (_, index) => ({
  index,
  number: index + 1,
})))
const validation = computed(() => validateDrawSlots(props.modelValue, props.roster.map((item) => item.key)))
const bothByeIndexes = computed(() => validation.value.bothByeMatches)
const byeCount = computed(() => props.modelValue.filter((slot) => slot === DRAW_SLOT_BYE).length)
const placedCount = computed(() => props.modelValue.filter((slot) => slot !== null && slot !== undefined && slot !== DRAW_SLOT_EMPTY).length)
const usedKeys = computed(() => new Set(
  props.modelValue
    .filter((slot) => slot !== null && slot !== undefined && slot !== DRAW_SLOT_EMPTY)
    .map((slot) => String(slot)),
))

const search = ref('')
const positions = computed(() => new Map(props.modelValue.map((key, index) => [String(key), index])))
function positionOf(key) {
  return positions.value.get(String(key))
}
const paletteItems = computed(() => {
  const unused = []
  const used = []
  const query = search.value.trim().toLowerCase()
  for (const item of props.roster) {
    if (query && !String(item.label).toLowerCase().includes(query)) continue
    const target = usedKeys.value.has(String(item.key)) ? used : unused
    target.push(item)
  }
  return [...unused, ...used]
})

// —— 面板折叠 & 一键清空（两段式确认，防误触） ——
const paletteCollapsed = ref(false)
const picking = ref(false)
function clearSlot() {
  if (props.disabled) return
  const next = props.modelValue.slice()
  next[activeSlot.value] = DRAW_SLOT_EMPTY
  emit('update:modelValue', next)
  picking.value = false
}
const clearArmed = ref(false)
let clearDisarmTimer = null

function onClearClick() {
  if (props.disabled) return
  if (!clearArmed.value) {
    clearArmed.value = true
    clearTimeout(clearDisarmTimer)
    clearDisarmTimer = setTimeout(() => {
      clearArmed.value = false
    }, 3000)
    return
  }
  clearArmed.value = false
  clearTimeout(clearDisarmTimer)
  emit('update:modelValue', props.modelValue.map(() => DRAW_SLOT_EMPTY))
  activeSlot.value = 0
  search.value = ''
}

// —— 分区线：1/2 处粗线对半切分，1/4 与 3/4 处细线；只落在整行边界（每行两场） ——
const gridItems = computed(() => {
  const total = matches.value.length
  const items = matches.value.map((match) => ({ type: 'match', match }))
  if (total >= 8 && total % 8 === 0) {
    const marks = [
      { after: total / 4, kind: 'quarter' },
      { after: total / 2, kind: 'half' },
      { after: (3 * total) / 4, kind: 'quarter' },
    ]
    // 从后往前插，避免前面的插入位置失效；after 为奇数说明切在行中间，跳过
    for (const mark of marks.sort((left, right) => right.after - left.after)) {
      if (mark.after % 2 !== 0) continue
      items.splice(mark.after, 0, { type: 'divider', kind: mark.kind, key: `divider-${mark.kind}-${mark.after}` })
    }
  }
  return items
})

// —— 签位点选状态：点击签位=设为高亮入位目标；再点一次=清空该签位 ——
const activeSlot = ref(0)

watch(() => props.modelValue.length, (length) => {
  if (activeSlot.value >= length) activeSlot.value = 0
})

const activeSlotLabel = computed(() => `${activeSlot.value + 1}号位`)

function isBye(index) {
  return props.modelValue[index] === DRAW_SLOT_BYE
}

function isFilled(index) {
  const value = props.modelValue[index]
  return value !== null && value !== undefined && value !== DRAW_SLOT_EMPTY
}

function slotLabel(index) {
  const key = String(props.modelValue[index])
  const item = props.roster.find((candidate) => String(candidate.key) === key)
  return item ? item.label : key
}

function slotText(index) {
  if (isBye(index)) return '轮空位'
  if (isFilled(index)) return slotLabel(index)
  return '未选择'
}

function slotClass(index) {
  return {
    'is-active': !props.disabled && activeSlot.value === index,
    'is-bye': isBye(index),
    'is-filled': isFilled(index),
  }
}

function onSlotClick(index) {
  if (props.disabled) return
  if (window.matchMedia('(max-width:599px)').matches) {
    activeSlot.value = index
    paletteCollapsed.value = false
    search.value = ''
    picking.value = true
    return
  }
  if (activeSlot.value === index) {
    // 再点一次：清空该签位（保留高亮，方便直接重填）
    const next = props.modelValue.slice()
    next[index] = DRAW_SLOT_EMPTY
    emit('update:modelValue', next)
    return
  }
  activeSlot.value = index
  paletteCollapsed.value = false
}

/** 入位后自动跳到下一个「未选择」签位（循环扫描） */
function advanceFrom(next, from) {
  const total = next.length
  for (let step = 0; step < total; step += 1) {
    const index = (from + step) % total
    if (next[index] === DRAW_SLOT_EMPTY) {
      activeSlot.value = index
      if (Math.floor(index / 2) !== Math.floor((from - 1) / 2)) scrollActiveRowIntoPlace()
      return
    }
  }
}

/** 把高亮签位所在卡片行滚动到视口第二行位置；位置已合适时不动，避免抖动 */
function scrollActiveRowIntoPlace() {
  const matchIndex = Math.floor(activeSlot.value / 2)
  const el = matchRefs.get(matchIndex)
  if (!el) return

  // 找到真正的滚动容器（可能是 window，也可能是某个 overflow:auto 的祖先）
  let scroller = null
  let node = el.parentElement
  while (node && node !== document.body) {
    const overflowY = getComputedStyle(node).overflowY
    if ((overflowY === 'auto' || overflowY === 'scroll') && node.scrollHeight > node.clientHeight) {
      scroller = node
      break
    }
    node = node.parentElement
  }

  const rect = el.getBoundingClientRect()
  const rowHeight = rect.height + 10 // 卡片高 + 网格行距
  // 顶栏 .app-header 是 sticky 的，会盖住滚动区顶部：目标位置要加上它的实际高度，
  // 让刚填完的一排完整露出来，新排是其下方第一个内容行（视觉第二行）
  const headerHeight = document.querySelector('.app-header')?.offsetHeight ?? 0
  const viewTop = scroller ? scroller.getBoundingClientRect().top : 0
  const viewBottom = scroller ? scroller.getBoundingClientRect().bottom : window.innerHeight
  const palette = el.closest('.draw-board')?.querySelector('.draw-palette')?.getBoundingClientRect()
  const paletteTop = palette && palette.left < rect.right ? palette.top : viewBottom
  if (rect.top >= viewTop + headerHeight && rect.bottom <= Math.min(viewBottom, paletteTop)) return
  const targetTop = viewTop + headerHeight + rowHeight + 8
  const delta = rect.top - targetTop
  if (Math.abs(delta) < 24) return
  if (scroller) scroller.scrollBy({ top: delta, behavior: 'smooth' })
  else window.scrollBy({ top: delta, behavior: 'smooth' })
}
function assign(key) {
  if (props.disabled) return
  const next = props.modelValue.slice()
  const from = positionOf(key)
  if (from === activeSlot.value) return
  if (from !== undefined) next[from] = next[activeSlot.value]
  next[activeSlot.value] = key
  search.value = ''
  emit('update:modelValue', next)
  if (picking.value) picking.value = false
  else advanceFrom(next, activeSlot.value + 1)
}

function assignBye() {
  if (props.disabled || !props.allowBye) return
  const next = props.modelValue.slice()
  next[activeSlot.value] = DRAW_SLOT_BYE
  emit('update:modelValue', next)
  if (picking.value) picking.value = false
  else advanceFrom(next, activeSlot.value + 1)
}

// —— 场次卡片定位（供父级“去处理”跳转） ——
const matchRefs = new Map()
let flashTimer = null
onUnmounted(() => {
  clearTimeout(clearDisarmTimer)
  clearTimeout(flashTimer)
})

function setMatchRef(el, index) {
  if (el) matchRefs.set(index, el)
  else matchRefs.delete(index)
}

watch(() => props.flashNonce, () => {
  if (props.flashMatch < 0) return
  const el = matchRefs.get(props.flashMatch)
  if (!el) return
  el.scrollIntoView({ behavior: 'smooth', block: 'center' })
  el.classList.remove('draw-match-flash')
  // 强制重启动画
  void el.offsetWidth
  el.classList.add('draw-match-flash')
  clearTimeout(flashTimer)
  flashTimer = setTimeout(() => el.classList.remove('draw-match-flash'), 1600)
})

function isIncomplete(matchIndex) {
  if (bothByeIndexes.value.includes(matchIndex)) return false
  return props.modelValue[matchIndex * 2] === DRAW_SLOT_EMPTY
    || props.modelValue[matchIndex * 2 + 1] === DRAW_SLOT_EMPTY
}

function fillRandom() {
  if (props.disabled) return
  const filled = fillUnplacedSlotsRandomly(props.modelValue, props.roster.map((item) => item.key))
  // 不允许轮空时（type1 淘汰签表），随机填充不产生 null 签位，剩余空位保持「未选择」交给用户处理
  emit('update:modelValue', props.allowBye ? filled : filled.map((slot) => (slot === DRAW_SLOT_BYE ? DRAW_SLOT_EMPTY : slot)))
}
</script>

<style scoped>
.draw-slot-editor {
  container-type: inline-size;
  color: var(--text);
  font-size: 14px;
}
.draw-slot-toolbar, .draw-slot-toolbar-actions, .draw-palette-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
}
.draw-slot-toolbar {
  margin-block: 12px;
}
.draw-slot-toolbar strong, .draw-palette-head strong {
  color: var(--heading);
  font-variant-numeric: tabular-nums;
}
.draw-slot-toolbar-actions .is-armed {
  color: var(--danger);
  border-color: currentColor;
}
.draw-palette {
  position: sticky;
  bottom: 8px;
  z-index: 6;
  margin-top: 16px;
  padding: 12px 16px;
  border-radius: 12px;
  border: 1px solid var(--line);
  background: var(--panel-solid);
  box-shadow: 0 4px 24px rgb(0 28 19 / 10%);
}
.draw-palette-head strong {
  color: var(--accent);
}
.draw-palette input[type="search"] {
  min-width: 0;
  width: min(280px, 100%);
  font-size: 14px;
  min-height: 36px;
  padding: 6px 10px;
}
.draw-palette-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(140px, 100%), 1fr));
  gap: 8px;
  margin-top: 10px;
  max-height: min(24vh, 192px);
  overflow-y: auto;
  padding: 2px;
}
.draw-palette-grid p {
  grid-column: 1 / -1;
}
.palette-tile {
  min-width: 0;
  padding: 8px 10px;
  min-height: 38px;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: var(--bg);
  color: var(--heading);
  font-size: 14px;
  text-align: center;
  overflow-wrap: anywhere;
}
.palette-tile:hover:not(:disabled) {
  border-color: var(--accent);
  color: var(--accent);
  background: rgba(var(--accent-rgb), 0.08);
}
@container (max-width: 520px) {
  .draw-palette {
    padding: 10px;
  }
  .draw-palette-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 6px;
  }
  .draw-palette-head {
    gap: 6px;
  }
}
.slot-guide {
  color: var(--muted);
  line-height: 1.65;
  margin-bottom: 14px;
}
.draw-match-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.draw-grid-divider {
  grid-column: 1 / -1;
  margin: 2px 0;
  border-top: 1px solid var(--line);
}
.draw-grid-divider.half {
  border-top-width: 3px;
}
.draw-match {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
  align-items: stretch;
  gap: 8px;
  padding: 12px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--panel-solid);
  scroll-margin-block: 90px 36vh;
}
.draw-match-heading {
  grid-column: 1 / -1;
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
}
.draw-match-heading strong {
  color: var(--heading);
}
.draw-match.has-bye-conflict {
  border-color: var(--danger);
}
.conflict {
  color: var(--danger);
}
.draw-match-flash {
  animation: draw-match-flash 1.5s ease;
}
@keyframes draw-match-flash {
  0%, 60% {
    box-shadow: 0 0 0 3px rgba(var(--danger-rgb), 0.42);
    border-color: var(--danger);
  }
  100% {
    box-shadow: none;
  }
}
.draw-slot-btn {
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 7px 10px;
  min-height: 42px;
  border: 1px dashed var(--line);
  border-radius: 8px;
  background: var(--bg);
  text-align: left;
  color: var(--muted);
}
.draw-slot-num {
  white-space: nowrap;
  color: var(--muted);
  font-size: 12px;
}
.draw-slot-name {
  overflow-wrap: anywhere;
  font-weight: 600;
}
.draw-slot-btn.is-filled {
  border-style: solid;
  color: var(--heading);
}
.draw-slot-btn.is-bye .draw-slot-name {
  font-weight: 400;
}
.draw-slot-btn:hover:not(:disabled) {
  border-color: var(--accent);
}
.draw-slot-btn.is-active {
  border: 1px solid var(--accent);
  box-shadow: inset 0 0 0 1px var(--accent);
  background: rgba(var(--accent-rgb), .08);
  color: var(--accent);
}
.draw-slot-vs {
  color: var(--muted);
  font-size: 12px;
  font-weight: 700;
  align-self: center;
}
.draw-palette-tools {
  display: flex;
  gap: 8px;
  align-items: center;
}
.draw-palette-tools:not(:empty) {
  margin-top: 8px;
}
.palette-tile {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
}
.palette-tile.is-used {
  justify-content: space-between;
}
.palette-tile small {
  font-size: 12px;
  color: var(--muted);
  flex: none;
}
.palette-tile-bye {
  flex: none;
  border-style: dashed;
}
@container (max-width: 760px) {
  .draw-match-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
@container (max-width: 420px) {
  .draw-slot-btn {
    display: grid;
    gap: 3px;
  }
  .palette-tile.is-used {
    flex-direction: column;
    gap: 3px;
  }
  .draw-palette-grid {
    max-height: min(17vh, 126px);
  }
}
@container (min-width: 984px) {
  .draw-board.has-roster {
    display: grid;
    grid-template-columns: minmax(0, 1fr) clamp(300px, 30cqw, 380px);
    align-items: start;
    gap: 16px;
  }
  .draw-palette {
    margin: 0;
    padding: 12px;
    top: 82px;
    bottom: auto;
    box-shadow: none;
    background: var(--bg);
  }
  .draw-palette-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    max-height: min(50vh, 544px);
  }
  .palette-tile {
    background: var(--panel-solid);
  }
  .palette-tile.is-used {
    flex-direction: column;
    gap: 3px;
  }
  .draw-slot-btn {
    flex-direction: column;
    gap: 3px;
    align-items: flex-start;
    justify-content: center;
  }
}
@media (max-height: 540px) {
  .draw-palette {
    position: static;
  }
}
.palette-shade,.close-palette,.clear-slot { display:none }
@media(max-width:599px) {
  .palette-shade { display:block; position:fixed; inset:0; z-index:74; background:rgb(0 0 0 / 45%); touch-action:none; }
  .draw-board .draw-palette:not(.picking), .draw-palette-head button { display:none }
  .draw-board .draw-palette.picking {
    display:flex; flex-direction:column; position:fixed; inset:auto 0 0; z-index:75;
    max-height:75dvh; padding:16px 16px calc(16px + env(safe-area-inset-bottom));
    border-radius:18px 18px 0 0; background:var(--panel-solid);
    overflow:auto; overscroll-behavior:contain;
  }
  .picking .draw-palette-grid { max-height:40dvh; overflow:auto; }
  .close-palette,.clear-slot { display:block; color:var(--accent); background:transparent; border:none; min-height:44px; }
  .clear-slot { order:4; color:var(--danger); }
  .close-palette { position:absolute; top:5px; right:14px; }
  .palette-tile { min-height:48px }
}
</style>
