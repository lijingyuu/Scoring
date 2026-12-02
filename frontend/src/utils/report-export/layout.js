/**
 * A4 正式比赛记录表：单页排版 + Canvas 绘制。
 *
 * 设计坐标固定 1240×1754（A4 150DPI）。内容先按 1:1 测量，超出可用高度时
 * 整体等比缩小并居中；不删行、不截断字段。
 */
import { cnNumber } from '@/utils/report-display'

export const A4_WIDTH = 1240
export const A4_HEIGHT = 1754
export const PAGE_MARGIN = 60
export const CONTENT_WIDTH = A4_WIDTH - PAGE_MARGIN * 2
export const CONTENT_HEIGHT = A4_HEIGHT - PAGE_MARGIN - 80
export const FOOTER_LINE_Y = A4_HEIGHT - 70
export const FOOTER_TEXT_Y = A4_HEIGHT - 44

const SERIF = '"Songti SC", "SimSun", "Noto Serif SC", "Noto Serif CJK SC", serif'
const NUMERIC = '"Times New Roman", "Songti SC", serif'
const INK = '#111111'
const MUTED = '#555555'
const LINE = '#333333'
const LIGHT_LINE = '#999999'
const HEADER_FILL = '#f0f0f0'
const LABEL_FILL = '#f7f7f7'

function setFont(ctx, size, bold = false, numeric = false) {
  const family = numeric ? NUMERIC : SERIF
  const font = `${bold ? 'bold ' : ''}${size}px ${family}`
  try {
    ctx.setFontSize(size)
  } catch (_) {
    // noop
  }
  try {
    ctx.font = font
  } catch (_) {
    // 旧基础库不支持 font 时至少保留字号
  }
}

function lineHeightFor(size) {
  return Math.round(size * 1.35)
}

function textWidth(ctx, text) {
  try {
    const metrics = ctx.measureText(String(text ?? ''))
    return Number(metrics?.width || 0)
  } catch (_) {
    return String(text ?? '').length * 8
  }
}

function wrapText(ctx, value, maxWidth) {
  const text = String(value ?? '').replace(/\r/g, '')
  const paragraphs = text.split('\n')
  const lines = []
  for (const paragraph of paragraphs) {
    if (!paragraph) {
      lines.push('')
      continue
    }
    let current = ''
    for (const char of paragraph) {
      const next = current + char
      if (current && textWidth(ctx, next) > maxWidth) {
        lines.push(current)
        current = char
      } else {
        current = next
      }
    }
    if (current) lines.push(current)
  }
  return lines.length ? lines : ['']
}

function drawLines(ctx, lines, x, y, width, lineHeight, align, color) {
  ctx.setFillStyle(color)
  ctx.setTextBaseline('top')
  ctx.setTextAlign(align === 'center' ? 'center' : align === 'right' ? 'right' : 'left')
  const drawX = align === 'center' ? x + width / 2 : align === 'right' ? x + width : x
  lines.forEach((line, index) => {
    ctx.fillText(line, drawX, y + index * lineHeight)
  })
}

function drawCellText(ctx, text, x, y, width, height, options = {}) {
  const size = options.size || 16
  const bold = options.bold === true
  const numeric = options.numeric === true
  const align = options.align || 'left'
  const color = options.color || INK
  setFont(ctx, size, bold, numeric)
  const lines = wrapText(ctx, text, Math.max(10, width - 16))
  const lineHeight = lineHeightFor(size)
  const total = lines.length * lineHeight
  const startY = y + Math.max(0, (height - total) / 2)
  drawLines(ctx, lines, x + 8, startY, width - 16, lineHeight, align, color)
}

