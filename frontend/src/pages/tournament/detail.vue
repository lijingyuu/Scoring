<template>
  <AppShell>
    <view v-if="loading" class="detail-loading">
      <view class="detail-loading__hero">
        <AppTopbar tone="onBlock" :brand="false" title="赛事详情" :back="true" @back="goBack" />
        <view class="detail-loading__body">
          <UiSkeleton :lines="4" />
        </view>
      </view>
      <view class="detail-loading__card">
        <UiSkeleton :lines="3" />
      </view>
    </view>

    <view v-else-if="!detail" class="detail-error">
      <AppTopbar :brand="false" title="赛事详情" :back="true" @back="goBack" />
      <view class="detail-error__card">
        <UiError
          code="!"
          title="赛事详情没有拿到"
          :description="errorText || '网络或服务暂时不可用，请稍后重试。'"
          action-text="重新加载"
          @action="reload"
        />
      </view>
    </view>

    <template v-else>
      <view class="detail-hero">
        <view class="detail-hero__grid" />
        <text class="detail-ghost num">{{ pad2(playerTotal) }}</text>

        <view class="detail-hero__inner">
          <AppTopbar tone="onBlock" :brand="false" :theme="false" title="详情" :back="true" @back="goBack">
            <template #right>
              <view
                v-if="!isArchived"
                class="icon-btn icon-btn--ink icon-btn--sm"
                hover-class="icon-btn--pressed"
                @tap="toggleFavorite"
              >
                <UiIcon :name="detail.favorite ? 'starFill' : 'star'" :size="15" tone="onBlock" />
              </view>
              <view class="icon-btn icon-btn--ink icon-btn--sm detail-theme" hover-class="icon-btn--pressed" @tap="openThemeSheet">
                <UiIcon name="theme" :size="15" tone="onBlock" />
              </view>
              <button class="icon-btn icon-btn--ink icon-btn--sm detail-share" open-type="share">
                <UiIcon name="share" :size="15" tone="onBlock" />
              </button>
            </template>
          </AppTopbar>

          <view class="detail-body">
            <view class="detail-kicker">
              <UiTag :tone="sportTone">{{ sportLabel(detail.sportType) }}</UiTag>
              <UiStatus :tone="statusTone(detail.status)" :label="statusLabel(detail.status)" />
              <UiTag tone="paper">{{ roleLabel }}</UiTag>
              <UiTag v-if="isMultiDivision" tone="sand">多组别</UiTag>
              <UiTag v-if="isArchived" tone="ink">已归档</UiTag>
            </view>

            <text class="detail-title display-dynamic">{{ detail.name }}</text>

            <view class="detail-meta">
              <view class="detail-meta__item">
                <text class="detail-meta__label">VENUE / 地点</text>
                <text class="detail-meta__value">{{ detail.location || '未填写' }}</text>
              </view>
              <view class="detail-meta__item">
                <text class="detail-meta__label">FORMAT / 赛制</text>
                <text class="detail-meta__value">{{ formatText }}</text>
              </view>
              <view class="detail-meta__item">
                <text class="detail-meta__label">ENTRY / 参赛</text>
                <text class="detail-meta__value">{{ entryText }}</text>
              </view>
              <view class="detail-meta__item">
                <text class="detail-meta__label">SAVED / 收藏</text>
                <text class="detail-meta__value">
                  <text class="detail-meta__accent num">{{ detail.favoriteCount || 0 }}</text> 人关注
                </text>
              </view>
            </view>
          </view>
        </view>
      </view>

      <view class="detail-floating">
        <UiMetrics :items="metrics" tone="accent" class="detail-stats" />
      </view>

      <view class="detail-section">
        <view class="detail-section__head">
          <view>
            <text class="eyebrow">DRAW / GROUPS</text>
            <text class="detail-section__title display">组别与赛程</text>
          </view>
          <text class="detail-section__count num">{{ pad2(divisionCount) }} GROUPS</text>
        </view>

        <view v-if="!divisions.length" class="detail-empty">
          <UiEmpty
            num="00"
            title="还没有组别"
            description="创建组别后，赛程、签表与战报会显示在这里。"
          />
        </view>

        <view v-else class="detail-groups">
          <view
            v-for="(division, index) in divisions"
            :key="division.divisionId || index"
            class="group-card-lift lift"
          >
            <view
              class="group-card"
              :class="groupClass(division)"
              hover-class="group-card--pressed"
              @tap="openDivisionSchedule(division)"
            >
              <view class="group-code">
                <text class="group-code__main num">{{ divisionCode(division, index) }}</text>
                <text class="group-code__sub">{{ divisionShortName(division.name) }}</text>
              </view>
              <view class="group-main">
                <view class="group-head">
                  <view class="group-head__body">
                    <text class="group-title display-dynamic">{{ division.name }}</text>
                    <text class="group-rule">{{ divisionRuleText(division) }}</text>
                  </view>
                  <UiStatus
                    :tone="statusTone(division.status)"
                    :label="statusLabel(division.status)"
                    :pulse="false"
                  />
                </view>
                <view class="group-foot">
                  <text class="group-count">
                    <text class="group-count__num num">{{ division.playerCount || 0 }}</text> 位参赛
                  </text>
                  <text class="group-state is-cta">{{ groupStateText(division) }} →</text>
                </view>
              </view>
            </view>
          </view>
        </view>
      </view>

      <view class="detail-section">
        <view class="detail-section__head">
          <view>
            <text class="eyebrow">ACCESS / ROLE</text>
            <text class="detail-section__title display">你的身份</text>
          </view>
          <text class="detail-section__count num">{{ roleCode }}</text>
        </view>

        <view class="role-card">
          <text class="role-card__ghost num">{{ roleGhost }}</text>
          <UiAvatar :text="roleInitial" :size="42" tone="accent" />
          <view class="role-card__body">
            <text class="role-card__title display">{{ roleTitle }}</text>
            <text class="role-card__desc">{{ roleDescription }}</text>
            <view class="role-card__actions">
              <UiButton variant="paper" size="sm" @tap="goTeams">{{ rosterLabel }}</UiButton>
              <UiButton v-if="!isArchived" variant="accent" size="sm" @tap="openRefereeAuth">裁判验证</UiButton>
              <UiButton v-if="canArchive" variant="paper" size="sm" @tap="openArchive">归档比赛</UiButton>
              <UiButton v-if="canManageRefereeList" variant="paper" size="sm" @tap="toggleRefereeList">
                {{ showReferees ? '收起裁判' : '裁判名单' }}
              </UiButton>
            </view>
          </view>
        </view>

        <view v-if="showReferees" class="referee-panel">
          <view class="referee-panel__head">
            <text class="referee-panel__title">裁判名单</text>
            <text class="referee-panel__count num">{{ pad2(referees.length) }}</text>
          </view>
          <view v-if="refereesLoading" class="referee-panel__empty">加载中…</view>
          <view v-else-if="!referees.length" class="referee-panel__empty">还没有授权裁判。</view>
          <view v-for="referee in referees" :key="referee.userId" class="referee-row">
            <view class="referee-row__main">
              <text class="referee-row__name">{{ referee.nickname || '未命名裁判' }}</text>
              <text class="referee-row__role">{{ referee.grantRole === 'ADMIN' ? '赛务管理员' : '现场裁判' }}</text>
            </view>
            <view class="referee-row__remove" hover-class="referee-row__remove--pressed" @tap="removeReferee(referee)">
              移除
            </view>
          </view>
          <UiButton v-if="isCreator" variant="paper" size="sm" block @tap="openPassword">设置裁判密码</UiButton>
        </view>
      </view>

      <text v-if="detail.createTime" class="detail-foot">创建于 {{ formatDateTimeText(detail.createTime) }}</text>
    </template>

    <UiModal
      :visible="refereeModal"
      eyebrow="REFEREE / AUTH"
      title="裁判验证"
      @close="refereeModal = false"
    >
      <view class="detail-modal">
        <UiField label="现场执裁密码 / 8 DIGITS" hint="密码不少于 8 位数字。">
          <UiInput v-model="refereePassword" :code="true" :maxlength="12" placeholder="请输入密码" />
        </UiField>
        <text v-if="refereeError" class="field-error">{{ refereeError }}</text>
      </view>
      <template #foot>
        <UiButton variant="sand" @tap="refereeModal = false">取消</UiButton>
        <UiButton variant="accent" :loading="refereeAuthLoading" @tap="submitRefereeAuth">验证</UiButton>
      </template>
    </UiModal>

    <UiModal
      :visible="archiveModal"
      eyebrow="DANGER / LOCK"
      title="归档这场比赛？"
      @close="archiveModal = false"
    >
      <view class="detail-modal">
        <text class="detail-modal__hint">归档后整场赛事进入只读状态：比分不能再改，名单与战报也会锁定。</text>
        <UiMetrics :items="archiveMetrics" class="detail-modal__metrics" />
      </view>
      <template #foot>
        <UiButton variant="sand" @tap="archiveModal = false">取消</UiButton>
        <UiButton variant="accent" :loading="archiveSaving" @tap="confirmArchive">确认归档</UiButton>
      </template>
    </UiModal>

    <UiModal
      :visible="passwordModal"
      eyebrow="CREATOR / PASSWORD"
      title="裁判密码"
      @close="passwordModal = false"
    >
      <view class="detail-modal">
        <UiField label="现场执裁密码 / 8 DIGITS">
          <UiInput v-model="scorerPassword" :code="true" :maxlength="12" placeholder="至少 8 位数字" />
        </UiField>
        <UiField label="赛务编排密码 / 8 DIGITS">
          <UiInput v-model="adminPassword" :code="true" :maxlength="12" placeholder="至少 8 位数字" />
        </UiField>
        <text class="detail-modal__hint">两级密码不可相同；至少填写一级。</text>
      </view>
      <template #foot>
        <UiButton variant="sand" @tap="passwordModal = false">取消</UiButton>
        <UiButton variant="accent" :loading="passwordSaving" @tap="savePasswords">保存</UiButton>
      </template>
    </UiModal>
  </AppShell>
