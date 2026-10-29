#!/usr/bin/env node
/**
 * 混沌测试日志审查器：读取 run.mjs 产物，输出 report.md / findings.json。
 *
 * 用法：
 *   node scripts/chaos-2026/audit.mjs --run chaos-night-20261029-2200
 *   node scripts/chaos-2026/audit.mjs --dir outputs/chaos-2026/<runId>
 *
 * 审查口径：
 *   1. verdict=BUG / BUG_5XX / ERROR 一律视为真实缺陷；
 *   2. REJECT_500 = 业务拒绝被兜底成 500（状态码/文案体验问题，不算逻辑缺陷）；
 *   3. 英文错误文案、OBSERVED 中的兜底异常、慢请求单独列为体验问题；
 *   4. 覆盖缺口按探针清单核对，缺哪条一眼可见。
 */

import fs from 'node:fs'
import path from 'node:path'
import process from 'node:process'
import { fileURLToPath } from 'node:url'

const HERE = path.dirname(fileURLToPath(import.meta.url))
const ROOT = path.resolve(HERE, '..', '..')

function parseArgs(argv) {
  const out = {}
  for (let i = 0; i < argv.length; i++) {
    if (!argv[i].startsWith('--')) continue
    const k = argv[i].slice(2)
    const v = argv[i + 1]
    if (v && !v.startsWith('--')) { out[k] = v; i++ } else { out[k] = true }
  }
  return out
}

const args = parseArgs(process.argv.slice(2))

function latestRunDir() {
  const base = path.join(ROOT, 'outputs', 'chaos-2026')
  if (!fs.existsSync(base)) return null
  const dirs = fs.readdirSync(base).map((x) => path.join(base, x)).filter((p) => fs.statSync(p).isDirectory())
  dirs.sort((a, b) => fs.statSync(b).mtimeMs - fs.statSync(a).mtimeMs)
  return dirs[0] || null
}

const runDir = args.dir ? path.resolve(args.dir) : (args.run ? path.join(ROOT, 'outputs', 'chaos-2026', String(args.run)) : latestRunDir())
if (!runDir || !fs.existsSync(runDir)) {
  console.error('找不到运行目录，请用 --run <runId> 或 --dir <path> 指定')
  process.exit(1)
}

const actionsFile = path.join(runDir, 'actions.jsonl')
const summaryFile = path.join(runDir, 'summary.json')
const backendLog = args['backend-log'] ? path.resolve(args['backend-log']) : path.join(ROOT, 'logs', 'chaos-backend-8081.log')

const rows = []
for (const line of fs.readFileSync(actionsFile, 'utf8').split('\n')) {
  if (!line.trim()) continue
  try { rows.push(JSON.parse(line)) } catch { /* skip */ }
}

const summary = fs.existsSync(summaryFile) ? JSON.parse(fs.readFileSync(summaryFile, 'utf8')) : {}
const cfg = summary.config || {}

const EXPECTED_PROBES = [
  'create.probe.emptyName', 'create.probe.longName', 'create.probe.adminOnly', 'create.probe.samePasswords',
  'create.probe.shortPassword', 'create.probe.letterPassword',
  'referee.password.firstWithoutScorer', 'referee.auth.anonymous', 'referee.auth.wrong',
  'referee.auth.scorer', 'referee.auth.admin', 'referee.auth.promote', 'referee.auth.noDowngrade',
  'referee.list.anonymous', 'referee.list.creator', 'referee.list.admin', 'referee.list.scorer', 'referee.list.stranger',
  'referee.remove.adminRemovesAdmin', 'referee.remove.removeCreator', 'referee.remove.adminRemovesScorer',
  'match.lock.afterRevoke', 'referee.password.adminCannot', 'referee.password.sameAsOther',
  'referee.password.changeScorer', 'referee.password.changeAdmin',
  'teams.get.anonymous', 'team.rename.blank', 'team.rename.tooLong', 'team.add.duplicateJersey', 'team.add.zeroJersey',
  'team.update.twoCaptains', 'team.update.unsetCaptainOnly', 'team.delete.allMembers', 'team.delete.unknownMember',
  'team.update.captainSwapAtomic', 'team.update.byScorer',
  'ranking.get.anonymous', 'ranking.put.byScorer', 'ranking.put.emptyPriorities', 'ranking.put.duplicatePriority',
  'ranking.put.unknownPriority', 'ranking.put.valid', 'qualification.overrides.beforeGroupDone',
  'knockout.preview.byScorer', 'knockout.preview.beforeGroupDone', 'knockout.generate.byScorer',
  'match.lock.anonymous', 'match.lock.stranger', 'match.lock.scorer', 'match.lock.conflict',
  'match.lock.sameUserPreempt', 'match.heartbeat.wrongToken', 'match.finish.noLockToken',
  'match.finish.wrongWinner', 'match.finish.tieGame', 'match.finish.valid', 'match.finish.duplicate',
  'match.restart.byScorerFinished', 'match.restart.byAdmin', 'match.report.sealBeforeFinish',
  'ranking.put.afterGroupDone', 'knockout.preview.afterGroupDone', 'knockout.generate.duplicate',
  'ranking.put.afterKnockoutLocked', 'ranking.put.force', 'qualification.overrides.afterKnockout',
  'archive.byAdmin', 'archive.read.stranger', 'archive.read.creator', 'archive.write.ranking',
  'archive.write.refereeAuth', 'archive.write.teams', 'archive.unarchive.byAdmin', 'archive.unarchive.byCreator',
  'archive.unfinished',
]

