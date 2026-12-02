<template>
  <AppShell :padded="true">
    <ManageHero
      :ghost="pad2(state.sortedItems.length)"
      :eyebrow="state.isRelayTemplate ? 'LINEUP / RELAY' : 'LINEUP / TEAM'"
      :title="state.step === 'main' ? '对阵名单' : '填写名单'"
      :topbar-title="state.step === 'main' ? '对阵名单' : '填写名单'"
      @back="handleBack"
    >
      <template #meta>
        <text class="manage-meta__name">{{ leftTeamName }} vs {{ rightTeamName }}</text>
        <view v-if="state.readOnly" class="manage-meta__tag">只读</view>
      </template>
    </ManageHero>

    <view class="tournament-body">
      <view v-if="state.loading" class="p7-state-card">
        <UiSkeleton :lines="5" />
      </view>

      <view v-else-if="state.error" class="p7-state-card">
        <UiError
          code="!"
          title="名单没有拿到"
          :description="errorText"
          action-text="重新加载"
          @action="reload"
        />
      </view>

      <template v-else-if="state.step === 'main'">
        <view class="team-score-card">
          <view class="team-score">
            <view class="team-score__side">
              <text class="team-score__name display-dynamic">{{ leftTeamName }}</text>
              <text class="team-score__wins num">{{ leftProgress.used }}</text>
            </view>
            <text class="team-score__vs">VS</text>
            <view class="team-score__side team-score__side--right">
              <text class="team-score__name display-dynamic">{{ rightTeamName }}</text>
              <text class="team-score__wins num">{{ rightProgress.used }}</text>
            </view>
          </view>
          <view class="team-score__meta">
            <text>{{ state.isRelayTemplate ? '接力顺序' : '项目名单' }}</text>
            <text>{{ state.isRelayTemplate ? state.relayMemberCount + ' 人' : state.sortedItems.length + ' 项' }}</text>
          </view>
        </view>

        <view class="p7-section">
          <view class="p7-section__head">
            <view>
              <text class="eyebrow">TEAMS / SIDES</text>
              <text class="p7-section__title display">双方名单</text>
            </view>
            <text class="p7-section__note">2 TEAMS</text>
          </view>

          <view class="lineup-team-cards">
            <view v-for="side in ['left', 'right']" :key="'team-' + side" class="lineup-team">
              <view class="lineup-team__head">
                <text class="lineup-team__name">{{ side === 'left' ? leftTeamName : rightTeamName }}</text>
                <text class="lineup-team__progress" :class="{ 'is-complete': progressOf(side).complete }">
                  {{ progressOf(side).used }}/{{ progressOf(side).total }}
                </text>
              </view>
              <view
                v-if="!state.readOnly"
                class="lineup-actions"
              >
                <UiButton variant="accent" size="sm" @tap="openEditor(side)">
                  {{ progressOf(side).complete ? '修改名单' : '填写名单' }}
                </UiButton>
              </view>
            </view>
          </view>
        </view>

        <view class="p7-section">
          <view class="p7-section__head">
            <view>
              <text class="eyebrow">ITEMS / 项目</text>
              <text class="p7-section__title display">出场项目</text>
            </view>
            <text class="p7-section__note num">{{ pad2(state.sortedItems.length) }} ITEMS</text>
          </view>

          <view v-if="!state.sortedItems.length" class="p7-state-card">
            <UiEmpty num="00" title="还没有项目" />
          </view>

          <view v-else class="match-list">
            <view v-for="item in state.sortedItems" :key="item.itemCode" class="lineup-item">
              <view class="lineup-item__head">
                <text class="lineup-item__name">{{ item.itemName || item.itemCode }}</text>
                <text class="team-item__meta">{{ Number(item.playerCount || 1) }} 人</text>
              </view>
              <view class="team-item__sides">
                <view class="team-item__side">
                  <text class="team-item__members">{{ itemMembersText(item, 'left') }}</text>
                </view>
                <view class="team-item__side team-item__side--right">
                  <text class="team-item__members">{{ itemMembersText(item, 'right') }}</text>
                </view>
              </view>
            </view>
          </view>
        </view>

        <view v-if="!state.readOnly" class="lineup-actions">
          <UiButton variant="paper" @tap="clearAll">清空全部</UiButton>
          <UiButton
            variant="accent"
            :loading="state.submitting"
            :disabled="!canSave"
            @tap="saveLineup"
          >
            保存名单
          </UiButton>
        </view>
      </template>

      <template v-else>
        <view class="lineup-side-tabs">
          <view
            v-for="side in ['left', 'right']"
            :key="'side-' + side"
            class="lineup-side-tab"
            :class="{ 'is-on': state.editingSide === side }"
            @tap="openEditor(side)"
          >
            <text>{{ side === 'left' ? leftTeamName : rightTeamName }}</text>
          </view>
        </view>

        <view class="p7-section">
          <view class="p7-section__head">
            <view>
              <text class="eyebrow">SLOTS / 位置</text>
              <text class="p7-section__title display">{{ state.isRelayTemplate ? '接力顺序' : '出场位置' }}</text>
            </view>
            <text class="p7-section__note num">
              {{ progressOf(state.editingSide).used }}/{{ progressOf(state.editingSide).total }}
            </text>
          </view>

          <view v-if="state.isRelayTemplate" class="lineup-item">
            <view class="lineup-item__head">
              <text class="lineup-item__name">接力顺序</text>
              <text class="team-item__meta">{{ state.relayMemberCount }} 棒</text>
            </view>
            <view
              v-for="(row, rowIndex) in relaySlotRows"
              :key="'relay-row-' + rowIndex"
              class="lineup-slot-row"
            >
              <view
                v-for="index in row"
                :key="'relay-' + index"
                class="lineup-slot"
                :class="{
                  'is-filled': !!relayMemberId(index),
                  'is-active': state.activeRelayIndex === index,
                }"
                hover-class="lineup-slot--pressed"
                @tap="setRelaySlot(index)"
              >
                <text>{{ relayMemberId(index) ? memberName(state.editingSide, relayMemberId(index)) : '第 ' + (index + 1) + ' 棒' }}</text>
              </view>
            </view>
          </view>

          <view v-else class="match-list">
            <view v-for="item in state.sortedItems" :key="'slot-' + item.itemCode" class="lineup-item">
              <view class="lineup-item__head">
                <text class="lineup-item__name">{{ item.itemName || item.itemCode }}</text>
                <text class="team-item__meta">{{ Number(item.playerCount || 1) }} 人</text>
              </view>
              <view class="lineup-item__slots">
                <view
                  v-for="index in Number(item.playerCount || 1)"
                  :key="'slot-' + item.itemCode + '-' + index"
                  class="lineup-slot"
                  :class="{
                    'is-filled': !!slotMemberId(item, index - 1),
                    'is-active': isActiveSlot(item, index - 1),
                  }"
                  hover-class="lineup-slot--pressed"
                  @tap="setSlot(item, index - 1)"
                >
                  <text>{{ slotMemberId(item, index - 1) ? memberName(state.editingSide, slotMemberId(item, index - 1)) : '选择' }}</text>
                </view>
              </view>
            </view>
          </view>
        </view>

        <view class="p7-section">
          <view class="p7-section__head">
            <view>
              <text class="eyebrow">ROSTER / 名册</text>
              <text class="p7-section__title display">{{ state.editingSide === 'left' ? leftTeamName : rightTeamName }}</text>
            </view>
            <text class="p7-section__note num">{{ pad2(state.currentMembers.length) }} MEMBERS</text>
          </view>

          <view v-if="!state.currentMembers.length" class="p7-state-card">
            <UiEmpty num="00" title="还没有队员" />
          </view>

          <view v-else class="lineup-roster">
            <view
              v-for="(member, index) in state.currentMembers"
              :key="member.id || index"
              class="lineup-member"
              :class="{
                'is-selected': controller.actions.isMemberSelected(member.id),
                'is-active': controller.actions.isMemberActive(member.id),
              }"
              @tap="pickMember(member)"
            >
              <text class="lineup-member__no num">{{ pad2(index + 1) }}</text>
              <text class="lineup-member__name">{{ member.name || '未命名' }}</text>
              <text v-if="member.captain" class="lineup-member__tag">队长</text>
              <text v-else-if="controller.actions.isMemberSelected(member.id)" class="lineup-member__tag">已选</text>
            </view>
          </view>
        </view>

        <view v-if="!state.readOnly" class="lineup-actions">
          <UiButton variant="paper" @tap="clearSide">清空本方</UiButton>
          <UiButton
            variant="accent"
            :loading="state.submitting"
            :disabled="!canSave"
            @tap="saveLineup"
          >
            保存名单
          </UiButton>
        </view>
      </template>
    </view>

    <UiModal
      :visible="state.pendingDecision === 'confirm-resume'"
      eyebrow="LINEUP / RESUME"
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
import { onBackPress, onLoad, onUnload } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import ManageHero from '@/components/manage/ManageHero.vue'
import LockOverlay from '@/components/tournament/LockOverlay.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiEmpty from '@/components/ui/UiEmpty.vue'
import UiError from '@/components/ui/UiError.vue'
import UiModal from '@/components/ui/UiModal.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useTournamentTeamLineupController } from '@/features/tournament-team-lineup/controller'
import { mockSaveTeamLineup, seedMockTeamLineup } from '@/pages/dev/mock-p7'
import { lineupProgress } from '@/pages/tournament/tournament-display'
import { MOCK_ENABLED } from '@/utils/demo'
import { balancedRows } from '@/utils/balanced-rows'
import { pad2 } from '@/utils/display'
import { toUserMessage } from '@/utils/user-message'

