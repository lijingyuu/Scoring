/**
 * P4 样张：四张战报的本地控制器（仅 demo 构建使用）。
 *
 * 与真实控制器保持同名字段与同名动作，页面模板不需要分支。
 * 可选 URL 参数（仅演示）：
 * - auth=1    以“未获执裁权限”进入，可走裁判验证
 * - signed=1  预置三/四处签名，触发自动封存提示
 * - sealed=1  以“已封存”只读状态进入
 */
import { computed, reactive, ref } from 'vue'
import { onLoad as uniOnLoad } from '@dcloudio/uni-app'
import { navigateBackOrHome } from '@/utils/back-navigation'
import {
  buildShareAppMessage as buildShareAppMessageContent,
  buildShareTimeline as buildShareTimelineContent,
} from '@/utils/share'
import {
  buildSignatureCaptureUrl,
  buildSignatureResultEvent,
  createSignatureEventKey,
} from '@/utils/signature-capture'

const MOCK_TOURNAMENT_NAME = '2026 秋季院系羽毛球赛'
const MOCK_LOCATION = '体育馆 1 号场'
const MOCK_DATE = '2026-11-28'

/** 手写签名样张（透明底黑色笔迹，240×72）。 */
const MOCK_SIGNATURE = 'data:image/png;base64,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'

function createMockTournamentInfo(overrides = {}) {
  return {
    id: 'mock-1',
    name: MOCK_TOURNAMENT_NAME,
    location: MOCK_LOCATION,
    canOperateMatches: true,
    archived: false,
    tournamentType: 0,
    knockoutSlots: 8,
    teamMatchTemplate: 1,
    ...overrides,
  }
}

function shareTitle(state) {
  const left = state.record?.left?.name || state.record?.leftTeam?.name
  const right = state.record?.right?.name || state.record?.rightTeam?.name
  if (left && right) return `比赛记录：${left} vs ${right}`
  return state.tournamentName ? `比赛记录 · ${state.tournamentName}` : 'Eunomia 比赛记录'
}

function sharePath(route, state) {
  if (!state.matchId) return '/pages/index/index'
  return route
    + '?tournamentId=' + encodeURIComponent(state.tournamentId)
    + '&matchId=' + encodeURIComponent(state.matchId)
    + (state.divisionId ? '&divisionId=' + encodeURIComponent(state.divisionId) : '')
}

/** 演示验收钩子：仅在 ?debug=1 时暴露，供自动化读取状态/触发动作。 */
function exposeDebugHook(state, actions, options) {
  if (String(options?.debug || '') !== '1') return
  const payload = { state, actions }
  try {
    if (typeof wx !== 'undefined') wx.__EUNOMIA_DEMO_REPORT__ = payload
  } catch (_) {
    // 某些基础库禁止给 wx 挂属性
  }
  try {
    if (typeof getApp === 'function') {
      const app = getApp()
      if (app) app.__EUNOMIA_DEMO_REPORT__ = payload
    }
  } catch (_) {
    // getApp 尚未就绪时忽略
  }
  if (typeof globalThis !== 'undefined') globalThis.__EUNOMIA_DEMO_REPORT__ = payload
}

function seedReport(state, options, targets) {  const authOff = String(options?.auth || '') === '1'
  const signed = String(options?.signed || '') === '1'
  const sealed = String(options?.sealed || '') === '1'
  if (authOff) state.tournamentInfo.canOperateMatches = false
  if (signed || sealed) {
    for (const key of targets) state.reportSignatures[key] = MOCK_SIGNATURE
    if (Object.prototype.hasOwnProperty.call(state, 'matchDateText')) state.matchDateText = MOCK_DATE
  }
  if (sealed) {
    state.reportState = { status: 'sealed', sealedAt: MOCK_DATE + ' 20:21', sealedBy: '王强' }
  } else if (signed && state.reportComplete && state.reportEditAllowed) {
    state.pendingDecision = 'confirm-seal'
  }
}

