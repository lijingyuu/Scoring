<template>
  <view
    class="btn"
    :class="classes"
    hover-class="btn--pressed"
    :hover-stay-time="80"
    @tap="onTap"
  >
    <view v-if="loading" class="btn__spinner" />
    <UiIcon v-else-if="icon" :name="icon" :size="18" :tone="resolvedIconTone" />
    <text v-if="$slots.default" class="btn__text"><slot /></text>
    <UiIcon v-if="iconRight" :name="iconRight" :size="18" :tone="resolvedIconTone" />
  </view>
</template>

<script setup>
import { computed } from 'vue'
import UiIcon from './UiIcon.vue'

const props = defineProps({
  variant: { type: String, default: 'ink' },
  size: { type: String, default: 'md' },
  block: { type: Boolean, default: false },
  disabled: { type: Boolean, default: false },
  loading: { type: Boolean, default: false },
  icon: { type: String, default: '' },
  iconRight: { type: String, default: '' },
  iconTone: { type: String, default: '' },
})

const emit = defineEmits(['tap'])

const classes = computed(() => [
  `btn--${props.variant}`,
  props.size !== 'md' ? `btn--${props.size}` : '',
  { 'btn--block': props.block, 'btn--disabled': props.disabled || props.loading },
])

const resolvedIconTone = computed(() => {
  if (props.iconTone) return props.iconTone
  return props.variant === 'ink' ? 'onBlock' : 'ink'
})

function onTap() {
  if (props.disabled || props.loading) return
  emit('tap')
}
</script>