const bugs = rows.filter((r) => r.verdict === 'BUG')
const bugs5xx = rows.filter((r) => r.verdict === 'BUG_5XX')
const errors = rows.filter((r) => r.verdict === 'ERROR' || r.verdict === 'REJECT_500')
const observed = rows.filter((r) => r.verdict === 'OBSERVED')
const slow = rows.filter((r) => (r.ms || 0) > 1500)
const english = rows.filter((r) => r.englishMessage)

function keyOf(r) {
  return `${r.action} || ${r.status || '-'} || ${String(r.message || r.note || '').slice(0, 80)}`
}

function group(list) {
  const map = new Map()
  for (const r of list) {
    const k = keyOf(r)
    if (!map.has(k)) map.set(k, { key: k, count: 0, samples: [], first: r.ts, last: r.ts })
    const g = map.get(k)
    g.count++
    g.last = r.ts
    if (g.samples.length < 3) g.samples.push(r)
  }
  return [...map.values()].sort((a, b) => b.count - a.count)
}

function fmtReq(r) {
  if (!r.request) return '-'
  const body = r.request.body === undefined ? '' : JSON.stringify(r.request.body)
  return `${r.request.method} ${r.request.path}${body ? ` body=${body.slice(0, 240)}` : ''}`
}

function fmtResp(r) {
  const data = r.response === undefined ? '' : JSON.stringify(r.response)
  return `${r.status || '-'} ${r.code ?? ''} ${r.message ? `msg=${r.message}` : ''} ${data ? `data=${data.slice(0, 300)}` : ''}`.trim()
}

function table(headers, lines) {
  if (!lines.length) return '_无_'
  return [
    `| ${headers.join(' | ')} |`,
    `| ${headers.map(() => '---').join(' | ')} |`,
    ...lines,
  ].join('\n')
}

// ---------- 覆盖 ----------
const covered = new Set(rows.map((r) => r.action))
const missing = EXPECTED_PROBES.filter((p) => !covered.has(p))
const probeRows = rows.filter((r) => r.tier === 'probe' && String(r.action || '').startsWith('probe:') && !String(r.action).startsWith('probe:scenario.'))
const scenarioRows = rows.filter((r) => String(r.action || '').startsWith('probe:scenario.'))
const probeFail = probeRows.filter((r) => r.verdict !== 'PASS')
const probeTotal = probeRows.length
const probePass = probeRows.filter((r) => r.verdict === 'PASS').length

