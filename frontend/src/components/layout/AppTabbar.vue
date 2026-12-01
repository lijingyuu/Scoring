<template>
  <view class="tabbar">
    <view class="tabbar-inner">
      <view
        class="tab"
        :class="{ 'is-active': active === 'events' }"
        hover-class="tab--pressed"
        @tap="onTab('events')"
      >
        <text class="tab__label">赛事</text>
        <text class="tab__en">EVENTS</text>
      </view>

      <view
        class="tab"
        :class="{ 'is-active': active === 'me' }"
        hover-class="tab--pressed"
        @tap="onTab('me')"
      >
        <text class="tab__label">我的</text>
        <text class="tab__en">ME</text>
      </view>
    </view>
  </view>
</template>

<script setup>
import { startNavigation, stopNavigation } from '@/composables/useNavigationFeedback'
import { applyPageBackground } from '@/store/theme'

const props = defineProps({
  active: { type: String, default: 'events' },
})

function onTab(id) {
  if (id === props.active) return
  const url = id === 'me' ? '/pages/mine/index' : '/pages/index/index'
  startNavigation('切换中')
  applyPageBackground()
  uni.redirectTo({
    url,
    fail: () => {
      stopNavigation()
      uni.reLaunch({ url })
    },
  })
}
</script>
