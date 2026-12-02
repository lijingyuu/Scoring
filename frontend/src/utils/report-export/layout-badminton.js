/**
 * 羽毛球 A4 战报 v2：单行标题 + 一张大表。
 *
 * 个人 / 团体 / 接力共用同一套行结构：
 *   信息 → 总比分 → 局分 / 项目 / 赛段 → 签名
 * 不画章节标题、表头、页码和分割线。
 */
import {
  A4_WIDTH,
  A4_HEIGHT,
  PAGE_MARGIN,
  CONTENT_WIDTH,
  CONTENT_HEIGHT,
  INK,
  MUTED,
  LINE,
  setFont,
  textWidth,
  wrapText,
  drawLines,
  strokeLine,
} from './primitives'
import { cnNumber, scoreText } from '@/utils/report-display'

const SCORE_WIDTHS = [400, 320, 400]
const SIGNATURE_HEIGHT = 132

const DETAIL_LAYOUTS = {
  team: {
    widths: [170, 290, 290, 280, 90],
    styles: [
      { size: 24, bold: true, align: 'center' },
      { size: 22, align: 'left' },
      { size: 22, align: 'left' },
      { size: 22, align: 'center' },
      { size: 22, bold: true, align: 'center' },
    ],
  },
  relay: {
    widths: [120, 100, 110, 130, 280, 280, 100],
    styles: [
      { size: 24, bold: true, align: 'center' },
      { size: 22, align: 'center' },
      { size: 22, align: 'center' },
      { size: 22, align: 'center' },
      { size: 22, align: 'left' },
      { size: 22, align: 'left' },
      { size: 22, bold: true, align: 'center' },
    ],
  },
}

function measureText(ctx, text, maxWidth, size, bold = false, numeric = false, factor = 1.35) {
  setFont(ctx, size, bold, numeric)
  const lines = wrapText(ctx, String(text ?? ''), Math.max(10, maxWidth))
  const lineHeight = Math.max(1, Math.round(size * factor))
  return { lines, lineHeight, height: lines.length * lineHeight }
}

function drawBoxText(ctx, text, x, y, width, height, options = {}) {
  const size = options.size || 22
  const bold = options.bold === true
  const numeric = options.numeric === true
  const align = options.align || 'left'
  const padding = options.padding ?? 8
  const color = options.color || INK
  const factor = options.factor || 1.35
  const metrics = measureText(ctx, text, Math.max(10, width - padding * 2), size, bold, numeric, factor)
  const startY = y + Math.max(0, (height - metrics.height) / 2)
  setFont(ctx, size, bold, numeric)
  drawLines(ctx, metrics.lines, x + padding, startY, width - padding * 2, metrics.lineHeight, align, color)
}

function buildTitle(ctx, model) {
  const text = String(model.title || '羽毛球比赛')
  let size = 48
  while (size > 30) {
    setFont(ctx, size, true)
    if (textWidth(ctx, text) <= CONTENT_WIDTH) break
    size -= 2
  }
  return { text, size, height: Math.round(size * 1.25) }
}

function buildInfoRows(ctx, pairs) {
  const list = (Array.isArray(pairs) ? pairs : []).filter((pair) => pair?.value)
  if (!list.length) return []
  const groups = []
  for (let index = 0; index < list.length; index += 2) {
    groups.push(list.slice(index, index + 2))
  }
  return groups.map((group) => {
    const pairWidth = CONTENT_WIDTH / group.length
    const labelWidth = Math.min(160, Math.round(pairWidth * 0.36))
    const cells = []
    group.forEach((pair) => {
      cells.push({ kind: 'label', text: pair.label, width: labelWidth })
      cells.push({ kind: 'value', text: pair.value, width: pairWidth - labelWidth })
    })
    let height = 68
    cells.forEach((cell) => {
      const metrics = measureText(ctx, cell.text, cell.width - 20, 23, cell.kind === 'label')
      height = Math.max(height, metrics.height + 26)
    })
    return { kind: 'info', cells, height }
  })
}

