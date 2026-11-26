<template>
  <section class="panel progress-step" aria-labelledby="progress-title">
    <h2 id="progress-title">解析进度</h2>

    <ol class="stepper" aria-label="解析阶段">
      <li
        v-for="(phase, index) in phaseList"
        :key="phase.key"
        class="step"
        :class="stateOf(index)"
        :aria-current="stateOf(index) === 'active' ? 'step' : undefined"
      >
        <span class="dot" aria-hidden="true"></span>
        <span class="step-label">{{ phase.label }}</span>
        <span class="muted step-sub">{{ phase.hint }}</span>
        <span class="sr-only">（{{ stateOfText(stateOf(index)) }}）</span>
      </li>
    </ol>

    <p class="jobline" role="status" aria-live="polite">
      <b>{{ currentStatusText }}</b>
      <span class="mono">jobId={{ jobId }}</span>
      <span>· 文件 {{ fileText }}</span>
      <span v-if="pageCountText">· {{ pageCountText }}</span>
      <span>· 已等待 {{ elapsedText }}</span>
    </p>
    <p v-if="resumed" class="muted resume-note">
      页面刷新后已按 jobId {{ jobId }} 自动接回任务：解析在服务端进行，不依赖本页面保持打开。
    </p>
    <p v-else class="muted resume-note">
      解析在服务端异步进行。中途刷新或误关页面都不影响任务，回到本页会自动按 jobId {{ jobId }} 接回。
    </p>

    <p v-if="slow" class="slow-note">
      已等待超过 {{ slowMinutes }} 分钟：可能是排队或模型响应较慢。可以继续等待，也可以离开本页稍后接回（任务号见上）。
    </p>

    <div v-if="paused" class="paused-box" role="alert">
      <b>暂时取不到任务状态：</b>{{ networkError }}
      <div class="fail-actions">
        <button class="secondary-action small" type="button" @click="retryNow">立即重试</button>
        <button class="ghost-action small" type="button" @click="$emit('restart')">返回重新上传</button>
      </div>
      <p class="muted pause-note">
        轮询已连续失败并已暂停（任务本身仍在服务端）。你可以稍后刷新本页接回，或到「我的草稿」查看是否已生成草稿。
      </p>
    </div>

    <div v-if="failed" class="failnote" role="alert">
      <b>解析失败（{{ errorCode || 'FAILED' }}）：</b>{{ friendlyError }}
      <div class="fail-actions">
        <button class="primary-action compact" type="button" @click="$emit('restart')">重新上传</button>
        <RouterLink class="text-action" to="/create">转人工建赛</RouterLink>
      </div>
      <p class="muted fail-note">
        失败阶段按错误码判定为「{{ failedPhaseLabel }}」；服务端已记录任务与错误码可追溯。
        注意：失败任务同样计入当日解析次数配额（服务端按当日任务条数计数）。
      </p>
    </div>

    <div v-if="completed" class="done-box">
      <p class="success-text">草稿已生成{{ draftId != null ? `（草稿 #${draftId}）` : '' }}，正在进入复核页…</p>
      <RouterLink v-if="draftId != null" class="text-action" :to="draftLink">立即进入复核页</RouterLink>
      <p v-else class="muted">任务已完成但未返回草稿号，请返回重新上传或稍后在「我的草稿」中查看。</p>
    </div>
  </section>
</template>

<script>
// 进度屏纯逻辑（无 DOM 依赖，供 scripts/test-ai-import-ui.mjs import 校验）。
// 阶段严格对齐后端真实状态机：PENDING → PARSING → EXTRACTING → COMPLETED / FAILED
// （TournamentImportJob.STATUS_*，见 ImportJobService.process；不存在独立的 CROSS_CHECKING 状态，
//   交叉校验发生在 EXTRACTING 内部，因此不单列一个假阶段）。
export const POLL_INTERVAL_MS = 2000
// 连续失败 1/2/3 次后的退避间隔；第 4 次改人工重试（见 PAUSE_AFTER_CONSECUTIVE_ERRORS）
export const POLL_BACKOFF_MS = [2000, 5000, 10000]
export const PAUSE_AFTER_CONSECUTIVE_ERRORS = 4
export const SLOW_HINT_AFTER_MS = 5 * 60 * 1000

export const REAL_STATUSES = ['PENDING', 'PARSING', 'EXTRACTING', 'COMPLETED', 'FAILED']

export const PHASES = [
  { key: 'QUEUED', label: '排队接收', hint: '文件已落盘，等待解析位' },
  { key: 'PARSE', label: '解析文件', hint: 'Excel 直读 / PDF 文本层 / DOCX' },
  { key: 'EXTRACT', label: 'AI 抽取', hint: '规则映射 + 名册抽取' },
  { key: 'DRAFT', label: '生成草稿', hint: '校验后写入草稿，可进入复核' },
]

