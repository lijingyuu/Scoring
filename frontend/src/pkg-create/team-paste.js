/**
 * 团体赛快速粘贴名单解析：把一段粘贴文本解析为队员姓名数组。
 * 换行、中英文逗号、顿号、空白（空格/Tab/全角空格）均作为姓名分隔符
 * —— 分隔符语义比网页端更宽（网页端仅按换行分隔，含空格的姓名在小程序端会被拆开）；
 * 「1.张三」式的行内序号自动剥离（点后须跟非数字或结尾，「1.75」小数形态不剥、
 * 原样保留），切分后残留的纯数字片段视为序号丢弃，
 * 序号剥离规则与网页端一致：序号与姓名之间没有分隔符时不剥（如「3班张三」原样保留）；
 * 重名不去重（后端不校验）。
 * 人数/队长校验不在解析层做，留给弹窗保存链路（validateTeam）把关。
 */
export const MAX_MEMBER_NAME_LENGTH = 64 // 与后端 TournamentCreationFactory 的成员名上限对齐

export function parseTeamPasteNames(text) {
  return String(text || '')
    .split(/[\n\r,，、\s]+/)
    .map((part) => part.replace(/^\d+[.。]+(?=\D|$)/, '').trim())
    .filter((name) => name && !/^\d+$/.test(name))
}

/** 排球球衣号码有效范围（正整数 1-99；范围外不识别为号码） */
function isJerseyNumber(raw) {
  if (!/^\d+$/.test(raw)) return false
  const value = Number(raw)
  return value >= 1 && value <= 99
}

/**
 * 排球团体赛快速粘贴解析：在姓名基础上支持球衣号码（1-99）。
 * 管线：按换行切行 → 行内按中英文逗号/顿号/空白切 token → 剥「1.」式点序号
 * （点后须跟非数字或结尾，「1.75」小数形态不剥、不当号码）→
 * 全局判定号码位置（首个有效 token 为纯数字＝号码在前，否则号码在后，默认；
 * 「3班张三」这类数字开头的粘连名字不触发切换，避免把「3」错当号码）→
 * 行内相邻配对：号码在前配后续最近名字、在后配前面最近名字，一律不跨行；
 * 「张三10」式尾随粘连按号码拆出（仅号码在后模式，号码在前请留空格），
 * 范围外数字：粘连留在名字里，分离按孤儿丢弃计数；
 * 无号成员从 1 递增自动补号（跳过本批已占用）。
 * 与 parseTeamPasteNames 同口径：重名不去重、人数/队长校验留给保存链路；
 * 重复号码不拦生成，返回计数由调用方提示（保存时 validateTeam 兜底拦截）。
 */
export function parseTeamPasteMembers(text) {
  const lines = String(text || '')
    .split(/[\n\r]+/)
    .map((line) => line.split(/[,，、\s]+/).map((part) => part.trim()).filter(Boolean))
    .map((tokens) => tokens.map((token) => token.replace(/^\d+[.。]+(?=\D|$)/, '').trim()).filter(Boolean))
    .filter((tokens) => tokens.length > 0)

  const numberFirst = lines.length > 0 && /^\d+$/.test(lines[0][0])
  const members = []
  let orphanNumbers = 0

  for (const tokens of lines) {
    let pendingName = null
    let pendingJersey = null
    for (const token of tokens) {
      if (/^\d+$/.test(token)) {
        if (!isJerseyNumber(token)) {
          orphanNumbers++
        } else if (numberFirst) {
          if (pendingJersey !== null) orphanNumbers++
          pendingJersey = Number(token)
        } else if (pendingName !== null) {
          members.push({ name: pendingName, jerseyNumber: Number(token) })
          pendingName = null
        } else {
          orphanNumbers++
        }
        continue
      }
      if (numberFirst) {
        if (pendingJersey !== null) {
          members.push({ name: token, jerseyNumber: pendingJersey })
          pendingJersey = null
        } else {
          members.push({ name: token, jerseyNumber: null })
        }
        continue
      }
      const glued = token.match(/^(\D+)(\d+)$/)
      if (glued && isJerseyNumber(glued[2])) {
        if (pendingName !== null) members.push({ name: pendingName, jerseyNumber: null })
        members.push({ name: glued[1], jerseyNumber: Number(glued[2]) })
        pendingName = null
      } else if (pendingName !== null) {
        members.push({ name: pendingName, jerseyNumber: null })
        pendingName = token
      } else {
        pendingName = token
      }
    }
    if (pendingName !== null) members.push({ name: pendingName, jerseyNumber: null })
    if (pendingJersey !== null) orphanNumbers++
  }

  // 无号成员自动补号：从 1 递增，跳过本批已占用号码
  const used = new Set(members.filter((member) => member.jerseyNumber !== null).map((member) => member.jerseyNumber))
  let nextJersey = 1
  for (const member of members) {
    if (member.jerseyNumber !== null) continue
    while (used.has(nextJersey)) nextJersey++
    member.jerseyNumber = nextJersey
    used.add(nextJersey)
  }

  const seen = new Set()
  let duplicateJerseyNumbers = 0
  for (const member of members) {
    if (seen.has(member.jerseyNumber)) duplicateJerseyNumbers++
    else seen.add(member.jerseyNumber)
  }

  return { members, orphanNumbers, duplicateJerseyNumbers }
}
