<template>
  <AppShell>
    <ManageHero
      :ghost="pad2(members.length)"
      eyebrow="ROSTER / MEMBERS"
      :title="state.teamName || '队伍成员'"
      topbar-title="成员"
      @back="goBack"
    >
      <template #meta>
        <text class="manage-meta__name">共 {{ members.length }} 人</text>
        <view v-if="captainName" class="manage-meta__tag">队长 {{ captainName }}</view>
      </template>
    </ManageHero>

    <view class="manage-body">
      <view class="manage-section">
        <view class="manage-section__head">
          <view>
            <text class="eyebrow">MEMBERS</text>
            <text class="manage-section__title display">队员</text>
          </view>
          <text class="manage-section__note num">{{ pad2(members.length) }} MEMBERS</text>
        </view>

        <view v-if="state.loading" class="manage-list">
          <view v-for="index in 4" :key="index" class="manage-state-card">
            <UiSkeleton :lines="2" />
          </view>
        </view>

        <view v-else-if="state.error" class="manage-state-card">
          <UiError
            code="!"
            title="队员没有拿到"
            :description="errorText"
            action-text="重新加载"
            @action="reload"
          />
        </view>

        <view v-else-if="!members.length" class="manage-state-card">
          <UiEmpty num="00" title="还没有队员" />
        </view>

        <view v-else class="member-list">
          <view
            v-for="(member, index) in members"
            :key="member.id || index"
            class="member-row"
          >
            <view class="member-row__no">
              <text class="num">{{ memberNumberText(member, index, Boolean(member.jerseyNumber)) }}</text>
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
          </view>
        </view>
      </view>
    </view>
  </AppShell>
</template>

<script setup>
import { computed } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import ManageHero from '@/components/manage/ManageHero.vue'
import UiEmpty from '@/components/ui/UiEmpty.vue'
import UiError from '@/components/ui/UiError.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import { useManageTeamMembersController } from '@/features/manage-team-members/controller'
import { seedMockTeamMembers } from '@/pkg-manage/mock-manage'
import { memberNumberText, memberTags } from '@/pkg-manage/utils/roster'
import { MOCK_ENABLED } from '@/utils/demo'
import { pad2 } from '@/utils/display'
import { toUserMessage } from '@/utils/user-message'

const controller = useManageTeamMembersController()
const { state, members } = controller

const mockMode = MOCK_ENABLED
const captainName = computed(() => state.team?.captainName || '')
const errorText = computed(() => toUserMessage(state.error, '加载队员失败'))

function tagsFor(member) {
  return memberTags(member, Boolean(member.libero || member.jerseyNumber))
}

function goBack() {
  controller.actions.goBack()
}

function reload() {
  if (mockMode) {
    seedMockTeamMembers(state, state.participantId)
    return
  }
  controller.actions.loadTeamMembers()
}

onLoad((options = {}) => {
  if (mockMode) {
    seedMockTeamMembers(state, options?.participantId)
    return
  }
  controller.onLoad(options)
})
</script>
