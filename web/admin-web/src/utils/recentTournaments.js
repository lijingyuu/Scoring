const key = userId => 'eunomia.recent.' + userId

export function recentIds(userId) {
  if (!userId) return []
  try {
    const saved = localStorage.getItem(key(userId))
    if (saved) return JSON.parse(saved).filter(id => typeof id === 'string').slice(0, 5)
    return [localStorage.getItem('eunomia.last.' + userId)].filter(Boolean)
  } catch { return [] }
}

export function rememberVisit(userId, tournament) {
  if (!userId || !tournament?.id || tournament.archived) return
  const id = String(tournament.id)
  const visits = [id, ...recentIds(userId).filter(old => old !== id)].slice(0, 5)
  try { localStorage.setItem(key(userId), JSON.stringify(visits)) } catch { /* 存储受限时不影响浏览 */ }
}
