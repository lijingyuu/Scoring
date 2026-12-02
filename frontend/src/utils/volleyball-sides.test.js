import { describe, expect, it } from 'vitest'
import { buildGameStartSideMap, isSideSwappedForGame, parseEventPayload } from './volleyball-sides'

describe('volleyball-sides', () => {
  it('只取 0:0 的 side_switch，后写的纠正覆盖前值', () => {
    const map = buildGameStartSideMap([
      {
        eventSeq: 1,
        eventType: 'side_switch',
        gameNo: 2,
        leftScore: 0,
        rightScore: 0,
        payloadJson: JSON.stringify({ screenLeftParticipantSide: 'right' }),
      },
      {
        eventSeq: 2,
        eventType: 'side_switch',
        gameNo: 2,
        leftScore: 8,
        rightScore: 5,
        payloadJson: JSON.stringify({ screenLeftParticipantSide: 'left' }),
      },
      {
        eventSeq: 3,
        eventType: 'side_switch',
        gameNo: 2,
        leftScore: 0,
        rightScore: 0,
        payloadJson: JSON.stringify({ runtime: { screenLeftParticipantSide: 'left' } }),
      },
    ])
    expect(map.get(2)).toBe('left')
    expect(isSideSwappedForGame(map, 2)).toBe(false)
  })

  it('没有记录默认不交换，坏 payload 不影响', () => {
    const map = buildGameStartSideMap([
      { eventSeq: 1, eventType: 'side_switch', gameNo: 3, leftScore: 0, rightScore: 0, payloadJson: '{bad' },
      { eventSeq: 2, eventType: 'score_snapshot', gameNo: 4, leftScore: 0, rightScore: 0 },
    ])
    expect(map.size).toBe(0)
    expect(isSideSwappedForGame(map, 3)).toBe(false)
    expect(parseEventPayload('{bad')).toEqual({})
  })
})
