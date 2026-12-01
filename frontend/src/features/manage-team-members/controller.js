import { computed, reactive } from 'vue'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { request } from '@/utils/request'
import { sortVolleyballMembers } from '@/utils/volleyball-team'

/** 队伍成员：按队伍 ID 拉取并排序成员（号码），保留队长/自由人标记。 */
export function useManageTeamMembersController() {
  const state = reactive({
    tournamentId: '',
    participantId: '',
    teamName: '',
    team: null,
    loading: true,
    error: '',
  })

  const members = computed(() => sortVolleyballMembers(state.team?.members || []))

  function goBack() {
    navigateBackOrHome()
  }

  async function loadTeamMembers() {
    if (!state.tournamentId || !state.participantId) {
      state.loading = false
      state.error = '缺少队伍参数'
      return { ok: false, error: state.error }
    }

    state.loading = true
    state.error = ''
    try {
      const data = await request(
        '/api/v1/tournaments/' + state.tournamentId + '/teams',
        { method: 'GET' },
      )
      const list = Array.isArray(data?.teams) ? data.teams : []
      state.team = list.find((item) => item.id === state.participantId) || null
      if (!state.team) {
        throw new Error('未找到对应队伍')
      }
      return { ok: true }
    } catch (error) {
      state.error = error?.message || '加载队员失败'
      return { ok: false, error: state.error }
    } finally {
      state.loading = false
    }
  }

  function onLoad(options = {}) {
    state.tournamentId = options?.tournamentId || ''
    state.participantId = options?.participantId || ''
    state.teamName = decodeURIComponent(options?.teamName || '')
    loadTeamMembers()
  }

  return {
    state,
    members,
    actions: {
      goBack,
      loadTeamMembers,
    },
    onLoad,
  }
}
