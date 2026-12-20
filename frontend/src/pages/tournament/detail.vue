<template>
  <view class="page" :style="pageStyle">
    <view class="header">
      <text class="back-btn safe-back-btn" @click="goBack">返回</text>
      <text class="title">赛事详情</text>
    </view>

    <view v-if="linkNotice" class="detail-card">{{ linkNotice }}</view>
    <view class="detail-card" v-if="detail">
      <text class="name">{{ detail.name }}</text>
      <text class="line" v-if="detail.location">{{ detail.location }}</text>
      <text class="line">运动类型：{{ sportText }}</text>
      <text class="line" v-if="!isMultiDivision">{{ typeText }}</text>
      <text class="line" v-if="!isMultiDivision">{{ ruleText }}</text>
      <text class="line">收藏数：{{ detail.favoriteCount || 0 }}</text>
      <text class="line">创建时间：{{ detail.createTime || '-' }}</text>
      <view class="archive-badge" v-if="isArchived">已归档，只读查看</view>

       <view class="actions">
         <button class="secondary-btn" v-if="!isArchived" @click="toggleFavorite">{{ detail.favorite ? '取消收藏' : '收藏比赛' }}</button>
         <button class="primary-btn" @click="viewTeams">{{ isTeamTournament ? '查看队伍' : '参赛名单' }}</button>
       </view>

      <template v-if="isMultiDivision">
        <view class="division-list">
          <view
            class="division-card"
            v-for="div in orderedDivisions"
            :class="{ 'target-division': div === targetDivision }"
            :key="div.divisionId"
            @click="goDivision(div)"
          >
            <view class="division-card-top">
              <text class="division-name">{{ div.name }}{{ div === targetDivision ? ' · 扫码组别' : '' }}</text>
              <view class="division-card-header-right">
                <text class="division-status-badge" :class="'status-' + (div.status || 0)">{{ divisionStatusText(div.status) }}</text>
                <text class="division-arrow">›</text>
              </view>
            </view>
            <view class="division-details">
              <view class="division-detail-row">
                <text class="division-label">赛制：</text>
                <text class="division-value">{{ formatDivisionType(div) }}</text>
              </view>
              <view class="division-detail-row">
                <text class="division-label">规则：</text>
                <text class="division-value">{{ formatDivisionRule(div) }}</text>
              </view>
              <view class="division-meta-row">
                <text class="division-participants">{{ (div.playerCount || 0) + (isTeamTournament ? ' 队参赛' : ' 人参赛') }}</text>
              </view>
            </view>
          </view>
        </view>
      </template>
      <button class="judge-btn" v-else @click="goJudge">赛程表</button>

      <button class="referee-btn" v-if="!isArchived && !detail.creator && !detail.refereeGranted" @click="openRefereeAuth">裁判验证</button>

      <view
        :class="['referee-badge', detail.refereeRole === 'ADMIN' ? 'admin-badge' : 'scorer-badge']"
        v-if="!isArchived && detail.refereeGranted && !detail.creator"
        @click="detail.refereeRole === 'SCORER' ? openRefereeAuth() : null"
      >
        <text v-if="detail.refereeRole === 'ADMIN'">已通过赛务编排管理认证，可出线与排签</text>
        <text v-else>已通过现场执裁认证（点击可升级赛务管理）</text>
      </view>

      <button class="referee-btn manage-referees-btn" v-if="canManageRefereeList" @click="openRefereeManage">裁判管理</button>

      <button class="archive-action" v-if="canArchive" @click="archiveTournament">归档比赛</button>
    </view>

    <view class="referee-mask" v-if="showRefereeAuth" @click="showRefereeAuth = false">
      <view class="referee-panel" @click.stop>
        <text class="referee-panel-title">裁判验证</text>
        <text class="referee-panel-desc">请输入现场执裁密码或赛务编排密码（8位以上数字）</text>
        <input class="input referee-input" v-model="refereePassword" type="number" maxlength="16" placeholder="至少8位数字密码" />
        <view class="referee-panel-btns">
          <button class="secondary-btn" @click="showRefereeAuth = false">取消</button>
          <button class="primary-btn" :loading="authLoading" @click="doRefereeAuth">验证</button>
        </view>
      </view>
    </view>

    <view class="referee-mask" v-if="showRefereeManage" @click="closeRefereeManage">
      <view class="referee-panel manage-panel" @click.stop>
        <text class="referee-panel-title">裁判管理</text>
        <text class="referee-panel-desc">创建者可移除全部裁判并修改密码，赛务管理员仅可移除现场执裁裁判</text>
        <scroll-view class="referee-manage-list" scroll-y>
          <view class="referee-manage-state" v-if="refereeListLoading">
            <text class="referee-manage-state-text">正在加载裁判名单...</text>
          </view>
          <view class="referee-manage-state" v-else-if="!referees.length">
            <text class="referee-manage-state-text">暂无裁判</text>
          </view>
          <template v-else>
            <view class="referee-row" v-for="item in referees" :key="item.userId">
              <image class="referee-avatar" v-if="item.avatarUrl" :src="item.avatarUrl" mode="aspectFill" />
              <view class="referee-avatar referee-avatar-fallback" v-else>
                <text class="referee-avatar-text">{{ avatarFallback(item) }}</text>
              </view>
              <view class="referee-main">
                <view class="referee-name-row">
                  <text class="referee-name">{{ item.nickname || '未命名用户' }}</text>
                  <text
                    class="referee-role-tag"
                    :class="item.grantRole === 'ADMIN' ? 'role-admin' : 'role-scorer'"
                  >{{ refereeRoleText(item.grantRole) }}</text>
                </view>
                <text class="referee-granted-at">授权时间：{{ item.grantedAt || '-' }}</text>
              </view>
              <text
                class="referee-remove-btn"
                :class="{ 'is-disabled': removingUserId === item.userId }"
                @click.stop="confirmRemoveReferee(item)"
              >{{ removingUserId === item.userId ? '移除中' : '移除' }}</text>
            </view>
          </template>
        </scroll-view>
        <view class="referee-panel-btns">
          <button class="secondary-btn" @click="closeRefereeManage">关闭</button>
          <button class="primary-btn" v-if="isCreator" @click="openRefereePwdForm">修改密码</button>
        </view>
      </view>
    </view>

    <view class="referee-mask" v-if="showRefereePwdForm" @click="showRefereePwdForm = false">
      <view class="referee-panel" @click.stop>
        <text class="referee-panel-title">修改裁判密码</text>
        <text class="referee-panel-desc">两级至少填写一项，仅限8位以上数字且两级不可相同；保存后立即吊销对应级别的全部授权与执裁锁</text>
        <input
          class="input referee-input referee-pwd-input"
          v-model="newScorerPassword"
          type="number"
          maxlength="16"
          placeholder="现场执裁密码（可留空）"
        />
        <input
          class="input referee-input referee-pwd-input"
          v-model="newAdminPassword"
          type="number"
          maxlength="16"
          placeholder="赛务编排密码（可留空）"
        />
        <view class="referee-panel-btns">
          <button class="secondary-btn" @click="showRefereePwdForm = false">取消</button>
          <button class="primary-btn" :loading="pwdSubmitting" @click="submitRefereePassword">保存</button>
        </view>
      </view>
    </view>

    <ProfileGatePopup />
    <LoginPromptPopup
      v-model:visible="showLoginPrompt"
      @confirm="handleLoginPromptConfirm"
      @cancel="handleLoginPromptCancel"
    />
  </view>