function drawSectionTitle(ctx, index, title, top, draw) {
  const height = 40
  if (draw) {
    setFont(ctx, 22, true)
    ctx.setFillStyle(INK)
    ctx.setTextBaseline('top')
    ctx.setTextAlign('left')
    ctx.fillText(`${cnNumber(index)}、${title}`, PAGE_MARGIN, top)
    ctx.setStrokeStyle(LINE)
    ctx.setLineWidth(1.5)
    ctx.beginPath()
    ctx.moveTo(PAGE_MARGIN, top + 34)
    ctx.lineTo(PAGE_MARGIN + CONTENT_WIDTH, top + 34)
    ctx.stroke()
  }
  return top + height
}

function measureTableLayout(ctx, table) {
  const widths = table.columns.map((column) => Number(column.width || 0))
  const headerHeight = 40
  const rowHeights = table.rows.map((row) => {
    let height = 36
    row.forEach((cell, index) => {
      const width = widths[index] || 0
      setFont(ctx, 16)
      const lines = wrapText(ctx, cell, Math.max(10, width - 16))
      height = Math.max(height, lines.length * 22 + 14)
    })
    return height
  })
  const totalHeight = headerHeight + rowHeights.reduce((sum, height) => sum + height, 0)
  return { widths, headerHeight, rowHeights, totalHeight }
}

function drawTable(ctx, table, top, layout, draw) {
  const x = PAGE_MARGIN
  const tableWidth = layout.widths.reduce((sum, width) => sum + width, 0)
  const bottom = top + layout.totalHeight
  if (!draw) return bottom

  ctx.setFillStyle(HEADER_FILL)
  ctx.fillRect(x, top, tableWidth, layout.headerHeight)
  ctx.setStrokeStyle(LINE)
  ctx.setLineWidth(1)
  ctx.strokeRect(x, top, tableWidth, layout.totalHeight)

  let cursorY = top
  for (let index = 0; index < table.columns.length; index += 1) {
    const column = table.columns[index]
    const cellX = x + layout.widths.slice(0, index).reduce((sum, width) => sum + width, 0)
    drawCellText(
      ctx,
      column.label,
      cellX,
      cursorY,
      layout.widths[index],
      layout.headerHeight,
      { size: 16, bold: true, align: column.align || 'left' },
    )
  }
  cursorY += layout.headerHeight

  table.rows.forEach((row, rowIndex) => {
    const rowHeight = layout.rowHeights[rowIndex]
    row.forEach((cell, columnIndex) => {
      const cellX = x + layout.widths.slice(0, columnIndex).reduce((sum, width) => sum + width, 0)
      drawCellText(
        ctx,
        cell,
        cellX,
        cursorY,
        layout.widths[columnIndex],
        rowHeight,
        {
          size: 16,
          align: table.columns[columnIndex].align || 'left',
          color: INK,
        },
      )
    })
    cursorY += rowHeight
  })

  // 水平线
  ctx.setStrokeStyle(LINE)
  ctx.setLineWidth(1)
  cursorY = top
  ctx.beginPath()
  ctx.moveTo(x, cursorY)
  ctx.lineTo(x + tableWidth, cursorY)
  ctx.stroke()
  table.rows.forEach((_, rowIndex) => {
    cursorY += rowIndex === 0 ? layout.headerHeight : layout.rowHeights[rowIndex - 1]
    ctx.beginPath()
    ctx.moveTo(x, cursorY)
    ctx.lineTo(x + tableWidth, cursorY)
    ctx.stroke()
  })
  cursorY += layout.rowHeights[layout.rowHeights.length - 1] || 0
  ctx.beginPath()
  ctx.moveTo(x, cursorY)
  ctx.lineTo(x + tableWidth, cursorY)
  ctx.stroke()

  // 垂直线
  let verticalX = x
  ctx.beginPath()
  ctx.moveTo(verticalX, top)
  ctx.lineTo(verticalX, bottom)
  ctx.stroke()
  layout.widths.forEach((width) => {
    verticalX += width
    ctx.beginPath()
    ctx.moveTo(verticalX, top)
    ctx.lineTo(verticalX, bottom)
    ctx.stroke()
  })

  return bottom
}

