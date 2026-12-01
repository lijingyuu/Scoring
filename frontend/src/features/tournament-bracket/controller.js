import { computed, reactive } from 'vue'
import { guardProfileBeforeAction } from '@/store/auth'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { useActionLock } from '@/utils/interaction-guard'
import { request } from '@/utils/request'
import { buildShareAppMessage, buildShareTimeline } from '@/utils/share'
import { buildLineupUrl, buildMatchQuery } from '@/pages/volleyball/match-state'
import { groupMatchesByRound } from '@/pages/tournament/groups-data'
import {
  buildIndividualRecordUrl,
  buildTeamRecordUrl as buildTeamRecordPageUrl,
} from '@/pages/tournament/tournament-navigation'
import { getKnockoutParticipantName } from './participants'

function toast(title, icon = 'none') {
  uni.showToast({ title, icon })
}

function errorMessage(error, fallback) {
  return error?.message || fallback
}

function isThirdPlaceMatch(match) {
  return Number(match?.matchRole ?? match?.match_role ?? 0) === 1
}

function getMatchStatus(match) {
  return Number(match?.status || 0)
}

function isSettledMatch(match) {
  return getMatchStatus(match) === 2 || getMatchStatus(match) === 3 || !!match?.winnerId
}

function hasCompleteParticipants(match) {
  return !!match?.leftPlayerId && !!match?.rightPlayerId
}

/**
 * 淘汰赛签表页无头控制器。
 * 保留签表数据加载、轮次/对阵语义、执裁入口、分享与返回；
 * 签表布局、视口缩放/手势与任何展示样式均不在本层。
 */