</template>

<script setup>
import { computed, reactive, ref } from 'vue'
import {
  onBackPress,
  onLoad,
  onPullDownRefresh,
  onShareAppMessage,
  onShareTimeline,
  onShow,
} from '@dcloudio/uni-app'
import AppShell from '@/components/layout/AppShell.vue'
import AppTopbar from '@/components/layout/AppTopbar.vue'
import UiAvatar from '@/components/ui/UiAvatar.vue'
import UiButton from '@/components/ui/UiButton.vue'
import UiEmpty from '@/components/ui/UiEmpty.vue'
import UiError from '@/components/ui/UiError.vue'
import UiField from '@/components/ui/UiField.vue'
import UiIcon from '@/components/ui/UiIcon.vue'
import UiInput from '@/components/ui/UiInput.vue'
import UiMetrics from '@/components/ui/UiMetrics.vue'
import UiModal from '@/components/ui/UiModal.vue'
import UiSkeleton from '@/components/ui/UiSkeleton.vue'
import UiStatus from '@/components/ui/UiStatus.vue'
import UiTag from '@/components/ui/UiTag.vue'
import { showUiToast } from '@/composables/useUiToast'
import { finishRouteProgress } from '@/composables/useRouteProgress'
import { useTournamentDetailController } from '@/features/tournament-detail/controller'
import { mockDetail, mockReferees, mockVolleyballDetail } from '@/pages/dev/mock-data'
import { syncMockFavorite } from '@/pages/dev/mock-archive'
import { resolveDetailDemoMode } from '@/utils/demo'
import { toUserMessage } from '@/utils/user-message'
import {
  divisionRuleText,
  formatDateTimeText,
  pad2,
  participantLabel,
  ruleSummary,
  sportLabel,
  statusLabel,
  statusTone,
  teamTemplateLabel,
  tournamentTypeLabel,
} from '@/utils/display'
import { openThemeSheet } from '@/store/theme'

