/**
 * 排球 A4 战报 v2：单行标题 + 一张大表。
 *
 * 版式目标：去掉章节标题、表头、页码和分割线，把信息压进一张表，
 * 让正文可以用较大字号（正常数据不触发整体缩放）。
 *
 * 坐标以内容区左上角为原点（宽 1120），绘制时整体平移 PAGE_MARGIN。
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

const ROSTER_COLUMNS = 6
const ROSTER_LABEL_WIDTH = 170
const ROSTER_NUMBER_WIDTH = 48
const ROSTER_ROW_MIN_HEIGHT = 68
const GAME_ROW_MIN_HEIGHT = 200
const SIGNATURE_ROW_HEIGHT = 128
const GAME_WIDTHS = [100, 110, 300, 110, 300, 200]
const SCORE_WIDTHS = [400, 320, 400]
const SIGNATURE_WIDTHS = [180, 380, 180, 380]
const SIGNATURE_ROLE_WIDTH = SIGNATURE_WIDTHS[0]
const SIGNATURE_CELL_WIDTH = SIGNATURE_WIDTHS[1]

function gameTitle(gameNo) {
  const number = Number(gameNo)
  return Number.isFinite(number) && number > 0 ? `第${cnNumber(number)}局` : '—'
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

export function packSetPairs(sets, perRow = 5) {
  const list = Array.isArray(sets) ? sets.filter(Boolean) : []
  const rows = []
  for (let index = 0; index < list.length; index += perRow) {
    rows.push(list.slice(index, index + perRow))
  }
  return rows
}

export function packRosterRows(members, perRow = ROSTER_COLUMNS) {
  const list = Array.isArray(members) ? members : []
  if (!list.length) return [[]]
  const rows = []
  for (let index = 0; index < list.length; index += perRow) {
    rows.push(list.slice(index, index + perRow))
  }
  return rows
}

function buildTitle(ctx, model) {
  const text = String(model.title || '排球比赛')
  const size = 48
  let titleSize = size
  while (titleSize > 30) {
    setFont(ctx, titleSize, true)
    if (textWidth(ctx, text) <= CONTENT_WIDTH) break
    titleSize -= 2
  }
  return { text, size: titleSize, height: Math.round(titleSize * 1.25) }
}

function buildInfoRow(ctx, pairs) {
  const count = Math.max(1, pairs.length)
  const pairWidth = CONTENT_WIDTH / count
  const cells = []
  pairs.forEach((pair) => {
    const labelWidth = 170
    cells.push({ kind: 'label', text: pair.label, width: labelWidth })
    cells.push({ kind: 'value', text: pair.value, width: pairWidth - labelWidth })
  })
  let height = 60
  cells.forEach((cell) => {
    const metrics = measureText(ctx, cell.text, cell.width - 20, 23, cell.kind === 'label')
    height = Math.max(height, metrics.height + 24)
  })
  return { kind: 'info', cells, height }
}

function buildScoreRow(ctx, match) {
  const leftText = `A队：${match.leftName || 'A队'}${match.winnerSide === 'left' ? '（胜）' : ''}`
  const rightText = `B队：${match.rightName || 'B队'}${match.winnerSide === 'right' ? '（胜）' : ''}`
  const leftMetrics = measureText(ctx, leftText, SCORE_WIDTHS[0] - 28, 31, true, false, 1.25)
  const rightMetrics = measureText(ctx, rightText, SCORE_WIDTHS[2] - 28, 31, true, false, 1.25)
  const lines = Math.max(leftMetrics.lines.length, rightMetrics.lines.length, 1)
  const height = Math.max(144, lines * Math.round(31 * 1.25) + 36)
  return {
    kind: 'score',
    leftText,
    rightText,
    leftScore: match.leftScore,
    rightScore: match.rightScore,
    height,
  }
}

function buildRosterBlock(ctx, label, members) {
  const chunks = packRosterRows(members, ROSTER_COLUMNS)
  const nameWidth = (CONTENT_WIDTH - ROSTER_LABEL_WIDTH - ROSTER_NUMBER_WIDTH * ROSTER_COLUMNS) / ROSTER_COLUMNS
  const rowHeights = chunks.map((chunk) => {
    let height = ROSTER_ROW_MIN_HEIGHT
    chunk.forEach((member) => {
      const metrics = measureText(ctx, member?.name || '', nameWidth - 8, 24)
      height = Math.max(height, metrics.height + 18)
    })
    return height
  })
  return {
    kind: 'roster',
    label,
    chunks,
    nameWidth,
    rowHeights,
    height: rowHeights.reduce((sum, height) => sum + height, 0) || ROSTER_ROW_MIN_HEIGHT,
  }
}

function buildGameRow(ctx, game) {
  const noteWidth = GAME_WIDTHS[5] - 18
  const notes = (Array.isArray(game.notes) ? game.notes : []).map((line, index) => {
    const size = index === 0 ? 22 : 20
    const bold = index === 0
    const metrics = measureText(ctx, line, noteWidth, size, bold, false, 1.3)
    return { ...metrics, size, bold }
  })
  const notesHeight = notes.reduce((sum, note) => sum + note.height, 0)
  return {
    kind: 'game',
    game,
    notes,
    height: Math.max(GAME_ROW_MIN_HEIGHT, notesHeight + 22),
  }
}

function buildSignatureRows(signatures) {
  const list = Array.isArray(signatures) ? signatures : []
  const rows = []
  for (let index = 0; index < list.length; index += 2) {
    const left = list[index]
    const right = list[index + 1]
    if (!left && !right) continue
    rows.push({ kind: 'signature', left: left || null, right: right || null, height: SIGNATURE_ROW_HEIGHT })
  }
  return rows
}

export function buildVolleyballDocument(ctx, model) {
  const title = buildTitle(ctx, model)
  const rows = []

  const infoPairs = (Array.isArray(model.infoPairs) ? model.infoPairs : []).filter((pair) => pair?.value)
  if (infoPairs.length) rows.push(buildInfoRow(ctx, infoPairs))
  if (model.match) rows.push(buildScoreRow(ctx, model.match))

  const setRows = packSetPairs(model.sets)
  setRows.forEach((pairs) => {
    if (pairs.length) rows.push({ kind: 'sets', pairs, height: 70 })
  })

  rows.push(buildRosterBlock(ctx, 'A队名单', model.rosters?.left?.members || []))
  rows.push(buildRosterBlock(ctx, 'B队名单', model.rosters?.right?.members || []))

  ;(Array.isArray(model.games) ? model.games : []).forEach((game) => {
    rows.push(buildGameRow(ctx, game))
  })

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

function drawScoreRow(ctx, row, y) {
  drawBoxText(ctx, row.leftText, 0, y, SCORE_WIDTHS[0], row.height, {
    size: 31,
    bold: true,
    align: 'center',
    padding: 14,
    factor: 1.25,
  })
  drawBoxText(
    ctx,
    `${row.leftScore ?? ''} : ${row.rightScore ?? ''}`,
    SCORE_WIDTHS[0],
    y,
    SCORE_WIDTHS[1],
    row.height,
    { size: 72, bold: true, numeric: true, align: 'center', padding: 6, factor: 1.15 },
  )
  drawBoxText(ctx, row.rightText, SCORE_WIDTHS[0] + SCORE_WIDTHS[1], y, SCORE_WIDTHS[2], row.height, {
    size: 31,
    bold: true,
    align: 'center',
    padding: 14,
    factor: 1.25,
  })
}

function setPairLabelWidth(pairWidth) {
  return Math.round(pairWidth * 0.42)
}

function drawSetsRow(ctx, row, y) {
  const pairWidth = CONTENT_WIDTH / row.pairs.length
  const labelWidth = setPairLabelWidth(pairWidth)
  row.pairs.forEach((set, index) => {
    const x = pairWidth * index
    drawBoxText(ctx, gameTitle(set.gameNo), x, y, labelWidth, row.height, {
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

function drawRosterRow(ctx, row, y) {
  ctx.setFillStyle('#f4f4f4')
  ctx.fillRect(0, y, ROSTER_LABEL_WIDTH, row.height)
  drawBoxText(ctx, row.label, 0, y, ROSTER_LABEL_WIDTH, row.height, {
    size: 24,
    bold: true,
    align: 'center',
    padding: 6,
  })

  const memberAreaX = ROSTER_LABEL_WIDTH
  let rowY = y
  row.chunks.forEach((chunk, chunkIndex) => {
    const rowHeight = row.rowHeights[chunkIndex]
    for (let index = 0; index < ROSTER_COLUMNS; index += 1) {
      const member = chunk[index] || null
      const cellX = memberAreaX + index * (ROSTER_NUMBER_WIDTH + row.nameWidth)
      drawBoxText(ctx, member?.number || '', cellX, rowY, ROSTER_NUMBER_WIDTH, rowHeight, {
        size: 24,
        bold: true,
        numeric: true,
        align: 'center',
        padding: 2,
      })
      drawBoxText(ctx, member?.name || '', cellX + ROSTER_NUMBER_WIDTH, rowY, row.nameWidth, rowHeight, {
        size: 24,
        align: 'center',
        padding: 6,
      })
    }
    rowY += rowHeight
  })
}

function drawRotationGrid(ctx, grid, x, y, width, height) {
  const slotWidth = width / 3
  const slotHeight = height / 2
  for (let rowIndex = 0; rowIndex < 2; rowIndex += 1) {
    for (let columnIndex = 0; columnIndex < 3; columnIndex += 1) {
      const cell = grid[rowIndex * 3 + columnIndex] || {}
      const cellX = x + columnIndex * slotWidth
      const cellY = y + rowIndex * slotHeight

      if (cell.slashed && cell.secondary) {
        strokeLine(ctx, cellX + slotWidth - 2, cellY + 2, cellX + 2, cellY + slotHeight - 2, 1, LINE)
        setFont(ctx, 31, true, true)
        ctx.setFillStyle(INK)
        ctx.setTextBaseline('top')
        ctx.setTextAlign('left')
        ctx.fillText(cell.primary || '', cellX + 7, cellY + 5)
        ctx.setTextAlign('right')
        ctx.fillText(cell.secondary || '', cellX + slotWidth - 7, cellY + slotHeight - 31 - 5)
      } else if (cell.primary) {
        drawBoxText(ctx, cell.primary, cellX, cellY, slotWidth, slotHeight, {
          size: 31,
          bold: true,
          numeric: true,
          align: 'center',
          padding: 2,
        })
      }
    }
  }

  strokeLine(ctx, x + slotWidth, y, x + slotWidth, y + height, 1, LINE)
  strokeLine(ctx, x + slotWidth * 2, y, x + slotWidth * 2, y + height, 1, LINE)
  strokeLine(ctx, x, y + slotHeight, x + width, y + slotHeight, 1, LINE)
}

function drawGameRow(ctx, row, y) {
  const game = row.game
  let x = 0
  drawBoxText(ctx, gameTitle(game.gameNo), x, y, GAME_WIDTHS[0], row.height, {
    size: 25,
    bold: true,
    align: 'center',
  })
  x += GAME_WIDTHS[0]
  drawBoxText(ctx, game.leftLabel || 'A队', x, y, GAME_WIDTHS[1], row.height, {
    size: 26,
    bold: true,
    align: 'center',
  })
  x += GAME_WIDTHS[1]
  drawRotationGrid(ctx, game.leftRotation, x, y, GAME_WIDTHS[2], row.height)
  x += GAME_WIDTHS[2]
  drawBoxText(ctx, game.rightLabel || 'B队', x, y, GAME_WIDTHS[3], row.height, {
    size: 26,
    bold: true,
    align: 'center',
  })
  x += GAME_WIDTHS[3]
  drawRotationGrid(ctx, game.rightRotation, x, y, GAME_WIDTHS[4], row.height)
  x += GAME_WIDTHS[4]

  let noteY = y + 10
  row.notes.forEach((note) => {
    setFont(ctx, note.size, note.bold)
    ctx.setFillStyle(INK)
    ctx.setTextAlign('left')
    ctx.setTextBaseline('top')
    note.lines.forEach((line) => {
      ctx.fillText(line, x + 8, noteY)
      noteY += note.lineHeight
    })
  })
}

function drawSignatureRow(ctx, row, y, assets) {
  drawSignatureEntry(ctx, row.left, 0, y, row.height, assets)
  drawSignatureEntry(ctx, row.right, SIGNATURE_ROLE_WIDTH + SIGNATURE_CELL_WIDTH, y, row.height, assets)
}

function drawSignatureEntry(ctx, signature, roleX, y, height, assets) {
  ctx.setFillStyle('#f4f4f4')
  ctx.fillRect(roleX, y, SIGNATURE_ROLE_WIDTH, height)

  if (signature?.name) {
    drawBoxText(ctx, signature.role || '', roleX, y + 20, SIGNATURE_ROLE_WIDTH, 30, {
      size: 24,
      bold: true,
      align: 'center',
      padding: 6,
    })
    drawBoxText(ctx, signature.name, roleX, y + 54, SIGNATURE_ROLE_WIDTH, 26, {
      size: 18,
      align: 'center',
      padding: 6,
      color: MUTED,
    })
  } else {
    drawBoxText(ctx, signature?.role || '', roleX, y, SIGNATURE_ROLE_WIDTH, height, {
      size: 24,
      bold: true,
      align: 'center',
      padding: 6,
    })
  }

  const asset = signature?.image ? assets?.get(signature.image) : null
  if (!asset?.path || !(asset.width > 0) || !(asset.height > 0)) return
  const signatureX = roleX + SIGNATURE_ROLE_WIDTH
  const boxX = signatureX + 12
  const boxY = y + 10
  const boxWidth = SIGNATURE_CELL_WIDTH - 24
  const boxHeight = height - 20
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
  if (row.kind === 'game') {
    const list = []
    let x = 0
    GAME_WIDTHS.slice(0, -1).forEach((width) => {
      x += width
      list.push(x)
    })
    return list
  }
  if (row.kind === 'signature') {
    return [
      SIGNATURE_WIDTHS[0],
      SIGNATURE_WIDTHS[0] + SIGNATURE_WIDTHS[1],
      SIGNATURE_WIDTHS[0] + SIGNATURE_WIDTHS[1] + SIGNATURE_WIDTHS[2],
    ]
  }
  return []
}

function rosterBoundaries(row) {
  const list = [ROSTER_LABEL_WIDTH]
  const step = ROSTER_NUMBER_WIDTH + row.nameWidth
  for (let index = 0; index < ROSTER_COLUMNS; index += 1) {
    list.push(ROSTER_LABEL_WIDTH + index * step + ROSTER_NUMBER_WIDTH)
    list.push(ROSTER_LABEL_WIDTH + (index + 1) * step)
  }
  return list.filter((value) => value < CONTENT_WIDTH - 0.5)
}

function drawRow(ctx, row, y, assets) {
  if (row.kind === 'info') drawInfoRow(ctx, row, y)
  else if (row.kind === 'score') drawScoreRow(ctx, row, y)
  else if (row.kind === 'sets') drawSetsRow(ctx, row, y)
  else if (row.kind === 'roster') drawRosterRow(ctx, row, y)
  else if (row.kind === 'game') drawGameRow(ctx, row, y)
  else if (row.kind === 'signature') drawSignatureRow(ctx, row, y, assets)
}

function drawTable(ctx, doc, assets) {
  const tableTop = doc.title.height + 26
  let y = tableTop
  doc.rows.forEach((row) => {
    drawRow(ctx, row, y, assets)
    const boundaries = row.kind === 'roster' ? rosterBoundaries(row) : rowBoundaries(row)
    boundaries.forEach((offset) => {
      strokeLine(ctx, offset, y, offset, y + row.height, 1, LINE)
    })
    if (row.kind === 'roster') {
      let innerY = y
      row.rowHeights.forEach((height, index) => {
        innerY += height
        if (index < row.rowHeights.length - 1) {
          strokeLine(ctx, ROSTER_LABEL_WIDTH, innerY, CONTENT_WIDTH, innerY, 1, LINE)
        }
      })
    }
    y += row.height
    strokeLine(ctx, 0, y, CONTENT_WIDTH, y, 1, LINE)
  })

  ctx.setStrokeStyle(LINE)
  ctx.setLineWidth(2)
  ctx.strokeRect(0, tableTop, CONTENT_WIDTH, doc.tableHeight)
}

export function measureVolleyballReport(ctx, model) {
  return buildVolleyballDocument(ctx, model).contentHeight
}

export function paintVolleyballReport(ctx, model, assets = new Map()) {
  ctx.setFillStyle('#ffffff')
  ctx.fillRect(0, 0, A4_WIDTH, A4_HEIGHT)

  const doc = buildVolleyballDocument(ctx, model)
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
