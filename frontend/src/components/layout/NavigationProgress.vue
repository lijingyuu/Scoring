<template>
  <view v-if="state.visible" class="route-progress">
    <view class="route-progress__bar" />
  </view>
</template>

<script setup>
import { useRouteProgress } from '@/composables/useRouteProgress'

const { state } = useRouteProgress()
</script>

<style scoped>
.route-progress {
  position: fixed;
  z-index: 220;
  top: 0;
  right: 0;
  left: 0;
  height: 2px;
  overflow: hidden;
  pointer-events: none;
}

.route-progress__bar {
  width: 40%;
  height: 100%;
  background: var(--accent);
  animation: route-progress-run 0.9s ease-in-out infinite;
}

@keyframes route-progress-run {
  0% {
    transform: translateX(-100%);
  }

  100% {
    transform: translateX(280%);
  }
}
</style>
