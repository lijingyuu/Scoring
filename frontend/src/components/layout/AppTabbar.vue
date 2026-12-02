<template>
  <view class="tabbar">
    <view class="tabbar-lift lift">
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
          class="tab tab--create"
          hover-class="tab--pressed"
          :hover-stay-time="60"
          @tap="openCreate"
        >
          <view class="tab__plus" />
          <text class="tab__label">创建</text>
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
  </view>
</template>

<script setup>
const props = defineProps({
  active: { type: String, default: 'events' },
})

const emit = defineEmits(['change'])

/**
 * 底栏只负责发出切换意图，真正的视图切换由宿主页处理：
 * 单页内切换 v-show，不销毁页面，底栏与背景常驻。
 */
function onTab(id) {
  if (id === props.active) return
  emit('change', id)
}

function openCreate() {
  uni.navigateTo({ url: '/pkg-create/sport' })
}
</script>
