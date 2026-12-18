<template>
  <div v-if="visible" class="match-drawer-overlay" @click.self="closeDrawer">
    <div class="match-drawer-panel" role="dialog" aria-modal="true">
      <!-- 头部 -->
      <div class="drawer-header">
        <div class="drawer-title-group">
          <span class="drawer-eyebrow">{{ record?.tournamentName || tournamentName || '赛事战报' }}</span>
          <h2 class="drawer-title">{{ matchStageTitle }}</h2>
        </div>
        <div class="drawer-actions">
          <button class="ghost-action small icon-only" type="button" title="关闭 (Esc)" @click="closeDrawer">
            &times;
          </button>
        </div>
      </div>

      <!-- 加载状态 -->
      <div v-if="loading" class="drawer-state-layer">
        <p class="muted">战报数据加载中…</p>
      </div>

      <!-- 错误状态 -->
      <div v-else-if="error" class="drawer-state-layer">
        <p class="error-text">{{ error }}</p>
        <button class="secondary-action small" type="button" @click="fetchRecord">重新加载</button>
      </div>

      <!-- 内容主体 -->
      <div v-else-if="record" class="drawer-body">
        <!-- 战报封顶总分卡片 -->
        <div class="match-hero-card">
          <div
            class="hero-side left"
            :class="{ 'is-winner': record.winnerSide === 'left' }"
          >
            <div class="hero-name-wrap">
              <span class="hero-label">左侧单位</span>
              <strong class="hero-name">{{ leftParticipantName }}</strong>
            </div>
            <span v-if="record.winnerSide === 'left'" class="hero-winner-tag">获胜方 🏆</span>
          </div>

          <div class="hero-score-center">
            <span class="hero-score-label">总比分</span>
            <div class="hero-score-numbers">
              <span class="score-num left">{{ record.leftGameWins ?? 0 }}</span>
              <span class="score-colon">:</span>
              <span class="score-num right">{{ record.rightGameWins ?? 0 }}</span>
            </div>
            <span v-if="record.scoreDisplay" class="hero-score-sub">
              {{ record.scoreDisplay }}
            </span>
          </div>

          <div
            class="hero-side right"
            :class="{ 'is-winner': record.winnerSide === 'right' }"
          >
            <div class="hero-name-wrap">
              <span class="hero-label">右侧单位</span>
              <strong class="hero-name">{{ rightParticipantName }}</strong>
            </div>
            <span v-if="record.winnerSide === 'right'" class="hero-winner-tag">获胜方 🏆</span>
          </div>
        </div>

        <!-- 团体赛子项（父场：逐项状态 + 极端情况修补入口） -->
        <section v-if="isTeamMatchParent && lineupItems.length" class="drawer-section">
          <h3 class="section-title">团体赛子项</h3>
          <p class="team-items-hint" :class="{ 'is-state-alert': teamItemsState === 'B' || teamItemsState === 'D' }">{{ teamItemsHint }}</p>
          <div class="team-items-list">
            <div
              v-for="item in lineupItems"
              :key="item.itemCode || item.id"
              class="team-item-row"
              :class="{ 'is-void': item.winnerSide === 'void' }"
            >
              <div class="team-item-info">
                <span class="team-item-name">{{ item.itemName || item.name || item.itemCode }}</span>
                <span class="team-item-score">{{ item.childScoreDisplay || '—' }}</span>
              </div>
              <div class="team-item-side">
                <span v-if="item.winnerSide === 'void'" class="danger-tag">双方退赛</span>
                <span v-else class="team-item-status">{{ itemStatusText(item) }}</span>
                <button
                  v-if="isItemVoidable(item)"
                  class="secondary-action small"
                  type="button"
                  @click="openVoidDialog(item)"
                >
                  标记双方退赛
                </button>
              </div>
            </div>
          </div>
          <div v-if="showStateActions" class="team-state-actions">
            <button
              v-if="teamItemsState === 'B'"
              class="secondary-action accent-action"
              type="button"
              @click="openDecideDialog"
            >
              指定父场胜方
            </button>
            <button
              v-if="showStateActions"
              class="secondary-action danger-action"
              type="button"
              @click="openRestartDialog"
            >
              重开父场
            </button>
          </div>
        </section>

        <!-- 局分明细 -->
        <section class="drawer-section">
          <h3 class="section-title">局分明细</h3>
          <div v-if="gameScores.length" class="game-scores-list">
            <div
              v-for="game in gameScores"
              :key="game.gameNo"
              class="game-score-item"
              :class="{
                'left-win': game.winnerSide === 'left',
                'right-win': game.winnerSide === 'right',
              }"
            >
              <span class="game-index">第 {{ game.gameNo }} 局</span>
              <div class="game-score-row">
                <span class="side-score left" :class="{ win: game.winnerSide === 'left' }">
                  {{ game.leftScore ?? '-' }}
                </span>
                <span class="score-sep">-</span>
                <span class="side-score right" :class="{ win: game.winnerSide === 'right' }">
                  {{ game.rightScore ?? '-' }}
                </span>
              </div>
              <span class="game-winner-hint">
                {{ gameWinnerName(game) }}
              </span>
            </div>
          </div>
          <p v-else class="empty-state compact">暂无各局详细比分</p>
        </section>

        <!-- 阵容名单 / 队伍名单 -->
        <section v-if="hasMembers" class="drawer-section">
          <h3 class="section-title">参赛名单</h3>
          <div class="roster-grid">
            <div class="roster-column">
              <h4>{{ leftParticipantName }}</h4>
              <ul v-if="leftMembers.length" class="member-list">
                <li v-for="m in leftMembers" :key="m.id || m.name" class="member-item">
                  <span v-if="m.jerseyNumber != null" class="jersey-num">#{{ m.jerseyNumber }}</span>
                  <span class="member-name">{{ m.name }}</span>
                  <span v-if="m.captain" class="role-pill">队长</span>
                  <span v-if="m.libero" class="role-pill libero">自由人</span>
                </li>
              </ul>
              <p v-else class="muted small">未登记单独名单</p>
            </div>

            <div class="roster-column">
              <h4>{{ rightParticipantName }}</h4>
              <ul v-if="rightMembers.length" class="member-list">
                <li v-for="m in rightMembers" :key="m.id || m.name" class="member-item">
                  <span v-if="m.jerseyNumber != null" class="jersey-num">#{{ m.jerseyNumber }}</span>
                  <span class="member-name">{{ m.name }}</span>
                  <span v-if="m.captain" class="role-pill">队长</span>
                  <span v-if="m.libero" class="role-pill libero">自由人</span>
                </li>
              </ul>
              <p v-else class="muted small">未登记单独名单</p>
            </div>
          </div>
        </section>

        <!-- 比赛基本信息 -->
        <section class="drawer-section">
          <h3 class="section-title">赛制与基本信息</h3>
          <dl class="meta-dl">
            <div class="meta-item">
              <dt>赛制局数</dt>
              <dd>{{ record.bestOf ? `${record.bestOf} 局 ${record.gamesToWin} 胜` : '常规赛制' }}</dd>
            </div>
            <div class="meta-item">
              <dt>获胜局分</dt>
              <dd>{{ record.pointsToWin ? `${record.pointsToWin} 分` : '-' }}</dd>
            </div>
            <div v-if="record.capPoint" class="meta-item">
              <dt>封顶分</dt>
              <dd>{{ record.capPoint }} 分</dd>
            </div>
            <div v-if="record.location" class="meta-item">
              <dt>场地 / 地点</dt>
              <dd>{{ record.location }}</dd>
            </div>
            <div v-if="record.divisionName" class="meta-item">
              <dt>所属组别</dt>
              <dd>{{ record.divisionName }}</dd>
            </div>
            <div class="meta-item">
              <dt>比赛状态</dt>
              <dd>
                <span v-if="Number(record.status) === 2" class="badge-finished">已完赛</span>
                <span v-else class="muted small">{{ Number(record.status) === 1 ? '进行中' : '未开赛' }}</span>
                <span v-if="record.retiredSide" class="danger-tag">中途退赛</span>
              </dd>
            </div>
          </dl>
        </section>

        <!-- 战报签名与封存状态 -->
        <section v-if="reportMeta" class="drawer-section">
          <h3 class="section-title">执裁记录</h3>
          <dl class="meta-dl">
            <div v-if="reportMeta.refereeName" class="meta-item">
              <dt>主裁</dt>
              <dd>{{ reportMeta.refereeName }}</dd>
            </div>
            <div v-if="reportMeta.matchDate" class="meta-item">
              <dt>执裁日期</dt>
              <dd>{{ reportMeta.matchDate }}</dd>
            </div>
            <div v-if="reportMeta.notes" class="meta-item full-width">
              <dt>战报备注</dt>
              <dd>{{ reportMeta.notes }}</dd>
            </div>
          </dl>
        </section>
      </div>

      <!-- 标记双方退赛弹窗 -->
      <div v-if="voidDialog.visible" class="modal-overlay team-modal-overlay" @click.self="closeVoidDialog">
        <section class="message-modal" role="dialog" aria-modal="true">
          <h2>标记双方退赛</h2>
          <p class="team-void-warning">
            该操作不可逆：该项不计分，父场将按剩余子项自动结算；若因此打平，需要您指定父场胜方。标错只能通过『重开父场』整体重来。
          </p>
          <p class="muted">子项：{{ voidDialog.item ? (voidDialog.item.itemName || voidDialog.item.name || voidDialog.item.itemCode) : '' }}</p>
          <label class="team-dialog-field">
            <span>退赛原因（必填，≤200 字）</span>
            <textarea
              v-model="voidDialog.reason"
              rows="3"
              maxlength="200"
              placeholder="如：双方队伍均无法继续比赛"
            />
          </label>
          <p v-if="voidDialog.error" class="modal-error-text">{{ voidDialog.error }}</p>
          <div class="message-modal-actions">
            <button class="ghost-action" type="button" :disabled="voidDialog.loading" @click="closeVoidDialog">取消</button>
            <button
              class="secondary-action danger-action"
              type="button"
              :disabled="voidDialog.loading || !voidDialog.reason.trim()"
              @click="confirmVoidItem"
            >
              {{ voidDialog.loading ? '提交中…' : '确认双方退赛' }}
            </button>
          </div>
        </section>
      </div>

      <!-- 重开父场确认弹窗（危险操作：手动输入「重开」确认） -->
      <div v-if="restartDialog.visible" class="modal-overlay team-modal-overlay" @click.self="closeRestartDialog">
        <section class="message-modal" role="dialog" aria-modal="true">
          <h2>重开父场</h2>
          <p class="team-void-warning">
            重开会把本场整体重置为未开始：清空父场比分与全部子项结果，各子场比分、事件、阵容配置一并删除并回到未开始，需逐项重新比赛。若本场处于淘汰赛且胜负已晋级，后续场次的晋级者也会被清空并连锁重置。已完赛场次仅创建者或赛务管理员可重开；已封存战报、他方正执裁（含下游场次）、轮空场等会被后端拒绝并提示原因。
          </p>
          <label class="team-dialog-field">
            <span>确认操作：请手动输入「重开」两个字</span>
            <input
              v-model="restartDialog.confirmText"
              type="text"
              placeholder="输入：重开"
            />
          </label>
          <p v-if="restartDialog.error" class="modal-error-text">{{ restartDialog.error }}</p>
          <div class="message-modal-actions">
            <button class="ghost-action" type="button" :disabled="restartDialog.loading" @click="closeRestartDialog">取消</button>
            <button
              class="secondary-action danger-action"
              type="button"
              :disabled="restartDialog.loading || restartDialog.confirmText.trim() !== '重开'"
              @click="confirmRestartParent"
            >
              {{ restartDialog.loading ? '提交中…' : '确认重开' }}
            </button>
          </div>
        </section>
      </div>

      <!-- 父场打平指定胜方弹窗 -->
      <div v-if="decideDialog.visible" class="modal-overlay team-modal-overlay" @click.self="closeDecideDialog">
        <section class="message-modal decision-modal" role="dialog" aria-modal="true" aria-labelledby="decision-title">
          <h2 id="decision-title">父场打平，请指定胜方</h2>
          <TeamDecisionStats
            v-if="teamItemsState === 'B'"
            :items="lineupItems"
            :left-name="leftParticipantName"
            :right-name="rightParticipantName"
          />
          <p v-else role="alert">未能核实子项结果，请关闭弹窗后重新加载战报。</p>
          <div class="side-choice-row" role="group" aria-label="选择父场胜方">
            <button
              type="button"
              class="ghost-action side-choice-btn"
              :class="{ active: decideDialog.winnerSide === 'left' }"
              :aria-pressed="decideDialog.winnerSide === 'left'"
              :disabled="decideDialog.loading"
              @click="decideDialog.winnerSide = 'left'"
            >
              {{ leftParticipantName }} 胜
            </button>
            <button
              type="button"
              class="ghost-action side-choice-btn"
              :class="{ active: decideDialog.winnerSide === 'right' }"
              :aria-pressed="decideDialog.winnerSide === 'right'"
              :disabled="decideDialog.loading"
              @click="decideDialog.winnerSide = 'right'"
            >
              {{ rightParticipantName }} 胜
            </button>
          </div>
          <label class="team-dialog-field">
            <span>判定原因（必填，≤200 字）</span>
            <textarea
              v-model="decideDialog.reason"
              rows="2"
              maxlength="200"
              :disabled="decideDialog.loading"
              placeholder="如：双方 2:2，按竞赛规程比较胜局数，左队获胜"
            />
          </label>
          <p v-if="decideDialog.error" class="modal-error-text">{{ decideDialog.error }}</p>
          <div class="message-modal-actions">
            <button class="ghost-action" type="button" :disabled="decideDialog.loading" @click="closeDecideDialog">取消</button>
            <button
              class="primary-action"
              type="button"
              :disabled="teamItemsState !== 'B' || decideDialog.loading || !decideDialog.winnerSide || !decideDialog.reason.trim()"
              @click="confirmDecideWinner"
            >
              {{ decideDialog.loading ? '提交中…' : '确认判定' }}
            </button>
          </div>
        </section>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import TeamDecisionStats from './TeamDecisionStats.vue'
