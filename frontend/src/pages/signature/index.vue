<template>
  <AppShell :padded="true">
    <view class="sg">
      <view class="sg-top">
        <AppTopbar :brand="false" title="签名" :back="true" @back="cancel" />
      </view>

      <view class="sg-head">
        <text class="eyebrow">SIGNATURE / 手写</text>
        <text class="sg-title display">{{ state.label || '签名' }}</text>
        <text class="sg-hint">请在下方空白区域手写签名，确认后写入战报且不可修改。</text>
      </view>

      <view class="sg-pad-wrap">
        <canvas
          id="sign-pad"
          canvas-id="sign-pad"
          class="sg-pad"
          disable-scroll
          @touchstart="onTouchStart"
          @touchmove="onTouchMove"
          @touchend="onTouchEnd"
          @touchcancel="onTouchEnd"
        />
        <view v-if="isEmpty" class="sg-placeholder">
          <text class="sg-placeholder__mark num">SIGN</text>
          <text class="sg-placeholder__text">在此手写签名</text>
        </view>
        <view class="sg-baseline" />
      </view>

      <view class="sg-actions">
        <view class="btn btn--sand" :class="{ 'btn--disabled': isEmpty || state.saving }" @tap="clearPad">清除</view>
        <view class="btn btn--paper" :class="{ 'btn--disabled': state.saving }" @tap="cancel">取消</view>
        <view class="btn btn--accent sg-confirm" :class="{ 'btn--disabled': isEmpty || state.saving }" @tap="confirmPad">
          <text class="btn__text">{{ state.saving ? '保存中...' : '确认签名' }}</text>
        </view>
      </view>

      <text class="sg-note">签名图片会随战报一起保存，请确认字迹清晰。</text>
    </view>
  </AppShell>
</template>

<script setup>
import { getCurrentInstance, nextTick, onMounted, ref } from 'vue'
import { onLoad, onReady, onUnload } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import AppTopbar from '@/components/layout/AppTopbar.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useSignatureController } from '@/features/signature/controller'

const controller = useSignatureController()
const state = controller.state
const isEmpty = controller.isEmpty

const instance = getCurrentInstance()
const rect = ref({ width: 0, height: 0, left: 0, top: 0 })
let context = null

function canvasQuery() {
  const query = uni.createSelectorQuery()
  if (instance?.proxy) query.in(instance.proxy)
  return query
}

function measure() {
  canvasQuery()
    .select('#sign-pad')
    .boundingClientRect((box) => {
      if (!box) return
      rect.value = {
        width: Number(box.width || 0),
        height: Number(box.height || 0),
        left: Number(box.left || 0),
        top: Number(box.top || 0),
      }
    })
    .exec()
}

function getContext() {
  if (!context) {
    context = uni.createCanvasContext('sign-pad', instance?.proxy)
  }
  return context
}

function pointFromEvent(event) {
  const touch = (event.touches && event.touches[0])
    || (event.changedTouches && event.changedTouches[0])
    || event
  const rawX = touch.x !== undefined ? touch.x : Number(touch.clientX || 0) - rect.value.left
  const rawY = touch.y !== undefined ? touch.y : Number(touch.clientY || 0) - rect.value.top
  return { x: Number(rawX) || 0, y: Number(rawY) || 0 }
}

function strokeStyle(ctx) {
  ctx.setStrokeStyle('#0b0b0c')
  ctx.setFillStyle('#0b0b0c')
  ctx.setLineWidth(4)
  ctx.setLineCap('round')
  ctx.setLineJoin('round')
}

function drawDot(point) {
  const ctx = getContext()
  strokeStyle(ctx)
  ctx.beginPath()
  ctx.arc(point.x, point.y, 1.6, 0, Math.PI * 2)
  ctx.fill()
  ctx.draw(true)
}

function drawSegment(from, to) {
  const ctx = getContext()
  strokeStyle(ctx)
  ctx.beginPath()
  ctx.moveTo(from.x, from.y)
  ctx.lineTo(to.x, to.y)
  ctx.stroke()
  ctx.draw(true)
}

function onTouchStart(event) {
  if (state.saving) return
  const point = pointFromEvent(event)
  const started = controller.actions.beginStroke(point)
  if (started) drawDot(point)
}

