<template>
  <view class="metrics" :class="toneClass">
    <view v-for="(item, index) in items" :key="index" class="metric">
      <text class="metric__value">
        {{ item.value }}<text v-if="item.unit" class="metric__unit">{{ item.unit }}</text>
      </text>
      <text class="metric__label">{{ item.label }}</text>
    </view>
  </view>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  items: { type: Array, default: () => [] },
  tone: { type: String, default: 'ink' },
})

const toneClass = computed(() => (
  props.tone && props.tone !== 'ink' ? `metrics--${props.tone}` : ''
))
</script>
