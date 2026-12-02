<template>
  <AppShell>
    <ManageHero
      :ghost="pad2(state.members.length)"
      eyebrow="ROSTER / EDIT"
      title="编辑队伍"
      topbar-title="编辑队伍"
      @back="goBack"
    >
      <template #meta>
        <text class="manage-meta__name">{{ state.teamNameInput || '队伍' }}</text>
        <view class="manage-meta__tag">{{ state.members.length }} 人</view>
      </template>
    </ManageHero>

    <view class="manage-body">
      <view v-if="state.loading" class="manage-state-card">
        <UiSkeleton :lines="4" />
      </view>

      <view v-else-if="state.error" class="manage-state-card">
        <UiError
          code="!"
          title="队伍没有拿到"
          :description="errorText"
          action-text="重新加载"
          @action="reload"
        />
      </view>

      <template v-else>
        <text v-if="actionError" class="manage-error">{{ actionError }}</text>

        <view class="edit-card">
          <view class="edit-name-row">
            <UiField label="队伍名称">
              <UiInput v-model="state.teamNameInput" :maxlength="30" placeholder="队伍名称" />
            </UiField>
            <UiButton variant="paper" size="sm" :loading="state.saving" @tap="saveName">保存</UiButton>
          </view>
        </view>

        <view class="manage-section">
          <view class="manage-section__head">
            <view>
              <text class="eyebrow">MEMBERS</text>
              <text class="manage-section__title display">队员</text>
            </view>
            <text class="manage-section__note num">{{ pad2(state.members.length) }} MEMBERS</text>
          </view>

          <view v-if="!sortedMembers.length" class="manage-state-card">
            <UiEmpty num="00" title="还没有队员" />
          </view>

          <view v-else class="member-list">
            <template v-for="(member, index) in sortedMembers" :key="member.id || index">
              <view v-if="state.memberDraft.memberId !== member.id" class="member-row">
                <view class="member-row__no">
                  <text class="num">{{ memberNumberText(member, index, state.volleyball) }}</text>
                </view>
                <view class="member-row__body">
                  <text class="member-row__name">{{ member.name || '未命名' }}</text>
                  <view v-if="tagsFor(member).length" class="member-row__tags">
                    <view
                      v-for="tag in tagsFor(member)"
                      :key="tag"
                      class="member-tag"
                      :class="{ 'member-tag--accent': tag === '队长' }"
                    >
                      <text>{{ tag }}</text>
                    </view>
                  </view>
                </view>
                <view class="member-row__actions">
                  <view class="member-action" hover-class="member-action--pressed" @tap="startEdit(member)">
                    <text>编辑</text>
                  </view>
                  <view
                    v-if="!member.captain"
                    class="member-action"
                    hover-class="member-action--pressed"
                    @tap="setCaptain(member)"
                  >
                    <text>队长</text>
                  </view>
                  <view
                    class="member-action member-action--danger"
                    hover-class="member-action--pressed"
                    @tap="requestRemove(member)"
                  >
                    <text>移除</text>
                  </view>
                </view>
              </view>

              <view v-else class="member-row__edit">
                <view class="member-edit">
                  <UiInput
                    v-model="state.memberDraft.name"
                    class="member-edit__name"
                    :maxlength="16"
                    placeholder="姓名"
                  />
                  <UiInput
                    v-if="state.volleyball"
                    v-model="state.memberDraft.jerseyNumber"
                    class="member-edit__no"
                    type="number"
                    :maxlength="3"
                    placeholder="号码"
                  />
                </view>
                <view class="member-edit__actions">
                  <UiButton variant="sand" size="sm" @tap="cancelEdit">取消</UiButton>
                  <UiButton variant="accent" size="sm" :loading="state.saving" @tap="saveEdit">保存</UiButton>
                </view>
              </view>
            </template>
          </view>
        </view>

        <view class="add-card">
          <view class="add-card__head">
            <text class="add-card__title display">添加队员</text>
          </view>
          <view class="add-card__row">
            <UiField label="姓名" class="add-card__name">
              <UiInput v-model="state.newMember.name" :maxlength="16" placeholder="姓名" />
            </UiField>
            <UiField v-if="state.volleyball" label="号码" class="add-card__no">
              <UiInput v-model="state.newMember.jerseyNumber" type="number" :maxlength="3" placeholder="号码" />
            </UiField>
          </view>
          <view class="add-card__foot">
            <view
              v-if="state.volleyball"
              class="toggle-chip"
              :class="{ 'is-on': state.newMember.libero }"
              hover-class="member-action--pressed"
              @tap="state.newMember.libero = !state.newMember.libero"
            >
              <text>自由人</text>
            </view>
            <UiButton variant="accent" size="sm" :loading="state.saving" @tap="addMember">添加</UiButton>
          </view>
        </view>
      </template>
    </view>

    <UiModal
      :visible="!!state.pendingDecision"
      eyebrow="ROSTER / REMOVE"
      title="删除队员？"
      @close="cancelPending"
    >
      <view class="manage-modal">
        <text class="manage-modal__text">{{ state.pendingDecision?.message }}</text>
      </view>
      <template #foot>
        <UiButton variant="sand" @tap="cancelPending">取消</UiButton>
        <UiButton variant="danger" :loading="state.saving" @tap="confirmRemove">删除</UiButton>
      </template>
    </UiModal>
  </AppShell>
