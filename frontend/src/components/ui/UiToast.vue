<template>
  <view class="toast" :class="{ 'is-show': state.visible }">
    <view class="toast-face">
      <text>{{ state.text }}</text>
    </view>
  </view>
</template>

<script setup>
import { useUiToast } from '@/composables/useUiToast'

const { state } = useUiToast()
</script>
