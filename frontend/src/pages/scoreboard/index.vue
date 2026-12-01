<template>
  <ScoreShell>
    <view class="sb">
      <view class="sb-top">
        <view class="sb-top__left">
          <view class="sb-back" hover-class="sb-icon--pressed" @tap="goBack">
            <UiIcon name="back" :size="16" tone="onBlock" />
          </view>
          <view class="sb-event">
            <view class="sb-event__dot" :class="{ 'is-off': !state.canJudge }" />
            <text class="sb-event__name">BADMINTON / 记分</text>
          </view>
        </view>

        <view class="sb-game">
          <text class="sb-game__label">第</text>
          <text class="sb-game__no num">{{ state.currentGameNo }}</text>
          <text class="sb-game__label">局 / GAME {{ state.currentGameNo }}</text>
        </view>

        <view class="sb-tools">
          <text class="sb-auth" :class="{ 'is-off': !state.canJudge }">{{ authLabel }}</text>
          <view class="sb-icon" hover-class="sb-icon--pressed" @tap="openThemeSheet">
            <UiIcon name="theme" :size="15" tone="onBlock" />
          </view>
          <view class="sb-icon" hover-class="sb-icon--pressed" @tap="toggleMuted">
            <UiIcon :name="state.audioMuted ? 'soundOff' : 'sound'" :size="15" tone="onBlock" />
          </view>
        </view>
      </view>

      <view class="sb-court">
        <view class="sb-court__grid" />

        <view class="team team--a">
          <view class="team__serve" :class="{ 'is-on': state.serveSide === 'left' }">
            <view class="team__serve-arrow" />
            <text>发球</text>
          </view>
          <text class="team__name display-dynamic">{{ leftName }}</text>
          <text class="team__sub">{{ leftSub }}</text>
          <text class="team__score num">{{ state.leftScore }}</text>
          <view class="team__sets">
            <text class="team__sets-label">局分</text>
            <view
              v-for="n in gamesTotal"
              :key="'set-l-' + n"
              class="team__set"
              :class="{ 'is-won': n <= state.leftGameWins }"
            />
          </view>
        </view>

        <view class="team team--b">
          <view class="team__bg" />
          <view class="team__serve" :class="{ 'is-on': state.serveSide === 'right' }">
            <text>发球</text>
            <view class="team__serve-arrow" />
          </view>
          <text class="team__name display-dynamic">{{ rightName }}</text>
          <text class="team__sub">{{ rightSub }}</text>
          <text class="team__score num">{{ state.rightScore }}</text>
          <view class="team__sets">
            <text class="team__sets-label">局分</text>
            <view
              v-for="n in gamesTotal"
              :key="'set-r-' + n"
              class="team__set"
              :class="{ 'is-won': n <= state.rightGameWins }"
            />
          </view>
        </view>

        <view class="sb-court__tag-row">
          <view class="sb-game-tag">
            <text>第 {{ state.currentGameNo }} 局 · {{ ruleShort }}</text>
          </view>
        </view>

        <view v-if="state.gameScores.length" class="sb-games">
          <view v-for="game in state.gameScores" :key="'game-' + game.gameNo" class="sb-games__item">
            <text class="sb-games__no num">G{{ game.gameNo }}</text>
            <text class="sb-games__score num">{{ game.leftScore }}:{{ game.rightScore }}</text>
          </view>
        </view>
      </view>

      <view class="sb-controls">
        <view
          class="score-btn score-btn--a"
          :class="{ 'is-disabled': !state.canJudge }"
          hover-class="score-btn--pressed"
          @tap="addPoint('left')"
        >
          <text class="score-btn__plus num">+1</text>
          <view class="score-btn__body">
            <text class="score-btn__name display-dynamic">{{ leftName }}</text>
            <text class="score-btn__hint">LEFT SIDE</text>
          </view>
        </view>

        <view class="sb-ctrl-group">
          <view
            class="sb-ctrl"
            :class="{ 'is-disabled': !canUndo }"
            hover-class="sb-ctrl--pressed"
            @tap="undo"
          >
            <UiIcon name="undo" :size="17" tone="onBlock" />
            <text class="sb-ctrl__label">撤销</text>
          </view>
          <view
            class="sb-ctrl"
            :class="{ 'is-disabled': !state.canJudge }"
            hover-class="sb-ctrl--pressed"
            @tap="switchSides"
          >
            <UiIcon name="refresh" :size="17" tone="onBlock" />
            <text class="sb-ctrl__label">换边</text>
          </view>
          <view class="sb-ctrl" hover-class="sb-ctrl--pressed" @tap="moreOpen = true">
            <UiIcon name="more" :size="17" tone="onBlock" />
            <text class="sb-ctrl__label">更多</text>
          </view>
        </view>

        <view
          class="score-btn score-btn--b"
          :class="{ 'is-disabled': !state.canJudge }"
          hover-class="score-btn--pressed"
          @tap="addPoint('right')"
        >
          <view class="score-btn__body">
            <text class="score-btn__name display-dynamic">{{ rightName }}</text>
            <text class="score-btn__hint">RIGHT SIDE</text>
          </view>
          <text class="score-btn__plus num">+1</text>
        </view>
      </view>

      <view v-if="state.isReadOnly && !state.isLocked" class="sb-readonly">
        <UiIcon name="lock" :size="12" tone="onBlock" />
        <text>{{ state.readOnlyReason || '只读模式' }}</text>
      </view>
    </view>

    <!-- #ifdef H5 -->
    <view class="sb-rotate">
      <view class="sb-rotate__mark" />
      <text class="sb-rotate__title display-dynamic">请横屏使用记分板</text>
      <text class="sb-rotate__desc">横向握持设备，比分与操作区会完整展开。</text>
    </view>
    <!-- #endif -->

    <view v-if="moreOpen" class="sb-veil" @tap="moreOpen = false">
      <view class="sb-sheet" @tap.stop>
        <view class="sb-sheet__head">
          <view>
            <text class="sb-eyebrow">MATCH / MENU</text>
            <text class="sb-sheet__title display">更多操作</text>
          </view>
          <view class="sb-close" hover-class="sb-icon--pressed" @tap="moreOpen = false">
            <UiIcon name="close" :size="14" tone="onBlock" />
          </view>
        </view>

        <scroll-view scroll-y class="sb-sheet__body">
          <view
            class="sb-row"
            :class="{ 'is-disabled': !state.canJudge || state.rulesLocked }"
            hover-class="sb-row--pressed"
            @tap="openRules"
          >
            <UiIcon name="edit" :size="16" tone="muted" />
            <view class="sb-row__body">
              <text class="sb-row__title">临场规则</text>
              <text class="sb-row__desc">{{ ruleText }}</text>
            </view>
            <text class="sb-row__arrow">→</text>
          </view>

          <view
            class="sb-row"
            :class="{ 'is-disabled': !state.canJudge }"
            hover-class="sb-row--pressed"
            @tap="askRetire('left')"
          >
            <UiIcon name="flag" :size="16" tone="muted" />
            <view class="sb-row__body">
              <text class="sb-row__title">{{ leftName }} 退赛</text>
              <text class="sb-row__desc">本场立即结束并进入结算</text>
            </view>
            <text class="sb-row__arrow">→</text>
          </view>

          <view
            class="sb-row"
            :class="{ 'is-disabled': !state.canJudge }"
            hover-class="sb-row--pressed"
            @tap="askRetire('right')"
          >
            <UiIcon name="flag" :size="16" tone="muted" />
            <view class="sb-row__body">
              <text class="sb-row__title">{{ rightName }} 退赛</text>
              <text class="sb-row__desc">本场立即结束并进入结算</text>
            </view>
            <text class="sb-row__arrow">→</text>
          </view>

          <view
            v-if="state.canSwapCourt"
            class="sb-row"
            hover-class="sb-row--pressed"
            @tap="swapCourtPlayers('left')"
          >
            <UiIcon name="refresh" :size="16" tone="muted" />
            <view class="sb-row__body">
              <text class="sb-row__title">交换左方站位</text>
              <text class="sb-row__desc">纠正发球次序与左右半区</text>
            </view>
            <text class="sb-row__arrow">→</text>
          </view>

          <view
            v-if="state.canSwapCourt"
            class="sb-row"
            hover-class="sb-row--pressed"
            @tap="swapCourtPlayers('right')"
          >
            <UiIcon name="refresh" :size="16" tone="muted" />
            <view class="sb-row__body">
              <text class="sb-row__title">交换右方站位</text>
              <text class="sb-row__desc">纠正发球次序与左右半区</text>
            </view>
            <text class="sb-row__arrow">→</text>
          </view>

          <view
            class="sb-row sb-row--danger"
            :class="{ 'is-disabled': state.isReadOnly }"
            hover-class="sb-row--pressed"
            @tap="askReset"
          >
            <UiIcon name="trash" :size="16" tone="alert" />
            <view class="sb-row__body">
              <text class="sb-row__title">重置比赛</text>
              <text class="sb-row__desc">清空比分与历史，不可恢复</text>
            </view>
            <text class="sb-row__arrow">→</text>
          </view>
        </scroll-view>
      </view>
    </view>

    <view v-if="rulesOpen" class="sb-veil" @tap="closeRules">
      <view class="sb-sheet" @tap.stop>
        <view class="sb-sheet__head">
          <view>
            <text class="sb-eyebrow">RULES / LIVE</text>
            <text class="sb-sheet__title display">临场规则</text>
          </view>
          <view class="sb-close" hover-class="sb-icon--pressed" @tap="closeRules">
            <UiIcon name="close" :size="14" tone="onBlock" />
          </view>
        </view>

        <scroll-view scroll-y class="sb-sheet__body">
          <view class="sb-field">
            <text class="sb-field__label">局制</text>
            <view class="sb-seg">
              <view
                v-for="option in bestOfOptions"
                :key="'bo-' + option.value"
                class="sb-seg__item"
                :class="{ 'is-on': state.rulesDraft.bestOf === option.value }"
                @tap="setBestOf(option.value)"
              >
                <text class="sb-seg__label">{{ option.label }}</text>
              </view>
            </view>
          </view>

          <view class="sb-field sb-field--row">
            <text class="sb-field__label">每局分数</text>
            <view class="sb-stepper">
              <view class="sb-step" hover-class="sb-step--pressed" @tap="adjustPoints(-1)">−</view>
              <text class="sb-step__value num">{{ state.rulesDraft.pointsToWin }}</text>
              <view class="sb-step" hover-class="sb-step--pressed" @tap="adjustPoints(1)">+</view>
            </view>
          </view>

          <view class="sb-field sb-field--row">
            <view class="sb-field__body">
              <text class="sb-field__label">追分</text>
              <text class="sb-field__hint">20:20 后需领先 2 分，或先到封顶分</text>
            </view>
            <view
              class="sb-switch"
              :class="{ 'is-on': state.rulesDraft.enableDeuce }"
              @tap="toggleDeuce"
            >
              <view class="sb-switch__dot" />
            </view>
          </view>

          <view v-if="state.rulesDraft.enableDeuce" class="sb-field sb-field--row">
            <text class="sb-field__label">封顶分</text>
            <view class="sb-stepper">
              <view class="sb-step" hover-class="sb-step--pressed" @tap="adjustCap(-1)">−</view>
              <text class="sb-step__value num">{{ state.rulesDraft.capPoint }}</text>
              <view class="sb-step" hover-class="sb-step--pressed" @tap="adjustCap(1)">+</view>
            </view>
          </view>

          <text v-if="state.rulesLockReason" class="sb-note">{{ state.rulesLockReason }}</text>
        </scroll-view>

        <view class="sb-sheet__foot">
          <view class="sb-sheet__action">
            <UiButton variant="paper" block @tap="closeRules">取消</UiButton>
          </view>
          <view class="sb-sheet__action">
            <UiButton variant="accent" block :disabled="!state.canJudge" @tap="saveRules">保存</UiButton>
          </view>
        </view>
      </view>
    </view>

    <view v-if="state.pendingDecision === 'game-end'" class="sb-veil sb-veil--center">
      <view class="sb-decision">
        <text class="sb-eyebrow">GAME {{ state.currentGameNo }} / FINAL</text>
        <text class="sb-decision__title display">第 {{ state.currentGameNo }} 局结束</text>
        <view class="sb-decision__score">
          <text class="sb-decision__team">{{ leftName }}</text>
          <text class="sb-decision__num num">{{ state.leftScore }} : {{ state.rightScore }}</text>
          <text class="sb-decision__team">{{ rightName }}</text>
        </view>
        <text class="sb-decision__desc">大比分 {{ state.leftGameWins }} : {{ state.rightGameWins }}</text>
        <UiButton variant="accent" size="lg" block @tap="resolveGameEnd">换边继续</UiButton>
      </view>
    </view>

    <view v-if="state.pendingDecision === 'final-game-side-switch'" class="sb-veil sb-veil--center">
      <view class="sb-decision">
        <text class="sb-eyebrow">FINAL GAME / SWITCH</text>
        <text class="sb-decision__title display">是否交换场地？</text>
        <text class="sb-decision__desc">
          第 {{ state.currentGameNo }} 局达到 {{ state.finalGameSideSwitchThreshold }} 分，按规则可技术换边。
        </text>
        <view class="sb-decision__actions">
          <view class="sb-decision__action">
            <UiButton variant="paper" block @tap="resolveFinalSwitch(false)">不换边继续</UiButton>
          </view>
          <view class="sb-decision__action">
            <UiButton variant="accent" block @tap="resolveFinalSwitch(true)">换边</UiButton>
          </view>
        </view>
      </view>
    </view>

    <view v-if="isPlacement" class="sb-veil sb-veil--center">
      <view class="sb-sheet sb-sheet--placement" @tap.stop>
        <view class="sb-sheet__head">
          <view>
            <text class="sb-eyebrow">COURT / SETUP</text>
            <text class="sb-sheet__title display">{{ placementTitle }}</text>
          </view>
        </view>

        <scroll-view scroll-y class="sb-sheet__body">
          <text class="sb-note">{{ placementTip }}</text>

          <view v-if="!isNextPlacement" class="sb-field sb-field--row">
            <text class="sb-field__label">先发球</text>
            <view class="sb-pick-row">
              <view
                class="sb-pick"
                :class="{ 'is-on': state.courtPlacementDraft.serveSide === 'left' }"
                @tap="setServeSide('left')"
              >
                <text class="sb-pick__text">{{ placementLeftTeam }}</text>
              </view>
              <view
                class="sb-pick"
                :class="{ 'is-on': state.courtPlacementDraft.serveSide === 'right' }"
                @tap="setServeSide('right')"
              >
                <text class="sb-pick__text">{{ placementRightTeam }}</text>
              </view>
            </view>
          </view>

          <view class="sb-court-mini">
            <view class="sb-court-mini__half">
              <view class="sb-court-mini__head">
                <text class="sb-court-mini__team">{{ placementLeftTeam }}</text>
                <view class="sb-mini-swap" hover-class="sb-mini-swap--pressed" @tap="toggleAnchor('left')">
                  <text>交换站位</text>
                </view>
              </view>
              <view
                v-for="slot in placementSlots('left')"
                :key="'pl-l-' + slot.court"
                class="sb-mini-slot"
                :class="slotClass(slot)"
              >
                <text class="sb-mini-slot__court">{{ slot.label }}</text>
                <text class="sb-mini-slot__player display-dynamic">{{ slot.player || '—' }}</text>
                <text class="sb-mini-slot__role">{{ roleText(slot) }}</text>
              </view>
            </view>

            <view class="sb-court-mini__net" />

            <view class="sb-court-mini__half sb-court-mini__half--right">
              <view class="sb-court-mini__head">
                <text class="sb-court-mini__team">{{ placementRightTeam }}</text>
                <view class="sb-mini-swap" hover-class="sb-mini-swap--pressed" @tap="toggleAnchor('right')">
                  <text>交换站位</text>
                </view>
              </view>
              <view
                v-for="slot in placementSlots('right')"
                :key="'pl-r-' + slot.court"
                class="sb-mini-slot"
                :class="slotClass(slot)"
              >
                <text class="sb-mini-slot__court">{{ slot.label }}</text>
                <text class="sb-mini-slot__player display-dynamic">{{ slot.player || '—' }}</text>
                <text class="sb-mini-slot__role">{{ roleText(slot) }}</text>
              </view>
            </view>
          </view>

          <text class="sb-note">发球方偶数分在右发球区发球；接发球员站在斜对角。</text>
        </scroll-view>

        <view class="sb-sheet__foot">
          <view class="sb-sheet__action">
            <UiButton variant="paper" block @tap="swapPlacementCourt">⇄ 交换场地</UiButton>
          </view>
          <view class="sb-sheet__action">
            <UiButton variant="accent" block :disabled="!canConfirmPlacement" @tap="confirmPlacement">
              确认站位
            </UiButton>
          </view>
        </view>
      </view>
    </view>

    <view v-if="state.pendingConfirmation" class="sb-veil sb-veil--center">
      <view class="sb-decision">
        <text class="sb-eyebrow">CONFIRM / ACTION</text>
        <text class="sb-decision__title display">{{ confirmTitle }}</text>
        <text class="sb-decision__desc">{{ confirmDesc }}</text>
        <view class="sb-decision__actions">
          <view class="sb-decision__action">
            <UiButton variant="paper" block @tap="cancelConfirm">取消</UiButton>
          </view>
          <view class="sb-decision__action">
            <UiButton variant="accent" block @tap="confirmAction">确认</UiButton>
          </view>
        </view>
      </view>
    </view>

    <view v-if="state.isLocked" class="sb-veil sb-veil--center">
      <view class="sb-settlement">
        <text class="sb-eyebrow">MATCH / SETTLED</text>
        <text class="sb-settlement__title display">{{ settlementTitle }}</text>
        <view class="sb-settlement__teams">
          <text class="sb-settlement__winner display-dynamic">{{ state.settlement.winnerTeamName }}</text>
          <text class="sb-settlement__vs">胜</text>
          <text class="sb-settlement__loser">{{ state.settlement.loserTeamName }}</text>
        </view>
        <text class="sb-settlement__score num">{{ settlementScore }}</text>
        <text class="sb-settlement__meta">总用时 {{ state.matchDuration }}</text>
        <UiButton
          v-if="state.settlement.canSync"
          variant="accent"
          size="lg"
          block
          :loading="state.isSyncingSettlement"
          @tap="syncSettlement"
        >
          同步结算
        </UiButton>
        <text v-else class="sb-note">只读状态，无法同步结算。</text>
      </view>
    </view>

    <view v-if="lockVisible" class="sb-veil sb-veil--center">
      <view class="sb-decision">
        <text class="sb-eyebrow">REFEREE / LOCK</text>
        <text class="sb-decision__title display">{{ lockTitle }}</text>
        <text class="sb-decision__desc">{{ state.lockReason || '执裁权状态异常，请重试或返回。' }}</text>
        <view class="sb-decision__actions">
          <view class="sb-decision__action">
            <UiButton variant="paper" block @tap="backFromLock">返回</UiButton>
          </view>
          <view class="sb-decision__action">
            <UiButton
              variant="accent"
              block
              :disabled="state.retryDisabled"
              :loading="state.retrying"
              @tap="retryLock"
            >
              重试获取
            </UiButton>
          </view>
        </view>
      </view>
    </view>
  </ScoreShell>
