import { nextTick, ref } from 'vue'
import {
  onLoad,
  onPageScroll,
  onPullDownRefresh,
  onReady,
  onShareAppMessage,
  onShareTimeline,
  onShow,
} from '@dcloudio/uni-app'
import { finishRouteProgress } from '@/composables/useRouteProgress'

const DEFAULT_SHARE = {
  title: 'Eunomia 赛事管理与记分',
  path: '/pages/index/index',
}

/**
 * 一级导航宿主页。
 *
 * 赛事 / 我的 两个视图常驻在同一个页面里，切 Tab 只切换 v-show：
 * 底栏、页面背景、主题、字体、已加载数据和滚动位置都不会重建。
 * 页面级生命周期在这里统一承接，再分发给当前视图。
 */
export function useTabHostPage(initialTab = 'events') {
  const activeTab = ref(initialTab)
  const mineMounted = ref(initialTab === 'me')
  const pageOptions = ref({})
  const hallRef = ref(null)
  const mineRef = ref(null)

  const scrollMemory = { events: 0, me: 0 }
  let suppressScrollRecord = true
  let releaseTimer = null

  function activeView() {
    return activeTab.value === 'me' ? mineRef.value : hallRef.value
  }

  function initViews() {
    hallRef.value?.init?.(pageOptions.value)
    mineRef.value?.init?.(pageOptions.value)
  }

  function releaseScrollRecord() {
    if (releaseTimer) {
      clearTimeout(releaseTimer)
      releaseTimer = null
    }
    suppressScrollRecord = false
  }

  function switchTab(id) {
    if (id === activeTab.value) return
    suppressScrollRecord = true
    activeTab.value = id
    if (id === 'me') mineMounted.value = true
    nextTick(() => {
      if (id === 'me') mineRef.value?.init?.(pageOptions.value)
      uni.pageScrollTo({
        scrollTop: Math.max(0, scrollMemory[id] || 0),
        duration: 0,
        complete: releaseScrollRecord,
        fail: releaseScrollRecord,
      })
      releaseTimer = setTimeout(releaseScrollRecord, 140)
    })
  }

  onPageScroll((event) => {
    if (suppressScrollRecord) return
    scrollMemory[activeTab.value] = Number(event?.scrollTop || 0)
  })

  onLoad((options = {}) => {
    pageOptions.value = options || {}
    if (String(options?.tab || '') === 'me') {
      activeTab.value = 'me'
      mineMounted.value = true
    }
  })

  onShow(() => {
    finishRouteProgress()
    initViews()
    // 等首帧渲染完成后再放开滚动记录，避免把初始化滚动写进记住的位置。
    nextTick(releaseScrollRecord)
    activeView()?.onShow?.()
  })

  // onShow 早于视图挂载时 refs 还是空的，这里补一次初始化。
  onReady(() => {
    initViews()
    nextTick(releaseScrollRecord)
  })

  onPullDownRefresh(async () => {
    try {
      await activeView()?.refresh?.()
    } finally {
      uni.stopPullDownRefresh()
    }
  })

  onShareAppMessage(() => (
    activeView()?.shareAppMessage?.() || DEFAULT_SHARE
  ))

  onShareTimeline(() => (
    activeView()?.shareTimeline?.() || { title: DEFAULT_SHARE.title }
  ))

  return { activeTab, mineMounted, pageOptions, hallRef, mineRef, switchTab }
}
