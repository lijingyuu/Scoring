import { computed, reactive } from 'vue'
import {
  authState,
  ensureAuth,
  fetchProfile,
  guardProfileBeforeAction,
  openProfileEditor,
} from '@/store/auth'

export const SUPPORT_EMAIL = 'lijingyu05@163.com'

/** 我的：账号状态、资料入口、收藏/创建/归档入口。 */
export function useProfileController() {
  const state = reactive({
    actionLoading: false,
    error: '',
    supportEmail: SUPPORT_EMAIL,
  })

  const isLoggedIn = computed(() => !!authState.token)
  const profile = computed(() => authState.profile || null)
  const profileCompleted = computed(() => !!authState.profileCompleted)
  // 语义动作：未登录=登录；已登录未完善=完善资料；已完善=修改资料
  const primaryAction = computed(() => {
    if (!isLoggedIn.value) return 'login'
    return profileCompleted.value ? 'edit-profile' : 'complete-profile'
  })

  async function openFavorites() {
    if (!(await guardProfileBeforeAction('请先完善个人资料，再查看我的收藏'))) {
      return false
    }
    uni.navigateTo({ url: '/pkg-archive/mine-list?type=favorites' })
    return true
  }

  async function openCreated() {
    if (!(await guardProfileBeforeAction('请先完善个人资料，再查看我的创建'))) {
      return false
    }
    uni.navigateTo({ url: '/pkg-archive/mine-list?type=created' })
    return true
  }

  function openArchived() {
    uni.navigateTo({ url: '/pkg-archive/archived' })
  }

  async function runPrimaryAction() {
    if (state.actionLoading) return { ok: false, error: '' }
    state.actionLoading = true
    state.error = ''
    try {
      if (!isLoggedIn.value) {
        await ensureAuth()
        await fetchProfile()
        return { ok: true }
      }
      await openProfileEditor()
      return { ok: true }
    } catch (error) {
      state.error = error?.message || '操作失败'
      return { ok: false, error: state.error }
    } finally {
      state.actionLoading = false
    }
  }

  function onShow() {
    if (isLoggedIn.value) fetchProfile()
  }

  return {
    state,
    isLoggedIn,
    profile,
    profileCompleted,
    primaryAction,
    actions: {
      openFavorites,
      openCreated,
      openArchived,
      runPrimaryAction,
    },
    onShow,
  }
}