/** 羽毛球三张战报的共用动作（字段名与真实控制器一致）。 */
function createBadmintonActions(state, config) {
  const targets = config.targets
  const route = config.route

  function labelFor(target) {
    const found = targets.find((item) => item.key === target)
    return found ? found.label : ''
  }

  function signatureFor(target) {
    return state.reportSignatures[target] || ''
  }

  function clearAuthContext() {
    state.auth.pendingAction = ''
    state.auth.pendingSignTarget = ''
  }

  function openSignature(target) {
    if (state.signSaving) return
    if (state.isReportSealed) {
      state.notice = 'report-sealed'
      return
    }
    if (!state.reportEditAllowed) {
      openRefereeAuth('signature', target)
      return
    }
    if (signatureFor(target)) {
      uni.showToast({ title: '签名已确认，不能修改', icon: 'none' })
      return
    }
    const eventKey = createSignatureEventKey(target)
    uni.$once(buildSignatureResultEvent(eventKey), ({ dataUrl } = {}) => {
      if (dataUrl) saveSignatureDataUrl(target, dataUrl)
    })
    uni.navigateTo({ url: buildSignatureCaptureUrl({ eventKey, label: labelFor(target) }) })
  }

  function saveSignatureDataUrl(target, dataUrl) {
    if (state.signSaving) return
    state.signSaving = true
    state.reportSignatures[target] = dataUrl
    state.signSaving = false
    uni.showToast({ title: '签名已确认', icon: 'success' })
    promptSealReport()
  }

  function fillTodayDate() {
    if (state.isReportSealed) {
      state.notice = 'report-sealed'
      return
    }
    if (!state.reportEditAllowed) {
      openRefereeAuth('date')
      return
    }
    if (state.matchDateText) {
      uni.showToast({ title: '日期已确认，不能修改', icon: 'none' })
      return
    }
    state.matchDateText = MOCK_DATE
    uni.showToast({ title: '日期已确认', icon: 'success' })
    promptSealReport()
  }

  function promptSealReport(manual = false) {
    if (!state.reportComplete || state.isReportSealed || state.sealSaving || state.pendingDecision) return
    if (!state.reportEditAllowed) {
      if (manual) openRefereeAuth('seal')
      return
    }
    if (!manual && state.autoSealPromptDismissed) return
    state.pendingDecision = 'confirm-seal'
  }

  function confirmSealReport() {
    if (state.pendingDecision !== 'confirm-seal') return
    state.pendingDecision = ''
    return sealReport()
  }

  function deferSealReport() {
    if (state.pendingDecision !== 'confirm-seal') return
    state.pendingDecision = ''
    state.autoSealPromptDismissed = true
  }

  function sealReport() {
    if (state.sealSaving) return
    state.sealSaving = true
    state.reportState = { ...(state.reportState || {}), status: 'sealed', sealedAt: MOCK_DATE + ' 20:21', sealedBy: '王强' }
    state.sealSaving = false
    uni.showToast({ title: '战报已封存', icon: 'success' })
  }

  function openRefereeAuth(action = '', signTarget = '') {
    state.auth.pendingAction = action
    state.auth.pendingSignTarget = signTarget
    state.auth.active = true
  }

  function runPendingReportAction() {
    const action = state.auth.pendingAction
    const signTarget = state.auth.pendingSignTarget
    clearAuthContext()
    if (action === 'signature' && signTarget) openSignature(signTarget)
    if (action === 'date') fillTodayDate()
    if (action === 'seal') promptSealReport(true)
  }

  function doRefereeAuth(password) {
    if (!password) {
      uni.showToast({ title: '请输入裁判密码', icon: 'none' })
      return false
    }
    state.auth.loading = true
    state.tournamentInfo = { ...state.tournamentInfo, canOperateMatches: true }
    state.auth.loading = false
    state.auth.active = false
    uni.showToast({ title: '已获得现场执裁权限', icon: 'success' })
    runPendingReportAction()
    return true
  }

  function continueAfterLogin() {
    state.auth.needsLogin = false
    state.auth.active = true
  }

  function cancelLoginPrompt() {
    state.auth.needsLogin = false
    clearAuthContext()
  }

  function cancelRefereeAuth() {
    state.auth.active = false
    clearAuthContext()
  }

  function dismissNotice() {
    state.notice = ''
  }

  function goBack() {
    navigateBackOrHome({
      context: {
        tournamentId: state.tournamentId,
        tournamentType: state.record?.tournamentType ?? state.tournamentInfo?.tournamentType,
        divisionId: state.divisionId,
      },
    })
  }

  return {
    loadRecord: () => true,
    retry: () => true,
    openRefereeAuth,
    continueAfterLogin,
    cancelLoginPrompt,
    cancelRefereeAuth,
    doRefereeAuth,
    ensureReportEditable: () => state.reportEditAllowed,
    fillTodayDate,
    openSignature,
    saveSignatureDataUrl,
    promptSealReport,
    confirmSealReport,
    deferSealReport,
    sealReport,
    dismissNotice,
    goBack,
    buildShareAppMessage: () => buildShareAppMessageContent({
      title: () => shareTitle(state),
      path: () => sharePath(route, state),
    }),
    buildShareTimeline: () => buildShareTimelineContent({
      title: () => shareTitle(state),
      path: () => sharePath(route, state),
    }),
  }
}

/* ---------------- 个人赛 ---------------- */

