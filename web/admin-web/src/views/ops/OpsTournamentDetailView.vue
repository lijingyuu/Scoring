<template>
  <!-- 删除成功后整页切换为结果面板：赛事数据已不存在，不再展示旧详情 -->
  <section v-if="deleteResult" class="panel">
    <h2>赛事已删除</h2>
    <p class="success-text">
      已删除 {{ deleteResult.rowCount }} 行，快照 #{{ deleteResult.snapshotId }}，可在回收站恢复
    </p>
    <div class="ops-action-row">
      <RouterLink class="secondary-action small" to="/ops/trash">前往回收站</RouterLink>
      <RouterLink class="ghost-action small" to="/ops/tournaments">返回赛事列表</RouterLink>
    </div>
  </section>

  <template v-else>
    <p v-if="error" class="error-text">{{ error }}</p>
    <p v-else-if="loading" class="muted">加载中...</p>
    <p v-else-if="!detail" class="empty-state">赛事不存在或已删除</p>

    <template v-else>
      <section class="panel">
        <div class="panel-head">
          <h2>赛事信息</h2>
          <div class="ops-action-row">
            <RouterLink class="ghost-action small" :to="`/ops/tournaments/${detail.id}/matches`">
              查看比赛
            </RouterLink>
            <a class="ghost-action small" :href="`/tournaments/${detail.id}`" target="_blank" rel="noopener">
              在用户站查看
            </a>
            <button class="secondary-action small" :disabled="archiveBusy" @click="toggleArchive">
              {{ detail.archived ? '取消归档' : '归档' }}
            </button>
            <button
              class="secondary-action small danger-action"
              :disabled="previewLoading"
              @click="openDeleteDialog"
            >
              {{ previewLoading ? '预览中…' : '删除赛事' }}
            </button>
          </div>
        </div>
        <p v-if="actionError" class="error-text">{{ actionError }}</p>
        <dl class="meta-dl">
          <div class="meta-item full-width">
            <dt>赛事 ID</dt>
            <dd class="ops-id-line">
              <span class="ops-id-text">{{ detail.id }}</span>
              <button class="tiny-text-action" type="button" @click="copyTournamentId">复制</button>
              <span v-if="copyNotice" class="muted">{{ copyNotice }}</span>
            </dd>
          </div>
          <div class="meta-item">
            <dt>名称</dt>
            <dd>{{ dash(detail.name) }}</dd>
          </div>
          <div class="meta-item">
            <dt>地点</dt>
            <dd>{{ dash(detail.location) }}</dd>
          </div>
          <div class="meta-item">
            <dt>赛制</dt>
            <dd>{{ formatText(detail) }}</dd>
          </div>
          <div class="meta-item">
            <dt>创建者</dt>
            <dd>{{ dash(detail.creatorNickname) }}（ID {{ dash(detail.creatorUserId) }}）</dd>
          </div>
          <div class="meta-item">
            <dt>状态</dt>
            <dd>{{ tournamentStatusText(detail.status) }}</dd>
          </div>
          <div class="meta-item">
            <dt>归档</dt>
            <dd>{{ detail.archived ? '已归档' : '未归档' }}</dd>
          </div>
          <div class="meta-item">
            <dt>创建时间</dt>
            <dd>{{ dash(detail.createTime) }}</dd>
          </div>
          <div class="meta-item">
            <dt>更新时间</dt>
            <dd>{{ dash(detail.updateTime) }}</dd>
          </div>
        </dl>
      </section>

      <section class="panel">
        <div class="panel-head">
          <h2>数据计数</h2>
        </div>
        <dl class="meta-dl">
          <div class="meta-item">
            <dt>组别</dt>
            <dd>{{ detail.divisionCount ?? 0 }}</dd>
          </div>
          <div class="meta-item">
            <dt>选手</dt>
            <dd>{{ detail.playerCount ?? 0 }}</dd>
          </div>
          <div class="meta-item">
            <dt>比赛</dt>
            <dd>{{ detail.matchCount ?? 0 }}</dd>
          </div>
          <div class="meta-item">
            <dt>收藏</dt>
            <dd>{{ detail.favoriteCount ?? 0 }}</dd>
          </div>
          <div class="meta-item">
            <dt>裁判授权</dt>
            <dd>{{ detail.refereeGrantCount ?? 0 }}</dd>
          </div>
          <div class="meta-item">
            <dt>持锁比赛</dt>
            <dd>{{ detail.lockedMatchCount ?? 0 }}</dd>
          </div>
          <div class="meta-item">
            <dt>AI 草稿</dt>
            <dd>{{ detail.importDraftCount ?? 0 }}</dd>
          </div>
        </dl>
      </section>

      <section class="panel">
        <div class="panel-head">
          <h2>组别</h2>
        </div>
        <p v-if="!detail.divisions || !detail.divisions.length" class="empty-state">该赛事暂无组别</p>
        <div v-else class="table-wrap">
          <table>
            <thead>
              <tr>
                <th>名称</th>
                <th>排序</th>
                <th>状态</th>
                <th>选手数</th>
                <th>比赛数</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="division in detail.divisions" :key="division.id">
                <td><strong>{{ dash(division.name) }}</strong></td>
                <td>{{ division.sortOrder ?? 0 }}</td>
                <td>{{ tournamentStatusText(division.status) }}</td>
                <td>{{ division.playerCount ?? 0 }}</td>
                <td>{{ division.matchCount ?? 0 }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>
  </template>

  <!-- 删除确认对话框：预览 → 输入赛事名确认 → 可选强制 → 执行 -->
  <div v-if="deleteDialogOpen" class="modal-overlay" @click.self="closeDeleteDialog">
    <section class="message-modal form-modal">
      <h2>删除赛事（高危操作）</h2>
      <p class="ops-delete-warn">将按快照顺序永久删除该赛事全部数据，删除后仅可通过回收站恢复，请谨慎操作。</p>
      <dl class="meta-dl">
        <div class="meta-item">
          <dt>赛事名</dt>
          <dd>{{ dash(deletePreview?.name) }}</dd>
        </div>
        <div class="meta-item">
          <dt>状态</dt>
          <dd>{{ tournamentStatusText(deletePreview?.status) }}</dd>
        </div>
        <div class="meta-item full-width">
          <dt>持锁比赛</dt>
          <dd>
            {{ deletePreview?.lockedMatchCount ?? 0 }} 场{{
              (deletePreview?.lockedMatchCount ?? 0) > 0 ? '（需强制清锁后才能删除）' : ''
            }}
          </dd>
        </div>
      </dl>
      <div class="table-wrap ops-delete-table">
        <table>
          <thead>
            <tr>
              <th>数据表（按删除顺序）</th>
              <th>将删行数</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="tableRow in deletePreview?.tables || []" :key="tableRow.table">
              <td>{{ tableRow.table }}</td>
              <td>{{ tableRow.count }}</td>
            </tr>
          </tbody>
          <tfoot>
            <tr>
              <td>合计</td>
              <td>{{ deletePreview?.totalRows ?? 0 }}</td>
            </tr>
          </tfoot>
        </table>
      </div>
      <label v-if="(deletePreview?.lockedMatchCount ?? 0) > 0" class="inline-toggle">
        <input v-model="forceDelete" type="checkbox" />
        <span>强制清锁后删除（先释放全部执裁锁，正在执裁的比赛会被强制中断）</span>
      </label>
      <label class="ops-confirm-name">
        <span>输入完整赛事名以确认删除</span>
        <input v-model="confirmName" autocomplete="off" :placeholder="deletePreview?.name || ''" />
      </label>
      <p v-if="deleteError" class="modal-error-text">{{ deleteError }}</p>
      <div class="message-modal-actions">
        <button class="ghost-action" type="button" :disabled="deleting" @click="closeDeleteDialog">取消</button>
        <button
          class="secondary-action danger-action"
          type="button"
          :disabled="!nameConfirmed || deleting"
          @click="confirmDelete"
        >
          {{ deleting ? '删除中…' : '确认删除' }}
        </button>
      </div>
    </section>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { RouterLink, useRoute } from 'vue-router'
import {
  opsDeletePreview,
  opsDeleteTournament,
  opsSetTournamentArchive,
  opsTournament,
} from '../../services/opsApi'

const TOURNAMENT_STATUS_TEXT = { 0: '未开始', 1: '进行中', 2: '已结束' }

const route = useRoute()

const detail = ref(null)
const loading = ref(false)
const error = ref('')
const actionError = ref('')

const archiveBusy = ref(false)
const copyNotice = ref('')
let copyTimer = null

const previewLoading = ref(false)
const deleteDialogOpen = ref(false)
const deletePreview = ref(null)
const confirmName = ref('')
const forceDelete = ref(false)
const deleting = ref(false)
const deleteError = ref('')
const deleteResult = ref(null)

/** trim 比对：必须完整输入赛事名才允许确认 */
const nameConfirmed = computed(() => {
  const expected = String(deletePreview.value?.name ?? '').trim()
  return expected !== '' && confirmName.value.trim() === expected
})

function dash(value) {
  return value === null || value === undefined || value === '' ? '—' : value
}

/** 状态数字映射中文，未知显示原值 */
function tournamentStatusText(status) {
  const text = TOURNAMENT_STATUS_TEXT[status]
  return text === undefined ? String(status ?? '—') : text
}

/** 赛制：项目 / 类型 / 参赛单位，缺失的字段跳过 */
function formatText(row) {
  const parts = [row.sportType, row.tournamentType, row.participantType].filter(
    (part) => part !== null && part !== undefined && part !== '',
  )
  return parts.length ? parts.join(' / ') : '—'
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    detail.value = await opsTournament(route.params.id)
  } catch (err) {
    error.value = err?.message || '加载赛事详情失败'
  } finally {
    loading.value = false
  }
}

