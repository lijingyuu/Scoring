<template>
  <view class="app" :class="rootClass" :style="rootStyle">
    <view v-if="grid" class="app-grid" />
    <view class="app-content" :class="contentClass">
      <slot />
    </view>
    <slot name="dock" />
    <AppTabbar v-if="tabbar" :active="tabbar" @change="$emit('change-tab', $event)" />
    <NavigationProgress />
    <ThemeSheet />
    <ProfileEditor />
    <UiToast />
  </view>
</template>

<script setup>
import { computed, onMounted } from 'vue'
import AppTabbar from './AppTabbar.vue'
import NavigationProgress from './NavigationProgress.vue'
import ThemeSheet from '@/components/theme/ThemeSheet.vue'
import ProfileEditor from '@/components/profile/ProfileEditor.vue'
import UiToast from '@/components/ui/UiToast.vue'
import { initTheme, useTheme } from '@/store/theme'

const props = defineProps({
  tabbar: { type: String, default: '' },
  padded: { type: Boolean, default: false },
  grid: { type: Boolean, default: true },
})

defineEmits(['change-tab'])

const { state, isDark } = useTheme()

const rootClass = computed(() => [
  `accent-${state.accent}`,
  { 'is-dark': isDark.value },
])

const contentClass = computed(() => ({
  'app--padded': props.padded && !props.tabbar,
  'app--dock': props.padded && !!props.tabbar,
}))

let capsuleMetrics = null

function readCapsuleMetrics() {
  if (capsuleMetrics) return capsuleMetrics
  let statusBarHeight = 0
  let windowWidth = 375
  let navBarHeight = 44
  let capsuleSafeRight = 0
  try {
    if (typeof uni !== 'undefined' && typeof uni.getSystemInfoSync === 'function') {
      const info = uni.getSystemInfoSync()
      statusBarHeight = Number(info.statusBarHeight || 0)
      windowWidth = Number(info.windowWidth || info.screenWidth || 375)
    }
  } catch (_) {
    statusBarHeight = 0
  }
  try {
    if (typeof uni !== 'undefined' && typeof uni.getMenuButtonBoundingClientRect === 'function') {
      const rect = uni.getMenuButtonBoundingClientRect()
      if (rect && Number(rect.width) > 0) {
        capsuleSafeRight = Math.max(0, windowWidth - Number(rect.left || 0) + 8)
        const verticalGap = Math.max(0, Number(rect.top || 0) - statusBarHeight)
        navBarHeight = Math.max(44, verticalGap * 2 + Number(rect.height || 32))
      }
    }
  } catch (_) {
    capsuleSafeRight = 0
  }
  capsuleMetrics = { statusBarHeight, windowWidth, navBarHeight, capsuleSafeRight }
  return capsuleMetrics
}

const rootStyle = computed(() => {
  const metrics = readCapsuleMetrics()
  return {
    '--status-bar-height': `${metrics.statusBarHeight}px`,
    '--nav-bar-height': `${metrics.navBarHeight}px`,
    '--topbar-h': `${metrics.navBarHeight}px`,
    '--capsule-safe-right': `${metrics.capsuleSafeRight}px`,
  }
})

onMounted(() => {
  initTheme()
})
</script>
