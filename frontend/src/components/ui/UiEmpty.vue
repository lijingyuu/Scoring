<template>
  <view class="state-demo state-demo--center">
    <text v-if="num" class="state-num">{{ num }}</text>
    <text class="state-demo__title">{{ title }}</text>
    <text v-if="description" class="state-demo__desc">{{ description }}</text>
    <view
      v-if="actionText"
      class="state-inline-btn"
      :class="{ 'state-inline-btn--ghost': ghost }"
      hover-class="btn--pressed"
      @tap="emit('action')"
    >
      <text>{{ actionText }}</text>
    </view>
  </view>
</template>

<script setup>
defineProps({
  num: { type: String, default: '00' },
  title: { type: String, default: '还没有内容' },
  description: { type: String, default: '' },
  actionText: { type: String, default: '' },
  ghost: { type: Boolean, default: false },
})

const emit = defineEmits(['action'])
</script>
