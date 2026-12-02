import { describe, expect, it } from 'vitest'
import { mockToggleFavorite, mockUnarchive } from '@/pages/dev/mock-archive'

describe('mock archive actions', () => {
  it('收藏取消后从收藏列表移除', () => {
    const state = {
      tournaments: [
        { id: 'mock-1', favorite: true, favoriteCount: 12 },
        { id: 'mock-3', favorite: true, favoriteCount: 5 },
      ],
    }
    expect(mockToggleFavorite(state, state.tournaments[0])).toBe(true)
    expect(state.tournaments).toHaveLength(1)
    expect(state.tournaments[0].id).toBe('mock-3')
  })

  it('取消归档后从归档列表移除', () => {
    const state = {
      archivedList: [
        { id: 'mock-3', archived: true },
        { id: 'mock-6', archived: true },
      ],
    }
    expect(mockUnarchive(state, 'mock-3').ok).toBe(true)
    expect(state.archivedList).toHaveLength(1)
    expect(state.archivedList[0].id).toBe('mock-6')
  })
})
