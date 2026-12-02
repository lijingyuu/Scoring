/**
 * 收藏/创建/归档列表的标题与空态映射。
 */

export const ARCHIVE_VIEWS = {
  favorites: {
    title: '我的收藏',
    topbar: '我的收藏',
    eyebrow: 'ARCHIVE / SAVED',
    empty: '还没有收藏的赛事',
  },
  created: {
    title: '我的创建',
    topbar: '我的创建',
    eyebrow: 'ARCHIVE / CREATED',
    empty: '还没有创建的赛事',
  },
}

export function archiveView(type) {
  return ARCHIVE_VIEWS[type] || ARCHIVE_VIEWS.favorites
}

export function isArchiveTab(type) {
  return type === 'favorites' || type === 'created'
}

export function archivedAtText(item) {
  const value = String(item?.archivedAt || '').slice(0, 10)
  return value ? value.replace(/-/g, '.') : ''
}
