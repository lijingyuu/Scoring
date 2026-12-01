<template>
  <view class="app" :class="rootClass" :style="rootStyle">
    <view v-if="grid" class="app-grid" />
    <view class="app-content" :class="contentClass">
      <slot />
    </view>
    <slot name="dock" />
    <AppTabbar v-if="tabbar" :active="tabbar" />
    <ThemeSheet />
    <UiToast />
  </view>
</template>

<script setup>
import { computed, onMounted } from 'vue'
import AppTabbar from './AppTabbar.vue'
import ThemeSheet from '@/components/theme/ThemeSheet.vue'
import UiToast from '@/components/ui/UiToast.vue'
import { initTheme, useTheme } from '@/store/theme'

const props = defineProps({
  tabbar: { type: String, default: '' },
  padded: { type: Boolean, default: false },
  grid: { type: Boolean, default: true },
})

const { state, isDark } = useTheme()

const rootClass = computed(() => [
  `accent-${state.accent}`,
  { 'is-dark': isDark.value },
])

const contentClass = computed(() => ({
  'app--padded': props.padded && !props.tabbar,
  'app--dock': props.padded && !!props.tabbar,
}))

const rootStyle = computed(() => {
  let statusBarHeight = 0
  try {
    if (typeof uni !== 'undefined' && typeof uni.getSystemInfoSync === 'function') {
      statusBarHeight = Number(uni.getSystemInfoSync().statusBarHeight || 0)
    }
  } catch (_) {
    statusBarHeight = 0
  }
  return { '--status-bar-height': `${statusBarHeight}px` }
})

onMounted(() => {
  initTheme()
})
</script>
