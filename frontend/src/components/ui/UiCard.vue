<template>
  <view class="card" :class="classes">
    <slot />
  </view>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  tone: { type: String, default: 'paper' },
  shadow: { type: String, default: '' },
})

const classes = computed(() => [
  props.tone !== 'paper' ? `card--${props.tone}` : '',
  props.shadow ? `card--shadow${props.shadow === 'ink' ? '-ink' : props.shadow === 'accent' ? '-accent' : ''}` : '',
])
</script>
