<template>
  <div class="rfe-grid" :class="{ 'rfe-disabled': disabled }">
    <div class="rfe-field">
      <span class="rfe-label">每场局数</span>
      <select :value="rule.bestOf ?? ''" :disabled="disabled" :data-review-path="rp('bestOf')" @change="onBestOf">
        <option v-if="rule.bestOf == null" value="">未识别 · 默认 {{ defaults.bestOf }} 局</option>
        <option v-for="value in bestOfOptions" :key="value" :value="value">{{ value }} 局</option>
      </select>
      <em v-if="rule.bestOf == null" class="rfe-preview">未识别 · 提交时按 {{ defaults.bestOf }} 局</em>
    </div>

    <div class="rfe-field">
      <span class="rfe-label">获胜局数</span>
      <input
        type="number"
        min="1"
        :value="rule.gamesToWin ?? ''"
        :placeholder="`默认 ${defaults.gamesToWin}`"
        :disabled="disabled"
        :data-review-path="rp('gamesToWin')"
        @change="commitInt('gamesToWin', $event, 1, 9)"
      />
      <em v-if="rule.gamesToWin == null" class="rfe-preview">未识别 · 提交时按赢 {{ defaults.gamesToWin }} 局</em>
      <em class="rfe-hint">几局获胜要和总局数配套（如 3 局 2 胜），改局数会自动同步</em>
    </div>

    <div class="rfe-field">
      <span class="rfe-label">每局获胜分</span>
      <input
        type="number"
        min="1"
        max="99"
        :value="rule.pointsToWin ?? ''"
        :placeholder="`默认 ${defaults.pointsToWin}`"
        :disabled="disabled"
        :data-review-path="rp('pointsToWin')"
        @change="commitInt('pointsToWin', $event, 1, 99)"
      />
      <em v-if="rule.pointsToWin == null" class="rfe-preview">未识别 · 提交时按 {{ defaults.pointsToWin }} 分</em>
    </div>

    <div class="rfe-field">
      <span class="rfe-label">决胜局分数</span>
      <template v-if="isVolleyball">
        <input
          type="number"
          min="1"
          max="99"
          :value="rule.decidingPointsToWin ?? ''"
          :placeholder="`默认 ${defaults.decidingPointsToWin}`"
          :disabled="disabled"
          :data-review-path="rp('decidingPointsToWin')"
          @change="commitInt('decidingPointsToWin', $event, 1, 99)"
        />
        <em v-if="rule.decidingPointsToWin == null" class="rfe-preview">未识别 · 提交时按 {{ defaults.decidingPointsToWin }} 分</em>
      </template>
      <template v-else>
        <span class="rfe-readonly" :data-review-path="rp('decidingPointsToWin')">羽毛球没有这一项</span>
        <em class="rfe-note">这一项只在排球用，羽毛球填了也不会生效</em>
      </template>
    </div>

    <div class="rfe-field">
      <span class="rfe-label">平分需净胜 2 分</span>
      <label class="rfe-check">
        <input
          type="checkbox"
          :checked="rule.enableDeuce === true"
          :disabled="disabled"
          :data-review-path="rp('enableDeuce')"
          @change="commitBool('enableDeuce', $event)"
        />
        <span>{{ rule.enableDeuce == null ? `未识别 · 默认${defaults.enableDeuce ? '开启' : '不启用'}` : (rule.enableDeuce ? '开启' : '不启用') }}</span>
      </label>
      <em v-if="rule.enableDeuce == null" class="rfe-preview">未识别 · 提交时按{{ defaults.enableDeuce ? '开启' : '不启用' }}</em>
    </div>

    <div class="rfe-field">
      <span class="rfe-label">封顶分</span>
      <input
        type="number"
        min="0"
        max="99"
        :value="rule.capPoint ?? ''"
        :placeholder="`默认 ${defaults.capPoint}`"
        :disabled="disabled"
        :data-review-path="rp('capPoint')"
        @change="commitInt('capPoint', $event, 0, 99)"
      />
      <em v-if="rule.capPoint == null" class="rfe-preview">未识别 · 提交时按 {{ defaults.capPoint }} 分封顶</em>
      <em class="rfe-hint">需高于每局获胜分，且不超过 99</em>
    </div>

    <div class="rfe-field">
      <span class="rfe-label">打满三局</span>
      <template v-if="forceEditable">
        <label class="rfe-check">
          <input
            type="checkbox"
            :checked="rule.forceFullGames === true"
            :disabled="disabled"
            :data-review-path="rp('forceFullGames')"
            @change="commitBool('forceFullGames', $event)"
          />
          <span>{{ rule.forceFullGames == null ? '未识别 · 默认不启用' : (rule.forceFullGames ? '启用' : '不启用') }}</span>
        </label>
        <em v-if="rule.forceFullGames == null" class="rfe-preview">未识别 · 提交时按不启用</em>
        <em class="rfe-hint">只有排球三局两胜的小组赛可以开启</em>
      </template>
      <template v-else>
        <span class="rfe-readonly" :data-review-path="rp('forceFullGames')">不启用（不可改）</span>
        <em class="rfe-note">{{ forceNote }}</em>
      </template>
    </div>
  </div>