</template>

<script setup>
import { computed, onUnmounted, reactive, ref } from 'vue'
import { onBackPress, onLoad, onShow, onUnload } from '@dcloudio/uni-app'
import ScoreShell from '@/components/layout/ScoreShell.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useBadmintonScoreboardController } from '@/features/badminton-scoreboard/controller'
import { useDemoScoreboardController } from '@/pages/dev/mock-scoreboard'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { MOCK_ENABLED } from '@/utils/demo'
import { useTheme } from '@/store/theme'
import { deriveCourtView } from './court-position'

const controller = MOCK_ENABLED
  ? useDemoScoreboardController()
  : useBadmintonScoreboardController()
const state = reactive(controller.state)
const { openThemeSheet } = useTheme()

const moreOpen = ref(false)
const rulesOpen = ref(false)

const bestOfOptions = [
  { value: 1, label: '一局' },
  { value: 3, label: '三局' },
  { value: 5, label: '五局' },
]

const leftName = computed(() => state.leftTeam || '左方')
const rightName = computed(() => state.rightTeam || '右方')

const gamesTotal = computed(() => {
  const bestOf = Number(state.matchRules?.bestOf || 3)
  return [1, 3, 5].includes(bestOf) ? bestOf : 3
})

const ruleShort = computed(() => `${state.matchRules?.pointsToWin || 21} 分制`)

