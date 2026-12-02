import { describe, expect, it } from 'vitest'
import {
  bracketActionDisabled,
  bracketActionLabel,
  groupLabel,
  lineupProgress,
  roundLabel,
  teamItemActionLabel,
} from './tournament-display'

describe('tournament display', () => {
  it('轮次名称', () => {
    expect(roundLabel(1, 3)).toBe('第 1 轮')
    expect(roundLabel(2, 3)).toBe('半决赛')
    expect(roundLabel(3, 3)).toBe('决赛')
    expect(roundLabel(1, 0)).toBe('第 1 轮')
  })

  it('签表动作', () => {
    expect(bracketActionLabel({ settled: true })).toBe('战报')
    expect(bracketActionLabel({ complete: false })).toBe('待定')
    expect(bracketActionLabel({ complete: true, status: 1 })).toBe('继续')
    expect(bracketActionLabel({ complete: true, archived: true })).toBe('只读')
    expect(bracketActionDisabled({ settled: true })).toBe(false)
    expect(bracketActionDisabled({ complete: false })).toBe(true)
  })

  it('团体子项动作', () => {
    expect(teamItemActionLabel({ winnerSide: 'left' })).toBe('战报')
    expect(teamItemActionLabel({ childMatchId: 'x' })).toBe('继续')
    expect(teamItemActionLabel({}, false)).toBe('填名单')
    expect(teamItemActionLabel({}, true)).toBe('开赛')
    expect(teamItemActionLabel({}, true, true)).toBe('已结束')
  })

  it('组别名', () => {
    expect(groupLabel(1)).toBe('A 组')
    expect(groupLabel(27)).toBe('27 组')
  })

  it('名单进度', () => {
    const state = {
      sortedItems: [
        { playerCount: 1, leftMemberIds: ['a'], rightMemberIds: [] },
        { playerCount: 2, leftMemberIds: ['b', 'c'], rightMemberIds: ['d'] },
      ],
    }
    expect(lineupProgress(state, 'left')).toEqual({ used: 3, total: 3, complete: true })
    expect(lineupProgress(state, 'right')).toEqual({ used: 1, total: 3, complete: false })
  })
})
