<template>
  <view class="score-shell" :class="[`accent-${state.accent}`, { 'score-shell--light': !dark }]">
    <view class="score-shell__inner">
      <slot />
    </view>
    <ThemeSheet />
    <UiToast />
  </view>
</template>

<script setup>
import ThemeSheet from '@/components/theme/ThemeSheet.vue'
import UiToast from '@/components/ui/UiToast.vue'
import { useTheme } from '@/store/theme'

defineProps({
  dark: { type: Boolean, default: true },
})

const { state } = useTheme()
</script>