const ruleText = computed(() => {
  const rules = state.matchRules || {}
  const bestOf = Number(rules.bestOf || 3)
  const bestLabel = bestOf === 1 ? '一局定胜负' : bestOf === 5 ? '五局三胜' : '三局两胜'
  const deuce = rules.enableDeuce ? `追分至 ${rules.capPoint}` : '无追分'
  return `${bestLabel} · ${rules.pointsToWin || 21} 分 · ${deuce}`
})

const leftSub = computed(() => (
  state.isDoublesCourt && state.leftCourtMembers.length
    ? state.leftCourtMembers.join(' / ')
    : 'LEFT SIDE'
))
const rightSub = computed(() => (
  state.isDoublesCourt && state.rightCourtMembers.length
    ? state.rightCourtMembers.join(' / ')
    : 'RIGHT SIDE'
))

const authLabel = computed(() => {
  if (state.canJudge) return '本机执裁'
  if (state.isReadOnly) return '只读'
  if (state.lockStatus === 'pending') return '获取执裁权'
  return '未执裁'
})

const canUndo = computed(() => state.canJudge && Array.isArray(state.historyStack) && state.historyStack.length > 0)

const isPlacement = computed(() => (
  state.pendingDecision === 'court-placement' || state.pendingDecision === 'next-game-court-placement'
))
const isNextPlacement = computed(() => state.pendingDecision === 'next-game-court-placement')