</template>

<script setup>
import { computed, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import ManageHero from '@/components/manage/ManageHero.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiEmpty from '@/components/ui/UiEmpty.vue'
import UiError from '@/components/ui/UiError.vue'
import UiField from '@/components/ui/UiField.vue'
import UiInput from '@/components/ui/UiInput.vue'
import UiModal from '@/components/ui/UiModal.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useManageTeamEditController } from '@/features/manage-team-edit/controller'
import {
  mockAddMember,
  mockRemoveMember,
  mockSaveMemberEdit,
  mockSaveTeamName,
  mockSetCaptain,
  seedMockTeamEdit,
} from '@/pkg-manage/mock-manage'
import { memberNumberText, memberTags } from '@/pkg-manage/utils/roster'
import { MOCK_ENABLED } from '@/utils/demo'
import { pad2 } from '@/utils/display'
import { toUserMessage } from '@/utils/user-message'

const controller = useManageTeamEditController()
const { state, sortedMembers } = controller

const mockMode = MOCK_ENABLED
const actionError = ref('')
const errorText = computed(() => toUserMessage(state.error, '加载队伍失败'))

function tagsFor(member) {
  return memberTags(member, state.volleyball)
}

function goBack() {
  controller.actions.goBack()
}

function reload() {
  if (mockMode) {
    seedMockTeamEdit(state, state.participantId)
    return
  }
  controller.actions.loadTeam()
}

function beginAction() {
  actionError.value = ''
}

function fail(result, fallback) {
  actionError.value = toUserMessage(result?.error, fallback)
}

async function saveName() {
  beginAction()
  const result = mockMode
    ? mockSaveTeamName(state, state.teamNameInput)
    : await controller.actions.saveTeamName()
  if (!result?.ok) return fail(result, '保存失败')
  showUiToast('已保存')
}

async function addMember() {
  beginAction()
  const result = mockMode
    ? mockAddMember(state, state.newMember)
    : await controller.actions.addMember()
  if (!result?.ok) return fail(result, '添加失败')
  state.newMember.name = ''
  state.newMember.jerseyNumber = ''
  state.newMember.libero = false
  showUiToast('已添加')
}

function startEdit(member) {
  beginAction()
  controller.actions.startMemberEdit(member)
}

function cancelEdit() {
  beginAction()
  controller.actions.cancelMemberEdit()
}

async function saveEdit() {
  beginAction()
  const result = mockMode
    ? mockSaveMemberEdit(state, state.memberDraft)
    : await controller.actions.saveMemberEdit()
  if (!result?.ok) return fail(result, '保存失败')
  state.memberDraft.memberId = ''
  showUiToast('已保存')
}

async function setCaptain(member) {
  beginAction()
  const result = mockMode
    ? mockSetCaptain(state, member)
    : await controller.actions.setCaptain(member)
  if (!result?.ok) return fail(result, '设置失败')
  showUiToast('已设为队长')
}

function requestRemove(member) {
  beginAction()
  controller.actions.requestRemoveMember(member)
}

function cancelPending() {
  controller.actions.cancelPendingDecision()
}

async function confirmRemove() {
  const decision = state.pendingDecision
  if (!decision) return
  beginAction()
  const result = mockMode
    ? mockRemoveMember(state, decision.memberId)
    : await controller.actions.confirmPendingDecision()
  if (mockMode) state.pendingDecision = null
  if (!result?.ok) return fail(result, '删除失败')
  showUiToast('已删除')
}

onLoad((options = {}) => {
  if (mockMode) {
    seedMockTeamEdit(state, options?.participantId)
    return
  }
  controller.onLoad(options)
})
</script>
