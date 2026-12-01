<template>
  <section class="panel">
    <div class="panel-head">
      <h2>比赛列表</h2>
      <div class="ops-action-row">
        <span class="muted">赛事 ID {{ tournamentId }}</span>
        <RouterLink class="ghost-action small" :to="`/ops/tournaments/${tournamentId}`">返回详情</RouterLink>
        <button class="ghost-action small" :disabled="loading" @click="refresh">刷新</button>
      </div>
    </div>

    <div class="toolbar ops-toolbar">
      <select v-model="statusFilter" @change="search">
        <option value="">状态：全部</option>
        <option value="0">未开赛</option>
        <option value="1">进行中</option>
        <option value="2">完赛</option>
        <option value="3">判定完赛</option>
      </select>
      <input
        v-model.trim="divisionId"
        class="ops-division-input"
        placeholder="组别 ID，回车确认"
        @keyup.enter="search"
      />
    </div>

    <p v-if="notice" class="success-text">{{ notice }}</p>
    <p v-if="error" class="error-text">{{ error }}</p>
    <p v-else-if="loading" class="muted">加载中...</p>
    <p v-else-if="!items.length" class="empty-state">暂无比赛数据</p>

    <div v-else class="table-wrap">
      <table>
        <thead>
          <tr>
            <th>ID</th>
            <th>组别</th>
            <th>阶段</th>
            <th>轮次</th>
            <th>对阵</th>
            <th>比分</th>
            <th>状态</th>
            <th>胜者</th>
            <th>下游指针</th>
            <th>执裁锁</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in items" :key="row.id">
            <td>{{ row.id }}</td>
            <td>{{ dash(row.divisionName) }}</td>
            <td>{{ stageText(row.stageType) }}</td>
            <td>{{ dash(row.round) }}</td>
            <td class="ops-vs">{{ dash(row.leftPlayerName) }} vs {{ dash(row.rightPlayerName) }}</td>
            <td>{{ dash(scoreText(row)) }}</td>
            <td>{{ matchStatusText(row.status) }}</td>
            <td>{{ dash(row.winnerId) }}</td>
            <td>
              <template v-if="row.nextMatchId || row.loserNextMatchId">
                <span>胜者 → {{ row.nextMatchId ?? '—' }}</span>
                <span>负者 → {{ row.loserNextMatchId ?? '—' }}</span>
              </template>
              <template v-else>—</template>
            </td>
            <td>
              <template v-if="row.lockedByUserId">
                <span>持锁人 {{ row.lockedByUserId }}</span>
                <button
                  class="ghost-action small"
                  :disabled="rowBusyId === row.id"
                  @click="releaseLock(row)"
                >
                  清锁
                </button>
              </template>
              <template v-else>—</template>
            </td>
            <td class="ops-actions">
              <button
                class="ghost-action small"
                :disabled="(!row.canReset && !mentionsLock(row.resetBlockReason)) || rowBusyId === row.id"
                :title="row.resetBlockReason || ''"
                @click="askReset(row)"
              >
                重置
              </button>
              <span v-if="!row.canReset && row.resetBlockReason" class="ops-block-reason">
                {{ row.resetBlockReason }}
              </span>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <OpsPager v-if="total > 0" :page="page" :size="size" :total="total" @change="onPageChange" />

    <!-- 重置确认：说明影响面；下游持锁时提供强制清锁选项 -->
    <div v-if="pendingReset" class="modal-overlay" @click.self="closeReset">
      <section class="message-modal">
        <h2>重置比赛（高危操作）</h2>
        <p>确认重置比赛 #{{ pendingReset.id }} 吗？</p>
        <p class="ops-reset-warn">将清空本场及下游晋级结果，相关比分与晋级指针会被重置，不可恢复。</p>
        <p v-if="pendingReset.resetBlockReason" class="ops-reset-warn">
          当前限制：{{ pendingReset.resetBlockReason }}
        </p>
        <label v-if="resetForceAvailable" class="inline-toggle">
          <input v-model="resetForce" type="checkbox" />
          <span>强制清锁后重置（先释放下游比赛的执裁锁）</span>
        </label>
        <p v-if="resetError" class="modal-error-text">{{ resetError }}</p>
        <div class="message-modal-actions">
          <button class="ghost-action" type="button" :disabled="resetting" @click="closeReset">取消</button>
          <button
            class="secondary-action danger-action"
            type="button"
            :disabled="resetting"
            @click="confirmReset"
          >
            {{ resetting ? '重置中…' : '确认重置' }}
          </button>
        </div>
      </section>
    </div>
  </section>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import { opsMatches, opsReleaseMatchLock, opsResetMatch } from '../../services/opsApi'