import {
  acquireMatchLock,
  decideTeamMatchWinner,
  fetchMatchRecord,
  fetchTeamLineup,
  releaseMatchLock,
  restartMatch,
  voidTeamItemByCode,
} from '../../services/api'

const props = defineProps({
  visible: { type: Boolean, default: false },
  matchId: { type: String, default: '' },
  tournamentName: { type: String, default: '' },
  /** 赛事每参赛方形式：1 = 团体赛（其余为个人赛） */
  participantType: { type: [Number, String], default: 0 },
  /** 团体赛模板：1 = 苏迪曼杯 5 项、3 = 自定义（2 = 接力赛无子项修补） */
  teamMatchTemplate: { type: [Number, String], default: 0 },
})

const emit = defineEmits(['update:visible', 'refresh'])

const loading = ref(false)
const error = ref('')
const record = ref(null)

const matchStageTitle = computed(() => {
  if (!record.value) return '比赛战报'
  if (Number(record.value.matchRole) === 1) return '季军赛战报'
  if (record.value.roundNum) return `第 ${record.value.roundNum} 轮战报`
  return '比赛战报'
})

const leftParticipantName = computed(() => {
  return record.value?.left?.name || '左侧选手/队伍'
})

const rightParticipantName = computed(() => {
  return record.value?.right?.name || '右侧选手/队伍'
})

