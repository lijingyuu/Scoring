// Node 纯逻辑自测（假数据）：AI 一键建赛首页三屏 —— 上传预校验 / 真实阶段映射 / jobId 接回 / 草稿续办。
// 用法：node scripts/test-ai-import-ui.mjs
// 做法：用 @vue/compiler-sfc 把 .vue 里上方 <script>（纯函数块）抽出来，以 data: URL 直接 import 校验。
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { join } from 'node:path'
import { compileScript, compileTemplate, parse } from '@vue/compiler-sfc'

const ROOT = join(fileURLToPath(new URL('.', import.meta.url)), '..')

function loadPureScript(relativePath) {
  const filename = join(ROOT, relativePath)
  const { descriptor, errors } = parse(readFileSync(filename, 'utf8'), { filename })
  assert.equal(errors.length, 0, `${relativePath} 解析失败：${errors[0] && errors[0].message}`)
  assert.ok(descriptor.script, `${relativePath} 缺少纯函数 <script> 块`)
  const source = descriptor.script.content.replace(/^import[\s\S]*?from\s+'[^']*'\n/gm, '')
  return import(`data:text/javascript;charset=utf-8,${encodeURIComponent(source)}`)
}

const upload = await loadPureScript('src/components/ai-import/UploadStep.vue')
const progress = await loadPureScript('src/components/ai-import/ProgressStep.vue')
const drafts = await loadPureScript('src/components/ai-import/DraftListPanel.vue')
const view = await loadPureScript('src/views/AiImportView.vue')

const TARGETS = {
  upload: 'src/components/ai-import/UploadStep.vue',
  progress: 'src/components/ai-import/ProgressStep.vue',
  drafts: 'src/components/ai-import/DraftListPanel.vue',
  view: 'src/views/AiImportView.vue',
}
const raw = Object.fromEntries(Object.entries(TARGETS).map(([key, path]) => [key, readFileSync(join(ROOT, path), 'utf8')]))

// ---------- 上传契约与预校验 ----------
assert.deepEqual(upload.ACCEPTED_EXTS, ['xlsx', 'xls', 'pdf', 'docx'], '支持文件契约不得漂移')
assert.equal(upload.MAX_FILES, 3)
assert.equal(upload.DEFAULT_MAX_FILE_MB, 20, '提示口径与服务端默认一致')
assert.equal(upload.DEFAULT_MAX_REQUEST_MB, 21, '传输层单请求合计上限（spring.servlet.multipart.max-request-size）')
assert.equal('MAX_FILE_MB' in upload, false, '前端不再持有硬拦截用的大小上限（服务端可配）')
assert.equal(upload.extOf('秩序册.XLSX'), 'xlsx')
assert.equal(upload.extOf('noext'), '')
assert.equal(upload.extOf('weird.'), '')
assert.equal(upload.fileRejectReason({ name: 'a.pdf', size: 1024 }), '', '合格文件不应被拦')
assert.match(upload.fileRejectReason({ name: 'old.doc', size: 1024 }), /docx/, '.doc 需提示另存 .docx')
assert.match(upload.fileRejectReason({ name: 'a.txt', size: 1024 }), /不支持/)
assert.match(upload.fileRejectReason({ name: 'a.pdf', size: 0 }), /为空/)
assert.equal(upload.fileRejectReason({ name: 'big.pdf', size: 21 * 1024 * 1024 }), '', '体积不硬拒，只提示')

