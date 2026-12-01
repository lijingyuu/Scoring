<template>
  <main class="auth-shell">
    <section class="auth-panel">
      <div>
        <p class="eyebrow">Eunomia 运维后台</p>
        <h1>运维登录</h1>
        <p class="muted">仅供项目管理员自查数据与排障，普通用户请返回用户站。</p>
      </div>

      <form class="form-stack" @submit.prevent="submit">
        <label>
          <span>用户名</span>
          <input v-model.trim="form.username" autocomplete="username" placeholder="运维管理员用户名" />
        </label>
        <label>
          <span>密码</span>
          <input v-model="form.password" type="password" autocomplete="current-password" placeholder="运维管理员密码" />
        </label>
        <label class="inline-toggle">
          <input v-model="form.rememberMe" type="checkbox" />
          <span>记住我</span>
        </label>

        <p v-if="error" class="error-text">{{ error }}</p>
        <button class="primary-action" :disabled="loading">
          {{ loading ? '登录中...' : '登录运维后台' }}
        </button>
        <RouterLink class="secondary-link" to="/lobby">返回用户站</RouterLink>
      </form>
    </section>
  </main>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { RouterLink, useRouter } from 'vue-router'
import { opsLogin, setOpsToken } from '../../services/opsApi'

const router = useRouter()
const loading = ref(false)
const error = ref('')
const form = reactive({
  username: '',
  password: '',
  rememberMe: false,
})

async function submit() {
  error.value = ''
  loading.value = true
  try {
    const data = await opsLogin(form.username, form.password, form.rememberMe)
    setOpsToken(data.token)
    router.replace('/ops')
  } catch (err) {
    error.value = err?.message || '登录失败'
  } finally {
    loading.value = false
  }
}
</script>
