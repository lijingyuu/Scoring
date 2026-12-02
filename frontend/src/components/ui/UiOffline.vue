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
  description: { type: String, default: '网络恢复后可继续比赛。' },
})
</script>
