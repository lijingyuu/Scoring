/**
 * A4 战报导出：签名图片准备、Canvas 导出、相册保存 / H5 下载。
 */
import { A4_WIDTH, A4_HEIGHT, paintReport } from './layout'

const DATA_URL_PATTERN = /^data:image\/([a-zA-Z0-9+.-]+);base64,(.*)$/

function extensionFor(mime) {
  if (mime === 'jpeg' || mime === 'jpg') return 'jpg'
  if (mime === 'webp') return 'webp'
  return 'png'
}

function hasFileSystem() {
  return typeof uni !== 'undefined'
    && typeof uni.getFileSystemManager === 'function'
    && typeof wx !== 'undefined'
    && wx.env
    && wx.env.USER_DATA_PATH
}

function writeDataUrlToTempFile(dataUrl, index) {
  return new Promise((resolve, reject) => {
    if (!hasFileSystem()) {
      // H5 直接使用 data URL；绘制和预览都支持
      resolve(dataUrl)
      return
    }
    const match = DATA_URL_PATTERN.exec(dataUrl)
    if (!match) {
      reject(new Error('签名图片格式不支持'))
      return
    }
    const extension = extensionFor(match[1])
    const filePath = `${wx.env.USER_DATA_PATH}/report-signature-${Date.now()}-${index}.${extension}`
    uni.getFileSystemManager().writeFile({
      filePath,
      data: match[2],
      encoding: 'base64',
      success: () => resolve(filePath),
      fail: () => reject(new Error('签名图片写入失败')),
    })
  })
}

function getImageSize(src) {
  return new Promise((resolve) => {
    if (typeof uni === 'undefined' || typeof uni.getImageInfo !== 'function') {
      resolve({ width: 4, height: 1 })
      return
    }
    uni.getImageInfo({
      src,
      success: (result) => resolve({
        width: Number(result?.width) || 4,
        height: Number(result?.height) || 1,
      }),
      fail: () => resolve({ width: 4, height: 1 }),
    })
  })
}

export async function prepareSignatureAssets(model) {
  const assets = new Map()
  const signatures = Array.isArray(model?.signatures) ? model.signatures : []
  const unique = []
  signatures.forEach((signature) => {
    const image = signature?.image
    if (image && !unique.includes(image)) unique.push(image)
  })

  for (let index = 0; index < unique.length; index += 1) {
    const image = unique[index]
    const path = DATA_URL_PATTERN.test(image)
      ? await writeDataUrlToTempFile(image, index)
      : image
    const size = await getImageSize(path)
    assets.set(image, { path, ...size })
  }
  return assets
}

export function drawReportToCanvas(canvasId, model, assets, instance) {
  const ctx = uni.createCanvasContext(canvasId, instance?.proxy)
  paintReport(ctx, model, assets)
  return new Promise((resolve, reject) => {
    let finished = false
    const timer = setTimeout(() => {
      if (finished) return
      finished = true
      reject(new Error('画布绘制超时'))
    }, 10000)
    try {
      ctx.draw(false, () => {
        if (finished) return
        finished = true
        clearTimeout(timer)
        resolve()
      })
    } catch (error) {
      clearTimeout(timer)
      if (finished) return
      finished = true
      reject(error)
    }
  })
}

export function canvasToTempFilePath(canvasId, instance) {
  return new Promise((resolve, reject) => {
    uni.canvasToTempFilePath(
      {
        canvasId,
        x: 0,
        y: 0,
        width: A4_WIDTH,
        height: A4_HEIGHT,
        destWidth: A4_WIDTH,
        destHeight: A4_HEIGHT,
        fileType: 'png',
        quality: 1,
        success: (result) => resolve(result.tempFilePath),
        fail: (error) => reject(new Error(error?.errMsg || '导出表格图片失败')),
      },
      instance?.proxy,
    )
  })
}

export function saveImageToAlbum(filePath) {
  return new Promise((resolve, reject) => {
    if (typeof uni?.saveImageToPhotosAlbum !== 'function') {
      reject(Object.assign(new Error('当前环境不支持保存到相册'), { unsupported: true }))
      return
    }
    uni.saveImageToPhotosAlbum({
      filePath,
      success: resolve,
      fail: reject,
    })
  })
}

export function downloadImage(filePath, fileName) {
  if (typeof document === 'undefined') return false
  try {
    const link = document.createElement('a')
    link.href = filePath
    link.download = fileName
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
    return true
  } catch (_) {
    return false
  }
}

function safeName(value) {
  return String(value || '')
    .replace(/[\\/:*?"<>|\s]+/g, '_')
    .slice(0, 40)
}

export function buildReportFileName(model) {
  const left = safeName(model?.meta?.leftName) || '左方'
  const right = safeName(model?.meta?.rightName) || '右方'
  const date = safeName(model?.meta?.dateText)
  return `比赛记录表_${model?.sport || '比赛'}_${left}vs${right}${date ? '_' + date : ''}.png`
}
