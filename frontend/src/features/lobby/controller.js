import { computed, reactive } from 'vue'
import { guardProfileBeforeAction, requireProfile } from '@/store/auth'
import { request } from '@/utils/request'
import { buildShareAppMessage, buildShareTimeline } from '@/utils/share'

const SHARE_TITLE = 'Eunomia 赛事管理与记分'
const SHARE_PATH = '/pages/index/index'

/** 赛事大厅：关键词搜索、收藏切换、进入详情/创建、分享。 */
export function useLobbyController() {
  const state = reactive({
    keyword: '',
    tournaments: [],
    loading: false,
    error: '',
  })

  const hasKeyword = computed(() => !!state.keyword.trim())
  let listFetching = false

  function setKeyword(value) {
    state.keyword = String(value ?? '')
  }

  async function fetchTournaments() {
    const query = state.keyword.trim()
    if (!query) {
      state.tournaments = []
      return false
    }
    state.loading = true
    state.error = ''
    try {
      state.tournaments = await request(
        '/api/v1/tournaments?keyword=' + encodeURIComponent(query),
        { method: 'GET' },
      )
      return true
    } catch (error) {
      // 错误提示由 request 层统一处理，这里保留错误语义给新 UI
      state.error = error?.message || '加载比赛失败'
      return false
    } finally {
      state.loading = false
    }
  }

  async function refreshTournamentList() {
    if (listFetching) return false
    listFetching = true
    try {
      return await fetchTournaments()
    } finally {
      listFetching = false
    }
  }

  async function refresh() {
    if (!hasKeyword.value) {
      state.error = '请输入关键词'
      return false
    }
    return refreshTournamentList()
  }

  function openDetail(item) {
    if (!item?.id) return
    uni.navigateTo({ url: '/pages/tournament/detail?id=' + item.id })
  }

  async function goCreate() {
    if (!(await guardProfileBeforeAction('请先完善个人资料，再创建比赛'))) {
      return false
    }
    uni.navigateTo({ url: '/pkg-create/sport' })
    return true
  }

  async function toggleFavorite(item) {
    if (!item?.id) return false
    try {
      await requireProfile()
      await request('/api/v1/tournaments/' + item.id + '/favorite', {
        method: item.favorite ? 'DELETE' : 'POST',
      })
      await fetchTournaments()
      return true
    } catch (_) {
      return false
    }
  }

  function onShow() {
    if (hasKeyword.value) {
      refreshTournamentList()
    } else {
      state.tournaments = []
    }
  }

  async function onPullDownRefresh() {
    const ok = await refresh()
    return ok
  }

  function buildShareMessage() {
    return buildShareAppMessage({ title: SHARE_TITLE, path: SHARE_PATH })
  }

  function buildTimelineShare() {
    return buildShareTimeline({ title: SHARE_TITLE, path: SHARE_PATH })
  }

  return {
    state,
    hasKeyword,
    actions: {
      setKeyword,
      fetchTournaments,
      refresh,
      openDetail,
      goCreate,
      toggleFavorite,
    },
    share: {
      appMessage: buildShareMessage,
      timeline: buildTimelineShare,
    },
    onShow,
    onPullDownRefresh,
  }
}
