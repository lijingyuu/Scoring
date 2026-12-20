import { ref } from 'vue'
import { request } from '@/utils/request'
import { matchLockHeader } from '@/utils/match-lock'
import { normalizeRecordEvents } from './badminton-recovery'

// 刷新同一标签页可以核验旧会话。另一台设备即使用同一账号也不能顶替。
export function useIdleSession(getId, lost) {
  const enabled = ref(false)
  const remaining = ref(0)
  const verifying = ref(false)
  const offline = ref(false)
  const key = () => 'idle-session:' + getId()
  const url = () => '/api/v1/matches/' + getId() + '/idle-lock'
  let current = null
  let deadline = 0
  let seq = 0
  let timer, trailing, heartbeat
  let lastSend = 0
  let generation = 0
  let received = 0
  let issued = 0

  async function acquire(explicit = false) {
    const token = explicit ? '' : window.sessionStorage.getItem(key())
    const result = await request(url(), { method: 'POST', header: matchLockHeader(token), silent: true })
    enabled.value = result.supported
    return result
  }

  function stop() {
    generation++
    clearInterval(timer)
    clearTimeout(trailing)
    clearInterval(heartbeat)
    remaining.value = 0
    verifying.value = false
    offline.value = false
    if (typeof window !== 'undefined') {
      window.removeEventListener('online', verify)
      document.removeEventListener('visibilitychange', show)
    }
  }

  function tick() {
    remaining.value = Math.max(0, Math.ceil((deadline - Date.now()) / 1000))
    if (!remaining.value) lost()
  }

  async function check(action = false) {
    const started = Date.now()
    const epoch = generation
    const order = ++issued
    try {
      const result = await request(url() + '/check', {
        method: action ? 'POST' : 'GET', silent: true, timeout: 5000,
        header: matchLockHeader(current.lockToken),
        data: action ? { sequence: ++seq } : {},
      })
      if (epoch !== generation || order < received) return
      received = order
      offline.value = false
      deadline = started + result
      tick()
    } catch (error) {
      if (epoch !== generation || order < received) return
      if ([400, 403, 409].includes(error.statusCode)) lost()
      else offline.value = true
    }
  }

  async function verify() {
    if (!remaining.value || verifying.value) return
    const epoch = generation
    verifying.value = true
    await check()
    if (epoch !== generation) return
    verifying.value = false
    if (offline.value) lost()
  }

  function show() {
    if (!document.hidden) verify()
  }

  function touch(event) {
    if (!enabled.value || !remaining.value || verifying.value || event?.repeat || document.hidden) return
    if (Date.now() >= deadline) return lost()
    clearTimeout(trailing)
    const send = () => {
      lastSend = Date.now()
      void check(true)
    }
    // 连续触控合并，保留末次操作。到期提醒上的确认立即发送。
    const delay = Math.max(0, lastSend + 1000 - Date.now())
    if (delay && remaining.value > 15) trailing = setTimeout(send, delay)
    else send()
  }

  function start(result) {
    stop()
    current = result
    window.sessionStorage.setItem(key(), result.lockToken)
    seq = result.activitySeq
    deadline = Date.now() + result.remainingMs
    timer = setInterval(tick, 250)
    heartbeat = setInterval(() => check(), 5000)
    window.addEventListener('online', verify)
    document.addEventListener('visibilitychange', show)
    tick()
    return stop
  }

  function forget(token) {
    if (enabled.value && window.sessionStorage.getItem(key()) === token) window.sessionStorage.removeItem(key())
  }

  return { enabled, remaining, verifying, offline, acquire, start, touch, verify, forget,
    session: () => current }
}

// 失锁前的本地分支只有在无人接写、已同步事件与服务端一致时才允许确认恢复。
export function canRestorePending(cached, record, session) {
  if (!record || !cached?.idleVersion || cached.idleVersion !== session.previousVersion) return false
  if ([2, 3].includes(Number(record.status))) return false
  const server = normalizeRecordEvents(record)
  const last = server.at(-1)?.seq || 0
  if (last !== cached.lastSyncedEventSeq) return false
  const synced = cached.matchEvents.filter(e => e.syncStatus !== 'pending')
  if (last && !synced.some(e => e.seq === last)) return false
  return synced.every(e => {
    const remote = server.find(item => item.seq === e.seq)
    return remote && remote.type === e.type && remote.leftScore === e.leftScore && remote.rightScore === e.rightScore
      && remote.gameNo === e.gameNo && remote.serveSide === e.serveSide
      && JSON.stringify(remote.payload) === JSON.stringify(e.payload)
  })
}