const gameScores = computed(() => {
  return Array.isArray(record.value?.gameScores) ? record.value.gameScores : []
})

const leftMembers = computed(() => {
  return (
    record.value?.rosterSnapshot?.leftMembers ||
    record.value?.left?.members ||
    []
  )
})

const rightMembers = computed(() => {
  return (
    record.value?.rosterSnapshot?.rightMembers ||
    record.value?.right?.members ||
    []
  )
})

const hasMembers = computed(() => {
  return leftMembers.value.length > 0 || rightMembers.value.length > 0
})

const reportMeta = computed(() => {
  return record.value?.reportMeta || null
})

// —— 团体赛父场：子项列表 + 双方退赛/打平判定 ——
const lineup = ref(null)

// 识别口径（数据驱动优先）：调用方 props（participantType=1 且 teamMatchTemplate∈{1,3}）优先；
// props 缺失时退回 /team-lineup 返回的 teamMatchTemplate 自行判断（接力=2 不提供子项修补）
const isTeamMatchParent = computed(() => {
  if (Number(props.participantType) === 1 && [1, 3].includes(Number(props.teamMatchTemplate))) return true
  const lineupTemplate = Number(lineup.value?.teamMatchTemplate)
  return lineupTemplate === 1 || lineupTemplate === 3
})

