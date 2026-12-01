<template>
  <div class="app-shell import-shell">
    <header class="app-header">
      <RouterLink class="brand-link" to="/lobby">
        <strong>Eunomia</strong>
      </RouterLink>
      <nav class="app-nav">
        <RouterLink to="/lobby">赛事大厅</RouterLink>
        <RouterLink to="/create">创建比赛</RouterLink>
        <RouterLink to="/ai-import" aria-current="page">AI 一键建赛</RouterLink>
      </nav>
      <div class="account-area">
        <ThemeSwitcher />
        <div class="user-pill">{{ profile?.nickname || '工作台用户' }}</div>
        <button class="ghost-action small" type="button" @click="logout">退出登录</button>
      </div>
    </header>

    <main class="content">
      <header class="import-intro"><div><p class="intro-label">赛事工作台</p><h1>AI 一键建赛</h1><p class="muted intro-line">上传秩序册或名单，核对识别内容，再创建比赛。中途离开也可以继续。</p></div><a class="secondary-action" href="#my-import-drafts">我的草稿 ↓</a></header>

      <!-- V35 资格门：未开通账号不渲染上传/进度，只留说明与「我的草稿」（历史草稿仍可处理，不丢数据） -->
      <p v-if="aiImportLocked" class="entry-locked" role="status">该功能按账号开放，当前账号暂未开通 AI 一键建赛资格。</p>

      <template v-else>
      <ol class="flow" aria-label="建赛流程">
        <li :class="flowClass('upload')" :aria-current="step === 'upload' ? 'step' : undefined">① 上传秩序册</li>
        <li :class="flowClass('progress')" :aria-current="step === 'progress' ? 'step' : undefined">② 解析进度</li>
        <li :class="flowClass('review')">③ 复核并建赛</li>
      </ol>

      <p v-if="resumeNote" class="error-text" role="alert">{{ resumeNote }}</p>
      <p v-else-if="hydrating" class="muted">正在接回上次的解析任务…</p>

      <UploadStep
        v-if="step === 'upload'"
        :uploading="uploading || hydrating"
        :error="uploadError"
        @start="onStart"
      />

      <ProgressStep
        v-else-if="step === 'progress' && job"
        :job="job"
        :resumed="resumed"
        @done="onJobDone"
        @restart="restart"
      />
      </template>

      <DraftListPanel
        class="draft-list-panel"
        :drafts="drafts"
        :loading="draftsLoading"
        :error="draftsError"
        @refresh="loadDrafts"
      />
    </main>
  </div>
</template>

<script>
// jobId 接回用的纯逻辑（无 DOM 依赖，供 scripts/test-ai-import-ui.mjs import 校验）。
// 接回口径：URL 查询参数 ?job=<id> 优先（可分享/收藏，服务端按登录账号鉴权，非本人任务会明确报错），
// 其次是按账号隔离的 localStorage 记录（同浏览器换号不会读到别人的任务号）。
export const JOB_STORAGE_KEY = 'scoring_ai_import_job_v1'
// 本地记录只在有效期内用于接回（超期由服务端判定，不本地猜状态）
export const JOB_RECORD_TTL_MS = 24 * 60 * 60 * 1000

/** 路由 query.job（string | string[] | null）→ 合法任务号字符串，否则 null */
export function normalizeJobIdParam(value) {
  const raw = Array.isArray(value) ? value[value.length - 1] : value
  const text = String(raw == null ? '' : raw).trim()
  return /^\d{1,19}$/.test(text) ? text : null
}

/** localStorage 原文 → { userId, jobId, savedAt }；结构不合法返回 null */
export function parseStoredJobRecord(raw) {
  if (!raw) return null
  let data = raw
  if (typeof data === 'string') {
    try {
      data = JSON.parse(data)
    } catch (_) {
      return null
    }
  }
  if (!data || typeof data !== 'object') return null
  const userId = typeof data.userId === 'string' ? data.userId : ''
  const jobId = normalizeJobIdParam(data.jobId)
  const savedAt = Number(data.savedAt)
  if (!userId || !jobId || !Number.isFinite(savedAt) || savedAt <= 0) return null
  return { userId, jobId, savedAt }
}

