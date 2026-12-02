<template>
  <AppDock solid>
    <template #meta>
      <view class="create-dock-meta">
        <view class="create-dock-meta__line">
          <text>步骤 <text class="dock-meta__strong">{{ pad2(step) }}</text> / {{ pad2(total) }} · {{ label }}</text>
        </view>
        <view class="create-dock-bar">
          <view class="create-dock-bar__fill" :style="{ width: percent + '%' }" />
        </view>
      </view>
    </template>

    <view
      class="btn btn--paper"
      :class="{ 'btn--disabled': step <= 1 || submitting }"
      hover-class="btn--pressed"
      @tap="emit('prev')"
    >
      <text class="btn__text">上一步</text>
    </view>
    <view
      class="btn btn--accent"
      :class="{ 'btn--disabled': submitting }"
      hover-class="btn--pressed"
      @tap="emit('next')"
    >
      <text class="btn__text">{{ submitting ? '提交中...' : primaryLabel }}</text>
    </view>
  </AppDock>
</template>

<script setup>
import { computed } from 'vue'
import AppDock from '@/components/layout/AppDock.vue'
import { pad2 } from '@/utils/report-display'

const props = defineProps({
  step: { type: Number, default: 1 },
  total: { type: Number, default: 4 },
  label: { type: String, default: '' },
  submitting: { type: Boolean, default: false },
  submitLabel: { type: String, default: '创建赛事' },
})

const emit = defineEmits(['prev', 'next'])

const percent = computed(() => {
  const total = Math.max(1, Number(props.total || 1))
  return Math.round((Math.min(total, Math.max(1, Number(props.step || 1))) / total) * 100)
})

const primaryLabel = computed(() => (
  props.step >= props.total ? props.submitLabel : '下一步'
))
</script>
