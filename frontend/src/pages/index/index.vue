<template>
  <AppShell tabbar="events" :padded="true">
    <view class="hall-hero">
      <view class="hall-hero__grid" />
      <view class="hall-hero__inner">
        <AppTopbar tone="onBlock">
          <template #right>
            <view v-if="mockMode" class="hall-mock">样张</view>
          </template>
        </AppTopbar>

        <view class="hall-heading">
          <text class="eyebrow eyebrow--ink">COURT / SCHEDULE</text>
          <view class="hall-title">
            <text class="hall-title__text display">赛事</text>
            <view class="hall-title__slash" />
            <text class="hall-title__text hall-title__text--accent display">大厅</text>
          </view>
          <text class="hall-sub">CAMPUS · BADMINTON / VOLLEYBALL</text>
        </view>

        <view v-if="hasSearched && !errorText" class="hall-stats">
          <view class="hall-stat">
            <text class="hall-stat__num num">{{ pad2(stats.live) }}</text>
            <text class="hall-stat__label">进行中</text>
          </view>
          <view class="hall-stat">
            <text class="hall-stat__num num">{{ pad2(stats.soon) }}</text>
            <text class="hall-stat__label">即将开始</text>
          </view>
          <view class="hall-stat">
            <text class="hall-stat__num num">{{ pad2(stats.total) }}</text>
            <text class="hall-stat__label">搜索结果</text>
          </view>
        </view>
      </view>
    </view>

    <view class="hall-search">
      <UiSearch
        v-model="keyword"
        placeholder="搜索赛事名称或地点"
        @search="submitSearch"
      />

      <text v-if="mockMode" class="hall-demo-note">样张演示 · 可搜索 2026 / 羽毛球 / 排球</text>

      <view v-if="hasSearched" class="hall-filters">
        <scroll-view scroll-x class="hall-chip-scroll">
          <view class="hall-chip-row">
            <UiChip
              v-for="item in sportFilters"
              :key="item.id"
              :active="sportFilter === item.id"
              :tone="item.tone || 'default'"
              @tap="sportFilter = item.id"
            >
              {{ item.label }}
            </UiChip>
          </view>
        </scroll-view>

        <scroll-view scroll-x class="hall-chip-scroll">
          <view class="hall-chip-row">
            <UiChip
              v-for="item in statusFilters"
              :key="item.id"
              :active="statusFilter === item.id"
              :tone="item.tone || 'default'"
              @tap="statusFilter = item.id"
            >
              {{ item.label }}
            </UiChip>
          </view>
        </scroll-view>

        <view class="hall-filter-foot">
          <text class="hall-filter-count">
            当前显示 <text class="hall-filter-count__num">{{ filteredList.length }}</text> 场赛事
          </text>
          <view class="hall-sort" hover-class="hall-sort--pressed" @tap="cycleSort">
            <text>{{ sortLabel }}</text>
            <UiIcon name="filter" :size="12" :tone="'ink'" />
          </view>
        </view>
      </view>
    </view>

    <template v-if="!hasSearched">
      <view v-if="recentSearches.length" class="hall-section">
        <view class="section-head">
          <view>
            <text class="eyebrow">RECENT / 最近</text>
            <text class="section-head__title">最近搜索</text>
          </view>
          <text class="section-head__note">LOCAL</text>
        </view>
        <view class="hall-recent">
          <UiChip v-for="item in recentSearches" :key="item" @tap="applyRecent(item)">
            {{ item }}
          </UiChip>
        </view>
      </view>

      <view class="hall-section">
        <view class="section-head">
          <view>
            <text class="eyebrow">MY EVENTS</text>
            <text class="section-head__title">我的赛事</text>
          </view>
          <text class="section-head__note">QUICK ACCESS</text>
        </view>
        <view class="hall-quick-list">
          <view class="hall-quick" hover-class="hall-quick--pressed" @tap="openQuick('favorites')">
            <text class="hall-quick__code num">01</text>
            <view class="hall-quick__body">
              <text class="hall-quick__title">我的收藏</text>
              <text class="hall-quick__desc">查看关注中的赛事与赛程</text>
            </view>
            <UiIcon name="star" :size="16" tone="muted" />
            <text class="hall-quick__arrow">→</text>
          </view>
          <view class="hall-quick" hover-class="hall-quick--pressed" @tap="openQuick('created')">
            <text class="hall-quick__code num">02</text>
            <view class="hall-quick__body">
              <text class="hall-quick__title">我的创建</text>
              <text class="hall-quick__desc">管理你创建的赛事与名单</text>
            </view>
            <UiIcon name="flag" :size="16" tone="muted" />
            <text class="hall-quick__arrow">→</text>
          </view>
          <view class="hall-quick" hover-class="hall-quick--pressed" @tap="openQuick('archived')">
            <text class="hall-quick__code num">03</text>
            <view class="hall-quick__body">
              <text class="hall-quick__title">已归档比赛</text>
              <text class="hall-quick__desc">查看已封存的战报与结果</text>
            </view>
            <UiIcon name="lock" :size="16" tone="muted" />
            <text class="hall-quick__arrow">→</text>
          </view>
        </view>
      </view>

      <view class="hall-section">
        <view class="hall-create">
          <text class="eyebrow eyebrow--ink">CREATE / 2026</text>
          <text class="hall-create__title display">创建赛事</text>
          <text class="hall-create__desc">选好赛制、名单和裁判，现场就能开打。</text>
          <UiButton variant="accent" block icon-right="arrowRight" @tap="goCreate">开始创建</UiButton>
        </view>
      </view>

      <view class="hall-guide">
        <text class="hall-guide__title display">怎么用</text>
        <view class="hall-guide__row">
          <text class="hall-guide__step num">01</text>
          <text class="hall-guide__text">输入赛事名称或地点，找到正在进行的比赛。</text>
        </view>
        <view class="hall-guide__row">
          <text class="hall-guide__step num">02</text>
          <text class="hall-guide__text">进入赛事详情，查看组别、对阵与战报。</text>
        </view>
        <view class="hall-guide__row">
          <text class="hall-guide__step num">03</text>
          <text class="hall-guide__text">裁判在记分板输入密码，拿本机执裁权。</text>
        </view>
      </view>
    </template>

    <template v-else>
      <view class="section-head hall-results-head">
        <view>
          <text class="eyebrow">SEARCH / RESULTS</text>
          <text class="section-head__title">搜索结果<text class="hall-sup num">{{ pad2(filteredList.length) }}</text></text>
        </view>
        <text class="section-head__note">“{{ submittedKeyword }}”</text>
      </view>

      <view v-if="loading" class="hall-list">
        <view v-for="index in 3" :key="index" class="hall-skeleton">
          <UiSkeleton :lines="3" />
        </view>
      </view>

      <view v-else-if="errorText" class="hall-list">
        <view class="hall-state-card">
          <UiError
            code="!"
            title="赛事数据没有拿到"
            :description="errorText || '网络或服务暂时不可用，请稍后重试。'"
            action-text="重新加载"
            @action="submitSearch"
          />
        </view>
      </view>

      <view v-else-if="!filteredList.length" class="hall-list">
        <view class="hall-state-card">
          <UiEmpty
            num="00"
            title="没有匹配的赛事"
            description="换个关键词，或清空运动/状态筛选。"
            action-text="清空筛选"
            :ghost="true"
            @action="resetFilters"
          />
        </view>
      </view>

      <view v-else class="hall-list">
        <view
          v-for="(item, index) in filteredList"
          :key="item.id"
          class="event-card"
          :class="eventCardClass(item)"
        >
          <view class="event-card__link" @tap="openDetail(item)">
            <view class="event-index">
              <text class="event-index__no num">{{ pad2(index + 1) }}</text>
              <text class="event-index__state num">{{ stateCode(item) }}</text>
            </view>

            <view class="event-main">
              <view class="event-head">
                <UiTag :tone="sportTone(item)">{{ sportLabel(item.sportType) }}</UiTag>
                <UiStatus :tone="statusTone(item.status)" :label="statusLabel(item.status)" />
              </view>

              <text class="event-title display-dynamic">{{ item.name }}</text>

              <view class="event-meta">
                <template v-for="(part, partIndex) in eventMeta(item)" :key="partIndex">
                  <view v-if="partIndex > 0" class="event-meta__dot" />
                  <text class="event-meta__text">{{ part }}</text>
                </template>
              </view>

              <view class="event-foot">
                <text class="event-count">
                  <text class="event-count__num num">{{ pad2(item.divisionCount || 0) }}</text> 组别
                </text>
                <text class="event-format num">{{ ruleSummary(item) || participantLabel(item.participantType) }}</text>
                <view class="event-like" hover-class="event-like--pressed" @tap.stop="toggleFavorite(item)">
                  <UiIcon
                    :name="item.favorite ? 'starFill' : 'star'"
                    :size="12"
                    :tone="item.favorite ? 'accent' : 'muted'"
                  />
                  <text>{{ item.favoriteCount || 0 }}</text>
                </view>
              </view>
            </view>
          </view>
        </view>
      </view>

      <view class="hall-reset-row">
        <UiButton variant="ghost" size="sm" @tap="clearSearch">清空搜索</UiButton>
      </view>
    </template>

    <text class="hall-foot">{{ mockMode ? '样张数据 · 仅用于页面验收' : 'EUNOMIA · 赛程计分助手' }}</text>
  </AppShell>