/**
 * 取当前账号可接回的任务号：账号必须与记录一致，且记录未超本地有效期。
 * @param raw localStorage 原文（可为 null）
 * @param userId fetchMe 返回的当前账号 id
 * @param nowMs 当前时间
 */
export function storedJobIdFor(raw, userId, nowMs) {
  const record = parseStoredJobRecord(raw)
  if (!record || !userId) return null
  if (record.userId !== String(userId)) return null
  if (Number(nowMs) - record.savedAt > JOB_RECORD_TTL_MS) return null
  return record.jobId
}

/** 写盘前的序列化（异常由调用方 try/catch） */
export function serializeStoredJobRecord(userId, jobId, savedAt) {
  return JSON.stringify({ userId: String(userId || ''), jobId: normalizeJobIdParam(jobId), savedAt })
}
</script>

<script setup>
// AI 一键建赛首页（屏1 上传 + 屏2 进度）+「我的草稿」续办列表。
// 屏3 复核 / 屏4 成功在独立路由 /ai-import/drafts/:id（AiImportReviewView）。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import UploadStep from '../components/ai-import/UploadStep.vue'
import ProgressStep from '../components/ai-import/ProgressStep.vue'
import DraftListPanel from '../components/ai-import/DraftListPanel.vue'
import ThemeSwitcher from '../components/ThemeSwitcher.vue'
import { clearToken, createImportJob, fetchImportDrafts, fetchImportJob, fetchMe } from '../services/api'

const route = useRoute()
const router = useRouter()

const step = ref('upload')
const job = ref(null)
const resumed = ref(false)
const hydrating = ref(false)
const resumeNote = ref('')
const uploading = ref(false)
const uploadError = ref('')
const drafts = ref([])
const draftsLoading = ref(false)
const draftsError = ref('')
const profile = ref(null)

/** V35 资格门：/users/me 未回传 aiImportEnabled=true 一律视为未开通（与后端「全员默认无资格」一致）；
 *  此处只是展示层拦截，后端 POST /tournament-import/jobs 仍会 403 兜底。 */
const aiImportLocked = computed(() => !profile.value?.aiImportEnabled)

function flowClass(name) {
  const order = { upload: 0, progress: 1, review: 2 }
  const active = step.value === 'upload' ? 0 : step.value === 'progress' ? 1 : 2
  if (order[name] < active) return 'flow-done'
  if (order[name] === active) return 'flow-active'
  return 'flow-todo'
}

function readStoredRecord() {
  try {
    return localStorage.getItem(JOB_STORAGE_KEY)
  } catch (_) {
    return null
  }
}

function rememberJob(jobId) {
  const userId = profile.value?.id
  if (!userId || !jobId) return
  try {
    localStorage.setItem(JOB_STORAGE_KEY, serializeStoredJobRecord(userId, jobId, Date.now()))
  } catch (_) {
    // 隐私模式写不进：URL 里的 ?job= 仍可接回
  }
}

function forgetJob() {
  try {
    localStorage.removeItem(JOB_STORAGE_KEY)
  } catch (_) {
    // 写不删即可，主流程不受影响
  }
}

/** 把当前任务号同步到地址栏，保证刷新后能接回 */
let alive=true
onBeforeUnmount(()=>{alive=false})
async function syncJobQuery(jobId) {
  if(!alive)return
  const query = { ...route.query }
  if (jobId) query.job = String(jobId)
  else delete query.job
  await router.replace({ path: '/ai-import', query }).catch(() => {})
}

async function loadDrafts() {
  draftsLoading.value = true
  draftsError.value = ''
  try {
    drafts.value = (await fetchImportDrafts()) || []
  } catch (error) {
    drafts.value = []
    draftsError.value = error?.message || '未知错误'
  } finally {
    draftsLoading.value = false
  }
}

