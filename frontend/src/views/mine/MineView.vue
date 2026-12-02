<template>
  <view class="mine-view">
    <view class="me-hero">
      <view class="me-hero__grid" />
      <text class="me-ghost num">ME</text>

      <view class="me-hero__inner">
        <AppTopbar tone="onBlock" />

        <view class="me-profile">
          <image
            v-if="displayProfile && displayProfile.avatarUrl"
            class="avatar me-avatar me-avatar--image"
            :src="displayProfile.avatarUrl"
            mode="aspectFill"
          />
          <UiAvatar v-else class="me-avatar" :text="initial" :size="66" />

          <view class="me-profile__body">
            <text class="eyebrow eyebrow--ink">{{ displayLoggedIn ? 'PLAYER / 2026' : 'GUEST / 2026' }}</text>
            <text class="me-name display-dynamic">{{ displayProfile?.nickname || '访客' }}</text>
            <view class="me-tags">
              <view class="tag me-tag">{{ displayCompleted ? '资料已完善' : '待完善资料' }}</view>
              <view class="tag tag--paper me-tag">{{ displayLoggedIn ? '已登录' : '未登录' }}</view>
            </view>
          </view>

          <view class="icon-btn icon-btn--ink icon-btn--sm" hover-class="icon-btn--pressed" @tap="runPrimary">
            <UiIcon :name="displayLoggedIn ? 'edit' : 'user'" :size="16" tone="onBlock" />
          </view>
        </view>

        <view class="me-stats">
          <view class="me-stats__item">
            <text class="me-stats__value display-dynamic">{{ displayLoggedIn ? '已登录' : '访客' }}</text>
            <text class="me-stats__label">登录 / ACCOUNT</text>
          </view>
          <view class="me-stats__item">
            <text class="me-stats__value display-dynamic">{{ displayCompleted ? '已完善' : '待完善' }}</text>
            <text class="me-stats__label">资料 / PROFILE</text>
          </view>
        </view>
      </view>
    </view>

    <view class="me-body">
      <view class="me-section">
        <view class="me-section__head">
          <view>
            <text class="eyebrow">MY EVENTS</text>
            <text class="me-section__title display">我的赛事</text>
          </view>
          <text class="me-section__note">03</text>
        </view>

        <view class="me-menu">
          <view class="me-row-lift lift">
            <view class="me-row" hover-class="me-row--pressed" @tap="openArchive('favorites')">
              <text class="me-row__code num">01</text>
              <view class="me-row__body">
                <text class="me-row__title">我的收藏</text>
              </view>
              <UiIcon name="star" :size="16" tone="muted" />
              <text class="me-row__arrow">→</text>
            </view>
          </view>

          <view class="me-row-lift lift">
            <view class="me-row" hover-class="me-row--pressed" @tap="openArchive('created')">
              <text class="me-row__code num">02</text>
              <view class="me-row__body">
                <text class="me-row__title">我的创建</text>
              </view>
              <UiIcon name="users" :size="16" tone="muted" />
              <text class="me-row__arrow">→</text>
            </view>
          </view>

          <view class="me-row-lift lift">
            <view class="me-row" hover-class="me-row--pressed" @tap="openArchive('archived')">
              <text class="me-row__code num">03</text>
              <view class="me-row__body">
                <text class="me-row__title">已归档比赛</text>
              </view>
              <UiIcon name="lock" :size="16" tone="muted" />
              <text class="me-row__arrow">→</text>
            </view>
          </view>
        </view>
      </view>

      <view class="me-section">
        <view class="me-section__head">
          <view>
            <text class="eyebrow">TOOLS</text>
            <text class="me-section__title display">工具</text>
          </view>
          <text class="me-section__note">QUICK ACCESS</text>
        </view>

        <view class="me-menu">
          <view class="me-row-lift lift">
            <view class="me-row" hover-class="me-row--pressed" @tap="contactSupport">
              <text class="me-row__code num">01</text>
              <view class="me-row__body">
                <text class="me-row__title">反馈与帮助</text>
                <text class="me-row__desc">复制支持邮箱，反馈问题或建议</text>
              </view>
              <UiIcon name="copy" :size="16" tone="muted" />
              <text class="me-row__arrow">→</text>
            </view>
          </view>

          <view class="me-row-lift lift">
            <view class="me-row" hover-class="me-row--pressed" @tap="aboutProduct">
              <text class="me-row__code num">02</text>
              <view class="me-row__body">
                <text class="me-row__title">关于产品</text>
                <text class="me-row__desc">EUNOMIA / SIDELINE</text>
              </view>
              <UiIcon name="info" :size="16" tone="muted" />
              <text class="me-row__arrow">→</text>
            </view>
          </view>
        </view>
      </view>

      <view class="me-section">
        <view class="me-section__head">
          <view>
            <text class="eyebrow">ACCOUNT</text>
            <text class="me-section__title display">账号信息</text>
          </view>
          <text class="me-section__note">SECURE</text>
        </view>

        <view class="me-menu">
          <view class="me-row-lift lift">
            <view class="me-row">
              <text class="me-row__code num">03</text>
              <view class="me-row__body">
                <text class="me-row__title">登录方式</text>
                <text class="me-row__desc">{{ displayLoggedIn ? '微信登录' : '未登录' }}</text>
              </view>
              <UiIcon name="user" :size="16" tone="muted" />
            </view>
          </view>

          <view class="me-row-lift lift">
            <view class="me-row">
              <text class="me-row__code num">04</text>
              <view class="me-row__body">
                <text class="me-row__title">资料状态</text>
                <text class="me-row__desc">{{ displayCompleted ? '已完善' : '待完善' }}</text>
              </view>
              <UiIcon name="check" :size="16" tone="muted" />
            </view>
          </view>
        </view>
      </view>

      <view class="me-role-card">
        <text class="me-role-card__ghost num">{{ displayCompleted ? 'C' : '?' }}</text>
        <UiAvatar :text="displayCompleted ? '创' : '?'" :size="40" :tone="displayCompleted ? 'accent' : 'sand'" />
        <view class="me-role-card__body">
          <text class="me-role-card__title display">{{ displayCompleted ? '资料已完善' : '还差一步' }}</text>
          <view class="me-role-card__tags">
            <text class="me-role-tag">收藏</text>
            <text class="me-role-tag">执裁</text>
          </view>
          <view class="me-role-card__actions">
            <UiButton variant="accent" size="sm" @tap="runPrimary">{{ primaryLabel }}</UiButton>
          </view>
        </view>
      </view>

      <text class="me-foot">EUNOMIA · SIDELINE / 2026</text>
    </view>
  </view>
