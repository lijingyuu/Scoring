<template>
  <view class="state-demo state-demo--skeleton">
    <view v-for="index in lines" :key="index" class="skeleton-line" :class="{ 'skeleton-line--lg': large && index === 1 }" />
    <view v-if="grid" class="skeleton-grid">
      <view v-for="index in 4" :key="index" class="skeleton-grid__item" />
    </view>
  </view>
</template>

<script setup>
defineProps({
  lines: { type: Number, default: 3 },
  large: { type: Boolean, default: true },
  grid: { type: Boolean, default: true },
})
</script>
