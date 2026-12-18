<template>
  <div class="group-assignment-editor">
    <div class="group-assignment-toolbar">
      <div aria-live="polite">
        <strong>已分组 {{ placedCount }} / {{ roster.length }}</strong>
        <span class="muted"> · {{ groupCount }} 组 · 每组至少 {{ minPerGroup }} 个参赛单位</span>
      </div>
      <div v-if="!disabled" class="group-assignment-toolbar-actions">
        <button
          v-if="placedCount > 0"
          class="ghost-action small"
          :class="{ 'is-armed': clearArmed }"
          type="button"
          @click="onClearClick"
        >{{ clearArmed ? '再次点击确认清空' : '清空分组' }}</button>
        <button v-if="remainingCount > 0" class="ghost-action small" type="button" @click="fillRandom">剩余随机分配</button>
      </div>
    </div>

    <p v-if="!disabled" class="group-suggestion">
      <span v-if="suggestionText">建议{{ suggestionText }}。</span>选中小组后从名单添加，组内顺序即座次。点击成员可换组或调整座次。
    </p>
    <div class="group-assignment-grid">
      <div
        v-for="(group, groupIndex) in groups"
        :key="groupIndex"
        class="group-column"
        :class="{ 'is-active': !disabled && activeGroup === groupIndex }"
        @click="selectGroup(groupIndex)"
      >
        <button
          type="button"
          class="group-column-head"
          :disabled="disabled"
          :aria-pressed="!disabled && activeGroup === groupIndex"
        >
          <strong>第 {{ groupIndex + 1 }} 组</strong>
          <span v-if="group.length < minPerGroup" class="group-short">还差 {{ minPerGroup - group.length }} 名</span>
          <span v-else>{{ group.length }} 名</span>
        </button>
        <div class="group-member-list">
          <p v-if="!group.length" class="group-member-empty muted">{{ disabled ? '暂无成员' : '从名单添加成员' }}</p>
          <div v-for="(key, memberIndex) in group" :key="key" class="group-member">
            <div class="member-row">
              <span class="position">{{ memberIndex + 1 }}</span>
              <button
                type="button"
                class="group-member-name"
                :disabled="disabled"
                :aria-expanded="editing === key"
                @click.stop="toggleMember(key, groupIndex)"
              >
                {{ labelOf(key) }}
              </button>
              <button
                v-if="!disabled"
                class="group-member-remove"
                type="button"
                :aria-label="'将' + labelOf(key) + '移出本组'"
                title="移出本组"
                @click.stop="removeMember(groupIndex, memberIndex)"
              >×</button>
            </div>
            <div v-if="!disabled && editing === key" class="member-tools" @click.stop>
              <button type="button" :disabled="!memberIndex" @click="move(groupIndex, memberIndex, groupIndex, memberIndex - 1)">上移</button>
              <button type="button" :disabled="memberIndex === group.length - 1" @click="move(groupIndex, memberIndex, groupIndex, memberIndex + 1)">下移</button>
              <select
                v-if="groups.length > 1"
                :aria-label="'移动' + labelOf(key) + '到其他组'"
                @change="move(groupIndex, memberIndex, Number($event.target.value))"
              >
                <option value="" disabled selected>换组</option>
                <option v-for="(_, target) in groups" :key="target" :value="target" :disabled="target === groupIndex">
                  第 {{ target + 1 }} 组
                </option>
              </select>
              <select v-if="placedCount > 1" aria-label="交换选手" @change="swap(key, $event.target.value)">
                <option value="" selected disabled>交换位置</option>
                <option v-for="other in groupMembers.filter(k => k !== key)" :key="other" :value="other">{{ labelOf(other) }}</option>
              </select>
            </div>
          </div>
        </div>
      </div>
    </div>

    <p v-if="!disabled && !roster.length" class="muted">请先录入参赛名单，再安排小组。</p>
    <div v-if="!disabled && remainingCount" class="group-palette">
      <div class="group-palette-head">
        <strong aria-live="polite">加入第 {{ activeGroup + 1 }} 组 · 待分组 {{ remainingCount }} 名</strong>
        <button class="ghost-action small" type="button" :aria-expanded="!paletteCollapsed" @click="paletteCollapsed = !paletteCollapsed">
          {{ paletteCollapsed ? '展开名单' : '收起名单' }}
        </button>
      </div>
      <template v-if="!paletteCollapsed">
        <input v-if="roster.length > 8" v-model="search" type="search" aria-label="搜索未分组名单" placeholder="搜索姓名或队名" />
        <div class="group-palette-grid">
          <p v-if="!filteredItems.length" class="muted">没有匹配的选手</p>
          <button
            v-for="item in filteredItems"
            :key="item.key"
            type="button"
            class="palette-tile"
            @click="assign(item.key)"
          >{{ item.label }}</button>
        </div>
      </template>
    </div>
  </div>
</template>

<script setup>
import { computed, onUnmounted, ref, watch } from 'vue'

