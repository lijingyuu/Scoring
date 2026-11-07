import { computed, onUnmounted, reactive, ref, watch } from 'vue'
import { onBackPress, onLoad, onUnload } from '@dcloudio/uni-app'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { useActionLock } from '@/utils/interaction-guard'
import { request } from '@/utils/request'
import { authState, guardProfileBeforeAction } from '@/store/auth'
import { useScoreAnnouncer } from '@/composables/useScoreAnnouncer'
import { useLockGuard } from '@/composables/use-lock-guard'

import { requireMatchOperator } from '@/utils/match-guard'
import { resolveSettlementWinnerSide } from '@/utils/settlement-winner'
import { acquireMatchLockWithRetry, clearMatchLockToken, createMatchLockToken, loadMatchLockToken, matchLockHeader, releaseMatchLock, saveMatchLockToken, startMatchLockHeartbeat } from '@/utils/match-lock'
import {
  buildHistoryEntry,
  buildLineupUrl,
  clearMatchState,
  cloneCourt,
  cloneLiberoSetup,
  cloneLiberoRuntime,
  createEmptyLiberoRuntime,
  createEmptyMatchState,
  formatTeamName,
  loadMatchState,
  MAX_HISTORY_ENTRIES,
  normalizeMatchState,
  normalizeParticipantSide,
  normalizeTeam,
  saveMatchState,
  swapMatchStateSides,
  toggleSide,
} from '../match-state'
import { getMaxRecoveredEventSeq, shouldUseLocalRecoveryCache } from '../score-recovery'

const THEME_DEBUG_STORAGE_KEY = 'volleyball_scoreboard_theme_debug_v1'
// 调色板隐藏开关（2026-09-22 产品拍板：默认隐藏，长按记分板中央局分调出/收起，本机记忆解锁状态）
function loadThemeDebuggerUnlock() {
  try {
    return !!uni.getStorageSync(THEME_DEBUG_STORAGE_KEY)
  } catch (_) {
    return false
  }
}
const isThemeDebuggerEnabled = ref(loadThemeDebuggerUnlock())
const THEME_MODE_STORAGE_KEY = 'volleyball_scoreboard_theme_pref_v1'
const THEME_DEVICE_PHONE = 'phone'
const THEME_DEVICE_PAD = 'pad'
const THEME_MODE_DARK = 'dark'
const THEME_MODE_LIGHT = 'light'
const DEFAULT_PHONE_DARK_THEME_DRAFT = Object.freeze({
  themeBase: '#003E50',
  themeBaseDeep: '#00123A',
  themeAccent: '#EC822F',
  themeAccentInk: '#194955',
  captain: '#2EC6FD',
  courtSurface: '#194955',
  rightScoreAccent: '#F49227',
  dangerAccent: '#F49227',
  textStrong: '#EEFFE0',
  surfaceGlass: '#002F00',
  shadowColor: '#000000',
  overlayMask: '#07121C',
  courtSlotAccent: '#F49227',
  rotationPanelSurface: '#005058',
})
const DEFAULT_PHONE_LIGHT_THEME_DRAFT = Object.freeze({
  themeBase: '#B7C5E4',
  themeBaseDeep: '#E8E8ED',
  themeAccent: '#860F36',
  themeAccentInk: '#194955',
  captain: '#146400',
  courtSurface: '#194955',
  rightScoreAccent: '#F49227',
  dangerAccent: '#DD0000',
  textStrong: '#190F55',
  surfaceGlass: '#003FBB',
  shadowColor: '#040000',
  overlayMask: '#05121C',
  courtSlotAccent: '#4D4527',
  rotationPanelSurface: '#C6C3FF',
})
const DEFAULT_PAD_DARK_THEME_DRAFT = Object.freeze({
  themeBase: '#131063',
  themeBaseDeep: '#6F1522',
  themeAccent: '#FFA500',
  themeAccentInk: '#002046',
  captain: '#00F0FF',
  courtSurface: '#005000',
  rightScoreAccent: '#52C41A',
  dangerAccent: '#FF424B',
  textStrong: '#F8F3DB',
  surfaceGlass: '#00A9FF',
  shadowColor: '#000000',
  overlayMask: '#07121C',
  courtSlotAccent: '#008F8D',
  rotationPanelSurface: '#7F0A08',
})
const DEFAULT_PAD_LIGHT_THEME_DRAFT = Object.freeze({
  themeBase: '#E5EEFF',
  themeBaseDeep: '#FFFFFF',
  themeAccent: '#880072',
  themeAccentInk: '#194955',
  captain: '#004BFF',
  courtSurface: '#B0F3CE',
  rightScoreAccent: '#52C41A',
  dangerAccent: '#E30000',
  textStrong: '#171B4B',
  surfaceGlass: '#0046BC',
  shadowColor: '#000000',
  overlayMask: '#07121C',
  courtSlotAccent: '#008F8D',
  rotationPanelSurface: '#FF9BA3',
})
const DEFAULT_THEME_DRAFT = DEFAULT_PHONE_DARK_THEME_DRAFT
const THEME_DEBUG_TOKENS = Object.freeze([
  { key: 'themeBase', label: '主背景' },
  { key: 'themeBaseDeep', label: '深背景' },
  { key: 'themeAccent', label: '强调色' },
  { key: 'themeAccentInk', label: '强调字色' },
  { key: 'captain', label: '队长高亮' },
  { key: 'courtSurface', label: '球场底色' },
  { key: 'rightScoreAccent', label: '右侧比分边框' },
  { key: 'dangerAccent', label: '危险按钮' },
  { key: 'textStrong', label: '主白字色' },
  { key: 'surfaceGlass', label: '面板玻璃色' },
  { key: 'shadowColor', label: '阴影色' },
  { key: 'overlayMask', label: '遮罩色' },
  { key: 'courtSlotAccent', label: '球场描边色' },
  { key: 'rotationPanelSurface', label: '轮次大框背景' },
])
const RGB_CHANNELS = Object.freeze([
  { key: 'r', label: 'R' },
  { key: 'g', label: 'G' },
  { key: 'b', label: 'B' },
])

