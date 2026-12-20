<template>
  <section class="idle-release">
    <p v-if="!session">旧版执裁会话，无法判断空闲时间。</p>
    <template v-else>
      <div class="idle-status">
        <span>空闲 {{ session.idleSeconds }} 秒</span>
        <button v-if="!confirming && !pending" type="button" :disabled="offline || !session.releasable"
          @click="ask">{{ session.heartbeat ? '申请释放' : '释放执裁权' }}</button>
      </div>
      <p v-if="pending" role="status">等待心跳释放。当前仍可记分，裁判恢复操作会取消申请。</p>
      <p v-else-if="session.heartbeat">连续 40 秒无操作可申请释放。{{ session.lineupProtected
        ? '可能正在填写轮次，已暂停自动释放。请先核实现场情况。'
        : '满 180 秒后，下一次有效心跳会自动释放。' }}</p>
      <p v-else-if="!session.releasable">连续 40 秒无操作后可释放，满 75 秒自动失效。</p>
      <template v-if="confirming">
        <p>确认释放 {{ row.live.refereeName || '当前裁判' }} 的执裁权？已同步比分会保留，请先核实裁判设备上是否还有未同步的记分。</p>
        <p v-if="session.heartbeat">申请在下一次有效心跳时生效。此前裁判仍可记分，有新操作会取消申请。</p>
        <div class="actions">
          <button ref="cancel" type="button" :disabled="busy" @click="confirming = ''">取消</button>
          <button class="danger" type="button" :disabled="busy || offline" @click="release">
            {{ busy ? '提交中…' : session.heartbeat ? '确认申请' : '确认释放' }}
          </button>
        </div>
      </template>
      <p v-if="message" role="status">{{ message }}</p>
    </template>
  </section>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { releaseIdleSession } from '../services/api'

const props = defineProps({ tournamentId: String, row: Object, offline: Boolean })
const emit = defineEmits(['refresh'])
const session = computed(() => props.row.live.session)
const confirming = ref('')
const cancel = ref(null)
const busy = ref(false)
const message = ref('')
const submitted = ref('')
const pending = computed(() => session.value?.pending || (!!submitted.value && submitted.value === session.value?.version))

watch([session, () => props.offline], ([next, offline], [prev, wasOffline]) => {
  const wasPending = prev?.pending || (!!submitted.value && submitted.value === prev?.version)
  const changed = next?.version !== prev?.version
  if (next !== prev) {
    // 提交成功到下一次轮询之间，先显示等待。收到新快照后完全以服务端为准。
    submitted.value = ''
    if (changed || next?.pending) message.value = ''
    if (wasPending && !next?.pending && next?.version?.split('@')[0] === prev?.version?.split('@')[0]) {
      message.value = changed ? '裁判已恢复操作，释放申请已取消。' : '释放申请已失效，请重新核实。'
    }
  }
  if (!confirming.value || busy.value || (!changed && !next?.pending && offline === wasOffline)) return
  confirming.value = ''
  message.value = '同步状态或执裁会话已变化，请重新核对。'
})

async function ask() {
  confirming.value = session.value.version
  message.value = ''
  await nextTick()
  cancel.value?.focus()
}

async function release() {
  if (busy.value || props.offline || !session.value?.releasable || confirming.value !== session.value.version) return
  busy.value = true
  try {
    const result = await releaseIdleSession(props.tournamentId, props.row.id, confirming.value)
    if (result?.pending) {
      submitted.value = confirming.value
    } else if (session.value?.version === confirming.value) {
      message.value = '已释放执裁权'
    }
  } catch (error) {
    message.value = error.message || '释放失败，请刷新后重试'
  } finally {
    busy.value = false
    confirming.value = ''
    emit('refresh')
  }
}
</script>

<style scoped>
.idle-release { border-top: 1px solid var(--line); padding: 14px 0; font-size: 14px; }
.idle-status, .actions { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.actions { justify-content: flex-end; }
p { margin: 8px 0; line-height: 1.6; }
button { background: transparent; color: inherit; border: 1px solid currentColor; padding: 9px 13px; border-radius: 9px; cursor: pointer; }
button:disabled { opacity: .5; cursor: default; }
.danger { color: white; background: #ad3229; border-color: #ad3229; }
</style>