export function useDemoIndividualRecordController() {
  const state = reactive({
    matchId: 'mock-individual',
    tournamentId: 'mock-1',
    divisionId: 'mock-div-1',
    divisionType: 0,
    tournamentName: MOCK_TOURNAMENT_NAME,
    tournamentInfo: createMockTournamentInfo(),
    stageText: '淘汰赛 4 进 2',
    matchDateText: MOCK_DATE,
    loading: false,
    error: '',
    record: {
      tournamentId: 'mock-1',
      divisionId: 'mock-div-1',
      tournamentName: MOCK_TOURNAMENT_NAME,
      left: {
        id: 'p1',
        name: '张伟',
        members: [{ id: 'p1', name: '张伟', jerseyNumber: '1' }],
      },
      right: {
        id: 'p2',
        name: '李四',
        members: [{ id: 'p2', name: '李四', jerseyNumber: '4' }],
      },
      gameScores: [
        { gameNo: 1, leftScore: 21, rightScore: 18, winnerSide: 'left' },
        { gameNo: 2, leftScore: 21, rightScore: 15, winnerSide: 'left' },
      ],
      leftGameWins: 2,
      rightGameWins: 0,
      winnerSide: 'left',
      bestOf: 3,
      gamesToWin: 2,
      pointsToWin: 21,
      capPoint: 30,
      enableDeuce: true,
      playerCountPerParticipant: 1,
    },
    reportState: { status: 'draft', sealedAt: '', sealedBy: '' },
    reportSignatures: { leftPlayer: '', rightPlayer: '', referee: '' },
    auth: { active: false, needsLogin: false, loading: false, pendingAction: '', pendingSignTarget: '' },
    signSaving: false,
    sealSaving: false,
    autoSealPromptDismissed: false,
    pendingDecision: '',
    notice: '',
  })

  state.gameScores = computed(() => (
    [...(state.record?.gameScores || [])].sort((a, b) => Number(a.gameNo) - Number(b.gameNo))
  ))
  state.leftGameWins = computed(() => Number(state.record?.leftGameWins || 0))
  state.rightGameWins = computed(() => Number(state.record?.rightGameWins || 0))
  state.isReportSealed = computed(() => state.reportState?.status === 'sealed')
  state.reportEditAllowed = computed(() => !!state.tournamentInfo?.canOperateMatches && !state.tournamentInfo?.archived)
  state.reportComplete = computed(() => (
    !!state.reportSignatures.leftPlayer
    && !!state.reportSignatures.rightPlayer
    && !!state.reportSignatures.referee
    && !!state.matchDateText
  ))
  state.winnerSide = computed(() => state.record?.winnerSide || '')
  state.effectiveTournamentType = computed(() => state.divisionType)
  state.isDoublesRecord = computed(() => Number(state.record?.playerCountPerParticipant || 1) === 2)
  state.rule = computed(() => ({
    bestOf: Number(state.record?.bestOf || 0),
    gamesToWin: Number(state.record?.gamesToWin || 0),
    pointsToWin: Number(state.record?.pointsToWin || 0),
    capPoint: Number(state.record?.capPoint || 0),
    enableDeuce: state.record?.enableDeuce !== false,
  }))
  state.shareTitle = computed(() => shareTitle(state))
  state.sharePath = computed(() => sharePath('/pages/tournament/individual-record', state))

  const actions = createBadmintonActions(state, {
    route: '/pages/tournament/individual-record',
    targets: [
      { key: 'leftPlayer', label: '左方选手' },
      { key: 'rightPlayer', label: '右方选手' },
      { key: 'referee', label: '裁判' },
    ],
  })
  actions.participantMembers = (side) => {
    if (!state.isDoublesRecord) return []
    return Array.isArray(state.record?.[side]?.members) ? state.record[side].members : []
  }

  function onLoad(options = {}) {
    seedReport(state, options, ['leftPlayer', 'rightPlayer', 'referee'])
    exposeDebugHook(state, actions, options)
  }

  return { state, actions, onLoad, onBackPress: () => actions.goBack() }
}

/* ---------------- 团体赛 ---------------- */