</template>

<script setup>
import { computed, ref } from 'vue'
import { onLoad, onPullDownRefresh, onShareAppMessage, onShareTimeline, onShow } from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import AppTopbar from '@/components/layout/AppTopbar.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiChip from '@/components/ui/UiChip.vue'
import UiEmpty from '@/components/ui/UiEmpty.vue'
import UiError from '@/components/ui/UiError.vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import UiSearch from '@/components/ui/UiSearch.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import UiStatus from '@/components/ui/UiStatus.vue'
import UiTag from '@/components/ui/UiTag.vue'
import { showUiToast } from '@/composables/useUiToast'
import { useLobbyController } from '@/features/lobby/controller'
import { mockTournaments } from '@/pages/dev/mock-data'
import { resolveDemoMode } from '@/utils/demo'
import { toUserMessage } from '@/utils/user-message'
import {
  participantLabel,
  pad2,
  ruleSummary,
  sportLabel,
  statusLabel,
  statusTone,
  tournamentTypeLabel,
} from '@/utils/display'

const RECENT_KEY = 'eunomia.hall.recent.v1'

const controller = useLobbyController()
const { state } = controller

const keyword = ref('')
const submittedKeyword = ref('')
const mockMode = ref(false)
const mockList = ref([])
const sportFilter = ref('all')
const statusFilter = ref('all')
const sortMode = ref('live')
const recentSearches = ref([])