const controller = useTournamentTeamLineupController()
const { state } = controller

const mockMode = MOCK_ENABLED
const leftTeamName = computed(() => state.lineup?.leftTeam?.name || '主队')
const rightTeamName = computed(() => state.lineup?.rightTeam?.name || '客队')
const errorText = computed(() => toUserMessage(state.error, '加载名单失败'))
const leftProgress = computed(() => lineupProgress(state, 'left'))
const rightProgress = computed(() => lineupProgress(state, 'right'))
const relaySlotCount = computed(() => Number(state.relayMemberCount || 0))
const relaySlotRows = computed(() => balancedRows(
  Array.from({ length: relaySlotCount.value }, (_, index) => index),
  4,
))
const canSave = computed(() => (
  !state.readOnly
  && leftProgress.value.complete
  && rightProgress.value.complete
))
const lockVisible = computed(() => ['denied', 'lost'].includes(String(state.lock?.mode || '')))
const lockTitle = computed(() => state.lock?.title || '无法进入比赛')
const lockMessage = computed(() => state.lock?.message || '执裁权状态异常，请重试或返回。')
const lockRetryDisabled = computed(() => state.lock?.retryDisabled === true)
const lockRetrying = computed(() => state.lock?.retrying === true)

function progressOf(side) {
  return lineupProgress(state, side)
}

