<template>
  <ScoreShell>
    <view class="rl">
      <view class="rl-top">
        <view class="rl-top__left">
          <view class="rl-back" hover-class="rl-icon--pressed" @tap="goBack">
            <UiIcon name="back" :size="16" tone="onBlock" />
          </view>
          <view class="rl-event">
            <view class="rl-event__dot" :class="{ 'is-off': state.readOnly || state.synced }" />
            <text class="rl-event__name">BADMINTON / 接力</text>
          </view>
        </view>

        <view class="rl-seg">
          <template v-if="state.loading">
            <text class="rl-seg__label">LOADING / 载入</text>
          </template>
          <template v-else-if="state.error">
            <text class="rl-seg__label">ERROR / 异常</text>
          </template>
          <template v-else-if="state.synced">
            <text class="rl-seg__label">FINAL / 已结束</text>
          </template>
          <template v-else-if="!lineupReady">
            <text class="rl-seg__label">LINEUP / 待填</text>
          </template>
          <template v-else>
            <text class="rl-seg__label">第</text>
            <text class="rl-seg__no num">{{ state.currentSegmentNo }}</text>
            <text class="rl-seg__label">段 / {{ pad2(state.items.length) }} SEG</text>
          </template>
        </view>

        <view class="rl-tools">
          <text class="rl-auth" :class="{ 'is-off': state.readOnly || state.synced }">{{ authLabel }}</text>
          <view class="rl-icon" hover-class="rl-icon--pressed" @tap="openThemeSheet">
            <UiIcon name="theme" :size="15" tone="onBlock" />
          </view>
          <view class="rl-icon" hover-class="rl-icon--pressed" @tap="toggleMuted">
            <UiIcon :name="state.scoreMuted ? 'soundOff' : 'sound'" :size="15" tone="onBlock" />
          </view>
        </view>
      </view>

      <view v-if="state.loading" class="rl-state">
        <view class="rl-state__card">
          <UiSkeleton :lines="4" />
        </view>
      </view>

      <view v-else-if="state.error" class="rl-state">
        <UiError
          code="!"
          title="接力赛没有拿到"
          :description="errorText"
          action-text="重新加载"
          @action="reload"
        />
      </view>

      <view v-else-if="!lineupReady" class="rl-state">
        <view class="rl-gate">
          <text class="rl-eyebrow">LINEUP / REQUIRED</text>
          <text class="rl-gate__title display">先完成顺序名单</text>
          <text class="rl-gate__desc">双方每段需要 2 名出场队员，名单完整后才能记分。</text>
          <view class="rl-gate__actions">
            <UiButton variant="accent" @tap="openLineup">填写名单</UiButton>
            <UiButton variant="paper" @tap="reload">重新加载</UiButton>
          </view>
        </view>
      </view>

      <template v-else>
        <view class="rl-board">
          <view class="rl-grid" />

          <view class="rl-side rl-side--left">
            <text class="rl-side__tag">A SIDE / 左</text>
            <text class="rl-side__name display-dynamic">{{ visualTeams.left.name }}</text>
            <text class="rl-side__score num">{{ visualTeams.left.score }}</text>
            <text class="rl-side__sub">{{ state.synced ? '最终比分' : '距目标 ' + remainLeft + ' 分' }}</text>
            <view
              v-if="!state.synced"
              class="rl-side__plus"
              :class="{ 'is-disabled': !canAdd }"
              hover-class="rl-side__plus--pressed"
              @tap="addPoint('left')"
            >
              <text class="rl-side__plus-num num">+1</text>
            </view>
            <text v-if="lastScoredVisual === 'left' && !state.synced" class="rl-side__last">最近得分</text>
          </view>

          <view class="rl-center">
            <view v-if="state.synced" class="rl-final">
              <text class="rl-eyebrow">MATCH / FINAL</text>
              <text class="rl-final__title display">比赛结束</text>
              <text v-if="winnerName" class="rl-final__winner">胜方 · {{ winnerName }}</text>
              <text class="rl-final__score num">{{ state.leftScore }} : {{ state.rightScore }}</text>
              <text class="rl-final__note">比赛已结算，可在战报页完成签名与封存。</text>
            </view>

            <template v-else>
              <view class="rl-rail">
                <view
                  v-for="seg in rail"
                  :key="'seg-' + seg.no"
                  class="rl-seg-chip"
                  :class="'is-' + seg.state"
                >
                  <text class="rl-seg-chip__no num">{{ seg.code }}</text>
                  <text class="rl-seg-chip__score num">{{ seg.scoreText }}</text>
                </view>
              </view>

              <view class="rl-now">
                <view class="rl-now__head">
                  <text class="rl-now__title">
                    第 {{ segment.no }} 段 · 目标 {{ segment.target }} 分 · 每段 {{ state.baseScore }} 分
                  </text>
                  <text v-if="state.sidesSwapped" class="rl-now__swap">已换边</text>
                </view>

                <view class="rl-now__pairs">
                  <view class="rl-now__pair">
                    <text class="rl-now__team">{{ visualTeams.left.name }}</text>
                    <text class="rl-now__players display-dynamic">{{ segment.visualLeftPair }}</text>
                  </view>
                  <text class="rl-now__vs">VS</text>
                  <view class="rl-now__pair rl-now__pair--right">
                    <text class="rl-now__team">{{ visualTeams.right.name }}</text>
                    <text class="rl-now__players display-dynamic">{{ segment.visualRightPair }}</text>
                  </view>
                </view>

                <view class="rl-now__delta">
                  <text class="rl-now__delta-label">本段</text>
                  <text class="rl-now__delta-score num">
                    {{ segment.visualLeftDelta }} : {{ segment.visualRightDelta }}
                  </text>
                  <text class="rl-now__delta-target">总分目标 {{ state.targetScore }}</text>
                </view>
              </view>
            </template>
          </view>

          <view class="rl-side rl-side--right">
            <view class="rl-side__bg" />
            <text class="rl-side__tag">B SIDE / 右</text>
            <text class="rl-side__name display-dynamic">{{ visualTeams.right.name }}</text>
            <text class="rl-side__score num">{{ visualTeams.right.score }}</text>
            <text class="rl-side__sub">{{ state.synced ? '最终比分' : '距目标 ' + remainRight + ' 分' }}</text>
            <view
              v-if="!state.synced"
              class="rl-side__plus"
              :class="{ 'is-disabled': !canAdd }"
              hover-class="rl-side__plus--pressed"
              @tap="addPoint('right')"
            >
              <text class="rl-side__plus-num num">+1</text>
            </view>
            <text v-if="lastScoredVisual === 'right' && !state.synced" class="rl-side__last">最近得分</text>
          </view>
        </view>

        <view v-if="bannerText" class="rl-banner" :class="'rl-banner--' + bannerTone">
          <UiIcon v-if="state.readOnly" name="lock" :size="11" tone="onBlock" />
          <text>{{ bannerText }}</text>
        </view>
      </template>

      <view v-if="ready" class="rl-controls">
        <view
          class="rl-ctrl"
          :class="{ 'is-disabled': !canUndo }"
          hover-class="rl-ctrl--pressed"
          @tap="undo"
        >
          <UiIcon name="undo" :size="17" tone="onBlock" />
          <text class="rl-ctrl__label">撤销</text>
        </view>

        <view
          class="rl-ctrl"
          :class="{ 'is-disabled': state.readOnly || state.synced }"
          hover-class="rl-ctrl--pressed"
          @tap="openLineup"
        >
          <UiIcon name="edit" :size="17" tone="onBlock" />
          <text class="rl-ctrl__label">名单</text>
        </view>

        <view
          v-if="state.synced"
          class="rl-ctrl"
          hover-class="rl-ctrl--pressed"
          @tap="openRecord"
        >
          <UiIcon name="trophy" :size="17" tone="onBlock" />
          <text class="rl-ctrl__label">战报</text>
        </view>
        <view
          v-else
          class="rl-ctrl"
          :class="{ 'is-accent': state.matchEnded, 'is-disabled': state.syncing }"
          hover-class="rl-ctrl--pressed"
          @tap="requestSettle"
        >
          <UiIcon name="check" :size="17" tone="onBlock" />
          <text class="rl-ctrl__label">结算</text>
        </view>

        <view class="rl-ctrl" hover-class="rl-ctrl--pressed" @tap="moreOpen = true">
          <UiIcon name="more" :size="17" tone="onBlock" />
          <text class="rl-ctrl__label">更多</text>
        </view>
      </view>
    </view>

    <!-- #ifdef H5 -->
    <view class="rl-rotate">
      <view class="rl-rotate__mark" />
      <text class="rl-rotate__title display-dynamic">请横屏使用接力记分</text>
      <text class="rl-rotate__desc">横向握持设备，比分、分段与操作区会完整展开。</text>
    </view>
    <!-- #endif -->

    <view v-if="moreOpen" class="rl-veil" @tap="moreOpen = false">
      <view class="rl-sheet" @tap.stop>
        <view class="rl-sheet__head">
          <view>
            <text class="rl-eyebrow">MATCH / MENU</text>
            <text class="rl-sheet__title display">更多操作</text>
          </view>
          <view class="rl-close" hover-class="rl-icon--pressed" @tap="moreOpen = false">
            <UiIcon name="close" :size="14" tone="onBlock" />
          </view>
        </view>

        <view class="rl-sheet__body">
          <view
            class="rl-row"
            :class="{ 'is-disabled': state.readOnly || state.synced }"
            hover-class="rl-row--pressed"
            @tap="openLineup"
          >
            <UiIcon name="edit" :size="16" tone="muted" />
            <view class="rl-row__body">
              <text class="rl-row__title">顺序名单</text>
              <text class="rl-row__desc">调整双方每段的出场队员</text>
            </view>
            <text class="rl-row__arrow">→</text>
          </view>

          <view
            v-if="state.synced"
            class="rl-row"
            hover-class="rl-row--pressed"
            @tap="openRecord"
          >
            <UiIcon name="trophy" :size="16" tone="muted" />
            <view class="rl-row__body">
              <text class="rl-row__title">查看战报</text>
              <text class="rl-row__desc">打开接力赛记录与签名</text>
            </view>
            <text class="rl-row__arrow">→</text>
          </view>
          <view
            v-else
            class="rl-row"
            :class="{ 'is-disabled': !hasSettlementWinner || state.syncing }"
            hover-class="rl-row--pressed"
            @tap="requestSettle"
          >
            <UiIcon name="check" :size="16" tone="muted" />
            <view class="rl-row__body">
              <text class="rl-row__title">结算比赛</text>
              <text class="rl-row__desc">当前 {{ state.leftScore }} : {{ state.rightScore }}</text>
            </view>
            <text class="rl-row__arrow">→</text>
          </view>

          <view class="rl-row" hover-class="rl-row--pressed" @tap="toggleMuted">
            <UiIcon :name="state.scoreMuted ? 'soundOff' : 'sound'" :size="16" tone="muted" />
            <view class="rl-row__body">
              <text class="rl-row__title">比分语音</text>
              <text class="rl-row__desc">{{ state.scoreMuted ? '已关闭' : '已开启' }}</text>
            </view>
            <text class="rl-row__arrow">{{ state.scoreMuted ? 'OFF' : 'ON' }}</text>
          </view>
        </view>
      </view>
    </view>

    <view v-if="resumePending" class="rl-veil rl-veil--center">
      <view class="rl-decision">
        <text class="rl-eyebrow">MATCH / RESUME</text>
        <text class="rl-decision__title display">继续执裁？</text>
        <view class="rl-decision__score">
          <text class="rl-decision__team">{{ leftName }}</text>
          <text class="rl-decision__num num">{{ state.leftScore }}</text>
          <text class="rl-decision__sep">:</text>
          <text class="rl-decision__num num">{{ state.rightScore }}</text>
          <text class="rl-decision__team">{{ rightName }}</text>
        </view>
        <text class="rl-decision__desc">这场比赛已有执裁进度，继续后按服务端记录恢复比分与分段。</text>
        <view class="rl-decision__actions">
          <view class="rl-decision__action">
            <UiButton variant="paper" block @tap="leaveDecision">返回</UiButton>
          </view>
          <view class="rl-decision__action">
            <UiButton variant="accent" block @tap="acknowledgeResume">继续</UiButton>
          </view>
        </view>
      </view>
    </view>

    <view v-else-if="initialSidePending" class="rl-veil rl-veil--center">
      <view class="rl-decision">
        <text class="rl-eyebrow">COURT / SIDE</text>
        <text class="rl-decision__title display">选择起始场地</text>
        <text class="rl-decision__desc">确认双方起始半场；交换后左右两侧的队名与比分会整体对调。</text>
        <view class="rl-decision__actions">
          <view class="rl-decision__action">
            <UiButton variant="paper" block @tap="leaveDecision">返回</UiButton>
          </view>
          <view class="rl-decision__action">
            <UiButton variant="paper" block @tap="resolveInitialSide(false)">保持场地</UiButton>
          </view>
          <view class="rl-decision__action">
            <UiButton variant="accent" block @tap="resolveInitialSide(true)">交换场地</UiButton>
          </view>
        </view>
      </view>
    </view>

    <view v-else-if="segmentEndPending" class="rl-veil rl-veil--center">
      <view class="rl-decision">
        <text class="rl-eyebrow">SEGMENT / END</text>
        <text class="rl-decision__title display">第 {{ completedSegmentNo }} 段结束</text>
        <view class="rl-decision__score">
          <text class="rl-decision__team">{{ leftName }}</text>
          <text class="rl-decision__num num">{{ state.leftScore }}</text>
          <text class="rl-decision__sep">:</text>
          <text class="rl-decision__num num">{{ state.rightScore }}</text>
          <text class="rl-decision__team">{{ rightName }}</text>
        </view>
        <text class="rl-decision__desc">下一段目标 {{ segment.target }} 分，选择是否交换场地。</text>
        <view class="rl-decision__actions">
          <view class="rl-decision__action">
            <UiButton variant="paper" block @tap="leaveDecision">返回</UiButton>
          </view>
          <view class="rl-decision__action">
            <UiButton variant="paper" block @tap="resolveSegment(false)">保持场地</UiButton>
          </view>
          <view class="rl-decision__action">
            <UiButton variant="accent" block @tap="resolveSegment(true)">交换场地</UiButton>
          </view>
        </view>
      </view>
    </view>

    <view v-if="settleOpen" class="rl-veil rl-veil--center">
      <view class="rl-decision">
        <text class="rl-eyebrow">MATCH / SETTLE</text>
        <text class="rl-decision__title display">{{ hasSettlementWinner ? '结算比赛' : '还没有胜方' }}</text>
        <template v-if="hasSettlementWinner">
          <view class="rl-settle__teams">
            <text class="rl-settle__winner display-dynamic">{{ winnerName }}</text>
            <text class="rl-settle__win">胜</text>
          </view>
          <text class="rl-settle__score num">{{ state.leftScore }} : {{ state.rightScore }}</text>
          <text class="rl-decision__desc">结算后比分写入接力战报，签名与封存在战报页完成。</text>
          <view class="rl-decision__actions">
            <view class="rl-decision__action">
              <UiButton variant="paper" block :disabled="state.syncing" @tap="settleOpen = false">取消</UiButton>
            </view>
            <view class="rl-decision__action">
              <UiButton variant="accent" block :loading="state.syncing" @tap="confirmSettle">确认结算</UiButton>
            </view>
          </view>
        </template>
        <template v-else>
          <text class="rl-decision__desc">当前比分相同，先继续记分，分出胜负后再结算。</text>
          <view class="rl-decision__actions">
            <view class="rl-decision__action">
              <UiButton variant="paper" block @tap="settleOpen = false">返回</UiButton>
            </view>
          </view>
        </template>
      </view>
    </view>

    <LockOverlay
      :visible="lockVisible"
      :title="lockTitle"
      :message="lockMessage"
      :retry-disabled="lockRetryDisabled"
      :retrying="lockRetrying"
      @retry="retryLock"
      @back="backFromLock"
    />
  </ScoreShell>