function drawHeader(ctx, model, top, draw) {
  const title = model.title || model.subtitle || '比赛记录'
  setFont(ctx, 38, true)
  const titleLines = wrapText(ctx, title, CONTENT_WIDTH)
  const titleHeight = titleLines.length * 48
  const subtitleHeight = model.subtitle ? 34 : 0
  const height = titleHeight + 8 + subtitleHeight + 22

  if (draw) {
    drawLines(ctx, titleLines, PAGE_MARGIN, top, CONTENT_WIDTH, 48, 'center', INK)
    let cursor = top + titleHeight + 2
    if (model.subtitle) {
      setFont(ctx, 22)
      ctx.setTextAlign('center')
      ctx.setTextBaseline('top')
      ctx.setFillStyle(MUTED)
      ctx.fillText(model.subtitle, A4_WIDTH / 2, cursor)
      cursor += 32
    }
    ctx.setStrokeStyle(LINE)
    ctx.setLineWidth(2)
    ctx.beginPath()
    ctx.moveTo(PAGE_MARGIN, cursor + 4)
    ctx.lineTo(PAGE_MARGIN + CONTENT_WIDTH, cursor + 4)
    ctx.stroke()
    ctx.setLineWidth(1)
    ctx.beginPath()
    ctx.moveTo(PAGE_MARGIN, cursor + 10)
    ctx.lineTo(PAGE_MARGIN + CONTENT_WIDTH, cursor + 10)
    ctx.stroke()
  }
  return top + height
}

function drawInfoSection(ctx, model, top, draw) {
  if (!model.info?.length) return top
  let cursor = drawSectionTitle(ctx, 1, '比赛信息', top, draw)
  const x = PAGE_MARGIN
  const labelWidth = 170
  const valueWidth = CONTENT_WIDTH - labelWidth
  const rowHeights = model.info.map((row) => {
    setFont(ctx, 18)
    const lines = wrapText(ctx, row.value, valueWidth - 20)
    return Math.max(36, lines.length * 24 + 14)
  })
  const tableHeight = rowHeights.reduce((sum, height) => sum + height, 0)

  if (draw) {
    ctx.setStrokeStyle(LINE)
    ctx.setLineWidth(1)
    ctx.strokeRect(x, cursor, CONTENT_WIDTH, tableHeight)
    let rowY = cursor
    model.info.forEach((row, index) => {
      const rowHeight = rowHeights[index]
      ctx.setFillStyle(LABEL_FILL)
      ctx.fillRect(x + 1, rowY + 1, labelWidth - 2, rowHeight - 2)
      drawCellText(ctx, row.label, x, rowY, labelWidth, rowHeight, { size: 16, bold: true })
      drawCellText(ctx, row.value, x + labelWidth, rowY, valueWidth, rowHeight, { size: 18 })
      rowY += rowHeight
      ctx.beginPath()
      ctx.moveTo(x, rowY)
      ctx.lineTo(x + CONTENT_WIDTH, rowY)
      ctx.stroke()
    })
    ctx.beginPath()
    ctx.moveTo(x + labelWidth, cursor)
    ctx.lineTo(x + labelWidth, cursor + tableHeight)
    ctx.stroke()
  }

  return cursor + tableHeight + 22
}

