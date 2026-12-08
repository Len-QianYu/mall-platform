import { createRouter, createWebHistory } from 'vue-router'
import { useUserStore } from '@/stores/user'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    {
      // 商城前台：ShopLayout 提供顶部导航和页脚；首页、商品页、关于我们游客可看，
      // 购物车、下单、订单、个人中心要登录（requiresAuth 只标在需要的子路由上）
      path: '/',
      component: () => import('@/layouts/ShopLayout.vue'),
      children: [
        {
          // 用户首页（与登录页跳转的 name 对应）
          path: '',
          name: 'index',
          component: () => import('@/views/shop/HomeView.vue'),
        },
        {
          path: 'products',
          name: 'products',
          component: () => import('@/views/shop/ProductsView.vue'),
        },
        {
          path: 'products/:id',
          name: 'product_detail',
          component: () => import('@/views/shop/ProductDetailView.vue'),
        },
        {
          path: 'seckill',
          name: 'seckill',
          component: () => import('@/views/shop/SeckillView.vue'),
        },
        {
          path: 'about',
          name: 'about',
          component: () => import('@/views/shop/AboutView.vue'),
        },
        {
          path: 'cart',
          name: 'cart',
          component: () => import('@/views/shop/CartView.vue'),
          meta: { requiresAuth: true },
        },
        {
          path: 'favorites',
          name: 'favorites',
          component: () => import('@/views/shop/FavoritesView.vue'),
          meta: { requiresAuth: true },
        },
        {
          path: 'notifications',
          name: 'notifications',
          component: () => import('@/views/shop/NotificationsView.vue'),
          meta: { requiresAuth: true },
        },
        {
          path: 'support',
          name: 'support_tickets',
          component: () => import('@/views/shop/SupportTicketsView.vue'),
          meta: { requiresAuth: true },
        },
        {
          // 从购物车结算不带参数；立即购买带 productId、quantity
          path: 'checkout',
          name: 'checkout',
          component: () => import('@/views/shop/CheckoutView.vue'),
          meta: { requiresAuth: true },
        },
        {
          path: 'orders',
          name: 'orders',
          component: () => import('@/views/shop/OrdersView.vue'),
          meta: { requiresAuth: true },
        },
        {
          path: 'logistics',
          name: 'logistics',
          component: () => import('@/views/shop/OrdersView.vue'),
          props: { trackingOnly: true },
          meta: { requiresAuth: true },
        },
        {
          path: 'orders/:id',
          name: 'order_detail',
          component: () => import('@/views/shop/OrderDetailView.vue'),
          meta: { requiresAuth: true },
        },
        {
          path: 'orders/:id/tracking',
          name: 'order_tracking',
          component: () => import('@/views/shop/OrderTrackingView.vue'),
          meta: { requiresAuth: true },
        },
        {
          // 收银台
          path: 'orders/:id/pay',
          name: 'order_pay',
          component: () => import('@/views/shop/PaymentView.vue'),
          meta: { requiresAuth: true },
        },
        {
          path: 'profile',
          name: 'profile',
          component: () => import('@/views/shop/ProfileView.vue'),
          meta: { requiresAuth: true },
        },
        {
          // 支付宝同步返回只用于打开页面，支付状态仍由后端主动查询确认。
          path: 'payment/return',
          name: 'order_pay_return',
          component: () => import('@/views/shop/PaymentView.vue'),
          meta: { requiresAuth: true },
        },
      ],
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/auth/LoginView.vue'),
      meta: { guestOnly: true },
    },
    {
      path: '/login/email',
      name: 'email_login',
      component: () => import('@/views/auth/LoginView.vue'),
      meta: { guestOnly: true },
    },
    {
      path: '/register',
      name: 'register',
      component: () => import('@/views/auth/RegisterView.vue'),
      meta: { guestOnly: true },
    },
    {
      // 管理端：AdminLayout 提供侧边栏、顶栏和页脚，子路由渲染在内容区；
      // meta 会合并到子路由，守卫按 requiresAuth / requiresAdmin 拦截整个 /admin
      path: '/admin',
      component: () => import('@/layouts/AdminLayout.vue'),
      meta: {
        requiresAuth: true,
        requiresAdmin: true,
      },
      children: [
        {
          // 管理员首页（与登录页跳转的 name 对应）
          path: '',
          name: 'admin_dashboard',
          component: () => import('@/views/admin/DashboardView.vue'),
          meta: { breadcrumbCurrent: '仪表盘' },
        },
        {
          path: 'profile',
          name: 'admin_profile',
          component: () => import('@/views/shop/ProfileView.vue'),
          props: { admin: true },
          meta: { breadcrumbCurrent: '个人中心' },
        },
        {
          path: 'users',
          name: 'admin_users',
          component: () => import('@/views/admin/UsersView.vue'),
          meta: { breadcrumbCurrent: '用户管理' },
        },
        {
          path: 'products',
          name: 'admin_products',
          component: () => import('@/views/admin/ProductsView.vue'),
          meta: { breadcrumbCurrent: '商品管理' },
        },
        {
          path: 'orders',
          name: 'admin_orders',
          component: () => import('@/views/admin/OrdersView.vue'),
          meta: { breadcrumbParent: '交易管理', breadcrumbCurrent: '订单管理' },
        },
        {
          path: 'orders/:id/tracking',
          name: 'admin_order_tracking',
          component: () => import('@/views/shop/OrderTrackingView.vue'),
          props: { admin: true },
          meta: {
            breadcrumbParent: '订单管理',
            breadcrumbCurrent: '运单详情',
            activeMenu: '/admin/orders',
          },
        },
        {
          path: 'notifications',
          name: 'admin_notifications',
          component: () => import('@/views/shop/NotificationsView.vue'),
          props: { admin: true },
          meta: { breadcrumbCurrent: '消息通知' },
        },
        {
          path: 'notifications/sent',
          name: 'admin_sent_notifications',
          component: () => import('@/views/admin/SentNotificationsView.vue'),
          meta: { breadcrumbParent: '消息通知', breadcrumbCurrent: '已发布的通知' },
        },
        {
          path: 'seckill',
          name: 'admin_seckill',
          component: () => import('@/views/admin/SeckillView.vue'),
          meta: { breadcrumbCurrent: '秒杀活动' },
        },
        {
          path: 'knowledge',
          name: 'admin_knowledge',
          component: () => import('@/views/admin/KnowledgeView.vue'),
          meta: { breadcrumbCurrent: '知识库管理' },
        },
        {
          path: 'models',
          name: 'admin_models',
          component: () => import('@/views/admin/ModelStatusView.vue'),
          meta: { breadcrumbCurrent: '模型状态' },
        },
        {
          path: 'tools',
          name: 'admin_tools',
          component: () => import('@/views/admin/ToolControlView.vue'),
          meta: { breadcrumbCurrent: '工具管理' },
        },
        {
          path: 'observability',
          name: 'admin_observability',
          component: () => import('@/views/admin/ObservabilityView.vue'),
          meta: { breadcrumbCurrent: '可观测性' },
        },
        {
          path: 'support',
          name: 'admin_support_tickets',
          component: () => import('@/views/shop/SupportTicketsView.vue'),
          props: { admin: true },
          meta: { breadcrumbCurrent: '客服工单' },
        },
        {
          path: 'payments',
          name: 'admin_payments',
          component: () => import('@/views/admin/PaymentsView.vue'),
          meta: { breadcrumbParent: '交易管理', breadcrumbCurrent: '支付流水' },
        },
      ],
    },
  ],
})

// 全局前置守卫：未登录跳登录页（带上原地址，登录后跳回），已登录访问登录/注册页则跳回首页
router.beforeEach((to) => {
  const userStore = useUserStore()

  if (to.meta.requiresAuth && !userStore.logged) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }

  if (to.meta.requiresAdmin && !userStore.isAdmin) {
    return { name: 'index' }
  }

  if (to.meta.guestOnly && userStore.logged) {
    return { name: 'index' }
  }

  return true
})

export default router
