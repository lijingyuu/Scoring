import { describe, expect, it, vi, beforeEach } from 'vitest'

vi.mock('@/utils/request', () => ({
  request: vi.fn(),
  uploadAvatar: vi.fn(),
  setUnauthorizedHandler: vi.fn(),
}))

import { request, uploadAvatar, setUnauthorizedHandler } from '@/utils/request'

function createUniMock() {
  const storage = new Map()
  return {
    getSystemInfoSync: vi.fn(() => ({ uniPlatform: 'mp-weixin' })),
    getStorageSync: vi.fn((key) => storage.get(key) || ''),
    setStorageSync: vi.fn((key, value) => storage.set(key, value)),
    removeStorageSync: vi.fn((key) => storage.delete(key)),
    showToast: vi.fn(),
    login: vi.fn(),
  }
}

async function loadAuthStore() {
  vi.resetModules()
  global.uni = createUniMock()
  return import('./auth.js')
}

describe('auth profile editor', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('opens the manual profile editor without waiting for profile refresh', async () => {
    const auth = await loadAuthStore()
    auth.authState.token = 'token-1'
    global.uni.setStorageSync('scoring_token', 'token-1')
    request.mockReturnValueOnce(new Promise(() => {}))

    const promise = auth.openProfileEditor()
    await Promise.resolve()

    expect(auth.authState.popupVisible).toBe(true)
    expect(request).toHaveBeenCalledWith('/api/v1/users/me', { method: 'GET', silent: true })

    await expect(promise).resolves.toBeUndefined()
  })

  it('uploads a temporary avatar before saving the profile', async () => {
    const auth = await loadAuthStore()
    uploadAvatar.mockResolvedValueOnce('https://api.example.com/uploads/avatars/avatar.png')
    request.mockResolvedValueOnce({
      id: 'user-1',
      nickname: '测试用户',
      avatarUrl: 'https://api.example.com/uploads/avatars/avatar.png',
      profileCompleted: true,
    })

    await auth.submitProfile('测试用户', 'wxfile://tmp/avatar.png')

    expect(uploadAvatar).toHaveBeenCalledWith('wxfile://tmp/avatar.png')
    expect(request).toHaveBeenCalledWith('/api/v1/auth/profile', {
      method: 'POST',
      data: {
        nickname: '测试用户',
        avatarUrl: 'https://api.example.com/uploads/avatars/avatar.png',
      },
    })
  })

  it('registers a 401 handler that clears the token and re-logs in', async () => {
    const auth = await loadAuthStore()
    // 模块加载即注册（注册式解法，避免 request.js 与 store 循环依赖）
    expect(setUnauthorizedHandler).toHaveBeenCalledTimes(1)
    const handler = setUnauthorizedHandler.mock.calls[0][0]
    expect(typeof handler).toBe('function')

    auth.authState.token = 'expired-token'
    global.uni.setStorageSync('scoring_token', 'expired-token')
    global.uni.login = vi.fn(({ success }) => success({ code: 'wx-code' }))
    request.mockResolvedValueOnce({ token: 'fresh-token', profileCompleted: true })
    // jsdom 下 window/document 存在会被当成 web dev 模式；隐藏它们模拟小程序运行环境
    vi.stubGlobal('window', undefined)
    vi.stubGlobal('document', undefined)

    try {
      await handler()
    } finally {
      vi.unstubAllGlobals()
    }

    // 先清 token，ensureAuth 才会真正走 uni.login 重登
    expect(global.uni.removeStorageSync).toHaveBeenCalledWith('scoring_token')
    expect(request).toHaveBeenCalledWith('/api/v1/auth/wechat-login', {
      method: 'POST',
      data: { code: 'wx-code' },
      silent: true,
    })
    expect(auth.authState.token).toBe('fresh-token')
    expect(global.uni.getStorageSync('scoring_token')).toBe('fresh-token')
  })
})

