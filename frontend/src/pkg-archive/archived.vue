<template>
  <AppShell>
    <ManageHero
      :ghost="pad2(state.archivedList.length)"
      eyebrow="ARCHIVE / LOCKED"
      title="已归档"
      topbar-title="已归档"
      @back="goBack"
    >
      <template #meta>
        <text class="manage-meta__name">共 {{ state.archivedList.length }} 场</text>
      </template>
    </ManageHero>

    <view class="manage-body">
      <text v-if="actionError" class="manage-error">{{ actionError }}</text>

      <view v-if="state.loading" class="manage-list">
        <view v-for="index in 3" :key="index" class="manage-state-card">
          <UiSkeleton :lines="3" />
        </view>
      </view>

      <view v-else-if="state.error" class="manage-state-card">
        <UiError
          code="!"
          title="归档没有拿到"
          :description="errorText"
          action-text="重新加载"
          @action="reload"
        />
      </view>

      <view v-else-if="guest" class="manage-state-card">
        <UiEmpty
          num="00"
          title="未登录"
          action-text="微信登录"
          @action="login"
        />
      </view>

      <view v-else-if="!state.archivedList.length" class="manage-state-card">
        <UiEmpty num="00" title="还没有归档赛事" />
      </view>

      <view v-else class="manage-list">
        <TournamentRow
          v-for="(item, index) in state.archivedList"
          :key="item.id"
          :item="item"
          mode="archived"
          :index="index"
          @open="openDetail(item)"
          @unarchive="requestUnarchive(item)"
        />
      </view>

      <text class="archive-foot">EUNOMIA · SIDELINE / 2026</text>
    </view>

    <UiModal
      :visible="!!state.pendingDecision"
      eyebrow="ARCHIVE / RESTORE"
      title="取消归档？"
      @close="cancelPending"
    >
      <view class="manage-modal">
        <text class="manage-modal__text">这场赛事将恢复为正常状态。</text>
      </view>
      <template #foot>
        <UiButton variant="sand" @tap="cancelPending">取消</UiButton>
        <UiButton variant="accent" :loading="unarchiving" @tap="confirmUnarchive">确认</UiButton>
      </template>
    </UiModal>
  </AppShell>
</template>

<script setup>
import { computed, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import ManageHero from '@/components/manage/ManageHero.vue'
import TournamentRow from '@/components/manage/TournamentRow.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiEmpty from '@/components/ui/UiEmpty.vue'
import UiError from '@/components/ui/UiError.vue'
import UiModal from '@/components/ui/UiModal.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useArchiveDetailController } from '@/features/archive-detail/controller'
import { mockUnarchive, seedMockArchived } from '@/pkg-archive/mock-archive'
import { ensureAuth } from '@/store/auth'
import { MOCK_ENABLED } from '@/utils/demo'
import { pad2 } from '@/utils/display'
import { toUserMessage } from '@/utils/user-message'

const controller = useArchiveDetailController()
const { state } = controller

const mockMode = MOCK_ENABLED
const actionError = ref('')
const unarchiving = ref(false)

const guest = computed(() => (mockMode ? false : controller.isGuest.value))
const errorText = computed(() => toUserMessage(state.error, '加载归档失败'))

function goBack() {
  controller.actions.goBack()
}

function reload() {
  if (mockMode) {
    seedMockArchived(state)
    return
  }
  controller.actions.fetchArchived()
}

function openDetail(item) {
  controller.actions.openDetail(item)
}

function requestUnarchive(item) {
  actionError.value = ''
  controller.actions.requestUnarchive(item)
}

function cancelPending() {
  controller.actions.cancelPendingDecision()
}

async function confirmUnarchive() {
  const decision = state.pendingDecision
  if (!decision || unarchiving.value) return
  unarchiving.value = true
  actionError.value = ''
  const result = mockMode
    ? mockUnarchive(state, decision.tournamentId)
    : await controller.actions.confirmPendingDecision()
  if (mockMode) state.pendingDecision = null
  unarchiving.value = false
  if (!result?.ok) {
    actionError.value = toUserMessage(result?.error, '取消归档失败')
    return
  }
  showUiToast('已取消归档')
}

async function login() {
  try {
    await ensureAuth()
    await controller.actions.fetchArchived()
  } catch (_) {
    // 登录失败时保持当前空态
  }
}

onShow(() => {
  if (mockMode) {
    seedMockArchived(state)
    return
  }
  controller.onShow()
})
</script>
