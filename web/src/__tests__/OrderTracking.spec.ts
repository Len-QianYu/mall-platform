import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { ElStep } from 'element-plus'
import OrderDetailView from '@/views/shop/OrderDetailView.vue'
import OrderTrackingCard from '@/components/shop/OrderTrackingCard.vue'
import type { OrderTracking } from '@/types/api'
import { setLocale } from '@/i18n'

const { get, error } = vi.hoisted(() => ({ get: vi.fn(), error: vi.fn() }))
vi.mock('@/utils/request', () => ({ default: { get, post: vi.fn() } }))
vi.mock('element-plus', async (original) => ({
  ...(await original<typeof import('element-plus')>()),
  ElMessage: { error },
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
        totalAmount: 129,
        receiverName: '张三',
        receiverPhone: '13900139000',
        receiverAddress: '杭州',
        remark: null,
        createdAt: '2026-12-06T08:00:00',
        paidAt: '2026-12-06T08:05:00',
        shippedAt: '2026-12-06T09:00:00',
        completedAt: null,
        cancelledAt: null,
      },
      items: [],
      tracking: value,
    },
  },
})

const mountDetail = async () => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/orders/:id', name: 'order_detail', component: OrderDetailView },
      {
        path: '/orders/:id/tracking',
        name: 'order_tracking',
        component: { template: '<p>waybill</p>' },
      },
      { path: '/orders', name: 'orders', component: { template: '<p>orders</p>' } },
      {
        path: '/notifications',
        name: 'notifications',
        component: { template: '<p>notifications</p>' },
      },
    ],
  })
  await router.push('/orders/42')
  const wrapper = mount(OrderDetailView, {
    global: {
      plugins: [router],
      stubs: {
        RefundRequestDialog: true,
        ElTable: true,
        ElPopconfirm: true,
      },
    },
  })
  await flushPromises()
  return { wrapper, router }
}