const lineupItems = computed(() => {
  return Array.isArray(lineup.value?.items) ? lineup.value.items : []
})

/** 父场是否已完赛（2 正常结束 / 3 判定结束） */
const parentFinished = computed(() => {
  const status = Number(record.value?.status)
  return status === 2 || status === 3
})

/** 双方胜项数（winnerSide left/right 计胜，void 计已处理不计胜） */
const teamItemWins = computed(() => {
  let leftWins = 0
  let rightWins = 0
  for (const item of lineupItems.value) {
    if (item.winnerSide === 'left') leftWins += 1
    else if (item.winnerSide === 'right') rightWins += 1
  }
  return { leftWins, rightWins }
})

/** 全部子项已处理：winnerSide 已定为 left/right/void */
const allItemsSettled = computed(() => {
  return lineupItems.value.length > 0
    && lineupItems.value.every((item) => ['left', 'right', 'void'].includes(item.winnerSide))
})

const actionableItemCount = computed(() => lineupItems.value.filter((item) => isItemVoidable(item)).length)

/**
 * 子项区状态：A 父场未完赛且有可操作子项 / B 未完赛且全部子项已处理但打平 /
 * C 未完赛且全部子项已处理且分出胜负（状态不一致兑底）/ D 父场已完赛；null = 其余沿用通用文案
 */
