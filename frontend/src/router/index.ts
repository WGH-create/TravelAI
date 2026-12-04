import { createRouter, createWebHistory } from 'vue-router'
import { TOKEN_KEY } from '@/api/index'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/',
      name: 'home',
      component: () => import('@/views/Home.vue'),
      meta: { title: '首页' },
    },
    {
      path: '/chat',
      name: 'chat',
      component: () => import('@/views/AIChat.vue'),
      meta: { title: '智能规划', requiresAuth: true },
    },
    {
      path: '/trips/new',
      name: 'trip-create',
      component: () => import('@/views/TripCreate.vue'),
      meta: { title: '创建行程', requiresAuth: true },
    },
    {
      path: '/trips/:id',
      name: 'trip-detail',
      component: () => import('@/views/TripDetail.vue'),
      meta: { title: '行程详情', requiresAuth: true },
    },
    {
      path: '/plan',
      name: 'trip-plan',
      component: () => import('@/views/TripPlan.vue'),
      meta: { title: '行程预览', requiresAuth: true },
    },
    {
      path: '/profile',
      name: 'profile',
      component: () => import('@/views/Profile.vue'),
      meta: { title: '个人中心', requiresAuth: true },
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: '/',
    },
  ],
})

router.beforeEach((to) => {
  if (to.meta.requiresAuth && !localStorage.getItem(TOKEN_KEY)) {
    return { path: '/', query: { auth: '1', redirect: to.fullPath } }
  }
  return true
})

router.afterEach((to) => {
  const title = (to.meta.title as string) || '智能旅行规划'
  document.title = `${title} · TravelAI 旅行智脑`
})

export default router
