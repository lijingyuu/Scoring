const priority = ['VERIFY', 'SETTLE', 'PROMOTE', 'SCORING', 'STARTED']
const states = {
  VERIFY: '待核实', SETTLE: '待结算', PROMOTE: '待晋级', SCORING: '记分中',
  STARTED: '已有赛果', CLAIMED: '已接场', READY: '待开始', FINISHED: '已结束',
}
const phases = { ROUND_ROBIN: '循环赛', GROUP: '小组赛', KNOCKOUT: '淘汰赛' }

export function urgency(item) {
  const index = priority.indexOf(item.state)
  return index < 0 ? priority.length : index
}

// 组别选择弹窗专用排序：完整映射九种状态优先级，不改动 urgency 的业务语义。
const fullPriority = [...priority, 'CLAIMED', 'READY', 'UNKNOWN', 'FINISHED']

function choiceRank(d) {
  const index = fullPriority.indexOf(d.state)
  return index < 0 ? fullPriority.length : index
}

// 与赛事 state 相同的最高优先级组别置顶，其余按完整优先级稳定排序（同序保持原始顺序）。
export function choiceOrder(divisions, state) {
  return [...divisions].sort((a, b) =>
    Number(b.state === state) - Number(a.state === state) || choiceRank(a) - choiceRank(b))
}

export function needsAttention(item) {
  return priority.includes(item.state)
}

export function statusText(item) {
  if (item.state) {
    if (['READY', 'UNKNOWN'].includes(item.state) && item.divisions?.some(d => d.state === 'FINISHED')) return '部分组别已结束'
    if (item.state === 'STARTED' && item.finishedMatchCount === 0) return '曾记分'
    if (item.state === 'UNKNOWN' && item.generatedMatchCount > 0 && !item.pointMode) return '已生成赛程'
    return states[item.state] || '进度暂缺'
  }
  // 旧大厅接口的 1 只能表明赛程状态，无法证明曾经得分。
  return item.status === 2 ? '已结束' : item.status === 0 ? '未开始' : item.status === 1 ? '赛程开放' : '进度暂缺'
}

export function phaseText(d) {
  return phases[d.phase] || ''
}

export function progressText(d) {
  if (!d.generatedMatchCount) return ''
  return `已完成 ${d.finishedMatchCount}/${d.generatedMatchCount} 场`
}

export function details(d) {
  const labels = []
  if (d.verificationCount) labels.push(`${d.verificationCount} 场待核实`)
  if (d.pendingSettlementCount) labels.push(`${d.pendingSettlementCount} 场待结算`)
  if (d.scoringCount) labels.push(`${d.scoringCount} 场记分中`)
  return labels.join(' · ') || statusText(d)
}

export function actionText(item) {
  return { LIVE: '查看现场', RANKINGS: '查看排名', BRACKET: '查看赛果', CHOOSE: '选择组别' }[item.recommendedTarget] || '查看概览'
}

export function entryRoute(item, division) {
  const path = '/tournaments/' + encodeURIComponent(item.id)
  const target = (division || item).recommendedTarget
  const divisionId = division?.divisionId || item.recommendedDivisionId
  if (target === 'CHOOSE') return null
  if (!divisionId) return { path }
  if (target === 'LIVE') return { path, query: { view: 'live', divisionId } }
  if (target === 'RANKINGS') return { path: path + '/schedule', query: { view: 'rankings', divisionId } }
  if (target === 'BRACKET') return { path: path + '/schedule', query: { divisionId } }
  return { path, query: { divisionId } }
}
