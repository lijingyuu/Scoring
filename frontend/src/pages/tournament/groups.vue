<template>
  <AppShell :padded="true">
    <ManageHero
      :ghost="pad2(groupCount)"
      eyebrow="GROUPS / SCHEDULE"
      title="赛程"
      topbar-title="赛程"
      @back="goBack"
    >
      <template #meta>
        <text class="manage-meta__name">{{ state.info.name || '赛事赛程' }}</text>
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
          title="赛程没有拿到"
          :description="errorText"
          action-text="重新加载"
          @action="reload"
        />
      </view>

      <template v-else>
        <view class="p7-metrics">
          <view class="p7-metric">
            <text class="p7-metric__num">{{ pad2(groupCount) }}</text>
            <text class="p7-metric__label">组别 / GROUPS</text>
          </view>
          <view class="p7-metric">
            <text class="p7-metric__num">{{ pad2(playerCount) }}</text>
            <text class="p7-metric__label">参赛 / PLAYERS</text>
          </view>
          <view class="p7-metric">
            <text class="p7-metric__num">{{ qualifierText }}</text>
            <text class="p7-metric__label">出线 / QUALIFY</text>
          </view>
        </view>

        <DivisionTabs
          :divisions="state.divisions"
          :active-id="state.divisionId"
          @switch="switchDivision"
        />

        <view class="p7-tabs">
          <view
            v-for="item in tabs"
            :key="item.id"
            class="p7-tab"
            :class="{ 'is-on': tab === item.id }"
            @tap="tab = item.id"
          >
            <text>{{ item.label }}</text>
          </view>
        </view>

        <template v-if="tab === 'standings'">
          <view v-if="groups.length > 1" class="group-picker">
            <view
              v-for="group in groups"
              :key="group.groupNo"
              class="group-chip"
              :class="{ 'is-on': activeGroupNo === group.groupNo }"
              @tap="activeGroupNo = group.groupNo"
            >
              <text>{{ groupLabel(group.groupNo) }}</text>
            </view>
          </view>

          <view v-if="!activeStandings.length" class="p7-state-card">
            <UiEmpty num="00" title="还没有排名" />
          </view>

          <view v-else class="standings-card">
            <view class="standing-head">
              <text class="standing-rank">#</text>
              <text class="standing-name">名称</text>
              <text
                v-for="column in standingColumns"
                :key="column.key"
                class="standing-cell"
              >{{ column.label }}</text>
            </view>
            <view
              v-for="standing in activeStandings"
              :key="standing.playerId"
              class="standing-row"
              :class="{ 'is-qualified': standing.qualified }"
            >
              <text class="standing-rank">{{ controller.actions.getStandingRankText(standing) }}</text>
              <view class="standing-name">
                <text>{{ standing.playerName || '未命名' }}</text>
                <text v-if="standing.tieUnresolved" class="standing-tag standing-tag--tie">并列</text>
                <text v-else-if="standing.qualified" class="standing-tag">出线</text>
              </view>
              <text
                v-for="column in standingColumns"
                :key="column.key"
                class="standing-cell"
              >{{ controller.actions.getStandingCellText(standing, column.key) }}</text>
            </view>
          </view>
        </template>

        <template v-else-if="tab === 'schedule'">
          <view v-if="groups.length > 1" class="group-picker">
            <view
              v-for="group in groups"
              :key="group.groupNo"
              class="group-chip"
              :class="{ 'is-on': activeGroupNo === group.groupNo }"
              @tap="activeGroupNo = group.groupNo"
            >
              <text>{{ groupLabel(group.groupNo) }}</text>
            </view>
          </view>

          <view v-if="!activeRounds.length" class="p7-state-card">
            <UiEmpty num="00" title="还没有赛程" />
          </view>

          <template v-else>
            <view v-for="round in activeRounds" :key="round.roundNum">
              <view class="round-head">
                <view class="round-head__line" />
                <text class="round-head__text">ROUND {{ pad2(round.roundNum) }}</text>
              </view>
              <view class="match-list">
                <view
                  v-for="match in round.matches"
                  :key="idOf(match)"
                  class="match-card"
                  hover-class="match-card--pressed"
                  @tap="openMatch(match)"
                >
                  <view class="match-main">
                    <view class="match-teams">
                      <text class="match-team">{{ playerName(leftId(match)) }}</text>
                      <text class="match-score">{{ scoreText(match) }}</text>
                      <text class="match-team match-team--right">{{ playerName(rightId(match)) }}</text>
                    </view>
                    <view class="match-meta">
                      <UiStatus :tone="statusTone(match.status)" :label="statusLabel(match.status)" :pulse="false" />
                      <text v-if="Number(match.matchRole || 0) === 1">第三名</text>
                    </view>
                  </view>
                  <view class="match-action match-action--accent" @tap.stop="openMatch(match)">
                    <text>{{ matchAction(match) }}</text>
                  </view>
                </view>
              </view>
            </view>
          </template>

          <view v-if="state.info.knockoutGenerated" class="lineup-actions">
            <UiButton variant="paper" block @tap="openBracket">查看签表</UiButton>
          </view>
        </template>

        <template v-else>
          <view class="p7-section">
            <view class="p7-section__head">
              <view>
                <text class="eyebrow">RANKING / RULE</text>
                <text class="p7-section__title display">排名规则</text>
              </view>
              <text v-if="rankingLocked" class="p7-section__note">已锁定</text>
            </view>
            <view class="p7-state-card">
              <text class="team-item__name">{{ rankingTemplateName }}</text>
              <text class="team-item__members">{{ rankingSummary || '按默认规则' }}</text>
              <view class="lineup-actions">
                <UiButton
                  v-if="!rankingLocked"
                  variant="sand"
                  size="sm"
                  :disabled="!state.canUpdateRankingConfig"
                  @tap="rankingOpen = true"
                >
                  修改规则
                </UiButton>
                <UiButton
                  v-if="!rankingLocked"
                  variant="sand"
                  size="sm"
                  :disabled="!state.canUpdateRankingConfig"
                  @tap="openCustomRanking"
                >
                  自定义排名
                </UiButton>
              </view>
            </view>
          </view>

          <view class="p7-section">
            <view class="p7-section__head">
              <view>
                <text class="eyebrow">KNOCKOUT / DRAW</text>
                <text class="p7-section__title display">淘汰赛</text>
              </view>
              <text class="p7-section__note num">{{ pad2(state.info.knockoutSlots || 0) }} SLOTS</text>
            </view>
            <view class="p7-state-card">
              <text class="team-item__name">
                {{ state.info.knockoutGenerated ? '签表已生成' : groupStageText }}
              </text>
              <text class="team-item__members">
                {{ state.standings.allGroupMatchesFinished ? '小组赛已全部结束' : '小组赛尚未全部结束' }}
              </text>
              <view class="lineup-actions">
                <UiButton
                  v-if="state.info.knockoutGenerated"
                  variant="accent"
                  size="sm"
                  @tap="openBracket"
                >
                  查看签表
                </UiButton>
                <UiButton
                  v-else
                  variant="accent"
                  size="sm"
                  :disabled="!canOpenKnockout"
                  @tap="openPreview"
                >
                  淘汰赛预览
                </UiButton>
              </view>
            </view>
          </view>

          <view v-if="state.unresolvedQualificationGroups.length" class="p7-section">
            <view class="p7-section__head">
              <view>
                <text class="eyebrow">QUALIFY / TIE</text>
                <text class="p7-section__title display">出线确认</text>
              </view>
              <text class="p7-section__note num">{{ pad2(state.unresolvedQualificationGroups.length) }} GROUPS</text>
            </view>
            <view class="p7-state-card">
              <text class="team-item__members">存在并列，需要选择出线名额。</text>
              <view class="lineup-actions">
                <UiButton variant="accent" size="sm" @tap="openQualification">选择出线</UiButton>
              </view>
            </view>
          </view>
        </template>
      </template>
    </view>

    <UiModal
      :visible="rankingOpen"
      eyebrow="RANKING / RULE"
      title="排名规则"
      @close="rankingOpen = false"
    >
      <view class="p7-modal-list">
        <view
          v-for="choice in rankingChoices"
          :key="choice.value"
          class="p7-choice"
          :class="{ 'is-on': state.rankingConfig.template === choice.value }"
          @tap="chooseRanking(choice)"
        >
          <text class="p7-choice__name">{{ choice.name }}</text>
          <text v-if="choice.desc" class="p7-choice__desc">{{ choice.desc }}</text>
        </view>
      </view>
    </UiModal>

    <UiModal
      :visible="!!state.pendingRankingChange"
      eyebrow="RANKING / CONFIRM"
      title="修改排名规则？"
      @close="cancelRankingChange"
    >
      <view class="p7-modal-list">
        <text class="team-item__members">
          {{ rankingChangeText }}
        </text>
      </view>
      <template #foot>
        <UiButton variant="sand" @tap="cancelRankingChange">取消</UiButton>
        <UiButton variant="accent" :loading="state.rankingConfigSaving" @tap="confirmRankingChange">确认</UiButton>
      </template>
    </UiModal>

    <UiModal
      :visible="previewOpen"
      wide
      eyebrow="KNOCKOUT / PREVIEW"
      title="淘汰赛预览"
      @close="previewOpen = false"
    >
      <view class="p7-modal-list">
        <view class="p7-mode-row">
          <view
            v-for="mode in previewModes"
            :key="mode.id"
            class="group-chip"
            :class="{ 'is-on': state.knockoutPreviewMode === mode.id }"
            @tap="setPreviewMode(mode.id)"
          >
            <text>{{ mode.label }}</text>
          </view>
        </view>

        <view class="p7-preview-grid">
          <view
            v-for="(match, matchIndex) in state.knockoutPreviewWorkingMatches"
            :key="'preview-' + matchIndex"
            class="p7-preview-match"
          >
            <view
              v-for="side in ['left', 'right']"
              :key="side"
              class="p7-preview-slot"
              :class="{ 'is-on': selectedPreviewSlot === (matchIndex * 2 + (side === 'left' ? 0 : 1)) }"
              @tap="selectPreviewSlot(matchIndex * 2 + (side === 'left' ? 0 : 1))"
            >
              <text>{{ previewSlotName(match, side) }}</text>
            </view>
          </view>
        </view>
      </view>
      <template #foot>
        <UiButton variant="sand" @tap="previewOpen = false">取消</UiButton>
        <UiButton variant="accent" :loading="state.knockoutGenerating" :disabled="!canGenerateKnockout" @tap="generateKnockout">生成</UiButton>
      </template>
    </UiModal>

    <UiModal
      :visible="qualificationOpen"
      wide
      eyebrow="QUALIFY / SELECT"
      title="出线确认"
      @close="qualificationOpen = false"
    >
      <scroll-view scroll-y class="p7-modal-scroll">
        <view
          v-for="group in state.unresolvedQualificationGroups"
          :key="'qual-' + group.groupNo"
          class="p7-qual-group"
        >
          <text class="p7-qual-group__title">{{ groupLabel(group.groupNo) }} · 还需 {{ group.remainingSlots }} 人</text>
          <view
            v-for="candidate in group.candidates"
            :key="candidate.playerId"
            class="p7-choice"
            :class="{ 'is-on': isQualificationSelected(group.groupNo, candidate.playerId) }"
            @tap="toggleQualification(group.groupNo, candidate.playerId)"
          >
            <text class="p7-choice__name">{{ candidate.playerName }}</text>
          </view>
        </view>
      </scroll-view>
      <template #foot>
        <UiButton variant="sand" @tap="qualificationOpen = false">取消</UiButton>
        <UiButton variant="accent" :loading="state.qualificationSaving" :disabled="!state.qualificationSelectionComplete" @tap="confirmQualification">确认</UiButton>
      </template>
    </UiModal>

    <UiModal
      :visible="upgradeOpen"
      eyebrow="REFEREE / ADMIN"
      title="需要赛务权限"
      @close="closeUpgrade"
    >
      <view class="p7-modal-list">
        <UiField label="赛务编排密码">
          <UiInput v-model="upgradePassword" :maxlength="24" password placeholder="请输入密码" />
        </UiField>
      </view>
      <template #foot>
        <UiButton variant="sand" @tap="closeUpgrade">取消</UiButton>
        <UiButton variant="accent" :loading="state.refereeUpgradeLoading" @tap="submitUpgrade">验证</UiButton>
      </template>
    </UiModal>
  </AppShell>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { onLoad, onPullDownRefresh, onShareAppMessage, onShareTimeline, onShow } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import ManageHero from '@/components/manage/ManageHero.vue'
