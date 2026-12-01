<template>
  <view
    class="chip"
    :class="classes"
    hover-class="chip--pressed"
    :hover-stay-time="60"
    @tap="onTap"
  >
    <text class="chip__label"><slot /></text>
  </view>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  active: { type: Boolean, default: false },
  tone: { type: String, default: 'default' },
  disabled: { type: Boolean, default: false },
})

const emit = defineEmits(['tap'])

const classes = computed(() => [
  props.tone !== 'default' ? `chip--${props.tone}` : '',
  { 'is-active': props.active, 'chip--disabled': props.disabled },
])

function onTap() {
  if (props.disabled) return
  emit('tap')
}
</script>