function memberName(side, memberId) {
  if (!memberId) return ''
  const list = side === 'left' ? state.leftMembers : state.rightMembers
  return list.find((member) => member.id === memberId)?.name || ''
}

function itemMembersText(item, side) {
  const ids = side === 'left' ? item.leftMemberIds : item.rightMemberIds
  const names = (Array.isArray(ids) ? ids : []).map((id) => memberName(side, id)).filter(Boolean)
  return names.length ? names.join(' / ') : '未填'
}

function slotMemberId(item, index) {
  const ids = state.editingSide === 'left' ? item.leftMemberIds : item.rightMemberIds
  return Array.isArray(ids) ? ids[index] || '' : ''
}

function relayMemberId(index) {
  const order = state.relayOrders?.[state.editingSide]
  return Array.isArray(order) ? order[index] || '' : ''
}

function isActiveSlot(item, index) {
  return state.activeSlot.itemCode === item.itemCode && Number(state.activeSlot.index) === Number(index)
}

function setSlot(item, index) {
  controller.actions.setActiveSlot(item.itemCode, index)
}

function setRelaySlot(index) {
  controller.actions.setActiveRelaySlot(index)
}

function pickMember(member) {
  controller.actions.pickMember(member)
}

function openEditor(side) {
  controller.actions.openEditor(side)
}

function clearAll() {
  controller.actions.clearLineup()
}

function clearSide() {
  controller.actions.clearCurrentSide()
}

function acknowledgeResume() {
  controller.actions.acknowledgeResume()
}

function handleBack() {
  controller.actions.handleBack()
}

function reload() {
  if (mockMode) {
    seedMockTeamLineup(state, { relay: state.isRelayTemplate })
    return
  }
  controller.actions.retry()
}

async function saveLineup() {
  if (mockMode) {
    const result = mockSaveTeamLineup(state)
    if (!result.ok) return
    showUiToast('对阵名单已保存')
    setTimeout(() => {
      if (getCurrentPages().length > 1) {
        uni.navigateBack()
      } else {
        uni.redirectTo({
          url: '/pages/tournament/team-match?mock=1&tournamentId=' + encodeURIComponent(state.tournamentId)
            + '&matchId=' + encodeURIComponent(state.matchId)
            + '&divisionId=' + encodeURIComponent(state.divisionId),
        })
      }
    }, 350)
    return
  }
  await controller.actions.saveLineup()
}

function retryLock() {
  controller.actions.retryLock()
}

function backFromLock() {
  controller.actions.backFromLock()
}

onLoad((options = {}) => {
  if (mockMode) {
    seedMockTeamLineup(state, { relay: options?.relay === '1' })
    if (options?.step === 'editor') {
      controller.actions.openEditor(options?.side === 'right' ? 'right' : 'left')
    }
    return
  }
  controller.onLoad(options)
})

onBackPress(() => controller.onBackPress())

onUnload(() => {
  if (!mockMode) controller.actions.onUnload()
})
</script>
