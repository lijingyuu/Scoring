<template>
  <section id="my-import-drafts" class="panel draft-list" :aria-busy="String(loading)" aria-labelledby="drafts-title">
    <div class="panel-head">
      <h2 id="drafts-title">我的草稿</h2>
      <div class="head-actions">
        <RouterLink
          v-if="quick"
          class="primary-action head-action"
          :to="quick.action.to"
          :aria-label="quickAriaLabel"
        >
          {{ quick.action.kind === 'tournament' ? '打开最近赛事' : '继续最近草稿' }}
        </RouterLink>
        <button
          class="ghost-action small"
          type="button"
          :disabled="loading"
          aria-label="刷新我的草稿列表"
          @click="$emit('refresh')"
        >
          {{ loading ? '刷新中…' : '刷新' }}
        </button>
      </div>
    </div>

    <p class="muted list-hint">
      最近更新的草稿排在最前。可以继续核对未完成的名单，也可以打开已创建的赛事。
    </p>

    <p v-if="loading && !drafts.length" class="muted">草稿列表加载中…</p>

    <div v-else-if="error" class="error-text" role="alert">
      <p class="inline-text">草稿列表加载失败：{{ error }}</p>
      <button class="secondary-action small" type="button" @click="$emit('refresh')">重试</button>
    </div>

    <p v-else-if="!rows.length" class="muted empty-text">
      还没有导入草稿：上传秩序册并完成解析后，草稿会出现在这里。
    </p>

    <template v-else>
      <p class="muted count-line" aria-live="polite">共 {{ rows.length }} 份草稿</p>
      <table class="draft-table">
        <caption class="sr-only">本账号的 AI 导入草稿：状态、更新时间、到期时间与可执行操作</caption>
        <thead>
          <tr>
            <th scope="col">草稿</th>
            <th scope="col">状态</th>
            <th scope="col">更新时间</th>
            <th scope="col">到期时间</th>
            <th scope="col">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="row.item.id">
            <td class="id-cell" data-label="草稿">
              <strong class="draft-title">{{ row.item.displayName || `草稿 #${row.item.id}` }}</strong>
              <small v-if="row.item.displayName" class="muted id-part">草稿 #{{ row.item.id }}</small>
            </td>
            <td data-label="状态">
              <span class="status-badge" :class="row.badgeClass">{{ row.badgeLabel }}</span>
              <span v-if="row.item.status === 'SUBMITTED' && row.item.submittedTournamentId" class="muted">
                · 赛事 #{{ row.item.submittedTournamentId }}
              </span>
              <span v-if="row.pastExpiry && row.item.status !== 'EXPIRED'" class="muted past-note">已过到期时间</span>
            </td>
            <td class="muted" data-label="更新时间">{{ row.item.updatedAt || '—' }}</td>
            <td class="muted" data-label="到期时间">{{ row.item.expiresAt || '未标注' }}</td>
            <td data-label="操作">
              <RouterLink v-if="row.action.kind === 'review'" class="text-action" :to="row.action.to">
                {{ row.action.label }}
              </RouterLink>
              <RouterLink v-else-if="row.action.kind === 'tournament'" class="text-action" :to="row.action.to">
                {{ row.action.label }}
              </RouterLink>
              <span v-else-if="row.action.kind === 'waiting'" class="muted">{{ row.action.label }}</span>
              <span v-else class="muted">{{ row.action.label }}</span>
            </td>
          </tr>
        </tbody>
      </table>
    </template>
  </section>
</template>

<script>
// 草稿列表纯逻辑（无 DOM 依赖，供 scripts/test-ai-import-ui.mjs import 校验）。
// 状态取值对齐后端 TournamentImportDraft：EDITING / SUBMITTING / SUBMITTED / EXPIRED。
export const DRAFT_STATUSES = ['EDITING', 'SUBMITTING', 'SUBMITTED', 'EXPIRED']

