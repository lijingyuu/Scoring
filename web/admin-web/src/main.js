import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import LoginView from './views/LoginView.vue'
import LobbyView from './views/LobbyView.vue'
import CreateTournamentView from './views/CreateTournamentView.vue'
import DrawSlotsView from './views/DrawSlotsView.vue'
import TournamentScheduleView from './views/TournamentScheduleView.vue'
import GroupAssignmentsView from './views/GroupAssignmentsView.vue'
import AiImportView from './views/AiImportView.vue'
import AiImportReviewView from './views/AiImportReviewView.vue'
import { getToken } from './services/api'
import { getOpsToken, setOpsUnauthorizedHandler } from './services/opsApi'
import { THEME_KEY, normalizeTheme } from './themes'
import './styles.css'

// 挂载前应用保存的主题（已删除的主题回退默认），避免首帧闪回错误配色
document.documentElement.dataset.theme = normalizeTheme(localStorage.getItem(THEME_KEY))

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/lobby' },
    { path: '/login', component: LoginView },
    { path: '/lobby', component: LobbyView, meta: { auth: true } },
    { path: '/create', component: CreateTournamentView, meta: { auth: true } },
    { path: '/ai-import', component: AiImportView, meta: { auth: true } },
    { path: '/ai-import/drafts/:id', component: AiImportReviewView, meta: { auth: true } },
    { path: '/tournaments/:id/draw-slots', component: DrawSlotsView, meta: { auth: true } },
    { path: '/tournaments/:id/group-assignments', component: GroupAssignmentsView, meta: { auth: true } },
    { path: '/tournaments/:id/schedule', component: TournamentScheduleView, meta: { auth: true } },
    { path: '/tournaments/:id', redirect: (to) => `/tournaments/${to.params.id}/schedule` },
    // ---- 运维后台（仅自用）：独立登录态；/ops/login 不带 opsAuth，避免守卫死循环 ----
    { path: '/ops/login', component: () => import('./views/ops/OpsLoginView.vue') },
    {
      path: '/ops',
      component: () => import('./views/ops/OpsLayout.vue'),
      meta: { opsAuth: true },
      children: [
        { path: '', component: () => import('./views/ops/OpsDashboardView.vue') },
        { path: 'users', component: () => import('./views/ops/OpsUsersView.vue') },
        { path: 'users/:id', component: () => import('./views/ops/OpsUserDetailView.vue') },
        { path: 'tournaments', component: () => import('./views/ops/OpsTournamentsView.vue') },
        { path: 'tournaments/:id', component: () => import('./views/ops/OpsTournamentDetailView.vue') },
        { path: 'tournaments/:id/matches', component: () => import('./views/ops/OpsMatchesView.vue') },
        { path: 'ai/jobs', component: () => import('./views/ops/OpsAiJobsView.vue') },
        { path: 'ai/drafts', component: () => import('./views/ops/OpsAiDraftsView.vue') },
        { path: 'trash', component: () => import('./views/ops/OpsTrashView.vue') },
        { path: 'audit', component: () => import('./views/ops/OpsAuditView.vue') },
      ],
    },
  ],
})

router.beforeEach((to) => {
  if (to.meta.auth && !getToken()) {
    return '/login'
  }
  if (to.path === '/login' && getToken()) {
    return '/lobby'
  }
  // 运维后台独立登录态，与用户站互不影响
  if (to.meta.opsAuth && !getOpsToken()) {
    return '/ops/login'
  }
  if (to.path === '/ops/login' && getOpsToken()) {
    return '/ops'
  }
  return true
})

// 运维 token 失效时统一回运维登录页（createApp 前注册，避免首屏 401 无人处理）
setOpsUnauthorizedHandler(() => {
  router.replace('/ops/login')
})

createApp(App).use(router).mount('#app')