function drawResultSection(ctx, model, top, draw) {
  const result = model.result || {}
  const left = result.left || {}
  const right = result.right || {}
  const leftName = left.name || '左方'
  const rightName = right.name || '右方'
  const leftWinner = result.winnerSide === 'left'
  const rightWinner = result.winnerSide === 'right'

  setFont(ctx, 22, true)
  const leftLines = wrapText(ctx, leftName + (leftWinner ? '（胜）' : ''), 388)
  const rightLines = wrapText(ctx, rightName + (rightWinner ? '（胜）' : ''), 388)
  const nameLines = Math.max(leftLines.length, rightLines.length)
  const subHeight = left.sub || right.sub ? 22 : 0
  const height = Math.max(108, nameLines * 30 + subHeight + 28)

  let cursor = drawSectionTitle(ctx, 2, '比赛结果', top, draw)
  const x = PAGE_MARGIN
  const leftWidth = 420
  const scoreWidth = 280
  const rightWidth = CONTENT_WIDTH - leftWidth - scoreWidth

  if (draw) {
    ctx.setStrokeStyle(LINE)
    ctx.setLineWidth(1)
    ctx.strokeRect(x, cursor, CONTENT_WIDTH, height)

    const nameBlockHeight = nameLines * 30 + subHeight
    const nameTop = cursor + Math.max(12, (height - nameBlockHeight) / 2)
    drawLines(ctx, leftLines, x + 12, nameTop, leftWidth - 24, 30, 'center', INK)
    drawLines(ctx, rightLines, x + leftWidth + scoreWidth + 12, nameTop, rightWidth - 24, 30, 'center', INK)

    if (left.sub || right.sub) {
      setFont(ctx, 14)
      ctx.setTextAlign('center')
      ctx.setTextBaseline('top')
      ctx.setFillStyle(MUTED)
      if (left.sub) ctx.fillText(left.sub, x + leftWidth / 2, nameTop + nameLines * 30 + 2)
      if (right.sub) {
        ctx.fillText(right.sub, x + leftWidth + scoreWidth + rightWidth / 2, nameTop + nameLines * 30 + 2)
      }
    }

    setFont(ctx, 46, true, true)
    ctx.setTextAlign('center')
    ctx.setTextBaseline('middle')
    ctx.setFillStyle(INK)
    ctx.fillText(
      `${result.scoreLeft ?? '—'} : ${result.scoreRight ?? '—'}`,
      x + leftWidth + scoreWidth / 2,
      cursor + height / 2 - 8,
    )
    setFont(ctx, 12)
    ctx.setTextBaseline('top')
    ctx.setFillStyle(MUTED)
    ctx.fillText(
      result.scoreLabel || '总比分',
      x + leftWidth + scoreWidth / 2,
      cursor + height / 2 + 26,
    )

    ctx.setStrokeStyle(LINE)
    ctx.setLineWidth(1)
    ctx.beginPath()
    ctx.moveTo(x + leftWidth, cursor)
    ctx.lineTo(x + leftWidth, cursor + height)
    ctx.moveTo(x + leftWidth + scoreWidth, cursor)
    ctx.lineTo(x + leftWidth + scoreWidth, cursor + height)
    ctx.stroke()
  }

  return cursor + height + 22
}

function drawSignatureSection(ctx, model, assets, sectionIndex, top, draw) {
  const signatures = Array.isArray(model.signatures) ? model.signatures : []
  if (!signatures.length) return top
  let cursor = drawSectionTitle(ctx, sectionIndex, '签名确认', top, draw)
  const columns = signatures.length > 3 ? 2 : 3
  const rows = Math.ceil(signatures.length / columns)
  const gap = 12
  const cellWidth = (CONTENT_WIDTH - gap * (columns - 1)) / columns
  const cellHeight = 150
  const totalHeight = rows * cellHeight + (rows - 1) * gap

  if (draw) {
    signatures.forEach((signature, index) => {
      const row = Math.floor(index / columns)
      const column = index % columns
      const x = PAGE_MARGIN + column * (cellWidth + gap)
      const y = cursor + row * (cellHeight + gap)
      ctx.setStrokeStyle(LIGHT_LINE)
      ctx.setLineWidth(1)
      ctx.strokeRect(x, y, cellWidth, cellHeight)

      drawCellText(ctx, signature.role || '签名', x, y + 8, cellWidth, 26, {
        size: 16,
        bold: true,
      })
      if (signature.name) {
        drawCellText(ctx, signature.name, x, y + 34, cellWidth, 20, {
          size: 14,
          color: MUTED,
        })
      }

      const boxX = x + 12
      const boxY = y + 60
      const boxWidth = cellWidth - 24
      const boxHeight = 76
      ctx.setFillStyle('#ffffff')
      ctx.fillRect(boxX, boxY, boxWidth, boxHeight)
      ctx.setStrokeStyle('#cccccc')
      ctx.setLineWidth(1)
      ctx.strokeRect(boxX, boxY, boxWidth, boxHeight)

      const asset = signature.image ? assets?.get(signature.image) : null
      if (asset && asset.path && asset.width > 0 && asset.height > 0) {
        const scale = Math.min((boxWidth - 12) / asset.width, (boxHeight - 12) / asset.height)
        const drawWidth = Math.max(1, asset.width * scale)
        const drawHeight = Math.max(1, asset.height * scale)
        const drawX = boxX + (boxWidth - drawWidth) / 2
        const drawY = boxY + (boxHeight - drawHeight) / 2
        try {
          ctx.drawImage(asset.path, drawX, drawY, drawWidth, drawHeight)
        } catch (_) {
          // 图片绘制失败时保留空框，不伪造签名
        }
      } else {
        setFont(ctx, 22)
        ctx.setTextAlign('center')
        ctx.setTextBaseline('middle')
        ctx.setFillStyle('#bbbbbb')
        ctx.fillText('—', boxX + boxWidth / 2, boxY + boxHeight / 2)
      }
    })
  }

  return cursor + totalHeight + 18
}