const sportFilters = [
  { id: 'all', label: '全部' },
  { id: 'badminton', label: '羽毛球' },
  { id: 'volleyball', label: '排球' },
  { id: 'fav', label: '☆ 收藏', tone: 'fav' },
]

const statusFilters = [
  { id: 'all', label: '全部状态' },
  { id: 'live', label: '进行中', tone: 'live' },
  { id: 'soon', label: '即将开始', tone: 'accent' },
  { id: 'ended', label: '已结束' },
]

const hasSearched = computed(() => !!submittedKeyword.value)

const sourceList = computed(() => {
  if (mockMode.value) return mockList.value
  return Array.isArray(state.tournaments) ? state.tournaments : []
})

const loading = computed(() => (mockMode.value ? false : state.loading))
const errorText = computed(() => (
  mockMode.value || !hasSearched.value
    ? ''
    : toUserMessage(state.error, '赛事数据加载失败')
))

const stats = computed(() => {
  const list = sourceList.value
  return {
    live: list.filter((item) => Number(item.status) === 1).length,
    soon: list.filter((item) => Number(item.status) === 0).length,
    total: list.length,
  }
})

const filteredList = computed(() => {
  const query = submittedKeyword.value.trim().toLowerCase()
  let list = sourceList.value.slice()

  if (mockMode.value && query) {
    list = list.filter((item) => (
      String(item.name || '').toLowerCase().includes(query)
      || String(item.location || '').toLowerCase().includes(query)
    ))
  }

  if (sportFilter.value === 'badminton') {
    list = list.filter((item) => Number(item.sportType) === 0)
  } else if (sportFilter.value === 'volleyball') {
    list = list.filter((item) => Number(item.sportType) === 1)
  } else if (sportFilter.value === 'fav') {
    list = list.filter((item) => item.favorite)
  }

  if (statusFilter.value === 'live') {
    list = list.filter((item) => Number(item.status) === 1)
  } else if (statusFilter.value === 'soon') {
    list = list.filter((item) => Number(item.status) === 0)
  } else if (statusFilter.value === 'ended') {
    list = list.filter((item) => [2, 3].includes(Number(item.status)))
  }

  const statusRank = { 1: 0, 0: 1, 2: 2, 3: 2 }
  if (sortMode.value === 'popular') {
    list.sort((a, b) => Number(b.favoriteCount || 0) - Number(a.favoriteCount || 0))
  } else if (sortMode.value === 'latest') {
    list.sort((a, b) => String(b.createTime || '').localeCompare(String(a.createTime || '')))
  } else {
    list.sort((a, b) => {
      const rankDiff = (statusRank[Number(a.status)] ?? 3) - (statusRank[Number(b.status)] ?? 3)
      if (rankDiff !== 0) return rankDiff
      const favoriteDiff = Number(b.favoriteCount || 0) - Number(a.favoriteCount || 0)
      if (favoriteDiff !== 0) return favoriteDiff
      return String(b.createTime || '').localeCompare(String(a.createTime || ''))
    })
  }
  return list
})