function buildScoreRow(ctx, match) {
  const leftMetrics = measureText(ctx, match.leftText, SCORE_WIDTHS[0] - 28, 31, true, false, 1.25)
  const rightMetrics = measureText(ctx, match.rightText, SCORE_WIDTHS[2] - 28, 31, true, false, 1.25)
  const leftSub = match.leftSub ? measureText(ctx, match.leftSub, SCORE_WIDTHS[0] - 28, 18) : null
  const rightSub = match.rightSub ? measureText(ctx, match.rightSub, SCORE_WIDTHS[2] - 28, 18) : null
  const nameLines = Math.max(leftMetrics.lines.length, rightMetrics.lines.length, 1)
  const subHeight = Math.max(leftSub?.height || 0, rightSub?.height || 0)
  const height = Math.max(168, nameLines * leftMetrics.lineHeight + (subHeight ? subHeight + 8 : 0) + 44)
  return { kind: 'score', match, height }
}

function buildSetsRows(sets) {
  const list = Array.isArray(sets) ? sets.filter(Boolean) : []
  const rows = []
  for (let index = 0; index < list.length; index += 5) {
    rows.push({ kind: 'sets', pairs: list.slice(index, index + 5), height: 84 })
  }
  return rows
}

function buildDetailRows(ctx, kind, rows) {
  const layout = DETAIL_LAYOUTS[kind]
  const list = Array.isArray(rows) ? rows : []
  return list.map((cells) => {
    let height = 78
    cells.forEach((text, index) => {
      const style = layout.styles[index] || {}
      const metrics = measureText(
        ctx,
        text,
        layout.widths[index] - 16,
        style.size || 22,
        style.bold === true,
      )
      height = Math.max(height, metrics.height + 26)
    })
    return { kind: 'detail', detailKind: kind, cells, height }
  })
}

function buildSignatureRows(signatures) {
  const list = Array.isArray(signatures) ? signatures : []
  if (!list.length) return []
  const columns = list.length <= 3 ? list.length : 2
  const rows = []
  for (let index = 0; index < list.length; index += columns) {
    const entries = list.slice(index, index + columns)
    const pairWidth = CONTENT_WIDTH / columns
    const roleWidth = Math.min(180, Math.round(pairWidth * 0.4))
    rows.push({ kind: 'signature', entries, pairWidth, roleWidth, height: SIGNATURE_HEIGHT })
  }
  return rows
}

export function buildBadmintonDocument(ctx, model) {
  const title = buildTitle(ctx, model)
  const rows = []

  const infoRows = buildInfoRows(ctx, model.infoPairs)
  infoRows.forEach((row) => rows.push(row))
  if (model.match) rows.push(buildScoreRow(ctx, model.match))
  buildSetsRows(model.sets).forEach((row) => rows.push(row))
  if (model.detailKind && Array.isArray(model.detailRows) && model.detailRows.length) {
    buildDetailRows(ctx, model.detailKind, model.detailRows).forEach((row) => rows.push(row))
  }
  buildSignatureRows(model.signatures).forEach((row) => rows.push(row))

  const tableHeight = rows.reduce((sum, row) => sum + row.height, 0)
  const contentHeight = title.height + 26 + tableHeight
  return { title, rows, tableHeight, contentHeight }
}

function drawTitle(ctx, title) {
  setFont(ctx, title.size, true)
  ctx.setFillStyle(INK)
  ctx.setTextAlign('center')
  ctx.setTextBaseline('top')
  ctx.fillText(title.text, CONTENT_WIDTH / 2, 6)
}

function drawInfoRow(ctx, row, y) {
  let x = 0
  row.cells.forEach((cell) => {
    if (cell.kind === 'label') {
      ctx.setFillStyle('#f4f4f4')
      ctx.fillRect(x, y, cell.width, row.height)
      drawBoxText(ctx, cell.text, x, y, cell.width, row.height, { size: 23, bold: true, align: 'center' })
    } else {
      drawBoxText(ctx, cell.text, x, y, cell.width, row.height, { size: 23, align: 'center' })
    }
    x += cell.width
  })
}