const teamItemsState = computed(() => {
  if (!lineupItems.value.length) return null
  if (parentFinished.value) return 'D'
  // 已打平的父场即使包含单方弃权子项，关闭弹窗后也应能重新指定胜方。
  if (allItemsSettled.value && teamItemWins.value.leftWins === teamItemWins.value.rightWins) return 'B'
  if (actionableItemCount.value > 0) return 'A'
  if (allItemsSettled.value) return 'C'
  return null
})

const showStateActions = computed(() => ['B', 'C', 'D'].includes(teamItemsState.value))

const teamItemsHint = computed(() => {
  const wins = teamItemWins.value
  switch (teamItemsState.value) {
    case 'B':
      return `子项已全部处理，双方胜项数打平（${wins.leftWins}:${wins.rightWins}），父场无法自动结算，请指定胜方`
    case 'C':
      return '子项已全部处理，父场应已结算；若仍显示进行中请刷新或联系开发者'
    case 'D':
      return `父场已结算（比分 ${Number(record.value?.leftGameWins ?? 0)}:${Number(record.value?.rightGameWins ?? 0)}），子项不可再作废。如需修正，先重开父场——会清空本场全部子项结果并重新开始`
    default:
      return '子项出现双方弃权等极端情况时，在此标记作废；父场将按剩余子项自动结算'
  }
})

