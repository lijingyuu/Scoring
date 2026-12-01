<template>
  <view class="stamp" :class="classes">
    <text><slot /></text>
  </view>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  tone: { type: String, default: 'accent' },
  rotate: { type: Boolean, default: true },
})

const classes = computed(() => [
  props.tone !== 'accent' ? `stamp--${props.tone}` : '',
  { 'stamp--flat': !props.rotate },
])
</script>
