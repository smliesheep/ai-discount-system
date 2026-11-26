/**
 * 路由表与全局守卫。
 *
 * <p><b>系统定位</b>：本系统只做「AI 推荐意见」与「后台管理」两件事，
 * 不发放优惠券、不提供下单购买（无商品列表/详情、购物车、订单、券包）；
 * AI 仍会给出购买与领券的操作建议。因此路由表刻意只保留两块：
 * <ul>
 *   <li>{@code /chat}：AI 推荐问答（唯一面向用户的业务页面）；</li>
 *   <li>{@code /admin/**}：后台管理（商品、优惠规则、知识库、ETL、观测）。</li>
 * </ul>
 * 根路径直接重定向到 {@code /chat}，不再有"首页"这一层。
 *
 * <p>守卫规则：
 * <ol>
 *   <li>{@code meta.requiresAuth} 的路由未登录时跳 {@code /login}，并把原地址写入 query.redirect；</li>
 *   <li>{@code meta.requiresAdmin}（即 {@code /admin/*}）要求 {@code roleCode === 'ADMIN'}，
 *       否则提示"无权限"并跳回 {@code /chat}；</li>
 *   <li>已登录用户访问 {@code /login} 时直接跳回 {@code /chat}。</li>
 * </ol>
 */
import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { readToken, clearAuth } from '@/api/request'
import { showAppToast } from '@/lib/dialog'
import { useUserStore } from '@/stores/user'

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/LoginView.vue'),
    meta: { title: '登录', public: true },
  },
  {
    path: '/',
    component: () => import('@/layouts/ShopLayout.vue'),
    // 根路径没有独立首页：进来就是 AI 推荐问答
    redirect: '/chat',
    children: [
      {
        path: 'chat',
        name: 'chat',
        component: () => import('@/views/ChatView.vue'),
        meta: { title: 'AI 购买推荐', requiresAuth: true },
      },
    ],
  },
  {
    path: '/admin',
    component: () => import('@/views/admin/AdminLayout.vue'),
    redirect: '/admin/dashboard',
    meta: { requiresAuth: true, requiresAdmin: true },
    children: [
      {
        path: 'dashboard',
        name: 'admin-dashboard',
        component: () => import('@/views/admin/AdminDashboardView.vue'),
        meta: { title: '管理概览', requiresAuth: true, requiresAdmin: true },
      },
      {
        path: 'products',
        name: 'admin-products',
        component: () => import('@/views/admin/AdminProductView.vue'),
        meta: { title: '商品管理', requiresAuth: true, requiresAdmin: true },
      },
      {
        path: 'promotions',
        name: 'admin-promotions',
        component: () => import('@/views/admin/AdminPromotionView.vue'),
        meta: { title: '优惠规则', requiresAuth: true, requiresAdmin: true },
      },
      {
        path: 'kb',
        name: 'admin-kb',
        component: () => import('@/views/admin/AdminKbView.vue'),
        meta: { title: '知识库', requiresAuth: true, requiresAdmin: true },
      },
      {
        path: 'etl',
        name: 'admin-etl',
        component: () => import('@/views/admin/AdminEtlView.vue'),
        meta: { title: 'ETL 任务', requiresAuth: true, requiresAdmin: true },
      },
      {
        path: 'observe',
        name: 'admin-observe',
        component: () => import('@/views/admin/AdminObserveView.vue'),
        meta: { title: 'AI 观测', requiresAuth: true, requiresAdmin: true },
      },
    ],
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'not-found',
    component: () => import('@/views/NotFoundView.vue'),
    meta: { title: '页面不存在', public: true },
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: () => ({ top: 0 }),
})

router.beforeEach((to) => {
  const userStore = useUserStore()
  // localStorage 是刷新后的可靠来源，Pinia 是当前会话的响应式来源
  const token = userStore.token || readToken()
  if (!token && userStore.token) {
    userStore.resetLocal()
  }

  const requiresAuth = Boolean(to.meta.requiresAuth)

  if (requiresAuth && !token) {
    showAppToast('请先登录后再访问该页面', 'warning')
    return { name: 'login', query: { redirect: to.fullPath } }
  }

  if (to.name === 'login' && token) {
    return { name: 'chat' }
  }

  if (to.meta.requiresAdmin) {
    if (userStore.userInfo?.roleCode !== 'ADMIN') {
      showAppToast('无权限访问管理端，仅 ADMIN 可用', 'error')
      return { name: 'chat' }
    }
  }

  return true
})

router.afterEach((to) => {
  const base = 'AI 智能电商推荐系统'
  const title = to.meta.title as string | undefined
  document.title = title ? `${title} - ${base}` : base
})

/** 令牌失效时由 request.ts 调用的跳转入口（保留在此避免循环依赖） */
export function redirectToLogin(): void {
  clearAuth()
  const current = window.location.pathname + window.location.search
  const redirect = current.startsWith('/login') ? '' : `?redirect=${encodeURIComponent(current)}`
  window.location.href = `/login${redirect}`
}

export default router