</template>

<script setup>
import { computed, ref } from 'vue'
import AppTopbar from '@/components/layout/AppTopbar.vue'
import UiAvatar from '@/components/ui/UiAvatar.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useProfileController } from '@/features/profile/controller'
import { mockProfile } from '@/pages/dev/mock-data'
import { resolveDemoMode } from '@/utils/demo'
import { toUserMessage } from '@/utils/user-message'

const controller = useProfileController()
const { state } = controller

const mockMode = ref(false)

const displayProfile = computed(() => (
  mockMode.value ? mockProfile : controller.profile.value
))
const displayLoggedIn = computed(() => (
  mockMode.value ? true : controller.isLoggedIn.value
))
const displayCompleted = computed(() => (
  mockMode.value ? true : controller.profileCompleted.value
))

const initial = computed(() => {
  const name = displayProfile.value?.nickname || ''
  return name ? name.slice(0, 1) : '?'
})

const primaryLabel = computed(() => {
  if (mockMode.value) return '编辑资料'
  if (controller.primaryAction.value === 'login') return '微信登录'
  if (controller.primaryAction.value === 'complete-profile') return '完善资料'
  return '编辑资料'
})

let initialized = false

/** 视图由宿主页挂载一次；之后切 Tab 不再重新初始化。 */
function init(options = {}) {
  if (initialized) return
  initialized = true
  mockMode.value = resolveDemoMode(options)
  if (!mockMode.value) controller.onShow()
}

function onShow() {
  if (!initialized) return
}

defineExpose({ init, onShow })

async function runPrimary() {
  if (mockMode.value) {
    showUiToast('资料已是最新')
    return
  }
  const result = await controller.actions.runPrimaryAction()
  if (result && result.ok === false && result.error) {
    showUiToast(toUserMessage(result.error, '操作失败，请稍后重试'))
  }
}

function openArchive(type) {
  if (mockMode.value) {
    const url = type === 'archived'
      ? '/pkg-archive/archived'
      : '/pkg-archive/mine-list?type=' + type
    uni.navigateTo({ url })
    return
  }
  if (type === 'favorites') {
    controller.actions.openFavorites()
    return
  }
  if (type === 'created') {
    controller.actions.openCreated()
    return
  }
  controller.actions.openArchived()
}

function contactSupport() {
  const email = state.supportEmail || ''
  if (!email) {
    showUiToast('暂未配置支持邮箱')
    return
  }
  uni.setClipboardData({
    data: email,
    success: () => showUiToast('邮箱已复制：' + email),
    fail: () => showUiToast(email),
  })
}

function aboutProduct() {
  showUiToast('EUNOMIA · SIDELINE / 2026')
}
</script>

<style scoped>
.me-hero {
  position: relative;
  overflow: hidden;
  padding: var(--status-bar-height) 0 26px;
  background: var(--block);
  color: var(--on-block);
  clip-path: polygon(0 0, 100% 0, 100% calc(100% - 24px), 0 100%);
}

.me-hero__grid {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  background-image:
    linear-gradient(to right, rgba(247, 247, 239, 0.05) 1px, transparent 1px),
    linear-gradient(to bottom, rgba(247, 247, 239, 0.05) 1px, transparent 1px);
  background-size: 72px 72px;
  pointer-events: none;
}

