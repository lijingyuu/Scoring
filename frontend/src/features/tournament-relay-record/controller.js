/**
 * 接力赛记录/战报（pages/tournament/relay-record）无头控制器。
 *
 * 保留：路由参数、名单与比赛记录加载、每段比分/分差/段胜方、队长与裁判签名、
 * 裁判验证（含未登录引导）、封存与修改权限、分享内容、返回赛程导航。
 * 不保留：纸张版式、样式、纯展示文案。
 */
import { computed, reactive } from 'vue'
import { ensureAuth, guardProfileBeforeAction, needsInteractiveLogin } from '@/store/auth'
import {
  buildShareAppMessage as buildShareAppMessageContent,
  buildShareTimeline as buildShareTimelineContent,
} from '@/utils/share'
import { request } from '@/utils/request'
import {
  buildSignatureCaptureUrl,
  buildSignatureResultEvent,
  createSignatureEventKey,
} from '@/utils/signature-capture'
import { canNavigateBack, navigateBackOrHome } from '@/utils/back-navigation'
import { navigateToTournamentSchedule } from '@/pages/tournament/tournament-navigation'

export function useTournamentRelayRecordController() {
  const state = reactive({
    matchId: '',
    tournamentId: '',
    divisionId: '',
    tournamentName: '',
    tournamentInfo: {},
    stageText: '',
    matchDateText: '',
    loading: true,
    error: '',
    record: { leftTeam: {}, rightTeam: {}, items: [] },
    matchRecord: { gameScores: [] },
    reportState: { status: 'draft', sealedAt: '', sealedBy: '' },
    reportSignatures: {
      leftCaptain: '',
      rightCaptain: '',
      referee: '',
    },
    auth: {
      /** 需要输入裁判密码 */
      active: false,
      /** 需要先完成登录（原登录引导弹窗的语义状态） */
      needsLogin: false,
      loading: false,
      pendingAction: '',
      pendingSignTarget: '',
    },
    signSaving: false,
    sealSaving: false,
    autoSealPromptDismissed: false,
    /** '' | 'confirm-seal' */
    pendingDecision: '',
    /** '' | 'report-sealed' */
    notice: '',
  })

  state.sortedItems = computed(() => {
    const items = Array.isArray(state.record?.items) ? state.record.items : []
    return [...items].sort((a, b) => Number(a.displayOrder || 0) - Number(b.displayOrder || 0))
  })
  state.relayScoresBySegment = computed(() => {
    const scores = Array.isArray(state.matchRecord?.gameScores) ? state.matchRecord.gameScores : []
    if (scores.length < state.sortedItems.length) {
      return {}
    }
    return scores.reduce((result, score) => {
      const gameNo = Number(score?.gameNo || 0)
      if (gameNo > 0) result[gameNo] = score
      return result
    }, {})
  })
  state.finalRelayScore = computed(() => {
    const scores = Array.isArray(state.matchRecord?.gameScores) ? [...state.matchRecord.gameScores] : []
    scores.sort((left, right) => Number(left?.gameNo || 0) - Number(right?.gameNo || 0))
    return scores.length ? scores[scores.length - 1] : null
  })
  state.leftTotalScore = computed(() => Number(state.finalRelayScore?.leftScore || 0))
  state.rightTotalScore = computed(() => Number(state.finalRelayScore?.rightScore || 0))
  state.isReportSealed = computed(() => String(state.reportState?.status || '').trim() === 'sealed')
  state.reportEditAllowed = computed(
    () => !!state.tournamentInfo?.canOperateMatches && !state.tournamentInfo?.archived,
  )
  state.reportComplete = computed(() => (
    !!state.reportSignatures.leftCaptain
    && !!state.reportSignatures.rightCaptain
    && !!state.reportSignatures.referee
    && !!state.matchDateText
  ))
  state.winnerSide = computed(() => state.matchRecord?.winnerSide || state.record?.winnerSide || '')
  state.shareTitle = computed(() => {
    const leftName = state.record?.leftTeam?.name
    const rightName = state.record?.rightTeam?.name
    if (leftName && rightName) return `比赛记录：${leftName} vs ${rightName}`
    if (state.tournamentName) return `比赛记录 · ${state.tournamentName}`
    return 'Eunomia 比赛记录'
  })
  state.sharePath = computed(() => (
    state.tournamentId && state.matchId
      ? '/pages/tournament/relay-record'
        + '?tournamentId=' + encodeURIComponent(state.tournamentId)
        + '&matchId=' + encodeURIComponent(state.matchId)
        // 带上组别，好友/扫码打开时组别不丢（divisionId 为空时保持原 URL）
        + (state.divisionId ? '&divisionId=' + encodeURIComponent(state.divisionId) : '')
      : '/pages/index/index'
  ))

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

  function goBack() {
    if (canNavigateBack()) {
      // 栈内：精确回退到赛程页（可跳过中间页）
      navigateToTournamentSchedule({
        pages: typeof getCurrentPages === 'function' ? getCurrentPages() : [],
        tournamentId: state.tournamentId,
        tournamentType: state.record?.tournamentType ?? state.tournamentInfo?.tournamentType,
        divisionId: state.divisionId,
        uniApi: uni,
      })
      return true
    }
    // 分享/扫码直达（栈底）：按层级表上溯：赛程页 → 赛事详情 → 首页
    navigateBackOrHome({
      context: {
        tournamentId: state.tournamentId,
        tournamentType: state.record?.tournamentType ?? state.tournamentInfo?.tournamentType,
        divisionId: state.divisionId,
      },
    })
    return true
  }

  async function openRefereeAuth(action = '', signTarget = '') {
    state.auth.pendingAction = action
    state.auth.pendingSignTarget = signTarget
    if (needsInteractiveLogin()) {
      state.auth.needsLogin = true
      return
    }
    state.auth.active = true
  }

  // 「登录后录入」：完成登录后自动打开裁判密码验证；pending 上下文保持不变。
  async function continueAfterLogin() {
    state.auth.needsLogin = false
    if (!(await guardProfileBeforeAction('请先登录后再进行裁判验证'))) return
    state.auth.active = true
  }

  // 取消登录引导：连同 pending 上下文一起清掉，避免遗留动作在下次验证后被误执行。
  function cancelLoginPrompt() {
    state.auth.needsLogin = false
    clearRefereeAuthContext()
  }

  function clearRefereeAuthContext() {
    state.auth.pendingAction = ''
    state.auth.pendingSignTarget = ''
  }

  function cancelRefereeAuth() {
    state.auth.active = false
    clearRefereeAuthContext()
  }

  function runPendingReportAction() {
    const action = state.auth.pendingAction
    const signTarget = state.auth.pendingSignTarget
    clearRefereeAuthContext()
    if (action === 'signature' && signTarget) {
      openSignature(signTarget)
      return
    }
    if (action === 'date') {
      fillTodayDate()
      return
    }
    if (action === 'seal') {
      promptSealReport(true)
    }
  }

  async function doRefereeAuth(password) {
    if (!state.tournamentId) {
      uni.showToast({ title: '缺少赛事ID', icon: 'none' })
      return false
    }
    if (!password) {
      uni.showToast({ title: '请输入裁判密码', icon: 'none' })
      return false
    }
    state.auth.loading = true
    try {
      await ensureAuth()
      const res = await request('/api/v1/tournaments/' + state.tournamentId + '/referee-auth', {
        method: 'POST',
        data: { password },
      })
      await loadTournamentInfo()
      state.auth.active = false
      if (res?.grantRole === 'ADMIN') {
        uni.showToast({ title: '已获得赛务管理权限（可出线与排签）', icon: 'success' })
      } else {
        uni.showToast({ title: '已获得现场执裁权限', icon: 'success' })
      }
      runPendingReportAction()
      return true
    } catch (error) {
      uni.showToast({ title: error?.message || '验证失败', icon: 'none' })
      return false
    } finally {
      state.auth.loading = false
    }
  }

  function ensureReportEditable(action = '', signTarget = '') {
    if (state.reportEditAllowed) return true
    openRefereeAuth(action, signTarget)
    return false
  }

  function groupName(groupNo) {
    const value = Number(groupNo || 0)
    if (value >= 1 && value <= 26) return String.fromCharCode(64 + value) + '组'
    return value > 0 ? '第' + value + '组' : '小组赛'
  }

  function knockoutStageText(roundNum, knockoutSlots) {
    const slots = Number(knockoutSlots || state.tournamentInfo?.knockoutSlots || 0)
    const round = Math.max(1, Number(roundNum || 1))
    if (!slots) return '淘汰赛'
    const from = Math.max(2, Math.floor(slots / Math.pow(2, round - 1)))
    const to = Math.max(1, Math.floor(from / 2))
    return '淘汰赛' + from + '进' + to
  }

  function findMatchInGroups(groups) {
    for (const group of Array.isArray(groups) ? groups : []) {
      const found = (Array.isArray(group?.matches) ? group.matches : []).find((match) => match?.id === state.matchId)
      if (found) {
        return { match: found, groupNo: group?.groupNo }
      }
    }
    return null
  }

  /** 组别已知时走组别级端点，否则保持旧的赛事级端点 */
  function tournamentApiBase() {
    return state.divisionId
      ? '/api/v1/tournaments/' + state.tournamentId + '/divisions/' + state.divisionId
      : '/api/v1/tournaments/' + state.tournamentId
  }

  async function loadStageText() {
    const tournamentType = Number(state.record?.tournamentType ?? state.tournamentInfo?.tournamentType ?? 0)
    if (!state.tournamentId || !state.matchId || tournamentType === 2) {
      state.stageText = ''
      return
    }

    if (tournamentType === 1) {
      try {
        const groupData = await request(tournamentApiBase() + '/groups', { method: 'GET' })
        const groupMatch = findMatchInGroups(groupData?.groups)
        if (groupMatch) {
          state.stageText = '小组赛' + groupName(groupMatch.groupNo)
          return
        }
      } catch (_) {
        // 找不到小组阶段时继续尝试淘汰赛接口
      }
    }

    try {
      const bracketData = await request(tournamentApiBase() + '/bracket', { method: 'GET' })
      const match = (Array.isArray(bracketData?.matches) ? bracketData.matches : [])
        .find((item) => item?.id === state.matchId)
      state.stageText = match
        ? knockoutStageText(match.roundNum, bracketData?.knockoutSlots)
        : (tournamentType === 0 ? '淘汰赛' : '')
    } catch (_) {
      state.stageText = tournamentType === 0 ? '淘汰赛' : ''
    }
  }

  async function fillTodayDate() {
    if (state.isReportSealed) {
      state.notice = 'report-sealed'
      return
    }
    if (!state.matchDateText && !ensureReportEditable('date')) {
      return
    }
    if (state.matchDateText) {
      uni.showToast({ title: '日期已确认，不能修改', icon: 'none' })
      return
    }
    const date = new Date()
    const year = date.getFullYear()
    const month = String(date.getMonth() + 1).padStart(2, '0')
    const day = String(date.getDate()).padStart(2, '0')
    const nextDate = year + '-' + month + '-' + day
    try {
      await saveReportSignatures({ matchDateText: nextDate })
      state.matchDateText = nextDate
      promptSealReport()
    } catch (error) {
      uni.showToast({ title: error?.message || '保存日期失败，请重试', icon: 'none' })
    }
  }

  function applyReportSignatures(signatures) {
    state.reportSignatures.leftCaptain = String(signatures?.leftParticipant || signatures?.leftCaptain || '').trim()
    state.reportSignatures.rightCaptain = String(signatures?.rightParticipant || signatures?.rightCaptain || '').trim()
    state.reportSignatures.referee = String(signatures?.referee || '').trim()
    state.matchDateText = String(signatures?.matchDateText || '').trim()
  }

  function buildReportSignaturePayload(overrides = {}) {
    const left = overrides.leftCaptain ?? state.reportSignatures.leftCaptain
    const right = overrides.rightCaptain ?? state.reportSignatures.rightCaptain
    const referee = overrides.referee ?? state.reportSignatures.referee
    const matchDate = overrides.matchDateText ?? state.matchDateText
    return {
      teamLeftCaptainSignature: left,
      teamRightCaptainSignature: right,
      teamRefereeSignature: referee,
      teamMatchDateText: matchDate,
      reportLeftParticipantSignature: left,
      reportRightParticipantSignature: right,
      reportRefereeSignature: referee,
      reportMatchDateText: matchDate,
    }
  }

  async function saveReportSignatures(overrides = {}) {
    await request('/api/v1/matches/' + state.matchId + '/report-meta', {
      method: 'PUT',
      data: buildReportSignaturePayload(overrides),
    })
  }

  function signatureOverride(target, value) {
    if (target === 'leftCaptain') return { leftCaptain: value }
    if (target === 'rightCaptain') return { rightCaptain: value }
    if (target === 'referee') return { referee: value }
    return {}
  }

  async function loadTournamentInfo() {
    if (!state.tournamentId) return
    try {
      const data = await request('/api/v1/tournaments/' + state.tournamentId, { method: 'GET' })
      state.tournamentName = data?.name || ''
      state.tournamentInfo = data || {}
    } catch (_) {
      state.tournamentName = ''
      state.tournamentInfo = {}
    }
  }

  async function loadRecord() {
    if (!state.matchId) {
      state.error = '缺少比赛ID'
      state.loading = false
      return
    }

    state.loading = true
    state.error = ''
    try {
      const [lineupData, recordData] = await Promise.all([
        request('/api/v1/matches/' + state.matchId + '/team-lineup', { method: 'GET' }),
        request('/api/v1/matches/' + state.matchId + '/record', { method: 'GET' }),
      ])
      state.record = lineupData || { leftTeam: {}, rightTeam: {}, items: [] }
      state.matchRecord = recordData || { gameScores: [] }
      state.reportState = lineupData?.reportState || { status: 'draft', sealedAt: '', sealedBy: '' }
      applyReportSignatures(lineupData?.reportSignatures)
      if (!state.tournamentId) state.tournamentId = lineupData?.tournamentId || recordData?.tournamentId || ''
      if (!state.divisionId) state.divisionId = lineupData?.divisionId || recordData?.divisionId || ''
      await loadTournamentInfo()
      await loadStageText()
      promptSealReport()
    } catch (error) {
      state.error = error?.message || '加载接力赛战报失败'
    } finally {
      state.loading = false
    }
  }

  function signLabelForTarget(target) {
    if (target === 'leftCaptain') return 'A队队长'
    if (target === 'rightCaptain') return 'B队队长'
    if (target === 'referee') return '裁判'
    return ''
  }

  function signatureForTarget(target) {
    if (target === 'leftCaptain') return state.reportSignatures.leftCaptain
    if (target === 'rightCaptain') return state.reportSignatures.rightCaptain
    if (target === 'referee') return state.reportSignatures.referee
    return ''
  }

  function openSignature(target) {
    if (state.signSaving) return
    if (state.isReportSealed) {
      state.notice = 'report-sealed'
      return
    }
    if (!ensureReportEditable('signature', target)) {
      return
    }
    if (signatureForTarget(target)) {
      uni.showToast({ title: '签名已确认，不能修改', icon: 'none' })
      return
    }
    const eventKey = createSignatureEventKey(target)
    uni.$once(buildSignatureResultEvent(eventKey), ({ dataUrl } = {}) => {
      if (dataUrl) saveSignatureDataUrl(target, dataUrl)
    })
    uni.navigateTo({
      url: buildSignatureCaptureUrl({ eventKey, label: signLabelForTarget(target) }),
    })
  }

  async function saveSignatureDataUrl(target, dataUrl) {
    if (state.signSaving) return
    state.signSaving = true
    uni.showLoading({ title: '保存中...' })
    try {
      await saveReportSignatures(signatureOverride(target, dataUrl))
      if (target === 'leftCaptain') state.reportSignatures.leftCaptain = dataUrl
      if (target === 'rightCaptain') state.reportSignatures.rightCaptain = dataUrl
      if (target === 'referee') state.reportSignatures.referee = dataUrl
      uni.hideLoading()
      state.signSaving = false
      uni.showToast({ title: '签名已确认', icon: 'success' })
      promptSealReport()
    } catch (error) {
      uni.hideLoading()
      state.signSaving = false
      uni.showToast({ title: error?.message || '保存签名失败，请重试', icon: 'none' })
    }
  }

  function promptSealReport(manual = false) {
    if (!state.reportComplete || state.isReportSealed || state.sealSaving || state.pendingDecision) return
    if (!state.reportEditAllowed) {
      if (manual) {
        openRefereeAuth('seal')
      }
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

  async function sealReport() {
    if (state.sealSaving) return
    state.sealSaving = true
    try {
      await request('/api/v1/matches/' + state.matchId + '/report-seal', { method: 'PUT' })
      state.reportState = { ...(state.reportState || {}), status: 'sealed' }
      uni.showToast({ title: '战报已封存', icon: 'success' })
    } catch (error) {
      uni.showToast({ title: error?.message || '封存战报失败，请重试', icon: 'none' })
    } finally {
      state.sealSaving = false
    }
  }

  function dismissNotice() {
    state.notice = ''
  }

  function buildShareAppMessage() {
    return buildShareAppMessageContent({
      title: () => state.shareTitle,
      path: () => state.sharePath,
    })
  }

  function buildShareTimeline() {
    return buildShareTimelineContent({
      title: () => state.shareTitle,
      path: () => state.sharePath,
    })
  }

  async function onLoad(options = {}) {
    state.matchId = options?.matchId || ''
    state.tournamentId = options?.tournamentId || ''
    state.divisionId = options?.divisionId || ''
    await loadRecord()
  }

  function onBackPress() {
    return goBack()
  }

  return {
    state,
    actions: {
      loadRecord,
      retry: loadRecord,
      openRefereeAuth,
      continueAfterLogin,
      cancelLoginPrompt,
      cancelRefereeAuth,
      doRefereeAuth,
      ensureReportEditable,
      fillTodayDate,
      openSignature,
      saveSignatureDataUrl,
      promptSealReport,
      confirmSealReport,
      deferSealReport,
      sealReport,
      dismissNotice,
      goBack,
      segmentScore,
      segmentTarget,
      segmentWinnerSide,
      segmentDelta,
      buildShareAppMessage,
      buildShareTimeline,
    },
    onLoad,
    onBackPress,
  }
}
