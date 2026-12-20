const TOKEN_KEY = 'scoring_admin_token'
const API_PREFIX = '/api/v1'

let unauthorizedHandler = null

export function setUnauthorizedHandler(handler) {
  unauthorizedHandler = handler
}

export function getToken() {
  return localStorage.getItem(TOKEN_KEY) || ''
}

export function setToken(token) {
  if (token) localStorage.setItem(TOKEN_KEY, token)
  else localStorage.removeItem(TOKEN_KEY)
}

export function clearToken() {
  localStorage.removeItem(TOKEN_KEY)
}

function isAuthFailure(message) {
  return /401|登录态已失效|请先登录|无效token/i.test(message || '')
}

/** 解析 ApiResponse 统一信封；失败时按鉴权/业务错误分流（apiRequest 与 multipart 上传共用） */
async function readApiResponse(response) {
  let body = null
  try {
    body = await response.json()
  } catch (_) {
    // 非 JSON 响应（如网关错误页），走 HTTP 状态码提示
  }

  if (!response.ok) {
    // 后端异常仍返回 ApiResponse 结构，优先用业务 message
    const message = (body && typeof body.code === 'number' && body.code !== 0 && body.message)
      || `HTTP ${response.status}`
    // 401 一定按鉴权失效处理（后端已把过期/伪造 token 统一映射为 HTTP 401）
    if (response.status === 401 || isAuthFailure(message)) {
      clearToken()
      if (unauthorizedHandler) unauthorizedHandler()
    }
    throw Object.assign(new Error(message), { status: response.status })
  }

  if (body && body.code === 0) {
    return body.data
  }

  const message = (body && body.message) || '请求失败'
  if (isAuthFailure(message)) {
    clearToken()
    if (unauthorizedHandler) unauthorizedHandler()
  }
  throw Object.assign(new Error(message), { status: body?.code })
}

export async function apiRequest(path, options = {}) {
  const headers = {
    'Content-Type': 'application/json',
    ...(options.headers || {}),
  }
  if (!options.public && getToken()) {
    headers.Authorization = `Bearer ${getToken()}`
  }

  const response = await fetch(API_PREFIX + path, {
    method: options.method || 'GET',
    headers,
    signal: options.signal,
    body: options.body == null ? undefined : JSON.stringify(options.body),
  })

  return readApiResponse(response)
}

/** multipart 上传（FormData 不设 Content-Type，交浏览器带 boundary） */
async function apiUpload(path, formData) {
  const headers = {}
  if (getToken()) {
    headers.Authorization = `Bearer ${getToken()}`
  }
  const response = await fetch(API_PREFIX + path, { method: 'POST', headers, body: formData })
  return readApiResponse(response)
}

/** 原始信封版请求：不抛错，返回 { code, message, data }，供提交建赛展示服务端 blockings 明细 */
async function apiRequestEnvelope(path, options = {}) {
  const headers = {
    'Content-Type': 'application/json',
    ...(options.headers || {}),
  }
  if (!options.public && getToken()) {
    headers.Authorization = `Bearer ${getToken()}`
  }
  const response = await fetch(API_PREFIX + path, {
    method: options.method || 'GET',
    headers,
    body: options.body == null ? undefined : JSON.stringify(options.body),
  })
  let body = null
  try {
    body = await response.json()
  } catch (_) {
    body = null
  }
  if (response.status === 401) {
    clearToken()
    if (unauthorizedHandler) unauthorizedHandler()
  }
  if (body && typeof body.code === 'number') {
    return { ok: body.code === 0, code: body.code, message: body.message || '', data: body.data }
  }
  return { ok: response.ok, code: response.status, message: `HTTP ${response.status}`, data: null }
}

export function register(payload) {
  return apiRequest('/auth/register', { method: 'POST', body: payload, public: true })
}

export function passwordLogin(payload) {
  return apiRequest('/auth/password-login', { method: 'POST', body: payload, public: true })
}

export function pcQrCode() {
  return apiRequest('/auth/pc/qr-code', { method: 'POST', public: true })
}