</template>

<script setup>
import { computed, ref } from 'vue'
import { onBackPress, onLoad, onShow, onUnload } from '@dcloudio/uni-app'
import ScoreShell from '@/components/layout/ScoreShell.vue'
import LockOverlay from '@/components/tournament/LockOverlay.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiError from '@/components/ui/UiError.vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useTournamentTeamRelayController } from '@/features/tournament-team-relay/controller'
import { useTheme } from '@/store/theme'
import { pad2 } from '@/utils/display'
import { toUserMessage } from '@/utils/user-message'
import {
  buildSegmentRail,
  buildVisualTeams,
  currentSegmentSummary,
  isRelayLineupComplete,
} from './relay-display'

const controller = useTournamentTeamRelayController()
const { state } = controller
const { openThemeSheet } = useTheme()

const moreOpen = ref(false)
const settleOpen = ref(false)

const lineupReady = computed(() => isRelayLineupComplete(state.items))
const ready = computed(() => !state.loading && !state.error && lineupReady.value)
const errorText = computed(() => toUserMessage(state.error, '加载接力赛失败'))

const leftName = computed(() => state.detail?.leftTeam?.name || '主队')
const rightName = computed(() => state.detail?.rightTeam?.name || '客队')

const visualTeams = computed(() => buildVisualTeams({
  detail: state.detail,
  sidesSwapped: state.sidesSwapped,
  leftScore: state.leftScore,
  rightScore: state.rightScore,
}))
const remainLeft = computed(() => Math.max(0, Number(state.targetScore || 0) - visualTeams.value.left.score))
const remainRight = computed(() => Math.max(0, Number(state.targetScore || 0) - visualTeams.value.right.score))