</template>

<script setup>
// RuleConfig 裸值编辑（7 子项）：直接 emit set(field, value)，由父级用裸值 setter 落值。
// null 一律灰显「未识别 · 提交时按默认值」，不做静默烘焙。
import { computed } from 'vue'
import { ruleDefaultsForSport } from '../../utils/aiImportDraft'

const props = defineProps({
  rule: { type: Object, default: () => ({}) },
  sport: { type: Number, default: 0 },
  scope: { type: String, default: 'group' }, // group（小组/整赛基础） | knockout（淘汰轮）
  disabled: { type: Boolean, default: false },
  pathPrefix: { type: String, default: '' }, // 阻断定位路径前缀：<rmPath>.rule 或 <rmPath>.roundRules[i].rule
})

const emit = defineEmits(['set'])

/** 拼出与 computeReview 同形的 path，供复核面板按阻断项定位到本字段；无前缀时不打标 */
function rp(field) {
  return props.pathPrefix ? `${props.pathPrefix}.${field}` : null
}

const defaults = computed(() => ruleDefaultsForSport(props.sport))
const isVolleyball = computed(() => Number(props.sport) === 1)
const bestOfOptions = computed(() => (isVolleyball.value ? [3, 5] : [1, 3, 5]))
const forceEditable = computed(() => isVolleyball.value && props.scope === 'group')
const forceNote = computed(() => (isVolleyball.value
  ? '淘汰赛不需要打满三局，提交时会自动关闭'
  : '羽毛球不支持打满三局，提交时会自动关闭'))

function emitSet(field, value) {
  emit('set', field, value)
}

function onBestOf(event) {
  const value = Number(event.target.value)
  if (!value) return
  emitSet('bestOf', value)
  emitSet('gamesToWin', Math.floor(value / 2) + 1)
}

function commitInt(field, event, min, max) {
  const raw = String(event.target.value ?? '').trim()
  if (!raw) {
    event.target.value = props.rule[field] ?? ''
    return
  }
  const value = Number(raw)
  if (!Number.isInteger(value) || value < min || value > max) {
    event.target.value = props.rule[field] ?? ''
    return
  }
  emitSet(field, value)
}

function commitBool(field, event) {
  emitSet(field, event.target.checked)
}
</script>

<style scoped>
.rfe-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 8px 16px;
  margin-top: 6px;
}
.rfe-field {
  display: flex;
  flex-direction: column;
  gap: 3px;
  font-size: 13px;
}
.rfe-label {
  color: var(--muted);
  font-size: 12px;
}
.rfe-field select,
.rfe-field input[type='number'] {
  max-width: 200px;
}
.rfe-check {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
}
.rfe-preview {
  font-style: normal;
  font-size: 11.5px;
  color: var(--muted);
}
.rfe-hint,
.rfe-note {
  font-style: normal;
  font-size: 11.5px;
  color: var(--muted);
}
.rfe-note {
  color: var(--warn-ink);
}
.rfe-readonly {
  color: var(--muted);
  font-size: 13px;
}
.rfe-disabled {
  opacity: 0.72;
}
</style>
