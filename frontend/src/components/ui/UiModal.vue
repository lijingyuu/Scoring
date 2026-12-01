<template>
  <view v-if="visible" class="veil" @tap="onVeil">
    <view class="modal-lift lift" :class="{ 'modal-lift--wide': wide }" @tap.stop>
      <view class="modal">
        <view class="modal-head">
          <view>
            <text v-if="eyebrow" class="eyebrow">{{ eyebrow }}</text>
            <text class="modal-head__title">{{ title }}</text>
          </view>
          <view class="icon-btn icon-btn--ink" hover-class="icon-btn--pressed" @tap="close">
            <UiIcon name="close" :size="16" tone="onBlock" />
          </view>
        </view>
        <view class="modal-body">
          <slot />
        </view>
        <view v-if="hasFoot" class="modal-actions">
          <slot name="foot" />
        </view>
      </view>
    </view>
  </view>
</template>

<script setup>
import { useSlots } from 'vue'
import UiIcon from './UiIcon.vue'

const props = defineProps({
  visible: { type: Boolean, default: false },
  title: { type: String, default: '' },
  eyebrow: { type: String, default: '' },
  wide: { type: Boolean, default: false },
  closeOnVeil: { type: Boolean, default: true },
})

const emit = defineEmits(['close'])
const slots = useSlots()

const hasFoot = Boolean(slots.foot)

function close() {
  emit('close')
}

function onVeil() {
  if (props.closeOnVeil) close()
}
</script>
