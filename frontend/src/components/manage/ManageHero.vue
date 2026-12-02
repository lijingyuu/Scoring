<template>
  <view class="manage-hero">
    <text class="manage-ghost num">{{ ghost }}</text>
    <AppTopbar
      :brand="false"
      :back="true"
      :title="topbarTitle || title"
      tone="onBlock"
      @back="emit('back')"
    />
    <view class="manage-head">
      <text class="manage-eyebrow">{{ eyebrow }}</text>
      <text class="manage-title display">{{ title }}</text>
      <view v-if="$slots.meta" class="manage-meta">
        <slot name="meta" />
      </view>
    </view>
  </view>
</template>

<script setup>
import AppTopbar from '@/components/layout/AppTopbar.vue'

defineProps({
  ghost: { type: String, default: '00' },
  eyebrow: { type: String, default: 'ROSTER / EUNOMIA' },
  title: { type: String, default: '名单' },
  topbarTitle: { type: String, default: '' },
})

const emit = defineEmits(['back'])
</script>
