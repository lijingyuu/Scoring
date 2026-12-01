import { computed, reactive } from 'vue'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { buildSignatureResultEvent } from '@/utils/signature-capture'

const MIN_POINT_DISTANCE = 1.5

function cleanText(value) {
  return typeof value === 'string' ? value.trim() : ''
}

function normalizePoint(point) {
  const x = Number(point?.x)
  const y = Number(point?.y)
  return {
    x: Number.isFinite(x) ? x : 0,
    y: Number.isFinite(y) ? y : 0,
  }
}

/** 画布导出的临时文件/DataURL 转为 DataURL（签名结果回传格式）。 */
export function signatureFileToDataUrl(tempFilePath) {
  const filePath = cleanText(tempFilePath)
  if (!filePath) return Promise.reject(new Error('签名图片为空'))
  if (/^data:image\//.test(filePath)) return Promise.resolve(filePath)

  if (typeof uni.getFileSystemManager === 'function') {
    return new Promise((resolve, reject) => {
      uni.getFileSystemManager().readFile({
        filePath,
        encoding: 'base64',
        success: (res) => resolve('data:image/jpeg;base64,' + res.data),
        fail: () => reject(new Error('读取签名失败，请重试')),
      })
    })
  }

  if (typeof fetch === 'function' && typeof FileReader !== 'undefined') {
    return fetch(filePath)
      .then((res) => res.blob())
      .then(
        (blob) =>
          new Promise((resolve, reject) => {
            const reader = new FileReader()
            reader.onload = () => resolve(String(reader.result || ''))
            reader.onerror = () => reject(new Error('读取签名失败，请重试'))
            reader.readAsDataURL(blob)
          }),
      )
  }

  return Promise.reject(new Error('当前环境不支持保存签名'))
}

/**
 * 签名采集：笔画数据、清空/取消、确认后回调页面导出图片并通过事件回传结果。
 * 画布尺寸、缩放与绘制属于新 UI；控制器只维护签名语义数据与结果事件。
 */
export function useSignatureController() {
  const state = reactive({
    eventKey: '',
    label: '',
    saving: false,
    strokes: [],
    currentStroke: [],
    resultEmitted: false,
  })

  const isEmpty = computed(
    () => state.strokes.length === 0 && state.currentStroke.length === 0,
  )

  function onLoad(options = {}) {
    state.eventKey = cleanText(decodeURIComponent(options.eventKey || ''))
    state.label = cleanText(decodeURIComponent(options.label || ''))
  }

  function beginStroke(point) {
    if (state.saving) return false
    state.currentStroke = [normalizePoint(point)]
    return true
  }

  function addPoint(point) {
    if (!state.currentStroke.length || state.saving) return false
    const next = normalizePoint(point)
    const last = state.currentStroke[state.currentStroke.length - 1]
    const distance = Math.sqrt((next.x - last.x) ** 2 + (next.y - last.y) ** 2)
    if (distance < MIN_POINT_DISTANCE) return false
    state.currentStroke.push(next)
    return true
  }

  function endStroke() {
    if (!state.currentStroke.length) return false
    state.strokes.push(state.currentStroke)
    state.currentStroke = []
    return true
  }

  function clear() {
    if (state.saving) return false
    state.strokes = []
    state.currentStroke = []
    return true
  }

  function emitSignatureResult(payload) {
    if (state.resultEmitted || !state.eventKey) return
    state.resultEmitted = true
    uni.$emit(buildSignatureResultEvent(state.eventKey), payload)
  }

  function cancel() {
    if (state.saving) return false
    emitSignatureResult({ cancelled: true })
    navigateBackOrHome()
    return true
  }

  /**
   * 确认签名。exportSignature 由页面提供：接收笔画数组，返回 dataUrl 或
   * 画布导出的临时文件路径（画布绘制/导出属于渲染层）。
   */
  async function confirm(exportSignature) {
    if (state.saving) return { ok: false, error: '' }
    if (isEmpty.value) {
      return { ok: false, error: '签名内容为空，请先绘制' }
    }
    state.saving = true
    try {
      const strokes = state.strokes.map((stroke) =>
        stroke.map((point) => ({ x: point.x, y: point.y })),
      )
      const exported = await exportSignature(strokes)
      const dataUrl = await signatureFileToDataUrl(exported)
      emitSignatureResult({ dataUrl })
      navigateBackOrHome()
      return { ok: true, dataUrl }
    } catch (error) {
      return { ok: false, error: error?.message || '保存签名失败，请重试' }
    } finally {
      state.saving = false
    }
  }

  function onUnload() {
    emitSignatureResult({ cancelled: true })
  }

  return {
    state,
    isEmpty,
    actions: {
      beginStroke,
      addPoint,
      endStroke,
      clear,
      cancel,
      confirm,
    },
    onLoad,
    onUnload,
  }
}