async function copyTournamentId() {
  const idText = String(detail.value?.id ?? '')
  if (!idText) return
  let copied = false
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(idText)
      copied = true
    }
  } catch (_) {
    copied = false
  }
  if (!copied) copied = legacyCopyText(idText)
  copyNotice.value = copied ? '已复制' : '复制失败，请手动复制'
  if (copyTimer) clearTimeout(copyTimer)
  copyTimer = setTimeout(() => {
    copyNotice.value = ''
  }, 2000)
}

/** 非 secure context 下 clipboard API 不可用时的兜底 */
function legacyCopyText(text) {
  try {
    const textarea = document.createElement('textarea')
    textarea.value = text
    textarea.setAttribute('readonly', '')
    textarea.style.position = 'fixed'
    textarea.style.opacity = '0'
    document.body.appendChild(textarea)
    textarea.select()
    const ok = document.execCommand('copy')
    document.body.removeChild(textarea)
    return ok
  } catch (_) {
    return false
  }
}

async function toggleArchive() {
  archiveBusy.value = true
  actionError.value = ''
  try {
    const data = await opsSetTournamentArchive(detail.value.id, !detail.value.archived)
    detail.value = { ...detail.value, archived: !!data?.archived }
  } catch (err) {
    actionError.value = err?.message || '更新归档状态失败'
  } finally {
    archiveBusy.value = false
  }
}

