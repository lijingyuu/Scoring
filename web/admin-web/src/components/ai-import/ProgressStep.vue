<template>
  <section class="panel progress-step">
    <h2>解析进度</h2>
    <div class="stepper">
      <div class="step" :class="stepClass(0)">
        <span class="dot"></span>① 解析文件
        <span class="muted step-sub">Excel 直读 / PDF 文本层 / DOCX</span>
      </div>
      <div class="step" :class="stepClass(1)">
        <span class="dot"></span>② AI 抽取
        <span class="muted step-sub">规则映射 + 名册</span>
      </div>
      <div class="step" :class="stepClass(2)">
        <span class="dot"></span>③ 交叉校验
        <span class="muted step-sub">双模型一致 + 原文锚定</span>
      </div>
    </div>

    <div class="jobline mono">
      {{ statusText }} · jobId={{ job?.id }} · 文件 {{ job?.fileName || '—' }}<template v-if="job?.pageCount">（{{ job.pageCount }} 页）</template> · 已用 {{ elapsedText }}
    </div>

    <!-- 失败分支：按 error_code 给友好文案 + 出口 -->
    <div v-if="failed" class="failnote">
      <b>解析失败（{{ job?.errorCode || 'FAILED' }}）：</b>{{ friendlyError }}
      <div class="fail-actions">
        <button class="secondary-action" type="button" @click="$emit('restart')">重新上传</button>
        <RouterLink class="text-action" to="/create">转人工建赛</RouterLink>
      </div>
      <p class="muted fail-note">失败原因已落任务表（含模型与提示词版本），可追溯；本次失败不消耗解析成功名额。</p>
    </div>

    <p v-if="networkError" class="error-text">轮询异常：{{ networkError }}（自动重试中…）</p>
    <p v-if="completed" class="muted">草稿已生成，正在进入复核页…</p>
  </section>
</template>

<script setup>
// 屏2 解析进度：每 2s 轮询 GET jobs/{id}；DONE 携 draftId → 进入独立复核页；FAILED 按 error_code 分支。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { fetchImportJob } from '../../services/api'

const props = defineProps({
  job: { type: Object, required: true }, // TournamentImportJobVO（创建任务后的初始态）
})

const emit = defineEmits(['done', 'restart'])

const current = ref({ ...props.job })
const networkError = ref('')
const startedAt = Date.now()
const elapsed = ref(0)
let timer = null
let elapsedTimer = null
let pollErrors = 0

const failed = computed(() => current.value?.status === 'FAILED')
const completed = computed(() => current.value?.status === 'COMPLETED')

const statusText = computed(() => ({
  PENDING: '排队中 PENDING',
  PARSING: '解析文件 PARSING',
  EXTRACTING: 'AI 抽取 EXTRACTING',
  COMPLETED: '完成 COMPLETED',
  FAILED: `失败 FAILED（${current.value?.errorCode || '未知'}）`,
}[current.value?.status] || current.value?.status || '—'))

const elapsedText = computed(() => {
  const total = Math.floor(elapsed.value / 1000)
  const minutes = String(Math.floor(total / 60)).padStart(2, '0')
  const seconds = String(total % 60).padStart(2, '0')
  return `${minutes}:${seconds}`
})

const FRIENDLY_ERRORS = {
  LLM_NOT_CONFIGURED: '服务端尚未配置大模型服务（主力/交叉模型任一未就绪），暂无法 AI 解析；请联系管理员或转人工建赛。',
  BUSY: '解析排队已满（单用户单并发、排队上限 8），请稍后重新上传。',
  LLM_QUOTA: '本任务 AI 调用次数超限已终止（单任务上限 40 次）；请简化文件后重试，或转人工建赛。',
  QUOTA: '本任务 AI 调用次数超限已终止；请简化文件后重试，或转人工建赛。',
  PARSE_FAILED: '文件解析失败：PDF 可能为扫描件（无文本层），请改用 Excel 或文字版 PDF。',
  FILE_TOO_LARGE: '文件超过 20MB 上限，请压缩后重新上传。',
  TOO_MANY_PAGES: 'PDF 超过 60 页上限，请拆分后分次上传。',
  UNSUPPORTED_DOC: '文件类型不受支持，仅支持 xlsx / xls / pdf / docx。',
  UNSUPPORTED_FORMAT: '文件格式无法识别，请确认文件未损坏后重试。',
  EMPTY_FILE: '文件内容为空，请重新选择文件。',
  FAILED: '解析过程出现未预期错误，请重试或转人工建赛。',
}
const friendlyError = computed(() => FRIENDLY_ERRORS[current.value?.errorCode] || FRIENDLY_ERRORS.FAILED)

const PARSE_LAYER_ERRORS = ['PARSE_FAILED', 'FILE_TOO_LARGE', 'TOO_MANY_PAGES', 'UNSUPPORTED_DOC', 'UNSUPPORTED_FORMAT', 'EMPTY_FILE']

function stepClass(index) {
  const status = current.value?.status
  if (status === 'COMPLETED') return 'done'
  if (status === 'FAILED') {
    // 解析层失败说明步骤①已完成；BUSY/LLM 类失败停在排队态
    return PARSE_LAYER_ERRORS.includes(current.value?.errorCode) && index === 0 ? 'done' : ''
  }
  if (status === 'EXTRACTING') return index === 0 ? 'done' : index === 1 ? 'active' : ''
  if (status === 'PARSING' || status === 'PENDING') return index === 0 ? 'active' : ''
  return ''
}

async function poll() {
  try {
    const vo = await fetchImportJob(props.job.id)
    current.value = vo
    networkError.value = ''
    pollErrors = 0
    if (vo?.status === 'COMPLETED' && vo.draftId != null) {
      stop()
      emit('done', vo.draftId)
    } else if (vo?.status === 'FAILED') {
      stop()
    }
  } catch (err) {
    pollErrors += 1
    if (pollErrors >= 5) {
      networkError.value = err?.message || '网络异常'
    }
  }
}

function stop() {
  clearInterval(timer)
  clearInterval(elapsedTimer)
  timer = null
  elapsedTimer = null
}

onMounted(() => {
  timer = setInterval(poll, 2000)
  elapsedTimer = setInterval(() => {
    elapsed.value = Date.now() - startedAt
  }, 500)
})

onBeforeUnmount(stop)
</script>

<style scoped>
.stepper {
  display: flex;
  margin: 10px 0 4px;
}
.step {
  flex: 1;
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
.step.active {
  background: rgba(var(--focus-rgb, 96, 165, 250), 0.12);
  border-color: var(--focus-rgb, #60a5fa);
  font-weight: 600;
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
.step-sub {
  display: block;
  font-size: 11.5px;
  margin-left: 15px;
  font-weight: 400;
}
.jobline {
  border: 1px solid var(--line);
  background: var(--panel-strong);
  padding: 8px 10px;
  font-size: 12.5px;
  margin-top: 10px;
}
.mono {
  font-family: Consolas, 'Courier New', monospace;
}
.failnote {
  border-left: 3px solid var(--danger);
  background: rgba(var(--danger-rgb, 255, 116, 109), 0.1);
  padding: 8px 10px;
  font-size: 13px;
  margin-top: 10px;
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
}
</style>
