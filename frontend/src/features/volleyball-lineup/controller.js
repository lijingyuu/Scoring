import { computed, getCurrentInstance, getCurrentScope, onScopeDispose, ref, watch } from 'vue'
import { onBackPress, onLoad, onUnload } from '@dcloudio/uni-app'
import { onUnmounted } from 'vue'
import { ensureAuth, guardProfileBeforeAction } from '@/store/auth'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { request } from '@/utils/request'
import { requireMatchOperator } from '@/utils/match-guard'
import { useActionLock } from '@/utils/interaction-guard'
import { useLockGuard } from '@/composables/use-lock-guard'
import {
  acquireMatchLockWithRetry,
  createMatchLockToken,
  loadMatchLockToken,
  matchLockHeader,
  releaseMatchLock,
  saveMatchLockToken,
  startMatchLockHeartbeat,
} from '@/utils/match-lock'
import {
  buildScoreboardUrl,
  cloneCourt,
  cloneLiberoSetup,
  createEmptyLiberoRuntime,
  createEmptyLiberoSetup,
  createEmptyMatchState,
  formatTeamName,
  loadMatchState,
  normalizeParticipantSide,
  normalizeMatchState,
  normalizeTeam,
  saveMatchState,
  shouldPersistLineupDraft,
  swapMatchStateSides,
} from '@/pages/volleyball/match-state'
import { sortVolleyballMembers } from '@/utils/volleyball-team'
import {
  buildRecoveredCacheFromRecord,
  computeRecoveredGameNo,
  getMaxRecoveredEventSeq,
  hasSavedProgress,
  hasCompleteLineupConfig,
  shouldAutoResumeScoreboard,
  shouldSeedEntryDraftFromRemoteConfig,
  shouldUseLocalRecoveryCache,
} from '@/pages/volleyball/score-recovery'

const SLOT_OPPOSITE_MAP = {
  0: 5,
  1: 4,
  2: 3,
  3: 2,
  4: 1,
  5: 0,
}
const COUNTERCLOCKWISE_ROTATION_TARGETS = [3, 0, 1, 4, 5, 2]
const CLOCKWISE_ROTATION_TARGETS = [1, 2, 5, 0, 3, 4]

/**
 * 排球轮次填写无头控制器（pages/volleyball/lineup）。
 *
 * 负责：路由参数、比赛/阵容加载与恢复、阵容校验、轮次/自由人/队长规则、
 * 裁判验证与比赛信息提交、报名单接口提交、执裁锁与跳转。
 *
 * 不持有视觉/布局/弹窗开关状态；`setupPage` 与 `editorMode` 是业务步骤，
 * `pendingMiddlePairIndexes` / `activeLiberoKey` 是自由人绑定草稿。
 */
