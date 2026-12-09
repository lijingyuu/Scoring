import { reactive } from 'vue'
import { request, uploadAvatar, setUnauthorizedHandler } from '@/utils/request'

const TOKEN_KEY = 'scoring_token'

function isH5() {
  try {
    return typeof window !== 'undefined' && typeof document !== 'undefined'
  } catch (_) {
    return false
  }
}

const state = reactive({
  token: '',
  profile: null,
  profileCompleted: false,
  loading: false,
  popupVisible: false,
  nickname: '',
  avatarUrl: '',
})

let ensureAuthPromise = null
let requireProfilePromise = null
let resolveRequireProfile = null
let rejectRequireProfile = null
let autoPromptedProfileToken = ''

function loadToken() {
  if (!state.token) {
    state.token = uni.getStorageSync(TOKEN_KEY) || ''
  }
  return state.token
}

function resetProfileState() {
  state.profile = null
  state.profileCompleted = false
  state.nickname = ''
  state.avatarUrl = ''
}

function setToken(token) {
  state.token = token || ''
  if (state.token) {
    uni.setStorageSync(TOKEN_KEY, state.token)
    return
  }
  uni.removeStorageSync(TOKEN_KEY)
  autoPromptedProfileToken = ''
  resetProfileState()
}

function shouldResetToken(message) {
  return /401|登录态已失效|请先登录|无效token|用户不存在/i.test(message || '')
}

function applyProfile(profile) {
  state.profile = profile || null
  state.profileCompleted = !!profile?.profileCompleted
  state.nickname = profile?.nickname || ''
  state.avatarUrl = profile?.avatarUrl || ''
}

function promptIncompleteProfileOnce() {
  if (!state.token || state.profileCompleted || state.popupVisible) return
  if (autoPromptedProfileToken === state.token) return

  autoPromptedProfileToken = state.token
  state.popupVisible = true
}

async function fetchProfile() {
  if (!loadToken()) return null

  try {
    const profile = await request('/api/v1/users/me', { method: 'GET', silent: true })
    applyProfile(profile)
    return profile
  } catch (error) {
    if (shouldResetToken(error?.message)) {
      setToken('')
      if (!isH5()) {
        await ensureAuth()
        const profile = await request('/api/v1/users/me', { method: 'GET', silent: true })
        applyProfile(profile)
        return profile
      }
    }
    throw error
  }
}

export { fetchProfile }

// H5 登录跳转防连击：401 自动重登与并发调用同时触发时只 navigateTo 一次，
// 且当前页已是登录页（route 命中）时不再重复压栈。
let navigatingToLogin = false

function navigateToLoginOnce() {
  if (navigatingToLogin) return
  try {
    const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
    const current = pages.length ? pages[pages.length - 1] : null
    if (current && current.route === 'pages/auth/login') return
  } catch (_) {
    // getCurrentPages 不可用时跳过当前页判断
  }
  navigatingToLogin = true
  uni.navigateTo({
    url: '/pages/auth/login',
    complete: () => {
      navigatingToLogin = false
    },
  })
}

export async function ensureAuth() {
  if (isH5()) {
    if (loadToken()) return state.token
    if (ensureAuthPromise) return ensureAuthPromise

    navigateToLoginOnce()
    ensureAuthPromise = Promise.reject(new Error('请先登录'))
    ensureAuthPromise.finally(() => {
      ensureAuthPromise = null
    }).catch(() => {})
    return ensureAuthPromise
  }

  if (loadToken()) return state.token
  if (ensureAuthPromise) return ensureAuthPromise

  ensureAuthPromise = new Promise((resolve, reject) => {
    uni.login({
      provider: 'weixin',
      success: async (loginRes) => {
        if (!loginRes.code) {
          ensureAuthPromise = null
          reject(new Error('微信登录失败：未获取到 code'))
          return
        }

        try {
          const data = await request('/api/v1/auth/wechat-login', {
            method: 'POST',
            data: { code: loginRes.code },
            silent: true,
          })

          if (!data?.token) {
            throw new Error('登录失败：后端没有返回 token')
          }

          setToken(data.token)
          state.profileCompleted = !!data.profileCompleted
          promptIncompleteProfileOnce()
          resolve(state.token)
        } catch (error) {
          setToken('')
          reject(error)
        } finally {
          ensureAuthPromise = null
        }
      },
      fail: (error) => {
        ensureAuthPromise = null
        reject(new Error(error?.errMsg || '微信登录失败'))
      },
    })
  })

  return ensureAuthPromise
}

// 登录成功后的统一收尾：置 token + 资料态 + 必要时触发资料补全提示。
// 微信登录、账号密码登录/注册、PC 扫码登录共用，保证各登录入口行为一致。
function applyLoginResult(data) {
  setToken(data.token)
  state.profileCompleted = !!data.profileCompleted
  promptIncompleteProfileOnce()
}

// H5 账号密码登录/注册：与微信登录分支同为「成功置 token + 资料态并提示补全，失败清 token 抛错」。
export async function loginWithPassword(username, password) {
  try {
    const data = await request('/api/v1/auth/password-login', {
      method: 'POST',
      data: { username, password },
      silent: true,
    })

    if (!data?.token) {
      throw new Error('登录失败：后端没有返回 token')
    }

    applyLoginResult(data)
    return data.token
  } catch (error) {
    setToken('')
    throw error
  }
}

