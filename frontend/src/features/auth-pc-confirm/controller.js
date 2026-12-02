import { computed, reactive } from 'vue'
import { request } from '@/utils/request'
import { navigateHome } from '@/utils/back-navigation'
import { authState, ensureAuth, fetchProfile } from '@/store/auth'

// 小程序码 scene 固定为 32 位十六进制 ticket
const TICKET_PATTERN = /^[0-9a-f]{32}$/

/** PC 登录确认：扫码票据校验、扫码上报、确认授权、错误/失效状态。 */
export function useAuthPcConfirmController() {
  const state = reactive({
    // loading | confirm | success | error
    phase: 'loading',
    error: '',
    confirming: false,
    ticket: '',
    // 票据已死（过期/已用/非扫码人）时不再提供重试
    ticketDead: false,
  })

  const nickname = computed(() => authState.profile?.nickname || authState.nickname || '')

  function goHome() {
    // 项目已移除原生 tabBar，switchTab 必然失败；navigateHome 自带 reLaunch 兜底
    navigateHome()
  }

  async function init() {
    state.phase = 'loading'
    state.error = ''
    try {
      await ensureAuth()
      try {
        await fetchProfile()
      } catch (_) {
        // 资料拉取失败不影响授权
      }
      // 上报扫码（幂等；失败不打断，confirm 允许 CREATED 直转 CONFIRMED）
      try {
        await request('/api/v1/auth/pc/scan', {
          method: 'POST',
          data: { ticket: state.ticket },
          silent: true,
        })
      } catch (_) {
        // noop
      }
      state.phase = 'confirm'
      return { ok: true }
    } catch (error) {
      state.phase = 'error'
      state.error = error?.message || '登录信息获取失败，请重试'
      return { ok: false, error: state.error }
    }
  }

  async function confirmLogin() {
    if (state.confirming) return { ok: false, error: '' }
    state.confirming = true
    state.error = ''
    try {
      await request('/api/v1/auth/pc/confirm', {
        method: 'POST',
        data: { ticket: state.ticket },
        // 页面负责渲染失败原因，避免再叠一层全局 toast
        silent: true,
      })
      state.phase = 'success'
      setTimeout(() => {
        navigateHome()
      }, 2000)
      return { ok: true }
    } catch (error) {
      const message = error?.message || '授权失败'
      state.error = message
      // 票据类不可恢复错误（过期/已用/无效/非扫码人）直接转错误页且不提供重试
      if (/过期|已被使用|无效|请使用扫码/.test(message)) {
        state.ticketDead = true
        state.phase = 'error'
        state.error = message || '二维码已失效，请回到电脑重新发起登录'
      }
      return { ok: false, error: state.error }
    } finally {
      state.confirming = false
    }
  }

  function onLoad(options = {}) {
    // 扫码进入时微信传入编码过的 scene；畸形输入（如游离 %）会让 decode 抛 URIError
    let scene = ''
    try {
      scene = options?.scene ? decodeURIComponent(options.scene) : ''
    } catch (_) {
      scene = ''
    }
    if (!TICKET_PATTERN.test(scene)) {
      state.phase = 'error'
      state.error = '二维码参数无效，请回到电脑重新发起登录'
      return
    }
    state.ticket = scene
    state.ticketDead = false
    init()
  }

  return {
    state,
    nickname,
    actions: {
      init,
      confirmLogin,
      goHome,
    },
    onLoad,
  }
}
