/**
 * 团体赛阵容/顺序名单（pages/tournament/team-lineup）无头控制器。
 *
 * 保留：路由参数、名单加载、对阵槽位与接力出场顺序、队员选择与重复校验、
 * 名单完整性校验、保存提交、执裁锁与会话、续裁提示、返回比赛页导航。
 * 不保留：面板/槽位/名册等 UI 结构、样式与展示文案。
 */
import { computed, reactive } from 'vue'
import { guardProfileBeforeAction } from '@/store/auth'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { request } from '@/utils/request'
import { requireMatchOperator } from '@/utils/match-guard'
import {
  acquireMatchLockWithRetry,
  createMatchLockToken,
  loadMatchLockToken,
  matchLockHeader,
  releaseMatchLock,
  saveMatchLockToken,
  startMatchLockHeartbeat,
} from '@/utils/match-lock'
import { useLockGuard } from '@/composables/use-lock-guard'
import { navigateToExistingMatchPage } from '@/pages/tournament/tournament-navigation'

export function useTournamentTeamLineupController() {
  const state = reactive({
    matchId: '',
    tournamentId: '',
    divisionId: '',
    lineup: { leftTeam: {}, rightTeam: {}, items: [] },
    loading: true,
    error: '',
    submitting: false,
    /** 'main' | 'editor'：当前配置步骤（语义步骤，非弹层开关） */
    step: 'main',
    editingSide: 'left',
    activeSlot: { itemCode: 'MS', index: 0 },
    activeRelayIndex: 0,
    relayOrders: { left: [], right: [] },
    sessionLockToken: '',
    readOnly: false,
    readOnlyReason: '',
    resumeNoticeAcknowledged: false,
    /** '' | 'confirm-resume' */
    pendingDecision: '',
    lock: null,
  })

  state.sortedItems = computed(() => {
    const items = Array.isArray(state.lineup.items) ? state.lineup.items : []
    return [...items].sort((a, b) => Number(a.displayOrder || 0) - Number(b.displayOrder || 0))
  })
  state.leftMembers = computed(() => normalizeMembers(state.lineup.leftTeam?.members))
  state.rightMembers = computed(() => normalizeMembers(state.lineup.rightTeam?.members))
  state.currentMembers = computed(
    () => (state.editingSide === 'left' ? state.leftMembers : state.rightMembers),
  )
  state.isRelayTemplate = computed(
    () => Number(state.lineup?.teamMatchTemplate || 0) === 2,
  )
  state.relayMemberCount = computed(() => Number(state.lineup?.relayMemberCount || 6))
  state.relaySlotIndexes = computed(() => Array.from({ length: state.relayMemberCount }))

  function normalizeMembers(members) {
    return Array.isArray(members) ? members.filter((member) => member?.id) : []
  }

  function normalizeLineup(data) {
    const items = Array.isArray(data?.items) ? data.items : []
    return {
      ...data,
      leftTeam: data?.leftTeam || {},
      rightTeam: data?.rightTeam || {},
      items: items.map((item) => ({
        ...item,
        leftMemberIds: normalizeMembers(item.leftMembers).map((member) => member.id),
        rightMemberIds: normalizeMembers(item.rightMembers).map((member) => member.id),
      })),
    }
  }

  function hydrateRelayOrders() {
    if (!state.isRelayTemplate) return
    const items = state.sortedItems
    state.relayOrders = {
      left: buildRelayOrder(items, 'left', state.relayMemberCount),
      right: buildRelayOrder(items, 'right', state.relayMemberCount),
    }
  }

  function buildRelayOrder(items, side, count) {
    const key = side === 'left' ? 'leftMemberIds' : 'rightMemberIds'
    const order = Array.from({ length: count }, () => '')
    items.forEach((item, index) => {
      if (index < count && Array.isArray(item[key])) order[index] = item[key][0] || ''
    })
    return order
  }

  function selectedIds(item, side = state.editingSide) {
    const key = side === 'left' ? 'leftMemberIds' : 'rightMemberIds'
    if (!Array.isArray(item[key])) item[key] = []
    return item[key]
  }

  function findItem(code) {
    return state.sortedItems.find((item) => item.itemCode === code)
  }

  function slotIndexes(item) {
    return Array.from({ length: Number(item.playerCount || 1) })
  }

  function slotMemberId(item, index, side = state.editingSide) {
    return selectedIds(item, side)[index] || ''
  }

  function relayOrder(side = state.editingSide) {
    if (!Array.isArray(state.relayOrders[side])) state.relayOrders[side] = []
    return state.relayOrders[side]
  }

  function usedRelayOrder(side = state.editingSide) {
    return relayOrder(side).filter(Boolean)
  }

  function relayMemberId(index, side = state.editingSide) {
    return relayOrder(side)[index] || ''
  }

  function setActiveRelaySlot(index) {
    if (state.readOnly) return
    state.activeRelayIndex = index
  }

  function setActiveSlot(itemCode, index) {
    if (state.readOnly) return
    state.activeSlot = { itemCode, index }
  }

  /** 该队员是否已出现在当前侧名单/接力顺序中（用于选择状态） */
  function isMemberSelected(memberId) {
    if (state.isRelayTemplate) return relayOrder().includes(memberId)
    const item = findItem(state.activeSlot.itemCode)
    return item ? selectedIds(item).includes(memberId) : false
  }

  /** 该队员是否正好占据当前激活槽位 */
  function isMemberActive(memberId) {
    if (state.isRelayTemplate) return relayMemberId(state.activeRelayIndex) === memberId
    const item = findItem(state.activeSlot.itemCode)
    return item ? slotMemberId(item, state.activeSlot.index) === memberId : false
  }

  function pickMember(member) {
    if (state.readOnly) return
    if (state.isRelayTemplate) {
      pickRelayMember(member)
      return
    }
    const item = findItem(state.activeSlot.itemCode)
    if (!item || !member?.id) {
      uni.showToast({ title: '请先选择一个位置', icon: 'none' })
      return
    }
    const ids = selectedIds(item)
    const duplicatedIndex = ids.indexOf(member.id)
    if (duplicatedIndex >= 0 && duplicatedIndex !== state.activeSlot.index) {
      uni.showToast({ title: '同一项目不能重复选人', icon: 'none' })
      return
    }
    ids[state.activeSlot.index] = member.id
    moveToNextEmptySlot()
  }

  function pickRelayMember(member) {
    if (!member?.id) {
      uni.showToast({ title: '请先选择一个位置', icon: 'none' })
      return
    }
    const order = relayOrder()
    const duplicatedIndex = order.indexOf(member.id)
    if (duplicatedIndex >= 0 && duplicatedIndex !== state.activeRelayIndex) {
      uni.showToast({ title: '同一项目不能重复选人', icon: 'none' })
      return
    }
    order[state.activeRelayIndex] = member.id
    moveToNextEmptyRelaySlot()
  }

  function moveToNextEmptyRelaySlot() {
    const order = relayOrder()
    const emptyIndex = order.findIndex((id, index) => index < state.relayMemberCount && !id)
    if (emptyIndex >= 0) state.activeRelayIndex = emptyIndex
  }

  function moveToNextEmptySlot() {
    for (const item of state.sortedItems) {
      const ids = selectedIds(item)
      const count = Number(item.playerCount || 1)
      for (let index = 0; index < count; index += 1) {
        if (!ids[index]) {
          setActiveSlot(item.itemCode, index)
          return
        }
      }
    }
  }

  function sideFilledCount(side) {
    if (state.isRelayTemplate) {
      return usedRelayOrder(side).length
    }
    return state.sortedItems.filter(
      (item) => selectedIds(item, side).length === Number(item.playerCount || 1),
    ).length
  }

  function sideComplete(side) {
    if (state.isRelayTemplate) {
      return usedRelayOrder(side).length === state.relayMemberCount
    }
    return state.sortedItems.length > 0 && sideFilledCount(side) === state.sortedItems.length
  }

  function validateLineup() {
    if (state.isRelayTemplate) {
      const leftCount = usedRelayOrder('left').length
      const rightCount = usedRelayOrder('right').length
      return leftCount === state.relayMemberCount && rightCount === state.relayMemberCount
    }
    return state.sortedItems.length > 0 && sideComplete('left') && sideComplete('right')
  }

  function lineupValidationMessage() {
    if (!state.isRelayTemplate) return '请补全两队所有项目的出场队员'
    const leftCount = usedRelayOrder('left').length
    const rightCount = usedRelayOrder('right').length
    if (leftCount !== state.relayMemberCount || rightCount !== state.relayMemberCount) {
      return '接力赛每队需要填满 ' + state.relayMemberCount + ' 名出场队员'
    }
    return '请补全两队所有项目的出场队员'
  }

  let stopHeartbeat = null

  function stopMatchLockHeartbeat() {
    if (!stopHeartbeat) return
    stopHeartbeat()
    stopHeartbeat = null
  }

  function enterReadOnly(reason = '执裁权已丢失') {
    stopMatchLockHeartbeat()
    if (state.readOnly) return
    state.readOnly = true
    state.readOnlyReason = reason
    void lockGuard.showLost()
  }

  // 抢锁成功后的会话副作用（进入成功与遮罩重试成功共用）
  function beginLockSession(result) {
    if (result?.kicked === true) {
      uni.showToast({ title: '已在其他设备打开该比赛，本设备已接管执裁', icon: 'none', duration: 2500 })
    }
    state.readOnly = false
    state.readOnlyReason = ''
    stopMatchLockHeartbeat()
    saveMatchLockToken(state.matchId, state.sessionLockToken)
    stopHeartbeat = startMatchLockHeartbeat(state.matchId, state.sessionLockToken, () => {
      enterReadOnly()
    })
  }

  async function setupMatchLock() {
    // 锁 token 持久化：同一设备重进复用同一执裁会话标识
    state.sessionLockToken = loadMatchLockToken(state.matchId) || createMatchLockToken()
    try {
      const result = await lockGuard.acquireGuarded(
        () => acquireMatchLockWithRetry(state.matchId, state.sessionLockToken),
      )
      if (result?.canceled === true) {
        lockGuard.showDenied('已取消顶替，当前账号另一台设备正在执裁')
        return false
      }
      if (result?.success === true) {
        beginLockSession(result)
        return true
      }
      lockGuard.showDenied('当前比赛正由其他设备操作，暂时无法取得执裁权')
      return false
    } catch (_) {
      lockGuard.showDenied('暂时无法取得执裁权，请稍后再试')
      return false
    }
  }

  const lockGuard = useLockGuard({
    getMatchId: () => state.matchId,
    getLockToken: () => state.sessionLockToken,
    acquire: () => acquireMatchLockWithRetry(state.matchId, state.sessionLockToken),
    onRetrySuccess: async (result) => {
      // 重抢成功必须重新拉取服务端名单：绝不能带着遮罩期间的旧内存名单继续编辑
      beginLockSession(result)
      await fetchLineup()
    },
    onBack: () => {
      // 遮罩「返回」= 退出名单页：先回主步骤，不在无锁状态下停留在编辑子页
      state.step = 'main'
      return handleBack()
    },
  })
  state.lock = {
    mode: lockGuard.maskMode,
    title: lockGuard.maskTitle,
    message: lockGuard.maskMessage,
    retryDisabled: lockGuard.retryDisabled,
    retrying: lockGuard.retrying,
  }

  function matchLockRequestOptions(extra = {}) {
    return {
      ...extra,
      header: {
        ...(extra.header || {}),
        ...matchLockHeader(state.sessionLockToken),
      },
    }
  }

  function hasSavedProgress(data) {
    if (Number(data?.matchStatus || 0) === 2 || Number(data?.matchStatus || 0) === 3) return false
    const items = Array.isArray(data?.items) ? data.items : []
    return items.some((item) => {
      const leftMembers = Array.isArray(item?.leftMembers) ? item.leftMembers : []
      const rightMembers = Array.isArray(item?.rightMembers) ? item.rightMembers : []
      return Number(item?.status || 0) > 0
        || !!item?.childMatchId
        || !!item?.winnerSide
        || leftMembers.length > 0
        || rightMembers.length > 0
    })
  }

  function acknowledgeResume() {
    state.pendingDecision = ''
  }

  function clearLineup() {
    if (state.readOnly) return
    if (state.isRelayTemplate) {
      state.relayOrders = {
        left: Array.from({ length: state.relayMemberCount }, () => ''),
        right: Array.from({ length: state.relayMemberCount }, () => ''),
      }
      buildRelayItemsFromOrders()
      state.activeRelayIndex = 0
      return
    }
    state.sortedItems.forEach((item) => {
      item.leftMemberIds = []
      item.rightMemberIds = []
    })
    state.activeSlot = { itemCode: 'MS', index: 0 }
  }

  function clearCurrentSide() {
    if (state.readOnly) return
    if (state.isRelayTemplate) {
      state.relayOrders[state.editingSide] = Array.from({ length: state.relayMemberCount }, () => '')
      buildRelayItemsFromOrders()
      state.activeRelayIndex = 0
      return
    }
    state.sortedItems.forEach((item) => {
      if (state.editingSide === 'left') item.leftMemberIds = []
      else item.rightMemberIds = []
    })
    state.activeSlot = { itemCode: 'MS', index: 0 }
  }

  function openEditor(side) {
    if (state.readOnly) return
    state.editingSide = side
    state.step = 'editor'
    if (state.isRelayTemplate) {
      const order = relayOrder(side)
      const emptyIndex = order.findIndex((id, index) => index < state.relayMemberCount && !id)
      state.activeRelayIndex = emptyIndex >= 0 ? emptyIndex : 0
      return
    }
    const firstIncomplete = state.sortedItems.find(
      (item) => selectedIds(item, side).length < Number(item.playerCount || 1),
    )
    if (firstIncomplete) {
      const ids = selectedIds(firstIncomplete, side)
      const count = Number(firstIncomplete.playerCount || 1)
      const emptyIndex = Array.from({ length: count }).findIndex((_, index) => !ids[index])
      state.activeSlot = { itemCode: firstIncomplete.itemCode, index: emptyIndex >= 0 ? emptyIndex : 0 }
    } else if (state.sortedItems[0]) {
      state.activeSlot = { itemCode: state.sortedItems[0].itemCode, index: 0 }
    }
  }

  function backToMain() {
    state.step = 'main'
  }

  function handleBack() {
    // 返回 false 表示「没离页」：遮罩的「返回」按钮据此决定是否恢复遮罩
    if (state.step !== 'main') {
      backToMain()
      return false
    }
    navigateBackOrHome()
    return true
  }

  function returnToExistingMatchPageOrRedirect() {
    navigateToExistingMatchPage({
      pages: typeof getCurrentPages === 'function' ? getCurrentPages() : [],
      tournamentId: state.tournamentId,
      matchId: state.matchId,
      isRelayTemplate: state.isRelayTemplate,
      divisionId: state.divisionId,
      uniApi: uni,
    })
  }

  async function fetchLineup() {
    if (!state.matchId) return
    state.loading = true
    state.error = ''
    try {
      const data = await request('/api/v1/matches/' + state.matchId + '/team-lineup', { method: 'GET' })
      state.lineup = normalizeLineup(data)
      if (!state.readOnly && !state.resumeNoticeAcknowledged && hasSavedProgress(data)) {
        state.resumeNoticeAcknowledged = true
        state.pendingDecision = 'confirm-resume'
      }
      hydrateRelayOrders()
    } catch (error) {
      state.error = error?.message || '对阵名单加载失败'
    } finally {
      state.loading = false
    }
  }

  async function saveLineup() {
    if (state.readOnly) {
      uni.showToast({ title: '执裁权已丢失，不能保存名单', icon: 'none' })
      return
    }
    if (state.submitting || state.pendingDecision === 'confirm-resume') return
    if (!validateLineup()) {
      uni.showToast({ title: lineupValidationMessage(), icon: 'none' })
      return
    }
    state.submitting = true
    try {
      if (state.isRelayTemplate) buildRelayItemsFromOrders()
      const payload = {
        items: state.sortedItems.map((item) => ({
          itemCode: item.itemCode,
          leftMemberIds: [...selectedIds(item, 'left')],
          rightMemberIds: [...selectedIds(item, 'right')],
        })),
      }
      const data = await request('/api/v1/matches/' + state.matchId + '/team-lineup', matchLockRequestOptions({
        method: 'PUT',
        data: payload,
      }))
      state.lineup = normalizeLineup(data)
      hydrateRelayOrders()
      uni.showToast({ title: '对阵名单已保存', icon: 'success' })
      setTimeout(() => {
        returnToExistingMatchPageOrRedirect()
      }, 350)
    } finally {
      state.submitting = false
    }
  }

  function buildRelayItemsFromOrders() {
    if (!state.isRelayTemplate) return
    const leftOrder = usedRelayOrder('left').slice(0, state.relayMemberCount)
    const rightOrder = usedRelayOrder('right').slice(0, state.relayMemberCount)
    const segmentCount = state.relayMemberCount
    state.lineup.items = Array.from({ length: segmentCount }, (_, index) => {
      const nextIndex = (index + 1) % segmentCount
      return {
        displayOrder: index + 1,
        itemCode: 'R' + (index + 1),
        itemName: '第 ' + (index + 1) + ' 段',
        playerCount: 2,
        leftMemberIds: [leftOrder[index], leftOrder[nextIndex]],
        rightMemberIds: [rightOrder[index], rightOrder[nextIndex]],
        leftMembers: [],
        rightMembers: [],
        status: 0,
      }
    })
  }

  async function onLoad(options = {}) {
    state.matchId = options?.matchId || ''
    state.tournamentId = options?.tournamentId || ''
    // 组别仅用于「未命中栈内比赛页、需要 redirect 新建」时透传
    state.divisionId = options?.divisionId || ''
    if (!state.matchId) {
      uni.showToast({ title: '缺少比赛ID', icon: 'none' })
      state.loading = false
      state.error = '缺少比赛ID'
      return
    }
    if (!(await guardProfileBeforeAction('请先完善个人资料，再填写对阵名单'))) {
      navigateBackOrHome()
      return
    }

    const allowed = await requireMatchOperator(state.matchId)
    if (!allowed) {
      setTimeout(() => navigateBackOrHome(), 1500)
      return
    }
    // 首抢失败（拒绝遮罩）不加载任何数据；重试成功由 onRetrySuccess 重新拉取名单
    if (!(await setupMatchLock())) return
    fetchLineup()
  }

  function onBackPress() {
    return handleBack()
  }

  function onUnload() {
    stopMatchLockHeartbeat()
    lockGuard.stop()
    void releaseMatchLock(state.matchId, state.sessionLockToken)
  }

  return {
    state,
    actions: {
      fetchLineup,
      retry: fetchLineup,
      saveLineup,
      clearLineup,
      clearCurrentSide,
      openEditor,
      backToMain,
      setActiveSlot,
      setActiveRelaySlot,
      pickMember,
      isMemberSelected,
      isMemberActive,
      acknowledgeResume,
      handleBack,
      goBack: handleBack,
      retryLock: lockGuard.retry,
      backFromLock: lockGuard.back,
      onUnload,
    },
    onLoad,
    onBackPress,
  }
}
