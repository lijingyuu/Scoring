<template>
  <AppShell :padded="true">
    <ManageHero
      :ghost="pad2(state.totalItemCount)"
      eyebrow="TEAM / MATCH"
      title="团体赛"
      topbar-title="团体赛"
      @back="goBack"
    >
      <template #meta>
        <text class="manage-meta__name">{{ leftTeamName }} vs {{ rightTeamName }}</text>
        <view v-if="matchStatus === 2" class="manage-meta__tag">已结束</view>
      </template>
    </ManageHero>

    <view class="tournament-body">
      <view v-if="state.loading" class="p7-state-card">
        <UiSkeleton :lines="5" />
      </view>

      <view v-else-if="state.error" class="p7-state-card">
        <UiError
          code="!"
          title="团体赛没有拿到"
          :description="errorText"
          action-text="重新加载"
          @action="reload"
        />
      </view>

      <template v-else>
        <view class="team-score-card">
          <view class="team-score">
            <view class="team-score__side">
              <text class="team-score__name display-dynamic">{{ leftTeamName }}</text>
              <text class="team-score__wins num">{{ state.leftTeamWins }}</text>
            </view>
            <text class="team-score__vs">VS</text>
            <view class="team-score__side team-score__side--right">
              <text class="team-score__name display-dynamic">{{ rightTeamName }}</text>
              <text class="team-score__wins num">{{ state.rightTeamWins }}</text>
            </view>
          </view>
          <view class="team-score__meta">
            <UiStatus :tone="statusToneValue" :label="statusText" :pulse="false" />
            <text>先到 {{ state.winThreshold }} 项</text>
            <text v-if="state.detail.scoreDisplay" class="num">{{ state.detail.scoreDisplay }}</text>
          </view>
          <view class="team-actions">
            <UiButton
              v-if="!state.readOnly && !state.parentMatchFinished"
              variant="paper"
              size="sm"
              @tap="editLineup"
            >
              编辑名单
            </UiButton>
            <UiButton
              v-if="state.canSettleEarly"
              variant="accent"
              size="sm"
              :loading="state.settling"
              @tap="requestEarlySettlement"
            >
              提前结算
            </UiButton>
            <UiButton
              v-if="state.parentMatchFinished"
              variant="accent"
              size="sm"
              @tap="openTeamRecord"
            >
              查看战报
            </UiButton>
          </view>
        </view>

        <view class="p7-section">
          <view class="p7-section__head">
            <view>
              <text class="eyebrow">ITEMS / 子项</text>
              <text class="p7-section__title display">对阵项目</text>
            </view>
            <text class="p7-section__note num">{{ pad2(state.totalItemCount) }} ITEMS</text>
          </view>

          <view v-if="!state.totalItemCount" class="p7-state-card">
            <UiEmpty num="00" title="还没有项目" />
          </view>

          <view v-else class="match-list">
            <view v-for="item in state.sortedItems" :key="item.itemCode || item.id" class="team-item">
              <view class="team-item__head">
                <text class="team-item__name">{{ item.itemName || item.itemCode }}</text>
                <text class="team-item__meta">{{ Number(item.playerCount || 1) }} 人</text>
              </view>

              <view class="team-item__sides">
                <view class="team-item__side">
                  <text class="team-item__members">{{ membersText(item, 'left') }}</text>
                </view>
                <view class="team-item__side team-item__side--right">
                  <text class="team-item__members">{{ membersText(item, 'right') }}</text>
                </view>
              </view>

              <view class="team-item__foot">
                <view class="match-teams">
                  <UiStatus :tone="itemTone(item)" :label="itemStatus(item)" :pulse="false" />
                  <text v-if="item.childScoreDisplay" class="team-item__score num">{{ item.childScoreDisplay }}</text>
                </view>
                <view
                  class="match-action"
                  :class="{ 'match-action--accent': itemAction(item) !== '填名单', 'match-action--pressed': true }"
                  @tap="handleItem(item)"
                >
                  <text>{{ state.pendingItemCode === item.itemCode ? '处理中' : itemAction(item) }}</text>
                </view>
              </view>
            </view>
          </view>
        </view>
      </template>
    </view>

    <UiModal
      :visible="state.pendingDecision === 'confirm-resume'"
      eyebrow="MATCH / RESUME"
      title="继续执裁？"
      @close="acknowledgeResume"
    >
      <view class="p7-modal-list">
        <text class="team-item__members">这场比赛已有执裁进度。</text>
      </view>
      <template #foot>
        <UiButton variant="accent" block @tap="acknowledgeResume">继续</UiButton>
      </template>
    </UiModal>

    <UiModal
      :visible="state.pendingDecision === 'confirm-early-settlement'"
      eyebrow="MATCH / SETTLE"
      title="提前结算？"
      @close="declineEarlySettlement"
    >
      <view class="p7-modal-list">
        <text class="team-item__members">
          {{ leadingTeamName }} 已到 {{ state.winThreshold }} 项，可以提前结束本场。
        </text>
      </view>
      <template #foot>
        <UiButton variant="sand" @tap="declineEarlySettlement">取消</UiButton>
        <UiButton variant="accent" :loading="state.settling" @tap="acceptEarlySettlement">确认结算</UiButton>
      </template>
    </UiModal>

    <LockOverlay
      :visible="lockVisible"
      :title="lockTitle"
      :message="lockMessage"
      :retry-disabled="lockRetryDisabled"
      :retrying="lockRetrying"
      @retry="retryLock"
      @back="backFromLock"
    />
  </AppShell>
</template>