const placementTitle = computed(() => (
  isNextPlacement.value ? `第 ${state.currentGameNo} 局开局站位` : '双打开局站位'
))

const placementTip = computed(() => {
  if (isNextPlacement.value) {
    const servingTeam = state.serveSide === 'right' ? rightName.value : leftName.value
    return `上局胜方 ${servingTeam} 先发球；不调整直接确认即延续上局相对站位。`
  }
  return '按挑边结果选择先发球方与左右场地归属，再确认双方站位。'
})

const placementLeftTeam = computed(() => (
  state.courtPlacementDraft.courtSwapped ? rightName.value : leftName.value
))
const placementRightTeam = computed(() => (
  state.courtPlacementDraft.courtSwapped ? leftName.value : rightName.value
))
const placementLeftMembers = computed(() => (
  state.courtPlacementDraft.courtSwapped ? state.rightCourtMembers : state.leftCourtMembers
))
const placementRightMembers = computed(() => (
  state.courtPlacementDraft.courtSwapped ? state.leftCourtMembers : state.rightCourtMembers
))

const placementCourtView = computed(() => deriveCourtView({
  mode: 'doubles',
  placed: true,
  leftMembers: placementLeftMembers.value,
  rightMembers: placementRightMembers.value,
  leftAnchor: state.courtPlacementDraft.leftAnchor,
  rightAnchor: state.courtPlacementDraft.rightAnchor,
  serveSide: state.courtPlacementDraft.serveSide,
  leftScore: 0,
  rightScore: 0,
  leftTeamName: placementLeftTeam.value,
  rightTeamName: placementRightTeam.value,
}))

