<template>
  <div class="app-shell">
    <header class="app-header">
      <RouterLink class="brand-link" to="/ops">
        <strong>Eunomia 运维后台</strong>
      </RouterLink>
      <nav class="app-nav">
        <!-- 总览仅在精确 /ops 高亮，避免在全部子路由下常亮 -->
        <RouterLink to="/ops" active-class="ops-nav-noop" exact-active-class="router-link-active">总览</RouterLink>
        <RouterLink to="/ops/users">用户</RouterLink>
        <RouterLink to="/ops/tournaments">赛事</RouterLink>
        <RouterLink to="/ops/ai/jobs">AI 任务</RouterLink>
        <RouterLink to="/ops/trash">回收站</RouterLink>
        <RouterLink to="/ops/audit">审计</RouterLink>
      </nav>
      <div class="account-area">
        <span class="user-pill">{{ adminName || '管理员' }}</span>
        <button class="ghost-action small" @click="showPasswordForm = !showPasswordForm">修改密码</button>
        <button class="secondary-action small" :disabled="loggingOut" @click="logout">退出</button>
      </div>
    </header>

    <!-- 改密成功后旧 token 立即失效（契约），清 token 回运维登录页 -->
    <section v-if="showPasswordForm" class="panel password-panel">
      <form class="form-stack" @submit.prevent="changePassword">
        <div class="panel-head">
          <h2>修改密码</h2>
          <button type="button" class="ghost-action small" @click="showPasswordForm = false">收起</button>
        </div>
        <label>
          <span>旧密码</span>
          <input v-model="passwordForm.oldPassword" type="password" autocomplete="current-password" />
        </label>
        <label>
          <span>新密码</span>
          <input v-model="passwordForm.newPassword" type="password" autocomplete="new-password" placeholder="8-72 位" />
        </label>
        <p v-if="passwordError" class="error-text">{{ passwordError }}</p>
        <button class="primary-action" :disabled="changingPassword">
          {{ changingPassword ? '提交中...' : '确认修改' }}
        </button>
      </form>
    </section>

    <main class="content">
      <RouterView />
    </main>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { RouterLink, RouterView, useRouter } from 'vue-router'
import { clearOpsToken, opsChangePassword, opsLogout, opsMe } from '../../services/opsApi'

const router = useRouter()
const adminName = ref('')
const showPasswordForm = ref(false)
const passwordError = ref('')
const changingPassword = ref(false)
const loggingOut = ref(false)
const passwordForm = reactive({
  oldPassword: '',
  newPassword: '',
})

onMounted(async () => {
  try {
    const me = await opsMe()
    adminName.value = me?.username || ''
  } catch (_) {
    // 401 已由统一处理器清 token 跳登录页；其余错误不打断页面
  }
})

async function changePassword() {
  passwordError.value = ''
  changingPassword.value = true
  try {
    await opsChangePassword(passwordForm.oldPassword, passwordForm.newPassword)
    clearOpsToken()
    router.replace('/ops/login')
  } catch (err) {
    passwordError.value = err?.message || '修改失败'
  } finally {
    changingPassword.value = false
  }
}

async function logout() {
  loggingOut.value = true
  try {
    await opsLogout()
  } catch (_) {
    // 无论后端结果如何都回运维登录页
  }
  clearOpsToken()
  router.replace('/ops/login')
}
</script>

<style scoped>
.password-panel {
  max-width: 420px;
  margin: 16px 32px 0;
}
</style>
