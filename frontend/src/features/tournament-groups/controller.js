import { computed, reactive } from 'vue'
import { guardProfileBeforeAction } from '@/store/auth'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { useActionLock } from '@/utils/interaction-guard'
import { request } from '@/utils/request'
import { buildShareAppMessage, buildShareTimeline } from '@/utils/share'
import { buildLineupUrl, buildMatchQuery } from '@/pages/volleyball/match-state'
import {
  findStandings,
  formatStandingCell,
  getStandingColumns,
  getStandingRankText as resolveStandingRankText,
  groupMatchesByRound,
  hasVisibleGroupContent,
} from '@/pages/tournament/groups-data'
import {
  RANKING_CUSTOM_INPUT_PREFIX,
  RANKING_CUSTOM_RESULT_PREFIX,
  RELAY_RANKING_MODE,
  STANDARD_RANKING_MODE,
  TEAM_RANKING_MODE,
  defaultBaseTemplateForRankingMode,
  getRankingTemplateOptions,
  rankingStorageKey,
  summarizePriorities,
} from '@/utils/ranking-options'
import { buildIndividualRecordUrl, buildTeamRecordUrl } from '@/pages/tournament/tournament-navigation'
import { getKnockoutParticipantName } from '@/features/tournament-bracket/participants'

const EMPTY_PREVIEW = {
  knockoutSlots: 0,
  qualifiersPerGroup: 0,
  allGroupMatchesFinished: false,
  hasUnresolvedTie: false,
  matches: [],
}

function toast(title, icon = 'none') {
  uni.showToast({ title, icon })
}

function errorMessage(error, fallback) {
  return error?.message || fallback
}

function clonePreviewMatches(matches) {
  return (Array.isArray(matches) ? matches : []).map((match, index) => ({
    slotIndex: Number(match?.slotIndex ?? index),
    leftPlayer: match?.leftPlayer ? { ...match.leftPlayer } : null,
    rightPlayer: match?.rightPlayer ? { ...match.rightPlayer } : null,
  }))
}

function previewMatchesToSlots(matches) {
  return clonePreviewMatches(matches).flatMap((match) => [match.leftPlayer, match.rightPlayer])
}

function previewSlotsToMatches(slots) {
  const matches = []
  for (let index = 0; index + 1 < slots.length; index += 2) {
    matches.push({
      slotIndex: index / 2,
      leftPlayer: slots[index] ? { ...slots[index] } : null,
      rightPlayer: slots[index + 1] ? { ...slots[index + 1] } : null,
    })
  }
  return matches
}

/**
 * 分组与排名页无头控制器。
 * 保留分组、积分榜、排名规则、淘汰赛预览/生成、晋级确认与权限判定；
 * Tab、弹窗显隐、滚动刷新、签表布局与视口手势均不在本层。
 */