<script setup>
import { computed } from 'vue'
import { onBackPress, onLoad, onShow, onUnload } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import ManageHero from '@/components/manage/ManageHero.vue'
import LockOverlay from '@/components/tournament/LockOverlay.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiEmpty from '@/components/ui/UiEmpty.vue'
import UiError from '@/components/ui/UiError.vue'
import UiModal from '@/components/ui/UiModal.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import UiStatus from '@/components/ui/UiStatus.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useTournamentTeamMatchController } from '@/features/tournament-team-match/controller'
import {
  mockSettleTeamMatch,
  mockStartTeamItem,
  seedMockTeamMatch,
} from '@/pages/dev/mock-p7'
import { teamItemActionLabel } from '@/pages/tournament/tournament-display'
import { MOCK_ENABLED } from '@/utils/demo'
import { pad2, statusLabel, statusTone } from '@/utils/display'
import { toUserMessage } from '@/utils/user-message'

const controller = useTournamentTeamMatchController()
const { state } = controller

const mockMode = MOCK_ENABLED
const leftTeamName = computed(() => state.detail?.leftTeam?.name || '主队')
const rightTeamName = computed(() => state.detail?.rightTeam?.name || '客队')
const matchStatus = computed(() => Number(state.detail?.matchStatus || 0))
const matchStarted = computed(() => (state.sortedItems || []).some((item) => (
  Number(item.status || 0) > 0 || !!item.childMatchId || !!item.winnerSide
)))
const statusText = computed(() => {
  if (matchStatus.value === 2 || matchStatus.value === 3) return '已结束'
  return matchStarted.value ? '进行中' : statusLabel(0)
})
const statusToneValue = computed(() => {
  if (matchStatus.value === 2 || matchStatus.value === 3) return 'ended'
  return matchStarted.value ? 'live' : statusTone(0)
})
const errorText = computed(() => toUserMessage(state.error, '加载团体赛失败'))
const leadingTeamName = computed(() => (
  Number(state.leftTeamWins) >= Number(state.rightTeamWins) ? leftTeamName.value : rightTeamName.value
))
const lockVisible = computed(() => ['denied', 'lost'].includes(String(state.lock?.mode || '')))
const lockTitle = computed(() => state.lock?.title || '无法进入比赛')
const lockMessage = computed(() => state.lock?.message || '执裁权状态异常，请重试或返回。')
const lockRetryDisabled = computed(() => state.lock?.retryDisabled === true)
const lockRetrying = computed(() => state.lock?.retrying === true)

function goBack() {
  controller.actions.goBack()
}

function reload() {
  if (mockMode) {
    seedMockTeamMatch(state)
    return
  }
  controller.actions.retry()
}

function membersText(item, side) {
  const members = side === 'left' ? item.leftMembers : item.rightMembers
  if (!Array.isArray(members) || !members.length) return '未填'
  return members.map((member) => member?.name).filter(Boolean).join(' / ')
}

function itemStatus(item) {
  if (item.winnerSide === 'left') return '主队胜'
  if (item.winnerSide === 'right') return '客队胜'
  if (item.childMatchId) return '进行中'
  return '未开始'
}

function itemTone(item) {
  if (item.winnerSide) return 'ended'
  if (item.childMatchId) return 'live'
  return 'soon'
}

function itemAction(item) {
  return teamItemActionLabel(item, controller.actions.itemReady(item), state.parentMatchFinished)
}

function handleItem(item) {
  const action = itemAction(item)
  if (action === '战报') {
    openTeamRecord()
    return
  }
  if (action === '填名单') {
    editLineup()
    return
  }
  if (action === '已结束' || action === '待定') return
  startItem(item)
}

function editLineup() {
  if (mockMode) {
    uni.navigateTo({
      url: '/pages/tournament/team-lineup?mock=1&tournamentId=' + encodeURIComponent(state.tournamentId)
        + '&matchId=' + encodeURIComponent(state.matchId)
        + '&divisionId=' + encodeURIComponent(state.divisionId),
    })
    return
  }
  controller.actions.editLineup()
}

function openTeamRecord() {
  if (mockMode) {
    uni.navigateTo({ url: '/pages/tournament/team-record?mock=1&matchId=' + encodeURIComponent(state.matchId) })
    return
  }
  controller.actions.openTeamRecord()
}

async function startItem(item) {
  if (mockMode) {
    const result = mockStartTeamItem(state, item)
    if (result.mode === 'record') {
      openTeamRecord()
      return
    }
    uni.navigateTo({
      url: '/pages/scoreboard/index?mock=1&playerCount=' + Number(item.playerCount || 1)
        + '&matchId=' + encodeURIComponent(item.childMatchId || state.matchId),
    })
    return
  }
  await controller.actions.startItem(item)
}

function acknowledgeResume() {
  controller.actions.acknowledgeResume()
}

function declineEarlySettlement() {
  controller.actions.declineEarlySettlement()
}

async function acceptEarlySettlement() {
  if (mockMode) {
    mockSettleTeamMatch(state)
    showUiToast('已结算')
    openTeamRecord()
    return
  }
  await controller.actions.acceptEarlySettlement()
}

function requestEarlySettlement() {
  if (state.readOnly || state.settling) return
  state.pendingDecision = 'confirm-early-settlement'
}

function retryLock() {
  controller.actions.retryLock()
}

function backFromLock() {
  controller.actions.backFromLock()
}

let pendingRefresh = false

onLoad((options = {}) => {
  if (mockMode) {
    seedMockTeamMatch(state, { relay: options?.relay === '1' })
    return
  }
  controller.onLoad(options)
})

onShow(() => {
  if (pendingRefresh) {
    if (mockMode) seedMockTeamMatch(state)
    else controller.onShow()
  }
  pendingRefresh = true
})

onBackPress(() => controller.onBackPress())

onUnload(() => {
  if (!mockMode) controller.actions.onUnload()
})
</script>
