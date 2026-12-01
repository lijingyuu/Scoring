import { reactive } from 'vue'

/**
 * 全局导航过渡反馈。
 *
 * 旧页面在 native 转场期间保持不动时，点击后必须立刻给出反馈；
 * 统一显示页面底色 + 强调色标记，新页面 onShow 时关闭。
 * 最短展示 160ms，避免快速页面切换时反馈一闪而过。
 */

const MIN_VISIBLE_MS = 160

const state = reactive({
  visible: false,
  label: '加载中',
})

let visibleAt = 0
let timeoutTimer = null
let hideTimer = null

function clearTimers() {
  if (timeoutTimer) {
    clearTimeout(timeoutTimer)
    timeoutTimer = null
  }
  if (hideTimer) {
    clearTimeout(hideTimer)
    hideTimer = null
  }
}

export function startNavigation(label = '加载中') {
  clearTimers()
  state.label = label || '加载中'
  state.visible = true
  visibleAt = Date.now()
  timeoutTimer = setTimeout(() => {
    state.visible = false
    timeoutTimer = null
  }, 4000)
}

export function stopNavigation() {
  if (timeoutTimer) {
    clearTimeout(timeoutTimer)
    timeoutTimer = null
  }
  const elapsed = Date.now() - visibleAt
  if (state.visible && elapsed < MIN_VISIBLE_MS) {
    if (!hideTimer) {
      hideTimer = setTimeout(() => {
        state.visible = false
        hideTimer = null
      }, MIN_VISIBLE_MS - elapsed)
    }
    return
  }
  state.visible = false
}

export function useNavigationFeedback() {
  return { state, startNavigation, stopNavigation }
}
