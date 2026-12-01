<template>
  <view class="rp-signs">
    <view
      v-for="item in items"
      :key="item.key"
      class="rp-sign"
      :class="{ 'is-signed': !!item.signature, 'is-locked': item.locked }"
      :hover-class="canTap(item) ? 'rp-sign--pressed' : 'none'"
      @tap="onSign(item)"
    >
      <view class="rp-sign__role">
        <text class="rp-sign__role-cn">{{ item.role }}</text>
        <text class="rp-sign__role-en">{{ item.roleEn }}</text>
      </view>

      <view class="rp-sign__main">
        <text class="rp-sign__name display-dynamic">{{ item.name || '待填写' }}</text>
        <text class="rp-sign__hint">{{ item.hint }}</text>
      </view>

      <image v-if="item.signature" :src="item.signature" class="rp-sign__img" mode="aspectFit" />
      <view v-else class="rp-sign__action">
        <UiStamp :tone="item.locked ? 'muted' : 'accent'" :rotate="false">
          {{ signatureBadge(item) }}
        </UiStamp>
      </view>
    </view>

    <view
      v-if="dateLabel"
      class="rp-sign"
      :class="{ 'is-signed': !!dateText, 'is-locked': dateLocked }"
      :hover-class="dateLocked ? 'none' : 'rp-sign--pressed'"
      @tap="onDate"
    >
      <view class="rp-sign__role">
        <text class="rp-sign__role-cn">日期</text>
        <text class="rp-sign__role-en">DATE</text>
      </view>

      <view class="rp-sign__main">
        <text class="rp-sign__name display-dynamic">{{ dateText || '点击获取' }}</text>
        <text class="rp-sign__hint">{{ dateHint }}</text>
      </view>

      <view class="rp-sign__action">
        <UiStamp :tone="dateText ? 'muted' : 'accent'" :rotate="false">
          {{ dateText ? '已确认' : '待确认' }}
        </UiStamp>
      </view>
    </view>
  </view>
</template>

<script setup>
import UiStamp from '@/components/ui/UiStamp.vue'
import { signatureBadge } from '@/utils/report-display'

const props = defineProps({
  items: { type: Array, default: () => [] },
  dateLabel: { type: String, default: '日期' },
  dateText: { type: String, default: '' },
  dateHint: { type: String, default: '确认后锁定，不可修改' },
  dateLocked: { type: Boolean, default: false },
})

const emit = defineEmits(['sign', 'date'])

function canTap(item) {
  return !item.locked && !item.signature
}

function onSign(item) {
  if (!canTap(item)) {
    emit('sign', item.key)
    return
  }
  emit('sign', item.key)
}

function onDate() {
  if (props.dateLocked) return
  emit('date')
}
</script>
