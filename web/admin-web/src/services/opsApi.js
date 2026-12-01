// 运维后台专用 API 层：/api/v1/ops/**，token 与用户站完全隔离（scoring_ops_token）。
// 契约依据 outputs/ops-plan/contract.md；本模块必须可在 Node ESM 直接 import（scripts/test-ops-ui.mjs），
// 因此顶层只放常量与函数定义，localStorage 一律在函数体内访问。
const TOKEN_KEY = 'scoring_ops_token'
const API_PREFIX = '/api/v1/ops'

let unauthorizedHandler = null

export function setOpsUnauthorizedHandler(handler) {
  unauthorizedHandler = handler
}

export function getOpsToken() {
  return localStorage.getItem(TOKEN_KEY) || ''
}

export function setOpsToken(token) {
  if (token) localStorage.setItem(TOKEN_KEY, token)
  else localStorage.removeItem(TOKEN_KEY)
}

export function clearOpsToken() {
  localStorage.removeItem(TOKEN_KEY)
}

/** 分页/筛选参数拼 query string：跳过 null/undefined/''，其余一律 encodeURIComponent（0/false 保留） */
export function buildOpsQueryString(query) {
  const parts = []
  for (const [key, value] of Object.entries(query || {})) {
    if (value === null || value === undefined || value === '') continue
    parts.push(`${encodeURIComponent(key)}=${encodeURIComponent(value)}`)
  }
  return parts.join('&')
}

/** 解析 ApiResponse 统一信封；非 2xx 时 401 清 token 并触发跳转回调，403 只抛文案不跳转 */
async function readOpsResponse(response) {
  let body = null
  try {
    body = await response.json()
  } catch (_) {
    // 非 JSON 响应（如网关错误页），走 HTTP 状态码提示
  }

  if (!response.ok) {
    const message = (body && body.message) || `HTTP ${response.status}`
    if (response.status === 401) {
      clearOpsToken()
      if (unauthorizedHandler) unauthorizedHandler()
    }
    throw new Error(message)
  }

  if (body && body.code === 0) {
    return body.data
  }
  throw new Error((body && body.message) || '请求失败')
}

async function opsRequest(path, { method = 'GET', body, query } = {}) {
  const qs = buildOpsQueryString(query)
  const response = await fetch(`${API_PREFIX}${path}${qs ? `?${qs}` : ''}`, {
    method,
    headers: {
      Authorization: `Bearer ${getOpsToken()}`,
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
    },
    ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
  })
  return readOpsResponse(response)
}

// ---- 认证（契约：已实现骨架） ----

export function opsLogin(username, password, rememberMe) {
  return opsRequest('/auth/login', { method: 'POST', body: { username, password, rememberMe } })
}

export function opsMe() {
  return opsRequest('/auth/me')
}

export function opsLogout() {
  return opsRequest('/auth/logout', { method: 'POST' })
}

export function opsChangePassword(oldPassword, newPassword) {
  return opsRequest('/auth/password', { method: 'POST', body: { oldPassword, newPassword } })
}

// ---- 用户 ----

export function opsUsers(params) {
  return opsRequest('/users', { query: params })
}

export function opsUser(id) {
  return opsRequest(`/users/${id}`)
}

export function opsSetUserAiImport(id, payload) {
  return opsRequest(`/users/${id}/ai-import`, { method: 'PUT', body: payload })
}

export function opsBatchAiImport(payload) {
  return opsRequest('/users/ai-import/batch', { method: 'POST', body: payload })
}

// ---- AI 导入（只读） ----

export function opsAiJobs(params) {
  return opsRequest('/ai/jobs', { query: params })
}

export function opsAiDrafts(params) {
  return opsRequest('/ai/drafts', { query: params })
}

export function opsAiConfig() {
  return opsRequest('/ai/config')
}

// ---- 赛事 ----

export function opsTournaments(params) {
  return opsRequest('/tournaments', { query: params })
}

export function opsTournament(id) {
  return opsRequest(`/tournaments/${id}`)
}

export function opsSetTournamentArchive(id, archived) {
  return opsRequest(`/tournaments/${id}/archive`, { method: 'PUT', body: { archived } })
}

export function opsDeletePreview(id) {
  return opsRequest(`/tournaments/${id}/delete-preview`)
}

export function opsDeleteTournament(id, { confirmName, force } = {}) {
  return opsRequest(`/tournaments/${id}/delete`, { method: 'POST', body: { confirmName, force } })
}

// ---- 回收站 ----

export function opsTrash(params) {
  return opsRequest('/trash', { query: params })
}

export function opsRestore(snapshotId) {
  return opsRequest(`/trash/${snapshotId}/restore`, { method: 'POST' })
}

// ---- 比赛 ----

export function opsMatches(tournamentId, params) {
  return opsRequest(`/tournaments/${tournamentId}/matches`, { query: params })
}

export function opsResetMatch(id, force) {
  return opsRequest(`/matches/${id}/reset`, { method: 'POST', body: { force } })
}

export function opsReleaseMatchLock(id) {
  return opsRequest(`/matches/${id}/release-lock`, { method: 'POST' })
}

// ---- 总览 / 审计 ----

export function opsOverview() {
  return opsRequest('/stats/overview')
}

export function opsAuditLogs(params) {
  return opsRequest('/audit-logs', { query: params })
}
