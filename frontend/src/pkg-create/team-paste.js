/**
 * 团体赛快速粘贴名单解析：把一段粘贴文本解析为队员姓名数组。
 * 换行、中英文逗号、顿号、空白（空格/Tab/全角空格）均作为姓名分隔符
 * —— 分隔符语义比网页端更宽（网页端仅按换行分隔，含空格的姓名在小程序端会被拆开）；
 * 「1.张三」式的行内序号自动剥离，切分后残留的纯数字片段视为序号丢弃，
 * 序号剥离规则与网页端一致：序号与姓名之间没有分隔符时不剥（如「3班张三」原样保留）；
 * 重名不去重（后端不校验）。
 * 人数/队长校验不在解析层做，留给弹窗保存链路（validateTeam）把关。
 */
export const MAX_MEMBER_NAME_LENGTH = 64 // 与后端 TournamentCreationFactory 的成员名上限对齐

export function parseTeamPasteNames(text) {
  return String(text || '')
    .split(/[\n\r,，、\s]+/)
    .map((part) => part.replace(/^\d+[.。]+/, '').trim())
    .filter((name) => name && !/^\d+$/.test(name))
}