const sortLabel = computed(() => {
  if (sortMode.value === 'latest') return '最新发布'
  if (sortMode.value === 'popular') return '收藏最多'
  return 'LIVE 优先'
})

onLoad((options = {}) => {
  mockMode.value = resolveDemoMode(options)
  if (mockMode.value) {
    mockList.value = mockTournaments.map((item) => ({ ...item }))
  }
  const initialKeyword = String(options?.keyword || '').trim()
  if (initialKeyword) {
    keyword.value = initialKeyword
    submittedKeyword.value = initialKeyword
    controller.actions.setKeyword(initialKeyword)
    if (!mockMode.value) controller.actions.fetchTournaments()
  } else if (mockMode.value && String(options?.landing || '') !== '1') {
    keyword.value = '2026'
    submittedKeyword.value = '2026'
  }
  loadRecent()
})

onShow(() => {
  if (!mockMode.value) controller.onShow()
})

onPullDownRefresh(async () => {
  if (mockMode.value || !hasSearched.value) {
    uni.stopPullDownRefresh()
    return
  }
  await controller.onPullDownRefresh()
  uni.stopPullDownRefresh()
})

onShareAppMessage(() => controller.share.appMessage())
onShareTimeline(() => controller.share.timeline())

function loadRecent() {
  try {
    const saved = uni.getStorageSync(RECENT_KEY)
    recentSearches.value = Array.isArray(saved) ? saved.filter(Boolean).slice(0, 5) : []
  } catch (_) {
    recentSearches.value = []
  }
}

function saveRecent(value) {
  const text = String(value || '').trim()
  if (!text) return
  const next = [text, ...recentSearches.value.filter((item) => item !== text)].slice(0, 5)
  recentSearches.value = next
  try {
    uni.setStorageSync(RECENT_KEY, next)
  } catch (_) {
    /* noop */
  }
}

