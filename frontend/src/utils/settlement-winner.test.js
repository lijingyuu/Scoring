import { describe, it, expect } from 'vitest'
import { resolveSettlementWinnerSide } from './settlement-winner'

describe('resolveSettlementWinnerSide', () => {
  it('左方局分领先时左方获胜', () => {
    expect(resolveSettlementWinnerSide({ leftGameWins: 2, rightGameWins: 0 })).toBe('left')
  })

  it('右方局分领先时右方获胜', () => {
    expect(resolveSettlementWinnerSide({ leftGameWins: 0, rightGameWins: 2 })).toBe('right')
  })

  it('左方退赛时右方获胜（退赛优先于局分）', () => {
    expect(resolveSettlementWinnerSide({ retiredSide: 'left', leftGameWins: 2, rightGameWins: 0 })).toBe('right')
  })

  it('右方退赛时左方获胜（退赛优先于局分）', () => {
    expect(resolveSettlementWinnerSide({ retiredSide: 'right', leftGameWins: 0, rightGameWins: 2 })).toBe('left')
  })

  it('局分并列且无退赛时返回空串', () => {
    expect(resolveSettlementWinnerSide({ leftGameWins: 0, rightGameWins: 0 })).toBe('')
    expect(resolveSettlementWinnerSide({})).toBe('')
  })
})
