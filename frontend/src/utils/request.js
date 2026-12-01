import { toUserMessage } from './user-message'

// 统一 base URL 规则：H5（有 window/document）走同源，其余按构建环境取 VITE_API_BASE_URL_DEVELOPMENT / VITE_API_BASE_URL
export function getBaseUrl() {
  try {
    if (typeof window !== 'undefined' && typeof document !== 'undefined') return ''
  } catch (_) {
    // noop
  }

  if (import.meta.env.DEV) {
    return import.meta.env.VITE_API_BASE_URL_DEVELOPMENT || ''
  }
  return import.meta.env.VITE_API_BASE_URL || ''
}

const BASE_URL = getBaseUrl()
const REQUEST_TIMEOUT = 10000

// 401 自动重登处理器：由 store/auth.js 通过 setUnauthorizedHandler 注册。
// 这里用注册式而非静态 import，因为 store/auth.js 已 import 本文件，直接互相 import 会形成循环依赖。
let unauthorizedHandler = null

export function setUnauthorizedHandler(handler) {
  unauthorizedHandler = handler
}

function getToken() {
  try {
    return uni.getStorageSync('scoring_token') || ''
  } catch (_) {
    return ''
  }
}

function extractApiErrorMessage(data) {
  // 非 2xx 时后端仍返回 ApiResponse 结构（{code, message}），
  // 优先用业务 message，避免提示退化为“HTTP 403”。
  if (data && typeof data === 'object' && Number.isInteger(data.code) && data.code !== 0) {
    return data.message || ''
  }
  if (typeof data === 'string' && data) {
    try {
      const parsed = JSON.parse(data)
      if (parsed && Number.isInteger(parsed.code) && parsed.code !== 0) return parsed.message || ''
    } catch (_) {
      // 非 JSON body，走 HTTP 状态码提示
    }
  }
  return ''
}

export function request(url, options = {}) {
  const { silent = false, timeout = REQUEST_TIMEOUT, ...requestOptions } = options
  const finalUrl = BASE_URL + url
  const isH5 = typeof window !== 'undefined' && typeof document !== 'undefined'

  if (!BASE_URL && !isH5) {
    console.error('[request] VITE_API_BASE_URL 未配置，小程序端无法使用相对 URL', {
      method: requestOptions.method || 'GET',
      url,
    })
    const error = new Error('网络连接失败，请检查网络后重试')
    error.code = 'NO_BASE_URL'
    return Promise.reject(error)
  }

  // 抽成内部函数：401 静默重登后需要原样重发一次
  function send(attempted, resolve, reject) {
    const token = getToken()
    const header = {
      ...(requestOptions.header || {}),
    }

    if (token) {
      header.Authorization = 'Bearer ' + token
    }

    uni.request({
      ...requestOptions,
      url: finalUrl,
      timeout,
      header,
      success(res) {
        if (res.statusCode === 401) {
          const rawMessage = extractApiErrorMessage(res.data) || '登录态已失效'
          const message = toUserMessage(rawMessage, '登录已过期，请重新登录')
          // 仅「首次 + 已注册 handler + 本次带 token」时静默重登（不 toast）并重发一次，防循环
          if (!attempted && unauthorizedHandler && token) {
            Promise.resolve()
              .then(() => unauthorizedHandler())
              .then(() => send(true, resolve, reject))
              .catch(() => reject(new Error(message)))
            return
          }
          const error = new Error(message)
          error.statusCode = 401
          error.rawMessage = rawMessage
          reject(error)
          return
        }

        if (res.statusCode !== 200) {
          const rawMessage = extractApiErrorMessage(res.data) || `HTTP ${res.statusCode}`
          const message = toUserMessage(rawMessage, '服务暂时不可用，请稍后重试')
          if (!silent) {
            uni.showToast({ title: message, icon: 'none' })
          }
          // 挂 HTTP 状态码供调用方区分失败类别（如锁守卫识别 403 无执裁权限）
          const error = new Error(message)
          error.statusCode = res.statusCode
          error.rawMessage = rawMessage
          reject(error)
          return
        }

        const body = res.data || {}
        if (body.code === 0) {
          resolve(body.data)
          return
        }

        const rawMessage = body.message || '请求失败'
        const message = toUserMessage(rawMessage, '请求失败，请稍后重试')
        if (!silent) {
          uni.showToast({ title: message, icon: 'none' })
        }
        const error = new Error(message)
        error.rawMessage = rawMessage
        reject(error)
      },
      fail(err) {
        const rawMessage = err?.errMsg || '网络请求失败'
        const message = toUserMessage(rawMessage, '网络连接失败，请检查网络后重试')
        console.error('[request] failed', {
          method: requestOptions.method || 'GET',
          url: finalUrl,
          message: rawMessage,
        })
        if (!silent) {
          uni.showToast({ title: message, icon: 'none' })
        }
        const error = new Error(message)
        error.rawMessage = rawMessage
        reject(error)
      },
    })
  }

  return new Promise((resolve, reject) => {
    send(false, resolve, reject)
  })
}