</template>

<script setup>
import { computed, ref } from 'vue'
import { onLoad, onPullDownRefresh, onShareAppMessage, onShareTimeline, onShow } from '@dcloudio/uni-app'
import { ensureAuth, guardProfileBeforeAction, needsInteractiveLogin } from '@/store/auth'
import ProfileGatePopup from '@/components/ProfileGatePopup.vue'
import LoginPromptPopup from '@/components/LoginPromptPopup.vue'
import { useActionLock } from '@/utils/interaction-guard'
import { navigateBackOrHome } from '@/utils/back-navigation'
import { request } from '@/utils/request'
import { buildShareAppMessage, buildShareTimeline } from '@/utils/share'
import { buildTournamentScheduleUrl } from './tournament-navigation'

// ???????????????????????? util?
// ????????????mp-weixin ????????/???????
// "utils/base-page-layout.js is not defined" ? ENOENT??????????
function buildBasePortraitPageStyle(extraTopRpx = 0) {
  let safeTopPx = 0
  try {
    const info = typeof uni.getWindowInfo === "function"
      ? uni.getWindowInfo()
      : uni.getSystemInfoSync()
    const safeInsetTop = Number(info?.safeAreaInsets?.top)
    if (Number.isFinite(safeInsetTop) && safeInsetTop > 0) {
      safeTopPx = safeInsetTop
    } else {
      const statusBarHeight = Number(info?.statusBarHeight)
      if (Number.isFinite(statusBarHeight) && statusBarHeight > 0) {
        safeTopPx = statusBarHeight
      }
    }
  } catch (_) {
    // noop
  }

  let extraTopPx = 0
  if (extraTopRpx > 0) {
    extraTopPx = Math.round(extraTopRpx / 2)
    try {
      if (typeof uni?.upx2px === "function") {
        const px = Number(uni.upx2px(extraTopRpx))
        if (Number.isFinite(px) && px > 0) {
          extraTopPx = px
        }
      }
    } catch (_) {
      // noop
    }
  }

  return {
    boxSizing: "border-box",
    paddingTop: `${safeTopPx + extraTopPx}px`,
  }
}

