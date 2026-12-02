<template>
  <AppShell :padded="true">
    <ManageHero
      :ghost="pad2(roundCount)"
      eyebrow="BRACKET / DRAW"
      title="签表"
      topbar-title="赛程"
      @back="goBack"
    >
      <template #meta>
        <text class="manage-meta__name">{{ state.info.name || '赛事签表' }}</text>
        <view v-if="divisionName" class="manage-meta__tag">{{ divisionName }}</view>
        <view v-if="state.info.archived" class="manage-meta__tag">已归档</view>
      </template>
    </ManageHero>

    <view class="tournament-body">
      <view v-if="state.loading" class="p7-state-card">
        <UiSkeleton :lines="5" />
      </view>

      <view v-else-if="state.error" class="p7-state-card">
        <UiError
          code="!"
          title="签表没有拿到"
          :description="errorText"
          action-text="重新加载"
          @action="reload"
        />
      </view>

      <template v-else>
        <view class="p7-metrics">
          <view class="p7-metric">
            <text class="p7-metric__num">{{ pad2(state.players.length) }}</text>
            <text class="p7-metric__label">参赛 / PLAYERS</text>
          </view>
          <view class="p7-metric">
            <text class="p7-metric__num">{{ pad2(roundCount) }}</text>
            <text class="p7-metric__label">轮次 / ROUNDS</text>
          </view>
          <view class="p7-metric">
            <text class="p7-metric__num">{{ ruleText }}</text>
            <text class="p7-metric__label">规则 / RULE</text>
          </view>
        </view>

        <DivisionTabs
          :divisions="state.divisions"
          :active-id="state.divisionId"
          @switch="switchDivision"
        />

        <view v-if="champion" class="champion-card">
          <text class="champion-card__ghost num">1</text>
          <text class="champion-card__eyebrow">CHAMPION / 冠军</text>
          <text class="champion-card__name display-dynamic">{{ champion }}</text>
          <text class="champion-card__meta">{{ state.info.name }} · {{ divisionName || '签表' }}</text>
        </view>

        <view v-if="!state.matches.length" class="p7-state-card">
          <UiEmpty num="00" title="签表未生成" />
        </view>

        <template v-else>
          <view class="bracket-board">
            <scroll-view class="bracket-scroll" scroll-x :show-scrollbar="false">
              <view class="bracket-track">
                <view
                  v-for="round in rounds"
                  :key="round.roundNum"
                  class="bracket-col"
                >
                  <view class="bracket-col__head">
                    <text class="bracket-col__title display">{{ roundLabel(round.roundNum, roundCount) }}</text>
                    <text class="bracket-col__count num">{{ pad2(round.matches.length) }}</text>
                  </view>

                  <view class="bracket-list">
                    <view
                      v-for="match in roundMatches(round)"
                      :key="match.id"
                      class="bracket-card"
                      :class="{ 'bracket-card--settled': isSettled(match) }"
                      hover-class="bracket-card--pressed"
                      @tap="openMatch(match)"
                    >
                      <view
                        v-for="side in ['left', 'right']"
                        :key="side"
                        class="bracket-side"
                        :class="sideClass(match, side)"
                      >
                        <text class="bracket-seed">{{ seedText(match, side) }}</text>
                        <text class="bracket-name">{{ playerName(match, side) }}</text>
                        <text class="bracket-score">{{ sideScore(match, side) }}</text>
                      </view>

                      <view class="bracket-foot">
                        <text class="bracket-status">{{ matchStatus(match) }}</text>
                        <view
                          class="bracket-action"
                          :class="{ 'bracket-action--ghost': actionDisabled(match) }"
                          hover-class="bracket-action--pressed"
                          @tap.stop="openMatch(match)"
                        >
                          <text>{{ actionLabel(match) }}</text>
                        </view>
                      </view>
                    </view>
                  </view>
                </view>
              </view>
            </scroll-view>
          </view>

          <view v-if="thirdPlaceMatch" class="p7-section">
            <view class="p7-section__head">
              <view>
                <text class="eyebrow">THIRD / PLACE</text>
                <text class="p7-section__title display">第三名</text>
              </view>
              <text class="p7-section__note num">01 MATCH</text>
            </view>
            <view
              class="bracket-card"
              :class="{ 'bracket-card--settled': isSettled(thirdPlaceMatch) }"
              hover-class="bracket-card--pressed"
              @tap="openMatch(thirdPlaceMatch)"
            >
              <view
                v-for="side in ['left', 'right']"
                :key="'third-' + side"
                class="bracket-side"
                :class="sideClass(thirdPlaceMatch, side)"
              >
                <text class="bracket-seed">{{ seedText(thirdPlaceMatch, side) }}</text>
                <text class="bracket-name">{{ playerName(thirdPlaceMatch, side) }}</text>
                <text class="bracket-score">{{ sideScore(thirdPlaceMatch, side) }}</text>
              </view>
              <view class="bracket-foot">
                <text class="bracket-status">{{ matchStatus(thirdPlaceMatch) }}</text>
                <view
                  class="bracket-action"
                  :class="{ 'bracket-action--ghost': actionDisabled(thirdPlaceMatch) }"
                  hover-class="bracket-action--pressed"
                  @tap.stop="openMatch(thirdPlaceMatch)"
                >
                  <text>{{ actionLabel(thirdPlaceMatch) }}</text>
                </view>
              </view>
            </view>
          </view>
        </template>
      </template>
    </view>

  </AppShell>
