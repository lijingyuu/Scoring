<template>
  <view class="page" :style="pageStyle">
    <view class="header">
      <text class="back-btn" @click="handleBack">返回</text>
      <text class="title">{{ mode === 'login' ? '账号登录' : '账号注册' }}</text>
    </view>

    <view class="section-card form-card">
      <view class="mode-tabs">
        <text
          class="mode-tab"
          :class="{ 'mode-tab-active': mode === 'login' }"
          @click="switchMode('login')"
        >登录</text>
        <text
          class="mode-tab"
          :class="{ 'mode-tab-active': mode === 'register' }"
          @click="switchMode('register')"
        >注册</text>
      </view>

      <view class="form-field">
        <text class="field-label">用户名</text>
        <input
          class="field-input"
          v-model="username"
          placeholder="3-32位小写字母、数字或下划线"
          placeholder-class="field-placeholder"
        />
      </view>

      <view class="form-field">
        <text class="field-label">密码</text>
        <input
          class="field-input"
          password
          v-model="password"
          placeholder="请输入密码"
          placeholder-class="field-placeholder"
        />
      </view>

      <view v-if="mode === 'register'" class="form-field">
        <text class="field-label">昵称</text>
        <input
          class="field-input"
          v-model="nickname"
          :maxlength="64"
          placeholder="向他人展示的名字，64字以内"
          placeholder-class="field-placeholder"
        />
      </view>

      <button class="primary-btn" :disabled="submitting" @click="handleSubmit">
        {{ submitting ? '提交中...' : (mode === 'login' ? '登录' : '注册并登录') }}
      </button>

      <text class="hint-text">
        {{ mode === 'login'
          ? '没有账号？切换到「注册」创建一个；密码连续输错会临时锁定。'
          : '注册成功后将直接登录；头像可在「我的」页稍后补全。' }}
      </text>
    </view>
  </view>
</template>

<script setup>
import { ref } from 'vue'
import { fetchProfile, loginWithPassword, registerWithPassword } from '@/store/auth'

// 与其他页面相同原因内联（utils/base-page-layout.js 在 mp-weixin 发行构建下
// 曾出现 "is not defined"/ENOENT，见 team-edit.vue / pc-confirm.vue 同款注释）
function buildBasePortraitPageStyle(extraTopRpx = 0) {
  let safeTopPx = 0
  try {
    const info = typeof uni.getWindowInfo === "function"
      ? uni.getWindowInfo()
      : uni.getSystemInfoSync()
    const safeInsetTop = Number(info?.safeAreaInsets?.top)
    if (Number.isFinite(safeInsetTop) && safeInsetTop > 0) {
      safeTopPx = safeInsetTop
    } else {
      const statusBarHeight = Number(info?.statusBarHeight)
      if (Number.isFinite(statusBarHeight) && statusBarHeight > 0) {
        safeTopPx = statusBarHeight
      }
    }
  } catch (_) {
    // noop
  }

  let extraTopPx = 0
  if (extraTopRpx > 0) {
    extraTopPx = Math.round(extraTopRpx / 2)
    try {
      if (typeof uni?.upx2px === "function") {
        const px = Number(uni.upx2px(extraTopRpx))
        if (Number.isFinite(px) && px > 0) {
          extraTopPx = px
        }
      }
    } catch (_) {
      // noop
    }
  }

  return {
    boxSizing: "border-box",
    paddingTop: `${safeTopPx + extraTopPx}px`,
  }
}

const pageStyle = buildBasePortraitPageStyle()

// 与后端用户名规则一致：3-32 位小写字母/数字/下划线
const USERNAME_PATTERN = /^[a-z0-9_]{3,32}$/

const mode = ref('login') // login | register
const username = ref('')
const password = ref('')
const nickname = ref('')
const submitting = ref(false)

function switchMode(next) {
  if (submitting.value) return
  mode.value = next
}

