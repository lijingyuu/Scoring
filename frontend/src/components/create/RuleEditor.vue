<template>
  <view v-if="!relay" class="rule-panel">
    <view class="rule-panel__head">
      <text class="rule-panel__title">{{ title }}</text>
      <text class="rule-panel__meta num">{{ summary }}</text>
    </view>

    <view class="rule-line">
      <text class="rule-line__label">局数</text>
      <view class="chip-row">
        <view
          v-for="option in bestOfOptions"
          :key="option"
          class="chip"
          :class="{ 'is-active': Number(rule.bestOf) === option }"
          hover-class="chip--pressed"
          @tap="setBestOf(option)"
        >
          <text class="chip__label">{{ bestOfText(option) }}</text>
        </view>
      </view>
    </view>

    <view class="rule-line">
      <text class="rule-line__label">每局分</text>
      <view class="stepper">
        <view class="stepper__btn" hover-class="stepper__btn--pressed" @tap="changePoints(-1)">−</view>
        <text class="stepper__value num">{{ rule.pointsToWin }}</text>
        <view class="stepper__btn" hover-class="stepper__btn--pressed" @tap="changePoints(1)">+</view>
      </view>
    </view>

    <view v-if="deciding" class="rule-line">
      <text class="rule-line__label">决胜局</text>
      <view class="stepper">
        <view class="stepper__btn" hover-class="stepper__btn--pressed" @tap="changeDeciding(-1)">−</view>
        <text class="stepper__value num">{{ rule.decidingPointsToWin || 15 }}</text>
        <view class="stepper__btn" hover-class="stepper__btn--pressed" @tap="changeDeciding(1)">+</view>
      </view>
    </view>

    <view class="rule-line">
      <text class="rule-line__label">追分</text>
      <view class="chip-row">
        <view
          class="chip"
          :class="{ 'is-active': rule.enableDeuce }"
          hover-class="chip--pressed"
          @tap="toggleDeuce"
        >
          <text class="chip__label">{{ rule.enableDeuce ? '开启追分' : '不追分' }}</text>
        </view>
      </view>
    </view>

    <view v-if="showCap && rule.enableDeuce" class="rule-line">
      <text class="rule-line__label">封顶</text>
      <view class="stepper">
        <view class="stepper__btn" hover-class="stepper__btn--pressed" @tap="changeCap(-1)">−</view>
        <text class="stepper__value num">{{ rule.capPoint }}</text>
        <view class="stepper__btn" hover-class="stepper__btn--pressed" @tap="changeCap(1)">+</view>
      </view>
    </view>
  </view>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  rule: { type: Object, required: true },
  title: { type: String, default: '比赛规则' },
  deciding: { type: Boolean, default: false },
  relay: { type: Boolean, default: false },
  showCap: { type: Boolean, default: true },
})

const bestOfOptions = computed(() => {
  const current = Number(props.rule?.bestOf || 3)
  const options = [1, 3, 5]
  return options.includes(current) ? options : [...options, current].sort((a, b) => a - b)
})

const summary = computed(() => {
  const rule = props.rule || {}
  if (props.relay) return '每段目标由接力人数决定'
  const bestOf = Number(rule.bestOf || 3)
  const gamesToWin = Number(rule.gamesToWin || Math.floor(bestOf / 2) + 1)
  const parts = [`${bestOf}局${gamesToWin}胜`, `${rule.pointsToWin || 21}分`]
  if (rule.enableDeuce) parts.push(props.showCap ? `封顶${rule.capPoint || '—'}` : '追分')
  else parts.push('不追分')
  return parts.join(' · ')
})

function bestOfText(value) {
  if (Number(value) === 1) return '一局定胜'
  return `${value}局${Math.floor(value / 2) + 1}胜`
}

function setBestOf(value) {
  const rule = props.rule
  rule.bestOf = Number(value)
  rule.gamesToWin = Math.floor(Number(value) / 2) + 1
}

function setPoints(value) {
  const rule = props.rule
  const next = Math.max(1, Math.min(99, Number(value) || 1))
  rule.pointsToWin = next
  if (rule.capPoint <= next) rule.capPoint = Math.min(99, next + 1)
}

function changePoints(delta) {
  setPoints(Number(props.rule.pointsToWin || 21) + delta)
}

function changeCap(delta) {
  const rule = props.rule
  const min = Number(rule.pointsToWin || 21) + 1
  rule.capPoint = Math.max(min, Math.min(99, Number(rule.capPoint || min) + delta))
}

function changeDeciding(delta) {
  const rule = props.rule
  const value = Math.max(1, Math.min(99, Number(rule.decidingPointsToWin || 15) + delta))
  rule.decidingPointsToWin = value
}

function toggleDeuce() {
  const rule = props.rule
  rule.enableDeuce = !rule.enableDeuce
  if (rule.enableDeuce && rule.capPoint <= rule.pointsToWin) {
    rule.capPoint = Math.min(99, Number(rule.pointsToWin || 21) + 1)
  }
}

defineExpose({ setBestOf, setPoints })
</script>
