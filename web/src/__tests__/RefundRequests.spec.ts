import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { ElCheckbox, ElOption, ElPopconfirm, ElSelect } from 'element-plus'
import { setLocale } from '@/i18n'
import type { OrderWithItems } from '@/types/api'
import RefundRequestDialog from '@/components/shop/RefundRequestDialog.vue'
import OrdersView from '@/views/shop/OrdersView.vue'
import OrderDetailView from '@/views/shop/OrderDetailView.vue'
import AdminOrdersView from '@/views/admin/OrdersView.vue'

type MockResponse = { data: { status: boolean; payload: object } }
type MockRequestFields = { id: number; reason?: OrderWithItems['refundReason'] }

const { get, post, success, error } = vi.hoisted(() => ({
  get: vi.fn<(url: string, config?: { params: object }) => Promise<MockResponse>>(),
  post: vi.fn<(url: string, fields: MockRequestFields) => Promise<MockResponse>>(),
  success: vi.fn<(message: string) => void>(),
  error: vi.fn<(message: string) => void>(),
}))
vi.mock('@/utils/request', () => ({ default: { get, post } }))
vi.mock('element-plus', async (original) => ({
  ...(await original<typeof import('element-plus')>()),
  ElMessage: { success, error, warning: vi.fn<(message: string) => void>() },
}))

enableAutoUnmount(afterEach)
const REQUESTED_AT = '2026-11-29T10:30:15'
let order: OrderWithItems
const response = (payload: object) => ({ data: { status: true, payload } })
const stubs = {
  ElDialog: {
    props: ['modelValue', 'title'],
    template:
      '<section v-if="modelValue" class="refund-dialog"><h2>{{ title }}</h2><slot /><slot name="footer" /></section>',
  },
  ElDrawer: {
    props: ['modelValue'],
    template: '<section v-if="modelValue" class="order-drawer"><slot /></section>',
  },
  ElPopconfirm: {
    props: ['title'],
    emits: ['confirm'],
    template: '<div><slot name="reference" /></div>',
  },
  ElImage: true,
  ElPagination: true,
}

beforeEach(() => {
  setLocale('zh-CN')
  order = {
    id: 42,
    orderNo: 'REFUND-ORDER-42',
    userId: 7,
    totalAmount: 33.6,
    status: 'PAID',
    receiverName: '测试买家',
    receiverPhone: '13900139000',
    receiverAddress: '测试地址',
    remark: null,
    paidAt: '2026-11-29T10:01:00',
    shippedAt: null,
    completedAt: null,
    cancelledAt: null,
    refundReason: null,
    refundRequestedAt: null,
    createdAt: '2026-11-29T10:00:00',
    updatedAt: '2026-11-29T10:01:00',
    items: [],
  }
  get.mockReset()
  post.mockReset()
  success.mockReset()
  error.mockReset()
  get.mockImplementation(async (url: string) => {
    if (url === '/order' || url === '/admin/order') {
      return response({
        orders: [{ ...order }],
        pagination: { total: 1, pageSize: 10, pageCount: 1, currentPage: 1 },
      })
    }
    return response({ order: { ...order }, items: [] })
  })
  post.mockImplementation(
    async (url: string, fields: { reason?: OrderWithItems['refundReason'] }) => {
      if (url === '/order/refund') {
        order = { ...order, refundReason: fields.reason, refundRequestedAt: REQUESTED_AT }
      } else if (url === '/admin/order/refund') {
        order = { ...order, status: 'REFUNDED', updatedAt: '2026-11-29T10:40:00' }
      }
      return response({})
    },
  )
})
afterEach(() => setLocale('zh-CN'))

const mountOrders = async (admin = false, detail = false) => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/orders', name: 'orders', component: OrdersView },
      { path: '/orders/:id', name: 'order_detail', component: OrderDetailView },
      { path: '/admin/orders', name: 'admin_orders', component: AdminOrdersView },
      { path: '/products', name: 'products', component: { template: '<p>products</p>' } },
    ],
  })
  await router.push(admin ? '/admin/orders' : detail ? '/orders/42' : '/orders')
  const wrapper = mount(admin ? AdminOrdersView : detail ? OrderDetailView : OrdersView, {
    global: { plugins: [router], stubs },
  })
  await flushPromises()
  return { wrapper, router }
}