function f(name, size = 1024, lastModified = 1) {
  return { name, size, lastModified }
}
{
  const first = f('1.pdf')
  const merged = upload.mergeFiles([first], [first, f('2.xlsx'), f('3.docx')])
  assert.equal(merged.accepted.length, 3, '同名同大小同修改时间应去重')
  const overflow = upload.mergeFiles(merged.accepted, [f('4.pdf')])
  assert.equal(overflow.accepted.length, 3)
  assert.match(overflow.notice, /最多 3 个文件/)
  const big = upload.mergeFiles([f('a.pdf', 30 * 1024 * 1024)], [f('b.pdf', 12 * 1024 * 1024)])
  assert.equal(big.accepted.length, 2, '体积超限不得入 rejected：部署放宽上限后不能误拦合法文件')
  assert.equal(big.rejected.length, 0)
  const warn = upload.sizeWarningText(big.accepted)
  assert.match(warn, /a\.pdf/)
  assert.match(warn, /20MB/)
  assert.match(warn, /以服务端返回为准/)
  // 单文件都在 20MB 内、合计 54MB：应走总大小提示分支
  const totalWarn = upload.sizeWarningText([f('a.pdf', 18 * 1024 * 1024), f('b.pdf', 18 * 1024 * 1024), f('c.pdf', 18 * 1024 * 1024)])
  assert.match(totalWarn, /合计 54\.0 MB/)
  assert.match(totalWarn, /合计超过|超过常见上传请求口径 21MB/, '总量提示指向传输层口径')
  assert.match(totalWarn, /max\(40MB, 单文件上限\)/, '业务层总上限口径需写清')
  assert.equal(upload.sizeWarningText([f('a.pdf', 1024)]), '', '常规体积不打扰用户')
  assert.equal(upload.sizeWarningText([]), '')
  assert.equal(upload.sizeWarningText(null), '')
}

// ---------- 进度屏：阶段严格对齐后端真实状态机 ----------
assert.deepEqual(progress.REAL_STATUSES, ['PENDING', 'PARSING', 'EXTRACTING', 'COMPLETED', 'FAILED'])
assert.equal(progress.PHASES.length, 4)
assert.equal(progress.phaseIndexOf('PENDING'), 0)
assert.equal(progress.phaseIndexOf('PARSING'), 1)
assert.equal(progress.phaseIndexOf('EXTRACTING'), 2)
assert.equal(progress.phaseIndexOf('COMPLETED'), 3)
assert.equal(progress.phaseIndexOf('CROSS_CHECKING'), -1, '后端无该状态，UI 不得当作阶段')
assert.equal(progress.phaseIndexOf(undefined), -1)
assert.deepEqual(
  [0, 1, 2, 3].map((i) => progress.stepStateAt(i, 'EXTRACTING', '')),
  ['done', 'done', 'active', 'pending'],
)
assert.deepEqual([0, 1, 2, 3].map((i) => progress.stepStateAt(i, 'COMPLETED', '')), ['done', 'done', 'done', 'done'])
assert.deepEqual([0, 1, 2, 3].map((i) => progress.stepStateAt(i, 'FAILED', 'PARSE_FAILED')), ['done', 'failed', 'pending', 'pending'])
assert.deepEqual([0, 1, 2, 3].map((i) => progress.stepStateAt(i, 'FAILED', 'LLM_QUOTA')), ['done', 'done', 'failed', 'pending'])
assert.deepEqual([0, 1, 2, 3].map((i) => progress.stepStateAt(i, 'FAILED', 'BUSY')), ['failed', 'pending', 'pending', 'pending'])
assert.deepEqual([0, 1, 2, 3].map((i) => progress.stepStateAt(i, 'FAILED', '')), ['done', 'pending', 'pending', 'pending'], '失败阶段未知时只确认已排队')
assert.deepEqual([0, 1, 2, 3].map((i) => progress.stepStateAt(i, 'WEIRD', '')), ['unknown', 'unknown', 'unknown', 'unknown'], '未知状态一律不猜进度')
assert.equal(progress.stepStateText('failed'), '在此阶段失败')
assert.match(progress.statusLabel('WEIRD'), /服务端状态 WEIRD/)
assert.match(progress.statusLabel(undefined), /等待服务端返回状态/)

for (const code of ['BUSY', 'LLM_NOT_CONFIGURED', 'LLM_QUOTA', 'PARSE_FAILED', 'FILE_TOO_LARGE', 'TOO_MANY_PAGES', 'UNSUPPORTED_DOC', 'UNSUPPORTED_FORMAT', 'EMPTY_FILE', 'FAILED']) {
  const text = progress.friendlyErrorText(code)
  assert.ok(text.length > 8, `${code} 应有友好文案`)
  assert.doesNotMatch(text, /\d+ ?次/, `${code} 文案不该写死未证实的调用次数`)
}
assert.equal(progress.friendlyErrorText('NEVER_SEEN'), progress.friendlyErrorText('FAILED'), '未知错误码回落通用文案')