const controller = useTournamentDetailController()
const { state } = controller

const mockMode = ref(false)
const mockDetailState = reactive({
  ...mockDetail,
  divisions: mockDetail.divisions.map((item) => ({ ...item })),
})

function applyMockDetail(source) {
  Object.assign(mockDetailState, {
    ...source,
    divisions: source.divisions.map((item) => ({ ...item })),
  })
}
const mockRefereeList = ref([])
const showReferees = ref(false)

const refereeModal = ref(false)
const archiveModal = ref(false)
const passwordModal = ref(false)

const refereePassword = ref('')
const refereeError = ref('')
const scorerPassword = ref('')
const adminPassword = ref('')
const mockAuthLoading = ref(false)

const detail = computed(() => (mockMode.value ? mockDetailState : state.detail))
const loading = computed(() => (mockMode.value ? false : state.loading))
const errorText = computed(() => (
  mockMode.value ? '' : toUserMessage(state.error, '赛事详情加载失败')
))

const isArchived = computed(() => (mockMode.value ? false : controller.isArchived.value))
const isCreator = computed(() => (mockMode.value ? true : controller.isCreator.value))
const isMultiDivision = computed(() => (mockMode.value ? true : controller.isMultiDivision.value))
const canArchive = computed(() => (mockMode.value ? true : controller.canArchive.value))
const canManageRefereeList = computed(() => (
  mockMode.value ? true : controller.canManageRefereeList.value
))

