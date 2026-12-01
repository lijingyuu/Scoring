/**
 * 战报页面的纯展示换算：比分占位、局/赛段编号、胜方文案、签名计数。
 * 只处理“怎么显示”，不参与任何业务写入。
 */

export function pad2(value) {
  const number = Number(value)
  if (!Number.isFinite(number)) return '--'
  return String(Math.max(0, Math.trunc(number))).padStart(2, '0')
}

/** 比分占位：0 是有效比分，null/undefined/空串显示 --。 */
export function scoreText(value) {
  if (value === null || value === undefined || value === '') return '--'
  const number = Number(value)
  return Number.isFinite(number) ? String(number) : '--'
}

const CN_NUMBERS = ['一', '二', '三', '四', '五', '六', '七', '八', '九', '十', '十一', '十二']

/** 赛段序号：1-12 用中文，超出退回阿拉伯数字。 */
export function cnNumber(value) {
  const number = Number(value)
  if (!Number.isFinite(number) || number <= 0) return '--'
  return CN_NUMBERS[number - 1] || String(Math.trunc(number))
}

export function gameLabel(gameNo) {
  return 'GAME ' + pad2(gameNo)
}

export function segmentLabel(order) {
  return '第 ' + cnNumber(order) + ' 赛段'
}

export function winnerText(winnerSide, leftName, rightName) {
  if (winnerSide === 'left') return (leftName || '左方') + ' 获胜'
  if (winnerSide === 'right') return (rightName || '右方') + ' 获胜'
  return '胜方待确认'
}

export function signatureCount(signed, total) {
  return pad2(signed) + ' / ' + pad2(total)
}

/** 底部状态条的主文案。 */
export function reportStateLabel({ sealed, complete, editAllowed }) {
  if (sealed) return '已封存'
  if (!editAllowed) return '待验证权限'
  if (complete) return '待封存'
  return '待签名'
}

/** 底部状态条的副文案。 */
export function reportStateHint({ sealed, complete, editAllowed, archived, hasDate = true }) {
  if (sealed) return hasDate ? '签名与日期已锁定' : '签名已锁定'
  if (archived) return '赛事已归档，不可修改'
  if (!editAllowed) return '裁判验证后可修改'
  if (complete) return '确认后不可再修改'
  return '签齐后自动提示封存'
}

/** 主按钮文案。 */
export function reportPrimaryLabel({ sealed, complete, editAllowed, saving }) {
  if (saving) return '处理中'
  if (sealed) return '分享战报'
  if (!complete) return '完成签名'
  if (!editAllowed) return '验证并封存'
  return '封存战报'
}

/** 签名区右侧的徽标文案。 */
export function signatureBadge({ signature, locked, editable }) {
  if (signature) return '已签'
  if (locked) return '锁定'
  return editable ? '去签名' : '需验证'
}