const pageStyle = buildBasePortraitPageStyle()

const tournamentId = ref('')
const requestedDivision = ref('')
const linkNotice = ref('')
const targetDivision = computed(() => detail.value?.divisions?.find(
  div => requestedDivision.value && String(div.divisionId) === requestedDivision.value))
const orderedDivisions = computed(() => {
  const list = detail.value?.divisions || []
  const target = targetDivision.value
  return target ? [target, ...list.filter(div => div !== target)] : list
})
const detail = ref(null)
const showRefereeAuth = ref(false)
const showLoginPrompt = ref(false)
const refereePassword = ref('')
const authLoading = ref(false)
const showRefereeManage = ref(false)
const referees = ref([])
const refereeListLoading = ref(false)
const removingUserId = ref('')
const showRefereePwdForm = ref(false)
const newScorerPassword = ref('')
const newAdminPassword = ref('')
const pwdSubmitting = ref(false)
const { begin: beginPageAction, run: runPageAction } = useActionLock(500)

const isVolleyball = computed(() => Number(detail.value?.sportType || 0) === 1)
const isMultiDivision = computed(() => (detail.value?.divisions?.length || 0) > 1)
const isTeamTournament = computed(() => Number(detail.value?.participantType || 0) === 1)
const isRelayTournament = computed(() => Number(detail.value?.teamMatchTemplate || 0) === 2)
const isArchived = computed(() => detail.value?.archived === true)
const isCreator = computed(() => detail.value?.creator === true)
const canManageRefereeList = computed(() => (
  !isArchived.value && (isCreator.value || detail.value?.refereeRole === 'ADMIN')
))
const canArchive = computed(() => detail.value?.creator === true && Number(detail.value?.status || 0) === 2 && !isArchived.value)
const sportText = computed(() => (isVolleyball.value ? '排球' : '羽毛球'))
const shareTitle = computed(() => detail.value?.name ? `邀请你查看：${detail.value.name}` : 'Eunomia 赛事详情')
const sharePath = computed(() => (
  tournamentId.value
    ? '/pages/tournament/detail?id=' + encodeURIComponent(tournamentId.value)
    : '/pages/index/index'
))

onShareAppMessage(() =>
  buildShareAppMessage({ title: () => shareTitle.value, path: () => sharePath.value }),
)

onShareTimeline(() =>
  buildShareTimeline({ title: () => shareTitle.value, path: () => sharePath.value }),
)

const typeText = computed(() => {
  const tournamentType = Number(detail.value?.tournamentType || 0)
  if (tournamentType === 1) {
    return `小组+淘汰 / ${detail.value?.knockoutSlots || 8}强 / 每组出线${detail.value?.qualifiersPerGroup || 2}${isTeamTournament.value ? '队' : '人'}`
  }
  if (tournamentType === 2) {
    return `循环赛 / ${Number(detail.value?.roundRobinRounds || 1) === 2 ? '双循环' : '单循环'}`
  }
  return '淘汰赛'
})

const ruleText = computed(() => {
  const bestOf = Number(detail.value?.bestOf || 3)
  if (isVolleyball.value) {
    const deuceText = detail.value?.enableDeuce === false ? '无追分' : '领先2分'
    return `${bestOf === 5 ? '五局三胜' : '三局两胜'} / 常规局${detail.value?.pointsToWin || 25}分 / 决胜局${detail.value?.decidingPointsToWin || 15}分 / ${deuceText}`
  }
  if (isRelayTournament.value) {
    return `人员流转追分赛 / 分段基准 ${detail.value?.pointsToWin || 10} 分`
  }
  const matchText = bestOf === 5 ? '五局三胜' : bestOf === 1 ? '一局定胜负' : '三局两胜'
  const deuceText = detail.value?.enableDeuce ? `${detail.value?.capPoint || 30}分封顶` : '无追分'
  return `${matchText} / ${detail.value?.pointsToWin || 21}分 / ${deuceText}`
})