describe('order tracking', () => {
  beforeEach(() => {
    setLocale('zh-CN')
    get.mockReset().mockResolvedValue(response())
    error.mockReset()
  })
  afterEach(() => {
    vi.useRealTimers()
    setLocale('zh-CN')
  })

  it('shows the simulation notice, estimate and newest events first', async () => {
    const { wrapper } = await mountDetail()
    expect(get).toHaveBeenCalledWith('/order/42')
    expect(wrapper.get('#order-tracking').text()).toContain('不代表真实快递位置')
    expect(wrapper.get('.tracking-info').text()).toContain('DEMO-42')
    expect(wrapper.get('.tracking-info').text()).toContain('模拟预计送达')
    expect(wrapper.findAll('.tracking-event-title strong').map((item) => item.text())).toEqual([
      '运输中',
      '已出库',
    ])
  })

  it('keeps recipient information visible and folds the full tracking history by default', async () => {
    const { wrapper, router } = await mountDetail()
    expect(wrapper.get('.shipping-card .receiver-info').text()).toContain('张三')
    expect(wrapper.get('.shipping-card .receiver-info').text()).toContain('13900139000')
    expect(wrapper.get('.shipping-card details').attributes('open')).toBeUndefined()
    expect(wrapper.get('.order-records').attributes('open')).toBeUndefined()
    expect(wrapper.find('.aftersales-card').exists()).toBe(false)
    await router.push('/orders/42#order-tracking')
    await flushPromises()
    expect(wrapper.get('.shipping-card details').attributes('open')).toBeDefined()
  })

  it('returns from order details to the original buying stage', async () => {
    const { wrapper, router } = await mountDetail()
    await router.push('/orders/42?from=orders&status=SHIPPED')
    await wrapper.get('.detail-heading button').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('orders')
    expect(router.currentRoute.value.query.status).toBe('SHIPPED')
  })

  it('shows horizontal progress with future nodes pending and only returned timestamps', () => {
    const wrapper = mount(OrderTrackingCard, {
      props: { tracking, loading: false, error: false, horizontal: true },
    })
    expect(wrapper.find('.tracking-timeline').exists()).toBe(false)
    expect(wrapper.find('.el-steps--horizontal').exists()).toBe(true)
    expect(wrapper.findAllComponents(ElStep).map((step) => step.props('status'))).toEqual([
      'finish',
      'finish',
      'process',
      'wait',
      'wait',
      'wait',
    ])
    expect(wrapper.get('[aria-current="step"]').text()).toContain('运输中')
    expect(
      wrapper.findAll('.tracking-steps time').map((time) => time.attributes('datetime')),
    ).toEqual(['2026-12-06T09:00:00', '2026-12-06T15:00:00'])
  })

  it('ends horizontal progress at early receipt without inventing delivery nodes', () => {
    const wrapper = mount(OrderTrackingCard, {
      props: {
        loading: false,
        error: false,
        horizontal: true,
        tracking: {
          ...tracking,
          orderStatus: 'COMPLETED',
          status: 'COMPLETED',
          estimatedDeliveryAt: null,
          nextUpdateAt: null,
          events: [
            tracking.events[0]!,
            {
              status: 'COMPLETED',
              statusLabel: '已确认收货',
              description: '买家已确认收货，订单已完成',
              location: null,
              occurredAt: '2026-12-06T09:30:00',
              simulated: false,
            },
          ],
        },
      },
    })
    expect(wrapper.findAllComponents(ElStep).map((step) => step.props('title'))).toEqual([
      '已出库',
      '已确认收货',
    ])
    expect(
      wrapper.findAllComponents(ElStep).every((step) => step.props('status') === 'finish'),
    ).toBe(true)
    expect(wrapper.get('.tracking-steps').text()).not.toContain('模拟已签收')
  })

  it('does not create horizontal transport steps for unshipped or closed orders', () => {
    for (const status of [
      'WAITING_PAYMENT',
      'WAITING_SHIPMENT',
      'REFUND_PENDING',
      'CANCELLED',
      'REFUNDED',
      'UNAVAILABLE',
    ] as const) {
      const wrapper = mount(OrderTrackingCard, {
        props: {
          loading: false,
          error: false,
          horizontal: true,
          tracking: { ...tracking, status, trackingNo: null, events: [] },
        },
      })
      expect(wrapper.findAllComponents(ElStep)).toHaveLength(0)
      wrapper.unmount()
    }
  })

  it('refreshes the order and tracking together and preserves the result on transport failure', async () => {
    const { wrapper } = await mountDetail()
    get.mockResolvedValueOnce(
      response({ ...tracking, status: 'OUT_FOR_DELIVERY', statusLabel: '派送中' }),
    )
    await wrapper.get('.refresh-tracking').trigger('click')
    await flushPromises()
    expect(wrapper.get('.tracking-summary').text()).toContain('派送中')
    get.mockRejectedValueOnce(new Error('offline'))
    await wrapper.get('.refresh-tracking').trigger('click')
    await flushPromises()
    expect(wrapper.get('.tracking-summary').text()).toContain('派送中')
    expect(wrapper.get('[role="alert"].tracking-error').text()).toContain('上次查询结果')
    expect(error).not.toHaveBeenCalled()
  })

  it('labels simulated delivery without changing the order or confirming receipt', async () => {
    get.mockResolvedValue(
      response({
        ...tracking,
        status: 'DELIVERED',
        statusLabel: '模拟已签收',
        estimatedDeliveryAt: null,
        nextUpdateAt: null,
      }),
    )
    const { wrapper } = await mountDetail()
    expect(wrapper.get('.tracking-summary').text()).toContain('不会自动确认收货')
    expect(wrapper.getComponent(OrderTrackingCard).props('tracking')?.orderStatus).toBe('SHIPPED')
    expect(
      wrapper.findAll('.tracking-info dt').some((item) => item.text() === '模拟预计送达'),
    ).toBe(false)
  })

  it('displays waiting, paused and terminal states without packages or fake estimates', () => {
    for (const status of [
      'WAITING_PAYMENT',
      'WAITING_SHIPMENT',
      'REFUND_PENDING',
      'CANCELLED',
      'REFUNDED',
    ] as const) {
      const wrapper = mount(OrderTrackingCard, {
        props: {
          tracking: {
            ...tracking,
            status,
            trackingNo: null,
            carrier: null,
            currentLocation: null,
            estimatedDeliveryAt: null,
            nextUpdateAt: null,
            events: [],
          },
          loading: false,
          error: false,
        },
      })
      expect(wrapper.find('.tracking-info').exists()).toBe(false)
      expect(wrapper.find('.tracking-timeline').exists()).toBe(false)
      wrapper.unmount()
    }
  })

  it('opens the standalone waybill from order details', async () => {
    const { wrapper, router } = await mountDetail()
    await wrapper.get('.view-waybill').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.name).toBe('order_tracking')
    expect(router.currentRoute.value.params.id).toBe('42')
  })

  it('translates tracking while retaining the demo number', async () => {
    setLocale('en')
    const { wrapper } = await mountDetail()
    expect(wrapper.get('#order-tracking').text()).toContain('Simulated tracking')
    expect(wrapper.get('.tracking-summary').text()).toContain('In transit')
    expect(wrapper.get('.tracking-info').text()).toContain('DEMO-42')
    expect(wrapper.get('.tracking-info').text()).toContain('Simulated delivery estimate')
  })

  it('automatically refreshes moving shipments and cleans up the timer on unmount', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
    vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('visible')
    const { wrapper } = await mountDetail()
    expect(get).toHaveBeenCalledTimes(1)
    await vi.advanceTimersByTimeAsync(60_000)
    await flushPromises()
    expect(get).toHaveBeenCalledTimes(2)
    get.mockResolvedValue(response({ ...tracking, status: 'DELIVERED', nextUpdateAt: null }))
    await vi.advanceTimersByTimeAsync(60_000)
    await flushPromises()
    expect(get).toHaveBeenCalledTimes(3)
    await vi.advanceTimersByTimeAsync(60_000)
    expect(get).toHaveBeenCalledTimes(3)
    wrapper.unmount()
    expect(vi.getTimerCount()).toBe(0)
    vi.restoreAllMocks()
  })

  it('discards a late response when navigating to another order', async () => {
    const { wrapper, router } = await mountDetail()
    let complete!: (value: ReturnType<typeof response>) => void
    get.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          complete = resolve
        }),
    )
    await wrapper.get('.refresh-tracking').trigger('click')
    get.mockResolvedValueOnce(
      response({ ...tracking, orderId: 43, orderNo: 'ORDER-43', trackingNo: 'DEMO-43' }),
    )
    await router.push('/orders/43')
    await flushPromises()
    complete(response())
    await flushPromises()
    expect(wrapper.get('.tracking-info').text()).toContain('DEMO-43')
    expect(wrapper.get('.tracking-info').text()).not.toContain('DEMO-42')
  })
})