import DivisionTabs from '@/components/tournament/DivisionTabs.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiEmpty from '@/components/ui/UiEmpty.vue'
import UiError from '@/components/ui/UiError.vue'
import UiField from '@/components/ui/UiField.vue'
import UiInput from '@/components/ui/UiInput.vue'
import UiModal from '@/components/ui/UiModal.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import UiStatus from '@/components/ui/UiStatus.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useTournamentGroupsController } from '@/features/tournament-groups/controller'
import {
  mockApplyRankingTemplate,
  mockChangeGroupDivision,
  mockGenerateKnockout,
  mockPreviewKnockout,
  seedMockGroups,
} from '@/pages/dev/mock-p7'
import { groupLabel } from '@/pages/tournament/tournament-display'
import { MOCK_ENABLED } from '@/utils/demo'
import { pad2, statusLabel, statusTone } from '@/utils/display'
import { toUserMessage } from '@/utils/user-message'

const controller = useTournamentGroupsController()
const { state } = controller

const mockMode = MOCK_ENABLED
const tabs = [
  { id: 'standings', label: '积分榜' },
  { id: 'schedule', label: '赛程' },
  { id: 'arrange', label: '编排' },
]
const tab = ref('standings')
const activeGroupNo = ref(1)
const rankingOpen = ref(false)
const previewOpen = ref(false)
const qualificationOpen = ref(false)
const upgradeOpen = ref(false)
const upgradePassword = ref('')
const selectedPreviewSlot = ref(-1)
const previewModes = [
  { id: 'STANDARD_CROSS', label: '标准交叉' },
  { id: 'RANDOM_DRAW', label: '随机抽签' },
  { id: 'MANUAL', label: '手动换位' },
]

