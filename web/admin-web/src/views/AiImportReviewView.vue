<template>
  <div class="app-shell import-shell">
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
      <section v-if="loadError" class="panel" role="alert">
        <h1>未能打开草稿</h1>
        <p>{{ loadError }}</p>
        <button class="secondary-action" @click="loadDraft">重试</button>
        <RouterLink to="/ai-import">返回我的草稿</RouterLink>
      </section>
      <p v-else-if="!detail" class="muted">加载草稿…</p>
      <ReviewBoard v-else :key="draftId" ref="board" :draft-id="draftId" :detail="detail" />
    </main>
  </div>
</template>

<script setup>
// AI 一键建赛复核页（独立路由，屏3/屏4）：拉取草稿详情后交给 ReviewBoard。
import { computed, onMounted, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import ReviewBoard from '../components/ai-import/ReviewBoard.vue'
import ThemeSwitcher from '../components/ThemeSwitcher.vue'
import { clearToken, fetchImportDraft, fetchMe } from '../services/api'

const route = useRoute()
const router = useRouter()

const draftId = computed(() => route.params.id)
const board = ref(null)
const detail = ref(null)
const loadError = ref('')
const profile = ref(null)

async function loadDraft() {
  const id = draftId.value
  detail.value = null
  loadError.value = ''
  try {
    const loaded = await fetchImportDraft(id)
    if (id === draftId.value) detail.value = loaded
  } catch (err) {
    if (id === draftId.value) loadError.value = err?.message || '草稿加载失败'
  }
}
watch(draftId, loadDraft, { immediate: true })
onMounted(async () => {
  try {
    profile.value = await fetchMe()
  } catch (_) {
    // 资料展示失败可忽略
  }
})

async function logout() {
  if (board.value && !(await board.value.prepareToLeave())) return
  clearToken()
  router.replace('/login')
}
</script>