const divisions = computed(() => {
  const list = detail.value?.divisions
  return Array.isArray(list) ? list : []
})

const divisionCount = computed(() => {
  const count = divisions.value.length
  if (count) return count
  return detail.value?.divisionId ? 1 : 0
})

const playerTotal = computed(() => (
  divisions.value.reduce((sum, division) => sum + Number(division.playerCount || 0), 0)
))

const knockoutReady = computed(() => (
  divisions.value.filter((division) => division.knockoutGenerated).length
))

const formatText = computed(() => {
  const info = detail.value || {}
  return [
    tournamentTypeLabel(info.tournamentType, info.roundRobinRounds),
    ruleSummary(info),
  ].filter(Boolean).join(' · ') || '赛制待定'
})

const entryText = computed(() => {
  const info = detail.value || {}
  const participant = participantLabel(info.participantType)
  if (Number(info.participantType) === 1 && Number(info.teamMatchTemplate) > 0) {
    return participant + ' · ' + teamTemplateLabel(info.teamMatchTemplate)
  }
  return participant
})

const sportTone = computed(() => (Number(detail.value?.sportType) === 1 ? 'sand' : 'paper'))

const roleLabel = computed(() => {
  const info = detail.value || {}
  if (info.archived) return '已归档'
  if (info.creator) return '创建者'
  if (info.refereeRole === 'ADMIN') return '赛务管理员'
  if (info.refereeRole === 'SCORER') return '现场裁判'
  return '公开赛事'
})

const roleCode = computed(() => {
  const info = detail.value || {}
  if (info.archived) return 'LOCKED'
  if (info.creator) return 'CREATOR'
  if (info.refereeRole === 'ADMIN') return 'ADMIN'
  if (info.refereeRole === 'SCORER') return 'SCORER'
  return 'PUBLIC'
})

const roleGhost = computed(() => {
  const info = detail.value || {}
  if (info.archived) return 'L'
  if (info.creator) return 'C'
  if (info.refereeRole === 'ADMIN') return 'A'
  if (info.refereeRole === 'SCORER') return 'S'
  return 'P'
})

const roleInitial = computed(() => {
  const info = detail.value || {}
  if (info.archived) return '锁'
  if (info.creator) return '创'
  if (info.refereeRole === 'ADMIN') return '赛'
  if (info.refereeRole === 'SCORER') return '裁'
  return '访'
})

const rosterLabel = computed(() => (
  Number(detail.value?.participantType || 0) === 1 ? '队伍名单' : '选手名单'
))

const roleTitle = computed(() => {
  const info = detail.value || {}
  if (info.archived) return '赛事已归档'
  if (info.creator) return '你是赛事创建者'
  if (info.refereeRole === 'ADMIN') return '你是赛务管理员'
  if (info.refereeRole === 'SCORER') return '你是现场裁判'
  return '公开赛事'
})