/** 第一步：先拉删除预览（逐表行数 + 持锁数），成功才弹框 */
async function openDeleteDialog() {
  actionError.value = ''
  deleteError.value = ''
  confirmName.value = ''
  forceDelete.value = false
  deletePreview.value = null
  previewLoading.value = true
  try {
    deletePreview.value = await opsDeletePreview(route.params.id)
    deleteDialogOpen.value = true
  } catch (err) {
    actionError.value = err?.message || '获取删除预览失败'
  } finally {
    previewLoading.value = false
  }
}

function closeDeleteDialog() {
  if (deleting.value) return
  deleteDialogOpen.value = false
  deleteError.value = ''
}

async function confirmDelete() {
  if (!nameConfirmed.value || deleting.value) return
  deleting.value = true
  deleteError.value = ''
  try {
    const data = await opsDeleteTournament(route.params.id, {
      confirmName: confirmName.value.trim(),
      force: forceDelete.value,
    })
    deleteResult.value = { rowCount: data?.rowCount ?? 0, snapshotId: data?.snapshotId ?? '' }
    deleteDialogOpen.value = false
  } catch (err) {
    deleteError.value = err?.message || '删除赛事失败'
  } finally {
    deleting.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.ops-action-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.ops-id-line {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.ops-id-text {
  word-break: break-all;
}

.ops-delete-warn {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--danger-soft);
}

.ops-delete-table {
  margin-top: 4px;
}

.ops-confirm-name {
  margin-top: 4px;
}
</style>
