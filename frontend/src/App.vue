<template>
  <view />
</template>

<script setup>
import { onLaunch, onShow } from '@dcloudio/uni-app'
import { bootstrapAuth } from '@/store/auth'
import { initTheme } from '@/store/theme'
import { setupUserMessageGuards } from '@/utils/user-message'

// 微信小程序初始启动时 onShow 紧跟在 onLaunch 之后触发，
// 若两次都调用 bootstrapAuth 会在页面栈就绪前产生竞态，
// 导致 "appLaunch with non-empty page stack" 框架级错误。
let initialLaunch = true

onLaunch(() => {
  setupUserMessageGuards()
  initTheme()
  bootstrapAuth()
})

onShow(() => {
  // 初始启动时 onLaunch 已处理，跳过；后续切前台时正常刷新。
  if (initialLaunch) {
    initialLaunch = false
    return
  }
  bootstrapAuth()
})
</script>

<style>
@import './styles/fonts.css';
@import './styles/tokens.css';
@import './styles/base.css';
@import './styles/components.css';
@import './styles/report.css';
@import './styles/create.css';
@import './styles/manage.css';
@import './styles/tournament.css';
@import './styles/states.css';
</style>