const props = defineProps({
  // 二维数组：每个元素是一个小组的成员 key 数组，组内顺序即组内座次
  modelValue: { type: Array, default: () => [] },
  // 可选项：[{ key, label }]
  roster: { type: Array, default: () => [] },
  // 小组数量（契约：淘汰名额 / 每组出线）
  groupCount: { type: Number, default: 0 },
  // 每组人数下限（契约：至少 max(2, 每组出线)）
  minPerGroup: { type: Number, default: 2 },
  disabled: { type: Boolean, default: false },
})

const emit = defineEmits(['update:modelValue'])

/** 规范化成恰好 groupCount 个小组；key 统一字符串化（不假设是 playerId 还是下标） */
const groups = computed(() => Array.from({ length: Math.max(0, Number(props.groupCount) || 0) }, (_, index) => {
  const group = props.modelValue[index]
  return Array.isArray(group) ? group.map((key) => String(key)) : []
}))

const groupMembers = computed(() => groups.value.flat())
const placedCount = computed(() => groupMembers.value.length)
const usedKeys = computed(() => new Set(groupMembers.value))
const remainingItems = computed(() => props.roster.filter((item) => !usedKeys.value.has(String(item.key))))
const remainingCount = computed(() => remainingItems.value.length)
const search = ref('')
const filteredItems = computed(() => {
  const query = search.value.trim().toLowerCase()
  return remainingItems.value.filter(item => String(item.label).toLowerCase().includes(query))
})

/**
 * 均分参考提示：总人数 ÷ 组数的地板除结果（余数组多 1 人），
 * 与「剩余随机分配」的容量口径（ceil 上限、优先补最小组）一致；
 * 均分结果达不到每组下限时隐藏（此时下方/页面校验会另行提示）。
 */
const suggestionText = computed(() => {
  const total = props.roster.length
  const count = Number(props.groupCount) || 0
  if (!total || !count) return ''
  const base = Math.floor(total / count)
  if (base < props.minPerGroup) return ''
  const extra = total % count
  if (!extra) return `每组 ${base} 人`
  return `${count - extra} 组 ${base} 人 + ${extra} 组 ${base + 1} 人`
})

function labelOf(key) {
  const item = props.roster.find((candidate) => String(candidate.key) === String(key))
  return item ? item.label : String(key)
}

// —— 目标组选中：点组标题切换，点名单追加到该组末尾 ——
const activeGroup = ref(0)
const editing = ref(null)

function toggleMember(key, groupIndex) {
  if (props.disabled) return
  activeGroup.value = groupIndex
  editing.value = editing.value === key ? null : key
}

function swap(first, second) {
  if (props.disabled || !groupMembers.value.includes(second)) return
  emitGroups(groups.value.map(group => group.map(k => k === first ? second : k === second ? first : k)))
  editing.value = null
}

function move(source, index, target, position) {
  if (props.disabled) return
  const next = groups.value.map(group => group.slice())
  const [member] = next[source].splice(index, 1)
  next[target].splice(position ?? next[target].length, 0, member)
  if (source !== target) selectGroup(target)
  emitGroups(next)
}

watch(() => Number(props.groupCount) || 0, (count) => {
  if (activeGroup.value >= count) activeGroup.value = 0
})

function selectGroup(groupIndex) {
  if (props.disabled) return
  activeGroup.value = groupIndex
  editing.value = null
  paletteCollapsed.value = false
}

function emitGroups(next) {
  search.value = ''
  emit('update:modelValue', next)
}

function assign(key) {
  if (props.disabled) return
  if (activeGroup.value < 0 || activeGroup.value >= groups.value.length) return
  const next = groups.value.map((group) => group.slice())
  next[activeGroup.value].push(String(key))
  emitGroups(next)
}

function removeMember(groupIndex, memberIndex) {
  if (props.disabled) return
  const next = groups.value.map((group) => group.slice())
  next[groupIndex].splice(memberIndex, 1)
  editing.value = null
  paletteCollapsed.value = false
  emitGroups(next)
}

function shuffle(items) {
  const list = items.slice()
  for (let index = list.length - 1; index > 0; index -= 1) {
    const swap = Math.floor(Math.random() * (index + 1))
    ;[list[index], list[swap]] = [list[swap], list[index]]
  }
  return list
}

/**
 * 剩余随机分配：把未分组者依次分到还有容量余地的小组。
 * 容量上限 = ceil(名单人数 / 组数)；优先补低于下限的组，其次补人数最少的组。
 */
function fillRandom() {
  if (props.disabled) return
  const next = groups.value.map((group) => group.slice())
  const capacity = Math.max(1, Math.ceil(props.roster.length / Math.max(1, groups.value.length)))
  for (const key of shuffle(remainingItems.value.map((item) => String(item.key)))) {
    const candidates = next
      .map((group, index) => ({ index, size: group.length }))
      .filter((candidate) => candidate.size < capacity)
    if (!candidates.length) break
    const belowMin = candidates.filter((candidate) => candidate.size < props.minPerGroup)
    const pool = belowMin.length ? belowMin : candidates
    pool.sort((left, right) => left.size - right.size || Math.random() - 0.5)
    next[pool[0].index].push(key)
  }
  emitGroups(next)
}

