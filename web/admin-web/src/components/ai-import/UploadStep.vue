<template>
  <section class="panel upload-step" aria-labelledby="upload-title">
    <h2 id="upload-title">上传秩序册与名单</h2>

    <div
      class="dropzone"
      :class="{ dragging }"
      @dragover.prevent="dragging = true"
      @dragleave.prevent="dragging = false"
      @drop.prevent="onDrop"
    >
      <p class="dropzone-title">{{ dragging ? '松开以添加文件' : '可把文件拖到这里，或用下面的按钮选择' }}</p>
      <input
        id="ai-import-files"
        class="file-input"
        type="file"
        :accept="acceptAttr"
        multiple
        :disabled="uploading"
        aria-label="选择秩序册与名单文件"
        aria-describedby="file-contract"
        @change="onPick"
      />
      <p id="file-contract" class="muted dropzone-hint">
        一次 1~{{ maxFiles }} 个文件；支持 Excel（.xlsx/.xls）、文字版 PDF 与 DOCX（.doc 老格式请另存为 .docx）。
        大小按服务端配置校验（当前常见口径：单文件 {{ defaultMaxFileMb }}MB、一次合计 {{ defaultMaxRequestMb }}MB），超限会明确报错，上限可由部署调整；
        扫描件 PDF 没有文字层，会解析失败。
      </p>
    </div>

    <p class="muted slots-line" aria-live="polite">
      已选择 {{ files.length }}/{{ maxFiles }} 个文件<template v-if="files.length >= maxFiles">（已达上限，先移除才能再加）</template>
    </p>

    <ul v-if="files.length" class="picked-list" aria-label="已选择的文件">
      <li v-for="(item, index) in files" :key="fileKey(item, index)" class="picked-file">
        <span class="picked-name">
          {{ item.name }}
          <span class="muted">（{{ sizeText(item.size) }}）</span>
        </span>
        <button
          class="remove-action"
          type="button"
          :disabled="uploading"
          :aria-label="'移除 ' + item.name"
          @click="removeFile(index)"
        >
          移除
        </button>
      </li>
    </ul>

    <p v-if="sizeWarning" class="warn-note" role="status">{{ sizeWarning }}</p>

    <p v-if="rejected.length" class="reject-note" role="alert">
      已跳过 {{ rejected.length }} 个不合格文件：
      <span v-for="(item, index) in rejected" :key="`r-${index}`" class="reject-item">{{ item.name }} — {{ item.reason }}</span>
    </p>

    <div class="privacy">
      <h3 id="privacy-title">隐私与合规告知</h3>
      <div id="privacy-notice" class="privacy-text">
        为识别赛制和名单，<b>所选文件的解析内容会交由第三方 AI 服务处理</b>，其中通常包含选手姓名与球衣号码；
        <b>上传前请移除学号、证件号等与建赛无关的信息</b>。
        解析完成后会得到一份带<b>到期时间</b>的草稿，可在「我的草稿」中随时续核；服务端把草稿置为「已过期」后就不能再编辑建赛（到期时间见列表）。
        未满 14 周岁参赛者的个人信息属敏感个人信息，上传即表示已取得监护人同意。
      </div>
      <label class="consent-line">
        <input v-model="consent" type="checkbox" aria-describedby="privacy-notice" />
        我已阅读并同意上述告知，且确认有权处理本文件中的个人信息
      </label>
    </div>

    <p class="muted quota-line">
      每日解析次数、单用户单并发与排队上限（{{ queueLimit }}）由服务端配额控制，超限会直接返回提示，不会静默排队。
    </p>

    <div class="upload-actions">
      <button
        class="primary-action"
        type="button"
        :disabled="!canStart"
        :aria-disabled="String(!canStart)"
        aria-describedby="start-hint"
        @click="onStart"
      >
        {{ uploading ? '上传中…' : '开始解析' }}
      </button>
      <span id="start-hint" class="muted">{{ startHint }}</span>
    </div>

    <p v-if="localError" class="error-text" role="alert">{{ localError }}</p>
    <p v-if="error" class="error-text" role="alert">{{ error }}</p>
  </section>
</template>

<script>
// 上传契约常量与纯校验函数（无 DOM 依赖，供 scripts/test-ai-import-ui.mjs import 校验）。
// 只有服务端写死、浏览器拦得住的两条契约在此硬拦：
// 文件数 ≤3（ImportJobService.MAX_FILES，static final）、
// 扩展名 ∈ xlsx/xls/pdf/docx（ImportJobService.ALLOWED_EXTENSIONS，static final 不可配）。
export const MAX_FILES = 3
export const ACCEPTED_EXTS = ['xlsx', 'xls', 'pdf', 'docx']
export const ACCEPT_ATTR = ACCEPTED_EXTS.map((ext) => `.${ext}`).join(',')
export const QUEUE_LIMIT = 8