async function fetchDetail() {
  if (!tournamentId.value) return
  detail.value = await request('/api/v1/tournaments/' + encodeURIComponent(tournamentId.value), { method: 'GET' })
  linkNotice.value = requestedDivision.value && !targetDivision.value ? '目标组别已失效，请核实赛事链接' : ''
}

function goBack() {
  if (!beginPageAction()) return
  // 分享卡片直达本页时页面栈只有本页，navigateBack 无效，需回退到首页
  navigateBackOrHome()
}

function navigateToTournament() {
  if (!detail.value?.id) return
  if (requestedDivision.value) {
    if (targetDivision.value) goDivision(targetDivision.value)
    return
  }
  const url = Number(detail.value.tournamentType || 0) === 0
    ? '/pages/tournament/bracket?id=' + detail.value.id
    : '/pages/tournament/groups?id=' + detail.value.id
  uni.navigateTo({ url })
}

 function viewTeams() {
   if (!beginPageAction()) return
   if (!detail.value?.id) return
   uni.navigateTo({
     url: '/pkg-manage/teams?id=' + detail.value.id,
   })
 }

async function toggleFavorite() {
  if (isArchived.value) return
  await runPageAction(async () => {
    if (!(await guardProfileBeforeAction('请先完善个人资料，再操作收藏'))) return
    try {
      if (detail.value?.favorite) {
        await request('/api/v1/tournaments/' + tournamentId.value + '/favorite', { method: 'DELETE' })
      } else {
        await request('/api/v1/tournaments/' + tournamentId.value + '/favorite', { method: 'POST' })
      }
      await fetchDetail()
    } catch (_) {
      // noop
    }
  })
}

async function openRefereeAuth() {
  if (needsInteractiveLogin()) {
    showLoginPrompt.value = true
    return
  }
  showRefereeAuth.value = true
}

// 「登录后录入」：先关掉引导弹窗，再拉起底部资料弹窗完成登录，成功后自动打开裁判密码弹窗。
async function handleLoginPromptConfirm() {
  showLoginPrompt.value = false
  if (!(await guardProfileBeforeAction('请先登录后再进行裁判验证'))) return
  showRefereeAuth.value = true
}

function handleLoginPromptCancel() {
  showLoginPrompt.value = false
}

async function doRefereeAuth() {
  if (isArchived.value) return
  if (!refereePassword.value.trim()) {
    uni.showToast({ title: '请输入裁判密码', icon: 'none' })
    return
  }
  authLoading.value = true
  try {
    await ensureAuth()
    const res = await request('/api/v1/tournaments/' + tournamentId.value + '/referee-auth', {
      method: 'POST',
      data: { password: refereePassword.value.trim() },
    })
    showRefereeAuth.value = false
    refereePassword.value = ''
    if (res?.grantRole === 'ADMIN') {
      uni.showToast({ title: '已获得赛务管理权限（可出线与排签）', icon: 'success' })
    } else {
      uni.showToast({ title: '已获得现场执裁权限', icon: 'success' })
    }
    await fetchDetail()
  } catch (error) {
    uni.showToast({ title: error?.message || '验证失败', icon: 'none' })
  } finally {
    authLoading.value = false
  }
}

function refereeRoleText(grantRole) {
  return grantRole === 'ADMIN' ? '赛务' : '执裁'
}

function avatarFallback(item) {
  const name = String(item?.nickname || '裁判').trim()
  return name ? name.charAt(0) : '裁'
}

async function loadReferees() {
  if (!tournamentId.value) return
  refereeListLoading.value = true
  try {
    const data = await request('/api/v1/tournaments/' + tournamentId.value + '/referees', { method: 'GET' })
    referees.value = Array.isArray(data) ? data : []
  } catch (_) {
    referees.value = []
  } finally {
    refereeListLoading.value = false
  }
}

async function openRefereeManage() {
  if (!canManageRefereeList.value) return
  showRefereeManage.value = true
  await loadReferees()
}