.me-hero__inner {
  position: relative;
  z-index: 1;
  padding: 0 20px;
}

.me-ghost {
  position: absolute;
  z-index: 0;
  top: 2px;
  right: -10px;
  font-size: 130px;
  color: rgba(247, 247, 239, 0.05);
  pointer-events: none;
}

.me-profile {
  display: flex;
  align-items: center;
  gap: 13px;
  margin-top: 26px;
}

.me-avatar {
  width: 66px;
  height: 66px;
  flex: 0 0 auto;
}

.me-avatar--image {
  clip-path: polygon(22% 0, 100% 0, 100% 78%, 78% 100%, 0 100%, 0 22%);
}

.me-profile__body {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
}

.me-name {
  display: block;
  margin-top: 3px;
  font-size: 38px;
  line-height: 0.95;
  letter-spacing: -0.02em;
  color: var(--on-block);
}

.me-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
  margin-top: 8px;
}

.me-tag {
  flex: 0 0 auto;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
}

.me-stats {
  display: flex;
  margin-top: 22px;
  padding-top: 13px;
  border-top: 1px solid var(--on-block-line);
}

.me-stats__item {
  flex: 1;
  min-width: 0;
  padding: 0 10px;
}

.me-stats__item:first-child {
  padding-left: 0;
}

.me-stats__item + .me-stats__item {
  border-left: 1px solid var(--on-block-line);
}

.me-stats__value {
  display: block;
  overflow: hidden;
  font-size: 17px;
  line-height: 1.1;
  color: var(--on-block);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.me-stats__item:first-child .me-stats__value {
  color: var(--accent);
}

.me-stats__label {
  display: block;
  margin-top: 5px;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 7px;
  letter-spacing: 0.08em;
  color: var(--on-block-muted);
}

.me-body {
  padding: 24px 20px 0;
}

.me-section + .me-section {
  margin-top: 25px;
}

.me-section__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 11px;
}

.me-section__title {
  display: block;
  margin-top: 4px;
  font-size: 25px;
  line-height: 1.05;
  color: var(--text);
}

.me-section__note {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 9px;
  letter-spacing: 0.14em;
  color: var(--muted);
}

.me-menu {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.me-row-lift {
  --lift-x: 4px;
  --lift-y: 4px;
  --lift-cut: 12px;
  --lift-color: rgba(0, 0, 0, 0.09);
}

.me-row {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: center;
  gap: 9px;
  min-height: 56px;
  padding: 7px 10px 7px 7px;
  background: var(--card);
  color: var(--text);
  clip-path: polygon(0 0, calc(100% - 12px) 0, 100% 12px, 100% 100%, 0 100%);
}

.me-row--pressed {
  opacity: 0.85;
}

.me-row__code {
  display: flex;
  width: 34px;
  height: 40px;
  flex: 0 0 auto;
  align-items: center;
  justify-content: center;
  background: var(--fill);
  color: var(--text);
  font-size: 15px;
}

.me-row__code--plus {
  font-size: 22px;
}

.me-row__body {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 2px;
}

.me-row__title {
  font-size: 12px;
  font-weight: 800;
  color: var(--text);
}

.me-row__desc {
  font-size: 9px;
  color: var(--muted);
}

.me-row__arrow {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 700;
  font-size: 16px;
  color: var(--text);
}

.me-row--accent {
  background: var(--accent);
  color: var(--accent-ink);
}

.me-row--accent .me-row__code {
  background: var(--block);
  color: var(--accent);
}

.me-row--accent .me-row__title {
  color: var(--accent-ink);
}

.me-row--accent .me-row__desc {
  color: var(--accent-ink);
  opacity: 0.6;
}

.me-role-card {
  position: relative;
  display: flex;
  gap: 12px;
  margin-top: 25px;
  padding: 14px;
  overflow: hidden;
  background: var(--block);
  color: var(--on-block);
  clip-path: polygon(0 0, calc(100% - 14px) 0, 100% 14px, 100% 100%, 0 100%);
}

.me-role-card__ghost {
  position: absolute;
  right: 2px;
  bottom: -12px;
  font-size: 82px;
  color: rgba(247, 247, 239, 0.055);
  pointer-events: none;
}

.me-role-card__body {
  position: relative;
  z-index: 1;
  min-width: 0;
  flex: 1;
}

.me-role-card__title {
  display: block;
  font-size: 17px;
  line-height: 1.1;
  color: var(--on-block);
}

.me-role-card__tags {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
  margin-top: 8px;
}

.me-role-tag {
  padding: 3px 6px;
  background: rgba(247, 247, 239, 0.1);
  font-size: 8px;
  font-weight: 700;
  color: var(--on-block-muted);
}

.me-role-card__actions {
  display: flex;
  gap: 7px;
  margin-top: 11px;
}

.me-foot {
  display: block;
  margin: 22px 0 0;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 9px;
  letter-spacing: 0.14em;
  color: var(--muted);
}
</style>
