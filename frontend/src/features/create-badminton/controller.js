import { computed, reactive } from 'vue'
import { guardProfileBeforeAction, requireProfile } from '@/store/auth'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { useActionLock } from '@/utils/interaction-guard'
import { request } from '@/utils/request'
import { MAX_MEMBER_NAME_LENGTH, parseTeamPasteNames } from '@/pkg-create/team-paste'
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

const CUSTOM_RANKING_KEY = 'create_badminton_ranking'

const CUSTOM_ITEM_TYPE_OPTIONS = [
  { label: '单打', value: 'S' },
  { label: '双打', value: 'D' },
  { label: '男单 (MS)', value: 'MS' },
  { label: '女单 (WS)', value: 'WS' },
  { label: '男双 (MD)', value: 'MD' },
  { label: '女双 (WD)', value: 'WD' },
  { label: '混双 (XD)', value: 'XD' },
]

/**
 * 名单解析：playerCount=1 每行一名选手；playerCount=2 双打每行一组
 * （两名选手用空格/逗号/顿号/斜杠分隔，行首可带种子序号，如「1 张三 李四」）。
 * 返回 { entries, error }：双打行人数不等于 2 时该行跳过并带回 error 文案，
 * 提交前由调用方拦截；组合显示名自动生成为「选手A/选手B」。
 */
export function parsePlayerEntries(text, playerCount) {
  const doubles = Number(playerCount) === 2
  const entries = []
  let error = ''
  String(text || '')
    .split(/[\n\r]+/)
    .map((line) => line.trim())
    .filter(Boolean)
    .forEach((line) => {
      const match = line.match(/^(\d+)[.\s、]?\s*(.+)$/)
      const seed = match ? parseInt(match[1], 10) : null
      const rest = match ? match[2].trim() : line
      if (!doubles) {
        entries.push({ name: rest, seed })
        return
      }
      const names = rest
        .split(/[\s,，、/]+/)
        .map((part) => part.trim())
        .filter(Boolean)
      if (names.length !== 2 || names.some((name) => /^\d+$/.test(name))) {
        if (!error) {
          error = '双打名单每行需两名选手（用空格、逗号或 / 分隔，姓名不能是纯数字）'
        }
        return
      }
      entries.push({ name: names.join('/'), seed, members: names })
    })
  if (doubles && !error) {
    // 同组别内同一名选手不得出现在多个组合（跨组别参赛合法，不校验）
    const ownerByMember = new Map()
    for (const entry of entries) {
      for (const member of entry.members) {
        const owner = ownerByMember.get(member)
        if (owner) {
          error =
            '同一名选手不能出现在多个双打组合中：' +
            member +
            '（' +
            owner +
            ' / ' +
            entry.name +
            '）'
          break
        }
        ownerByMember.set(member, entry.name)
      }
      if (error) break
    }
  }
  return { entries, error }
}

function createEmptyDraft() {
  return {
    name: '',
    captainIndex: -1,
    // 保留默认槽位，但允许继续添加
    members: Array.from({ length: 12 }, () => ({ name: '' })),
  }
}

function createMatchRule() {
  return {
    bestOf: 3,
    gamesToWin: 2,
    pointsToWin: 21,
    enableDeuce: true,
    capPoint: 30,
  }
}

function resetRule(rule) {
  rule.bestOf = 3
  rule.gamesToWin = 2
  rule.pointsToWin = 21
  rule.enableDeuce = true
  rule.capPoint = 30
}

function isBlankSeed(raw) {
  return raw === null || raw === undefined || String(raw).trim() === ''
}

function normalizedTeamSeed(team) {
  if (isBlankSeed(team?.seed)) return undefined
  const num = Number(team.seed)
  return Number.isInteger(num) && num > 0 ? num : undefined
}

function divisionRulePayload(rule) {
  return {
    bestOf: rule.bestOf,
    gamesToWin: rule.gamesToWin,
    pointsToWin: rule.pointsToWin,
    enableDeuce: rule.enableDeuce,
    capPoint: rule.capPoint,
  }
}

