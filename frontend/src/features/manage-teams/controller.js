import { computed, reactive } from 'vue'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { request } from '@/utils/request'

/** 队伍列表：赛事队伍/选手加载、查看成员、编辑入口、选手改名。 */
export function useManageTeamsController() {
  const state = reactive({
    tournamentId: '',
    tournamentName: '',
    teams: [],
    sportType: 0,
    participantType: 1,
    teamMatchTemplate: 0,
    // 后端口径：/teams 的 canEdit 已含「未归档且（创建者或 ADMIN 授权）」
    canEdit: false,
    tournamentStatus: 0,
    started: false,
    loading: true,
    error: '',
  })

  const isTeam = computed(
    () => state.participantType === 1 || state.sportType === 1,
  )

  function goBack() {
    navigateBackOrHome()
  }

  function openTeam(team) {
    if (!team?.id) return
    uni.navigateTo({
      url:
        '/pkg-manage/team-members?tournamentId=' +
        encodeURIComponent(state.tournamentId) +
        '&participantId=' +
        encodeURIComponent(team.id) +
        '&teamName=' +
        encodeURIComponent(team.name || ''),
    })
  }

  function openTeamEdit(team) {
    if (!team?.id) return
    uni.navigateTo({
      url:
        '/pkg-manage/team-edit?tournamentId=' +
        encodeURIComponent(state.tournamentId) +
        '&participantId=' +
        encodeURIComponent(team.id) +
        '&sportType=' +
        encodeURIComponent(state.sportType ?? ''),
    })
  }

  async function renamePlayer(player, newName) {
    if (!player?.id) return { ok: false, error: '' }
    const name = String(newName || '').trim()
    if (!name) return { ok: false, error: '选手姓名不能为空' }
    if (name === player.name) return { ok: true }
    try {
      await request(
        '/api/v1/tournaments/' + state.tournamentId + '/teams/' + player.id,
        {
          method: 'PUT',
          data: { name },
        },
      )
      player.name = name
      return { ok: true }
    } catch (error) {
      return { ok: false, error: error?.message || '修改失败' }
    }
  }

  async function loadTeams() {
    if (!state.tournamentId) {
      state.loading = false
      state.error = '缺少赛事ID'
      return { ok: false, error: state.error }
    }

    state.loading = true
    state.error = ''
    try {
      const [detail, data] = await Promise.all([
        request('/api/v1/tournaments/' + state.tournamentId, { method: 'GET' }),
        request('/api/v1/tournaments/' + state.tournamentId + '/teams', {
          method: 'GET',
        }),
      ])
      state.tournamentName = detail?.name || ''
      state.teams = Array.isArray(data?.teams) ? data.teams : []
      state.sportType = data?.sportType ?? detail?.sportType ?? 0
      state.participantType = data?.participantType ?? detail?.participantType ?? 1
      state.teamMatchTemplate = data?.teamMatchTemplate ?? detail?.teamMatchTemplate ?? 0
      state.canEdit = !!data?.canEdit
      state.tournamentStatus = Number(data?.tournamentStatus ?? detail?.status ?? 0)
      state.started = !!data?.started
      return { ok: true }
    } catch (error) {
      state.error = error?.message || '加载队伍失败'
      return { ok: false, error: state.error }
    } finally {
      state.loading = false
    }
  }

  function onLoad(options = {}) {
    state.tournamentId = options?.id || ''
    loadTeams()
  }

  return {
    state,
    isTeam,
    actions: {
      goBack,
      openTeam,
      openTeamEdit,
      renamePlayer,
      loadTeams,
    },
    onLoad,
  }
}