export function uploadAvatar(filePath, options = {}) {
  const { silent = false, timeout = REQUEST_TIMEOUT } = options
  const finalUrl = BASE_URL + '/api/v1/files/avatars'
  const isH5 = typeof window !== 'undefined' && typeof document !== 'undefined'

  if (!BASE_URL && !isH5) {
    console.error('[request] VITE_API_BASE_URL 未配置，小程序端无法上传头像')
    const error = new Error('网络连接失败，请检查网络后重试')
    error.code = 'NO_BASE_URL'
    return Promise.reject(error)
  }

  // 与 request 相同：401 静默重登后重发一次
  function send(attempted, resolve, reject) {
    const token = getToken()
    const header = {}

    if (token) {
      header.Authorization = 'Bearer ' + token
    }

    uni.uploadFile({
      url: finalUrl,
      filePath,
      name: 'file',
      header,
      timeout,
      success(res) {
        if (res.statusCode === 401) {
          const rawMessage = extractApiErrorMessage(res.data) || '登录态已失效'
          const message = toUserMessage(rawMessage, '登录已过期，请重新登录')
          if (!attempted && unauthorizedHandler && token) {
            Promise.resolve()
              .then(() => unauthorizedHandler())
              .then(() => send(true, resolve, reject))
              .catch(() => reject(new Error(message)))
            return
          }
          const error = new Error(message)
          error.statusCode = 401
          error.rawMessage = rawMessage
          reject(error)
          return
        }

        if (res.statusCode !== 200) {
          const rawMessage = extractApiErrorMessage(res.data) || '头像上传失败'
          const message = toUserMessage(rawMessage, '头像上传失败，请检查网络后重试')
          if (!silent) {
            uni.showToast({ title: message, icon: 'none' })
          }
          const error = new Error(message)
          error.statusCode = res.statusCode
          error.rawMessage = rawMessage
          reject(error)
          return
        }

        let body = {}
        try {
          body = typeof res.data === 'string' ? JSON.parse(res.data) : (res.data || {})
        } catch (_) {
          body = {}
        }

        if (body.code === 0 && body.data?.url) {
          resolve(body.data.url)
          return
        }

        const rawMessage = body.message || '头像上传失败'
        const message = toUserMessage(rawMessage, '头像上传失败，请稍后重试')
        if (!silent) {
          uni.showToast({ title: message, icon: 'none' })
        }
        const error = new Error(message)
        error.rawMessage = rawMessage
        reject(error)
      },
      fail(err) {
        const rawMessage = err?.errMsg || '头像上传失败'
        const message = toUserMessage(rawMessage, '头像上传失败，请检查网络后重试')
        console.error('[request] avatar upload failed', {
          url: finalUrl,
          message: rawMessage,
        })
        if (!silent) {
          uni.showToast({ title: message, icon: 'none' })
        }
        const error = new Error(message)
        error.rawMessage = rawMessage
        reject(error)
      },
    })
  }

  return new Promise((resolve, reject) => {
    send(false, resolve, reject)
  })
}