/** 组别级分轮规则：小组赛(0,0) + 淘汰赛各轮(1..N)，N 由该组别淘汰名额推导 */
function buildDivisionRoundRules(division) {
  const rounds = Math.max(1, Math.round(Math.log2(Number(division.knockoutSlots || 2))))
  return [
    { stageType: 0, roundNum: 0, rule: divisionRulePayload(division.rule) },
    ...Array.from({ length: rounds }, (_, index) => ({
      stageType: 1,
      roundNum: index + 1,
      rule: divisionRulePayload(division.knockoutRule),
    })),
  ]
}

/** 创建羽毛球赛事：表单/组别/规则/排名/队伍草稿、校验与提交 payload。 */
export function useCreateBadmintonController() {
  const state = reactive({
    form: {
      name: '',
      location: '',
      players: '',
      entryType: 'singles',
      participantType: 0,
      teamMatchTemplate: 1,
      relayMemberCount: 6,
      tournamentType: 0,
      knockoutSlots: 8,
      qualifiersPerGroup: 2,
      roundRobinRounds: 1,
      rankingTemplate: 'BWF_BADMINTON',
      rankingBaseTemplate: 'BADMINTON_COMMON_1',
      rankingPriorities: [],
      thirdPlaceEnabled: false,
      refereePassword: '',
      adminRefereePassword: '',
      teams: [],
      rule: createMatchRule(),
      groupRule: createMatchRule(),
      knockoutRule: createMatchRule(),
    },
    divisionsEnabled: false,
    divisionDrafts: [],
    activeDivisionId: 0,
    customItemCount: 3,
    // 自定义多项的默认项类型：奇数位单打、偶数位双打
    customItemTypes: ['S', 'D', 'S'],
    customItemOptions: CUSTOM_ITEM_TYPE_OPTIONS,
    teamDraft: {
      ...createEmptyDraft(),
      pasteText: '',
      editingIndex: -1,
    },
    submitting: false,
    formError: '',
    pendingDecision: null,
    seed: 1,
  })

  const { begin: beginNav } = useActionLock(500)
  let nextDivisionId = 1

  function createDivisionDraft() {
    return {
      id: nextDivisionId++,
      name: '',
      entryType: 'singles',
      playersText: '',
      tournamentType: 0,
      knockoutSlots: 8,
      qualifiersPerGroup: 2,
      roundRobinRounds: 1,
      thirdPlaceEnabled: false,
      rule: createMatchRule(),
      // 小组+淘汰赛制的组别：淘汰阶段规则单独配置
      knockoutRule: createMatchRule(),
    }
  }

  const isIndividual = computed(() => state.form.participantType === 0)
  const isRelayTemplate = computed(() => !isIndividual.value && state.form.teamMatchTemplate === 2)
  const isCustomTemplate = computed(() => !isIndividual.value && state.form.teamMatchTemplate === 3)
  const divisionMode = computed(() => isIndividual.value && state.divisionsEnabled)
  const activeDivision = computed(
    () =>
      state.divisionDrafts.find((draft) => draft.id === state.activeDivisionId) ||
      state.divisionDrafts[0] ||
      null,
  )
  // 个人赛单/双打：双打时每行一组两人，成员明细随创建请求落库
  const activeEntryDoubles = computed(() =>
    divisionMode.value
      ? activeDivision.value?.entryType === 'doubles'
      : state.form.entryType === 'doubles',
  )
  const rankingEnabled = computed(() =>
    divisionMode.value
      ? state.divisionDrafts.some((draft) => draft.tournamentType === 1 || draft.tournamentType === 2)
      : state.form.tournamentType === 1 || state.form.tournamentType === 2,
  )
  const rankingCustomSummary = computed(() => summarizePriorities(state.form.rankingPriorities))
  const badmintonRankingOptions = computed(() =>
    getRankingTemplateOptions(
      isRelayTemplate.value
        ? RELAY_RANKING_MODE
        : (isIndividual.value ? STANDARD_RANKING_MODE : TEAM_RANKING_MODE),
      0,
      rankingCustomSummary.value,
    ),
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

  function setEntryType(type) {
    const normalized = type === 'doubles' ? 'doubles' : 'singles'
    if (divisionMode.value && activeDivision.value) {
      activeDivision.value.entryType = normalized
    } else {
      state.form.entryType = normalized
    }
  }

  function allMatchRules() {
    return [state.form.rule, state.form.groupRule, state.form.knockoutRule]
  }

  function ruleByKey(ruleKey = 'rule') {
    return state.form[ruleKey] || state.form.rule
  }

  function setParticipantType(type) {
    state.form.participantType = type
    if (type === 1) {
      state.form.teamMatchTemplate = 1
      state.divisionsEnabled = false
    }
    syncRankingTemplateForMode(true)
  }

  function setTeamMatchTemplate(template) {
    if (template !== 1 && template !== 2 && template !== 3) {
      return fail('该模板尚未开放')
    }
    state.form.teamMatchTemplate = template
    if (template === 2) {
      allMatchRules().forEach((rule) => {
        rule.bestOf = 1
        rule.gamesToWin = 1
        rule.enableDeuce = false
        rule.capPoint = Math.min(99, rule.pointsToWin + 1)
      })
    } else {
      allMatchRules().forEach((rule) => {
        rule.bestOf = 3
        rule.gamesToWin = 2
        rule.enableDeuce = true
        rule.capPoint = Math.max(rule.pointsToWin + 1, 30)
      })
    }
    if (template !== 3) {
      // 切换离开自定义模板时重置
      state.customItemCount = 3
      state.customItemTypes = ['S', 'D', 'S']
    }
    syncRankingTemplateForMode(true)
    return { ok: true }
  }

  function setTournamentType(type) {
    state.form.tournamentType = type
    if (type === 2) {
      state.form.roundRobinRounds = 1
      state.form.thirdPlaceEnabled = false
    }
  }

  function setKnockoutSlots(slots) {
    state.form.knockoutSlots = slots
  }

  function setQualifiersPerGroup(value) {
    state.form.qualifiersPerGroup = Math.max(1, Math.min(2, Number(value) || 1))
  }

  function changeRelayMemberCount(delta) {
    state.form.relayMemberCount = Math.max(
      3,
      Math.min(12, state.form.relayMemberCount + delta),
    )
  }

  function setRelayMemberCount(value) {
    state.form.relayMemberCount = Math.max(3, Math.min(12, Number(value) || 6))
  }

  function setBestOf(ruleKey, bestOf) {
    const rule = ruleByKey(ruleKey)
    rule.bestOf = bestOf
    rule.gamesToWin = Math.floor(bestOf / 2) + 1
  }

  function setPointsToWin(ruleKey, value) {
    const rule = ruleByKey(ruleKey)
    const next = Math.max(1, Math.min(99, Number(value) || 1))
    rule.pointsToWin = next
    if (isRelayTemplate.value) {
      rule.capPoint = Math.min(99, next + 1)
      return
    }
    if (rule.capPoint <= next) rule.capPoint = Math.min(99, next + 1)
  }

  function changePointsToWin(ruleKey, delta) {
    const rule = ruleByKey(ruleKey)
    setPointsToWin(ruleKey, rule.pointsToWin + delta)
  }

  function setCapPoint(ruleKey, value) {
    const rule = ruleByKey(ruleKey)
    const min = rule.pointsToWin + 1
    rule.capPoint = Math.max(min, Math.min(99, Number(value) || min))
  }

  function changeCapPoint(ruleKey, delta) {
    const rule = ruleByKey(ruleKey)
    setCapPoint(ruleKey, rule.capPoint + delta)
  }

  function setThirdPlaceEnabled(enabled) {
    if (enabled && state.form.tournamentType === 2) {
      state.form.thirdPlaceEnabled = false
      return fail('循环赛不支持季军赛')
    }
    state.form.thirdPlaceEnabled = enabled
    return { ok: true }
  }

  function setDivisionsEnabled(enabled) {
    if (!isIndividual.value) return
    if (state.divisionsEnabled === enabled) return
    state.divisionsEnabled = enabled
    if (state.divisionsEnabled && state.divisionDrafts.length === 0) {
      state.divisionDrafts.push(createDivisionDraft())
      state.divisionDrafts.push(createDivisionDraft())
      state.activeDivisionId = state.divisionDrafts[0].id
    }
  }

  function toggleDivisionsEnabled() {
    setDivisionsEnabled(!state.divisionsEnabled)
  }

  function selectDivision(division) {
    if (division) state.activeDivisionId = division.id
  }

  function addDivision() {
    if (state.divisionDrafts.length >= 16) {
      return fail('组别数量最多为16')
    }
    const draft = createDivisionDraft()
    state.divisionDrafts.push(draft)
    state.activeDivisionId = draft.id
    return { ok: true, division: draft }
  }

  function requestRemoveDivision(index) {
    const target = state.divisionDrafts[index]
    if (!target) return false
    const divisionName = target.name?.trim() || `组别${index + 1}`
    state.pendingDecision = {
      type: 'remove-division',
      index,
      message: `确定要删除“${divisionName}”吗？`,
    }
    return true
  }

  function applyRemoveDivision(index) {
    const target = state.divisionDrafts[index]
    if (!target) return false
    state.divisionDrafts.splice(index, 1)
    if (state.activeDivisionId === target.id) {
      const fallback =
        state.divisionDrafts[Math.max(0, index - 1)] || state.divisionDrafts[0]
      state.activeDivisionId = fallback ? fallback.id : 0
    }
    return true
  }

  function confirmPendingDecision() {
    const decision = state.pendingDecision
    if (!decision) return false
    state.pendingDecision = null
    if (decision.type === 'remove-division') {
      return applyRemoveDivision(decision.index)
    }
    return false
  }

  function cancelPendingDecision() {
    state.pendingDecision = null
  }

  function setDivisionTournamentType(type) {
    const division = activeDivision.value
    if (!division) return
    division.tournamentType = type
    if (type === 2) {
      division.roundRobinRounds = 1
      division.thirdPlaceEnabled = false
    }
  }

  function setDivisionThirdPlaceEnabled(enabled) {
    const division = activeDivision.value
    if (!division) return { ok: false, error: '' }
    if (enabled && division.tournamentType === 2) {
      return fail('循环赛不支持季军赛')
    }
    division.thirdPlaceEnabled = enabled
    return { ok: true }
  }

  function setDivisionQualifiersPerGroup(value) {
    const division = activeDivision.value
    if (!division) return
    division.qualifiersPerGroup = Math.max(1, Math.min(2, Number(value) || 2))
  }

  /** 取当前组别指定阶段的规则对象（stage: 'rule' 小组赛/默认，'knockoutRule' 淘汰赛） */
  function divisionStageRule(stage) {
    const division = activeDivision.value
    if (!division) return null
    return (stage === 'knockoutRule' ? division.knockoutRule : division.rule) || division.rule
  }

  function setDivisionBestOf(stage, bestOf) {
    const rule = divisionStageRule(stage)
    if (!rule) return
    rule.bestOf = bestOf
    rule.gamesToWin = Math.floor(bestOf / 2) + 1
  }

  function setDivisionPointsToWin(stage, value) {
    const rule = divisionStageRule(stage)
    if (!rule) return
    const next = Math.max(1, Math.min(99, Number(value) || 1))
    rule.pointsToWin = next
    if (rule.capPoint <= next) rule.capPoint = Math.min(99, next + 1)
  }

  function changeDivisionPointsToWin(stage, delta) {
    const rule = divisionStageRule(stage)
    if (!rule) return
    setDivisionPointsToWin(stage, rule.pointsToWin + delta)
  }

  function setDivisionCapPoint(stage, value) {
    const rule = divisionStageRule(stage)
    if (!rule) return
    const min = rule.pointsToWin + 1
    rule.capPoint = Math.max(min, Math.min(99, Number(value) || min))
  }

  function changeDivisionCapPoint(stage, delta) {
    const rule = divisionStageRule(stage)
    if (!rule) return
    rule.capPoint = Math.max(rule.pointsToWin + 1, Math.min(99, rule.capPoint + delta))
  }

  function setCustomItemCount(count) {
    state.customItemCount = count
    const current = state.customItemTypes
    if (current.length < count) {
      // 新增槽位按绝对位置交替填充默认值：奇数位单打、偶数位双打
      state.customItemTypes = Array.from({ length: count }, (_, index) =>
        index < current.length ? current[index] : index % 2 === 0 ? 'S' : 'D',
      )
    } else {
      state.customItemTypes = current.slice(0, count)
    }
  }

  function setCustomItemType(index, value) {
    if (!CUSTOM_ITEM_TYPE_OPTIONS.some((option) => option.value === value)) return false
    const types = [...state.customItemTypes]
    types[index] = value
    state.customItemTypes = types
    return true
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

  function defaultRankingTemplateForMode() {
    if (isIndividual.value) return 'BWF_BADMINTON'
    if (isRelayTemplate.value) return 'BADMINTON_RELAY_COMMON_1'
    return 'BADMINTON_TEAM_COMMON_1'
  }

  function syncRankingTemplateForMode(forceDefault = false) {
    const options = badmintonRankingOptions.value || []
    if (
      forceDefault ||
      !options.some(
        (option) => option.value === state.form.rankingTemplate && !option.disabled,
      )
    ) {
      state.form.rankingTemplate = defaultRankingTemplateForMode()
      state.form.rankingBaseTemplate = state.form.rankingTemplate
      state.form.rankingPriorities = []
    }
  }

  function rankingModeForCurrentForm() {
    if (isIndividual.value) return STANDARD_RANKING_MODE
    return isRelayTemplate.value ? RELAY_RANKING_MODE : TEAM_RANKING_MODE
  }

  function defaultCustomBaseTemplateForMode() {
    return defaultBaseTemplateForRankingMode(rankingModeForCurrentForm(), 0)
  }

  function openCustomRanking() {
    const mode = rankingModeForCurrentForm()
    const baseTemplate =
      state.form.rankingTemplate === 'CUSTOM'
        ? state.form.rankingBaseTemplate || defaultCustomBaseTemplateForMode()
        : defaultCustomBaseTemplateForMode()
    uni.setStorageSync(rankingStorageKey(RANKING_CUSTOM_INPUT_PREFIX, CUSTOM_RANKING_KEY), {
      mode,
      baseTemplate,
      priorities: state.form.rankingTemplate === 'CUSTOM' ? state.form.rankingPriorities : [],
    })
    uni.navigateTo({
      url:
        '/pkg-create/custom-ranking?key=' +
        encodeURIComponent(CUSTOM_RANKING_KEY) +
        '&mode=' +
        encodeURIComponent(mode),
    })
  }

  function consumeCustomRankingResult() {
    const key = rankingStorageKey(RANKING_CUSTOM_RESULT_PREFIX, CUSTOM_RANKING_KEY)
    const result = uni.getStorageSync(key)
    if (!result || !Array.isArray(result.priorities) || !result.priorities.length) return
    uni.removeStorageSync(key)
    state.form.rankingTemplate = 'CUSTOM'
    state.form.rankingBaseTemplate =
      result.baseTemplate || defaultCustomBaseTemplateForMode()
    state.form.rankingPriorities = result.priorities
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
      state.teamDraft.members.push({ name: '' })
    }
    team.members.forEach((member, memberIndex) => {
      if (!state.teamDraft.members[memberIndex]) return
      state.teamDraft.members[memberIndex] = { name: member.name }
    })
  }

  function cancelTeamEdit() {
    state.teamDraft.editingIndex = -1
  }

  function resetDraft() {
    const fresh = createEmptyDraft()
    state.teamDraft.name = fresh.name
    state.teamDraft.captainIndex = fresh.captainIndex
    state.teamDraft.members.splice(0, state.teamDraft.members.length, ...fresh.members)
    state.teamDraft.pasteText = ''
  }

  function addDraftMember() {
    state.teamDraft.members.push({ name: '' })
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
    })
    state.teamDraft.captainIndex = 0
    return sampleNames
  }

  /**
   * 快速粘贴：整段名单解析为成员并整批替换草稿，第一名默认队长；
   * 人数/队长校验仍由 saveTeam→validateTeam 把关。
   */
  function applyQuickPaste() {
    const names = parseTeamPasteNames(state.teamDraft.pasteText)
    if (!names.length) {
      return fail('请先粘贴队员名单')
    }
    const tooLongIndex = names.findIndex((name) => name.length > MAX_MEMBER_NAME_LENGTH)
    if (tooLongIndex >= 0) {
      return fail('第 ' + (tooLongIndex + 1) + ' 名队员姓名过长')
    }
    state.teamDraft.members.splice(
      0,
      state.teamDraft.members.length,
      ...names.map((name) => ({ name })),
    )
    state.teamDraft.captainIndex = 0
    return { ok: true, count: names.length }
  }

  function setCaptain(index) {
    if (!state.teamDraft.members[index].name.trim()) {
      return fail('请先填写成员姓名')
    }
    state.teamDraft.captainIndex =
      state.teamDraft.captainIndex === index ? -1 : index
    return { ok: true }
  }

  function normalizeTeamDraft() {
    const draft = state.teamDraft
    const members = draft.members
      .map((member, index) => ({
        name: member.name.trim(),
        captain: draft.captainIndex === index,
      }))
      .filter((member) => member.name)
    return {
      id:
        draft.editingIndex >= 0
          ? state.form.teams[draft.editingIndex].id
          : 'badminton_team_' + state.seed++,
      name: draft.name.trim(),
      seed:
        draft.editingIndex >= 0
          ? (state.form.teams[draft.editingIndex].seed ?? null)
          : null,
      members,
    }
  }

  function validateTeam(team) {
    if (!team.name) return '请输入队伍名称'
    if (team.members.length < 2) return '每支队伍至少需要 2 名成员'
    if (
      isRelayTemplate.value &&
      team.members.length < state.form.relayMemberCount
    ) {
      return '接力赛每队报名不能少于 ' + state.form.relayMemberCount + ' 人'
    }
    if (isCustomTemplate.value && team.members.length < 3) {
      return '自定义多项团体赛每队至少需要 3 名成员'
    }
    if (team.members.filter((member) => member.captain).length !== 1) {
      return '请指定 1 名队长'
    }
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

  /** 组别某一阶段规则的合法性（与后端 applyRule 约束一致） */
  function checkDivisionRule(label, stageName, rule) {
    if (!rule) return ''
    if (![1, 3, 5].includes(Number(rule.bestOf))) {
      return label + ' ' + stageName + '规则的总局数必须为 1、3 或 5'
    }
    const points = Number(rule.pointsToWin)
    if (!Number.isInteger(points) || points < 1 || points > 99) {
      return label + ' ' + stageName + '规则的每局分必须是 1 到 99 之间的整数'
    }
    if (rule.enableDeuce) {
      const cap = Number(rule.capPoint)
      if (!Number.isInteger(cap) || cap <= points || cap > 99) {
        return label + ' ' + stageName + '规则的封顶分需大于每局分且不超过 99'
      }
    }
    return ''
  }

  function validateDivisions() {
    if (state.divisionDrafts.length < 2) return '多组别模式至少需要 2 个组别'
    if (state.divisionDrafts.length > 16) return '组别数量最多为16'
    const names = new Set()
    for (let i = 0; i < state.divisionDrafts.length; i++) {
      const division = state.divisionDrafts[i]
      const label = division.name.trim() || '组别' + (i + 1)
      if (!division.name.trim()) return '请为' + label + '填写名称'
      if (names.has(division.name.trim())) return '组别名称重复：' + division.name.trim()
      names.add(division.name.trim())
      const parsedDivisionPlayers = parsePlayerEntries(
        division.playersText,
        division.entryType === 'doubles' ? 2 : 1,
      )
      if (parsedDivisionPlayers.error) return label + ' ' + parsedDivisionPlayers.error
      const divisionPlayers = parsedDivisionPlayers.entries
      if (divisionPlayers.length < 2) return label + ' 至少需要2个参赛方'
      if (division.tournamentType === 1 && division.knockoutSlots > divisionPlayers.length) {
        return label + ' 淘汰名额不能超过参赛数量'
      }
      if (division.thirdPlaceEnabled) {
        const thirdPlaceCount =
          division.tournamentType === 1 ? division.knockoutSlots : divisionPlayers.length
        if (thirdPlaceCount < 4) return label + ' 开启季军赛需要至少 4 个参赛单位'
      }
      if (division.tournamentType === 1) {
        const knockoutRuleError = checkDivisionRule(label, '淘汰赛', division.knockoutRule)
        if (knockoutRuleError) return knockoutRuleError
      }
    }
    return ''
  }

  function buildDivisionsPayload() {
    const sharedRankingTemplate =
      state.form.rankingTemplate === 'CUSTOM'
        ? state.form.rankingBaseTemplate
        : state.form.rankingTemplate
    return {
      sportType: 0,
      participantType: 0,
      teamMatchTemplate: 0,
      name: state.form.name.trim(),
      location: state.form.location.trim() || undefined,
      refereePassword: state.form.refereePassword.trim() || undefined,
      adminRefereePassword: state.form.adminRefereePassword.trim() || undefined,
      divisions: state.divisionDrafts.map((division) => {
        const usesRanking =
          division.tournamentType === 1 || division.tournamentType === 2
        return {
          name: division.name.trim(),
          tournamentType: division.tournamentType,
          knockoutSlots:
            division.tournamentType === 1 ? division.knockoutSlots : undefined,
          qualifiersPerGroup:
            division.tournamentType === 1 ? division.qualifiersPerGroup : undefined,
          roundRobinRounds:
            division.tournamentType === 2 ? division.roundRobinRounds : undefined,
          thirdPlaceEnabled:
            division.tournamentType !== 2 && division.thirdPlaceEnabled,
          rule: divisionRulePayload(division.rule),
          // 小组+淘汰的组别支持「淘汰阶段单独规则」
          roundRuleEnabled: division.tournamentType === 1,
          roundRules:
            division.tournamentType === 1 ? buildDivisionRoundRules(division) : undefined,
          rankingTemplate: usesRanking ? sharedRankingTemplate : undefined,
          rankingPriorities:
            usesRanking && state.form.rankingTemplate === 'CUSTOM'
              ? state.form.rankingPriorities
              : undefined,
          playerCount: division.entryType === 'doubles' ? 2 : undefined,
          players: parsePlayerEntries(
            division.playersText,
            division.entryType === 'doubles' ? 2 : 1,
          ).entries,
        }
      }),
    }
  }

  function badmintonRulePayload(rule) {
    return {
      bestOf: isRelayTemplate.value ? 1 : rule.bestOf,
      gamesToWin: isRelayTemplate.value ? 1 : rule.gamesToWin,
      pointsToWin: rule.pointsToWin,
      enableDeuce: isRelayTemplate.value ? false : rule.enableDeuce,
      capPoint: isRelayTemplate.value ? state.form.relayMemberCount : rule.capPoint,
    }
  }

  function buildBadmintonRoundRules() {
    const knockoutRounds = Math.max(
      1,
      Math.round(Math.log2(Number(state.form.knockoutSlots || 2))),
    )
    return [
      { stageType: 0, roundNum: 0, rule: badmintonRulePayload(state.form.groupRule) },
      ...Array.from({ length: knockoutRounds }, (_, index) => ({
        stageType: 1,
        roundNum: index + 1,
        rule: badmintonRulePayload(state.form.knockoutRule),
      })),
    ]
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

    let players = []
    let teams = []
    if (divisionMode.value) {
      const divisionError = validateDivisions()
      if (divisionError) return fail(divisionError)
    } else if (isIndividual.value) {
      if (!state.form.players.trim()) {
        return fail('请输入参赛选手')
      }
      const parsedPlayers = parsePlayerEntries(
        state.form.players,
        state.form.entryType === 'doubles' ? 2 : 1,
      )
      if (parsedPlayers.error) return fail(parsedPlayers.error)
      players = parsedPlayers.entries
      if (players.length < 2) {
        return fail(
          activeEntryDoubles.value ? '至少需要2组参赛组合' : '至少需要2名选手',
        )
      }
    } else {
      teams = state.form.teams
      if (teams.length < 2) return fail('至少需要 2 支队伍')
      if (
        isRelayTemplate.value &&
        teams.some((team) => team.members.length < state.form.relayMemberCount)
      ) {
        return fail('接力赛每队报名不能少于 ' + state.form.relayMemberCount + ' 人')
      }
      const seenSeeds = new Set()
      for (const team of teams) {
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
    }

    if (!divisionMode.value) {
      const count = isIndividual.value ? players.length : teams.length
      if (state.form.tournamentType === 1 && state.form.knockoutSlots > count) {
        return fail('淘汰名额不能超过参赛数量')
      }
      if (state.form.tournamentType === 2 && count < 2) {
        return fail('循环赛至少需要 2 个参赛单位')
      }
      if (state.form.thirdPlaceEnabled) {
        const thirdPlaceCount =
          state.form.tournamentType === 1 ? state.form.knockoutSlots : count
        if (thirdPlaceCount < 4) {
          return fail(
            `季军赛需要至少 4 个淘汰阶段参赛单位，当前只有 ${thirdPlaceCount} ${
              isIndividual.value ? '人' : '队'
            }。`,
          )
        }
      }
    }

    state.submitting = true
    try {
      await requireProfile()
      const baseRule =
        state.form.tournamentType === 1
          ? badmintonRulePayload(state.form.groupRule)
          : badmintonRulePayload(state.form.rule)
      const knockoutRule =
        state.form.tournamentType === 1
          ? badmintonRulePayload(state.form.knockoutRule)
          : badmintonRulePayload(state.form.rule)
      const payload = divisionMode.value
        ? buildDivisionsPayload()
        : {
            sportType: 0,
            participantType: state.form.participantType,
            teamMatchTemplate: isIndividual.value ? 0 : state.form.teamMatchTemplate,
            customItems:
              isIndividual.value || state.form.teamMatchTemplate !== 3
                ? undefined
                : state.customItemTypes.map((type, index) => ({
                    displayOrder: index + 1,
                    itemType: type,
                  })),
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
              state.form.tournamentType === 1 ? buildBadmintonRoundRules() : undefined,
            ...(isIndividual.value
              ? {
                  players,
                  playerCount: state.form.entryType === 'doubles' ? 2 : undefined,
                }
              : {
                  teams: teams.map((team) => ({
                    name: team.name,
                    seed: normalizedTeamSeed(team),
                    members: team.members.map((member) => ({
                      name: member.name,
                      captain: member.captain,
                    })),
                  })),
                }),
            rule: baseRule,
            thirdPlaceRule: state.form.thirdPlaceEnabled ? knockoutRule : undefined,
            refereePassword: state.form.refereePassword.trim() || undefined,
            adminRefereePassword: state.form.adminRefereePassword.trim() || undefined,
          }
      const res = await request('/api/v1/tournaments', {
        method: 'POST',
        data: payload,
      })
      resetForm()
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

  function resetForm() {
    const form = state.form
    form.name = ''
    form.location = ''
    form.players = ''
    form.participantType = 0
    form.teamMatchTemplate = 1
    form.relayMemberCount = 6
    form.teams = []
    form.tournamentType = 0
    form.knockoutSlots = 8
    form.qualifiersPerGroup = 2
    form.roundRobinRounds = 1
    form.rankingTemplate = 'BWF_BADMINTON'
    form.rankingBaseTemplate = 'BADMINTON_COMMON_1'
    form.rankingPriorities = []
    form.thirdPlaceEnabled = false
    allMatchRules().forEach(resetRule)
    form.refereePassword = ''
    form.adminRefereePassword = ''
    state.divisionsEnabled = false
    state.divisionDrafts.splice(0, state.divisionDrafts.length)
    state.activeDivisionId = 0
    state.customItemCount = 3
    state.customItemTypes = ['S', 'D', 'S']
    state.teamDraft.editingIndex = -1
    resetDraft()
    state.formError = ''
    state.pendingDecision = null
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
    isIndividual,
    isRelayTemplate,
    isCustomTemplate,
    divisionMode,
    activeDivision,
    activeEntryDoubles,
    rankingEnabled,
    badmintonRankingOptions,
    actions: {
      goBack,
      setEntryType,
      setParticipantType,
      setTeamMatchTemplate,
      setTournamentType,
      setKnockoutSlots,
      setQualifiersPerGroup,
      changeRelayMemberCount,
      setRelayMemberCount,
      setBestOf,
      setPointsToWin,
      changePointsToWin,
      setCapPoint,
      changeCapPoint,
      setThirdPlaceEnabled,
      setDivisionsEnabled,
      toggleDivisionsEnabled,
      selectDivision,
      addDivision,
      requestRemoveDivision,
      confirmPendingDecision,
      cancelPendingDecision,
      setDivisionTournamentType,
      setDivisionThirdPlaceEnabled,
      setDivisionQualifiersPerGroup,
      setDivisionBestOf,
      setDivisionPointsToWin,
      changeDivisionPointsToWin,
      setDivisionCapPoint,
      changeDivisionCapPoint,
      setCustomItemCount,
      setCustomItemType,
      selectRankingTemplate,
      openCustomRanking,
      consumeCustomRankingResult,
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
      resetForm,
    },
    onShow,
  }
}
