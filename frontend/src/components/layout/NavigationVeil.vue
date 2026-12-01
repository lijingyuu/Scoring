<template>
  <view v-if="state.visible" class="nav-veil">
    <view class="nav-veil__mark" />
    <text class="nav-veil__text">{{ state.label }}</text>
  </view>
</template>

<script setup>
import { useNavigationFeedback } from '@/composables/useNavigationFeedback'

const { state } = useNavigationFeedback()
</script>

<style scoped>
.nav-veil {
  position: fixed;
  z-index: 250;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 16px;
  background: var(--page);
  color: var(--text);
}

.nav-veil__mark {
  width: 34px;
  height: 34px;
  background: var(--accent);
  transform: rotate(45deg);
  animation: nav-pulse 0.9s ease-in-out infinite;
}

.nav-veil__text {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 10px;
  letter-spacing: 0.18em;
  color: var(--muted);
}

@keyframes nav-pulse {
  0%,
  100% {
    transform: rotate(45deg) scale(0.72);
    opacity: 0.45;
  }
  50% {
    transform: rotate(45deg) scale(1);
    opacity: 1;
  }
}
</style>