assert.equal(progress.nextPollDelayMs(0), progress.POLL_BACKOFF_MS[0])
assert.deepEqual(progress.POLL_BACKOFF_MS, [2000, 5000, 10000])
assert.equal(progress.nextPollDelayMs(3), 10000)
assert.equal(progress.nextPollDelayMs(99), 10000, '退避封顶')
assert.equal(progress.PAUSE_AFTER_CONSECUTIVE_ERRORS, progress.POLL_BACKOFF_MS.length + 1, '退避用完即转人工重试')
assert.ok(progress.nextPollDelayMs(1) <= progress.nextPollDelayMs(2), '退避单调不减')

const stamp = progress.parseServerDateTime('2026-11-26 10:00:00')
assert.equal(new Date(stamp).getFullYear(), 2026)
assert.equal(new Date(stamp).getHours(), 10, '后端时间串按本地时区解析')
assert.ok(Number.isNaN(progress.parseServerDateTime('不是时间')))
assert.ok(Number.isNaN(progress.parseServerDateTime(null)))
assert.equal(progress.formatElapsed(65000), '01:05')
assert.equal(progress.formatElapsed(-1000), '00:00')
assert.equal(progress.formatElapsed(3 * 60 * 1000), '03:00')

// ---------- 草稿续办：四种真实状态都要有明确出口 ----------
assert.deepEqual(drafts.DRAFT_STATUSES, ['EDITING', 'SUBMITTING', 'SUBMITTED', 'EXPIRED'])
assert.equal(drafts.draftStatusLabel('EDITING'), '复核中')
assert.match(drafts.draftStatusLabel('WHATEVER'), /未知状态 WHATEVER/)
const NOW = Date.parse('2026-11-26T12:00:00')
assert.equal(drafts.draftActionOf({ id: 7, status: 'EDITING' }, NOW).kind, 'review')
assert.equal(drafts.draftActionOf({ id: 7, status: 'EDITING' }, NOW).to, '/ai-import/drafts/7')
assert.equal(drafts.draftActionOf({ id: 7, status: 'SUBMITTED', submittedTournamentId: 'T1' }, NOW).to, '/tournaments/T1/schedule')
assert.equal(drafts.draftActionOf({ id: 7, status: 'SUBMITTED' }, NOW).kind, 'view')
assert.equal(drafts.draftActionOf({ id: 7, status: 'SUBMITTING' }, NOW).kind, 'waiting', '建赛中不能给续核入口')
assert.equal(drafts.draftActionOf({ id: 7, status: 'EXPIRED' }, NOW).kind, 'none', '已过期不能给续核入口')
assert.equal(drafts.draftActionOf({ id: 7, status: 'OTHER' }, NOW).kind, 'review', '未知状态交给服务端判定，不本地猜死')
assert.equal(drafts.isPastExpiry({ status: 'EXPIRED', expiresAt: null }, NOW), true)
assert.equal(drafts.isPastExpiry({ status: 'EDITING', expiresAt: '2026-11-26 11:59:59' }, NOW), true)
assert.equal(drafts.isPastExpiry({ status: 'EDITING', expiresAt: '2026-11-26 12:00:01' }, NOW), false)
assert.equal(drafts.isPastExpiry({ status: 'EDITING' }, NOW), false, '无到期时间不判过期')
{
  const row = drafts.toDraftRow({ id: 9, status: 'SUBMITTED', submittedTournamentId: 'T9', updatedAt: '2026-11-26 11:00:00' }, NOW)
  assert.equal(row.badgeLabel, '已建赛')
  assert.equal(row.badgeClass, 'status-submitted')
  assert.equal(row.action.kind, 'tournament')
  assert.equal(row.pastExpiry, false)
}

// ---------- 「继续最近草稿」快捷入口：只认列表已有字段 ----------
{
  const mk = (id, status, extra) => drafts.toDraftRow({ id, status, jobId: 100 + id, ...(extra || {}) }, NOW)
  assert.equal(drafts.pickQuickDraft([mk(9, 'SUBMITTED'), mk(8, 'EDITING'), mk(7, 'EDITING')]).item.id, 8, '取最近一份可续核草稿')
  assert.equal(drafts.pickQuickDraft([mk(9, 'SUBMITTED', { submittedTournamentId: 'T9' }), mk(8, 'EXPIRED')]).action.kind, 'tournament')
  assert.equal(drafts.pickQuickDraft([mk(9, 'EXPIRED'), mk(8, 'SUBMITTING')]), null, '没有可办理项时不显示快捷入口')
  assert.equal(drafts.pickQuickDraft([]), null)
  assert.equal(drafts.pickQuickDraft(null), null)
}