// 解析层（文件本身）失败码，与 DocumentParseService 抛出的 errorCode 一致
export const PARSE_LAYER_ERRORS = ['PARSE_FAILED', 'FILE_TOO_LARGE', 'TOO_MANY_PAGES', 'UNSUPPORTED_DOC', 'UNSUPPORTED_FORMAT', 'EMPTY_FILE']
// 排队/配置层失败码（ImportJobService.ERROR_BUSY / ERROR_LLM_NOT_CONFIGURED）
export const QUEUE_LAYER_ERRORS = ['BUSY', 'LLM_NOT_CONFIGURED']
// 抽取层失败码（ExtractionAbortException.LLM_QUOTA，历史别名 QUOTA）
export const EXTRACT_LAYER_ERRORS = ['LLM_QUOTA', 'QUOTA']

const STATUS_LABELS = {
  PENDING: '排队中（服务端已接收）',
  PARSING: '正在解析文件',
  EXTRACTING: '正在 AI 抽取与校验',
  COMPLETED: '解析完成，草稿已生成',
  FAILED: '解析失败',
}

const FRIENDLY_ERRORS = {
  LLM_NOT_CONFIGURED: '服务端尚未就绪大模型解析能力，本次无法 AI 抽取。请联系管理员，或先转人工建赛。',
  BUSY: '解析位已满（单用户单并发、排队上限有限），请稍后重新上传。',
  LLM_QUOTA: '本次任务的模型调用次数已达上限并终止。请精简文件内容（只保留赛制规程与名单）后重试，或转人工建赛。',
  QUOTA: '本次任务的模型调用次数已达上限并终止。请精简文件内容后重试，或转人工建赛。',
  PARSE_FAILED: '文件解析失败：PDF 可能是扫描件（没有文字层）。请改用 Excel 或文字版 PDF 重新上传。',
  FILE_TOO_LARGE: '文件超过服务端单文件大小上限（默认 20MB）。请压缩或拆分后重新上传。',
  TOO_MANY_PAGES: 'PDF 页数超过服务端上限（默认 120 页，可由部署配置调整）。请拆分后分次上传。',
  UNSUPPORTED_DOC: '不支持 .doc 老格式，请在 Word 中另存为 .docx 后重新上传。',
  UNSUPPORTED_FORMAT: '文件格式无法识别，请确认文件未损坏且属于 xlsx / xls / pdf / docx。',
  EMPTY_FILE: '文件内容为空，请重新选择文件。',
  FAILED: '解析过程出现未预期错误。可重新上传，或转人工建赛。',
}

/** 状态 → 真实阶段下标；未知状态返回 -1（UI 不猜进度） */
export function phaseIndexOf(status) {
  if (status === 'PENDING') return 0
  if (status === 'PARSING') return 1
  if (status === 'EXTRACTING') return 2
  if (status === 'COMPLETED') return 3
  return -1
}

/** FAILED 时按错误码推断失败发生在哪个阶段；无法判定返回 -1 */
export function failedPhaseOf(errorCode) {
  const code = String(errorCode || '')
  if (QUEUE_LAYER_ERRORS.indexOf(code) >= 0) return 0
  if (PARSE_LAYER_ERRORS.indexOf(code) >= 0) return 1
  if (EXTRACT_LAYER_ERRORS.indexOf(code) >= 0) return 2
  return -1
}

/**
 * 阶段节点视觉态：done / active / failed / pending / unknown
 * @param {number} index 阶段下标
 * @param {string} status 服务端状态
 * @param {string} errorCode FAILED 时的错误码
 */
export function stepStateAt(index, status, errorCode) {
  if (status === 'COMPLETED') return 'done'
  if (status === 'FAILED') {
    const failed = failedPhaseOf(errorCode)
    if (failed < 0) return index === 0 ? 'done' : 'pending'
    if (index < failed) return 'done'
    if (index === failed) return 'failed'
    return 'pending'
  }
  const current = phaseIndexOf(status)
  if (current < 0) return 'unknown'
  if (index < current) return 'done'
  if (index === current) return 'active'
  return 'pending'
}

/** 阶段态的可读文本（供屏幕阅读器） */
export function stepStateText(state) {
  return {
    done: '已完成',
    active: '进行中',
    failed: '在此阶段失败',
    pending: '尚未开始',
    unknown: '状态未知',
  }[state] || '状态未知'
}

/** 状态中文标签；未知状态原样回显（便于排查，不编造含义） */
export function statusLabel(status) {
  const key = String(status || '')
  return STATUS_LABELS[key] || (key ? `服务端状态 ${key}` : '等待服务端返回状态')
}

