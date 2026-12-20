import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { baseScale } from '../utils/bracketPresentation.js'

export function useBracketViewport(props, layout, emit) {
  const viewport = ref(null)
  const stage = ref(null)
  // percent 是用户看到的百分比，只有最终渲染时才乘以对应模式的设计基准。
  const percent = ref(100)
  const scale = computed(() => baseScale(props.fullscreen) * percent.value / 100)
  const x = ref(0)
  const y = ref(0)
  const dragging = ref(false)
  const atBottom = ref(false)
  let width = 0, height = 0, observer, drag, saved
  let lastWheel = 0, wheelDelta = 0, blockedUntil = 0
  let suppressClick = false

  function move(left, top) {
    const w = layout.value.width * scale.value
    const h = layout.value.height * scale.value
    x.value = Math.min(width - 48, Math.max(48 - w, left))
    y.value = Math.min(height - 32, Math.max(32 - h, top))
  }

  function center() {
    move((width - layout.value.width * scale.value) / 2,
      Math.max(0, (height - layout.value.height * scale.value) / 2))
  }

  function resetScale() {
    percent.value = 100
    center()
  }

  function fitOverview() {
    const ratio = Math.min(width / layout.value.width, height / layout.value.height)
    percent.value = Math.max(1, Math.min(100, Math.floor(100 * ratio / baseScale(props.fullscreen))))
    center()
  }

  function zoom(step) {
    if (step < 0 && percent.value <= 10) return
    const before = scale.value
    percent.value = Math.max(10, Math.min(300, percent.value + step))
    const ratio = scale.value / before
    move(width / 2 + (x.value - width / 2) * ratio, height / 2 + (y.value - height / 2) * ratio)
  }

  function locate(node) {
    if (!node) return
    const { cardWidth, cardHeight } = layout.value
    // 完整签表放得下时保留上下文，定位靠高亮与详情提示，避免裁掉另一侧。
    const w = layout.value.width * scale.value, h = layout.value.height * scale.value
    const focus = (size, span, point) => span <= size ? (size - span) / 2
      : Math.min(0, Math.max(size - span, size / 2 - point * scale.value))
    move(focus(width, w, node.left + cardWidth / 2), focus(height, h, node.top + cardHeight / 2))
  }

  function resize() {
    const el = viewport.value
    if (!el?.clientWidth || !el.clientHeight) return
    const prevW = width, prevH = height
    width = el.clientWidth
    height = el.clientHeight
    if (!prevW) center()
    else move(x.value + (width - prevW) / 2, y.value + (height - prevH) / 2)
    checkBottom()
  }

  watch(() => props.fullscreen, full => {
    if (full) {
      saved = { x: x.value - width / 2, y: y.value - height / 2, percent: percent.value }
      percent.value = 100
      const ratio = baseScale(true) / (baseScale(false) * saved.percent / 100)
      move(width / 2 + saved.x * ratio, height / 2 + saved.y * ratio)
    } else if (saved) {
      percent.value = saved.percent
      move(width / 2 + saved.x, height / 2 + saved.y)
      blockedUntil = performance.now() + 900
    }
    wheelDelta = 0
    checkBottom()
  }, { flush: 'post' })

  function start(e) {
    if (!e.isPrimary || e.button !== 0) return
    suppressClick = false
    drag = { id: e.pointerId, px: e.clientX, py: e.clientY, x: x.value, y: y.value }
  }

  function pan(e) {
    if (drag?.id !== e.pointerId) return
    const dx = e.clientX - drag.px, dy = e.clientY - drag.py
    if (!dragging.value && Math.hypot(dx, dy) < 5) return
    if (!dragging.value) viewport.value.setPointerCapture(e.pointerId)
    dragging.value = suppressClick = true
    move(drag.x + dx, drag.y + dy)
  }

  function end(e) {
    if (drag?.id !== e.pointerId) return
    drag = null
    dragging.value = false
  }

  function preventDragClick(e) {
    if (suppressClick && e.detail) e.stopPropagation()
    suppressClick = false
  }

  function checkBottom() {
    const rect = stage.value?.getBoundingClientRect()
    atBottom.value = !props.fullscreen && window.innerWidth >= 900 && rect?.height > 0 &&
      rect.top >= 0 && rect.bottom <= innerHeight + 1 &&
      scrollY + innerHeight >= document.documentElement.scrollHeight - 2
  }

  function pageScrolled() {
    lastWheel = performance.now()
    wheelDelta = 0
    checkBottom()
  }

  // 被动监听，滚动和浏览器手势始终交给页面。到底后等待新的下滑，忽略惯性尾段。
  function wheel(e) {
    const now = performance.now()
    const pause = now - lastWheel
    lastWheel = now
    const ready = atBottom.value
    checkBottom()
    if (!ready || !atBottom.value || now < blockedUntil || e.ctrlKey || e.metaKey || e.shiftKey ||
      e.deltaY <= Math.abs(e.deltaX) || dragging.value || document.querySelector('[role="dialog"]')) {
      wheelDelta = 0
      return
    }
    if (pause > 250) wheelDelta = 1
    if (!wheelDelta) return
    wheelDelta += e.deltaY * (e.deltaMode ? 30 : 1)
    if (wheelDelta >= 50) emit('update:fullscreen', true)
  }

  onMounted(() => {
    resize()
    observer = new ResizeObserver(resize)
    observer.observe(viewport.value)
    window.addEventListener('scroll', pageScrolled, { passive: true })
    window.addEventListener('pointermove', pan)
    window.addEventListener('pointerup', end)
    window.addEventListener('pointercancel', end)
  })
  onUnmounted(() => {
    observer?.disconnect()
    window.removeEventListener('scroll', pageScrolled)
    window.removeEventListener('pointermove', pan)
    window.removeEventListener('pointerup', end)
    window.removeEventListener('pointercancel', end)
  })
  return { stage, viewport, x, y, scale, percent, dragging, atBottom, zoom, resetScale, fitOverview,
    start, preventDragClick, wheel, locate, resize }
}