// —— 两段式清空（先点一次进入待确认，再点一次真正清空，防误触） ——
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
  emitGroups(groups.value.map(() => []))
  activeGroup.value = 0
  editing.value = null
  paletteCollapsed.value = false
}

const paletteCollapsed = ref(false)
onUnmounted(() => clearTimeout(clearDisarmTimer))
</script>

<style scoped>
.group-assignment-editor {
  container-type: inline-size;
  color: var(--text);
  font-size: 14px;
}
.group-assignment-toolbar, .group-assignment-toolbar-actions, .group-palette-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
}
.group-assignment-toolbar {
  margin-block: 12px;
}
.group-assignment-toolbar strong, .group-palette-head strong {
  color: var(--heading);
  font-variant-numeric: tabular-nums;
}
.group-assignment-toolbar-actions .is-armed {
  color: var(--danger);
  border-color: currentColor;
}
.group-palette {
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
.group-palette-head strong {
  color: var(--accent);
}
.group-palette input[type="search"] {
  min-width: 0;
  width: min(280px, 100%);
  font-size: 14px;
  min-height: 36px;
  padding: 6px 10px;
}
.group-palette-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(140px, 100%), 1fr));
  gap: 8px;
  margin-top: 10px;
  max-height: min(24vh, 192px);
  overflow-y: auto;
  padding: 2px;
}
.group-palette-grid p {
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
  .group-palette {
    padding: 10px;
  }
  .group-palette-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 6px;
  }
  .group-palette-head {
    gap: 6px;
  }
}
.group-suggestion {
  margin-bottom: 14px;
  color: var(--muted);
  line-height: 1.6;
}
.group-assignment-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(232px, 100%), 1fr));
  gap: 12px;
}
.group-column {
  min-width: 0;
  padding: 6px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--bg);
}
.group-column.is-active {
  background: rgba(var(--accent-rgb), .06);
  border-color: var(--accent);
  box-shadow: inset 0 0 0 1px var(--accent);
}
.group-column-head, .member-row, .member-tools {
  display: flex;
  align-items: center;
  gap: 8px;
}
.group-column-head, .group-member-name, .group-member-remove {
  background: transparent;
  border: 0;
  color: inherit;
  padding: 0;
}
.group-column-head {
  width: 100%;
  justify-content: space-between;
  padding: 8px;
  color: var(--muted);
  font-size: 13px;
}
.group-column-head strong {
  color: var(--heading);
  font-size: 15px;
}
.is-active .group-column-head strong, .group-member-name[aria-expanded="true"], .group-member-name:not(:disabled):hover {
  color: var(--accent);
}
.group-short {
  color: var(--warn-ink);
  background: var(--warn-bg);
  border-radius: 4px;
  padding: 1px 5px;
}
.group-member-list {
  display: grid;
  gap: 4px;
  max-height: min(50vh, 400px);
  overflow-y: auto;
}
.group-member {
  background: var(--panel-solid);
  border: 1px solid var(--line);
  border-radius: 7px;
  padding: 0 4px 0 9px;
}
.position {
  font-variant-numeric: tabular-nums;
  font-size: 12px;
  min-width: 1.5ch;
  color: var(--muted);
}
.group-member-name {
  flex: 1;
  min-width: 0;
  min-height: 40px;
  text-align: left;
  overflow-wrap: anywhere;
  padding-block: 6px;
}
.group-member-name:disabled, .group-column-head:disabled {
  opacity: 1;
  cursor: default;
}
.member-tools {
  flex-wrap: wrap;
  gap: 4px;
  padding-block: 0 6px;
}
.member-tools button, .member-tools select {
  flex: 1 0 auto;
  width: auto;
  padding: 4px 6px;
  font-size: 13px;
  min-height: 32px;
  height: auto;
  background: var(--bg);
  color: var(--text);
  border: 1px solid var(--line);
  border-radius: 6px;
}
.member-tools button:hover:not(:disabled) {
  border-color: var(--accent);
}
.group-member-remove {
  width: 32px;
  height: 32px;
  flex: none;
  border-radius: 6px;
  font-size: 20px;
  color: var(--muted);
}
.group-member-remove:hover {
  background: rgba(var(--danger-rgb), .07);
  color: var(--danger);
}
.group-member-empty {
  padding: 16px 6px;
  text-align: center;
  font-size: 13px;
}
.group-palette input {
  margin-top: 8px;
}
.member-tools select[aria-label="交换选手"] { grid-column:1/-1; width:100%; }
@media(max-width:599px) {
  .member-tools button,.group-member-name,.group-member-remove { min-height:44px; }
  .member-tools { flex-wrap:wrap; }
}
</style>
