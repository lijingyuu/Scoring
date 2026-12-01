<template>
  <view class="ui-icon" :style="iconStyle" />
</template>

<script setup>
import { computed } from 'vue'
import { useTheme } from '@/store/theme'

/**
 * 小程序不支持内联 <svg>，这里把 path 注册表编译成 base64 data URI，
 * 用 view 的 background-image 渲染，避免 <image> 对 SVG 的支持差异。
 */

const props = defineProps({
  name: { type: String, default: 'dot' },
  size: { type: [Number, String], default: 20 },
  tone: { type: String, default: 'ink' },
  color: { type: String, default: '' },
  strokeWidth: { type: [Number, String], default: 2 },
})

const { resolveIconColor } = useTheme()

const ICONS = {
  back: '<path d="M14 5 7 12l7 7M7 12h12"/>',
  forward: '<path d="M10 5l7 7-7 7M17 12H5"/>',
  share: '<path d="M12 3v12M8 7l4-4 4 4M5 13v6h14v-6"/>',
  star: '<path d="m12 3 2.7 5.7 6.3.9-4.6 4.4 1.1 6.2-5.5-3-5.5 3 1.1-6.2L3 9.6l6.3-.9L12 3Z"/>',
  starFill: '<path d="m12 3 2.7 5.7 6.3.9-4.6 4.4 1.1 6.2-5.5-3-5.5 3 1.1-6.2L3 9.6l6.3-.9L12 3Z" fill="__C__" stroke="none"/>',
  search: '<circle cx="10.5" cy="10.5" r="6.5"/><path d="M15.5 15.5 21 21"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  minus: '<path d="M5 12h14"/>',
  close: '<path d="M5 5l14 14M19 5 5 19"/>',
  check: '<path d="m5 12 5 5 9-10"/>',
  arrowRight: '<path d="M4 12h15M13 6l6 6-6 6"/>',
  arrowLeft: '<path d="M20 12H5M11 6l-6 6 6 6"/>',
  arrowUp: '<path d="M12 20V4M6 10l6-6 6 6"/>',
  arrowDown: '<path d="M12 4v16M18 14l-6 6-6-6"/>',
  chevronDown: '<path d="m6 9 6 6 6-6"/>',
  chevronUp: '<path d="m6 15 6-6 6 6"/>',
  theme: '<circle cx="12" cy="12" r="8"/><path d="M12 4v16"/><path d="M12 8a4 4 0 0 1 0 8" fill="__C__" stroke="none"/>',
  settings: '<circle cx="12" cy="12" r="3"/><path d="M12 3v3M12 18v3M3 12h3M18 12h3M5.6 5.6l2.1 2.1M16.3 16.3l2.1 2.1M18.4 5.6l-2.1 2.1M7.7 16.3l-2.1 2.1"/>',
  edit: '<path d="m4 20 4.5-1 10-10-3.5-3.5-10 10L4 20Z"/><path d="m13.5 7 3.5 3.5"/>',
  more: '<circle cx="5" cy="12" r="1.4" fill="__C__" stroke="none"/><circle cx="12" cy="12" r="1.4" fill="__C__" stroke="none"/><circle cx="19" cy="12" r="1.4" fill="__C__" stroke="none"/>',
  undo: '<path d="M9 7 4 12l5 5M4 12h9a6 6 0 0 1 6 6"/>',
  redo: '<path d="m15 7 5 5-5 5M20 12h-9a6 6 0 0 0-6 6"/>',
  pause: '<path d="M8 5v14M16 5v14"/>',
  play: '<path d="M8 5v14l11-7L8 5Z"/>',
  sound: '<path d="M4 9v6h4l5 4V5L8 9H4Z"/><path d="M17 9a4 4 0 0 1 0 6M19.5 6.5a8 8 0 0 1 0 11"/>',
  soundOff: '<path d="M4 9v6h4l5 4V5L8 9H4Z"/><path d="m17 9 5 6M22 9l-5 6"/>',
  clock: '<circle cx="12" cy="12" r="8"/><path d="M12 7v5l3 2"/>',
  trophy: '<path d="M8 4h8v3a4 4 0 0 1-8 0V4ZM12 11v5M8 20h8M8 16h8"/>',
  lock: '<rect x="5" y="10" width="14" height="10"/><path d="M8 10V7a4 4 0 0 1 8 0v3"/>',
  alert: '<path d="M12 3 2 21h20L12 3Z"/><path d="M12 9v5M12 17v.5"/>',
  info: '<circle cx="12" cy="12" r="8"/><path d="M12 11v5M12 8v.5"/>',
  upload: '<path d="M12 16V4M8 8l4-4 4 4M5 15v5h14v-5"/>',
  download: '<path d="M12 4v12M8 12l4 4 4-4M5 15v5h14v-5"/>',
  refresh: '<path d="M20 11a8 8 0 1 0-2.3 6.7"/><path d="M20 5v6h-6"/>',
  user: '<circle cx="12" cy="8" r="3.5"/><path d="M4.5 20a7.5 7.5 0 0 1 15 0"/>',
  users: '<circle cx="9" cy="8" r="3"/><path d="M3 20a6 6 0 0 1 12 0"/><path d="M16 5.5a3 3 0 0 1 0 5.5M17 20a6 6 0 0 0-1.5-4"/>',
  filter: '<path d="M4 6h16M7 12h10M10 18h4"/>',
  calendar: '<rect x="4" y="5" width="16" height="15"/><path d="M8 3v4M16 3v4M4 10h16"/>',
  location: '<path d="M12 21s7-6.2 7-11a7 7 0 1 0-14 0c0 4.8 7 11 7 11Z"/><circle cx="12" cy="10" r="2.5"/>',
  team: '<circle cx="8" cy="9" r="3"/><circle cx="17" cy="9" r="2.5"/><path d="M2.5 20a5.5 5.5 0 0 1 11 0M14 20a5 5 0 0 1 7.5-4.3"/>',
  score: '<path d="M5 5h14v14H5z"/><path d="M9 15V9M15 15V9M9 12h6"/>',
  settle: '<path d="M5 5h14v14H5z"/><path d="m8.5 12 2.5 2.5L16 9.5"/>',
  flag: '<path d="M6 21V4M6 4h11l-2 4 2 4H6"/>',
  list: '<path d="M8 6h12M8 12h12M8 18h12M4 6h.5M4 12h.5M4 18h.5"/>',
  grid: '<path d="M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"/>',
  chart: '<path d="M4 20V4M4 20h16M8 16v-5M12 16V7M16 16v-8"/>',
  copy: '<path d="M8 8h11v11H8zM5 16V5h11"/>',
  trash: '<path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v5M14 11v5"/>',
  eye: '<path d="M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12Z"/><circle cx="12" cy="12" r="3"/>',
  wifiOff: '<path d="M2 8a15 15 0 0 1 6-3M22 8a15 15 0 0 0-5-2.8M5 12a10 10 0 0 1 3-1.5M19 12a10 10 0 0 0-3-1.5M8.5 15.5a5 5 0 0 1 7 0M12 19h.5M3 3l18 18"/>',
  sync: '<path d="M4 12a8 8 0 0 1 13.5-5.8M20 12a8 8 0 0 1-13.5 5.8"/><path d="M17 3v4h-4M7 21v-4h4"/>',
  dot: '<circle cx="12" cy="12" r="3" fill="__C__" stroke="none"/>',
}

