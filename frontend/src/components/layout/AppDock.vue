<template>
  <view class="dock" :class="{ 'dock--static': isStatic }">
    <view v-if="$slots.meta" class="dock-meta">
      <slot name="meta" />
    </view>
    <view class="dock-inner">
      <slot />
    </view>
  </view>
</template>

<script setup>
defineProps({
  isStatic: { type: Boolean, default: false },
})
</script>