// ---------- 后端日志 ----------
let backendInfo = null
if (fs.existsSync(backendLog)) {
  const text = fs.readFileSync(backendLog, 'utf8')
  const lines = text.split('\n')
  const errs = []
  let current = null
  for (const line of lines) {
    if (/ ERROR .* (unhandled_exception|illegal_state|GlobalExceptionHandler)/.test(line)) {
      if (current) errs.push(current)
      current = { head: line.trim(), stack: [] }
    } else if (current && /^\s+at /.test(line)) {
      if (current.stack.length < 12) current.stack.push(line.trim())
    } else if (current && line.trim() && !/^\s+at /.test(line)) {
      if (current.stack.length < 12) current.stack.push(line.trim().slice(0, 300))
    }
  }
  if (current) errs.push(current)

  const classes = new Map()
  for (const e of errs) {
    const m = e.stack.find((s) => /^[a-zA-Z0-9_.$]+(Exception|Error)\b/.test(s))
      || (e.head.includes('illegal_state') ? 'IllegalStateException' : 'unknown')
    const cls = String(m).split(':')[0]
    classes.set(cls, (classes.get(cls) || 0) + 1)
  }
  backendInfo = {
    totalErrorBlocks: errs.length,
    classes: [...classes.entries()].sort((a, b) => b[1] - a[1]),
    samples: errs.slice(-5),
  }
}

// ---------- 发现汇总 ----------
const bugGroups = group([...bugs, ...bugs5xx])
const reject500Groups = group(rows.filter((r) => r.verdict === 'REJECT_500'))
const englishGroups = group(english.filter((r) => r.status >= 400 && !/^success$/i.test(String(r.message || ''))))
const observed5xx = group(observed.filter((r) => r.status >= 500))

const findings = {
  runDir,
  config: cfg,
  scale: {
    actions: rows.length,
    matchesFinished: summary.stats?.matchesFinished ?? null,
    matchesAttempted: summary.stats?.matchesAttempted ?? null,
    tournaments: summary.stats?.tournamentsCreated ?? null,
    durationMin: cfg.durationMin ?? null,
  },
  verdicts: summary.stats?.verdicts || {},
  probes: { total: probeTotal, pass: probePass, fail: probeFail },
  scenarioInvariants: {
    total: scenarioRows.length,
    pass: scenarioRows.filter((r) => r.verdict === 'PASS').length,
    fail: scenarioRows.filter((r) => r.verdict !== 'PASS').length,
  },
  bugs: bugGroups,
  reject500: reject500Groups,
  english: englishGroups,
  observed5xx,
  slow: slow.slice(-30),
  coverage: { missing, coveredActions: covered.size },
  backend: backendInfo,
}

fs.writeFileSync(path.join(runDir, 'findings.json'), JSON.stringify(findings, null, 2), 'utf8')

// ---------- Markdown ----------
const md = []
md.push(`# 混沌测试审查报告 · ${path.basename(runDir)}`)
md.push('')
md.push(`> 生成时间：${new Date().toISOString()}  `)
md.push(`> 运行目录：\`${runDir}\`  `)
md.push(`> 后端地址：\`${cfg.base || '-'}\` · 种子：\`${cfg.seed ?? '-'}\` · 预算：${cfg.durationMin ?? '-'} 分钟 / 目标 ${cfg.targetMatches ?? '-'} 场`)
md.push('')

md.push('## 1. 结论摘要')
md.push('')
md.push(table(['指标', '数值'], [
  `| 动作总数 | ${rows.length} |`,
  `| 完赛比赛 | ${summary.stats?.matchesFinished ?? '-'} |`,
  `| 创建赛事 | ${summary.stats?.tournamentsCreated ?? '-'} |`,
  `| 探针巡演 | ${probePass}/${probeTotal} 通过（失败 ${probeFail}） |`,
  `| 场景不变式 | ${scenarioRows.filter((r) => r.verdict === 'PASS').length}/${scenarioRows.length} 通过 |`,
  `| 真实缺陷 BUG / 5xx | ${bugs.length} / ${bugs5xx.length} |`,
  `| 业务 500（状态码体验） | ${reject500Groups.reduce((s, g) => s + g.count, 0)} |`,
  `| 英文错误文案 | ${englishGroups.reduce((s, g) => s + g.count, 0)} |`,
  `| 慢请求 >1.5s | ${slow.length} |`,
]))
md.push('')

md.push('## 2. 真实缺陷（按频次）')
md.push('')
if (!bugGroups.length) {
  md.push('本轮未捕获断言级缺陷。')
} else {
  for (const g of bugGroups.slice(0, 20)) {
    md.push(`### ${g.count}× \`${g.key}\``)
    md.push('')
    md.push(`时间窗：${g.first} ~ ${g.last}`)
    md.push('')
    md.push('```')
    md.push(`请求: ${fmtReq(g.samples[0])}`)
    md.push(`响应: ${fmtResp(g.samples[0])}`)
    md.push('```')
    md.push('')
  }
}