function drawSide(ctx, text, sub, x, y, width, height) {
  const nameMetrics = measureText(ctx, text, width - 28, 31, true, false, 1.25)
  const subMetrics = sub ? measureText(ctx, sub, width - 28, 18) : null
  const total = nameMetrics.height + (subMetrics ? subMetrics.height + 8 : 0)
  let cursor = y + Math.max(0, (height - total) / 2)
  setFont(ctx, 31, true)
  drawLines(ctx, nameMetrics.lines, x + 14, cursor, width - 28, nameMetrics.lineHeight, 'center', INK)
  cursor += nameMetrics.height + 8
  if (subMetrics) {
    setFont(ctx, 18)
    drawLines(ctx, subMetrics.lines, x + 14, cursor, width - 28, subMetrics.lineHeight, 'center', MUTED)
  }
}

function drawScoreRow(ctx, row, y) {
  const match = row.match
  drawSide(ctx, match.leftText, match.leftSub, 0, y, SCORE_WIDTHS[0], row.height)
  drawBoxText(
    ctx,
    `${match.leftScore ?? ''} : ${match.rightScore ?? ''}`,
    SCORE_WIDTHS[0],
    y,
    SCORE_WIDTHS[1],
    row.height,
    { size: 72, bold: true, numeric: true, align: 'center', padding: 6, factor: 1.15 },
  )
  drawSide(ctx, match.rightText, match.rightSub, SCORE_WIDTHS[0] + SCORE_WIDTHS[1], y, SCORE_WIDTHS[2], row.height)
}

function setPairLabelWidth(pairWidth) {
  return Math.round(pairWidth * 0.42)
}

function drawSetsRow(ctx, row, y) {
  const pairWidth = CONTENT_WIDTH / row.pairs.length
  const labelWidth = setPairLabelWidth(pairWidth)
  row.pairs.forEach((set, index) => {
    const x = pairWidth * index
    drawBoxText(ctx, `第${cnNumber(set.gameNo)}局`, x, y, labelWidth, row.height, {
      size: 25,
      bold: true,
      align: 'center',
    })
    drawBoxText(
      ctx,
      `${scoreText(set.leftScore)}:${scoreText(set.rightScore)}`,
      x + labelWidth,
      y,
      pairWidth - labelWidth,
      row.height,
      { size: 27, bold: true, numeric: true, align: 'center' },
    )
  })
}

function drawDetailRow(ctx, row, y) {
  const layout = DETAIL_LAYOUTS[row.detailKind]
  let x = 0
  row.cells.forEach((text, index) => {
    const style = layout.styles[index] || { size: 22 }
    drawBoxText(ctx, text, x, y, layout.widths[index], row.height, { ...style, padding: 8 })
    x += layout.widths[index]
  })
}

function drawSignatureRow(ctx, row, y, assets) {
  let x = 0
  row.entries.forEach((signature) => {
    const roleX = x
    const signatureX = x + row.roleWidth
    const signatureWidth = row.pairWidth - row.roleWidth

    ctx.setFillStyle('#f4f4f4')
    ctx.fillRect(roleX, y, row.roleWidth, row.height)

    if (signature?.name) {
      drawBoxText(ctx, signature.role || '', roleX, y + 22, row.roleWidth, 30, {
        size: 24,
        bold: true,
        align: 'center',
        padding: 6,
      })
      drawBoxText(ctx, signature.name, roleX, y + 58, row.roleWidth, 28, {
        size: 18,
        align: 'center',
        padding: 6,
        color: MUTED,
      })
    } else {
      drawBoxText(ctx, signature?.role || '', roleX, y, row.roleWidth, row.height, {
        size: 24,
        bold: true,
        align: 'center',
        padding: 6,
      })
    }

    const asset = signature?.image ? assets?.get(signature.image) : null
    if (asset?.path && asset.width > 0 && asset.height > 0) {
      const boxX = signatureX + 12
      const boxY = y + 10
      const boxWidth = signatureWidth - 24
      const boxHeight = row.height - 20
      const scale = Math.min(boxWidth / asset.width, boxHeight / asset.height)
      const drawWidth = Math.max(1, asset.width * scale)
      const drawHeight = Math.max(1, asset.height * scale)
      try {
        ctx.drawImage(
          asset.path,
          boxX + (boxWidth - drawWidth) / 2,
          boxY + (boxHeight - drawHeight) / 2,
          drawWidth,
          drawHeight,
        )
      } catch (_) {
        // 图片绘制失败时保留空位，不伪造签名
      }
    }

    x += row.pairWidth
  })
}

