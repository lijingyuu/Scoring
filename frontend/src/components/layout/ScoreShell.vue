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
import { computed, nextTick, onMounted, onUnmounted, reactive } from 'vue'
import ThemeSheet from '@/components/theme/ThemeSheet.vue'
import UiToast from '@/components/ui/UiToast.vue'
import { readCapsuleMetrics } from '@/composables/useCapsuleMetrics'
import { useTheme } from '@/store/theme'

defineProps({
  dark: { type: Boolean, default: true },
})

const { state } = useTheme()

const capsuleMetrics = reactive(readCapsuleMetrics())

function refreshCapsuleMetrics() {
  Object.assign(capsuleMetrics, readCapsuleMetrics())
}

const rootStyle = computed(() => ({
  '--status-bar-height': `${capsuleMetrics.statusBarHeight}px`,
  '--topbar-h': `${capsuleMetrics.navBarHeight}px`,
  '--capsule-safe-right': `${capsuleMetrics.capsuleSafeRight}px`,
}))

onMounted(() => {
  refreshCapsuleMetrics()
  nextTick(refreshCapsuleMetrics)
  try {
    uni.onWindowResize(refreshCapsuleMetrics)
  } catch (_) {
    // noop
  }
})

onUnmounted(() => {
  try {
    uni.offWindowResize(refreshCapsuleMetrics)
  } catch (_) {
    // noop
  }
})
</script>