// 大小上限全是服务端可配项，前端只作提示口径、绝不写死拦截，否则部署放宽后合法文件会被误拒：
// 单文件 —— spring.servlet.multipart.max-file-size 与 llm.quota.max-file-mb 默认都是 20MB
//（后者可由 LLM_QUOTA_MAXFILEMB 覆盖，但 >20MB 必须同步放开 multipart，见 application.yml 注释）；
// 一次上传合计 —— 传输层 spring.servlet.multipart.max-request-size 默认 21MB 先拦，
// 业务层 ImportJobService 再按 max(40MB, 单文件上限) 校验。
export const DEFAULT_MAX_FILE_MB = 20
export const DEFAULT_MAX_REQUEST_MB = 21
export const DEFAULT_MAX_TOTAL_MB = 40

/** 小写扩展名（不含点）；无扩展名返回空串 */
export function extOf(fileName) {
  const name = String(fileName == null ? '' : fileName)
  const dot = name.lastIndexOf('.')
  return dot < 0 || dot === name.length - 1 ? '' : name.slice(dot + 1).toLowerCase()
}

/** MB 文本，保留 1 位小数 */
export function fileSizeText(bytes) {
  return `${(Number(bytes || 0) / 1024 / 1024).toFixed(1)} MB`
}

/**
 * 单文件是否「确定会被服务端拒」：只判扩展名与空文件。
 * 返回 '' 表示允许提交；体积不在此判定（见 sizeWarningText，前端不硬拦）。
 */
export function fileRejectReason(file) {
  const ext = extOf(file && file.name)
  if (ext === 'doc') return '.doc 老格式不支持，请另存为 .docx'
  if (ACCEPTED_EXTS.indexOf(ext) < 0) return `不支持 .${ext || '?'} 格式`
  if (!(Number(file.size) > 0)) return '文件内容为空'
  return ''
}

/** 体积提示（只提示、不拦截）：超出服务端默认口径时说明以服务端返回为准 */
export function sizeWarningText(files) {
  const list = Array.from(files || [])
  if (!list.length) return ''
  const oversized = list.filter((file) => Number(file.size) > DEFAULT_MAX_FILE_MB * 1024 * 1024)
  if (oversized.length) {
    return `${oversized.map((file) => file.name).join('、')} 超过常见单文件口径 ${DEFAULT_MAX_FILE_MB}MB；上限由服务端配置，提交后以服务端返回为准。`
  }
  const totalBytes = list.reduce((sum, file) => sum + Number(file.size || 0), 0)
  if (totalBytes > DEFAULT_MAX_REQUEST_MB * 1024 * 1024) {
    return `已选文件合计 ${fileSizeText(totalBytes)}，超过常见上传请求口径 ${DEFAULT_MAX_REQUEST_MB}MB（业务层总上限取 max(${DEFAULT_MAX_TOTAL_MB}MB, 单文件上限)，两者都可由部署配置）；提交后以服务端返回为准。`
  }
  return ''
}

/**
 * 追加文件（保持已选顺序）：去重 + 数量上限 + 确定性格式拒收；体积不影响是否入列。
 * @returns {{ accepted: File[], rejected: Array<{name: string, reason: string}>, notice: string }}
 */
export function mergeFiles(existing, incoming) {
  const accepted = Array.isArray(existing) ? existing.slice() : []
  const rejected = []
  let notice = ''
  for (const file of Array.from(incoming || [])) {
    if (accepted.length >= MAX_FILES) {
      notice = `最多 ${MAX_FILES} 个文件，后面的未添加`
      break
    }
    const duplicated = accepted.some(
      (item) => item.name === file.name && item.size === file.size && item.lastModified === file.lastModified,
    )
    if (duplicated) continue
    const reason = fileRejectReason(file)
    if (reason) {
      rejected.push({ name: file.name, reason })
      continue
    }
    accepted.push(file)
  }
  return { accepted, rejected, notice }
}

</script>

<script setup>
// 屏1 上传：文件多选（1~3 个）+ 客户端预校验 + 已选清单/移除 + 隐私同意勾选。
// 真正的上传动作由父级发起（multipart POST /tournament-import/jobs，携带 consent=true）。
import { computed, ref } from 'vue'
// 上方 <script> 块与 <script setup> 会被编译进同一模块，故可直接引用其中的契约常量

const props = defineProps({
  uploading: { type: Boolean, default: false },
  error: { type: String, default: '' },
})

const emit = defineEmits(['start'])

// 模板只引用 setup 内可见的绑定，故把模块常量转成本地别名
const maxFiles = MAX_FILES
const defaultMaxFileMb = DEFAULT_MAX_FILE_MB
const defaultMaxRequestMb = DEFAULT_MAX_REQUEST_MB
const queueLimit = QUEUE_LIMIT
const acceptAttr = ACCEPT_ATTR

