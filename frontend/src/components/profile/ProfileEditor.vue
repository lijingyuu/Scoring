<template>
  <UiModal
    :visible="authState.popupVisible"
    eyebrow="PROFILE / 2026"
    title="完善个人资料"
    :wide="true"
    :close-on-veil="false"
    @close="close"
  >
    <view class="profile-editor">
      <view class="profile-editor__avatar-row">
        <button
          class="profile-editor__avatar"
          open-type="chooseAvatar"
          @chooseavatar="onChooseAvatar"
          @tap="onAvatarTap"
        >
          <image
            v-if="avatarDraft"
            class="profile-editor__avatar-img"
            :src="avatarDraft"
            mode="aspectFill"
          />
          <view v-else class="profile-editor__avatar-empty">
            <text class="profile-editor__avatar-text display">{{ initial }}</text>
          </view>
        </button>
        <view class="profile-editor__avatar-copy">
          <text class="profile-editor__label">头像 / AVATAR</text>
          <text class="profile-editor__hint">点击头像选择微信头像或本地图片。</text>
        </view>
      </view>

      <UiField label="昵称 / NICKNAME" hint="用于收藏、建赛与执裁记录，最多 20 个字符。">
        <UiInput
          v-model="nicknameDraft"
          placeholder="请输入昵称"
          :maxlength="20"
        />
      </UiField>

      <text v-if="errorText" class="field-error">{{ errorText }}</text>
    </view>

    <template #foot>
      <UiButton variant="sand" @tap="close">取消</UiButton>
      <UiButton variant="accent" :loading="authState.loading" @tap="save">保存</UiButton>
    </template>
  </UiModal>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { authState, closeProfilePopup, submitProfile } from '@/store/auth'
import UiButton from '@/components/ui/UiButton.vue'
import UiField from '@/components/ui/UiField.vue'
import UiInput from '@/components/ui/UiInput.vue'
import UiModal from '@/components/ui/UiModal.vue'

const nicknameDraft = ref('')
const avatarDraft = ref('')
const errorText = ref('')

const initial = computed(() => {
  const name = nicknameDraft.value.trim() || authState.nickname || ''
  return name ? name.slice(0, 1) : '?'
})

watch(
  () => authState.popupVisible,
  (visible) => {
    if (!visible) return
    nicknameDraft.value = authState.nickname || authState.profile?.nickname || ''
    avatarDraft.value = authState.avatarUrl || authState.profile?.avatarUrl || ''
    errorText.value = ''
  },
  { immediate: true },
)

function onChooseAvatar(event) {
  const url = event?.detail?.avatarUrl
  if (url) avatarDraft.value = url
}

function onAvatarTap() {
  // #ifdef H5
  uni.chooseImage({
    count: 1,
    success: (res) => {
      const path = res?.tempFilePaths?.[0]
      if (path) avatarDraft.value = path
    },
  })
  // #endif
}

function close() {
  closeProfilePopup()
}

async function save() {
  const nickname = nicknameDraft.value.trim()
  if (!nickname) {
    errorText.value = '请输入昵称'
    return
  }
  if (!avatarDraft.value) {
    errorText.value = '请选择头像'
    return
  }
  errorText.value = ''
  try {
    await submitProfile(nickname, avatarDraft.value)
  } catch (error) {
    errorText.value = error?.message || '保存失败，请重试'
  }
}
</script>

<style scoped>
.profile-editor {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.profile-editor__avatar-row {
  display: flex;
  align-items: center;
  gap: 14px;
}

.profile-editor__avatar {
  width: 72px;
  height: 72px;
  flex: 0 0 auto;
  margin: 0;
  padding: 0;
  overflow: hidden;
  background: transparent;
  line-height: 1;
  clip-path: polygon(22% 0, 100% 0, 100% 78%, 78% 100%, 0 100%, 0 22%);
}

.profile-editor__avatar::after {
  border: 0;
}

.profile-editor__avatar-img {
  width: 72px;
  height: 72px;
}

.profile-editor__avatar-empty {
  display: flex;
  width: 72px;
  height: 72px;
  align-items: center;
  justify-content: center;
  background: var(--accent);
  color: var(--accent-ink);
}

.profile-editor__avatar-text {
  font-size: 30px;
  line-height: 1;
}

.profile-editor__avatar-copy {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 4px;
}

.profile-editor__label {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 10px;
  letter-spacing: 0.16em;
  color: var(--muted);
}

.profile-editor__hint {
  font-size: 11px;
  line-height: 1.6;
  color: var(--muted);
}
</style>
