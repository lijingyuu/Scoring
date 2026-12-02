<template>
  <AppShell>
    <ManageHero
      :ghost="pad2(state.tournaments.length)"
      :eyebrow="view.eyebrow"
      :title="view.title"
      topbar-title="我的赛事"
      @back="goBack"
    >
      <template #meta>
        <text class="manage-meta__name">共 {{ state.tournaments.length }} 场</text>
      </template>
    </ManageHero>

    <view class="manage-body">
      <view class="archive-tabs">
        <view
          v-for="tab in tabs"
          :key="tab.id"
          class="archive-tab"
          :class="{ 'is-on': state.listType === tab.id }"
          hover-class="member-action--pressed"
          @tap="switchType(tab.id)"
        >
          <text>{{ tab.label }}</text>
        </view>
      </view>

      <view v-if="state.loading" class="manage-list">
        <view v-for="index in 3" :key="index" class="manage-state-card">
          <UiSkeleton :lines="3" />
        </view>
      </view>

      <view v-else-if="state.error" class="manage-state-card">
        <UiError
          code="!"
          title="列表没有拿到"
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

      <view v-else-if="!state.tournaments.length" class="manage-state-card">
        <UiEmpty
          num="00"
          :title="view.empty"
          :action-text="emptyActionText"
          @action="handleEmptyAction"
        />
      </view>

      <view v-else class="manage-list">
        <TournamentRow
          v-for="(item, index) in state.tournaments"
          :key="item.id"
          :item="item"
          :mode="state.listType"
          :index="index"
          @open="openDetail(item)"
          @favorite="toggleFavorite(item)"
        />
      </view>

      <text class="archive-foot">EUNOMIA · SIDELINE / 2026</text>
    </view>
  </AppShell>
</template>

<script setup>
import { computed } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import ManageHero from '@/components/manage/ManageHero.vue'
import TournamentRow from '@/components/manage/TournamentRow.vue'
import UiEmpty from '@/components/ui/UiEmpty.vue'
import UiError from '@/components/ui/UiError.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useArchiveListController } from '@/features/archive-list/controller'
import { mockToggleFavorite, seedMockArchiveList } from '@/pkg-archive/mock-archive'
import { archiveView } from '@/pkg-archive/utils/list-view'
import { ensureAuth } from '@/store/auth'
import { MOCK_ENABLED } from '@/utils/demo'
import { pad2 } from '@/utils/display'
import { toUserMessage } from '@/utils/user-message'

const controller = useArchiveListController()
const { state } = controller

const mockMode = MOCK_ENABLED
const tabs = [
  { id: 'favorites', label: '收藏' },
  { id: 'created', label: '创建' },
]

const view = computed(() => archiveView(state.listType))
const guest = computed(() => (mockMode ? false : controller.isGuest.value))
const errorText = computed(() => toUserMessage(state.error, '加载列表失败'))
const emptyActionText = computed(() => (state.listType === 'created' ? '创建赛事' : '去大厅'))

function goBack() {
  controller.actions.goBack()
}

function reload() {
  if (mockMode) {
    seedMockArchiveList(state, state.listType)
    return
  }
  controller.actions.fetchList()
}

function switchType(type) {
  if (state.listType === type) return
  if (mockMode) {
    seedMockArchiveList(state, type)
    return
  }
  controller.actions.switchType(type)
}

function openDetail(item) {
  controller.actions.openDetail(item)
}

async function toggleFavorite(item) {
  if (mockMode) {
    mockToggleFavorite(state, item)
    return
  }
  const ok = await controller.actions.toggleFavorite(item)
  if (!ok) showUiToast('操作失败')
}

async function login() {
  try {
    await ensureAuth()
    await controller.actions.fetchList()
  } catch (_) {
    // 登录失败时保持当前空态
  }
}

function handleEmptyAction() {
  if (state.listType === 'created') {
    uni.navigateTo({ url: '/pkg-create/sport' })
    return
  }
  uni.switchTab({ url: '/pages/index/index' })
}

let pendingRefresh = false

onLoad((options = {}) => {
  if (mockMode) {
    seedMockArchiveList(state, options?.type)
    return
  }
  controller.onLoad(options)
})

onShow(() => {
  if (pendingRefresh) {
    if (mockMode) seedMockArchiveList(state, state.listType)
    else controller.actions.fetchList()
  }
  pendingRefresh = true
})
</script>
