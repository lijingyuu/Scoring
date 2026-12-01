<template>
  <view class="segments" :class="toneClass">
    <view
      v-for="index in total"
      :key="index"
      class="segments__item"
      :class="{ 'is-on': isOn(index - 1) }"
    />
  </view>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  total: { type: Number, default: 0 },
  active: { type: [Number, Array], default: 0 },
  tone: { type: String, default: 'default' },
})

const toneClass = computed(() => (props.tone === 'ink' ? 'segments--ink' : ''))

function isOn(index) {
  if (Array.isArray(props.active)) return props.active.includes(index)
  return index < Number(props.active || 0)
}
</script>