export function useDemoTeamRecordController() {
  const state = reactive({
    matchId: 'mock-team',
    tournamentId: 'mock-1',
    divisionId: 'mock-div-1',
    tournamentName: MOCK_TOURNAMENT_NAME,
    tournamentInfo: createMockTournamentInfo(),
    stageText: '小组赛 A 组',
    matchDateText: MOCK_DATE,
    loading: false,
    error: '',
    record: {
      tournamentId: 'mock-1',
      divisionId: 'mock-div-1',
      tournamentType: 0,
      teamMatchTemplate: 1,
      winnerSide: 'left',
      leftTeam: {
        id: 't1',
        name: '计算机学院',
        members: [{ id: 'm1', name: '张伟', jerseyNumber: '7' }, { id: 'm2', name: '王强', jerseyNumber: '9' }],
      },
      rightTeam: {
        id: 't2',
        name: '软件学院',
        members: [{ id: 'm3', name: '李四', jerseyNumber: '3' }, { id: 'm4', name: '赵敏', jerseyNumber: '6' }],
      },
      items: [
        {
          id: 'item-1',
          displayOrder: 1,
          itemCode: 'MD',
          itemName: '男子双打',
          leftMembers: [{ name: '张伟', jerseyNumber: '7' }, { name: '王强', jerseyNumber: '9' }],
          rightMembers: [{ name: '李四', jerseyNumber: '3' }, { name: '赵敏', jerseyNumber: '6' }],
          winnerSide: 'left',
          childScoreDisplay: '21:18 / 21:16',
          childLeftGameWins: 2,
          childRightGameWins: 0,
        },
        {
          id: 'item-2',
          displayOrder: 2,
          itemCode: 'WD',
          itemName: '女子双打',
          leftMembers: [{ name: '陈晨', jerseyNumber: '2' }, { name: '孙悦', jerseyNumber: '5' }],
          rightMembers: [{ name: '周琳', jerseyNumber: '1' }, { name: '吴倩', jerseyNumber: '8' }],
          winnerSide: 'right',
          childScoreDisplay: '19:21 / 21:17 / 18:21',
          childLeftGameWins: 1,
          childRightGameWins: 2,
        },
        {
          id: 'item-3',
          displayOrder: 3,
          itemCode: 'XD',
          itemName: '混合双打',
          leftMembers: [{ name: '张伟', jerseyNumber: '7' }, { name: '陈晨', jerseyNumber: '2' }],
          rightMembers: [{ name: '李四', jerseyNumber: '3' }, { name: '周琳', jerseyNumber: '1' }],
          winnerSide: 'left',
          childScoreDisplay: '21:14 / 21:19',
          childLeftGameWins: 2,
          childRightGameWins: 0,
        },
      ],
    },
    reportState: { status: 'draft', sealedAt: '', sealedBy: '' },
    reportSignatures: { leftCaptain: '', rightCaptain: '', referee: '' },
    auth: { active: false, needsLogin: false, loading: false, pendingAction: '', pendingSignTarget: '' },
    signSaving: false,
    sealSaving: false,
    autoSealPromptDismissed: false,
    pendingDecision: '',
    notice: '',
  })

  state.sortedItems = computed(() => (
    [...(state.record?.items || [])].sort((a, b) => Number(a.displayOrder) - Number(b.displayOrder))
  ))
  state.leftTeamWins = computed(() => state.sortedItems.filter((item) => item.winnerSide === 'left').length)
  state.rightTeamWins = computed(() => state.sortedItems.filter((item) => item.winnerSide === 'right').length)
  state.teamMatchTemplate = computed(() => Number(state.record?.teamMatchTemplate || 0))
  state.isReportSealed = computed(() => state.reportState?.status === 'sealed')
  state.reportEditAllowed = computed(() => !!state.tournamentInfo?.canOperateMatches && !state.tournamentInfo?.archived)
  state.reportComplete = computed(() => (
    !!state.reportSignatures.leftCaptain
    && !!state.reportSignatures.rightCaptain
    && !!state.reportSignatures.referee
    && !!state.matchDateText
  ))
  state.winnerSide = computed(() => state.record?.winnerSide || '')
  state.shareTitle = computed(() => shareTitle(state))
  state.sharePath = computed(() => sharePath('/pages/tournament/team-record', state))

  const actions = createBadmintonActions(state, {
    route: '/pages/tournament/team-record',
    targets: [
      { key: 'leftCaptain', label: 'A队队长' },
      { key: 'rightCaptain', label: 'B队队长' },
      { key: 'referee', label: '裁判' },
    ],
  })

  function onLoad(options = {}) {
    seedReport(state, options, ['leftCaptain', 'rightCaptain', 'referee'])
    exposeDebugHook(state, actions, options)
  }

  return { state, actions, onLoad, onBackPress: () => actions.goBack() }
}

/* ---------------- 接力赛 ---------------- */