const roleDescription = computed(() => {
  const info = detail.value || {}
  if (info.archived) return '赛事已锁定，比分、名单与战报不可再修改。'
  if (info.creator) return '可管理名单、裁判与赛程，也可归档整场赛事。'
  if (info.refereeRole === 'ADMIN') return '可出线、排签并管理赛程，也可操作现场记分。'
  if (info.refereeRole === 'SCORER') return '可操作现场记分，不能修改赛事结构。'
  return '未获得执裁权限'
})

const metrics = computed(() => [
  { value: pad2(divisionCount.value), label: '组别 / GROUPS' },
  { value: pad2(playerTotal.value), label: '参赛 / PLAYERS' },
  { value: pad2(knockoutReady.value), label: '签表 / DRAWS' },
])

const archiveMetrics = computed(() => [
  { value: pad2(divisionCount.value), label: '组别' },
  { value: pad2(playerTotal.value), label: '参赛' },
  { value: pad2(knockoutReady.value), label: '签表' },
])

const referees = computed(() => (mockMode.value ? mockRefereeList.value : state.referees))
const refereesLoading = computed(() => (mockMode.value ? false : state.refereesLoading))
const refereeAuthLoading = computed(() => (mockMode.value ? mockAuthLoading.value : state.refereeAuthLoading))
const archiveSaving = computed(() => (mockMode.value ? false : state.archiveSaving))
const passwordSaving = computed(() => (mockMode.value ? false : state.passwordSaving))

onLoad((options = {}) => {
  mockMode.value = resolveDetailDemoMode(options)
  if (mockMode.value) {
    const source = String(options?.id || '') === 'mock-2' ? mockVolleyballDetail : mockDetail
    applyMockDetail(source)
    mockRefereeList.value = mockReferees.map((item) => ({ ...item }))
  }
  controller.onLoad(options)
})

onShow(() => {
  finishRouteProgress()
  if (!mockMode.value) controller.onShow()
})

onPullDownRefresh(async () => {
  if (mockMode.value) {
    uni.stopPullDownRefresh()
    return
  }
  await controller.onPullDownRefresh()
  uni.stopPullDownRefresh()
})

onBackPress(() => controller.onBackPress())

onShareAppMessage(() => {
  if (mockMode.value) {
    return {
      title: detail.value?.name || 'EUNOMIA 赛事详情',
      path: '/pages/tournament/detail?id=' + (detail.value?.id || 'mock-1') + '&mock=1',
    }
  }
  return controller.share.appMessage()
})

onShareTimeline(() => {
  if (mockMode.value) {
    return {
      title: detail.value?.name || 'EUNOMIA 赛事详情',
      query: 'id=' + (detail.value?.id || 'mock-1') + '&mock=1',
    }
  }
  return controller.share.timeline()
})

function goBack() {
  controller.actions.goBack()
}

function reload() {
  if (mockMode.value) return
  controller.actions.loadDetail()
}

function goTeams() {
  if (mockMode.value && detail.value?.id) {
    uni.navigateTo({ url: '/pkg-manage/teams?id=' + encodeURIComponent(detail.value.id) })
    return
  }
  controller.actions.goTeams()
}

function groupClass(division) {
  const status = Number(division?.status)
  return {
    'group-card--live': status === 1,
    'group-card--done': [2, 3].includes(status),
  }
}

function divisionCode(division, index) {
  const name = String(division?.name || '')
  if (name.includes('混双') || name.includes('混合双打')) return 'XD'
  if (name.includes('男双') || name.includes('男子双打')) return 'MD'
  if (name.includes('女双') || name.includes('女子双打')) return 'WD'
  if (name.includes('男单') || name.includes('男子单打')) return 'M'
  if (name.includes('女单') || name.includes('女子单打')) return 'W'
  return 'D' + String(index + 1)
}