function closeRefereeManage() {
  showRefereeManage.value = false
  showRefereePwdForm.value = false
  referees.value = []
}

function confirmRemoveReferee(item) {
  if (!item?.userId || removingUserId.value) return
  const roleLabel = item.grantRole === 'ADMIN' ? '赛务管理员' : '现场执裁裁判'
  uni.showModal({
    title: '移除裁判',
    content: `确认移除「${item.nickname || '该用户'}」的${roleLabel}权限吗？移除后其执裁锁将同时清除。`,
    confirmText: '移除',
    success: async (res) => {
      if (!res.confirm) return
      removingUserId.value = item.userId
      try {
        await request(
          '/api/v1/tournaments/' + tournamentId.value + '/referees/' + encodeURIComponent(item.userId),
          { method: 'DELETE' },
        )
        uni.showToast({ title: '已移除', icon: 'success' })
        await loadReferees()
        await fetchDetail()
      } catch (_) {
        // request 已 toast 后端返回的 message
      } finally {
        removingUserId.value = ''
      }
    },
  })
}

function openRefereePwdForm() {
  if (!isCreator.value) return
  newScorerPassword.value = ''
  newAdminPassword.value = ''
  showRefereePwdForm.value = true
}

function submitRefereePassword() {
  if (pwdSubmitting.value) return
  const scorerPassword = newScorerPassword.value.trim()
  const adminPassword = newAdminPassword.value.trim()
  if (!scorerPassword && !adminPassword) {
    uni.showToast({ title: '请至少填写一级密码', icon: 'none' })
    return
  }
  if ((scorerPassword && !/^\d{8,}$/.test(scorerPassword))
    || (adminPassword && !/^\d{8,}$/.test(adminPassword))) {
    uni.showToast({ title: '密码必须不少于8位数字', icon: 'none' })
    return
  }
  if (scorerPassword && adminPassword && scorerPassword === adminPassword) {
    uni.showToast({ title: '两级密码不可相同', icon: 'none' })
    return
  }

  const changedLevels = []
  const affectedLevels = []
  const unaffectedLevels = []
  if (scorerPassword) {
    changedLevels.push('现场执裁密码')
    affectedLevels.push('现场执裁')
  } else {
    unaffectedLevels.push('现场执裁')
  }
  if (adminPassword) {
    changedLevels.push('赛务编排密码')
    affectedLevels.push('赛务编排')
  } else {
    unaffectedLevels.push('赛务编排')
  }
  let content = `将修改${changedLevels.join('与')}，保存后立即吊销${affectedLevels.join('与')}级别的全部已授权裁判，并清除其执裁锁。`
  if (unaffectedLevels.length) {
    content += `另一级（${unaffectedLevels.join('与')}）不受影响。`
  }

  uni.showModal({
    title: '确认修改密码',
    content,
    confirmText: '确认修改',
    success: async (res) => {
      if (!res.confirm) return
      const payload = {}
      if (scorerPassword) payload.password = scorerPassword
      if (adminPassword) payload.adminPassword = adminPassword
      pwdSubmitting.value = true
      try {
        await request('/api/v1/tournaments/' + tournamentId.value + '/referee-password', {
          method: 'POST',
          data: payload,
        })
        uni.showToast({ title: '密码已更新', icon: 'success' })
        showRefereePwdForm.value = false
        newScorerPassword.value = ''
        newAdminPassword.value = ''
        await loadReferees()
      } catch (_) {
        // request 已 toast 后端返回的 message
      } finally {
        pwdSubmitting.value = false
      }
    },
  })
}

async function archiveTournament() {
  if (!canArchive.value) return
  uni.showModal({
    title: '归档比赛',
    content: '归档后，这场比赛将从大厅、我的比赛和收藏列表隐藏，只能在已归档比赛中查看。',
    confirmText: '归档',
    success: async (res) => {
      if (!res.confirm) return
      await runPageAction(async () => {
        try {
          await request('/api/v1/tournaments/' + tournamentId.value + '/archive', { method: 'PUT' })
          uni.showToast({ title: '已归档', icon: 'success' })
          await fetchDetail()
        } catch (_) {
          // request handles toast
        }
      })
    },
  })
}

const DIVISION_STATUS_TEXT = { 0: '未开始', 1: '进行中', 2: '已结束' }

function divisionStatusText(status) {
  return DIVISION_STATUS_TEXT[Number(status)] || '未开始'
}