describe('refund requests', () => {
  it('requires a reason, shows all options and preserves the selection when switching language', async () => {
    const wrapper = mount(RefundRequestDialog, {
      props: { modelValue: true, order },
      global: { stubs },
    })
    const submit = () =>
      wrapper.findAll('button').find((button) => /提交申请|Submit request/.test(button.text()))!
    expect(submit().attributes('disabled')).toBeDefined()
    expect(wrapper.findAllComponents(ElOption)).toHaveLength(5)
    wrapper.getComponent(ElSelect).vm.$emit('update:modelValue', 'SHIPPING_TOO_SLOW')
    await flushPromises()
    setLocale('en')
    await flushPromises()
    expect(wrapper.getComponent(ElSelect).props('modelValue')).toBe('SHIPPING_TOO_SLOW')
    expect(wrapper.findAllComponents(ElOption).map((option) => option.props('label'))).toContain(
      'Shipping is taking too long',
    )
    await submit().trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/order/refund', { id: 42, reason: 'SHIPPING_TOO_SLOW' })
    expect(wrapper.emitted('submitted')).toHaveLength(1)
    expect(success).toHaveBeenCalledWith(
      'Refund request submitted. Please wait for administrator approval.',
    )
  })

  it('keeps the dialog and reason after failure and allows retrying without duplicate submissions', async () => {
    const wrapper = mount(RefundRequestDialog, {
      props: { modelValue: true, order },
      global: { stubs },
    })
    wrapper.getComponent(ElSelect).vm.$emit('update:modelValue', 'OTHER')
    await flushPromises()
    post.mockResolvedValueOnce({
      data: { status: false, payload: { message: '提交退款申请失败' } },
    })
    const submit = wrapper.findAll('button').find((button) => button.text() === '提交申请')!
    await submit.trigger('click')
    await flushPromises()
    expect(wrapper.emitted('submitted')).toBeUndefined()
    expect(wrapper.getComponent(ElSelect).props('modelValue')).toBe('OTHER')
    expect(error).toHaveBeenCalledWith('提交退款申请失败')

    let finish: (value: ReturnType<typeof response>) => void = () => undefined
    post.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finish = resolve
        }),
    )
    await submit.trigger('click')
    await submit.trigger('click')
    expect(post).toHaveBeenCalledTimes(2)
    finish(response({}))
    await flushPromises()
    expect(wrapper.emitted('submitted')).toHaveLength(1)
  })

  it('submits from the order detail page and refreshes the pending state', async () => {
    const { wrapper } = await mountOrders(false, true)
    await wrapper
      .findAll('button')
      .find((button) => button.text() === '申请退款')!
      .trigger('click')
    await flushPromises()
    expect(post).not.toHaveBeenCalled()
    wrapper.getComponent(ElSelect).vm.$emit('update:modelValue', 'NO_LONGER_NEEDED')
    await flushPromises()
    await wrapper
      .findAll('button')
      .find((button) => button.text() === '提交申请')!
      .trigger('click')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/order/refund', { id: 42, reason: 'NO_LONGER_NEEDED' })
    expect(order.status).toBe('PAID')
    expect(wrapper.text()).toContain('退款待审核')
    expect(wrapper.text()).toContain('不想要了')
    expect(wrapper.text()).toContain('2026-11-29 10:30:15')
    expect(wrapper.findAll('button').some((button) => button.text() === '申请退款')).toBe(false)
  })

  it('shows the request time and reason, blocks shipping and refreshes list and drawer after approval', async () => {
    order.refundReason = 'ORDERED_BY_MISTAKE'
    order.refundRequestedAt = REQUESTED_AT
    const { wrapper } = await mountOrders(true)
    expect(wrapper.text()).toContain('拍错、重复下单')
    expect(wrapper.text()).toContain('2026-11-29 10:30:15')
    expect(wrapper.findAll('button').some((button) => button.text() === '发货')).toBe(false)
    await wrapper
      .findAll('button')
      .find((button) => button.text() === '详情')!
      .trigger('click')
    await flushPromises()
    expect(wrapper.get('.order-drawer').text()).toContain('2026-11-29 10:30:15')
    expect(wrapper.find('.refund-review-actions').exists()).toBe(true)
    const confirmations = wrapper.findAllComponents(ElPopconfirm)
    confirmations[confirmations.length - 1]!.vm.$emit('confirm')
    await flushPromises()
    expect(post).toHaveBeenCalledWith('/admin/order/refund', { id: 42 })
    expect(wrapper.get('.order-drawer').text()).toContain('已退款')
    expect(wrapper.get('.order-drawer').text()).toContain('2026-11-29 10:30:15')
    expect(wrapper.findAll('button').some((button) => button.text() === '同意退款')).toBe(false)
  })

  it('keeps failed approvals pending and sends the pending filter to the backend', async () => {
    order.refundReason = 'OTHER'
    order.refundRequestedAt = REQUESTED_AT
    const { wrapper } = await mountOrders(true)
    wrapper.getComponent(ElCheckbox).vm.$emit('update:modelValue', true)
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(get).toHaveBeenLastCalledWith('/admin/order', {
      params: { page: 1, pageSize: 10, keyword: undefined, status: undefined, refundPending: true },
    })
    post.mockResolvedValueOnce({ data: { status: false, payload: { message: '支付宝退款失败' } } })
    wrapper.getComponent(ElPopconfirm).vm.$emit('confirm')
    await flushPromises()
    expect(error).toHaveBeenCalledWith('支付宝退款失败')
    expect(wrapper.text()).toContain('退款待审核')
    expect(wrapper.findAll('button').some((button) => button.text() === '同意退款')).toBe(true)
  })
})
