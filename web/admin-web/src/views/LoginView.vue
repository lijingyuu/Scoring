<template>
  <main class="auth-shell">
    <div class="auth-window">
      <section class="intro">
        <div class="brand-link"><img src="/eunomia.svg" width="38" height="38" alt=""><strong>Eunomia</strong></div>
        <h1>赛事工作台</h1>
        <p>编排赛程、管理队伍、核对赛果。<br>现场执裁与计分，请使用微信小程序。</p>
      </section>
      <section class="auth-panel">
        <h2>{{ mode === 'register' ? '创建账号' : '登录工作台' }}</h2>

        <div class="tabs three-tabs" role="group" aria-label="登录或注册">
          <button :disabled="loading" :aria-pressed="mode === 'wechat'" :class="{ active: mode === 'wechat' }" @click="switchMode('wechat')">微信扫码</button>
          <button :disabled="loading" :aria-pressed="mode === 'login'" :class="{ active: mode === 'login' }" @click="switchMode('login')">账号登录</button>
          <button :disabled="loading" :aria-pressed="mode === 'register'" :class="{ active: mode === 'register' }" @click="switchMode('register')">注册</button>
        </div>

        <div v-if="mode === 'wechat'" class="qr-panel" aria-live="polite">
          <div class="qr-box">
            <img v-if="qrImage" :src="qrImage" alt="微信小程序码" class="qr-image" />
            <div v-else class="qr-placeholder">生成中...</div>
            <button v-if="maskState" class="qr-mask" @click="startQrLogin">
              <span>{{ maskTitle }}</span>
              <span class="qr-refresh">{{ maskAction }}</span>
            </button>
          </div>

          <p v-if="qrPhase === 'scanned'" class="qr-hint scanned">
            <img v-if="scannedAvatar" :src="scannedAvatar" class="scanned-avatar" alt="" />
            <span>{{ scannedNickname ? `${scannedNickname} 已扫码` : '已扫码' }}，请在手机上点击「确认授权」</span>
          </p>
          <p v-else class="qr-hint">请使用微信「扫一扫」扫描上方小程序码</p>

          <p v-if="error" class="error-text" role="alert">{{ error }}</p>
          <p class="muted qr-tip">扫码确认后将以你的小程序账号登录，两端数据互通；还没有账号则会自动创建。</p>
        </div>

        <form v-else class="form-stack" @submit.prevent="submit">
          <p class="phone-note" v-if="mode === 'login'">仅使用微信登录过？请在另一台设备打开工作台，用微信扫码进入原账号。新注册的账号不会合并原赛事。</p>
          <label>
            <span>用户名</span>
            <input v-model.trim="form.username" autocomplete="username" required placeholder="3–32 位字母、数字或下划线" />
          </label>
          <div class="password">
            <label for="password">密码</label>
            <input id="password" v-model="form.password" :autocomplete="mode === 'login' ? 'current-password' : 'new-password'" :type="revealed ? 'text' : 'password'" required placeholder="至少 6 位" />
            <button type="button" :aria-label="revealed ? '隐藏密码' : '显示密码'" @click="revealed = !revealed">
              <UiIcon :name="revealed ? 'hide' : 'eye'" />
            </button>
          </div>
          <label v-if="mode === 'register'">
            <span>昵称</span>
            <input v-model.trim="form.nickname" autocomplete="nickname" placeholder="用于显示创建者资料" />
          </label>

          <p v-if="error" class="error-text" role="alert">{{ error }}</p>
          <button class="primary-action" :disabled="loading">
            {{ loading ? '处理中...' : mode === 'login' ? '登录工作台' : '创建账号' }}
          </button>
        </form>
      </section>
    </div>
  </main>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import UiIcon from '../components/UiIcon.vue'
import { fetchMe, passwordLogin, pcLoginStatus, pcQrCode, register, setToken } from '../services/api'

const POLL_INTERVAL_MS = 1500

