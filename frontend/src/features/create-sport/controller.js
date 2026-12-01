import { reactive } from 'vue'
import { guardProfileBeforeAction } from '@/store/auth'
import { navigateBackOrHome } from '@/utils/back-navigation'

/** 选择运动：建赛前的资料门槛与羽毛球/排球入口。 */
export function useCreateSportController() {
  const state = reactive({
    checkingProfile: true,
    error: '',
  })

  function goBack() {
    // 分享卡片直达本页时页面栈只有本页，navigateBack 无效，需回退到首页
    navigateBackOrHome()
  }

  async function openBadminton() {
    if (!(await guardProfileBeforeAction('请先完善个人资料，再创建比赛'))) {
      return false
    }
    uni.navigateTo({ url: '/pkg-create/index' })
    return true
  }

  async function openVolleyball() {
    if (!(await guardProfileBeforeAction('请先完善个人资料，再创建比赛'))) {
      return false
    }
    uni.navigateTo({ url: '/pkg-create/volleyball' })
    return true
  }

  async function onLoad() {
    state.checkingProfile = true
    state.error = ''
    try {
      const allowed = await guardProfileBeforeAction('请先完善个人资料，再创建比赛')
      if (!allowed) {
        navigateBackOrHome()
        return { ok: false, redirected: true }
      }
      return { ok: true }
    } catch (error) {
      state.error = error?.message || ''
      return { ok: false, error: state.error }
    } finally {
      state.checkingProfile = false
    }
  }

  return {
    state,
    actions: {
      goBack,
      openBadminton,
      openVolleyball,
    },
    onLoad,
  }
}
