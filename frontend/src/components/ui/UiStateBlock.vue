<template>
  <view class="state-card" :class="{ 'state-card--dark': dark }">
    <view class="state-card__head">
      <UiTag :tone="tagTone">{{ tag }}</UiTag>
      <text class="state-card__title">{{ title }}</text>
    </view>
    <slot />
    <text v-if="note" class="state-card__note">{{ note }}</text>
  </view>
</template>

<script setup>
import UiTag from './UiTag.vue'

defineProps({
  tag: { type: String, default: 'STATE' },
  tagTone: { type: String, default: 'sand' },
  title: { type: String, default: '' },
  note: { type: String, default: '' },
  dark: { type: Boolean, default: false },
})
</script>