function divisionShortName(name) {
  const text = String(name || '')
  if (!text) return '组别'
  if (text.includes('混合双打')) return '混双'
  if (text.includes('男子双打')) return '男双'
  if (text.includes('女子双打')) return '女双'
  if (text.includes('男子单打')) return '男单'
  if (text.includes('女子单打')) return '女单'
  if (text.includes('混双')) return '混双'
  if (text.includes('男双')) return '男双'
  if (text.includes('女双')) return '女双'
  if (text.includes('男单')) return '男单'
  if (text.includes('女单')) return '女单'
  return text.slice(0, 2)
}

async function toggleFavorite() {
  if (isArchived.value) return
  if (mockMode.value) {
    mockDetailState.favorite = !mockDetailState.favorite
    mockDetailState.favoriteCount = Math.max(
      0,
      Number(mockDetailState.favoriteCount || 0) + (mockDetailState.favorite ? 1 : -1),
    )
    syncMockFavorite({
      id: mockDetailState.id,
      favorite: mockDetailState.favorite,
      favoriteCount: mockDetailState.favoriteCount,
    })
    showUiToast(mockDetailState.favorite ? '已收藏' : '已取消收藏')
    return
  }
  await controller.actions.toggleFavorite()
}

function groupStateText(division) {
  if (!division) return ''
  if (division.knockoutGenerated) return '签表已生成'
  if (division.groupStageStarted) return '小组赛进行中'
  return '赛程未生成'
}

/** 样张构建里从组别卡直接进入记分板/阵容，用于无后端验收。 */
function openDivisionSchedule(division) {
  if (!detail.value?.id) return
  if (mockMode.value) {
    const tournamentType = Number(division?.tournamentType ?? detail.value?.tournamentType ?? 0)
    const route = tournamentType === 0 ? '/pages/tournament/bracket' : '/pages/tournament/groups'
    let url = route + '?id=' + encodeURIComponent(detail.value.id)
    if (division?.divisionId) url += '&divisionId=' + encodeURIComponent(division.divisionId)
    uni.navigateTo({ url })
    return
  }
  controller.actions.goDivision(division)
}

function openRefereeAuth() {
  if (isArchived.value) return
  refereePassword.value = ''
  refereeError.value = ''
  refereeModal.value = true
}

async function submitRefereeAuth() {
  const password = refereePassword.value.trim()
  if (!password) {
    refereeError.value = '请输入裁判密码'
    return
  }
  if (mockMode.value) {
    if (password.length < 8) {
      refereeError.value = '密码不少于 8 位数字'
      return
    }
    mockAuthLoading.value = true
    setTimeout(() => {
      mockAuthLoading.value = false
      refereeModal.value = false
      showUiToast('已获得现场执裁权限')
    }, 350)
    return
  }
  refereeError.value = ''
  const ok = await controller.actions.verifyReferee(password)
  if (ok) {
    refereeModal.value = false
    await controller.actions.loadReferees()
  } else {
    refereeError.value = toUserMessage(state.error, '验证失败，请重试')
  }
}

function openArchive() {
  if (!canArchive.value) {
    showUiToast('只有已结束且未归档的赛事可以归档')
    return
  }
  archiveModal.value = true
}

async function confirmArchive() {
  if (mockMode.value) {
    archiveModal.value = false
    showUiToast('已归档')
    return
  }
  const ok = await controller.actions.archiveTournament()
  if (ok) archiveModal.value = false
}

async function toggleRefereeList() {
  showReferees.value = !showReferees.value
  if (showReferees.value && !mockMode.value) {
    await controller.actions.loadReferees()
  }
}

async function removeReferee(referee) {
  if (mockMode.value) {
    mockRefereeList.value = mockRefereeList.value.filter((item) => item.userId !== referee.userId)
    showUiToast('已移除')
    return
  }
  await controller.actions.removeReferee(referee.userId)
}

function openPassword() {
  scorerPassword.value = ''
  adminPassword.value = ''
  passwordModal.value = true
}

async function savePasswords() {
  if (mockMode.value) {
    passwordModal.value = false
    showUiToast('密码已更新')
    return
  }
  const ok = await controller.actions.updateRefereePasswords({
    scorerPassword: scorerPassword.value,
    adminPassword: adminPassword.value,
  })
  if (ok) passwordModal.value = false
}
</script>