export async function registerWithPassword(username, password, nickname) {
  try {
    const data = await request('/api/v1/auth/register', {
      method: 'POST',
      data: { username, password, nickname },
      silent: true,
    })

    if (!data?.token) {
      throw new Error('注册失败：后端没有返回 token')
    }

    applyLoginResult(data)
    return data.token
  } catch (error) {
    setToken('')
    throw error
  }
}

// H5 微信扫码登录（复用 admin-web 同款小程序码票据机制，后端接口不变）：
// 出码 → pc-login-poll.js 轮询 status → CONFIRMED 携一次性 token 收尾。
export async function createPcLoginQr() {
  return request('/api/v1/auth/pc/qr-code', { method: 'POST', silent: true })
}

export async function queryPcLoginStatus(ticket) {
  return request('/api/v1/auth/pc/status?ticket=' + encodeURIComponent(ticket), { silent: true })
}

// 轮询层已保证只在 CONFIRMED 且带 token 时回调；无 token 视为异常直接抛错。
export function completePcLogin(data) {
  if (!data?.token) {
    throw new Error('登录失败：后端没有返回 token')
  }
  applyLoginResult(data)
  return data.token
}

// 主动引导和具体操作拦截共用同一个资料弹窗；只有拦截具体操作时才创建等待 Promise。
export async function requireProfile() {
  await ensureAuth()

  if (!state.profile) {
    try {
      await fetchProfile()
    } catch (error) {
      if (shouldResetToken(error?.message)) {
        await ensureAuth()
        await fetchProfile()
      } else {
        throw error
      }
    }
  }

  if (state.profileCompleted) return state.profile
  if (requireProfilePromise) return requireProfilePromise

  state.popupVisible = true
  requireProfilePromise = new Promise((resolve, reject) => {
    resolveRequireProfile = resolve
    rejectRequireProfile = reject
  })
  return requireProfilePromise
}

export async function guardProfileBeforeAction(message = '请先完善个人资料') {
  try {
    await requireProfile()
    return true
  } catch (error) {
    const title = error?.message === '你取消了资料补全'
      ? message
      : (error?.message || '操作失败')
    uni.showToast({ title, icon: 'none' })
    return false
  }
}
// 用户感知的“已登录”= 静默登录 token 存在且资料已完善；否则操作前需要先弹「需要登录」引导。
export function needsInteractiveLogin() {
  return !state.token || !state.profileCompleted
}

export async function openProfileEditor() {
  await ensureAuth()
  state.popupVisible = true

  if (!state.profile) {
    fetchProfile().catch(() => {
      // 手动打开资料编辑器不应被资料刷新阻塞；保存时后端仍会校验 token。
    })
  }
}

// 提交单飞：弹层双击/连点会重复上传头像、重复创建资料请求，进行中直接复用同一个 promise
let inFlightSubmit = null

export async function submitProfile(nickname, avatarUrl) {
  if (inFlightSubmit) {
    return inFlightSubmit
  }
  // accept explicit params (from popup local state);
  // fall back to global state for backward compatibility
  const nick = (nickname || state.nickname || '').trim()
  const avatar = avatarUrl || state.avatarUrl || ''

  if (!nick) {
    uni.showToast({ title: '请输入昵称', icon: 'none' })
    return
  }
  if (!avatar) {
    uni.showToast({ title: '请选择头像', icon: 'none' })
    return
  }

  state.loading = true
  inFlightSubmit = (async () => {
    try {
      const savedAvatarUrl = /^https?:\/\//i.test(avatar)
        ? avatar
        : await uploadAvatar(avatar)
      const profile = await request('/api/v1/auth/profile', {
        method: 'POST',
        data: {
          nickname: nick,
          avatarUrl: savedAvatarUrl,
        },
      })
      applyProfile(profile)
      state.popupVisible = false
      if (resolveRequireProfile) {
        resolveRequireProfile(profile)
      }
    } catch (error) {
      if (rejectRequireProfile) {
        rejectRequireProfile(error)
      }
      throw error
    } finally {
      state.loading = false
      requireProfilePromise = null
      resolveRequireProfile = null
      rejectRequireProfile = null
      inFlightSubmit = null
    }
  })()
  return inFlightSubmit
}

export function closeProfilePopup() {
  state.popupVisible = false
  if (rejectRequireProfile) {
    rejectRequireProfile(new Error('你取消了资料补全'))
  }
  requireProfilePromise = null
  resolveRequireProfile = null
  rejectRequireProfile = null
}

export async function bootstrapAuth() {
  loadToken()
  if (!state.token) {
    return
  }

  try {
    await fetchProfile()
    promptIncompleteProfileOnce()
  } catch (_) {
    // noop
  }
}


// 注册 401 自动重登：request 层收到 401 时静默调用本函数。
// 必须先清 token —— ensureAuth 只在无 token 时才会走 uni.login 重新登录；
// 并发安全天然由 ensureAuthPromise 单飞保证，无需额外加锁。
setUnauthorizedHandler(async () => {
  setToken('')
  await ensureAuth()
})

export const authState = state
