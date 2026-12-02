/**
 * 建赛样张：仅在 demo 构建（VITE_USE_MOCK=true）下启用。
 *
 * 真实控制器负责表单状态与校验；这里只预填可展示的数据，并让提交走假成功，
 * 方便在开发者工具里不依赖后端查看完整页面。
 */
import { MOCK_ENABLED } from '@/utils/demo'

function badmintonTeam(id, name, names) {
  return {
    id,
    name,
    seed: null,
    members: names.map((memberName, index) => ({
      name: memberName,
      captain: index === 0,
    })),
  }
}

function volleyballTeam(id, name, names) {
  return {
    id,
    name,
    seed: null,
    members: names.map((memberName, index) => ({
      name: memberName,
      jerseyNumber: index + 1,
      captain: index === 0,
    })),
  }
}

export function seedMockBadminton(state) {
  if (!MOCK_ENABLED || !state?.form) return
  const form = state.form
  form.name = form.name || '2026 秋季院系羽毛球赛'
  form.location = form.location || '体育馆 1 号场'
  form.refereePassword = form.refereePassword || '08261530'
  form.players = form.players || '张伟\n李四\n王强\n陈晨'
  if (Number(form.tournamentType) === 0) form.tournamentType = 1
  if (!form.teams.length) {
    form.teams.push(badmintonTeam('mock-team-a', '计算机学院', ['张伟', '王强', '陈晨', '孙悦', '周琳', '吴倩']))
    form.teams.push(badmintonTeam('mock-team-b', '软件学院', ['李四', '赵敏', '林一', '何佳', '徐乐', '马可']))
  }
}

export function seedMockVolleyball(state) {
  if (!MOCK_ENABLED || !state?.form) return
  const form = state.form
  form.name = form.name || '2026 院系排球联赛'
  form.location = form.location || '体育馆 2 号场'
  form.refereePassword = form.refereePassword || '08261530'
  if (Number(form.tournamentType) === 0) form.tournamentType = 1
  if (!form.teams.length) {
    form.teams.push(volleyballTeam('mock-vb-a', '计算机学院', ['张伟', '王强', '陈晨', '孙悦', '周琳', '吴倩']))
    form.teams.push(volleyballTeam('mock-vb-b', '软件学院', ['李四', '赵敏', '林一', '何佳', '徐乐', '马可']))
  }
}

export function mockCreateSuccess() {
  if (typeof uni !== 'undefined') {
    uni.showToast({ title: '创建成功', icon: 'success' })
  }
  return { ok: true, mock: true }
}
