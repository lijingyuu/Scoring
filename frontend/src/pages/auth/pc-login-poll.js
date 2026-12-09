// 小程序码扫码登录轮询控制器（纯逻辑，无 UI 依赖，便于单测）。
// 间隔必须 ≥1500ms：后端对 /auth/pc/status 有单独限流，更快会被 429
// （admin-web LoginView.vue 同为 1500ms，见其 POLL_INTERVAL_MS）。
export const POLL_INTERVAL_MS = 1500

// CONFIRMED 的 token 由后端一次性下发（原子置 CONSUMED），拿到即成功；
// CONSUMED 说明 token 响应已丢失，无法恢复，只能引导刷新重新扫码。
export function createPcLoginPoller({ fetchStatus, onUpdate, onConfirmed, onExpired, onConsumed }) {
  let timer = null
  // 代数守卫：stop() 或新 start() 都会自增；旧轮询的在途响应凭代数比对后作废，
  // 防止快速切换二维码时旧响应回调新 UI 或重复触发停止类回调。
  let generation = 0

  function stop() {
    generation++
    if (timer) {
      clearInterval(timer)
      timer = null
    }
  }

  async function pollOnce(ticket, gen) {
    try {
      const data = await fetchStatus(ticket)
      if (gen !== generation) return

      const status = data?.status
      if (status === 'SCANNED') {
        onUpdate?.({ nickname: data.nickname, avatarUrl: data.avatarUrl })
        return
      }
      if (status === 'EXPIRED') {
        stop()
        onExpired?.()
        return
      }
      if (status === 'CONSUMED') {
        stop()
        onConsumed?.()
        return
      }
      if (status === 'CONFIRMED' && data.token) {
        stop()
        onConfirmed?.(data)
        return
      }
      // CONFIRMED 无 token / CREATED → 继续轮询
    } catch (_) {
      // 网络波动不打断轮询，等下一拍
    }
  }

  function start(ticket) {
    stop()
    generation++
    const gen = generation
    timer = setInterval(() => {
      pollOnce(ticket, gen)
    }, POLL_INTERVAL_MS)
  }

  return { start, stop }
}