export function pcLoginStatus(ticket) {
  return apiRequest(`/auth/pc/status?ticket=${encodeURIComponent(ticket)}`, { public: true })
}

export function fetchMe() {
  return apiRequest('/users/me')
}

export function fetchCreatedTournaments() {
  return apiRequest('/tournaments/mine/created')
}

export function fetchFavoriteTournaments() {
  return apiRequest('/tournaments/mine/favorites')
}

export function searchTournaments(keyword) {
  return apiRequest(`/tournaments?keyword=${encodeURIComponent(keyword)}`)
}

export function createTournament(payload) {
  return apiRequest('/tournaments', { method: 'POST', body: payload })
}

export function fetchTournamentDivisions(tournamentId) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/divisions`)
}

export function releaseIdleSession(tournamentId, matchId, version) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/matches/${encodeURIComponent(matchId)}/force-release`, {
    method: 'POST', body: { version },
  })
}

export function fetchRefereeSessions(tournamentId, divisionId, signal) {
  const base = '/tournaments/' + encodeURIComponent(tournamentId) + '/divisions/' + encodeURIComponent(divisionId)
  return apiRequest(base + '/referee-sessions', { signal })
}

export function updateMatchCourt(tournamentId, matchId, courtNo) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/matches/${encodeURIComponent(matchId)}/court`, {
    method: 'PUT', body: { courtNo },
  })
}

export function fetchDivisionLive(tournamentId, divisionId, signal) {
  const base = `/tournaments/${encodeURIComponent(tournamentId)}/divisions/${encodeURIComponent(divisionId)}`
  return apiRequest(base + '/live', { signal })
}

export function fetchDivisionBracket(tournamentId, divisionId) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/divisions/${encodeURIComponent(divisionId)}/bracket`)
}

/** 手写签表编辑：knockoutSlotOrder 元素为 playerId 字符串，null = 轮空 */
export function updateDivisionDrawSlots(tournamentId, divisionId, knockoutSlotOrder) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/divisions/${encodeURIComponent(divisionId)}/draw-slots`, {
    method: 'PUT',
    body: { knockoutSlotOrder },
  })
}
/**
 * 手写分组（type1）重分组：groups 为二维数组，元素为 playerId 字符串。
 * 组数与每组人数下限由后端按 knockoutSlots / qualifiersPerGroup 校验。
 */
export function updateDivisionGroupAssignments(tournamentId, divisionId, groups) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/divisions/${encodeURIComponent(divisionId)}/group-assignments`, {
    method: 'PUT',
    body: { groups },
  })
}