const canConfirmPlacement = computed(() => (
  isNextPlacement.value || state.courtPlacementDraft.serveSide !== ''
))

const placementRolesVisible = computed(() => (
  isNextPlacement.value || state.courtPlacementDraft.serveSide !== ''
))

const confirmTitle = computed(() => {
  if (state.pendingConfirmation === 'retire') {
    return `${state.pendingRetireSide === 'right' ? rightName.value : leftName.value} 退赛？`
  }
  if (state.pendingConfirmation === 'leave') return '退出记分板？'
  return '重置当前比赛？'
})

const confirmDesc = computed(() => {
  if (state.pendingConfirmation === 'retire') {
    return '退赛后本场立即结束，胜方判给对手，并进入结算。'
  }
  if (state.pendingConfirmation === 'leave') {
    return '比分与事件会先保存，下次进入可继续执裁。'
  }
  return '将清空比分、局分与历史记录，且不可恢复。'
})

const settlementTitle = computed(() => {
  if (state.retiredSide) {
    return `${state.retiredSide === 'right' ? rightName.value : leftName.value} 已退赛`
  }
  return '比赛结束'
})

const settlementScore = computed(() => {
  const settlement = state.settlement
  if (!settlement.winnerSide) {
    return `${settlement.leftGameWins} : ${settlement.rightGameWins}`
  }
  return settlement.winnerSide === 'right'
    ? `${settlement.rightGameWins} : ${settlement.leftGameWins}`
    : `${settlement.leftGameWins} : ${settlement.rightGameWins}`
})

const lockVisible = computed(() => (
  state.entryDenied || state.lockStatus === 'denied' || state.lockStatus === 'lost'
))

const lockTitle = computed(() => {
  if (state.lockStatus === 'lost') return '执裁权已失效'
  return '无法进入执裁'
})

function placementSlots(side) {
  const halves = placementCourtView.value.halves
  if (!halves || !halves[side]) return []
  return halves[side].slots
}

function slotClass(slot) {
  if (!placementRolesVisible.value) return {}
  return {
    'is-server': slot.role === 'server',
    'is-receiver': slot.role === 'receiver',
  }
}

function roleText(slot) {
  if (!placementRolesVisible.value) return ''
  if (slot.role === 'server') return '发球'
  if (slot.role === 'receiver') return '接发'
  if (slot.role === 'partner') return '同伴'
  return ''
}

function addPoint(side) {
  if (!state.canJudge) return
  controller.actions.scorePoint(side)
}

function undo() {
  if (!canUndo.value) return
  controller.actions.undo()
}

function switchSides() {
  if (!state.canJudge) return
  controller.actions.switchSides()
}

function toggleMuted() {
  controller.actions.toggleMuted()
}

function openRules() {
  if (!state.canJudge || state.rulesLocked) return
  moreOpen.value = false
  controller.actions.resetRulesDraft()
  rulesOpen.value = true
}

function closeRules() {
  rulesOpen.value = false
}

function saveRules() {
  const result = controller.actions.saveRules()
  if (result?.ok) {
    rulesOpen.value = false
    showUiToast('规则已保存')
    return
  }
  showUiToast(result?.reason || '保存失败')
}

function setBestOf(value) {
  controller.actions.setRulesBestOf(value)
}

function adjustPoints(delta) {
  controller.actions.setRulesPoints(Number(state.rulesDraft.pointsToWin) + delta)
}

function adjustCap(delta) {
  controller.actions.setRulesCap(Number(state.rulesDraft.capPoint) + delta)
}

function toggleDeuce() {
  controller.actions.setRulesEnableDeuce(!state.rulesDraft.enableDeuce)
}

function askRetire(side) {
  if (!state.canJudge) return
  moreOpen.value = false
  controller.actions.requestRetire(side)
}

function askReset() {
  if (state.isReadOnly) return
  moreOpen.value = false
  controller.actions.requestReset()
}

function cancelConfirm() {
  controller.actions.cancelPendingConfirmation()
}

function confirmAction() {
  controller.actions.confirmPendingConfirmation()
}

function resolveGameEnd() {
  controller.actions.resolveGameEnd()
}

function resolveFinalSwitch(shouldSwitch) {
  controller.actions.resolveFinalGameSideSwitch(shouldSwitch)
}

function setServeSide(side) {
  controller.actions.setPlacementServeSide(side)
}

function toggleAnchor(side) {
  controller.actions.togglePlacementAnchor(side)
}

function swapPlacementCourt() {
  controller.actions.swapPlacementCourt()
}

function confirmPlacement() {
  controller.actions.confirmPlacement()
}

function swapCourtPlayers(side) {
  moreOpen.value = false
  controller.actions.swapCourtPlayers(side)
}

function syncSettlement() {
  controller.actions.syncAndBack()
}

function retryLock() {
  controller.actions.retryLock()
}

function backFromLock() {
  controller.actions.backFromLock()
}

function goBack() {
  if (moreOpen.value) {
    moreOpen.value = false
    return
  }
  if (rulesOpen.value) {
    rulesOpen.value = false
    return
  }
  const intercepted = controller.onBackPress()
  if (!intercepted) navigateBackOrHome()
}

onLoad((options = {}) => {
  controller.onLoad(options)
})

onShow(() => {
  controller.onShow()
})

onBackPress(() => {
  if (moreOpen.value) {
    moreOpen.value = false
    return true
  }
  if (rulesOpen.value) {
    rulesOpen.value = false
    return true
  }
  return controller.onBackPress()
})

