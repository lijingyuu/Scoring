<template>
  <view class="state-demo state-demo--offline">
    <view class="state-hazard" />
    <text class="state-demo__title">{{ title }}</text>
    <text v-if="description" class="state-demo__desc">{{ description }}</text>
  </view>
</template>

<script setup>
defineProps({
  title: { type: String, default: '当前处于离线状态' },
  description: { type: String, default: '比分暂存本机，恢复网络后自动同步。' },
})
</script>