async function submitSearch() {
  const query = keyword.value.trim()
  if (!query) {
    showUiToast('请输入赛事名称或地点')
    return
  }
  submittedKeyword.value = query
  sportFilter.value = 'all'
  statusFilter.value = 'all'
  controller.actions.setKeyword(query)
  saveRecent(query)
  if (mockMode.value) return
  await controller.actions.fetchTournaments()
}

function applyRecent(value) {
  keyword.value = value
  submitSearch()
}

function clearSearch() {
  keyword.value = ''
  submittedKeyword.value = ''
  sportFilter.value = 'all'
  statusFilter.value = 'all'
  controller.actions.setKeyword('')
}

function resetFilters() {
  sportFilter.value = 'all'
  statusFilter.value = 'all'
}

function cycleSort() {
  sortMode.value = sortMode.value === 'live'
    ? 'latest'
    : sortMode.value === 'latest'
      ? 'popular'
      : 'live'
}

function stateCode(item) {
  const status = Number(item.status)
  if (status === 1) return 'LIVE'
  if (status === 0) return 'SOON'
  return 'FINAL'
}

function sportTone(item) {
  return Number(item.sportType) === 1 ? 'sand' : 'paper'
}

function eventMeta(item) {
  return [
    item.location,
    tournamentTypeLabel(item.tournamentType, item.roundRobinRounds),
    participantLabel(item.participantType),
  ].filter(Boolean)
}

function eventCardClass(item) {
  const status = Number(item.status)
  return {
    'event-card--live': status === 1,
    'event-card--ended': [2, 3].includes(status),
  }
}

function openDetail(item) {
  if (!item?.id) return
  if (mockMode.value) {
    uni.navigateTo({ url: '/pages/tournament/detail?id=' + encodeURIComponent(item.id) + '&mock=1' })
    return
  }
  controller.actions.openDetail(item)
}

async function toggleFavorite(item) {
  if (mockMode.value) {
    const target = mockList.value.find((entry) => entry.id === item.id)
    if (!target) return
    target.favorite = !target.favorite
    target.favoriteCount = Math.max(0, Number(target.favoriteCount || 0) + (target.favorite ? 1 : -1))
    showUiToast(target.favorite ? '已收藏（样张）' : '已取消收藏（样张）')
    return
  }
  await controller.actions.toggleFavorite(item)
}

function openQuick(type) {
  const label = type === 'favorites' ? '我的收藏' : type === 'created' ? '我的创建' : '已归档比赛'
  showUiToast(label + '将在 P6 开放')
}

function goCreate() {
  showUiToast('创建赛事将在 P5 开放')
}
</script>

<style scoped>
.hall-hero {
  position: relative;
  overflow: hidden;
  padding: var(--status-bar-height) 0 36px;
  background: var(--block);
  color: var(--on-block);
  clip-path: polygon(0 0, 100% 0, 100% calc(100% - 26px), 0 100%);
}

.hall-hero__grid {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  background-image:
    linear-gradient(to right, rgba(247, 247, 239, 0.05) 1px, transparent 1px),
    linear-gradient(to bottom, rgba(247, 247, 239, 0.05) 1px, transparent 1px);
  background-size: 72px 72px;
  pointer-events: none;
}

.hall-hero__inner {
  position: relative;
  z-index: 1;
  padding: 0 20px;
}

.hall-mock {
  display: inline-flex;
  min-height: 24px;
  align-items: center;
  padding: 0 8px;
  background: var(--accent);
  color: var(--accent-ink);
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 700;
  font-size: 9px;
  letter-spacing: 0.12em;
}

.hall-heading {
  margin-top: 26px;
}

.hall-title {
  display: flex;
  align-items: center;
  gap: 9px;
  margin-top: 9px;
}

.hall-title__text {
  font-size: 58px;
  line-height: 0.96;
  letter-spacing: -0.03em;
  color: var(--on-block);
}

.hall-title__text--accent {
  color: var(--accent);
}

.hall-title__slash {
  width: 19px;
  height: 40px;
  flex: 0 0 auto;
  background: var(--accent);
  transform: skewX(-22deg);
}