async function onStart({ files }) {
  if (uploading.value || hydrating.value || aiImportLocked.value) return
  uploadError.value = ''
  resumeNote.value = ''
  uploading.value = true
  try {
    const vo = await createImportJob(files, true)
    if(!alive)return
    job.value = vo
    resumed.value = false
    step.value = 'progress'
    rememberJob(vo?.id)
    await syncJobQuery(vo?.id)
  } catch (error) {
    uploadError.value = error?.message || '上传失败，请重试'
  } finally {
    uploading.value = false
  }
}

function goReview(draftId) {
  if(!alive)return
  forgetJob()
  router.push(`/ai-import/drafts/${draftId}`)
}

// 先清掉地址栏的 ?job=，再跳复核页：否则 replace 可能在跳转后执行，把用户又带回本页
async function onJobDone(draftId) {
  await syncJobQuery(null)
  goReview(draftId)
}

async function restart() {
  step.value = 'upload'
  job.value = null
  resumed.value = false
  uploadError.value = ''
  forgetJob()
  await syncJobQuery(null)
  loadDrafts()
}

/** 按任务号接回：命中终态也交给 ProgressStep 统一处理（它会自动跳转或停在失败分支） */
async function resumeJob(jobId) {
  hydrating.value = true
  resumeNote.value = ''
  try {
    const vo = await fetchImportJob(jobId)
    if(!alive)return
    if (!vo || vo.id == null) throw new Error('任务不存在或已被清理')
    job.value = vo
    resumed.value = true
    step.value = 'progress'
    rememberJob(vo.id)
    if (normalizeJobIdParam(route.query.job) !== String(vo.id)) await syncJobQuery(vo.id)
  } catch (error) {
    step.value = 'upload'
    job.value = null
    forgetJob()
    await syncJobQuery(null)
    resumeNote.value = `任务 ${jobId} 未能接回：${error?.message || '未知错误'}。可重新上传，或在下方「我的草稿」继续已生成的草稿。`
  } finally {
    hydrating.value = false
  }
}

function logout() {
  forgetJob()
  clearToken()
  router.replace('/login')
}

onMounted(async () => {
  loadDrafts()
  try {
    profile.value = await fetchMe()
  } catch (_) {
    // 昵称展示失败可忽略；接回判定退回到「只认 URL 任务号」
  }
  const fromUrl = normalizeJobIdParam(route.query.job)
  const fromStore = storedJobIdFor(readStoredRecord(), profile.value?.id, Date.now())
  const candidate = fromUrl || fromStore
  if (alive && !uploading.value && step.value === 'upload' && candidate && !aiImportLocked.value) await resumeJob(candidate)
})
</script>

<style scoped>
.import-intro {display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:12px; margin:0 0 20px}.import-intro h1{font-size:clamp(1.6rem,3vw,2.2rem);margin:0 0 6px;color:var(--heading)}.intro-label{margin:0 0 3px;font-size:.78rem;font-weight:700;letter-spacing:.08em;color:var(--accent)}.import-intro .intro-line{margin:0}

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
.intro-line {
  margin: 0 0 12px;
  font-size: 13px;
  line-height: 1.7;
}
.flow {
  list-style: none;
  margin: 0 0 14px;
  padding: 0;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 12.5px;
}
.flow li {
  border: 1px solid var(--line);
  border-radius: 999px;
  padding: 3px 10px;
  background: var(--panel-strong);
}
.flow-active {
  border-color: var(--accent);
  color: var(--accent);
  font-weight: 700;
}
.flow-done {
  border-color: var(--success);
  color: var(--success);
}
.flow-todo {
  color: var(--muted);
}
.draft-list-panel {
  margin-top: 16px;
}
.entry-locked {
  margin: 0 0 16px;
  padding: 12px 16px;
  border: 1px solid var(--line);
  border-left: 3px solid var(--muted);
  border-radius: 8px;
  background: var(--panel-strong);
  color: var(--muted);
  font-size: 14px;
  line-height: 1.6;
}
@media (max-width: 640px) {
  .flow li {
    flex: 1 1 auto;
    text-align: center;
  }
}
</style>