function validate() {
  const name = username.value.trim()
  const pwd = password.value
  const nick = nickname.value.trim()

  if (!USERNAME_PATTERN.test(name)) {
    uni.showToast({ title: '用户名需为3-32位小写字母、数字或下划线', icon: 'none' })
    return null
  }
  if (!pwd) {
    uni.showToast({ title: '请输入密码', icon: 'none' })
    return null
  }
  if (mode.value === 'register') {
    if (!nick) {
      uni.showToast({ title: '请输入昵称', icon: 'none' })
      return null
    }
    if (nick.length > 64) {
      uni.showToast({ title: '昵称不能超过64字', icon: 'none' })
      return null
    }
  }
  return { name, pwd, nick }
}

async function handleSubmit() {
  if (submitting.value) return
  const form = validate()
  if (!form) return

  submitting.value = true
  try {
    if (mode.value === 'login') {
      await loginWithPassword(form.name, form.pwd)
    } else {
      await registerWithPassword(form.name, form.pwd, form.nick)
    }

    // 登录/注册成功后拉取资料；资料未完善时由 store 触发全局资料补全弹窗（ProfileGatePopup）
    try {
      await fetchProfile()
    } catch (_) {
      // 资料拉取失败不阻塞进入；需要资料的操作会在各页面重新拉取
    }

    navigateAfterAuth()
  } catch (error) {
    uni.showToast({ title: error?.message || '操作失败，请重试', icon: 'none' })
  } finally {
    submitting.value = false
  }
}

function navigateAfterAuth() {
  const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
  if (pages.length > 1) {
    uni.navigateBack()
  } else {
    uni.switchTab({ url: '/pages/index/index' })
  }
}

function handleBack() {
  navigateAfterAuth()
}
</script>

<style scoped>
.page {
  min-height: 100vh;
  padding: 0 24rpx calc(40rpx + env(safe-area-inset-bottom));
  box-sizing: border-box;
  background:
    radial-gradient(circle at top left, rgba(255, 140, 0, 0.18), transparent 34%),
    linear-gradient(180deg, #13202d 0%, #0f1822 100%);
}

.header {
  display: flex;
  align-items: center;
  gap: 18rpx;
  margin-bottom: 24rpx;
}

.back-btn {
  color: #ffb347;
  font-size: 26rpx;
}

.title {
  color: #ffffff;
  font-size: 34rpx;
  font-weight: 700;
}

.section-card {
  padding: 24rpx;
  border-radius: 20rpx;
  background: rgba(255, 255, 255, 0.06);
  border: 1rpx solid rgba(255, 255, 255, 0.08);
}

.form-card {
  display: flex;
  flex-direction: column;
  gap: 24rpx;
  padding: 40rpx 32rpx;
}

.mode-tabs {
  display: flex;
  gap: 16rpx;
}

.mode-tab {
  flex: 1;
  height: 72rpx;
  line-height: 72rpx;
  text-align: center;
  border-radius: 14rpx;
  font-size: 28rpx;
  color: rgba(255, 255, 255, 0.6);
  background: rgba(255, 255, 255, 0.06);
  box-shadow: inset 0 0 0 1rpx rgba(255, 255, 255, 0.1);
}

.mode-tab-active {
  color: #13202d;
  font-weight: 700;
  background: #ff8c00;
  box-shadow: none;
}

.form-field {
  display: flex;
  flex-direction: column;
  gap: 12rpx;
}

.field-label {
  color: rgba(255, 255, 255, 0.72);
  font-size: 26rpx;
}

.field-input {
  height: 84rpx;
  padding: 0 24rpx;
  border-radius: 16rpx;
  background: rgba(255, 255, 255, 0.08);
  color: #ffffff;
  font-size: 28rpx;
  box-shadow: inset 0 0 0 1rpx rgba(255, 255, 255, 0.14);
}

.field-placeholder {
  color: rgba(255, 255, 255, 0.35);
}

.primary-btn {
  margin-top: 8rpx;
  width: 100%;
  height: 84rpx;
  line-height: 84rpx;
  border-radius: 14rpx;
  border: none;
  background: #ff8c00;
  color: #13202d;
  font-size: 30rpx;
  font-weight: 700;
}

.primary-btn::after {
  border: none;
}

.primary-btn[disabled] {
  opacity: 0.6;
}

.hint-text {
  display: block;
  color: rgba(255, 255, 255, 0.45);
  font-size: 22rpx;
  line-height: 1.6;
  text-align: center;
}
</style>