function drawContent(ctx, model, assets, draw) {
  let cursor = PAGE_MARGIN
  cursor = drawHeader(ctx, model, cursor, draw)
  cursor += 16
  cursor = drawInfoSection(ctx, model, cursor, draw)
  cursor = drawResultSection(ctx, model, cursor, draw)

  let sectionIndex = 3
  const tables = Array.isArray(model.tables) ? model.tables : []
  tables.forEach((table) => {
    cursor = drawSectionTitle(ctx, sectionIndex, table.title, cursor, draw)
    sectionIndex += 1
    const layout = measureTableLayout(ctx, table)
    cursor = drawTable(ctx, table, cursor, layout, draw) + 20
  })

  cursor = drawSignatureSection(ctx, model, assets, sectionIndex, cursor, draw)
  return cursor - PAGE_MARGIN
}

export function measureReport(ctx, model) {
  return drawContent(ctx, model, new Map(), false)
}

export function computeScale(contentHeight) {
  if (!Number.isFinite(contentHeight) || contentHeight <= 0) return 1
  return Math.min(1, CONTENT_HEIGHT / contentHeight)
}

export function paintReport(ctx, model, assets = new Map()) {
  ctx.setFillStyle('#ffffff')
  ctx.fillRect(0, 0, A4_WIDTH, A4_HEIGHT)

  const contentHeight = measureReport(ctx, model)
  const scale = computeScale(contentHeight)

  ctx.save()
  const offsetX = (A4_WIDTH - A4_WIDTH * scale) / 2
  const offsetY = scale < 1
    ? PAGE_MARGIN + Math.max(0, (CONTENT_HEIGHT - contentHeight * scale) / 2)
    : PAGE_MARGIN
  ctx.translate(offsetX, offsetY)
  ctx.scale(scale, scale)
  drawContent(ctx, model, assets, true)
  ctx.restore()

  ctx.setStrokeStyle(LIGHT_LINE)
  ctx.setLineWidth(1)
  ctx.beginPath()
  ctx.moveTo(PAGE_MARGIN, FOOTER_LINE_Y)
  ctx.lineTo(PAGE_MARGIN + CONTENT_WIDTH, FOOTER_LINE_Y)
  ctx.stroke()
  setFont(ctx, 12)
  ctx.setTextAlign('center')
  ctx.setTextBaseline('top')
  ctx.setFillStyle('#666666')
  ctx.fillText('第 1 页 / 共 1 页', A4_WIDTH / 2, FOOTER_TEXT_Y)
  return { contentHeight, scale }
}