const groups = computed(() => (Array.isArray(state.groups) ? state.groups : []))
const groupCount = computed(() => groups.value.length)
const playerCount = computed(() => groups.value.reduce(
  (sum, group) => sum + (Array.isArray(group.players) ? group.players.length : 0),
  0,
))
const divisionName = computed(() => {
  const found = state.divisions.find((division) => String(division.divisionId) === String(state.divisionId))
  return found?.name || state.info.divisionName || ''
})
const errorText = computed(() => toUserMessage(state.error, '赛程加载失败'))
const qualifierText = computed(() => {
  const value = Number(state.standings.qualifiersPerGroup || state.info.qualifiersPerGroup || 0)
  return value > 0 ? String(value) : '—'
})
const activeStandings = computed(() => controller.actions.getStandings(activeGroupNo.value))
const standingColumns = computed(() => state.standingColumns || [])
const activeGroup = computed(() => groups.value.find(
  (group) => Number(group.groupNo) === Number(activeGroupNo.value),
) || {
  matches: [],
})
const activeRounds = computed(() => controller.actions.groupRounds(activeGroup.value.matches))

const rankingChoices = computed(() => controller.actions.getRankingTemplateChoices())
const rankingTemplateName = computed(() => {
  const current = state.rankingConfig?.template
  const found = rankingChoices.value.find((choice) => choice.value === current)
  return found?.name || '默认规则'
})
const rankingSummary = computed(() => state.rankingCustomSummary || '')
const rankingLocked = computed(() => state.rankingConfigLocked === true)
const rankingChangeText = computed(() => {
  const pending = state.pendingRankingChange
  if (!pending) return ''
  const found = rankingChoices.value.find((choice) => choice.value === pending.template)
  return `切换为「${found?.name || pending.template}」？`
})
const canOpenKnockout = computed(() => state.canOpenKnockout === true)
const canGenerateKnockout = computed(() => state.canGenerateKnockout === true)
const groupStageText = computed(() => (
  state.standings.allGroupMatchesFinished ? '可以生成签表' : '等待小组赛结束'
))