function divisionTypeText(type) {
  return Number(type) === 0 ? '淘汰赛' : Number(type) === 1 ? '小组赛+淘汰赛' : '循环赛'
}

function formatDivisionType(div) {
  const type = Number(div?.tournamentType || 0)
  const unit = isTeamTournament.value ? '队' : '人'
  if (type === 1) {
    const slots = div?.knockoutSlots ? `${div.knockoutSlots}强` : ''
    const qualifiers = div?.qualifiersPerGroup ? `每组出线${div.qualifiersPerGroup}${unit}` : ''
    const thirdPlace = div?.thirdPlaceEnabled ? '含季军赛' : ''
    return ['小组赛+淘汰赛', slots, qualifiers, thirdPlace].filter(Boolean).join(' · ')
  }
  if (type === 2) {
    const rounds = Number(div?.roundRobinRounds || 1) === 2 ? '双循环' : '单循环'
    return `循环赛 · ${rounds}`
  }
  const thirdPlace = div?.thirdPlaceEnabled ? '含季军赛' : ''
  return ['淘汰赛', thirdPlace].filter(Boolean).join(' · ')
}

function formatDivisionRule(div) {
  const bestOf = Number(div?.bestOf || 3)
  if (isVolleyball.value) {
    const matchText = bestOf === 5 ? '五局三胜' : '三局两胜'
    const regularPts = div?.pointsToWin || 25
    const decidingPts = div?.decidingPointsToWin || 15
    const deuceText = div?.enableDeuce === false ? '无追分' : '领先2分'
    return `${matchText} · 常规局${regularPts}分 · 决胜局${decidingPts}分 · ${deuceText}`
  }
  if (isRelayTournament.value) {
    return `人员流转追分赛 · 分段基准${div?.pointsToWin || 10}分`
  }
  const matchText = bestOf === 5 ? '五局三胜' : bestOf === 1 ? '一局定胜负' : '三局两胜'
  const pointsText = `${div?.pointsToWin || 21}分`
  const deuceText = div?.enableDeuce ? `${div?.capPoint || 30}分封顶` : '无加分'
  return `${matchText} · ${pointsText} · ${deuceText}`
}

function goDivision(div) {
  if (!detail.value?.id || !div?.divisionId) return
  uni.navigateTo({
    url: buildTournamentScheduleUrl(Number(div.tournamentType || 0), detail.value.id, div.divisionId),
  })
}

async function goJudge() {
  await runPageAction(async () => {
    navigateToTournament()
  })
}

onLoad((options) => {
  const validId = value => typeof value === 'string' && /^[a-zA-Z0-9_-]{1,64}$/.test(value)
  if (!validId(options?.id) || (options.divisionId != null && !validId(options.divisionId))) {
    linkNotice.value = '赛事链接无效，请重新扫码'
    return
  }
  tournamentId.value = options.id
  requestedDivision.value = options.divisionId || ''
})

