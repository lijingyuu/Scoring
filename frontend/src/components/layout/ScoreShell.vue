<template>
  <view
    class="score-shell"
    :class="[`accent-${state.accent}`, { 'score-shell--light': !dark }]"
    :style="rootStyle"
  >
    <view class="score-shell__inner">
      <slot />
    </view>
    <ThemeSheet />
    <UiToast />
  </view>
</template>

<script setup>
import { computed } from 'vue'
import ThemeSheet from '@/components/theme/ThemeSheet.vue'
import UiToast from '@/components/ui/UiToast.vue'
import { readCapsuleMetrics } from '@/composables/useCapsuleMetrics'
import { useTheme } from '@/store/theme'

defineProps({
  dark: { type: Boolean, default: true },
})

const { state } = useTheme()

const rootStyle = computed(() => {
  const metrics = readCapsuleMetrics()
  return {
    '--status-bar-height': `${metrics.statusBarHeight}px`,
    '--topbar-h': `${metrics.navBarHeight}px`,
    '--capsule-safe-right': `${metrics.capsuleSafeRight}px`,
  }
})
</script>
