// Node 纯逻辑自测：运维后台前端骨架 —— opsApi 纯函数 + token 隔离与契约路径静态断言。
// 用法：node scripts/test-ops-ui.mjs
// 说明：opsApi.js 顶层必须无副作用（顶层只放常量与函数定义，localStorage 只在函数体内访问），
// 因此「能在 Node 里直接 import 成功」本身就是一条断言（否则访问 window/localStorage 会直接炸）。
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { join } from 'node:path'

const ROOT = join(fileURLToPath(new URL('.', import.meta.url)), '..')
const opsApi = await import(pathToFileURL(join(ROOT, 'src/services/opsApi.js')).href)

// ---------- 导出面完整：契约要求的薄包装一个不缺 ----------
const EXPECTED_EXPORTS = [
  'setOpsUnauthorizedHandler', 'getOpsToken', 'setOpsToken', 'clearOpsToken', 'buildOpsQueryString',
  'opsLogin', 'opsMe', 'opsLogout', 'opsChangePassword',
  'opsUsers', 'opsUser', 'opsSetUserAiImport', 'opsBatchAiImport',
  'opsAiJobs', 'opsAiDrafts', 'opsAiConfig',
  'opsTournaments', 'opsTournament', 'opsSetTournamentArchive', 'opsDeletePreview', 'opsDeleteTournament',
  'opsTrash', 'opsRestore',
  'opsMatches', 'opsResetMatch', 'opsReleaseMatchLock',
  'opsOverview', 'opsAuditLogs',
]
for (const name of EXPECTED_EXPORTS) {
  assert.equal(typeof opsApi[name], 'function', `opsApi 缺少导出函数 ${name}`)
}

// ---------- buildOpsQueryString：跳过空值、编码、保留 0/false ----------
assert.equal(opsApi.buildOpsQueryString({}), '', '空对象应为空串')
assert.equal(opsApi.buildOpsQueryString(null), '')
assert.equal(opsApi.buildOpsQueryString(undefined), '')
assert.equal(opsApi.buildOpsQueryString({ page: 2, size: 20 }), 'page=2&size=20')
assert.equal(opsApi.buildOpsQueryString({ keyword: '春季' }), `keyword=${encodeURIComponent('春季')}`, '中文需编码')
assert.equal(opsApi.buildOpsQueryString({ keyword: 'a&b=c' }), 'keyword=a%26b%3Dc', '保留字符需编码')
assert.equal(
  opsApi.buildOpsQueryString({ a: 'x y', b: null, c: undefined, d: '', e: 0, f: false }),
  'a=x%20y&e=0&f=false',
  '跳过 null/undefined/\'\'，但 0 与 false 必须保留',
)

// ---------- token 隔离：绝不触碰用户站 token ----------
const source = readFileSync(join(ROOT, 'src/services/opsApi.js'), 'utf8')
assert.ok(!source.includes('scoring_admin_token'), '运维 API 层不得引用用户站 token（scoring_admin_token）')
assert.ok(source.includes('scoring_ops_token'), '运维 token 键名必须为 scoring_ops_token')
assert.ok(!/from '\.\/api'/.test(source), '运维 API 层不得 import 用户站 api.js')

// ---------- 契约路径与方法静态锁定 ----------
const CONTRACT_PATHS = [
  '/auth/login', '/auth/me', '/auth/logout', '/auth/password',
  '/users', '/users/ai-import/batch', '/ai/jobs', '/ai/drafts', '/ai/config',
  '/tournaments', '/archive', '/delete-preview', '/delete',
  '/trash', '/restore', '/matches', '/reset', '/release-lock',
  '/stats/overview', '/audit-logs',
]
for (const path of CONTRACT_PATHS) {
  assert.ok(source.includes(path), `opsApi 缺少契约路径 ${path}`)
}
assert.ok(source.includes('API_PREFIX = \'/api/v1/ops\''), '前缀必须为 /api/v1/ops')
assert.equal(source.split("method: 'PUT'").length - 1, 2, 'PUT 仅用于 ai-import 与 archive 两处')
assert.equal(source.split("method: 'POST'").length - 1, 8, 'POST 数量：login/logout/password/batch/delete/restore/reset/release-lock')
assert.ok(source.includes('Bearer'), '必须携带 Bearer Authorization 头')

// ---------- main.js：路由与守卫接线静态断言 ----------
const mainSource = readFileSync(join(ROOT, 'src/main.js'), 'utf8')
assert.ok(mainSource.includes("from './services/opsApi'"), 'main.js 需接入 opsApi')
assert.ok(mainSource.includes("path: '/ops/login'"), 'main.js 需有 /ops/login 路由')
assert.ok(mainSource.includes('opsAuth: true'), 'main.js 需有 opsAuth 守卫标记')
assert.ok(mainSource.includes('to.meta.opsAuth && !getOpsToken()'), '未持运维 token 访问 /ops 需重定向登录')
assert.ok(mainSource.includes("to.path === '/ops/login' && getOpsToken()"), '已登录访问 /ops/login 需重定向 /ops')
assert.ok(mainSource.includes('setOpsUnauthorizedHandler'), 'main.js 需注册 401 跳转处理器')
assert.ok(mainSource.includes("replace('/ops/login')"), '401 处理器需跳运维登录页')
assert.ok(mainSource.includes("'scoring_admin_token'") === false, 'main.js 不得出现用户站 token 键名')

console.log('OK: 运维后台前端骨架（opsApi 契约导出 + query 编码 + token 隔离 + 路由守卫接线）校验通过')
