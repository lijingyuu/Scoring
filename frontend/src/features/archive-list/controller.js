import { computed, reactive } from 'vue'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { authState, ensureAuth, guardProfileBeforeAction, requireProfile } from '@/store/auth'
import { request } from '@/utils/request'

const CONFIGS = {
  favorites: {
    endpoint: '/api/v1/tournaments/mine/favorites',
    canFavorite: true,
  },
  created: {
    endpoint: '/api/v1/tournaments/mine/created',
    canFavorite: false,
  },
}

/** 我的归档列表：收藏/创建的比赛列表、收藏切换、进入详情。 */
export function useArchiveListController() {
  const state = reactive({
    listType: 'favorites',
    tournaments: [],
    loading: false,
    error: '',
  })

  const pageConfig = computed(() => CONFIGS[state.listType] || CONFIGS.favorites)
  const isGuest = computed(() => !authState.token)

  function goBack() {
    navigateBackOrHome()
  }

  function openDetail(item) {
    if (!item?.id) return
    uni.navigateTo({ url: '/pages/tournament/detail?id=' + item.id })
  }

  async function fetchList() {
    if (!authState.token) {
      state.tournaments = []
      return { ok: true, guest: true }
    }
    state.loading = true
    state.error = ''
    try {
      await ensureAuth()
      state.tournaments = await request(pageConfig.value.endpoint, {
        method: 'GET',
        silent: true,
      })
      return { ok: true }
    } catch (error) {
      state.error = error?.message || '加载列表失败'
      return { ok: false, error: state.error }
    } finally {
      state.loading = false
    }
  }

  async function toggleFavorite(item) {
    if (!pageConfig.value.canFavorite || !item?.id) return false
    try {
      await requireProfile()
      await request('/api/v1/tournaments/' + item.id + '/favorite', {
        method: item.favorite ? 'DELETE' : 'POST',
      })
      await fetchList()
      return true
    } catch (_) {
      return false
    }
  }

  async function switchType(type) {
    if (!CONFIGS[type] || state.listType === type) return { ok: true }
    state.listType = type
    state.tournaments = []
    state.error = ''
    return fetchList()
  }

  function onLoad(options = {}) {
    if (CONFIGS[options?.type]) {
      state.listType = options.type
    }
    guardProfileBeforeAction('请先完善个人资料，再查看此列表').then((allowed) => {
      if (!allowed) navigateBackOrHome()
    })
  }

  function onShow() {
    fetchList()
  }

  return {
    state,
    pageConfig,
    isGuest,
    actions: {
      goBack,
      openDetail,
      fetchList,
      switchType,
      toggleFavorite,
    },
    onLoad,
    onShow,
  }
}
