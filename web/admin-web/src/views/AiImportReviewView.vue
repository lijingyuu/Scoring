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
      <p v-if="loadError" class="error-text">{{ loadError }}</p>
      <p v-else-if="!detail" class="muted">加载草稿…</p>
      <ReviewBoard
        v-else
        :draft-id="draftId"
        :detail="detail"
      />
    </main>
  </div>
</template>

<script setup>
// AI 一键建赛复核页（独立路由，屏3/屏4）：拉取草稿详情后交给 ReviewBoard。
import { onMounted, ref } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import ReviewBoard from '../components/ai-import/ReviewBoard.vue'
import ThemeSwitcher from '../components/ThemeSwitcher.vue'
import { clearToken, fetchImportDraft, fetchMe } from '../services/api'

const route = useRoute()
const router = useRouter()

const draftId = route.params.id
const detail = ref(null)
const loadError = ref('')
const profile = ref(null)

onMounted(async () => {
  try {
    detail.value = await fetchImportDraft(draftId)
  } catch (err) {
    loadError.value = err?.message || '草稿加载失败'
  }
  try {
    profile.value = await fetchMe()
  } catch (_) {
    // 资料展示失败可忽略
  }
})

function logout() {
  clearToken()
  router.replace('/login')
}
</script>
