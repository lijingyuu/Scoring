import { describe, expect, it } from 'vitest'
import {
  buildSegmentRail,
  buildVisualTeams,
  currentSegmentSummary,
  isRelayLineupComplete,
  pairText,
  segmentTargetOf,
} from './relay-display'

function item(no, left = ['张三', '李四'], right = ['王五', '赵六']) {
  return {
    displayOrder: no,
    itemCode: 'R' + no,
    itemName: '第 ' + no + ' 段',
    leftMembers: left.map((name, index) => ({ id: 'l' + no + index, name })),
    rightMembers: right.map((name, index) => ({ id: 'r' + no + index, name })),
  }
}

const ITEMS = [item(1), item(2), item(3)]

describe('segmentTargetOf', () => {
  it('按基础分递增并在总分封顶', () => {
    expect(segmentTargetOf(10, 1, 30)).toBe(10)
    expect(segmentTargetOf(10, 2, 30)).toBe(20)
    expect(segmentTargetOf(10, 3, 30)).toBe(30)
    expect(segmentTargetOf(10, 4, 30)).toBe(30)
  })

  it('总分缺失时保持基础分倍数', () => {
    expect(segmentTargetOf(10, 2, 0)).toBe(20)
  })
})

describe('buildSegmentRail', () => {
  it('已完成段显示累计比分，当前段 LIVE，未来段 —', () => {
    const rail = buildSegmentRail({
      items: ITEMS,
      segmentScores: [{ segmentNo: 1, leftScore: 10, rightScore: 8 }],
      currentSegmentNo: 2,
      baseScore: 10,
      targetScore: 30,
    })
    expect(rail.map((seg) => seg.state)).toEqual(['done', 'live', 'upcoming'])
    expect(rail[0].scoreText).toBe('10:8')
    expect(rail[1].scoreText).toBe('LIVE')
    expect(rail[2].scoreText).toBe('—')
    expect(rail.map((seg) => seg.target)).toEqual([10, 20, 30])
  })

  it('段末决策期间当前段已记分时按已完成显示', () => {
    const rail = buildSegmentRail({
      items: ITEMS,
      segmentScores: [
        { segmentNo: 1, leftScore: 10, rightScore: 8 },
        { segmentNo: 2, leftScore: 20, rightScore: 17 },
      ],
      currentSegmentNo: 2,
      baseScore: 10,
      targetScore: 30,
    })
    expect(rail[1].state).toBe('done')
    expect(rail[1].scoreText).toBe('20:17')
  })

  it('没有明细时返回空段轨', () => {
    expect(buildSegmentRail()).toEqual([])
  })
})

describe('buildVisualTeams', () => {
  const detail = { leftTeam: { name: '主队' }, rightTeam: { name: '客队' } }

  it('未换边时保持原始左右', () => {
    const visual = buildVisualTeams({ detail, sidesSwapped: false, leftScore: 12, rightScore: 9 })
    expect(visual.left).toMatchObject({ side: 'left', name: '主队', score: 12 })
    expect(visual.right).toMatchObject({ side: 'right', name: '客队', score: 9 })
  })

  it('换边后队名与比分整体对调，记分侧不变', () => {
    const visual = buildVisualTeams({ detail, sidesSwapped: true, leftScore: 12, rightScore: 9 })
    expect(visual.left).toMatchObject({ side: 'right', name: '客队', score: 9 })
    expect(visual.right).toMatchObject({ side: 'left', name: '主队', score: 12 })
  })
})

describe('pairText', () => {
  it('拼接两名队员，缺人时返回未填', () => {
    expect(pairText(ITEMS[0], 'left')).toBe('张三 / 李四')
    expect(pairText({ leftMembers: [{ name: '张三' }] }, 'left')).toBe('张三')
    expect(pairText({}, 'right')).toBe('未填')
  })
})

describe('currentSegmentSummary', () => {
  it('本段净得分 = 当前累计 - 上一段段末累计', () => {
    const summary = currentSegmentSummary({
      items: ITEMS,
      segmentScores: [
        { segmentNo: 1, leftScore: 10, rightScore: 8 },
        { segmentNo: 2, leftScore: 20, rightScore: 17 },
      ],
      currentSegmentNo: 3,
      baseScore: 10,
      targetScore: 30,
      leftScore: 24,
      rightScore: 19,
      sidesSwapped: false,
    })
    expect(summary.target).toBe(30)
    expect(summary.deltaLeft).toBe(4)
    expect(summary.deltaRight).toBe(2)
    expect(summary.leftPair).toBe('张三 / 李四')
  })

  it('第一段净得分从 0 开始', () => {
    const summary = currentSegmentSummary({
      items: ITEMS,
      segmentScores: [],
      currentSegmentNo: 1,
      baseScore: 10,
      targetScore: 30,
      leftScore: 3,
      rightScore: 1,
    })
    expect(summary.deltaLeft).toBe(3)
    expect(summary.deltaRight).toBe(1)
  })

  it('换边时出场队员与净得分按视觉左右对调', () => {
    const summary = currentSegmentSummary({
      items: ITEMS,
      segmentScores: [{ segmentNo: 1, leftScore: 10, rightScore: 8 }],
      currentSegmentNo: 2,
      baseScore: 10,
      targetScore: 30,
      leftScore: 13,
      rightScore: 12,
      sidesSwapped: true,
    })
    expect(summary.visualLeftPair).toBe('王五 / 赵六')
    expect(summary.visualRightPair).toBe('张三 / 李四')
    expect(summary.visualLeftDelta).toBe(4)
    expect(summary.visualRightDelta).toBe(3)
  })
})

describe('isRelayLineupComplete', () => {
  it('每段双方各 2 人才算完整', () => {
    expect(isRelayLineupComplete(ITEMS)).toBe(true)
  })

  it('缺人或没有段时返回 false', () => {
    expect(isRelayLineupComplete([])).toBe(false)
    expect(isRelayLineupComplete([item(1), { ...item(2), leftMembers: [{ id: 'l', name: '张三' }] }])).toBe(false)
    expect(isRelayLineupComplete([{ displayOrder: 1 }])).toBe(false)
  })
})
