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
import { computed, nextTick, onMounted, onUnmounted, reactive } from 'vue'
import AppTabbar from './AppTabbar.vue'
import NavigationProgress from './NavigationProgress.vue'
import ThemeSheet from '@/components/theme/ThemeSheet.vue'
import ProfileEditor from '@/components/profile/ProfileEditor.vue'
import UiToast from '@/components/ui/UiToast.vue'
import { readCapsuleMetrics } from '@/composables/useCapsuleMetrics'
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

const capsuleMetrics = reactive(readCapsuleMetrics())

function refreshCapsuleMetrics() {
  Object.assign(capsuleMetrics, readCapsuleMetrics())
}

const rootStyle = computed(() => ({
  '--status-bar-height': `${capsuleMetrics.statusBarHeight}px`,
  '--nav-bar-height': `${capsuleMetrics.navBarHeight}px`,
  '--topbar-h': `${capsuleMetrics.navBarHeight}px`,
  '--capsule-safe-right': `${capsuleMetrics.capsuleSafeRight}px`,
}))

onMounted(() => {
  initTheme()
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
