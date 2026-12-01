import { reactive } from 'vue'

/**
 * 轻提示。只承载展示文案，不参与业务判断。
 */

const state = reactive({
  visible: false,
  text: '',
})

let timer = null

function hide() {
  state.visible = false
  if (timer) {
    clearTimeout(timer)
    timer = null
  }
}

function show(text, duration = 2000) {
  const message = String(text || '').trim()
  if (!message) return
  if (timer) {
    clearTimeout(timer)
    timer = null
  }
  state.text = message
  state.visible = true
  timer = setTimeout(() => {
    state.visible = false
    timer = null
  }, Math.max(800, Number(duration) || 2000))
}

export function useUiToast() {
  return { state, show, hide }
}

export { show as showUiToast, hide as hideUiToast }