function onTouchMove(event) {
  if (state.saving) return
  const point = pointFromEvent(event)
  const current = state.currentStroke
  const last = current.length ? current[current.length - 1] : null
  const added = controller.actions.addPoint(point)
  if (added && last) drawSegment(last, point)
}

function onTouchEnd() {
  if (state.saving) return
  controller.actions.endStroke()
}

function clearPad() {
  if (state.saving) return
  controller.actions.clear()
  const ctx = getContext()
  ctx.clearRect(0, 0, rect.value.width, rect.value.height)
  ctx.draw()
}

function cancel() {
  if (state.saving) return
  controller.actions.cancel()
}

function signatureBounds() {
  let minX = Infinity
  let minY = Infinity
  let maxX = -Infinity
  let maxY = -Infinity
  for (const stroke of state.strokes) {
    for (const point of stroke) {
      minX = Math.min(minX, point.x)
      minY = Math.min(minY, point.y)
      maxX = Math.max(maxX, point.x)
      maxY = Math.max(maxY, point.y)
    }
  }
  if (!Number.isFinite(minX) || !Number.isFinite(minY)) return null
  const padding = 10
  const x = Math.max(0, Math.floor(minX - padding))
  const y = Math.max(0, Math.floor(minY - padding))
  const width = Math.max(1, Math.min(rect.value.width - x, Math.ceil(maxX - minX + padding * 2)))
  const height = Math.max(1, Math.min(rect.value.height - y, Math.ceil(maxY - minY + padding * 2)))
  return { x, y, width, height }
}

function exportSignature() {
  return new Promise((resolve, reject) => {
    const box = signatureBounds()
    const x = box ? box.x : 0
    const y = box ? box.y : 0
    const width = box ? box.width : (rect.value.width || 320)
    const height = box ? box.height : (rect.value.height || 220)
    uni.canvasToTempFilePath(
      {
        canvasId: 'sign-pad',
        x,
        y,
        width,
        height,
        destWidth: Math.round(width * 2),
        destHeight: Math.round(height * 2),
        fileType: 'png',
        success: (res) => resolve(res.tempFilePath),
        fail: (error) => reject(new Error(error?.errMsg || '导出签名失败，请重试')),
      },
      instance?.proxy,
    )
  })
}

async function confirmPad() {
  if (state.saving) return
  const result = await controller.actions.confirm(exportSignature)
  if (!result.ok && result.error) showUiToast(result.error)
}

onLoad((options = {}) => {
  controller.onLoad(options)
  nextTick(measure)
})

onReady(() => {
  nextTick(measure)
})

onMounted(() => {
  nextTick(measure)
})

onUnload(() => {
  controller.onUnload()
})
</script>

<style scoped>
.sg {
  min-height: 100vh;
}

.sg-top {
  padding: var(--status-bar-height) var(--gutter) 0;
}

.sg-head {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 18px var(--gutter) 0;
}

.sg-title {
  margin-top: 4px;
  font-size: 30px;
  line-height: 1.05;
  color: var(--text);
}

.sg-hint {
  font-size: 11px;
  line-height: 1.6;
  color: var(--muted);
}

.sg-pad-wrap {
  position: relative;
  margin: 16px var(--gutter) 0;
  padding: 0;
  background: #f7f7ef;
  clip-path: polygon(0 0, calc(100% - 16px) 0, 100% 16px, 100% 100%, 0 100%);
}

.sg-pad {
  display: block;
  width: 100%;
  height: 46vh;
  min-height: 220px;
  background: #f7f7ef;
}

.sg-placeholder {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  pointer-events: none;
}

.sg-placeholder__mark {
  font-size: 46px;
  line-height: 0.8;
  letter-spacing: 0.06em;
  color: #d7d5c6;
}

.sg-placeholder__text {
  font-size: 11px;
  letter-spacing: 0.12em;
  color: #96998e;
}

.sg-baseline {
  position: absolute;
  right: 18px;
  bottom: 44px;
  left: 18px;
  height: 1px;
  background: #d7d5c6;
  pointer-events: none;
}

.sg-actions {
  display: flex;
  gap: 8px;
  padding: 16px var(--gutter) 0;
}

.sg-actions .btn {
  flex: 1;
}

.sg-note {
  display: block;
  padding: 10px var(--gutter) 0;
  font-size: 9px;
  line-height: 1.6;
  color: var(--muted);
  text-align: center;
}
</style>