const rail = computed(() => buildSegmentRail({
  items: state.items,
  segmentScores: state.segmentScores,
  currentSegmentNo: state.currentSegmentNo,
  baseScore: state.baseScore,
  targetScore: state.targetScore,
}))

const segment = computed(() => currentSegmentSummary({
  items: state.items,
  segmentScores: state.segmentScores,
  currentSegmentNo: state.currentSegmentNo,
  baseScore: state.baseScore,
  targetScore: state.targetScore,
  leftScore: state.leftScore,
  rightScore: state.rightScore,
  sidesSwapped: state.sidesSwapped,
}))

const lastScoredVisual = computed(() => {
  if (!state.lastScoredSide) return ''
  return state.visualLeftSide === state.lastScoredSide ? 'left' : 'right'
})

const canAdd = computed(() => (
  ready.value
  && !state.readOnly
  && !state.scoreLocked
  && !state.syncing
))
const canUndo = computed(() => (
  !state.readOnly
  && !state.syncing
  && !state.synced
  && state.pendingDecision !== 'confirm-resume'
  && state.historyStack.length > 0
))

const hasSettlementWinner = computed(() => Number(state.leftScore) !== Number(state.rightScore))
const winnerName = computed(() => {
  const side = state.settlementWinnerSide
  if (side === 'left') return leftName.value
  if (side === 'right') return rightName.value
  return ''
})

