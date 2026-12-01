import { describe, expect, it } from 'vitest'
import {
  cnNumber,
  gameLabel,
  pad2,
  reportPrimaryLabel,
  reportStateHint,
  reportStateLabel,
  scoreText,
  segmentLabel,
  signatureBadge,
  signatureCount,
  winnerText,
} from './report-display'

describe('report-display', () => {
  it('pad2 补齐两位，非法值显示 --', () => {
    expect(pad2(0)).toBe('00')
    expect(pad2(7)).toBe('07')
    expect(pad2(12)).toBe('12')
    expect(pad2('3')).toBe('03')
    expect(pad2(undefined)).toBe('--')
    expect(pad2('abc')).toBe('--')
  })

  it('scoreText 保留 0，空值显示 --', () => {
    expect(scoreText(0)).toBe('0')
    expect(scoreText(21)).toBe('21')
    expect(scoreText('18')).toBe('18')
    expect(scoreText(null)).toBe('--')
    expect(scoreText('')).toBe('--')
    expect(scoreText(undefined)).toBe('--')
  })

  it('cnNumber 覆盖 1-12，超出退回数字', () => {
    expect(cnNumber(1)).toBe('一')
    expect(cnNumber(12)).toBe('十二')
    expect(cnNumber(13)).toBe('13')
    expect(cnNumber(0)).toBe('--')
  })

  it('局与赛段文案', () => {
    expect(gameLabel(1)).toBe('GAME 01')
    expect(segmentLabel(2)).toBe('第 二 赛段')
  })

  it('胜方文案不伪造名字', () => {
    expect(winnerText('left', '张伟', '李四')).toBe('张伟 获胜')
    expect(winnerText('right', '', '')).toBe('右方 获胜')
    expect(winnerText('', '张伟', '李四')).toBe('胜方待确认')
  })

  it('签名计数固定两位', () => {
    expect(signatureCount(3, 3)).toBe('03 / 03')
    expect(signatureCount(0, 4)).toBe('00 / 04')
  })

  it('底部状态按封存/权限/完整度切换', () => {
    expect(reportStateLabel({ sealed: true, complete: true, editAllowed: true })).toBe('已封存')
    expect(reportStateLabel({ sealed: false, complete: true, editAllowed: true })).toBe('待封存')
    expect(reportStateLabel({ sealed: false, complete: true, editAllowed: false })).toBe('待验证权限')
    expect(reportStateLabel({ sealed: false, complete: false, editAllowed: true })).toBe('待签名')

    expect(reportStateHint({ sealed: true })).toBe('签名与日期已锁定')
    expect(reportStateHint({ sealed: true, hasDate: false })).toBe('签名已锁定')
    expect(reportStateHint({ archived: true })).toBe('赛事已归档，不可修改')
    expect(reportStateHint({ complete: true, editAllowed: true })).toBe('确认后不可再修改')
    expect(reportStateHint({ editAllowed: true })).toBe('签齐后自动提示封存')
  })

  it('主按钮文案', () => {
    expect(reportPrimaryLabel({ sealed: true })).toBe('分享战报')
    expect(reportPrimaryLabel({ complete: false })).toBe('完成签名')
    expect(reportPrimaryLabel({ complete: true, editAllowed: false })).toBe('验证并封存')
    expect(reportPrimaryLabel({ complete: true, editAllowed: true })).toBe('封存战报')
    expect(reportPrimaryLabel({ complete: true, editAllowed: true, saving: true })).toBe('处理中')
  })

  it('签名徽标', () => {
    expect(signatureBadge({ signature: 'data:image/png;base64,x' })).toBe('已签')
    expect(signatureBadge({ locked: true })).toBe('锁定')
    expect(signatureBadge({ editable: true })).toBe('去签名')
    expect(signatureBadge({})).toBe('需验证')
  })
})