.hall-sub {
  display: flex;
  align-items: center;
  gap: 9px;
  margin-top: 12px;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 10px;
  letter-spacing: 0.16em;
  color: var(--on-block-muted);
}

.hall-sub::before {
  content: "";
  width: 26px;
  height: 1px;
  background: var(--accent);
}

.hall-stats {
  display: flex;
  align-items: flex-end;
  gap: 26px;
  margin-top: 26px;
  padding-top: 14px;
  border-top: 1px solid var(--on-block-line);
}

.hall-stat {
  display: flex;
  align-items: baseline;
  gap: 7px;
}

.hall-stat__num {
  font-size: 30px;
  line-height: 0.8;
  color: var(--on-block);
}

.hall-stat:first-child .hall-stat__num {
  color: var(--accent);
}

.hall-stat__label {
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--on-block-muted);
}

.hall-search {
  position: relative;
  z-index: 3;
  margin: -24px 20px 0;
  padding: 12px;
  background: var(--card);
  clip-path: polygon(0 0, calc(100% - 16px) 0, 100% 16px, 100% 100%, 0 100%);
  filter: drop-shadow(7px 7px 0 rgba(11, 11, 12, 0.16));
}

.hall-filters {
  margin-top: 10px;
}

.hall-demo-note {
  display: block;
  margin-top: 8px;
  font-size: 9px;
  line-height: 1.5;
  color: var(--muted);
}

.hall-chip-scroll {
  width: 100%;
  white-space: nowrap;
}

.hall-chip-scroll + .hall-chip-scroll {
  margin-top: 8px;
}

.hall-chip-row {
  display: flex;
  gap: 8px;
  padding: 2px 1px;
}

.hall-filter-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed var(--line-strong);
}

.hall-filter-count {
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--muted);
}

.hall-filter-count__num {
  color: var(--text);
  font-weight: 800;
}

.hall-sort {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 30px;
  padding: 0 9px;
  background: var(--fill);
  color: var(--text);
  font-size: 10px;
  font-weight: 800;
  letter-spacing: 0.05em;
}

.hall-sort--pressed {
  background: var(--accent);
  color: var(--accent-ink);
}

.hall-section {
  padding: 0 20px;
  margin-top: 28px;
}

