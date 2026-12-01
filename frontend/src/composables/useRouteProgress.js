import { reactive } from 'vue'

/**
 * 真实路由跳转（navigateTo）的等待反馈。
 *
 * 微信原生转场本身立即开始，所以这里只在跳转明显变慢时才显示顶部进度条：
 * 延迟 120ms 才出现，新页面 onShow 时立刻收起。
 */

const DELAY_MS = 120
const SAFETY_MS = 4000

const state = reactive({ visible: false })

let seq = 0
let delayTimer = null
let safetyTimer = null

function clearTimers() {
  if (delayTimer) {
    clearTimeout(delayTimer)
    delayTimer = null
  }
  if (safetyTimer) {
    clearTimeout(safetyTimer)
    safetyTimer = null
  }
}

export function startRouteProgress() {
  const token = ++seq
  clearTimers()
  state.visible = false
  delayTimer = setTimeout(() => {
    delayTimer = null
    if (token === seq) state.visible = true
  }, DELAY_MS)
  safetyTimer = setTimeout(() => {
    safetyTimer = null
    finishRouteProgress()
  }, SAFETY_MS)
}

export function finishRouteProgress() {
  seq += 1
  clearTimers()
  state.visible = false
}

export function useRouteProgress() {
  return { state, startRouteProgress, finishRouteProgress }
}