/** 错误码友好文案（只覆盖后端真实会返回的码） */
export function friendlyErrorText(errorCode) {
  return FRIENDLY_ERRORS[String(errorCode || '')] || FRIENDLY_ERRORS.FAILED
}

/** 连续失败后的下一次轮询间隔（退避，末值封顶） */
export function nextPollDelayMs(consecutiveErrors) {
  const index = Math.max(0, Math.min(consecutiveErrors, POLL_BACKOFF_MS.length) - 1)
  return POLL_BACKOFF_MS[index] || POLL_INTERVAL_MS
}

/** 后端 DATETIME_FORMATTER = "yyyy-MM-dd HH:mm:ss"（本地时区）→ epoch ms；解析失败返回 NaN */
export function parseServerDateTime(text) {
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

/** 毫秒 → mm:ss（超过 99 分钟仍显示总分钟数） */
export function formatElapsed(ms) {
  const total = Math.max(0, Math.floor(Number(ms || 0) / 1000))
  const minutes = String(Math.floor(total / 60)).padStart(2, '0')
  const seconds = String(total % 60).padStart(2, '0')
  return `${minutes}:${seconds}`
}
</script>

<script setup>
// 屏2 解析进度：轮询 GET /tournament-import/jobs/{id}；COMPLETED 携 draftId → 通知父级进复核页；
// FAILED 按真实 errorCode 分支给出口；轮询连续失败自动退避并允许手动重试（任务号可接回）。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { fetchImportJob } from '../../services/api'
// 其余常量/纯函数来自本文件上方 <script> 块：SFC 编译会把两块并入同一模块，setup 可直接引用

const props = defineProps({
  job: { type: Object, required: true },
  // 刷新/接回后为 true：文案区分「刚提交」与「重新接回同一任务」
  resumed: { type: Boolean, default: false },
})

const emit = defineEmits(['done', 'restart'])

// 模板需要 setup 可见绑定
const phaseList = PHASES

const jobId = props.job.id
const current = ref({ ...props.job })
const networkError = ref('')
const paused = ref(false)
const notified = ref(false)
const elapsedMs = ref(0)

let pollTimer = null
let tickTimer = null
let stopped = false
let consecutiveErrors = 0

// 计时起点优先用服务端 createdAt（刷新接回后仍连续），回落挂载时刻
const startedAt = (() => {
  const parsed = parseServerDateTime(props.job.createdAt)
  return Number.isNaN(parsed) ? Date.now() : parsed
})()

const status = computed(() => current.value.status)
const failed = computed(() => status.value === 'FAILED')
const completed = computed(() => status.value === 'COMPLETED')
const errorCode = computed(() => current.value.errorCode || '')
const draftId = computed(() => (current.value.draftId == null ? null : current.value.draftId))
const draftLink = computed(() => `/ai-import/drafts/${draftId.value}`)
const currentStatusText = computed(() => statusLabel(status.value))
const fileText = computed(() => current.value.fileName || '—')
const pageCountText = computed(() => (current.value.pageCount ? `${current.value.pageCount} 页` : ''))
const elapsedText = computed(() => formatElapsed(elapsedMs.value))
const slow = computed(() => !failed.value && !completed.value && elapsedMs.value >= SLOW_HINT_AFTER_MS)
const slowMinutes = computed(() => Math.round(SLOW_HINT_AFTER_MS / 60000))
const failedPhaseLabel = computed(() => {
  const index = failedPhaseOf(errorCode.value)
  return index < 0 ? '未记录（服务端未返回阶段）' : PHASES[index].label
})
const friendlyError = computed(() => friendlyErrorText(errorCode.value))

function stateOf(index) {
  return stepStateAt(index, status.value, errorCode.value)
}

function stateOfText(state) {
  return stepStateText(state)
}

function tick() {
  elapsedMs.value = Date.now() - startedAt
}

function clearPollTimer() {
  if (pollTimer != null) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
}

function stopAll() {
  stopped = true
  clearPollTimer()
  if (tickTimer != null) {
    clearInterval(tickTimer)
    tickTimer = null
  }
}

function scheduleNext(delay) {
  if (stopped) return
  clearPollTimer()
  pollTimer = setTimeout(poll, delay)
}

let polling=false
async function poll() {
  if (stopped || polling) return
  polling=true
  clearPollTimer()
  try {
    const vo = await fetchImportJob(jobId)
    if(stopped)return
    consecutiveErrors = 0
    networkError.value = ''
    paused.value = false
    if (vo) current.value = vo
    if (vo && vo.status === 'COMPLETED' && vo.draftId != null && !notified.value) {
      notified.value = true
      stopAll()
      notifyDone(vo.draftId)
      return
    }
    if (vo && vo.status === 'FAILED') {
      stopAll()
      return
    }
    scheduleNext(POLL_INTERVAL_MS)
  } catch (error) {
    if(stopped)return
    consecutiveErrors += 1
    if (consecutiveErrors >= PAUSE_AFTER_CONSECUTIVE_ERRORS) {
      networkError.value = error?.message || '网络异常'
      paused.value = true
      return
    }
    scheduleNext(nextPollDelayMs(consecutiveErrors))
  } finally {polling=false}
}

// 只通知父级，路由跳转由 AiImportView 统一处理（与首次上传同一路径）
function notifyDone(id) {
  emit('done', id)
}

function retryNow() {
  if (stopped) {
    stopped = false
    tickTimer = setInterval(tick, 1000)
  }
  consecutiveErrors = 0
  paused.value = false
  networkError.value = ''
  poll()
}

function onVisibilityChange() {
  if (document.visibilityState !== 'visible' || stopped || paused.value) return
  poll()
}

onMounted(() => {
  tick()
  tickTimer = setInterval(tick, 1000)
  document.addEventListener('visibilitychange', onVisibilityChange)
  // 接回时可能已是终态：立即查一次，不先等 2s
  poll()
})

onBeforeUnmount(() => {
  stopAll()
  document.removeEventListener('visibilitychange', onVisibilityChange)
})
</script>

<style scoped>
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
.stepper {
  list-style: none;
  margin: 10px 0 4px;
  padding: 0;
  display: flex;
  gap: 0;
}
.step {
  flex: 1;
  min-width: 0;
  border: 1px solid var(--line);
  background: var(--panel-strong);
  padding: 9px 10px;
  font-size: 13px;
}
.step + .step {
  border-left: 0;
}
.step .dot {
  display: inline-block;
  width: 9px;
  height: 9px;
  border-radius: 50%;
  border: 1px solid var(--muted);
  background: var(--panel);
  margin-right: 6px;
}
.step-label {
  font-weight: 600;
}
.step.active {
  background: rgba(var(--focus-rgb, 96, 165, 250), 0.12);
  border-color: var(--focus-rgb, #60a5fa);
}
.step.active .dot {
  background: var(--focus-rgb, #60a5fa);
  border-color: var(--focus-rgb, #60a5fa);
}
.step.done {
  background: rgba(var(--success-rgb, 134, 239, 172), 0.12);
  border-color: var(--success);
}
.step.done .dot {
  background: var(--success);
  border-color: var(--success);
}
.step.failed {
  background: rgba(var(--danger-rgb, 255, 116, 109), 0.14);
  border-color: var(--danger);
}
.step.failed .dot {
  background: var(--danger);
  border-color: var(--danger);
}
.step.pending,
.step.unknown {
  opacity: 0.72;
}
.step-sub {
  display: block;
  font-size: 11.5px;
  margin-left: 15px;
  font-weight: 400;
  line-height: 1.5;
}
.jobline {
  border: 1px solid var(--line);
  background: var(--panel-strong);
  padding: 8px 10px;
  font-size: 12.5px;
  margin-top: 10px;
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  align-items: baseline;
}
.mono {
  font-family: Consolas, 'Courier New', monospace;
}
.resume-note {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.6;
}
.slow-note {
  margin: 10px 0 0;
  padding: 8px 10px;
  border-left: 3px solid var(--warn-gold, var(--accent));
  background: var(--warn-bg, rgba(var(--accent-rgb), 0.08));
  font-size: 12.5px;
  line-height: 1.6;
}
.paused-box {
  border-left: 3px solid var(--warn-gold, var(--accent));
  background: var(--warn-bg, rgba(var(--accent-rgb), 0.08));
  padding: 8px 10px;
  font-size: 13px;
  margin-top: 10px;
}
.pause-note {
  margin: 8px 0 0;
  font-size: 12px;
  line-height: 1.6;
}
.failnote {
  border-left: 3px solid var(--danger);
  background: rgba(var(--danger-rgb, 255, 116, 109), 0.1);
  padding: 8px 10px;
  font-size: 13px;
  margin-top: 10px;
  line-height: 1.6;
}
.fail-actions {
  margin-top: 8px;
  display: flex;
  gap: 12px;
  align-items: center;
  flex-wrap: wrap;
}
.fail-note {
  margin: 8px 0 0;
  font-size: 12px;
  line-height: 1.6;
}
.done-box {
  margin-top: 10px;
  display: grid;
  gap: 6px;
  justify-items: start;
}
.done-box .success-text {
  margin: 0;
  padding: 8px 10px;
}
@media (max-width: 640px) {
  .stepper {
    flex-direction: column;
    gap: 6px;
  }
  .step + .step {
    border-left: 1px solid var(--line);
  }
  .fail-actions .primary-action,
  .fail-actions button {
    flex: 1 1 auto;
  }
}
@media (prefers-reduced-motion: reduce) {
  .step {
    transition: none;
  }
}
</style>