const router = useRouter()
const mode = ref(window.matchMedia('(max-width: 599px)').matches ? 'login' : 'wechat')
const loading = ref(false)
const revealed = ref(false)
const error = ref('')
const form = reactive({
  username: '',
  password: '',
  nickname: '',
})

// 微信扫码登录状态
const qrImage = ref('')
const qrTicket = ref('')
const qrPhase = ref('') // '' 生成中 | 'created' 待扫码 | 'scanned' 已扫码待确认
// 遮罩态：'' 无 | 'expired' 票据过期 | 'failed' 出码失败 | 'consumed' 授权响应丢失
const maskState = ref('')
const scannedNickname = ref('')
const scannedAvatar = ref('')
let pollTimer = null
// 代数守卫：新一轮出码/切 tab/卸载都会自增，在途的旧请求与旧轮询凭代数比对后作废，
// 防止快速切换 tab 时两个在途出码请求各挂一个 interval（后者覆盖引用，前者泄漏）
let qrGeneration = 0

const maskTitle = computed(() => ({
  failed: '二维码生成失败',
  expired: '二维码已过期',
  consumed: '登录已失效',
}[maskState.value] || ''))
const maskAction = computed(() => (maskState.value === 'failed' ? '点击重试' : '点击刷新'))

onMounted(() => {
  if (mode.value === 'wechat') {
    startQrLogin()
  }
})

onUnmounted(invalidateQrFlow)

function invalidateQrFlow() {
  qrGeneration++
  stopPolling()
}

function switchMode(next) {
  if (mode.value === next || loading.value) return
  revealed.value = false
  mode.value = next
  error.value = ''
  if (next === 'wechat') {
    startQrLogin()
  } else {
    invalidateQrFlow()
  }
}

async function startQrLogin() {
  const gen = ++qrGeneration
  stopPolling()
  qrImage.value = ''
  qrTicket.value = ''
  qrPhase.value = ''
  maskState.value = ''
  scannedNickname.value = ''
  scannedAvatar.value = ''
  error.value = ''
  try {
    const data = await pcQrCode()
    if (gen !== qrGeneration) return
    qrTicket.value = data.ticket
    qrImage.value = data.qrImage
    qrPhase.value = 'created'
    pollTimer = setInterval(() => {
      if (gen !== qrGeneration) {
        stopPolling()
        return
      }
      pollStatus()
    }, POLL_INTERVAL_MS)
  } catch (err) {
    if (gen !== qrGeneration) return
    maskState.value = 'failed'
    error.value = err?.message || '二维码生成失败，请稍后重试'
  }
}

async function pollStatus() {
  if (!qrTicket.value || maskState.value) return
  const gen = qrGeneration
  try {
    const data = await pcLoginStatus(qrTicket.value)
    if (gen !== qrGeneration) return
    if (data.status === 'SCANNED') {
      qrPhase.value = 'scanned'
      scannedNickname.value = data.nickname || ''
      scannedAvatar.value = data.avatarUrl || ''
      return
    }
    if (data.status === 'EXPIRED') {
      stopPolling()
      maskState.value = 'expired'
      return
    }
    if (data.status === 'CONSUMED') {
      // token 一次性下发，若拿到 token 的那一次响应在网络层丢失则不可恢复，
      // 不能停留在此等它变成 EXPIRED（最长卡 3 分钟），直接引导刷新重新扫码
      stopPolling()
      maskState.value = 'consumed'
      return
    }
    if (data.status === 'CONFIRMED' && data.token) {
      stopPolling()
      qrGeneration++
      setToken(data.token)
      await fetchMe()
      router.replace('/lobby')
    }
    // CREATED → 继续轮询
  } catch (_) {
    // 网络波动不打断轮询，等下一拍
  }
}

function stopPolling() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

