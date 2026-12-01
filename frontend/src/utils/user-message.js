/**
 * 用户可见错误文案清洗。
 *
 * 原则：界面永远不出现 URL、HTTP 状态码、request:fail、errMsg 等技术细节；
 * 技术细节只写 console，业务 message（如“密码错误”“赛事不存在”）保留。
 */

const TECHNICAL_PATTERNS = [
  /request:fail/i,
  /invalid url/i,
  /errmsg/i,
  /timeout/i,
  /network\s*(error|request|fail)?/i,
  /\/api\//i,
  /https?:\/\//i,
  /HTTP\s*[45]\d\d/i,
  /statusCode/i,
  /^5\d\d$/,
  /^4\d\d$/,
]

const NETWORK_PATTERN = /网络(请求|连接)?失败|连接失败|请求超时|网络超时|离线|请检查网络/
const SERVER_PATTERN = /服务(暂时)?不可用|服务器错误|系统繁忙|稍后重试/
const LOGIN_PATTERN = /401|登录态|登录已过期|未登录|重新登录/
const PERMISSION_PATTERN = /403|无权限|权限不足|没有权限|越权/
const NOT_FOUND_PATTERN = /404|不存在|未找到|已删除/

export function toUserMessage(value, fallback = '操作失败，请稍后重试') {
  const raw = typeof value === 'string' ? value : value?.message || ''
  const text = String(raw || '').trim()
  if (!text) return fallback

  if (TECHNICAL_PATTERNS.some((pattern) => pattern.test(text))) {
    return '网络连接失败，请检查网络后重试'
  }
  if (NETWORK_PATTERN.test(text)) {
    return '网络连接失败，请检查网络后重试'
  }
  if (SERVER_PATTERN.test(text)) {
    return '服务暂时不可用，请稍后重试'
  }
  if (LOGIN_PATTERN.test(text)) {
    return '登录已过期，请重新登录'
  }
  if (PERMISSION_PATTERN.test(text)) {
    return '当前账号没有权限执行此操作'
  }
  if (NOT_FOUND_PATTERN.test(text)) {
    return '内容不存在或已被删除'
  }
  return text
}

let installed = false

/**
 * 控制器里仍有直接 uni.showToast / uni.showModal 的调用；
 * 在 App 启动时挂一层兜底，避免原始 errMsg 漏到用户面前。
 */
export function setupUserMessageGuards() {
  if (installed) return
  if (typeof uni === 'undefined') return
  installed = true

  const originalShowToast = uni.showToast
  if (typeof originalShowToast === 'function') {
    uni.showToast = function patchedShowToast(options = {}) {
      const title = toUserMessage(options.title, '操作失败，请稍后重试')
      return originalShowToast.call(uni, { ...options, title })
    }
  }

  const originalShowModal = uni.showModal
  if (typeof originalShowModal === 'function') {
    uni.showModal = function patchedShowModal(options = {}) {
      const content = options.content
        ? toUserMessage(options.content, '操作失败，请稍后重试')
        : options.content
      return originalShowModal.call(uni, { ...options, content })
    }
  }
}