const LABELS = {
  EDITING: '复核中',
  SUBMITTING: '建赛中',
  SUBMITTED: '已建赛',
  EXPIRED: '已过期',
}

/** 后端 DATETIME_FORMATTER = "yyyy-MM-dd HH:mm:ss"（本地时区）→ epoch ms；解析失败返回 NaN */
export function parseDateTime(text) {
  const matched = /^(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2})(?::(\d{2}))?$/.exec(String(text || '').trim())
  if (!matched) return NaN
  return new Date(
    Number(matched[1]),
    Number(matched[2]) - 1,
    Number(matched[3]),
    Number(matched[4]),
    Number(matched[5]),
    Number(matched[6] || 0),
  ).getTime()
}

/** 状态中文标签；未知状态原样回显，不编造含义 */
export function draftStatusLabel(status) {
  const key = String(status || '')
  return LABELS[key] || (key ? `未知状态 ${key}` : '未知状态')
}

/** 徽标配色类：可办理=accent，已完成=success，等待=中性，过期=muted */
export function draftStatusClass(status) {
  if (status === 'EDITING') return 'status-editing'
  if (status === 'SUBMITTED') return 'status-submitted'
  if (status === 'SUBMITTING') return 'status-submitting'
  if (status === 'EXPIRED') return 'status-expired'
  return 'status-unknown'
}

/** 是否已过期：服务端 status 优先，其次按 expiresAt 与当前时间比较 */
export function isPastExpiry(item, nowMs) {
  if (item && item.status === 'EXPIRED') return true
  const at = parseDateTime(item && item.expiresAt)
  return !Number.isNaN(at) && at < Number(nowMs)
}

/**
 * 该草稿的可执行操作。返回 { kind, label, to }
 * kind: review（进入复核）/ tournament（打开赛事）/ view（只读查看草稿）/
 *       waiting（建赛中，仅提示）/ none（已过期或不可办理）
 */
export function draftActionOf(item, nowMs) {
  const id = item && item.id
  const status = item && item.status
  if (status === 'SUBMITTED') {
    const tournamentId = item.submittedTournamentId
    if (tournamentId) {
      return { kind: 'tournament', label: '打开赛事', to: `/tournaments/${tournamentId}/schedule` }
    }
    return { kind: 'view', label: '查看草稿', to: `/ai-import/drafts/${id}` }
  }
  if (status === 'SUBMITTING') {
    return { kind: 'waiting', label: '建赛提交中，稍后刷新查看', to: '' }
  }
  if (status === 'EXPIRED') {
    return { kind: 'none', label: '草稿已失效，请重新上传', to: '' }
  }
  // EDITING 与未知状态：仍给出续核入口，服务端会给出最终判定（过期/无权限会明确报错）
  return { kind: 'review', label: '续核复核', to: `/ai-import/drafts/${id}` }
}

/**
 * 「继续最近可续草稿」快捷入口目标：列表已由服务端按 updated_at 倒序，
 * 取第一个还能办的行（优先可续核，其次已建赛直达赛事）；都不成立返回 null。
 * @param {Array} rows toDraftRow 后的行视图
 */
export function pickQuickDraft(rows) {
  const list = Array.isArray(rows) ? rows : []
  if (list.some((row) => row.action.kind === 'review')) {
    return list.find((row) => row.action.kind === 'review')
  }
  return list.find((row) => row.action.kind === 'tournament') || null
}

/** 行视图模型（一次算好，模板不做逻辑） */
export function toDraftRow(item, nowMs) {
  return {
    item,
    badgeLabel: draftStatusLabel(item.status),
    badgeClass: draftStatusClass(item.status),
    pastExpiry: isPastExpiry(item, nowMs),
    action: draftActionOf(item, nowMs),
  }
}
</script>

