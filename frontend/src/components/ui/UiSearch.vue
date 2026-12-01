<template>
  <view class="search">
    <UiIcon name="search" :size="18" tone="muted" />
    <input
      class="search__input"
      :value="modelValue"
      :placeholder="placeholder"
      placeholder-class="search__placeholder"
      confirm-type="search"
      :disabled="disabled"
      @input="onInput"
      @confirm="onSearch"
    />
    <view v-if="showButton" class="search-btn" hover-class="btn--pressed" @tap="onSearch">
      <text>{{ buttonText }}</text>
    </view>
  </view>
</template>

<script setup>
import UiIcon from './UiIcon.vue'

const props = defineProps({
  modelValue: { type: String, default: '' },
  placeholder: { type: String, default: '搜索赛事或地点' },
  buttonText: { type: String, default: '搜索' },
  showButton: { type: Boolean, default: true },
  disabled: { type: Boolean, default: false },
})

const emit = defineEmits(['update:modelValue', 'search'])

function onInput(event) {
  emit('update:modelValue', event?.detail?.value ?? '')
}

function onSearch() {
  if (props.disabled) return
  emit('search')
}
</script>