const resumePending = computed(() => state.pendingDecision === 'confirm-resume')
const initialSidePending = computed(() => state.pendingDecision === 'confirm-initial-side')
const segmentEndPending = computed(() => state.segmentSwitchPending && !state.matchEnded)
const completedSegmentNo = computed(() => Math.max(1, Number(state.currentSegmentNo || 1) - 1))

const authLabel = computed(() => {
  if (state.readOnly) return '只读'
  if (state.synced) return '已结算'
  return '执裁中'
})

const bannerText = computed(() => {
  if (state.readOnly) return state.readOnlyReason || '只读模式'
  if (state.synced) return '比赛已结算'
  if (state.matchEnded) return '比赛结束 · 待结算'
  return ''
})
const bannerTone = computed(() => {
  if (state.readOnly) return 'alert'
  if (state.matchEnded) return 'accent'
  return 'muted'
})

const lockVisible = computed(() => ['denied', 'lost'].includes(String(state.lock?.mode || '')))
const lockTitle = computed(() => state.lock?.title || '无法进入比赛')
const lockMessage = computed(() => state.lock?.message || '执裁权状态异常，请重试或返回。')
const lockRetryDisabled = computed(() => state.lock?.retryDisabled === true)
const lockRetrying = computed(() => state.lock?.retrying === true)