export function fetchTournamentDetail(tournamentId) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}`)
}

export function fetchTournamentBracket(tournamentId, divisionId, signal) {
  if (divisionId) {
    return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/divisions/${encodeURIComponent(divisionId)}/bracket`, { signal })
  }
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/bracket`, { signal })
}

export function fetchTournamentGroups(tournamentId, divisionId, signal) {
  if (divisionId) {
    return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/divisions/${encodeURIComponent(divisionId)}/groups`, { signal })
  }
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/groups`, { signal })
}

export function fetchTournamentGroupStandings(tournamentId, divisionId) {
  if (divisionId) {
    return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/divisions/${encodeURIComponent(divisionId)}/group-standings`)
  }
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/group-standings`)
}

export function fetchMatchRecord(matchId) {
  return apiRequest(`/matches/${encodeURIComponent(matchId)}/record`)
}

/** 团体赛父场子项列表：GET /matches/{id}/team-lineup → TeamMatchLineupVO（items[] 含 itemCode/name/winnerSide/status/childMatchId/childScoreDisplay） */
export function fetchTeamLineup(matchId) {
  return apiRequest(`/matches/${encodeURIComponent(matchId)}/team-lineup`)
}

/** 团体赛子项标记双方退赛：PUT /matches/{childMatchId}/void，body { reason }；400/403/409 抛后端 message */
export function voidTeamMatchItem(childMatchId, reason) {
  return apiRequest(`/matches/${encodeURIComponent(childMatchId)}/void`, {
    method: 'PUT',
    body: { reason },
  })
}

/** 团体赛子项级标记双方退赛：PUT /matches/{parentMatchId}/team-items/{itemCode}/void，body { reason }；子场不存在时由后端创建作废态子场；400（子项已有结果/原因缺失）/403/409 抛后端 message */
export function voidTeamItemByCode(parentMatchId, itemCode, reason) {
  return apiRequest(`/matches/${encodeURIComponent(parentMatchId)}/team-items/${encodeURIComponent(itemCode)}/void`, {
    method: 'PUT',
    body: { reason },
  })
}

/** 团体赛父场打平后指定胜方：PUT /matches/{parentMatchId}/team-match/decide，body { winnerSide, reason } */
export function decideTeamMatchWinner(parentMatchId, winnerSide, reason) {
  return apiRequest(`/matches/${encodeURIComponent(parentMatchId)}/team-match/decide`, {
    method: 'PUT',
    body: { winnerSide, reason },
  })
}

/** 获取比赛执裁锁：POST /matches/{id}/lock，body { lockToken }（token 由前端生成）；抢锁失败不抛错，读返回值 success 字段 */
export function acquireMatchLock(matchId, lockToken) {
  return apiRequest(`/matches/${encodeURIComponent(matchId)}/lock`, {
    method: 'POST',
    body: { lockToken },
  })
}

/** 重新开始比赛：PUT /matches/{id}/restart，固定要求请求头 X-Match-Lock-Token（无令牌/失效必 403） */
export function restartMatch(matchId, lockToken) {
  return apiRequest(`/matches/${encodeURIComponent(matchId)}/restart`, {
    method: 'PUT',
    headers: { 'X-Match-Lock-Token': lockToken },
  })
}

/** 释放执裁锁：POST /matches/{id}/release，body { lockToken }；令牌/用户不匹配时后端静默成功（幂等） */
export function releaseMatchLock(matchId, lockToken) {
  return apiRequest(`/matches/${encodeURIComponent(matchId)}/release`, {
    method: 'POST',
    body: { lockToken },
  })
}

export function generateTournamentKnockout(tournamentId, divisionId, previewVersion) {
  const path = '/tournaments/' + encodeURIComponent(tournamentId)
    + (divisionId ? '/divisions/' + encodeURIComponent(divisionId) : '')
  return apiRequest(path + '/generate-knockout', {
    method: 'POST', body: { previewVersion },
  })
}

/** 淘汰赛预览：仅计算不落库，返回 KnockoutPreviewVO（全部完赛/同分待裁定/预估对阵） */
export function previewTournamentKnockout(tournamentId, divisionId) {
  if (divisionId) {
    return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/divisions/${encodeURIComponent(divisionId)}/knockout-preview?versioned=true`, {
      method: 'POST',
    })
  }
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/knockout-preview?versioned=true`, {
    method: 'POST',
  })
}

/** 归档（创建者专属，后端要求赛事全部完赛 status=2） */
export function archiveTournament(tournamentId) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/archive`, { method: 'PUT' })
}

/** 取消归档（创建者专属） */
export function unarchiveTournament(tournamentId) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/unarchive`, { method: 'PUT' })
}

/** 我归档的赛事（仅创建者本人可见） */
export function fetchArchivedTournaments() {
  return apiRequest('/tournaments/mine/archived')
}

/** 裁判名单：创建者拿全量、赛务管理员（ADMIN）只拿现场执裁（SCORER），前端直接渲染返回值 */
export function fetchTournamentReferees(tournamentId) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/referees`)
}

/** 移除裁判：吊销其授权并清除执裁锁 */
export function removeTournamentReferee(tournamentId, refereeUserId) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/referees/${encodeURIComponent(refereeUserId)}`, {
    method: 'DELETE',
  })
}

/** 创建者修改两级口令：password=现场执裁 / adminPassword=赛务编排，均可选但至少一个 */
export function updateTournamentRefereePassword(tournamentId, payload) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/referee-password`, {
    method: 'POST',
    body: payload,
  })
}

