/**
 * 排名模板清单与排名指标中文文案。
 * 与小程序 frontend/src/utils/ranking-options.js 保持同一份文案口径；
 * 跨项目不直接 import，此处为 admin-web 自己的副本，改动需两处同步。
 */

const CRITERION_LABELS = {
  MATCH_WINS: '胜场数',
  MATCH_WIN_DIFF: '净胜场',
  MATCH_WIN_RATE: '胜负场比',
  MATCH_POINTS: '比赛积分',
  GAME_WINS: '胜局数',
  NET_GAMES: '净胜局',
  NET_POINTS: '净胜分',
  TWO_WAY_HEAD_TO_HEAD: '两队直胜',
  MULTI_HEAD_TO_HEAD: '多队小循环',
  TEAM_ITEM_WINS: '大分胜场数',
  TEAM_ITEM_NET_WINS: '净胜大分',
  TEAM_ITEM_WIN_RATE: '大分得失比',
  TEAM_CHILD_GAME_WINS: '胜局数',
  TEAM_CHILD_NET_GAMES: '净胜局',
  TEAM_CHILD_GAME_WIN_RATE: '胜负局比',
  TEAM_CHILD_NET_POINTS: '净胜小分',
  TEAM_CHILD_POINT_WIN_RATE: '小分得失比',
  GAME_WIN_RATE: '胜负局比',
  POINT_WIN_RATE: '得失分比',
  HEAD_TO_HEAD: '胜负关系',
}

/** 与后端 RankingConfig.Criterion 枚举同序（20 项），供有序多选控件使用 */
export const RANKING_CRITERIA = [
  'MATCH_WINS', 'MATCH_WIN_DIFF', 'MATCH_WIN_RATE', 'MATCH_POINTS',
  'GAME_WINS', 'NET_GAMES', 'NET_POINTS',
  'TWO_WAY_HEAD_TO_HEAD', 'MULTI_HEAD_TO_HEAD',
  'TEAM_ITEM_WINS', 'TEAM_ITEM_NET_WINS', 'TEAM_ITEM_WIN_RATE',
  'TEAM_CHILD_GAME_WINS', 'TEAM_CHILD_NET_GAMES', 'TEAM_CHILD_GAME_WIN_RATE',
  'TEAM_CHILD_NET_POINTS', 'TEAM_CHILD_POINT_WIN_RATE',
  'GAME_WIN_RATE', 'POINT_WIN_RATE', 'HEAD_TO_HEAD',
]

export const RANKING_CRITERION_VALUES = new Set(RANKING_CRITERIA)

/** 排名模式：standard 个人 / team 团体 / relay 接力（与建赛口径一致） */
export const RANKING_MODE_STANDARD = 'standard'
export const RANKING_MODE_TEAM = 'team'
export const RANKING_MODE_RELAY = 'relay'

export function getCriterionLabel(value) {
  return CRITERION_LABELS[value] || String(value || '')
}

/** 自定义规则时的排序依据摘要（priorities 为后端返回的枚举数组） */
export function summarizePriorities(priorities) {
  const list = Array.isArray(priorities) ? priorities.filter(Boolean) : []
  if (!list.length) return '按自定义顺序逐项比较'
  return list.map(getCriterionLabel).join(' / ')
}

/** 由赛事属性推断排名模式（ volleyball 固定个人口径，其余按 participantType/teamMatchTemplate） */
export function resolveRankingMode({ sportType, participantType, teamMatchTemplate } = {}) {
  if (Number(sportType) === 1) return RANKING_MODE_STANDARD
  if (Number(participantType) === 1 && Number(teamMatchTemplate) === 2) return RANKING_MODE_RELAY
  if (Number(participantType) === 1) return RANKING_MODE_TEAM
  return RANKING_MODE_STANDARD
}

/**
 * 可选排名模板清单（含名称+中文描述）。
 * CUSTOM 表示自定义优先级，不支持在网页端一键切换（需要逐项编辑），仅用于展示当前规则。
 */
export function getRankingTemplateOptions(mode, sportType = 0) {
  if (Number(sportType) === 1) {
    return [
      {
        value: 'FIVB_VOLLEYBALL',
        name: 'FIVB标准规则',
        desc: '胜场、比赛积分、胜负局比、得失分比，再看直接交手。',
      },
      {
        value: 'VOLLEYBALL_COMMON_1',
        name: '胜场数/胜局数/得失分比',
        desc: '先按胜场数排名，若胜场数相同，依次对比胜局数、得失分比',
      },
    ]
  }
  if (mode === RANKING_MODE_RELAY) {
    return [
      {
        value: 'BADMINTON_RELAY_COMMON_1',
        name: '胜场数/两队直胜/小分得失比',
        desc: '先按胜场数排名，若两队胜场相同先看直接交手，再看小分得失比。',
      },
    ]
  }
  if (mode === RANKING_MODE_TEAM) {
    return [
      {
        value: 'BWF_BADMINTON',
        name: 'BWF标准规则',
        desc: '胜场优先；两人同分先看直胜，再看净胜局、净胜分。',
      },
      {
        value: 'BADMINTON_TEAM_COMMON_1',
        name: '常用模板一',
        desc: '胜场；两队直胜，多队看场内大分、场内局、局内小分。',
      },
    ]
  }
  return [
    {
      value: 'BWF_BADMINTON',
      name: 'BWF标准规则',
      desc: '胜场优先；两人同分先看直胜，再看净胜局、净胜分。',
    },
    {
      value: 'BADMINTON_COMMON_1',
      name: '胜场数/净胜局/得失分比',
      desc: '先按胜场数排名，若胜场数相同，依次对比净胜局、得失分比。',
    },
  ]
}

/** 模板枚举 → 展示名称（含自定义），找不到时原样返回 */
export function rankingTemplateLabel(template, priorities = []) {
  if (template === 'CUSTOM') return '自定义'
  const all = [
    ...getRankingTemplateOptions(RANKING_MODE_STANDARD, 1),
    ...getRankingTemplateOptions(RANKING_MODE_STANDARD, 0),
    ...getRankingTemplateOptions(RANKING_MODE_TEAM),
    ...getRankingTemplateOptions(RANKING_MODE_RELAY),
  ]
  const hit = all.find((option) => option.value === template)
  if (hit) return hit.name
  if (Array.isArray(priorities) && priorities.length) return '自定义'
  return template || '默认规则'
}