function closeLocalLayer() {
  if (moreOpen.value) {
    moreOpen.value = false
    return true
  }
  if (settleOpen.value) {
    settleOpen.value = false
    return true
  }
  return false
}

function goBack() {
  if (closeLocalLayer()) return
  controller.actions.goBack()
}

function leaveDecision() {
  controller.actions.goBack()
}

function reload() {
  controller.actions.retry()
}

function addPoint(visualSide) {
  if (!canAdd.value) return
  controller.actions.addScore(visualSide)
}

function undo() {
  if (!canUndo.value) return
  controller.actions.undo()
}

function openLineup() {
  if (state.readOnly || state.synced) return
  moreOpen.value = false
  controller.actions.editLineup()
}

function openRecord() {
  moreOpen.value = false
  controller.actions.openRelayRecord()
}

function requestSettle() {
  if (state.synced || state.syncing) return
  if (!hasSettlementWinner.value) {
    showUiToast('还没有分出胜负')
    return
  }
  moreOpen.value = false
  settleOpen.value = true
}

function confirmSettle() {
  if (state.syncing) return
  controller.actions.syncResult()
}

function acknowledgeResume() {
  controller.actions.acknowledgeResume()
}

function resolveInitialSide(shouldSwap) {
  controller.actions.confirmInitialSideSwap(shouldSwap)
}

function resolveSegment(shouldSwap) {
  controller.actions.advanceSegment(shouldSwap)
}

function toggleMuted() {
  controller.actions.toggleMuted()
}

function retryLock() {
  controller.actions.retryLock()
}

function backFromLock() {
  controller.actions.backFromLock()
}

onLoad((options = {}) => {
  controller.onLoad(options)
})

onShow(() => {
  controller.onShow()
})

onBackPress(() => {
  if (closeLocalLayer()) return true
  return controller.onBackPress()
})

onUnload(() => {
  controller.actions.onUnload()
})
</script>