export function useVolleyballLineupController() {
  const loading = ref(true)
  const isError = ref(false)
  const errorText = ref('加载失败')
  const tournamentId = ref('')
  const matchId = ref('')
  const info = ref({})
  const tournamentInfo = ref({})
  const leftTeam = ref({ name: '主队', members: [] })
  const rightTeam = ref({ name: '客队', members: [] })
  const currentGameNo = ref(1)
  const draftLeftCourt = ref(Array(6).fill(''))
  const draftRightCourt = ref(Array(6).fill(''))
  const draftLeftLiberoSetup = ref(createEmptyLiberoSetup())
  const draftRightLiberoSetup = ref(createEmptyLiberoSetup())
  const draftServeSide = ref('left')
  const draftActive = ref({ side: 'left', index: 0 })
  const setupPage = ref('main')
  const editorMode = ref('idle')
  const pendingMiddlePairIndexes = ref([])
  const activeLiberoKey = ref('libero1Id')
  const pageQuery = ref({})
  const displaySideSwapped = ref(false)
  const screenLeftParticipantSide = ref('left')
  const reportMetaDraft = ref({
    matchTimeText: '',
    chiefRefereeName: '',
    assistantRefereeName: '',
  })
  const refereeAuthLoading = ref(false)
  const pendingDecision = ref('')
  const draftPersistenceReady = ref(false)
  const sessionLockToken = ref('')
  const isReadOnly = ref(false)
  const resumeNoticeShown = ref(false)
  const lockDenied = ref(false)
  const lockDeniedMessage = ref('')
  const preventAutoResume = ref(false)
  const forceServerRecovery = ref(false)
  const lockSessionContinued = ref(false)
  let stopHeartbeat = null
  let releaseLockPromise = null
  let transferringMatchLock = false
  const { locked: confirmLineupLocked, run: runConfirmLineup } = useActionLock()

  const leftTeamName = computed(() => formatTeamName(leftTeam.value.name))
  const rightTeamName = computed(() => formatTeamName(rightTeam.value.name))
  const currentEditorTeam = computed(() => {
    const actualSide = toActualSide(setupPage.value)
    return actualSide === 'right' ? rightTeam.value : leftTeam.value
  })
  const currentEditorCourt = computed(() => {
    const actualSide = toActualSide(setupPage.value)
    return actualSide === 'right' ? draftRightCourt.value : draftLeftCourt.value
  })
  const currentEditorLiberoSetup = computed(() => {
    const actualSide = toActualSide(setupPage.value)
    return actualSide === 'right'
      ? draftRightLiberoSetup.value
      : draftLeftLiberoSetup.value
  })
  const currentEditorBenchMembers = computed(() => {
    const onCourt = new Set(currentEditorCourt.value.filter(Boolean))
    return sortVolleyballMembers(
      (currentEditorTeam.value.members || []).filter(
        (member) => !onCourt.has(member.id),
      ),
    )
  })
  const isSelectingMiddlePair = computed(() => editorMode.value === 'selectPair')
  const currentResolvedMiddlePairIndexes = computed(
    () => cloneLiberoSetup(currentEditorLiberoSetup.value).pairIndexes,
  )
  const hasCurrentEditorLiberoSetup = computed(
    () => currentResolvedMiddlePairIndexes.value.length === 2,
  )
  const isLiberoBindingPanelActive = computed(() => (
    setupPage.value !== 'main'
    && !isSelectingMiddlePair.value
    && hasCurrentEditorLiberoSetup.value
  ))
  const canEditCurrentLineup = computed(
    () => !isReadOnly.value && setupPage.value !== 'main' && editorMode.value === 'idle',
  )
  const canPickRosterMember = computed(
    () => !isReadOnly.value && setupPage.value !== 'main' && !isSelectingMiddlePair.value,
  )
  const canRotateCurrentLineup = computed(
    () => !isReadOnly.value && setupPage.value !== 'main' && !isSelectingMiddlePair.value,
  )
  const canSwapStartingSides = computed(() => {
    const bestOf = Number(info.value.bestOf || 3)
    return currentGameNo.value === 1 || currentGameNo.value === bestOf
  })
  const shouldCollectReportMeta = computed(() => currentGameNo.value === 1)
  const canEditReportMeta = computed(
    () => !isReadOnly.value
      && !!tournamentInfo.value?.canOperateMatches
      && !tournamentInfo.value?.archived,
  )
  const currentEditorRosterMembers = computed(() => (
    isLiberoBindingPanelActive.value
      ? currentEditorBenchMembers.value
      : sortVolleyballMembers(currentEditorTeam.value.members || [])
  ))
  const currentEditorMiddleBlockers = computed(() => {
    if (currentResolvedMiddlePairIndexes.value.length !== 2) return []
    return currentResolvedMiddlePairIndexes.value
      .map((slotIndex) => {
        const memberId = currentEditorCourt.value[slotIndex] || ''
        const member = memberById(setupPage.value, memberId)
        return {
          slotIndex,
          memberId,
          name: member?.name || '',
          jerseyNumber: Number(member?.jerseyNumber || 0),
        }
      })
      .sort((a, b) => a.jerseyNumber - b.jerseyNumber)
      .map((item, index) => ({
        ...item,
        orderNo: index + 1,
        liberoKey: index === 0 ? 'libero1Id' : 'libero2Id',
      }))
  })

  watch(
    reportMetaDraft,
    () => {
      syncDraftToCache()
    },
    { deep: true },
  )

  function stopMatchLockHeartbeat() {
    if (!stopHeartbeat) return
    stopHeartbeat()
    stopHeartbeat = null
  }

  const lockGuard = useLockGuard({
    getMatchId: () => matchId.value,
    acquire: () => acquireMatchLockWithRetry(matchId.value, sessionLockToken.value),
    onRetrySuccess: async (result) => {
      // 重抢成功必须全量重拉：绝不带遮罩期间的旧状态继续保存名单
      beginLockSession(result)
      loading.value = true
      isError.value = false
      await loadMatch()
    },
    onBack: () => handlePageBack(),
    getLockToken: () => sessionLockToken.value,
  })

  function enterReadOnly() {
    stopMatchLockHeartbeat()
    if (isReadOnly.value) return
    isReadOnly.value = true
    void lockGuard.showLost()
  }

  function denyMatchEntry(message) {
    stopMatchLockHeartbeat()
    isReadOnly.value = true
    lockDenied.value = true
    lockDeniedMessage.value = message
    loading.value = false
    lockGuard.showDenied(message)
  }

  function beginLockSession(result) {
    lockSessionContinued.value = result?.sameSession === true && !forceServerRecovery.value
    isReadOnly.value = false
    lockDenied.value = false
    lockDeniedMessage.value = ''
    saveMatchLockToken(matchId.value, sessionLockToken.value)
    stopMatchLockHeartbeat()
    stopHeartbeat = startMatchLockHeartbeat(matchId.value, sessionLockToken.value, () => {
      enterReadOnly()
    })
  }

  async function setupMatchLock() {
    sessionLockToken.value = pageQuery.value.lockToken
      || loadMatchLockToken(matchId.value)
      || createMatchLockToken()
    releaseLockPromise = null
    lockDenied.value = false
    lockDeniedMessage.value = ''
    try {
      const result = await lockGuard.acquireGuarded(
        () => acquireMatchLockWithRetry(matchId.value, sessionLockToken.value),
      )
      if (result?.canceled === true) {
        denyMatchEntry('已取消顶替，当前账号另一台设备正在执裁。')
        return false
      }
      if (result?.success === true) {
        beginLockSession(result)
        return true
      }
      denyMatchEntry('当前比赛正由其他设备执裁，请稍后再试。')
      return false
    } catch (_) {
      denyMatchEntry('暂时无法取得执裁权，请稍后再试。')
      return false
    }
  }

  function matchLockRequestOptions(extra = {}) {
    return {
      ...extra,
      header: {
        ...(extra.header || {}),
        ...matchLockHeader(sessionLockToken.value),
      },
    }
  }

  /**
   * 进入已保存进度：只标记语义状态 `pendingDecision='continue-progress'`，
   * 由视图决定何时确认；加载流程本身不阻塞（旧实现会等一个无法取消的 modal）。
   */
  function showContinueNotice() {
    pendingDecision.value = 'continue-progress'
    return Promise.resolve(true)
  }

  function confirmContinueDecision() {
    if (pendingDecision.value !== 'continue-progress') return false
    pendingDecision.value = ''
    return true
  }

  function cancelDecision() {
    if (!pendingDecision.value) return false
    pendingDecision.value = ''
    return true
  }

  function toActualSide(side) {
    return side === 'right' ? 'right' : 'left'
  }

  function getParticipantSideByScreenSide(side) {
    const normalizedSide = side === 'right' ? 'right' : 'left'
    if (screenLeftParticipantSide.value === 'right') {
      return normalizedSide === 'right' ? 'left' : 'right'
    }
    return normalizedSide
  }

  function getScreenSideByParticipantSide(side) {
    const normalizedSide = normalizeParticipantSide(side)
    if (screenLeftParticipantSide.value === 'right') {
      return normalizedSide === 'right' ? 'left' : 'right'
    }
    return normalizedSide
  }

  function toParticipantLineupState(state) {
    const normalized = normalizeMatchState(state)
    if (normalizeParticipantSide(normalized.screenLeftParticipantSide) === 'left') {
      return normalized
    }
    return swapMatchStateSides({
      ...normalized,
      screenLeftParticipantSide: 'right',
    })
  }

  function formatNowText() {
    const now = new Date()
    const pad = (value) => String(value).padStart(2, '0')
    return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())} ${pad(now.getHours())}:${pad(now.getMinutes())}`
  }

  function normalizeReportMeta(meta) {
    return {
      matchTimeText: meta?.matchTimeText || '',
      chiefRefereeName: meta?.chiefRefereeName || '',
      assistantRefereeName: meta?.assistantRefereeName || '',
    }
  }

  function ensureReportMetaDraft(base = {}) {
    const normalized = normalizeReportMeta(base)
    if (!normalized.matchTimeText) {
      normalized.matchTimeText = formatNowText()
    }
    reportMetaDraft.value = normalized
  }

  function syncDraftToCache() {
    if (!draftPersistenceReady.value) return
    const baseState = buildBaseState()
    // 比赛进行中（恢复态）禁止草稿持久化覆盖缓存。
    if (!shouldPersistLineupDraft(baseState)) return
    persistCurrentLineupDraft(buildCurrentLineupState(baseState))
  }

  function memberMap(side) {
    const actualSide = toActualSide(side)
    const team = actualSide === 'right' ? rightTeam.value : leftTeam.value
    const map = new Map()
    for (const member of team.members || []) {
      map.set(member.id, member)
    }
    return map
  }

  function memberById(side, memberId) {
    if (!memberId) return null
    return memberMap(side).get(memberId) || null
  }

  function teamDraftCount(side) {
    const actualSide = toActualSide(side)
    const draft = actualSide === 'right' ? draftRightCourt.value : draftLeftCourt.value
    return draft.filter(Boolean).length
  }

  function teamDraftComplete(side) {
    return teamDraftCount(side) === 6
  }

  function draftContains(side, memberId) {
    const actualSide = toActualSide(side)
    const draft = actualSide === 'right' ? draftRightCourt.value : draftLeftCourt.value
    return draft.includes(memberId)
  }

  function getLiberoSetup(side) {
    const actualSide = toActualSide(side)
    return actualSide === 'right' ? draftRightLiberoSetup.value : draftLeftLiberoSetup.value
  }

  function setLiberoSetup(side, setup) {
    const normalized = cloneLiberoSetup(setup)
    const actualSide = toActualSide(side)
    if (actualSide === 'right') {
      draftRightLiberoSetup.value = normalized
    } else {
      draftLeftLiberoSetup.value = normalized
    }
  }

  function clearLiberoSetup(side) {
    setLiberoSetup(side, createEmptyLiberoSetup())
  }

  function normalizePairIndexes(pairIndexes) {
    if (!Array.isArray(pairIndexes) || !pairIndexes.length) return []
    const anchor = Number(pairIndexes[0])
    if (!Number.isInteger(anchor) || SLOT_OPPOSITE_MAP[anchor] === undefined) {
      return []
    }
    return [anchor, SLOT_OPPOSITE_MAP[anchor]]
  }

  function samePair(left, right) {
    return JSON.stringify(normalizePairIndexes(left)) === JSON.stringify(normalizePairIndexes(right))
  }

  function sanitizeLiberoSetup(side, rosterMembers = null) {
    if (!teamDraftComplete(side)) {
      clearLiberoSetup(side)
      return
    }
    const actualSide = toActualSide(side)
    const draft = actualSide === 'right' ? draftRightCourt.value : draftLeftCourt.value
    const onCourt = new Set(draft.filter(Boolean))
    const members = Array.isArray(rosterMembers)
      ? rosterMembers
      : actualSide === 'right'
        ? rightTeam.value.members || []
        : leftTeam.value.members || []
    const memberIds = new Set(members.map((member) => member.id))
    const normalized = cloneLiberoSetup(getLiberoSetup(side))
    normalized.pairIndexes = normalizePairIndexes(normalized.pairIndexes)
    if (normalized.pairIndexes.length !== 2) {
      normalized.libero1Id = ''
      normalized.libero2Id = ''
      setLiberoSetup(side, normalized)
      return
    }
    if (normalized.libero1Id && (!memberIds.has(normalized.libero1Id) || onCourt.has(normalized.libero1Id))) {
      normalized.libero1Id = ''
    }
    if (normalized.libero2Id && (!memberIds.has(normalized.libero2Id) || onCourt.has(normalized.libero2Id))) {
      normalized.libero2Id = ''
    }
    setLiberoSetup(side, normalized)
  }

  function currentEditorLiberoValue(key) {
    return currentEditorLiberoSetup.value?.[key] || ''
  }

  function activeLiberoKeyExists() {
    return currentEditorMiddleBlockers.value.some((item) => item.liberoKey === activeLiberoKey.value)
  }

  function ensureActiveLiberoKey() {
    if (activeLiberoKeyExists()) return
    activeLiberoKey.value = currentEditorMiddleBlockers.value[0]?.liberoKey || 'libero1Id'
  }

  function activateDraftSlot(side, index) {
    draftActive.value = { side, index }
  }

  function setDraftServeSide(side) {
    if (isReadOnly.value) return false
    draftServeSide.value = toActualSide(side)
    return true
  }

  function openLineupEditor(side) {
    if (isReadOnly.value) return false
    const actualSide = toActualSide(side)
    const draft = actualSide === 'right' ? draftRightCourt.value : draftLeftCourt.value
    const firstEmptyIndex = draft.findIndex((item) => !item)
    draftActive.value = {
      side,
      index: firstEmptyIndex >= 0 ? firstEmptyIndex : 0,
    }
    setupPage.value = side
    sanitizeLiberoSetup(side)
    pendingMiddlePairIndexes.value = []
    editorMode.value = getLiberoSetup(side).pairIndexes.length === 2 ? 'bind' : 'idle'
    activeLiberoKey.value = 'libero1Id'
    ensureActiveLiberoKey()
    return true
  }

  function backToSetupHome() {
    if (confirmLineupLocked.value) return false
    setupPage.value = 'main'
    editorMode.value = 'idle'
    pendingMiddlePairIndexes.value = []
    activeLiberoKey.value = 'libero1Id'
    return true
  }

  function handlePageBack() {
    if (confirmLineupLocked.value) return false
    navigateBackOrHome()
    return true
  }

  function rotationTargetIndexes(direction) {
    return direction === 'clockwise' ? CLOCKWISE_ROTATION_TARGETS : COUNTERCLOCKWISE_ROTATION_TARGETS
  }

  function rotateCourtDraft(court, direction) {
    const source = cloneCourt(court)
    const targetIndexes = rotationTargetIndexes(direction)
    const rotated = Array(6).fill('')
    source.forEach((memberId, index) => {
      rotated[targetIndexes[index]] = memberId
    })
    return rotated
  }

  function rotatePairIndexes(pairIndexes, direction, court = null, rotatedCourt = null) {
    const normalized = normalizePairIndexes(pairIndexes)
    if (normalized.length !== 2) return []
    if (Array.isArray(court) && Array.isArray(rotatedCourt)) {
      const member0 = court[normalized[0]]
      const member1 = court[normalized[1]]
      if (member0 && member1) {
        const idx0 = rotatedCourt.indexOf(member0)
        const idx1 = rotatedCourt.indexOf(member1)
        if (idx0 >= 0 && idx1 >= 0) {
          return normalizePairIndexes([idx0, idx1])
        }
      }
    }
    const targetIndexes = rotationTargetIndexes(direction)
    return normalizePairIndexes(normalized.map((index) => targetIndexes[index]))
  }

  function rotateCurrentEditorCourt(direction) {
    if (isReadOnly.value || !canRotateCurrentLineup.value) return false
    const side = setupPage.value
    const actualSide = toActualSide(side)
    const currentCourt = currentEditorCourt.value
    const rotatedCourt = rotateCourtDraft(currentCourt, direction)
    const currentSetup = cloneLiberoSetup(getLiberoSetup(side))
    const rotatedSetup = {
      ...currentSetup,
      pairIndexes: rotatePairIndexes(currentSetup.pairIndexes, direction, currentCourt, rotatedCourt),
    }

    if (actualSide === 'right') {
      draftRightCourt.value = rotatedCourt
    } else {
      draftLeftCourt.value = rotatedCourt
    }

    setLiberoSetup(side, rotatedSetup)
    sanitizeLiberoSetup(side)
    ensureActiveLiberoKey()
    return true
  }

  function assignDraftMember(side, memberId) {
    const actualSide = toActualSide(side)
    const draft = actualSide === 'right' ? draftRightCourt.value : draftLeftCourt.value
    const activeIndex = draftActive.value.side === side
      ? draftActive.value.index
      : draft.findIndex((item) => !item)
    const targetIndex = activeIndex >= 0 ? activeIndex : 0
    const existingIndex = draft.indexOf(memberId)
    if (existingIndex >= 0) {
      draft.splice(existingIndex, 1, '')
    }
    draft.splice(targetIndex, 1, memberId)
    draftActive.value = {
      side,
      index: Math.min(5, targetIndex + 1),
    }
    clearLiberoSetup(side)
    if (setupPage.value === side) {
      editorMode.value = 'idle'
      pendingMiddlePairIndexes.value = []
    }
  }

  function selectDraftSlot(index) {
    if (isReadOnly.value) return false
    if (isSelectingMiddlePair.value) {
      pendingMiddlePairIndexes.value = normalizePairIndexes([index])
      return true
    }
    if (!canEditCurrentLineup.value) return false
    activateDraftSlot(setupPage.value, index)
    return true
  }

  function assignRosterMember(memberId) {
    if (isReadOnly.value) return false
    if (!canPickRosterMember.value) return false
    if (isLiberoBindingPanelActive.value) {
      ensureActiveLiberoKey()
      assignLibero(activeLiberoKey.value, memberId)
      return true
    }
    assignDraftMember(setupPage.value, memberId)
    return true
  }

  function isMiddlePairSlot(index) {
    const source = isSelectingMiddlePair.value
      ? pendingMiddlePairIndexes.value
      : currentResolvedMiddlePairIndexes.value
    return source.includes(index)
  }

  function activateLiberoSlot(key) {
    if (isReadOnly.value) return false
    activeLiberoKey.value = key
    return true
  }

  function startLiberoSetup() {
    if (isReadOnly.value) return false
    if (confirmLineupLocked.value) return false
    if (!teamDraftComplete(setupPage.value)) {
      uni.showToast({ title: '请先将以上六个位置填写完整', icon: 'none' })
      return false
    }
    sanitizeLiberoSetup(setupPage.value)
    pendingMiddlePairIndexes.value = currentResolvedMiddlePairIndexes.value.slice(0, 2)
    editorMode.value = 'selectPair'
    return true
  }

  function confirmMiddlePair() {
    if (isReadOnly.value) return false
    const pairIndexes = normalizePairIndexes(pendingMiddlePairIndexes.value)
    if (pairIndexes.length !== 2) return false
    const current = cloneLiberoSetup(getLiberoSetup(setupPage.value))
    setLiberoSetup(setupPage.value, {
      pairIndexes,
      libero1Id: samePair(current.pairIndexes, pairIndexes) ? current.libero1Id : '',
      libero2Id: samePair(current.pairIndexes, pairIndexes) ? current.libero2Id : '',
    })
    sanitizeLiberoSetup(setupPage.value)
    editorMode.value = 'bind'
    pendingMiddlePairIndexes.value = []
    activeLiberoKey.value = currentEditorMiddleBlockers.value[0]?.liberoKey || 'libero1Id'
    return true
  }

  function advanceActiveLiberoKey(key) {
    if (key !== 'libero1Id') return
    const nextKey = currentEditorMiddleBlockers.value[1]?.liberoKey
    if (nextKey) {
      activeLiberoKey.value = nextKey
    }
  }

  function assignLibero(key, memberId) {
    const next = cloneLiberoSetup(getLiberoSetup(setupPage.value))
    next[key] = memberId || ''
    setLiberoSetup(setupPage.value, next)
    sanitizeLiberoSetup(setupPage.value)
    ensureActiveLiberoKey()
    advanceActiveLiberoKey(key)
  }

  function resetCurrentEditorLiberoSetup() {
    if (isReadOnly.value) return false
    clearLiberoSetup(setupPage.value)
    editorMode.value = 'idle'
    pendingMiddlePairIndexes.value = []
    activeLiberoKey.value = 'libero1Id'
    return true
  }

  function applyDraftFromState(state, rosters = null) {
    const normalized = normalizeMatchState(state)
    displaySideSwapped.value = false
    screenLeftParticipantSide.value = normalizeParticipantSide(normalized.screenLeftParticipantSide)
    currentGameNo.value = Number(normalized.currentGameNo || 1)
    const leftDraft = normalized.draftLeftCourt?.some(Boolean)
      ? normalized.draftLeftCourt
      : normalized.baseLeftCourt
    const rightDraft = normalized.draftRightCourt?.some(Boolean)
      ? normalized.draftRightCourt
      : normalized.baseRightCourt
    draftLeftCourt.value = cloneCourt(leftDraft)
    draftRightCourt.value = cloneCourt(rightDraft)
    draftLeftLiberoSetup.value = cloneLiberoSetup(normalized.leftLiberoSetup)
    draftRightLiberoSetup.value = cloneLiberoSetup(normalized.rightLiberoSetup)
    draftServeSide.value = normalized.draftServeSide === 'right' ? 'right' : 'left'
    draftActive.value = { side: 'left', index: 0 }
    setupPage.value = 'main'
    editorMode.value = 'idle'
    pendingMiddlePairIndexes.value = []
    activeLiberoKey.value = 'libero1Id'
    ensureReportMetaDraft(normalized.reportMetaDraft)
    sanitizeLiberoSetup('left', rosters?.leftMembers || null)
    sanitizeLiberoSetup('right', rosters?.rightMembers || null)
  }

  function buildBaseState() {
    const cached = loadMatchState(matchId.value)
    return cached ? normalizeMatchState(cached) : createEmptyMatchState()
  }

  function buildCurrentLineupState(baseState = buildBaseState()) {
    const state = baseState
    // 恢复语境（比赛进行中的恢复态）：live 字段由记分板维护，草稿派生重置
    // 只允许发生在真正的开局确认。
    const resumingLiveMatch = Boolean(state.runtimeRecovered && state.lineupReady)
    state.displaySideSwapped = false
    state.screenLeftParticipantSide = screenLeftParticipantSide.value
    state.currentGameNo = Number(currentGameNo.value || 1)
    state.draftLeftCourt = cloneCourt(draftLeftCourt.value)
    state.draftRightCourt = cloneCourt(draftRightCourt.value)
    if (!resumingLiveMatch) {
      state.leftCourt = cloneCourt(draftLeftCourt.value)
      state.rightCourt = cloneCourt(draftRightCourt.value)
      state.baseLeftCourt = cloneCourt(draftLeftCourt.value)
      state.baseRightCourt = cloneCourt(draftRightCourt.value)
      state.startingLeftCourt = cloneCourt(draftLeftCourt.value)
      state.startingRightCourt = cloneCourt(draftRightCourt.value)
    }
    state.leftLiberoSetup = cloneLiberoSetup(draftLeftLiberoSetup.value)
    state.rightLiberoSetup = cloneLiberoSetup(draftRightLiberoSetup.value)
    if (!resumingLiveMatch) {
      state.leftLiberoRuntime = createEmptyLiberoRuntime()
      state.rightLiberoRuntime = createEmptyLiberoRuntime()
    }
    state.draftServeSide = draftServeSide.value
    if (!resumingLiveMatch) {
      state.currentGameStartServeSide = draftServeSide.value
      state.serveSide = draftServeSide.value
    }
    state.reportMetaDraft = normalizeReportMeta(reportMetaDraft.value)
    // 保留恢复态标记，避免 loadMatch 的异步草稿 watcher 将其覆盖为 false。
    state.lineupReady = Boolean(state.lineupReady)
    state.finalGameSideSwitchPending = false
    state.finalGameSideSwitchHandled = false
    return state
  }

  function persistCurrentLineupDraft(state = buildCurrentLineupState()) {
    saveMatchState(matchId.value, state)
  }

  function swapStartingSides() {
    if (isReadOnly.value) return false
    const previousLeftTeam = leftTeam.value
    const previousRightTeam = rightTeam.value
    const swappedState = swapMatchStateSides(buildCurrentLineupState())
    leftTeam.value = previousRightTeam
    rightTeam.value = previousLeftTeam
    applyDraftFromState(swappedState, {
      leftMembers: previousRightTeam?.members,
      rightMembers: previousLeftTeam?.members,
    })
    backToSetupHome()
    persistCurrentLineupDraft(swappedState)
    return true
  }

  async function goToScoreboard() {
    transferringMatchLock = true
    uni.redirectTo({
      url: buildScoreboardUrl({ ...pageQuery.value, lockToken: sessionLockToken.value }),
    })
  }

  function releaseCurrentMatchLock() {
    if (!releaseLockPromise) {
      releaseLockPromise = releaseMatchLock(matchId.value, sessionLockToken.value)
    }
    return releaseLockPromise
  }

  function normalizeLineupServeSide(side) {
    return side === 'right' ? 'right' : 'left'
  }

  function buildLiberoSetupFromConfig(teamConfig) {
    return {
      pairIndexes: Array.isArray(teamConfig?.middlePairIndexes)
        ? teamConfig.middlePairIndexes
          .slice(0, 2)
          .map((item) => Number(item))
          .filter((item) => Number.isInteger(item) && item >= 0 && item < 6)
        : [],
      libero1Id: teamConfig?.libero1Id || '',
      libero2Id: teamConfig?.libero2Id || '',
    }
  }

  function hasLocalLineupDraft(state, requestedGameNo) {
    if (!state || state.lineupReady) return false
    if (Number(state.currentGameNo || 1) !== Number(requestedGameNo || 1)) return false
    return Boolean(
      state.draftLeftCourt?.some(Boolean)
      || state.draftRightCourt?.some(Boolean)
      || (state.runtimeRecovered && (state.leftCourt?.some(Boolean) || state.rightCourt?.some(Boolean)))
      || state.leftLiberoSetup?.pairIndexes?.length
      || state.rightLiberoSetup?.pairIndexes?.length
      || state.leftLiberoSetup?.libero1Id
      || state.leftLiberoSetup?.libero2Id
      || state.rightLiberoSetup?.libero1Id
      || state.rightLiberoSetup?.libero2Id,
    )
  }

  function buildStateFromLineupConfig(cached, lineupResponse, requestedGameNo) {
    const state = createEmptyMatchState()
    if (cached) {
      Object.assign(state, normalizeMatchState(cached))
    }

    const config = lineupResponse?.config || {}
    const remoteServeSide = normalizeLineupServeSide(config.serveSide)
    const remoteLeftCourt = cloneCourt(config.left?.court)
    const remoteRightCourt = cloneCourt(config.right?.court)
    const remoteLeftLiberoSetup = cloneLiberoSetup(buildLiberoSetupFromConfig(config.left))
    const remoteRightLiberoSetup = cloneLiberoSetup(buildLiberoSetupFromConfig(config.right))
    const keepLocalDraft = hasLocalLineupDraft(cached, requestedGameNo)
    const remoteScreenLeftCourt = getScreenSideByParticipantSide('left') === 'left'
      ? remoteLeftCourt
      : remoteRightCourt
    const remoteScreenRightCourt = getScreenSideByParticipantSide('right') === 'right'
      ? remoteRightCourt
      : remoteLeftCourt
    const remoteScreenLeftLiberoSetup = getScreenSideByParticipantSide('left') === 'left'
      ? remoteLeftLiberoSetup
      : remoteRightLiberoSetup
    const remoteScreenRightLiberoSetup = getScreenSideByParticipantSide('right') === 'right'
      ? remoteRightLiberoSetup
      : remoteLeftLiberoSetup
    const remoteScreenServeSide = getScreenSideByParticipantSide(remoteServeSide)
    const seedEntryDraftFromRemote = shouldSeedEntryDraftFromRemoteConfig(cached, requestedGameNo)

    state.currentGameNo = Number(requestedGameNo || 1)
    // 恢复语境：base 含局中轮转相位，由记分板维护；服务端按局配置只有开局阵。
    const keepRecoveredLiveBase = cached?.runtimeRecovered
      || (cached?.lineupReady
        && ((Array.isArray(cached?.baseLeftCourt) && cached.baseLeftCourt.some(Boolean))
          || (Array.isArray(cached?.baseRightCourt) && cached.baseRightCourt.some(Boolean))))
    state.baseLeftCourt = keepRecoveredLiveBase
      ? cloneCourt(cached.baseLeftCourt)
      : cloneCourt(remoteScreenLeftCourt)
    state.baseRightCourt = keepRecoveredLiveBase
      ? cloneCourt(cached.baseRightCourt)
      : cloneCourt(remoteScreenRightCourt)
    state.leftLiberoSetup = keepLocalDraft
      ? (seedEntryDraftFromRemote
        ? cloneLiberoSetup(remoteScreenLeftLiberoSetup)
        : cloneLiberoSetup(cached.leftLiberoSetup))
      : cloneLiberoSetup(remoteScreenLeftLiberoSetup)
    state.rightLiberoSetup = keepLocalDraft
      ? (seedEntryDraftFromRemote
        ? cloneLiberoSetup(remoteScreenRightLiberoSetup)
        : cloneLiberoSetup(cached.rightLiberoSetup))
      : cloneLiberoSetup(remoteScreenRightLiberoSetup)
    state.draftLeftCourt = keepLocalDraft
      ? cloneCourt(cached.draftLeftCourt)
      : cloneCourt(remoteScreenLeftCourt)
    state.draftRightCourt = keepLocalDraft
      ? cloneCourt(cached.draftRightCourt)
      : cloneCourt(remoteScreenRightCourt)
    state.draftServeSide = keepLocalDraft
      ? (seedEntryDraftFromRemote
        ? remoteScreenServeSide
        : normalizeLineupServeSide(cached.draftServeSide))
      : remoteScreenServeSide
    state.currentGameStartServeSide = keepRecoveredLiveBase && cached.currentGameStartServeSide
      ? normalizeLineupServeSide(cached.currentGameStartServeSide)
      : remoteScreenServeSide
    state.serveSide = keepRecoveredLiveBase && cached.serveSide
      ? normalizeLineupServeSide(cached.serveSide)
      : remoteScreenServeSide
    state.reportMetaDraft = normalizeReportMeta(
      cached?.reportMetaDraft?.matchTimeText
        || cached?.reportMetaDraft?.chiefRefereeName
        || cached?.reportMetaDraft?.assistantRefereeName
        ? cached.reportMetaDraft
        : lineupResponse?.reportMeta,
    )
    state.lineupReady = false
    state.finalGameSideSwitchPending = false
    state.finalGameSideSwitchHandled = false
    return state
  }

  function buildLineupPayload() {
    const participantState = toParticipantLineupState({
      screenLeftParticipantSide: screenLeftParticipantSide.value,
      draftLeftCourt: cloneCourt(draftLeftCourt.value),
      draftRightCourt: cloneCourt(draftRightCourt.value),
      leftLiberoSetup: cloneLiberoSetup(draftLeftLiberoSetup.value),
      rightLiberoSetup: cloneLiberoSetup(draftRightLiberoSetup.value),
      draftServeSide: draftServeSide.value,
    })
    return {
      gameNo: Number(currentGameNo.value || 1),
      serveSide: normalizeLineupServeSide(participantState.draftServeSide),
      left: {
        court: cloneCourt(participantState.draftLeftCourt),
        middlePairIndexes: [...(participantState.leftLiberoSetup?.pairIndexes || [])],
        libero1Id: participantState.leftLiberoSetup?.libero1Id || '',
        libero2Id: participantState.leftLiberoSetup?.libero2Id || '',
      },
      right: {
        court: cloneCourt(participantState.draftRightCourt),
        middlePairIndexes: [...(participantState.rightLiberoSetup?.pairIndexes || [])],
        libero1Id: participantState.rightLiberoSetup?.libero1Id || '',
        libero2Id: participantState.rightLiberoSetup?.libero2Id || '',
      },
    }
  }

  async function loadTournamentInfo(tid) {
    if (!tid) return
    try {
      tournamentInfo.value = await request('/api/v1/tournaments/' + tid, { method: 'GET' })
    } catch (_) {
      tournamentInfo.value = {}
    }
  }

  async function verifyRefereePassword(password) {
    if (!tournamentId.value) {
      uni.showToast({ title: '缺少赛事ID', icon: 'none' })
      return false
    }
    if (!password) {
      uni.showToast({ title: '请输入裁判密码', icon: 'none' })
      return false
    }
    refereeAuthLoading.value = true
    try {
      await ensureAuth()
      const res = await request('/api/v1/tournaments/' + tournamentId.value + '/referee-auth', {
        method: 'POST',
        data: { password },
      })
      await loadTournamentInfo(tournamentId.value)
      if (res?.grantRole === 'ADMIN') {
        uni.showToast({ title: '已获得赛务管理权限（可出线与排签）', icon: 'success' })
      } else {
        uni.showToast({ title: '已获得现场执裁权限', icon: 'success' })
      }
      return true
    } catch (error) {
      uni.showToast({ title: error?.message || '验证失败', icon: 'none' })
      return false
    } finally {
      refereeAuthLoading.value = false
    }
  }

  function buildReportMetaPayload() {
    return {
      matchTimeText: reportMetaDraft.value.matchTimeText?.trim() || '',
      chiefRefereeName: reportMetaDraft.value.chiefRefereeName?.trim() || '',
      assistantRefereeName: reportMetaDraft.value.assistantRefereeName?.trim() || '',
    }
  }

  async function confirmLineup() {
    if (isReadOnly.value) {
      uni.showToast({ title: '执裁权已丢失，不能开始比赛', icon: 'none' })
      return false
    }
    return runConfirmLineup(async () => {
      const reportMetaPayload = shouldCollectReportMeta.value && canEditReportMeta.value
        ? buildReportMetaPayload()
        : null
      if (shouldCollectReportMeta.value && canEditReportMeta.value) {
        if (
          !reportMetaPayload.matchTimeText
          || !reportMetaPayload.chiefRefereeName
          || !reportMetaPayload.assistantRefereeName
        ) {
          uni.showToast({ title: '请先填写比赛时间、主裁、副裁', icon: 'none' })
          return false
        }
      }

      if (draftLeftCourt.value.some((item) => !item) || draftRightCourt.value.some((item) => !item)) {
        uni.showToast({ title: '请先补齐双方首发站位', icon: 'none' })
        return false
      }

      sanitizeLiberoSetup('left')
      sanitizeLiberoSetup('right')
      uni.showLoading({ title: '保存中...', mask: true })
      try {
        if (reportMetaPayload) {
          await request('/api/v1/matches/' + matchId.value + '/report-meta', matchLockRequestOptions({
            method: 'PUT',
            data: reportMetaPayload,
          }))
        }
        await request('/api/v1/matches/' + matchId.value + '/lineup-config', matchLockRequestOptions({
          method: 'PUT',
          data: buildLineupPayload(),
        }))
      } catch (_) {
        uni.hideLoading()
        return false
      }
      const state = buildCurrentLineupState()
      state.lineupReady = true
      if (reportMetaPayload) {
        state.reportMetaDraft = normalizeReportMeta(reportMetaPayload)
      }
      saveMatchState(matchId.value, state)
      uni.hideLoading()
      goToScoreboard()
      return true
    })
  }

  async function loadMatch() {
    if (!tournamentId.value || !matchId.value) {
      isError.value = true
      errorText.value = '缺少比赛参数'
      loading.value = false
      return
    }

    loading.value = true
    isError.value = false

    try {
      const data = await request('/api/v1/matches/' + matchId.value + '/record', { method: 'GET' })
      info.value = {
        id: data.tournamentId,
        bestOf: Number(data.bestOf || 3),
        gamesToWin: Number(data.gamesToWin || 2),
        pointsToWin: Number(data.pointsToWin || 25),
        decidingPointsToWin: data.decidingPointsToWin == null ? 15 : Number(data.decidingPointsToWin),
        enableDeuce: data.enableDeuce !== false,
        capPoint: Number(data.capPoint || 99),
      }
      await loadTournamentInfo(data.tournamentId)
      if (!data.left?.id || !data.right?.id) {
        throw new Error('对阵未确定')
      }

      const participantLeftTeam = normalizeTeam(data.left) || { name: '主队', members: [] }
      const participantRightTeam = normalizeTeam(data.right) || { name: '客队', members: [] }

      if (participantLeftTeam.members.length < 6 || participantRightTeam.members.length < 6) {
        throw new Error('双方队伍都至少需要 6 名队员')
      }

      const cached = loadMatchState(matchId.value)
      const progressExists = hasSavedProgress(data)
      const shouldUseCachedState = shouldUseLocalRecoveryCache(data, cached, lockSessionContinued.value)
      const requestedGameNo = computeRecoveredGameNo(data, shouldUseCachedState ? cached : null)
      const lineupCache = shouldUseCachedState
        ? cached
        : (progressExists ? buildRecoveredCacheFromRecord(data, requestedGameNo) : null)
      displaySideSwapped.value = false
      screenLeftParticipantSide.value = normalizeParticipantSide(
        lineupCache?.screenLeftParticipantSide,
      )
      leftTeam.value = screenLeftParticipantSide.value === 'right'
        ? participantRightTeam
        : participantLeftTeam
      rightTeam.value = screenLeftParticipantSide.value === 'right'
        ? participantLeftTeam
        : participantRightTeam

      const shouldResumeScoreboard = shouldAutoResumeScoreboard(
        data,
        cached,
        requestedGameNo,
        shouldUseCachedState,
        preventAutoResume.value,
      )
      const lineupResponse = await request(
        '/api/v1/matches/' + matchId.value + '/lineup-config?gameNo=' + requestedGameNo,
        { method: 'GET' },
      )
      const recoveredState = buildStateFromLineupConfig(
        lineupCache,
        lineupResponse,
        requestedGameNo,
      )
      const remoteGameNo = Number(lineupResponse?.gameNo)
      const remoteLineupComplete = hasCompleteLineupConfig(lineupResponse)
        && (
          Number.isInteger(remoteGameNo)
            ? remoteGameNo === Number(requestedGameNo)
            : Number(requestedGameNo) === 1
        )
      const canAutoResume = !preventAutoResume.value
        && (shouldResumeScoreboard || remoteLineupComplete)
      const serverMaxEventSeq = getMaxRecoveredEventSeq(data)
      recoveredState.lastSyncedEventSeq = Math.max(
        Number(recoveredState.lastSyncedEventSeq || 0),
        serverMaxEventSeq,
      )
      recoveredState.nextEventSeq = Math.max(
        Number(recoveredState.nextEventSeq || 1),
        serverMaxEventSeq + 1,
      )
      if (canAutoResume) {
        recoveredState.lineupReady = true
      }
      if (!isReadOnly.value && !shouldUseCachedState && progressExists && !resumeNoticeShown.value) {
        resumeNoticeShown.value = true
        await showContinueNotice('本场比赛已有保存的比赛进度，继续执裁将从当前进度进入。')
      }
      saveMatchState(matchId.value, recoveredState)
      applyDraftFromState(recoveredState)
      draftPersistenceReady.value = true
      if (canAutoResume && !isReadOnly.value) {
        await goToScoreboard()
      }
    } catch (error) {
      isError.value = true
      errorText.value = error?.message || '加载排球轮次填写失败'
    } finally {
      loading.value = false
    }
  }

  // ==== 页面生命周期 ====
  async function onLoadHandler(options = {}) {
    tournamentId.value = options?.tournamentId || ''
    matchId.value = options?.matchId || ''
    preventAutoResume.value = options?.resumeFromScoreboard === '1'
    forceServerRecovery.value = options?.forceServerRecovery === '1'
    pageQuery.value = {
      tournamentId: options?.tournamentId || '',
      matchId: options?.matchId || '',
      leftName: options?.leftName || '',
      rightName: options?.rightName || '',
      bestOf: options?.bestOf || '',
      gamesToWin: options?.gamesToWin || '',
      pointsToWin: options?.pointsToWin || '',
      decidingPointsToWin: options?.decidingPointsToWin || '',
      enableDeuce: options?.enableDeuce || '',
      capPoint: options?.capPoint || '',
      lockToken: options?.lockToken || '',
    }
    if (!(await guardProfileBeforeAction('请先完善个人资料，再填写出场名单'))) {
      navigateBackOrHome()
      return false
    }
    const allowed = await requireMatchOperator(matchId.value)
    if (!allowed) {
      setTimeout(() => navigateBackOrHome(), 1500)
      return false
    }
    if (!(await setupMatchLock())) return false
    await loadMatch()
    return true
  }

  function onShow() {
    return false
  }

  function onUnmountHandler() {
    stopMatchLockHeartbeat()
    lockGuard.stop()
  }

  function onUnloadHandler() {
    stopMatchLockHeartbeat()
    lockGuard.stop()
    if (!transferringMatchLock) {
      void releaseCurrentMatchLock()
    }
  }

  function onBackPressHandler() {
    if (isReadOnly.value) return false
    if (setupPage.value !== 'main') {
      backToSetupHome()
      return true
    }
    return false
  }

  function registerUnmount(callback) {
    if (getCurrentInstance()) {
      onUnmounted(callback)
      return
    }
    if (getCurrentScope()) onScopeDispose(callback)
  }

  onLoad(onLoadHandler)
  registerUnmount(onUnmountHandler)
  onUnload(onUnloadHandler)
  onBackPress(onBackPressHandler)

  return {
    // 兼容旧无头测试：业务状态与动作直接平铺
    loading,
    isError,
    errorText,
    tournamentId,
    matchId,
    info,
    tournamentInfo,
    leftTeam,
    rightTeam,
    currentGameNo,
    draftLeftCourt,
    draftRightCourt,
    draftLeftLiberoSetup,
    draftRightLiberoSetup,
    draftServeSide,
    draftActive,
    setupPage,
    editorMode,
    pendingMiddlePairIndexes,
    activeLiberoKey,
    pageQuery,
    displaySideSwapped,
    screenLeftParticipantSide,
    reportMetaDraft,
    refereeAuthLoading,
    pendingDecision,
    sessionLockToken,
    isReadOnly,
    lockDenied,
    lockDeniedMessage,
    lockGuard,
    confirmLineupLocked,
    leftTeamName,
    rightTeamName,
    currentEditorTeam,
    currentEditorCourt,
    currentEditorLiberoSetup,
    currentEditorBenchMembers,
    isSelectingMiddlePair,
    currentResolvedMiddlePairIndexes,
    hasCurrentEditorLiberoSetup,
    isLiberoBindingPanelActive,
    canEditCurrentLineup,
    canPickRosterMember,
    canRotateCurrentLineup,
    canSwapStartingSides,
    shouldCollectReportMeta,
    canEditReportMeta,
    currentEditorRosterMembers,
    currentEditorMiddleBlockers,
    // 业务动作
    loadMatch,
    setDraftServeSide,
    openLineupEditor,
    backToSetupHome,
    rotateCurrentEditorCourt,
    selectDraftSlot,
    assignRosterMember,
    isMiddlePairSlot,
    activateLiberoSlot,
    startLiberoSetup,
    confirmMiddlePair,
    resetCurrentEditorLiberoSetup,
    swapStartingSides,
    confirmLineup,
    verifyRefereePassword,
    confirmContinueDecision,
    cancelDecision,
    goToScoreboard,
    handlePageBack,
    loadTournamentInfo,
    teamDraftCount,
    teamDraftComplete,
    // 生命周期
    onLoad: onLoadHandler,
    onShow,
    onUnload: onUnloadHandler,
    onUnmounted: onUnmountHandler,
    onBackPress: onBackPressHandler,
    state: {
      loading,
      isError,
      errorText,
      tournamentId,
      matchId,
      info,
      tournamentInfo,
      leftTeam,
      rightTeam,
      currentGameNo,
      draftLeftCourt,
      draftRightCourt,
      draftLeftLiberoSetup,
      draftRightLiberoSetup,
      draftServeSide,
      setupPage,
      editorMode,
      pendingMiddlePairIndexes,
      activeLiberoKey,
      pageQuery,
      reportMetaDraft,
      refereeAuthLoading,
      pendingDecision,
      sessionLockToken,
      isReadOnly,
      lockDenied,
      lockDeniedMessage,
      lockGuard,
      confirmLineupLocked,
      currentEditorCourt,
      currentEditorLiberoSetup,
      currentEditorBenchMembers,
      currentResolvedMiddlePairIndexes,
      hasCurrentEditorLiberoSetup,
      isLiberoBindingPanelActive,
      canEditCurrentLineup,
      canPickRosterMember,
      canRotateCurrentLineup,
      canSwapStartingSides,
      shouldCollectReportMeta,
      canEditReportMeta,
      currentEditorRosterMembers,
      currentEditorMiddleBlockers,
    },
    actions: {
      loadMatch,
      setDraftServeSide,
      openLineupEditor,
      backToSetupHome,
      rotateCurrentEditorCourt,
      selectDraftSlot,
      assignRosterMember,
      isMiddlePairSlot,
      activateLiberoSlot,
      startLiberoSetup,
      confirmMiddlePair,
      resetCurrentEditorLiberoSetup,
      swapStartingSides,
      confirmLineup,
      verifyRefereePassword,
      confirmContinueDecision,
      cancelDecision,
      goToScoreboard,
      handlePageBack,
      loadTournamentInfo,
      teamDraftCount,
      teamDraftComplete,
      onLoad: onLoadHandler,
      onShow,
      onUnload: onUnloadHandler,
      onUnmounted: onUnmountHandler,
      onBackPress: onBackPressHandler,
    },
  }
}