const voidDialog = reactive({ visible: false, item: null, reason: '', error: '', loading: false })
const decideDialog = reactive({ visible: false, winnerSide: '', reason: '', error: '', loading: false })

function itemStatusText(item) {
  if (item.winnerSide === 'void') return '双方退赛'
  const status = Number(item.status ?? 0)
  if (status === 2) {
    if (item.winnerSide === 'left') return '左胜'
    if (item.winnerSide === 'right') return '右胜'
    return '已完赛'
  }
  if (status === 1) return '进行中'
  return '未开始'
}

/**
 * 可标记双方退赛（子项级，不再要求子场已存在）：
 * 已作废 → 不可；正常完赛（有胜方且子场有真实局分：任一局胜数 > 0 或比分不含「弃权」）→ 不可；
 * 其余（未开始/进行中/单方弃权完赛）→ 可，由后端在子场缺失时创建作废态子场。
 */
function isItemVoidable(item) {
  if (item.winnerSide === 'void') return false
  const status = Number(item.status ?? 0)
  if (status !== 2) return true
  if (item.winnerSide !== 'left' && item.winnerSide !== 'right') return true
  const leftWins = Number(item.childLeftGameWins ?? 0)
  const rightWins = Number(item.childRightGameWins ?? 0)
  const display = String(item.childScoreDisplay ?? '')
  const hasRealScore = leftWins > 0 || rightWins > 0 || !display.includes('弃权')
  return !hasRealScore
}

async function fetchLineup() {
  if (!props.matchId) return
  try {
    lineup.value = await fetchTeamLineup(props.matchId)
  } catch (_) {
    // 非父场/无权限等场景静默降级：抽屉仍展示普通战报
    lineup.value = null
  }
}

function openVoidDialog(item) {
  voidDialog.visible = true
  voidDialog.item = item
  voidDialog.reason = ''
  voidDialog.error = ''
  voidDialog.loading = false
}

function closeVoidDialog() {
  if (voidDialog.loading) return
  voidDialog.visible = false
  voidDialog.error = ''
}

async function confirmVoidItem() {
  const item = voidDialog.item
  if (!item?.itemCode || !record.value?.matchId || voidDialog.loading) return
  const reason = voidDialog.reason.trim()
  if (!reason) {
    voidDialog.error = '请填写原因'
    return
  }
  if (reason.length > 200) {
    voidDialog.error = '原因不能超过 200 字'
    return
  }
  voidDialog.loading = true
  voidDialog.error = ''
  try {
    const matchId = record.value.matchId
    const res = await voidTeamItemByCode(matchId, item.itemCode, reason)
    if (!props.visible || props.matchId !== matchId) return
    voidDialog.visible = false
    await refreshAfterTeamRepair()
    if (res?.tie && props.visible && props.matchId === matchId) openDecideDialog()
  } catch (err) {
    voidDialog.error = err?.message || '操作失败'
  } finally {
    voidDialog.loading = false
  }
}

function closeDecideDialog() {
  if (decideDialog.loading) return
  decideDialog.visible = false
  decideDialog.error = ''
}

/** 作废后打平与从战报重新打开共用同一套统计和判定流程。 */
function openDecideDialog() {
  decideDialog.visible = true
  decideDialog.winnerSide = ''
  decideDialog.reason = ''
  decideDialog.error = ''
  decideDialog.loading = false
}

const restartDialog = reactive({ visible: false, confirmText: '', error: '', loading: false })

function openRestartDialog() {
  restartDialog.visible = true
  restartDialog.confirmText = ''
  restartDialog.error = ''
  restartDialog.loading = false
}