import OpsPager from '../../components/ops/OpsPager.vue'

const PAGE_SIZE = 20

const MATCH_STATUS_TEXT = { 0: '未开赛', 1: '进行中', 2: '完赛', 3: '判定完赛' }
const STAGE_TYPE_TEXT = { 0: '小组', 1: '淘汰', 2: '团体子场' }

const route = useRoute()

const tournamentId = computed(() => String(route.params.id ?? ''))

const statusFilter = ref('')
const divisionId = ref('')

const items = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(PAGE_SIZE)
const loading = ref(false)
const error = ref('')
const notice = ref('')
const rowBusyId = ref(null)

const pendingReset = ref(null)
const resetForce = ref(false)
const resetForceAvailable = ref(false)
const resetting = ref(false)
const resetError = ref('')

function dash(value) {
  return value === null || value === undefined || value === '' ? '—' : value
}

/** 比赛状态数字映射中文，未知显示原值 */
function matchStatusText(status) {
  const text = MATCH_STATUS_TEXT[status]
  return text === undefined ? String(status ?? '—') : text
}

/** 阶段：0 小组 / 1 淘汰 / 2 团体子场，未知显示原值 */
function stageText(stageType) {
  const text = STAGE_TYPE_TEXT[stageType]
  return text === undefined ? String(stageType ?? '—') : text
}

/** 比分：优先 scoreDisplay，其次局分 left:right，两者皆无返回 null 显示 — */
function scoreText(row) {
  if (row.scoreDisplay !== null && row.scoreDisplay !== undefined && row.scoreDisplay !== '') {
    return row.scoreDisplay
  }
  const left = row.leftGameWins
  const right = row.rightGameWins
  if (left === null || left === undefined || right === null || right === undefined) return null
  return `${left}:${right}`
}

/** 文案是否提示「下游持锁」类限制（这类限制可通过强制清锁绕过） */
function mentionsLock(text) {
  return typeof text === 'string' && /(执裁|锁)/.test(text)
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await opsMatches(tournamentId.value, {
      status: statusFilter.value,
      divisionId: divisionId.value,
      page: page.value,
      size: size.value,
    })
    items.value = data?.items || []
    total.value = data?.total || 0
  } catch (err) {
    error.value = err?.message || '加载比赛列表失败'
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  load()
}

function refresh() {
  load()
}

function onPageChange(nextPage) {
  page.value = nextPage
  load()
}

/** 清锁成功后局部刷新列表 */
async function releaseLock(row) {
  rowBusyId.value = row.id
  error.value = ''
  notice.value = ''
  try {
    await opsReleaseMatchLock(row.id)
    notice.value = `比赛 #${row.id} 执裁锁已释放`
    await load()
  } catch (err) {
    error.value = err?.message || '释放执裁锁失败'
  } finally {
    rowBusyId.value = null
  }
}

function askReset(row) {
  notice.value = ''
  resetError.value = ''
  resetForce.value = false
  resetForceAvailable.value = mentionsLock(row.resetBlockReason)
  pendingReset.value = row
}

function closeReset() {
  if (resetting.value) return
  pendingReset.value = null
  resetError.value = ''
}

/** 二次确认后重置；后端 409 下游持锁时在对话框内展示原因并解锁强制复选框 */
async function confirmReset() {
  const target = pendingReset.value
  if (!target || resetting.value) return
  resetting.value = true
  resetError.value = ''
  try {
    await opsResetMatch(target.id, resetForce.value)
    notice.value = `比赛 #${target.id} 已重置`
    pendingReset.value = null
    await load()
  } catch (err) {
    const message = err?.message || '重置失败'
    resetError.value = message
    if (mentionsLock(message)) resetForceAvailable.value = true
  } finally {
    resetting.value = false
  }
}

// 同一路由记录下切换赛事（前进/后退）时组件被复用，需按新赛事 id 重载
watch(
  () => route.params.id,
  () => {
    page.value = 1
    load()
  },
)

onMounted(load)
</script>

<style scoped>
.ops-action-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.ops-toolbar select {
  flex: 0 0 132px;
  width: auto;
}

.ops-toolbar .ops-division-input {
  flex: 0 0 220px;
}

.ops-actions {
  white-space: nowrap;
}

.ops-block-reason {
  display: block;
  margin-top: 4px;
  max-width: 180px;
  font-size: 12px;
  color: var(--muted);
  word-break: break-all;
  white-space: normal;
}

.ops-vs {
  min-width: 140px;
}

.ops-reset-warn {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--danger-soft);
}
</style>
