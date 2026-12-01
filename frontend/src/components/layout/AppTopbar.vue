<template>
  <view class="topbar" :class="{ 'on-block': tone === 'onBlock' }">
    <view class="topbar__left">
      <slot name="left">
        <view
          v-if="back"
          class="icon-btn"
          :class="{ 'icon-btn--ink': tone === 'onBlock' }"
          hover-class="icon-btn--pressed"
          @tap="emit('back')"
        >
          <UiIcon name="back" :size="18" :tone="iconTone" />
        </view>
      </slot>
    </view>

    <view class="topbar__center">
      <slot name="center">
        <view v-if="brand" class="brand">
          <view class="brand-mark" />
          <text>EUNOMIA</text>
          <text class="brand__small">{{ brandSmall }}</text>
        </view>
        <text v-else-if="title" class="topbar__title">{{ title }}</text>
      </slot>
    </view>

    <view class="topbar__right">
      <slot name="right" />
      <view
        v-if="theme"
        class="icon-btn"
        :class="{ 'icon-btn--ink': tone === 'onBlock' }"
        hover-class="icon-btn--pressed"
        @tap="openThemeSheet"
      >
        <UiIcon name="theme" :size="19" :tone="iconTone" />
      </view>
    </view>
  </view>
</template>

<script setup>
import { computed } from 'vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import { openThemeSheet } from '@/store/theme'

const props = defineProps({
  back: { type: Boolean, default: false },
  brand: { type: Boolean, default: true },
  brandSmall: { type: String, default: '26' },
  theme: { type: Boolean, default: true },
  title: { type: String, default: '' },
  tone: { type: String, default: 'ink' },
})

const emit = defineEmits(['back'])

const iconTone = computed(() => (props.tone === 'onBlock' ? 'onBlock' : 'ink'))
</script>
