<template>
  <AppShell>
    <ManageHero
      :ghost="pad2(teams.length)"
      eyebrow="ROSTER / LIST"
      :title="noun"
      topbar-title="名单"
      @back="goBack"
    >
      <template #meta>
        <text class="manage-meta__name">{{ state.tournamentName || '赛事名单' }}</text>
        <view v-if="!state.canEdit && !state.loading" class="manage-meta__tag">只读</view>
      </template>
    </ManageHero>

    <view class="manage-body">
      <view class="manage-section">
        <view class="manage-section__head">
          <view>
            <text class="eyebrow">ENTRIES</text>
            <text class="manage-section__title display">名单</text>
          </view>
          <text class="manage-section__note num">{{ pad2(teams.length) }} ENTRIES</text>
        </view>

        <view v-if="state.loading" class="manage-list">
          <view v-for="index in 3" :key="index" class="manage-state-card">
            <UiSkeleton :lines="2" />
          </view>
        </view>

        <view v-else-if="state.error" class="manage-state-card">
          <UiError
            code="!"
            title="名单没有拿到"
            :description="errorText"
            action-text="重新加载"
            @action="reload"
          />
        </view>

        <view v-else-if="!teams.length" class="manage-state-card">
          <UiEmpty :num="'00'" :title="emptyTitle" />
        </view>

        <view v-else class="manage-list">
          <view
            v-for="(team, index) in teams"
            :key="team.id || index"
            class="roster-row-lift lift"
          >
            <view class="roster-row" hover-class="roster-row--pressed" @tap="openRow(team)">
              <view class="roster-row__index">
                <text class="roster-row__no num">{{ pad2(index + 1) }}</text>
              </view>

              <view class="roster-row__body">
                <view class="roster-row__head">
                  <text class="roster-row__name display-dynamic">{{ team.name || '未命名' }}</text>
                  <view v-if="team.seedRank" class="roster-row__seed">种子 {{ pad2(team.seedRank) }}</view>
                </view>
                <text v-if="isTeam" class="roster-row__meta">{{ teamMeta(team) || '0 人' }}</text>
              </view>

              <view class="roster-row__side">
                <view
                  v-if="canEdit && (isTeam || canRename)"
                  class="roster-row__icon"
                  hover-class="roster-row__icon--pressed"
                  @tap.stop="openEdit(team)"
                >
                  <UiIcon name="edit" :size="15" tone="muted" />
                </view>
                <UiIcon v-else-if="isTeam" name="arrowRight" :size="16" tone="muted" />
              </view>
            </view>
          </view>
        </view>
      </view>
    </view>

    <UiModal
      :visible="renameOpen"
      eyebrow="ROSTER / RENAME"
      :title="renameTitle"
      @close="closeRename"
    >
      <view class="manage-modal">
        <UiField label="姓名">
          <UiInput v-model="renameDraft" :maxlength="16" placeholder="姓名" />
        </UiField>
        <text v-if="renameError" class="field-error">{{ renameError }}</text>
      </view>
      <template #foot>
        <UiButton variant="sand" @tap="closeRename">取消</UiButton>
        <UiButton variant="accent" :loading="renaming" @tap="submitRename">保存</UiButton>
      </template>
    </UiModal>
  </AppShell>
</template>

<script setup>
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import ManageHero from '@/components/manage/ManageHero.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiEmpty from '@/components/ui/UiEmpty.vue'
import UiError from '@/components/ui/UiError.vue'
import UiField from '@/components/ui/UiField.vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import UiInput from '@/components/ui/UiInput.vue'
import UiModal from '@/components/ui/UiModal.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useManageTeamsController } from '@/features/manage-teams/controller'
import { mockRenameParticipant, seedMockTeams } from '@/pkg-manage/mock-manage'
import {
  canRenameParticipant,
  rosterEmptyTitle,
  rosterNoun,
  teamMemberMeta,
} from '@/pkg-manage/utils/roster'
import { MOCK_ENABLED } from '@/utils/demo'
import { pad2 } from '@/utils/display'
import { toUserMessage } from '@/utils/user-message'

const controller = useManageTeamsController()
const { state } = controller

const mockMode = MOCK_ENABLED
const individualMode = ref(false)
const renameOpen = ref(false)
const renameTarget = ref(null)
const renameDraft = ref('')
const renameError = ref('')
const renaming = ref(false)

const noun = computed(() => rosterNoun(state.participantType))
const isTeam = computed(() => (mockMode ? Number(state.participantType) === 1 : controller.isTeam.value))
const canEdit = computed(() => !!state.canEdit)
const canRename = computed(() => !isTeam.value && canRenameParticipant(state))
const teams = computed(() => (Array.isArray(state.teams) ? state.teams : []))
const emptyTitle = computed(() => rosterEmptyTitle(state.participantType))
const errorText = computed(() => toUserMessage(state.error, '加载名单失败'))
const renameTitle = computed(() => `修改${noun.value}`)

function teamMeta(team) {
  return teamMemberMeta({
    memberCount: team.memberCount,
    members: team.members,
    captainName: team.captainName,
  })
}

function goBack() {
  controller.actions.goBack()
}

function reload() {
  if (mockMode) {
    seedMockTeams(state, { individual: individualMode.value })
    return
  }
  controller.actions.loadTeams()
}

function openRow(team) {
  if (isTeam.value) {
    controller.actions.openTeam(team)
    return
  }
  if (canRename.value) openRename(team)
}

function openEdit(team) {
  if (isTeam.value) {
    controller.actions.openTeamEdit(team)
    return
  }
  if (canRename.value) openRename(team)
}

function openRename(team) {
  if (!team?.id) return
  renameTarget.value = team
  renameDraft.value = team.name || ''
  renameError.value = ''
  renameOpen.value = true
}

function closeRename() {
  if (renaming.value) return
  renameOpen.value = false
  renameTarget.value = null
  renameError.value = ''
}

async function submitRename() {
  if (!renameTarget.value || renaming.value) return
  renaming.value = true
  renameError.value = ''
  const result = mockMode
    ? mockRenameParticipant(state, renameTarget.value, renameDraft.value)
    : await controller.actions.renamePlayer(renameTarget.value, renameDraft.value)
  renaming.value = false
  if (!result?.ok) {
    renameError.value = toUserMessage(result?.error, '保存失败')
    return
  }
  renameOpen.value = false
  renameTarget.value = null
  showUiToast('已保存')
}

let pendingRefresh = false

onLoad((options = {}) => {
  individualMode.value = mockMode
    && String(options?.id || '') !== 'mock-2'
  if (mockMode) {
    seedMockTeams(state, { individual: individualMode.value })
    return
  }
  controller.onLoad(options)
})

onShow(() => {
  if (pendingRefresh) {
    if (mockMode) seedMockTeams(state, { individual: individualMode.value })
    else controller.actions.loadTeams()
  }
  pendingRefresh = true
})
</script>
