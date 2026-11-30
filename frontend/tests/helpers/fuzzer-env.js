/**
 * 无头混沌 / 页面挂载测试的 uni 环境垫片（羽毛球与排球共用）
 *
 * 运行时模块会真实调用 uni.setStorageSync / getStorageSync / removeStorageSync，
 * 本垫片在 Node/Vitest 无头环境下用内存 Map 提供同语义实现，并补齐少量
 * 页面级 no-op 接口，保证真实模块可以在测试进程中直接驱动。
 *
 * 注意：存储类接口刻意不用 vi.fn 包装（长批仿真会永久累积每次调用的全量
 * 状态实参，必须手动清理）；导航/提示类接口用 vi.fn，便于页面级用例断言
 * 跳转行为，其调用次数有限。这里用纯函数 + 每场 clearStorageSync 避免累积。
 *
 * 另外保留 onLoad 回调注册表：排球页面级用例用 vi.mock('@dcloudio/uni-app')
 * 把 onLoad 回调登记到这里，再由 mountLineup 取出并手动触发。
 */

import { vi } from 'vitest'

let registeredOnLoadHandler = null

export function getRegisteredOnLoadHandler() {
  return registeredOnLoadHandler
}

export function setRegisteredOnLoadHandler(handler) {
  registeredOnLoadHandler = handler
}

// 内存版 UniStorage，用于替代小程序的本地缓存
export function createMemoryStorage() {
  const store = new Map()
  return {
    getStorageSync(key) {
      return store.has(key) ? store.get(key) : ''
    },
    setStorageSync(key, value) {
      store.set(key, value)
    },
    removeStorageSync(key) {
      store.delete(key)
    },
    clearStorageSync() {
      store.clear()
    },
    _raw: store,
  }
}

// 初始化/重置 Node/Vitest 下的无头 uni 全局对象。
// 每次调用都会换上全新的内存 storage，天然实现「单场隔离」。
export function setupFuzzerEnvironment() {
  const memoryStorage = createMemoryStorage()

  const mockUni = {
    getStorageSync: (key) => memoryStorage.getStorageSync(key),
    setStorageSync: (key, val) => memoryStorage.setStorageSync(key, val),
    removeStorageSync: (key) => memoryStorage.removeStorageSync(key),
    clearStorageSync: () => memoryStorage.clearStorageSync(),
    showToast: vi.fn(),
    hideToast: vi.fn(),
    showModal: vi.fn(({ success } = {}) => {
      if (typeof success === 'function') success({ confirm: true, cancel: false })
    }),
    showActionSheet: vi.fn(({ success } = {}) => {
      if (typeof success === 'function') success({ tapIndex: 0 })
    }),
    showLoading: vi.fn(),
    hideLoading: vi.fn(),
    redirectTo: vi.fn(),
    navigateTo: vi.fn(),
    navigateBack: vi.fn(),
    reLaunch: vi.fn(),
    switchTab: vi.fn(),
    getSystemInfoSync: () => ({
      windowWidth: 1280,
      windowHeight: 800,
      screenWidth: 1280,
      screenHeight: 800,
      statusBarHeight: 20,
      platform: 'devtools',
    }),
  }

  globalThis.uni = mockUni

  return {
    storage: memoryStorage,
    uni: mockUni,
  }
}
