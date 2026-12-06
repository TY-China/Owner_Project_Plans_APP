import { createRouter, createWebHistory } from 'vue-router'
import { getToken } from './api'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', name: 'login', component: () => import('./views/LoginView.vue') },
    {
      path: '/',
      name: 'projects',
      component: () => import('./views/ProjectListView.vue'),
      meta: { auth: true },
    },
    {
      path: '/projects/:id',
      name: 'project-detail',
      component: () => import('./views/ProjectDetailView.vue'),
      meta: { auth: true },
    },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

// 只是「有没有 token」的前置判断；token 是否真的有效，由后端 401 说话。
router.beforeEach((to) => {
  const authed = Boolean(getToken())
  if (to.meta.auth && !authed) {
    return { name: 'login' }
  }
  if (to.name === 'login' && authed) {
    return { name: 'projects' }
  }
  return true
})

export default router
