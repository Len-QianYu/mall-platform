import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { ElPopconfirm } from 'element-plus'
import AdminOrdersView from '@/views/admin/OrdersView.vue'
import OrderTrackingView from '@/views/shop/OrderTrackingView.vue'
import type { Order, OrderTracking } from '@/types/api'
import { setLocale } from '@/i18n'

const { get, post, success, error } = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  success: vi.fn(),
  error: vi.fn(),
}))
vi.mock('@/utils/request', () => ({ default: { get, post } }))
vi.mock('element-plus', async (original) => ({
  ...(await original<typeof import('element-plus')>()),
  ElMessage: { success, error },
}))
enableAutoUnmount(afterEach)

let order: Order
const tracking = (): OrderTracking => ({
  orderId: order.id,
  orderNo: order.orderNo,
  orderStatus: order.status,
  simulated: true,
  notice: '物流轨迹为模拟数据，仅用于功能演示，不代表真实快递位置或送达承诺',
  status: order.status === 'PAID' ? 'WAITING_SHIPMENT' : 'SHIPPED',
  statusLabel: order.status === 'PAID' ? '待发货' : '已出库',
  summary: order.status === 'PAID' ? '订单已付款，等待商家发货' : '包裹已出库，等待揽收',
  currentLocation: order.status === 'PAID' ? null : '发货仓',
  carrier: order.status === 'PAID' ? null : '模拟配送',
  trackingNo: order.status === 'PAID' ? null : 'DEMO-42',
  estimatedDeliveryAt: null,
  nextUpdateAt: null,
  queriedAt: '2026-12-06T16:00:00',
  events: [],
})
const response = (payload: object) => ({ data: { status: true, payload } })

const mountPage = async (path = '/admin/orders') => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/admin/orders', name: 'admin_orders', component: AdminOrdersView },
      {
        path: '/admin/orders/:id/tracking',
        name: 'admin_order_tracking',
        component: OrderTrackingView,
        props: { admin: true },
      },
      {
        path: '/admin/notifications',
        name: 'admin_notifications',
        component: { template: '<p>notifications</p>' },
      },
    ],
  })
  await router.push(path)
  const wrapper = mount(
    { template: '<RouterView />' },
    {
      global: {
        plugins: [router],
        stubs: {
          ElDrawer: {
            props: ['modelValue'],
            template: '<section v-if="modelValue" class="order-drawer"><slot /></section>',
          },
          ElPopconfirm: { emits: ['confirm'], template: '<div><slot name="reference" /></div>' },
          ElPagination: true,
          RefundReviewDialog: true,
        },
      },
    },
  )
  await flushPromises()
  return { wrapper, router }
}

describe('administrator order tracking', () => {
  beforeEach(() => {
    setLocale('zh-CN')
    order = {
      id: 42,
      orderNo: 'ORDER-42',
      userId: 7,
      totalAmount: 129,
      status: 'SHIPPED',
      receiverName: '张三',
      receiverPhone: '13900139000',
      receiverAddress: '杭州文三路1号',
      remark: null,
      createdAt: '2026-12-06T08:00:00',
      updatedAt: '2026-12-06T09:00:00',
      paidAt: '2026-12-06T08:05:00',
      shippedAt: '2026-12-06T09:00:00',
      completedAt: null,
      cancelledAt: null,
    }
    get.mockReset().mockImplementation(async (url: string) => {
      if (url === '/admin/order')
        return response({
          orders: [{ ...order }],
          pagination: { total: 1, pageSize: 10, pageCount: 1, currentPage: 1 },
        })
      if (url === '/admin/order/42')
        return response({ order: { ...order }, items: [], tracking: tracking() })
      throw new Error('Unexpected API: ' + url)
    })
    post.mockReset().mockImplementation(async () => {
      order = { ...order, status: 'SHIPPED', shippedAt: '2026-12-06T16:00:00' }
      return response({})
    })
    success.mockReset()
    error.mockReset()
  })
  afterEach(() => setLocale('zh-CN'))

  it('opens the admin shipment page directly and returns to the selected order drawer', async () => {
    const { wrapper, router } = await mountPage()
    await wrapper.get('.admin-view-tracking').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('admin_order_tracking')
    expect(wrapper.get('.waybill-number').text()).toBe('DEMO-42')
    expect(get).toHaveBeenCalledWith('/admin/order/42')
    expect(post).not.toHaveBeenCalled()
    await wrapper.get('.back-to-order').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('admin_orders')
    expect(router.currentRoute.value.query.orderId).toBe('42')
    expect(wrapper.get('.order-drawer .tracking-info').text()).toContain('DEMO-42')
  })

  it('offers the full waybill from order details and preserves the notification source', async () => {
    const { wrapper, router } = await mountPage('/admin/orders?orderId=42&from=notifications')
    expect(wrapper.get('.order-drawer #order-tracking').text()).toContain('模拟物流')
    await wrapper.get('.admin-waybill-detail').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('admin_order_tracking')
    expect(router.currentRoute.value.query.from).toBe('notifications')
    expect(wrapper.get('.receiver-card').text()).toContain('张三')
  })

  it('refreshes tracking and reveals the waybill entry after shipment succeeds', async () => {
    order = { ...order, status: 'PAID', shippedAt: null }
    const { wrapper } = await mountPage('/admin/orders?orderId=42')
    expect(wrapper.find('.admin-view-tracking').exists()).toBe(false)
    expect(wrapper.get('.order-drawer #order-tracking').text()).toContain('等待商家发货')
    wrapper.getComponent(ElPopconfirm).vm.$emit('confirm')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/admin/order/ship', { id: 42 })
    expect(wrapper.find('.admin-view-tracking').exists()).toBe(true)
    expect(wrapper.get('.order-drawer .tracking-info').text()).toContain('DEMO-42')
    expect(wrapper.find('.admin-waybill-detail').exists()).toBe(true)
  })
})
