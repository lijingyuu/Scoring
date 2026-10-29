// 查看队伍页「创建者编辑队伍」的纯逻辑：运动类型判断、新队员校验、更新请求体组装。
// 后端约定：仅创建者/赛务管理员可改队名/追加队员/修改已有队员姓名号码/换队长/删除队员；
// 不支持增删队伍。后端按「合并后的最终名单」做原子校验：排球号码全队唯一、全队恰 1 名队长；
// 已入比赛记录（阵容/团体子场）的队员删除会被后端拒绝。

export function isVolleyballSport(sportType) {
  return Number(sportType || 0) === 1
}

/**
 * 校验单个待添加队员。
 * 返回错误文案（通过）为空字符串。
 * 排球：姓名必填、球衣号码必填且为正整数、自由人必须带号码。
 * 羽毛球：姓名必填即可（号码/自由人字段忽略）。
 */
export function validateNewMember(member, volleyball) {
  const name = String(member?.name || '').trim()
  if (!name) {
    return '请填写队员姓名'
  }
  if (!volleyball) {
    return ''
  }

  const rawNumber = member?.jerseyNumber
  const jerseyNumber = Number(rawNumber)
  if (rawNumber === null || rawNumber === undefined || rawNumber === '' || !Number.isInteger(jerseyNumber) || jerseyNumber <= 0) {
    return '请填写有效的球衣号码（正整数）'
  }
  if (member?.libero && !jerseyNumber) {
    return '自由人必须填写球衣号码'
  }
  return ''
}

/**
 * 校验单个待修改队员（姓名必填；排球号码必填且为正整数）。
 * 返回错误文案（通过）为空字符串。
 */
export function validateMemberEdit(member, volleyball) {
  const name = String(member?.name || '').trim()
  if (!name) {
    return '请填写队员姓名'
  }
  if (!volleyball) {
    return ''
  }
  const rawNumber = member?.jerseyNumber
  const jerseyNumber = Number(rawNumber)
  if (rawNumber === null || rawNumber === undefined || rawNumber === '' || !Number.isInteger(jerseyNumber) || jerseyNumber <= 0) {
    return '请填写有效的球衣号码（正整数）'
  }
  return ''
}

/**
 * 对「合并后的最终名单」做镜像校验（与后端最终态规则同口径）：
 * 最终名单不能为空（至少保留 1 名队员）；全队必须有且仅有 1 名队长；排球号码全队唯一且为正整数。
 * 入参应为应用删除/更新/新增后的最终成员数组。
 * 返回错误文案（通过）为空字符串。
 */
export function validateTeamFinalState(members, volleyball) {
  const list = Array.isArray(members) ? members : []
  if (!list.length) {
    return '队伍至少保留1名队员'
  }
  const captainCount = list.filter((member) => !!member?.captain).length
  if (captainCount !== 1) {
    return captainCount === 0
      ? '全队必须有且仅有1名队长，请先在其他队员上点「设为队长」'
      : '全队只能有1名队长'
  }
  if (volleyball) {
    const seen = new Set()
    for (const member of list) {
      const jerseyNumber = Number(member?.jerseyNumber)
      if (!Number.isInteger(jerseyNumber) || jerseyNumber <= 0) {
        return '队员球衣号码必须为正整数'
      }
      if (seen.has(jerseyNumber)) {
        return `球衣号码 ${jerseyNumber} 在队内重复`
      }
      seen.add(jerseyNumber)
    }
  }
  return ''
}

/**
 * 组装 PUT /tournaments/{id}/teams/{participantId} 的请求体。
 * rename 为 true 时携带队名；member 非空时携带 addMembers；
 * memberUpdate 非空时携带 updateMembers（羽毛球不带号码字段）；
 * captainUpdates（数组）携带队长变更（新队长 true、被替换的旧队长 false）；
 * removeMemberIds（数组）携带待删除队员。
 */
export function buildUpdateTeamPayload({ teamName, rename, member, memberUpdate, captainUpdates, removeMemberIds, volleyball }) {
  const payload = {}
  const name = String(teamName || '').trim()
  if (rename) {
    payload.name = name
  }
  const cleanName = String(member?.name || '').trim()
  if (cleanName) {
    const entry = { name: cleanName }
    if (volleyball) {
      entry.jerseyNumber = Number(member.jerseyNumber)
      entry.libero = !!member.libero
    }
    if (member?.captain) {
      entry.captain = true
    }
    payload.addMembers = [entry]
  }
  const updates = []
  const updateName = String(memberUpdate?.name || '').trim()
  if (memberUpdate?.memberId && updateName) {
    const entry = { memberId: memberUpdate.memberId, name: updateName }
    if (volleyball) {
      entry.jerseyNumber = Number(memberUpdate.jerseyNumber)
    }
    updates.push(entry)
  }
  for (const captainUpdate of Array.isArray(captainUpdates) ? captainUpdates : []) {
    if (!captainUpdate?.memberId) {
      continue
    }
    updates.push({ memberId: captainUpdate.memberId, captain: !!captainUpdate.captain })
  }
  if (updates.length) {
    payload.updateMembers = updates
  }
  const removeIds = (Array.isArray(removeMemberIds) ? removeMemberIds : [])
    .map((id) => String(id || '').trim())
    .filter(Boolean)
  if (removeIds.length) {
    payload.removeMemberIds = removeIds
  }
  return payload
}
