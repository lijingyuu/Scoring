<template>
  <div class="app-shell">
    <header class="app-header">
      <RouterLink class="brand-link" to="/lobby">
        <strong>Eunomia</strong>
      </RouterLink>
      <nav class="app-nav">
        <RouterLink to="/lobby">赛事大厅</RouterLink>
        <RouterLink to="/create">创建比赛</RouterLink>
        <RouterLink to="/ai-import">AI 一键建赛</RouterLink>
      </nav>
      <div class="account-area">
        <ThemeSwitcher />
        <div class="user-pill">{{ profile?.nickname || '工作台用户' }}</div>
        <button class="ghost-action small" @click="logout">退出登录</button>
      </div>
    </header>

    <main class="content">
      <p class="muted intro-line">
        上传秩序册 → AI 抽取赛制与名单 → 复核确认 → 一键建赛。全程约 1–3 分钟，复核页自动保存草稿，7 天内可续核。
      </p>

      <UploadStep
        v-if="step === 'upload'"
        :uploading="uploading"
        :error="uploadError"
        @start="onStart"
      />

      <ProgressStep
        v-else-if="step === 'progress' && job"
        :job="job"
        @done="onJobDone"
        @restart="restart"
      />

      <DraftListPanel class="draft-list-panel" :drafts="drafts" @refresh="loadDrafts" />
    </main>
  </div>
</template>

<script setup>
// AI 一键建赛向导（屏1 上传 + 屏2 进度轮询）+「我的草稿」续核列表。
// 屏3 复核页与屏4 成功屏在独立路由 /ai-import/drafts/:id（AiImportReviewView）。
import { onMounted, ref } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import UploadStep from '../components/ai-import/UploadStep.vue'
import ProgressStep from '../components/ai-import/ProgressStep.vue'
import DraftListPanel from '../components/ai-import/DraftListPanel.vue'
import ThemeSwitcher from '../components/ThemeSwitcher.vue'
import { clearToken, createImportJob, fetchImportDrafts, fetchMe } from '../services/api'

const router = useRouter()

const step = ref('upload')
const job = ref(null)
const uploading = ref(false)
const uploadError = ref('')
const drafts = ref([])
const profile = ref(null)

async function loadDrafts() {
  try {
    drafts.value = (await fetchImportDrafts()) || []
  } catch (err) {
    // 草稿列表失败不阻塞上传主流程
    uploadError.value = err?.message || '草稿列表加载失败'
  }
}

async function onStart({ files }) {
  uploadError.value = ''
  uploading.value = true
  try {
    job.value = await createImportJob(files, true)
    step.value = 'progress'
  } catch (err) {
    uploadError.value = err?.message || '上传失败'
  } finally {
    uploading.value = false
  }
}

function onJobDone(draftId) {
  router.push(`/ai-import/drafts/${draftId}`)
}

function restart() {
  step.value = 'upload'
  job.value = null
}

function logout() {
  clearToken()
  router.replace('/login')
}

onMounted(async () => {
  loadDrafts()
  try {
    profile.value = await fetchMe()
  } catch (_) {
    // 资料展示失败可忽略
  }
})
</script>

<style scoped>
.intro-line {
  margin: 0 0 14px;
  font-size: 13px;
}
.draft-list-panel {
  margin-top: 16px;
}
</style>