export function useTournamentBracketController() {
  const state = reactive({
    tournamentId: '',
    divisionId: '',
    divisions: [],
    info: {},
    players: [],
    matches: [],
    loading: true,
    error: '',
    playerMap: computed(() => {
      const map = new Map()
      for (const player of Array.isArray(state.players) ? state.players : []) {
        if (player?.id) map.set(player.id, player.name)
      }
      return map
    }),
    isVolleyball: computed(() => Number(state.info?.sportType || 0) === 1),
    isTeamTournament: computed(() => Number(state.info?.participantType || 0) === 1),
    isRelayTournament: computed(() => Number(state.info?.teamMatchTemplate || 0) === 2),
    canOperateMatches: computed(() => state.info?.canOperateMatches === true),
    isArchived: computed(() => state.info?.archived === true),
    rounds: computed(() => groupMatchesByRound(state.matches)),
    thirdPlaceMatch: computed(() => (
      (Array.isArray(state.matches) ? state.matches : []).find(isThirdPlaceMatch) || null
    )),
    rule: computed(() => ({
      bestOf: Number(state.info?.bestOf || 3),
      gamesToWin: Number(state.info?.gamesToWin || 2),
      pointsToWin: Number(state.info?.pointsToWin || 21),
      decidingPointsToWin: state.info?.decidingPointsToWin == null
        ? null
        : Number(state.info.decidingPointsToWin),
      enableDeuce: state.info?.enableDeuce !== false,
      capPoint: Number(state.info?.capPoint || 30),
    })),
    thirdPlaceRule: computed(() => ({
      bestOf: Number(state.info?.thirdPlaceBestOf || state.rule.bestOf),
      gamesToWin: Number(state.info?.thirdPlaceGamesToWin || state.rule.gamesToWin),
      pointsToWin: Number(state.info?.thirdPlacePointsToWin || state.rule.pointsToWin),
      decidingPointsToWin: state.info?.thirdPlaceDecidingPointsToWin == null
        ? state.rule.decidingPointsToWin
        : Number(state.info.thirdPlaceDecidingPointsToWin),
      enableDeuce: state.info?.thirdPlaceEnableDeuce == null
        ? state.rule.enableDeuce
        : state.info.thirdPlaceEnableDeuce !== false,
      capPoint: Number(state.info?.thirdPlaceCapPoint || state.rule.capPoint),
    })),
    shareTitle: computed(() => (
      state.info?.name ? `查看赛程：${state.info.name}` : 'Eunomia 赛事赛程'
    )),
    sharePath: computed(() => (
      state.tournamentId
        ? '/pages/tournament/bracket?id=' + encodeURIComponent(state.tournamentId)
          + (state.divisionId ? '&divisionId=' + encodeURIComponent(state.divisionId) : '')
        : '/pages/index/index'
    )),
  })

  const { begin: beginPageAction, run: runPageAction } = useActionLock(500)
  let fetchSeq = 0

  function apiBase() {
    return state.divisionId
      ? '/api/v1/tournaments/' + encodeURIComponent(state.tournamentId)
        + '/divisions/' + encodeURIComponent(state.divisionId)
      : '/api/v1/tournaments/' + encodeURIComponent(state.tournamentId)
  }

  /** 过期响应只丢弃、不写状态：序号已变更时直接 return */
  function isStaleFetch(seq) {
    return seq != null && seq !== fetchSeq
  }

  function fetchDivisions(seq) {
    return request(
      '/api/v1/tournaments/' + encodeURIComponent(state.tournamentId) + '/divisions',
      { method: 'GET', silent: true },
    )
      .then((list) => {
        if (isStaleFetch(seq)) return
        state.divisions = Array.isArray(list) ? list : []
      })
      .catch(() => {})
  }

  async function fetchData(tournamentId, options = {}) {
    if (!tournamentId) return false
    const silent = options?.silent === true
    const seq = ++fetchSeq
    state.loading = !silent
    state.error = ''
    fetchDivisions(seq)
    try {
      const data = await request(apiBase() + '/bracket', { method: 'GET' })
      if (isStaleFetch(seq)) return false
      if (!data) {
        state.error = '签表数据加载失败'
        return false
      }
      if (!state.divisionId && data?.divisionId) state.divisionId = data.divisionId
      state.info = {
        id: data.id,
        name: data.name,
        location: data.location,
        status: data.status,
        archived: data.archived,
        sportType: data.sportType,
        participantType: data.participantType,
        teamMatchTemplate: data.teamMatchTemplate,
        tournamentType: data.tournamentType,
        knockoutRounds: data.knockoutRounds,
        bestOf: data.bestOf,
        gamesToWin: data.gamesToWin,
        pointsToWin: data.pointsToWin,
        decidingPointsToWin: data.decidingPointsToWin,
        enableDeuce: data.enableDeuce,
        capPoint: data.capPoint,
        thirdPlaceEnabled: data.thirdPlaceEnabled,
        thirdPlaceBestOf: data.thirdPlaceBestOf,
        thirdPlaceGamesToWin: data.thirdPlaceGamesToWin,
        thirdPlacePointsToWin: data.thirdPlacePointsToWin,
        thirdPlaceDecidingPointsToWin: data.thirdPlaceDecidingPointsToWin,
        thirdPlaceEnableDeuce: data.thirdPlaceEnableDeuce,
        thirdPlaceCapPoint: data.thirdPlaceCapPoint,
        roundRuleEnabled: data.roundRuleEnabled,
        roundRules: Array.isArray(data.roundRules) ? data.roundRules : [],
        refereeGranted: data.refereeGranted,
        canOperateMatches: data.canOperateMatches,
        canManageKnockout: data.canManageKnockout,
        refereeRole: data.refereeRole,
      }
      state.players = Array.isArray(data.players) ? data.players : []
      state.matches = Array.isArray(data.matches) ? data.matches : []
      return true
    } catch (error) {
      if (isStaleFetch(seq)) return false
      state.error = errorMessage(error, '签表数据加载失败')
      return false
    } finally {
      if (!isStaleFetch(seq)) state.loading = false
    }
  }

  async function refresh() {
    if (!state.tournamentId || state.loading) return false
    const ok = await fetchData(state.tournamentId, { silent: true })
    if (ok) toast('已刷新')
    return ok
  }

  function switchDivision(division) {
    if (!division?.divisionId) return false
    if (String(state.divisionId) === String(division.divisionId)) return false
    state.divisionId = division.divisionId
    fetchData(state.tournamentId)
    return true
  }

  function getPlayerName(playerId) {
    if (!playerId) return '待定'
    return state.playerMap.get(playerId) || '待定'
  }

  function getKnockoutPlayerName(match, side) {
    return getKnockoutParticipantName({ match, side, playerMap: state.playerMap })
  }

  function getWinnerSide(match) {
    if (!match?.winnerId) return ''
    if (match.winnerId === match.leftPlayerId) return 'left'
    if (match.winnerId === match.rightPlayerId) return 'right'
    return ''
  }

  function ruleForMatch(match) {
    if (isThirdPlaceMatch(match)) return state.thirdPlaceRule
    if (state.info?.roundRuleEnabled === true && Array.isArray(state.info?.roundRules)) {
      const stageType = Number(match?.stageType ?? 1)
      const roundNum = stageType === 0 ? 0 : Number(match?.roundNum || 1)
      const found = state.info.roundRules.find((item) => (
        Number(item.stageType) === stageType && Number(item.roundNum) === roundNum
      ))
      if (found) {
        return {
          bestOf: Number(found.bestOf || state.rule.bestOf),
          gamesToWin: Number(found.gamesToWin || state.rule.gamesToWin),
          pointsToWin: Number(found.pointsToWin || state.rule.pointsToWin),
          decidingPointsToWin: found.decidingPointsToWin == null
            ? null
            : Number(found.decidingPointsToWin),
          enableDeuce: found.enableDeuce !== false,
          capPoint: Number(found.capPoint || state.rule.capPoint),
        }
      }
    }
    return state.rule
  }

  function buildMatchParams(match) {
    const matchRule = ruleForMatch(match)
    return {
      tournamentId: state.tournamentId,
      matchId: match.id,
      divisionId: state.divisionId,
      leftName: getPlayerName(match.leftPlayerId),
      rightName: getPlayerName(match.rightPlayerId),
      bestOf: matchRule.bestOf,
      gamesToWin: matchRule.gamesToWin,
      pointsToWin: matchRule.pointsToWin,
      decidingPointsToWin: matchRule.decidingPointsToWin || '',
      enableDeuce: matchRule.enableDeuce ? '1' : '0',
      capPoint: matchRule.capPoint,
    }
  }

  function buildTeamMatchUrl(match) {
    return (state.isRelayTournament ? '/pages/tournament/team-lineup' : '/pages/tournament/team-match')
      + '?tournamentId=' + encodeURIComponent(state.tournamentId)
      + '&matchId=' + encodeURIComponent(match.id)
      + (state.divisionId ? '&divisionId=' + encodeURIComponent(state.divisionId) : '')
  }

  function buildTeamRecordUrl(match) {
    return buildTeamRecordPageUrl({
      tournamentId: state.tournamentId,
      matchId: match.id,
      isRelayTemplate: state.isRelayTournament,
      divisionId: state.divisionId,
    })
  }

  function buildIndividualMatchRecordUrl(match) {
    return buildIndividualRecordUrl({
      tournamentId: state.tournamentId,
      matchId: match.id,
      divisionId: state.divisionId,
    })
  }

  function openScoreboard(match) {
    const params = buildMatchParams(match)
    const page = state.isVolleyball
      ? buildLineupUrl(params)
      : state.isTeamTournament
        ? buildTeamMatchUrl(match)
        : '/pages/scoreboard/index?' + buildMatchQuery(params)
    uni.navigateTo({ url: page })
  }

  function openMatchRecord(match) {
    uni.navigateTo({
      url: '/pages/volleyball/record?tournamentId=' + encodeURIComponent(state.tournamentId)
        + '&matchId=' + encodeURIComponent(match.id)
        + (state.divisionId ? '&divisionId=' + encodeURIComponent(state.divisionId) : ''),
    })
  }

  function guardOperateMatch() {
    if (state.canOperateMatches) return true
    toast('请先录入裁判身份后再开始执裁')
    return false
  }

  async function openMatch(match) {
    if (!match?.id) return false

    if (!hasCompleteParticipants(match)) {
      toast('对阵未完整，不能执裁')
      return false
    }

    if (state.isArchived) {
      if (state.isVolleyball && getMatchStatus(match) === 2) {
        openMatchRecord(match)
        return true
      }
      if (state.isTeamTournament && isSettledMatch(match)) {
        uni.navigateTo({ url: buildTeamRecordUrl(match) })
        return true
      }
      if (!state.isVolleyball && isSettledMatch(match)) {
        uni.navigateTo({ url: buildIndividualMatchRecordUrl(match) })
        return true
      }
      toast('已归档，只读查看')
      return false
    }

    if (isSettledMatch(match) && !state.isVolleyball) {
      if (state.isTeamTournament) {
        uni.navigateTo({ url: buildTeamRecordUrl(match) })
      } else {
        uni.navigateTo({ url: buildIndividualMatchRecordUrl(match) })
      }
      return true
    }

    if (state.isVolleyball && getMatchStatus(match) === 2) {
      openMatchRecord(match)
      return true
    }

    if (!guardOperateMatch()) return false
    if (!(await guardProfileBeforeAction('请先完善个人资料，再进入记分'))) return false
    if (!beginPageAction()) return false

    openScoreboard(match)
    return true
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

  function onLoad(options = {}) {
    const tournamentId = options?.id || ''
    if (!tournamentId) {
      toast('缺少赛事ID')
      state.loading = false
      state.error = '缺少赛事ID'
      return false
    }
    state.tournamentId = tournamentId
    state.divisionId = options?.divisionId || ''
    fetchData(tournamentId)
    return true
  }

  function onShow() {
    if (!state.tournamentId) return Promise.resolve(false)
    return fetchData(state.tournamentId)
  }

  const actions = {
    loadData: fetchData,
    refresh,
    switchDivision,
    getPlayerName,
    getKnockoutPlayerName,
    getWinnerSide,
    ruleForMatch,
    buildMatchParams,
    openMatch,
    goBack,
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
