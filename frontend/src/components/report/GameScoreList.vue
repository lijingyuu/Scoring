<template>
  <view class="rp-games">
    <view v-if="!games.length" class="rp-empty">
      <text class="rp-empty__num num">00</text>
      <text class="rp-empty__title display">还没有比分</text>
      <text class="rp-empty__desc">{{ emptyText }}</text>
    </view>

    <view
      v-for="game in games"
      :key="game.key"
      class="rp-game"
      :class="{ 'is-win': !!game.winnerSide, 'is-pending': game.pending }"
    >
      <view class="rp-game__no">
        <text class="rp-game__no-num num">{{ pad2(game.no) }}</text>
        <text class="rp-game__no-label">{{ game.label }}</text>
      </view>

      <view class="rp-game__body">
        <view class="rp-game__score">
          <text class="rp-game__num num" :class="{ 'is-win': game.winnerSide === 'left' }">{{ scoreText(game.left) }}</text>
          <text class="rp-game__sep">:</text>
          <text class="rp-game__num num" :class="{ 'is-win': game.winnerSide === 'right' }">{{ scoreText(game.right) }}</text>
        </view>
        <view v-if="hasFoot(game)" class="rp-game__foot">
          <text v-if="game.target" class="rp-game__foot-item">目标 {{ game.target }}</text>
          <text v-if="game.deltaLeft !== null && game.deltaLeft !== undefined" class="rp-game__foot-item">
            本段 +{{ game.deltaLeft }} / +{{ game.deltaRight }}
          </text>
        </view>
      </view>

      <view class="rp-game__side">
        <UiStamp v-if="game.tag" tone="muted" :rotate="false">{{ game.tag }}</UiStamp>
        <text v-else-if="game.pending" class="rp-game__pending">待填写</text>
      </view>
    </view>
  </view>
</template>

<script setup>
import UiStamp from '@/components/ui/UiStamp.vue'
import { pad2, scoreText } from '@/utils/report-display'

defineProps({
  games: { type: Array, default: () => [] },
  emptyText: { type: String, default: '比赛结束后，逐局比分与胜方会显示在这里。' },
})

function hasFoot(game) {
  return Boolean(game.target)
    || (game.deltaLeft !== null && game.deltaLeft !== undefined)
}
</script>
