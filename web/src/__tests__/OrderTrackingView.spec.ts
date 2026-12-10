import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import OrderTrackingView from '@/views/shop/OrderTrackingView.vue'
import type { OrderTracking } from '@/types/api'
import { setLocale } from '@/i18n'

const { get, success, error } = vi.hoisted(() => ({
  get: vi.fn(),
  success: vi.fn(),
  error: vi.fn(),
}))
vi.mock('@/utils/request', () => ({ default: { get } }))
vi.mock('element-plus', async (original) => ({
  ...(await original<typeof import('element-plus')>()),
  ElMessage: { success, error },
}))
enableAutoUnmount(afterEach)

const tracking: OrderTracking = {
  orderId: 42,
  orderNo: 'ORDER-42',
  orderStatus: 'SHIPPED',
  simulated: true,
  notice: '物流轨迹为模拟数据，仅用于功能演示，不代表真实快递位置或送达承诺',
  status: 'IN_TRANSIT',
  statusLabel: '运输中',
  summary: '包裹正在模拟运输途中',
  currentLocation: '运输途中',
  carrier: '模拟配送',
  trackingNo: 'DEMO-42',
  estimatedDeliveryAt: '2026-12-08T09:00:00',
  nextUpdateAt: '2026-12-07T09:00:00',
  queriedAt: '2026-12-06T16:00:00',
  events: [
    {
      status: 'SHIPPED',
      statusLabel: '已出库',
      description: '包裹已出库，等待揽收',
      location: '发货仓',
      occurredAt: '2026-12-06T09:00:00',
      simulated: false,
    },
    {
      status: 'IN_TRANSIT',
      statusLabel: '运输中',
      description: '包裹正在模拟运输途中',
      location: '运输途中',
      occurredAt: '2026-12-06T15:00:00',
      simulated: true,
    },
  ],
}
const response = (value = tracking) => ({
  data: {
    status: true,
    payload: {
      order: {
        id: value.orderId,
        orderNo: value.orderNo,
        status: value.orderStatus,
        receiverName: '张三',
        receiverPhone: '13900139000',
        receiverAddress: '杭州文三路1号',
      },
      items: [{ id: 1, productName: 'GPT 抱抱玩偶', productImage: null, quantity: 2 }],
      tracking: value,
    },
  },
})

const mountPage = async (path = '/orders/42/tracking', admin = false) => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/orders/:id/tracking', name: 'order_tracking', component: OrderTrackingView },
      { path: '/orders/:id', name: 'order_detail', component: { template: '<p>order</p>' } },
      { path: '/logistics', name: 'logistics', component: { template: '<p>logistics</p>' } },
      { path: '/orders', name: 'orders', component: { template: '<p>orders</p>' } },
      {
        path: '/admin/orders/:id/tracking',
        name: 'admin_order_tracking',
        component: OrderTrackingView,
        props: { admin: true },
      },
      { path: '/admin/orders', name: 'admin_orders', component: { template: '<p>orders</p>' } },
    ],
  })
  await router.push(path)
  const wrapper = mount(OrderTrackingView, { props: { admin }, global: { plugins: [router] } })
  await flushPromises()
  return { wrapper, router }
}