<style scoped>
.detail-loading,
.detail-error {
  min-height: 100vh;
  background: var(--page);
}

.detail-loading__hero {
  padding: var(--status-bar-height) 20px 24px;
  background: var(--block);
}

.detail-loading__body {
  margin-top: 26px;
}

.detail-loading__card,
.detail-error__card {
  margin: 18px 20px;
  padding: 16px;
  background: var(--card);
  clip-path: polygon(0 0, calc(100% - 16px) 0, 100% 16px, 100% 100%, 0 100%);
}

.detail-error {
  padding-bottom: 40px;
}

.detail-error .topbar {
  padding: var(--status-bar-height) 20px 0;
}

.detail-hero {
  position: relative;
  overflow: hidden;
  padding: var(--status-bar-height) 20px 44px;
  background: var(--block);
  color: var(--on-block);
  clip-path: polygon(0 0, 100% 0, 100% calc(100% - 26px), 0 100%);
}

.detail-hero__grid {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  background-image:
    linear-gradient(to right, rgba(247, 247, 239, 0.05) 1px, transparent 1px),
    linear-gradient(to bottom, rgba(247, 247, 239, 0.05) 1px, transparent 1px);
  background-size: 64px 64px;
  pointer-events: none;
}

.detail-ghost {
  position: absolute;
  z-index: 0;
  right: -4px;
  bottom: 22px;
  font-size: 150px;
  color: rgba(247, 247, 239, 0.05);
  pointer-events: none;
}

.detail-hero__inner {
  position: relative;
  z-index: 1;
}

.detail-share {
  padding: 0;
  margin: 0;
  border: 0;
  line-height: 1;
}

.detail-share::after {
  border: 0;
}

.detail-body {
  margin-top: 24px;
}

.detail-kicker {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 7px;
  margin-bottom: 10px;
}

.detail-title {
  display: block;
  max-width: 100%;
  font-size: 34px;
  font-size: clamp(26px, 8vw, 34px);
  line-height: 1.12;
  letter-spacing: -0.02em;
  color: var(--on-block);
}

.detail-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 13px 16px;
  margin-top: 24px;
  padding-top: 17px;
  border-top: 1px solid var(--on-block-line);
}

.detail-meta__item {
  width: calc(50% - 8px);
}

.detail-meta__label {
  display: block;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 9px;
  letter-spacing: 0.16em;
  color: var(--on-block-muted);
}

.detail-meta__value {
  display: block;
  margin-top: 3px;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.5;
  color: var(--on-block);
}

.detail-meta__accent {
  color: var(--accent);
}

.detail-floating {
  position: relative;
  z-index: 3;
  margin: -30px 20px 0;
}

.detail-stats {
  margin-top: 0;
  clip-path: polygon(0 0, calc(100% - 14px) 0, 100% 14px, 100% 100%, 0 100%);
}

.detail-section {
  padding: 0 20px;
  margin-top: 28px;
}

.detail-section__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}

.detail-section__title {
  display: block;
  margin-top: 4px;
  font-size: 25px;
  line-height: 1.05;
  color: var(--text);
}

.detail-section__count {
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 11px;
  letter-spacing: 0.12em;
  color: var(--muted);
}

.detail-empty {
  padding: 16px;
  background: var(--card);
  clip-path: polygon(0 0, calc(100% - 16px) 0, 100% 16px, 100% 100%, 0 100%);
}

.detail-groups {
  display: flex;
  flex-direction: column;
  gap: 11px;
}

.group-card-lift {
  --lift-x: 5px;
  --lift-y: 5px;
  --lift-cut: 16px;
  --lift-color: rgba(11, 11, 12, 0.11);
}

.group-card {
  position: relative;
  z-index: 1;
  display: flex;
  background: var(--card);
  clip-path: polygon(0 0, calc(100% - 16px) 0, 100% 16px, 100% 100%, 0 100%);
}

.group-card--pressed {
  opacity: 0.85;
}

