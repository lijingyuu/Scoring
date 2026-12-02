/**
 * 把一组元素按“尽量平均”的方式分行，避免最后一行只剩一个。
 *
 * 例：5 个、每行最多 4 个 → [3, 2]；7 个 → [4, 3]；9 个 → [3, 3, 3]。
 */
export function balancedRowSizes(count, maxPerRow = 4) {
  const total = Number(count)
  const max = Math.max(1, Math.floor(Number(maxPerRow) || 1))
  if (!Number.isFinite(total) || total <= 0) return []
  const rowCount = Math.ceil(total / max)
  const base = Math.floor(total / rowCount)
  const extra = total % rowCount
  const sizes = []
  for (let index = 0; index < rowCount; index += 1) {
    sizes.push(base + (index < extra ? 1 : 0))
  }
  return sizes
}

export function balancedRows(items, maxPerRow = 4) {
  const list = Array.isArray(items) ? items : []
  const sizes = balancedRowSizes(list.length, maxPerRow)
  const rows = []
  let cursor = 0
  sizes.forEach((size) => {
    rows.push(list.slice(cursor, cursor + size))
    cursor += size
  })
  return rows
}