export function useTournamentGroupsController() {
  const state = reactive({
    tournamentId: '',
    divisionId: '',
    divisions: [],
    info: {},
    groups: [],
    standings: {},
    rankingConfig: { template: 'CUSTOM', locked: false },
    pendingRankingChange: null,
    loading: true,
    error: '',
    rankingConfigSaving: false,
    knockoutPlayers: [],
    knockoutMatches: [],
    knockoutPreview: { ...EMPTY_PREVIEW },
    knockoutPreviewMode: 'STANDARD_CROSS',
    knockoutPreviewSourceMatches: [],
    knockoutPreviewWorkingMatches: [],
    knockoutPreviewLoading: false,
    knockoutGenerating: false,
    qualificationSaving: false,
    qualificationSelections: {},
    refereeUpgradeLoading: false,
    pendingDecision: null,
    customRankingKey: computed(() => 'groups_ranking_' + (state.tournamentId || 'default')),
    isVolleyball: computed(() => Number(state.info?.sportType || 0) === 1),
    isTeamTournament: computed(() => Number(state.info?.participantType || 0) === 1),
    isRelayTournament: computed(() => Number(state.info?.teamMatchTemplate || 0) === 2),
    isRoundRobin: computed(() => Number(state.info?.tournamentType || 0) === 2),
    canOperateMatches: computed(() => state.info?.canOperateMatches === true),
    canManageKnockout: computed(() => state.info?.canManageKnockout === true),
    isScorerReferee: computed(() => (
      !state.canManageKnockout
      && state.info?.refereeGranted === true
      && state.info?.refereeRole === 'SCORER'
    )),
    canOperateKnockoutOrUpgrade: computed(() => (
      state.canManageKnockout || state.isScorerReferee
    )),
    needsAdminUpgrade: computed(() => state.isScorerReferee && !state.canManageKnockout),
    isArchived: computed(() => state.info?.archived === true),
    rankingConfigLocked: computed(() => state.rankingConfig?.locked === true),
    // 修改权与后端 VO.canUpdate 同口径：创建者或 ADMIN、未归档；锁定（淘汰赛已生成）后前端一并收口
    canUpdateRankingConfig: computed(() => (
      state.rankingConfig?.canUpdate === true
      && !state.isArchived
      && !state.rankingConfigLocked
    )),
    standingColumns: computed(() => getStandingColumns(state.rankingConfig)),
    rankingCustomSummary: computed(() => summarizePriorities(state.rankingConfig?.priorities)),
    players: computed(() => {
      const groupPlayers = state.groups.flatMap((group) => (
        Array.isArray(group?.players) ? group.players : []
      ))
      return state.knockoutPlayers.length ? state.knockoutPlayers : groupPlayers
    }),
    playerMap: computed(() => {
      const map = new Map()
      for (const player of state.players) {
        if (player?.id) map.set(player.id, player.name)
      }
      return map
    }),
    rule: computed(() => ({
      bestOf: Number(state.info.bestOf || 3),
      gamesToWin: Number(state.info.gamesToWin || 2),
      pointsToWin: Number(state.info.pointsToWin || 21),
      decidingPointsToWin: state.info?.decidingPointsToWin == null
        ? null
        : Number(state.info.decidingPointsToWin),
      enableDeuce: state.info.enableDeuce !== false,
      capPoint: Number(state.info.capPoint || 30),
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
    canGenerateKnockout: computed(() => (
      state.canOperateKnockoutOrUpgrade
      && state.standings.allGroupMatchesFinished === true
      && state.standings.hasUnresolvedTie !== true
      && state.info.knockoutGenerated !== true
      && !state.isArchived
    )),
    canOpenKnockout: computed(() => (
      state.canOperateKnockoutOrUpgrade
      && state.standings.allGroupMatchesFinished === true
      && state.info.knockoutGenerated !== true
      && !state.isArchived
    )),
    unresolvedQualificationGroups: computed(() => {
      const qualifiers = Number(
        state.standings?.qualifiersPerGroup || state.info?.qualifiersPerGroup || 0,
      )
      const source = Array.isArray(state.standings?.groups) ? state.standings.groups : []
      return source
        .map((group) => {
          const groupNo = Number(group?.groupNo ?? group?.group_no)
          const rows = Array.isArray(group?.standings) ? group.standings : []
          const candidates = rows.filter((standing) => standing?.tieUnresolved === true)
          if (!candidates.length) return null
          const autoQualified = rows.filter((standing) => (
            standing?.qualified === true && standing?.tieUnresolved !== true
          )).length
          return {
            groupNo,
            candidates,
            remainingSlots: Math.max(1, qualifiers - autoQualified),
          }
        })
        .filter(Boolean)
    }),
    qualificationSelectionComplete: computed(() => (
      state.unresolvedQualificationGroups.length > 0
      && state.unresolvedQualificationGroups.every((group) => (
        (state.qualificationSelections[group.groupNo] || []).length === group.remainingSlots
      ))
    )),
    knockoutPreviewMatches: computed(() => state.knockoutPreviewWorkingMatches),
    hasGroupContent: computed(() => hasVisibleGroupContent(state.groups, state.standings)),
    shareTitle: computed(() => (
      state.info?.name ? `查看赛程：${state.info.name}` : 'Eunomia 赛事赛程'
    )),
    sharePath: computed(() => (
      state.tournamentId
        ? '/pages/tournament/groups?id=' + encodeURIComponent(state.tournamentId)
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

  function resetPreviewState() {
    state.knockoutPreview = { ...EMPTY_PREVIEW }
    state.knockoutPreviewMode = 'STANDARD_CROSS'
    state.knockoutPreviewSourceMatches = []
    state.knockoutPreviewWorkingMatches = []
    state.knockoutPreviewLoading = false
    state.knockoutGenerating = false
  }

  async function fetchDivisions(seq) {
    const list = await request(
      '/api/v1/tournaments/' + encodeURIComponent(state.tournamentId) + '/divisions',
      { method: 'GET', silent: true },
    )
    if (isStaleFetch(seq)) return
    state.divisions = Array.isArray(list) ? list : []
  }

  async function fetchGroups(seq) {
    const data = await request(apiBase() + '/groups', { method: 'GET' })
    if (isStaleFetch(seq)) return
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
      groupSize: data.groupSize,
      knockoutSlots: data.knockoutSlots,
      knockoutRounds: data.knockoutRounds,
      qualifiersPerGroup: data.qualifiersPerGroup,
      currentStage: data.currentStage,
      knockoutGenerated: data.knockoutGenerated,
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
      roundRobinRounds: data.roundRobinRounds,
    }
    if (!state.divisionId && data?.divisionId) state.divisionId = data.divisionId
    state.groups = Array.isArray(data.groups) ? data.groups : []
  }

  async function fetchStandings(seq) {
    const data = await request(apiBase() + '/group-standings', { method: 'GET' })
    if (isStaleFetch(seq)) return
    state.standings = data || {}
  }

  async function fetchRankingConfig(seq) {
    const data = await request(apiBase() + '/ranking-config', { method: 'GET' })
    if (isStaleFetch(seq)) return
    state.rankingConfig = data || { template: 'CUSTOM', locked: false }
  }

  async function fetchBracket(seq) {
    const data = await request(apiBase() + '/bracket', { method: 'GET' })
    if (isStaleFetch(seq)) return
    state.knockoutPlayers = Array.isArray(data?.players) ? data.players : []
    state.knockoutMatches = Array.isArray(data?.matches) ? data.matches : []
    if (data?.knockoutGenerated != null) state.info.knockoutGenerated = data.knockoutGenerated
    if (data?.refereeGranted != null) state.info.refereeGranted = data.refereeGranted
    // 取 groups 和 bracket 两个接口的 OR，
    // 避免 bracket 接口因缓存/旧代码返回 false 时覆盖 groups 的正确结果
    if (data?.canOperateMatches === true) state.info.canOperateMatches = true
    if (data?.canManageKnockout === true) state.info.canManageKnockout = true
    if (data?.refereeRole) state.info.refereeRole = data.refereeRole
    if (data?.decidingPointsToWin !== undefined) state.info.decidingPointsToWin = data.decidingPointsToWin
    if (data?.knockoutRounds !== undefined) state.info.knockoutRounds = data.knockoutRounds
    if (data?.roundRuleEnabled !== undefined) state.info.roundRuleEnabled = data.roundRuleEnabled
    if (data?.thirdPlaceEnabled !== undefined) {
      state.info.thirdPlaceEnabled = data.thirdPlaceEnabled
      state.info.thirdPlaceBestOf = data.thirdPlaceBestOf
      state.info.thirdPlaceGamesToWin = data.thirdPlaceGamesToWin
      state.info.thirdPlacePointsToWin = data.thirdPlacePointsToWin
      state.info.thirdPlaceDecidingPointsToWin = data.thirdPlaceDecidingPointsToWin
      state.info.thirdPlaceEnableDeuce = data.thirdPlaceEnableDeuce
      state.info.thirdPlaceCapPoint = data.thirdPlaceCapPoint
    }
    if (Array.isArray(data?.roundRules)) state.info.roundRules = data.roundRules
    if (data?.archived != null) state.info.archived = data.archived
    if (data?.participantType != null) state.info.participantType = data.participantType
    if (data?.teamMatchTemplate != null) state.info.teamMatchTemplate = data.teamMatchTemplate
  }

  async function fetchData(tournamentId, options = {}) {
    if (!tournamentId) return false
    const silent = options?.silent === true
    const seq = ++fetchSeq
    state.loading = !silent
    state.error = ''
    resetPreviewState()
    state.pendingDecision = null
    fetchDivisions(seq).catch(() => {})
    try {
      await fetchGroups(seq)
      if (isStaleFetch(seq)) return false
      await fetchRankingConfig(seq)
      if (isStaleFetch(seq)) return false
      await fetchStandings(seq)
      if (isStaleFetch(seq)) return false
      if (!state.isRoundRobin) {
        await fetchBracket(seq)
        if (isStaleFetch(seq)) return false
      } else {
        state.knockoutPlayers = []
        state.knockoutMatches = []
      }
      return true
    } catch (error) {
      if (isStaleFetch(seq)) return false
      state.error = errorMessage(error, '赛程加载失败')
      return false
    } finally {
      if (!isStaleFetch(seq)) state.loading = false
    }
  }

  async function refresh() {
    if (state.loading) return false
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

  function getGroupNo(group) {
    return group?.groupNo ?? group?.group_no ?? 1
  }

  function groupPlayers(group) {
    return Array.isArray(group?.players) ? group.players : []
  }

  function groupMatches(group) {
    return Array.isArray(group?.matches) ? group.matches : []
  }

  function getMatchId(match) {
    return match?.id ?? match?.matchId ?? match?.match_id ?? ''
  }

  function getLeftPlayerId(match) {
    return match?.leftPlayerId ?? match?.left_player_id ?? ''
  }

  function getRightPlayerId(match) {
    return match?.rightPlayerId ?? match?.right_player_id ?? ''
  }

  function getWinnerId(match) {
    return match?.winnerId ?? match?.winner_id ?? ''
  }

  function getMatchStatus(match) {
    return Number(match?.status ?? 0)
  }

  function isThirdPlaceMatch(match) {
    return Number(match?.matchRole ?? match?.match_role ?? 0) === 1
  }

  function hasCompleteParticipants(match) {
    return !!getLeftPlayerId(match) && !!getRightPlayerId(match)
  }

  function isSettledMatch(match) {
    return getMatchStatus(match) === 2 || getMatchStatus(match) === 3 || !!getWinnerId(match)
  }

  function getScoreDisplay(match) {
    return match?.scoreDisplay ?? match?.score_display ?? ''
  }

  function getRetiredSide(match) {
    return match?.retiredSide ?? match?.retired_side ?? ''
  }

  function getWinnerSide(match) {
    const winnerId = getWinnerId(match)
    if (!match || !winnerId) return ''
    if (winnerId === getLeftPlayerId(match)) return 'left'
    if (winnerId === getRightPlayerId(match)) return 'right'
    return ''
  }

  function getStandings(groupNo) {
    return findStandings(state.standings, groupNo)
  }

  function getPlayerName(playerId) {
    if (!playerId) return '待定'
    return state.playerMap.get(playerId) || '待定'
  }

  function getKnockoutPlayerName(match, side) {
    return getKnockoutParticipantName({ match, side, playerMap: state.playerMap })
  }

  function getStandingRankText(standing) {
    return resolveStandingRankText(standing, state.isRoundRobin)
  }

  function getStandingCellText(standing, columnKey) {
    return formatStandingCell(standing, columnKey)
  }

  function groupRounds(matches) {
    return groupMatchesByRound(matches)
  }

  function ruleForMatch(match) {
    if (isThirdPlaceMatch(match)) return state.thirdPlaceRule
    if (state.info?.roundRuleEnabled === true && Array.isArray(state.info?.roundRules)) {
      const stageType = Number(match?.stageType ?? match?.stage_type ?? 0)
      const roundNum = stageType === 0 ? 0 : Number(match?.roundNum ?? match?.round_num ?? 1)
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
      matchId: getMatchId(match),
      divisionId: state.divisionId,
      leftName: getPlayerName(getLeftPlayerId(match)),
      rightName: getPlayerName(getRightPlayerId(match)),
      bestOf: matchRule.bestOf,
      gamesToWin: matchRule.gamesToWin,
      pointsToWin: matchRule.pointsToWin,
      decidingPointsToWin: matchRule.decidingPointsToWin || '',
      enableDeuce: matchRule.enableDeuce ? '1' : '0',
      capPoint: matchRule.capPoint,
    }
  }

  async function openBadmintonScoreboard(match) {
    if (!(await guardProfileBeforeAction('请先完善个人资料，再进入记分'))) return false
    if (!beginPageAction()) return false
    uni.navigateTo({ url: '/pages/scoreboard/index?' + buildMatchQuery(buildMatchParams(match)) })
    return true
  }

  async function openVolleyballLineup(match) {
    if (!(await guardProfileBeforeAction('请先完善个人资料，再填写出场名单'))) return false
    if (!beginPageAction()) return false
    uni.navigateTo({ url: buildLineupUrl(buildMatchParams(match)) })
    return true
  }

  async function openBadmintonTeamMatch(match) {
    if (!(await guardProfileBeforeAction('请先完善个人资料，再进入团体赛操作'))) return false
    if (!beginPageAction()) return false
    uni.navigateTo({
      url: (state.isRelayTournament ? '/pages/tournament/team-lineup' : '/pages/tournament/team-match')
        + '?tournamentId=' + encodeURIComponent(state.tournamentId)
        + '&matchId=' + encodeURIComponent(getMatchId(match))
        + (state.divisionId ? '&divisionId=' + encodeURIComponent(state.divisionId) : ''),
    })
    return true
  }

  function openBadmintonTeamRecord(match) {
    if (!beginPageAction()) return false
    uni.navigateTo({
      url: buildTeamRecordUrl({
        tournamentId: state.tournamentId,
        matchId: getMatchId(match),
        isRelayTemplate: state.isRelayTournament,
        divisionId: state.divisionId,
      }),
    })
    return true
  }

  function openBadmintonIndividualRecord(match) {
    if (!beginPageAction()) return false
    uni.navigateTo({
      url: buildIndividualRecordUrl({
        tournamentId: state.tournamentId,
        matchId: getMatchId(match),
        divisionId: state.divisionId,
      }),
    })
    return true
  }

  function openVolleyballRecord(match) {
    if (!beginPageAction()) return false
    uni.navigateTo({
      url: '/pages/volleyball/record?tournamentId=' + encodeURIComponent(state.tournamentId)
        + '&matchId=' + encodeURIComponent(getMatchId(match))
        + (state.divisionId ? '&divisionId=' + encodeURIComponent(state.divisionId) : ''),
    })
    return true
  }

  function guardOperateMatch() {
    if (state.canOperateMatches) return true
    toast('请先录入裁判身份后再开始执裁')
    return false
  }

  function guardArchivedMatch(match) {
    if (!state.isArchived) return false
    if (state.isVolleyball && getMatchStatus(match) === 2) {
      return openVolleyballRecord(match)
    }
    if (state.isTeamTournament && isSettledMatch(match)) {
      return openBadmintonTeamRecord(match)
    }
    if (!state.isVolleyball && isSettledMatch(match)) {
      return openBadmintonIndividualRecord(match)
    }
    toast('已归档，只读查看')
    return true
  }

  function guardMatchEntry(match) {
    if (!hasCompleteParticipants(match)) {
      toast('对阵未完整，不能执裁')
      return false
    }
    if (isSettledMatch(match) && !state.isVolleyball) {
      if (state.isTeamTournament) {
        openBadmintonTeamRecord(match)
      } else {
        openBadmintonIndividualRecord(match)
      }
      return false
    }
    return true
  }

  function handleMatchAction(match) {
    if (state.isVolleyball && getMatchStatus(match) === 2) {
      openVolleyballRecord(match)
      return
    }
    if (!guardOperateMatch()) return
    if (state.isVolleyball) {
      openVolleyballLineup(match)
      return
    }
    if (state.isTeamTournament) {
      openBadmintonTeamMatch(match)
      return
    }
    openBadmintonScoreboard(match)
  }

  async function openMatch(match) {
    if (!getMatchId(match)) return false
    if (!guardMatchEntry(match)) return false
    if (guardArchivedMatch(match)) return false
    await handleMatchAction(match)
    return true
  }

  function getRankingMode() {
    if (state.isRelayTournament) return RELAY_RANKING_MODE
    return state.isTeamTournament && !state.isVolleyball ? TEAM_RANKING_MODE : STANDARD_RANKING_MODE
  }

  function getDefaultBaseTemplate() {
    return defaultBaseTemplateForRankingMode(getRankingMode(), state.isVolleyball ? 1 : 0)
  }

  function getRankingTemplateChoices() {
    return getRankingTemplateOptions(
      getRankingMode(),
      Number(state.info?.sportType || 0),
      state.rankingCustomSummary,
    )
  }

  /** 排名规则变更统一进入待确认态：用户在 UI 确认后再调用 confirmRankingChange */
  function requestRankingTemplateChange(template) {
    if (!template || template === 'CUSTOM') return false
    if (template === state.rankingConfig?.template) return false
    if (!state.canUpdateRankingConfig || state.rankingConfigSaving) return false
    state.pendingRankingChange = { type: 'template', template }
    return true
  }

  function cancelRankingChange() {
    state.pendingRankingChange = null
  }

  async function confirmRankingChange() {
    const pending = state.pendingRankingChange
    if (!pending || state.rankingConfigSaving) return false
    if (!state.canUpdateRankingConfig) return false
    return runPageAction(async () => {
      state.rankingConfigSaving = true
      try {
        const payload = pending.type === 'custom'
          ? {
            template: pending.template || getDefaultBaseTemplate(),
            priorities: pending.priorities,
          }
          : { template: pending.template }
        state.rankingConfig = await request(apiBase() + '/ranking-config', {
          method: 'PUT',
          data: payload,
        }) || state.rankingConfig
        state.pendingRankingChange = null
        await fetchStandings(state.tournamentId)
        toast(pending.type === 'custom' ? '自定义规则已更新' : '排名规则已更新', 'success')
        return true
      } catch (error) {
        state.error = errorMessage(error, '排名规则更新失败')
        return false
      } finally {
        state.rankingConfigSaving = false
      }
    })
  }

  function openCustomRanking() {
    if (!state.canUpdateRankingConfig || state.rankingConfigSaving) return false
    const mode = getRankingMode()
    uni.setStorageSync(rankingStorageKey(RANKING_CUSTOM_INPUT_PREFIX, state.customRankingKey), {
      mode,
      baseTemplate: getDefaultBaseTemplate(),
      priorities: Array.isArray(state.rankingConfig?.priorities)
        ? state.rankingConfig.priorities
        : [],
      systemFallbackCriterion: state.rankingConfig?.systemFallbackCriterion || null,
    })
    uni.navigateTo({
      url: '/pkg-create/custom-ranking?key='
        + encodeURIComponent(state.customRankingKey)
        + '&mode=' + encodeURIComponent(mode),
    })
    return true
  }

  /**
   * 接收自定义排名页回传结果，转成待确认态。
   * 返回 true 表示本次 onShow 已消费结果（无论是否进入待确认），调用方无需重复拉取数据。
   */
  function consumeCustomRankingResult() {
    const key = rankingStorageKey(RANKING_CUSTOM_RESULT_PREFIX, state.customRankingKey)
    const result = uni.getStorageSync(key)
    if (!result || !Array.isArray(result.priorities) || !result.priorities.length) return false
    uni.removeStorageSync(key)
    if (!state.canUpdateRankingConfig || state.rankingConfigSaving) return true
    state.pendingRankingChange = {
      type: 'custom',
      template: result.baseTemplate || getDefaultBaseTemplate(),
      priorities: result.priorities,
    }
    return true
  }

  function guardKnockoutManagement() {
    if (state.canManageKnockout) return true
    if (state.isScorerReferee) {
      state.pendingDecision = 'upgrade-referee'
      return false
    }
    toast('仅创建者或赛务管理员可操作')
    return false
  }

  async function upgradeRefereeRole(password) {
    const value = String(password || '').trim()
    if (!value) {
      toast('请输入赛务编排密码')
      return ''
    }
    state.refereeUpgradeLoading = true
    try {
      const result = await request(
        '/api/v1/tournaments/' + encodeURIComponent(state.tournamentId) + '/referee-auth',
        { method: 'POST', data: { password: value } },
      )
      if (result?.grantRole === 'ADMIN') {
        toast('已获得赛务管理权限', 'success')
        state.pendingDecision = null
        await fetchData(state.tournamentId)
        return 'ADMIN'
      }
      toast('该操作需要赛务编排密码，当前仍为现场执裁权限')
      return result?.grantRole || ''
    } catch (error) {
      state.error = errorMessage(error, '验证失败')
      toast(errorMessage(error, '验证失败'))
      return ''
    } finally {
      state.refereeUpgradeLoading = false
    }
  }

  /** 关闭「晋级确认 / 升级赛务」等语义待决状态，由 UI 在用户取消时调用 */
  function cancelDecision() {
    state.pendingDecision = null
    return true
  }

  function beginQualificationSelection() {
    const selections = {}
    for (const group of state.unresolvedQualificationGroups) {
      selections[group.groupNo] = []
    }
    state.qualificationSelections = selections
    state.pendingDecision = null
    return true
  }

  function toggleQualificationCandidate(groupNo, playerId) {
    const group = state.unresolvedQualificationGroups.find((item) => item.groupNo === Number(groupNo))
    if (!group || state.qualificationSaving) return false
    const current = state.qualificationSelections[groupNo] || []
    if (current.includes(playerId)) {
      state.qualificationSelections = {
        ...state.qualificationSelections,
        [groupNo]: current.filter((id) => id !== playerId),
      }
      return true
    }
    if (current.length >= group.remainingSlots) {
      toast(`本组只能选择${group.remainingSlots}人`)
      return false
    }
    state.qualificationSelections = {
      ...state.qualificationSelections,
      [groupNo]: [...current, playerId],
    }
    return true
  }

  function buildQualificationOverrides() {
    const overrides = []
    for (const group of state.unresolvedQualificationGroups) {
      const rows = getStandings(group.groupNo)
      const usedSlots = new Set(
        rows
          .filter((standing) => standing?.qualified === true && standing?.tieUnresolved !== true)
          .map((standing) => Number(standing.rank))
          .filter((rank) => Number.isFinite(rank) && rank > 0),
      )
      const availableSlots = []
      const qualifierCount = Number(
        state.standings?.qualifiersPerGroup || state.info?.qualifiersPerGroup || 0,
      )
      for (let slot = 1; slot <= qualifierCount; slot += 1) {
        if (!usedSlots.has(slot)) availableSlots.push(slot)
      }
      const selected = state.qualificationSelections[group.groupNo] || []
      selected.forEach((playerId, index) => {
        overrides.push({
          groupNo: group.groupNo,
          rankSlot: availableSlots[index],
          playerId,
        })
      })
    }
    return overrides
  }

  async function confirmQualificationSelection() {
    if (!guardKnockoutManagement()) return false
    if (!state.qualificationSelectionComplete || state.qualificationSaving) return false
    return runPageAction(async () => {
      state.qualificationSaving = true
      try {
        await request(apiBase() + '/qualification-overrides', {
          method: 'PUT',
          data: { overrides: buildQualificationOverrides() },
        })
        state.pendingDecision = null
        await fetchStandings(state.tournamentId)
        toast('出线名单已确认', 'success')
        return true
      } catch (error) {
        state.error = errorMessage(error, '出线名单确认失败')
        return false
      } finally {
        state.qualificationSaving = false
      }
    })
  }

  function syncPreviewWorkingMatches(matches) {
    state.knockoutPreviewSourceMatches = clonePreviewMatches(matches)
    state.knockoutPreviewWorkingMatches = clonePreviewMatches(matches)
  }

  function resetKnockoutPreview() {
    state.knockoutPreviewMode = 'STANDARD_CROSS'
    state.knockoutPreviewWorkingMatches = clonePreviewMatches(state.knockoutPreviewSourceMatches)
  }

  function shufflePreviewArrangement() {
    const next = previewMatchesToSlots(state.knockoutPreviewSourceMatches)
    for (let index = next.length - 1; index > 0; index -= 1) {
      const swapIndex = Math.floor(Math.random() * (index + 1))
      const temp = next[index]
      next[index] = next[swapIndex]
      next[swapIndex] = temp
    }
    state.knockoutPreviewWorkingMatches = previewSlotsToMatches(next)
  }

  function setKnockoutPreviewMode(mode) {
    if (!['STANDARD_CROSS', 'RANDOM_DRAW', 'MANUAL'].includes(mode)) return false
    state.knockoutPreviewMode = mode
    if (mode === 'STANDARD_CROSS') {
      resetKnockoutPreview()
      return true
    }
    if (mode === 'RANDOM_DRAW') {
      shufflePreviewArrangement()
      return true
    }
    if (state.knockoutPreviewWorkingMatches.length === 0) {
      state.knockoutPreviewWorkingMatches = clonePreviewMatches(state.knockoutPreviewSourceMatches)
    }
    return true
  }

  function getPreviewSlot(slotIndex) {
    const matchIndex = Math.floor(slotIndex / 2)
    const match = state.knockoutPreviewWorkingMatches[matchIndex]
    if (!match) return null
    return slotIndex % 2 === 0 ? match.leftPlayer : match.rightPlayer
  }

  function setPreviewSlot(slotIndex, participant) {
    const matchIndex = Math.floor(slotIndex / 2)
    const match = state.knockoutPreviewWorkingMatches[matchIndex]
    if (!match) return false
    if (slotIndex % 2 === 0) {
      match.leftPlayer = participant
    } else {
      match.rightPlayer = participant
    }
    return true
  }

  /** 手动调整第 first/second 个槽位（0 基），用于预览对话框里的槽位互换 */
  function swapPreviewSlots(firstSlotIndex, secondSlotIndex) {
    if (firstSlotIndex === secondSlotIndex) return false
    const first = getPreviewSlot(firstSlotIndex)
    const second = getPreviewSlot(secondSlotIndex)
    setPreviewSlot(firstSlotIndex, second)
    setPreviewSlot(secondSlotIndex, first)
    state.knockoutPreviewWorkingMatches = state.knockoutPreviewWorkingMatches.slice()
    return true
  }

  function buildPreviewSlots() {
    return state.knockoutPreviewWorkingMatches.flatMap((match) => {
      const leftId = match?.leftPlayer?.playerId || ''
      const rightId = match?.rightPlayer?.playerId || ''
      return [leftId, rightId]
    })
  }

  async function loadKnockoutPreview() {
    if (state.isArchived) {
      toast('已归档，只读查看')
      return false
    }
    if (!guardKnockoutManagement()) return false
    if (state.standings.allGroupMatchesFinished !== true) {
      toast('小组赛尚未全部完成')
      return false
    }
    if (!state.canOpenKnockout) return false
    if (state.standings.hasUnresolvedTie === true) {
      state.pendingDecision = 'confirm-qualification'
      return false
    }
    return runPageAction(async () => {
      state.knockoutPreviewLoading = true
      try {
        const data = await request(apiBase() + '/knockout-preview', { method: 'POST' })
        state.knockoutPreview = {
          knockoutSlots: Number(data?.knockoutSlots || 0),
          qualifiersPerGroup: Number(data?.qualifiersPerGroup || 0),
          allGroupMatchesFinished: data?.allGroupMatchesFinished === true,
          hasUnresolvedTie: data?.hasUnresolvedTie === true,
          matches: Array.isArray(data?.matches) ? data.matches : [],
        }
        syncPreviewWorkingMatches(state.knockoutPreview.matches)
        state.knockoutPreviewMode = 'STANDARD_CROSS'
        state.pendingDecision = null
        return true
      } catch (error) {
        state.error = errorMessage(error, '淘汰赛预览生成失败')
        return false
      } finally {
        state.knockoutPreviewLoading = false
      }
    })
  }

  async function generateKnockout() {
    if (state.isArchived) {
      toast('已归档，只读查看')
      return false
    }
    if (!guardKnockoutManagement()) return false
    if (!state.canGenerateKnockout || state.knockoutGenerating) return false
    return runPageAction(async () => {
      state.knockoutGenerating = true
      try {
        await request(apiBase() + '/generate-knockout', {
          method: 'POST',
          data: {
            generationMode: state.knockoutPreviewMode,
            slots: buildPreviewSlots(),
          },
        })
        state.pendingDecision = null
        toast('已生成淘汰赛', 'success')
        await fetchData(state.tournamentId)
        return true
      } catch (error) {
        state.error = errorMessage(error, '淘汰赛生成失败')
        return false
      } finally {
        state.knockoutGenerating = false
      }
    })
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
    const tournamentId = options?.id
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
    const consumed = consumeCustomRankingResult()
    if (consumed) return Promise.resolve(true)
    return fetchData(state.tournamentId)
  }

  const actions = {
    loadData: fetchData,
    refresh,
    switchDivision,
    getGroupNo,
    groupPlayers,
    groupMatches,
    getMatchId,
    getMatchStatus,
    isThirdPlaceMatch,
    hasCompleteParticipants,
    isSettledMatch,
    getScoreDisplay,
    getRetiredSide,
    getWinnerSide,
    getStandings,
    getPlayerName,
    getKnockoutPlayerName,
    getStandingRankText,
    getStandingCellText,
    groupRounds,
    ruleForMatch,
    buildMatchParams,
    openMatch,
    getRankingMode,
    getDefaultBaseTemplate,
    getRankingTemplateChoices,
    requestRankingTemplateChange,
    cancelRankingChange,
    confirmRankingChange,
    openCustomRanking,
    consumeCustomRankingResult,
    guardKnockoutManagement,
    upgradeRefereeRole,
    cancelDecision,
    beginQualificationSelection,
    toggleQualificationCandidate,
    buildQualificationOverrides,
    confirmQualificationSelection,
    loadKnockoutPreview,
    setKnockoutPreviewMode,
    resetKnockoutPreview,
    swapPreviewSlots,
    buildPreviewSlots,
    generateKnockout,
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
