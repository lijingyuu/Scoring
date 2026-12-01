import { computed, reactive, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { showUiToast } from '@/composables/useUiToast'

/**
 * 排球阵容本地样张控制器（仅 demo 构建使用）。
 * 生产构建走 features/volleyball-lineup 的真实控制器。
 */

const LEFT_MEMBERS = [
  { id: 'L1', name: '张伟', jerseyNumber: 1, captain: true },
  { id: 'L2', name: '王强', jerseyNumber: 4 },
  { id: 'L3', name: '李娜', jerseyNumber: 7 },
  { id: 'L4', name: '赵敏', jerseyNumber: 9 },
  { id: 'L5', name: '陈晨', jerseyNumber: 11 },
  { id: 'L6', name: '刘洋', jerseyNumber: 12 },
  { id: 'L7', name: '孙悦', jerseyNumber: 15 },
  { id: 'L8', name: '周涛', jerseyNumber: 18 },
]

const RIGHT_MEMBERS = [
  { id: 'R1', name: '林峰', jerseyNumber: 2, captain: true },
  { id: 'R2', name: '黄磊', jerseyNumber: 3 },
  { id: 'R3', name: '吴迪', jerseyNumber: 5 },
  { id: 'R4', name: '徐静', jerseyNumber: 6 },
  { id: 'R5', name: '马超', jerseyNumber: 8 },
  { id: 'R6', name: '朱琳', jerseyNumber: 10 },
  { id: 'R7', name: '胡兵', jerseyNumber: 13 },
  { id: 'R8', name: '郭敏', jerseyNumber: 16 },
]

const COURT_LABELS = ['4号位', '3号位', '2号位', '5号位', '6号位', '1号位']
const MIDDLE_INDEXES = [1, 4]

function rotateCourt(court, direction = 'clockwise') {
  const next = court.slice()
  const source = direction === 'counterclockwise'
    ? [5, 0, 1, 2, 3, 4]
    : [1, 2, 3, 4, 5, 0]
  source.forEach((from, to) => {
    next[to] = court[from]
  })
  return next
}

export function useDemoVolleyballLineupController() {
  const leftTeam = reactive({ id: 'vb-left', name: '计算机队', members: LEFT_MEMBERS.map((item) => ({ ...item })) })
  const rightTeam = reactive({ id: 'vb-right', name: '电子队', members: RIGHT_MEMBERS.map((item) => ({ ...item })) })

  const info = reactive({ bestOf: 5, gamesToWin: 3, pointsToWin: 25, decidingPointsToWin: 15 })
  const tournamentInfo = reactive({ canOperateMatches: true })

  const loading = ref(false)
  const isError = ref(false)
  const errorText = ref('')
  const isReadOnly = ref(false)
  const lockDenied = ref(false)
  const lockDeniedMessage = ref('')
  const lockGuard = reactive({ maskMode: '', maskTitle: '', maskMessage: '', retryDisabled: false, retrying: false })

  const currentGameNo = ref(1)
  const draftServeSide = ref('left')
  const setupPage = ref('main')
  const editorMode = ref('idle')
  const pendingDecision = ref('')
  const confirmLineupLocked = ref(false)
  const shouldCollectReportMeta = ref(false)
  const canEditReportMeta = ref(false)
  const activeLiberoKey = ref('')
  const pendingMiddlePairIndexes = ref([])
  const selectedSlot = ref(-1)
  const draftActive = reactive({ side: '', index: 0 })

  const draftLeftCourt = ref(['L1', 'L2', 'L3', 'L4', 'L5', 'L6'])
  const draftRightCourt = ref(['R1', 'R2', 'R3', 'R4', 'R5', 'R6'])

  const draftLeftLiberoSetup = reactive({ libero1Id: '', libero2Id: '', pairIndexes: [] })
  const draftRightLiberoSetup = reactive({ libero1Id: '', libero2Id: '', pairIndexes: [] })

  const currentEditorTeam = computed(() => (setupPage.value === 'left' ? leftTeam : rightTeam))
  const leftTeamName = computed(() => leftTeam.name)
  const rightTeamName = computed(() => rightTeam.name)
  const isLiberoBindingPanelActive = computed(() => editorMode.value === 'bind')
  const canEditCurrentLineup = computed(() => !isReadOnly.value)
  const canPickRosterMember = computed(() => canEditCurrentLineup.value)
  const canRotateCurrentLineup = computed(() => canEditCurrentLineup.value)
  const reportMetaDraft = reactive({
    matchTimeText: '',
    chiefRefereeName: '',
    assistantRefereeName: '',
  })
  const currentEditorCourt = computed(() => (
    setupPage.value === 'left' ? draftLeftCourt.value : draftRightCourt.value
  ))
  const currentEditorLiberoSetup = computed(() => (
    setupPage.value === 'left' ? draftLeftLiberoSetup : draftRightLiberoSetup
  ))
  const currentEditorRosterMembers = computed(() => currentEditorTeam.value.members.slice())
  const currentEditorBenchMembers = computed(() => {
    const court = currentEditorCourt.value
    return currentEditorTeam.value.members.filter((item) => !court.includes(item.id))
  })
  const currentEditorMiddleBlockers = computed(() => {
    const court = currentEditorCourt.value
    return MIDDLE_INDEXES.map((index, order) => {
      const memberId = court[index] || ''
      const member = currentEditorTeam.value.members.find((item) => item.id === memberId) || null
      return {
        memberId,
        name: member ? member.name : '空位',
        jerseyNumber: member ? member.jerseyNumber : '--',
        orderNo: order + 1,
        liberoKey: order === 0 ? 'libero1Id' : 'libero2Id',
        liberoId: currentEditorLiberoSetup.value[order === 0 ? 'libero1Id' : 'libero2Id'],
      }
    })
  })

  const canSwapStartingSides = computed(() => Number(currentGameNo.value) === 1 || Number(currentGameNo.value) === Number(info.bestOf))

  function teamDraftCount(side) {
    const court = side === 'left' ? draftLeftCourt.value : draftRightCourt.value
    return court.filter(Boolean).length
  }

  function setDraftServeSide(side) {
    if (side !== 'left' && side !== 'right') return false
    draftServeSide.value = side
    return true
  }

  function openLineupEditor(side) {
    if (side !== 'left' && side !== 'right') return false
    setupPage.value = side
    editorMode.value = 'idle'
    selectedSlot.value = -1
    draftActive.side = side
    draftActive.index = 0
    activeLiberoKey.value = ''
    pendingMiddlePairIndexes.value = []
    return true
  }

  function backToSetupHome() {
    setupPage.value = 'main'
    editorMode.value = 'idle'
    selectedSlot.value = -1
    draftActive.side = ''
    draftActive.index = 0
    activeLiberoKey.value = ''
    pendingMiddlePairIndexes.value = []
    return true
  }

  function rotateCurrentEditorCourt(direction = 'clockwise') {
    if (setupPage.value !== 'left' && setupPage.value !== 'right') return false
    if (setupPage.value === 'left') draftLeftCourt.value = rotateCourt(draftLeftCourt.value, direction)
    else draftRightCourt.value = rotateCourt(draftRightCourt.value, direction)
    return true
  }

  function selectDraftSlot(index) {
    if (editorMode.value === 'selectPair') {
      if (!isMiddlePairSlot(index)) return false
      pendingMiddlePairIndexes.value = [1, 4]
      return true
    }
    if (editorMode.value === 'bind') return false
    draftActive.side = setupPage.value
    draftActive.index = Number(index)
    selectedSlot.value = Number(index)
    return true
  }

  function isMiddlePairSlot(index) {
    return MIDDLE_INDEXES.includes(Number(index))
  }

  function assignRosterMember(memberId) {
    if (editorMode.value === 'bind' && activeLiberoKey.value) {
      const setup = currentEditorLiberoSetup.value
      setup[activeLiberoKey.value] = memberId || ''
      setup.pairIndexes = pendingMiddlePairIndexes.value.slice()
      activeLiberoKey.value = ''
      return true
    }
    const side = setupPage.value
    const court = side === 'left' ? draftLeftCourt : draftRightCourt
    const activeIndex = draftActive.side === side
      ? draftActive.index
      : court.value.findIndex((item) => !item)
    const targetIndex = activeIndex >= 0 ? activeIndex : 0
    const next = court.value.slice()
    const existing = next.indexOf(memberId)
    if (existing >= 0) next[existing] = ''
    next[targetIndex] = memberId
    court.value = next
    draftActive.side = side
    draftActive.index = Math.min(5, targetIndex + 1)
    return true
  }

  function startLiberoSetup() {
    if (teamDraftCount(setupPage.value) < 6) {
      showUiToast('请先补齐首发六人')
      return false
    }
    editorMode.value = 'selectPair'
    pendingMiddlePairIndexes.value = []
    selectedSlot.value = -1
    return true
  }

  function confirmMiddlePair() {
    if (pendingMiddlePairIndexes.value.length !== 2) {
      showUiToast('请选择两名副攻')
      return false
    }
    editorMode.value = 'bind'
    return true
  }

  function activateLiberoSlot(key) {
    if (!key) return false
    activeLiberoKey.value = key
    editorMode.value = 'bind'
    return true
  }

  function resetCurrentEditorLiberoSetup() {
    const setup = currentEditorLiberoSetup.value
    setup.libero1Id = ''
    setup.libero2Id = ''
    setup.pairIndexes = []
    editorMode.value = 'idle'
    activeLiberoKey.value = ''
    pendingMiddlePairIndexes.value = []
    return true
  }

  function swapStartingSides() {
    if (!canSwapStartingSides.value) return false
    const left = leftTeam.members
    leftTeam.members = rightTeam.members
    rightTeam.members = left
    const leftName = leftTeam.name
    leftTeam.name = rightTeam.name
    rightTeam.name = leftName
    const leftId = leftTeam.id
    leftTeam.id = rightTeam.id
    rightTeam.id = leftId
    const leftCourt = draftLeftCourt.value
    draftLeftCourt.value = draftRightCourt.value
    draftRightCourt.value = leftCourt
    draftServeSide.value = draftServeSide.value === 'left' ? 'right' : 'left'
    return true
  }

  function verifyRefereePassword() {
    showUiToast('执裁验证通过')
    return true
  }

  function confirmLineup() {
    if (teamDraftCount('left') < 6 || teamDraftCount('right') < 6) {
      showUiToast('请先补齐双方首发站位')
      return false
    }
    confirmLineupLocked.value = true
    showUiToast('阵容已保存')
    setTimeout(() => {
      confirmLineupLocked.value = false
      uni.redirectTo({ url: '/pages/volleyball/scoreboard' })
    }, 500)
    return true
  }

  function confirmContinueDecision() {
    pendingDecision.value = ''
    return true
  }

  function cancelDecision() {
    pendingDecision.value = ''
    return true
  }

  function goToScoreboard() {
    uni.redirectTo({ url: '/pages/volleyball/scoreboard' })
    return true
  }

  function loadMatch() {
    return true
  }

  onLoad(() => {
    leftTeam.members = LEFT_MEMBERS.map((item) => ({ ...item }))
    rightTeam.members = RIGHT_MEMBERS.map((item) => ({ ...item }))
  })

  return {
    tournamentId: ref('mock-t-2'),
    matchId: ref('mock-vb-1'),
    info,
    tournamentInfo,
    loading,
    isError,
    errorText,
    isReadOnly,
    lockDenied,
    lockDeniedMessage,
    lockGuard,
    currentGameNo,
    draftServeSide,
    setupPage,
    editorMode,
    pendingDecision,
    confirmLineupLocked,
    shouldCollectReportMeta,
    canEditReportMeta,
    activeLiberoKey,
    pendingMiddlePairIndexes,
    selectedSlot,
    draftActive,
    leftTeam,
    rightTeam,
    draftLeftCourt,
    draftRightCourt,
    draftLeftLiberoSetup,
    draftRightLiberoSetup,
    currentEditorTeam,
    currentEditorCourt,
    currentEditorLiberoSetup,
    currentEditorRosterMembers,
    currentEditorBenchMembers,
    currentEditorMiddleBlockers,
    canSwapStartingSides,
    teamDraftCount,
    leftTeamName,
    rightTeamName,
    isLiberoBindingPanelActive,
    canEditCurrentLineup,
    canPickRosterMember,
    canRotateCurrentLineup,
    reportMetaDraft,
    state: {
      info,
      tournamentInfo,
      loading,
      isError,
      errorText,
      isReadOnly,
      lockDenied,
      lockDeniedMessage,
      lockGuard,
      currentGameNo,
      draftServeSide,
      setupPage,
      editorMode,
      pendingDecision,
      confirmLineupLocked,
      shouldCollectReportMeta,
      canEditReportMeta,
      activeLiberoKey,
      pendingMiddlePairIndexes,
      selectedSlot,
      draftActive,
      leftTeam,
      rightTeam,
      draftLeftCourt,
      draftRightCourt,
      draftLeftLiberoSetup,
      draftRightLiberoSetup,
      reportMetaDraft,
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
      startLiberoSetup,
      confirmMiddlePair,
      activateLiberoSlot,
      resetCurrentEditorLiberoSetup,
      swapStartingSides,
      confirmLineup,
      verifyRefereePassword,
      confirmContinueDecision,
      cancelDecision,
      goToScoreboard,
    },
  }
}
