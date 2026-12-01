import { computed, reactive } from 'vue'
import { guardProfileBeforeAction, requireProfile } from '@/store/auth'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { useActionLock } from '@/utils/interaction-guard'
import { request } from '@/utils/request'
import { MAX_MEMBER_NAME_LENGTH, parseTeamPasteMembers } from '@/pkg-create/team-paste'
import {
  RANKING_CUSTOM_INPUT_PREFIX,
  RANKING_CUSTOM_RESULT_PREFIX,
  STANDARD_RANKING_MODE,
  defaultBaseTemplateForRankingMode,
  getRankingTemplateOptions,
  rankingStorageKey,
  summarizePriorities,
} from '@/utils/ranking-options'

const CUSTOM_RANKING_KEY = 'create_volleyball_ranking'

function createEmptyDraft() {
  return {
    name: '',
    captainIndex: -1,
    // 保留默认槽位，但允许继续添加
    members: Array.from({ length: 12 }, () => ({ name: '', jerseyNumber: '' })),
  }
}

function isBlankSeed(raw) {
  return raw === null || raw === undefined || String(raw).trim() === ''
}

function normalizedTeamSeed(team) {
  if (isBlankSeed(team?.seed)) return undefined
  const num = Number(team.seed)
  return Number.isInteger(num) && num > 0 ? num : undefined
}