describe('auth H5 password login', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('navigates to the login page and rejects when H5 has no token', async () => {
    const auth = await loadAuthStore()
    global.uni.navigateTo = vi.fn()

    await expect(auth.ensureAuth()).rejects.toThrow('请先登录')
    expect(global.uni.navigateTo).toHaveBeenCalledTimes(1)
    expect(global.uni.navigateTo).toHaveBeenCalledWith(
      expect.objectContaining({ url: '/pages/auth/login' })
    )
    expect(global.uni.login).not.toHaveBeenCalled()
  })

  it('returns the existing token on H5 without navigating', async () => {
    const auth = await loadAuthStore()
    global.uni.navigateTo = vi.fn()
    auth.authState.token = 'h5-token'
    global.uni.setStorageSync('scoring_token', 'h5-token')

    await expect(auth.ensureAuth()).resolves.toBe('h5-token')
    expect(global.uni.navigateTo).not.toHaveBeenCalled()
    expect(global.uni.login).not.toHaveBeenCalled()
  })

  it('loginWithPassword stores the token on success', async () => {
    const auth = await loadAuthStore()
    request.mockResolvedValueOnce({ token: 'pw-token', profileCompleted: true })

    const token = await auth.loginWithPassword('alice', 'secret')

    expect(request).toHaveBeenCalledWith('/api/v1/auth/password-login', {
      method: 'POST',
      data: { username: 'alice', password: 'secret' },
      silent: true,
    })
    expect(token).toBe('pw-token')
    expect(auth.authState.token).toBe('pw-token')
    expect(global.uni.getStorageSync('scoring_token')).toBe('pw-token')
  })

  it('loginWithPassword clears the token and rethrows the backend message on failure', async () => {
    const auth = await loadAuthStore()
    auth.authState.token = 'stale-token'
    global.uni.setStorageSync('scoring_token', 'stale-token')
    request.mockRejectedValueOnce(new Error('用户名或密码错误'))

    await expect(auth.loginWithPassword('alice', 'wrong')).rejects.toThrow('用户名或密码错误')
    expect(global.uni.removeStorageSync).toHaveBeenCalledWith('scoring_token')
    expect(auth.authState.token).toBe('')
  })

  it('registerWithPassword posts the nickname and stores the token', async () => {
    const auth = await loadAuthStore()
    request.mockResolvedValueOnce({ token: 'reg-token', profileCompleted: false })

    const token = await auth.registerWithPassword('bob_1', 'secret', '鲍勃')

    expect(request).toHaveBeenCalledWith('/api/v1/auth/register', {
      method: 'POST',
      data: { username: 'bob_1', password: 'secret', nickname: '鲍勃' },
      silent: true,
    })
    expect(token).toBe('reg-token')
    expect(global.uni.getStorageSync('scoring_token')).toBe('reg-token')
  })
})

describe('auth H5 PC 扫码登录', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('createPcLoginQr posts to the qr-code endpoint', async () => {
    const auth = await loadAuthStore()
    request.mockResolvedValueOnce({
      ticket: 'ticket-1',
      qrImage: 'data:image/png;base64,xxx',
      expireSeconds: 180,
    })

    const data = await auth.createPcLoginQr()

    expect(request).toHaveBeenCalledWith('/api/v1/auth/pc/qr-code', {
      method: 'POST',
      silent: true,
    })
    expect(data.ticket).toBe('ticket-1')
  })

  it('queryPcLoginStatus encodes the ticket into the query string', async () => {
    const auth = await loadAuthStore()
    request.mockResolvedValueOnce({ status: 'CREATED' })

    await auth.queryPcLoginStatus('a b&c=1/2')

    expect(request).toHaveBeenCalledWith(
      '/api/v1/auth/pc/status?ticket=' + encodeURIComponent('a b&c=1/2'),
      { silent: true }
    )
  })

  it('completePcLogin throws and stores nothing without a token', async () => {
    const auth = await loadAuthStore()

    expect(() => auth.completePcLogin({ status: 'CONFIRMED' })).toThrow('登录失败：后端没有返回 token')
    expect(global.uni.setStorageSync).not.toHaveBeenCalledWith('scoring_token', expect.anything())
    expect(auth.authState.token).toBe('')
  })

  it('completePcLogin applies the login result and returns the token', async () => {
    const auth = await loadAuthStore()

    const token = auth.completePcLogin({ token: 'pc-token', profileCompleted: true })

    expect(token).toBe('pc-token')
    expect(auth.authState.token).toBe('pc-token')
    expect(auth.authState.profileCompleted).toBe(true)
    expect(global.uni.getStorageSync('scoring_token')).toBe('pc-token')
  })
})