.group-code {
  display: flex;
  width: 58px;
  flex: 0 0 58px;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 3px;
  padding: 12px 6px;
  background: var(--fill);
  color: var(--text);
}

.group-code__main {
  font-size: 24px;
  line-height: 0.9;
}

.group-code__sub {
  font-size: 8px;
  font-weight: 700;
  letter-spacing: 0.04em;
  color: var(--muted);
  text-align: center;
}

.group-card--live .group-code {
  background: var(--accent);
  color: var(--accent-ink);
}

.group-card--live .group-code__sub {
  color: var(--accent-ink);
  opacity: 0.64;
}

.group-card--done .group-code {
  background: var(--block);
  color: var(--on-block-muted);
}

.group-card--done .group-code__sub {
  color: var(--on-block-muted);
}

.group-main {
  min-width: 0;
  flex: 1;
  padding: 12px 13px 12px 14px;
}

.group-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.group-head__body {
  min-width: 0;
  flex: 1;
}

.group-title {
  display: block;
  font-size: 19px;
  line-height: 1.15;
  color: var(--text);
}

.group-rule {
  display: block;
  margin-top: 4px;
  font-size: 10px;
  line-height: 1.45;
  color: var(--muted);
}

.group-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 9px;
  font-size: 10px;
  font-weight: 600;
  color: var(--muted);
}

.group-count__num {
  font-size: 14px;
  color: var(--text);
}

.group-state {
  color: var(--muted);
  font-size: 10px;
  font-weight: 600;
  letter-spacing: 0.02em;
}

.group-state.is-cta {
  color: var(--accent);
  font-weight: 800;
}

.role-card {
  position: relative;
  display: flex;
  gap: 12px;
  padding: 16px;
  overflow: hidden;
  background: var(--block);
  color: var(--on-block);
  clip-path: polygon(0 0, calc(100% - 16px) 0, 100% 16px, 100% 100%, 0 100%);
}

.role-card__ghost {
  position: absolute;
  right: 4px;
  bottom: -14px;
  font-size: 76px;
  line-height: 0.8;
  color: rgba(247, 247, 239, 0.055);
  pointer-events: none;
}

.role-card__body {
  position: relative;
  z-index: 1;
  min-width: 0;
  flex: 1;
}

.role-card__title {
  display: block;
  font-size: 18px;
  line-height: 1.2;
  color: var(--on-block);
}

.role-card__desc {
  display: block;
  margin-top: 3px;
  font-size: 10px;
  line-height: 1.6;
  color: var(--on-block-muted);
}

.role-card__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
  margin-top: 11px;
}

.referee-panel {
  margin-top: 11px;
  padding: 13px;
  background: var(--card);
  clip-path: polygon(0 0, calc(100% - 14px) 0, 100% 14px, 100% 100%, 0 100%);
}

.referee-panel__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.referee-panel__title {
  font-family: var(--font-display);
  font-size: 17px;
  color: var(--text);
}

.referee-panel__count {
  font-size: 13px;
  color: var(--muted);
}

.referee-panel__empty {
  padding: 10px 0;
  font-size: 10px;
  color: var(--muted);
}

.referee-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 9px 0;
  border-top: 1px solid var(--line);
}

.referee-row__main {
  display: flex;
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 2px;
}

.referee-row__name {
  font-size: 12px;
  font-weight: 700;
  color: var(--text);
}

.referee-row__role {
  font-size: 9px;
  color: var(--muted);
}

.referee-row__remove {
  padding: 5px 8px;
  background: var(--fill);
  font-size: 9px;
  font-weight: 800;
  color: var(--text);
}

.referee-row__remove--pressed {
  opacity: 0.7;
}

.detail-foot {
  display: block;
  margin: 18px 20px 30px;
  font-family: var(--font-num);
  font-style: italic;
  font-weight: 600;
  font-size: 9px;
  letter-spacing: 0.12em;
  color: var(--muted);
}

.detail-modal {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.detail-modal__hint {
  display: block;
  font-size: 11px;
  line-height: 1.7;
  color: var(--muted);
}

.detail-modal__metrics {
  margin-top: 2px;
}
</style>
