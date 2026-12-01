<template>
  <view class="toast" :class="{ 'is-show': state.visible }">
    <text>{{ state.text }}</text>
  </view>
</template>

<script setup>
import { useUiToast } from '@/composables/useUiToast'

const { state } = useUiToast()
</script>