// ---------- 刷新接回：URL 优先 + 按账号隔离的本地记录 ----------
assert.equal(view.normalizeJobIdParam('12'), '12')
assert.equal(view.normalizeJobIdParam(['11', '12']), '12')
assert.equal(view.normalizeJobIdParam(' 8 '), '8')
assert.equal(view.normalizeJobIdParam('abc'), null)
assert.equal(view.normalizeJobIdParam('1.5'), null)
assert.equal(view.normalizeJobIdParam(''), null)
assert.equal(view.normalizeJobIdParam(undefined), null)
assert.equal(view.parseStoredJobRecord('{"userId":"u1","jobId":"12","savedAt":1000}').jobId, '12')
assert.equal(view.parseStoredJobRecord('{坏 JSON'), null)
assert.equal(view.parseStoredJobRecord(null), null)
assert.equal(view.parseStoredJobRecord('{"userId":"","jobId":"12","savedAt":1000}'), null)
assert.equal(view.parseStoredJobRecord('{"userId":"u1","jobId":"x1","savedAt":1000}'), null)
assert.equal(view.parseStoredJobRecord('{"userId":"u1","jobId":"12","savedAt":0}'), null)
assert.equal(view.storedJobIdFor('{"userId":"u1","jobId":"12","savedAt":1000}', 'u1', 1000), '12')
assert.equal(view.storedJobIdFor('{"userId":"u1","jobId":"12","savedAt":1000}', 'u2', 1000), null, '换账号不得接回别人的任务')
assert.equal(view.storedJobIdFor('{"userId":"u1","jobId":"12","savedAt":1000}', '', 1000), null, '未登录不接回本地记录')
assert.equal(view.storedJobIdFor('{"userId":"u1","jobId":"12","savedAt":1000}', 'u1', 1000 + view.JOB_RECORD_TTL_MS + 1), null, '超本地有效期不再猜状态')
assert.equal(view.storedJobIdFor('{"userId":"u1","jobId":"12","savedAt":1000}', 'u1', 1000 + view.JOB_RECORD_TTL_MS), '12')
assert.deepEqual(JSON.parse(view.serializeStoredJobRecord('u1', 12, 1000)), { userId: 'u1', jobId: '12', savedAt: 1000 })

