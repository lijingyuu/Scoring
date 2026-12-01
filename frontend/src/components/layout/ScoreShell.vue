<template>
  <view class="score-shell" :class="{ 'score-shell--light': !dark }">
    <view class="score-shell__inner">
      <slot />
    </view>
  </view>
</template>

<script setup>
defineProps({
  dark: { type: Boolean, default: true },
})
</script>