</template>

<script setup>
import { computed } from 'vue'
import { onLoad, onPullDownRefresh, onShareAppMessage, onShareTimeline, onShow } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import ManageHero from '@/components/manage/ManageHero.vue'
import DivisionTabs from '@/components/tournament/DivisionTabs.vue'
import UiEmpty from '@/components/ui/UiEmpty.vue'
import UiError from '@/components/ui/UiError.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import { useTournamentBracketController } from '@/features/tournament-bracket/controller'
import { seedMockBracket } from '@/pages/dev/mock-p7'
import {
  bracketActionDisabled,
  bracketActionLabel,
  roundLabel,
} from '@/pages/tournament/tournament-display'
import { MOCK_ENABLED } from '@/utils/demo'
import { pad2, statusLabel } from '@/utils/display'
import { toUserMessage } from '@/utils/user-message'

const controller = useTournamentBracketController()
const { state } = controller

const mockMode = MOCK_ENABLED
const roundCount = computed(() => Number(state.info.knockoutRounds || state.rounds.length || 0))
const rounds = computed(() => (Array.isArray(state.rounds) ? state.rounds : []))
const divisionName = computed(() => {
  const found = state.divisions.find((division) => String(division.divisionId) === String(state.divisionId))
  return found?.name || state.info.divisionName || ''
})
const errorText = computed(() => toUserMessage(state.error, '签表加载失败'))
const ruleText = computed(() => `${Number(state.info.bestOf || 3)} 局 · ${Number(state.info.pointsToWin || 21)} 分`)
const thirdPlaceMatch = computed(() => state.thirdPlaceMatch)
const champion = computed(() => {
  if (!rounds.value.length) return ''
  const finalRound = rounds.value[rounds.value.length - 1]
  const finalMatch = (finalRound.matches || []).find((item) => Number(item.matchRole || 0) !== 1)
  if (!finalMatch?.winnerId) return ''
  return controller.actions.getPlayerName(finalMatch.winnerId)
})

function noop() {}

function goBack() {
  controller.actions.goBack()
}

function reload() {
  if (mockMode) {
    seedMockBracket(state, { divisionId: state.divisionId })
    return
  }
  controller.actions.loadData(state.tournamentId)
}

function switchDivision(division) {
  if (mockMode) {
    seedMockBracket(state, { divisionId: division?.divisionId })
    return
  }
  controller.actions.switchDivision(division)
}

function roundMatches(round) {
  return (round.matches || []).filter((match) => Number(match.matchRole || 0) !== 1)
}

function playerName(match, side) {
  return controller.actions.getKnockoutPlayerName(match, side)
}

function seedText(match, side) {
  const playerId = side === 'left' ? match.leftPlayerId : match.rightPlayerId
  const player = state.players.find((item) => item.id === playerId)
  return player?.seedRank ? `#${player.seedRank}` : '—'
}

function sideScore(match, side) {
  if (!isSettled(match)) return ''
  return String(side === 'left' ? Number(match.leftGameWins || 0) : Number(match.rightGameWins || 0))
}

function isSettled(match) {
  return Number(match.status || 0) === 2 || Number(match.status || 0) === 3 || !!match.winnerId
}

function sideClass(match, side) {
  if (!match?.winnerId) return ''
  const winner = match.winnerId === (side === 'left' ? match.leftPlayerId : match.rightPlayerId)
  return winner ? 'is-winner' : 'is-loser'
}

function matchStatus(match) {
  if (isSettled(match)) return match.scoreDisplay || '已结束'
  return statusLabel(match.status)
}

function actionLabel(match) {
  return bracketActionLabel({
    settled: isSettled(match),
    complete: !!match.leftPlayerId && !!match.rightPlayerId,
    archived: state.info.archived,
    status: match.status,
  })
}

function actionDisabled(match) {
  return bracketActionDisabled({
    settled: isSettled(match),
    complete: !!match.leftPlayerId && !!match.rightPlayerId,
    archived: state.info.archived,
  })
}

function openMatch(match) {
  if (actionDisabled(match)) return
  if (mockMode) {
    if (isSettled(match)) {
      uni.navigateTo({ url: '/pages/tournament/individual-record?matchId=' + encodeURIComponent(match.id) })
      return
    }
    uni.navigateTo({ url: '/pages/scoreboard/index?playerCount=1&matchId=' + encodeURIComponent(match.id) })
    return
  }
  controller.actions.openMatch(match)
}

let pendingRefresh = false

onLoad((options = {}) => {
  if (mockMode) {
    seedMockBracket(state, { divisionId: options?.divisionId })
    return
  }
  controller.onLoad(options)
})

onShow(() => {
  if (pendingRefresh) {
    if (mockMode) seedMockBracket(state, { divisionId: state.divisionId })
    else controller.onShow()
  }
  pendingRefresh = true
})

onPullDownRefresh(async () => {
  if (mockMode) {
    uni.stopPullDownRefresh()
    return
  }
  await controller.onPullDownRefresh()
  uni.stopPullDownRefresh()
})

onShareAppMessage(() => controller.share.appMessage())
onShareTimeline(() => controller.share.timeline())
</script>
