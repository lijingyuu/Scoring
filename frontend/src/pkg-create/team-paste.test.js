import { describe, expect, it } from 'vitest'
import { parseTeamPasteNames } from './team-paste'

describe('team paste parser', () => {
  it('returns empty array for blank or separator-only input', () => {
    expect(parseTeamPasteNames('')).toEqual([])
    expect(parseTeamPasteNames(null)).toEqual([])
    expect(parseTeamPasteNames(undefined)).toEqual([])
    expect(parseTeamPasteNames('\n \n,、 ')).toEqual([])
  })

  it('parses one name per line and drops blank lines', () => {
    expect(parseTeamPasteNames('张三\n李四\n\n王五\n')).toEqual(['张三', '李四', '王五'])
    expect(parseTeamPasteNames('  张三 \r\n 李四 \r\n')).toEqual(['张三', '李四'])
  })

  it('supports comma, enumeration comma and whitespace separators within a line', () => {
    expect(parseTeamPasteNames('张三,李四')).toEqual(['张三', '李四'])
    expect(parseTeamPasteNames('张三，李四')).toEqual(['张三', '李四'])
    expect(parseTeamPasteNames('张三、李四')).toEqual(['张三', '李四'])
    expect(parseTeamPasteNames('张三 李四\t王五')).toEqual(['张三', '李四', '王五'])
    expect(parseTeamPasteNames('张三　李四')).toEqual(['张三', '李四'])
  })

  it('strips dot-style leading indices like 1. / 2。', () => {
    expect(parseTeamPasteNames('1.张三\n2。李四\n12.王五')).toEqual(['张三', '李四', '王五'])
    expect(parseTeamPasteNames('1. 张三')).toEqual(['张三'])
  })

  it('drops pure-number fragments left over from splitting', () => {
    expect(parseTeamPasteNames('1、张三 2、李四')).toEqual(['张三', '李四'])
    expect(parseTeamPasteNames('1 张三')).toEqual(['张三'])
  })

  it('keeps names that merely start with a digit (web-aligned behavior)', () => {
    expect(parseTeamPasteNames('3班张三')).toEqual(['3班张三'])
    expect(parseTeamPasteNames('1张三')).toEqual(['1张三'])
  })

  it('keeps duplicate names since backend does not dedupe', () => {
    expect(parseTeamPasteNames('张三\n张三')).toEqual(['张三', '张三'])
  })

  it('mixes separators and indices across lines', () => {
    expect(parseTeamPasteNames('1. 张三、李四\n2.王五, 赵六 3.孙七')).toEqual(['张三', '李四', '王五', '赵六', '孙七'])
  })
})