const files = ref([])
const rejected = ref([])
const consent = ref(false)
const dragging = ref(false)
const localError = ref('')

// 体积只提示不拦截：上限是服务端可配项，最终判定以服务端返回为准
const sizeWarning = computed(() => sizeWarningText(files.value))

const canStart = computed(() => files.value.length > 0 && consent.value && !props.uploading)
const startHint = computed(() => {
  if (props.uploading) return '正在上传，请稍候…'
  if (!consent.value) return '请先勾选隐私告知后再开始解析'
  if (!files.value.length) return '请先选择至少 1 个文件'
  return ''
})

function sizeText(bytes) {
  return fileSizeText(bytes)
}

function fileKey(item, index) {
  return `${item.name}-${item.size}-${index}`
}

function addFiles(list) {
  localError.value = ''
  const result = mergeFiles(files.value, list)
  files.value = result.accepted
  rejected.value = result.rejected
  if (result.notice) localError.value = result.notice
}

function onPick(event) {
  addFiles(event.target.files)
  event.target.value = ''
}

function onDrop(event) {
  dragging.value = false
  addFiles(event.dataTransfer && event.dataTransfer.files)
}

function removeFile(index) {
  files.value.splice(index, 1)
  rejected.value = []
  localError.value = ''
}

function onStart() {
  if (!canStart.value) return
  emit('start', { files: files.value.slice() })
}
</script>

<style scoped>
.dropzone {
  border: 2px dashed var(--line);
  background: var(--panel-strong);
  text-align: center;
  padding: 20px 12px;
  display: grid;
  gap: 10px;
  justify-items: center;
}
.dropzone.dragging {
  border-color: var(--accent);
}
.dropzone-title {
  margin: 0;
  font-size: 14px;
}
.file-input {
  font-size: 13px;
  max-width: 100%;
}
.file-input:disabled {
  opacity: 0.6;
}
.dropzone-hint {
  font-size: 12px;
  line-height: 1.6;
  margin: 0;
  max-width: 62ch;
}
.slots-line {
  margin: 10px 0 0;
  font-size: 12.5px;
}
.picked-list {
  list-style: none;
  margin: 8px 0 0;
  padding: 0;
  display: grid;
  gap: 6px;
}
.picked-file {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  font-size: 13px;
  border: 1px solid var(--line);
  background: var(--panel-strong);
  border-radius: 6px;
  padding: 6px 10px;
}
.picked-name {
  min-width: 0;
  overflow-wrap: anywhere;
}
.remove-action {
  flex: none;
  border: 1px solid var(--line);
  background: transparent;
  color: inherit;
  border-radius: 4px;
  padding: 4px 10px;
  font-size: 12px;
  cursor: pointer;
  min-height: 32px;
}
.remove-action:hover,
.remove-action:focus-visible {
  border-color: var(--accent);
  color: var(--accent);
}
.remove-action:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.warn-note {
  margin: 10px 0 0;
  font-size: 12.5px;
  line-height: 1.6;
  padding: 6px 10px;
  border-left: 3px solid var(--warn-gold, var(--accent));
  background: var(--warn-bg, rgba(var(--accent-rgb), 0.08));
}
.reject-note {
  margin: 10px 0 0;
  font-size: 12.5px;
  color: var(--warn-ink, var(--danger-soft));
  display: grid;
  gap: 2px;
}
.reject-item {
  display: block;
  overflow-wrap: anywhere;
}
.quota-line {
  margin: 10px 0 0;
  font-size: 12px;
  line-height: 1.6;
}
.privacy {
  border: 1px solid var(--line);
  background: var(--panel-strong);
  padding: 10px 12px;
  margin-top: 12px;
}
.privacy h3 {
  margin: 0 0 6px;
  font-size: 14px;
}
.privacy-text {
  margin: 0 0 8px;
  font-size: 13px;
  line-height: 1.7;
}
.consent-line {
  display: inline-flex;
  align-items: flex-start;
  gap: 8px;
  font-size: 13px;
  line-height: 1.6;
  cursor: pointer;
}
.consent-line input {
  margin-top: 3px;
  width: 16px;
  height: 16px;
  flex: none;
}
.upload-actions {
  margin-top: 12px;
  display: flex;
  gap: 12px;
  align-items: center;
  flex-wrap: wrap;
}
#start-hint {
  font-size: 12.5px;
}

@media (max-width: 640px) {
  .dropzone {
    padding: 16px 10px;
  }
  .picked-file {
    align-items: flex-start;
    flex-direction: column;
    gap: 6px;
  }
  .upload-actions {
    align-items: stretch;
    flex-direction: column;
  }
  .upload-actions .primary-action {
    width: 100%;
  }
}
</style>