/**
 * chaos-xs-2026 只读审查器：读 actions.jsonl + summary.json，产出 report.md / findings.json。
 * 用法：node scripts/chaos-xs-2026/audit.mjs --run <runId>
 * 不触网、不写后端；只读 outputs/chaos-xs-2026/<runId>/ 产物。
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const REPO_ROOT = path.resolve(__dirname, '../..')
const args = {}
for (let i = 2; i < process.argv.length; i++) {
  const a = process.argv[i]
  if (a.startsWith('--')) { args[a.slice(2)] = process.argv[i + 1] && !process.argv[i + 1].startsWith('--') ? process.argv[++i] : true }
}
const runId = args.run
if (!runId) { console.error('用法：node audit.mjs --run <runId>'); process.exit(1) }
const dir = path.join(REPO_ROOT, 'outputs', 'chaos-xs-2026', String(runId))
if (!fs.existsSync(dir)) { console.error(`产物目录不存在：${dir}`); process.exit(1) }

const lines = fs.readFileSync(path.join(dir, 'actions.jsonl'), 'utf-8').split('\n').filter(Boolean)
const entries = lines.map((l) => { try { return JSON.parse(l) } catch { return null } }).filter(Boolean)
const summary = fs.existsSync(path.join(dir, 'summary.json')) ? JSON.parse(fs.readFileSync(path.join(dir, 'summary.json'), 'utf-8')) : {}

// 期望探针清单（与 run.mjs 探针 action 对齐；新增探针须同步本清单——文案同步坑同款约定）
// 冒烟必跑（无条件）
const EXPECTED_SMOKE = [
  'probe.auth.wrongPassword', 'probe.archive.tooEarly', 'probe.knockout.tooEarly',
  'probe.lineup.missingItem', 'probe.lineup.wrongCount', 'probe.lineup.dupMember', 'probe.lineup.foreignMember',
  'probe.lineup.validAfterRejects', 'probe.lock.sameAccountKicked',
  'probe.finish.wrongToken', 'probe.finish.double', 'probe.child.finishValid', 'probe.settle.groupEarlyRejected',
  'probe.parent.groupAutoSettle', 'probe.parent.scoreDisplay', 'parent.winnerConsistent',
  'probe.knockout.slots换人', 'probe.drawSlots.reorderOk', 'probe.drawSlots.afterLockTrace',
  'probe.archive.writeRejected',
  'S4.两子场就绪', 'S4.零5xx', 'S4.父场恰好结算', 'S4.五项计数守恒',
  'S5.零5xx', 'S5.父场终态唯一', 'S5.比分3:2',
  'smoke.小组18场', 'smoke.手动排签生成淘汰', 'smoke.赛事全完赛status2', 'smoke.归档成功',
  'create.name回读', 'create.团体模板回读', 'create.排名模板非CUSTOM', 'create.队数回读',
]
// 条件探针（依赖自然并列等状态，缺失不算覆盖缺口，仅提示）
const CONDITIONAL = ['probe.overrides.incomplete', 'smoke.并列裁定成功', 'qualification.resolveTies成功', 'child.ruleResolution', 'parent.autoSettled', 'knockout.qualifierCount', 'probe.drawSlots.reorder', 'oracle.并列块H2H小表序', 'oracle.两人并列H2H优先']
// 全量剖面：场景断言（每场景至少一条核心断言出现）
const EXPECTED_FULL_SCENARIOS = [
  'S1.恰一成功', 'S2.子场同账号顶锁kicked', 'S3.父锁存活探测', 'S3b.父场结算不变量完好',
  'S4.父场恰好结算', 'S5.父场终态唯一', 'S6.五项全完赛才结算', 'S7.创建者改密成功',
  'S8.幂等重放', 'S9.重开成功', 'S10.名单整版一致（旧或新）', 'S11.恰一成功',
  'S12.零5xx', 'S14.恒恰1队长', 'S15.归档成功', 'S16.授权恰1行', 'S17.移除清锁', 'S18.过期接管成功',
]
const isFull = summary.profile === 'full'
const EXPECTED_PROBES = isFull ? EXPECTED_FULL_SCENARIOS : EXPECTED_SMOKE

const byVerdict = {}
const bugs = []
const slow = []
const english = []
const probeSeen = new Set()
for (const e of entries) {
  byVerdict[e.verdict] = (byVerdict[e.verdict] || 0) + 1
  if (e.verdict === 'BUG' || e.verdict === 'BUG_5XX') bugs.push(e)
  if (e.ms > 1500) slow.push(e)
  if (e.tier === 'probe') probeSeen.add(e.action)
  const msg = e.msg || ''
  if (/^[\x00-\x7F]+$/.test(msg) && msg.length > 6 && /[a-zA-Z]{3,}/.test(msg) && !/^success$/i.test(msg) && e.status >= 400 && e.status < 500) english.push(e)
}
const missingProbes = EXPECTED_PROBES.filter((p) => !probeSeen.has(p))
// 聚类
const clusters = new Map()
for (const b of bugs) {
  const key = `${b.action || b.path} | ${b.status} | ${(b.msg || '').slice(0, 80)}`
  if (!clusters.has(key)) clusters.set(key, { key, count: 0, sample: b })
  clusters.get(key).count++
}
const findings = [...clusters.values()].sort((a, b) => b.count - a.count).map((c) => ({
  severity: c.sample.verdict === 'BUG_5XX' ? 'P1' : 'P2',
  action: c.sample.action, path: c.sample.path, status: c.sample.status,
  msg: c.sample.msg, actualMsg: c.sample.actualMsg, count: c.count,
  firstTs: c.sample.ts, expect: c.sample.expect,
}))
fs.writeFileSync(path.join(dir, 'findings.json'), JSON.stringify({ runId, total: entries.length, byVerdict, findings, missingProbes, englishCount: english.length, slowCount: slow.length }, null, 2))

const report = []
report.push(`# chaos-xs-2026 审查报告 — ${runId}`)
report.push('')
report.push(`- 总动作：${entries.length}（流水行数 ${lines.length}）`)
report.push(`- 判定分布：${JSON.stringify(byVerdict)}`)
report.push(`- 剖面：${summary.profile || '?'} / base：${summary.base || '?'} / seed：${summary.seed ?? '?'}`)
report.push(`- 时长：${summary.durationSec ?? '?'}s / 熔断：${summary.aborted ? '⚠️ ' + summary.abortReason : '无'}`)
report.push(`- 赛事：${(summary.tournaments || []).map((t) => t.id).join(', ') || '?'}`)
report.push('')
report.push(`## 缺陷聚类（${findings.length} 簇）`)
if (!findings.length) report.push('✅ 无 BUG / BUG_5XX')
for (const f of findings) {
  report.push(`- **[${f.severity}] ${f.action}** ×${f.count} — HTTP ${f.status} «${f.msg}»${f.actualMsg ? `（实际文案：${f.actualMsg}）` : ''}`)
}
report.push('')
report.push(`## 探针覆盖（${isFull ? 'full 场景断言' : 'smoke 必跑'} 期望 ${EXPECTED_PROBES.length}，缺失 ${missingProbes.length}）`)
if (missingProbes.length) report.push(missingProbes.map((p) => `- ❌ ${p}`).join('\n'))
else report.push('✅ 全覆盖')
const conditionalMissing = CONDITIONAL.filter((p) => !probeSeen.has(p))
if (conditionalMissing.length) report.push(`\n条件探针未触发（依赖自然并列等状态，非缺口）：${conditionalMissing.join(', ')}`)
report.push('')
report.push(`## 慢请求 >1500ms：${slow.length} 条`)
for (const s of slow.slice(0, 10)) report.push(`- ${s.action} ${s.ms}ms ${s.status}`)
report.push('')
report.push(`## 4xx 英文文案：${english.length} 条（应全中文）`)
for (const e of english.slice(0, 10)) report.push(`- ${e.action} «${e.msg}»`)
report.push('')
report.push('## 总账闭合')
const httpCount = entries.filter((e) => e.method !== 'ASSERT').length
const assertCount = entries.filter((e) => e.method === 'ASSERT').length
report.push(`- HTTP 动作 ${httpCount} + 断言 ${assertCount} = ${entries.length}（流水 ${lines.length}）${httpCount + assertCount === lines.length ? '✅' : '⚠️ 不一致'}`)
report.push('')
report.push('> 缺陷处置 SOP：seed 复现 → 源码溯源 → 最小单测红 → 修复绿 → 全量回归；修复须映射方案 §8 不变量编号。')
fs.writeFileSync(path.join(dir, 'report.md'), report.join('\n'))
console.log(report.join('\n'))
console.log(`\n产物：${path.join(dir, 'report.md')} / findings.json`)
process.exit(findings.some((f) => f.severity === 'P1') ? 2 : 0)