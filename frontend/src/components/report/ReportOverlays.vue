<template>
  <UiModal
    :visible="loginVisible"
    eyebrow="LOGIN / REQUIRED"
    title="需要先登录"
    @close="emit('login-cancel')"
  >
    <text class="rp-modal__desc">战报签名与修改需要登录并完善个人资料。登录后会继续刚才的操作。</text>
    <template #foot>
      <UiButton variant="sand" @tap="emit('login-cancel')">取消</UiButton>
      <UiButton variant="accent" @tap="emit('login-continue')">登录后继续</UiButton>
    </template>
  </UiModal>

  <UiModal
    :visible="authActive"
    eyebrow="REFEREE / AUTH"
    title="裁判验证"
    @close="cancelAuth"
  >
    <text class="rp-modal__desc">输入现场执裁密码后，即可修改签名、日期与封存状态。</text>
    <input
      class="input input--code rp-modal__input"
      :value="password"
      password
      placeholder="执裁密码"
      placeholder-class="input__placeholder"
      @input="onInput"
    />
    <template #foot>
      <UiButton variant="sand" @tap="cancelAuth">取消</UiButton>
      <UiButton variant="accent" :loading="authLoading" @tap="submitAuth">验证</UiButton>
    </template>
  </UiModal>

  <UiModal
    :visible="sealVisible"
    eyebrow="SEAL / CONFIRM"
    title="封存战报"
    @close="emit('seal-defer')"
  >
    <text class="rp-modal__desc">签名与日期已齐全。封存后战报不可再修改，也无法补签。</text>
    <template #foot>
      <UiButton variant="sand" @tap="emit('seal-defer')">暂不封存</UiButton>
      <UiButton variant="accent" :loading="sealing" @tap="emit('seal-confirm')">确认封存</UiButton>
    </template>
  </UiModal>

  <UiModal
    :visible="noticeVisible"
    eyebrow="REPORT / LOCKED"
    title="战报已封存"
    @close="emit('notice-close')"
  >
    <text class="rp-modal__desc">签名与日期已锁定，不可再修改。如需更正，请联系赛务管理员。</text>
    <template #foot>
      <UiButton variant="ink" block @tap="emit('notice-close')">知道了</UiButton>
    </template>
  </UiModal>
</template>

<script setup>
import { ref, watch } from 'vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiModal from '@/components/ui/UiModal.vue'

const props = defineProps({
  loginVisible: { type: Boolean, default: false },
  authActive: { type: Boolean, default: false },
  authLoading: { type: Boolean, default: false },
  sealVisible: { type: Boolean, default: false },
  sealing: { type: Boolean, default: false },
  noticeVisible: { type: Boolean, default: false },
})

const emit = defineEmits([
  'login-continue',
  'login-cancel',
  'auth-cancel',
  'auth-submit',
  'seal-confirm',
  'seal-defer',
  'notice-close',
])

const password = ref('')

watch(
  () => props.authActive,
  (active) => {
    if (!active) password.value = ''
  },
)

function onInput(event) {
  password.value = event?.detail?.value ?? ''
}

function submitAuth() {
  emit('auth-submit', password.value)
}

function cancelAuth() {
  password.value = ''
  emit('auth-cancel')
}
</script>
