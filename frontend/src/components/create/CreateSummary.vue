<template>
  <view class="summary-card">
    <view v-for="item in items" :key="item.label" class="summary-row">
      <text class="summary-row__label">{{ item.label }}</text>
      <text class="summary-row__value">{{ item.value }}</text>
    </view>
  </view>
</template>

<script setup>
defineProps({
  items: { type: Array, default: () => [] },
})
</script>
