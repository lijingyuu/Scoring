<template>
  <view class="tabbar" :class="{ 'tabbar--static': isStatic }">
    <view class="tabbar-inner">
      <view
        class="tab"
        :class="{ 'is-active': active === 'events' }"
        @tap="onTab('events')"
      >
        <text class="tab__label">赛事</text>
        <text class="tab__en">EVENTS</text>
      </view>

      <view class="tab tab--create" @tap="onTab('create')">
        <view class="tab__plus" />
        <text class="tab__label">创建</text>
      </view>

      <view
        class="tab"
        :class="{ 'is-active': active === 'me' }"
        @tap="onTab('me')"
      >
        <text class="tab__label">我的</text>
        <text class="tab__en">ME</text>
      </view>
    </view>
  </view>
</template>

<script setup>
import { showUiToast } from '@/composables/useUiToast'
import { applyPageBackground } from '@/store/theme'

const props = defineProps({
  active: { type: String, default: 'events' },
  preview: { type: Boolean, default: false },
  isStatic: { type: Boolean, default: false },
  createReady: { type: Boolean, default: false },
})

function onTab(id) {
  if (props.preview) {
    showUiToast('该页面将在 P1 实现')
    return
  }
  if (id === props.active) return
  if (id === 'create') {
    if (!props.createReady) {
      showUiToast('创建赛事将在 P5 开放')
      return
    }
    uni.navigateTo({ url: '/pkg-create/sport' })
    return
  }
  const url = id === 'me' ? '/pages/mine/index' : '/pages/index/index'
  applyPageBackground()
  uni.redirectTo({
    url,
    fail: () => uni.reLaunch({ url }),
  })
}
</script>
