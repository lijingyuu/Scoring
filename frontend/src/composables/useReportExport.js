import { getCurrentInstance, ref } from 'vue'
import { showUiToast } from '@/composables/useUiToast'
import { MOCK_ENABLED } from '@/utils/demo'
import {
  buildReportFileName,
  canvasToTempFilePath,
  downloadImage,
  drawReportToCanvas,
  prepareSignatureAssets,
  saveImageToAlbum,
} from '@/utils/report-export/export'

export const REPORT_EXPORT_CANVAS_ID = 'report-export'

export function useReportExport(buildModel) {
  const instance = getCurrentInstance()
  const generating = ref(false)
  const previewVisible = ref(false)
  const previewPath = ref('')
  const saving = ref(false)
  let currentModel = null

  async function generate() {
    if (generating.value) return
    generating.value = true
    uni.showLoading({ title: '正在生成表格...', mask: true })
    try {
      const model = typeof buildModel === 'function' ? buildModel() : buildModel
      if (!model) throw new Error('战报数据不完整')
      const assets = await prepareSignatureAssets(model)
      await drawReportToCanvas(REPORT_EXPORT_CANVAS_ID, model, assets, instance)
      const path = await canvasToTempFilePath(REPORT_EXPORT_CANVAS_ID, instance)
      currentModel = model
      previewPath.value = path
      previewVisible.value = true
    } catch (error) {
      showUiToast(error?.message || '生成表格失败，请重试')
    } finally {
      uni.hideLoading()
      generating.value = false
    }
  }

  function close() {
    previewVisible.value = false
  }

  function handleSaveError(error) {
    const message = String(error?.errMsg || error?.message || '')
    if (/auth|authorize|deny|permission/i.test(message)) {
      uni.showModal({
        title: '需要相册权限',
        content: '请在设置中允许保存图片到相册。',
        confirmText: '去设置',
        success: (result) => {
          if (result?.confirm && typeof uni.openSetting === 'function') uni.openSetting()
        },
      })
      return
    }
    showUiToast('保存失败，请重试')
  }

  async function save() {
    if (saving.value || !previewPath.value) return
    saving.value = true
    try {
      const fileName = buildReportFileName(currentModel)
      try {
        await saveImageToAlbum(previewPath.value)
        showUiToast('已保存到相册')
      } catch (error) {
        if (error?.unsupported || typeof document !== 'undefined') {
          if (downloadImage(previewPath.value, fileName)) showUiToast('图片已下载')
          else showUiToast('当前环境不支持保存图片')
          return
        }
        handleSaveError(error)
      }
    } finally {
      saving.value = false
    }
  }

  if (MOCK_ENABLED) {
    // 样张验收钩子：自动化直接触发生成/保存，不参与正式构建
    const hook = {
      generate,
      save,
      close,
      state: () => ({
        generating: generating.value,
        previewVisible: previewVisible.value,
        previewPath: previewPath.value,
      }),
    }
    if (typeof globalThis !== 'undefined') globalThis.__REPORT_EXPORT_ACTION__ = hook
    if (typeof wx !== 'undefined') wx.__REPORT_EXPORT_ACTION__ = hook
    try {
      if (typeof getApp === 'function') {
        const app = getApp()
        if (app) app.__REPORT_EXPORT_ACTION__ = hook
      }
    } catch (_) {
      // App 尚未就绪时忽略
    }
  }

  return {
    generating,
    previewVisible,
    previewPath,
    saving,
    generate,
    save,
    close,
  }
}
