<template>
  <view v-if="shadow" class="lift" :class="shadowClass">
    <view class="card" :class="toneClass">
      <slot />
    </view>
  </view>
  <view v-else class="card" :class="toneClass">
    <slot />
  </view>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  tone: { type: String, default: 'paper' },
  shadow: { type: String, default: '' },
})

const toneClass = computed(() => (props.tone !== 'paper' ? `card--${props.tone}` : ''))

const shadowClass = computed(() => {
  if (!props.shadow) return ''
  if (props.shadow === 'ink') return 'card--shadow card--shadow-ink'
  if (props.shadow === 'accent') return 'card--shadow card--shadow-accent'
  return 'card--shadow'
})
</script>
