/**
 * A4 战报导出的公共绘制常量与基础能力。
 *
 * 设计坐标固定 1240×1754（A4 150DPI）。各版式共用字体、换行、文本测量，
 * 具体表格结构由 layout.js（旧版）与 layout-volleyball.js（排球 v2）各自负责。
 */

export const A4_WIDTH = 1240
export const A4_HEIGHT = 1754
export const PAGE_MARGIN = 60
export const CONTENT_WIDTH = A4_WIDTH - PAGE_MARGIN * 2
export const CONTENT_HEIGHT = A4_HEIGHT - PAGE_MARGIN - 80
export const FOOTER_LINE_Y = A4_HEIGHT - 70
export const FOOTER_TEXT_Y = A4_HEIGHT - 44

export const SERIF = '"Songti SC", "SimSun", "Noto Serif SC", "Noto Serif CJK SC", serif'
export const NUMERIC = '"Times New Roman", "Songti SC", serif'
export const INK = '#111111'
export const MUTED = '#555555'
export const LINE = '#333333'
export const LIGHT_LINE = '#999999'
export const HEADER_FILL = '#f0f0f0'
export const LABEL_FILL = '#f7f7f7'

export function setFont(ctx, size, bold = false, numeric = false) {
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

export function lineHeightFor(size) {
  return Math.round(size * 1.35)
}

export function textWidth(ctx, text) {
  try {
    const metrics = ctx.measureText(String(text ?? ''))
    return Number(metrics?.width || 0)
  } catch (_) {
    return String(text ?? '').length * 8
  }
}

export function wrapText(ctx, value, maxWidth) {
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

export function drawLines(ctx, lines, x, y, width, lineHeight, align, color) {
  ctx.setFillStyle(color)
  ctx.setTextBaseline('top')
  ctx.setTextAlign(align === 'center' ? 'center' : align === 'right' ? 'right' : 'left')
  const drawX = align === 'center' ? x + width / 2 : align === 'right' ? x + width : x
  lines.forEach((line, index) => {
    ctx.fillText(line, drawX, y + index * lineHeight)
  })
}

export function drawCellText(ctx, text, x, y, width, height, options = {}) {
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

export function strokeLine(ctx, x1, y1, x2, y2, width = 1, color = LINE) {
  ctx.setStrokeStyle(color)
  ctx.setLineWidth(width)
  ctx.beginPath()
  ctx.moveTo(x1, y1)
  ctx.lineTo(x2, y2)
  ctx.stroke()
}