let detailFetching = false
async function refreshDetail() {
  if (!tournamentId.value) return false
  if (detailFetching) return false
  detailFetching = true
  try {
    await fetchDetail()
    return true
  } catch (_) {
    // 失败提示由 request 层统一 toast，这里只兜住 rejection
    return false
  } finally {
    detailFetching = false
  }
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

let prompted = false
onShow(async () => {
  // #ifdef H5
  // 登录页只返回已有页面栈，不接受 URL 传入的回跳地址。
  if (requestedDivision.value && !prompted) {
    prompted = true
    try { await ensureAuth() } catch {
      linkNotice.value = '请先登录后查看目标组别'
      return
    }
  }
  // #endif
  if (!await refreshDetail() && tournamentId.value && !detail.value && !detailFetching) {
    linkNotice.value = '赛事不存在或暂时无法加载，请核对链接后重试'
  }
})

onPullDownRefresh(async () => {
  try {
    const [ok] = await Promise.all([refreshDetail(), sleep(500)])
    if (ok) uni.showToast({ title: '已刷新', icon: 'none' })
  } finally {
    uni.stopPullDownRefresh()
  }
})
</script>

<style scoped>
.division-card.target-division { outline: 2px solid #00694f; }
.page {
  min-height: 100vh;
  padding: 0 24rpx 40rpx;
  box-sizing: border-box;
  background: linear-gradient(180deg, #13202d 0%, #0f1822 100%);
}

.header {
  display: flex;
  align-items: center;
  gap: 18rpx;
  margin-bottom: 24rpx;
}

.back-btn {
  color: #ffb347;
  font-size: 26rpx;
}

.title {
  color: #ffffff;
  font-size: 34rpx;
  font-weight: 700;
}

.detail-card {
  padding: 28rpx;
  border-radius: 24rpx;
  background: rgba(255, 255, 255, 0.06);
}

.name {
  display: block;
  color: #ffffff;
  font-size: 38rpx;
  font-weight: 800;
}

.line {
  display: block;
  margin-top: 14rpx;
  color: rgba(255, 255, 255, 0.65);
  font-size: 26rpx;
  line-height: 1.6;
}

.archive-badge {
  display: inline-flex;
  margin-top: 18rpx;
  padding: 10rpx 18rpx;
  border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.08);
  color: rgba(255, 255, 255, 0.72);
  font-size: 22rpx;
}

.actions {
  display: flex;
  gap: 16rpx;
  margin-top: 30rpx;
}

.secondary-btn,
.primary-btn,
.judge-btn {
  border: none;
  border-radius: 18rpx;
}

.secondary-btn::after,
.primary-btn::after,
.judge-btn::after {
  border: none;
}

.secondary-btn,
.primary-btn {
  flex: 1;
  height: 84rpx;
  line-height: 84rpx;
  font-size: 28rpx;
}

.secondary-btn {
  background: rgba(255, 255, 255, 0.08);
  color: #ffffff;
}

.primary-btn,
.judge-btn {
  background: #ff8c00;
  color: #13202d;
  font-weight: 700;
}

.judge-btn {
  margin-top: 20rpx;
  height: 84rpx;
  line-height: 84rpx;
  font-size: 28rpx;
}

.division-list {
  margin-top: 24rpx;
  display: flex;
  flex-direction: column;
  gap: 16rpx;
}

.division-card {
  padding: 24rpx 28rpx;
  border-radius: 18rpx;
  background: rgba(255, 255, 255, 0.05);
  border: 1rpx solid rgba(255, 255, 255, 0.1);
  transition: background 0.15s ease;
}

.division-card:active {
  background: rgba(255, 255, 255, 0.08);
}

.division-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16rpx;
  margin-bottom: 14rpx;
}

.division-name {
  flex: 1;
  min-width: 0;
  color: #ffffff;
  font-size: 30rpx;
  font-weight: 700;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.division-card-header-right {
  display: flex;
  align-items: center;
  gap: 10rpx;
  flex-shrink: 0;
}

.division-status-badge {
  padding: 4rpx 14rpx;
  border-radius: 8rpx;
  font-size: 22rpx;
  line-height: 1.3;
}

.status-0 {
  background: rgba(255, 255, 255, 0.08);
  color: rgba(255, 255, 255, 0.6);
}

.status-1 {
  background: rgba(255, 140, 0, 0.18);
  color: #ff9d2e;
}

.status-2 {
  background: rgba(46, 204, 113, 0.18);
  color: #2ecc71;
}

.division-arrow {
  color: rgba(255, 255, 255, 0.4);
  font-size: 32rpx;
  line-height: 1;
}

.division-details {
  display: flex;
  flex-direction: column;
  gap: 8rpx;
}

.division-detail-row {
  display: flex;
  align-items: baseline;
  font-size: 25rpx;
  line-height: 1.5;
}

.division-label {
  color: rgba(255, 255, 255, 0.45);
  flex-shrink: 0;
}

.division-value {
  color: rgba(255, 255, 255, 0.85);
  word-break: break-all;
}

.division-meta-row {
  display: flex;
  align-items: center;
  margin-top: 6rpx;
  padding-top: 10rpx;
  border-top: 1rpx dashed rgba(255, 255, 255, 0.08);
  font-size: 23rpx;
}

.division-participants {
  color: rgba(255, 255, 255, 0.48);
}

.referee-btn {
  margin-top: 20rpx;
  height: 84rpx;
  line-height: 84rpx;
  border: 1rpx solid rgba(255, 140, 0, 0.5);
  border-radius: 18rpx;
  background: rgba(255, 140, 0, 0.1);
  color: #ffb347;
  font-size: 28rpx;
}

.referee-btn::after,
.archive-action::after {
  border: none;
}

.archive-action {
  margin-top: 30rpx;
  width: 220rpx;
  height: 60rpx;
  line-height: 60rpx;
  border: 1rpx solid rgba(255, 255, 255, 0.16);
  border-radius: 999rpx;
  background: rgba(255, 255, 255, 0.04);
  color: rgba(255, 255, 255, 0.58);
  font-size: 24rpx;
}

.referee-badge {
  margin-top: 20rpx;
  padding: 18rpx 22rpx;
  border-radius: 16rpx;
  background: rgba(0, 200, 100, 0.12);
  border: 1rpx solid rgba(0, 200, 100, 0.3);
}

.referee-badge text {
  color: #4cd964;
  font-size: 26rpx;
}

.referee-badge.admin-badge {
  background: rgba(255, 140, 0, 0.14);
  border: 1rpx solid rgba(255, 140, 0, 0.38);
}

.referee-badge.admin-badge text {
  color: #ff9800;
}

.referee-badge.scorer-badge {
  cursor: pointer;
}

.referee-mask {
  position: fixed;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(0, 0, 0, 0.6);
  z-index: 30;
}

.referee-panel {
  width: 560rpx;
  padding: 36rpx;
  border-radius: 24rpx;
  background: #23384d;
  border: 1rpx solid rgba(255, 140, 0, 0.25);
}

.referee-panel-title {
  display: block;
  color: #ffffff;
  font-size: 32rpx;
  font-weight: 700;
  text-align: center;
}

.referee-panel-desc {
  display: block;
  margin-top: 14rpx;
  color: rgba(255, 255, 255, 0.6);
  font-size: 24rpx;
  text-align: center;
}

.referee-input {
  margin-top: 24rpx;
  height: 84rpx;
  text-align: center;
  font-size: 36rpx;
  letter-spacing: 12rpx;
}

.referee-panel-btns {
  display: flex;
  gap: 16rpx;
  margin-top: 28rpx;
}

.referee-panel-btns .secondary-btn,
.referee-panel-btns .primary-btn {
  flex: 1;
  height: 80rpx;
  line-height: 80rpx;
}

.manage-panel {
  width: 640rpx;
  max-width: calc(100vw - 48rpx);
  box-sizing: border-box;
}

.referee-manage-list {
  height: 480rpx;
  margin-top: 22rpx;
}

.referee-manage-state {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 100%;
}

.referee-manage-state-text {
  color: rgba(255, 255, 255, 0.55);
  font-size: 26rpx;
}

.referee-row {
  display: flex;
  align-items: center;
  gap: 18rpx;
  padding: 18rpx 0;
  border-bottom: 1rpx solid rgba(255, 255, 255, 0.08);
}

.referee-row:last-child {
  border-bottom: none;
}

.referee-avatar {
  width: 72rpx;
  height: 72rpx;
  border-radius: 50%;
  flex-shrink: 0;
  background: rgba(255, 255, 255, 0.1);
}

.referee-avatar-fallback {
  display: flex;
  align-items: center;
  justify-content: center;
}

.referee-avatar-text {
  color: #ffb347;
  font-size: 30rpx;
  font-weight: 700;
}

.referee-main {
  flex: 1;
  min-width: 0;
}

.referee-name-row {
  display: flex;
  align-items: center;
  gap: 10rpx;
  min-width: 0;
}

.referee-name {
  max-width: 280rpx;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: #ffffff;
  font-size: 28rpx;
  font-weight: 700;
}

.referee-role-tag {
  flex-shrink: 0;
  padding: 2rpx 12rpx;
  border-radius: 8rpx;
  font-size: 20rpx;
  line-height: 1.5;
}

.role-admin {
  background: rgba(255, 140, 0, 0.18);
  color: #ff9d2e;
}

.role-scorer {
  background: rgba(76, 217, 100, 0.16);
  color: #4cd964;
}

.referee-granted-at {
  display: block;
  margin-top: 6rpx;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: rgba(255, 255, 255, 0.45);
  font-size: 22rpx;
}

.referee-remove-btn {
  flex-shrink: 0;
  padding: 8rpx 20rpx;
  border-radius: 999rpx;
  border: 1rpx solid rgba(255, 92, 92, 0.5);
  color: #ff6b6b;
  font-size: 22rpx;
}

.referee-remove-btn.is-disabled {
  opacity: 0.5;
}

.referee-pwd-input {
  letter-spacing: 2rpx;
}

.referee-pwd-input + .referee-pwd-input {
  margin-top: 18rpx;
}
</style>
