<template>
  <view v-if="state.sheetOpen" class="theme-veil" @tap="closeThemeSheet">
    <view class="theme-sheet-lift lift" @tap.stop>
      <view class="theme-sheet">
      <view class="theme-sheet__head">
        <view>
          <text class="theme-sheet__eyebrow">APPEARANCE / 外观</text>
          <text class="theme-sheet__title">配色与模式</text>
        </view>
        <view class="theme-close" @tap="closeThemeSheet">
          <UiIcon name="close" :size="14" tone="onBlock" />
        </view>
      </view>

      <view class="theme-sheet__body">
        <text class="theme-label">强调色 / ACCENT</text>
        <view class="theme-swatches">
          <view
            v-for="item in accents"
            :key="item.id"
            class="theme-swatch"
            :class="{ 'is-active': state.accent === item.id }"
            :style="{ '--swatch': item.color }"
            @tap="setAccent(item.id)"
          >
            <view class="theme-swatch__block" />
            <text class="theme-swatch__name">{{ item.label }}</text>
            <text class="theme-swatch__cn">{{ item.cn }}</text>
          </view>
        </view>

        <text class="theme-label theme-label--mode">模式 / MODE</text>
        <view class="theme-modes">
          <view
            v-for="item in modes"
            :key="item.id"
            class="theme-mode"
            :class="{ 'is-active': state.mode === item.id }"
            @tap="setMode(item.id)"
          >
            <text class="theme-mode__name">{{ item.label }}</text>
            <text class="theme-mode__en">{{ item.en }}</text>
          </view>
        </view>

        <text class="theme-note">外观选择会保存在本机，所有页面同步生效。</text>
      </view>
    </view>
  </view>
</view>
</template>

<script setup>
import UiIcon from '@/components/ui/UiIcon.vue'
import { useTheme } from '@/store/theme'

const { state, accents, modes, setAccent, setMode, closeThemeSheet } = useTheme()
</script>