// ---------- 文案与可达性：不留未证实承诺，保留同意与提示 ----------
const FORBIDDEN = [
  '1–3 分钟', '1-3 分钟', '预计耗时', '7 天', '物理删除', '自动删除', '上限 40', '不消耗', '60 页上限', '双模型一致', '剥离',
]
for (const [key, text] of Object.entries(raw)) {
  for (const phrase of FORBIDDEN) {
    assert.ok(!text.includes(phrase), `${TARGETS[key]} 仍含未证实承诺：${phrase}`)
  }
  assert.ok(!/^\s*import .* from '\.\/[A-Za-z]+\.vue'/m.test(text.replace(/import (UploadStep|ProgressStep|DraftListPanel|ThemeSwitcher) from '\.\.\/components/g, '')), `${TARGETS[key]} 存在自引用 import`)
}
assert.match(raw.upload, /v-model="consent"/, '同意勾选必须保留')
assert.match(raw.upload, /emit\('start', \{ files: files\.value\.slice\(\) \}\)/, 'start 事件载荷保持不变（父级仍按 files 上传）')
assert.match(raw.upload, /:accept="acceptAttr"/, '文件类型契约保留')
assert.match(raw.upload, /aria-describedby="privacy-notice"/, '同意勾选需关联告知正文')
assert.match(raw.upload, /role="alert"/)
assert.match(raw.upload, /@media \(max-width: 640px\)/, '窄屏适配')
assert.match(raw.upload, /交由第三方 AI 服务处理/, '隐私告知要如实说明数据处理路径')
assert.match(raw.upload, /上传前请移除学号、证件号/, '隐私告知要让用户自行清理无关字段')
assert.match(raw.upload, /sizeWarning/, '体积改为提示而非拦截')
assert.match(raw.upload, /DEFAULT_MAX_FILE_MB/, '大小口径注明是默认值')
assert.match(raw.upload, /DEFAULT_MAX_REQUEST_MB/, '合计口径按传输层 21MB，而非业务层 40MB')

assert.match(raw.progress, /role="status" aria-live="polite"/, '状态变化需播报')
assert.match(raw.progress, /aria-label="解析阶段"/)
assert.match(raw.progress, /@media \(prefers-reduced-motion: reduce\)/)
assert.match(raw.progress, /@media \(max-width: 640px\)/)
assert.match(raw.progress, /to="\/create"/, '失败出口需保留转人工建赛')
assert.ok(!progress.REAL_STATUSES.includes('CROSS_CHECKING'), '不得展示后端没有的阶段状态')

assert.match(raw.drafts, /<caption/, '表格需有无障碍标题')
assert.match(raw.drafts, /scope="col"/)
assert.match(raw.drafts, /data-label=/, '窄屏卡片化标签')
assert.match(raw.drafts, /:aria-busy=/)
assert.match(raw.drafts, /@media \(max-width: 640px\)/)
assert.match(raw.drafts, /\$emit\('refresh'\)/, '错误态可重试')
assert.match(raw.drafts, /继续最近草稿/, '可续办草稿有明确入口')
assert.match(raw.drafts, /row\.item\.displayName/, '草稿列表使用赛事名或上传文件名')
assert.match(raw.drafts, /:aria-label="quickAriaLabel"/, '快捷入口需可被屏幕阅读器读全')

assert.match(raw.view, /fetchImportJob/, '刷新后按任务号接回')
assert.match(raw.view, /normalizeJobIdParam\(route\.query\.job\)/, '读 URL 任务号')
assert.match(raw.view, /storedJobIdFor\(readStoredRecord\(\), profile\.value\?\.id/, '本地记录按账号隔离')
assert.match(raw.view, /syncJobQuery/, '任务号写回地址栏')
assert.match(raw.view, /async function onJobDone\(draftId\) \{\s*\n\s*await syncJobQuery\(null\)/, '跳复核页前必须先清 URL 任务号，避免 replace 回跳')
assert.match(raw.view, /<h1>AI 一键建赛<\/h1>/, '页面标题锚点')

// ---------- 四个 SFC 独立编译：模板绑定全部可解析，双 script 块合并进同一模块 ----------
const ALLOWED_CTX = new Set([
  'true', 'false', 'null', 'undefined', 'Math', 'Number', 'String', 'Boolean', 'Array', 'Object',
  'JSON', 'Date', 'console', '$event', '$slots', '$attrs', '$props', '$emit', '$refs', '$nextTick',
  'window', 'document', 'parseInt', 'parseFloat', 'isNaN', 'isFinite', 'encodeURIComponent',
  'decodeURIComponent', 'setTimeout', 'clearTimeout',
])
for (const [key, relPath] of Object.entries(TARGETS)) {
  const filename = join(ROOT, relPath)
  const { descriptor, errors } = parse(readFileSync(filename, 'utf8'), { filename })
  assert.equal(errors.length, 0, `${relPath} 解析失败`)
  assert.ok(descriptor.script && descriptor.scriptSetup, `${relPath} 需要「纯函数 <script> + <script setup>」双块`)
  const compiled = compileScript(descriptor, { id: key })
  const pureFn = { upload: 'mergeFiles', progress: 'stepStateAt', drafts: 'draftActionOf', view: 'storedJobIdFor' }[key]
  assert.ok(compiled.content.includes(`export function ${pureFn}`), `${relPath} 纯函数块应被提升到模块顶层`)
  const { code, errors: tplErrors } = compileTemplate({
    source: descriptor.template.content,
    filename,
    id: key,
    compilerOptions: { bindingMetadata: compiled.bindings },
  })
  assert.equal(tplErrors.length, 0, `${relPath} 模板编译失败：${tplErrors[0] && tplErrors[0].message}`)
  const unresolved = [...new Set([...code.matchAll(/_ctx\.([A-Za-z_$][\w$]*)/g)].map((m) => m[1]))].filter((n) => !ALLOWED_CTX.has(n))
  assert.deepEqual(unresolved, [], `${relPath} 模板引用了 setup 未声明的绑定`)
}

console.log('OK: AI 建赛首页（上传/进度/草稿续办 + jobId 接回）逻辑与文案校验通过')