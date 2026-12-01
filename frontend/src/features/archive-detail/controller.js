import { computed, reactive } from 'vue'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { authState, ensureAuth } from '@/store/auth'
import { request } from '@/utils/request'

/** 已归档比赛：列表加载、进入详情、取消归档（二次确认）。 */
export function useArchiveDetailController() {
  const state = reactive({
    archivedList: [],
    loading: false,
    error: '',
    pendingDecision: null,
  })

  const isGuest = computed(() => !authState.token)

  function goBack() {
    navigateBackOrHome()
  }

  function openDetail(item) {
    if (!item?.id) return
    uni.navigateTo({ url: '/pages/tournament/detail?id=' + item.id })
  }

  async function fetchArchived() {
    if (!authState.token) {
      state.archivedList = []
      return { ok: true, guest: true }
    }
    state.loading = true
    state.error = ''
    try {
      await ensureAuth()
      state.archivedList = await request('/api/v1/tournaments/mine/archived', {
        method: 'GET',
        silent: true,
      })
      return { ok: true }
    } catch (error) {
      state.error = error?.message || '加载归档比赛失败'
      return { ok: false, error: state.error }
    } finally {
      state.loading = false
    }
  }

  function requestUnarchive(item) {
    if (!item?.id) return false
    state.pendingDecision = {
      type: 'unarchive',
      tournamentId: item.id,
      message: '取消归档后，这场比赛会重新出现在我的比赛中。',
    }
    return true
  }

  async function unarchiveTournament(tournamentId) {
    if (!tournamentId) return { ok: false, error: '' }
    try {
      await request('/api/v1/tournaments/' + tournamentId + '/unarchive', {
        method: 'PUT',
      })
      await fetchArchived()
      return { ok: true }
    } catch (error) {
      return { ok: false, error: error?.message || '取消归档失败' }
    }
  }

  async function confirmPendingDecision() {
    const decision = state.pendingDecision
    if (!decision) return { ok: false, error: '' }
    state.pendingDecision = null
    if (decision.type === 'unarchive') {
      return unarchiveTournament(decision.tournamentId)
    }
    return { ok: false, error: '' }
  }

  function cancelPendingDecision() {
    state.pendingDecision = null
  }

  function onShow() {
    fetchArchived()
  }

  return {
    state,
    isGuest,
    actions: {
      goBack,
      openDetail,
      fetchArchived,
      requestUnarchive,
      unarchiveTournament,
      confirmPendingDecision,
      cancelPendingDecision,
    },
    onShow,
  }
}
