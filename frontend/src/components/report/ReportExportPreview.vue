<template>
  <view v-if="visible" class="rx-veil" @tap="emit('close')">
    <view class="rx-panel" @tap.stop>
      <view class="rx-head">
        <view class="rx-head__text">
          <text class="rx-eyebrow">A4 / PREVIEW</text>
          <text class="rx-title">战报表格预览</text>
        </view>
        <view class="icon-btn icon-btn--ink" hover-class="icon-btn--pressed" @tap="emit('close')">
          <UiIcon name="close" :size="16" tone="onBlock" />
        </view>
      </view>

      <scroll-view scroll-y class="rx-body">
        <image
          v-if="imagePath"
          :src="imagePath"
          mode="widthFix"
          class="rx-image"
          @tap="openFull"
        />
        <text class="rx-hint">点击图片可放大查看；确认无误后再保存。</text>
      </scroll-view>

      <view class="rx-actions">
        <view class="btn btn--paper" @tap="emit('close')">关闭</view>
        <view
          class="btn btn--accent"
          :class="{ 'btn--disabled': saving }"
          @tap="emit('save')"
        >
          <text class="btn__text">{{ saving ? '保存中...' : '保存为图片' }}</text>
        </view>
      </view>
    </view>
  </view>
</template>

<script setup>
import UiIcon from '@/components/ui/UiIcon.vue'

const props = defineProps({
  visible: { type: Boolean, default: false },
  imagePath: { type: String, default: '' },
  saving: { type: Boolean, default: false },
})

const emit = defineEmits(['close', 'save'])

function openFull() {
  if (!props.imagePath || typeof uni.previewImage !== 'function') return
  uni.previewImage({ urls: [props.imagePath] })
}
</script>

<style scoped>
.rx-veil {
  position: fixed;
  z-index: 700;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 18px;
  background: rgba(11, 11, 12, 0.82);
}

.rx-panel {
  display: flex;
  width: 100%;
  max-width: 430px;
  max-height: 88vh;
  flex-direction: column;
  background: var(--page);
  color: var(--text);
  clip-path: polygon(0 0, calc(100% - 18px) 0, 100% 18px, 100% 100%, 0 100%);
}

.rx-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 16px;
  background: var(--block);
  color: var(--on-block);
}

.rx-head__text {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 2px;
}

.rx-eyebrow {
  font-family: var(--font-num);
  font-style: italic;
  font-size: 8px;
  letter-spacing: 0.2em;
  color: var(--accent);
}

.rx-title {
  font-family: var(--font-display);
  font-size: 22px;
  line-height: 1.05;
}

.rx-body {
  flex: 1;
  min-height: 0;
  max-height: 62vh;
  padding: 14px;
  background: var(--page-2);
}

.rx-image {
  display: block;
  width: 100%;
  background: #ffffff;
  box-shadow: 0 6px 0 rgba(11, 11, 12, 0.16);
}

.rx-hint {
  display: block;
  margin-top: 12px;
  font-size: 10px;
  line-height: 1.6;
  color: var(--muted);
  text-align: center;
}

.rx-actions {
  display: flex;
  gap: 8px;
  padding: 12px 16px 16px;
}

.rx-actions .btn {
  flex: 1;
}
</style>