<style scoped>
.rl {
  position: relative;
  display: flex;
  height: 100vh;
  flex-direction: column;
  overflow: hidden;
  background: var(--block);
  color: var(--on-block);
  user-select: none;
}

/* ---------- top ---------- */

.rl-top {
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

.rl-top__left {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 8px;
}

.rl-back {
  display: flex;
  width: 30px;
  height: 30px;
  flex: 0 0 auto;
  align-items: center;
  justify-content: center;
  background: rgba(247, 247, 239, 0.1);
  color: var(--on-block);
}

.rl-event {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 7px;
}

.rl-event__dot {
  width: 6px;
  height: 6px;
  flex: 0 0 auto;
  background: var(--accent);
}

.rl-event__dot.is-off {
  background: var(--on-block-muted);
}

.rl-event__name {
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

.rl-seg {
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

.rl-seg__no {
  font-size: 17px;
  color: var(--accent);
}

.rl-tools {
  display: flex;
  align-items: center;
  gap: 8px;
}

.rl-auth {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 9px;
  font-weight: 700;
  letter-spacing: 0.08em;
  color: var(--on-block-muted);
  white-space: nowrap;
}

.rl-auth::before {
  content: "";
  width: 5px;
  height: 5px;
  background: var(--accent);
}

.rl-auth.is-off::before {
  background: var(--on-block-muted);
}

.rl-icon {
  display: flex;
  width: 30px;
  height: 30px;
  align-items: center;
  justify-content: center;
  background: rgba(247, 247, 239, 0.1);
  color: var(--on-block);
}

.rl-icon--pressed {
  background: var(--accent);
  color: var(--accent-ink);
}

/* ---------- states ---------- */

.rl-state {
  display: flex;
  min-height: 0;
  flex: 1;
  align-items: center;
  justify-content: center;
  padding: 18px;
}

.rl-state__card {
  width: 100%;
  max-width: 420px;
  padding: 16px;
  background: var(--block-2);
}

.rl-gate {
  display: flex;
  width: 100%;
  max-width: 420px;
  flex-direction: column;
  padding: 20px;
  background: var(--block-2);
}

.rl-eyebrow {
  display: block;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  letter-spacing: 0.2em;
  color: var(--accent);
}

.rl-gate__title {
  display: block;
  margin-top: 4px;
  font-size: 26px;
  line-height: 1.1;
  color: var(--on-block);
}

.rl-gate__desc {
  display: block;
  margin-top: 8px;
  font-size: 11px;
  line-height: 1.6;
  color: var(--on-block-muted);
}

.rl-gate__actions {
  display: flex;
  gap: 8px;
  margin-top: 16px;
}

/* ---------- board ---------- */

.rl-board {
  position: relative;
  display: flex;
  min-height: 0;
  flex: 1;
}

.rl-grid {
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

.rl-side {
  position: relative;
  z-index: 2;
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  padding: 8px 10px;
  text-align: center;
}

.rl-side--right {
  overflow: hidden;
  color: var(--accent-ink);
}

.rl-side__bg {
  position: absolute;
  z-index: 0;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  background: var(--accent);
  clip-path: polygon(7% 0, 100% 0, 100% 100%, 0 100%);
}

.rl-side--right .rl-side__tag,
.rl-side--right .rl-side__name,
.rl-side--right .rl-side__score,
.rl-side--right .rl-side__sub,
.rl-side--right .rl-side__plus,
.rl-side--right .rl-side__last {
  position: relative;
  z-index: 1;
}

.rl-side__tag {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  letter-spacing: 0.16em;
  color: var(--on-block-muted);
}

.rl-side--right .rl-side__tag {
  color: rgba(11, 11, 12, 0.55);
}

.rl-side__name {
  display: block;
  max-width: 100%;
  overflow: hidden;
  font-size: 5.2vh;
  line-height: 1.05;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rl-side__score {
  display: block;
  margin-top: 2px;
  font-size: 20vh;
  line-height: 0.78;
}

.rl-side__sub {
  font-size: 9px;
  letter-spacing: 0.04em;
  color: var(--on-block-muted);
}

.rl-side--right .rl-side__sub {
  color: rgba(11, 11, 12, 0.58);
}

.rl-side__plus {
  display: flex;
  width: 84%;
  height: 42px;
  align-items: center;
  justify-content: center;
  margin-top: 5px;
  background: var(--accent);
  color: var(--accent-ink);
}

.rl-side--right .rl-side__plus {
  background: var(--accent-ink);
  color: var(--accent);
}

.rl-side__plus--pressed {
  opacity: 0.82;
}

.rl-side__plus.is-disabled {
  opacity: 0.34;
}

.rl-side__plus-num {
  font-size: 26px;
  line-height: 1;
}

.rl-side__last {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  letter-spacing: 0.12em;
  color: var(--accent);
}

.rl-side--right .rl-side__last {
  color: rgba(11, 11, 12, 0.62);
}

/* ---------- center ---------- */

.rl-center {
  position: relative;
  z-index: 2;
  display: flex;
  min-width: 0;
  flex: 1.45;
  flex-direction: column;
  justify-content: center;
  gap: 8px;
  padding: 8px 12px;
  background: rgba(247, 247, 239, 0.03);
  box-shadow: inset 1px 0 0 var(--on-block-line), inset -1px 0 0 var(--on-block-line);
}

.rl-final {
  display: flex;
  min-height: 0;
  flex: 1;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 3px;
  text-align: center;
}

.rl-final__title {
  display: block;
  font-size: 26px;
  line-height: 1.05;
  color: var(--on-block);
}

.rl-final__winner {
  display: block;
  font-size: 10px;
  font-weight: 700;
  letter-spacing: 0.06em;
  color: var(--accent);
}

.rl-final__score {
  display: block;
  margin-top: 2px;
  font-size: 46px;
  line-height: 0.9;
  color: var(--accent);
}

.rl-final__note {
  display: block;
  margin-top: 4px;
  max-width: 300px;
  font-size: 9px;
  line-height: 1.6;
  color: var(--on-block-muted);
}

.rl-rail {
  display: flex;
  gap: 4px;
}

.rl-seg-chip {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  align-items: center;
  gap: 1px;
  padding: 4px 2px;
  background: rgba(247, 247, 239, 0.05);
  color: var(--on-block-muted);
}

.rl-seg-chip.is-done {
  background: rgba(247, 247, 239, 0.14);
  color: var(--on-block);
}

.rl-seg-chip.is-live {
  background: var(--accent);
  color: var(--accent-ink);
}

.rl-seg-chip__no {
  max-width: 100%;
  overflow: hidden;
  font-size: 8px;
  letter-spacing: 0.08em;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rl-seg-chip__score {
  max-width: 100%;
  overflow: hidden;
  font-size: 12px;
  line-height: 1.1;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rl-now {
  display: flex;
  min-height: 0;
  flex-direction: column;
  gap: 5px;
}

.rl-now__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.rl-now__title {
  overflow: hidden;
  font-size: 10px;
  font-weight: 700;
  letter-spacing: 0.02em;
  color: var(--on-block);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rl-now__swap {
  flex: 0 0 auto;
  padding: 2px 6px;
  background: var(--accent);
  color: var(--accent-ink);
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  letter-spacing: 0.1em;
}

.rl-now__pairs {
  display: flex;
  align-items: flex-end;
}

.rl-now__pair {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 1px;
}

.rl-now__pair--right {
  align-items: flex-end;
  text-align: right;
}

.rl-now__team {
  font-size: 8px;
  letter-spacing: 0.04em;
  color: var(--on-block-muted);
}

.rl-now__players {
  display: block;
  max-width: 100%;
  overflow: hidden;
  font-size: 13px;
  line-height: 1.2;
  color: var(--on-block);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rl-now__vs {
  flex: 0 0 auto;
  padding: 0 8px;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 8px;
  color: var(--on-block-muted);
}

.rl-now__delta {
  display: flex;
  align-items: baseline;
  gap: 6px;
}

.rl-now__delta-label {
  font-size: 8px;
  letter-spacing: 0.06em;
  color: var(--on-block-muted);
}

.rl-now__delta-score {
  font-size: 15px;
  color: var(--accent);
}

.rl-now__delta-target {
  margin-left: auto;
  font-size: 8px;
  letter-spacing: 0.06em;
  color: var(--on-block-muted);
}

/* ---------- banner ---------- */

.rl-banner {
  display: flex;
  height: 20px;
  flex: 0 0 20px;
  align-items: center;
  justify-content: center;
  gap: 5px;
  font-size: 9px;
  font-weight: 700;
  letter-spacing: 0.05em;
}

.rl-banner--alert {
  background: var(--alert);
  color: var(--alert-ink);
}

.rl-banner--accent {
  background: var(--accent);
  color: var(--accent-ink);
}

.rl-banner--muted {
  background: var(--block-2);
  color: var(--on-block-muted);
}

/* ---------- controls ---------- */

.rl-controls {
  position: relative;
  z-index: 6;
  display: flex;
  height: 72px;
  flex: 0 0 72px;
  align-items: stretch;
  background: var(--block);
  padding-bottom: env(safe-area-inset-bottom);
  padding-right: env(safe-area-inset-right);
}

.rl-ctrl {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 3px;
  color: var(--on-block-muted);
}

.rl-ctrl--pressed {
  background: var(--block-2);
  color: var(--accent);
}

.rl-ctrl.is-disabled {
  opacity: 0.34;
}

.rl-ctrl.is-accent {
  background: var(--block-2);
  color: var(--accent);
}

.rl-ctrl__label {
  font-size: 9px;
  font-weight: 700;
  letter-spacing: 0.05em;
}

/* ---------- overlays ---------- */

.rl-veil {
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

.rl-sheet {
  display: flex;
  width: 100%;
  max-width: 520px;
  max-height: calc(100vh - 24px);
  flex-direction: column;
  background: var(--block-2);
  color: var(--on-block);
}

.rl-sheet__head {
  display: flex;
  flex: 0 0 auto;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  background: var(--block);
}

.rl-sheet__title {
  display: block;
  margin-top: 2px;
  font-size: 22px;
  line-height: 1.05;
  color: var(--on-block);
}

.rl-close {
  display: flex;
  width: 28px;
  height: 28px;
  flex: 0 0 auto;
  align-items: center;
  justify-content: center;
  background: rgba(247, 247, 239, 0.12);
  color: var(--on-block);
}

.rl-sheet__body {
  min-height: 0;
  flex: 1;
  padding: 12px 14px 14px;
  overflow-y: auto;
}

.rl-row {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 52px;
  padding: 8px 10px;
  background: var(--block);
  color: var(--on-block);
}

.rl-row + .rl-row {
  margin-top: 6px;
}

.rl-row--pressed {
  opacity: 0.82;
}

.rl-row.is-disabled {
  opacity: 0.38;
}

.rl-row__body {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 2px;
}

.rl-row__title {
  font-size: 13px;
  font-weight: 700;
}

.rl-row__desc {
  font-size: 9px;
  line-height: 1.5;
  color: var(--on-block-muted);
}

.rl-row__arrow {
  font-family: var(--font-num);
  font-style: italic;
  font-size: 13px;
  color: var(--on-block-muted);
}

.rl-veil--center {
  padding: 14px;
}

.rl-decision {
  width: 100%;
  max-width: 400px;
  padding: 16px;
  background: var(--block-2);
  color: var(--on-block);
}

.rl-decision__title {
  display: block;
  margin-top: 4px;
  font-size: 26px;
  line-height: 1.1;
  color: var(--on-block);
}

.rl-decision__desc {
  display: block;
  margin-top: 8px;
  font-size: 10px;
  line-height: 1.6;
  color: var(--on-block-muted);
}

.rl-decision__score {
  display: flex;
  align-items: baseline;
  justify-content: center;
  gap: 10px;
  margin: 12px 0 10px;
}

.rl-decision__team {
  max-width: 28%;
  overflow: hidden;
  font-size: 11px;
  color: var(--on-block-muted);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rl-decision__num {
  font-size: 40px;
  line-height: 0.9;
  color: var(--accent);
}

.rl-decision__sep {
  font-family: var(--font-num);
  font-size: 20px;
  color: var(--on-block-muted);
}

.rl-decision__actions {
  display: flex;
  gap: 8px;
  margin-top: 14px;
}

.rl-decision__action {
  flex: 1;
}

.rl-settle__teams {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-top: 12px;
}

.rl-settle__winner {
  font-size: 22px;
  color: var(--accent);
}

.rl-settle__win {
  font-size: 10px;
  color: var(--on-block-muted);
}

.rl-settle__score {
  display: block;
  margin-top: 4px;
  font-size: 42px;
  line-height: 0.9;
  color: var(--on-block);
}

/* ---------- rotate hint ---------- */

.rl-rotate {
  display: none;
}

/* #ifdef H5 */
@media (orientation: portrait) and (max-width: 700px) {
  .rl {
    display: none;
  }

  .rl-rotate {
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
    animation: rl-hint-in 0.01s linear 0.5s forwards;
  }

  @keyframes rl-hint-in {
    to {
      opacity: 1;
    }
  }

  .rl-rotate__mark {
    width: 26px;
    height: 40px;
    border: 3px solid var(--accent);
    transform: rotate(-90deg);
  }

  .rl-rotate__title {
    font-size: 22px;
    color: var(--on-block);
  }

  .rl-rotate__desc {
    font-size: 11px;
    line-height: 1.6;
    color: var(--on-block-muted);
  }
}
/* #endif */
</style>