/** 两级口令认证：成功返回 { granted, grantRole, referees[] } */
export function authenticateTournamentReferee(tournamentId, password) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/referee-auth`, {
    method: 'POST',
    body: { password },
  })
}

/** 队伍与队员名单（个人赛返回选手名单、成员为空） */
export function fetchTournamentTeams(tournamentId) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/teams`)
}

/**
 * 编辑队伍：name（改名，个人赛即选手姓名）/ addMembers（追加队员）/
 * updateMembers（修改已有队员姓名/号码，不支持删除队员）。
 */
export function updateTournamentTeam(tournamentId, participantId, payload) {
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/teams/${encodeURIComponent(participantId)}`, {
    method: 'PUT',
    body: payload,
  })
}

/** 排名规则查询（division 变体优先）：含 template/priorities/locked/canUpdate */
export function fetchRankingConfig(tournamentId, divisionId) {
  if (divisionId) {
    return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/divisions/${encodeURIComponent(divisionId)}/ranking-config`)
  }
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/ranking-config`)
}

/** 排名规则修改：body { template }，模板清单见 utils/rankingOptions */
export function updateRankingConfig(tournamentId, divisionId, template) {
  const body = { template }
  if (divisionId) {
    return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/divisions/${encodeURIComponent(divisionId)}/ranking-config`, {
      method: 'PUT',
      body,
    })
  }
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/ranking-config`, {
    method: 'PUT',
    body,
  })
}

// ===== AI 一键建赛（tournament-import，端点见 TournamentImportController） =====

/**
 * 上传秩序册并创建解析任务：multipart（file(s) + consent），返回 TournamentImportJobVO。
 * 支持单个 File（兼容旧字段名 file）或 1~3 个 File 数组（多文件字段名 files）。
 */
export function createImportJob(files, consent) {
  const list = Array.isArray(files) ? files : [files]
  const form = new FormData()
  const field = list.length > 1 ? 'files' : 'file'
  list.forEach((file) => form.append(field, file))
  form.append('consent', consent ? 'true' : 'false')
  return apiUpload('/tournament-import/jobs', form)
}

/** 任务状态轮询（约 2s 一次），返回 TournamentImportJobVO */
export function fetchImportJob(jobId) {
  return apiRequest(`/tournament-import/jobs/${encodeURIComponent(jobId)}`)
}

/** 我的草稿列表：EDITING 可续核 / SUBMITTED 已建赛 / EXPIRED 已过期 */
export function fetchImportDrafts() {
  return apiRequest('/tournament-import/drafts')
}

/** 草稿详情：{ ...summary, draft（识别与修订后的草稿）, manualFields（人工字段记录）, mappingFailures[] } */
export function fetchImportDraft(draftId) {
  return apiRequest(`/tournament-import/drafts/${encodeURIComponent(draftId)}`)
}

/** 保存最新草稿与人工字段：{draft, manualFields}；服务端也接受旧客户端的裸草稿 */
export function saveImportDraft(draftId, draft) {
  return apiRequest(`/tournament-import/drafts/${encodeURIComponent(draftId)}`, {
    method: 'PUT',
    body: draft,
  })
}

/**
 * 提交建赛（原始信封）：校验阻断时 HTTP 400 + data=ValidationResult（blockings[]），
 * 不抛错以便复核页逐条展示服务端 blockings。成功 data={ draftId, tournamentId, status }。
 */
export function submitImportDraftEnvelope(draftId, options) {
  return apiRequestEnvelope(`/tournament-import/drafts/${encodeURIComponent(draftId)}/submit`, {
    method: 'POST',
    body: options,
  })
}

/** 出线资格人工覆盖：overrides = [{ groupNo, rankSlot, playerId }] */
export function updateQualificationOverrides(tournamentId, divisionId, overrides) {
  const body = { overrides }
  if (divisionId) {
    return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/divisions/${encodeURIComponent(divisionId)}/qualification-overrides`, {
      method: 'PUT',
      body,
    })
  }
  return apiRequest(`/tournaments/${encodeURIComponent(tournamentId)}/qualification-overrides`, {
    method: 'PUT',
    body,
  })
}