function rowBoundaries(row) {
  if (row.kind === 'info') {
    const list = []
    let x = 0
    row.cells.slice(0, -1).forEach((cell) => {
      x += cell.width
      list.push(x)
    })
    return list
  }
  if (row.kind === 'score') return [SCORE_WIDTHS[0], SCORE_WIDTHS[0] + SCORE_WIDTHS[1]]
  if (row.kind === 'sets') {
    if (!row.pairs.length) return []
    const pairWidth = CONTENT_WIDTH / row.pairs.length
    const labelWidth = setPairLabelWidth(pairWidth)
    const list = []
    row.pairs.forEach((_, index) => {
      list.push(pairWidth * index + labelWidth)
      if (index < row.pairs.length - 1) list.push(pairWidth * (index + 1))
    })
    return list
  }
  if (row.kind === 'detail') {
    const widths = DETAIL_LAYOUTS[row.detailKind].widths
    const list = []
    let x = 0
    widths.slice(0, -1).forEach((width) => {
      x += width
      list.push(x)
    })
    return list
  }
  if (row.kind === 'signature') {
    const list = []
    row.entries.forEach((_, index) => {
      list.push(row.pairWidth * index + row.roleWidth)
      if (index < row.entries.length - 1) list.push(row.pairWidth * (index + 1))
    })
    return list
  }
  return []
}

function drawRow(ctx, row, y, assets) {
  if (row.kind === 'info') drawInfoRow(ctx, row, y)
  else if (row.kind === 'score') drawScoreRow(ctx, row, y)
  else if (row.kind === 'sets') drawSetsRow(ctx, row, y)
  else if (row.kind === 'detail') drawDetailRow(ctx, row, y)
  else if (row.kind === 'signature') drawSignatureRow(ctx, row, y, assets)
}

function drawTable(ctx, doc, assets) {
  const tableTop = doc.title.height + 26
  let y = tableTop
  doc.rows.forEach((row) => {
    drawRow(ctx, row, y, assets)
    rowBoundaries(row).forEach((offset) => {
      strokeLine(ctx, offset, y, offset, y + row.height, 1, LINE)
    })
    y += row.height
    strokeLine(ctx, 0, y, CONTENT_WIDTH, y, 1, LINE)
  })

  ctx.setStrokeStyle(LINE)
  ctx.setLineWidth(2)
  ctx.strokeRect(0, tableTop, CONTENT_WIDTH, doc.tableHeight)
}

export function measureBadmintonReport(ctx, model) {
  return buildBadmintonDocument(ctx, model).contentHeight
}

export function paintBadmintonReport(ctx, model, assets = new Map()) {
  ctx.setFillStyle('#ffffff')
  ctx.fillRect(0, 0, A4_WIDTH, A4_HEIGHT)

  const doc = buildBadmintonDocument(ctx, model)
  const scale = doc.contentHeight > CONTENT_HEIGHT
    ? Math.max(0.5, CONTENT_HEIGHT / doc.contentHeight)
    : 1

  ctx.save()
  const offsetX = (A4_WIDTH - CONTENT_WIDTH * scale) / 2
  const offsetY = scale < 1
    ? PAGE_MARGIN + Math.max(0, (CONTENT_HEIGHT - doc.contentHeight * scale) / 2)
    : PAGE_MARGIN
  ctx.translate(offsetX, offsetY)
  ctx.scale(scale, scale)
  drawTitle(ctx, doc.title)
  drawTable(ctx, doc, assets)
  ctx.restore()

  return { contentHeight: doc.contentHeight, scale }
}
