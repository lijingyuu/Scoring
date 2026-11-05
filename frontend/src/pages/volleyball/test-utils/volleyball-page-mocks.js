import { vi } from 'vitest'
import { setRegisteredOnLoadHandler, setupFuzzerEnvironment } from '../fuzzer-env'

// 页面级 SFC 挂载的共享 mock 栈。导入本模块即完成 uni 全局垫片与
// lineage/权限/锁/请求/播报等边界的替身注册，供 mountLineup 与后续页面
// 挂载用例复用，避免每个测试文件各抄一份易漂移的 mock 组合。
setupFuzzerEnvironment()

vi.mock('@dcloudio/uni-app', () => ({
  onLoad: vi.fn((cb) => { setRegisteredOnLoadHandler(cb) }),
  onUnload: vi.fn(),
  onBackPress: vi.fn(),
  onReady: vi.fn(),
  onShow: vi.fn(),
  onHide: vi.fn(),
}))

vi.mock('@/components/RefereeAuthPopup.vue', () => ({
  default: { name: 'RefereeAuthPopup', render: () => null },
}))
vi.mock('@/components/LockMask.vue', () => ({
  default: { name: 'LockMask', render: () => null },
}))

vi.mock('@/composables/use-lock-guard', async () => {
  const { ref } = await import('vue')
  return {
    useLockGuard: () => ({
      maskMode: ref(''),
      maskTitle: ref(''),
      maskMessage: ref(''),
      maskScore: ref(''),
      retryDisabled: ref(false),
      retrying: ref(false),
      showDenied: vi.fn(),
      showLost: vi.fn(),
      acquireGuarded: async () => ({ success: true, editable: true, sameSession: true }),
      retry: vi.fn(),
      back: vi.fn(),
      stop: vi.fn(),
    }),
  }
})

vi.mock('@/utils/back-navigation', () => ({ navigateBackOrHome: vi.fn() }))

vi.mock('@/utils/request', () => ({ request: vi.fn(() => Promise.resolve({})) }))

vi.mock('@/store/auth', () => ({
  authState: { user: { id: 'referee_1', name: 'ref' } },
  guardProfileBeforeAction: vi.fn(async () => true),
  ensureAuth: vi.fn(async () => true),
  isAuthenticated: () => true,
}))

vi.mock('@/utils/match-guard', () => ({ requireMatchOperator: vi.fn(async () => true) }))

vi.mock('@/utils/match-lock', () => ({
  acquireMatchLockWithRetry: vi.fn(async () => ({ success: true, editable: true, sameSession: true })),
  releaseMatchLock: vi.fn(async () => {}),
  startMatchLockHeartbeat: vi.fn(() => () => {}),
  stopMatchLockHeartbeat: vi.fn(),
  loadMatchLockToken: vi.fn(() => 'mock-token'),
  createMatchLockToken: vi.fn(() => 'mock-token'),
  saveMatchLockToken: vi.fn(),
  clearMatchLockToken: vi.fn(),
  matchLockHeader: vi.fn(() => ({})),
}))

vi.mock('@/composables/useScoreAnnouncer', () => ({
  useScoreAnnouncer: () => ({
    announceScore: vi.fn(),
    isMuted: { value: true },
    toggleMuted: vi.fn(),
    isScoreMuted: { value: true },
    toggleScoreMuted: vi.fn(),
    destroyScoreAnnouncer: vi.fn(),
  }),
}))
