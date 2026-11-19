<template>
  <div class="rfe-grid" :class="{ 'rfe-disabled': disabled }">
    <div class="rfe-field">
      <span class="rfe-label">局数 bestOf</span>
      <select :value="rule.bestOf ?? ''" :disabled="disabled" @change="onBestOf">
        <option v-if="rule.bestOf == null" value="">未识别 · 默认 {{ defaults.bestOf }}</option>
        <option v-for="value in bestOfOptions" :key="value" :value="value">{{ value }} 局</option>
      </select>
      <em v-if="rule.bestOf == null" class="rfe-preview">未识别 · 系统默认预览 {{ defaults.bestOf }} 局</em>
    </div>

    <div class="rfe-field">
      <span class="rfe-label">胜局数 gamesToWin</span>
      <input
        type="number"
        min="1"
        :value="rule.gamesToWin ?? ''"
        :placeholder="`默认 ${defaults.gamesToWin}`"
        :disabled="disabled"
        @change="commitInt('gamesToWin', $event, 1, 9)"
      />
      <em v-if="rule.gamesToWin == null" class="rfe-preview">未识别 · 系统默认预览 {{ defaults.gamesToWin }}</em>
      <em class="rfe-hint">须等于 bestOf/2+1，改局数会自动同步</em>
    </div>

    <div class="rfe-field">
      <span class="rfe-label">获胜分 pointsToWin</span>
      <input
        type="number"
        min="1"
        max="99"
        :value="rule.pointsToWin ?? ''"
        :placeholder="`默认 ${defaults.pointsToWin}`"
        :disabled="disabled"
        @change="commitInt('pointsToWin', $event, 1, 99)"
      />
      <em v-if="rule.pointsToWin == null" class="rfe-preview">未识别 · 系统默认预览 {{ defaults.pointsToWin }}</em>
    </div>

    <div class="rfe-field">
      <span class="rfe-label">决胜分 decidingPointsToWin</span>
      <template v-if="isVolleyball">
        <input
          type="number"
          min="1"
          max="99"
          :value="rule.decidingPointsToWin ?? ''"
          :placeholder="`默认 ${defaults.decidingPointsToWin}`"
          :disabled="disabled"
          @change="commitInt('decidingPointsToWin', $event, 1, 99)"
        />
        <em v-if="rule.decidingPointsToWin == null" class="rfe-preview">未识别 · 系统默认预览 {{ defaults.decidingPointsToWin }}</em>
      </template>
      <template v-else>
        <span class="rfe-readonly">—（羽毛球不适用）</span>
        <em class="rfe-note">系统归一：草稿值不会落库，恒为 null</em>
      </template>
    </div>

    <div class="rfe-field">
      <span class="rfe-label">追分 enableDeuce</span>
      <label class="rfe-check">
        <input
          type="checkbox"
          :checked="rule.enableDeuce === true"
          :disabled="disabled"
          @change="commitBool('enableDeuce', $event)"
        />
        <span>{{ rule.enableDeuce == null ? `未识别 · 默认${defaults.enableDeuce ? '开' : '关'}` : (rule.enableDeuce ? '开' : '关') }}</span>
      </label>
      <em v-if="rule.enableDeuce == null" class="rfe-preview">未识别 · 系统默认预览{{ defaults.enableDeuce ? '开' : '关' }}</em>
    </div>

    <div class="rfe-field">
      <span class="rfe-label">封顶分 capPoint</span>
      <input
        type="number"
        min="0"
        max="99"
        :value="rule.capPoint ?? ''"
        :placeholder="`默认 ${defaults.capPoint}`"
        :disabled="disabled"
        @change="commitInt('capPoint', $event, 0, 99)"
      />
      <em v-if="rule.capPoint == null" class="rfe-preview">未识别 · 系统默认预览 {{ defaults.capPoint }}</em>
      <em class="rfe-hint">开启追分时须大于获胜分且 ≤99</em>
    </div>

    <div class="rfe-field">
      <span class="rfe-label">打满三局 forceFullGames</span>
      <template v-if="forceEditable">
        <label class="rfe-check">
          <input
            type="checkbox"
            :checked="rule.forceFullGames === true"
            :disabled="disabled"
            @change="commitBool('forceFullGames', $event)"
          />
          <span>{{ rule.forceFullGames == null ? '未识别 · 默认关' : (rule.forceFullGames ? '开' : '关') }}</span>
        </label>
        <em v-if="rule.forceFullGames == null" class="rfe-preview">未识别 · 系统默认预览关</em>
        <em class="rfe-hint">仅排球三局两胜、小组赛作用域可显式开启</em>
      </template>
      <template v-else>
        <span class="rfe-readonly">关（只读）</span>
        <em class="rfe-note">{{ forceNote }}</em>
      </template>
    </div>
  </div>
</template>

<script setup>
// RuleConfig 裸值编辑（7 子项）：直接 emit set(field, value)，由父级用裸值 setter 落值。
// null 一律灰显「未识别 · 系统默认预览」，不做静默烘焙。
import { computed } from 'vue'
import { ruleDefaultsForSport } from '../../utils/aiImportDraft'

const props = defineProps({
  rule: { type: Object, default: () => ({}) },
  sport: { type: Number, default: 0 },
  scope: { type: String, default: 'group' }, // group（小组/整赛基础） | knockout（淘汰轮）
  disabled: { type: Boolean, default: false },
})

const emit = defineEmits(['set'])

const defaults = computed(() => ruleDefaultsForSport(props.sport))
const isVolleyball = computed(() => Number(props.sport) === 1)
const bestOfOptions = computed(() => (isVolleyball.value ? [3, 5] : [1, 3, 5]))
const forceEditable = computed(() => isVolleyball.value && props.scope === 'group')
const forceNote = computed(() => (isVolleyball.value
  ? '淘汰轮分轮规则由系统强制关闭「打满三局」'
  : '羽毛球不支持打满三局，系统强制关闭'))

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
