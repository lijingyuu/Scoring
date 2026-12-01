import { computed, reactive } from 'vue'

/**
 * 运行时外观：强调色 + 明暗模式。
 *
 * 只保存视觉偏好，不承载任何业务语义。控制器不引用本模块。
 */

export const ACCENTS = [
  { id: 'volt', label: 'VOLT', cn: '荧光', color: '#d6ff3f' },
  { id: 'flare', label: 'FLARE', cn: '信号', color: '#ff4a1c' },
  { id: 'cobalt', label: 'COBALT', cn: '电光', color: '#2f4bff' },
]

export const MODES = [
  { id: 'light', label: '白天', en: 'DAY' },
  { id: 'dark', label: '夜间', en: 'NIGHT' },
  { id: 'system', label: '跟随', en: 'AUTO' },
]

const STORAGE_KEY = 'eunomia.ui.theme.v1'
const ACCENT_IDS = ACCENTS.map((item) => item.id)
const MODE_IDS = MODES.map((item) => item.id)

function readSystemTheme() {
  try {
    if (typeof uni !== 'undefined' && typeof uni.getSystemInfoSync === 'function') {
      const info = uni.getSystemInfoSync()
      if (info && (info.theme === 'light' || info.theme === 'dark')) return info.theme
    }
  } catch (_) {
    /* noop */
  }
  try {
    if (typeof window !== 'undefined' && window.matchMedia) {
      return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
    }
  } catch (_) {
    /* noop */
  }
  return 'light'
}

function readStorage() {
  try {
    const saved = uni.getStorageSync(STORAGE_KEY)
    if (saved && typeof saved === 'object') return saved
  } catch (_) {
    /* noop */
  }
  return null
}

function writeStorage() {
  try {
    uni.setStorageSync(STORAGE_KEY, {
      accent: state.accent,
      mode: state.mode,
    })
  } catch (_) {
    /* noop */
  }
}

const state = reactive({
  accent: 'volt',
  mode: 'system',
  systemTheme: 'light',
  sheetOpen: false,
  ready: false,
})

const resolvedMode = computed(() => (
  state.mode === 'system' ? state.systemTheme : state.mode
))

const isDark = computed(() => resolvedMode.value === 'dark')

const accentColor = computed(() => (
  (ACCENTS.find((item) => item.id === state.accent) || ACCENTS[0]).color
))

const accentLabel = computed(() => (
  (ACCENTS.find((item) => item.id === state.accent) || ACCENTS[0]).label
))

function applyPageBackground() {
  if (typeof uni === 'undefined' || typeof uni.setBackgroundColor !== 'function') return
  const backgroundColor = isDark.value ? '#0b0c0a' : '#f2f2ec'
  try {
    uni.setBackgroundColor({
      backgroundColor,
      backgroundColorTop: backgroundColor,
      backgroundColorBottom: backgroundColor,
    })
  } catch (_) {
    /* noop */
  }
}

function setAccent(id) {
  if (!ACCENT_IDS.includes(id)) return false
  state.accent = id
  writeStorage()
  return true
}

function setMode(id) {
  if (!MODE_IDS.includes(id)) return false
  state.mode = id
  writeStorage()
  applyPageBackground()
  return true
}

function openThemeSheet() {
  state.sheetOpen = true
}

function closeThemeSheet() {
  state.sheetOpen = false
}

let initialized = false

function initTheme() {
  if (initialized) return
  initialized = true
  state.ready = true
  state.systemTheme = readSystemTheme()
  const saved = readStorage()
  if (saved && ACCENT_IDS.includes(saved.accent)) state.accent = saved.accent
  if (saved && MODE_IDS.includes(saved.mode)) state.mode = saved.mode
  applyPageBackground()
  try {
    if (typeof uni !== 'undefined' && typeof uni.onThemeChange === 'function') {
      uni.onThemeChange(({ theme }) => {
        state.systemTheme = theme === 'dark' ? 'dark' : 'light'
        if (state.mode === 'system') applyPageBackground()
      })
    }
  } catch (_) {
    /* noop */
  }
}

/** 供需要具体色值的图标组件使用（data URI 不能读取 CSS 变量）。 */
const ICON_COLORS = {
  ink: { light: '#0b0b0c', dark: '#f4f4ec' },
  onBlock: { light: '#f7f7ef', dark: '#f7f7ef' },
  muted: { light: '#70736a', dark: '#9a9d91' },
  paper: { light: '#ffffff', dark: '#ffffff' },
  alert: { light: '#ff4a1c', dark: '#ff5a2a' },
}

function resolveIconColor(tone) {
  if (tone === 'accent') return accentColor.value
  const pair = ICON_COLORS[tone] || ICON_COLORS.ink
  return isDark.value ? pair.dark : pair.light
}

export function useTheme() {
  return {
    state,
    resolvedMode,
    isDark,
    accentColor,
    accentLabel,
    accents: ACCENTS,
    modes: MODES,
    setAccent,
    setMode,
    openThemeSheet,
    closeThemeSheet,
    resolveIconColor,
  }
}

export {
  initTheme,
  setAccent,
  setMode,
  openThemeSheet,
  closeThemeSheet,
  resolveIconColor,
  applyPageBackground,
}
