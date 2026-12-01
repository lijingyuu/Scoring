/**
 * 展示格式化工具（纯 UI 层）。
 *
 * 只做“领域值 → 可读文本”的映射，不发起请求、不持有状态。
 * 控制器不引用本模块；页面与共享组件按需调用。
 */

export const SPORT_LABELS = {
  0: '羽毛球',
  1: '排球',
}

export const PARTICIPANT_LABELS = {
  0: '个人赛',
  1: '团体赛',
}

export const TEAM_TEMPLATE_LABELS = {
  0: '无',
  1: '苏迪曼杯 5 项',
  2: '接力追分',
  3: '自定义多项',
}

export const TOURNAMENT_TYPE_LABELS = {
  0: '淘汰赛',
  1: '小组 + 淘汰',
  2: '循环赛',
}

export const STATUS_LABELS = {
  0: '即将开始',
  1: '进行中',
  2: '已结束',
  3: '已结束',
}

export const STATUS_TONES = {
  0: 'soon',
  1: 'live',
  2: 'ended',
  3: 'ended',
}

export function pad2(value) {
  const num = Number(value)
  if (!Number.isFinite(num)) return '00'
  return num < 10 ? `0${Math.trunc(num)}` : String(Math.trunc(num))
}

export function sportLabel(sportType) {
  return SPORT_LABELS[Number(sportType)] || '赛事'
}

export function sportShort(sportType) {
  return Number(sportType) === 1 ? '排' : '羽'
}

export function participantLabel(participantType) {
  return PARTICIPANT_LABELS[Number(participantType)] || '参赛'
}

export function teamTemplateLabel(template) {
  return TEAM_TEMPLATE_LABELS[Number(template)] || ''
}

export function tournamentTypeLabel(tournamentType, roundRobinRounds = 1) {
  const base = TOURNAMENT_TYPE_LABELS[Number(tournamentType)] || '赛制'
  if (Number(tournamentType) === 2 && Number(roundRobinRounds) > 1) {
    return `双循环 × ${Number(roundRobinRounds)}`
  }
  return base
}

export function statusLabel(status) {
  return STATUS_LABELS[Number(status)] || '未知'
}

export function statusTone(status) {
  return STATUS_TONES[Number(status)] || 'ended'
}

export function bestOfText(bestOf) {
  const value = Number(bestOf)
  return value > 0 ? `BO${value}` : ''
}

export function ruleSummary({ bestOf, pointsToWin } = {}) {
  const parts = []
  if (bestOfText(bestOf)) parts.push(bestOfText(bestOf))
  if (Number(pointsToWin) > 0) parts.push(`${Number(pointsToWin)} 分`)
  return parts.join(' · ')
}

export function divisionRuleText(division = {}) {
  const format = tournamentTypeLabel(division.tournamentType, division.roundRobinRounds)
  const rule = ruleSummary(division)
  return [format, rule].filter(Boolean).join(' · ')
}

export function divisionStageLabel(division = {}) {
  const status = Number(division.status || 0)
  if (status === 2) return '已结束'
  if (status === 1) {
    const stage = Number(division.currentStage || 0)
    if (stage >= 2) return '淘汰赛进行中'
    return '小组赛进行中'
  }
  if (division.knockoutGenerated) return '签表已生成'
  if (division.groupStageStarted) return '小组赛已开始'
  return '未开始'
}

export function matchRoundLabel(roundNum, matchIndex) {
  const round = Number(roundNum || 0)
  const index = Number(matchIndex || 0)
  const roundText = round > 0 ? `第 ${round} 轮` : '比赛'
  return index > 0 ? `${roundText} · 第 ${index} 场` : roundText
}

export function formatDateText(value) {
  if (!value) return ''
  const text = String(value)
  // "2026-06-10T08:00:00" / "2026-06-10 08:00:00" / "2026-06-10"
  const date = text.slice(0, 10)
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) return text
  return date.replace(/-/g, '.')
}

export function formatTimeText(value) {
  if (!value) return ''
  const text = String(value)
  const match = text.match(/[T ](\d{2}:\d{2})/)
  return match ? match[1] : ''
}

export function formatDateTimeText(value) {
  const date = formatDateText(value)
  const time = formatTimeText(value)
  return [date, time].filter(Boolean).join(' ')
}

export function scoreText(scoreDisplay) {
  if (!scoreDisplay) return ''
  return String(scoreDisplay).replace(/,/g, ' / ')
}

export function favoriteText(count) {
  const value = Number(count)
  return Number.isFinite(value) && value > 0 ? String(value) : '0'
}

export function tournamentMetaParts(item = {}) {
  const parts = []
  if (item.location) parts.push(String(item.location))
  parts.push(tournamentTypeLabel(item.tournamentType, item.roundRobinRounds))
  const rule = ruleSummary(item)
  if (rule) parts.push(rule)
  return parts.filter(Boolean)
}

export function tournamentKindText(item = {}) {
  const participant = Number(item.participantType || 0)
  if (participant === 0) return '个人赛'
  const template = Number(item.teamMatchTemplate || 0)
  return template > 0 ? teamTemplateLabel(template) : '团体赛'
}
