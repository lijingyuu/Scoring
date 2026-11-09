import { describe, expect, it } from 'vitest'
import { parseTeamPasteMembers, parseTeamPasteNames } from './team-paste'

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

  it('keeps decimal-like tokens intact instead of stripping them to digits', () => {
    expect(parseTeamPasteNames('1.75')).toEqual(['1.75'])
    expect(parseTeamPasteNames('张三 1.75')).toEqual(['张三', '1.75'])
  })
})

describe('volleyball team paste parser (names + jersey numbers)', () => {
  it('fills jersey numbers from 1 for a plain name list', () => {
    expect(parseTeamPasteMembers('张三\n李四\n王五')).toEqual({
      members: [
        { name: '张三', jerseyNumber: 1 },
        { name: '李四', jerseyNumber: 2 },
        { name: '王五', jerseyNumber: 3 },
      ],
      orphanNumbers: 0,
      duplicateJerseyNumbers: 0,
    })
  })

  it('parses name-first pairs with separators or glued digits', () => {
    expect(parseTeamPasteMembers('张三 10\n李四7、王五, 8').members).toEqual([
      { name: '张三', jerseyNumber: 10 },
      { name: '李四', jerseyNumber: 7 },
      { name: '王五', jerseyNumber: 8 },
    ])
  })

  it('detects number-first style from a pure leading digit token', () => {
    expect(parseTeamPasteMembers('10 张三\n7 李四').members).toEqual([
      { name: '张三', jerseyNumber: 10 },
      { name: '李四', jerseyNumber: 7 },
    ])
  })

  it('strips dot-style indices before style detection', () => {
    expect(parseTeamPasteMembers('1.张三 2.李四').members).toEqual([
      { name: '张三', jerseyNumber: 1 },
      { name: '李四', jerseyNumber: 2 },
    ])
  })

  it('anchors a trailing number to the nearest name within the line', () => {
    expect(parseTeamPasteMembers('张三 李四 10').members).toEqual([
      { name: '张三', jerseyNumber: 1 },
      { name: '李四', jerseyNumber: 10 },
    ])
  })

  it('keeps digit-leading glued names intact in name-first mode', () => {
    expect(parseTeamPasteMembers('3班张三 10').members).toEqual([
      { name: '3班张三', jerseyNumber: 10 },
    ])
  })

  it('keeps out-of-range glued digits inside the name', () => {
    expect(parseTeamPasteMembers('张三100').members).toEqual([
      { name: '张三100', jerseyNumber: 1 },
    ])
  })

  it('counts separated out-of-range digits and unmatched trailing digits as orphans', () => {
    expect(parseTeamPasteMembers('张三 100\n10')).toEqual({
      members: [{ name: '张三', jerseyNumber: 1 }],
      orphanNumbers: 2,
      duplicateJerseyNumbers: 0,
    })
  })

  it('never pairs a number with a name on another line', () => {
    expect(parseTeamPasteMembers('张三\n10 李四')).toEqual({
      members: [
        { name: '张三', jerseyNumber: 1 },
        { name: '李四', jerseyNumber: 2 },
      ],
      orphanNumbers: 1,
      duplicateJerseyNumbers: 0,
    })
  })

  it('counts duplicate jersey numbers without blocking generation', () => {
    expect(parseTeamPasteMembers('张三 10 李四 10').duplicateJerseyNumbers).toBe(1)
  })

  it('skips occupied numbers when auto-filling', () => {
    expect(parseTeamPasteMembers('张三 10 李四').members).toEqual([
      { name: '张三', jerseyNumber: 10 },
      { name: '李四', jerseyNumber: 1 },
    ])
  })

  it('returns empty result for blank input', () => {
    expect(parseTeamPasteMembers('')).toEqual({ members: [], orphanNumbers: 0, duplicateJerseyNumbers: 0 })
    expect(parseTeamPasteMembers(null)).toEqual({ members: [], orphanNumbers: 0, duplicateJerseyNumbers: 0 })
  })

  it('does not treat decimal-like tokens as jersey numbers', () => {
    expect(parseTeamPasteMembers('张三 1.75\n李四 10').members).toEqual([
      { name: '张三', jerseyNumber: 1 },
      { name: '1.75', jerseyNumber: 2 },
      { name: '李四', jerseyNumber: 10 },
    ])
  })
})
