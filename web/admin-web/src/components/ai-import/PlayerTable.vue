<template>
  <div class="player-table">
    <table v-if="players.length" class="roster">
      <thead>
        <tr>
          <th class="num">#</th>
          <th>{{ isDoubles ? '组合（恰 2 人）' : '姓名' }}</th>
          <th class="num">种子</th>
          <th class="op">置信 / 操作</th>
        </tr>
      </thead>
      <tbody>
        <template v-for="(player, j) in players" :key="j">
          <tr :class="{ 'row-low': nameLow(player, j) }">
            <td class="num">{{ j + 1 }}</td>
            <td :class="{ 'cell-low': nameLow(player, j), 'cell-null': nameValue(player) == null }">
              <template v-if="nameValue(player) != null">
                <span class="name-text">{{ nameText(player) }}</span>
                <span v-if="nameLow(player, j)" class="badge low">低</span>
                <button
                  v-if="nameLow(player, j)"
                  class="text-action"
                  type="button"
                  @click="confirmName(j)"
                >确认无误</button>
                <span v-if="nameDisagreement(j) && nameDisagreement(j).resolution" class="badge dis">已定值</span>
              </template>
              <template v-else>
                <span class="muted">—</span><span class="badge null">缺</span>
                <input
                  v-model.trim="nameFills[j]"
                  class="fill-input"
                  placeholder="补录姓名"
                  @change="fillName(j)"
                />
                <span v-if="fillErrors[`${j}.name`]" class="fill-error">{{ fillErrors[`${j}.name`] }}</span>
              </template>
            </td>
            <td class="num" :class="seedCellClass(player, j)">
              <!-- 双模型分歧：并排点选（主力/交叉，历史键名 glm/ds） -->
              <template v-if="seedDisagreement(j) && !seedDisagreement(j).resolution">
                <div class="disagree">
                  <button class="pick" type="button" @click="pickSeed(j, 'glm')">主力：{{ seedDisagreement(j).glm ?? '—' }}</button>
                  <button class="pick" type="button" @click="pickSeed(j, 'ds')">交叉：{{ seedDisagreement(j).ds ?? '—' }}</button>
                </div>
                <span class="badge dis">争</span>
              </template>
              <template v-else-if="seedValue(player) != null">
                {{ seedValue(player) }}
                <span v-if="seedLow(player, j)" class="badge low">低</span>
                <span v-if="seedDisagreement(j)?.resolution" class="badge dis">已定值</span>
              </template>
              <template v-else>
                <span class="muted">—</span><span class="badge null">缺</span>
                <input
                  v-model.trim="seedFills[j]"
                  class="fill-input"
                  placeholder="补录"
                  @change="fillSeed(j)"
                />
                <span v-if="fillErrors[`${j}.seed`]" class="fill-error">{{ fillErrors[`${j}.seed`] }}</span>
              </template>
              <button
                v-if="seedValue(player) != null && seedLow(player, j) && !(seedDisagreement(j) && !seedDisagreement(j).resolution)"
                class="text-action"
                type="button"
                @click="confirmSeed(j)"
              >确认无误</button>
            </td>
            <td class="op">
              <button class="text-action" type="button" @click="toggleEvidence(j)">
                {{ openRows.has(j) ? '收起出处' : '出处' }}
              </button>
            </td>
          </tr>
          <tr v-if="openRows.has(j)" class="ev-row">
            <td :colspan="4">
              <EvidenceDrawer :items="playerEvidence(player, j)" />
            </td>
          </tr>
        </template>
      </tbody>
    </table>
    <p v-else class="muted">该组别没有参赛方（至少需要 2 名，缺失即阻断提交）。</p>
    <p v-if="isDoubles" class="muted">
      双打成员原样透传，后端再校验恰 2 人、组合内不同名、不跨组合重复；个人赛形态恒不注入 teamMatchTemplate / rankingTemplate。
    </p>
  </div>
</template>

<script setup>
// 形态 A 名单表（divisions[].players[]）：低置信黄底确认、null 补录、双模型分歧并排点选、出处抽屉。
import { computed, reactive } from 'vue'
import EvidenceDrawer from './EvidenceDrawer.vue'
import {
  applyDisagreement,
  confirmLow,
  disagreementMap,
  fillNullValue,
  resolveDisagreementByPath,
  wrappedValue,
} from '../../utils/aiImportDraft'

const props = defineProps({
  draft: { type: Object, required: true },
  divisionIndex: { type: Number, required: true },
})

const emit = defineEmits(['change'])

const players = computed(() => {
  const division = props.draft?.divisions?.[props.divisionIndex]
  return Array.isArray(division?.players) ? division.players : []
})
const isDoubles = computed(() => {
  const division = props.draft?.divisions?.[props.divisionIndex]
  return wrappedValue(division?.playerCount) === 2
})

const disMap = computed(() => disagreementMap(props.draft))
const openRows = reactive(new Set())
const nameFills = reactive({})
const seedFills = reactive({})
const fillErrors = reactive({})