function closeRestartDialog() {
  if (restartDialog.loading) return
  restartDialog.visible = false
  restartDialog.error = ''
}

/** 锁 token 由前端生成（同小程序口径：优先 crypto.randomUUID，兑底随机串） */
function newLockToken() {
  try {
    if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
      return crypto.randomUUID()
    }
  } catch (_) {
    // 非 secure context 等场景降级为随机串
  }
  return `admin-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`
}

/**
 * 重开父场（按现有契约，不改后端）：① POST /lock 取执裁锁（body lockToken）→
 * ② PUT /restart 带 X-Match-Lock-Token 头 → ③ finally 释放锁（重开成功后后端已清锁字段，
 * release 令牌不匹配时静默成功，幂等）。每步失败（403/409/400）原样展示后端 message。
 */
async function confirmRestartParent() {
  if (restartDialog.loading) return
  if (restartDialog.confirmText.trim() !== '重开') {
    restartDialog.error = '请输入「重开」两个字确认'
    return
  }
  restartDialog.loading = true
  restartDialog.error = ''
  const lockToken = newLockToken()
  try {
    const lock = await acquireMatchLock(props.matchId, lockToken)
    if (!lock?.success) {
      throw new Error('当前比赛正由其他设备执裁，请稍后再试')
    }
    await restartMatch(props.matchId, lockToken)
    restartDialog.visible = false
    await refreshAfterTeamRepair()
  } catch (err) {
    restartDialog.error = err?.message || '操作失败'
  } finally {
    try {
      await releaseMatchLock(props.matchId, lockToken)
    } catch (_) {
      // 释放失败不阻塞提示：锁 75s 自动过期
    }
    restartDialog.loading = false
  }
}

async function confirmDecideWinner() {
  if (!props.matchId || teamItemsState.value !== 'B' || decideDialog.loading) return
  const winnerSide = decideDialog.winnerSide
  const reason = decideDialog.reason.trim()
  if (!winnerSide) {
    decideDialog.error = '请选择父场胜方'
    return
  }
  if (!reason) {
    decideDialog.error = '请填写原因'
    return
  }
  if (reason.length > 200) {
    decideDialog.error = '原因不能超过 200 字'
    return
  }
  decideDialog.loading = true
  decideDialog.error = ''
  try {
    await decideTeamMatchWinner(props.matchId, winnerSide, reason)
    decideDialog.visible = false
    await refreshAfterTeamRepair()
  } catch (err) {
    decideDialog.error = err?.message || '操作失败'
  } finally {
    decideDialog.loading = false
  }
}

/** 修补成功后：静默刷新抽屉战报与子项，并通知父页面刷新赛程列表 */
async function refreshAfterTeamRepair() {
  try {
    record.value = await fetchMatchRecord(props.matchId)
  } catch (_) {
    // 保留旧战报数据
  }
  await fetchLineup()
  emit('refresh')
}

function gameWinnerName(game) {
  if (game.winnerSide === 'left') return `${leftParticipantName.value} 胜`
  if (game.winnerSide === 'right') return `${rightParticipantName.value} 胜`
  return ''
}

async function fetchRecord() {
  if (!props.matchId) return
  loading.value = true
  error.value = ''
  try {
    const data = await fetchMatchRecord(props.matchId)
    record.value = data
    // 数据驱动：无论调用方是否传团体赛 props，都探测 team-lineup；
    // 非团体赛父场后端报错，fetchLineup 内部已静默降级为普通战报
    await fetchLineup()
  } catch (err) {
    error.value = err?.message || '加载战报失败'
  } finally {
    loading.value = false
  }
}

function closeDrawer() {
  emit('update:visible', false)
}

function handleKeyDown(e) {
  if (e.key === 'Escape' && props.visible) {
    if (voidDialog.visible) {
      closeVoidDialog()
      return
    }
    if (decideDialog.visible) {
      closeDecideDialog()
      return
    }
    if (restartDialog.visible) {
      closeRestartDialog()
      return
    }
    closeDrawer()
  }
}

