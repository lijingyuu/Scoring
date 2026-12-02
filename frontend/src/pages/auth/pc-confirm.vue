<template>
  <AppShell>
    <view class="pc">
      <view class="pc-top">
        <AppTopbar :brand="true" brand-small="PC" :theme="true" />
      </view>

      <view class="pc-main">
        <view class="pc-hero">
          <text class="eyebrow">SCAN / CONFIRM</text>
          <text class="pc-hero__title display">确认登录</text>
          <text class="pc-hero__desc">电脑端管理后台</text>
        </view>

        <UiCard shadow="accent">
          <view class="pc-card">
            <view v-if="state.phase === 'loading'" class="pc-loading">
              <UiSkeleton :lines="3" />
            </view>

            <template v-else-if="state.phase === 'confirm'">
              <view class="pc-user">
                <UiAvatar :text="avatarText" :size="54" />
                <view class="pc-user__body">
                  <text class="pc-user__name display-dynamic">{{ nickname || '当前微信账号' }}</text>
                  <text class="pc-user__hint">电脑端将以该账号登录</text>
                </view>
              </view>

              <view class="pc-divider" />

              <text class="pc-copy">确认后，电脑端管理后台会立即进入登录状态。</text>
              <text v-if="state.error" class="pc-error">{{ errorText }}</text>

              <view class="pc-actions">
                <view class="pc-action">
                  <UiButton variant="paper" block :disabled="state.confirming" @tap="cancel">取消</UiButton>
                </view>
                <view class="pc-action">
                  <UiButton variant="accent" block :loading="state.confirming" @tap="confirm">确认登录</UiButton>
                </view>
              </view>
            </template>

            <template v-else-if="state.phase === 'success'">
              <view class="pc-success">
                <view class="pc-success__mark">
                  <UiIcon name="check" :size="30" tone="ink" />
                </view>
                <text class="pc-success__title display">已确认</text>
                <text class="pc-success__desc">电脑端已进入登录状态，请回到电脑继续。</text>
                <text class="pc-success__auto">2 秒后自动返回首页</text>
              </view>

              <UiButton variant="accent" block @tap="goHome">回首页</UiButton>
            </template>

            <template v-else>
              <view class="pc-error-state">
                <text class="pc-error-state__code num">!</text>
                <text class="pc-error-state__title display">{{ errorTitle }}</text>
                <text class="pc-error-state__desc">{{ errorText }}</text>
              </view>

              <view class="pc-actions">
                <view v-if="canRetry" class="pc-action">
                  <UiButton variant="paper" block @tap="retry">重新读取</UiButton>
                </view>
                <view class="pc-action">
                  <UiButton variant="accent" block @tap="goHome">回首页</UiButton>
                </view>
              </view>
            </template>
          </view>
        </UiCard>

        <text class="pc-foot">确认后可在电脑端继续管理赛事。</text>
      </view>
    </view>
  </AppShell>
</template>

<script setup>
import { computed } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import AppTopbar from '@/components/layout/AppTopbar.vue'
import UiAvatar from '@/components/ui/UiAvatar.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiCard from '@/components/ui/UiCard.vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import { useAuthPcConfirmController } from '@/features/auth-pc-confirm/controller'
import { toUserMessage } from '@/utils/user-message'

const controller = useAuthPcConfirmController()
const { state, nickname } = controller

const avatarText = computed(() => String(nickname.value || '微').slice(0, 1))
const errorText = computed(() => toUserMessage(state.error, '登录信息读取失败'))
const errorTitle = computed(() => (state.ticketDead ? '二维码已失效' : '无法确认登录'))
// 票据已死（过期/已用/无效/非扫码人）或本来就没有票据时，重试不可能成功
const canRetry = computed(() => !!state.ticket && !state.ticketDead)

function confirm() {
  controller.actions.confirmLogin()
}

function retry() {
  controller.actions.init()
}

function cancel() {
  controller.actions.goHome()
}

function goHome() {
  controller.actions.goHome()
}

onLoad((options = {}) => {
  controller.onLoad(options)
})
</script>

<style scoped>
.pc {
  display: flex;
  min-height: 100vh;
  flex-direction: column;
  padding: 0 20px calc(24px + env(safe-area-inset-bottom));
}

.pc-top {
  flex: 0 0 auto;
  padding-top: 8px;
}

.pc-main {
  display: flex;
  flex: 1;
  flex-direction: column;
  justify-content: center;
  gap: 18px;
  padding: 12px 0 18px;
}

.pc-hero {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.pc-hero__title {
  display: block;
  font-size: 38px;
  line-height: 1;
  color: var(--text-strong);
}

.pc-hero__desc {
  display: block;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.12em;
  color: var(--muted);
}

.pc-card {
  padding: 20px;
}

.pc-loading {
  min-height: 132px;
  padding: 4px 0;
}

/* ---------- confirm ---------- */

.pc-user {
  display: flex;
  align-items: center;
  gap: 12px;
}

.pc-user__body {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 2px;
}

.pc-user__name {
  display: block;
  max-width: 100%;
  overflow: hidden;
  font-size: 20px;
  line-height: 1.15;
  color: var(--text-strong);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pc-user__hint {
  font-size: 9px;
  letter-spacing: 0.04em;
  color: var(--muted);
}

.pc-divider {
  height: 1px;
  margin: 14px 0;
  background: var(--line);
}

.pc-copy {
  display: block;
  font-size: 11px;
  line-height: 1.7;
  color: var(--muted);
}

.pc-error {
  display: block;
  margin-top: 8px;
  padding: 7px 9px;
  background: var(--fill);
  color: var(--alert);
  font-size: 10px;
  line-height: 1.5;
}

.pc-actions {
  display: flex;
  gap: 8px;
  margin-top: 16px;
}

.pc-action {
  flex: 1;
}

/* ---------- success ---------- */

.pc-success {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  margin-bottom: 16px;
}

.pc-success__mark {
  display: flex;
  width: 52px;
  height: 52px;
  align-items: center;
  justify-content: center;
  margin-bottom: 6px;
  background: var(--accent);
  color: var(--accent-ink);
}

.pc-success__title {
  display: block;
  font-size: 30px;
  line-height: 1;
  color: var(--text-strong);
}

.pc-success__desc {
  display: block;
  margin-top: 2px;
  font-size: 11px;
  line-height: 1.6;
  color: var(--muted);
}

.pc-success__auto {
  display: block;
  margin-top: 2px;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 9px;
  letter-spacing: 0.08em;
  color: var(--muted-2);
}

/* ---------- error ---------- */

.pc-error-state {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 3px;
  margin-bottom: 4px;
}

.pc-error-state__code {
  font-size: 40px;
  line-height: 0.9;
  color: var(--alert);
}

.pc-error-state__title {
  display: block;
  margin-top: 4px;
  font-size: 26px;
  line-height: 1.1;
  color: var(--text-strong);
}

.pc-error-state__desc {
  display: block;
  margin-top: 2px;
  font-size: 11px;
  line-height: 1.6;
  color: var(--muted);
}

/* ---------- foot ---------- */

.pc-foot {
  display: block;
  font-size: 9px;
  letter-spacing: 0.06em;
  color: var(--muted-2);
  text-align: center;
}
</style>