/** 创建排球赛事：球队草稿、排球规则、排名配置、校验与提交 payload。 */
export function useCreateVolleyballController() {
  const state = reactive({
    form: {
      name: '',
      location: '',
      bestOf: 3,
      pointsToWin: 25,
      decidingPointsToWin: 15,
      enableDeuce: true,
      groupRule: {
        bestOf: 3,
        pointsToWin: 25,
        decidingPointsToWin: 15,
        enableDeuce: true,
        forceFullGames: false,
      },
      knockoutRule: {
        bestOf: 3,
        pointsToWin: 25,
        decidingPointsToWin: 15,
        enableDeuce: true,
      },
      tournamentType: 0,
      knockoutSlots: 8,
      qualifiersPerGroup: 2,
      roundRobinRounds: 1,
      rankingTemplate: 'FIVB_VOLLEYBALL',
      rankingBaseTemplate: 'FIVB_VOLLEYBALL',
      rankingPriorities: [],
      thirdPlaceEnabled: false,
      refereePassword: '',
      adminRefereePassword: '',
      teams: [],
    },
    teamDraft: {
      ...createEmptyDraft(),
      pasteText: '',
      editingIndex: -1,
    },
    submitting: false,
    formError: '',
    seed: 1,
  })

  const { begin: beginNav } = useActionLock(500)

  const teamCount = computed(() => state.form.teams.length)
  const rankingEnabled = computed(
    () => state.form.tournamentType === 1 || state.form.tournamentType === 2,
  )
  const rankingCustomSummary = computed(() =>
    summarizePriorities(state.form.rankingPriorities),
  )
  const groupCount = computed(() =>
    Math.max(1, Math.floor(state.form.knockoutSlots / state.form.qualifiersPerGroup)),
  )
  const volleyballRankingOptions = computed(() =>
    getRankingTemplateOptions(STANDARD_RANKING_MODE, 1, rankingCustomSummary.value),
  )

  function fail(message) {
    state.formError = message
    return { ok: false, error: message }
  }

  function goBack() {
    if (!beginNav()) return false
    navigateBackOrHome()
    return true
  }

  function resetDraft() {
    const fresh = createEmptyDraft()
    state.teamDraft.name = fresh.name
    state.teamDraft.captainIndex = fresh.captainIndex
    state.teamDraft.members.splice(0, state.teamDraft.members.length, ...fresh.members)
    state.teamDraft.pasteText = ''
  }

  function setBestOf(ruleKey, bestOf) {
    if (ruleKey === 'bestOf') {
      state.form.bestOf = bestOf
      return
    }
    const rule = state.form[ruleKey]
    if (rule) {
      rule.bestOf = bestOf
      // 打满三局仅支持三局两胜：切到五局三胜时重置开关
      if (bestOf !== 3 && 'forceFullGames' in rule) rule.forceFullGames = false
    }
  }

  // ruleKey 为 'bestOf' 时规则字段直接挂在 form 根上（单赛制/循环赛），否则取 form[ruleKey]。
  function ruleContainer(ruleKey) {
    if (ruleKey && ruleKey !== 'bestOf' && state.form[ruleKey]) return state.form[ruleKey]
    return state.form
  }

  // 常规局胜分上限 98：后端要求开启追分时 capPoint(99) 必须大于常规局胜分。
  function clampPointsInput(value, fallback, max) {
    const num = Number(value)
    const bound = Number.isFinite(num) ? Math.round(num) : fallback
    return Math.max(1, Math.min(max, bound))
  }

  function setPointsToWin(ruleKey, value) {
    const rule = ruleContainer(ruleKey)
    rule.pointsToWin = clampPointsInput(value, rule.pointsToWin || 25, 98)
    // 后端校验决胜局胜分不能超过常规局胜分
    if (Number(rule.decidingPointsToWin) > rule.pointsToWin) {
      rule.decidingPointsToWin = rule.pointsToWin
    }
  }

  function changePointsToWin(ruleKey, delta) {
    const rule = ruleContainer(ruleKey)
    setPointsToWin(ruleKey, Number(rule.pointsToWin || 25) + delta)
  }

  function setDecidingPointsToWin(ruleKey, value) {
    const rule = ruleContainer(ruleKey)
    rule.decidingPointsToWin = clampPointsInput(
      value,
      rule.decidingPointsToWin || 15,
      Number(rule.pointsToWin || 25),
    )
  }

  function changeDecidingPointsToWin(ruleKey, delta) {
    const rule = ruleContainer(ruleKey)
    setDecidingPointsToWin(ruleKey, Number(rule.decidingPointsToWin || 15) + delta)
  }

  function setTournamentType(type) {
    state.form.tournamentType = type
    if (type === 2) {
      state.form.roundRobinRounds = 1
      state.form.thirdPlaceEnabled = false
    }
  }

  function selectRankingTemplate(option) {
    if (!option) return { ok: false, error: '' }
    if (option.disabled) {
      return fail('自定义规则暂未开放')
    }
    if (option.value === 'CUSTOM') {
      openCustomRanking()
      return { ok: true, openedCustom: true }
    }
    state.form.rankingTemplate = option.value
    state.form.rankingBaseTemplate = option.value
    state.form.rankingPriorities = []
    return { ok: true }
  }

  function openCustomRanking() {
    const baseTemplate =
      state.form.rankingTemplate === 'CUSTOM'
        ? state.form.rankingBaseTemplate ||
          defaultBaseTemplateForRankingMode(STANDARD_RANKING_MODE, 1)
        : defaultBaseTemplateForRankingMode(STANDARD_RANKING_MODE, 1)
    uni.setStorageSync(rankingStorageKey(RANKING_CUSTOM_INPUT_PREFIX, CUSTOM_RANKING_KEY), {
      mode: STANDARD_RANKING_MODE,
      baseTemplate,
      priorities:
        state.form.rankingTemplate === 'CUSTOM' ? state.form.rankingPriorities : [],
    })
    uni.navigateTo({
      url:
        '/pkg-create/custom-ranking?key=' +
        encodeURIComponent(CUSTOM_RANKING_KEY) +
        '&mode=' +
        encodeURIComponent(STANDARD_RANKING_MODE),
    })
  }

  function consumeCustomRankingResult() {
    const key = rankingStorageKey(RANKING_CUSTOM_RESULT_PREFIX, CUSTOM_RANKING_KEY)
    const result = uni.getStorageSync(key)
    if (!result || !Array.isArray(result.priorities) || !result.priorities.length) return
    uni.removeStorageSync(key)
    state.form.rankingTemplate = 'CUSTOM'
    state.form.rankingBaseTemplate =
      result.baseTemplate || defaultBaseTemplateForRankingMode(STANDARD_RANKING_MODE, 1)
    state.form.rankingPriorities = result.priorities
  }

  function setThirdPlaceEnabled(enabled) {
    if (enabled && state.form.tournamentType === 2) {
      state.form.thirdPlaceEnabled = false
      return fail('循环赛不支持季军赛')
    }
    state.form.thirdPlaceEnabled = enabled
    return { ok: true }
  }

  function setKnockoutSlots(slots) {
    state.form.knockoutSlots = slots
  }

  function setQualifiersPerGroup(value) {
    state.form.qualifiersPerGroup = Math.max(1, Math.min(4, Number(value) || 1))
  }

  function beginCreateTeam() {
    resetDraft()
    state.teamDraft.editingIndex = -1
  }

  function beginEditTeam(index) {
    resetDraft()
    state.teamDraft.editingIndex = index
    const team = state.form.teams[index]
    if (!team) return
    state.teamDraft.name = team.name
    state.teamDraft.captainIndex = team.members.findIndex((item) => item.captain)
    while (state.teamDraft.members.length < team.members.length) {
      state.teamDraft.members.push({ name: '', jerseyNumber: '' })
    }
    team.members.forEach((member, memberIndex) => {
      if (!state.teamDraft.members[memberIndex]) return
      state.teamDraft.members[memberIndex] = {
        name: member.name,
        jerseyNumber: String(member.jerseyNumber),
      }
    })
  }

  function cancelTeamEdit() {
    state.teamDraft.editingIndex = -1
  }

  function nextDraftJerseyNumber() {
    const jerseys = state.teamDraft.members
      .map((member) => Number(member.jerseyNumber))
      .filter((number) => Number.isFinite(number) && number > 0)
    return jerseys.length ? Math.max(...jerseys) + 1 : 1
  }

  function addDraftMember() {
    state.teamDraft.members.push({
      name: '',
      jerseyNumber: String(nextDraftJerseyNumber()),
    })
  }

  function setCaptain(index) {
    if (!state.teamDraft.members[index].name.trim()) {
      return fail('请先填写球员姓名')
    }
    state.teamDraft.captainIndex =
      state.teamDraft.captainIndex === index ? -1 : index
    return { ok: true }
  }

  function fillTestMembers(prefix) {
    const sampleNames = Array.from(
      { length: 12 },
      (_, index) => prefix + String(index + 1).padStart(3, '0'),
    )
    while (state.teamDraft.members.length < sampleNames.length) {
      addDraftMember()
    }
    state.teamDraft.members.forEach((member, index) => {
      member.name = sampleNames[index] || ''
      member.jerseyNumber = sampleNames[index] ? String(index + 1) : ''
    })
    state.teamDraft.captainIndex = 0
    return sampleNames
  }

  /**
   * 快速粘贴：整段名单解析为「姓名+号码」并整批替换草稿，第一名默认队长；
   * 缺号自动补号，孤儿数字/重复号码仅返回提示不拦，保存链路兜底校验。
   */
  function applyQuickPaste() {
    const { members, orphanNumbers, duplicateJerseyNumbers } = parseTeamPasteMembers(
      state.teamDraft.pasteText,
    )
    if (!members.length) {
      return fail('请先粘贴球员名单')
    }
    const tooLongIndex = members.findIndex(
      (member) => member.name.length > MAX_MEMBER_NAME_LENGTH,
    )
    if (tooLongIndex >= 0) {
      return fail('第 ' + (tooLongIndex + 1) + ' 名球员姓名过长')
    }
    state.teamDraft.members.splice(
      0,
      state.teamDraft.members.length,
      ...members.map((member) => ({
        name: member.name,
        jerseyNumber: String(member.jerseyNumber),
      })),
    )
    state.teamDraft.captainIndex = 0
    const notices = []
    if (duplicateJerseyNumbers > 0) notices.push('存在重复号码请修改')
    if (orphanNumbers > 0) notices.push(orphanNumbers + ' 个数字未匹配球员')
    return {
      ok: true,
      count: members.length,
      orphanNumbers,
      duplicateJerseyNumbers,
      notices,
    }
  }

  function normalizeTeamDraft() {
    const draft = state.teamDraft
    const members = draft.members
      .map((member, index) => ({
        name: member.name.trim(),
        jerseyNumber: Number(member.jerseyNumber),
        captain: draft.captainIndex === index,
      }))
      .filter((member) => member.name)

    return {
      id:
        draft.editingIndex >= 0
          ? state.form.teams[draft.editingIndex].id
          : 'team_' + state.seed++,
      name: draft.name.trim(),
      seed:
        draft.editingIndex >= 0
          ? (state.form.teams[draft.editingIndex].seed ?? null)
          : null,
      members,
    }
  }

  function validateTeam(team) {
    if (!team.name) return '请输入球队名称'
    if (team.members.length < 6) return '每支队伍至少需要 6 名球员'

    let captainCount = 0
    const jerseySet = new Set()
    for (const member of team.members) {
      if (!Number.isInteger(member.jerseyNumber) || member.jerseyNumber <= 0) {
        return '请填写有效的球员号码'
      }
      if (jerseySet.has(member.jerseyNumber)) {
        return '同一支队伍不能有重复号码'
      }
      jerseySet.add(member.jerseyNumber)
      if (member.captain) captainCount += 1
    }
    if (captainCount !== 1) return '请指定 1 名队长'
    return ''
  }

  function saveTeam() {
    const team = normalizeTeamDraft()
    const error = validateTeam(team)
    if (error) return fail(error)
    if (state.teamDraft.editingIndex >= 0) {
      state.form.teams.splice(state.teamDraft.editingIndex, 1, team)
    } else {
      state.form.teams.push(team)
    }
    state.teamDraft.editingIndex = -1
    return { ok: true, team }
  }

  function removeTeam(index) {
    state.form.teams.splice(index, 1)
  }

  function volleyballRulePayload(rule) {
    const bestOf = Number(rule?.bestOf || state.form.bestOf || 3)
    return {
      bestOf,
      gamesToWin: Math.floor(bestOf / 2) + 1,
      pointsToWin: Number(rule?.pointsToWin || 25),
      decidingPointsToWin: Number(rule?.decidingPointsToWin || 15),
      enableDeuce: rule?.enableDeuce !== false,
      // 排球追分不设上限，固定 99 作为后端校验兜底
      capPoint: 99,
      // 打满三局仅小组赛可开，且只有三局两胜时合法
      forceFullGames: bestOf === 3 && rule?.forceFullGames === true,
    }
  }

  function buildVolleyballRoundRules() {
    const knockoutRounds = Math.max(
      1,
      Math.round(Math.log2(Number(state.form.knockoutSlots || 2))),
    )
    return [
      { stageType: 0, roundNum: 0, rule: volleyballRulePayload(state.form.groupRule) },
      ...Array.from({ length: knockoutRounds }, (_, index) => ({
        stageType: 1,
        roundNum: index + 1,
        rule: volleyballRulePayload(state.form.knockoutRule),
      })),
    ]
  }

  function validateTournamentConfig() {
    if (
      state.form.tournamentType === 1 &&
      state.form.knockoutSlots > state.form.teams.length
    ) {
      return '淘汰名额不能超过参赛队伍数'
    }
    if (
      state.form.tournamentType === 1 &&
      state.form.qualifiersPerGroup > 2 &&
      groupCount.value !== 1
    ) {
      return '每组出线超过2名当前仅支持单组(大循环)赛制'
    }
    if (state.form.tournamentType === 1 && teamCount.value) {
      const minGroupSize = Math.floor(teamCount.value / groupCount.value)
      if (minGroupSize < state.form.qualifiersPerGroup) {
        return '每组队伍数不能少于出线名额'
      }
    }
    if (state.form.thirdPlaceEnabled) {
      const thirdPlaceCount =
        state.form.tournamentType === 1
          ? state.form.knockoutSlots
          : state.form.teams.length
      if (thirdPlaceCount < 4) {
        return `季军赛需要至少 4 个淘汰阶段参赛队伍，当前只有 ${thirdPlaceCount} 队。`
      }
    }
    return ''
  }

  async function createTournament() {
    if (state.submitting) return { ok: false, error: '' }
    state.formError = ''
    if (!state.form.name.trim()) {
      return fail('请输入比赛名称')
    }
    const refereePwd = state.form.refereePassword.trim()
    const adminRefereePwd = state.form.adminRefereePassword.trim()
    if (refereePwd && !/^\d{8,12}$/.test(refereePwd)) {
      return fail('裁判密码需为8~12位数字')
    }
    if (adminRefereePwd) {
      if (!/^\d{8,12}$/.test(adminRefereePwd)) {
        return fail('赛务编排密码需为8~12位数字')
      }
      if (!refereePwd) {
        return fail('设置赛务编排密码需同时设置裁判密码')
      }
      if (adminRefereePwd === refereePwd) {
        return fail('赛务编排密码不可与裁判密码相同')
      }
    }
    if (state.form.teams.length < 2) {
      return fail('至少需要 2 支队伍')
    }
    const seenSeeds = new Set()
    for (const team of state.form.teams) {
      const seedValue = normalizedTeamSeed(team)
      if (seedValue === undefined && !isBlankSeed(team.seed)) {
        return fail(team.name + ' 的种子序号必须是正整数')
      }
      if (seedValue === undefined) continue
      if (seenSeeds.has(seedValue)) {
        return fail('种子序号 ' + seedValue + ' 重复，请修改')
      }
      seenSeeds.add(seedValue)
    }
    const configError = validateTournamentConfig()
    if (configError) return fail(configError)

    state.submitting = true
    try {
      await requireProfile()
      const baseRule =
        state.form.tournamentType === 1
          ? volleyballRulePayload(state.form.groupRule)
          : volleyballRulePayload(state.form)
      const knockoutRule =
        state.form.tournamentType === 1
          ? volleyballRulePayload(state.form.knockoutRule)
          : volleyballRulePayload(state.form)
      const res = await request('/api/v1/tournaments', {
        method: 'POST',
        data: {
          sportType: 1,
          name: state.form.name.trim(),
          location: state.form.location.trim() || undefined,
          tournamentType: state.form.tournamentType,
          knockoutSlots:
            state.form.tournamentType === 1 ? state.form.knockoutSlots : undefined,
          qualifiersPerGroup:
            state.form.tournamentType === 1 ? state.form.qualifiersPerGroup : undefined,
          roundRobinRounds:
            state.form.tournamentType === 2 ? state.form.roundRobinRounds : undefined,
          rankingTemplate: rankingEnabled.value
            ? state.form.rankingTemplate === 'CUSTOM'
              ? state.form.rankingBaseTemplate
              : state.form.rankingTemplate
            : undefined,
          rankingPriorities:
            rankingEnabled.value && state.form.rankingTemplate === 'CUSTOM'
              ? state.form.rankingPriorities
              : undefined,
          thirdPlaceEnabled:
            state.form.tournamentType !== 2 && state.form.thirdPlaceEnabled,
          roundRuleEnabled: state.form.tournamentType === 1,
          roundRules:
            state.form.tournamentType === 1 ? buildVolleyballRoundRules() : undefined,
          players: [],
          teams: state.form.teams.map((team) => ({
            name: team.name,
            seed: normalizedTeamSeed(team),
            members: team.members.map((member) => ({
              name: member.name,
              jerseyNumber: member.jerseyNumber,
              captain: member.captain,
            })),
          })),
          rule: baseRule,
          thirdPlaceRule: state.form.thirdPlaceEnabled ? knockoutRule : undefined,
          refereePassword: state.form.refereePassword.trim() || undefined,
          adminRefereePassword: state.form.adminRefereePassword.trim() || undefined,
        },
      })
      uni.redirectTo({ url: '/pages/tournament/detail?id=' + res.tournamentId })
      return { ok: true, tournamentId: res.tournamentId }
    } catch (error) {
      const message = error?.message || ''
      if (message && message !== '你取消了资料补全') {
        state.formError = message
      }
      return { ok: false, error: message }
    } finally {
      state.submitting = false
    }
  }

  async function onShow() {
    if (!(await guardProfileBeforeAction('请先完善个人资料，再创建比赛'))) {
      navigateBackOrHome()
      return { ok: false, redirected: true }
    }
    consumeCustomRankingResult()
    return { ok: true }
  }

  return {
    state,
    teamCount,
    rankingEnabled,
    groupCount,
    volleyballRankingOptions,
    actions: {
      goBack,
      setBestOf,
      setPointsToWin,
      changePointsToWin,
      setDecidingPointsToWin,
      changeDecidingPointsToWin,
      setTournamentType,
      selectRankingTemplate,
      openCustomRanking,
      consumeCustomRankingResult,
      setThirdPlaceEnabled,
      setKnockoutSlots,
      setQualifiersPerGroup,
      beginCreateTeam,
      beginEditTeam,
      cancelTeamEdit,
      addDraftMember,
      fillTestMembers,
      applyQuickPaste,
      setCaptain,
      saveTeam,
      removeTeam,
      createTournament,
    },
    onShow,
  }
}