md.push('## 3. 状态码与文案（体验问题）')
md.push('')
md.push('### 3.1 业务拒绝被映射为 500')
md.push('')
md.push(table(['次数', '动作', '消息'], reject500Groups.slice(0, 15).map((g) => `| ${g.count} | \`${g.samples[0].action}\` | ${g.samples[0].message || ''} |`)))
md.push('')
md.push('### 3.2 英文错误文案')
md.push('')
md.push(table(['次数', '动作', '消息'], englishGroups.slice(0, 20).map((g) => `| ${g.count} | \`${g.samples[0].action}\` | \`${g.samples[0].message || ''}\` |`)))
md.push('')
md.push('### 3.3 OBSERVED 中的 5xx')
md.push('')
md.push(table(['次数', '动作', '消息'], observed5xx.slice(0, 10).map((g) => `| ${g.count} | \`${g.samples[0].action}\` | ${g.samples[0].message || ''} |`)))
md.push('')

md.push('## 4. 探针不变式失败')
md.push('')
const failLines = probeRows.filter((r) => r.verdict !== 'PASS').map((r) => `| \`${r.action.replace('probe:', '')}\` | ${r.note || ''} |`)
md.push(table(['不变式', '证据'], failLines.slice(0, 40)))
md.push('')

md.push('## 5. 覆盖缺口')
md.push('')
if (!missing.length) md.push('探针清单全部命中。')
else md.push(missing.map((m) => `- \`${m}\``).join('\n'))
md.push('')
md.push(`本 run 实际触达 ${covered.size} 种动作。`)
md.push('')

md.push('## 6. 后端异常日志聚类')
md.push('')
if (!backendInfo) {
  md.push('未找到后端日志（用 `--backend-log` 指定路径）。')
} else {
  md.push(`ERROR 块 ${backendInfo.totalErrorBlocks} 个。`)
  md.push('')
  md.push(table(['异常类', '次数'], backendInfo.classes.slice(0, 10).map(([c, n]) => `| \`${c}\` | ${n} |`)))
  md.push('')
  md.push('<details><summary>最后 5 段堆栈（节选）</summary>')
  md.push('')
  md.push('```')
  for (const s of backendInfo.samples) {
    md.push(s.head)
    md.push(...s.stack.slice(0, 8))
    md.push('')
  }
  md.push('```')
  md.push('</details>')
  md.push('')
}

md.push('## 7. 慢请求样本')
md.push('')
md.push(table(['动作', '耗时ms', '状态', '时间'], slow.slice(-20).map((r) => `| \`${r.action}\` | ${r.ms} | ${r.status} | ${r.ts} |`)))
md.push('')

md.push('## 8. 复现与下一步')
md.push('')
md.push('1. 缺陷复现优先用 `actions.jsonl` 里的 `seq/ts/request` 三元组，`request.body` 已脱敏但保留全部业务字段。')
md.push('2. 探针失败项直接对应 `run.mjs` 中的同名探针，可单独重跑该段。')
md.push('3. 5xx 需对照后端日志的 `unhandled_exception` 堆栈定位；`illegal_state` 多为业务异常未映射状态码。')
md.push('')

fs.writeFileSync(path.join(runDir, 'report.md'), md.join('\n'), 'utf8')

// ---------- 控制台摘要 ----------
console.log('==============================================')
console.log(`混沌审查: ${path.basename(runDir)}`)
console.log(`动作 ${rows.length} · 完赛 ${summary.stats?.matchesFinished ?? '-'} · 探针 ${probePass}/${probeTotal}`)
console.log(`BUG ${bugs.length} · 5xx ${bugs5xx.length} · 业务500 ${reject500Groups.reduce((s, g) => s + g.count, 0)} · 英文文案 ${englishGroups.reduce((s, g) => s + g.count, 0)}`)
console.log('----------------------------------------------')
for (const g of bugGroups.slice(0, 8)) console.log(`BUG ${g.count}x ${g.key}`)
for (const g of reject500Groups.slice(0, 5)) console.log(`500拒绝 ${g.count}x ${g.samples[0].action} :: ${g.samples[0].message}`)
console.log('----------------------------------------------')
console.log(`报告: ${path.join(runDir, 'report.md')}`)
console.log(`明细: ${path.join(runDir, 'findings.json')}`)
