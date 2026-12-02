import fs from 'node:fs'
import path from 'node:path'
import { describe, expect, it } from 'vitest'

const ROOT = path.resolve(process.cwd(), 'src')
const SKIP_DIRS = new Set(['pages/dev'])

const BLACKLIST = [
  '样张',
  '演示',
  '开发',
  '验收',
  '下一轮',
  '补齐',
  '占位',
  '一套流程',
  '流程建完',
  '创建后',
  '即可创建',
  '可以先',
  '按球队建赛',
  '现场就能',
  '继续补充',
  '自动配置',
  '点下方指标',
  '顺序就是',
  '选好运动',
  '点击进入',
  '名单也可以',
  '外观选择会保存在本机',
  '所有页面同步生效',
  '怎么用',
  '输入赛事名称或地点',
  '换个关键词',
  '你可以收藏赛事',
  '输入现场执裁密码后',
  '输入执裁密码后即可',
  '输入赛事创建者设置',
  '本机可获得本场执裁权',
  '比分暂存本机',
  '自动同步',
]

function walk(dir, files = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    const relative = path.relative(ROOT, full).replace(/\\/g, '/')
    if (entry.isDirectory()) {
      if (SKIP_DIRS.has(relative) || entry.name === 'node_modules') continue
      walk(full, files)
    } else if (entry.name.endsWith('.vue')) {
      files.push(full)
    }
  }
  return files
}

function templateText(file) {
  const content = fs.readFileSync(file, 'utf8')
  const match = content.match(/<template>([\s\S]*?)<\/template>/)
  if (!match) return ''
  return match[1]
    .replace(/<!--[\s\S]*?-->/g, '')
    .replace(/<[^>]+>/g, ' ')
}

describe('UI copy guard', () => {
  it('页面模板不得出现面向开发或流程解释的文案', () => {
    const hits = []
    walk(ROOT).forEach((file) => {
      const text = templateText(file)
      BLACKLIST.forEach((word) => {
        if (text.includes(word)) {
          hits.push(`${path.relative(ROOT, file).replace(/\\/g, '/')} -> ${word}`)
        }
      })
    })
    expect(hits).toEqual([])
  })
})
