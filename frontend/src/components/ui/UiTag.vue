<template>
  <view class="tag" :class="toneClass">
    <text><slot /></text>
  </view>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  tone: { type: String, default: 'accent' },
})

const toneClass = computed(() => (
  props.tone && props.tone !== 'accent' ? `tag--${props.tone}` : ''
))
</script>
