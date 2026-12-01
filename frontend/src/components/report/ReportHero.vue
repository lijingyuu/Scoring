<template>
  <view class="rp-hero-block">
    <view class="rp-hero">
      <view class="rp-hero__grid" />
      <text class="rp-hero__ghost num">{{ ghost }}</text>

      <view class="rp-hero__inner">
        <slot name="topbar" />

        <view class="rp-hero__kicker">
          <UiTag v-for="tag in tags" :key="tag.label" :tone="tag.tone || 'paper'">{{ tag.label }}</UiTag>
          <UiStatus v-if="statusLabel" :tone="statusTone" :label="statusLabel" :pulse="false" />
        </view>

        <text class="rp-hero__title display-dynamic">{{ title }}</text>

        <view v-if="meta.length" class="rp-hero__meta">
          <text v-for="item in meta" :key="item" class="rp-hero__meta-item">{{ item }}</text>
        </view>

        <view class="rp-result">
          <view class="rp-result__team" :class="{ 'is-win': winnerSide === 'left' }">
            <text class="rp-result__name display-dynamic">{{ leftName || '左方' }}</text>
            <text v-if="leftSub" class="rp-result__sub">{{ leftSub }}</text>
          </view>

          <view class="rp-result__score">
            <view class="rp-result__nums">
              <text class="rp-result__num num" :class="{ 'is-win': winnerSide === 'left' }">{{ leftScore }}</text>
              <text class="rp-result__sep">:</text>
              <text class="rp-result__num num" :class="{ 'is-win': winnerSide === 'right' }">{{ rightScore }}</text>
            </view>
            <text v-if="note" class="rp-result__note">{{ note }}</text>
          </view>

          <view class="rp-result__team is-right" :class="{ 'is-win': winnerSide === 'right' }">
            <text class="rp-result__name display-dynamic">{{ rightName || '右方' }}</text>
            <text v-if="rightSub" class="rp-result__sub">{{ rightSub }}</text>
          </view>
        </view>
      </view>
    </view>

    <view v-if="winnerName" class="rp-banner">
      <view class="rp-banner__text">
        <text class="rp-banner__eyebrow">WINNER / 胜者</text>
        <text class="rp-banner__name display-dynamic">{{ winnerName }}</text>
      </view>
      <view class="rp-banner__icon">
        <UiIcon name="trophy" :size="22" color="#0b0b0c" />
      </view>
    </view>
  </view>
</template>

<script setup>
import UiIcon from '@/components/ui/UiIcon.vue'
import UiStatus from '@/components/ui/UiStatus.vue'
import UiTag from '@/components/ui/UiTag.vue'

defineProps({
  ghost: { type: String, default: 'FINAL' },
  tags: { type: Array, default: () => [] },
  statusLabel: { type: String, default: '' },
  statusTone: { type: String, default: 'archive' },
  title: { type: String, default: '' },
  meta: { type: Array, default: () => [] },
  leftName: { type: String, default: '' },
  rightName: { type: String, default: '' },
  leftSub: { type: String, default: '' },
  rightSub: { type: String, default: '' },
  leftScore: { type: String, default: '--' },
  rightScore: { type: String, default: '--' },
  winnerSide: { type: String, default: '' },
  note: { type: String, default: '' },
  winnerName: { type: String, default: '' },
})
</script>
