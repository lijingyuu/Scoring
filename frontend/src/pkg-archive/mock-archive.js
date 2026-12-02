/**
 * P6 收藏/创建/归档样张。
 *
 * 只在 demo 构建（VITE_USE_MOCK=true）下启用；收藏切换与取消归档只改内存列表。
 */
import { MOCK_ENABLED } from '@/utils/demo'
import { mockTournaments } from '@/pages/dev/mock-data'

function clone(item, extra = {}) {
  return {
    ...item,
    archived: false,
    ...extra,
  }
}

const store = {
  favorites: mockTournaments.filter((item) => item.favorite).map((item) => clone(item)),
  created: mockTournaments.filter((item) => item.creator).map((item) => clone(item)),
  archived: mockTournaments
    .filter((item) => Number(item.status) === 2)
    .map((item) => clone(item, { archived: true })),
}

function finish(state) {
  state.loading = false
  state.error = ''
  return { ok: true }
}

export function seedMockArchiveList(state, type) {
  if (!MOCK_ENABLED || !state) return false
  const listType = type === 'created' ? 'created' : 'favorites'
  state.listType = listType
  state.tournaments = store[listType].map((item) => clone(item))
  finish(state)
  return true
}

export function mockToggleFavorite(state, item) {
  if (!item?.id) return false
  const target = state.tournaments.find((entry) => entry.id === item.id)
  if (target) {
    target.favorite = !target.favorite
    target.favoriteCount = Math.max(0, Number(target.favoriteCount || 0) + (target.favorite ? 1 : -1))
    if (!target.favorite) {
      state.tournaments = state.tournaments.filter((entry) => entry.id !== item.id)
    }
  }
  store.favorites = state.tournaments
    .filter((entry) => entry.favorite && !entry.archived)
    .map((entry) => clone(entry))
  return true
}

/** 详情页样张收藏后，同步到收藏/创建/归档列表。 */
export function syncMockFavorite(item) {
  if (!MOCK_ENABLED || !item?.id) return
  const base = mockTournaments.find((entry) => entry.id === item.id) || {}
  const merged = { ...clone(base), ...item, archived: !!item.archived }
  for (const list of [store.favorites, store.created, store.archived]) {
    const target = list.find((entry) => entry.id === item.id)
    if (target) {
      target.favorite = !!item.favorite
      target.favoriteCount = Number(item.favoriteCount || 0)
    }
  }
  if (merged.favorite) {
    if (!store.favorites.some((entry) => entry.id === item.id)) {
      store.favorites.unshift(merged)
    }
  } else {
    store.favorites = store.favorites.filter((entry) => entry.id !== item.id)
  }
}

export function seedMockArchived(state) {
  if (!MOCK_ENABLED || !state) return false
  state.archivedList = store.archived.map((item) => clone(item, { archived: true }))
  finish(state)
  return true
}

export function mockUnarchive(state, tournamentId) {
  if (!tournamentId) return { ok: false, error: '' }
  store.archived = store.archived.filter((item) => item.id !== tournamentId)
  state.archivedList = store.archived.map((item) => clone(item, { archived: true }))
  return { ok: true }
}
