import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { defineComponent } from 'vue'
import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import PaymentsView from '@/views/admin/PaymentsView.vue'
import AdminOrderPreview from '@/components/admin/AdminOrderPreview.vue'
import { useAdminOrderPreviewStore } from '@/stores/adminOrderPreview'
import { useUserStore } from '@/stores/user'
import { setLocale } from '@/i18n'
import type { AdminPayment } from '@/types/api'

type PaymentResponse = { data: { status: boolean; payload: object } }
const { get } = vi.hoisted(() => ({
  get: vi.fn<(url: string, config?: { params: object }) => Promise<PaymentResponse>>(),
}))
vi.mock('@/utils/request', () => ({ default: { get } }))
enableAutoUnmount(afterEach)
let pinia: Pinia | undefined

const payment = (changes: Partial<AdminPayment> = {}): AdminPayment => ({
  id: 99,
  paymentNo: 'TEST-PAYMENT-99',
  tradeNo: 'PROVIDER-99',
  orderId: 42,
  userId: 7,
  orderNo: 'TEST-ORDER-42',
  buyerName: '购买者张三',
  buyerUsername: 'buyer_zhang',
  amount: 33.6,
  method: 'ALIPAY',
  status: 'SUCCESS',
  paidAt: '2026-12-05T10:20:00',
  createdAt: '2026-12-05T10:19:00',
  updatedAt: '2026-12-05T10:20:00',
  ...changes,
})

const page = async (rows = [payment()]) => {
  get.mockResolvedValue({
    data: {
      status: true,
      payload: {
        payments: rows,
        pagination: { total: rows.length, pageSize: 10, pageCount: 1, currentPage: 1 },
      },
    },
  })
  const wrapper = mount(PaymentsView, {
    global: { stubs: { ElTooltip: { template: '<slot />' } } },
  })
  await flushPromises()
  return wrapper
}

describe('admin payment buyer information', () => {
  beforeEach(() => {
    setLocale('zh-CN')
    get.mockReset()
  })
  afterEach(() => {
    setLocale('zh-CN')
    if (pinia) disposePinia(pinia)
    pinia = undefined
    localStorage.clear()
  })

  it('shows the buyer and order number as plain text', async () => {
    const wrapper = await page()
    const headers = wrapper.findAll('thead th').map((node) => node.text())
    expect(headers).toContain('买家')
    expect(headers).toContain('订单号')
    expect(headers).not.toContain('订单 ID')
    expect(headers).not.toContain('用户 ID')
    const table = wrapper.get('.payments-table')
    expect(table.text()).toContain('购买者张三')
    expect(table.text()).toContain('@buyer_zhang')
    expect(table.text()).toContain('TEST-ORDER-42')
    expect(table.text()).toContain('PROVIDER-99')
    expect(table.find('a').exists()).toBe(false)
    await table.get('.payment-buyer-name').trigger('click')
    expect(get).toHaveBeenCalledTimes(1)
  })

  it('falls back to the account when the buyer has no name and keeps incomplete records visible', async () => {
    const wrapper = await page([
      payment({ buyerName: '  ' }),
      payment({ id: 100, buyerName: null, buyerUsername: null, orderNo: null }),
    ])
    expect(wrapper.findAll('.payment-buyer-name').map((node) => node.text())).toEqual([
      'buyer_zhang',
      '—',
    ])
    expect(wrapper.findAll('.el-table__body tbody tr')).toHaveLength(2)
    expect(wrapper.text()).not.toContain('undefined')
  })

  it('translates labels without changing buyer identity or order numbers', async () => {
    const wrapper = await page()
    setLocale('en')
    await flushPromises()
    const headers = wrapper.findAll('thead th').map((node) => node.text())
    expect(headers).toContain('Buyer')
    expect(headers).toContain('Order number')
    expect(wrapper.text()).toContain('购买者张三')
    expect(wrapper.text()).toContain('@buyer_zhang')
    expect(wrapper.text()).toContain('TEST-ORDER-42')
  })

  it('opens the payment order in place and keeps the payment filter on close', async () => {
    pinia = createPinia()
    setActivePinia(pinia)
    useUserStore().login({ token: 'staff', user: { id: 10, username: 'staff', role: 'admin' } })
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [{ path: '/admin/payments', component: { template: '<p />' } }],
    })
    await router.push('/admin/payments?status=SUCCESS')
    get.mockImplementation(async (url) => ({
      data: {
        status: true,
        payload:
          url === '/admin/payment'
            ? {
                payments: [payment()],
                pagination: { total: 1, pageSize: 10, pageCount: 1, currentPage: 1 },
              }
            : {
                order: {
                  id: 42,
                  orderNo: 'TEST-ORDER-42',
                  userId: 7,
                  status: 'PENDING_PAYMENT',
                  totalAmount: 33.6,
                },
                items: [],
              },
      },
    }))
    const wrapper = mount(
      defineComponent({
        components: { PaymentsView, AdminOrderPreview },
        template: '<PaymentsView /><AdminOrderPreview />',
      }),
      {
        global: {
          plugins: [pinia, router],
          stubs: {
            ElTooltip: { template: '<slot />' },
            ElDrawer: {
              props: ['modelValue'],
              template: '<section v-if="modelValue"><slot /></section>',
            },
            ElDialog: true,
          },
        },
      },
    )
    await flushPromises()
    const filter = wrapper.get('.payment-filter input')
    await filter.setValue('TEST-PAYMENT')
    await wrapper
      .findAll('button')
      .find((button) => button.text() === '查看订单')!
      .trigger('click')
    await flushPromises()
    expect(get).toHaveBeenCalledWith('/admin/order/42')
    expect(wrapper.get('.detail-order-number').text()).toBe('TEST-ORDER-42')
    expect(router.currentRoute.value.fullPath).toBe('/admin/payments?status=SUCCESS')
    useAdminOrderPreviewStore().close()
    await flushPromises()
    expect(wrapper.find('.detail-order-number').exists()).toBe(false)
    expect((filter.element as HTMLInputElement).value).toBe('TEST-PAYMENT')
    expect(router.currentRoute.value.fullPath).toBe('/admin/payments?status=SUCCESS')
    expect(get.mock.calls.filter((call) => call[0] === '/admin/payment')).toHaveLength(1)
  })
})
