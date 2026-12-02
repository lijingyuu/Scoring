import { describe, expect, it } from 'vitest'
import { balancedRowSizes, balancedRows } from './balanced-rows'

describe('balanced-rows', () => {
  it('按行平均拆分，最后一行不只剩一个', () => {
    expect(balancedRowSizes(5, 4)).toEqual([3, 2])
    expect(balancedRowSizes(6, 4)).toEqual([3, 3])
    expect(balancedRowSizes(7, 4)).toEqual([4, 3])
    expect(balancedRowSizes(8, 4)).toEqual([4, 4])
    expect(balancedRowSizes(9, 4)).toEqual([3, 3, 3])
    expect(balancedRowSizes(11, 4)).toEqual([4, 4, 3])
  })

  it('保持原顺序并处理空列表', () => {
    expect(balancedRows([1, 2, 3, 4, 5], 4)).toEqual([[1, 2, 3], [4, 5]])
    expect(balancedRows([], 4)).toEqual([])
  })
})
