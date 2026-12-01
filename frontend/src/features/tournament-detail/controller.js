import { computed, reactive } from 'vue'
import { ensureAuth, guardProfileBeforeAction, needsInteractiveLogin } from '@/store/auth'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { useActionLock } from '@/utils/interaction-guard'
import { request } from '@/utils/request'
import { buildShareAppMessage, buildShareTimeline } from '@/utils/share'
import { buildTournamentScheduleUrl } from '@/pages/tournament/tournament-navigation'

const PASSWORD_PATTERN = /^\d{8,}$/

function tournamentEndpoint(tournamentId) {
  return '/api/v1/tournaments/' + encodeURIComponent(tournamentId)
}

function toast(title, icon = 'none') {
  uni.showToast({ title, icon })
}

function errorMessage(error, fallback) {
  return error?.message || fallback
}

/**
 * 赛事详情页无头控制器。
 * 只保留详情数据、权限/归档语义、接口动作、分享与返回；弹窗/样式/布局不在本层。
 */
export function useTournamentDetailController() {
  const state = reactive({
    tournamentId: '',
    detail: null,
    loading: false,
    error: '',
    favoriteSaving: false,
    refereeAuthLoading: false,
    referees: [],
    refereesLoading: false,
    removingUserId: '',
    passwordSaving: false,
    archiveSaving: false,
    isVolleyball: computed(() => Number(state.detail?.sportType || 0) === 1),
    isMultiDivision: computed(() => (state.detail?.divisions?.length || 0) > 1),
    isTeamTournament: computed(() => Number(state.detail?.participantType || 0) === 1),
    isRelayTournament: computed(() => Number(state.detail?.teamMatchTemplate || 0) === 2),
    isArchived: computed(() => state.detail?.archived === true),
    isCreator: computed(() => state.detail?.creator === true),
    canManageRefereeList: computed(() => (
      !state.isArchived && (state.isCreator || state.detail?.refereeRole === 'ADMIN')
    )),
    canArchive: computed(() => (
      state.isCreator
      && Number(state.detail?.status || 0) === 2
      && !state.isArchived
    )),
    shareTitle: computed(() => (
      state.detail?.name ? `邀请你查看：${state.detail.name}` : 'Eunomia 赛事详情'
    )),
    sharePath: computed(() => (
      state.tournamentId
        ? '/pages/tournament/detail?id=' + encodeURIComponent(state.tournamentId)
        : '/pages/index/index'
    )),
  })

  const { begin: beginPageAction, run: runPageAction } = useActionLock(500)
  let detailFetching = false

  function onLoad(options = {}) {
    state.tournamentId = String(options?.id || '')
  }

  async function loadDetail(options = {}) {
    const silent = options?.silent === true
    if (!state.tournamentId) {
      state.error = '缺少赛事ID'
      return false
    }
    if (detailFetching) return false
    detailFetching = true
    if (!silent) state.loading = true
    state.error = ''
    try {
      state.detail = await request(tournamentEndpoint(state.tournamentId), { method: 'GET' })
      return true
    } catch (error) {
      state.error = errorMessage(error, '赛事详情加载失败')
      return false
    } finally {
      detailFetching = false
      if (!silent) state.loading = false
    }
  }

  function onShow() {
    if (!state.tournamentId) return Promise.resolve(false)
    return loadDetail({ silent: !!state.detail })
  }

  async function refresh() {
    const ok = await loadDetail({ silent: true })
    if (ok) toast('已刷新')
    return ok
  }

  function goBack() {
    if (!beginPageAction()) return false
    // 分享卡片直达本页时页面栈只有本页，navigateBack 无效，需回退到首页
    navigateBackOrHome()
    return true
  }

  function onBackPress() {
    return goBack()
  }

  function buildShareMessage() {
    return buildShareAppMessage({ title: state.shareTitle, path: state.sharePath })
  }

  function buildShareTimeline() {
    return buildShareTimeline({ title: state.shareTitle, path: state.sharePath })
  }

  function goTeams() {
    if (!beginPageAction()) return false
    if (!state.detail?.id) return false
    uni.navigateTo({ url: '/pkg-manage/teams?id=' + encodeURIComponent(state.detail.id) })
    return true
  }

  function goSchedule() {
    if (!state.detail?.id) return false
    return runPageAction(async () => {
      const url = buildTournamentScheduleUrl(
        Number(state.detail.tournamentType || 0),
        state.detail.id,
      )
      uni.navigateTo({ url })
      return true
    })
  }

  function goDivision(division) {
    if (!state.detail?.id || !division?.divisionId) return false
    const url = buildTournamentScheduleUrl(
      Number(division.tournamentType || 0),
      state.detail.id,
      division.divisionId,
    )
    uni.navigateTo({ url })
    return true
  }

  async function toggleFavorite() {
    if (state.isArchived) return false
    return runPageAction(async () => {
      if (!(await guardProfileBeforeAction('请先完善个人资料，再操作收藏'))) return false
      state.favoriteSaving = true
      try {
        await request(tournamentEndpoint(state.tournamentId) + '/favorite', {
          method: state.detail?.favorite ? 'DELETE' : 'POST',
        })
        await loadDetail({ silent: true })
        return true
      } catch (error) {
        state.error = errorMessage(error, '收藏操作失败')
        return false
      } finally {
        state.favoriteSaving = false
      }
    })
  }

  /** 进入裁判验证前的前置判定：是否需要先完成交互式登录 */
  function startRefereeAuth() {
    if (state.isArchived) return { allowed: false, requiresLogin: false, reason: 'archived' }
    if (needsInteractiveLogin()) return { allowed: false, requiresLogin: true, reason: 'login' }
    return { allowed: true, requiresLogin: false, reason: '' }
  }

  async function verifyReferee(password) {
    if (state.isArchived) return false
    const value = String(password || '').trim()
    if (!value) {
      toast('请输入裁判密码')
      return false
    }
    state.refereeAuthLoading = true
    try {
      await ensureAuth()
      const result = await request(tournamentEndpoint(state.tournamentId) + '/referee-auth', {
        method: 'POST',
        data: { password: value },
      })
      toast(
        result?.grantRole === 'ADMIN' ? '已获得赛务管理权限（可出线与排签）' : '已获得现场执裁权限',
        'success',
      )
      await loadDetail({ silent: true })
      return true
    } catch (error) {
      state.error = errorMessage(error, '验证失败')
      toast(errorMessage(error, '验证失败'))
      return false
    } finally {
      state.refereeAuthLoading = false
    }
  }

  async function loadReferees() {
    if (!state.tournamentId) return []
    state.refereesLoading = true
    try {
      const data = await request(tournamentEndpoint(state.tournamentId) + '/referees', { method: 'GET' })
      state.referees = Array.isArray(data) ? data : []
      return state.referees
    } catch (error) {
      state.referees = []
      state.error = errorMessage(error, '裁判名单加载失败')
      return []
    } finally {
      state.refereesLoading = false
    }
  }

  async function removeReferee(userId) {
    if (!state.canManageRefereeList || !userId || state.removingUserId) return false
    state.removingUserId = userId
    try {
      await request(
        tournamentEndpoint(state.tournamentId) + '/referees/' + encodeURIComponent(userId),
        { method: 'DELETE' },
      )
      toast('已移除', 'success')
      await loadReferees()
      await loadDetail({ silent: true })
      return true
    } catch (error) {
      state.error = errorMessage(error, '移除裁判失败')
      return false
    } finally {
      state.removingUserId = ''
    }
  }

  function validateRefereePasswords({ scorerPassword = '', adminPassword = '' } = {}) {
    const scorer = String(scorerPassword || '').trim()
    const admin = String(adminPassword || '').trim()
    if (!scorer && !admin) return '请至少填写一级密码'
    if ((scorer && !PASSWORD_PATTERN.test(scorer)) || (admin && !PASSWORD_PATTERN.test(admin))) {
      return '密码必须不少于8位数字'
    }
    if (scorer && admin && scorer === admin) return '两级密码不可相同'
    return ''
  }

  async function updateRefereePasswords(passwords = {}) {
    if (!state.isCreator) return false
    if (state.passwordSaving) return false
    const validation = validateRefereePasswords(passwords)
    if (validation) {
      toast(validation)
      return false
    }
    const scorer = String(passwords.scorerPassword || '').trim()
    const admin = String(passwords.adminPassword || '').trim()
    const payload = {}
    if (scorer) payload.password = scorer
    if (admin) payload.adminPassword = admin
    state.passwordSaving = true
    try {
      await request(tournamentEndpoint(state.tournamentId) + '/referee-password', {
        method: 'POST',
        data: payload,
      })
      toast('密码已更新', 'success')
      await loadReferees()
      return true
    } catch (error) {
      state.error = errorMessage(error, '裁判密码更新失败')
      return false
    } finally {
      state.passwordSaving = false
    }
  }

  function archiveTournament() {
    if (!state.canArchive) return false
    return runPageAction(async () => {
      state.archiveSaving = true
      try {
        await request(tournamentEndpoint(state.tournamentId) + '/archive', { method: 'PUT' })
        toast('已归档', 'success')
        await loadDetail({ silent: true })
        return true
      } catch (error) {
        state.error = errorMessage(error, '归档失败')
        return false
      } finally {
        state.archiveSaving = false
      }
    })
  }

  const actions = {
    loadDetail,
    refresh,
    goBack,
    goTeams,
    goSchedule,
    goDivision,
    toggleFavorite,
    startRefereeAuth,
    verifyReferee,
    loadReferees,
    removeReferee,
    validateRefereePasswords,
    updateRefereePasswords,
    archiveTournament,
    buildShareMessage,
    buildShareTimeline,
  }

  return {
    state,
    actions,
    share: {
      appMessage: buildShareMessage,
      timeline: buildShareTimeline,
    },
    onLoad,
    onShow,
    onPullDownRefresh: refresh,
    onBackPress,
  }
}
