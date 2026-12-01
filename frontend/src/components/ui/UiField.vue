<template>
  <view class="field">
    <text v-if="label" class="field-label">{{ label }}</text>
    <slot />
    <text v-if="error" class="field-error">{{ error }}</text>
    <text v-else-if="hint" class="field-hint">{{ hint }}</text>
  </view>
</template>

<script setup>
defineProps({
  label: { type: String, default: '' },
  hint: { type: String, default: '' },
  error: { type: String, default: '' },
})
</script>