function normalizeHexColor(value) {
  const text = String(value || '').trim().replace(/^#/, '')
  if (/^[0-9a-fA-F]{3}$/.test(text)) {
    return `#${text.split('').map((item) => item + item).join('').toUpperCase()}`
  }
  if (/^[0-9a-fA-F]{6}$/.test(text)) {
    return `#${text.toUpperCase()}`
  }
  return ''
}

function clampColorChannel(value) {
  return Math.max(0, Math.min(255, Math.round(Number(value) || 0)))
}

function hexToRgb(hex) {
  const normalized = normalizeHexColor(hex) || '#000000'
  const value = normalized.slice(1)
  return {
    r: parseInt(value.slice(0, 2), 16),
    g: parseInt(value.slice(2, 4), 16),
    b: parseInt(value.slice(4, 6), 16),
  }
}

function rgbToHex(rgb) {
  const channels = ['r', 'g', 'b'].map((key) => clampColorChannel(rgb[key]).toString(16).padStart(2, '0').toUpperCase())
  return `#${channels.join('')}`
}

function toRgbText(hex) {
  const rgb = hexToRgb(hex)
  return `${rgb.r}, ${rgb.g}, ${rgb.b}`
}

function getDefaultThemeDraftByDevice(device, mode = THEME_MODE_DARK) {
  if (device === THEME_DEVICE_PAD) {
    return mode === THEME_MODE_LIGHT ? DEFAULT_PAD_LIGHT_THEME_DRAFT : DEFAULT_PAD_DARK_THEME_DRAFT
  }
  return mode === THEME_MODE_LIGHT ? DEFAULT_PHONE_LIGHT_THEME_DRAFT : DEFAULT_PHONE_DARK_THEME_DRAFT
}

function normalizeThemeMode(mode) {
  return mode === THEME_MODE_LIGHT ? THEME_MODE_LIGHT : THEME_MODE_DARK
}

function buildThemeModeStorageKey(accountKey, device) {
  return `${accountKey || 'guest'}::${device === THEME_DEVICE_PAD ? THEME_DEVICE_PAD : THEME_DEVICE_PHONE}`
}

function getThemeAccountKey() {
  const profileId = authState.profile?.id
  if (profileId !== undefined && profileId !== null && String(profileId).trim()) {
    return `profile:${String(profileId).trim()}`
  }
  const token = authState.token
  if (token && String(token).trim()) {
    return `token:${String(token).trim()}`
  }
  return 'guest'
}

function readThemeModePreference(accountKey, device) {
  try {
    const cache = uni.getStorageSync(THEME_MODE_STORAGE_KEY)
    if (!cache || typeof cache !== 'object') return ''
    const value = cache[buildThemeModeStorageKey(accountKey, device)]
    return value === THEME_MODE_LIGHT || value === THEME_MODE_DARK ? value : ''
  } catch (_) {
    return ''
  }
}

function writeThemeModePreference(accountKey, device, mode) {
  try {
    const cache = uni.getStorageSync(THEME_MODE_STORAGE_KEY)
    const nextCache = cache && typeof cache === 'object' ? { ...cache } : {}
    nextCache[buildThemeModeStorageKey(accountKey, device)] = normalizeThemeMode(mode)
    uni.setStorageSync(THEME_MODE_STORAGE_KEY, nextCache)
  } catch (_) {
    // noop
  }
}

export function useScoreboard() {
  const loading = ref(true)
  const isError = ref(false)
  const errorText = ref('加载失败')
  const tournamentId = ref('')
  const matchId = ref('')
  const info = ref({})
  const leftTeam = ref({ name: '主队', members: [] })
  const rightTeam = ref({ name: '客队', members: [] })
  const pageQuery = ref({})
  const displaySideSwapped = ref(false)
  const screenLeftParticipantSide = ref('left')

  const leftScore = ref(0)
  const rightScore = ref(0)
  const leftGameWins = ref(0)
  const rightGameWins = ref(0)
  const currentGameNo = ref(1)
  const gameScores = ref([])
  const serveSide = ref('left')
  const currentGameStartServeSide = ref('left')
  const leftTimeouts = ref(2)
  const rightTimeouts = ref(2)
  const leftCourt = ref(Array(6).fill(''))
  const rightCourt = ref(Array(6).fill(''))
  const baseLeftCourt = ref(Array(6).fill(''))
  const baseRightCourt = ref(Array(6).fill(''))
  const startingLeftCourt = ref(Array(6).fill(''))
  const startingRightCourt = ref(Array(6).fill(''))
  const leftSlotTracks = ref([0, 1, 2, 3, 4, 5])
  const rightSlotTracks = ref([0, 1, 2, 3, 4, 5])
  const leftPlayerTrackMap = ref({})
  const rightPlayerTrackMap = ref({})
  const leftLiberoSetup = ref({ pairIndexes: [], libero1Id: '', libero2Id: '' })
  const rightLiberoSetup = ref({ pairIndexes: [], libero1Id: '', libero2Id: '' })
  const leftLiberoRuntime = ref(createEmptyLiberoRuntime())
  const rightLiberoRuntime = ref(createEmptyLiberoRuntime())
  const leftCaptainMemberId = ref('')
  const rightCaptainMemberId = ref('')
  const matchEvents = ref([])
  const nextEventSeq = ref(1)
  const lastSyncedEventSeq = ref(0)
  const lineupReady = ref(false)
  const finalGameSideSwitchPending = ref(false)
  const finalGameSideSwitchHandled = ref(false)
  const isTransitioningToNextGame = ref(false)
  const transitionSyncError = ref('')
  const keepCurrentDisplaySideCountdown = ref(0)
  const resetMatchCountdown = ref(0)
  const historyStack = ref([])
  const retiredSide = ref('')
  const matchEnded = ref(false)
  const winnerName = ref('')
  const selectedBench = ref({ side: '', memberId: '' })
  const captainPromptQueue = ref([])
  const captainCandidateMemberId = ref('')
  const windowWidth = ref(0)
  const windowHeight = ref(0)
  const sessionLockToken = ref('')
  const isReadOnly = ref(false)
  const lockDenied = ref(false)
  const lockDeniedMessage = ref('')
  const lockSessionContinued = ref(false)

  const isH5PortraitPreview = ref(false)
  const previewScale = ref(1)
  const previewOffsetX = ref(0)
  const previewOffsetY = ref(0)
  const themeDebuggerCollapsed = ref(true)
  const themeMode = ref(THEME_MODE_DARK)
  const isThemeModePickerOpen = ref(false)
  const activeThemeToken = ref(THEME_DEBUG_TOKENS[0].key)
  // 配色直接从硬编码预设加载，调色板修改仅内存中生效
  const themeDraft = reactive({})
  const themeHexInputs = reactive({})
  const rgbChannels = RGB_CHANNELS
  const { locked: resetMatchRunning, run: runResetMatch } = useActionLock()

  let eventFlushTimer = null
  let eventFlushPromise = null
  let eventFlushRetryTimer = null
  let eventFlushRetryDelay = 1000
  let keepCurrentDisplaySideTimer = null
  let resetMatchCountdownTimer = null
  let nextLineupTimer = null
  let stopHeartbeat = null
  let releaseLockPromise = null
  let transferringMatchLock = false
  let addScoreThrottle = false
  let undoThrottle = false
  let timeoutThrottle = false
  let switchSidesThrottle = false
  let retireThrottle = false
  let isSyncingSettlement = false

  const currentTargetPoints = computed(() => {
    const finalGameNo = Number(info.value.bestOf || 3)
    if (currentGameNo.value === finalGameNo && info.value.decidingPointsToWin) {
      return Number(info.value.decidingPointsToWin)
    }
    return Number(info.value.pointsToWin || 25)
  })

  const isLocked = computed(() => !!retiredSide.value || matchEnded.value)
  const isDecidingGame = computed(() => currentGameNo.value === Number(info.value.bestOf || 3))
  const leftDisplayTeam = computed(() => leftTeam.value)
  const rightDisplayTeam = computed(() => rightTeam.value)
  const leftDisplayTeamName = computed(() => formatTeamName(leftDisplayTeam.value.name))
  const rightDisplayTeamName = computed(() => formatTeamName(rightDisplayTeam.value.name))
  const leftDisplayScore = computed(() => leftScore.value)
  const rightDisplayScore = computed(() => rightScore.value)
  const leftDisplayGameWins = computed(() => leftGameWins.value)
  const rightDisplayGameWins = computed(() => rightGameWins.value)
  const displayServeSide = computed(() => serveSide.value)
  const winnerDisplayName = computed(() => formatTeamName(winnerName.value))
  // 结算卡片胜方：退赛时以非退赛方为胜方（retire 同时把其局分补到 gamesToWin），
  // 与 syncAndBack 的 winnerSide 判定同源；正常结束则按局分比较。
  const settlementWinnerSide = computed(() => resolveSettlementWinnerSide({
    retiredSide: retiredSide.value,
    leftGameWins: leftGameWins.value,
    rightGameWins: rightGameWins.value,
  }))
  // 结算卡片固定「胜方名 胜 负方名」顺序，winner 高亮落在胜方名上
  const settlementWinnerTeamName = computed(() => {
    if (settlementWinnerSide.value === 'left') return leftDisplayTeamName.value
    if (settlementWinnerSide.value === 'right') return rightDisplayTeamName.value
    return leftDisplayTeamName.value
  })
  const settlementLoserTeamName = computed(() => {
    if (settlementWinnerSide.value === 'left') return rightDisplayTeamName.value
    if (settlementWinnerSide.value === 'right') return leftDisplayTeamName.value
    return rightDisplayTeamName.value
  })
  // 局分行/逐局小分跟随胜方序；gameScores 与局分均为屏幕显示系（换边时已同步翻转）
  const settlementScoreText = computed(() => (
    settlementWinnerSide.value === 'right'
      ? `${rightDisplayGameWins.value} : ${leftDisplayGameWins.value}`
      : `${leftDisplayGameWins.value} : ${rightDisplayGameWins.value}`
  ))
  const settlementScoreSummary = computed(() => {
    const winnerFirst = settlementWinnerSide.value === 'right'
    return gameScores.value
      .map((item) => (winnerFirst
        ? `${item.rightScore}:${item.leftScore}`
        : `${item.leftScore}:${item.rightScore}`))
      .join(', ')
  })
  const leftCourtDisplaySlots = computed(() => buildCourtDisplaySlots('left'))
  const rightCourtDisplaySlots = computed(() => buildCourtDisplaySlots('right'))
  const captainPromptSide = computed(() => captainPromptQueue.value[0] || '')
  const isCaptainPromptActive = computed(() => !!captainPromptSide.value)
  const captainPromptCandidates = computed(() => buildOnCourtMembers(captainPromptSide.value))
  const isFinalGameSideSwitchPromptActive = computed(() => finalGameSideSwitchPending.value)
  const canKeepCurrentDisplaySide = computed(() => isFinalGameSideSwitchPromptActive.value && keepCurrentDisplaySideCountdown.value === 0)
  const keepCurrentDisplaySideLabel = computed(() => (
    keepCurrentDisplaySideCountdown.value > 0
      ? `保持当前位置(${keepCurrentDisplaySideCountdown.value})`
      : '保持当前位置'
  ))
  const canResetMatch = computed(() => !isReadOnly.value && isLocked.value && resetMatchCountdown.value === 0 && !resetMatchRunning.value)
  const resetMatchLabel = computed(() => (
    resetMatchCountdown.value > 0
      ? `重新开始(${resetMatchCountdown.value})`
      : '重新开始'
  ))
  const captainPromptTeamName = computed(() => {
    if (captainPromptSide.value === 'left') return leftDisplayTeamName.value
    if (captainPromptSide.value === 'right') return rightDisplayTeamName.value
    return ''
  })
  const orientation = computed(() => (windowWidth.value >= windowHeight.value ? 'landscape' : 'portrait'))
  const isTablet = computed(() => Math.min(windowWidth.value || 0, windowHeight.value || 0) >= 720)
  const themeDevice = computed(() => (isTablet.value ? THEME_DEVICE_PAD : THEME_DEVICE_PHONE))
  const sizeBand = computed(() => {
    if (!isTablet.value) return 'phone'
    if (orientation.value === 'portrait') {
      return windowWidth.value <= 820 ? 'pad-portrait-sm' : 'pad-portrait-lg'
    }
    if (windowWidth.value <= 1228) return 'pad-landscape-sm'
    if (windowWidth.value <= 1400) return 'pad-landscape-md'
    return 'pad-landscape-lg'
  })
  const pageClassNames = computed(() => [
    isTablet.value ? 'is-tablet' : 'is-phone',
    `is-${orientation.value}`,
    sizeBand.value,
    `theme-${themeMode.value}`,
  ])
  const themeModeOptions = Object.freeze([
    { key: THEME_MODE_DARK, label: '深色' },
    { key: THEME_MODE_LIGHT, label: '浅色' },
  ])
  const themeModeLabel = computed(() => (themeMode.value === THEME_MODE_LIGHT ? '背景色b' : '背景色a'))
  const themeTokenOptions = computed(() => THEME_DEBUG_TOKENS.map((item) => ({
    ...item,
    value: themeDraft[item.key],
  })))
  const activeThemeTokenMeta = computed(() => THEME_DEBUG_TOKENS.find((item) => item.key === activeThemeToken.value) || THEME_DEBUG_TOKENS[0])
  const activeThemeRgb = computed(() => hexToRgb(themeDraft[activeThemeToken.value] || DEFAULT_THEME_DRAFT.themeBase))
  const themeStyleVars = computed(() => buildThemeStyleVars(themeDraft))
  const sliderTrackBackgroundColor = computed(() => `rgba(${toRgbText(themeDraft.surfaceGlass)}, 0.18)`)
  const useLandscapePreview = computed(() => isH5PortraitPreview.value && lineupReady.value)
  const previewPageStyle = computed(() => {
    if (!useLandscapePreview.value) return {}
    return {
      transform: `translate(${previewOffsetX.value}px, ${previewOffsetY.value}px) scale(${previewScale.value})`,
      transformOrigin: 'top left',
    }
  })
  const rootPageStyle = computed(() => ({
    ...previewPageStyle.value,
    ...themeStyleVars.value,
  }))

  const { isMuted: isScoreMuted, toggleMuted: toggleScoreMuted, announceScore, destroyScoreAnnouncer } = useScoreAnnouncer()
  const displayGameScores = computed(() => gameScores.value.map((item) => ({ ...item })))
  const finishedGameScores = computed(() => displayGameScores.value.map((item) => `${item.leftScore}:${item.rightScore}`))
  const scoreSummary = computed(() => finishedGameScores.value.join(', '))
  const finalGameSideSwitchScoreText = computed(() => `${leftDisplayScore.value}:${rightDisplayScore.value}`)

  function buildThemeStyleVars(draft) {
    return {
      '--theme-base': draft.themeBase,
      '--theme-base-deep': draft.themeBaseDeep,
      '--theme-accent': draft.themeAccent,
      '--theme-accent-ink': draft.themeAccentInk,
      '--theme-base-rgb': toRgbText(draft.themeBase),
      '--theme-base-deep-rgb': toRgbText(draft.themeBaseDeep),
      '--theme-accent-rgb': toRgbText(draft.themeAccent),
      '--captain': draft.captain,
      '--captain-rgb': toRgbText(draft.captain),
      '--court-surface': draft.courtSurface,
      '--right-score-accent-rgb': toRgbText(draft.rightScoreAccent),
      '--danger-accent-rgb': toRgbText(draft.dangerAccent),
      '--text-strong': draft.textStrong,
      '--text-strong-rgb': toRgbText(draft.textStrong),
      '--surface-glass': draft.surfaceGlass,
      '--surface-glass-rgb': toRgbText(draft.surfaceGlass),
      '--shadow-color-rgb': toRgbText(draft.shadowColor),
      '--overlay-mask-rgb': toRgbText(draft.overlayMask),
      '--court-slot-accent-rgb': toRgbText(draft.courtSlotAccent),
      '--rotation-panel-surface-rgb': toRgbText(draft.rotationPanelSurface),
    }
  }

  function normalizeThemeDevice(device) {
    return device === THEME_DEVICE_PAD ? THEME_DEVICE_PAD : THEME_DEVICE_PHONE
  }

  function applyThemeModeForCurrentContext() {
    const accountKey = getThemeAccountKey()
    const storedMode = readThemeModePreference(accountKey, themeDevice.value)
    themeMode.value = storedMode ? normalizeThemeMode(storedMode) : THEME_MODE_DARK
    loadHardcodedTheme()
  }

  function persistThemeModeForCurrentContext(nextMode = themeMode.value) {
    writeThemeModePreference(getThemeAccountKey(), themeDevice.value, nextMode)
  }

  // 调试工具：导出当前配色快照（供"复制变量"使用）
  function themeDraftSnapshot() {
    return THEME_DEBUG_TOKENS.reduce((state, item) => {
      state[item.key] = themeDraft[item.key]
      return state
    }, {})
  }

  // 调色板：修改单个色值（仅内存生效，不持久化）
  function setThemeTokenColor(key, value, options = {}) {
    const normalized = normalizeHexColor(value)
    if (!normalized || !Object.prototype.hasOwnProperty.call(themeDraft, key)) {
      return false
    }
    themeDraft[key] = normalized
    if (options.syncInput !== false) {
      themeHexInputs[key] = normalized
    }
    return true
  }

  function setActiveThemeToken(key) {
    if (themeDraft[key]) {
      activeThemeToken.value = key
    }
  }

  function handleThemeHexInput(key, value) {
    themeHexInputs[key] = String(value || '').toUpperCase()
    const applied = setThemeTokenColor(key, value, { syncInput: false })
    if (applied) {
      themeHexInputs[key] = themeDraft[key]
    }
  }

  function normalizeThemeHexInput(key) {
    themeHexInputs[key] = themeDraft[key]
  }

  function updateThemeChannel(channelKey, value) {
    const nextRgb = {
      ...activeThemeRgb.value,
      [channelKey]: clampColorChannel(value),
    }
    setThemeTokenColor(activeThemeToken.value, rgbToHex(nextRgb), { syncInput: true })
  }

  function previewActiveThemeChannel(channelKey, value) {
    updateThemeChannel(channelKey, value)
  }

  function commitActiveThemeChannel(channelKey, value) {
    updateThemeChannel(channelKey, value)
  }

  function toggleThemeDebugger() {
    themeDebuggerCollapsed.value = !themeDebuggerCollapsed.value
  }

  function toggleThemeDebuggerUnlock() {
    const next = !isThemeDebuggerEnabled.value
    isThemeDebuggerEnabled.value = next
    try {
      if (next) uni.setStorageSync(THEME_DEBUG_STORAGE_KEY, '1')
      else uni.removeStorageSync(THEME_DEBUG_STORAGE_KEY)
    } catch (_) {
      // 存储失败不影响本会话开关
    }
    if (!next) themeDebuggerCollapsed.value = true
    uni.showToast({ title: next ? '调色板已开启' : '调色板已关闭', icon: 'none' })
  }

  function openThemeModePicker() {
    uni.showActionSheet({
      itemList: themeModeOptions.map((item) => item.label),
      success: ({ tapIndex }) => {
        const selected = themeModeOptions[tapIndex]
        if (selected) {
          setThemeMode(selected.key)
        }
      },
    })
  }

  function closeThemeModePicker() {
    isThemeModePickerOpen.value = false
  }

  function setThemeMode(nextMode) {
    const normalizedMode = normalizeThemeMode(nextMode)
    if (themeMode.value === normalizedMode) {
      closeThemeModePicker()
      return
    }
    themeMode.value = normalizedMode
    persistThemeModeForCurrentContext(normalizedMode)
    loadHardcodedTheme()
    closeThemeModePicker()
  }

  // 重置：重新从硬编码预设加载当前配色
  function resetThemeDraft() {
    loadHardcodedTheme()
    uni.showToast({
      title: '已重置为默认配色',
      icon: 'none',
      duration: 1200,
    })
  }

  function buildThemeVarExport() {
    const vars = buildThemeStyleVars(themeDraftSnapshot())
    return [
      '.state-page,',
      '.scoreboard-page {',
      `  --theme-base-rgb: ${vars['--theme-base-rgb']};`,
      `  --theme-base-deep-rgb: ${vars['--theme-base-deep-rgb']};`,
      `  --theme-base: ${vars['--theme-base']};`,
      `  --theme-base-deep: ${vars['--theme-base-deep']};`,
      `  --theme-accent-rgb: ${vars['--theme-accent-rgb']};`,
      `  --theme-accent: ${vars['--theme-accent']};`,
      `  --theme-accent-ink: ${vars['--theme-accent-ink']};`,
      `  --captain-rgb: ${vars['--captain-rgb']};`,
      `  --captain: ${vars['--captain']};`,
      `  --court-surface: ${vars['--court-surface']};`,
      `  --right-score-accent-rgb: ${vars['--right-score-accent-rgb']};`,
      `  --danger-accent-rgb: ${vars['--danger-accent-rgb']};`,
      `  --text-strong: ${vars['--text-strong']};`,
      `  --text-strong-rgb: ${vars['--text-strong-rgb']};`,
      `  --surface-glass: ${vars['--surface-glass']};`,
      `  --surface-glass-rgb: ${vars['--surface-glass-rgb']};`,
      `  --shadow-color-rgb: ${vars['--shadow-color-rgb']};`,
      `  --overlay-mask-rgb: ${vars['--overlay-mask-rgb']};`,
      `  --court-slot-accent-rgb: ${vars['--court-slot-accent-rgb']};`,
      `  --rotation-panel-surface-rgb: ${vars['--rotation-panel-surface-rgb']};`,
      '}',
    ].join('\n')
  }

  function copyThemeVariables() {
    uni.setClipboardData({
      data: buildThemeVarExport(),
      success: () => {
        uni.showToast({
          title: '已复制变量',
          icon: 'success',
          duration: 1200,
        })
      },
    })
  }

  function toActualSide(side) {
    return side === 'right' ? 'right' : 'left'
  }

  function toDisplaySide(side) {
    return side === 'right' ? 'right' : 'left'
  }

  function getParticipantSideByScreenSide(side) {
    const normalizedSide = side === 'right' ? 'right' : 'left'
    if (screenLeftParticipantSide.value === 'right') {
      return toggleSide(normalizedSide)
    }
    return normalizedSide
  }

  function getScreenSideByParticipantSide(side) {
    const normalizedSide = normalizeParticipantSide(side)
    if (screenLeftParticipantSide.value === 'right') {
      return toggleSide(normalizedSide)
    }
    return normalizedSide
  }

  function toParticipantWinnerSide(screenSide) {
    return getParticipantSideByScreenSide(screenSide)
  }

  function toParticipantGameScore(item = {}) {
    const side = item.screenLeftParticipantSide || screenLeftParticipantSide.value
    const rest = { ...item }
    delete rest.screenLeftParticipantSide
    if (side === 'right') {
      return {
        ...rest,
        leftScore: Number(item.rightScore || 0),
        rightScore: Number(item.leftScore || 0),
        winnerSide: item.winnerSide ? toggleSide(item.winnerSide) : item.winnerSide,
      }
    }
    return {
      ...rest,
      leftScore: Number(item.leftScore || 0),
      rightScore: Number(item.rightScore || 0),
      winnerSide: item.winnerSide || '',
    }
  }

  function toParticipantStateSnapshot(rawState) {
    const normalized = normalizeMatchState(rawState)
    if (normalizeParticipantSide(normalized.screenLeftParticipantSide) === 'left') {
      return normalized
    }
    return swapMatchStateSides({
      ...normalized,
      screenLeftParticipantSide: 'right',
    })
  }

  function applyWindowMetrics(size = {}) {
    const nextWidth = Number(size.windowWidth || size.width || 0)
    const nextHeight = Number(size.windowHeight || size.height || 0)
    if (nextWidth > 0) {
      windowWidth.value = nextWidth
    }
    if (nextHeight > 0) {
      windowHeight.value = nextHeight
    }
  }

  function syncWindowMetrics() {
    try {
      if (typeof uni.getWindowInfo === 'function') {
        applyWindowMetrics(uni.getWindowInfo())
        return
      }
      if (typeof uni.getSystemInfoSync === 'function') {
        const info = uni.getSystemInfoSync()
        applyWindowMetrics({
          windowWidth: info.windowWidth,
          windowHeight: info.windowHeight,
        })
      }
    } catch (_) {
      // ignore metric errors
    }
  }

  function handleWindowResize(res) {
    applyWindowMetrics(res?.size || res || {})
    updateH5PortraitPreview()
  }

  function updateH5PortraitPreview() {
    // #ifdef H5
    const viewportWidth = window.innerWidth
    const viewportHeight = window.innerHeight
    isH5PortraitPreview.value = viewportHeight > viewportWidth
    if (!isH5PortraitPreview.value) {
      previewScale.value = 1
      previewOffsetX.value = 0
      previewOffsetY.value = 0
      return
    }
    const designWidth = 1280
    const designHeight = 720
    const scale = Math.min(viewportWidth / designWidth, viewportHeight / designHeight)
    previewScale.value = scale
    previewOffsetX.value = (viewportWidth - designWidth * scale) / 2
    previewOffsetY.value = (viewportHeight - designHeight * scale) / 2
    // #endif
  }

  // 视口度量与监听：onLoad 与遮罩重试成功后共用（监听只绑一次，避免重复注册）
  let viewportListenersBound = false
  function bindViewportListeners() {
    syncWindowMetrics()
    updateH5PortraitPreview()
    if (viewportListenersBound) return
    viewportListenersBound = true
    if (typeof uni.onWindowResize === 'function') {
      uni.onWindowResize(handleWindowResize)
    }
    // #ifdef H5
    window.addEventListener('resize', updateH5PortraitPreview)
    // #endif
  }

  function buildCourtDisplaySlots(side) {
    const actualSide = toActualSide(side)
    const court = actualSide === 'right' ? rightCourt.value : leftCourt.value
    const labels = side === 'right'
      ? ['2号位', '1号位', '3号位', '6号位', '4号位', '5号位']
      : ['5号位', '4号位', '6号位', '3号位', '1号位', '2号位']
    const order = side === 'right'
      ? [2, 5, 1, 4, 0, 3]
      : [3, 0, 4, 1, 5, 2]
    return order.map((dataIndex, index) => ({
      key: `${side}_${dataIndex}`,
      dataIndex,
      label: labels[index],
      memberId: court[dataIndex] || '',
      isLibero: isActiveLiberoOnSlot(side, dataIndex, court[dataIndex] || ''),
    }))
  }

  const SLOT_OPPOSITE_MAP = {
    0: 5,
    1: 4,
    2: 3,
    3: 2,
    4: 1,
    5: 0,
  }

  function getCourtBySide(side) {
    const actualSide = toActualSide(side)
    return actualSide === 'right' ? rightCourt.value : leftCourt.value
  }

  function setCourtBySide(side, court) {
    const actualSide = toActualSide(side)
    if (actualSide === 'right') {
      rightCourt.value = court
    } else {
      leftCourt.value = court
    }
  }

  function getBaseCourtBySide(side) {
    const actualSide = toActualSide(side)
    return actualSide === 'right' ? baseRightCourt.value : baseLeftCourt.value
  }

  function setBaseCourtBySide(side, court) {
    const actualSide = toActualSide(side)
    if (actualSide === 'right') {
      baseRightCourt.value = court
    } else {
      baseLeftCourt.value = court
    }
  }

  function getSlotTracksBySide(side) {
    const actualSide = toActualSide(side)
    return actualSide === 'right' ? rightSlotTracks.value : leftSlotTracks.value
  }

  function setSlotTracksBySide(side, tracks) {
    const actualSide = toActualSide(side)
    if (actualSide === 'right') {
      rightSlotTracks.value = tracks
    } else {
      leftSlotTracks.value = tracks
    }
  }

  function getPlayerTrackMapBySide(side) {
    const actualSide = toActualSide(side)
    return actualSide === 'right' ? rightPlayerTrackMap.value : leftPlayerTrackMap.value
  }

  function setPlayerTrackMapBySide(side, map) {
    const actualSide = toActualSide(side)
    if (actualSide === 'right') {
      rightPlayerTrackMap.value = map
    } else {
      leftPlayerTrackMap.value = map
    }
  }

  function getLiberoSetupBySide(side) {
    const actualSide = toActualSide(side)
    return actualSide === 'right' ? rightLiberoSetup.value : leftLiberoSetup.value
  }

  function getLiberoRuntimeBySide(side) {
    const actualSide = toActualSide(side)
    return actualSide === 'right' ? rightLiberoRuntime.value : leftLiberoRuntime.value
  }

  function setLiberoRuntimeBySide(side, runtime) {
    const normalized = cloneLiberoRuntime(runtime)
    const actualSide = toActualSide(side)
    if (actualSide === 'right') {
      rightLiberoRuntime.value = normalized
    } else {
      leftLiberoRuntime.value = normalized
    }
  }

  function getCaptainBySide(side) {
    const actualSide = toActualSide(side)
    return actualSide === 'right' ? rightCaptainMemberId.value : leftCaptainMemberId.value
  }

  function setCaptainBySide(side, memberId) {
    const actualSide = toActualSide(side)
    if (actualSide === 'right') {
      rightCaptainMemberId.value = memberId || ''
    } else {
      leftCaptainMemberId.value = memberId || ''
    }
  }

  function originalCaptainMemberId(side) {
    const actualSide = toActualSide(side)
    const team = actualSide === 'right' ? rightTeam.value : leftTeam.value
    return (team.members || []).find((member) => member.captain)?.id || ''
  }

  function buildOnCourtMembers(side) {
    if (!side) return []
    const court = getCourtBySide(side)
    const positionLabels = ['4号位', '3号位', '2号位', '5号位', '6号位', '1号位']
    return court
      .map((memberId, index) => {
        const member = memberById(side, memberId)
        if (!member) return null
        return {
          ...member,
          slotIndex: index,
          positionLabel: positionLabels[index] || '',
        }
      })
      .filter(Boolean)
  }

  function isCurrentCaptain(side, memberId) {
    return !!memberId && getCaptainBySide(side) === memberId
  }

  function removeCaptainPrompt(side) {
    if (!side) return
    captainPromptQueue.value = captainPromptQueue.value.filter((item) => item !== side)
    captainCandidateMemberId.value = captainPromptCandidates.value[0]?.id || ''
  }

  function ensureCaptainPrompt(side) {
    if (!side) return
    if (!captainPromptQueue.value.includes(side)) {
      captainPromptQueue.value = [...captainPromptQueue.value, side]
    }
    if (!captainCandidateMemberId.value) {
      captainCandidateMemberId.value = buildOnCourtMembers(side)[0]?.id || ''
    }
  }

  function clonePayload(payload) {
    return JSON.parse(JSON.stringify(payload || {}))
  }

  function buildRuntimeSnapshotPayload() {
    return {
      screenLeftParticipantSide: screenLeftParticipantSide.value,
      serveSide: serveSide.value,
      currentGameStartServeSide: currentGameStartServeSide.value,
      leftTimeouts: leftTimeouts.value,
      rightTimeouts: rightTimeouts.value,
      leftCourt: cloneCourt(leftCourt.value),
      rightCourt: cloneCourt(rightCourt.value),
      baseLeftCourt: cloneCourt(baseLeftCourt.value),
      baseRightCourt: cloneCourt(baseRightCourt.value),
      leftLiberoSetup: cloneLiberoSetup(leftLiberoSetup.value),
      rightLiberoSetup: cloneLiberoSetup(rightLiberoSetup.value),
      leftLiberoRuntime: cloneLiberoRuntime(leftLiberoRuntime.value),
      rightLiberoRuntime: cloneLiberoRuntime(rightLiberoRuntime.value),
      leftCaptainMemberId: leftCaptainMemberId.value,
      rightCaptainMemberId: rightCaptainMemberId.value,
    }
  }

  function hasPendingEvents() {
    return matchEvents.value.some((item) => item.syncStatus !== 'synced')
  }

  function appendMatchEvent(type, payload, options = {}) {
    const participantPayload = clonePayload(payload)
    participantPayload.runtime = buildRuntimeSnapshotPayload()
    const event = {
      seq: nextEventSeq.value,
      type,
      gameNo: currentGameNo.value,
      leftScore: toParticipantGameScore({ leftScore: leftScore.value, rightScore: rightScore.value }).leftScore,
      rightScore: toParticipantGameScore({ leftScore: leftScore.value, rightScore: rightScore.value }).rightScore,
      serveSide: getParticipantSideByScreenSide(serveSide.value),
      payload: participantPayload,
      syncStatus: 'pending',
    }
    matchEvents.value.push(event)
    nextEventSeq.value += 1
    if (options.scheduleFlush !== false) {
      scheduleEventFlush()
    }
    return event
  }

  function scheduleEventFlush(delay = 800) {
    if (isReadOnly.value || !matchId.value || !hasPendingEvents()) return
    if (eventFlushTimer) {
      clearTimeout(eventFlushTimer)
    }
    eventFlushTimer = setTimeout(() => {
      eventFlushTimer = null
      flushPendingEvents()
    }, delay)
  }

  function clearEventFlushRetry() {
    if (eventFlushRetryTimer) {
      clearTimeout(eventFlushRetryTimer)
      eventFlushRetryTimer = null
    }
    eventFlushRetryDelay = 1000
  }

  function scheduleEventFlushRetry() {
    // 失败才退避重试：断网或锁过期导致 403 时，事件不能只等下一次加分来补救
    if (eventFlushRetryTimer) return
    const delay = eventFlushRetryDelay
    eventFlushRetryDelay = Math.min(delay * 2, 30000)
    eventFlushRetryTimer = setTimeout(() => {
      eventFlushRetryTimer = null
      // 已有 in-flight 或新的防抖冲刷挂起时让位，避免重复请求
      if (eventFlushPromise || eventFlushTimer) return
      void flushPendingEvents()
    }, delay)
  }

  function stopMatchLockHeartbeat() {
    if (!stopHeartbeat) return
    stopHeartbeat()
    stopHeartbeat = null
  }

  function releaseCurrentMatchLock() {
    if (!releaseLockPromise) {
      releaseLockPromise = releaseMatchLock(matchId.value, sessionLockToken.value)
    }
    return releaseLockPromise
  }

  // 执裁锁遮罩守卫：锁不可得（denied）/中途丢失（lost）→ 全屏遮罩取代旧只读横幅，
  // 重试走「探测 → 同账号顶替确认 → 抢锁 → 重拉比赛状态」链路
  const lockGuard = useLockGuard({
    getMatchId: () => matchId.value,
    acquire: () => acquireMatchLockWithRetry(matchId.value, sessionLockToken.value),
    onRetrySuccess: async (result) => {
      // 重抢成功必须按服务端状态全量恢复，不能带着遮罩期间的旧内存状态续写
      beginLockSession(result)
      bindViewportListeners()
      await loadMatch()
    },
    onBack: () => navigateBackOrHome(),
    // 转交锁由服务端 sameToken 权威判定：探测头带上本页 token（redirect 转交时
    // setupMatchLock 已把 query 的 lockToken 写入 sessionLockToken），不再信任
    // 「URL 带 lockToken」的页面自证（陈旧 URL 会静默顶替同账号另一设备）
    getLockToken: () => sessionLockToken.value,
    buildScore: () => ({
      leftName: leftDisplayTeamName.value,
      rightName: rightDisplayTeamName.value,
      leftScore: leftScore.value,
      rightScore: rightScore.value,
    }),
  })

  function enterReadOnly() {
    stopMatchLockHeartbeat()
    if (isReadOnly.value) return
    isReadOnly.value = true
    if (eventFlushTimer) {
      clearTimeout(eventFlushTimer)
      eventFlushTimer = null
    }
    // 锁已释放/进入只读，重试链再无意义，必须停掉
    clearEventFlushRetry()
    // 旧「只读模式」弹窗由全屏遮罩取代：探测丢失原因后给出重试/返回两个出口
    void lockGuard.showLost()
  }

  /** 首次抢锁失败：拒绝进入（全屏遮罩 + 重试/返回两个出口），不加载比分数据。 */
  function denyMatchEntry(message) {
    stopMatchLockHeartbeat()
    isReadOnly.value = true
    lockDenied.value = true
    lockDeniedMessage.value = message
    loading.value = false
    lockGuard.showDenied(message)
  }

  // 抢锁成功后的会话副作用（setupMatchLock 成功分支与遮罩重试成功共用）
  function beginLockSession(result) {
    lockSessionContinued.value = result?.sameSession === true
    if (result?.kicked === true) {
      uni.showToast({ title: '已在其他设备打开该比赛，本设备已接管执裁', icon: 'none', duration: 2500 })
    }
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
    if (!matchId.value) return true
    sessionLockToken.value = pageQuery.value.lockToken || loadMatchLockToken(matchId.value) || createMatchLockToken()
    releaseLockPromise = null
    lockDenied.value = false
    lockDeniedMessage.value = ''
    try {
      // 带确认抢锁：同账号另一设备持锁时先弹「顶替确认」，探测接口缺失则降级直抢（旧行为）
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

  // ── 事件序号冲突（HTTP 409）自愈 ──────────────────────────────────
  // 双设备执裁/清缓存后本地 nextEventSeq 从 1 重来，与库里已有 seq 撞号，后端整批拒绝，
  // 并在 message 里回带服务端最大序号 N。这里把本地未同步事件重排到 N 之后并重试一次；
  // 重试仍失败则回到既有退避重试路径，不再重排（避免死循环）。
  const EVENT_SEQ_CONFLICT_MARKER = '事件序号与已有记录冲突'
  const EVENT_SEQ_CONFLICT_MAX_SEQ_PATTERN = /服务端最大序号\s*(\d+)/

  function isEventSeqConflictError(error) {
    return String(error?.message || '').includes(EVENT_SEQ_CONFLICT_MARKER)
  }

  function parseConflictServerMaxEventSeq(message) {
    const matched = EVENT_SEQ_CONFLICT_MAX_SEQ_PATTERN.exec(String(message || ''))
    if (!matched) return 0
    const maxSeq = Number(matched[1])
    return Number.isInteger(maxSeq) && maxSeq > 0 ? maxSeq : 0
  }

  // 后端 message 未带序号时的兜底：从记录接口取服务端最大事件序号（复用恢复工具）
  async function fetchServerMaxEventSeq() {
    if (!matchId.value) return 0
    try {
      const record = await request('/api/v1/matches/' + matchId.value + '/record', { method: 'GET', silent: true })
      return Number(getMaxRecoveredEventSeq(record) || 0)
    } catch (_) {
      return 0
    }
  }

  /** 按服务端最大序号重排本地未同步事件（已同步事件保持原序号），随后重试一次 flush。 */
  async function resyncEventSeqsAndRetry(serverMaxEventSeq) {
    const baseSeq = Number(serverMaxEventSeq || 0)
    if (!Number.isInteger(baseSeq) || baseSeq <= 0) return false
    let nextSeq = baseSeq + 1
    matchEvents.value = matchEvents.value.map((item) => {
      if (item.syncStatus === 'synced') return item
      const resequenced = { ...item, seq: nextSeq }
      nextSeq += 1
      return resequenced
    })
    nextEventSeq.value = Math.max(nextEventSeq.value, nextSeq)
    lastSyncedEventSeq.value = Math.max(lastSyncedEventSeq.value, baseSeq)
    persistState()
    // 先释放 in-flight promise，否则重试会拿到同一个已失败的 promise
    eventFlushPromise = null
    const synced = await flushPendingEventsInternal(false)
    if (synced) {
      // 静默自愈：不打扰正在执裁的裁判，仅留痕便于排查
      console.info('[scoreboard] 事件序号已重新同步', { serverMaxEventSeq: baseSeq })
    }
    return synced
  }

  async function handleEventSeqConflict(error) {
    const serverMaxEventSeq = parseConflictServerMaxEventSeq(error?.message) || await fetchServerMaxEventSeq()
    const synced = await resyncEventSeqsAndRetry(serverMaxEventSeq)
    if (!synced) {
      scheduleEventFlushRetry()
    }
    return synced
  }

  async function flushPendingEvents() {
    return flushPendingEventsInternal(true)
  }

  /**
   * 比赛结束/退赛落定后立即冲刷：不等 800ms 防抖，若已有 in-flight 请求则链在其后，
   * 保证结算 finish 发出前本次产生的所有事件都已落库（迟到的 pending 会被服务端 400 拒收且不重试）。
   */
  function flushPendingEventsImmediately() {
    if (eventFlushTimer) {
      clearTimeout(eventFlushTimer)
      eventFlushTimer = null
    }
    if (eventFlushPromise) {
      return eventFlushPromise.then(() => flushPendingEvents())
    }
    return flushPendingEvents()
  }

  async function flushPendingEventsInternal(allowEventSeqResync) {
    if (!matchId.value || !hasPendingEvents()) {
      return true
    }
    if (isReadOnly.value) {
      return false
    }
    if (eventFlushPromise) {
      return eventFlushPromise
    }
    const pendingEvents = matchEvents.value
      .filter((item) => item.syncStatus !== 'synced')
      .map((item) => ({
        eventSeq: item.seq,
        eventType: item.type,
        gameNo: item.gameNo,
        leftScore: item.leftScore,
        rightScore: item.rightScore,
        serveSide: item.serveSide,
        payloadJson: JSON.stringify(item.payload || {}),
      }))

    if (!pendingEvents.length) {
      return true
    }

    eventFlushPromise = request('/api/v1/matches/' + matchId.value + '/events', matchLockRequestOptions({
      method: 'PUT',
      data: { events: pendingEvents },
      silent: true,
    }))
      .then(() => {
        const syncedSeqs = new Set(pendingEvents.map((item) => item.eventSeq))
        let maxSyncedSeq = lastSyncedEventSeq.value
        matchEvents.value = matchEvents.value.map((item) => {
          if (!syncedSeqs.has(item.seq)) return item
          maxSyncedSeq = Math.max(maxSyncedSeq, item.seq)
          return {
            ...item,
            syncStatus: 'synced',
          }
        })
        lastSyncedEventSeq.value = maxSyncedSeq
        persistState()
        clearEventFlushRetry()
        return true
      })
      .catch((error) => {
        // 序号撞号：重排本地未同步事件后立即重试一次（仅一次），成功即静默收敛
        if (allowEventSeqResync && isEventSeqConflictError(error)) {
          return handleEventSeqConflict(error)
        }
        scheduleEventFlushRetry()
        return false
      })
      .finally(() => {
        eventFlushPromise = null
      })

    return eventFlushPromise
  }

  function getRuntimeRoleEntries(runtime, setup) {
    return [
      {
        slotField: 'role1SlotIndex',
        playerField: 'role1PlayerId',
        liberoId: setup.libero1Id || '',
      },
      {
        slotField: 'role2SlotIndex',
        playerField: 'role2PlayerId',
        liberoId: setup.libero2Id || '',
      },
    ].map((item) => ({
      ...item,
      slotIndex: runtime[item.slotField],
      playerId: runtime[item.playerField] || '',
    }))
  }

  function getBoundLiberoIds(setup) {
    return [setup.libero1Id || '', setup.libero2Id || ''].filter(Boolean)
  }

  function isOppositePair(slotIndex, oppositeIndex) {
    return Number.isInteger(slotIndex) && slotIndex >= 0 && slotIndex < 6 && oppositeSlotIndex(slotIndex) === oppositeIndex
  }

  function buildRoleSeeds(side, setup) {
    const baseCourt = cloneCourt(getBaseCourtBySide(side))
    return setup.pairIndexes
      .map((slotIndex) => {
        const memberId = baseCourt[slotIndex] || ''
        const member = memberById(side, memberId)
        return {
          slotIndex,
          memberId,
          jerseyNumber: Number(member?.jerseyNumber || 999),
        }
      })
      .filter((item) => item.memberId)
      .sort((left, right) => {
        if (left.jerseyNumber !== right.jerseyNumber) {
          return left.jerseyNumber - right.jerseyNumber
        }
        return left.slotIndex - right.slotIndex
      })
  }

  function runtimeHasDuplicateCourtMembers(side) {
    const seen = new Set()
    for (const memberId of cloneCourt(getCourtBySide(side)).filter(Boolean)) {
      if (seen.has(memberId)) {
        return true
      }
      seen.add(memberId)
    }
    return false
  }

  function isLiberoRuntimeComplete(runtime) {
    return (
      runtime.role1SlotIndex >= 0 &&
      runtime.role2SlotIndex >= 0 &&
      !!runtime.role1PlayerId &&
      !!runtime.role2PlayerId
    )
  }

  function isTeamLiberoRuntimeValid(side, runtime, setup) {
    if (setup.pairIndexes.length !== 2) {
      return false
    }
    if (!isOppositePair(setup.pairIndexes[0], setup.pairIndexes[1])) {
      return false
    }
    if (!isLiberoRuntimeComplete(runtime)) {
      return false
    }
    if (!isOppositePair(runtime.role1SlotIndex, runtime.role2SlotIndex)) {
      return false
    }

    const memberIds = new Set(Array.from(memberMap(side).values()).map((member) => member.id))
    const boundLiberoIds = new Set(getBoundLiberoIds(setup))
    if (!memberIds.has(runtime.role1PlayerId) || !memberIds.has(runtime.role2PlayerId)) {
      return false
    }
    if (runtime.role1PlayerId === runtime.role2PlayerId) {
      return false
    }
    if (boundLiberoIds.has(runtime.role1PlayerId) || boundLiberoIds.has(runtime.role2PlayerId)) {
      return false
    }
    return !runtimeHasDuplicateCourtMembers(side)
  }

  function oppositeSlotIndex(slotIndex) {
    return SLOT_OPPOSITE_MAP[slotIndex] ?? -1
  }

  function rotateSlotIndex(slotIndex) {
    if (!Number.isInteger(slotIndex) || slotIndex < 0 || slotIndex >= 6) {
      return -1
    }
    const nextSlotIndexMap = {
      0: 1,
      1: 2,
      2: 5,
      3: 0,
      4: 3,
      5: 4,
    }
    return nextSlotIndexMap[slotIndex] ?? -1
  }

  function isFrontSlot(slotIndex) {
    return slotIndex >= 0 && slotIndex <= 2
  }

  function detectRoleSlotIndex(currentCourt, playerId, liberoId, fallbackSlotIndex) {
    const playerIndex = playerId ? currentCourt.indexOf(playerId) : -1
    if (playerIndex >= 0) {
      return playerIndex
    }
    const liberoIndex = liberoId ? currentCourt.indexOf(liberoId) : -1
    if (liberoIndex >= 0) {
      return liberoIndex
    }
    return fallbackSlotIndex
  }

  function buildInitialLiberoRuntime(side) {
    const setup = cloneLiberoSetup(getLiberoSetupBySide(side))
    if (setup.pairIndexes.length !== 2) {
      return createEmptyLiberoRuntime()
    }

    const currentCourt = cloneCourt(getCourtBySide(side))
    const seeds = buildRoleSeeds(side, setup)

    if (seeds.length !== 2) {
      return createEmptyLiberoRuntime()
    }

    const runtime = createEmptyLiberoRuntime()
    runtime.role1SlotIndex = detectRoleSlotIndex(currentCourt, seeds[0].memberId, setup.libero1Id, seeds[0].slotIndex)
    runtime.role2SlotIndex = detectRoleSlotIndex(currentCourt, seeds[1].memberId, setup.libero2Id, seeds[1].slotIndex)

    if (runtime.role1SlotIndex === runtime.role2SlotIndex) {
      runtime.role2SlotIndex = oppositeSlotIndex(runtime.role1SlotIndex)
    }
    if (runtime.role1SlotIndex < 0 && runtime.role2SlotIndex >= 0) {
      runtime.role1SlotIndex = oppositeSlotIndex(runtime.role2SlotIndex)
    }
    if (runtime.role2SlotIndex < 0 && runtime.role1SlotIndex >= 0) {
      runtime.role2SlotIndex = oppositeSlotIndex(runtime.role1SlotIndex)
    }
    if (runtime.role1SlotIndex < 0) {
      runtime.role1SlotIndex = seeds[0].slotIndex
    }
    if (runtime.role2SlotIndex < 0) {
      runtime.role2SlotIndex = seeds[1].slotIndex
    }

    runtime.role1PlayerId = seeds[0].memberId
    runtime.role2PlayerId = seeds[1].memberId

    const role1CurrentMember = currentCourt[runtime.role1SlotIndex] || ''
    if (role1CurrentMember && role1CurrentMember !== setup.libero1Id) {
      runtime.role1PlayerId = role1CurrentMember
    }
    const role2CurrentMember = currentCourt[runtime.role2SlotIndex] || ''
    if (role2CurrentMember && role2CurrentMember !== setup.libero2Id) {
      runtime.role2PlayerId = role2CurrentMember
    }

    return cloneLiberoRuntime(runtime)
  }

  function ensureTeamLiberoRuntime(side) {
    const setup = cloneLiberoSetup(getLiberoSetupBySide(side))
    const currentRuntime = cloneLiberoRuntime(getLiberoRuntimeBySide(side))
    if (setup.pairIndexes.length !== 2) {
      const hasRuntime =
        currentRuntime.role1SlotIndex >= 0 ||
        currentRuntime.role2SlotIndex >= 0 ||
        currentRuntime.role1PlayerId ||
        currentRuntime.role2PlayerId
      if (hasRuntime) {
        setLiberoRuntimeBySide(side, createEmptyLiberoRuntime())
        return true
      }
      return false
    }

    if (isTeamLiberoRuntimeValid(side, currentRuntime, setup)) {
      return false
    }

    setLiberoRuntimeBySide(side, buildInitialLiberoRuntime(side))
    return true
  }

  function ensureAllLiberoRuntimeReady() {
    const leftChanged = ensureTeamLiberoRuntime('left')
    const rightChanged = ensureTeamLiberoRuntime('right')
    return leftChanged || rightChanged
  }

  function rotateTeamLiberoRuntime(side) {
    const runtime = cloneLiberoRuntime(getLiberoRuntimeBySide(side))
    runtime.role1SlotIndex = rotateSlotIndex(runtime.role1SlotIndex)
    runtime.role2SlotIndex = rotateSlotIndex(runtime.role2SlotIndex)
    setLiberoRuntimeBySide(side, runtime)
  }

  function shouldRoleUseLibero(side, slotIndex, liberoId) {
    const actualSide = toActualSide(side)
    if (!liberoId) {
      return false
    }
    if (isFrontSlot(slotIndex)) {
      return false
    }
    if (slotIndex === 5) {
      return serveSide.value !== actualSide
    }
    return true
  }

  function compareLiberoAssignmentPriority(left, right) {
    if (left.shouldUseLibero !== right.shouldUseLibero) {
      return left.shouldUseLibero ? 1 : -1
    }
    if (left.slotIndex === 5 && right.slotIndex !== 5) {
      return 1
    }
    if (right.slotIndex === 5 && left.slotIndex !== 5) {
      return -1
    }
    return right.slotIndex - left.slotIndex
  }

  function buildLiberoAssignments(side) {
    const setup = cloneLiberoSetup(getLiberoSetupBySide(side))
    if (setup.pairIndexes.length !== 2) {
      return []
    }

    const runtime = cloneLiberoRuntime(getLiberoRuntimeBySide(side))
    return getRuntimeRoleEntries(runtime, setup)
      .filter((role) => role.slotIndex >= 0 && role.slotIndex < 6)
      .map((role) => ({
        ...role,
        shouldUseLibero: shouldRoleUseLibero(side, role.slotIndex, role.liberoId),
      }))
  }

  function isActiveLiberoOnSlot(side, slotIndex, memberId) {
    if (!memberId) {
      return false
    }

    const assignments = buildLiberoAssignments(side)
    const liberoAssignmentMap = new Map()
    for (const assignment of assignments) {
      if (!assignment.shouldUseLibero || !assignment.liberoId) {
        continue
      }
      const current = liberoAssignmentMap.get(assignment.liberoId)
      if (!current || compareLiberoAssignmentPriority(assignment, current) > 0) {
        liberoAssignmentMap.set(assignment.liberoId, assignment)
      }
    }

    return assignments.some((assignment) => {
      return (
        assignment.slotIndex === slotIndex &&
        assignment.liberoId === memberId &&
        assignment.shouldUseLibero &&
        liberoAssignmentMap.get(assignment.liberoId) === assignment
      )
    })
  }

  function settleTeamLibero(side) {
    ensureTeamLiberoRuntime(side)

    const setup = cloneLiberoSetup(getLiberoSetupBySide(side))
    if (setup.pairIndexes.length !== 2) {
      return false
    }

    const runtime = cloneLiberoRuntime(getLiberoRuntimeBySide(side))
    const court = cloneCourt(getCourtBySide(side))
    const baseCourt = cloneCourt(getBaseCourtBySide(side))
    const boundLiberoIds = new Set(getBoundLiberoIds(setup))
    let changed = false
    const assignments = []

    for (const role of getRuntimeRoleEntries(runtime, setup)) {
      if (role.slotIndex < 0 || role.slotIndex >= 6) {
        continue
      }

      const currentMemberId = court[role.slotIndex] || ''
      const baseMemberId = baseCourt[role.slotIndex] || ''
      if (
        baseMemberId &&
        !boundLiberoIds.has(baseMemberId) &&
        baseMemberId !== runtime[role.playerField]
      ) {
        runtime[role.playerField] = baseMemberId
        changed = true
      } else if (
        currentMemberId &&
        currentMemberId !== role.liberoId &&
        !boundLiberoIds.has(currentMemberId) &&
        currentMemberId !== runtime[role.playerField]
      ) {
        runtime[role.playerField] = currentMemberId
        changed = true
      }

      const currentPlayerId = runtime[role.playerField] || ''
      if (!currentPlayerId) {
        continue
      }

      const shouldUseLibero = shouldRoleUseLibero(side, role.slotIndex, role.liberoId)
      assignments.push({
        ...role,
        currentPlayerId,
        shouldUseLibero,
        targetMemberId: shouldUseLibero ? role.liberoId || currentPlayerId : currentPlayerId,
      })
    }

    const liberoAssignmentMap = new Map()
    for (const assignment of assignments) {
      if (!assignment.shouldUseLibero || !assignment.liberoId) {
        continue
      }
      const current = liberoAssignmentMap.get(assignment.liberoId)
      if (!current || compareLiberoAssignmentPriority(assignment, current) > 0) {
        liberoAssignmentMap.set(assignment.liberoId, assignment)
      }
    }

    for (const assignment of assignments) {
      const preferredAssignment = assignment.liberoId ? liberoAssignmentMap.get(assignment.liberoId) : null
      const targetMemberId =
        preferredAssignment === assignment
          ? assignment.targetMemberId
          : assignment.currentPlayerId
      if (targetMemberId && court[assignment.slotIndex] !== targetMemberId) {
        court[assignment.slotIndex] = targetMemberId
        changed = true
      }
    }

    if (changed) {
      setLiberoRuntimeBySide(side, runtime)
      setCourtBySide(side, court)
    }
    return changed
  }

  function settleAllLiberoStates() {
    const leftChanged = settleTeamLibero('left')
    const rightChanged = settleTeamLibero('right')
    return leftChanged || rightChanged
  }

  function buildSnapshot() {
    return normalizeMatchState({
      displaySideSwapped: displaySideSwapped.value,
      screenLeftParticipantSide: screenLeftParticipantSide.value,
      leftScore: leftScore.value,
      rightScore: rightScore.value,
      leftGameWins: leftGameWins.value,
      rightGameWins: rightGameWins.value,
      currentGameNo: currentGameNo.value,
      gameScores: gameScores.value.map((item) => ({ ...item })),
      serveSide: serveSide.value,
      currentGameStartServeSide: currentGameStartServeSide.value,
      leftTimeouts: leftTimeouts.value,
      rightTimeouts: rightTimeouts.value,
      leftCourt: leftCourt.value,
      rightCourt: rightCourt.value,
      baseLeftCourt: baseLeftCourt.value,
      baseRightCourt: baseRightCourt.value,
      startingLeftCourt: startingLeftCourt.value,
      startingRightCourt: startingRightCourt.value,
      leftSlotTracks: leftSlotTracks.value,
      rightSlotTracks: rightSlotTracks.value,
      leftPlayerTrackMap: leftPlayerTrackMap.value,
      rightPlayerTrackMap: rightPlayerTrackMap.value,
      leftLiberoSetup: leftLiberoSetup.value,
      rightLiberoSetup: rightLiberoSetup.value,
      leftLiberoRuntime: leftLiberoRuntime.value,
      rightLiberoRuntime: rightLiberoRuntime.value,
      leftCaptainMemberId: leftCaptainMemberId.value,
      rightCaptainMemberId: rightCaptainMemberId.value,
      matchEvents: matchEvents.value,
      nextEventSeq: nextEventSeq.value,
      lastSyncedEventSeq: lastSyncedEventSeq.value,
      draftLeftCourt: startingLeftCourt.value?.some(Boolean) ? startingLeftCourt.value : baseLeftCourt.value,
      draftRightCourt: startingRightCourt.value?.some(Boolean) ? startingRightCourt.value : baseRightCourt.value,
      draftServeSide: serveSide.value,
      lineupReady: lineupReady.value,
      finalGameSideSwitchPending: finalGameSideSwitchPending.value,
      finalGameSideSwitchHandled: finalGameSideSwitchHandled.value,
      retiredSide: retiredSide.value,
      matchEnded: matchEnded.value,
      winnerName: winnerName.value,
      historyStack: historyStack.value,
    })
  }

  function buildHistorySnapshot() {
    return buildHistoryEntry({
      displaySideSwapped: displaySideSwapped.value,
      screenLeftParticipantSide: screenLeftParticipantSide.value,
      leftScore: leftScore.value,
      rightScore: rightScore.value,
      leftGameWins: leftGameWins.value,
      rightGameWins: rightGameWins.value,
      currentGameNo: currentGameNo.value,
      gameScores: gameScores.value.map((item) => ({ ...item })),
      serveSide: serveSide.value,
      currentGameStartServeSide: currentGameStartServeSide.value,
      leftTimeouts: leftTimeouts.value,
      rightTimeouts: rightTimeouts.value,
      leftCourt: leftCourt.value,
      rightCourt: rightCourt.value,
      baseLeftCourt: baseLeftCourt.value,
      baseRightCourt: baseRightCourt.value,
      startingLeftCourt: startingLeftCourt.value,
      startingRightCourt: startingRightCourt.value,
      leftSlotTracks: leftSlotTracks.value,
      rightSlotTracks: rightSlotTracks.value,
      leftPlayerTrackMap: leftPlayerTrackMap.value,
      rightPlayerTrackMap: rightPlayerTrackMap.value,
      leftLiberoSetup: leftLiberoSetup.value,
      rightLiberoSetup: rightLiberoSetup.value,
      leftLiberoRuntime: leftLiberoRuntime.value,
      rightLiberoRuntime: rightLiberoRuntime.value,
      leftCaptainMemberId: leftCaptainMemberId.value,
      rightCaptainMemberId: rightCaptainMemberId.value,
      matchEvents: matchEvents.value,
      nextEventSeq: nextEventSeq.value,
      lastSyncedEventSeq: lastSyncedEventSeq.value,
      draftLeftCourt: baseLeftCourt.value,
      draftRightCourt: baseRightCourt.value,
      draftServeSide: serveSide.value,
      lineupReady: lineupReady.value,
      finalGameSideSwitchPending: finalGameSideSwitchPending.value,
      finalGameSideSwitchHandled: finalGameSideSwitchHandled.value,
      retiredSide: retiredSide.value,
      matchEnded: matchEnded.value,
      winnerName: winnerName.value,
    })
  }

  function applyState(state) {
    const previousMaxEventSeq = matchEvents.value.reduce((max, item) => Math.max(max, Number(item?.seq || 0)), 0)
    const previousLastSyncedEventSeq = lastSyncedEventSeq.value
    const normalized = normalizeMatchState(state)
    displaySideSwapped.value = normalized.displaySideSwapped
    screenLeftParticipantSide.value = normalizeParticipantSide(normalized.screenLeftParticipantSide)
    leftScore.value = normalized.leftScore
    rightScore.value = normalized.rightScore
    leftGameWins.value = normalized.leftGameWins
    rightGameWins.value = normalized.rightGameWins
    currentGameNo.value = normalized.currentGameNo
    gameScores.value = normalized.gameScores
    serveSide.value = normalized.serveSide
    currentGameStartServeSide.value = normalized.currentGameStartServeSide
    leftTimeouts.value = normalized.leftTimeouts
    rightTimeouts.value = normalized.rightTimeouts
    leftCourt.value = cloneCourt(normalized.leftCourt)
    rightCourt.value = cloneCourt(normalized.rightCourt)
    baseLeftCourt.value = cloneCourt(normalized.baseLeftCourt)
    baseRightCourt.value = cloneCourt(normalized.baseRightCourt)
    startingLeftCourt.value = cloneCourt(normalized.startingLeftCourt || normalized.baseLeftCourt)
    startingRightCourt.value = cloneCourt(normalized.startingRightCourt || normalized.baseRightCourt)
    leftSlotTracks.value = normalized.leftSlotTracks ? [...normalized.leftSlotTracks] : [0, 1, 2, 3, 4, 5]
    rightSlotTracks.value = normalized.rightSlotTracks ? [...normalized.rightSlotTracks] : [0, 1, 2, 3, 4, 5]
    leftPlayerTrackMap.value = normalized.leftPlayerTrackMap ? { ...normalized.leftPlayerTrackMap } : {}
    rightPlayerTrackMap.value = normalized.rightPlayerTrackMap ? { ...normalized.rightPlayerTrackMap } : {}
    leftLiberoSetup.value = cloneLiberoSetup(normalized.leftLiberoSetup)
    rightLiberoSetup.value = cloneLiberoSetup(normalized.rightLiberoSetup)
    leftLiberoRuntime.value = cloneLiberoRuntime(normalized.leftLiberoRuntime)
    rightLiberoRuntime.value = cloneLiberoRuntime(normalized.rightLiberoRuntime)
    leftCaptainMemberId.value = normalized.leftCaptainMemberId || ''
    rightCaptainMemberId.value = normalized.rightCaptainMemberId || ''
    matchEvents.value = Array.isArray(normalized.matchEvents) ? normalized.matchEvents.map((item) => ({ ...item, payload: clonePayload(item.payload) })) : []
    lastSyncedEventSeq.value = Math.max(Number(normalized.lastSyncedEventSeq || 0), previousLastSyncedEventSeq)
    nextEventSeq.value = Math.max(
      Number(normalized.nextEventSeq || 1),
      lastSyncedEventSeq.value + 1,
      previousMaxEventSeq + 1,
    )
    lineupReady.value = normalized.lineupReady
    finalGameSideSwitchPending.value = !!normalized.finalGameSideSwitchPending
    finalGameSideSwitchHandled.value = !!normalized.finalGameSideSwitchHandled
    retiredSide.value = normalized.retiredSide
    matchEnded.value = normalized.matchEnded
    winnerName.value = normalized.winnerName
    historyStack.value = normalized.historyStack
  }

  function persistState() {
    historyStack.value = historyStack.value.slice(-MAX_HISTORY_ENTRIES)
    saveMatchState(matchId.value, buildSnapshot())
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

  function jerseyText(side, memberId) {
    const member = memberById(side, memberId)
    return member ? String(member.jerseyNumber) : '--'
  }

  function isOnCourt(side, memberId) {
    const court = getCourtBySide(side)
    return court.includes(memberId)
  }

  function isLiberoMember(side, memberId) {
    if (!memberId) return false
    const actualSide = toActualSide(side)
    const member = memberById(actualSide, memberId)
    if (member?.libero) return true
    const setup = getLiberoSetupBySide(actualSide)
    return getBoundLiberoIds(setup).includes(memberId)
  }

  function ensurePlayerTrackMap(side) {
    const actualSide = toActualSide(side)
    const tracks = getSlotTracksBySide(actualSide)
    const currentMap = getPlayerTrackMapBySide(actualSide)
    const baseCourt = getBaseCourtBySide(actualSide)
    const newMap = { ...(currentMap || {}) }
    let changed = false
    for (let i = 0; i < 6; i++) {
      const memberId = baseCourt[i]
      const trackId = tracks[i] ?? i
      if (memberId && newMap[memberId] === undefined) {
        newMap[memberId] = trackId
        changed = true
      }
    }
    if (changed) {
      setPlayerTrackMapBySide(actualSide, newMap)
    }
    return newMap
  }

  function getPlayerState(side, memberId) {
    if (!memberId) return ''
    const actualSide = toActualSide(side)
    // 名册外球员（memberById 查不到）一律不可选：换边等场景下若放行，
    // 异队/自由人球员会被当作普通替补换入，破坏 FIVB 站位不变式
    if (!memberById(actualSide, memberId)) {
      return ''
    }
    if (isLiberoMember(actualSide, memberId)) {
      return 'LIBERO'
    }
    const court = getCourtBySide(actualSide)
    if (court.includes(memberId)) {
      return 'ACTIVE_ON_COURT'
    }
    const baseCourt = getBaseCourtBySide(actualSide)
    for (let i = 0; i < 6; i++) {
      if (baseCourt[i] === memberId) {
        if (isLiberoMember(actualSide, court[i])) {
          return 'SUSPENDED_BY_LIBERO'
        }
        return 'ACTIVE_ON_COURT'
      }
    }
    const trackMap = ensurePlayerTrackMap(actualSide)
    if (trackMap[memberId] !== undefined) {
      return 'BENCH_LOCKED'
    }
    return 'BENCH_FREE'
  }

  function canSelectBenchPlayer(side, memberId) {
    const state = getPlayerState(side, memberId)
    return state === 'BENCH_FREE' || state === 'BENCH_LOCKED'
  }

  function canPlayerSubstituteSlot(side, inMemberId, slotIndex) {
    const actualSide = toActualSide(side)
    if (slotIndex < 0 || slotIndex >= 6) return false
    const state = getPlayerState(actualSide, inMemberId)
    if (state !== 'BENCH_FREE' && state !== 'BENCH_LOCKED') {
      return false
    }
    if (state === 'BENCH_LOCKED') {
      const trackMap = ensurePlayerTrackMap(actualSide)
      const tracks = getSlotTracksBySide(actualSide)
      const playerTrackId = trackMap[inMemberId]
      const slotTrackId = tracks[slotIndex]
      if (playerTrackId !== slotTrackId) {
        return false // FIVB 15.6 对位死锁
      }
    }
    return true
  }

  function syncLiberoRuntimePlayer(side, slotIndex, newPlayerId) {
    const actualSide = toActualSide(side)
    const runtime = cloneLiberoRuntime(getLiberoRuntimeBySide(actualSide))
    let changed = false
    if (runtime.role1SlotIndex === slotIndex) {
      runtime.role1PlayerId = newPlayerId
      changed = true
    }
    if (runtime.role2SlotIndex === slotIndex) {
      runtime.role2PlayerId = newPlayerId
      changed = true
    }
    if (changed) {
      setLiberoRuntimeBySide(actualSide, runtime)
    }
  }

  function buildRosterSnapshotPayload() {
    return {
      leftMembers: ((normalizeParticipantSide(screenLeftParticipantSide.value) === 'left' ? leftTeam.value : rightTeam.value).members || []).map((member) => ({
        id: member.id,
        name: member.name,
        jerseyNumber: member.jerseyNumber,
        captain: !!member.captain,
        libero: !!member.libero,
      })),
      rightMembers: ((normalizeParticipantSide(screenLeftParticipantSide.value) === 'left' ? rightTeam.value : leftTeam.value).members || []).map((member) => ({
        id: member.id,
        name: member.name,
        jerseyNumber: member.jerseyNumber,
        captain: !!member.captain,
        libero: !!member.libero,
      })),
    }
  }

  function buildCleanCourt(participantState, side) {
    const court = cloneCourt(side === 'right' ? participantState.rightCourt : participantState.leftCourt)
    const setup = side === 'right' ? participantState.rightLiberoSetup : participantState.leftLiberoSetup
    const runtime = side === 'right' ? participantState.rightLiberoRuntime : participantState.leftLiberoRuntime

    const libero1Id = setup?.libero1Id || ''
    const libero2Id = setup?.libero2Id || ''
    const boundLiberoIds = new Set([libero1Id, libero2Id].filter(Boolean))

    for (let i = 0; i < 6; i++) {
      if (boundLiberoIds.has(court[i])) {
        if (runtime.role1SlotIndex === i && runtime.role1PlayerId && !boundLiberoIds.has(runtime.role1PlayerId)) {
          court[i] = runtime.role1PlayerId
        } else if (runtime.role2SlotIndex === i && runtime.role2PlayerId && !boundLiberoIds.has(runtime.role2PlayerId)) {
          court[i] = runtime.role2PlayerId
        } else {
          court[i] = ''
        }
      }
    }
    return court
  }

  function buildLineupSnapshotPayload() {
    const participantState = toParticipantStateSnapshot(buildSnapshot())
    return {
      left: {
        court: buildCleanCourt(participantState, 'left'),
        middlePairIndexes: [...(participantState.leftLiberoSetup?.pairIndexes || [])],
        libero1Id: participantState.leftLiberoSetup?.libero1Id || '',
        libero2Id: participantState.leftLiberoSetup?.libero2Id || '',
      },
      right: {
        court: buildCleanCourt(participantState, 'right'),
        middlePairIndexes: [...(participantState.rightLiberoSetup?.pairIndexes || [])],
        libero1Id: participantState.rightLiberoSetup?.libero1Id || '',
        libero2Id: participantState.rightLiberoSetup?.libero2Id || '',
      },
      serveSide: participantState.serveSide,
    }
  }

  function ensureBootstrapEvents() {
    let changed = false
    if (!matchEvents.value.some((item) => item.type === 'roster_snapshot')) {
      appendMatchEvent('roster_snapshot', buildRosterSnapshotPayload(), { scheduleFlush: false })
      changed = true
    }
    if (!matchEvents.value.some((item) => item.type === 'lineup_snapshot' && item.gameNo === currentGameNo.value)) {
      appendMatchEvent('lineup_snapshot', buildLineupSnapshotPayload(), { scheduleFlush: false })
      changed = true
    }
    return changed
  }

  function syncCaptainState(options = {}) {
    const recordAutoEvent = !!options.recordAutoEvent
    let changed = false
    captainPromptQueue.value = []
    for (const side of ['left', 'right']) {
      const originalCaptainId = originalCaptainMemberId(side)
      const currentCaptainId = getCaptainBySide(side)
      const originalCaptainOnCourt = originalCaptainId && isOnCourt(side, originalCaptainId)
      if (originalCaptainOnCourt) {
        if (currentCaptainId !== originalCaptainId) {
          setCaptainBySide(side, originalCaptainId)
          changed = true
          if (recordAutoEvent) {
            appendMatchEvent('captain_change', {
              side: getParticipantSideByScreenSide(side),
              captainMemberId: originalCaptainId,
              originalCaptainMemberId: originalCaptainId,
              source: 'auto',
            })
          }
        }
        continue
      }

      if (currentCaptainId && isOnCourt(side, currentCaptainId)) {
        continue
      }

      if (currentCaptainId) {
        setCaptainBySide(side, '')
        changed = true
      }
      if (lineupReady.value && buildOnCourtMembers(side).length === 6) {
        captainPromptQueue.value.push(side)
      }
    }
    captainCandidateMemberId.value = captainPromptCandidates.value[0]?.id || ''
    return changed
  }

  function confirmCaptainSelection() {
    if (isReadOnly.value) return
    const side = captainPromptSide.value
    if (!side) return
    const member = captainPromptCandidates.value.find((item) => item.id === captainCandidateMemberId.value)
    if (!member) {
      uni.showToast({ title: '请先选择场上队长', icon: 'none' })
      return
    }
    setCaptainBySide(side, member.id)
    appendMatchEvent('captain_change', {
      side: getParticipantSideByScreenSide(side),
      captainMemberId: member.id,
      originalCaptainMemberId: originalCaptainMemberId(side),
      source: 'manual',
    })
    removeCaptainPrompt(side)
    persistState()
    scheduleEventFlush(200)
  }

  function pushHistory() {
    historyStack.value.push(buildHistorySnapshot())
    historyStack.value = historyStack.value.slice(-MAX_HISTORY_ENTRIES)
  }

  function syncRuntimeSideCollections() {
    captainPromptQueue.value = captainPromptQueue.value.map((side) => toggleSide(side))
    if (selectedBench.value.side) {
      selectedBench.value = {
        ...selectedBench.value,
        side: toggleSide(selectedBench.value.side),
      }
    }
  }

  function swapSides(reason) {
    const previousLeftTeam = leftTeam.value
    const previousRightTeam = rightTeam.value
    const swapped = swapMatchStateSides(buildSnapshot())
    applyState(swapped)
    leftTeam.value = previousRightTeam
    rightTeam.value = previousLeftTeam
    syncRuntimeSideCollections()
    appendMatchEvent('side_switch', {
      reason: reason || 'manual',
      screenLeftParticipantSide: screenLeftParticipantSide.value,
    })
  }

  function resetFinalGameSideSwitchState() {
    finalGameSideSwitchPending.value = false
    finalGameSideSwitchHandled.value = false
  }

  function clearKeepCurrentDisplaySideCountdown() {
    if (keepCurrentDisplaySideTimer) {
      clearInterval(keepCurrentDisplaySideTimer)
      keepCurrentDisplaySideTimer = null
    }
    keepCurrentDisplaySideCountdown.value = 0
  }

  function startKeepCurrentDisplaySideCountdown() {
    clearKeepCurrentDisplaySideCountdown()
    keepCurrentDisplaySideCountdown.value = 5
    keepCurrentDisplaySideTimer = setInterval(() => {
      if (keepCurrentDisplaySideCountdown.value <= 1) {
        clearKeepCurrentDisplaySideCountdown()
        return
      }
      keepCurrentDisplaySideCountdown.value -= 1
    }, 1000)
  }

  function clearResetMatchCountdown() {
    if (resetMatchCountdownTimer) {
      clearInterval(resetMatchCountdownTimer)
      resetMatchCountdownTimer = null
    }
    resetMatchCountdown.value = 0
  }

  function startResetMatchCountdown() {
    clearResetMatchCountdown()
    resetMatchCountdown.value = 10
    resetMatchCountdownTimer = setInterval(() => {
      if (resetMatchCountdown.value <= 1) {
        clearResetMatchCountdown()
        return
      }
      resetMatchCountdown.value -= 1
    }, 1000)
  }

  function shouldTriggerFinalGameSideSwitchPrompt(score) {
    return isDecidingGame.value
      && !finalGameSideSwitchPending.value
      && !finalGameSideSwitchHandled.value
      && Number(score) === Math.ceil(currentTargetPoints.value / 2)
  }

  function openFinalGameSideSwitchPrompt() {
    finalGameSideSwitchPending.value = true
  }

  function keepCurrentDisplaySide() {
    if (isReadOnly.value) return
    if (!canKeepCurrentDisplaySide.value) return
    clearKeepCurrentDisplaySideCountdown()
    finalGameSideSwitchPending.value = false
    finalGameSideSwitchHandled.value = true
    persistState()
  }

  function confirmDisplaySideSwitch() {
    if (switchSidesThrottle) return
    if (isReadOnly.value) return
    if (!finalGameSideSwitchPending.value) return
    switchSidesThrottle = true
    // 换边会原地交换两队花名册引用并落一条 side_switch，连点会打破快照与屏侧的对应
    setTimeout(() => { switchSidesThrottle = false }, 150)
    pushHistory()
    swapSides('deciding_game_mid_switch')
    finalGameSideSwitchPending.value = false
    finalGameSideSwitchHandled.value = true
    persistState()
  }

  function selectBench(side, memberId) {
    if (isReadOnly.value || !lineupReady.value || isLocked.value || isCaptainPromptActive.value || isFinalGameSideSwitchPromptActive.value) return
    if (!canSelectBenchPlayer(side, memberId)) return
    const same = selectedBench.value.side === side && selectedBench.value.memberId === memberId
    selectedBench.value = same ? { side: '', memberId: '' } : { side, memberId }
  }

  function handleCourtSlot(side, index) {
    if (isReadOnly.value || !lineupReady.value || isLocked.value || isCaptainPromptActive.value || isFinalGameSideSwitchPromptActive.value) return
    if (selectedBench.value.side !== side || !selectedBench.value.memberId) return
    const actualSide = toActualSide(side)
    const inMemberId = selectedBench.value.memberId
    ensurePlayerTrackMap(actualSide)

    if (!canPlayerSubstituteSlot(actualSide, inMemberId, index)) {
      selectedBench.value = { side: '', memberId: '' }
      uni.showToast({ title: '不符合排球对位换人规则', icon: 'none' })
      return
    }

    const currentCourt = getCourtBySide(actualSide)
    const currentBaseCourt = getBaseCourtBySide(actualSide)
    const tracks = getSlotTracksBySide(actualSide)
    const trackId = tracks[index]

    const outMemberId = currentBaseCourt[index] || currentCourt[index] || ''

    pushHistory()

    // 1. 底座层：更新法理持有人
    const nextBaseCourt = [...currentBaseCourt]
    nextBaseCourt[index] = inMemberId
    setBaseCourtBySide(actualSide, nextBaseCourt)

    // 2. 通道绑定：将新替补锁定在该通道
    const currentMap = ensurePlayerTrackMap(actualSide)
    setPlayerTrackMapBySide(actualSide, {
      ...currentMap,
      [inMemberId]: trackId,
    })

    // 3. 自由人 runtime 关联更新
    syncLiberoRuntimePlayer(actualSide, index, inMemberId)

    // 4. 物理层先替换为新队员（若自由人在场则退场，新队员进场）
    const nextCourt = [...currentCourt]
    nextCourt[index] = inMemberId
    setCourtBySide(actualSide, nextCourt)

    // 5. 重新结算自由人（由 settleTeamLibero 决定是否投影自由人）
    settleTeamLibero(actualSide)

    selectedBench.value = { side: '', memberId: '' }
    appendMatchEvent('substitution', {
      side: getParticipantSideByScreenSide(actualSide),
      outMemberId,
      inMemberId,
    })
    syncCaptainState({ recordAutoEvent: true })
    persistState()
  }

  function rotateCourt(side) {
    const actualSide = toActualSide(side)
    // 1. 旋转底座层
    const baseSource = getBaseCourtBySide(actualSide)
    const rotatedBase = [baseSource[3], baseSource[0], baseSource[1], baseSource[4], baseSource[5], baseSource[2]]
    setBaseCourtBySide(actualSide, rotatedBase)

    // 2. 旋转通道标识
    const trackSource = getSlotTracksBySide(actualSide)
    const rotatedTracks = [trackSource[3], trackSource[0], trackSource[1], trackSource[4], trackSource[5], trackSource[2]]
    setSlotTracksBySide(actualSide, rotatedTracks)

    // 3. 物理层同步旋转
    const courtSource = getCourtBySide(actualSide)
    const rotatedCourt = [courtSource[3], courtSource[0], courtSource[1], courtSource[4], courtSource[5], courtSource[2]]
    setCourtBySide(actualSide, rotatedCourt)
  }

  // ===== 0:0 首发轮次整体修正 =====
  // 场景：进比赛时副裁核对双方轮次，若小程序填写的首发轮次与实际不符，
  // 在本局 0:0 时允许整体旋转修正；任何一方出现比分后入口按钮自动消失。
  const isRotationAdjustSheetVisible = ref(false)
  const canAdjustStartingRotation = computed(() => (
    lineupReady.value
    && Number(leftScore.value) === 0
    && Number(rightScore.value) === 0
    && !matchEnded.value
    && !isTransitioningToNextGame.value
  ))

  // 与 lineup.vue 的 rotateCurrentEditorCourt 语义一致：clockwise=顺时针=rotateCourt 现有置换。
  // 含义 new[i] = old[perm[i]]：顺时针 [3,0,1,4,5,2]，逆时针 [1,2,5,0,3,4]（顺时针的逆）。
  const STARTING_ROTATION_PERMUTES = {
    clockwise: [3, 0, 1, 4, 5, 2],
    counterclockwise: [1, 2, 5, 0, 3, 4],
  }

  function permuteCourtArray(court, direction) {
    const permute = STARTING_ROTATION_PERMUTES[direction === 'counterclockwise' ? 'counterclockwise' : 'clockwise']
    const source = Array.isArray(court) ? court : []
    // map 产生新数组不碰原引用；缺员槽位（'' / undefined）归一为空串
    return permute.map((sourceIndex) => source[sourceIndex] || '')
  }

  // 旋转单个槽位下标：顺时针复用 rotateSlotIndex 现有映射；逆时针用其逆映射。
  function rotateSlotIndexByDirection(slotIndex, direction) {
    if (direction === 'counterclockwise') {
      const inverseMap = { 0: 3, 1: 0, 2: 1, 3: 4, 4: 5, 5: 2 }
      return inverseMap[slotIndex] ?? -1
    }
    return rotateSlotIndex(slotIndex)
  }

  function openRotationAdjustSheet() {
    if (!canAdjustStartingRotation.value) return
    if (isReadOnly.value || isLocked.value || isCaptainPromptActive.value || isFinalGameSideSwitchPromptActive.value) return
    isRotationAdjustSheetVisible.value = true
  }

  function closeRotationAdjustSheet() {
    isRotationAdjustSheetVisible.value = false
  }

  // 比分一旦出现（或跨局过渡/终场），入口条件失效，弹窗必须自动收起
  // （sync：加分是离散动作，弹窗应在同一 tick 内立即关闭，而非等下一渲染帧）
  watch(canAdjustStartingRotation, (next) => {
    if (!next) {
      isRotationAdjustSheetVisible.value = false
    }
  }, { flush: 'sync' })

  function rotateStartingLineup(side, direction) {
    if (!canAdjustStartingRotation.value) return
    if (isReadOnly.value || isLocked.value || isCaptainPromptActive.value || isFinalGameSideSwitchPromptActive.value) return
    const actualSide = toActualSide(side)
    pushHistory()

    // 1. 三层数组同步旋转：底座层 / 通道标识 / 物理层（传 actualSide，与 rotateCourt 一致）
    setBaseCourtBySide(actualSide, permuteCourtArray(getBaseCourtBySide(actualSide), direction))
    setSlotTracksBySide(actualSide, permuteCourtArray(getSlotTracksBySide(actualSide), direction))
    setCourtBySide(actualSide, permuteCourtArray(getCourtBySide(actualSide), direction))

    // 2. 自由人 runtime：传原始 side（helper 内部自己 toActualSide，与 addScore 的 rotateTeamLiberoRuntime 一致）
    const runtime = cloneLiberoRuntime(getLiberoRuntimeBySide(side))
    runtime.role1SlotIndex = rotateSlotIndexByDirection(runtime.role1SlotIndex, direction)
    runtime.role2SlotIndex = rotateSlotIndexByDirection(runtime.role2SlotIndex, direction)
    setLiberoRuntimeBySide(side, runtime)

    // 3. 自由人绑定配置：pairIndexes 逐个旋转（过滤无效下标）；
    //    没有现成 setter，按 actualSide 直接赋值（与 applyState 的写法一致）
    const rotatedSetup = cloneLiberoSetup(getLiberoSetupBySide(side))
    rotatedSetup.pairIndexes = (rotatedSetup.pairIndexes || [])
      .map((slotIndex) => rotateSlotIndexByDirection(slotIndex, direction))
      .filter((slotIndex) => slotIndex >= 0)
    if (actualSide === 'right') {
      rightLiberoSetup.value = rotatedSetup
    } else {
      leftLiberoSetup.value = rotatedSetup
    }

    // 4. 首发快照同步旋转（下一局草稿来源，必须与修正后的首发保持一致）
    if (actualSide === 'right') {
      startingRightCourt.value = permuteCourtArray(startingRightCourt.value, direction)
    } else {
      startingLeftCourt.value = permuteCourtArray(startingLeftCourt.value, direction)
    }

    // 5. 重新结算自由人投影（轮转不改变队长在不在场上，无需 syncCaptainState）
    settleTeamLibero(actualSide)

    // 6. 追加修正帧：同局会出现第二帧 lineup_snapshot，服务端恢复/记录表均取最后一帧
    appendMatchEvent('lineup_snapshot', {
      ...buildLineupSnapshotPayload(),
      reason: 'starting_rotation_adjust',
      direction,
      side: getParticipantSideByScreenSide(actualSide),
    })
    persistState()
  }

  function checkWinCondition(myScore, opponentScore) {
    const capPoint = Number(info.value.capPoint || 99)
    if (myScore >= capPoint) return true
    if (myScore < currentTargetPoints.value) return false
    return info.value.enableDeuce === false ? myScore > opponentScore : myScore - opponentScore >= 2
  }

  function isGamePointScore(myScore, opponentScore) {
    return !checkWinCondition(myScore, opponentScore) && checkWinCondition(myScore + 1, opponentScore)
  }

  function isMatchPointScore(side, myScore, opponentScore) {
    if (!isGamePointScore(myScore, opponentScore)) return false
    // V32 打满三局：未到最后一局时恒不播"赛点"（2:0 后的局点只是普通局点，比胜还需打满第三局）
    if (info.value.forceFullGames === true && currentGameNo.value < Number(info.value.bestOf || 3)) return false
    const currentWins = side === 'left' ? leftGameWins.value : rightGameWins.value
    return currentWins + 1 >= Number(info.value.gamesToWin || 2)
  }

  function clearNextLineupTimer() {
    if (!nextLineupTimer) return
    clearTimeout(nextLineupTimer)
    nextLineupTimer = null
  }

  function scheduleNextLineup() {
    clearNextLineupTimer()
    nextLineupTimer = setTimeout(() => {
      nextLineupTimer = null
      goToNextLineup()
    }, 2000)
  }

  async function goToNextLineup() {
    transitionSyncError.value = ''
    const eventSynced = await flushPendingEvents()
    if (!eventSynced) {
      isTransitioningToNextGame.value = false
      transitionSyncError.value = '本局比分尚未同步，请重试后再进入下一局。'
      uni.showToast({ title: '比分同步失败，请重试', icon: 'none' })
      return
    }
    const nextServeParticipantSide = toggleSide(getParticipantSideByScreenSide(currentGameStartServeSide.value))
    const state = swapMatchStateSides(buildSnapshot())
    const nextServeSide = state.screenLeftParticipantSide === 'right'
      ? toggleSide(nextServeParticipantSide)
      : nextServeParticipantSide
    state.lineupReady = false
    state.finalGameSideSwitchPending = false
    state.finalGameSideSwitchHandled = false
    state.draftLeftCourt = cloneCourt(state.startingLeftCourt?.some(Boolean) ? state.startingLeftCourt : state.baseLeftCourt)
    state.draftRightCourt = cloneCourt(state.startingRightCourt?.some(Boolean) ? state.startingRightCourt : state.baseRightCourt)
    state.draftServeSide = nextServeSide
    state.matchEvents = [
      ...(Array.isArray(state.matchEvents) ? state.matchEvents : []),
      {
        seq: Number(state.nextEventSeq || 1),
        type: 'side_switch',
        gameNo: Number(state.currentGameNo || 1),
        leftScore: 0,
        rightScore: 0,
        serveSide: nextServeParticipantSide,
        payload: {
          reason: 'between_games',
          screenLeftParticipantSide: state.screenLeftParticipantSide,
          runtime: {
            screenLeftParticipantSide: state.screenLeftParticipantSide,
            serveSide: state.serveSide,
            currentGameStartServeSide: state.currentGameStartServeSide,
            leftTimeouts: state.leftTimeouts,
            rightTimeouts: state.rightTimeouts,
            leftCourt: cloneCourt(state.leftCourt),
            rightCourt: cloneCourt(state.rightCourt),
            baseLeftCourt: cloneCourt(state.baseLeftCourt),
            baseRightCourt: cloneCourt(state.baseRightCourt),
            leftLiberoSetup: cloneLiberoSetup(state.leftLiberoSetup),
            rightLiberoSetup: cloneLiberoSetup(state.rightLiberoSetup),
            leftLiberoRuntime: cloneLiberoRuntime(state.leftLiberoRuntime),
            rightLiberoRuntime: cloneLiberoRuntime(state.rightLiberoRuntime),
            leftCaptainMemberId: state.leftCaptainMemberId,
            rightCaptainMemberId: state.rightCaptainMemberId,
            startingLeftCourt: cloneCourt(state.startingLeftCourt),
            startingRightCourt: cloneCourt(state.startingRightCourt),
          },
        },
        syncStatus: 'pending',
      },
    ]
    state.nextEventSeq = Number(state.nextEventSeq || 1) + 1
    saveMatchState(matchId.value, state)
    // 过渡事件携带新局运行时（自由人绑定/屏侧/发球/开局站位），跳转前尽力先行
    // 同步：首发页若被迫走服务器重建路径，服务端已有该局运行时可恢复绑定。
    // 离线失败时保持 pending，由首发页/记分页常规补传兜底。
    const transitionEvent = state.matchEvents[state.matchEvents.length - 1]
    if (transitionEvent && transitionEvent.syncStatus === 'pending') {
      try {
        await request('/api/v1/matches/' + matchId.value + '/events', matchLockRequestOptions({
          method: 'PUT',
          data: {
            events: [{
              eventSeq: transitionEvent.seq,
              eventType: transitionEvent.type,
              gameNo: transitionEvent.gameNo,
              leftScore: transitionEvent.leftScore,
              rightScore: transitionEvent.rightScore,
              serveSide: transitionEvent.serveSide,
              payloadJson: JSON.stringify(transitionEvent.payload || {}),
            }],
          },
          silent: true,
        }))
        transitionEvent.syncStatus = 'synced'
        state.lastSyncedEventSeq = Math.max(
          Number(state.lastSyncedEventSeq || 0),
          Number(transitionEvent.seq || 0),
        )
        saveMatchState(matchId.value, state)
      } catch (_) {
        // 同步失败不阻断跨局流程
      }
    }
    transferringMatchLock = true
    uni.redirectTo({
      url: buildLineupUrl({
        ...pageQuery.value,
        serveSide: nextServeSide,
        lockToken: sessionLockToken.value,
      }),
    })
  }

  function retryNextLineup() {
    if (isReadOnly.value) return
    isTransitioningToNextGame.value = true
    void goToNextLineup()
  }

  function finishGame(winnerSide) {
    isTransitioningToNextGame.value = true
    gameScores.value.push({
      gameNo: currentGameNo.value,
      leftScore: leftScore.value,
      rightScore: rightScore.value,
      winnerSide,
      screenLeftParticipantSide: screenLeftParticipantSide.value,
    })

    if (winnerSide === 'left') {
      leftGameWins.value += 1
    } else {
      rightGameWins.value += 1
    }

    // V32 打满三局：终场条件从"先到 gamesToWin 胜局"改为"打满 bestOf 局按胜局定胜负"（3:0 / 2:1），
    // 2:0 后照常进第三局（走现有 scheduleNextLineup 流程，第三局仍为决胜局 15 分制）
    const forceFullGames = info.value.forceFullGames === true
    const matchOver = forceFullGames
      ? currentGameNo.value >= Number(info.value.bestOf || 3)
      : (leftGameWins.value >= Number(info.value.gamesToWin || 2) || rightGameWins.value >= Number(info.value.gamesToWin || 2))
    if (matchOver) {
      winnerName.value = leftGameWins.value > rightGameWins.value ? leftTeam.value.name : rightTeam.value.name
      matchEnded.value = true
      persistState()

      // 完局即锁定待结算：立即冲刷事件，保证 finish 请求发出前事件已全部落库
      void flushPendingEventsImmediately()
      return
    }

    currentGameNo.value += 1
    leftScore.value = 0
    rightScore.value = 0
    leftTimeouts.value = 2
    rightTimeouts.value = 2
    lineupReady.value = false
    resetFinalGameSideSwitchState()
    selectedBench.value = { side: '', memberId: '' }
    persistState()
    scheduleNextLineup()
  }

  function addScore(side) {
    if (addScoreThrottle) return
    if (isReadOnly.value || !lineupReady.value || isLocked.value || isCaptainPromptActive.value || isFinalGameSideSwitchPromptActive.value || isTransitioningToNextGame.value) return
    addScoreThrottle = true
    setTimeout(() => { addScoreThrottle = false }, 150)
    pushHistory()
    const actualSide = toActualSide(side)

    const isServiceOver = serveSide.value !== actualSide

    if (actualSide === 'left') {
      leftScore.value += 1
    } else {
      rightScore.value += 1
    }

    if (isServiceOver) {
      rotateCourt(actualSide)
      rotateTeamLiberoRuntime(side)
      serveSide.value = actualSide
    }

    settleAllLiberoStates()
    syncCaptainState({ recordAutoEvent: true })

    appendMatchEvent('score_snapshot', {
      reason: 'score',
      scoringSide: getParticipantSideByScreenSide(actualSide),
      serviceOver: isServiceOver,
    })

    const myScore = actualSide === 'left' ? leftScore.value : rightScore.value
    const opponentScore = actualSide === 'left' ? rightScore.value : leftScore.value
    const isMatchPoint = isMatchPointScore(actualSide, myScore, opponentScore)
    const isGamePoint = !isMatchPoint && isGamePointScore(myScore, opponentScore)
    void announceScore(actualSide, myScore, opponentScore, {
      isServiceOver,
      isGamePoint,
      isMatchPoint,
    })
    if (shouldTriggerFinalGameSideSwitchPrompt(myScore)) {
      openFinalGameSideSwitchPrompt()
      persistState()
      return
    }
    if (checkWinCondition(myScore, opponentScore)) {
      finishGame(actualSide)
      return
    }
    persistState()
  }

  function undo() {
    if (undoThrottle) return
    if (isReadOnly.value || !historyStack.value.length || isLocked.value || isFinalGameSideSwitchPromptActive.value) return
    undoThrottle = true
    // 撤销代价更大（连点会退两步并各写一条幽灵快照事件），300ms 内只认一次
    setTimeout(() => { undoThrottle = false }, 300)
    const snapshot = historyStack.value.pop()
    const remainingHistory = historyStack.value
    const previousLastSyncedEventSeq = lastSyncedEventSeq.value
    const previousMaxEventSeq = matchEvents.value.reduce((max, item) => Math.max(max, Number(item?.seq || 0)), 0)
    const previousScreenLeftParticipantSide = normalizeParticipantSide(screenLeftParticipantSide.value)
    applyState(snapshot)
    // 撤销是对「最后一分之前」的回退：若此刻正处于跨局过渡（finishGame 已置过渡锁并预约了
    // 下一局阵容跳转），必须一并终止——否则比分回退了，得分入口仍被 isTransitioningToNextGame
    // 锁死，且挂起的跳转定时器仍会把页面拽去下一局阵容页（forceFullGames 2:0 后过渡窗口可撤销）。
    clearNextLineupTimer()
    isTransitioningToNextGame.value = false
    historyStack.value = remainingHistory
    // 撤销跨越换边边界时：快照只恢复球场/比分坐标，leftTeam/rightTeam 花名册引用
    // 是 swapSides 在快照之外原地交换的，必须随屏侧翻转同步换回，
    // 否则名册与球场错位，后续换人资格校验与自由人结算都会张冠李戴（自由人克隆）
    if (normalizeParticipantSide(screenLeftParticipantSide.value) !== previousScreenLeftParticipantSide) {
      const previousLeftTeam = leftTeam.value
      leftTeam.value = rightTeam.value
      rightTeam.value = previousLeftTeam
      syncRuntimeSideCollections()
    }
    lastSyncedEventSeq.value = Math.max(lastSyncedEventSeq.value, previousLastSyncedEventSeq)
    nextEventSeq.value = Math.max(nextEventSeq.value, lastSyncedEventSeq.value + 1, previousMaxEventSeq + 1)
    syncCaptainState({ recordAutoEvent: false })
    // 撤销后应保留的事件水位：applyState 已把本地事件列表回滚到被撤销动作之前，
    // 它的最大序号就是「应当保留的最后一个事件」。后端据此把此前已同步进库、且 seq 大于
    // 该水位的换人/暂停/队长变更/换边标记为已撤销，避免记录页/战报继续显示幽灵事件。
    const revertToSeq = matchEvents.value.reduce((max, item) => Math.max(max, Number(item?.seq || 0)), 0)
    appendMatchEvent('score_snapshot', {
      reason: 'undo',
      leftScore: leftScore.value,
      rightScore: rightScore.value,
      revertToSeq,
    })
    persistState()
    scheduleEventFlush(200)
  }

  function useTimeout(side) {
    if (timeoutThrottle) return
    if (isReadOnly.value || isLocked.value || isCaptainPromptActive.value || isFinalGameSideSwitchPromptActive.value) return
    timeoutThrottle = true
    // 暂停同样入栈历史，连点会在同一暂停窗口里重复扣减暂停次数
    setTimeout(() => { timeoutThrottle = false }, 150)
    const actualSide = toActualSide(side)
    if (actualSide === 'left') {
      if (leftTimeouts.value <= 0) return
      pushHistory()
      leftTimeouts.value -= 1
    } else {
      if (rightTimeouts.value <= 0) return
      pushHistory()
      rightTimeouts.value -= 1
    }
    appendMatchEvent('timeout', { side: getParticipantSideByScreenSide(actualSide) })
    persistState()
  }

  function openTimeoutSheet() {
    if (isReadOnly.value || isLocked.value || isCaptainPromptActive.value || isFinalGameSideSwitchPromptActive.value) return
    const options = []
    const sides = []
    if ((toActualSide('left') === 'left' ? leftTimeouts.value : rightTimeouts.value) > 0) {
      options.push(`${leftDisplayTeamName.value}暂停`)
      sides.push('left')
    }
    if ((toActualSide('right') === 'left' ? leftTimeouts.value : rightTimeouts.value) > 0) {
      options.push(`${rightDisplayTeamName.value}暂停`)
      sides.push('right')
    }
    if (!options.length) return
    uni.showActionSheet({
      itemList: options,
      success: (res) => {
        const side = sides[res.tapIndex]
        if (side) useTimeout(side)
      },
    })
  }

  function retire(side) {
    if (retireThrottle) return
    if (isReadOnly.value || isLocked.value || isCaptainPromptActive.value || isFinalGameSideSwitchPromptActive.value) return
    const actualSide = toActualSide(side)
    retireThrottle = true
    // 退赛是不可逆重操作：连点会重复入栈历史并重复改写胜负，150ms 内只认一次
    setTimeout(() => { retireThrottle = false }, 150)
    uni.showModal({
      title: '确认退赛',
      content: `确认 ${side === 'left' ? leftDisplayTeamName.value : rightDisplayTeamName.value} 退赛？`,
      success: (res) => {
        if (!res.confirm) return
        pushHistory()
        retiredSide.value = actualSide
        if (actualSide === 'left') {
          rightGameWins.value = Number(info.value.gamesToWin || 2)
          winnerName.value = rightTeam.value.name
        } else {
          leftGameWins.value = Number(info.value.gamesToWin || 2)
          winnerName.value = leftTeam.value.name
        }
        matchEnded.value = true
        persistState()

        // 退赛即进入待结算：立即冲刷，不等 800ms 事件防抖
        void flushPendingEventsImmediately()
      },
    })
  }

  function openRetireSheet() {
    if (isReadOnly.value || isLocked.value || isCaptainPromptActive.value || isFinalGameSideSwitchPromptActive.value) return
    uni.showActionSheet({
      itemList: [`${leftDisplayTeamName.value}退赛`, `${rightDisplayTeamName.value}退赛`],
      success: (res) => {
        if (res.tapIndex === 0) retire('left')
        if (res.tapIndex === 1) retire('right')
      },
    })
  }

  async function resetMatch() {
    if (isReadOnly.value || !canResetMatch.value) return
    await runResetMatch(async () => {
      clearResetMatchCountdown()
      if (!matchId.value) {
        clearMatchState(matchId.value)
        uni.redirectTo({
          url: buildLineupUrl(pageQuery.value),
        })
        return
      }

      uni.showLoading({ title: '重新开始中...', mask: true })
      try {
        await request('/api/v1/matches/' + matchId.value + '/restart', matchLockRequestOptions({
          method: 'PUT',
        }))
        clearMatchState(matchId.value)
        clearMatchLockToken(matchId.value)
        uni.redirectTo({
          url: buildLineupUrl(pageQuery.value),
        })
      } catch (_) {
        // request helper already handles toast
      } finally {
        uni.hideLoading()
      }
    })
  }

  async function syncAndBack() {
    // 双击/重入会并发发出两个 /finish，用与羽毛球侧同名的标志拦截（便于日后收敛）
    if (isSyncingSettlement) return
    isSyncingSettlement = true
    try {
    if (isReadOnly.value) {
      uni.showToast({ title: '执裁权已丢失，不能结算比赛', icon: 'none' })
      return
    }
    if (!matchId.value) {
      uni.showToast({ title: '缺少比赛 ID', icon: 'none' })
      return
    }

    let winnerSide = ''
    if (retiredSide.value) {
      winnerSide = retiredSide.value === 'left' ? 'right' : 'left'
    } else if (leftGameWins.value > rightGameWins.value) {
      winnerSide = 'left'
    } else if (rightGameWins.value > leftGameWins.value) {
      winnerSide = 'right'
    }

    if (!winnerSide) {
      uni.showToast({ title: '未分出胜负，无法同步', icon: 'none' })
      return
    }

    const eventSynced = await flushPendingEvents()
    if (!eventSynced) {
      uni.showToast({ title: '比赛记录未完整同步，请稍后重试', icon: 'none' })
      return
    }

    const participantWinnerSide = toParticipantWinnerSide(winnerSide)
    const participantRetiredSide = retiredSide.value ? getParticipantSideByScreenSide(retiredSide.value) : null
    const participantGameScores = gameScores.value.map((item) => toParticipantGameScore(item))
    const participantTotals = toParticipantGameScore({
      leftScore: leftScore.value,
      rightScore: rightScore.value,
    })
    const participantGameWins = screenLeftParticipantSide.value === 'right'
      ? { left: rightGameWins.value, right: leftGameWins.value }
      : { left: leftGameWins.value, right: rightGameWins.value }

      await request('/api/v1/matches/' + matchId.value + '/finish', matchLockRequestOptions({
        method: 'PUT',
        data: {
          winnerSide: participantWinnerSide,
          leftScore: participantTotals.leftScore,
          rightScore: participantTotals.rightScore,
          leftGameWins: participantGameWins.left,
          rightGameWins: participantGameWins.right,
          gameScores: participantGameScores,
          retiredSide: participantRetiredSide,
        },
      }))
      uni.showToast({ title: '结算成功', icon: 'success' })
      stopMatchLockHeartbeat()
      clearMatchState(matchId.value)
      clearMatchLockToken(matchId.value)
      setTimeout(() => {
        uni.redirectTo({
          url: '/pages/volleyball/record?tournamentId=' + encodeURIComponent(tournamentId.value)
            + '&matchId=' + encodeURIComponent(matchId.value),
        })
      }, 1000)
    } catch (_) {
      // request handles toast
    } finally {
      isSyncingSettlement = false
    }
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
        forceFullGames: data.forceFullGames === true,
      }
      if (!data.left?.id || !data.right?.id) {
        throw new Error('对阵未确定')
      }

      leftTeam.value = normalizeTeam(data.left) || { name: '主队', members: [] }
      rightTeam.value = normalizeTeam(data.right) || { name: '客队', members: [] }

      if (leftTeam.value.members.length < 6 || rightTeam.value.members.length < 6) {
        throw new Error('双方队伍都至少需要 6 名队员')
      }

      const cached = loadMatchState(matchId.value)
      const serverMaxEventSeq = getMaxRecoveredEventSeq(data)
      const shouldUseCachedState = shouldUseLocalRecoveryCache(data, cached, lockSessionContinued.value)
      if (!shouldUseCachedState || !cached?.lineupReady) {
        if (isReadOnly.value) return
        transferringMatchLock = true
        uni.redirectTo({
          url: buildLineupUrl({
            ...pageQuery.value,
            lockToken: sessionLockToken.value,
            forceServerRecovery: '1',
          }),
        })
        return
      }
      applyState(cached)
      lastSyncedEventSeq.value = Math.max(lastSyncedEventSeq.value, serverMaxEventSeq)
      nextEventSeq.value = Math.max(nextEventSeq.value, serverMaxEventSeq + 1)
      if (screenLeftParticipantSide.value === 'right') {
        const currentLeftTeam = leftTeam.value
        leftTeam.value = rightTeam.value
        rightTeam.value = currentLeftTeam
      }
      const isNewGameEntry = !matchEvents.value.some((item) => item.type === 'lineup_snapshot' && item.gameNo === currentGameNo.value)
      if (isNewGameEntry) {
        leftCaptainMemberId.value = ''
        rightCaptainMemberId.value = ''
      }
      const initialized = ensureAllLiberoRuntimeReady()
      const settled = settleAllLiberoStates()
      const bootstrapped = ensureBootstrapEvents()
      const captainChanged = syncCaptainState({ recordAutoEvent: true })
      if (initialized || settled || bootstrapped || captainChanged) {
        persistState()
      }
      scheduleEventFlush(200)
    } catch (error) {
      isError.value = true
      errorText.value = error?.message || '加载排球记分牌失败'
    } finally {
      loading.value = false
    }
  }

  // ========================================
  // 配色选择：直接从四套硬编码预设中选取
  // phone-dark / phone-light / pad-dark / pad-light
  // ========================================
  function loadHardcodedTheme() {
    const preset = getDefaultThemeDraftByDevice(themeDevice.value, themeMode.value)
    for (const item of THEME_DEBUG_TOKENS) {
      themeDraft[item.key] = preset[item.key]
    }
    syncThemeHexInputs()
  }

  function syncThemeHexInputs() {
    for (const item of THEME_DEBUG_TOKENS) {
      themeHexInputs[item.key] = themeDraft[item.key]
    }
  }

  // Init theme from local preference of current account + current device.
  applyThemeModeForCurrentContext()

  // Re-read theme preference when device type changes.
  watch(themeDevice, (nextDevice, prevDevice) => {
    if (!prevDevice || nextDevice === prevDevice) return
    applyThemeModeForCurrentContext()
  })

  watch(
    () => finalGameSideSwitchPending.value,
    (visible) => {
      if (visible) {
        startKeepCurrentDisplaySideCountdown()
      } else {
        clearKeepCurrentDisplaySideCountdown()
      }
    },
    { immediate: true }
  )

  watch(
    () => isLocked.value,
    (locked) => {
      if (locked) {
        startResetMatchCountdown()
      } else {
        clearResetMatchCountdown()
      }
    },
    { immediate: true }
  )

onLoad(async (options) => {
  tournamentId.value = options?.tournamentId || ''
  matchId.value = options?.matchId || ''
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
  if (!(await guardProfileBeforeAction('请先完善个人资料，再进入记分'))) {
    navigateBackOrHome()
    return
  }
  const allowed = await requireMatchOperator(matchId.value)
  if (!allowed) {
    setTimeout(() => navigateBackOrHome(), 1500)
    return
  }
  if (!(await setupMatchLock())) return
  bindViewportListeners()
  loadMatch()
})

  onUnmounted(() => {
    destroyScoreAnnouncer()
    lockGuard.stop()
    stopMatchLockHeartbeat()
    if (typeof uni.offWindowResize === 'function') {
      uni.offWindowResize(handleWindowResize)
    }
    // #ifdef H5
    window.removeEventListener('resize', updateH5PortraitPreview)
    // #endif
    if (eventFlushTimer) {
      clearTimeout(eventFlushTimer)
      eventFlushTimer = null
    }
    clearEventFlushRetry()
    clearNextLineupTimer()
    clearKeepCurrentDisplaySideCountdown()
    clearResetMatchCountdown()
  })

  onUnload(() => {
    stopMatchLockHeartbeat()
    // 清理挂起的事件冲刷定时器：页面跳转后若放任其触发，persistState 会把
    // 已销毁页面的旧状态写回 storage，覆盖 goToNextLineup 刚保存的过渡状态
    //（转交分支必须在此掐掉；非转交分支的冲刷函数自身也会先清它，此处先清无害）
    if (eventFlushTimer) {
      clearTimeout(eventFlushTimer)
      eventFlushTimer = null
    }
    clearEventFlushRetry()
    lockGuard.stop()
    if (!transferringMatchLock) {
      // B1 先冲刷后释锁：释锁后 PUT /events 必 403，未同步事件必须赶在释锁前上云，
      // 冲刷与释锁不能并发赛跑（释锁先到则事件全灭）。已出栈的请求不随页面卸载回收，
      // 发起后即可继续卸载；冲刷失败释锁照发——releaseCurrentMatchLock 本就吞错
      // best-effort（releaseLockPromise 去重不受链式影响），未同步事件留在缓存由
      // 下次进入续传，75s 租约兜底。排球退出路径（返回键/遮罩返回）由此首次获得冲刷
      void flushPendingEventsImmediately()
        .catch(() => {})
        .finally(() => {
          releaseCurrentMatchLock()
          // 释锁后 in-flight 冲刷若失败，其 catch 会在上方 onUnload 同步清过
          // retry 定时器之后才 arm scheduleEventFlushRetry，而释锁后每次重试
          // 必 403（写守卫），会形成无界后台循环钉住闭包，故冲刷结算后再清一次
          // 掐断；数据兜底仍是本地缓存 + 下次进入续传
          clearEventFlushRetry()
        })
    }
    // transferringMatchLock=true（goToNextLineup → redirectTo 名单页）：转交锁
    // 不冲刷不释锁，同一 token 由名单页续用，释锁会打断转交
  })

  onBackPress(() => {
    if (isFinalGameSideSwitchPromptActive.value) {
      uni.showToast({
        title: '请先处理换边提示',
        icon: 'none',
        duration: 2000,
      })
      return true
    }
    if (isReadOnly.value || isLocked.value) {
      return false
    }
    uni.showToast({
      title: '比赛进行中，请先完成结算',
      icon: 'none',
      duration: 2000,
    })
    return true
  })

  return {
    // core state
    loading,
    isError,
    lockDenied,
    lockDeniedMessage,
    lockGuard,
    errorText,
    tournamentId,
    matchId,
    info,
    leftTeam,
    rightTeam,
    pageQuery,
    displaySideSwapped,
    screenLeftParticipantSide,
    // score state
    leftScore,
    rightScore,
    currentGameStartServeSide,
    leftLiberoSetup,
    rightLiberoSetup,
    leftLiberoRuntime,
    rightLiberoRuntime,
    leftGameWins,
    rightGameWins,
    currentGameNo,
    gameScores,
    serveSide,
    leftTimeouts,
    rightTimeouts,
    leftCourt,
    rightCourt,
    baseLeftCourt,
    baseRightCourt,
    startingLeftCourt,
    startingRightCourt,
    historyStack,
    matchEvents,
    retiredSide,
    matchEnded,
    winnerName,
    selectedBench,
    lineupReady,
    isTransitioningToNextGame,
    transitionSyncError,
    retryNextLineup,
    finalGameSideSwitchPending,
    finalGameSideSwitchHandled,
    buildSnapshot,
    goToNextLineup,
    finishGame,
    persistState,
    // captain
    leftCaptainMemberId,
    rightCaptainMemberId,
    captainPromptQueue,
    captainCandidateMemberId,
    // display computeds
    leftDisplayTeam,
    rightDisplayTeam,
    leftDisplayTeamName,
    rightDisplayTeamName,
    leftDisplayScore,
    rightDisplayScore,
    leftDisplayGameWins,
    rightDisplayGameWins,
    displayServeSide,
    winnerDisplayName,
    settlementWinnerSide,
    settlementWinnerTeamName,
    settlementLoserTeamName,
    settlementScoreText,
    settlementScoreSummary,
    leftCourtDisplaySlots,
    rightCourtDisplaySlots,
    captainPromptSide,
    isCaptainPromptActive,
    captainPromptCandidates,
    isFinalGameSideSwitchPromptActive,
    canKeepCurrentDisplaySide,
    keepCurrentDisplaySideLabel,
    resetMatchCountdown,
    canResetMatch,
    resetMatchLabel,
    resetMatchRunning,
    captainPromptTeamName,
    isLocked,
    isReadOnly,
    isDecidingGame,
    currentTargetPoints,
    finishedGameScores,
    scoreSummary,
    finalGameSideSwitchScoreText,
    displayGameScores,
    // screen adaptation
    windowWidth,
    windowHeight,
    orientation,
    isTablet,
    sizeBand,
    pageClassNames,
    useLandscapePreview,
    rootPageStyle,
    // theme debugger
    isThemeDebuggerEnabled,
    themeDebuggerCollapsed,
    themeMode,
    themeModeLabel,
    themeModeOptions,
    isThemeModePickerOpen,
    activeThemeToken,
    activeThemeTokenMeta,
    activeThemeRgb,
    themeDraft,
    themeHexInputs,
    themeTokenOptions,
    themeStyleVars,
    rgbChannels,
    sliderTrackBackgroundColor,
    // score voice
    isScoreMuted,
    toggleScoreMuted,
    // actions
    addScore,
    undo,
    openTimeoutSheet,
    openRetireSheet,
    selectBench,
    handleCourtSlot,
    jerseyText,
    isOnCourt,
    canSelectBenchPlayer,
    canPlayerSubstituteSlot,
    getPlayerState,
    isLiberoMember,
    leftSlotTracks,
    rightSlotTracks,
    leftPlayerTrackMap,
    rightPlayerTrackMap,
    isCurrentCaptain,
    confirmCaptainSelection,
    keepCurrentDisplaySide,
    confirmDisplaySideSwitch,
    resetMatch,
    syncAndBack,
    loadMatch,
    applyState,
    settleAllLiberoStates,
    settleTeamLibero,
    rotateCourt,
    rotateTeamLiberoRuntime,
    canAdjustStartingRotation,
    isRotationAdjustSheetVisible,
    openRotationAdjustSheet,
    closeRotationAdjustSheet,
    rotateStartingLineup,
    handleWindowResize,
    // theme debugger actions
    setActiveThemeToken,
    handleThemeHexInput,
    normalizeThemeHexInput,
    previewActiveThemeChannel,
    commitActiveThemeChannel,
    toggleThemeDebugger,
    toggleThemeDebuggerUnlock,
    openThemeModePicker,
    closeThemeModePicker,
    setThemeMode,
    resetThemeDraft,
    copyThemeVariables,
  }
}
