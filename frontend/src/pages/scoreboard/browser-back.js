// uni-h5 在路由守卫前就会出栈并触发 onUnload。须从 H5 入口先于路由注册，
// 仅在记分页可见时拦截，复用已有历史项恢复位置，不新增历史记录。
let activeGuard

export function watchScoreboardBack(shouldBlockBack) {
  const guard = { position: window.history.state?.position, shouldBlockBack }
  activeGuard = guard
  return () => {
    if (activeGuard === guard) activeGuard = undefined
  }
}

window.addEventListener('popstate', event => {
  const guard = activeGuard
  if (!guard) return
  const position = event.state?.position
  if (guard.restoring && position === guard.position) {
    guard.restoring = false
    event.stopImmediatePropagation()
    return
  }
  if (position < guard.position && guard.shouldBlockBack()) {
    event.stopImmediatePropagation()
    guard.restoring = true
    window.history.go(guard.position - position)
  }
}, true)
