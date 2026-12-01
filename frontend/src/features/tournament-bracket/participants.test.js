import { describe, expect, it } from 'vitest'
import { getKnockoutParticipantName } from './participants'

describe('getKnockoutParticipantName', () => {
  const playerMap = new Map([
    ['p1', '张三'],
    ['p2', '李四'],
  ])

  it('returns player name when the side id exists', () => {
    const match = { roundNum: 1, leftPlayerId: 'p1', rightPlayerId: 'p2' }
    expect(getKnockoutParticipantName({ match, side: 'left', playerMap })).toBe('张三')
    expect(getKnockoutParticipantName({ match, side: 'right', playerMap })).toBe('李四')
  })

  it('returns 轮空位 for a first-round single-participant bye', () => {
    const rightBye = { roundNum: 1, leftPlayerId: 'p1', rightPlayerId: null }
    expect(getKnockoutParticipantName({ match: rightBye, side: 'left', playerMap })).toBe('张三')
    expect(getKnockoutParticipantName({ match: rightBye, side: 'right', playerMap })).toBe('轮空位')

    const leftBye = { roundNum: 1, leftPlayerId: null, rightPlayerId: 'p2' }
    expect(getKnockoutParticipantName({ match: leftBye, side: 'left', playerMap })).toBe('轮空位')
    expect(getKnockoutParticipantName({ match: leftBye, side: 'right', playerMap })).toBe('李四')
  })

  it('returns 待定 for later rounds waiting on the previous round', () => {
    const match = { roundNum: 2, leftPlayerId: 'p1', rightPlayerId: null, status: 0 }
    expect(getKnockoutParticipantName({ match, side: 'left', playerMap })).toBe('张三')
    expect(getKnockoutParticipantName({ match, side: 'right', playerMap })).toBe('待定')
  })

  it('returns 待定 when neither side is determined', () => {
    const match = { roundNum: 2, leftPlayerId: null, rightPlayerId: null, status: 0 }
    expect(getKnockoutParticipantName({ match, side: 'left', playerMap })).toBe('待定')
    expect(getKnockoutParticipantName({ match, side: 'right', playerMap })).toBe('待定')
  })

  it('returns 轮空位 for a collapsed bye match even outside round one', () => {
    const match = { roundNum: 1, leftPlayerId: 'p1', rightPlayerId: null, status: 2 }
    expect(getKnockoutParticipantName({ match, side: 'left', playerMap })).toBe('张三')
    expect(getKnockoutParticipantName({ match, side: 'right', playerMap })).toBe('轮空位')
  })

  it('falls back to 待定 when the player map has no entry', () => {
    const match = { roundNum: 1, leftPlayerId: 'missing', rightPlayerId: null }
    expect(getKnockoutParticipantName({ match, side: 'left', playerMap })).toBe('待定')
  })
})
