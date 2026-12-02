<template>
  <view v-if="visible" class="lock-veil">
    <view class="lock-card">
      <text class="eyebrow lock-card__eyebrow">REFEREE / LOCK</text>
      <text class="lock-card__title display">{{ title || '无法进入比赛' }}</text>
      <text class="lock-card__desc">{{ message || '执裁权状态异常，请重试或返回。' }}</text>
      <view class="lock-card__actions">
        <UiButton variant="paper" block @tap="emit('back')">返回</UiButton>
        <UiButton
          variant="accent"
          block
          :disabled="retryDisabled"
          :loading="retrying"
          @tap="emit('retry')"
        >
          重试获取
        </UiButton>
      </view>
    </view>
  </view>
</template>

<script setup>
import UiButton from '@/components/ui/UiButton.vue'

defineProps({
  visible: { type: Boolean, default: false },
  title: { type: String, default: '' },
  message: { type: String, default: '' },
  retryDisabled: { type: Boolean, default: false },
  retrying: { type: Boolean, default: false },
})

const emit = defineEmits(['retry', 'back'])
</script>
