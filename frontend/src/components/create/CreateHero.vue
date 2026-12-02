<template>
  <view class="create-hero">
    <text class="create-ghost num">{{ ghost }}</text>
    <AppTopbar
      :brand="false"
      :back="true"
      :title="topbarTitle"
      tone="onBlock"
      @back="emit('back')"
    />
    <view class="create-head">
      <text class="create-eyebrow">{{ eyebrow }}</text>
      <text class="create-title display">{{ title }}</text>
      <text v-if="subtitle" class="create-sub">{{ subtitle }}</text>
    </view>
  </view>
</template>

<script setup>
import AppTopbar from '@/components/layout/AppTopbar.vue'

defineProps({
  ghost: { type: String, default: '00' },
  eyebrow: { type: String, default: 'CREATE / EUNOMIA' },
  title: { type: String, default: '创建赛事' },
  subtitle: { type: String, default: '' },
  topbarTitle: { type: String, default: '创建赛事' },
})

const emit = defineEmits(['back'])
</script>
