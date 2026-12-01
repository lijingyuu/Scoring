import { computed, ref, getCurrentInstance, getCurrentScope, onScopeDispose, onUnmounted } from 'vue'
import {
  onBackPress,
  onLoad,
  onShareAppMessage,
  onShareTimeline,
} from '@dcloudio/uni-app'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { ensureAuth, guardProfileBeforeAction } from '@/store/auth'
import { buildShareAppMessage, buildShareTimeline } from '@/utils/share'
import { request } from '@/utils/request'
import {
  buildSignatureCaptureUrl,
  buildSignatureResultEvent,
  createSignatureEventKey,
} from '@/utils/signature-capture'

/**
 * 排球比赛记录无头控制器（pages/volleyball/record）。
 *
 * 负责：比赛记录加载/刷新、战报状态与签名、裁判验证、封存、分享信息与返回跳转。
 * 不持有截屏模式、视口测量、打印或任何模板/样式状态。
 */
export function useVolleyballRecordController() {
  const loading = ref(true)
  const isError = ref(false)
  const errorText = ref('加载失败')
  const matchId = ref('')
  const divisionId = ref('')
  const record = ref(null)
  const reportState = ref({ status: 'draft', sealedAt: '', sealedBy: '' })
  const tournamentInfo = ref({})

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
  const renderGames = computed(() => (
    Array.isArray(record.value?.reportRender?.games) ? record.value.reportRender.games : []
  ))
  const signatures = computed(() => record.value?.reportRender?.signatures || {})
  const coinTossBlocks = computed(() => (
    Array.isArray(record.value?.reportRender?.coinTossBlocks)
      ? record.value.reportRender.coinTossBlocks
      : []
  ))
  const fixedScores = computed(() => (
    Array.isArray(header.value?.gameScores) ? header.value.gameScores : []
  ))
  const isReportSealed = computed(() => cleanText(reportState.value?.status) === 'sealed')
  const reportComplete = computed(() => (
    !!leftCaptainSignature.value
    && !!rightCaptainSignature.value
    && !!chiefRefereeSignature.value
    && !!assistantRefereeSignature.value
  ))
  const reportEditAllowed = computed(
    () => !!tournamentInfo.value?.canOperateMatches && !tournamentInfo.value?.archived,
  )

  const shareTitle = computed(() => {
    const headerInfo = record.value?.reportRender?.header || {}
    const leftName = headerInfo.leftTeamName
    const rightName = headerInfo.rightTeamName
    if (leftName && rightName) return `比赛记录：${leftName} vs ${rightName}`
    if (tournamentInfo.value?.name) return `比赛记录 · ${tournamentInfo.value.name}`
    return 'Eunomia 比赛记录'
  })
  const sharePath = computed(() => {
    const tid = cleanText(record.value?.tournamentId)
    if (tid && matchId.value) {
      return '/pages/volleyball/record'
        + '?tournamentId=' + encodeURIComponent(tid)
        + '&matchId=' + encodeURIComponent(matchId.value)
        + (divisionId.value ? '&divisionId=' + encodeURIComponent(divisionId.value) : '')
    }
    return '/pages/index/index'
  })

  if (typeof onShareAppMessage === 'function') {
    onShareAppMessage(() => buildShareAppMessage({
      title: () => shareTitle.value,
      path: () => sharePath.value,
    }))
  }
  if (typeof onShareTimeline === 'function') {
    onShareTimeline(() => buildShareTimeline({
      title: () => shareTitle.value,
      path: () => sharePath.value,
    }))
  }

  function cleanText(value) {
    return typeof value === 'string' ? value.trim() : ''
  }

  function signLabelForTarget(target) {
    if (target === 'leftCaptain') return signatures.value.aCaptainLabel || 'A队队长'
    if (target === 'rightCaptain') return signatures.value.bCaptainLabel || 'B队队长'
    if (target === 'chiefReferee') return signatures.value.chiefRefereeLabel || '主裁'
    if (target === 'assistantReferee') return signatures.value.assistantRefereeLabel || '副裁'
    return ''
  }

  function applyReportSignatures(value) {
    leftCaptainSignature.value = cleanText(value?.leftParticipant)
    rightCaptainSignature.value = cleanText(value?.rightParticipant)
    chiefRefereeSignature.value = cleanText(value?.chiefReferee)
    assistantRefereeSignature.value = cleanText(value?.assistantReferee)
  }

  async function loadTournamentInfo() {
    const tid = cleanText(record.value?.tournamentId)
    if (!tid) return
    try {
      tournamentInfo.value = await request('/api/v1/tournaments/' + tid, { method: 'GET' })
    } catch (_) {
      tournamentInfo.value = {}
    }
  }

  async function loadRecord() {
    if (!matchId.value) {
      isError.value = true
      errorText.value = '缺少比赛ID'
      loading.value = false
      return false
    }

    loading.value = true
    isError.value = false
    try {
      record.value = await request('/api/v1/matches/' + matchId.value + '/record', { method: 'GET' })
      if (!divisionId.value) divisionId.value = record.value?.divisionId || ''
      reportState.value = record.value?.reportMeta?.reportState
        || { status: 'draft', sealedAt: '', sealedBy: '' }
      applyReportSignatures(record.value?.reportMeta?.reportSignatures)
      await loadTournamentInfo()
      if (reportComplete.value && !isReportSealed.value) {
        // 战报签齐后才进入待封存决策；确认/取消由视图按 pendingDecision 驱动。
        if (reportEditAllowed.value) pendingDecision.value = 'confirm-seal'
        else pendingAction.value = 'seal'
      }
      return true
    } catch (error) {
      isError.value = true
      errorText.value = error?.message || '加载比赛记录失败'
      return false
    } finally {
      loading.value = false
    }
  }

  async function refreshReportState() {
    const latest = await request('/api/v1/matches/' + matchId.value + '/record', {
      method: 'GET',
      silent: true,
    })
    record.value = latest
    if (!divisionId.value) divisionId.value = latest?.divisionId || ''
    reportState.value = latest?.reportMeta?.reportState || { status: 'draft', sealedAt: '', sealedBy: '' }
    applyReportSignatures(latest?.reportMeta?.reportSignatures)
    return latest
  }

  function signatureOverride(target, value) {
    if (target === 'leftCaptain') return { leftCaptain: value }
    if (target === 'rightCaptain') return { rightCaptain: value }
    if (target === 'chiefReferee') return { chiefReferee: value }
    if (target === 'assistantReferee') return { assistantReferee: value }
    return {}
  }

  function buildReportSignaturePayload(overrides = {}) {
    const payload = {}
    if (Object.prototype.hasOwnProperty.call(overrides, 'leftCaptain')) {
      payload.teamLeftCaptainSignature = overrides.leftCaptain
      payload.reportLeftParticipantSignature = overrides.leftCaptain
    }
    if (Object.prototype.hasOwnProperty.call(overrides, 'rightCaptain')) {
      payload.teamRightCaptainSignature = overrides.rightCaptain
      payload.reportRightParticipantSignature = overrides.rightCaptain
    }
    if (Object.prototype.hasOwnProperty.call(overrides, 'chiefReferee')) {
      payload.teamChiefRefereeSignature = overrides.chiefReferee
      payload.reportChiefRefereeSignature = overrides.chiefReferee
    }
    if (Object.prototype.hasOwnProperty.call(overrides, 'assistantReferee')) {
      payload.teamAssistantRefereeSignature = overrides.assistantReferee
      payload.reportAssistantRefereeSignature = overrides.assistantReferee
    }
    return payload
  }

  async function saveReportSignatures(overrides = {}) {
    await request('/api/v1/matches/' + matchId.value + '/report-meta', {
      method: 'PUT',
      data: buildReportSignaturePayload(overrides),
      silent: true,
    })
  }

  /**
   * 启动签名采集。返回 { ok, reason }：
   * - sealed：战报已封存
   * - auth-required：需要先通过裁判验证（pendingAction='signature'）
   * - saving：上一笔签名仍在保存
   */
  function startSignatureCapture(target) {
    if (signSaving.value) return { ok: false, reason: 'saving' }
    if (isReportSealed.value) {
      return { ok: false, reason: 'sealed' }
    }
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
      if (dataUrl) void saveSignatureDataUrl(target, dataUrl)
    })
    uni.navigateTo({
      url: buildSignatureCaptureUrl({ eventKey, label: signLabelForTarget(target) }),
    })
    return { ok: true, reason: '' }
  }

  function signatureValueForTarget(target) {
    if (target === 'leftCaptain') return leftCaptainSignature.value
    if (target === 'rightCaptain') return rightCaptainSignature.value
    if (target === 'chiefReferee') return chiefRefereeSignature.value
    if (target === 'assistantReferee') return assistantRefereeSignature.value
    return ''
  }

  async function saveSignatureDataUrl(target, dataUrl) {
    if (signSaving.value) return false
    signSaving.value = true
    uni.showLoading({ title: '保存中...' })
    try {
      await saveReportSignatures(signatureOverride(target, dataUrl))
      if (target === 'leftCaptain') leftCaptainSignature.value = dataUrl
      if (target === 'rightCaptain') rightCaptainSignature.value = dataUrl
      if (target === 'chiefReferee') chiefRefereeSignature.value = dataUrl
      if (target === 'assistantReferee') assistantRefereeSignature.value = dataUrl
      try {
        await refreshReportState()
      } catch (_) {
        // 签名已保存成功，刷新失败不回滚签名。
      }
      uni.hideLoading()
      signSaving.value = false
      uni.showToast({ title: '签名已确认', icon: 'success' })
      if (reportComplete.value && !isReportSealed.value) {
        if (reportEditAllowed.value) pendingDecision.value = 'confirm-seal'
        else pendingAction.value = 'seal'
      }
      return true
    } catch (error) {
      uni.hideLoading()
      signSaving.value = false
      uni.showToast({ title: error?.message || '保存签名失败，请重试', icon: 'none' })
      return false
    }
  }

  /**
   * 请求封存。返回 { ok, reason }：
   * - incomplete：签名未齐
   * - sealed：已封存
   * - auth-required：需要裁判验证（pendingAction='seal'）
   * - confirm-required：进入 pendingDecision='confirm-seal'，等待 confirm/decline
   */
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

  /** 确认封存（requestSealReport 后的裁决）。 */
  async function confirmSealReport() {
    if (pendingDecision.value !== 'confirm-seal') return { ok: false, reason: 'no-pending-decision' }
    pendingDecision.value = ''
    const sealed = await sealReport()
    return sealed ? { ok: true, reason: '' } : { ok: false, reason: 'failed' }
  }

  /** 放弃当前待裁决（例如暂不封存）。 */
  function cancelDecision() {
    if (!pendingDecision.value) return false
    pendingDecision.value = ''
    return true
  }

  async function sealReport() {
    if (sealSaving.value) return false
    sealSaving.value = true
    try {
      await request('/api/v1/matches/' + matchId.value + '/report-seal', { method: 'PUT' })
      reportState.value = { ...(reportState.value || {}), status: 'sealed' }
      uni.showToast({ title: '战报已封存', icon: 'success' })
      return true
    } catch (error) {
      uni.showToast({ title: error?.message || '封存战报失败，请重试', icon: 'none' })
      return false
    } finally {
      sealSaving.value = false
    }
  }

  function cancelPendingAction() {
    if (!pendingAction.value) return false
    pendingAction.value = ''
    pendingSignTarget.value = ''
    return true
  }

  function resumePendingAction() {
    const action = pendingAction.value
    const signTarget = pendingSignTarget.value
    pendingAction.value = ''
    pendingSignTarget.value = ''
    if (action === 'signature' && signTarget) {
      startSignatureCapture(signTarget)
      return true
    }
    if (action === 'seal') {
      void requestSealReport()
      return true
    }
    return false
  }

  async function verifyRefereePassword(password) {
    const tid = cleanText(record.value?.tournamentId)
    if (!tid) {
      uni.showToast({ title: '缺少赛事ID', icon: 'none' })
      return false
    }
    if (!password) {
      uni.showToast({ title: '请输入裁判密码', icon: 'none' })
      return false
    }
    authLoading.value = true
    try {
      await ensureAuth()
      const res = await request('/api/v1/tournaments/' + tid + '/referee-auth', {
        method: 'POST',
        data: { password },
      })
      await loadTournamentInfo()
      if (res?.grantRole === 'ADMIN') {
        uni.showToast({ title: '已获得赛务管理权限（可出线与排签）', icon: 'success' })
      } else {
        uni.showToast({ title: '已获得现场执裁权限', icon: 'success' })
      }
      resumePendingAction()
      return true
    } catch (error) {
      uni.showToast({ title: error?.message || '验证失败', icon: 'none' })
      return false
    } finally {
      authLoading.value = false
    }
  }

  function beginRefereeAuth(action = '', signTarget = '') {
    return guardProfileBeforeAction('请先完善个人资料，再进行裁判验证').then((allowed) => {
      if (!allowed) return false
      pendingAction.value = action
      pendingSignTarget.value = signTarget
      return true
    })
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

  function onLoadHandler(options = {}) {
    matchId.value = options?.matchId || ''
    divisionId.value = options?.divisionId || ''
    return loadRecord()
  }

  function onBackPressHandler() {
    return false
  }

  function onUnmountHandler() {
    // 记录页无后台循环/心跳；保留生命周期占位以便页面壳对齐。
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
  onBackPress(onBackPressHandler)

  return {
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
      onLoad: onLoadHandler,
      onBackPress: onBackPressHandler,
      onUnmounted: onUnmountHandler,
      loadRecord,
      refreshReportState,
      loadTournamentInfo,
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
      goBack,
      applyReportSignatures,
    },
    // 兼容直接解构使用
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
    onLoad: onLoadHandler,
    onBackPress: onBackPressHandler,
    onUnmounted: onUnmountHandler,
    loadRecord,
    refreshReportState,
    loadTournamentInfo,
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
    goBack,
    applyReportSignatures,
  }
}
