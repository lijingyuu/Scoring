<template>
  <view class="state-demo state-demo--center state-demo--error">
    <text v-if="code" class="state-error-code">{{ code }}</text>
    <text class="state-demo__title">{{ title }}</text>
    <text v-if="description" class="state-demo__desc">{{ description }}</text>
    <view
      v-if="actionText"
      class="state-inline-btn"
      hover-class="btn--pressed"
      @tap="emit('action')"
    >
      <text>{{ actionText }}</text>
    </view>
  </view>
</template>

<script setup>
defineProps({
  code: { type: String, default: '503' },
  title: { type: String, default: '加载失败' },
  description: { type: String, default: '' },
  actionText: { type: String, default: '重新加载' },
})

const emit = defineEmits(['action'])
</script>