async function submit() {
  error.value = ''
  loading.value = true
  try {
    const payload = {
      username: form.username,
      password: form.password,
      ...(mode.value === 'register' ? { nickname: form.nickname } : {}),
    }
    const data = mode.value === 'register'
      ? await register(payload)
      : await passwordLogin(payload)
    setToken(data.token)
    await fetchMe()
    router.replace('/lobby')
  } catch (err) {
    error.value = err?.message || '操作失败'
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.phone-note { display:none; }
@media(max-width:599px) {
  .phone-note { display:block; color:var(--muted); font-size:13px; }
  .auth-panel .three-tabs button { height:44px; }
  .auth-panel .primary-action { min-height:48px; }
}
.auth-shell {
  min-height: 100dvh;
  display: grid;
  place-items: center;
  padding: clamp(20px, 5vw, 70px);
  background: radial-gradient(ellipse at 10% 0%, rgba(var(--accent-rgb), .09), transparent 60%), var(--bg);
}
.auth-window {
  width: min(100%, 1050px);
  display: grid;
  grid-template-columns: 1.1fr 1fr;
  border-radius: 24px;
  background: var(--panel-solid);
  box-shadow: 0 18px 64px rgba(4, 51, 37, .12);
  overflow: hidden;
}
.intro {
  min-height: 590px;
  padding: 44px;
  background: url('../assets/court.svg') right bottom / auto 50% no-repeat, linear-gradient(140deg,#07362f,#005c49 72%,#0c836a);
  color: #e2f3ed;
}
.intro h1 { margin: 52px 0 12px; font-size: clamp(34px,3.5vw,48px); color: white; }
.intro p { font-size: 16px; line-height: 1.9; }
.brand-link { color: white; }
.brand-link img { outline: 1px solid #ffffff47; border-radius: 11px; }
.auth-panel { padding: 50px clamp(34px,4vw,64px); min-width: 0; }
.auth-panel h2 { font-size: 25px; margin-bottom: 24px; }
.auth-panel label { font-size: 14px; font-weight: 600; }
.password { position: relative; display: grid; gap: 8px; }
.password input { padding-right: 44px; }
.password button { position: absolute; bottom: 0; right: 0; display: grid; place-items: center; width: 42px; height: 42px; background: transparent; color: var(--muted); border: 0; }
.form-stack { gap: 18px; }
.three-tabs { margin-bottom: 22px; background: var(--bg); border: 0; font-size: 14px; }
.three-tabs button.active { color: var(--accent); background: var(--panel-solid); box-shadow: 0 1px 6px rgba(0,0,0,.09); font-weight: 700; }
.qr-mask { border: 0; }
@media(max-width: 800px) {
  .auth-window { grid-template-columns: minmax(0,1fr); max-width: 480px; }
  .intro { min-height: auto; padding: 24px; background-size: auto 96%, cover; }
  .intro p { display: none; }
  .intro h1 { font-size: 23px; margin: 22px 0 0; }
  .auth-panel { padding: 24px; }
  .auth-panel h2 { display: none; }
  .auth-shell { padding: 12px; grid-template-columns: minmax(0,1fr); }
}
.three-tabs {
  grid-template-columns: repeat(3, 1fr);
}

.qr-panel {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  padding-top: 6px;
}

.qr-box {
  position: relative;
  width: 224px;
  height: 224px;
  padding: 12px;
  border-radius: 14px;
  background: #ffffff;
  border: 1px solid var(--line);
  max-width: 100%;
}

.qr-image {
  width: 100%;
  height: 100%;
  object-fit: contain;
  display: block;
}

.qr-placeholder {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #6b7280;
  font-size: 14px;
}

.qr-mask {
  position: absolute;
  inset: 0;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.94);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  color: #374151;
  font-size: 14px;
}

.qr-refresh {
  color: #c2410c;
  font-weight: 600;
  text-decoration: underline;
}

.qr-hint {
  margin: 0;
  font-size: 14px;
  color: var(--muted);
  text-align: center;
}

.qr-hint.scanned {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--accent);
}

.scanned-avatar {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  object-fit: cover;
}

.qr-tip {
  margin: 0;
  font-size: 12px;
  line-height: 1.7;
  text-align: center;
}
</style>
