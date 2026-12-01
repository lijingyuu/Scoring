<template>
  <view class="rp-items">
    <view v-if="!items.length" class="rp-empty">
      <text class="rp-empty__num num">00</text>
      <text class="rp-empty__title display">还没有项目</text>
      <text class="rp-empty__desc">团体赛项目与各队出场名单会显示在这里。</text>
    </view>

    <view
      v-for="item in items"
      :key="item.key"
      class="rp-item"
      :class="{ 'is-win': !!item.winnerSide, 'is-pending': item.pending }"
    >
      <view class="rp-item__head">
        <view class="rp-item__no">
          <text class="rp-item__no-num num">{{ pad2(item.no) }}</text>
          <text class="rp-item__no-label">ITEM</text>
        </view>
        <text class="rp-item__name display-dynamic">{{ item.name || '未命名项目' }}</text>
        <UiStamp v-if="item.winnerSide" tone="muted" :rotate="false">{{ item.winnerText }}</UiStamp>
      </view>

      <view class="rp-item__body">
        <view class="rp-item__side">
          <text class="rp-item__side-name">{{ item.leftName }}</text>
          <text class="rp-item__members">{{ memberText(item.leftMembers) }}</text>
        </view>

        <view class="rp-item__score">
          <text class="rp-item__num num" :class="{ 'is-win': item.winnerSide === 'left' }">{{ scoreText(item.leftWins) }}</text>
          <text class="rp-item__sep">:</text>
          <text class="rp-item__num num" :class="{ 'is-win': item.winnerSide === 'right' }">{{ scoreText(item.rightWins) }}</text>
        </view>

        <view class="rp-item__side is-right">
          <text class="rp-item__side-name">{{ item.rightName }}</text>
          <text class="rp-item__members">{{ memberText(item.rightMembers) }}</text>
        </view>
      </view>

      <view class="rp-item__foot">
        <text class="rp-item__note">{{ item.scoreDisplay || '未进行' }}</text>
        <text v-if="item.pending" class="rp-item__pending">待填写</text>
      </view>
    </view>
  </view>
</template>

<script setup>
import UiStamp from '@/components/ui/UiStamp.vue'
import { pad2, scoreText } from '@/utils/report-display'

defineProps({
  items: { type: Array, default: () => [] },
})

function memberText(members) {
  const list = Array.isArray(members) ? members.filter(Boolean) : []
  if (!list.length) return '待填写'
  return list
    .map((member) => {
      const number = member.jerseyNumber
      const name = member.name || ''
      return number ? '#' + number + ' ' + name : name
    })
    .filter(Boolean)
    .join(' · ')
}
</script>