watch(() => state.groups.length, () => {
  if (!groups.value.some((group) => Number(group.groupNo) === Number(activeGroupNo.value))) {
    activeGroupNo.value = Number(groups.value[0]?.groupNo || 1)
  }
})

watch(() => state.pendingDecision, (value) => {
  if (value === 'confirm-qualification') {
    controller.actions.beginQualificationSelection()
    qualificationOpen.value = true
  }
  if (value === 'upgrade-referee') {
    upgradeOpen.value = true
  }
})

function goBack() {
  controller.actions.goBack()
}

function reload() {
  if (mockMode) {
    seedMockGroups(state, { divisionId: state.divisionId })
    activeGroupNo.value = 1
    return
  }
  controller.actions.loadData(state.tournamentId)
}

function switchDivision(division) {
  if (mockMode) {
    mockChangeGroupDivision(state, division?.divisionId)
  } else {
    controller.actions.switchDivision(division)
  }
  activeGroupNo.value = 1
  tab.value = 'standings'
}

function idOf(match) {
  return match?.id || match?.matchId || match?.match_id || ''
}

function leftId(match) {
  return match?.leftPlayerId ?? match?.left_player_id ?? ''
}

function rightId(match) {
  return match?.rightPlayerId ?? match?.right_player_id ?? ''
}

function playerName(playerId) {
  return controller.actions.getPlayerName(playerId)
}

function scoreText(match) {
  const display = match?.scoreDisplay ?? match?.score_display ?? ''
  return display || 'VS'
}

function matchAction(match) {
  const status = Number(match?.status || 0)
  if (status === 2 || status === 3) return '战报'
  if (state.info.archived) return '只读'
  if (status === 1) return '继续'
  return '开赛'
}

