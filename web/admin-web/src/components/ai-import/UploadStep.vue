<template>
  <section class="panel upload-step">
    <h2>上传秩序册与名单</h2>
    <div
      class="dropzone"
      :class="{ dragging }"
      @dragover.prevent="dragging = true"
      @dragleave.prevent="dragging = false"
      @drop.prevent="onDrop"
    >
      <div>{{ dragging ? '松开以选择文件' : '拖拽文件到此处，或' }}</div>
      <input
        class="file-input"
        type="file"
        accept=".xlsx,.xls,.pdf,.docx"
        multiple
        :disabled="uploading"
        @change="onPick"
      />
      <div class="muted dropzone-hint">可上传秩序册 + 名单共 1~3 个文件；支持 Excel（.xlsx/.xls）、文字版 PDF 与 DOCX；单文件 ≤ 20MB、总大小 ≤ 40MB、PDF ≤ 60 页</div>
    </div>
    <ul v-if="files.length" class="picked-list">
      <li v-for="(item, index) in files" :key="`${item.name}-${item.size}-${index}`" class="picked-file">
        <span>已选择：<b>{{ item.name }}</b> <span class="muted">（{{ (item.size / 1024 / 1024).toFixed(1) }} MB）</span></span>
        <button class="remove-action" type="button" :disabled="uploading" @click="removeFile(index)">移除</button>
      </li>
    </ul>
    <p class="muted quota-line">今日解析配额单用户限次 · 单用户单并发 · 排队上限 8 · 预计耗时 1–3 分钟；超限由服务端提示。</p>

    <div class="privacy">
      <h3>隐私与合规告知</h3>
      <p class="privacy-text">
        为生成赛事草稿，系统会将文件中<b>姓名与球衣号码</b>发送至第三方大模型服务用于抽取；
        班级、学号、证件号等字段在校验层前剥离，不发送。原始文件与草稿在 <b>7 天后自动删除</b>，
        期间可随时在「我的草稿」中查看。未满 14 周岁参赛者的个人信息属敏感个人信息，上传即表示已取得监护人同意。
      </p>
      <label class="consent-line">
        <input v-model="consent" type="checkbox" />
        我已阅读并同意上述告知，且确认有权处理本文件中的个人信息
      </label>
    </div>

    <div class="upload-actions">
      <button class="primary-action" type="button" :disabled="!canStart" @click="$emit('start', { files })">
        {{ uploading ? '上传中…' : '开始解析' }}
      </button>
      <span v-if="!consent" class="muted">请先勾选隐私告知（未勾选时按钮禁用）</span>
    </div>
    <p v-if="localError" class="error-text">{{ localError }}</p>
    <p v-if="error" class="error-text">{{ error }}</p>
  </section>
</template>

<script setup>
// 屏1 上传：文件多选（1~3 个）+ 文件列表/移除 + 隐私同意勾选；上传动作由父级发起（multipart POST jobs）。
import { computed, ref } from 'vue'

const props = defineProps({
  uploading: { type: Boolean, default: false },
  error: { type: String, default: '' },
})

const emit = defineEmits(['start'])

const MAX_FILES = 3
const files = ref([])
const consent = ref(false)
const dragging = ref(false)
const localError = ref('')

const canStart = computed(() => files.value.length > 0 && consent.value && !props.uploading)

function addFiles(list) {
  localError.value = ''
  for (const file of Array.from(list || [])) {
    if (files.value.length >= MAX_FILES) {
      localError.value = `最多上传 ${MAX_FILES} 个文件`
      break
    }
    const duplicated = files.value.some(
      (item) => item.name === file.name && item.size === file.size && item.lastModified === file.lastModified,
    )
    if (!duplicated) files.value.push(file)
  }
}

function onPick(event) {
  addFiles(event.target.files)
  event.target.value = ''
}

function onDrop(event) {
  dragging.value = false
  addFiles(event.dataTransfer?.files)
}

function removeFile(index) {
  files.value.splice(index, 1)
  localError.value = ''
}
</script>

<style scoped>
.dropzone {
  border: 2px dashed var(--line);
  background: var(--panel-strong);
  text-align: center;
  padding: 24px 12px;
  display: grid;
  gap: 10px;
  justify-items: center;
}
.dropzone.dragging {
  border-color: var(--accent);
}
.file-input {
  font-size: 13px;
}
.dropzone-hint {
  font-size: 12px;
}
.picked-list {
  list-style: none;
  margin: 10px 0 0;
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
}
.remove-action {
  border: 1px solid var(--line);
  background: transparent;
  color: inherit;
  border-radius: 4px;
  padding: 2px 8px;
  font-size: 12px;
  cursor: pointer;
}
.remove-action:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.quota-line {
  margin: 6px 0 0;
  font-size: 12px;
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
  line-height: 1.6;
}
.consent-line {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
}
.upload-actions {
  margin-top: 12px;
  display: flex;
  gap: 12px;
  align-items: center;
  flex-wrap: wrap;
}
</style>