export function useDemoRelayRecordController() {
  const state = reactive({
    matchId: 'mock-relay',
    tournamentId: 'mock-1',
    divisionId: 'mock-div-1',
    tournamentName: MOCK_TOURNAMENT_NAME,
    tournamentInfo: createMockTournamentInfo(),
    stageText: '淘汰赛 8 进 4',
    matchDateText: MOCK_DATE,
    loading: false,
    error: '',
    record: {
      tournamentId: 'mock-1',
      divisionId: 'mock-div-1',
      tournamentType: 0,
      winnerSide: 'left',
      relayBaseScore: 10,
      relayTargetScore: 40,
      relayMemberCount: 2,
      scoreDisplay: '累计得分',
      leftTeam: { id: 't1', name: '计算机学院', members: [] },
      rightTeam: { id: 't2', name: '软件学院', members: [] },
      items: [
        {
          id: 'seg-1',
          displayOrder: 1,
          leftMembers: [{ name: '张伟', jerseyNumber: '7' }, { name: '王强', jerseyNumber: '9' }],
          rightMembers: [{ name: '李四', jerseyNumber: '3' }, { name: '赵敏', jerseyNumber: '6' }],
        },
        {
          id: 'seg-2',
          displayOrder: 2,
          leftMembers: [{ name: '陈晨', jerseyNumber: '2' }, { name: '孙悦', jerseyNumber: '5' }],
          rightMembers: [{ name: '周琳', jerseyNumber: '1' }, { name: '吴倩', jerseyNumber: '8' }],
        },
        {
          id: 'seg-3',
          displayOrder: 3,
          leftMembers: [{ name: '张伟', jerseyNumber: '7' }, { name: '陈晨', jerseyNumber: '2' }],
          rightMembers: [{ name: '李四', jerseyNumber: '3' }, { name: '周琳', jerseyNumber: '1' }],
        },
        {
          id: 'seg-4',
          displayOrder: 4,
          leftMembers: [{ name: '王强', jerseyNumber: '9' }, { name: '孙悦', jerseyNumber: '5' }],
          rightMembers: [{ name: '赵敏', jerseyNumber: '6' }, { name: '吴倩', jerseyNumber: '8' }],
        },
      ],
    },
    matchRecord: {
      pointsToWin: 10,
      winnerSide: 'left',
      gameScores: [
        { gameNo: 1, leftScore: 10, rightScore: 7, winnerSide: 'left' },
        { gameNo: 2, leftScore: 20, rightScore: 18, winnerSide: 'left' },
        { gameNo: 3, leftScore: 31, rightScore: 26, winnerSide: 'left' },
        { gameNo: 4, leftScore: 40, rightScore: 35, winnerSide: 'left' },
      ],
    },
    reportState: { status: 'draft', sealedAt: '', sealedBy: '' },
    reportSignatures: { leftCaptain: '', rightCaptain: '', referee: '' },
    auth: { active: false, needsLogin: false, loading: false, pendingAction: '', pendingSignTarget: '' },
    signSaving: false,
    sealSaving: false,
    autoSealPromptDismissed: false,
    pendingDecision: '',
    notice: '',
  })

  state.sortedItems = computed(() => (
    [...(state.record?.items || [])].sort((a, b) => Number(a.displayOrder) - Number(b.displayOrder))
  ))
  state.relayScoresBySegment = computed(() => {
    const scores = Array.isArray(state.matchRecord?.gameScores) ? state.matchRecord.gameScores : []
    if (scores.length < state.sortedItems.length) return {}
    return scores.reduce((result, score) => {
      const gameNo = Number(score?.gameNo || 0)
      if (gameNo > 0) result[gameNo] = score
      return result
    }, {})
  })
  state.finalRelayScore = computed(() => {
    const scores = [...(state.matchRecord?.gameScores || [])]
    scores.sort((a, b) => Number(a.gameNo) - Number(b.gameNo))
    return scores.length ? scores[scores.length - 1] : null
  })
  state.leftTotalScore = computed(() => Number(state.finalRelayScore?.leftScore || 0))
  state.rightTotalScore = computed(() => Number(state.finalRelayScore?.rightScore || 0))
  state.isReportSealed = computed(() => state.reportState?.status === 'sealed')
  state.reportEditAllowed = computed(() => !!state.tournamentInfo?.canOperateMatches && !state.tournamentInfo?.archived)
  state.reportComplete = computed(() => (
    !!state.reportSignatures.leftCaptain
    && !!state.reportSignatures.rightCaptain
    && !!state.reportSignatures.referee
    && !!state.matchDateText
  ))
  state.winnerSide = computed(() => state.matchRecord?.winnerSide || state.record?.winnerSide || '')
  state.shareTitle = computed(() => shareTitle(state))
  state.sharePath = computed(() => sharePath('/pages/tournament/relay-record', state))

  function segmentScore(item) {
    return state.relayScoresBySegment[Number(item?.displayOrder || 0)] || null
  }

  function segmentTarget(item) {
    const order = Math.max(1, Number(item?.displayOrder || 1))
    const base = Number(state.record?.relayBaseScore || state.matchRecord?.pointsToWin || 10)
    const total = Number(state.record?.relayTargetScore || base * state.sortedItems.length)
    return Math.min(base * order, total)
  }

  function segmentWinnerSide(item) {
    const score = segmentScore(item)
    if (!score) return ''
    const target = segmentTarget(item)
    const left = Number(score.leftScore || 0)
    const right = Number(score.rightScore || 0)
    if (left >= target && right < target) return 'left'
    if (right >= target && left < target) return 'right'
    if (left >= target && right >= target) {
      if (left > right) return 'left'
      if (right > left) return 'right'
    }
    return ''
  }

  function segmentDelta(item) {
    const current = segmentScore(item)
    if (!current) return null
    const order = Number(item?.displayOrder || 0)
    const prev = state.relayScoresBySegment[order - 1]
    return {
      left: Number(current.leftScore || 0) - Number(prev?.leftScore || 0),
      right: Number(current.rightScore || 0) - Number(prev?.rightScore || 0),
    }
  }

  const actions = createBadmintonActions(state, {
    route: '/pages/tournament/relay-record',
    targets: [
      { key: 'leftCaptain', label: 'A队队长' },
      { key: 'rightCaptain', label: 'B队队长' },
      { key: 'referee', label: '裁判' },
    ],
  })
  Object.assign(actions, { segmentScore, segmentTarget, segmentWinnerSide, segmentDelta })

  function onLoad(options = {}) {
    seedReport(state, options, ['leftCaptain', 'rightCaptain', 'referee'])
    exposeDebugHook(state, actions, options)
  }

  return { state, actions, onLoad, onBackPress: () => actions.goBack() }
}

/* ---------------- 排球 ---------------- */

const VB_A_ROTATION = [1, 2, 3, 4, 5, 6].map((slotIndex) => ({
  slotIndex,
  primaryJerseyNumber: String(slotIndex),
  secondaryJerseyNumber: '',
  slashed: false,
}))

const VB_B_ROTATION = [1, 2, 3, 4, 5, 6].map((slotIndex) => ({
  slotIndex,
  primaryJerseyNumber: String(slotIndex),
  secondaryJerseyNumber: slotIndex === 1 ? '8' : '',
  slashed: slotIndex === 1,
}))