const BASE64_CHARS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'

function toBase64(input) {
  let output = ''
  for (let index = 0; index < input.length; index += 3) {
    const c1 = input.charCodeAt(index)
    const c2 = index + 1 < input.length ? input.charCodeAt(index + 1) : 0
    const c3 = index + 2 < input.length ? input.charCodeAt(index + 2) : 0
    const triple = (c1 << 16) | (c2 << 8) | c3
    output += BASE64_CHARS[(triple >> 18) & 63]
    output += BASE64_CHARS[(triple >> 12) & 63]
    output += index + 1 < input.length ? BASE64_CHARS[(triple >> 6) & 63] : '='
    output += index + 2 < input.length ? BASE64_CHARS[triple & 63] : '='
  }
  return output
}

const iconStyle = computed(() => {
  const size = typeof props.size === 'number' ? `${props.size}px` : String(props.size)
  const color = props.color || resolveIconColor(props.tone)
  const paths = (ICONS[props.name] || ICONS.dot).replace(/__C__/g, color)
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="${color}" stroke-width="${props.strokeWidth}" stroke-linecap="round" stroke-linejoin="round">${paths}</svg>`
  return {
    width: size,
    height: size,
    backgroundImage: `url(data:image/svg+xml;base64,${toBase64(svg)})`,
  }
})
</script>
