<template>
  <view class="status" :class="toneClass">
    <view v-if="tone === 'live'" class="status__dot" />
    <text><slot>{{ label }}</slot></text>
  </view>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  tone: { type: String, default: 'ended' },
  label: { type: String, default: '' },
})

const toneClass = computed(() => (
  props.tone && props.tone !== 'default' ? `status--${props.tone}` : ''
))
</script>