function namePath(j) {
  return `divisions[${props.divisionIndex}].players[${j}].name`
}
function seedPath(j) {
  return `divisions[${props.divisionIndex}].players[${j}].seed`
}
function nameValue(player) {
  return wrappedValue(player?.name)
}
function nameText(player) {
  const members = Array.isArray(player?.members) ? player.members : null
  return members && members.length ? members.join(' / ') : nameValue(player)
}
function nameLow(player, j) {
  return player?.name?.confidence === 'low' && !(nameDisagreement(j)?.resolution)
}
function seedValue(player) {
  return wrappedValue(player?.seed)
}
function seedLow(player, j) {
  return player?.seed?.confidence === 'low'
}
function nameDisagreement(j) {
  return disMap.value.get(namePath(j)) || null
}
function seedDisagreement(j) {
  return disMap.value.get(seedPath(j)) || null
}
function seedCellClass(player, j) {
  const dis = seedDisagreement(j)
  if (dis && !dis.resolution) return 'cell-dis'
  if (seedValue(player) != null && seedLow(player, j)) return 'cell-low'
  if (seedValue(player) == null && !(dis?.resolution)) return 'cell-null'
  return ''
}

function changed() {
  emit('change')
}

function confirmName(j) {
  confirmLow(props.draft, namePath(j))
  resolveDisagreementByPath(props.draft, namePath(j))
  changed()
}
function confirmSeed(j) {
  confirmLow(props.draft, seedPath(j))
  resolveDisagreementByPath(props.draft, seedPath(j))
  changed()
}
function pickSeed(j, pick) {
  applyDisagreement(props.draft, seedDisagreement(j), pick)
  changed()
}
function fillName(j) {
  const value = String(nameFills[j] || '').trim()
  if (!value) {
    fillErrors[`${j}.name`] = '姓名不能为空'
    return
  }
  fillErrors[`${j}.name`] = ''
  fillNullValue(props.draft, namePath(j), value)
  resolveDisagreementByPath(props.draft, namePath(j))
  nameFills[j] = ''
  changed()
}
function fillSeed(j) {
  const raw = String(seedFills[j] || '').trim()
  const num = Number(raw)
  if (!raw) {
    fillErrors[`${j}.seed`] = ''
    return
  }
  if (!Number.isInteger(num) || num <= 0) {
    fillErrors[`${j}.seed`] = '种子须为正整数'
    return
  }
  fillErrors[`${j}.seed`] = ''
  fillNullValue(props.draft, seedPath(j), num)
  resolveDisagreementByPath(props.draft, seedPath(j))
  seedFills[j] = ''
  changed()
}

function toggleEvidence(j) {
  if (openRows.has(j)) openRows.delete(j)
  else openRows.add(j)
}

function playerEvidence(player, j) {
  const division = props.draft?.divisions?.[props.divisionIndex]
  const divLabel = wrappedValue(division?.name) || `组别${props.divisionIndex + 1}`
  const items = [
    { caption: `${divLabel} · ${nameText(player) || `第${j + 1}位`} · 姓名`, evidence: player?.name?.evidence || [] },
  ]
  // seed 仅展示自有 evidence（继承不重复展示，Schema §2）
  if (Array.isArray(player?.seed?.evidence) && player.seed.evidence.length) {
    items.push({ caption: '种子（自有出处）', evidence: player.seed.evidence })
  }
  return items
}
</script>

<style scoped>
.roster {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
.roster th,
.roster td {
  border: 1px solid var(--line);
  padding: 5px 8px;
  text-align: left;
  vertical-align: top;
}
.roster th {
  background: var(--panel-strong);
  font-size: 12.5px;
}
td.num {
  font-family: Consolas, 'Courier New', monospace;
  width: 72px;
}
th.op,
td.op {
  width: 92px;
}
.cell-low {
  background: rgba(var(--warn-rgb, 250, 204, 21), 0.16);
}
.cell-null {
  background: var(--panel-strong);
}
.cell-dis {
  background: rgba(var(--focus-rgb, 96, 165, 250), 0.14);
}
.badge {
  display: inline-block;
  font-size: 11px;
  line-height: 15px;
  padding: 0 5px;
  border: 1px solid currentColor;
  background: var(--panel);
  font-family: Consolas, 'Courier New', monospace;
  margin-left: 4px;
  vertical-align: 1px;
}
.badge.low { color: var(--warn-ink); }
.badge.null { color: var(--muted); }
.badge.dis { color: var(--accent); }
.fill-input {
  width: 92px;
  margin-left: 6px;
  font-size: 12.5px;
}
.fill-error {
  color: var(--danger);
  font-size: 12px;
  margin-left: 6px;
}
.disagree {
  display: inline-flex;
  gap: 5px;
  margin-right: 6px;
}
.pick {
  border: 1px solid var(--line);
  background: var(--panel);
  color: inherit;
  padding: 2px 8px;
  font-size: 12.5px;
  cursor: pointer;
  font-family: inherit;
}
.pick:hover {
  border-color: var(--accent);
}
tr.ev-row td {
  border-top: 0;
  background: var(--panel);
}
.name-text {
  margin-right: 4px;
}
</style>