watch(
  () => [props.visible, props.matchId],
  ([nextVisible, nextMatchId]) => {
    decideDialog.visible = false
    if (nextVisible) {
      document.body.style.overflow = 'hidden'
      if (nextMatchId) {
        fetchRecord()
      }
    } else {
      document.body.style.overflow = ''
      record.value = null
      error.value = ''
      lineup.value = null
      voidDialog.visible = false
      voidDialog.item = null
      voidDialog.error = ''
      voidDialog.loading = false
      decideDialog.error = ''
      decideDialog.loading = false
      restartDialog.visible = false
      restartDialog.confirmText = ''
      restartDialog.error = ''
      restartDialog.loading = false
    }
  },
  { immediate: true },
)

onMounted(() => {
  window.addEventListener('keydown', handleKeyDown)
})

onUnmounted(() => {
  document.body.style.overflow = ''
  window.removeEventListener('keydown', handleKeyDown)
})
</script>

<style scoped>
/* 团体赛子项列表（仅本组件使用的新增样式，沿用全局令牌） */
.team-items-hint {
  margin: -6px 0 10px;
  font-size: 12px;
  color: var(--muted);
}
.team-items-hint.is-state-alert {
  color: var(--danger);
}
.team-state-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 10px;
}
.accent-action {
  color: var(--accent);
  border-color: var(--accent);
  background: rgba(var(--accent-rgb), 0.12);
  font-weight: 600;
}
.team-dialog-field input {
  width: 100%;
  box-sizing: border-box;
  padding: 8px 10px;
  border: 1px solid var(--line);
  border-radius: 6px;
  background: var(--bg-deep);
  color: var(--text);
  font: inherit;
}
.team-items-list {
  display: grid;
  gap: 8px;
}
.team-item-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 12px;
  border: 1px solid var(--line);
  border-radius: 8px;
}
.team-item-row.is-void {
  border-color: rgba(var(--danger-rgb), 0.4);
}
.team-item-info {
  display: flex;
  align-items: baseline;
  gap: 10px;
  min-width: 0;
}
.team-item-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--heading);
}
.team-item-score {
  font-size: 12px;
  color: var(--muted);
  font-variant-numeric: tabular-nums;
}
.team-item-side {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.team-item-status {
  font-size: 12px;
  color: var(--muted);
}
/* 抽屉内嵌套弹窗：盖过抽屉面板（抽屉 overlay z-index 1000） */
.team-modal-overlay {
  z-index: 1001;
}
.team-void-warning {
  margin: 0;
  padding: 10px 12px;
  border: 1px solid rgba(var(--danger-rgb), 0.35);
  border-radius: 6px;
  font-size: 13px;
  color: var(--danger);
  background: rgba(var(--danger-rgb), 0.12);
}
.team-dialog-field {
  display: grid;
  gap: 6px;
  font-size: 13px;
  color: var(--muted);
}
.team-dialog-field textarea {
  width: 100%;
  box-sizing: border-box;
  padding: 8px 10px;
  border: 1px solid var(--line);
  border-radius: 6px;
  background: var(--bg-deep);
  color: var(--text);
  font: inherit;
  resize: vertical;
}
.decision-modal {
  width: min(520px, calc(100vw - 24px));
  max-height: calc(100dvh - 32px);
  overflow-y: auto;
  overscroll-behavior: contain;
  gap: 14px;
}
.decision-modal h2 {
  font-size: 20px;
}
.decision-modal textarea {
  min-height: 64px;
}
.side-choice-row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.side-choice-btn {
  overflow-wrap: anywhere;
  padding: 8px;
  font-size: 14px;
}
.side-choice-btn:hover {
  border-color: var(--accent);
}
.side-choice-btn.active {
  color: var(--ink);
  border-color: var(--accent);
  background: var(--accent);
}
</style>
