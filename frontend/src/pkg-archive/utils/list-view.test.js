import { describe, expect, it } from 'vitest'
import { archiveView, archivedAtText, isArchiveTab } from './list-view'

describe('archive list view', () => {
  it('收藏与创建各有标题', () => {
    expect(archiveView('favorites').title).toBe('我的收藏')
    expect(archiveView('created').title).toBe('我的创建')
    expect(archiveView('unknown').title).toBe('我的收藏')
  })

  it('只接受两个页签', () => {
    expect(isArchiveTab('favorites')).toBe(true)
    expect(isArchiveTab('created')).toBe(true)
    expect(isArchiveTab('archived')).toBe(false)
  })

  it('归档时间只展示日期', () => {
    expect(archivedAtText({ archivedAt: '2026-10-12T09:00:00' })).toBe('2026.10.12')
    expect(archivedAtText({})).toBe('')
  })
})