onUnload(() => {
  controller.onUnload()
})

onUnmounted(() => {
  controller.onUnmounted()
})
</script>

<style scoped>
.sb {
  position: relative;
  display: flex;
  flex-direction: column;
  height: 100vh;
  overflow: hidden;
  background: var(--block);
  color: var(--on-block);
  user-select: none;
}

/* ---------- top ---------- */

.sb-top {
  position: relative;
  z-index: 5;
  display: flex;
  height: 44px;
  flex: 0 0 44px;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 14px 0 calc(14px + env(safe-area-inset-left));
  padding-right: calc(120px + env(safe-area-inset-right));
  background: var(--block-2);
}

.sb-top__left {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 8px;
}

.sb-back {
  display: flex;
  width: 30px;
  height: 30px;
  flex: 0 0 auto;
  align-items: center;
  justify-content: center;
  background: rgba(247, 247, 239, 0.1);
  color: var(--on-block);
}

.sb-event {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 7px;
}

.sb-event__dot {
  width: 6px;
  height: 6px;
  flex: 0 0 auto;
  background: var(--alert);
}

.sb-event__dot.is-off {
  background: var(--on-block-muted);
}

.sb-event__name {
  overflow: hidden;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 10px;
  letter-spacing: 0.14em;
  color: var(--on-block-muted);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.sb-game {
  display: flex;
  align-items: baseline;
  gap: 4px;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 10px;
  letter-spacing: 0.12em;
  color: var(--on-block-muted);
  white-space: nowrap;
}

.sb-game__no {
  font-size: 17px;
  color: var(--accent);
}

.sb-tools {
  display: flex;
  align-items: center;
  gap: 8px;
}

.sb-auth {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 9px;
  font-weight: 700;
  letter-spacing: 0.08em;
  color: var(--on-block-muted);
  white-space: nowrap;
}

.sb-auth::before {
  content: "";
  width: 5px;
  height: 5px;
  background: var(--accent);
}

.sb-auth.is-off::before {
  background: var(--on-block-muted);
}

.sb-icon {
  display: flex;
  width: 30px;
  height: 30px;
  align-items: center;
  justify-content: center;
  background: rgba(247, 247, 239, 0.1);
  color: var(--on-block);
}

.sb-icon--pressed {
  background: var(--accent);
  color: var(--accent-ink);
}

/* ---------- court ---------- */

.sb-court {
  position: relative;
  display: flex;
  min-height: 0;
  flex: 1;
}

.sb-court__grid {
  position: absolute;
  z-index: 1;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  background-image:
    linear-gradient(to right, rgba(247, 247, 239, 0.035) 1px, transparent 1px),
    linear-gradient(to bottom, rgba(247, 247, 239, 0.035) 1px, transparent 1px);
  background-size: 88px 88px;
  pointer-events: none;
}

.team {
  position: relative;
  z-index: 2;
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  justify-content: center;
  padding: 8px 5vw;
}

.team--a {
  align-items: flex-end;
  text-align: right;
}

.team--b {
  align-items: flex-start;
  color: var(--accent-ink);
}

.team__bg {
  position: absolute;
  z-index: 0;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  background: var(--accent);
  clip-path: polygon(7% 0, 100% 0, 100% 100%, 0 100%);
}

.team--b .team__serve,
.team--b .team__name,
.team--b .team__sub,
.team--b .team__score,
.team--b .team__sets {
  position: relative;
  z-index: 1;
}

.team__serve {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 3px;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 9px;
  letter-spacing: 0.16em;
  color: var(--on-block-muted);
  opacity: 0;
}

.team--b .team__serve {
  flex-direction: row-reverse;
  color: var(--accent-ink);
  opacity: 0;
}

.team__serve.is-on {
  opacity: 0.86;
}

.team__serve-arrow {
  width: 0;
  height: 0;
  border-top: 4px solid transparent;
  border-bottom: 4px solid transparent;
  border-left: 7px solid var(--accent);
}

.team--b .team__serve-arrow {
  border-right: 7px solid var(--accent-ink);
  border-left: 0;
}

.team__name {
  display: block;
  max-width: 100%;
  overflow: hidden;
  font-size: 6.4vh;
  line-height: 1.05;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.team__sub {
  display: block;
  margin-top: 2px;
  overflow: hidden;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 9px;
  letter-spacing: 0.16em;
  color: var(--on-block-muted);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.team--b .team__sub {
  color: rgba(11, 11, 12, 0.58);
}

.team__score {
  display: block;
  margin-top: 2px;
  font-size: 24vh;
  line-height: 0.78;
  letter-spacing: -0.01em;
}

.team--b .team__score {
  color: var(--accent-ink);
}

.team__sets {
  display: flex;
  align-items: center;
  gap: 5px;
  margin-top: 6px;
}

.team__sets-label {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 9px;
  letter-spacing: 0.1em;
  color: var(--on-block-muted);
}

.team--b .team__sets-label {
  color: rgba(11, 11, 12, 0.58);
}

.team__set {
  width: 16px;
  height: 6px;
  background: rgba(247, 247, 239, 0.18);
}

.team__set.is-won {
  background: var(--accent);
}

.team--b .team__set {
  background: rgba(11, 11, 12, 0.2);
}

.team--b .team__set.is-won {
  background: var(--accent-ink);
}

.sb-court__tag-row {
  position: absolute;
  z-index: 4;
  top: 8px;
  right: 0;
  left: 0;
  display: flex;
  justify-content: center;
  pointer-events: none;
}

.sb-game-tag {
  padding: 4px 12px;
  background: var(--block);
  color: var(--accent);
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 9px;
  letter-spacing: 0.14em;
  white-space: nowrap;
}

.sb-games {
  position: absolute;
  z-index: 4;
  right: 0;
  bottom: 6px;
  left: 0;
  display: flex;
  justify-content: center;
  gap: 6px;
  pointer-events: none;
}

.sb-games__item {
  display: flex;
  align-items: baseline;
  gap: 4px;
  padding: 2px 7px;
  background: rgba(11, 11, 12, 0.5);
  color: var(--on-block-muted);
}

.sb-games__no {
  font-size: 8px;
}

.sb-games__score {
  font-size: 11px;
  color: var(--on-block);
}

/* ---------- controls ---------- */

.sb-controls {
  position: relative;
  z-index: 6;
  display: flex;
  height: 84px;
  flex: 0 0 84px;
  align-items: stretch;
  background: var(--block);
  padding-bottom: env(safe-area-inset-bottom);
}

.score-btn {
  display: flex;
  min-width: 0;
  flex: 1;
  align-items: center;
  justify-content: center;
  gap: 12px;
  padding: 0 14px;
}

.score-btn--a {
  background: var(--accent);
  color: var(--accent-ink);
}

.score-btn--b {
  background: var(--card);
  color: var(--text);
}

.score-btn--pressed {
  opacity: 0.86;
}

.score-btn.is-disabled {
  opacity: 0.38;
}

.score-btn__plus {
  font-size: 38px;
  line-height: 1;
}

.score-btn__body {
  display: flex;
  min-width: 0;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
}

.score-btn--a .score-btn__body {
  align-items: flex-start;
}

.score-btn__name {
  display: block;
  max-width: 22vw;
  overflow: hidden;
  font-size: 17px;
  line-height: 1.1;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.score-btn__hint {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  letter-spacing: 0.16em;
  opacity: 0.58;
}

.sb-ctrl-group {
  display: flex;
  flex: 0 0 auto;
  background: var(--block);
}

.sb-ctrl {
  display: flex;
  width: 62px;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 3px;
  color: var(--on-block-muted);
}

.sb-ctrl--pressed {
  background: var(--block-2);
  color: var(--accent);
}

.sb-ctrl.is-disabled {
  opacity: 0.34;
}

.sb-ctrl__label {
  font-size: 9px;
  font-weight: 700;
  letter-spacing: 0.05em;
}

.sb-readonly {
  position: absolute;
  z-index: 7;
  right: 0;
  bottom: 84px;
  left: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 4px 10px;
  background: var(--alert);
  color: var(--alert-ink);
  font-size: 9px;
  font-weight: 700;
  letter-spacing: 0.06em;
}

/* ---------- rotate hint ---------- */

.sb-rotate {
  display: none;
}

/* ---------- overlays ---------- */

.sb-veil {
  position: fixed;
  z-index: 400;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 12px;
  background: rgba(11, 11, 12, 0.88);
}

.sb-sheet {
  display: flex;
  width: 100%;
  max-width: 520px;
  max-height: calc(100vh - 24px);
  flex-direction: column;
  background: var(--block-2);
  color: var(--on-block);
}

.sb-sheet--placement {
  max-width: 560px;
}

.sb-sheet__head {
  display: flex;
  flex: 0 0 auto;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  background: var(--block);
}

.sb-eyebrow {
  display: block;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  letter-spacing: 0.2em;
  color: var(--accent);
}

.sb-sheet__title {
  display: block;
  margin-top: 2px;
  font-size: 22px;
  line-height: 1.05;
  color: var(--on-block);
}

.sb-close {
  display: flex;
  width: 28px;
  height: 28px;
  flex: 0 0 auto;
  align-items: center;
  justify-content: center;
  background: rgba(247, 247, 239, 0.12);
  color: var(--on-block);
}

.sb-sheet__body {
  min-height: 0;
  max-height: 58vh;
  flex: 1;
  padding: 12px 14px;
}

.sb-sheet__foot {
  display: flex;
  flex: 0 0 auto;
  gap: 8px;
  padding: 10px 14px 14px;
}

.sb-sheet__action {
  flex: 1;
}

.sb-row {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 52px;
  padding: 8px 10px;
  background: var(--block);
  color: var(--on-block);
}

.sb-row + .sb-row {
  margin-top: 6px;
}

.sb-row--pressed {
  opacity: 0.82;
}

.sb-row.is-disabled {
  opacity: 0.38;
}

.sb-row--danger {
  color: var(--on-block);
}

.sb-row__body {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 2px;
}

.sb-row__title {
  font-size: 13px;
  font-weight: 700;
}

.sb-row__desc {
  font-size: 9px;
  line-height: 1.5;
  color: var(--on-block-muted);
}

.sb-row__arrow {
  font-family: var(--font-num);
  font-style: italic;
  font-size: 15px;
  color: var(--on-block-muted);
}

.sb-field {
  padding: 8px 0;
}

.sb-field + .sb-field {
  border-top: 1px solid rgba(247, 247, 239, 0.1);
}

.sb-field--row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.sb-field__body {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 2px;
}

.sb-field__label {
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.04em;
  color: var(--on-block);
}

.sb-field__hint {
  font-size: 9px;
  line-height: 1.5;
  color: var(--on-block-muted);
}

.sb-seg {
  display: flex;
  gap: 4px;
  margin-top: 6px;
}

.sb-seg__item {
  display: flex;
  min-height: 34px;
  flex: 1;
  align-items: center;
  justify-content: center;
  background: rgba(247, 247, 239, 0.1);
  color: var(--on-block-muted);
}

.sb-seg__item.is-on {
  background: var(--accent);
  color: var(--accent-ink);
}

.sb-seg__label {
  font-size: 11px;
  font-weight: 700;
}

.sb-stepper {
  display: flex;
  align-items: center;
  gap: 2px;
  background: rgba(247, 247, 239, 0.1);
}

.sb-step {
  display: flex;
  width: 34px;
  height: 32px;
  align-items: center;
  justify-content: center;
  color: var(--on-block);
  font-size: 16px;
}

.sb-step--pressed {
  background: var(--accent);
  color: var(--accent-ink);
}

.sb-step__value {
  min-width: 40px;
  font-size: 18px;
  text-align: center;
  color: var(--on-block);
}

.sb-switch {
  position: relative;
  width: 44px;
  height: 24px;
  flex: 0 0 auto;
  background: rgba(247, 247, 239, 0.18);
}

.sb-switch.is-on {
  background: var(--accent);
}

.sb-switch__dot {
  position: absolute;
  top: 3px;
  left: 3px;
  width: 18px;
  height: 18px;
  background: var(--block);
}

.sb-switch.is-on .sb-switch__dot {
  left: 23px;
  background: var(--accent-ink);
}

.sb-note {
  display: block;
  margin-top: 8px;
  font-size: 9px;
  line-height: 1.6;
  color: var(--on-block-muted);
}

.sb-pick-row {
  display: flex;
  gap: 6px;
}

.sb-pick {
  display: flex;
  min-height: 32px;
  align-items: center;
  padding: 0 10px;
  background: rgba(247, 247, 239, 0.1);
  color: var(--on-block-muted);
}

.sb-pick.is-on {
  background: var(--accent);
  color: var(--accent-ink);
}

.sb-pick__text {
  max-width: 26vw;
  overflow: hidden;
  font-size: 11px;
  font-weight: 700;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.sb-court-mini {
  display: flex;
  gap: 0;
  margin-top: 10px;
  background: rgba(247, 247, 239, 0.06);
}

.sb-court-mini__half {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 4px;
  padding: 6px;
}

.sb-court-mini__half--right {
  align-items: flex-end;
}

.sb-court-mini__net {
  width: 2px;
  flex: 0 0 2px;
  background: rgba(247, 247, 239, 0.28);
}

.sb-court-mini__head {
  display: flex;
  width: 100%;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.sb-court-mini__team {
  overflow: hidden;
  font-size: 10px;
  font-weight: 700;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.sb-mini-swap {
  padding: 2px 6px;
  background: rgba(247, 247, 239, 0.1);
  color: var(--on-block-muted);
  font-size: 8px;
  font-weight: 700;
  white-space: nowrap;
}

.sb-mini-swap--pressed {
  background: var(--accent);
  color: var(--accent-ink);
}

.sb-mini-slot {
  display: flex;
  width: 100%;
  align-items: center;
  gap: 6px;
  padding: 5px 7px;
  background: rgba(247, 247, 239, 0.08);
}

.sb-mini-slot.is-server {
  background: var(--accent);
  color: var(--accent-ink);
}

.sb-mini-slot.is-receiver {
  background: rgba(247, 247, 239, 0.2);
}

.sb-mini-slot__court {
  flex: 0 0 auto;
  font-size: 8px;
  letter-spacing: 0.04em;
  opacity: 0.7;
}

.sb-mini-slot__player {
  min-width: 0;
  flex: 1;
  overflow: hidden;
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.sb-mini-slot__role {
  flex: 0 0 auto;
  font-size: 8px;
  font-weight: 700;
  opacity: 0.8;
}

/* ---------- decisions ---------- */

.sb-veil--center {
  padding: 14px;
}

.sb-decision {
  width: 100%;
  max-width: 380px;
  padding: 16px;
  background: var(--block-2);
  color: var(--on-block);
}

.sb-decision__title {
  display: block;
  margin-top: 4px;
  font-size: 26px;
  line-height: 1.1;
  color: var(--on-block);
}

.sb-decision__desc {
  display: block;
  margin-top: 8px;
  font-size: 10px;
  line-height: 1.6;
  color: var(--on-block-muted);
}

.sb-decision__score {
  display: flex;
  align-items: baseline;
  justify-content: center;
  gap: 10px;
  margin: 12px 0 10px;
}

.sb-decision__team {
  max-width: 30%;
  overflow: hidden;
  font-size: 11px;
  color: var(--on-block-muted);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.sb-decision__num {
  font-size: 40px;
  line-height: 0.9;
  color: var(--accent);
}

.sb-decision__actions {
  display: flex;
  gap: 8px;
  margin-top: 14px;
}

.sb-decision__action {
  flex: 1;
}

/* ---------- settlement ---------- */

.sb-settlement {
  width: 100%;
  max-width: 400px;
  padding: 16px;
  background: var(--block-2);
  color: var(--on-block);
}

.sb-settlement__title {
  display: block;
  margin-top: 4px;
  font-size: 26px;
  line-height: 1.1;
  color: var(--on-block);
}

.sb-settlement__teams {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-top: 12px;
}

.sb-settlement__winner {
  font-size: 22px;
  color: var(--accent);
}

.sb-settlement__vs {
  font-size: 10px;
  color: var(--on-block-muted);
}

.sb-settlement__loser {
  font-size: 13px;
  color: var(--on-block-muted);
}

.sb-settlement__score {
  display: block;
  margin-top: 6px;
  font-size: 44px;
  line-height: 0.9;
  color: var(--on-block);
}

.sb-settlement__meta {
  display: block;
  margin: 6px 0 14px;
  font-size: 9px;
  letter-spacing: 0.06em;
  color: var(--on-block-muted);
}

/* ---------- rotate hint ---------- */

/* #ifdef H5 */
@media (orientation: portrait) and (max-width: 700px) {
  .sb {
    display: none;
  }

  .sb-rotate {
    display: flex;
    height: 100vh;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 10px;
    padding: 24px;
    background: var(--block);
    color: var(--on-block);
    text-align: center;
    opacity: 0;
    animation: sb-hint-in 0.01s linear 0.5s forwards;
  }

  @keyframes sb-hint-in {
    to {
      opacity: 1;
    }
  }

  .sb-rotate__mark {
    width: 26px;
    height: 40px;
    border: 3px solid var(--accent);
    transform: rotate(-90deg);
  }

  .sb-rotate__title {
    font-size: 22px;
    color: var(--on-block);
  }

  .sb-rotate__desc {
    font-size: 11px;
    line-height: 1.6;
    color: var(--on-block-muted);
  }
}
/* #endif */
</style>
