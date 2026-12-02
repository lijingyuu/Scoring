<template>
  <view class="step-rail">
    <view class="step-rail__inner">
      <view
        v-for="(label, index) in steps"
        :key="label"
        class="step-pill"
        :class="{ 'is-active': active === index + 1, 'is-done': active > index + 1 }"
        hover-class="step-pill--pressed"
        :hover-stay-time="50"
        @tap="emit('select', index + 1)"
      >
        <text class="step-pill__num num">{{ pad2(index + 1) }}</text>
        <text class="step-pill__label">{{ label }}</text>
      </view>
    </view>
  </view>
</template>

<script setup>
import { pad2 } from '@/utils/report-display'

defineProps({
  steps: { type: Array, default: () => [] },
  active: { type: Number, default: 1 },
})

const emit = defineEmits(['select'])
</script>
