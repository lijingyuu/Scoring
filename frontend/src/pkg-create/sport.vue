<template>
  <AppShell :padded="true">
    <CreateHero
      ghost="00"
      eyebrow="CREATE / EUNOMIA"
      title="创建赛事"
      topbar-title="创建赛事"
      @back="controller.actions.goBack()"
    />

    <view class="create-body create-body--plain">
      <view v-if="state.checkingProfile" class="create-skeleton">
        <UiSkeleton :lines="2" :grid="true" />
      </view>

      <template v-else>
        <text v-if="state.error" class="create-error">{{ state.error }}</text>

        <view class="sport-grid">
          <view class="sport-card" hover-class="sport-card--pressed" @tap="openBadminton">
            <text class="sport-card__tag">BADMINTON</text>
            <text class="sport-card__title">羽毛球</text>
            <view class="sport-card__meta">
              <text>个人 / 双打 / 团体</text>
              <text>·</text>
              <text>淘汰 / 小组 / 循环</text>
            </view>
            <view class="sport-card__arrow">
              <text class="sport-card__arrow-glyph">→</text>
            </view>
          </view>

          <view class="sport-card" hover-class="sport-card--pressed" @tap="openVolleyball">
            <text class="sport-card__tag">VOLLEYBALL</text>
            <text class="sport-card__title">排球</text>
            <view class="sport-card__meta">
              <text>球队 / 六人轮转</text>
              <text>·</text>
              <text>25 分制</text>
            </view>
            <view class="sport-card__arrow">
              <text class="sport-card__arrow-glyph">→</text>
            </view>
          </view>
        </view>
      </template>
    </view>
  </AppShell>
</template>

<script setup>
import { onLoad } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import CreateHero from '@/components/create/CreateHero.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import { useCreateSportController } from '@/features/create-sport/controller'
import { MOCK_ENABLED } from '@/utils/demo'

const controller = useCreateSportController()
const { state } = controller

function openBadminton() {
  if (MOCK_ENABLED) {
    uni.navigateTo({ url: '/pkg-create/index' })
    return
  }
  controller.actions.openBadminton()
}

function openVolleyball() {
  if (MOCK_ENABLED) {
    uni.navigateTo({ url: '/pkg-create/volleyball' })
    return
  }
  controller.actions.openVolleyball()
}

onLoad(() => {
  if (MOCK_ENABLED) {
    state.checkingProfile = false
    return
  }
  controller.onLoad()
})
</script>
