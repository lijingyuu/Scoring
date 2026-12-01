<template>
  <view class="avatar" :class="toneClass" :style="avatarStyle">
    <text>{{ text }}</text>
  </view>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  text: { type: String, default: '' },
  size: { type: Number, default: 46 },
  tone: { type: String, default: 'accent' },
})

const toneClass = computed(() => (
  props.tone && props.tone !== 'accent' ? `avatar--${props.tone}` : ''
))

const avatarStyle = computed(() => ({
  width: `${props.size}px`,
  height: `${props.size}px`,
  fontSize: `${Math.max(12, Math.round(props.size * 0.46))}px`,
}))
</script>