<script setup>
// 「我的草稿」列表（GET /tournament-import/drafts）：续核入口 / 直达赛事 / 建赛中提示 / 失效提示。
// 数据由父级注入并支持 loading / error 重试，本组件只负责展示与跳转。
import { RouterLink } from 'vue-router'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
// toDraftRow 等纯函数来自本文件上方 <script> 块（SFC 编译并入同一模块）

const props = defineProps({
  drafts: { type: Array, default: () => [] },
  loading: { type: Boolean, default: false },
  error: { type: String, default: '' },
})

defineEmits(['refresh'])

// 「已过到期时间」以当前时间为基准：每分钟刷新一次，避免长时间停留页面后口径失真
const nowTick = ref(Date.now())
let tickTimer = null

const rows = computed(() => props.drafts.map((item) => toDraftRow(item, nowTick.value)))
const quick = computed(() => pickQuickDraft(rows.value))
const quickAriaLabel = computed(() => {
  if (!quick.value) return ''
  const item = quick.value.item
  return `${quick.value.action.kind === 'tournament' ? '打开最近赛事' : '继续最近草稿'}：${item.displayName || `草稿 #${item.id}`}，上次更新 ${item.updatedAt || '未记录'}`
})

onMounted(() => {
  tickTimer = setInterval(() => {
    nowTick.value = Date.now()
  }, 60000)
})

onBeforeUnmount(() => {
  if (tickTimer != null) clearInterval(tickTimer)
  tickTimer = null
})
</script>

<style scoped>
.draft-title {overflow-wrap:anywhere}
.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}
.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.head-action {
  min-height: 34px;
  padding: 0 12px;
  display: inline-flex;
  align-items: center;
  font-size: 13px;
  text-decoration: none;
}
.panel-head h2 {
  margin: 0;
}
.list-hint {
  margin: 6px 0 10px;
  font-size: 12px;
  line-height: 1.6;
}
.count-line {
  margin: 0 0 8px;
  font-size: 12px;
}
.empty-text {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
}
.error-text {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 0;
}
.inline-text {
  margin: 0;
  font-size: 13px;
}
.draft-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
.draft-table th,
.draft-table td {
  border: 1px solid var(--line);
  padding: 5px 8px;
  text-align: left;
  vertical-align: top;
}
.draft-table th {
  background: var(--panel-strong);
  font-size: 12.5px;
  white-space: nowrap;
}
.draft-table caption {
  text-align: left;
}
.mono {
  font-family: Consolas, 'Courier New', monospace;
}
.id-cell {
  display: flex;
  align-items: baseline;
  gap: 4px 8px;
  flex-wrap: wrap;
}
.id-part {
  font-size: 11.5px;
}
.past-note {
  display: block;
  font-size: 11.5px;
  margin-top: 2px;
}
.status-badge {
  display: inline-block;
  font-size: 11.5px;
  line-height: 16px;
  padding: 0 6px;
  border: 1px solid currentColor;
  font-family: Consolas, 'Courier New', monospace;
}
.status-editing {
  color: var(--accent);
}
.status-submitting {
  color: var(--warn-gold, var(--accent));
}
.status-submitted {
  color: var(--success);
}
.status-expired,
.status-unknown {
  color: var(--muted);
}
@media (max-width: 640px) {
  .draft-table thead {
    display: none;
  }
  .draft-table,
  .draft-table tbody,
  .draft-table tr,
  .draft-table td {
    display: block;
    width: 100%;
  }
  .draft-table tr {
    border: 1px solid var(--line);
    border-radius: 6px;
    background: var(--panel-strong);
    margin-bottom: 8px;
    padding: 6px 8px;
  }
  .draft-table td {
    border: 0;
    padding: 2px 0;
    display: flex;
    gap: 8px;
    align-items: baseline;
    flex-wrap: wrap;
  }
  .draft-table td::before {
    content: attr(data-label);
    color: var(--muted);
    font-size: 12px;
    min-width: 5em;
  }
  .mono {
    white-space: normal;
  }
}
</style>