describe('standalone shipment page', () => {
  beforeEach(() => {
    setLocale('zh-CN')
    get.mockReset().mockResolvedValue(response())
    success.mockReset()
    error.mockReset()
  })
  afterEach(() => {
    setLocale('zh-CN')
    vi.restoreAllMocks()
    vi.unstubAllGlobals()
  })

  it('loads the waybill, recipient and parcel items and displays the newest event first', async () => {
    const { wrapper } = await mountPage()
    expect(get).toHaveBeenCalledWith('/order/42')
    expect(wrapper.get('h1').text()).toContain('运单详情')
    expect(wrapper.get('.waybill-number').text()).toBe('DEMO-42')
    expect(wrapper.get('.waybill-info').text()).toContain('模拟配送')
    expect(wrapper.get('.receiver-card').text()).toContain('杭州文三路1号')
    expect(wrapper.get('.parcel-items').text()).toContain('GPT 抱抱玩偶')
    expect(wrapper.get('.parcel-quantity').text()).toBe('× 2')
    expect(wrapper.findAll('.tracking-event-title strong').map((item) => item.text())).toEqual([
      '运输中',
      '已出库',
    ])
    expect(wrapper.get('#order-tracking').text()).toContain('不代表真实快递位置')
    expect(wrapper.find('.tracking-info').exists()).toBe(false)
  })

  it('uses the administrator API and layout for the admin shipment page', async () => {
    const { wrapper } = await mountPage('/admin/orders/42/tracking', true)
    expect(get).toHaveBeenCalledWith('/admin/order/42')
    expect(get).not.toHaveBeenCalledWith('/order/42')
    expect(wrapper.find('.shop-container').exists()).toBe(false)
    expect(wrapper.get('h1').classes()).toContain('page-title')
    expect(wrapper.get('.waybill-number').text()).toBe('DEMO-42')
  })

  it('returns from an admin waybill to the same order drawer and notification source', async () => {
    const { wrapper, router } = await mountPage(
      '/admin/orders/42/tracking?from=notifications',
      true,
    )
    await wrapper.get('.back-to-order').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('admin_orders')
    expect(router.currentRoute.value.query).toEqual({ orderId: '42', from: 'notifications' })
  })

  it('copies only the demo tracking number', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    vi.stubGlobal('navigator', Object.create(navigator, { clipboard: { value: { writeText } } }))
    const { wrapper } = await mountPage()
    await wrapper.get('.copy-waybill').trigger('click')
    await flushPromises()
    expect(writeText).toHaveBeenCalledWith('DEMO-42')
    expect(success).toHaveBeenCalledWith('运单号已复制')
  })

  it('keeps the previous waybill on a refresh failure and allows retry', async () => {
    const { wrapper } = await mountPage()
    get.mockRejectedValueOnce(new Error('offline'))
    await wrapper.get('.refresh-tracking').trigger('click')
    await flushPromises()
    expect(wrapper.get('.waybill-number').text()).toBe('DEMO-42')
    expect(wrapper.get('.tracking-error').text()).toContain('上次查询结果')
    get.mockResolvedValueOnce(
      response({ ...tracking, status: 'OUT_FOR_DELIVERY', statusLabel: '派送中' }),
    )
    await wrapper.get('.refresh-tracking').trigger('click')
    await flushPromises()
    expect(wrapper.get('.waybill-info').text()).toContain('派送中')
    expect(wrapper.find('.tracking-error').exists()).toBe(false)
  })

  it('shows an unshipped order without inventing a waybill', async () => {
    get.mockResolvedValue(
      response({
        ...tracking,
        orderStatus: 'PAID',
        status: 'WAITING_SHIPMENT',
        summary: '订单已付款，等待商家发货',
        trackingNo: null,
        carrier: null,
        currentLocation: null,
        estimatedDeliveryAt: null,
        nextUpdateAt: null,
        events: [],
      }),
    )
    const { wrapper } = await mountPage()
    expect(wrapper.find('.waybill-number').exists()).toBe(false)
    expect(wrapper.find('.copy-waybill').exists()).toBe(false)
    expect(wrapper.text()).toContain('等待商家发货')
  })

  it('provides retry on initial network failure and hides data for inaccessible orders', async () => {
    get.mockRejectedValueOnce(new Error('offline'))
    const { wrapper } = await mountPage()
    expect(wrapper.text()).toContain('运单加载失败')
    await wrapper.get('.el-result__extra button').trigger('click')
    await flushPromises()
    expect(wrapper.get('.waybill-number').text()).toBe('DEMO-42')
    get.mockResolvedValueOnce({ data: { status: false, payload: { message: '订单不存在' } } })
    await wrapper.get('.refresh-tracking').trigger('click')
    await flushPromises()
    expect(wrapper.find('.waybill-number').exists()).toBe(false)
    expect(wrapper.text()).toContain('订单不存在')
  })

  it('returns to the same order and preserves the notification return path', async () => {
    const { wrapper, router } = await mountPage('/orders/42/tracking?from=notifications')
    await wrapper.get('.back-to-order').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('order_detail')
    expect(router.currentRoute.value.params.id).toBe('42')
    expect(router.currentRoute.value.query.from).toBe('notifications')
  })

  it('returns to the shipment list when the waybill was opened from the avatar logistics entry', async () => {
    const { wrapper, router } = await mountPage('/orders/42/tracking?from=logistics')
    expect(wrapper.get('.back-to-order').text()).toContain('返回物流查询')
    await wrapper.get('.back-to-order').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('logistics')
    expect(router.currentRoute.value.query.status).toBe('SHIPPED')
  })

  it('translates labels without translating the recipient or product', async () => {
    setLocale('en')
    const { wrapper } = await mountPage()
    expect(wrapper.get('h1').text()).toContain('Shipment details')
    expect(wrapper.get('.waybill-info').text()).toContain('Demo delivery')
    expect(wrapper.get('.receiver-card').text()).toContain('张三')
    expect(wrapper.get('.parcel-items').text()).toContain('GPT 抱抱玩偶')
  })

  it('returns directly to the selected order category from the order list', async () => {
    const { wrapper, router } = await mountPage('/orders/42/tracking?from=orders&status=SHIPPED')
    expect(wrapper.get('.back-to-order').text()).toContain('返回我的订单')
    await wrapper.get('.back-to-order').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('orders')
    expect(router.currentRoute.value.query.status).toBe('SHIPPED')
  })
})