function openMatch(match) {
  if (mockMode) {
    const status = Number(match?.status || 0)
    if (status === 2 || status === 3) {
      uni.navigateTo({ url: '/pages/tournament/individual-record?matchId=' + encodeURIComponent(idOf(match)) })
      return
    }
    uni.navigateTo({ url: '/pages/scoreboard/index?playerCount=1&matchId=' + encodeURIComponent(idOf(match)) })
    return
  }
  controller.actions.openMatch(match)
}

function openBracket() {
  let url = '/pages/tournament/bracket?id=' + encodeURIComponent(state.tournamentId)
  if (state.divisionId) url += '&divisionId=' + encodeURIComponent(state.divisionId)
  uni.navigateTo({ url })
}

function openCustomRanking() {
  controller.actions.openCustomRanking()
}

function chooseRanking(choice) {
  if (!choice?.value) return
  if (choice.value === 'CUSTOM') {
    rankingOpen.value = false
    openCustomRanking()
    return
  }
  if (state.rankingConfig?.template === choice.value) {
    rankingOpen.value = false
    return
  }
  if (controller.actions.requestRankingTemplateChange(choice.value)) {
    rankingOpen.value = false
  }
}

function cancelRankingChange() {
  controller.actions.cancelRankingChange()
}

async function confirmRankingChange() {
  if (mockMode) {
    const pending = state.pendingRankingChange
    const result = mockApplyRankingTemplate(state, pending?.template)
    if (result.ok) showUiToast('排名规则已更新')
    return
  }
  const ok = await controller.actions.confirmRankingChange()
  if (ok) showUiToast('排名规则已更新')
}

async function openPreview() {
  if (mockMode) {
    mockPreviewKnockout(state)
    previewOpen.value = true
    return
  }
  const ok = await controller.actions.loadKnockoutPreview()
  if (ok) previewOpen.value = true
}

function setPreviewMode(mode) {
  controller.actions.setKnockoutPreviewMode(mode)
}

function selectPreviewSlot(index) {
  if (selectedPreviewSlot.value < 0) {
    selectedPreviewSlot.value = index
    return
  }
  if (selectedPreviewSlot.value === index) {
    selectedPreviewSlot.value = -1
    return
  }
  controller.actions.swapPreviewSlots(selectedPreviewSlot.value, index)
  selectedPreviewSlot.value = -1
}

function previewSlotName(match, side) {
  const player = side === 'left' ? match?.leftPlayer : match?.rightPlayer
  return player?.playerName || '待定'
}

async function generateKnockout() {
  if (mockMode) {
    mockGenerateKnockout(state)
    previewOpen.value = false
    showUiToast('已生成淘汰赛')
    return
  }
  const ok = await controller.actions.generateKnockout()
  if (ok) {
    previewOpen.value = false
    showUiToast('已生成淘汰赛')
  }
}

function openQualification() {
  controller.actions.beginQualificationSelection()
  qualificationOpen.value = true
}

function toggleQualification(groupNo, playerId) {
  controller.actions.toggleQualificationCandidate(groupNo, playerId)
}

function isQualificationSelected(groupNo, playerId) {
  return (state.qualificationSelections[groupNo] || []).includes(playerId)
}

async function confirmQualification() {
  const ok = await controller.actions.confirmQualificationSelection()
  if (ok) {
    qualificationOpen.value = false
    showUiToast('出线名单已确认')
  }
}

function closeUpgrade() {
  upgradeOpen.value = false
  upgradePassword.value = ''
  controller.actions.cancelDecision()
}

async function submitUpgrade() {
  const role = await controller.actions.upgradeRefereeRole(upgradePassword.value)
  if (role === 'ADMIN') {
    upgradeOpen.value = false
    upgradePassword.value = ''
  }
}

let pendingRefresh = false

onLoad((options = {}) => {
  if (mockMode) {
    seedMockGroups(state, { divisionId: options?.divisionId })
    if (['standings', 'schedule', 'arrange'].includes(options?.tab)) {
      tab.value = options.tab
    }
    if (options?.modal === 'ranking') rankingOpen.value = true
    if (options?.modal === 'preview') {
      mockPreviewKnockout(state)
      previewOpen.value = true
    }
    return
  }
  controller.onLoad(options)
})

onShow(() => {
  if (mockMode) {
    const consumed = controller.actions.consumeCustomRankingResult()
    if (consumed) return
    if (pendingRefresh) seedMockGroups(state, { divisionId: state.divisionId })
    pendingRefresh = true
    return
  }
  if (pendingRefresh) controller.onShow()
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