export function useDemoVolleyballRecordController() {
  const loading = ref(false)
  const isError = ref(false)
  const errorText = ref('')
  const matchId = ref('mock-volleyball')
  const divisionId = ref('mock-vb-div')
  const reportState = ref({ status: 'draft', sealedAt: '', sealedBy: '' })
  const tournamentInfo = ref(createMockTournamentInfo({
    id: 'mock-2',
    name: '2026 院系排球联赛 · 女子组',
    tournamentType: 2,
  }))
  const record = ref({
    tournamentId: 'mock-2',
    divisionId: 'mock-vb-div',
    divisionName: '女子组',
    roundNum: 2,
    bestOf: 5,
    winnerSide: 'left',
    reportMeta: {
      reportState: { status: 'draft', sealedAt: '', sealedBy: '' },
      reportSignatures: {
        leftParticipant: '',
        rightParticipant: '',
        chiefReferee: '',
        assistantReferee: '',
      },
    },
    reportRender: {
      header: {
        tournamentName: '2026 院系排球联赛 · 女子组',
        matchTypeLabel: '女子组 · 半决赛',
        matchTimeText: '2026-11-29 15:20',
        leftTeamName: '计算机学院',
        rightTeamName: '软件学院',
        teamSummaryText: 'A队：计算机学院 / B队：软件学院',
        leftGameWins: 2,
        rightGameWins: 1,
        scoreWinnerText: 'A队获胜',
        scoreSummaryText: 'A队 2:1 B队，A队获胜',
        gameScores: [
          { gameNo: 1, leftScore: 25, rightScore: 21 },
          { gameNo: 2, leftScore: 22, rightScore: 25 },
          { gameNo: 3, leftScore: 25, rightScore: 19 },
        ],
      },
      roster: {
        leftRows: [
          [
            { id: 'a1', name: '张伟', jerseyNumber: '1', captain: true, libero: false },
            { id: 'a2', name: '王强', jerseyNumber: '2', captain: false, libero: false },
            { id: 'a3', name: '陈晨', jerseyNumber: '3', captain: false, libero: false },
            { id: 'a4', name: '孙悦', jerseyNumber: '4', captain: false, libero: false },
            { id: 'a5', name: '周琳', jerseyNumber: '5', captain: false, libero: false },
            { id: 'a6', name: '吴倩', jerseyNumber: '6', captain: false, libero: false },
          ],
          [
            { id: 'a7', name: '郑爽', jerseyNumber: '7', captain: false, libero: false },
            { id: 'a8', name: '冯磊', jerseyNumber: '8', captain: false, libero: false },
            { id: 'a9', name: '蒋欣', jerseyNumber: '9', captain: false, libero: true },
            { id: 'a10', name: '韩雪', jerseyNumber: '10', captain: false, libero: false },
            { id: 'a11', name: '杨帆', jerseyNumber: '11', captain: false, libero: false },
            { id: 'a12', name: '朱婷', jerseyNumber: '12', captain: false, libero: false },
          ],
          [
            { id: 'a13', name: '许静', jerseyNumber: '13', captain: false, libero: false },
            { id: 'a14', name: '何俊', jerseyNumber: '14', captain: false, libero: false },
          ],
        ],
        rightRows: [
          [
            { id: 'b1', name: '李四', jerseyNumber: '1', captain: true, libero: false },
            { id: 'b2', name: '赵敏', jerseyNumber: '2', captain: false, libero: false },
            { id: 'b3', name: '林一', jerseyNumber: '3', captain: false, libero: false },
            { id: 'b4', name: '何佳', jerseyNumber: '4', captain: false, libero: false },
            { id: 'b5', name: '徐乐', jerseyNumber: '5', captain: false, libero: false },
            { id: 'b6', name: '马可', jerseyNumber: '6', captain: false, libero: false },
          ],
          [
            { id: 'b7', name: '高远', jerseyNumber: '7', captain: false, libero: false },
            { id: 'b8', name: '罗云', jerseyNumber: '8', captain: false, libero: true },
          ],
        ],
      },
      coinTossBlocks: [
        { gameNo: 1, label: '第 1 局', text: '猜边结果：计算机学院发球，软件学院选边' },
      ],
      games: [
        {
          gameNo: 1,
          played: true,
          title: '第 1 局',
          leftTeamLabel: '计算机学院',
          rightTeamLabel: '软件学院',
          leftRotationGrid: VB_A_ROTATION,
          rightRotationGrid: VB_B_ROTATION,
          timeoutLines: ['计算机学院暂停 8:7', '软件学院暂停 16:14'],
        },
        {
          gameNo: 2,
          played: true,
          title: '第 2 局',
          leftTeamLabel: '计算机学院',
          rightTeamLabel: '软件学院',
          leftRotationGrid: VB_A_ROTATION,
          rightRotationGrid: VB_B_ROTATION,
          timeoutLines: ['软件学院暂停 12:10'],
        },
        {
          gameNo: 3,
          played: true,
          title: '第 3 局',
          leftTeamLabel: '计算机学院',
          rightTeamLabel: '软件学院',
          leftRotationGrid: VB_A_ROTATION,
          rightRotationGrid: VB_B_ROTATION,
          timeoutLines: ['计算机学院暂停 22:21'],
        },
      ],
      signatures: {
        aCaptainLabel: 'A队队长',
        bCaptainLabel: 'B队队长',
        chiefRefereeLabel: '主裁',
        assistantRefereeLabel: '副裁',
        chiefRefereeName: '王强',
        assistantRefereeName: '赵敏',
      },
    },
    lineupSnapshots: [
      { gameNo: 1, serveSide: 'left' },
      { gameNo: 2, serveSide: 'right' },
      { gameNo: 3, serveSide: 'left' },
    ],
    events: [
      {
        eventSeq: 1,
        eventType: 'side_switch',
        gameNo: 2,
        leftScore: 0,
        rightScore: 0,
        payloadJson: JSON.stringify({ reason: 'between_games', screenLeftParticipantSide: 'right' }),
      },
      {
        eventSeq: 2,
        eventType: 'side_switch',
        gameNo: 3,
        leftScore: 0,
        rightScore: 0,
        payloadJson: JSON.stringify({ reason: 'between_games', screenLeftParticipantSide: 'left' }),
      },
    ],
  })

  const authLoading = ref(false)
  const signSaving = ref(false)
  const sealSaving = ref(false)
  const pendingAction = ref('')
  const pendingSignTarget = ref('')
  const pendingDecision = ref('')

  const leftCaptainSignature = ref('')
  const rightCaptainSignature = ref('')
  const chiefRefereeSignature = ref('')
  const assistantRefereeSignature = ref('')

  const header = computed(() => record.value?.reportRender?.header || {})
  const roster = computed(() => record.value?.reportRender?.roster || { leftRows: [[]], rightRows: [[]] })
  const renderGames = computed(() => record.value?.reportRender?.games || [])
  const signatures = computed(() => record.value?.reportRender?.signatures || {})
  const coinTossBlocks = computed(() => record.value?.reportRender?.coinTossBlocks || [])
  const fixedScores = computed(() => header.value?.gameScores || [])
  const isReportSealed = computed(() => reportState.value?.status === 'sealed')
  const reportComplete = computed(() => (
    !!leftCaptainSignature.value
    && !!rightCaptainSignature.value
    && !!chiefRefereeSignature.value
    && !!assistantRefereeSignature.value
  ))
  const reportEditAllowed = computed(() => !!tournamentInfo.value?.canOperateMatches && !tournamentInfo.value?.archived)
  const shareTitle = computed(() => {
    const left = header.value?.leftTeamName
    const right = header.value?.rightTeamName
    if (left && right) return `比赛记录：${left} vs ${right}`
    return 'Eunomia 比赛记录'
  })
  const sharePath = computed(() => (
    '/pages/volleyball/record'
    + '?tournamentId=' + encodeURIComponent(record.value?.tournamentId || '')
    + '&matchId=' + encodeURIComponent(matchId.value)
    + (divisionId.value ? '&divisionId=' + encodeURIComponent(divisionId.value) : '')
  ))

  function signatureValueForTarget(target) {
    if (target === 'leftCaptain') return leftCaptainSignature.value
    if (target === 'rightCaptain') return rightCaptainSignature.value
    if (target === 'chiefReferee') return chiefRefereeSignature.value
    if (target === 'assistantReferee') return assistantRefereeSignature.value
    return ''
  }

  function signLabelForTarget(target) {
    if (target === 'leftCaptain') return signatures.value.aCaptainLabel || 'A队队长'
    if (target === 'rightCaptain') return signatures.value.bCaptainLabel || 'B队队长'
    if (target === 'chiefReferee') return signatures.value.chiefRefereeLabel || '主裁'
    if (target === 'assistantReferee') return signatures.value.assistantRefereeLabel || '副裁'
    return ''
  }

  function startSignatureCapture(target) {
    if (signSaving.value) return { ok: false, reason: 'saving' }
    if (isReportSealed.value) return { ok: false, reason: 'sealed' }
    if (!reportEditAllowed.value) {
      pendingAction.value = 'signature'
      pendingSignTarget.value = target
      return { ok: false, reason: 'auth-required' }
    }
    if (signatureValueForTarget(target)) {
      uni.showToast({ title: '签名已确认，不能修改', icon: 'none' })
      return { ok: false, reason: 'already-signed' }
    }
    const eventKey = createSignatureEventKey(target)
    uni.$once(buildSignatureResultEvent(eventKey), ({ dataUrl } = {}) => {
      if (dataUrl) saveSignatureDataUrl(target, dataUrl)
    })
    uni.navigateTo({ url: buildSignatureCaptureUrl({ eventKey, label: signLabelForTarget(target) }) })
    return { ok: true, reason: '' }
  }

  function saveSignatureDataUrl(target, dataUrl) {
    if (signSaving.value) return false
    signSaving.value = true
    if (target === 'leftCaptain') leftCaptainSignature.value = dataUrl
    if (target === 'rightCaptain') rightCaptainSignature.value = dataUrl
    if (target === 'chiefReferee') chiefRefereeSignature.value = dataUrl
    if (target === 'assistantReferee') assistantRefereeSignature.value = dataUrl
    signSaving.value = false
    uni.showToast({ title: '签名已确认', icon: 'success' })
    if (reportComplete.value && !isReportSealed.value) {
      if (reportEditAllowed.value) pendingDecision.value = 'confirm-seal'
      else pendingAction.value = 'seal'
    }
    return true
  }

  function requestSealReport() {
    if (!reportComplete.value) return { ok: false, reason: 'incomplete' }
    if (isReportSealed.value) return { ok: false, reason: 'sealed' }
    if (sealSaving.value) return { ok: false, reason: 'saving' }
    if (!reportEditAllowed.value) {
      pendingAction.value = 'seal'
      return { ok: false, reason: 'auth-required' }
    }
    pendingDecision.value = 'confirm-seal'
    return { ok: false, reason: 'confirm-required' }
  }

  function confirmSealReport() {
    if (pendingDecision.value !== 'confirm-seal') return { ok: false, reason: 'no-pending-decision' }
    pendingDecision.value = ''
    sealReport()
    return { ok: true, reason: '' }
  }

  function cancelDecision() {
    if (!pendingDecision.value) return false
    pendingDecision.value = ''
    return true
  }

  function sealReport() {
    if (sealSaving.value) return false
    sealSaving.value = true
    reportState.value = { status: 'sealed', sealedAt: MOCK_DATE + ' 16:05', sealedBy: '王强' }
    sealSaving.value = false
    uni.showToast({ title: '战报已封存', icon: 'success' })
    return true
  }

  function cancelPendingAction() {
    if (!pendingAction.value) return false
    pendingAction.value = ''
    pendingSignTarget.value = ''
    return true
  }

  function resumePendingAction() {
    const action = pendingAction.value
    const target = pendingSignTarget.value
    pendingAction.value = ''
    pendingSignTarget.value = ''
    if (action === 'signature' && target) {
      startSignatureCapture(target)
      return true
    }
    if (action === 'seal') {
      requestSealReport()
      return true
    }
    return false
  }

  async function beginRefereeAuth(action = '', signTarget = '') {
    pendingAction.value = action
    pendingSignTarget.value = signTarget
    return true
  }

  async function verifyRefereePassword(password) {
    if (!password) {
      uni.showToast({ title: '请输入裁判密码', icon: 'none' })
      return false
    }
    authLoading.value = true
    tournamentInfo.value = { ...tournamentInfo.value, canOperateMatches: true }
    authLoading.value = false
    uni.showToast({ title: '已获得现场执裁权限', icon: 'success' })
    resumePendingAction()
    return true
  }

  function applyReportSignatures(value) {
    leftCaptainSignature.value = String(value?.leftParticipant || '').trim()
    rightCaptainSignature.value = String(value?.rightParticipant || '').trim()
    chiefRefereeSignature.value = String(value?.chiefReferee || '').trim()
    assistantRefereeSignature.value = String(value?.assistantReferee || '').trim()
  }

  function refreshReportState() {
    return record.value
  }

  function loadRecord() {
    return true
  }

  function goBack() {
    navigateBackOrHome({
      context: {
        tournamentId: record.value?.tournamentId || '',
        tournamentType: tournamentInfo.value?.tournamentType,
        divisionId: divisionId.value,
      },
    })
  }

  function seedVolleyball(options = {}) {
    const signed = String(options.signed || '') === '1'
    const sealed = String(options.sealed || '') === '1'
    if (signed || sealed) {
      leftCaptainSignature.value = MOCK_SIGNATURE
      rightCaptainSignature.value = MOCK_SIGNATURE
      chiefRefereeSignature.value = MOCK_SIGNATURE
      assistantRefereeSignature.value = MOCK_SIGNATURE
    }
    if (sealed) {
      reportState.value = { status: 'sealed', sealedAt: MOCK_DATE + ' 16:05', sealedBy: '王强' }
    } else if (signed && reportComplete.value && reportEditAllowed.value) {
      pendingDecision.value = 'confirm-seal'
    }
  }

  const api = {
    state: {
      loading,
      isError,
      errorText,
      matchId,
      divisionId,
      record,
      reportState,
      tournamentInfo,
      header,
      roster,
      renderGames,
      signatures,
      coinTossBlocks,
      fixedScores,
      isReportSealed,
      reportComplete,
      reportEditAllowed,
      authLoading,
      signSaving,
      sealSaving,
      pendingAction,
      pendingSignTarget,
      pendingDecision,
      leftCaptainSignature,
      rightCaptainSignature,
      chiefRefereeSignature,
      assistantRefereeSignature,
      shareTitle,
      sharePath,
    },
    actions: {
      loadRecord,
      refreshReportState,
      startSignatureCapture,
      saveSignatureDataUrl,
      requestSealReport,
      confirmSealReport,
      cancelDecision,
      sealReport,
      cancelPendingAction,
      resumePendingAction,
      beginRefereeAuth,
      verifyRefereePassword,
      applyReportSignatures,
      goBack,
    },
    loading,
    isError,
    errorText,
    matchId,
    divisionId,
    record,
    reportState,
    tournamentInfo,
    header,
    roster,
    renderGames,
    signatures,
    coinTossBlocks,
    fixedScores,
    isReportSealed,
    reportComplete,
    reportEditAllowed,
    authLoading,
    signSaving,
    sealSaving,
    pendingAction,
    pendingSignTarget,
    pendingDecision,
    leftCaptainSignature,
    rightCaptainSignature,
    chiefRefereeSignature,
    assistantRefereeSignature,
    shareTitle,
    sharePath,
  }

  uniOnLoad((options = {}) => {
    seedVolleyball(options)
    exposeDebugHook(api.state, api.actions, options)
  })

  return api
}