.hall-recent {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.hall-quick-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.hall-quick {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 62px;
  padding: 8px 12px 8px 8px;
  background: var(--card);
  clip-path: polygon(0 0, calc(100% - 12px) 0, 100% 12px, 100% 100%, 0 100%);
  filter: drop-shadow(4px 4px 0 rgba(0, 0, 0, 0.09));
}

.hall-quick--pressed {
  opacity: 0.85;
}

.hall-quick__code {
  display: flex;
  width: 42px;
  height: 42px;
  flex: 0 0 auto;
  align-items: center;
  justify-content: center;
  background: var(--fill);
  font-size: 15px;
  color: var(--text);
}

.hall-quick__body {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 2px;
}

.hall-quick__title {
  font-size: 12px;
  font-weight: 800;
  color: var(--text);
}

.hall-quick__desc {
  font-size: 9px;
  color: var(--muted);
}

.hall-quick__arrow {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 700;
  font-size: 16px;
  color: var(--text);
}

.hall-create {
  padding: 16px;
  background: var(--block);
  color: var(--on-block);
  clip-path: polygon(0 0, calc(100% - 16px) 0, 100% 16px, 100% 100%, 0 100%);
}

.hall-create__title {
  display: block;
  margin-top: 8px;
  font-size: 30px;
  line-height: 1;
  color: var(--on-block);
}

.hall-create__desc {
  display: block;
  margin: 8px 0 14px;
  font-size: 11px;
  line-height: 1.6;
  color: var(--on-block-muted);
}

.hall-guide {
  margin: 24px 20px 0;
  padding: 14px;
  background: var(--fill);
  clip-path: polygon(0 0, calc(100% - 12px) 0, 100% 12px, 100% 100%, 0 100%);
}

.hall-guide__title {
  display: block;
  margin-bottom: 10px;
  font-size: 20px;
  color: var(--text);
}

.hall-guide__row {
  display: flex;
  gap: 10px;
  padding: 7px 0;
  border-top: 1px solid var(--line-strong);
}

.hall-guide__step {
  flex: 0 0 26px;
  font-size: 12px;
  color: var(--muted);
}

.hall-guide__text {
  font-size: 10px;
  line-height: 1.6;
  color: var(--text);
}

.hall-results-head {
  margin-top: 28px;
}

.hall-sup {
  margin-left: 4px;
  font-size: 14px;
  color: var(--muted);
}

.hall-list {
  display: flex;
  flex-direction: column;
  gap: 13px;
  padding: 0 20px;
}

.hall-skeleton,
.hall-state-card {
  padding: 14px;
  background: var(--card);
  clip-path: polygon(0 0, calc(100% - 16px) 0, 100% 16px, 100% 100%, 0 100%);
}

.hall-state-card {
  padding: 0;
  background: transparent;
}

.hall-reset-row {
  display: flex;
  justify-content: center;
  margin-top: 22px;
  padding: 0 20px;
}

.hall-foot {
  display: block;
  margin: 22px 20px 0;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 9px;
  letter-spacing: 0.14em;
  color: var(--muted);
}

.event-card {
  position: relative;
  background: var(--card);
  clip-path: polygon(0 0, calc(100% - 18px) 0, 100% 18px, 100% 100%, 0 100%);
  filter: drop-shadow(6px 6px 0 rgba(11, 11, 12, 0.13));
}

.event-card--live {
  background: var(--block);
  color: var(--on-block);
  filter: drop-shadow(7px 7px 0 var(--accent));
}

.event-card--ended {
  background: var(--fill);
  filter: none;
}

.event-card__link {
  display: flex;
  min-height: 158px;
}

.event-index {
  display: flex;
  width: 52px;
  flex: 0 0 52px;
  flex-direction: column;
  align-items: center;
  justify-content: space-between;
  padding: 13px 0 12px;
  background: var(--fill);
  color: var(--text);
}

.event-index__no {
  font-size: 22px;
  line-height: 0.9;
}

.event-index__state {
  font-size: 8px;
  letter-spacing: 0.16em;
}

.event-card--live .event-index {
  background: var(--accent);
  color: var(--accent-ink);
}

.event-card--ended .event-index {
  background: var(--block);
  color: var(--on-block-muted);
}

.event-main {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  padding: 13px 14px 13px 15px;
}

.event-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.event-title {
  display: block;
  margin-top: 10px;
  font-size: 22px;
  line-height: 1.2;
  letter-spacing: -0.01em;
  color: var(--text);
}

.event-card--live .event-title {
  color: var(--on-block);
}

.event-card--ended .event-title {
  color: var(--block-2);
}

.event-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 7px;
  margin-top: 7px;
}

.event-meta__text {
  font-size: 11px;
  font-weight: 500;
  line-height: 1.4;
  color: var(--muted);
}

.event-meta__dot {
  width: 3px;
  height: 3px;
  flex: 0 0 auto;
  background: var(--muted-2);
}

.event-card--live .event-meta__text {
  color: var(--on-block-muted);
}

.event-card--live .event-meta__dot {
  background: var(--on-block-muted);
}

.event-foot {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 10px;
  margin-top: auto;
  padding-top: 11px;
}

.event-count {
  font-size: 10px;
  font-weight: 600;
  color: var(--muted);
}

.event-count__num {
  font-size: 17px;
  color: var(--text);
}

.event-format {
  font-size: 10px;
  letter-spacing: 0.1em;
  color: var(--muted);
}

.event-like {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 11px;
  letter-spacing: 0.04em;
  color: var(--muted);
}

.event-like--pressed {
  opacity: 0.6;
}

.event-card--live .event-count,
.event-card--live .event-format,
.event-card--live .event-like {
  color: var(--on-block-muted);
}

.event-card--live .event-count__num {
  color: var(--accent);
}
</style>
