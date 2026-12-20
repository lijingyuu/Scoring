export const stages = { GROUP: '小组赛', KNOCKOUT: '淘汰赛', LEAGUE: '循环赛' }
export const groupLabel = n => n ? (n <= 26 ? String.fromCharCode(64 + n) : n) + ' 组' : ''
export const courtLabel = row => row.courtNo ? row.courtNo + ' 号场' : ''
export const roundLabel = row => [groupLabel(row.groupNo), row.roundLabel].filter(Boolean).join(' · ')
export const official = row => ['FINISHED', 'RETIRED'].includes(row.state)

// Input order is stable by round, group, match index and ID. Never sort by points.
export function displayLayout(data) {
  if (!data) return { rows: [] }
  const { matches, progress, standings, stage } = data
  const live = matches.filter(m => m.state === 'LIVE' && m.leftName && m.rightName)
    .sort((a, b) => (a.courtNo ?? Infinity) - (b.courtNo ?? Infinity))
  if (live.length) return { kind: 'live', rows: live, title: live.length === 1 ? '比赛进行中' : live.length + ' 场进行中' }
  const pending = matches.filter(m => m.state === 'PENDING')
  if (pending.length) return { rows: pending, title: '赛果待确认' }
  const complete = progress.total > 0 && progress.finished === progress.total
  const finished = matches.filter(official).sort((a, b) => b.roundNum - a.roundNum)
  if (complete) {
    const title = stage === 'GROUP' ? '小组赛结束' : '最终赛果'
    if (stage === 'KNOCKOUT') {
      const final = finished.find(m => m.roundLabel === '决赛')
      if (final) return { kind: 'final', rows: [final], title, bronze: finished.find(m => m.roundLabel === '季军赛') }
    }
    if (standings?.length) return { kind: 'ranks', rows: standings, title }
    return { rows: finished, title }
  }
  const upcoming = matches.filter(m => m.leftName && m.rightName && ['READY', 'UPCOMING'].includes(m.state))
  const ready = upcoming.filter(m => m.state === 'READY')
  if (ready.length) return { rows: ready, title: '准备中' }
  if (matches.some(m => m.state === 'BREAK')) return { rows: [], title: '比赛间歇' }
  if (!data.pointMode && finished.length) return { rows: finished, title: '已完赛对阵' }
  if (upcoming.length) {
    const round = upcoming[0].roundNum
    return { rows: upcoming.filter(m => m.roundNum === round), title: progress.finished || stage === 'KNOCKOUT' ? '接下来的对阵' : '首轮对阵' }
  }
  return { rows: finished, title: finished.length ? '已完赛对阵' : matches.length ? '等待对阵确定' : '暂无赛程' }
}
